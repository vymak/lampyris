package cz.vymak.lampyris.ui.recurrences

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.CancellationException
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

/** The paged list of transactions the recurrence has created. Groups are merged by id (see mergePage). */
@Immutable
data class CreatedTransactions(
    val items: List<TransactionGroup> = emptyList(),
    val nextPage: Int = 1,
    val endReached: Boolean = false,
    val loadingMore: Boolean = false,
    /** Failure of the last page load; the list shows a retry button. */
    val error: Throwable? = null,
) {
    val canLoadMore: Boolean get() = !endReached && !loadingMore && error == null
}

@Immutable
data class RecurrenceDetailUiState(
    val today: LocalDate,
    val content: LoadState<Recurrence> = LoadState.Loading,
    val transactions: CreatedTransactions = CreatedTransactions(loadingMore = true),
    val isRefreshing: Boolean = false,
    /** Pausing or resuming is being saved. */
    val savingActive: Boolean = false,
    val deleting: Boolean = false,
    /** "Vytvořit teď" is waiting for the server. */
    val triggering: Boolean = false,
    /**
     * Occurrence dates triggered in this session that the server answered (with or without a transaction): the API
     * has no "already created" flag and keeps listing them, so the date chooser skips them.
     */
    val triggeredDates: Set<LocalDate> = emptySet(),
) {
    val busy: Boolean get() = savingActive || deleting || triggering
}

sealed interface RecurrenceDetailEvent {
    data object Deleted : RecurrenceDetailEvent
    data class ActiveChanged(val active: Boolean) : RecurrenceDetailEvent
    /** "Vytvořit teď" created the transaction group [transactionId]. */
    data class Triggered(val transactionId: String) : RecurrenceDetailEvent
    /** "Vytvořit teď" for [date] created nothing (not an occurrence, or already created). */
    data class NothingCreated(val date: LocalDate) : RecurrenceDetailEvent
    data class Failure(val error: Throwable) : RecurrenceDetailEvent
}

/**
 * State holder of [RecurrenceDetailScreen]: the recurrence, the transactions it created (paged), pausing/resuming
 * (an update with the complete draft), creating one occurrence now ([trigger]) and deleting. Reloads after every
 * write, except after its own delete.
 */
class RecurrenceDetailViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val recurrenceId: String,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(RecurrenceDetailUiState(today = today()))
    val state: StateFlow<RecurrenceDetailUiState> = _state.asStateFlow()

    private val _events = Channel<RecurrenceDetailEvent>(Channel.BUFFERED)
    val events: Flow<RecurrenceDetailEvent> = _events.receiveAsFlow()

    private var loadJob: Job? = null
    private var moreJob: Job? = null
    private var actionJob: Job? = null

    /** Set after a successful delete: the change notification must not reload a recurrence that is gone. */
    private var deleted = false

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        changeGate = ChangeGate(viewModelScope, repository.changes, today) { if (!deleted && actionJob?.isActive != true) load(LoadMode.SILENT) }
        load(LoadMode.INITIAL)
    }

    fun refresh() = load(LoadMode.PULL)

    fun retry() = load(LoadMode.INITIAL)

    /** Appends the next page of created transactions (called when the list nears its end). */
    fun loadMore() {
        val current = _state.value
        if (current.content !is LoadState.Success || !current.transactions.canLoadMore) return
        if (loadJob?.isActive == true || moreJob?.isActive == true) return
        val page = current.transactions.nextPage
        _state.update { it.copy(transactions = it.transactions.copy(loadingMore = true, error = null)) }
        moreJob = viewModelScope.launch {
            try {
                val result = management.recurrenceTransactions(recurrenceId, page)
                _state.update { it.copy(transactions = it.transactions.appended(result, page)) }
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

    /**
     * Pauses ([active] false) or resumes the recurrence by sending its complete draft with the new flag. Only for
     * recurrences the app can edit ([isEditableInApp]); the switch is shown updated right away and reverted on failure.
     */
    fun setActive(active: Boolean) {
        val current = _state.value
        val recurrence = (current.content as? LoadState.Success)?.data ?: return
        if (current.busy || recurrence.active == active) return
        _state.update { it.copy(savingActive = true, content = LoadState.Success(recurrence.copy(active = active))) }
        actionJob = viewModelScope.launch {
            try {
                // Only `active` is sent: a full PUT would also re-send (and flatten) multi-line notes.
                val updated = management.setRecurrenceActive(recurrenceId, active)
                _state.update { it.copy(savingActive = false, content = LoadState.Success(updated)) }
                _events.send(RecurrenceDetailEvent.ActiveChanged(updated.active))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(savingActive = false, content = LoadState.Success(recurrence)) }
                _events.send(RecurrenceDetailEvent.Failure(e))
            }
            // Picks up server-side effects (e.g. recalculated occurrences) without waiting for the change event.
            load(LoadMode.SILENT)
        }
    }

    /**
     * Creates the transaction of the occurrence on [date] now (only after the user confirmed it). One request at a
     * time and no automatic retry: concurrent triggers of one date could create two transactions, while a repeated
     * one creates nothing. The recurrence and its created transactions are reloaded afterwards, also after a failure
     * (the server may have stored the transaction before the error).
     */
    fun trigger(date: LocalDate) {
        val current = _state.value
        if (current.busy || current.content !is LoadState.Success) return
        _state.update { it.copy(triggering = true) }
        actionJob = viewModelScope.launch {
            try {
                val created = management.triggerRecurrence(recurrenceId, date)
                _state.update { it.copy(triggering = false, triggeredDates = it.triggeredDates + date) }
                val group = created.firstOrNull()
                _events.send(
                    if (group != null) RecurrenceDetailEvent.Triggered(group.id) else RecurrenceDetailEvent.NothingCreated(date),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(triggering = false) }
                _events.send(RecurrenceDetailEvent.Failure(e))
            }
            load(LoadMode.SILENT)
        }
    }

    /** Deletes the recurrence (only after the user confirmed it). Transactions it created stay. */
    fun delete() {
        if (_state.value.busy) return
        _state.update { it.copy(deleting = true) }
        loadJob?.cancel()
        moreJob?.cancel()
        actionJob = viewModelScope.launch {
            try {
                management.deleteRecurrence(recurrenceId)
                deleted = true
                _events.send(RecurrenceDetailEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(deleting = false) }
                _events.send(RecurrenceDetailEvent.Failure(e))
            }
        }
    }

    private fun load(mode: LoadMode) {
        if (deleted) return
        loadJob?.cancel()
        moreJob?.cancel()
        _state.update {
            when (mode) {
                LoadMode.INITIAL -> it.copy(
                    content = LoadState.Loading,
                    transactions = CreatedTransactions(loadingMore = true),
                    isRefreshing = false,
                    today = today(),
                )
                LoadMode.PULL -> it.copy(isRefreshing = true, today = today())
                LoadMode.SILENT -> it.copy(today = today())
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val (recurrence, firstPage) = coroutineScope {
                    val page = async { attempt { management.recurrenceTransactions(recurrenceId, 1) } }
                    management.recurrence(recurrenceId) to page.await()
                }
                _state.update { state ->
                    state.copy(
                        content = LoadState.Success(recurrence),
                        isRefreshing = false,
                        transactions = firstPage.fold(
                            onSuccess = { CreatedTransactions().appended(it, 1) },
                            onFailure = { CreatedTransactions(error = it) },
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                val hasContent = _state.value.content is LoadState.Success
                _state.update { state ->
                    when {
                        hasContent && mode != LoadMode.INITIAL -> state.copy(
                            isRefreshing = false,
                            transactions = state.transactions.copy(loadingMore = false),
                        )
                        else -> state.copy(
                            content = LoadState.Error(e),
                            isRefreshing = false,
                            transactions = CreatedTransactions(),
                        )
                    }
                }
                if (hasContent && mode == LoadMode.PULL) _events.send(RecurrenceDetailEvent.Failure(e))
            }
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private enum class LoadMode { INITIAL, PULL, SILENT }
}

/** This list plus a loaded [page] (number [pageNumber]); split groups spread over pages are merged. */
private fun CreatedTransactions.appended(page: Page<TransactionGroup>, pageNumber: Int): CreatedTransactions = copy(
    items = items.mergePage(page.items),
    nextPage = pageNumber + 1,
    endReached = !page.hasMore || page.items.isEmpty(),
    loadingMore = false,
    error = null,
)
