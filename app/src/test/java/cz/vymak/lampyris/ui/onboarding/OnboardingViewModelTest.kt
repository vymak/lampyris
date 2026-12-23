package cz.vymak.lampyris.ui.onboarding

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionTester
import cz.vymak.lampyris.domain.HttpHeader
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.ServerInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.SocketTimeoutException

/** Records the tested URLs; fails with [error] when set. */
private class FakeConnectionTester : ConnectionTester {
    val tested = mutableListOf<String>()
    val testedHeaders = mutableListOf<List<HttpHeader>>()
    var error: Exception? = null

    /** The server answers only once this completes. */
    var answer: CompletableDeferred<Unit>? = null

    override suspend fun test(baseUrl: String, token: String, headers: List<HttpHeader>): ServerInfo {
        tested += baseUrl
        testedHeaders += headers
        answer?.await()
        error?.let { throw it }
        return ServerInfo(version = "6.7.15", apiVersion = "6.7.15", userEmail = null, primaryCurrency = null)
    }
}

private class FakeSettingsRepository : SettingsRepository {
    override val settings: Flow<AppSettings> = MutableStateFlow(AppSettings())
    val saved = mutableListOf<String>()
    /** Calls of setLocalNetworkDeclinedFor, recorded together with the saves in [events]. */
    val events = mutableListOf<String>()

    override suspend fun credentials(): Credentials? = null
    override suspend fun saveCredentials(baseUrl: String, token: String) {
        saved += baseUrl
        events += "save $baseUrl"
    }
    override suspend fun enableDemo() = Unit
    override suspend fun signOut() = Unit
    override suspend fun setThemeMode(mode: ThemeMode) = Unit
    override suspend fun setDynamicColor(enabled: Boolean) = Unit
    override suspend fun setAppLock(enabled: Boolean) = Unit
    override suspend fun setDefaultAccountId(id: String?) = Unit
    override suspend fun setHideAmounts(enabled: Boolean) = Unit
    override suspend fun setAiTipDismissed(dismissed: Boolean) = Unit
    override suspend fun setLocalNetworkDeclinedFor(serverUrl: String?) {
        events += "declined $serverUrl"
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {

    private val tester = FakeConnectionTester()
    private val settings = FakeSettingsRepository()
    private var permissionNeeded = false
    private val checkedUrls = mutableListOf<String>()

    private fun viewModel() = OnboardingViewModel(tester, settings, SavedStateHandle()) { url ->
        checkedUrls += url
        permissionNeeded
    }.apply {
        onUrlChange("http://192.168.0.107:30105")
        onTokenChange("token")
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `connects directly when no permission is needed`() {
        val vm = viewModel()
        vm.connect()

        assertEquals(listOf("http://192.168.0.107:30105"), checkedUrls)
        assertEquals(listOf("http://192.168.0.107:30105"), tester.tested)
        assertEquals(listOf("http://192.168.0.107:30105"), settings.saved)
        assertTrue(vm.state.value.navigateNext)
        assertFalse(vm.state.value.requestLocalNetworkPermission)
    }

    @Test
    fun `custom headers are tested trimmed and invalid ones stop the connection`() {
        val vm = viewModel()
        vm.onAddHeader()
        vm.onAddHeader()
        vm.onHeaderChange(0, HttpHeader(" CF-Access-Client-Id ", " abc "))
        vm.onHeaderChange(1, HttpHeader("Authorization", "Basic x"))
        vm.connect()
        assertTrue(tester.tested.isEmpty()) // Authorization is reserved
        assertTrue(vm.state.value.headerProblems.isNotEmpty())

        vm.onRemoveHeader(1)
        vm.connect()
        assertEquals(listOf(listOf(HttpHeader("CF-Access-Client-Id", "abc"))), tester.testedHeaders)
        assertFalse(vm.state.value.toString().contains("abc"))
    }

    @Test
    fun `asks for the permission before testing a local server`() {
        permissionNeeded = true
        val vm = viewModel()
        vm.connect()

        val waiting = vm.state.value
        assertTrue(waiting.requestLocalNetworkPermission)
        assertTrue(waiting.awaitingLocalNetworkPermission)
        assertTrue(waiting.connecting)
        assertTrue(tester.tested.isEmpty())

        vm.localNetworkPermissionRequested()
        assertFalse(vm.state.value.requestLocalNetworkPermission)

        vm.onLocalNetworkPermissionResult(granted = true)
        assertEquals(listOf("http://192.168.0.107:30105"), tester.tested)
        assertTrue(vm.state.value.navigateNext)
        assertFalse(vm.state.value.awaitingLocalNetworkPermission)
    }

    @Test
    fun `denial stops the connection and explains it`() {
        permissionNeeded = true
        val vm = viewModel()
        vm.connect()
        vm.localNetworkPermissionRequested()
        vm.onLocalNetworkPermissionResult(granted = false)

        val state = vm.state.value
        assertTrue(state.localNetworkDenied)
        assertFalse(state.connecting)
        assertFalse(state.busy)
        assertTrue(tester.tested.isEmpty())

        // Editing the address hides the explanation.
        vm.onUrlChange("http://192.168.0.108")
        assertFalse(vm.state.value.localNetworkDenied)
    }

    @Test
    fun `connect anyway skips the permission check`() {
        permissionNeeded = true
        tester.error = FireflyException.Network(SocketTimeoutException("timeout"))
        val vm = viewModel()
        vm.connect()
        vm.localNetworkPermissionRequested()
        vm.onLocalNetworkPermissionResult(granted = false)
        checkedUrls.clear()

        vm.connectAnyway()

        assertTrue(checkedUrls.isEmpty())
        assertEquals(listOf("http://192.168.0.107:30105"), tester.tested)
        assertInstanceOf(FireflyException.Network::class.java, vm.state.value.error)
        assertFalse(vm.state.value.localNetworkDenied)
        assertFalse(vm.state.value.connecting)
        assertTrue(settings.events.isEmpty(), "nothing is stored when the connection fails")
    }

    @Test
    fun `connecting anyway remembers the declined permission before switching to the server`() {
        permissionNeeded = true
        val vm = viewModel()
        vm.connect()
        vm.localNetworkPermissionRequested()
        vm.onLocalNetworkPermissionResult(granted = false)

        vm.connectAnyway()

        assertEquals(
            listOf("declined http://192.168.0.107:30105", "save http://192.168.0.107:30105"),
            settings.events,
        )
        assertTrue(vm.state.value.finished)
    }

    @Test
    fun `a normal connection does not mark the permission as declined`() {
        val vm = viewModel()
        vm.connect()
        assertEquals(listOf("save http://192.168.0.107:30105"), settings.events)
    }

    @Test
    fun `a result nobody waits for is ignored`() {
        val vm = viewModel()
        vm.onLocalNetworkPermissionResult(granted = true)
        vm.onLocalNetworkPermissionResult(granted = false)

        assertTrue(tester.tested.isEmpty())
        assertFalse(vm.state.value.localNetworkDenied)
        assertFalse(vm.state.value.connecting)
    }

    @Test
    fun `a failing permission check does not block the connection`() {
        val vm = OnboardingViewModel(tester, settings, SavedStateHandle()) { error("lookup failed") }.apply {
            onUrlChange("https://firefly.example.cz")
            onTokenChange("token")
        }
        vm.connect()

        assertEquals(listOf("https://firefly.example.cz"), tester.tested)
        assertTrue(vm.state.value.navigateNext)
    }

    // ---- The choice and the form ----

    @Test
    fun `the first screen begins with the choice and the form opens on request`() {
        val vm = OnboardingViewModel(tester, settings, SavedStateHandle())
        assertEquals(OnboardingStep.CHOICE, vm.state.value.step)
        vm.chooseServer()
        assertEquals(OnboardingStep.SERVER, vm.state.value.step)
    }

    @Test
    fun `going back gives up a connection that waits for the server and keeps what was typed`() {
        val vm = viewModel()
        vm.chooseServer()
        tester.answer = CompletableDeferred()
        vm.connect()
        assertTrue(vm.state.value.connecting)

        vm.backToChoice()
        assertEquals(OnboardingStep.CHOICE, vm.state.value.step)
        assertFalse(vm.state.value.busy)
        // The answer comes too late: the user may be starting without a server by now.
        tester.answer?.complete(Unit)
        assertEquals(emptyList<String>(), settings.saved)
        assertFalse(vm.state.value.finished)

        vm.chooseServer()
        assertEquals("http://192.168.0.107:30105" to "token", vm.state.value.url to vm.state.value.token)
        tester.answer = null
        vm.connect()
        assertEquals(listOf("http://192.168.0.107:30105"), settings.saved)
    }

    @Test
    fun `an error and a question of the form do not follow to the choice`() {
        val vm = viewModel()
        vm.chooseServer()
        tester.error = FireflyException.Unauthorized()
        vm.connect()
        assertInstanceOf(FireflyException.Unauthorized::class.java, vm.state.value.error)
        vm.backToChoice()
        assertEquals(null, vm.state.value.error)
        assertFalse(vm.state.value.submitted)

        permissionNeeded = true
        vm.chooseServer()
        vm.connect()
        vm.backToChoice()
        vm.onLocalNetworkPermissionResult(granted = true)
        assertEquals(1, tester.tested.size)
    }

    @Test
    fun `the form is there again after Android has stopped the app, the choice after signing out`() {
        val saved = SavedStateHandle()
        OnboardingViewModel(tester, settings, saved).chooseServer()
        val vm = OnboardingViewModel(tester, settings, saved)
        assertEquals(OnboardingStep.SERVER, vm.state.value.step)

        vm.onUrlChange("https://firefly.example.com")
        vm.onTokenChange("token")
        vm.connect()
        vm.onScreenDisposed()
        assertEquals(OnboardingUiState(), vm.state.value)
        assertEquals(OnboardingStep.CHOICE, OnboardingViewModel(tester, settings, saved).state.value.step)
    }
}
