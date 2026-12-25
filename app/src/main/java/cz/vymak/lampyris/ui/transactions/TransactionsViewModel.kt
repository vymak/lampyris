package cz.vymak.lampyris.ui.transactions

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.mergedWith
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

/** One day of the transaction list: its groups in server order and the day's net sum per currency. */
@Immutable
data class TransactionDay(
    val date: LocalDate,
    val groups: List<TransactionGroup>,
    /**
     * Income minus expenses of the day per currency (deposits +, withdrawals -); transfers and other types ignored. Empty for
     * a day that is not loaded whole ([unfinishedDay]).
     */
    val net: List<Money>,
)

data class TransactionsUiState(
    /** Text in the search field (applied after a 400 ms debounce). */
    val query: String = "",
    val type: TransactionListType = TransactionListType.ALL,
    /** Optional date filter; null = all time. */
    val period: Period? = null,
    /** Search text of the results currently shown (blank = plain list). */
    val shownQuery: String = "",
    val days: List<TransactionDay> = emptyList(),
    /** The first page for the current filters is loading (skeleton when [days] is empty, else a thin progress bar). */
    val loading: Boolean = true,
    /** The first page failed; [days] is empty. */
    val error: Throwable? = null,
    /** Pull-to-refresh in progress. */
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreError: Throwable? = null,
    /** The last page has been loaded. */
    val endReached: Boolean = false,
    /** One-shot error for a snackbar (a refresh failed while data is shown). */
    val message: Throwable? = null,
    /** Incremented whenever new filters replaced the list, so the screen scrolls back to the top. */
    val scrollToTopSignal: Int = 0,
    /** Ids of the groups selected for a bulk edit; may hold ids that are not loaded any more (see [selectedGroups]). */
    val selection: Set<String> = emptySet(),
) {
    /** The selected groups that are loaded, in the order shown. The list is in selection mode while there are any. */
    val selectedGroups: List<TransactionGroup> by lazy {
        if (selection.isEmpty()) emptyList() else days.flatMap { day -> day.groups.filter { it.id in selection } }
    }
    val isSelecting: Boolean get() = selectedGroups.isNotEmpty()
    val allSelected: Boolean get() = isSelecting && selectedGroups.size == days.sumOf { it.groups.size }

    val isSearch: Boolean get() = shownQuery.isNotBlank()
    val hasFilters: Boolean get() = type != TransactionListType.ALL || period != null
}

/**
 * All transactions (newest first) with server-side search, a type filter and an optional period, loaded page by page
 * (pages may repeat a group, so groups are deduplicated by id). Reloads when [FireflyRepository.changes] emits.
 * [pagesBySplits]: whether the end of a page can cut a split transaction, which only a server does.
 */
@OptIn(FlowPreview::class)
class TransactionsViewModel(
    private val repository: FireflyRepository,
    initialQuery: String? = null,
    private val pagesBySplits: suspend () -> Boolean = { true },
) : ViewModel() {

    private val _state = MutableStateFlow(TransactionsUiState(query = initialQuery.orEmpty()))
    val state: StateFlow<TransactionsUiState> = _state.asStateFlow()

    private val queryInput = MutableStateFlow(initialQuery.orEmpty())

    /** Trimmed search text the list should show (debounced). */
    private var appliedQuery = initialQuery.orEmpty().trim()

    /** Filters of the groups currently in [groups]. */
    private var shownFilter: ListFilter? = null
    private val groups = LinkedHashMap<String, TransactionGroup>()
    private var loadedPages = 0

    private var job: Job? = null
    private var generation = 0
    private var runningReload: ReloadKind? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    /** The bulk edit dialog; after a run only the failed and the stopped groups stay selected. */
    internal val bulkEditor = BulkEditController(repository, viewModelScope) { keepSelected ->
        _state.update { it.copy(selection = keepSelected) }
    }

    init {
        reload(ReloadKind.Filter)
        viewModelScope.launch {
            queryInput
                .debounce(SEARCH_DEBOUNCE_MS)
                .map { it.trim() }
                .collect { applyQuery(it) }
        }
        changeGate = ChangeGate(viewModelScope, repository.changes) { reload(ReloadKind.Silent) }
    }

    fun onQueryChange(text: String) {
        _state.update { it.copy(query = text) }
        queryInput.value = text
    }

    /** Keyboard search action: apply the text now instead of after the debounce. */
    fun onSearch() {
        applyQuery(_state.value.query.trim())
    }

    fun onClearQuery() {
        onQueryChange("")
        applyQuery("")
    }

    fun onTypeChange(type: TransactionListType) {
        if (_state.value.type == type) return
        _state.update { it.copy(type = type) }
        reload(ReloadKind.Filter)
    }

    fun onPeriodChange(period: Period?) {
        if (_state.value.period == period) return
        _state.update { it.copy(period = period) }
        reload(ReloadKind.Filter)
    }

    fun onClearFilters() {
        val current = _state.value
        if (current.type == TransactionListType.ALL && current.period == null) return
        _state.update { it.copy(type = TransactionListType.ALL, period = null) }
        reload(ReloadKind.Filter)
    }

    // ---- Selection ----

    /** Selects the group, or drops it from the selection. */
    fun toggleSelection(id: String) =
        _state.update { it.copy(selection = if (id in it.selection) it.selection - id else it.selection + id) }

    /** Selects every loaded group; when all are selected already, clears the selection. */
    fun toggleSelectAll() = _state.update { state ->
        val all = state.days.flatMapTo(LinkedHashSet()) { day -> day.groups.map { it.id } }
        state.copy(selection = if (state.allSelected) emptySet() else all)
    }

    fun clearSelection() = _state.update { it.copy(selection = emptySet()) }

    /**
     * From a search only the splits it has found change. Not in the plain list: a server pages by splits, so at the end of
     * what is loaded a transaction may lack some only because they have not come yet, and there the change is meant for all
     * of them. After a search that is not loaded to its end, split transactions are read whole first ([readWhole]).
     */
    fun openBulkEdit(kind: BulkKind) {
        val state = _state.value
        val filter = shownFilter
        val cut = if (state.isSearch && !state.endReached) cutGroups(state.selectedGroups) else emptyList()
        val readCut: (suspend () -> List<TransactionGroup>)? =
            if (filter == null || cut.isEmpty()) null else suspend { readWhole(filter, cut) }
        bulkEditor.open(kind, state.selectedGroups, partsOnly = state.isSearch, readCut = readCut)
    }

    /**
     * [cut] with all the splits the search of [filter] finds. Asked by their ids: the rest of a transaction need not be on
     * the next page (see [mergedWith]). The ids come first, so nothing left open in the user's text can swallow them.
     */
    private suspend fun readWhole(filter: ListFilter, cut: List<TransactionGroup>): List<TransactionGroup> {
        if (!pagesBySplits()) return cut
        val whole = cut.associateBy { it.id }.toMutableMap()
        for (ids in cut.map { it.id }.chunked(MAX_IDS_IN_QUERY)) {
            var number = 1
            do {
                val page = repository.searchTransactions("id:${ids.joinToString(",")} ${filter.searchQuery}", number++)
                for (group in page.items) whole[group.id]?.let { whole[group.id] = it.mergedWith(group) }
            } while (page.hasMore && page.items.isNotEmpty())
        }
        return whole.values.toList()
    }

    fun refresh() = reload(ReloadKind.Refresh)

    fun retry() = reload(ReloadKind.Filter)

    fun onMessageShown() {
        _state.update { it.copy(message = null) }
    }

    fun retryLoadMore() {
        _state.update { it.copy(loadMoreError = null) }
        loadMore()
    }

    /** Loads the next page; ignored while anything else loads, after the last page or after a paging error. */
    fun loadMore() {
        val current = _state.value
        val filter = shownFilter
        if (filter == null || loadedPages == 0 || runningReload != null) return
        if (current.loading || current.refreshing || current.loadingMore || current.endReached) return
        if (current.loadMoreError != null || current.error != null) return

        val gen = generation
        val nextPage = loadedPages + 1
        _state.update { it.copy(loadingMore = true) }
        job = viewModelScope.launch {
            try {
                val page = fetch(filter, nextPage)
                if (gen != generation) return@launch
                // Merge, not dedupe: the splits of one group can arrive on several pages (see mergedWith).
                page.items.forEach { group -> groups[group.id] = groups[group.id]?.mergedWith(group) ?: group }
                loadedPages = nextPage
                val endReached = !page.hasMore || page.items.isEmpty()
                _state.update {
                    it.copy(
                        days = groupByDay(groups.values.toList(), endReached),
                        loadingMore = false,
                        endReached = endReached,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) _state.update { it.copy(loadingMore = false, loadMoreError = e) }
            }
        }
    }

    private fun applyQuery(query: String) {
        if (query == appliedQuery) return
        appliedQuery = query
        reload(ReloadKind.Filter)
    }

    private fun reload(requested: ReloadKind) {
        // A stronger reload that is still running (e.g. new filters) must not be downgraded to a silent one.
        val running = runningReload
        val kind = if (running != null && running.strength > requested.strength) running else requested
        job?.cancel()
        val gen = ++generation
        runningReload = kind
        val current = _state.value
        val filter = ListFilter(appliedQuery, current.type, current.period)

        _state.update {
            when (kind) {
                ReloadKind.Filter -> it.copy(
                    loading = true,
                    error = null,
                    refreshing = false,
                    loadingMore = false,
                    loadMoreError = null,
                    selection = emptySet(),
                )
                ReloadKind.Refresh -> it.copy(refreshing = true, loadingMore = false, loadMoreError = null)
                ReloadKind.Silent -> it.copy(loadingMore = false, loadMoreError = null)
            }
        }

        job = viewModelScope.launch {
            try {
                // While something is selected every loaded page is kept (also by a pull to refresh), so nothing drops
                // out of the selection. Otherwise only a silent reload (after a write) keeps the pages.
                val pagesToLoad = when {
                    kind != ReloadKind.Filter && _state.value.selection.isNotEmpty() -> loadedPages.coerceAtLeast(1)
                    kind != ReloadKind.Silent -> 1
                    else -> loadedPages.coerceIn(1, MAX_SILENT_PAGES)
                }
                val fresh = LinkedHashMap<String, TransactionGroup>()
                var pagesLoaded = 0
                var endReached = false
                for (pageNumber in 1..pagesToLoad) {
                    val page = fetch(filter, pageNumber)
                    page.items.forEach { group -> fresh[group.id] = fresh[group.id]?.mergedWith(group) ?: group }
                    pagesLoaded = pageNumber
                    endReached = !page.hasMore || page.items.isEmpty()
                    if (endReached) break
                }
                if (gen != generation) return@launch
                groups.clear()
                groups.putAll(fresh)
                loadedPages = pagesLoaded
                shownFilter = filter
                runningReload = null
                _state.update {
                    it.copy(
                        shownQuery = filter.query,
                        days = groupByDay(fresh.values.toList(), endReached),
                        loading = false,
                        error = null,
                        refreshing = false,
                        loadingMore = false,
                        loadMoreError = null,
                        endReached = endReached,
                        // Groups that are gone (deleted, or beyond the reloaded pages) must not come back selected.
                        selection = it.selection.filterTo(LinkedHashSet()) { id -> id in fresh },
                        scrollToTopSignal = if (kind == ReloadKind.Filter) it.scrollToTopSignal + 1 else it.scrollToTopSignal,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                runningReload = null
                val keepData = kind != ReloadKind.Filter && _state.value.days.isNotEmpty()
                if (keepData) {
                    _state.update { it.copy(refreshing = false, loading = false, message = e) }
                } else {
                    groups.clear()
                    loadedPages = 0
                    shownFilter = null
                    _state.update {
                        it.copy(
                            shownQuery = filter.query,
                            days = emptyList(),
                            loading = false,
                            refreshing = false,
                            error = e,
                            endReached = false,
                        )
                    }
                }
            }
        }
    }

    private suspend fun fetch(filter: ListFilter, page: Int): Page<TransactionGroup> =
        if (filter.query.isNotBlank()) {
            repository.searchTransactions(filter.searchQuery, page)
        } else {
            repository.transactions(page, filter.type, filter.period?.start, filter.period?.end)
        }

    private data class ListFilter(val query: String, val type: TransactionListType, val period: Period?) {
        val searchQuery: String get() = buildSearchQuery(query, type, period)
    }

    private enum class ReloadKind(val strength: Int) {
        /** Background reload after a write; the list stays as it is until the new data arrives. */
        Silent(0),

        /** Pull-to-refresh. */
        Refresh(1),

        /** New filters or the first load: the list is replaced and scrolled to the top. */
        Filter(2),
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 400L
        const val MAX_SILENT_PAGES = 4

        /** The server takes queries of at most 500 characters. */
        const val MAX_IDS_IN_QUERY = 20
    }
}

/**
 * Firefly III search query for the user's [text] combined with the list filters as search operators: `type:` for a
 * transaction type and inclusive `date_after:` / `date_before:` for a period. The user's text is passed through, so
 * operators typed by hand (e.g. `amount_more:100`) work too.
 */
internal fun buildSearchQuery(text: String, type: TransactionListType, period: Period?): String =
    buildList {
        add(text.trim())
        if (type != TransactionListType.ALL) add("type:${type.apiValue}")
        if (period != null) {
            add("date_after:${period.start}")
            add("date_before:${period.end}")
        }
    }.filter { it.isNotEmpty() }.joinToString(" ")

/**
 * Those of the [selected] groups that may lack splits while a search is not loaded to its end. A server pages by splits, by
 * the date of each, and the splits of one transaction may have different dates (from its web interface or an import), so
 * the rest of any of them can be on a later page. A part keeps the title of its transaction; one with a single split has
 * none.
 */
internal fun cutGroups(selected: List<TransactionGroup>): List<TransactionGroup> = selected.filter { !it.title.isNullOrBlank() }

/**
 * The oldest day of the loaded [groups] while the list goes on ([endReached] false): a page usually ends in the middle of a
 * day, so the next one may bring more of it and a sum of what is loaded would be wrong. Null when every day is whole.
 */
internal fun unfinishedDay(groups: List<TransactionGroup>, endReached: Boolean): LocalDate? =
    if (endReached) null else groups.minOfOrNull { it.date.toLocalDate() }

/**
 * Groups transactions by their (server-local) date, keeping the order in which days first appear. A day that is not loaded
 * whole ([unfinishedDay]) has no net sum.
 */
internal fun groupByDay(groups: List<TransactionGroup>, endReached: Boolean = true): List<TransactionDay> {
    val unfinished = unfinishedDay(groups, endReached)
    val byDate = LinkedHashMap<LocalDate, MutableList<TransactionGroup>>()
    for (group in groups) {
        byDate.getOrPut(group.date.toLocalDate()) { ArrayList() }.add(group)
    }
    return byDate.map { (date, dayGroups) -> TransactionDay(date, dayGroups, if (date == unfinished) emptyList() else dayNet(dayGroups)) }
}

/**
 * Net sum of the groups per currency: deposits add, withdrawals subtract, transfers and other types (reconciliation,
 * opening balance, ...) are ignored. Currencies without any deposit or withdrawal are left out.
 */
internal fun dayNet(groups: List<TransactionGroup>): List<Money> {
    val sums = LinkedHashMap<String, Pair<Currency, BigDecimal>>()
    for (group in groups) {
        for (split in group.splits) {
            val signed = when (split.type) {
                TransactionType.WITHDRAWAL -> split.amount.abs().negate()
                TransactionType.DEPOSIT -> split.amount.abs()
                else -> continue
            }
            val previous = sums[split.currency.code]?.second ?: BigDecimal.ZERO
            sums[split.currency.code] = split.currency to previous.add(signed)
        }
    }
    return sums.values.map { (currency, amount) -> Money(amount, currency) }
}
