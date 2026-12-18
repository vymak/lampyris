package cz.vymak.lampyris.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.AccentColor
import cz.vymak.lampyris.domain.AppLockDelay
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.ServerInfo
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    /** Null until DataStore delivers the first value. */
    val settings: AppSettings? = null,
    /** Active asset accounts, candidates for the default account. */
    val accounts: LoadState<List<Account>> = LoadState.Loading,
    /** Server version and user; shown only in SERVER mode. */
    val serverInfo: LoadState<ServerInfo> = LoadState.Loading,
    val signingOut: Boolean = false,
    /** One-shot: the screen calls onSignedOut and then [SettingsViewModel.signOutHandled]. */
    val signedOut: Boolean = false,
    /** A failed write, shown once in a snackbar. */
    val message: Throwable? = null,
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val repository: FireflyRepository,
    /** Signs out and cleans up after the data source (AppContainer.signOut). */
    private val signOutSession: suspend () -> Unit,
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private var accountsJob: Job? = null
    private var serverInfoJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings -> _state.update { it.copy(settings = settings) } }
        }
        // (Re)load server data when the connection changes, including the first value.
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.connectionMode to it.serverUrl }
                .distinctUntilChanged()
                .collect { (mode, _) ->
                    if (mode != ConnectionMode.NONE && !_state.value.signingOut) {
                        loadServerInfo()
                        loadAccounts()
                    }
                }
        }
        // Accounts can change with any write (new, renamed or deactivated account).
        changeGate = ChangeGate(viewModelScope, repository.changes) {
            val current = _state.value
            if (current.settings?.connectionMode != ConnectionMode.NONE && !current.signingOut) loadAccounts()
        }
    }

    fun loadAccounts() {
        accountsJob?.cancel()
        accountsJob = viewModelScope.launch {
            if (_state.value.accounts !is LoadState.Success) {
                _state.update { it.copy(accounts = LoadState.Loading) }
            }
            val result: LoadState<List<Account>> = try {
                LoadState.Success(
                    repository.accounts(AccountListType.ASSET).filter { it.active && it.type == AccountType.ASSET },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LoadState.Error(e)
            }
            _state.update {
                // A failed refresh keeps the list that is already shown.
                if (result is LoadState.Error && it.accounts is LoadState.Success) it else it.copy(accounts = result)
            }
        }
    }

    fun loadServerInfo() {
        serverInfoJob?.cancel()
        serverInfoJob = viewModelScope.launch {
            _state.update { it.copy(serverInfo = LoadState.Loading) }
            val result: LoadState<ServerInfo> = try {
                LoadState.Success(repository.serverInfo())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LoadState.Error(e)
            }
            _state.update { it.copy(serverInfo = result) }
        }
    }

    fun setThemeMode(mode: ThemeMode) = persist { settingsRepository.setThemeMode(mode) }

    fun setDynamicColor(enabled: Boolean) = persist { settingsRepository.setDynamicColor(enabled) }

    fun setAccentColor(accent: AccentColor) = persist { settingsRepository.setAccentColor(accent) }

    fun setAppLock(enabled: Boolean) = persist { settingsRepository.setAppLock(enabled) }

    fun setAppLockDelay(delay: AppLockDelay) = persist { settingsRepository.setAppLockDelay(delay) }

    fun setHideAmounts(enabled: Boolean) = persist { settingsRepository.setHideAmounts(enabled) }

    fun setDefaultAccount(accountId: String?) = persist { settingsRepository.setDefaultAccountId(accountId) }

    /**
     * Forgets the server and token (or leaves demo mode), removes what that data source left on the device and
     * returns to onboarding.
     */
    fun signOut() {
        if (_state.value.signingOut) return
        _state.update { it.copy(signingOut = true) }
        accountsJob?.cancel()
        serverInfoJob?.cancel()
        viewModelScope.launch {
            try {
                signOutSession()
                _state.update { it.copy(signingOut = false, signedOut = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(signingOut = false, message = e) }
            }
        }
    }

    fun signOutHandled() {
        _state.update { it.copy(signedOut = false) }
    }

    fun messageShown() {
        _state.update { it.copy(message = null) }
    }

    private fun persist(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e) }
            }
        }
    }
}
