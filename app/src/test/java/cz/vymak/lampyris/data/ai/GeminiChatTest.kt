package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.ChatContext
import cz.vymak.lampyris.domain.ai.ChatHistory
import cz.vymak.lampyris.domain.ai.ChatTool
import cz.vymak.lampyris.domain.ai.ChatToolbox
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.TimeUnit

/** [GeminiAiRepository.chat] (function-calling loop) against MockWebServer with synthetic Gemini responses. */
class GeminiChatTest {

    private lateinit var server: MockWebServer
    private val store = FakeStore()
    private val cipher = FakeCipher()
    private val unlocked = MutableStateFlow(true)
    private val today = LocalDate.of(2026, 12, 11)
    private val context = ChatContext(today = today, currencyCode = "CZK")

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        store.state.value = StoredAiSettings(encryptedKey = cipher.encrypt(KEY), modelId = MODEL, chatConsentGiven = true)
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

    private fun enqueue(body: String, code: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body))
    }

    private fun take(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS) ?: throw AssertionError("Missing request")

    private fun RecordedRequest.json(): JsonObject = GeminiJson.parseToJsonElement(body.readUtf8()).jsonObject

    private fun JsonObject.contents(): List<JsonObject> = this["contents"]!!.jsonArray.map { it.jsonObject }

    private class RecordingToolbox : ChatToolbox {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        override val tools = listOf(
            ChatTool("get_summary", "Totals", buildJsonObject { put("type", "object") }),
            ChatTool("list_accounts", "Accounts", buildJsonObject { put("type", "object") }),
        )

        override suspend fun call(name: String, args: JsonObject): JsonObject {
            calls += name to args
            return buildJsonObject { put("result", "data of $name") }
        }
    }

    @Test
    fun `the system prompt says where the data is and names no product or server the user may not have`() {
        val prompts = listOf(UiLanguage.CS, UiLanguage.EN).associateWith { language ->
            XmlTexts.withLanguage(language) {
                Triple(
                    ChatRequests.systemPrompt(context),
                    ChatRequests.systemPrompt(context.copy(demo = true)),
                    ChatRequests.systemPrompt(context.copy(offline = true)),
                )
            }
        }
        for ((language, texts) in prompts) {
            val (server, demo, offline) = texts
            for (text in texts.toList()) assertFalse(text.contains("Firefly"), text)
            val phone = if (language == UiLanguage.CS) "jen v tomto telefonu" else "only in this phone"
            assertTrue(offline.contains(phone), offline)
            assertFalse(server.contains(phone) || demo.contains(phone))
            assertFalse(offline.contains("demo") || offline.contains("ukázkov") || offline.contains("server"), offline)
        }
    }

    @Test
    fun `runs the requested tool, sends the model turn back verbatim and returns the final text`() = runTest {
        enqueue(
            """{"candidates":[{"content":{"role":"model","parts":[
              {"functionCall":{"id":"c1","name":"get_summary","args":{"start":"2026-12-01","end":"2026-12-11"}},
               "thoughtSignature":"SIG-1"}]},"finishReason":"STOP"}]}""",
        )
        enqueue("""{"candidates":[{"content":{"role":"model","parts":[{"text":"Utratil jste **1 000 Kč**."}]},"finishReason":"STOP"}]}""")
        val toolbox = RecordingToolbox()
        val progress = mutableListOf<String>()

        val answer = repository().chat(ChatHistory.EMPTY, "  Kolik jsem   utratil? ", context, toolbox) { progress += it }

        assertEquals("Utratil jste **1 000 Kč**.", answer.text)
        assertEquals(listOf("get_summary"), answer.toolsUsed)
        assertEquals(listOf("get_summary"), progress)
        assertEquals("2026-12-01", toolbox.calls.single().second["start"]!!.jsonPrimitive.content)

        val first = take()
        val firstBody = first.body.clone().readUtf8()
        assertEquals("/v1beta/models/$MODEL:generateContent", first.requestUrl!!.encodedPath)
        assertEquals(KEY, first.getHeader("x-goog-api-key"))
        assertFalse(firstBody.contains(KEY), "key in body")
        assertNull(first.requestUrl!!.queryParameter("key"))
        val firstJson = GeminiJson.parseToJsonElement(firstBody).jsonObject
        assertEquals("Kolik jsem utratil?", firstJson.contents().single()["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        val declarations = firstJson["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray
        assertEquals(listOf("get_summary", "list_accounts"), declarations.map { it.jsonObject["name"]!!.jsonPrimitive.content })
        assertTrue(declarations[0].jsonObject.containsKey("parametersJsonSchema"))
        assertEquals("AUTO", firstJson["toolConfig"]!!.jsonObject["functionCallingConfig"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
        assertEquals("false", firstJson["store"]!!.jsonPrimitive.content)
        assertTrue(firstJson["systemInstruction"].toString().contains("2026-12-11"))

        val second = take().json().contents()
        assertEquals(3, second.size)
        // The model turn goes back exactly as received, thought signature included.
        val modelPart = second[1]["parts"]!!.jsonArray[0].jsonObject
        assertEquals("SIG-1", modelPart["thoughtSignature"]!!.jsonPrimitive.content)
        assertEquals("model", second[1]["role"]!!.jsonPrimitive.content)
        val response = second[2]["parts"]!!.jsonArray.single().jsonObject["functionResponse"]!!.jsonObject
        assertEquals("user", second[2]["role"]!!.jsonPrimitive.content)
        assertEquals("c1", response["id"]!!.jsonPrimitive.content)
        assertEquals("get_summary", response["name"]!!.jsonPrimitive.content)
        assertEquals("data of get_summary", response["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)

        // The history holds the whole exchange for the next message.
        assertEquals(4, answer.history.contents.size)
    }

    @Test
    fun `answers parallel calls in one turn, in order, and continues the history`() = runTest {
        enqueue(
            """{"candidates":[{"content":{"role":"model","parts":[
              {"functionCall":{"name":"list_accounts","args":{"type":"asset"}}},
              {"functionCall":{"name":"get_summary","args":{}}}]},"finishReason":"STOP"}]}""",
        )
        enqueue("""{"candidates":[{"content":{"role":"model","parts":[{"text":"Hotovo."}]},"finishReason":"STOP"}]}""")
        enqueue("""{"candidates":[{"content":{"role":"model","parts":[{"text":"Další odpověď."}]},"finishReason":"STOP"}]}""")
        val repository = repository()

        val first = repository.chat(ChatHistory.EMPTY, "Přehled", context, RecordingToolbox())
        val second = repository.chat(first.history, "A dál?", context, RecordingToolbox())

        take()
        val responses = take().json().contents()[2]["parts"]!!.jsonArray.map {
            it.jsonObject["functionResponse"]!!.jsonObject
        }
        assertEquals(listOf("list_accounts", "get_summary"), responses.map { it["name"]!!.jsonPrimitive.content })
        assertFalse(responses[0].containsKey("id"))
        assertEquals(listOf("list_accounts", "get_summary"), first.toolsUsed)

        val third = take().json().contents()
        assertEquals(5, third.size)
        assertEquals("A dál?", third.last()["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("Další odpověď.", second.text)
        assertTrue(second.toolsUsed.isEmpty())
    }

    @Test
    fun `stops offering tools after the round limit and takes the text answer`() = runTest {
        repeat(ChatRequests.MAX_TOOL_ROUNDS) {
            enqueue("""{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"get_summary","args":{}}}]},"finishReason":"STOP"}]}""")
        }
        // The final answer still asks for a tool: the call is not run and not kept in the history.
        enqueue(
            """{"candidates":[{"content":{"role":"model","parts":[{"text":"Konečně."},
              {"functionCall":{"name":"get_summary","args":{}}}]},"finishReason":"STOP"}]}""",
        )
        val toolbox = RecordingToolbox()

        val answer = repository().chat(ChatHistory.EMPTY, "Smyčka", context, toolbox)

        assertEquals("Konečně.", answer.text)
        assertEquals(ChatRequests.MAX_TOOL_ROUNDS, toolbox.calls.size)
        repeat(ChatRequests.MAX_TOOL_ROUNDS) { take() }
        val last = take().json()
        assertEquals("NONE", last["toolConfig"]!!.jsonObject["functionCallingConfig"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
        val finalTurn = answer.history.contents.last()
        assertEquals("model", finalTurn["role"]!!.jsonPrimitive.content)
        assertEquals(listOf("Konečně."), finalTurn["parts"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content })
    }

    @Test
    fun `an invalid function call is asked again, then the model must answer in text`() = runTest {
        val malformed = """{"candidates":[{"content":{"role":"model","parts":[]},"finishReason":"MALFORMED_FUNCTION_CALL"}]}"""
        enqueue(malformed)
        enqueue("""{"candidates":[{"content":{"role":"model","parts":[{"text":"Napodruhé."}]},"finishReason":"STOP"}]}""")
        val first = repository().chat(ChatHistory.EMPTY, "Otázka", context, RecordingToolbox())
        assertEquals("Napodruhé.", first.text)
        // The invalid turn is not part of the conversation.
        assertEquals(2, first.history.contents.size)
        assertEquals(take().json().contents(), take().json().contents())

        enqueue(malformed)
        enqueue(malformed)
        enqueue("""{"candidates":[{"content":{"role":"model","parts":[{"text":"Z toho, co mám."}]},"finishReason":"STOP"}]}""")
        val second = repository().chat(ChatHistory.EMPTY, "Otázka", context, RecordingToolbox())
        assertEquals("Z toho, co mám.", second.text)
        take()
        take()
        val forced = take().json()
        assertEquals("NONE", forced["toolConfig"]!!.jsonObject["functionCallingConfig"]!!.jsonObject["mode"]!!.jsonPrimitive.content)

        enqueue(malformed)
        enqueue(malformed)
        enqueue("""{"candidates":[{"content":{"role":"model","parts":[]},"finishReason":"UNEXPECTED_TOOL_CALL"}]}""")
        expect<AiException.Unreadable> { repository().chat(ChatHistory.EMPTY, "Otázka", context, RecordingToolbox()) }
        assertEquals(8, server.requestCount)
    }

    @Test
    fun `a blocked prompt and an empty answer are errors`() = runTest {
        enqueue("""{"promptFeedback":{"blockReason":"SAFETY"}}""")
        expect<AiException.Blocked> { repository().chat(ChatHistory.EMPTY, "Otázka", context, RecordingToolbox()) }

        enqueue("""{"candidates":[{"content":{"role":"model","parts":[{"text":"…","thought":true}]},"finishReason":"STOP"}]}""")
        expect<AiException.Unreadable> { repository().chat(ChatHistory.EMPTY, "Otázka", context, RecordingToolbox()) }
    }

    @Test
    fun `without a key nothing is sent, and an empty message is refused`() = runTest {
        store.state.value = StoredAiSettings()
        expect<AiException.NotConfigured> { repository().chat(ChatHistory.EMPTY, "Otázka", context, RecordingToolbox()) }

        store.state.value = StoredAiSettings(encryptedKey = cipher.encrypt(KEY), modelId = MODEL)
        expect<AiException.Unreadable> { repository().chat(ChatHistory.EMPTY, "   ", context, RecordingToolbox()) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a 400 about thinking is retried once without thinkingConfig`() = runTest {
        store.state.value = StoredAiSettings(encryptedKey = cipher.encrypt(KEY), modelId = "gemini-3.5-flash")
        enqueue("""{"error":{"code":400,"message":"Thinking level is not supported","status":"INVALID_ARGUMENT"}}""", code = 400)
        enqueue("""{"candidates":[{"content":{"role":"model","parts":[{"text":"OK"}]},"finishReason":"STOP"}]}""")

        val answer = repository().chat(ChatHistory.EMPTY, "Otázka", context, RecordingToolbox())

        assertEquals("OK", answer.text)
        assertTrue(take().json()["generationConfig"]!!.jsonObject.containsKey("thinkingConfig"))
        assertNull(take().json()["generationConfig"])
    }

    @Test
    fun `chat consent is stored and exposed separately`() = runTest {
        store.state.value = StoredAiSettings(encryptedKey = cipher.encrypt(KEY), modelId = MODEL)
        val repository = repository()
        repository.setChatConsent(true)
        assertTrue(store.state.value.chatConsentGiven)
        assertFalse(store.state.value.textEntryConsentGiven)
        repository.removeKey()
        assertFalse(store.state.value.chatConsentGiven)
    }

    @Test
    fun `old exchanges are trimmed at a user message`() {
        val contents = buildList {
            repeat(15) { i ->
                add(ChatRequests.userText("q$i"))
                add(buildJsonObject { put("role", "model"); put("parts", JsonArray(listOf(buildJsonObject { put("text", "a$i") }))) })
                add(ChatRequests.functionResponses(listOf(ChatFunctionCall("get_summary", JsonObject(emptyMap()), null)), listOf(JsonObject(emptyMap()))))
            }
        }
        val trimmed = ChatRequests.trimmed(contents, maxExchanges = 12)
        assertEquals(36, trimmed.size)
        assertTrue(ChatRequests.isUserMessage(trimmed.first()))
        assertEquals("q3", trimmed.first()["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertFalse(ChatRequests.isUserMessage(contents[2]))
    }

    @Test
    fun `the next request keeps one exchange fewer than the limit and full results only of the newest`() {
        val contents = buildList {
            repeat(15) { i ->
                add(ChatRequests.userText("q$i"))
                add(buildJsonObject { put("role", "model"); put("parts", JsonArray(listOf(buildJsonObject { put("text", "call$i") }))) })
                add(
                    ChatRequests.functionResponses(
                        listOf(ChatFunctionCall("get_summary", JsonObject(emptyMap()), "id$i")),
                        listOf(buildJsonObject { put("result", "r$i") }),
                    ),
                )
                add(buildJsonObject { put("role", "model"); put("parts", JsonArray(listOf(buildJsonObject { put("text", "a$i") }))) })
            }
        }

        val history = ChatRequests.historyForNextMessage(contents)

        // With the new message, the request has MAX_EXCHANGES exchanges.
        assertEquals(ChatRequests.MAX_EXCHANGES - 1, history.count { ChatRequests.isUserMessage(it) })
        assertEquals("q4", history.first()["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        val responses = history.filter { !ChatRequests.isUserMessage(it) && it["role"]!!.jsonPrimitive.content == "user" }
            .map { it["parts"]!!.jsonArray.single().jsonObject["functionResponse"]!!.jsonObject }
        val full = ChatRequests.FULL_RESULT_EXCHANGES - 1
        responses.dropLast(full).forEach {
            assertEquals(ChatRequests.OMITTED_RESULT, it["response"])
            assertEquals("get_summary", it["name"]!!.jsonPrimitive.content)
        }
        assertEquals(listOf("r13", "r14"), responses.takeLast(full).map { it["response"]!!.jsonObject["result"]!!.jsonPrimitive.content })
        // Model turns and the earlier calls' ids are kept.
        assertEquals("id4", responses.first()["id"]!!.jsonPrimitive.content)
        assertEquals(contents.subList(contents.size - history.size, contents.size).filter { it["role"]!!.jsonPrimitive.content == "model" },
            history.filter { it["role"]!!.jsonPrimitive.content == "model" })
    }

    @Test
    fun `message normalisation keeps line breaks and collapses spaces`() {
        assertEquals("a b\n\nc", ChatRequests.normalizeMessage("  a \t b \n\n\n\n  c  "))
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

    private class FakeStore : AiSettingsStore {
        val state = MutableStateFlow(StoredAiSettings())
        override val data = state
        override suspend fun update(transform: (StoredAiSettings) -> StoredAiSettings) = state.update(transform)
    }

    private class FakeCipher : AiKeyCipher {
        override fun encrypt(plain: String): String = "enc:" + Base64.getEncoder().encodeToString(plain.reversed().toByteArray())

        override fun decrypt(stored: String): String? = stored.takeIf { it.startsWith("enc:") }
            ?.let { String(Base64.getDecoder().decode(it.removePrefix("enc:"))).reversed() }

        override fun deleteKey() = Unit
    }

    private companion object {
        const val KEY = "AQ.test-key_0123456789"
        const val MODEL = "gemini-3.5-flash-lite"
    }
}
