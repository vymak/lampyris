package cz.vymak.lampyris.ui.chat

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.ChatContext
import cz.vymak.lampyris.domain.ai.ChatHistory
import cz.vymak.lampyris.domain.ai.ChatToolbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** One bubble of the chat. [toolsUsed]: tool names the AI called for this answer (shown under it). */
data class ChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val toolsUsed: List<String> = emptyList(),
)

data class ChatUiState(
    /** Null until the AI settings are read. */
    val aiReady: Boolean? = null,
    val modelName: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    /** An answer is being prepared. */
    val sending: Boolean = false,
    /** The tool the AI is running right now (progress text), or null. */
    val activeTool: String? = null,
    /** The last message got no answer; [ChatViewModel.retry] sends it again. */
    val error: Throwable? = null,
    /** Ask for the chat consent before the first message. */
    val showConsent: Boolean = false,
) {
    val canSend: Boolean get() = aiReady == true && !sending
}

/**
 * The AI chat: keeps the conversation in memory only (gone when the app process ends or with "Nová konverzace"),
 * asks once for the chat consent ([AiRepository.setChatConsent]) and sends each message with the read-only [toolbox]
 * tools over the app's data (server, offline data or demo).
 *
 * @param mode where the data comes from (told to the model, and the search tool adapts); null when unknown.
 * @param toolbox the read-only tools for the current data source.
 */
class ChatViewModel(
    private val ai: AiRepository,
    private val repository: FireflyRepository,
    private val mode: suspend () -> ConnectionMode?,
    private val toolbox: (mode: ConnectionMode?) -> ChatToolbox,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    /** The message being typed; kept here so it survives tab switches and the app lock. */
    val input = TextFieldState()

    private var history: ChatHistory = ChatHistory.EMPTY
    private var consentGiven = false

    /** The stored chat consent as last read; a change from true to false is a revocation. */
    private var storedConsent: Boolean? = null
    private var nextId = 0L
    private var sendJob: Job? = null
    private var currencyCode: String? = null

    /** Text of the last user message without an answer (failed or waiting for consent). */
    private var pendingText: String? = null

    init {
        viewModelScope.launch {
            ai.settings
                .catch { _state.update { it.copy(aiReady = false) } }
                .collect { settings ->
                    val revoked = storedConsent == true && !settings.chatConsentGiven
                    storedConsent = settings.chatConsentGiven
                    consentGiven = settings.chatConsentGiven
                    // Consent withdrawn in Settings while an answer is coming: stop sending data.
                    if (revoked) cancel()
                    _state.update {
                        it.copy(
                            aiReady = settings.isReady,
                            modelName = settings.modelDisplayName?.takeIf { name -> name.isNotBlank() } ?: settings.modelId,
                        )
                    }
                }
        }
    }

    /** Sends what is typed in [input]. */
    fun sendInput() {
        if (send(input.text.toString())) input.clearText()
    }

    /** Sends [text] (a suggestion chip or the typed message). Returns false when nothing was sent (busy, not ready). */
    fun send(text: String): Boolean {
        val message = text.trim()
        val s = _state.value
        if (message.isEmpty() || !s.canSend) return false
        // A new message after a failed one replaces the unanswered message.
        val messages = if (s.error != null) s.messages.dropLastUnanswered() else s.messages
        _state.update { it.copy(messages = messages + ChatMessage(nextId++, fromUser = true, text = message), error = null) }
        pendingText = message
        if (consentGiven) ask(message) else _state.update { it.copy(showConsent = true) }
        return true
    }

    fun onConsentAgreed() {
        if (!_state.value.showConsent) return
        consentGiven = true
        _state.update { it.copy(showConsent = false) }
        // Best effort: without it the dialog comes again next time.
        viewModelScope.launch { runCatching { ai.setChatConsent(true) } }
        pendingText?.let { ask(it) }
    }

    /** No consent: the message is taken back into the input field. */
    fun onConsentDismissed() {
        if (!_state.value.showConsent) return
        val text = pendingText
        pendingText = null
        _state.update { it.copy(showConsent = false, messages = it.messages.dropLastUnanswered()) }
        if (text != null && input.text.isEmpty()) input.setTextAndPlaceCursorAtEnd(text)
    }

    /** Sends the unanswered message again; asks for the consent first when it was withdrawn meanwhile. */
    fun retry() {
        val text = pendingText ?: return
        if (_state.value.error == null || _state.value.sending) return
        if (!consentGiven) {
            _state.update { it.copy(error = null, showConsent = true) }
            return
        }
        _state.update { it.copy(error = null) }
        ask(text)
    }

    /** Stops waiting for the answer; the message goes back into the input field. */
    fun cancel() {
        if (!_state.value.sending) return
        sendJob?.cancel()
        sendJob = null
        val text = pendingText
        pendingText = null
        _state.update { it.copy(sending = false, activeTool = null, messages = it.messages.dropLastUnanswered()) }
        if (text != null && input.text.isEmpty()) input.setTextAndPlaceCursorAtEnd(text)
    }

    /** "Nová konverzace": forgets everything said so far. */
    fun newConversation() {
        sendJob?.cancel()
        sendJob = null
        pendingText = null
        history = ChatHistory.EMPTY
        _state.update { it.copy(messages = emptyList(), sending = false, activeTool = null, error = null, showConsent = false) }
    }

    private fun ask(text: String) {
        sendJob?.cancel()
        _state.update { it.copy(sending = true, activeTool = null, error = null) }
        sendJob = viewModelScope.launch {
            try {
                val source = runCatching { mode() }.getOrNull()
                val currency = currencyCode ?: runCatching { repository.primaryCurrency().code }.getOrNull()
                    ?.also { currencyCode = it }
                val answer = ai.chat(
                    history = history,
                    message = text,
                    context = ChatContext(
                        today = today(),
                        currencyCode = currency,
                        demo = source == ConnectionMode.DEMO,
                        offline = source == ConnectionMode.LOCAL,
                    ),
                    toolbox = toolbox(source),
                    onToolCall = { name -> _state.update { it.copy(activeTool = name) } },
                )
                history = answer.history
                pendingText = null
                _state.update {
                    it.copy(
                        messages = it.messages + ChatMessage(
                            id = nextId++,
                            fromUser = false,
                            text = answer.text,
                            toolsUsed = answer.toolsUsed,
                        ),
                        sending = false,
                        activeTool = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(sending = false, activeTool = null, error = e) }
            }
        }
    }

    /** Without the last message when it is the user's own (it got no answer). */
    private fun List<ChatMessage>.dropLastUnanswered(): List<ChatMessage> =
        if (lastOrNull()?.fromUser == true) dropLast(1) else this
}
