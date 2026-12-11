package cz.vymak.lampyris.ui.groups

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.ObjectGroup
import cz.vymak.lampyris.domain.model.ObjectGroupMembers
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

/** One group with its members; [otherTitles] are the titles of the other groups (to check a rename locally). */
@Immutable
data class ObjectGroupDetail(
    val group: ObjectGroup,
    val members: ObjectGroupMembers,
    val otherTitles: List<String>,
) {
    val memberCount: Int
        get() = members.accounts.size + members.categories.size + members.piggyBanks.size + members.subscriptions.size
}

/** State of [ObjectGroupDetailScreen]. [deleting]: the group is being deleted (members are detached first). */
data class ObjectGroupDetailUiState(
    val content: LoadState<ObjectGroupDetail> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    val deleting: Boolean = false,
    val transientError: Throwable? = null,
)

class ObjectGroupDetailViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val groupId: String,
) : ViewModel() {

    private val _state = MutableStateFlow(ObjectGroupDetailUiState())
    val state: StateFlow<ObjectGroupDetailUiState> = _state.asStateFlow()

    private val _events = Channel<GroupsEvent>(Channel.BUFFERED)
    val events: Flow<GroupsEvent> = _events.receiveAsFlow()

    private val renameController = GroupRenameController(management, viewModelScope) { group ->
        _events.trySend(GroupsEvent.Renamed(group.title))
    }
    val rename: StateFlow<GroupRenameState?> = renameController.state

    private var loadJob: Job? = null

    /** Set after a successful delete: the group is gone, later change notifications must not reload it (404). */
    private var deleted = false

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        load(GroupLoadMode.INITIAL)
        changeGate = ChangeGate(viewModelScope, repository.changes) { load(GroupLoadMode.SILENT) }
    }

    fun refresh() = load(GroupLoadMode.REFRESH)

    fun retry() = load(GroupLoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    fun startRename() {
        val group = (_state.value.content as? LoadState.Success)?.data?.group ?: return
        renameController.open(group)
    }

    fun dismissRename() = renameController.dismiss()

    fun onRenameInputChange() = renameController.onInputChange()

    fun saveRename(title: String) = renameController.save(title)

    /**
     * Deletes the group after the user confirmed it. The repository detaches every member first, so accounts,
     * categories, piggy banks and subscriptions stay, only without a group. On failure some members may already be
     * detached; the detail reloads to show what is left.
     */
    fun delete() {
        if (_state.value.deleting || deleted) return
        if (_state.value.content !is LoadState.Success) return
        loadJob?.cancel()
        _state.update { it.copy(deleting = true, isRefreshing = false) }
        viewModelScope.launch {
            try {
                management.deleteObjectGroup(groupId)
                deleted = true
                _events.trySend(GroupsEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(deleting = false) }
                _events.trySend(GroupsEvent.DeleteFailed(e))
                load(GroupLoadMode.SILENT)
            }
        }
    }

    private fun load(mode: GroupLoadMode) {
        if (deleted || _state.value.deleting) return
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
                val detail = coroutineScope {
                    val groups = async { management.objectGroups() }
                    val members = async { management.objectGroupMembers(groupId) }
                    val all = groups.await()
                    val group = all.firstOrNull { it.id == groupId }
                        ?: throw FireflyException.NotFound("object group $groupId")
                    ObjectGroupDetail(
                        group = group,
                        members = members.await(),
                        otherTitles = all.filter { it.id != groupId }.map { it.title },
                    )
                }
                _state.update { it.copy(content = LoadState.Success(detail), isRefreshing = false) }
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
