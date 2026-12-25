package cz.vymak.lampyris.ui.cashflow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.ui.budgets.loadRowSpending
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.subscriptions.settlingRange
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
 * State of [CashFlowScreen].
 *
 * @param breakdown how the spent stream is expanded; switching it needs no loading (both breakdowns are loaded).
 * @param content the river of [period]; while another period loads ([isUpdating]) the old river stays visible.
 * @param transientError a failed pull-to-refresh while data is shown; the screen shows it once in a snackbar.
 */
data class CashFlowUiState(
    val period: Period,
    val breakdown: CashFlowBreakdown = CashFlowBreakdown.BUDGETS,
    val content: LoadState<CashFlowData> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    val isUpdating: Boolean = false,
    val transientError: Throwable? = null,
)

/** How a load presents itself (the same as on the statistics, category and budget screens). */
internal enum class CashFlowLoadMode { INITIAL, REFRESH, UPDATE, SILENT }

/**
 * Loads the river of the selected period: the income/expense totals (required) and, in parallel, the income sources,
 * both spending breakdowns, the budgets and, for the current period, the subscriptions (each optional: a failure
 * marks the river incomplete instead of failing it). A future period loads nothing. Rivers are cached per period;
 * the cache is dropped on pull-to-refresh, on a new day and whenever [FireflyRepository.changes] emits, which also reloads
 * the visible river silently.
 */
class CashFlowViewModel(
    private val repository: FireflyRepository,
    private val extras: ExtrasRepository,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(CashFlowUiState(period = Period.thisMonth(today())))
    val state: StateFlow<CashFlowUiState> = _state.asStateFlow()

    /** Most recently used last; trimmed to [CACHE_SIZE]. Touched on the main thread only. */
    private val cache = LinkedHashMap<Period, CashFlowData>(16, 0.75f, true)

    /** Period of the river in [CashFlowUiState.content] when it is a success. */
    private var shownPeriod: Period? = null

    /** The user has picked the period; else it is the current month and goes on with it. */
    private var chosen = false

    private var loadJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        changeGate = ChangeGate(viewModelScope, repository.changes, today, ::onNewDay) {
            cache.clear()
            load(CashFlowLoadMode.SILENT)
        }
        load(CashFlowLoadMode.INITIAL)
    }

    /** The current month goes on; a river the user has picked stays, but what is left of it is another one. */
    private fun onNewDay() {
        cache.clear()
        val month = Period.thisMonth(today())
        if (chosen || month == _state.value.period) return load(CashFlowLoadMode.SILENT)
        _state.update { it.copy(period = month) }
        load(CashFlowLoadMode.UPDATE)
    }

    fun setPeriod(period: Period) {
        if (period == _state.value.period) return
        chosen = true
        _state.update { it.copy(period = period) }
        val cached = cache[period]
        if (cached != null) {
            loadJob?.cancel()
            shownPeriod = period
            _state.update { it.copy(content = LoadState.Success(cached), isUpdating = false, isRefreshing = false) }
        } else {
            load(CashFlowLoadMode.UPDATE)
        }
    }

    fun setBreakdown(breakdown: CashFlowBreakdown) = _state.update { it.copy(breakdown = breakdown) }

    /** Pull-to-refresh: drops the cache and reloads the visible river, keeping it on screen meanwhile. */
    fun refresh() {
        cache.clear()
        load(CashFlowLoadMode.REFRESH)
    }

    fun retry() = load(CashFlowLoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    private fun load(mode: CashFlowLoadMode) {
        loadJob?.cancel()
        val period = _state.value.period
        _state.update { s ->
            when (mode) {
                CashFlowLoadMode.INITIAL -> s.copy(content = LoadState.Loading, isRefreshing = false, isUpdating = false)
                CashFlowLoadMode.REFRESH -> s.copy(isRefreshing = true)
                CashFlowLoadMode.UPDATE -> if (s.content is LoadState.Success) {
                    s.copy(isUpdating = true)
                } else {
                    s.copy(content = LoadState.Loading)
                }
                CashFlowLoadMode.SILENT -> s
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val data = fetch(period, today())
                cache[period] = data
                while (cache.size > CACHE_SIZE) cache.remove(cache.keys.first())
                shownPeriod = period
                _state.update { it.copy(content = LoadState.Success(data), isRefreshing = false, isUpdating = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                _state.update { s ->
                    // A river of another period (UPDATE in flight) must not stay on screen as if it were this one.
                    val keepData = s.content is LoadState.Success && shownPeriod == period &&
                        (mode == CashFlowLoadMode.REFRESH || mode == CashFlowLoadMode.SILENT)
                    when {
                        keepData && mode == CashFlowLoadMode.REFRESH ->
                            s.copy(isRefreshing = false, isUpdating = false, transientError = e)
                        keepData -> s.copy(isRefreshing = false, isUpdating = false)
                        else -> s.copy(content = LoadState.Error(e), isRefreshing = false, isUpdating = false)
                    }
                }
            }
        }
    }

    private suspend fun fetch(period: Period, today: LocalDate): CashFlowData {
        val phase = cashFlowPhase(period, today)
        if (phase == CashFlowPhase.FUTURE) {
            return emptyCashFlow(period, phase, optional { repository.primaryCurrency() })
        }
        val start = period.start
        val end = period.end
        return coroutineScope {
            val primary = async { optional { repository.primaryCurrency() } }
            val history = async { repository.incomeExpenseHistory(start, end, ChartPeriod.YEAR) }
            val income = async { optional { extras.incomeByRevenue(start, end) } }
            val byBudget = async { optional { repository.expensesByBudget(start, end) } }
            val byCategory = async { optional { repository.expensesByCategory(start, end) } }
            val budgets = async { optional { repository.budgets(start, end) } }
            val subscriptions = async {
                val due = settlingRange(period, today)
                if (phase == CashFlowPhase.CURRENT) optional { repository.subscriptions(due.start, due.end) } else null
            }
            val loaded = budgets.await()
            val currency = primary.await()
            val spending = if (loaded == null || currency == null) {
                emptyMap()
            } else {
                optional { loadRowSpending(repository, loaded, currency, period, today) }
            }
            buildCashFlowRiver(
                CashFlowSources(
                    period = period,
                    primary = currency,
                    history = history.await(),
                    incomeBySource = income.await(),
                    expensesByBudget = byBudget.await(),
                    expensesByCategory = byCategory.await(),
                    // Without it nothing is known about what is left.
                    budgets = loaded.takeIf { spending != null },
                    subscriptions = subscriptions.await(),
                    spending = spending.orEmpty(),
                ),
                today,
            )
        }
    }

    /** [block]'s result, or null when it fails (cancellation still propagates). */
    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        /** Rivers kept for instant switching between periods. */
        const val CACHE_SIZE = 6
    }
}
