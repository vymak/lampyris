package cz.vymak.lampyris.ui.categories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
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
import kotlin.coroutines.cancellation.CancellationException

/**
 * State of [CategoriesScreen].
 *
 * @param content categories of [period]; while another period loads ([isUpdating]) the old data stays visible.
 * @param transientError a failed refresh while data is shown; the screen shows it once in a snackbar.
 */
data class CategoriesUiState(
    val period: Period,
    val content: LoadState<CategoriesData> = LoadState.Loading,
    val direction: CategoryDirection = CategoryDirection.EXPENSES,
    val showInactive: Boolean = false,
    val isRefreshing: Boolean = false,
    val isUpdating: Boolean = false,
    val transientError: Throwable? = null,
)

/** How a load presents itself in the UI (see the budgets screens, which behave the same). */
internal enum class CategoryLoadMode { INITIAL, REFRESH, UPDATE, SILENT }

/** One-shot messages of the category screens (snackbars, navigation). */
sealed interface CategoriesEvent {
    data class Created(val category: Category) : CategoriesEvent
    data class Updated(val category: Category) : CategoriesEvent
    data object Deleted : CategoriesEvent
    data class DeleteFailed(val error: Throwable) : CategoriesEvent
}

class CategoriesViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(CategoriesUiState(period = Period.thisMonth(today())))
    val state: StateFlow<CategoriesUiState> = _state.asStateFlow()

    private val _events = Channel<CategoriesEvent>(Channel.BUFFERED)
    val events: Flow<CategoriesEvent> = _events.receiveAsFlow()

    private val editorController = CategoryEditorController(management, viewModelScope) { category, created ->
        _events.trySend(if (created) CategoriesEvent.Created(category) else CategoriesEvent.Updated(category))
    }

    /** The open "new category" sheet, or null. */
    val editor: StateFlow<CategoryEditorState?> = editorController.state

    /** The period of the shown data: they stay while another one loads, but not as its own when that fails. */
    private var shownPeriod: Period? = null

    /** The user has picked the period; else it is the current month and goes on with it. */
    private var chosen = false

    private var loadJob: Job? = null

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

    fun setDirection(direction: CategoryDirection) = _state.update { it.copy(direction = direction) }

    fun refresh() = load(CategoryLoadMode.REFRESH)

    fun retry() = load(CategoryLoadMode.INITIAL)

    fun toggleInactive() = _state.update { it.copy(showInactive = !it.showInactive) }

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    fun newCategory() = editorController.open(null)

    fun dismissEditor() = editorController.dismiss()

    fun onEditorFieldEdited(field: CategoryField) = editorController.onFieldEdited(field)

    fun saveCategory(input: CategoryInput) = editorController.save(input)

    private fun load(mode: CategoryLoadMode) {
        loadJob?.cancel()
        val period = _state.value.period
        _state.update { s ->
            when (mode) {
                CategoryLoadMode.INITIAL -> s.copy(content = LoadState.Loading, isRefreshing = false, isUpdating = false)
                CategoryLoadMode.REFRESH -> s.copy(isRefreshing = true)
                CategoryLoadMode.UPDATE -> if (s.content is LoadState.Success) {
                    s.copy(isUpdating = true)
                } else {
                    s.copy(content = LoadState.Loading)
                }
                CategoryLoadMode.SILENT -> s
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val data = coroutineScope {
                    val categories = async { repository.categories(period.start, period.end) }
                    val without = async { repository.withoutCategory(period.start, period.end) }
                    val primary = async { repository.primaryCurrency() }
                    CategoriesData(primary.await(), categories.await().distinctBy { it.id }, without.await())
                }
                shownPeriod = period
                _state.update {
                    it.copy(content = LoadState.Success(data), isRefreshing = false, isUpdating = false)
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
}
