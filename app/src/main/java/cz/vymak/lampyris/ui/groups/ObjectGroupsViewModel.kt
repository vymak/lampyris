package cz.vymak.lampyris.ui.groups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.ObjectGroup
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
import kotlin.coroutines.cancellation.CancellationException

/**
 * State of [ObjectGroupsScreen].
 *
 * @param content the groups in their order.
 * @param reordering the list shows up/down buttons instead of the row menus.
 * @param movingId a move of this group is being sent; all move buttons are disabled meanwhile.
 * @param transientError a failed refresh while data is shown; shown once in a snackbar.
 */
data class ObjectGroupsUiState(
    val content: LoadState<List<ObjectGroup>> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    val reordering: Boolean = false,
    val movingId: String? = null,
    val transientError: Throwable? = null,
)

/** How a load presents itself: full-screen loading, the pull-to-refresh spinner, or nothing (after a change). */
internal enum class GroupLoadMode { INITIAL, REFRESH, SILENT }

class ObjectGroupsViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ObjectGroupsUiState())
    val state: StateFlow<ObjectGroupsUiState> = _state.asStateFlow()

    private val _events = Channel<GroupsEvent>(Channel.BUFFERED)
    val events: Flow<GroupsEvent> = _events.receiveAsFlow()

    private val renameController = GroupRenameController(management, viewModelScope) { group ->
        _events.trySend(GroupsEvent.Renamed(group.title))
    }
    val rename: StateFlow<GroupRenameState?> = renameController.state

    private var loadJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        load(GroupLoadMode.INITIAL)
        // Management writes (renames, moves, groups created in other editors) are merged into these changes.
        changeGate = ChangeGate(viewModelScope, repository.changes) { load(GroupLoadMode.SILENT) }
    }

    fun refresh() = load(GroupLoadMode.REFRESH)

    fun retry() = load(GroupLoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    fun toggleReordering() = _state.update { it.copy(reordering = !it.reordering) }

    fun startRename(group: ObjectGroup) = renameController.open(group)

    fun dismissRename() = renameController.dismiss()

    fun onRenameInputChange() = renameController.onInputChange()

    fun saveRename(title: String) = renameController.save(title)

    /**
     * Moves [groupId] one place up ([delta] = -1) or down (+1) by giving it the order of its neighbour; the server
     * shifts the groups in between and renumbers all of them. The list swaps the two rows at once and reverts when
     * the request fails.
     */
    fun move(groupId: String, delta: Int) {
        val current = _state.value
        val groups = (current.content as? LoadState.Success)?.data ?: return
        if (current.movingId != null) return
        val index = groups.indexOfFirst { it.id == groupId }
        val target = index + delta
        if (index < 0 || target !in groups.indices || delta == 0) return
        val group = groups[index]
        val neighbour = groups[target]
        val swapped = groups.toMutableList().apply {
            this[target] = group.copy(order = neighbour.order)
            this[index] = neighbour.copy(order = group.order)
        }
        loadJob?.cancel()
        _state.update { it.copy(content = LoadState.Success(swapped), movingId = groupId, isRefreshing = false) }
        viewModelScope.launch {
            try {
                management.updateObjectGroup(group.id, group.title, order = neighbour.order)
                _state.update { it.copy(movingId = null) }
                // The emitted change reloads the list with the server's final numbering.
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(content = LoadState.Success(groups), movingId = null) }
                _events.trySend(GroupsEvent.MoveFailed(e))
                load(GroupLoadMode.SILENT)
            }
        }
    }

    private fun load(mode: GroupLoadMode) {
        loadJob?.cancel()
        _state.update { s ->
            when (mode) {
                GroupLoadMode.INITIAL -> s.copy(content = LoadState.Loading, isRefreshing = false)
                GroupLoadMode.REFRESH -> s.copy(isRefreshing = true)
                GroupLoadMode.SILENT -> s
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val groups = management.objectGroups().sortedWith(compareBy<ObjectGroup> { it.order }.thenBy { it.title })
                _state.update { s ->
                    // A move in flight owns the list until it finishes.
                    if (s.movingId != null) s.copy(isRefreshing = false)
                    else s.copy(content = LoadState.Success(groups), isRefreshing = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { s ->
                    val keepData = s.content is LoadState.Success && mode != GroupLoadMode.INITIAL
                    when {
                        keepData && mode == GroupLoadMode.REFRESH -> s.copy(isRefreshing = false, transientError = e)
                        keepData -> s.copy(isRefreshing = false)
                        else -> s.copy(content = LoadState.Error(e), isRefreshing = false)
                    }
                }
            }
        }
    }
}
