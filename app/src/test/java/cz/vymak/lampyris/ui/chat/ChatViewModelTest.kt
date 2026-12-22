package cz.vymak.lampyris.ui.chat

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.ai.ChatAnswer
import cz.vymak.lampyris.domain.ai.ChatContext
import cz.vymak.lampyris.domain.ai.ChatHistory
import cz.vymak.lampyris.domain.ai.ChatTool
import cz.vymak.lampyris.domain.ai.ChatToolbox
import cz.vymak.lampyris.domain.model.Currency
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.time.LocalDate

private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private class FakeFirefly : FireflyRepository by unsupported<FireflyRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
    override suspend fun primaryCurrency(): Currency = Currency(id = "1", code = "CZK", symbol = "Kč")
}

private object NoTools : ChatToolbox {
    override val tools: List<ChatTool> = emptyList()
    override suspend fun call(name: String, args: JsonObject): JsonObject = JsonObject(emptyMap())
}

private class FakeAi(consent: Boolean) : AiRepository by unsupported<AiRepository>() {
    val state = MutableStateFlow(
        AiSettings(hasKey = true, modelId = "gemini", modelDisplayName = "Gemini", chatConsentGiven = consent, unlocked = true),
    )
    override val settings = state
    val messages = mutableListOf<Pair<String, ChatHistory>>()
    val contexts = mutableListOf<ChatContext>()
    var error: Exception? = null
    var gate: CompletableDeferred<Unit>? = null
    val returnedHistory = ChatHistory(listOf(JsonObject(emptyMap())))

    override suspend fun setChatConsent(given: Boolean) {
        state.update { it.copy(chatConsentGiven = given) }
    }

    override suspend fun chat(
        history: ChatHistory,
        message: String,
        context: ChatContext,
        toolbox: ChatToolbox,
        onToolCall: (name: String) -> Unit,
    ): ChatAnswer {
        messages += message to history
        contexts += context
        onToolCall("get_summary")
        gate?.await()
        error?.let { throw it }
        return ChatAnswer(text = "Odpověď na $message", history = returnedHistory, toolsUsed = listOf("get_summary"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private val today = LocalDate.of(2026, 12, 11)

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(ai: FakeAi, mode: ConnectionMode? = ConnectionMode.SERVER) = ChatViewModel(
        ai = ai,
        repository = FakeFirefly(),
        mode = { mode },
        toolbox = { NoTools },
        today = { today },
    )

    @Test
    fun `asks for consent once, then sends the typed message with the context`() = runTest {
        val ai = FakeAi(consent = false)
        val vm = viewModel(ai, mode = ConnectionMode.DEMO)
        vm.input.setTextAndPlaceCursorAtEnd("Kolik jsem utratil?")

        vm.sendInput()

        assertTrue(vm.state.value.showConsent)
        assertTrue(ai.messages.isEmpty())
        assertEquals("", vm.input.text.toString())

        vm.onConsentAgreed()

        assertTrue(ai.state.value.chatConsentGiven)
        assertEquals("Kolik jsem utratil?", ai.messages.single().first)
        assertSame(ChatHistory.EMPTY, ai.messages.single().second)
        assertEquals(ChatContext(today = today, currencyCode = "CZK", demo = true), ai.contexts.single())
        val messages = vm.state.value.messages
        assertEquals(listOf(true, false), messages.map { it.fromUser })
        assertEquals("Odpověď na Kolik jsem utratil?", messages[1].text)
        assertEquals(listOf("get_summary"), messages[1].toolsUsed)
        assertFalse(vm.state.value.sending)

        // The next message continues the returned history, without asking again.
        vm.send("A loni?")
        assertFalse(vm.state.value.showConsent)
        assertSame(ai.returnedHistory, ai.messages.last().second)
    }

    @Test
    fun `the model is told where the data comes from`() = runTest {
        for (mode in listOf(ConnectionMode.SERVER, ConnectionMode.DEMO, ConnectionMode.LOCAL, null)) {
            val ai = FakeAi(consent = true)
            viewModel(ai, mode).send("Kolik?")
            val context = ai.contexts.single()
            assertEquals(mode == ConnectionMode.DEMO, context.demo, "$mode")
            assertEquals(mode == ConnectionMode.LOCAL, context.offline, "$mode")
        }
    }

    @Test
    fun `declining the consent puts the message back into the input`() = runTest {
        val vm = viewModel(FakeAi(consent = false))
        vm.input.setTextAndPlaceCursorAtEnd("Otázka")
        vm.sendInput()

        vm.onConsentDismissed()

        assertFalse(vm.state.value.showConsent)
        assertTrue(vm.state.value.messages.isEmpty())
        assertEquals("Otázka", vm.input.text.toString())
    }

    @Test
    fun `shows the running tool, and a failure can be retried`() = runTest {
        val ai = FakeAi(consent = true).apply { gate = CompletableDeferred() }
        val vm = viewModel(ai)

        vm.send("Otázka")
        assertTrue(vm.state.value.sending)
        assertEquals("get_summary", vm.state.value.activeTool)
        assertFalse(vm.state.value.canSend)

        ai.error = AiException.Network(java.io.IOException("offline"))
        ai.gate!!.complete(Unit)
        assertInstanceOf(AiException.Network::class.java, vm.state.value.error)
        assertEquals(1, vm.state.value.messages.size)

        ai.error = null
        vm.retry()
        assertNull(vm.state.value.error)
        assertEquals(listOf("Otázka", "Otázka"), ai.messages.map { it.first })
        assertEquals(2, vm.state.value.messages.size)
    }

    @Test
    fun `retry asks for the consent again when it was withdrawn after the failure`() = runTest {
        val ai = FakeAi(consent = true).apply { error = IllegalStateException("boom") }
        val vm = viewModel(ai)
        vm.send("Otázka")
        assertEquals(1, ai.messages.size)
        ai.error = null

        ai.state.update { it.copy(chatConsentGiven = false) }
        vm.retry()

        assertTrue(vm.state.value.showConsent)
        assertNull(vm.state.value.error)
        assertEquals(1, ai.messages.size)

        vm.onConsentAgreed()
        assertEquals(listOf("Otázka", "Otázka"), ai.messages.map { it.first })
        assertEquals(2, vm.state.value.messages.size)
    }

    @Test
    fun `withdrawing the consent while an answer is coming stops it`() = runTest {
        val ai = FakeAi(consent = true).apply { gate = CompletableDeferred() }
        val vm = viewModel(ai)
        vm.send("Otázka")
        assertTrue(vm.state.value.sending)

        ai.state.update { it.copy(chatConsentGiven = false) }

        assertFalse(vm.state.value.sending)
        assertTrue(vm.state.value.messages.isEmpty())
        assertEquals("Otázka", vm.input.text.toString())
        ai.gate!!.complete(Unit)
        assertTrue(vm.state.value.messages.isEmpty())
    }

    @Test
    fun `a new message after a failure replaces the unanswered one`() = runTest {
        val ai = FakeAi(consent = true).apply { error = IllegalStateException("boom") }
        val vm = viewModel(ai)
        vm.send("První")
        ai.error = null

        vm.send("Druhá")

        assertEquals(listOf("Druhá", "Odpověď na Druhá"), vm.state.value.messages.map { it.text })
    }

    @Test
    fun `stop takes the message back, and a new conversation forgets everything`() = runTest {
        val ai = FakeAi(consent = true).apply { gate = CompletableDeferred() }
        val vm = viewModel(ai)
        vm.send("Dlouhá otázka")

        vm.cancel()

        assertFalse(vm.state.value.sending)
        assertTrue(vm.state.value.messages.isEmpty())
        assertEquals("Dlouhá otázka", vm.input.text.toString())

        ai.gate = null
        vm.send("Otázka")
        assertEquals(2, vm.state.value.messages.size)
        vm.newConversation()
        assertTrue(vm.state.value.messages.isEmpty())
        vm.send("Znovu")
        assertSame(ChatHistory.EMPTY, ai.messages.last().second)
    }

    @Test
    fun `nothing is sent while the AI is not set up`() = runTest {
        val ai = FakeAi(consent = true)
        ai.state.value = AiSettings()
        val vm = viewModel(ai)

        assertFalse(vm.send("Otázka"))
        assertEquals(false, vm.state.value.aiReady)
        assertTrue(ai.messages.isEmpty())
    }
}
