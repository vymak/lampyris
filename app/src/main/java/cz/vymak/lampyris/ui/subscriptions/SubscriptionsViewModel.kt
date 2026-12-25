package cz.vymak.lampyris.ui.subscriptions

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

@Immutable
data class SubscriptionsUiState(
    val period: Period,
    val content: LoadState<SubscriptionsData> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    /** Ids of the expanded rows. */
    val expandedIds: Set<String> = emptySet(),
    /** The "Neaktivní" section is open. */
    val showInactive: Boolean = false,
)

class SubscriptionsViewModel(
    private val repository: FireflyRepository,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _uiState = MutableStateFlow(SubscriptionsUiState(period = Period.thisMonth(today())))
    val uiState: StateFlow<SubscriptionsUiState> = _uiState.asStateFlow()

    private val _errors = Channel<Throwable>(Channel.BUFFERED)

    /** Failures of background reloads while content is shown (for a snackbar). */
    val errors: Flow<Throwable> = _errors.receiveAsFlow()

    /** The user has picked the period; else it is the current month and goes on with it. */
    private var chosen = false

    private var loadJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        changeGate = ChangeGate(viewModelScope, repository.changes, today, ::onNewDay) { load(LoadMode.SILENT) }
        load(LoadMode.INITIAL)
    }

    /** The current month goes on; a period the user has picked stays, but more of it may be overdue. */
    private fun onNewDay() {
        val month = Period.thisMonth(today())
        if (chosen || month == _uiState.value.period) return load(LoadMode.SILENT)
        _uiState.update { it.copy(period = month) }
        load(LoadMode.INITIAL)
    }

    fun setPeriod(period: Period) {
        if (period == _uiState.value.period) return
        chosen = true
        _uiState.update { it.copy(period = period) }
        load(LoadMode.INITIAL)
    }

    /** Pull-to-refresh. */
    fun refresh() = load(LoadMode.PULL)

    /** "Zkusit znovu" on the error state. */
    fun retry() = load(LoadMode.INITIAL)

    fun toggleExpanded(id: String) {
        _uiState.update { state ->
            val ids = state.expandedIds
            state.copy(expandedIds = if (id in ids) ids - id else ids + id)
        }
    }

    fun toggleInactive() {
        _uiState.update { it.copy(showInactive = !it.showInactive) }
    }

    private fun load(mode: LoadMode) {
        loadJob?.cancel()
        val period = _uiState.value.period
        loadJob = viewModelScope.launch {
            _uiState.update {
                when (mode) {
                    LoadMode.INITIAL -> it.copy(content = LoadState.Loading, isRefreshing = false)
                    LoadMode.PULL -> it.copy(isRefreshing = true)
                    LoadMode.SILENT -> it
                }
            }
            try {
                val data = coroutineScope {
                    val primary = async { primaryCurrencyOrNull() }
                    val day = today()
                    val range = settlingRange(period, day)
                    buildSubscriptionsData(repository.subscriptions(range.start, range.end), period, day, primary.await())
                }
                _uiState.update {
                    if (it.period == period) it.copy(content = LoadState.Success(data), isRefreshing = false) else it
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                val hasContent = _uiState.value.content is LoadState.Success
                _uiState.update {
                    if (hasContent) it.copy(isRefreshing = false) else it.copy(content = LoadState.Error(e), isRefreshing = false)
                }
                if (hasContent) _errors.send(e)
            }
        }
    }

    /** The primary currency only orders the per-currency totals, so a failure is not fatal. */
    private suspend fun primaryCurrencyOrNull(): Currency? = try {
        repository.primaryCurrency()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private enum class LoadMode { INITIAL, PULL, SILENT }
}
