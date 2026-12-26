package cz.vymak.lampyris.ui.budgets

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.domain.model.spentInPart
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
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/**
 * The paged transaction list of the budget detail. Pages are merged by group and journal id
 * ([mergePage]), because the API pages by split and a split group can come back on several pages.
 */
data class BudgetTransactions(
    val items: List<TransactionGroup> = emptyList(),
    val nextPage: Int = 2,
    val endReached: Boolean = false,
    val loadingMore: Boolean = false,
    /** Failure of the last "load more"; the list shows a retry button. */
    val error: Throwable? = null,
) {
    val canLoadMore: Boolean get() = !endReached && !loadingMore && error == null
}

/** State of [BudgetDetailScreen]. */
data class BudgetDetailUiState(
    val period: Period,
    val content: LoadState<BudgetDetailData> = LoadState.Loading,
    /** Loads after [content] (it needs all transactions of the period). */
    val chart: LoadState<SpendingChart> = LoadState.Loading,
    val transactions: BudgetTransactions = BudgetTransactions(),
    val isRefreshing: Boolean = false,
    val isUpdating: Boolean = false,
    val transientError: Throwable? = null,
)

class BudgetDetailViewModel(
    private val repository: FireflyRepository,
    private val budgetId: String,
    private val today: () -> LocalDate = { LocalDate.now() },
    /** The period to open on (e.g. the one of the cash flow river); null = the current month. */
    initialPeriod: Period? = null,
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    /** The period the screen was opened with, until the user goes back to the current month. */
    private val given = initialPeriod?.takeUnless { savedState.followsCurrentMonth() }

    private val _state = MutableStateFlow(
        BudgetDetailUiState(period = savedState.keptPeriod() ?: given ?: Period.thisMonth(today())),
    )
    val state: StateFlow<BudgetDetailUiState> = _state.asStateFlow()

    /** The period of the shown data: they stay while another one loads, but not as its own when that fails. */
    private var shownPeriod: Period? = null

    /** The user has picked the period or came with one; else it is the current month and goes on with it. */
    private var chosen = savedState.hasChosenPeriod() || given != null

    private var loadJob: Job? = null
    private var chartJob: Job? = null
    private var moreJob: Job? = null

    /** Pages of the period being shown, shared by the list and the chart so no page is fetched twice. */
    private var pages: BudgetPageCache? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        changeGate = ChangeGate(viewModelScope, repository.changes, today, ::onNewDay) { load(LoadMode.SILENT) }
        load(LoadMode.INITIAL)
    }

    fun setPeriod(period: Period) {
        if (period == _state.value.period) return
        chosen = savedState.choose(period, today())
        _state.update { it.copy(period = period) }
        load(LoadMode.UPDATE)
    }

    fun onEditLimit() = savedState.keepForSheet(_state.value.period)

    /** Without the sheet the current month goes on with the days again. */
    fun onLimitClosed() {
        savedState.forgetSheet()
        if (chosen) return
        if (Period.thisMonth(today()) != _state.value.period) onNewDay()
    }

    /** The current month goes on, unless a limit is just being typed for it. */
    private fun onNewDay() {
        val month = Period.thisMonth(today())
        if (chosen || savedState.keptPeriod() != null || month == _state.value.period) return load(LoadMode.SILENT)
        _state.update { it.copy(period = month) }
        load(LoadMode.UPDATE)
    }

    fun refresh() = load(LoadMode.REFRESH)

    fun retry() = load(LoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    /** Appends the next page of transactions (called when the list nears its end). */
    fun loadMore() {
        val current = _state.value
        if (current.content !is LoadState.Success || !current.transactions.canLoadMore) return
        if (loadJob?.isActive == true || moreJob?.isActive == true) return
        val cache = pages ?: return
        val page = current.transactions.nextPage
        _state.update { it.copy(transactions = it.transactions.copy(loadingMore = true, error = null)) }
        moreJob = viewModelScope.launch {
            try {
                val result = cache.get(page)
                _state.update { s ->
                    s.copy(
                        transactions = s.transactions.copy(
                            items = s.transactions.items.mergePage(result.items),
                            nextPage = page + 1,
                            endReached = !result.hasMore || result.items.isEmpty(),
                            loadingMore = false,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(transactions = it.transactions.copy(loadingMore = false, error = e)) }
            }
        }
    }

    fun retryLoadMore() {
        _state.update { it.copy(transactions = it.transactions.copy(error = null)) }
        loadMore()
    }

    private fun load(mode: LoadMode) {
        loadJob?.cancel()
        chartJob?.cancel()
        moreJob?.cancel()
        val period = _state.value.period
        val cache = BudgetPageCache { page -> repository.budgetTransactions(budgetId, page, period.start, period.end) }
        pages = cache
        _state.update { s ->
            val idle = s.transactions.copy(loadingMore = false)
            when (mode) {
                LoadMode.INITIAL -> s.copy(
                    content = LoadState.Loading,
                    chart = LoadState.Loading,
                    transactions = BudgetTransactions(),
                    isRefreshing = false,
                    isUpdating = false,
                )
                LoadMode.REFRESH -> s.copy(isRefreshing = true, transactions = idle)
                LoadMode.UPDATE -> if (s.content is LoadState.Success) {
                    s.copy(isUpdating = true, transactions = idle)
                } else {
                    s.copy(content = LoadState.Loading, chart = LoadState.Loading, transactions = BudgetTransactions())
                }
                LoadMode.SILENT -> s.copy(transactions = idle)
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val now = today()
                var missing: Exception? = null
                val (data, first) = coroutineScope {
                    val budgets = async { repository.budgets(period.start, period.end) }
                    val primary = async { repository.primaryCurrency() }
                    val soFar = periodSoFar(period, now)?.let { async { repository.budgets(it.start, it.end) } }
                    val firstPage = async { cache.get(1) }
                    val budget = budgets.await().firstOrNull { it.id == budgetId }
                        ?: throw FireflyException.NotFound("budget $budgetId")
                    val asOf = AsOf(now, loadRowSpending(repository, listOf(budget), primary.await(), period, now) { missing = it })
                    val row = budget.toRow(primary.await(), period, asOf)
                    val spentSoFar = soFar?.await()?.firstOrNull { it.id == budgetId }?.let { budget.spentInPart(it, row.currency) }
                    val stats = budgetStats(row, period, now, spentSoFar ?: row.spentInPeriod)
                    BudgetDetailData(row = row, stats = stats, budget = budget, spending = asOf.spending) to firstPage.await()
                }
                shownPeriod = period
                // The figures are then only what the server holds against the limits: say so and try again with the next visit.
                if (missing != null) changeGate.onFailed()
                val hasChart = data.stats.elapsedDays > 0L
                _state.update { s ->
                    s.copy(
                        content = LoadState.Success(data),
                        // Keep the old chart while the new one loads after a refresh, so the card does not flash.
                        chart = if (hasChart && s.chart is LoadState.Success && mode != LoadMode.UPDATE) {
                            s.chart
                        } else {
                            LoadState.Loading
                        },
                        transactions = BudgetTransactions(
                            items = emptyList<TransactionGroup>().mergePage(first.items),
                            nextPage = 2,
                            endReached = !first.hasMore || first.items.isEmpty(),
                        ),
                        isRefreshing = false,
                        isUpdating = false,
                        transientError = missing ?: s.transientError,
                    )
                }
                if (hasChart) launchChart(cache, period, data, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                _state.update { s ->
                    val keepData = s.content is LoadState.Success && shownPeriod == period &&
                        (mode == LoadMode.REFRESH || mode == LoadMode.SILENT)
                    // The chart job was cancelled with the old load; a chart that was still loading would never finish.
                    val chart = if (s.chart is LoadState.Loading) LoadState.Error(e) else s.chart
                    when {
                        keepData && mode == LoadMode.REFRESH ->
                            s.copy(isRefreshing = false, isUpdating = false, chart = chart, transientError = e)
                        keepData -> s.copy(isRefreshing = false, isUpdating = false, chart = chart)
                        else -> s.copy(content = LoadState.Error(e), isRefreshing = false, isUpdating = false)
                    }
                }
            }
        }
    }

    /**
     * What the budget spent on the days of its limits before [period]. When they can't be read, the chart begins with what is
     * known to be spent outside of the period.
     */
    private suspend fun spentBefore(budget: Budget, row: BudgetRow, period: Period): BigDecimal {
        val days = limitedDaysBefore(row, period) ?: return BigDecimal.ZERO
        val before = try {
            repository.budgets(days.start, days.end).firstOrNull { it.id == budgetId }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return before?.let { budget.spentInPart(it, row.currency) } ?: row.spent.subtract(row.spentInPeriod).max(BigDecimal.ZERO)
    }

    /** Loads every page of the period (up to [MAX_CHART_PAGES]) and builds the chart. */
    private fun launchChart(cache: BudgetPageCache, period: Period, data: BudgetDetailData, now: LocalDate) {
        chartJob = viewModelScope.launch {
            try {
                val before = async { spentBefore(data.budget, data.row, period) }
                var groups = emptyList<TransactionGroup>()
                var page = 1
                var complete = true
                while (true) {
                    val result = cache.get(page)
                    groups = groups.mergePage(result.items)
                    if (!result.hasMore || result.items.isEmpty()) break
                    if (page >= MAX_CHART_PAGES) {
                        complete = false
                        break
                    }
                    page++
                }
                val chart = buildSpendingChart(groups, budgetId, data.row, period, now, complete, before.await())
                _state.update { it.copy(chart = LoadState.Success(chart)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(chart = LoadState.Error(e)) }
            }
        }
    }
}

/**
 * Remembers the transaction pages of one period. All access happens on the main thread (viewModelScope), so a plain
 * map is enough; a page requested twice at the same moment is simply fetched twice.
 */
private class BudgetPageCache(private val fetch: suspend (page: Int) -> Page<TransactionGroup>) {
    private val pages = HashMap<Int, Page<TransactionGroup>>()

    suspend fun get(page: Int): Page<TransactionGroup> = pages[page] ?: fetch(page).also { pages[page] = it }
}
