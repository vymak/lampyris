package cz.vymak.lampyris.ui.categories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import java.time.YearMonth
import kotlin.coroutines.cancellation.CancellationException

/**
 * The paged transaction list of the category detail. Pages are merged by group and journal id ([mergePage]),
 * because the server pages by split.
 */
data class CategoryTransactions(
    val items: List<TransactionGroup> = emptyList(),
    val nextPage: Int = 2,
    val endReached: Boolean = false,
    val loadingMore: Boolean = false,
    /** Failure of the last "load more"; the list shows a retry button. */
    val error: Throwable? = null,
) {
    val canLoadMore: Boolean get() = !endReached && !loadingMore && error == null
}

/** State of [CategoryDetailScreen]. */
data class CategoryDetailUiState(
    val period: Period,
    val content: LoadState<CategoryDetailData> = LoadState.Loading,
    /** Last [HISTORY_MONTHS] months up to the period's last month; loads independently of [content]. */
    val history: LoadState<CategoryHistory> = LoadState.Loading,
    val transactions: CategoryTransactions = CategoryTransactions(),
    val isRefreshing: Boolean = false,
    val isUpdating: Boolean = false,
    /** The delete request is running. */
    val deleting: Boolean = false,
    val transientError: Throwable? = null,
)

class CategoryDetailViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val categoryId: String,
    private val today: () -> LocalDate = { LocalDate.now() },
    /** The period to open on (e.g. the one of the cash flow river); null = the current month. */
    initialPeriod: Period? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(CategoryDetailUiState(period = initialPeriod ?: Period.thisMonth(today())))
    val state: StateFlow<CategoryDetailUiState> = _state.asStateFlow()

    private val _events = Channel<CategoriesEvent>(Channel.BUFFERED)
    val events: Flow<CategoriesEvent> = _events.receiveAsFlow()

    private val editorController = CategoryEditorController(management, viewModelScope) { category, created ->
        _events.trySend(if (created) CategoriesEvent.Created(category) else CategoriesEvent.Updated(category))
    }

    /** The open "edit category" sheet, or null. */
    val editor: StateFlow<CategoryEditorState?> = editorController.state

    /** Set after a successful delete: later change notifications must not reload the deleted category (404). */
    private var deleted = false

    /** The period of the shown data: they stay while another one loads, but not as its own when that fails. */
    private var shownPeriod: Period? = null

    /** The user has picked the period or came with one; else it is the current month and goes on with it. */
    private var chosen = initialPeriod != null

    private var loadJob: Job? = null
    private var historyJob: Job? = null
    private var moreJob: Job? = null

    /**
     * Month the loaded (or loading) history ends with; the history is reused while the period's last month stays
     * the same. Null after a failure.
     */
    private var historyMonth: YearMonth? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        changeGate = ChangeGate(viewModelScope, repository.changes, today, ::onNewDay) { load(CategoryLoadMode.SILENT) }
        load(CategoryLoadMode.INITIAL)
    }

    fun setPeriod(period: Period) {
        if (period == _state.value.period) return
        chosen = true
        _state.update { it.copy(period = period) }
        load(CategoryLoadMode.UPDATE)
    }

    /** The current month goes on; a period the user has picked stays. */
    private fun onNewDay() {
        val month = Period.thisMonth(today())
        if (chosen || month == _state.value.period) return load(CategoryLoadMode.SILENT)
        _state.update { it.copy(period = month) }
        load(CategoryLoadMode.UPDATE)
    }

    fun refresh() = load(CategoryLoadMode.REFRESH)

    fun retry() = load(CategoryLoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    fun edit() {
        val data = (_state.value.content as? LoadState.Success)?.data ?: return
        editorController.open(data.toCategory())
    }

    fun dismissEditor() = editorController.dismiss()

    fun onEditorFieldEdited(field: CategoryField) = editorController.onFieldEdited(field)

    fun saveCategory(input: CategoryInput) = editorController.save(input)

    /**
     * Deletes the category after the user confirmed it. Its transactions stay, only without a category; the screen
     * goes back on [CategoriesEvent.Deleted].
     */
    fun delete() {
        if (_state.value.deleting || deleted) return
        if (_state.value.content !is LoadState.Success) return
        loadJob?.cancel()
        moreJob?.cancel()
        _state.update {
            it.copy(deleting = true, isRefreshing = false, transactions = it.transactions.copy(loadingMore = false))
        }
        viewModelScope.launch {
            try {
                management.deleteCategory(categoryId)
                deleted = true
                historyJob?.cancel()
                _events.trySend(CategoriesEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(deleting = false) }
                _events.trySend(CategoriesEvent.DeleteFailed(e))
            }
        }
    }

    /** Appends the next page of transactions (called when the list nears its end). */
    fun loadMore() {
        val current = _state.value
        if (current.content !is LoadState.Success || !current.transactions.canLoadMore || current.deleting) return
        if (loadJob?.isActive == true || moreJob?.isActive == true) return
        val period = current.period
        val page = current.transactions.nextPage
        _state.update { it.copy(transactions = it.transactions.copy(loadingMore = true, error = null)) }
        moreJob = viewModelScope.launch {
            try {
                val result = repository.categoryTransactions(categoryId, page, period.start, period.end)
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

    private fun load(mode: CategoryLoadMode) {
        if (deleted || _state.value.deleting) return
        loadJob?.cancel()
        moreJob?.cancel()
        val period = _state.value.period
        val lastMonth = YearMonth.from(period.end)
        val reuseHistory = mode == CategoryLoadMode.UPDATE &&
            historyMonth == lastMonth &&
            _state.value.history !is LoadState.Error
        if (!reuseHistory) loadHistory(lastMonth, keepOld = mode == CategoryLoadMode.REFRESH || mode == CategoryLoadMode.SILENT)

        _state.update { s ->
            val idle = s.transactions.copy(loadingMore = false)
            when (mode) {
                CategoryLoadMode.INITIAL -> s.copy(
                    content = LoadState.Loading,
                    transactions = CategoryTransactions(),
                    isRefreshing = false,
                    isUpdating = false,
                )
                CategoryLoadMode.REFRESH -> s.copy(isRefreshing = true, transactions = idle)
                CategoryLoadMode.UPDATE -> if (s.content is LoadState.Success) {
                    s.copy(isUpdating = true, transactions = idle)
                } else {
                    s.copy(content = LoadState.Loading, transactions = CategoryTransactions())
                }
                CategoryLoadMode.SILENT -> s.copy(transactions = idle)
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val (data, first) = coroutineScope {
                    val categories = async { repository.categories(period.start, period.end) }
                    val primary = async { repository.primaryCurrency() }
                    val firstPage = async { repository.categoryTransactions(categoryId, 1, period.start, period.end) }
                    val category = categories.await().firstOrNull { it.id == categoryId }
                        ?: throw FireflyException.NotFound("category $categoryId")
                    category.toDetail(primary.await()) to firstPage.await()
                }
                shownPeriod = period
                _state.update { s ->
                    s.copy(
                        content = LoadState.Success(data),
                        transactions = CategoryTransactions(
                            items = emptyList<TransactionGroup>().mergePage(first.items),
                            nextPage = 2,
                            endReached = !first.hasMore || first.items.isEmpty(),
                        ),
                        isRefreshing = false,
                        isUpdating = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                _state.update { s ->
                    val keepData = s.content is LoadState.Success && shownPeriod == period &&
                        (mode == CategoryLoadMode.REFRESH || mode == CategoryLoadMode.SILENT)
                    when {
                        keepData && mode == CategoryLoadMode.REFRESH ->
                            s.copy(isRefreshing = false, isUpdating = false, transientError = e)
                        keepData -> s.copy(isRefreshing = false, isUpdating = false)
                        else -> s.copy(content = LoadState.Error(e), isRefreshing = false, isUpdating = false)
                    }
                }
            }
        }
    }

    /** Loads the category in each of the [HISTORY_MONTHS] months ending with [lastMonth], in parallel. */
    private fun loadHistory(lastMonth: YearMonth, keepOld: Boolean) {
        historyJob?.cancel()
        historyMonth = lastMonth
        if (!keepOld || _state.value.history !is LoadState.Success) {
            _state.update { it.copy(history = LoadState.Loading) }
        }
        historyJob = viewModelScope.launch {
            try {
                val months = historyMonths(lastMonth)
                val (perMonth, primary) = coroutineScope {
                    val primary = async { repository.primaryCurrency() }
                    val perMonth = months
                        .map { month -> async { repository.categories(month.atDay(1), month.atEndOfMonth()) } }
                        .awaitAll()
                    perMonth to primary.await()
                }
                val history = buildCategoryHistory(categoryId, months, perMonth, primary)
                _state.update { it.copy(history = LoadState.Success(history)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                historyMonth = null
                _state.update { it.copy(history = LoadState.Error(e)) }
            }
        }
    }
}
