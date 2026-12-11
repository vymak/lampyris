package cz.vymak.lampyris.ui.tags

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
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
import kotlin.coroutines.cancellation.CancellationException

/**
 * The paged transactions of the tag detail. Pages are merged by group and journal id ([mergePage]), because the
 * server pages by split.
 */
data class TagTransactions(
    val items: List<TransactionGroup> = emptyList(),
    val nextPage: Int = 2,
    val endReached: Boolean = false,
    val loadingMore: Boolean = false,
    /** Failure of the last "load more"; the list shows a retry button. */
    val error: Throwable? = null,
) {
    val canLoadMore: Boolean get() = !endReached && !loadingMore && error == null
}

/** State of [TagDetailScreen]. [deleting]: the delete request is running. */
data class TagDetailUiState(
    val content: LoadState<Tag> = LoadState.Loading,
    val transactions: TagTransactions = TagTransactions(),
    val isRefreshing: Boolean = false,
    val deleting: Boolean = false,
    val transientError: Throwable? = null,
)

/** One-shot messages of the tag detail. */
sealed interface TagDetailEvent {
    data class Updated(val tag: Tag) : TagDetailEvent
    data object Deleted : TagDetailEvent
    data class DeleteFailed(val error: Throwable) : TagDetailEvent
}

class TagDetailViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val tagId: String,
) : ViewModel() {

    private val _state = MutableStateFlow(TagDetailUiState())
    val state: StateFlow<TagDetailUiState> = _state.asStateFlow()

    private val _events = Channel<TagDetailEvent>(Channel.BUFFERED)
    val events: Flow<TagDetailEvent> = _events.receiveAsFlow()

    private val editorController = TagEditorController(management, viewModelScope) { tag, _ ->
        _events.trySend(TagDetailEvent.Updated(tag))
    }
    val editor: StateFlow<TagEditorState?> = editorController.state

    private var loadJob: Job? = null
    private var moreJob: Job? = null

    /** Set after a successful delete: later change notifications must not reload the deleted tag (404). */
    private var deleted = false

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        load(TagLoadMode.INITIAL)
        changeGate = ChangeGate(viewModelScope, repository.changes) { load(TagLoadMode.SILENT) }
    }

    fun refresh() = load(TagLoadMode.REFRESH)

    fun retry() = load(TagLoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    fun edit() {
        val tag = (_state.value.content as? LoadState.Success)?.data ?: return
        editorController.open(tag)
    }

    fun dismissEditor() = editorController.dismiss()

    fun onEditorFieldEdited(field: TagField) = editorController.onFieldEdited(field)

    fun saveTag(input: TagInput) = editorController.save(input)

    /** Deletes the tag after the user confirmed it; its transactions stay and only lose the tag. */
    fun delete() {
        if (_state.value.deleting || deleted) return
        if (_state.value.content !is LoadState.Success) return
        loadJob?.cancel()
        moreJob?.cancel()
        _state.update { it.copy(deleting = true, isRefreshing = false, transactions = it.transactions.copy(loadingMore = false)) }
        viewModelScope.launch {
            try {
                management.deleteTag(tagId)
                deleted = true
                _events.trySend(TagDetailEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(deleting = false) }
                _events.trySend(TagDetailEvent.DeleteFailed(e))
            }
        }
    }

    /** Appends the next page of transactions (called when the list nears its end). */
    fun loadMore() {
        val current = _state.value
        if (current.content !is LoadState.Success || !current.transactions.canLoadMore || current.deleting) return
        if (loadJob?.isActive == true || moreJob?.isActive == true) return
        val page = current.transactions.nextPage
        _state.update { it.copy(transactions = it.transactions.copy(loadingMore = true, error = null)) }
        moreJob = viewModelScope.launch {
            try {
                val result = management.tagTransactions(tagId, page)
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

    private fun load(mode: TagLoadMode) {
        if (deleted || _state.value.deleting) return
        loadJob?.cancel()
        moreJob?.cancel()
        _state.update { s ->
            val idle = s.transactions.copy(loadingMore = false)
            when (mode) {
                TagLoadMode.INITIAL -> s.copy(content = LoadState.Loading, transactions = TagTransactions(), isRefreshing = false)
                TagLoadMode.REFRESH -> s.copy(isRefreshing = true, transactions = idle)
                TagLoadMode.SILENT -> s.copy(transactions = idle)
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val (tag, first) = coroutineScope {
                    val tags = async { repository.tags() }
                    val firstPage = async { management.tagTransactions(tagId, 1) }
                    val tag = tags.await().firstOrNull { it.id == tagId } ?: throw FireflyException.NotFound("tag $tagId")
                    tag to firstPage.await()
                }
                _state.update { s ->
                    s.copy(
                        content = LoadState.Success(tag),
                        transactions = TagTransactions(
                            items = emptyList<TransactionGroup>().mergePage(first.items),
                            nextPage = 2,
                            endReached = !first.hasMore || first.items.isEmpty(),
                        ),
                        isRefreshing = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { s ->
                    val keepData = s.content is LoadState.Success && mode != TagLoadMode.INITIAL
                    when {
                        keepData && mode == TagLoadMode.REFRESH -> s.copy(isRefreshing = false, transientError = e)
                        keepData -> s.copy(isRefreshing = false)
                        else -> s.copy(content = LoadState.Error(e), isRefreshing = false)
                    }
                }
            }
        }
    }
}
