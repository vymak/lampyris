package cz.vymak.lampyris.ui.insights

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.mergePage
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
 * State of [InsightsScreen].
 *
 * @param content the breakdown of [mode] in [period]; while another period or mode loads ([isUpdating]) the old
 *   breakdown stays visible (dimmed). The breakdown carries its own [InsightsBreakdown.mode].
 * @param transientError a failed pull-to-refresh while data is shown; the screen shows it once in a snackbar.
 */
data class InsightsUiState(
    val period: Period,
    val mode: InsightsMode = InsightsMode.MERCHANTS,
    val content: LoadState<InsightsBreakdown> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    val isUpdating: Boolean = false,
    val transientError: Throwable? = null,
    /**
     * What the user picked in the chart or the ranking ([InsightRow.key] or [OTHER_KEY]). Kept when the period changes,
     * so the same merchant can be compared; it has no effect while the breakdown does not contain it.
     */
    val selectedKey: String? = null,
    /** The transactions of the selected part; null while nothing (that the breakdown contains) is selected. */
    val transactions: InsightTransactions? = null,
)

/** How a load presents itself (the same as on the category and budget screens). */
internal enum class InsightsLoadMode { INITIAL, REFRESH, UPDATE, SILENT }

/**
 * Loads one insight endpoint at a time: only the selected mode for the selected period (each call makes the server
 * walk every transaction of the range, PHASE4_NOTES C.5). Results are cached per (mode, period), so switching back
 * is instant; the cache is dropped on pull-to-refresh and whenever [FireflyRepository.changes] emits (a write
 * anywhere in the app), which also reloads the visible breakdown silently.
 *
 * Selecting a slice or a row loads the transactions behind it (see InsightsTransactions.kt). The period, the mode and
 * the selection are kept in [savedState] too, so they survive a process death while a transaction is open.
 */
class InsightsViewModel(
    private val extras: ExtrasRepository,
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val today: () -> LocalDate = { LocalDate.now() },
    private val savedState: SavedStateHandle? = null,
    initialMode: InsightsMode? = null,
    initialPeriod: Period? = null,
    initialSelection: String? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(
        InsightsUiState(
            period = restoredPeriod() ?: initialPeriod ?: Period.thisMonth(today()),
            mode = InsightsMode.entries.firstOrNull { it.name == savedState?.get<String>(KEY_MODE) }
                ?: initialMode ?: InsightsMode.MERCHANTS,
            // Once the user picked something else (or nothing), that holds.
            selectedKey = if (savedState != null && KEY_SELECTION in savedState) savedState[KEY_SELECTION] else initialSelection,
        ),
    )
    val state: StateFlow<InsightsUiState> = _state.asStateFlow()

    private data class CacheKey(val mode: InsightsMode, val period: Period)

    /** Most recently used last; trimmed to [CACHE_SIZE]. Touched on the main thread only. */
    private val cache = LinkedHashMap<CacheKey, InsightsBreakdown>(16, 0.75f, true)

    /** Mode and period of the breakdown in [InsightsUiState.content] when it is a success. */
    private var shownKey: CacheKey? = null

    /** The user has picked the period or came with one; else it is the current month and goes on with it. */
    private var chosen = initialPeriod != null || restoredPeriod() != null

    private var loadJob: Job? = null

    /** Loads a page of [InsightsUiState.transactions]. */
    private var listJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        changeGate = ChangeGate(viewModelScope, repository.changes, today, ::onNewDay) {
            cache.clear()
            load(InsightsLoadMode.SILENT)
        }
        load(InsightsLoadMode.INITIAL)
    }

    /** The current month goes on; a period the user has picked stays, but its sums may have grown. */
    private fun onNewDay() {
        cache.clear()
        val month = Period.thisMonth(today())
        if (chosen || month == _state.value.period) return load(InsightsLoadMode.SILENT)
        listJob?.cancel()
        _state.update { it.copy(period = month, transactions = it.transactions?.copy(loadingMore = false)) }
        load(InsightsLoadMode.UPDATE)
    }

    fun setPeriod(period: Period) {
        if (period == _state.value.period) return
        chosen = true
        savedState?.set(KEY_START, period.start.toString())
        savedState?.set(KEY_END, period.end.toString())
        listJob?.cancel()
        _state.update { it.copy(period = period, transactions = it.transactions?.copy(loadingMore = false)) }
        showOrLoad()
    }

    fun setMode(mode: InsightsMode) {
        if (mode == _state.value.mode) return
        savedState?.set(KEY_MODE, mode.name)
        savedState?.set(KEY_SELECTION, null)
        listJob?.cancel()
        // Another mode has other rows.
        _state.update { it.copy(mode = mode, selectedKey = null, transactions = null) }
        showOrLoad()
    }

    /** Shows the transactions behind a row ([InsightRow.key]) or the [OTHER_KEY] slice; null shows the ranking again. */
    fun select(key: String?) {
        // The rows of an older breakdown (dimmed while another one loads) may belong to another mode.
        if (key == _state.value.selectedKey || (key != null && !isShownCurrent())) return
        savedState?.set(KEY_SELECTION, key)
        _state.update { it.copy(selectedKey = key) }
        showTransactions(keepItems = false)
    }

    /** Appends the next page of the selected transactions (called when the list nears its end). */
    fun loadMoreTransactions() {
        val current = _state.value.transactions ?: return
        if (!current.canLoadMore || !isShownCurrent() || listJob?.isActive == true) return
        loadTransactions(current.copy(loadingMore = true), pages = 1)
    }

    /** Repeats the page that failed. */
    fun retryTransactions() {
        val current = _state.value.transactions ?: return
        if (current.error == null || !isShownCurrent()) return
        val first = current.items.isEmpty()
        loadTransactions(current.copy(error = null, loading = first, loadingMore = !first), pages = 1)
    }

    /** Pull-to-refresh: drops the cache and reloads the visible breakdown, keeping it on screen meanwhile. */
    fun refresh() {
        cache.clear()
        load(InsightsLoadMode.REFRESH)
    }

    fun retry() = load(InsightsLoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    /** Shows the cached breakdown of the current mode and period, or loads it. */
    private fun showOrLoad() {
        val s = _state.value
        val cached = cache[CacheKey(s.mode, s.period)]
        if (cached != null) {
            loadJob?.cancel()
            shownKey = CacheKey(s.mode, s.period)
            // The cancelled job may have been a pull-to-refresh: its indicator must not stay on.
            _state.update { it.copy(content = LoadState.Success(cached), isUpdating = false, isRefreshing = false) }
            showTransactions(keepItems = false)
        } else {
            load(InsightsLoadMode.UPDATE)
        }
    }

    /** The breakdown on screen belongs to the selected mode and period (not an older one while another loads). */
    private fun isShownCurrent(): Boolean {
        val s = _state.value
        return s.content is LoadState.Success && shownKey == CacheKey(s.mode, s.period)
    }

    /**
     * Applies the selected key to the breakdown that was just shown and loads its transactions from the start. With
     * [keepItems] (a reload of the same breakdown) the pages loaded so far stay until the new ones arrive.
     */
    private fun showTransactions(keepItems: Boolean) {
        listJob?.cancel()
        val s = _state.value
        val breakdown = (s.content as? LoadState.Success)?.data ?: return
        val selection = breakdown.selectionOf(s.selectedKey)
        if (selection == InsightSelection.All) {
            _state.update { it.copy(transactions = null) }
            return
        }
        val old = s.transactions?.takeIf { keepItems && it.items.isNotEmpty() }
        if (old == null) {
            loadTransactions(InsightTransactions(selection), pages = 1)
        } else {
            loadTransactions(
                old.copy(selection = selection, loadingMore = false, reloading = true, error = null),
                pages = (old.nextPage - 1).coerceIn(1, MAX_RELOADED_PAGES),
                replace = true,
            )
        }
    }

    /**
     * Shows [target] and loads [pages] more pages into it, starting over when [replace] (its old items stay until the
     * new ones arrive, also when the reload fails).
     */
    private fun loadTransactions(target: InsightTransactions, pages: Int, replace: Boolean = false) {
        listJob?.cancel()
        val (period, mode) = _state.value.let { it.period to it.mode }
        _state.update { it.copy(transactions = target) }
        listJob = viewModelScope.launch {
            try {
                var items = if (replace) emptyList() else target.items
                var next = if (replace) 1 else target.nextPage
                var endReached = false
                val last = next + pages - 1
                while (next <= last && !endReached) {
                    val page = loadInsightTransactions(repository, management, mode, target.selection, period, next)
                    items = items.mergePage(page.items)
                    next = page.nextPage
                    endReached = page.endReached
                }
                updateTransactions(target.settled().copy(items = items, nextPage = next, endReached = endReached))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateTransactions(target.settled().copy(error = e.takeUnless { replace }))
            }
        }
    }

    private fun InsightTransactions.settled() = copy(loading = false, loadingMore = false, reloading = false)

    private fun updateTransactions(transactions: InsightTransactions) =
        _state.update { it.copy(transactions = transactions) }

    private fun load(mode: InsightsLoadMode) {
        loadJob?.cancel()
        val period = _state.value.period
        val viewMode = _state.value.mode
        val key = CacheKey(viewMode, period)
        _state.update { s ->
            when (mode) {
                InsightsLoadMode.INITIAL -> s.copy(content = LoadState.Loading, isRefreshing = false, isUpdating = false)
                InsightsLoadMode.REFRESH -> s.copy(isRefreshing = true)
                InsightsLoadMode.UPDATE -> if (s.content is LoadState.Success) {
                    s.copy(isUpdating = true)
                } else {
                    s.copy(content = LoadState.Loading)
                }
                InsightsLoadMode.SILENT -> s
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val breakdown = coroutineScope {
                    val items = async { fetch(viewMode, period) }
                    val primary = async { primaryCurrencyOrNull() }
                    insightsBreakdown(viewMode, items.await(), primary.await())
                }
                cache[key] = breakdown
                while (cache.size > CACHE_SIZE) cache.remove(cache.keys.first())
                shownKey = key
                _state.update {
                    it.copy(content = LoadState.Success(breakdown), isRefreshing = false, isUpdating = false)
                }
                showTransactions(keepItems = mode == InsightsLoadMode.REFRESH || mode == InsightsLoadMode.SILENT)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                _state.update { s ->
                    // Data of another period or mode (UPDATE in flight) must not stay on screen as if it were this one.
                    val keepData = s.content is LoadState.Success && shownKey == key &&
                        (mode == InsightsLoadMode.REFRESH || mode == InsightsLoadMode.SILENT)
                    when {
                        keepData && mode == InsightsLoadMode.REFRESH ->
                            s.copy(isRefreshing = false, isUpdating = false, transientError = e)
                        keepData -> s.copy(isRefreshing = false, isUpdating = false)
                        else -> s.copy(content = LoadState.Error(e), isRefreshing = false, isUpdating = false)
                    }
                }
            }
        }
    }

    private suspend fun fetch(mode: InsightsMode, period: Period): List<NamedAmount> = when (mode) {
        InsightsMode.MERCHANTS -> extras.expensesByCounterparty(period.start, period.end)
        InsightsMode.TAGS -> extras.expensesByTag(period.start, period.end)
        InsightsMode.INCOME -> extras.incomeByRevenue(period.start, period.end)
    }

    /** The primary currency picks the shown currency; without it the largest row's currency is used. */
    private suspend fun primaryCurrencyOrNull(): Currency? = try {
        repository.primaryCurrency()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun restoredPeriod(): Period? {
        val start = savedState?.get<String>(KEY_START) ?: return null
        val end = savedState.get<String>(KEY_END) ?: return null
        return runCatching { Period(LocalDate.parse(start), LocalDate.parse(end)) }.getOrNull()
    }

    private companion object {
        /** Breakdowns kept for instant switching (3 modes x a few periods). */
        const val CACHE_SIZE = 12

        /** Pages of transactions reloaded after a write, so the scroll position survives an edit. */
        const val MAX_RELOADED_PAGES = 4

        const val KEY_MODE = "insights_mode"
        const val KEY_START = "insights_start"
        const val KEY_END = "insights_end"
        const val KEY_SELECTION = "insights_selection"
    }
}
