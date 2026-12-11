package cz.vymak.lampyris.ui.groups

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.ObjectGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/*
 * Renaming an object group, shared by the group list and the group detail. Firefly III cannot create a group
 * directly (no POST /object-groups), so the only edits are the title, the order and deleting it.
 */

/** Why a group title cannot be sent. */
enum class GroupTitleError { EMPTY, TOO_LONG, DUPLICATE }

/**
 * Local check of a group title before it is sent: not blank, at most [MAX_GROUP_TITLE_LENGTH] characters and not
 * the exact title of another group in [otherTitles] (the server checks again; depending on its database it may also
 * reject titles that differ only in letter case).
 */
fun validateGroupTitle(title: String, otherTitles: Collection<String> = emptyList()): GroupTitleError? {
    val trimmed = title.trim()
    return when {
        trimmed.isEmpty() -> GroupTitleError.EMPTY
        trimmed.length > MAX_GROUP_TITLE_LENGTH -> GroupTitleError.TOO_LONG
        trimmed in otherTitles -> GroupTitleError.DUPLICATE
        else -> null
    }
}

/**
 * The open rename dialog. [session] changes every time the dialog opens, so its text field starts from the current
 * title. [fieldError] is the server's message for the title, [failure] any other error of the last attempt.
 */
@Immutable
data class GroupRenameState(
    val group: ObjectGroup,
    val session: Int,
    val saving: Boolean = false,
    val fieldError: String? = null,
    val failure: Throwable? = null,
)

/** Runs the rename dialog of one screen; [onRenamed] is called with the stored group after a successful rename. */
internal class GroupRenameController(
    private val management: ManagementRepository,
    private val scope: CoroutineScope,
    private val onRenamed: (ObjectGroup) -> Unit,
) {
    private val _state = MutableStateFlow<GroupRenameState?>(null)
    val state: StateFlow<GroupRenameState?> = _state.asStateFlow()

    private var session = 0
    private var job: Job? = null

    fun open(group: ObjectGroup) {
        if (_state.value?.saving == true) return
        session++
        _state.value = GroupRenameState(group = group, session = session)
    }

    /** Closes the dialog unless a rename is being sent (leaving then would hide its result). */
    fun dismiss() {
        if (_state.value?.saving == true) return
        _state.value = null
    }

    fun onInputChange() = _state.update { it?.copy(fieldError = null, failure = null) }

    /** Sends [title] (trimmed); the dialog validated it with [validateGroupTitle] already. Same title = just close. */
    fun save(title: String) {
        val current = _state.value ?: return
        if (current.saving) return
        val trimmed = title.trim()
        if (validateGroupTitle(trimmed) != null) return
        if (trimmed == current.group.title) {
            _state.value = null
            return
        }
        _state.value = current.copy(saving = true, fieldError = null, failure = null)
        job?.cancel()
        job = scope.launch {
            try {
                val updated = management.updateObjectGroup(current.group.id, trimmed, order = null)
                _state.value = null
                onRenamed(updated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.Validation) {
                val message = e.fieldErrors.entries
                    .firstOrNull { (key, messages) -> key.substringBefore('.') == "title" && messages.isNotEmpty() }
                    ?.value?.firstOrNull { it.isNotBlank() }
                _state.update { state ->
                    state?.copy(saving = false, fieldError = message, failure = if (message == null) e else null)
                }
            } catch (e: Exception) {
                _state.update { it?.copy(saving = false, failure = e) }
            }
        }
    }
}

/** One-shot messages of the group screens (snackbars, navigation). */
sealed interface GroupsEvent {
    data class Renamed(val title: String) : GroupsEvent
    data class MoveFailed(val error: Throwable) : GroupsEvent
    data object Deleted : GroupsEvent
    data class DeleteFailed(val error: Throwable) : GroupsEvent
}
