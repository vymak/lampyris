package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.data.api.Fixtures
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.AiModel
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.ai.TransactionParseContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * [GeminiAiRepository] against MockWebServer with SYNTHETIC fixtures (app/src/test/resources/fixtures/gemini_*.json,
 * shapes from docs/AI_ATTACHMENTS_NOTES.md). Keystore and DataStore are replaced by in-memory fakes.
 */
class GeminiAiRepositoryTest {

    private lateinit var server: MockWebServer
    private val store = FakeStore()
    private val cipher = FakeCipher()
    private val unlocked = MutableStateFlow(true)
    private val today = LocalDate.of(2026, 12, 10)

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun repository() = GeminiAiRepository(
        store = store,
        cipher = cipher,
        unlocked = unlocked,
        clientFactory = { GeminiAiRepository.createClient(enableHttpLogging = false) },
        baseUrl = server.url("/v1beta/"),
        clock = Clock.fixed(today.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC),
        retryDelayMillis = 10,
    )

    private fun enqueue(fixture: String, code: Int = 200) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json; charset=UTF-8")
                .setBody(Fixtures.read(fixture)),
        )
    }

    private fun take(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS) ?: throw AssertionError("Missing request")

    private fun RecordedRequest.json(): JsonObject = GeminiJson.parseToJsonElement(body.readUtf8()).jsonObject

    private fun configured(modelId: String? = RECOMMENDED) {
        store.state.value = StoredAiSettings(
            encryptedKey = cipher.encrypt(KEY),
            modelId = modelId,
            modelDisplayName = modelId?.let { "Gemini 3.5 Flash-Lite" },
            consentGiven = true,
            textEntryConsentGiven = true,
        )
        cipher.encryptCalls = 0
    }

    /** The key travels only in the x-goog-api-key header: never in the URL (no ?key=) and never in the body. */
    private fun assertKeyOnlyInHeader(request: RecordedRequest, bodyText: String = "") {
        assertEquals(KEY, request.getHeader("x-goog-api-key"))
        assertFalse(request.requestUrl.toString().contains(KEY), "key in URL")
        assertNull(request.requestUrl?.queryParameter("key"))
        assertFalse(bodyText.contains(KEY), "key in body")
        assertNull(request.getHeader("Authorization"))
    }

    private inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("Expected ${T::class.java.simpleName}, got $e", e)
        }
        throw AssertionError("Expected ${T::class.java.simpleName}, nothing was thrown")
    }

    // ---- models.list ----

    @Test
    fun `listModels pages through the list, keeps general generateContent models and puts the recommended first`() = runTest {
        enqueue("gemini_models_page1.json")
        enqueue("gemini_models_page2.json")

        val models = repository().listModels("  $KEY\n")

        assertEquals(
            listOf(
                "gemini-3.5-flash-lite", // recommended
                "gemini-3.1-flash-lite", // other stable flash-lite
                "gemini-3.8-flash", "gemini-2.5-flash", "gemini-flash-latest", // stable flash, newest first, alias last
                "gemini-4-hydrogen", // other stable models
                "gemini-3.9-flash-preview", "gemini-exp-1206", // previews and experiments last
            ),
            models.map { it.id },
        )
        assertEquals(GeminiAiRepository.RECOMMENDED_MODEL_ID, models.first().id)
        assertEquals("Gemini 3.5 Flash-Lite", models.first().displayName)
        assertTrue(models.first().supportsThinking)
        assertFalse(models.single { it.id == "gemini-exp-1206" }.supportsThinking)

        val first = take()
        assertEquals("GET", first.method)
        assertEquals("/v1beta/models", first.requestUrl!!.encodedPath)
        assertEquals("1000", first.requestUrl!!.queryParameter("pageSize"))
        assertNull(first.requestUrl!!.queryParameter("pageToken"))
        assertKeyOnlyInHeader(first)
        val second = take()
        assertEquals("1000", second.requestUrl!!.queryParameter("pageSize"))
        assertEquals("page-2-token", second.requestUrl!!.queryParameter("pageToken"))
        assertKeyOnlyInHeader(second)
        assertEquals(2, server.requestCount)
        assertEquals(StoredAiSettings(), store.state.value, "listing models stores nothing")
    }

    @Test
    fun `invalid key maps to InvalidKey and malformed keys are rejected without a request`() = runTest {
        enqueue("gemini_error_api_key_invalid.json", 400)
        expect<AiException.InvalidKey> { repository().listModels(KEY) }
        assertKeyOnlyInHeader(take())

        expect<AiException.InvalidKey> { repository().listModels("   ") }
        expect<AiException.InvalidKey> { repository().listModels("abc\ndef") }
        expect<AiException.InvalidKey> { repository().listModels("klíč-s-diakritikou") }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `403 maps to PermissionDenied and 429 or 402 to QuotaExceeded, with the server message`() = runTest {
        enqueue("gemini_error_permission_denied.json", 403)
        val denied = expect<AiException.PermissionDenied> { repository().listModels(KEY) }
        assertEquals("Your API key was reported as leaked. Please use another API key.", denied.detail)

        enqueue("gemini_error_quota.json", 429)
        val quota = expect<AiException.QuotaExceeded> { repository().listModels(KEY) }
        assertEquals("You exceeded your current quota, please check your plan and billing details.", quota.detail)

        server.enqueue(MockResponse().setResponseCode(402).setBody("""{"error":{"code":402,"status":"RESOURCE_EXHAUSTED"}}"""))
        val prepaid = expect<AiException.QuotaExceeded> { repository().listModels(KEY) }
        assertNull(prepaid.detail)

        enqueue("gemini_error_invalid_argument.json", 400)
        val badRequest = expect<AiException.Server> { repository().listModels(KEY) }
        assertEquals(400, badRequest.code)

        server.enqueue(MockResponse().setResponseCode(500).setBody("<html>oops</html>"))
        assertEquals(500, expect<AiException.Server> { repository().listModels(KEY) }.code)
    }

    @Test
    fun `network failure maps to Network`() = runTest {
        val repository = repository()
        server.shutdown()
        expect<AiException.Network> { repository.listModels(KEY) }
    }

    // ---- saveKey / setModel / removeKey ----

    @Test
    fun `saveKey stores nothing when the smoke test fails`() = runTest {
        enqueue("gemini_error_permission_denied.json", 403)
        expect<AiException.PermissionDenied> { repository().saveKey(KEY, FLASH_LITE) }

        enqueue("gemini_error_not_found.json", 404)
        val notFound = expect<AiException.ModelNotFound> { repository().saveKey(KEY, AiModel("gemini-9-ultra", "Gemini 9")) }
        assertEquals("gemini-9-ultra", notFound.modelId)

        enqueue("gemini_error_api_key_invalid.json", 400)
        expect<AiException.InvalidKey> { repository().saveKey(KEY, FLASH_LITE) }

        // A 200 that is not a Gemini answer (e.g. an intercepting proxy page) does not count as a passed smoke test.
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody("<html>Wi-Fi login</html>"))
        assertEquals(0, expect<AiException.Server> { repository().saveKey(KEY, FLASH_LITE) }.code)

        assertEquals(StoredAiSettings(), store.state.value)
        assertEquals(0, cipher.encryptCalls)
        assertEquals(AiSettings(unlocked = true), repository().settings.first())
    }

    @Test
    fun `saveKey runs a tiny smoke test and then stores the encrypted key and the model`() = runTest {
        enqueue("gemini_smoke_ok.json")

        repository().saveKey(" $KEY \n", FLASH_LITE)

        val request = take()
        val text = request.body.clone().readUtf8()
        assertEquals("POST", request.method)
        assertEquals("/v1beta/models/gemini-3.5-flash-lite:generateContent", request.requestUrl!!.encodedPath)
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        assertKeyOnlyInHeader(request, text)
        val body = request.json()
        assertEquals(setOf("contents", "store"), body.keys)
        assertEquals(false, body["store"]!!.jsonPrimitive.boolean)
        val content = body["contents"]!!.jsonArray.single().jsonObject
        assertEquals("user", content["role"]!!.jsonPrimitive.content)
        assertEquals(GeminiRequests.SMOKE_TEST_PROMPT, content["parts"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)

        val stored = store.state.value
        assertEquals(cipher.encrypt(KEY), stored.encryptedKey)
        assertFalse(stored.encryptedKey!!.contains(KEY), "the key is stored encrypted only")
        assertEquals("gemini-3.5-flash-lite", stored.modelId)
        assertEquals("Gemini 3.5 Flash-Lite", stored.modelDisplayName)
        val settings = repository().settings.first()
        assertEquals(
            AiSettings(hasKey = true, modelId = "gemini-3.5-flash-lite", modelDisplayName = "Gemini 3.5 Flash-Lite", unlocked = true),
            settings,
        )
        assertTrue(settings.isReady)
    }

    @Test
    fun `setModel smoke-tests the new model with the saved key and keeps the key`() = runTest {
        configured()
        val encrypted = store.state.value.encryptedKey
        enqueue("gemini_smoke_ok.json")

        repository().setModel(AiModel("gemini-4-hydrogen", "Gemini 4 Hydrogen"))

        val request = take()
        assertEquals("/v1beta/models/gemini-4-hydrogen:generateContent", request.requestUrl!!.encodedPath)
        assertKeyOnlyInHeader(request, request.body.readUtf8())
        assertEquals("gemini-4-hydrogen", store.state.value.modelId)
        assertEquals("Gemini 4 Hydrogen", store.state.value.modelDisplayName)
        assertEquals(encrypted, store.state.value.encryptedKey)
        assertTrue(store.state.value.consentGiven)

        enqueue("gemini_error_not_found.json", 404)
        expect<AiException.ModelNotFound> { repository().setModel(AiModel("gemini-9-ultra", "Gemini 9")) }
        assertEquals("gemini-4-hydrogen", store.state.value.modelId)
    }

    @Test
    fun `listModelsWithSavedKey uses the saved key`() = runTest {
        configured()
        enqueue("gemini_models_page2.json")
        assertEquals("gemini-3.5-flash-lite", repository().listModelsWithSavedKey().first().id)
        assertKeyOnlyInHeader(take())
    }

    @Test
    fun `removeKey forgets the key, the model and the consent`() = runTest {
        configured()
        repository().removeKey()
        assertEquals(StoredAiSettings(), store.state.value)
        assertTrue(cipher.deleted)
        assertEquals(AiSettings(unlocked = true), repository().settings.first())
    }

    @Test
    fun `a failing local store maps to Storage, not to a Google error`() = runTest {
        val failing = object : AiSettingsStore {
            override val data = MutableStateFlow(StoredAiSettings())
            override suspend fun update(transform: (StoredAiSettings) -> StoredAiSettings) {
                throw IOException("disk full")
            }
        }
        val repository = GeminiAiRepository(
            store = failing,
            cipher = cipher,
            unlocked = unlocked,
            clientFactory = { GeminiAiRepository.createClient(enableHttpLogging = false) },
            baseUrl = server.url("/v1beta/"),
            clock = Clock.fixed(today.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC),
            retryDelayMillis = 10,
        )
        expect<AiException.Storage> { repository.setConsent(true) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `setConsent is stored and exposed`() = runTest {
        repository().setConsent(true)
        assertTrue(repository().settings.first().consentGiven)
        repository().setConsent(false)
        assertFalse(repository().settings.first().consentGiven)
    }

    @Test
    fun `reading shared receipts at once is on by default and stays off across a removed key`() = runTest {
        assertTrue(repository().settings.first().autoExtractShared)
        configured()
        repository().setAutoExtractShared(false)
        assertFalse(repository().settings.first().autoExtractShared)
        // A new key must not quietly turn it back on.
        repository().removeKey()
        assertEquals(StoredAiSettings(autoExtractShared = false), store.state.value)
        assertFalse(repository().settings.first().autoExtractShared)
        repository().setAutoExtractShared(true)
        assertTrue(repository().settings.first().autoExtractShared)
    }

    @Test
    fun `the text-entry consent is separate from the receipt consent`() = runTest {
        repository().setConsent(true)
        assertFalse(repository().settings.first().textEntryConsentGiven, "receipts do not cover sentences")
        repository().setTextEntryConsent(true)
        repository().setConsent(false)
        val settings = repository().settings.first()
        assertFalse(settings.consentGiven)
        assertTrue(settings.textEntryConsentGiven)
        repository().setTextEntryConsent(false)
        assertFalse(repository().settings.first().textEntryConsentGiven)
    }

    @Test
    fun `NotConfigured without a key, without a model or with an undecryptable key`() = runTest {
        expect<AiException.NotConfigured> { repository().scanReceipt(JPEG, emptyList(), "CZK") }
        expect<AiException.NotConfigured> { repository().listModelsWithSavedKey() }
        expect<AiException.NotConfigured> { repository().setModel(FLASH_LITE) }

        configured(modelId = null)
        expect<AiException.NotConfigured> { repository().scanReceipt(JPEG, emptyList(), "CZK") }

        configured()
        store.state.update { it.copy(encryptedKey = "garbage") }
        expect<AiException.NotConfigured> { repository().scanReceipt(JPEG, emptyList(), "CZK") }
        assertNull(store.state.value.encryptedKey, "an unusable ciphertext is forgotten")
        assertFalse(repository().settings.first().hasKey)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `without the purchase nothing goes to Google, but the key can still be removed`() = runTest {
        configured()
        unlocked.value = false
        val settings = repository().settings.first()
        assertTrue(settings.hasKey)
        assertFalse(settings.unlocked)
        assertFalse(settings.isReady)

        expect<AiException.NotConfigured> { repository().scanReceipt(JPEG, emptyList(), "CZK") }
        expect<AiException.NotConfigured> { repository().parseTransaction("káva 85", TransactionParseContext(today, emptyList(), emptyList(), emptyList())) }
        expect<AiException.NotConfigured> { repository().suggestRules(emptyList(), emptyList(), emptyList()) }
        expect<AiException.NotConfigured> { repository().listModels(KEY) }
        expect<AiException.NotConfigured> { repository().listModelsWithSavedKey() }
        expect<AiException.NotConfigured> { repository().saveKey(KEY, FLASH_LITE) }
        expect<AiException.NotConfigured> { repository().setModel(FLASH_LITE) }
        assertEquals(0, server.requestCount)

        repository().removeKey()
        assertNull(store.state.value.encryptedKey)
        assertTrue(cipher.deleted)

        unlocked.value = true
        assertTrue(repository().settings.first().unlocked)
    }

    // ---- scanReceipt ----

    @Test
    fun `scanReceipt sends a PDF as it is with the invoice rule`() = runTest {
        configured()
        enqueue("gemini_receipt_ok.json")

        repository().scanReceipt(PDF, emptyList(), "CZK", mimeType = AiRepository.RECEIPT_PDF)

        val body = take().json()
        val system = body["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(system.contains("U faktury je total částka k úhradě"), system)
        val inline = body["contents"]!!.jsonArray.single().jsonObject["parts"]!!.jsonArray[0].jsonObject["inlineData"]!!.jsonObject
        assertEquals("application/pdf", inline["mimeType"]!!.jsonPrimitive.content)
        assertEquals(Base64.getEncoder().encodeToString(PDF), inline["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an empty PDF is refused with a file message, a photo keeps its own`() = runTest {
        configured()
        val pdf = expect<AiException.Unreadable> {
            repository().scanReceipt(ByteArray(0), emptyList(), "CZK", mimeType = AiRepository.RECEIPT_PDF)
        }
        assertEquals("Soubor je prázdný.", pdf.message)
        val photo = expect<AiException.Unreadable> { repository().scanReceipt(ByteArray(0), emptyList(), "CZK") }
        assertEquals("Fotografie je prázdná.", photo.message)
    }

    @Test
    fun `scanReceipt sends image, prompt and schema and parses amounts as BigDecimal with Czech notes`() = runTest {
        configured()
        enqueue("gemini_receipt_ok.json")

        val scan = repository().scanReceipt(JPEG, listOf("Potraviny", " Restaurace ", "Potraviny", ""), "czk")

        val request = take()
        val text = request.body.clone().readUtf8()
        assertEquals("POST", request.method)
        assertEquals("/v1beta/models/gemini-3.5-flash-lite:generateContent", request.requestUrl!!.encodedPath)
        assertKeyOnlyInHeader(request, text)
        for (forbidden in listOf("temperature", "topP", "topK", "candidateCount", "maxOutputTokens", "thinking", "responseSchema\"")) {
            assertFalse(text.contains(forbidden), "request must not send $forbidden")
        }
        val body = request.json()
        assertEquals(setOf("systemInstruction", "contents", "generationConfig", "store"), body.keys)
        assertEquals(false, body["store"]!!.jsonPrimitive.boolean)
        val system = body["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(system.contains("Zaokrouhlení"))
        assertTrue(system.contains("Neopisuj čísla platebních karet"))
        assertTrue(system.contains("Nákup potravin – Albert"))

        val content = body["contents"]!!.jsonArray.single().jsonObject
        assertEquals("user", content["role"]!!.jsonPrimitive.content)
        val parts = content["parts"]!!.jsonArray
        assertEquals(2, parts.size)
        val inline = parts[0].jsonObject["inlineData"]!!.jsonObject
        assertEquals("image/jpeg", inline["mimeType"]!!.jsonPrimitive.content)
        assertEquals(Base64.getEncoder().encodeToString(JPEG), inline["data"]!!.jsonPrimitive.content)
        val userText = parts[1].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(userText.contains("Dnešní datum: 2026-12-10."), userText)
        assertTrue(userText.contains("Výchozí měna: CZK."), userText)

        val config = body["generationConfig"]!!.jsonObject
        assertEquals(setOf("responseMimeType", "responseJsonSchema"), config.keys)
        assertEquals("application/json", config["responseMimeType"]!!.jsonPrimitive.content)
        val schema = config["responseJsonSchema"]!!.jsonObject
        val category = schema["properties"]!!.jsonObject["category"]!!.jsonObject
        assertEquals(listOf("Potraviny", "Restaurace", "—"), category["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue(JsonPrimitive("category") in schema["required"]!!.jsonArray)
        assertEquals(
            listOf("string", "null"),
            schema["properties"]!!.jsonObject["merchant"]!!.jsonObject["type"]!!.jsonArray.map { it.jsonPrimitive.content },
        )

        assertEquals("Albert", scan.merchant)
        assertEquals(LocalDate.of(2026, 12, 8), scan.date)
        assertEquals(BigDecimal("1275.50"), scan.total)
        assertEquals("CZK", scan.currencyCode)
        assertEquals("Nákup potravin – Albert", scan.description)
        assertEquals("Potraviny", scan.categoryName)
        assertEquals(6, scan.items.size)
        assertEquals("Rohlík tukový", scan.items[0].name)
        assertEquals(0, BigDecimal(2).compareTo(scan.items[0].quantity))
        assertEquals(BigDecimal("7.80"), scan.items[0].amount)
        assertEquals(BigDecimal("0.456"), scan.items[2].quantity)
        assertNull(scan.items[4].quantity)
        assertEquals(BigDecimal("-5.00"), scan.items[4].amount)
        assertEquals(emptyList<String>(), scan.warnings)
        assertEquals(
            listOf(
                "2× Rohlík tukový … 7,80${NBSP}Kč",
                "Mléko polotučné 1,5 % … 24,90${NBSP}Kč",
                "0,456× Banány … 13,63${NBSP}Kč",
                "Víno Rulandské šedé … 1${NBSP}234,50${NBSP}Kč",
                "Sleva Albert karta … -5,00${NBSP}Kč",
                "Zaokrouhlení … -0,33${NBSP}Kč",
            ).joinToString("\n"),
            scan.notes,
        )
    }

    @Test
    fun `without categories the schema has no category and the answer is ignored`() = runTest {
        configured()
        enqueue("gemini_receipt_ok.json")

        val scan = repository().scanReceipt(JPEG, emptyList(), null)

        val body = take().json()
        val schema = body["generationConfig"]!!.jsonObject["responseJsonSchema"]!!.jsonObject
        assertFalse("category" in schema["properties"]!!.jsonObject)
        assertFalse(JsonPrimitive("category") in schema["required"]!!.jsonArray)
        val userText = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[1].jsonObject["text"]!!.jsonPrimitive.content
        assertFalse(userText.contains("Výchozí měna"))
        assertNull(scan.categoryName)
        assertEquals("CZK", scan.currencyCode)
    }

    @Test
    fun `many categories are capped at 100 and listed in the prompt instead of an enum`() = runTest {
        configured()
        enqueue("gemini_receipt_ok.json")
        val categories = (1..120).map { "Kategorie $it" } + "Potraviny"

        repository().scanReceipt(JPEG, categories, "CZK")

        val body = take().json()
        val category = body["generationConfig"]!!.jsonObject["responseJsonSchema"]!!.jsonObject["properties"]!!
            .jsonObject["category"]!!.jsonObject
        assertNull(category["enum"])
        assertEquals(listOf("string", "null"), (category["type"] as JsonArray).map { it.jsonPrimitive.content })
        val userText = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[1].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(userText.contains("\n- Kategorie 100"))
        assertFalse(userText.contains("Kategorie 101"))
    }

    @Test
    fun `dubious values are dropped with Czech warnings and an unknown category is ignored`() = runTest {
        configured()
        enqueue("gemini_receipt_validation.json")

        val scan = repository().scanReceipt(JPEG, listOf("Potraviny", "Restaurace"), "CZK")

        assertEquals("Datart Praha", scan.merchant)
        assertNull(scan.date)
        assertEquals(BigDecimal("999.00"), scan.total)
        assertEquals("EUR", scan.currencyCode)
        assertNull(scan.categoryName, "a category outside the list is dropped")
        assertEquals(
            listOf(
                ReceiptParser.warningDateRange("1.${NBSP}3.${NBSP}2019"),
                ReceiptParser.warningCurrencyDiffers("EUR", "CZK"),
                ReceiptParser.warningSum("798,00${NBSP}EUR", "999,00${NBSP}EUR"),
                ReceiptParser.WARNING_LOW_CONFIDENCE,
            ),
            scan.warnings,
        )
        assertEquals("USB kabel … 199,00${NBSP}EUR\nSluchátka … 599,00${NBSP}EUR", scan.notes)
    }

    @Test
    fun `blocked prompt and blocked answer map to Blocked`() = runTest {
        configured()
        enqueue("gemini_receipt_prompt_blocked.json")
        assertEquals("PROHIBITED_CONTENT", expect<AiException.Blocked> { repository().scanReceipt(JPEG, emptyList(), "CZK") }.reason)
        enqueue("gemini_receipt_spii.json")
        assertEquals("SPII", expect<AiException.Blocked> { repository().scanReceipt(JPEG, emptyList(), "CZK") }.reason)
    }

    @Test
    fun `MAX_TOKENS, invalid JSON and a photo without a receipt map to Unreadable`() = runTest {
        configured()
        enqueue("gemini_receipt_max_tokens.json")
        assertEquals(
            ReceiptParser.UNREADABLE_TRUNCATED,
            expect<AiException.Unreadable> { repository().scanReceipt(JPEG, emptyList(), "CZK") }.message,
        )
        enqueue("gemini_receipt_invalid_json.json")
        assertEquals(
            ReceiptParser.UNREADABLE_FORMAT,
            expect<AiException.Unreadable> { repository().scanReceipt(JPEG, emptyList(), "CZK") }.message,
        )
        enqueue("gemini_receipt_not_receipt.json")
        assertEquals(
            ReceiptParser.UNREADABLE_NOT_RECEIPT,
            expect<AiException.Unreadable> { repository().scanReceipt(JPEG, listOf("Potraviny"), "CZK") }.message,
        )
        expect<AiException.Unreadable> { repository().scanReceipt(ByteArray(0), emptyList(), "CZK") }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `503 is retried once, then reported`() = runTest {
        configured()
        enqueue("gemini_error_unavailable.json", 503)
        enqueue("gemini_receipt_ok.json")
        assertEquals(BigDecimal("1275.50"), repository().scanReceipt(JPEG, emptyList(), "CZK").total)
        assertEquals(2, server.requestCount)

        enqueue("gemini_error_unavailable.json", 503)
        enqueue("gemini_error_unavailable.json", 503)
        val error = expect<AiException.Server> { repository().scanReceipt(JPEG, emptyList(), "CZK") }
        assertEquals(503, error.code)
        assertEquals("The model is overloaded. Please try again later.", error.message)
        assertEquals(4, server.requestCount)

        enqueue("gemini_error_quota.json", 429)
        expect<AiException.QuotaExceeded> { repository().scanReceipt(JPEG, emptyList(), "CZK") }
        assertEquals(5, server.requestCount, "429 is not retried automatically")
    }

    @Test
    fun `thinking level is LOW for Gemini 4 and non-Lite Gemini 3, omitted for Flash-Lite, 2_5 and unknown ids`() {
        assertEquals("LOW", GeminiRequests.receiptThinkingLevel("gemini-4-hydrogen"))
        assertEquals("LOW", GeminiRequests.receiptThinkingLevel("gemini-4-neon"))
        assertEquals("LOW", GeminiRequests.receiptThinkingLevel("gemini-3.8-flash"))
        assertNull(GeminiRequests.receiptThinkingLevel("gemini-3.5-flash-lite"))
        assertNull(GeminiRequests.receiptThinkingLevel("gemini-3.1-flash-lite"))
        assertNull(GeminiRequests.receiptThinkingLevel("gemini-2.5-flash-lite"))
        assertNull(GeminiRequests.receiptThinkingLevel("gemini-flash-latest"))
    }

    @Test
    fun `Hydrogen is asked with LOW thinking and retried once without it when the level is rejected`() = runTest {
        configured(modelId = "gemini-4-hydrogen")
        enqueue("gemini_receipt_ok.json")
        repository().scanReceipt(JPEG, emptyList(), "CZK")
        val config = take().json()["generationConfig"]!!.jsonObject
        assertEquals("LOW", config["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)

        server.enqueue(
            MockResponse().setResponseCode(400).setBody(
                """{"error":{"code":400,"message":"Thinking level LOW is not supported for this model.","status":"INVALID_ARGUMENT"}}""",
            ),
        )
        enqueue("gemini_receipt_ok.json")
        assertEquals(BigDecimal("1275.50"), repository().scanReceipt(JPEG, emptyList(), "CZK").total)
        assertTrue(take().json()["generationConfig"]!!.jsonObject.containsKey("thinkingConfig"))
        assertFalse(take().json()["generationConfig"]!!.jsonObject.containsKey("thinkingConfig"))

        // Any other 400 is reported as it is, without a retry.
        enqueue("gemini_error_invalid_argument.json", 400)
        assertEquals(400, expect<AiException.Server> { repository().scanReceipt(JPEG, emptyList(), "CZK") }.code)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `a model id that is not a plain path segment is never put into the URL`() = runTest {
        configured(modelId = "../models/x?key=1")
        expect<AiException.ModelNotFound> { repository().scanReceipt(JPEG, emptyList(), "CZK") }
        assertEquals(0, server.requestCount)
    }

    private class FakeStore : AiSettingsStore {
        val state = MutableStateFlow(StoredAiSettings())
        override val data = state
        override suspend fun update(transform: (StoredAiSettings) -> StoredAiSettings) = state.update(transform)
    }

    /** Reversible stand-in for the Keystore cipher; "garbage" cannot be decrypted. */
    private class FakeCipher : AiKeyCipher {
        var encryptCalls = 0
        var deleted = false
        override fun encrypt(plain: String): String {
            encryptCalls++
            return "enc:" + Base64.getEncoder().encodeToString(plain.reversed().toByteArray())
        }

        override fun decrypt(stored: String): String? = stored.takeIf { it.startsWith("enc:") }
            ?.let { String(Base64.getDecoder().decode(it.removePrefix("enc:"))).reversed() }

        override fun deleteKey() {
            deleted = true
        }
    }

    private companion object {
        const val KEY = "AQ.test-key_0123456789"
        const val RECOMMENDED = "gemini-3.5-flash-lite"
        const val NBSP = ' '
        val FLASH_LITE = AiModel("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", supportsThinking = true)

        /** Bytes whose Base64 contains '+' and '/' and would be wrapped by a MIME encoder. */
        val JPEG = ByteArray(200) { (it * 37 + 251).toByte() }
        val PDF = "%PDF-1.4 sample".toByteArray()
    }
}
