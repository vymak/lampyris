package cz.vymak.lampyris.data.ai

import android.content.Context
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.AiModel
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.ai.CategorySuggestion
import cz.vymak.lampyris.domain.ai.ChatAnswer
import cz.vymak.lampyris.domain.ai.ChatContext
import cz.vymak.lampyris.domain.ai.ChatHistory
import cz.vymak.lampyris.domain.ai.ChatToolbox
import cz.vymak.lampyris.domain.ai.MailPayment
import cz.vymak.lampyris.domain.ai.ParsedTransaction
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.domain.ai.RuleCandidate
import cz.vymak.lampyris.domain.ai.RuleSuggestion
import cz.vymak.lampyris.domain.ai.TransactionParseContext
import cz.vymak.lampyris.i18n.AppTexts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import java.io.IOException
import java.time.Clock
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * [AiRepository] over the Google Gemini Developer API (REST v1beta, generateContent) with the user's own Google AI
 * Studio key. Spec: docs/AI_ATTACHMENTS_NOTES.md (Gemini section; the reviewer corrections at the end override it).
 *
 * Security:
 * - Its own [OkHttpClient], never [cz.vymak.lampyris.data.api.ApiClientFactory] (that one adds the Firefly III
 *   bearer token to every request). The key travels only in the `x-goog-api-key` header, never in a URL, and is
 *   redacted from HTTP logs (BASIC level, debug builds only). Redirects are not followed, so the key header can never
 *   be forwarded to another host.
 * - The key is stored encrypted ([AiKeyCipher], Android Keystore alias [KeystoreAiKeyCipher.KEY_ALIAS]) in its own
 *   DataStore and only after a successful smoke test; [settings] never exposes it.
 *
 * Nothing goes to Google while [unlocked] is false (the one-time purchase on Google Play, see
 * [cz.vymak.lampyris.billing.PlusUnlock]): every call that would throws [AiException.NotConfigured].
 *
 * Every function is main-safe (network, Keystore and JSON work run on [ioDispatcher]) and throws only
 * [AiException] (plus [CancellationException]).
 */
class GeminiAiRepository internal constructor(
    private val store: AiSettingsStore,
    private val cipher: AiKeyCipher,
    /** The AI features are unlocked ([AiSettings.unlocked]). */
    private val unlocked: Flow<Boolean>,
    clientFactory: () -> OkHttpClient,
    private val baseUrl: HttpUrl,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val retryDelayMillis: Long = RETRY_DELAY_MILLIS,
) : AiRepository {

    constructor(context: Context, unlocked: Flow<Boolean>, enableHttpLogging: Boolean) : this(
        store = DataStoreAiSettingsStore(context.applicationContext),
        cipher = KeystoreAiKeyCipher(),
        unlocked = unlocked,
        clientFactory = { createClient(enableHttpLogging) },
        baseUrl = BASE_URL.toHttpUrl(),
    )

    /** Created on first use, so app start does not pay for a client that may never be needed. */
    private val client: OkHttpClient by lazy(clientFactory)

    override val settings: Flow<AiSettings> = store.data
        .combine(unlocked.distinctUntilChanged()) { it, isUnlocked ->
            AiSettings(
                hasKey = it.encryptedKey != null,
                modelId = it.modelId,
                modelDisplayName = it.modelDisplayName,
                consentGiven = it.consentGiven,
                textEntryConsentGiven = it.textEntryConsentGiven,
                chatConsentGiven = it.chatConsentGiven,
                importConsentGiven = it.importConsentGiven,
                mailConsentGiven = it.mailConsentGiven,
                autoExtractShared = it.autoExtractShared,
                unlocked = isUnlocked,
            )
        }
        .distinctUntilChanged()

    override suspend fun listModels(apiKey: String): List<AiModel> = withContext(ioDispatcher) {
        requireUnlocked()
        fetchModels(validKey(apiKey))
    }

    override suspend fun listModelsWithSavedKey(): List<AiModel> = withContext(ioDispatcher) {
        fetchModels(savedConfig().key)
    }

    override suspend fun saveKey(apiKey: String, model: AiModel) {
        withContext(ioDispatcher) {
            requireUnlocked()
            val key = validKey(apiKey)
            smokeTest(key, model.id)
            val encrypted = storage { cipher.encrypt(key) }
            storage {
                store.update {
                    it.copy(encryptedKey = encrypted, modelId = model.id, modelDisplayName = model.label())
                }
            }
        }
    }

    override suspend fun setModel(model: AiModel) {
        withContext(ioDispatcher) {
            val saved = savedConfig()
            smokeTest(saved.key, model.id)
            storage {
                store.update {
                    // Only when the key was not replaced or removed meanwhile.
                    if (it.encryptedKey == saved.encryptedKey) {
                        it.copy(modelId = model.id, modelDisplayName = model.label())
                    } else {
                        it
                    }
                }
            }
        }
    }

    override suspend fun removeKey() {
        withContext(ioDispatcher) {
            // The sharing preference is not tied to the key: turning it off must not come back on with a new key.
            storage { store.update { StoredAiSettings(autoExtractShared = it.autoExtractShared) } }
            storage { cipher.deleteKey() }
        }
    }

    override suspend fun setConsent(given: Boolean) {
        withContext(ioDispatcher) {
            storage { store.update { it.copy(consentGiven = given) } }
        }
    }

    override suspend fun setTextEntryConsent(given: Boolean) {
        withContext(ioDispatcher) {
            storage { store.update { it.copy(textEntryConsentGiven = given) } }
        }
    }

    override suspend fun setChatConsent(given: Boolean) {
        withContext(ioDispatcher) {
            storage { store.update { it.copy(chatConsentGiven = given) } }
        }
    }

    override suspend fun setImportConsent(given: Boolean) {
        withContext(ioDispatcher) {
            storage { store.update { it.copy(importConsentGiven = given) } }
        }
    }

    override suspend fun setMailConsent(given: Boolean) {
        withContext(ioDispatcher) {
            storage { store.update { it.copy(mailConsentGiven = given) } }
        }
    }

    override suspend fun setAutoExtractShared(enabled: Boolean) {
        withContext(ioDispatcher) {
            storage { store.update { it.copy(autoExtractShared = enabled) } }
        }
    }

    override suspend fun scanReceipt(
        document: ByteArray,
        categories: List<String>,
        preferredCurrency: String?,
        mimeType: String,
    ): ReceiptScan = withContext(ioDispatcher) {
        val saved = storage { savedConfig() }
        val modelId = saved.modelId ?: throw AiException.NotConfigured()
        val pdf = mimeType == AiRepository.RECEIPT_PDF
        if (document.isEmpty()) {
            throw AiException.Unreadable(
                AppTexts.string(if (pdf) R.string.aimsg_receipt_file_empty else R.string.aimsg_receipt_photo_empty),
            )
        }
        if (document.size > MAX_IMAGE_BYTES) {
            throw AiException.Unreadable(
                AppTexts.string(if (pdf) R.string.aimsg_receipt_file_too_large else R.string.aimsg_receipt_photo_too_large),
            )
        }
        val today = LocalDate.now(clock)
        val currency = ReceiptParser.normalizeCurrency(preferredCurrency)
        val options = ReceiptCategories(categories)
        val thinking = GeminiRequests.receiptThinkingLevel(modelId)
        val body = try {
            generateContent(
                saved.key,
                modelId,
                GeminiRequests.receipt(document, options, currency, today, thinking, mimeType = mimeType),
            )
        } catch (e: AiException.Server) {
            // A model that rejects the thinking level (400 naming "thinking") gets one retry with its default (§4.1).
            if (thinking == null || e.code != 400 || e.message?.contains("thinking", ignoreCase = true) != true) throw e
            generateContent(saved.key, modelId, GeminiRequests.receipt(document, options, currency, today, mimeType = mimeType))
        }
        ReceiptParser.parse(body, options, currency, today)
    }

    /**
     * Sends the sentence (whitespace collapsed, at most [TransactionTextRequests.MAX_TEXT_LENGTH] characters), today's
     * date with the weekday and the calendar of relative date words (prompts in the UI language), the primary currency
     * code and the account/category/budget names of [context] (each capped at 100; enums up to 50 names, longer lists
     * in the prompt). See [TransactionTextParser] for the validation and the account semantics of the result.
     */
    override suspend fun parseTransaction(text: String, context: TransactionParseContext): ParsedTransaction =
        withContext(ioDispatcher) {
            val saved = storage { savedConfig() }
            val modelId = saved.modelId ?: throw AiException.NotConfigured()
            val sentence = TransactionTextRequests.normalizeSentence(text)
            if (sentence.isEmpty()) throw AiException.Unreadable(TransactionTextParser.UNREADABLE_EMPTY_TEXT)
            if (sentence.length > TransactionTextRequests.MAX_TEXT_LENGTH) {
                throw AiException.Unreadable(
                    TransactionTextParser.unreadableTooLong(TransactionTextRequests.MAX_TEXT_LENGTH),
                )
            }
            val lists = TextEntryLists.of(context)
            val currency = ReceiptParser.normalizeCurrency(context.currencyCode)
            val body = generateStructured(saved.key, modelId, canListInPrompt = lists.hasEnum) { thinking, inPrompt ->
                val sent = if (inPrompt) lists.listedInPrompt() else lists
                TransactionTextRequests.request(sentence, sent, context.today, currency, thinking)
            }
            TransactionTextParser.toParsed(ReceiptParser.answerJson(body), sentence, lists, context)
        }

    /**
     * Sends at most [RuleBatch.MAX_CANDIDATES] candidates (local ids, masked descriptions and counterparties, amounts,
     * types; no Firefly ids, account numbers or notes) and the category/budget names (each capped at 100). Returns an
     * empty list without a request when there is nothing to send or no category and no budget to set.
     */
    override suspend fun suggestRules(
        transactions: List<RuleCandidate>,
        categories: List<String>,
        budgets: List<String>,
    ): List<RuleSuggestion> = withContext(ioDispatcher) {
        val saved = storage { savedConfig() }
        val modelId = saved.modelId ?: throw AiException.NotConfigured()
        val batch = RuleBatch(transactions)
        val categoryChoices = NameChoices(categories)
        val budgetChoices = NameChoices(budgets)
        if (batch.rows.isEmpty() || RuleSuggestionRequests.actionTypes(categoryChoices, budgetChoices).isEmpty()) {
            return@withContext emptyList()
        }
        val body = generateStructured(saved.key, modelId, canListInPrompt = false) { thinking, _ ->
            RuleSuggestionRequests.request(batch, categoryChoices, budgetChoices, thinking)
        }
        RuleSuggestionParser.parse(ReceiptParser.answerJson(body), batch, categoryChoices, budgetChoices)
    }

    /** Sends what [suggestRules] sends; returns an empty list without a request when there is nothing to choose. */
    override suspend fun suggestCategories(
        transactions: List<RuleCandidate>,
        categories: List<String>,
        budgets: List<String>,
    ): List<CategorySuggestion> = withContext(ioDispatcher) {
        val saved = storage { savedConfig() }
        val modelId = saved.modelId ?: throw AiException.NotConfigured()
        val batch = RuleBatch(transactions)
        val categoryChoices = NameChoices(categories)
        val budgetChoices = NameChoices(budgets)
        if (batch.rows.isEmpty() || (categoryChoices.isEmpty && budgetChoices.isEmpty)) return@withContext emptyList()
        val body = generateStructured(saved.key, modelId, canListInPrompt = true) { thinking, inPrompt ->
            CategorySuggestions.request(
                batch,
                if (inPrompt) categoryChoices.listedInPrompt() else categoryChoices,
                if (inPrompt) budgetChoices.listedInPrompt() else budgetChoices,
                thinking,
            )
        }
        CategorySuggestions.parse(ReceiptParser.answerJson(body), batch, categoryChoices, budgetChoices)
    }

    override suspend fun readMailPayments(text: String): List<MailPayment> = withContext(ioDispatcher) {
        val saved = storage { savedConfig() }
        val modelId = saved.modelId ?: throw AiException.NotConfigured()
        val sent = MailPayments.masked(text)
        val body = generateStructured(saved.key, modelId, canListInPrompt = false) { thinking, _ ->
            MailPayments.request(sent, thinking)
        }
        MailPayments.parse(ReceiptParser.answerJson(body), sent)
    }

    /**
     * Function-calling loop (docs: Gemini function calling): sends the trimmed history plus the new message; while the
     * model asks for tools, runs them through [toolbox] (on the caller's dispatcher, the toolbox is main-safe) and
     * sends their results back, at most [ChatRequests.MAX_TOOL_ROUNDS] rounds, then once more with calls forbidden.
     * The model's turns are kept verbatim (thought signatures must go back unchanged); calls in a final answer are
     * dropped from it. An invalid call is repeated [ChatRequests.MAX_BAD_CALL_RETRIES] times, then the model must
     * answer from what it has read. LOW thinking as for the other text features; a 400 naming "thinking" is retried
     * once without it.
     */
    override suspend fun chat(
        history: ChatHistory,
        message: String,
        context: ChatContext,
        toolbox: ChatToolbox,
        onToolCall: (name: String) -> Unit,
    ): ChatAnswer {
        val saved = withContext(ioDispatcher) { storage { savedConfig() } }
        val modelId = saved.modelId ?: throw AiException.NotConfigured()
        val text = ChatRequests.normalizeMessage(message)
        if (text.isEmpty()) throw AiException.Unreadable("empty message")
        if (text.length > ChatRequests.MAX_MESSAGE_LENGTH) throw AiException.Unreadable("message too long")

        val contents = ChatRequests.historyForNextMessage(history.contents).toMutableList()
        contents += ChatRequests.userText(text)
        val used = LinkedHashSet<String>()
        var thinking = GeminiRequests.receiptThinkingLevel(modelId)
        var round = 0
        var badCalls = 0
        while (true) {
            val allowCalls = round < ChatRequests.MAX_TOOL_ROUNDS
            val turn = try {
                withContext(ioDispatcher) {
                    val request = ChatRequests.request(contents, context, toolbox.tools, allowCalls, thinking)
                    ChatRequests.parseTurn(generateContent(saved.key, modelId, request))
                }
            } catch (e: AiException.Server) {
                if (thinking != null && e.code == 400 && e.message?.contains("thinking", ignoreCase = true) == true) {
                    thinking = null
                    continue
                }
                throw e
            }
            if (turn.badCall) {
                badCalls++
                when {
                    badCalls <= ChatRequests.MAX_BAD_CALL_RETRIES -> Unit // the same request again
                    allowCalls -> round = ChatRequests.MAX_TOOL_ROUNDS // answer from what was read so far
                    else -> throw AiException.Unreadable("finishReason ${turn.finishReason}")
                }
                continue
            }
            if (turn.calls.isEmpty() || !allowCalls) {
                if (turn.text.isEmpty()) throw AiException.Unreadable("no text after the tool calls")
                contents += ChatRequests.withoutFunctionCalls(turn.content)
                return ChatAnswer(text = turn.text, history = ChatHistory(contents.toList()), toolsUsed = used.toList())
            }
            contents += turn.content
            val results = turn.calls.map { call ->
                used += call.name
                onToolCall(call.name)
                toolbox.call(call.name, call.args)
            }
            contents += ChatRequests.functionResponses(turn.calls, results)
            round++
        }
    }

    /**
     * generateContent for the text features with the receipt's thinking handling: LOW thinking where
     * [GeminiRequests.receiptThinkingLevel] says so. A 400 naming "thinking" is retried once without thinkingConfig;
     * another 400 is retried once with every name list in the prompt when [canListInPrompt] (schema too complex,
     * docs/PHASE4_NOTES.md F0). Everything else is reported as it is.
     */
    private suspend fun generateStructured(
        key: String,
        modelId: String,
        canListInPrompt: Boolean,
        build: (thinkingLevel: String?, listsInPrompt: Boolean) -> JsonObject,
    ): String {
        var thinking = GeminiRequests.receiptThinkingLevel(modelId)
        var listsInPrompt = false
        while (true) {
            try {
                return generateContent(key, modelId, build(thinking, listsInPrompt))
            } catch (e: AiException.Server) {
                if (e.code != 400) throw e
                when {
                    thinking != null && e.message?.contains("thinking", ignoreCase = true) == true -> thinking = null
                    canListInPrompt && !listsInPrompt -> listsInPrompt = true
                    else -> throw e
                }
            }
        }
    }

    // ---- Key and settings ----

    private class SavedConfig(val key: String, val encryptedKey: String, val modelId: String?)

    /**
     * The saved key (decrypted) and model; [AiException.NotConfigured] when there is no usable key or the AI is not
     * unlocked. Every call that sends anything with the saved key starts here.
     */
    private suspend fun savedConfig(): SavedConfig {
        requireUnlocked()
        val stored = store.data.first()
        val encrypted = stored.encryptedKey ?: throw AiException.NotConfigured()
        val key = runCatching { cipher.decrypt(encrypted) }.getOrNull()
        if (key.isNullOrBlank()) {
            // Keystore key lost (e.g. device credentials reset): forget the unusable ciphertext, so the UI asks again.
            try {
                store.update { if (it.encryptedKey == encrypted) it.copy(encryptedKey = null) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort; NotConfigured below is what matters.
            }
            throw AiException.NotConfigured()
        }
        return SavedConfig(key, encrypted, stored.modelId)
    }

    private suspend fun requireUnlocked() {
        if (!unlocked.first()) throw AiException.NotConfigured()
    }

    /**
     * Trimmed key. Its format is not documented (new AI Studio "auth keys"), so only emptiness and header-safe
     * characters are checked; OkHttp would otherwise throw with the key in the message.
     */
    private fun validKey(apiKey: String): String {
        val key = apiKey.trim()
        if (key.isEmpty() || key.any { it < '!' || it > '~' }) throw AiException.InvalidKey()
        return key
    }

    private fun AiModel.label(): String = displayName.trim().ifEmpty { id }

    /** Runs a local storage or Keystore operation; its failures become [AiException.Storage]. */
    private suspend fun <T> storage(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: AiException) {
        throw e
    } catch (e: Exception) {
        throw AiException.Storage(e)
    }

    // ---- Gemini API ----

    private suspend fun fetchModels(key: String): List<AiModel> {
        val models = mutableListOf<GeminiModelDto>()
        val seenTokens = HashSet<String>()
        var pageToken: String? = null
        var pages = 0
        do {
            val url = modelsUrl().newBuilder()
                .addQueryParameter("pageSize", PAGE_SIZE.toString())
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }
                .build()
            val body = send(key, Request.Builder().url(url).get(), modelId = null)
            val page = decode(ListModelsResponse.serializer(), body)
            models += page.models
            pageToken = page.nextPageToken?.takeIf { it.isNotBlank() && seenTokens.add(it) }
            pages++
        } while (pageToken != null && pages < MAX_PAGES)
        return GeminiModelCatalog.receiptModels(models)
    }

    /** Any 2xx Gemini answer proves the key may run inference on [modelId]; its text does not matter. */
    private suspend fun smokeTest(key: String, modelId: String) {
        val body = generateContent(key, modelId, GeminiRequests.smokeTest())
        decode(GenerateContentResponse.serializer(), body)
    }

    private fun <T> decode(serializer: KSerializer<T>, body: String): T = try {
        GeminiJson.decodeFromString(serializer, body)
    } catch (e: IllegalArgumentException) {
        // SerializationException is an IllegalArgumentException.
        throw AiException.Server(0, "Unexpected response from the Gemini API")
    }

    /** POST models/{id}:generateContent; returns the raw 2xx body. */
    private suspend fun generateContent(key: String, modelId: String, body: JsonObject): String {
        if (!GeminiModelCatalog.MODEL_ID.matches(modelId)) throw AiException.ModelNotFound(modelId)
        // Full URL string: the ':' must stay literal.
        val url = "${baseUrl}models/$modelId:generateContent".toHttpUrl()
        val requestBody = body.toString().encodeToByteArray().toRequestBody(JSON_MEDIA_TYPE)
        return send(key, Request.Builder().url(url).post(requestBody), modelId)
    }

    private fun modelsUrl(): HttpUrl = "${baseUrl}models".toHttpUrl()

    /** Sends with the key header; retries once after a short pause on 503 (model overloaded), maps other errors. */
    private suspend fun send(key: String, builder: Request.Builder, modelId: String?): String {
        val request = builder.header(API_KEY_HEADER, key).build()
        var retried = false
        while (true) {
            val (code, body) = execute(request)
            if (code in 200..299) return body
            if (code == 503 && !retried) {
                retried = true
                delay(retryDelayMillis)
                continue
            }
            throw GeminiErrors.fromHttp(code, body, modelId)
        }
    }

    private suspend fun execute(request: Request): Pair<Int, String> = try {
        client.newCall(request).await().use { response -> response.code to response.body?.string().orEmpty() }
    } catch (e: IOException) {
        throw AiException.Network(e)
    }

    /** Cancelling the coroutine cancels the HTTP call (the scan screen has a cancel button). */
    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { cancel() } }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    // Ignored by a cancelled continuation (cancel() itself ends here with "Canceled").
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    // Closed when the coroutine was cancelled meanwhile, so the connection is not leaked.
                    continuation.resume(response) { _, value, _ -> value.close() }
                }
            },
        )
    }

    companion object {
        /** Model to preselect and to label as recommended in the picker (always first in [listModels] when listed). */
        const val RECOMMENDED_MODEL_ID: String = GeminiModelCatalog.RECOMMENDED_ID

        internal const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/"
        internal const val API_KEY_HEADER = "x-goog-api-key"
        private const val PAGE_SIZE = 1000
        private const val MAX_PAGES = 20
        private const val RETRY_DELAY_MILLIS = 1_000L
        /** Inline request limit is 20 MB including Base64 (+33 %) and prompts; receipts are ~0.3–1.5 MB. */
        private const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()

        internal fun createClient(enableHttpLogging: Boolean): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            // Thinking models can take tens of seconds; the 10 s defaults would end in 499/timeouts.
            .readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            // OkHttp keeps custom headers on redirects (it strips only Authorization), so never follow one.
            .followRedirects(false)
            .followSslRedirects(false)
            .apply {
                if (enableHttpLogging) {
                    addInterceptor(
                        HttpLoggingInterceptor().apply {
                            // Never BODY: the request carries the receipt photo and the response its content.
                            level = HttpLoggingInterceptor.Level.BASIC
                            redactHeader(API_KEY_HEADER)
                        },
                    )
                }
            }
            .build()
    }
}
