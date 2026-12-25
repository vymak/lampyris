package cz.vymak.lampyris.ui.regular

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

@Immutable
data class PaymentMonitorUiState(
    val content: LoadState<MonitorData> = LoadState.Loading,
    val refreshing: Boolean = false,
    /** The hidden payments are listed too. */
    val showHidden: Boolean = false,
    /** A reload failed while the older data stays. */
    val reloadError: Throwable? = null,
)

/** Loads what the payment monitor needs; hiding a payment changes the lists without another load. */
class PaymentMonitorViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val history: TransactionHistoryStore,
    private val preferences: InsightPreferences,
    /** Learns what the monitor finds, so the Overview and the subscriptions say the same. Null for an example. */
    private val findings: FindingsKeeper?,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private class Loaded(val inputs: RegularInputs, val regular: RegularPayments) {
        fun monitor(choices: InsightChoices) = paymentMonitor(
            regular = regular,
            subscriptions = inputs.subscriptions,
            hiddenKeys = choices.hiddenPayments,
            primary = inputs.primary,
            complete = inputs.history.complete,
        )
    }

    private val loaded = MutableStateFlow<LoadState<Loaded>>(LoadState.Loading)
    private val screen = MutableStateFlow(PaymentMonitorUiState())
    private var loadJob: Job? = null

    val state: StateFlow<PaymentMonitorUiState> = combine(loaded, preferences.choices, screen) { loaded, choices, screen ->
        screen.copy(
            content = when (loaded) {
                LoadState.Loading -> LoadState.Loading
                is LoadState.Error -> loaded
                is LoadState.Success -> LoadState.Success(loaded.data.monitor(choices))
            },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PaymentMonitorUiState())

    /** Reloads on changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate = ChangeGate(viewModelScope, history.changes, LocalDate::now) { load() }

    init {
        load()
    }

    fun retry() {
        loaded.value = LoadState.Loading
        load()
    }

    fun refresh() {
        screen.update { it.copy(refreshing = true) }
        load(fresh = true)
    }

    fun onReloadErrorShown() = screen.update { it.copy(reloadError = null) }

    fun toggleHidden() = screen.update { it.copy(showHidden = !it.showHidden) }

    fun setHidden(key: String, hidden: Boolean) {
        viewModelScope.launch {
            try {
                // Showing it again also takes back a hidden merchant or a part of it (see hides).
                preferences.update { choices ->
                    val others = choices.hiddenPayments.filterNot { hides(it, key) }.toSet()
                    choices.copy(hiddenPayments = if (hidden) others + key else others)
                }
            } catch (_: IOException) {
                // Not stored: the payment stays where it is, the screen follows the stored choices.
            }
        }
    }

    private fun load(fresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val writes = findings?.writesSoFar()
                val inputs = loadRegularInputs(repository, management, history, fresh)
                val regular = withContext(computation) { regularOf(inputs) }
                loaded.value = LoadState.Success(Loaded(inputs, regular))
                if (writes != null) findings?.learn(inputs, regular, writes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                if (loaded.value is LoadState.Success) screen.update { it.copy(reloadError = e) } else loaded.value = LoadState.Error(e)
            }
            screen.update { it.copy(refreshing = false) }
        }
    }
}
