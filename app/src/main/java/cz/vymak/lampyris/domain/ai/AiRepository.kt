package cz.vymak.lampyris.domain.ai

import kotlinx.coroutines.flow.Flow
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/*
 * AI features through the Google Gemini API with the user's own Google AI Studio key (phase 3).
 * Independent of the Firefly III connection: works in SERVER and DEMO mode. Spec: docs/AI_ATTACHMENTS_NOTES.md.
 */

/**
 * A model the user can pick (generateContent with image input). [id] is without the "models/" prefix.
 * [description] is Google's own (English) text and is not shown in the Czech UI. [recommended]: the model Google
 * recommends for structured extraction (the picker's "Doporučeno" badge); [paidTierOnly]: not on the free tier;
 * [preview]: a preview or experimental model.
 */
data class AiModel(
    val id: String,
    val displayName: String,
    val description: String? = null,
    val supportsThinking: Boolean = false,
    val recommended: Boolean = false,
    val paidTierOnly: Boolean = false,
    val preview: Boolean = false,
)

/** What the UI may know about the AI setup. The key itself is never exposed after it was saved. */
data class AiSettings(
    val hasKey: Boolean = false,
    val modelId: String? = null,
    val modelDisplayName: String? = null,
    /** The user confirmed that receipt photos are sent to Google (shown once before the first scan). */
    val consentGiven: Boolean = false,
    /**
     * The user confirmed, separately from receipts, that a typed or dictated sentence ("Zadat větou") is sent to Google
     * with the names of their own accounts, categories and budgets, and that the phone's speech recognizer may send
     * the audio to its servers (docs/PHASE4_NOTES.md F3/F4; shown once before the first sentence or dictation).
     */
    val textEntryConsentGiven: Boolean = false,
    /**
     * The user confirmed, separately from the other features, that chat questions and the data the AI reads to answer
     * them (account names and balances, transactions, categories, budgets, ...) are sent to Google (shown once before
     * the first chat message).
     */
    val chatConsentGiven: Boolean = false,
    /**
     * The user confirmed that "Doplnit přes AI" in the statement import sends the texts and amounts of the imported
     * rows and the names of the user's categories and budgets to Google (shown once before the first use).
     */
    val importConsentGiven: Boolean = false,
    /**
     * The user confirmed that the text of payment e-mails picked by a "Jiná banka (přes AI)" rule is sent to Google on
     * every sync. Without it such e-mails are not read.
     */
    val mailConsentGiven: Boolean = false,
    /**
     * A receipt photo or PDF shared to the app from another app is read by the AI at once (with [consentGiven], else
     * after asking for it). Off: the shared file is only attached and the user taps "Vytěžit" to send it, so no other
     * app can make the app send a file to Google by sharing it.
     */
    val autoExtractShared: Boolean = true,
    /**
     * The AI features are unlocked by the one-time purchase on Google Play ([cz.vymak.lampyris.billing.PlusUnlock]).
     * Without it no AI feature is offered, even with a saved key.
     */
    val unlocked: Boolean = false,
) {
    val isReady: Boolean get() = unlocked && hasKey && modelId != null
}

data class ReceiptItem(
    val name: String,
    val quantity: BigDecimal? = null,
    /** Line total in the receipt currency (can be negative for discounts). */
    val amount: BigDecimal? = null,
)

/** Result of reading a receipt photo. Every field may be missing; the user reviews it before saving. */
data class ReceiptScan(
    val merchant: String?,
    val date: LocalDate?,
    val total: BigDecimal?,
    /** ISO 4217 code, e.g. "CZK". */
    val currencyCode: String?,
    val items: List<ReceiptItem>,
    /** Short Czech description for the transaction, e.g. "Nákup potravin". */
    val description: String?,
    /** One of the category names passed to [AiRepository.scanReceipt], or null. */
    val categoryName: String?,
    /** Items formatted for the transaction notes (one line per item, Czech number format). */
    val notes: String?,
    /** Warnings from validation, e.g. "Součet položek nesouhlasí s celkovou částkou." (Czech, for the UI). */
    val warnings: List<String> = emptyList(),
)

/** What the app knows about the user's data when a sentence is turned into a transaction (names only). */
data class TransactionParseContext(
    /** "Today" in the device zone; relative words (včera, minulý pátek) are resolved against it. */
    val today: LocalDate,
    /** Names of the user's asset and liability accounts the sentence may mention ("z karty", "z hotovosti"). */
    val accounts: List<String>,
    val categories: List<String>,
    val budgets: List<String>,
    /** Account used when the sentence names none. */
    val defaultAccount: String? = null,
    /** Primary currency code, e.g. "CZK". */
    val currencyCode: String? = null,
)

/** A transaction draft read from a sentence. Every field may be missing; the user reviews it in the editor. */
data class ParsedTransaction(
    /** "withdrawal", "deposit" or "transfer"; null when unclear. */
    val type: String?,
    val amount: BigDecimal?,
    /**
     * ISO 4217 code when the sentence names the currency explicitly ("20 eur" → "EUR"), else null (= the account's
     * currency). The editor compares it with the chosen account's currency (docs/PHASE4_NOTES.md F1.5 #10).
     */
    val currencyCode: String? = null,
    val date: LocalDate?,
    val description: String?,
    /** One of [TransactionParseContext.accounts] or null. */
    val sourceAccount: String?,
    /** One of [TransactionParseContext.accounts] (transfer target) or null. */
    val destinationAccount: String?,
    /** Merchant / payer as said ("benzinka", "zaměstnavatel"), free text. */
    val counterparty: String?,
    /** One of the given categories or null. */
    val category: String?,
    /** One of the given budgets or null. */
    val budget: String?,
    val tags: List<String> = emptyList(),
    /** Czech notes for the UI, e.g. "Nepodařilo se určit účet." */
    val warnings: List<String> = emptyList(),
)

/** One uncategorised transaction sent for rule suggestions (minimised: no account numbers, no notes). */
data class RuleCandidate(
    /** Transaction group id, used only to point back to examples. */
    val id: String,
    val description: String,
    val counterparty: String?,
    val amount: BigDecimal,
    /** "withdrawal", "deposit" or "transfer". */
    val type: String,
)

/** A rule proposed by the AI: one trigger and one action from a safe subset of Firefly III keys. */
data class RuleSuggestion(
    val title: String,
    /** One of: description_contains, description_starts, description_is, destination_account_is,
     *  destination_account_contains, source_account_is, source_account_contains, amount_less, amount_more,
     *  transaction_type. */
    val triggerType: String,
    val triggerValue: String,
    /** One of: set_category, set_budget, add_tag, set_description. */
    val actionType: String,
    /** For set_category / set_budget an EXISTING name from the lists sent. */
    val actionValue: String,
    /** Ids of [RuleCandidate]s this rule would match. */
    val exampleIds: List<String>,
    /** 0..1. */
    val confidence: Double,
)

/** The AI's choice for an imported row ([id] = the candidate's): names from the lists sent, at least one of them. */
data class CategorySuggestion(val id: String, val category: String?, val budget: String?)

/** A card payment read from the text of a bank's e-mail. */
data class MailPayment(
    /** At the merchant, positive. */
    val amount: BigDecimal,
    val currency: String,
    /** Taken from the account, when the e-mail gives it in another currency. */
    val accountAmount: BigDecimal?,
    val accountCurrency: String?,
    val date: LocalDate?,
    val time: LocalTime?,
    val merchant: String?,
)

sealed class AiException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** No key or no model saved yet, or the AI features are not unlocked ([AiSettings.unlocked]). */
    class NotConfigured : AiException("AI not configured")
    /** 400 API_KEY_INVALID. */
    class InvalidKey : AiException("invalid API key")
    /** 403: blocked/leaked/restricted key, project not verified, billing. [detail] = server message. */
    class PermissionDenied(val detail: String?) : AiException(detail ?: "permission denied")
    /** 429 RESOURCE_EXHAUSTED (free tier quota) or 402. */
    class QuotaExceeded(val detail: String?) : AiException(detail ?: "quota exceeded")
    /** 404: the model does not exist (any more). */
    class ModelNotFound(val modelId: String) : AiException("model not found: $modelId")
    /** The answer was blocked (promptFeedback.blockReason or finishReason SAFETY/SPII/...). */
    class Blocked(val reason: String) : AiException("blocked: $reason")
    /** The model answered with something that is not a usable receipt (no JSON, nothing recognised). */
    class Unreadable(detail: String) : AiException(detail)
    class Network(cause: Throwable) : AiException(cause.message ?: "network", cause)
    /** Any other HTTP status or an answer that is not a Gemini response (code 0). [detail] = server message. */
    class Server(val code: Int, val detail: String?) : AiException(detail ?: "HTTP $code")
    /** Reading or writing the AI settings on this device (DataStore, Keystore) failed; not a Google error. */
    class Storage(cause: Throwable) : AiException("local storage failed (${cause.javaClass.simpleName})", cause)
}

/**
 * Implemented by [cz.vymak.lampyris.data.ai.GeminiAiRepository]. All functions are main-safe and throw
 * [AiException]. The key is stored encrypted (Android Keystore) and never returned.
 */
interface AiRepository {
    val settings: Flow<AiSettings>

    /** Validates [apiKey] (models.list) and returns the models usable for receipts, recommended first. */
    suspend fun listModels(apiKey: String): List<AiModel>

    /** Models for the saved key (to change the model later). */
    suspend fun listModelsWithSavedKey(): List<AiModel>

    /**
     * Runs a tiny generateContent smoke test with [apiKey] and [model]; only when it succeeds, stores the key
     * (encrypted) and the model. Throws on failure and stores nothing.
     */
    suspend fun saveKey(apiKey: String, model: AiModel)

    /** Switches the model for the saved key (smoke test first). */
    suspend fun setModel(model: AiModel)

    /** Forgets the key, the model and the consents; [AiSettings.autoExtractShared] stays as the user set it. */
    suspend fun removeKey()

    /** Consent for receipt photos ([AiSettings.consentGiven]). */
    suspend fun setConsent(given: Boolean)

    /** Consent for sentence and voice entry ([AiSettings.textEntryConsentGiven]); independent of the receipt one. */
    suspend fun setTextEntryConsent(given: Boolean)

    /** Consent for the chat ([AiSettings.chatConsentGiven]); independent of the other consents. */
    suspend fun setChatConsent(given: Boolean)

    /** Consent for the categories in the statement import ([AiSettings.importConsentGiven]). */
    suspend fun setImportConsent(given: Boolean)

    /** Consent for reading payment e-mails ([AiSettings.mailConsentGiven]). */
    suspend fun setMailConsent(given: Boolean)

    /** Whether a shared receipt or PDF is read at once ([AiSettings.autoExtractShared]). */
    suspend fun setAutoExtractShared(enabled: Boolean)

    /**
     * Reads a receipt or an invoice: a photo (JPEG bytes, already downscaled to ~1600 px) or a PDF, as [mimeType]
     * says ([RECEIPT_JPEG] or [RECEIPT_PDF]). [categories] are the user's category names the model may choose from
     * (may be empty). [preferredCurrency] is the account currency hint.
     */
    suspend fun scanReceipt(
        document: ByteArray,
        categories: List<String>,
        preferredCurrency: String?,
        mimeType: String = RECEIPT_JPEG,
    ): ReceiptScan

    companion object {
        const val RECEIPT_JPEG: String = "image/jpeg"
        const val RECEIPT_PDF: String = "application/pdf"

        /** The most transactions of one [suggestCategories] call. */
        const val MAX_CATEGORY_ROWS: Int = 100
    }

    /**
     * Turns a Czech sentence ("včera benzín 1 250 z karty") into a transaction draft (phase 4). Sends only the
     * sentence and the names in [context]. Names in the result are always from the context lists or null.
     */
    suspend fun parseTransaction(text: String, context: TransactionParseContext): ParsedTransaction

    /**
     * Proposes Firefly III rules for uncategorised transactions (phase 4). [categories]/[budgets] are the only
     * values allowed in set_category/set_budget actions. Invalid proposals are dropped, never returned.
     */
    suspend fun suggestRules(
        transactions: List<RuleCandidate>,
        categories: List<String>,
        budgets: List<String>,
    ): List<RuleSuggestion>

    /**
     * Chooses a category and (for expenses) a budget for each transaction from the user's own names. At most
     * [MAX_CATEGORY_ROWS] transactions per call; those without a usable answer are left out.
     */
    suspend fun suggestCategories(
        transactions: List<RuleCandidate>,
        categories: List<String>,
        budgets: List<String>,
    ): List<CategorySuggestion>

    /** Reads every completed card payment in the text of a bank's e-mail (account numbers are masked first). */
    suspend fun readMailPayments(text: String): List<MailPayment>

    /**
     * Sends [message] after [history] and lets the model call the read-only [toolbox] tools (several rounds, at most
     * a fixed number) until it answers in text. Only the message, the tool declarations, [context] and the tool
     * results go to Google. Throws [AiException] (also when the model gives no usable answer).
     */
    suspend fun chat(
        history: ChatHistory,
        message: String,
        context: ChatContext,
        toolbox: ChatToolbox,
        /** Called with a tool's name right before the app runs it (progress in the UI); on the caller's dispatcher. */
        onToolCall: (name: String) -> Unit = {},
    ): ChatAnswer
}
