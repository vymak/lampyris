package cz.vymak.lampyris.ui.tags

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/**
 * State of [TagsScreen].
 *
 * @param content all tags, sorted by name (Czech collation).
 * @param query the search text; the screen filters [content] with [filterTags].
 * @param deletingIds tags whose delete request is running.
 * @param transientError a failed refresh while data is shown; shown once in a snackbar.
 */
data class TagsUiState(
    val content: LoadState<List<Tag>> = LoadState.Loading,
    val query: String = "",
    val isRefreshing: Boolean = false,
    val deletingIds: Set<String> = emptySet(),
    val transientError: Throwable? = null,
)

/** One-shot messages of the tag screens (snackbars, navigation). */
sealed interface TagsEvent {
    data class Created(val tag: Tag) : TagsEvent
    data class Updated(val tag: Tag) : TagsEvent
    data class Deleted(val name: String) : TagsEvent
    data class DeleteFailed(val name: String, val error: Throwable) : TagsEvent
}

internal enum class TagLoadMode { INITIAL, REFRESH, SILENT }

class TagsViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(TagsUiState())
    val state: StateFlow<TagsUiState> = _state.asStateFlow()

    private val _events = Channel<TagsEvent>(Channel.BUFFERED)
    val events: Flow<TagsEvent> = _events.receiveAsFlow()

    private val editorController = TagEditorController(management, viewModelScope) { tag, created ->
        _events.trySend(if (created) TagsEvent.Created(tag) else TagsEvent.Updated(tag))
    }
    val editor: StateFlow<TagEditorState?> = editorController.state

    private var loadJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        load(TagLoadMode.INITIAL)
        changeGate = ChangeGate(viewModelScope, repository.changes) { load(TagLoadMode.SILENT) }
    }

    fun refresh() = load(TagLoadMode.REFRESH)

    fun retry() = load(TagLoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun newTag() = editorController.open(null)

    fun editTag(tag: Tag) = editorController.open(tag)

    fun dismissEditor() = editorController.dismiss()

    fun onEditorFieldEdited(field: TagField) = editorController.onFieldEdited(field)

    fun saveTag(input: TagInput) = editorController.save(input)

    /**
     * Deletes [tag] after the user confirmed it. Its transactions stay; they only lose the tag. The row disappears
     * as soon as the server confirms.
     */
    fun deleteTag(tag: Tag) {
        if (tag.id in _state.value.deletingIds) return
        _state.update { it.copy(deletingIds = it.deletingIds + tag.id) }
        viewModelScope.launch {
            try {
                management.deleteTag(tag.id)
                _state.update { s ->
                    val content = s.content
                    s.copy(
                        deletingIds = s.deletingIds - tag.id,
                        content = if (content is LoadState.Success) {
                            LoadState.Success(content.data.filter { it.id != tag.id })
                        } else {
                            content
                        },
                    )
                }
                _events.trySend(TagsEvent.Deleted(tag.name))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(deletingIds = it.deletingIds - tag.id) }
                _events.trySend(TagsEvent.DeleteFailed(tag.name, e))
            }
        }
    }

    private fun load(mode: TagLoadMode) {
        loadJob?.cancel()
        _state.update { s ->
            when (mode) {
                TagLoadMode.INITIAL -> s.copy(content = LoadState.Loading, isRefreshing = false)
                TagLoadMode.REFRESH -> s.copy(isRefreshing = true)
                TagLoadMode.SILENT -> s
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val tags = sortTags(repository.tags().distinctBy { it.id })
                _state.update { it.copy(content = LoadState.Success(tags), isRefreshing = false) }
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

/** Tags sorted by name with Czech collation. */
internal fun sortTags(tags: List<Tag>): List<Tag> {
    val collator = Collator.getInstance(Locale.forLanguageTag("cs-CZ"))
    return tags.sortedWith { a, b -> collator.compare(a.name, b.name) }
}

/**
 * Tags whose name or description contains every word of [query], ignoring letter case and diacritics ("dovolena"
 * finds "Dovolená"). A blank query returns [tags] unchanged.
 */
fun filterTags(tags: List<Tag>, query: String): List<Tag> {
    val words = query.searchKey().split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return tags
    return tags.filter { tag ->
        val haystack = (tag.name + " " + tag.description.orEmpty()).searchKey()
        words.all { it in haystack }
    }
}

/** Lower case without diacritics and with single spaces, for search. */
internal fun String.searchKey(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD)
        .replace(DIACRITICS, "")
        .lowercase(Locale.ROOT)
        .replace(WHITESPACE, " ")
        .trim()

private val DIACRITICS = Regex("\\p{Mn}+")
private val WHITESPACE = Regex("\\s+")
