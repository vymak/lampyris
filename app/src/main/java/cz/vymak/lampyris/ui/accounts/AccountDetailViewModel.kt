package cz.vymak.lampyris.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Range of the balance chart. Weekly ranges start a whole number of weeks before today, so the last sample of the
 * server's chart lands exactly on today (Firefly III samples at start + n * period).
 */
enum class BalanceRange(val period: ChartPeriod) {
    ONE_MONTH(ChartPeriod.DAY),
    THREE_MONTHS(ChartPeriod.DAY),
    SIX_MONTHS(ChartPeriod.WEEK),
    ONE_YEAR(ChartPeriod.WEEK);

    fun start(today: LocalDate): LocalDate = when (this) {
        ONE_MONTH -> today.minusMonths(1)
        THREE_MONTHS -> today.minusMonths(3)
        SIX_MONTHS -> today.minusWeeks(26)
        ONE_YEAR -> today.minusWeeks(52)
    }
}

/** Balance samples of one account; [values] are chart geometry only, [first]/[last] keep exact amounts. */
data class BalanceHistory(
    val dates: List<LocalDate>,
    val values: List<Double>,
    val currency: Currency?,
    val first: BigDecimal?,
    val last: BigDecimal?,
) {
    /** Change between the first and the last sample, or null with fewer than two samples. */
    val change: BigDecimal?
        get() = if (first != null && last != null && dates.size > 1) last - first else null

    companion object {
        val Empty = BalanceHistory(emptyList(), emptyList(), null, null, null)
    }
}

data class AccountDetailUiState(
    val account: LoadState<Account> = LoadState.Loading,
    val range: BalanceRange = BalanceRange.THREE_MONTHS,
    val chart: LoadState<BalanceHistory> = LoadState.Loading,
    /** Loaded transactions, newest first, deduplicated by group id. */
    val transactions: List<TransactionGroup> = emptyList(),
    /** The first page has been loaded (an empty [transactions] then means "no transactions"). */
    val transactionsLoaded: Boolean = false,
    /** The first page failed and nothing is shown. */
    val transactionsError: Throwable? = null,
    val loadingMore: Boolean = false,
    /** Loading a further page failed; the footer offers a retry. */
    val loadMoreError: Throwable? = null,
    val endReached: Boolean = false,
    /** Pull-to-refresh in progress. */
    val isRefreshing: Boolean = false,
    /** A refresh failed while data was shown: show it once in a snackbar, then call [AccountDetailViewModel.errorShown]. */
    val transientError: Throwable? = null,
) {
    val canLoadMore: Boolean
        get() = transactionsLoaded && !endReached && !loadingMore && loadMoreError == null
}

/**
 * Account detail: the account, its balance history for the selected [BalanceRange] and its transactions
 * (paged, infinite scroll). Everything reloads when [FireflyRepository.changes] emits.
 */
class AccountDetailViewModel(
    private val accountId: String,
    private val repository: FireflyRepository,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(AccountDetailUiState())
    val state: StateFlow<AccountDetailUiState> = _state.asStateFlow()

    private var accountJob: Job? = null
    private var chartJob: Job? = null
    private var pagingJob: Job? = null
    private var refreshJob: Job? = null
    private var nextPage = 1

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        refreshAll(userRefresh = false)
        changeGate = ChangeGate(viewModelScope, repository.changes) { refreshAll(userRefresh = false) }
    }

    /** Pull-to-refresh. */
    fun refresh() = refreshAll(userRefresh = true)

    /** "Zkusit znovu" after the account itself failed to load. */
    fun retry() {
        _state.update { it.copy(account = LoadState.Loading, chart = LoadState.Loading, transactionsError = null) }
        refreshAll(userRefresh = false)
    }

    fun selectRange(range: BalanceRange) {
        if (range == _state.value.range && _state.value.chart !is LoadState.Error) return
        _state.update { it.copy(range = range, chart = LoadState.Loading) }
        loadChart()
    }

    fun retryChart() {
        _state.update { it.copy(chart = LoadState.Loading) }
        loadChart()
    }

    /** Loads the next page when there is one (called when the end of the list becomes visible). */
    fun loadMore() {
        if (!_state.value.canLoadMore || pagingJob?.isActive == true) return
        loadPage(nextPage, replace = false)
    }

    /** Retry after a failed further page. */
    fun retryLoadMore() {
        _state.update { it.copy(loadMoreError = null) }
        loadMore()
    }

    /** Retry after the first page failed. */
    fun retryTransactions() {
        _state.update { it.copy(transactionsError = null) }
        loadPage(1, replace = true)
    }

    fun errorShown() {
        _state.update { it.copy(transientError = null) }
    }

    private fun refreshAll(userRefresh: Boolean) {
        if (userRefresh) _state.update { it.copy(isRefreshing = true) }
        val jobs = listOf(loadAccount(), loadChart(), loadPage(1, replace = true))
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            jobs.joinAll()
            _state.update { it.copy(isRefreshing = false) }
        }
    }

    private fun loadAccount(): Job {
        accountJob?.cancel()
        return viewModelScope.launch {
            try {
                val account = repository.account(accountId)
                _state.update { it.copy(account = LoadState.Success(account)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A deleted account (404) must not stay on screen with its balance, FAB and Edit button.
                if (_state.value.account is LoadState.Success && e !is FireflyException.NotFound) {
                    _state.update { it.copy(transientError = e) }
                } else {
                    _state.update { it.copy(account = LoadState.Error(e)) }
                }
            }
        }.also { accountJob = it }
    }

    private fun loadChart(): Job {
        chartJob?.cancel()
        val range = _state.value.range
        return viewModelScope.launch {
            try {
                val end = today()
                val series = repository.accountBalanceHistory(
                    start = range.start(end),
                    end = end,
                    period = range.period,
                    accountIds = listOf(accountId),
                )
                val history = toHistory(series.firstOrNull { it.id == accountId } ?: series.firstOrNull())
                _state.update { it.copy(chart = LoadState.Success(history)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // An old chart for another range would be misleading: show the error in the chart card.
                _state.update { it.copy(chart = LoadState.Error(e)) }
            }
        }.also { chartJob = it }
    }

    private fun loadPage(page: Int, replace: Boolean): Job {
        pagingJob?.cancel()
        if (!replace) _state.update { it.copy(loadingMore = true, loadMoreError = null) }
        return viewModelScope.launch {
            try {
                val result = repository.accountTransactions(accountId, page)
                val endReached = !result.hasMore || result.items.isEmpty()
                nextPage = page + 1
                _state.update { state ->
                    state.copy(
                        transactions = if (replace) {
                            appendDeduplicated(emptyList(), result.items)
                        } else {
                            appendDeduplicated(state.transactions, result.items)
                        },
                        transactionsLoaded = true,
                        transactionsError = null,
                        loadingMore = false,
                        loadMoreError = null,
                        endReached = endReached,
                    )
                }
            } catch (e: CancellationException) {
                if (!replace) _state.update { it.copy(loadingMore = false) }
                throw e
            } catch (e: Exception) {
                _state.update { state ->
                    when {
                        !replace -> state.copy(loadingMore = false, loadMoreError = e)
                        state.transactionsLoaded -> state.copy(transientError = state.transientError ?: e)
                        else -> state.copy(transactionsError = e)
                    }
                }
            }
        }.also { pagingJob = it }
    }

    private fun toHistory(series: ChartSeries?): BalanceHistory {
        if (series == null || series.points.isEmpty()) return BalanceHistory.Empty
        val points = series.points.sortedBy { it.date }
        return BalanceHistory(
            dates = points.map { it.date },
            values = points.map { it.value.toDouble() },
            currency = series.currency,
            first = points.first().value,
            last = points.last().value,
        )
    }
}
