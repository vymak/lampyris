package cz.vymak.lampyris.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import cz.vymak.lampyris.notifications.CheckResult
import cz.vymak.lampyris.notifications.NotificationCheck
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalTime

/** The notification settings of the current data source; null until both DataStores were read. */
@Immutable
data class NotificationSettingsUiState(
    val connectionMode: ConnectionMode,
    val dataSourceKey: String?,
    val prefs: NotificationPrefs,
    val source: SourceNotificationState,
)

/**
 * Settings → Notifications: switches and values written straight to the notification settings, the asset accounts
 * for the low balance thresholds and "Zkontrolovat teď".
 */
class NotificationSettingsViewModel(
    private val notifications: NotificationSettingsRepository,
    settingsRepository: SettingsRepository,
    private val repository: FireflyRepository,
    private val check: NotificationCheck,
) : ViewModel() {

    val state: StateFlow<NotificationSettingsUiState?> =
        combine(settingsRepository.settings, notifications.settings) { app, settings ->
            NotificationSettingsUiState(
                connectionMode = app.connectionMode,
                dataSourceKey = app.dataSourceKey,
                prefs = settings.prefs,
                source = settings.source(app.dataSourceKey),
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), initialValue = null)

    private val _accounts = MutableStateFlow<LoadState<List<Account>>>(LoadState.Loading)

    /** Active asset accounts of the current data source (for the low balance thresholds). */
    val accounts: StateFlow<LoadState<List<Account>>> = _accounts.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _checkResult = MutableStateFlow<CheckResult?>(null)

    /** The result of the last "Zkontrolovat teď" until the screen showed it. */
    val checkResult: StateFlow<CheckResult?> = _checkResult.asStateFlow()

    init {
        loadAccounts()
    }

    fun loadAccounts() {
        viewModelScope.launch {
            _accounts.value = LoadState.Loading
            _accounts.value = try {
                LoadState.Success(repository.accounts(AccountListType.ASSET).filter { it.active })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LoadState.Error(e)
            }
        }
    }

    fun setReminder(enabled: Boolean) = updatePrefs { it.copy(reminder = enabled) }

    fun setReminderTime(time: LocalTime) = updatePrefs { it.copy(reminderTime = time.withSecond(0).withNano(0)) }

    fun setReminderSkipIfEntered(enabled: Boolean) = updatePrefs { it.copy(reminderSkipIfEntered = enabled) }

    fun setSubscriptions(enabled: Boolean) = updatePrefs { it.copy(subscriptions = enabled) }

    fun setSubscriptionLeadDays(days: Int) {
        if (days in NotificationPrefs.LEAD_DAY_OPTIONS) updatePrefs { it.copy(subscriptionLeadDays = days) }
    }

    fun setBudgets(enabled: Boolean) = updatePrefs { it.copy(budgets = enabled) }

    fun setLowBalance(enabled: Boolean) = updatePrefs { it.copy(lowBalance = enabled) }

    /** Watches [accountId] below [amount] (in the account's currency); null stops watching it. */
    fun setThreshold(accountId: String, amount: BigDecimal?) {
        val source = state.value?.dataSourceKey ?: return
        viewModelScope.launch {
            runCatching {
                notifications.updateSource(source) { current ->
                    current.copy(
                        thresholds = if (amount == null) {
                            current.thresholds - accountId
                        } else {
                            current.thresholds + (accountId to amount)
                        },
                    )
                }
            }
        }
    }

    /** Checks now and shows everything that applies (also in demo), result in [checkResult]. */
    fun checkNow() {
        if (_checking.value) return
        _checking.value = true
        viewModelScope.launch {
            try {
                _checkResult.value = check.run(manual = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _checkResult.value = CheckResult.Done(shown = 0, failed = true)
            } finally {
                _checking.value = false
            }
        }
    }

    fun checkResultShown() {
        _checkResult.value = null
    }

    private fun updatePrefs(transform: (NotificationPrefs) -> NotificationPrefs) {
        viewModelScope.launch { runCatching { notifications.updatePrefs(transform) } }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
