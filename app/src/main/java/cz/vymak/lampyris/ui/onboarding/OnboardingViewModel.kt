package cz.vymak.lampyris.ui.onboarding

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.data.settings.CustomHeaders
import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.domain.ConnectionTester
import cz.vymak.lampyris.domain.HttpHeader
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The two parts of the first screen. */
enum class OnboardingStep {
    /** How to use the app: with a server, only in the phone, or the demo. */
    CHOICE,

    /** The form that connects a server. */
    SERVER,
}

/**
 * State of the onboarding form. The token lives only in memory (never in saved state, never logged: [toString] is
 * redacted).
 */
data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.CHOICE,
    val url: String = "",
    val token: String = "",
    /** Set after the first "Připojit" press; from then on invalid fields show their errors. */
    val submitted: Boolean = false,
    val connecting: Boolean = false,
    val enablingDemo: Boolean = false,
    /** Failure of the last connection attempt (or of switching to demo). */
    val error: Throwable? = null,
    /** The connection (or demo mode) is saved; the form stays disabled while the app leaves onboarding. */
    val finished: Boolean = false,
    /** One-shot: the screen calls onConnected and then [OnboardingViewModel.navigationHandled]. */
    val navigateNext: Boolean = false,
    /**
     * One-shot: the server is in the local network and Android 17 needs ACCESS_LOCAL_NETWORK first; the screen shows
     * the system dialog, calls [OnboardingViewModel.localNetworkPermissionRequested] and later delivers the answer to
     * [OnboardingViewModel.onLocalNetworkPermissionResult].
     */
    val requestLocalNetworkPermission: Boolean = false,
    /** The connection waits for the answer of the local network permission dialog ([connecting] stays true). */
    val awaitingLocalNetworkPermission: Boolean = false,
    /** The user denied the local network permission for a local server: the screen explains it and offers settings. */
    val localNetworkDenied: Boolean = false,
    /** Extra HTTP headers for a proxy in front of the server, as typed (blank rows are ignored). Memory only. */
    val headers: List<HttpHeader> = emptyList(),
) {
    val busy: Boolean get() = connecting || enablingDemo || finished

    /** Problems of the header rows by index ([CustomHeaders.problems]). */
    val headerProblems: Map<Int, CustomHeaders.Problem> get() = CustomHeaders.problems(headers)

    /** Normalized server URL, or null while the input is not a usable http(s) address. */
    val normalizedUrl: String? get() = ServerUrl.normalize(url)

    val showUrlError: Boolean get() = submitted && (url.isBlank() || normalizedUrl == null)
    val showTokenError: Boolean get() = submitted && sanitizeToken(token).isEmpty()

    override fun toString(): String =
        "OnboardingUiState(step=$step, url=$url, token=<${if (token.isEmpty()) "empty" else "redacted"}>, submitted=$submitted, " +
            "connecting=$connecting, enablingDemo=$enablingDemo, error=${error?.javaClass?.simpleName}, " +
            "finished=$finished, awaitingLocalNetworkPermission=$awaitingLocalNetworkPermission, " +
            "localNetworkDenied=$localNetworkDenied, headers=${headers.size})"
}

/**
 * [needsLocalNetworkPermission] tells whether connecting to a normalized server URL first needs the Android 17 local
 * network permission (the screen passes `needsLocalNetworkPermissionResolved` from ui/permissions).
 */
class OnboardingViewModel(
    private val connectionTester: ConnectionTester,
    private val settingsRepository: SettingsRepository,
    /** Keeps only the step: people leave the app to copy the token, and Android may stop it meanwhile. */
    private val savedState: SavedStateHandle,
    private val needsLocalNetworkPermission: suspend (baseUrl: String) -> Boolean = { false },
) : ViewModel() {

    private val _state = MutableStateFlow(
        OnboardingUiState(step = if (savedState.get<Boolean>(SERVER_STEP) == true) OnboardingStep.SERVER else OnboardingStep.CHOICE),
    )
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    /** The connection being tested, for [backToChoice]. */
    private var connection: Job? = null

    fun chooseServer() {
        if (_state.value.busy) return
        savedState[SERVER_STEP] = true
        _state.update { it.copy(step = OnboardingStep.SERVER, error = null) }
    }

    /** From the form back to the choice. A connection still being tested is given up; what was typed stays. */
    fun backToChoice() {
        if (_state.value.finished) return
        connection?.cancel()
        savedState[SERVER_STEP] = false
        _state.update {
            it.copy(
                step = OnboardingStep.CHOICE,
                submitted = false,
                connecting = false,
                error = null,
                requestLocalNetworkPermission = false,
                awaitingLocalNetworkPermission = false,
                localNetworkDenied = false,
            )
        }
    }

    fun onUrlChange(value: String) {
        _state.update { it.copy(url = value, error = null, localNetworkDenied = false) }
    }

    fun onTokenChange(value: String) {
        _state.update { it.copy(token = value, error = null) }
    }

    /** Puts pasted clipboard text into the token field, cleaned of whitespace and a "Bearer " prefix. */
    fun onTokenPasted(value: String) {
        _state.update { it.copy(token = sanitizeToken(value), error = null) }
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    /** Adds an empty header row (at most [CustomHeaders.MAX_HEADERS]). */
    fun onAddHeader() {
        _state.update {
            if (it.headers.size >= CustomHeaders.MAX_HEADERS) it else it.copy(headers = it.headers + HttpHeader("", ""))
        }
    }

    fun onHeaderChange(index: Int, header: HttpHeader) {
        _state.update { state ->
            if (index !in state.headers.indices) return@update state
            state.copy(headers = state.headers.toMutableList().also { it[index] = header }, error = null)
        }
    }

    fun onRemoveHeader(index: Int) {
        _state.update { state ->
            if (index !in state.headers.indices) return@update state
            state.copy(headers = state.headers.filterIndexed { i, _ -> i != index }, error = null)
        }
    }

    /**
     * Tests the URL and token with the server and, when they work, saves them (switches the app to SERVER mode).
     * For a server in the local network on Android 17+ it first asks for the local network permission (see
     * [OnboardingUiState.requestLocalNetworkPermission]).
     */
    fun connect() = startConnection(checkLocalNetwork = true)

    /**
     * Connects without asking for the local network permission, after the user denied it: a server reached through a
     * VPN is not "local network" for Android and works without it; otherwise the test ends with a network error.
     */
    fun connectAnyway() = startConnection(checkLocalNetwork = false)

    private fun startConnection(checkLocalNetwork: Boolean) {
        val current = _state.value
        if (current.busy) return
        val baseUrl = current.normalizedUrl
        val token = sanitizeToken(current.token)
        if (baseUrl == null || token.isEmpty() || current.headerProblems.isNotEmpty()) {
            _state.update { it.copy(submitted = true) }
            return
        }
        _state.update { it.copy(submitted = true, connecting = true, error = null, localNetworkDenied = false) }
        connection = viewModelScope.launch {
            val askFirst = checkLocalNetwork && try {
                needsLocalNetworkPermission(baseUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (askFirst) {
                _state.update { it.copy(requestLocalNetworkPermission = true, awaitingLocalNetworkPermission = true) }
            } else {
                testAndSave(baseUrl, token, declinedLocalNetwork = !checkLocalNetwork)
            }
        }
    }

    /** Called by the screen once it has launched the dialog for [OnboardingUiState.requestLocalNetworkPermission]. */
    fun localNetworkPermissionRequested() {
        _state.update { it.copy(requestLocalNetworkPermission = false) }
    }

    /**
     * Answer of the local network permission dialog: granted continues the connection test, denied stops it and shows
     * the explanation. Ignored when no connection waits for it (e.g. after process death the form starts empty).
     */
    fun onLocalNetworkPermissionResult(granted: Boolean) {
        val current = _state.value
        if (!current.awaitingLocalNetworkPermission) return
        val baseUrl = current.normalizedUrl
        val token = sanitizeToken(current.token)
        if (!granted || baseUrl == null || token.isEmpty()) {
            _state.update {
                it.copy(
                    connecting = false,
                    requestLocalNetworkPermission = false,
                    awaitingLocalNetworkPermission = false,
                    localNetworkDenied = !granted,
                )
            }
            return
        }
        _state.update { it.copy(requestLocalNetworkPermission = false, awaitingLocalNetworkPermission = false) }
        connection = viewModelScope.launch { testAndSave(baseUrl, token) }
    }

    /** Hides the local network explanation (closed by the user, or the permission was granted in the settings). */
    fun dismissLocalNetworkDenied() {
        _state.update { it.copy(localNetworkDenied = false) }
    }

    /**
     * [declinedLocalNetwork]: "Přesto připojit" without the local network permission. It is remembered for [baseUrl]
     * BEFORE the credentials switch the app to the server, so the app does not ask for the permission on every start.
     */
    private suspend fun testAndSave(baseUrl: String, token: String, declinedLocalNetwork: Boolean = false) {
        try {
            val headers = CustomHeaders.clean(_state.value.headers)
            connectionTester.test(baseUrl, token, headers)
            currentCoroutineContext().ensureActive()
            if (declinedLocalNetwork) {
                try {
                    settingsRepository.setLocalNetworkDeclinedFor(baseUrl)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Only spares the dialog; the connection itself works.
                }
            }
            withContext(NonCancellable) { // all of it or, after backToChoice, nothing
                // The headers first: saving the credentials switches the app to the server, which then needs them.
                settingsRepository.saveHeaders(headers)
                settingsRepository.saveCredentials(baseUrl, token)
                _state.update { it.copy(connecting = false, finished = true, navigateNext = true) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(connecting = false, error = e) }
        }
    }

    /** Switches the app to offline demo data. */
    fun startDemo() {
        if (_state.value.busy) return
        _state.update { it.copy(enablingDemo = true, error = null, localNetworkDenied = false) }
        viewModelScope.launch {
            try {
                settingsRepository.enableDemo()
                _state.update { it.copy(enablingDemo = false, finished = true, navigateNext = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(enablingDemo = false, error = e) }
            }
        }
    }

    /** Called by the screen after it has handled [OnboardingUiState.navigateNext]. */
    fun navigationHandled() {
        _state.update { it.copy(navigateNext = false) }
    }

    /**
     * Called when the screen leaves the composition. If this ViewModel outlives the screen (e.g. it is scoped to the
     * activity because onboarding is shown outside the NavHost), a finished form must not stay disabled for the next
     * sign-in, and the token should not linger in memory.
     */
    fun onScreenDisposed() {
        if (!_state.value.finished) return
        savedState[SERVER_STEP] = false
        _state.value = OnboardingUiState()
    }

    private companion object {
        const val SERVER_STEP = "server_step"
    }
}

/**
 * A Personal Access Token is one long JWT without whitespace. Copying from a browser can add line breaks or spaces,
 * and some people paste the whole header value: strip both.
 */
internal fun sanitizeToken(raw: String): String {
    var text = raw.trim()
    if (text.startsWith("Bearer ", ignoreCase = true)) text = text.substring(7)
    return text.filterNot { it.isWhitespace() }
}
