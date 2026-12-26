package cz.vymak.lampyris.ui.budgets

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/**
 * State of [BudgetsScreen].
 *
 * @param content the data of [period]; while another period loads ([isUpdating]) the old data stays visible.
 * @param transientError a failed refresh while data is shown; the screen shows it once in a snackbar.
 */
data class BudgetsUiState(
    val period: Period,
    val content: LoadState<BudgetsData> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    val isUpdating: Boolean = false,
    val showInactive: Boolean = false,
    val chartExpanded: Boolean = true,
    val transientError: Throwable? = null,
)

/** How a load presents itself in the UI. */
internal enum class LoadMode {
    /** First load or retry: full loading state. */
    INITIAL,

    /** Pull to refresh: keep the data, show the refresh indicator. */
    REFRESH,

    /** Another period: keep the old data dimmed with a progress bar. */
    UPDATE,

    /** Data changed elsewhere ([FireflyRepository.changes]): reload quietly. */
    SILENT,
}

private const val KEY_START = "budgets_start"
private const val KEY_END = "budgets_end"
private const val KEY_CHOSEN = "budgets_chosen"
private const val KEY_CURRENT = "budgets_current"

/** The period kept by [keep], null without one. */
internal fun SavedStateHandle.keptPeriod(): Period? {
    val start = get<String>(KEY_START) ?: return null
    return Period(LocalDate.parse(start), LocalDate.parse(get<String>(KEY_END) ?: return null))
}

/**
 * The user has picked [period]. The current month is no choice: it goes on with the days, also on a screen that was opened with
 * another period ([followsCurrentMonth]). Returns whether it is one.
 */
internal fun SavedStateHandle.choose(period: Period, today: LocalDate): Boolean {
    val isChoice = period != Period.thisMonth(today)
    if (isChoice) keep(period) else forgetPeriod()
    set(KEY_CURRENT, !isChoice)
    return isChoice
}

/** The user went back to the current month, whatever period the screen was opened with. */
internal fun SavedStateHandle.followsCurrentMonth(): Boolean = get<Boolean>(KEY_CURRENT) == true

/** The period the user has chosen. */
internal fun SavedStateHandle.keep(period: Period, chosen: Boolean = true) {
    set(KEY_START, period.start.toString())
    set(KEY_END, period.end.toString())
    set(KEY_CHOSEN, chosen)
}

/**
 * The limit sheet opens for the [shown] period, which may be one nobody has chosen. The sheet with what is typed in it
 * survives the end of the process: its period has to as well, until the sheet is closed ([forgetSheet]).
 */
internal fun SavedStateHandle.keepForSheet(shown: Period) {
    if (keptPeriod() == null) keep(shown, chosen = false)
}

/** The next start is on the current month again, unless the user has chosen another period. */
internal fun SavedStateHandle.forgetSheet() {
    if (!hasChosenPeriod()) forgetPeriod()
}

private fun SavedStateHandle.forgetPeriod() = listOf(KEY_START, KEY_END, KEY_CHOSEN).forEach { remove<Any>(it) }

/** Whether the period kept is one the user has chosen, not only the one of an open limit sheet. */
internal fun SavedStateHandle.hasChosenPeriod(): Boolean = keptPeriod() != null && get<Boolean>(KEY_CHOSEN) != false

class BudgetsViewModel(
    private val repository: FireflyRepository,
    private val savedState: SavedStateHandle = SavedStateHandle(),
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(BudgetsUiState(period = savedState.keptPeriod() ?: Period.thisMonth(today())))
    val state: StateFlow<BudgetsUiState> = _state.asStateFlow()

    /** The period of the shown data: they stay while another one loads, but not as its own when that fails. */
    private var shownPeriod: Period? = null

    private var loadJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        changeGate = ChangeGate(viewModelScope, repository.changes, today, ::onNewDay) { load(LoadMode.SILENT) }
        load(LoadMode.INITIAL)
    }

    fun setPeriod(period: Period) {
        if (period == _state.value.period) return
        savedState.choose(period, today())
        _state.update { it.copy(period = period) }
        load(LoadMode.UPDATE)
    }

    fun onEditLimit() = savedState.keepForSheet(_state.value.period)

    /** Without the sheet the current month goes on with the days again. */
    fun onLimitClosed() {
        if (savedState.hasChosenPeriod()) return
        savedState.forgetSheet()
        if (Period.thisMonth(today()) != _state.value.period) onNewDay()
    }

    /** The current month goes on, unless a limit is just being typed for it. */
    private fun onNewDay() {
        val month = Period.thisMonth(today())
        if (savedState.keptPeriod() != null || month == _state.value.period) return load(LoadMode.SILENT)
        _state.update { it.copy(period = month) }
        load(LoadMode.UPDATE)
    }

    fun refresh() = load(LoadMode.REFRESH)

    fun retry() = load(LoadMode.INITIAL)

    fun toggleInactive() = _state.update { it.copy(showInactive = !it.showInactive) }

    fun toggleChart() = _state.update { it.copy(chartExpanded = !it.chartExpanded) }

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    private fun load(mode: LoadMode) {
        loadJob?.cancel()
        val period = _state.value.period
        _state.update { s ->
            when (mode) {
                LoadMode.INITIAL -> s.copy(content = LoadState.Loading, isRefreshing = false, isUpdating = false)
                LoadMode.REFRESH -> s.copy(isRefreshing = true)
                LoadMode.UPDATE -> if (s.content is LoadState.Success) {
                    s.copy(isUpdating = true)
                } else {
                    s.copy(content = LoadState.Loading)
                }
                LoadMode.SILENT -> s
            }
        }
        loadJob = viewModelScope.launch {
            try {
                var missing: Exception? = null
                val data = fetch(period) { missing = it }
                shownPeriod = period
                // The figures are then only what the server holds against the limits: say so and try again with the next visit.
                if (missing != null) changeGate.onFailed()
                _state.update {
                    it.copy(
                        content = LoadState.Success(data),
                        isRefreshing = false,
                        isUpdating = false,
                        transientError = missing ?: it.transientError,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                _state.update { s ->
                    val keepData = s.content is LoadState.Success && shownPeriod == period &&
                        (mode == LoadMode.REFRESH || mode == LoadMode.SILENT)
                    when {
                        keepData && mode == LoadMode.REFRESH ->
                            s.copy(isRefreshing = false, isUpdating = false, transientError = e)
                        keepData -> s.copy(isRefreshing = false, isUpdating = false)
                        else -> s.copy(content = LoadState.Error(e), isRefreshing = false, isUpdating = false)
                    }
                }
            }
        }
    }

    /** [onMissing]: the spending on the days of limits for another period could not be read, the budgets still show. */
    private suspend fun fetch(period: Period, onMissing: (Exception) -> Unit): BudgetsData = coroutineScope {
        val budgets = async { repository.budgets(period.start, period.end) }
        val primary = async { repository.primaryCurrency() }
        // The donut is optional: when the insight endpoint fails, the budgets still show.
        val expenses = async {
            try {
                repository.expensesByBudget(period.start, period.end)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList<NamedAmount>()
            }
        }
        val now = today()
        val unique = budgets.await().distinctBy { it.id }
        buildBudgetsData(
            budgets = unique,
            primary = primary.await(),
            expenses = expenses.await(),
            period = period,
            today = now,
            spending = loadRowSpending(repository, unique, primary.await(), period, now, onMissing),
        )
    }
}
