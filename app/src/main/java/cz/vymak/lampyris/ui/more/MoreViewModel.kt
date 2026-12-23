package cz.vymak.lampyris.ui.more

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.data.local.LocalBackupStatus
import cz.vymak.lampyris.data.local.LocalDateDoubt
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Connection summary shown at the top of the "Více" screen. */
data class MoreUiState(
    /** Null until the settings are loaded. */
    val connectionMode: ConnectionMode? = null,
    val serverUrl: String? = null,
    /** From the server's /about; null while loading or when it failed (the header then shows only the URL). */
    val serverVersion: String? = null,
    val userEmail: String? = null,
    /** Offline mode: how well the data is backed up; null until it has been read. */
    val localBackup: LocalBackupStatus? = null,
    /** Offline mode: the phone's date is earlier than the data, and nobody has said yet that it is right. */
    val dateDoubt: LocalDateDoubt? = null,
)

class MoreViewModel(
    private val settingsRepository: SettingsRepository,
    private val repository: FireflyRepository,
    private val backupStatus: Flow<LocalBackupStatus?> = flowOf(null),
    private val dateDoubt: Flow<LocalDateDoubt?> = flowOf(null),
) : ViewModel() {

    private val _state = MutableStateFlow(MoreUiState())
    val state: StateFlow<MoreUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.connectionMode to it.serverUrl }
                .distinctUntilChanged()
                .collectLatest { (mode, url) ->
                    _state.value = MoreUiState(connectionMode = mode, serverUrl = url)
                    if (mode == ConnectionMode.SERVER) loadServerInfo()
                    if (mode == ConnectionMode.LOCAL) {
                        combine(backupStatus, dateDoubt, ::Pair).collect { (backup, doubt) ->
                            _state.update { it.copy(localBackup = backup, dateDoubt = doubt) }
                        }
                    }
                }
        }
    }

    private suspend fun loadServerInfo() {
        try {
            val info = repository.serverInfo()
            _state.update { it.copy(serverVersion = info.version, userEmail = info.userEmail) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Optional decoration only: the header keeps showing the server address.
        }
    }
}
