package cz.vymak.lampyris.ui.transactions

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.domain.writeOutcomeUnknown
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A transaction picked as the other side of a new link. */
@Immutable
data class LinkTarget(
    /** The search result while [loading], then the whole group (all its splits). */
    val group: TransactionGroup,
    /** The chosen split; null while a split transaction waits for the user's choice. */
    val journalId: String?,
    /** The whole group is being loaded (a search result may hold only the matching splits). */
    val loading: Boolean = false,
    /** Loading the whole group failed. */
    val error: Throwable? = null,
)

/**
 * State of the "Propojit s jinou transakcí" editor.
 *
 * @param ownGroup this transaction; [ownJournalId] is its split that gets the link (chosen when it has several).
 * @param existingLinks links of this transaction, to refuse a second link between the same two splits.
 * @param typeId the chosen link type; [manualDirection] is set once the user tapped "Prohodit směr".
 * @param query the search text; [results] the transactions it found (the most recent ones for a blank text),
 *   [searching] a newer search is running while older results are shown, [moreResults] the server has more.
 * @param creating the link is being created; [error] the last failure (shown in the editor).
 */
@Immutable
data class LinkEditorState(
    val ownGroup: TransactionGroup,
    val ownJournalId: String,
    val existingLinks: List<TransactionLink>,
    val types: LoadState<List<LinkType>> = LoadState.Loading,
    val typeId: String? = null,
    val manualDirection: LinkDirection? = null,
    val query: String = "",
    val results: LoadState<List<TransactionGroup>> = LoadState.Loading,
    val searching: Boolean = false,
    val moreResults: Boolean = false,
    val target: LinkTarget? = null,
    val notes: String = "",
    val creating: Boolean = false,
    val error: Throwable? = null,
) {
    val type: LinkType? get() = types.dataOrNull?.firstOrNull { it.id == typeId }

    val ownSplit: TransactionSplit? get() = ownGroup.splits.firstOrNull { it.journalId == ownJournalId }

    /** The chosen split of the picked transaction, once its whole group has loaded. */
    val targetSplit: TransactionSplit?
        get() = target?.takeIf { !it.loading && it.error == null }
            ?.let { picked -> picked.group.splits.firstOrNull { it.journalId == picked.journalId } }

    /** The type has two different phrases, so "Prohodit směr" changes the meaning. */
    val canSwap: Boolean get() = type?.isSymmetric == false

    /** Direction of the link to create: automatic by the transaction types until the user swaps it. */
    val direction: LinkDirection
        get() {
            val type = type
            return when {
                type == null || type.isSymmetric -> LinkDirection.OUTWARD
                manualDirection != null -> manualDirection
                else -> defaultLinkDirection(
                    ownType = ownSplit?.type ?: ownGroup.type,
                    otherType = targetSplit?.type ?: target?.group?.type,
                )
            }
        }

    /** The two chosen splits are linked already (the server allows one link per pair, any type or direction). */
    val alreadyLinked: Boolean
        get() {
            val other = targetSplit ?: return false
            return existingLinks.connects(ownJournalId, other.journalId)
        }

    val canCreate: Boolean
        get() {
            val other = targetSplit ?: return false
            return !creating && type != null && ownSplit != null && other.journalId != ownJournalId && !alreadyLinked
        }
}

/**
 * The "Propojit s jinou transakcí" editor of [TransactionDetailViewModel]: loads the link types, searches
 * transactions (debounced; the most recent ones for a blank text), loads the whole group of the picked one, keeps the
 * chosen splits, type, direction and note, and creates the link. Lives until [close] (its own child scope of
 * [parentScope]); the dialog collects [state].
 *
 * Data access is passed in as functions, so the editor is tested without repositories.
 */
@OptIn(FlowPreview::class)
class LinkEditor(
    parentScope: CoroutineScope,
    ownGroup: TransactionGroup,
    existingLinks: List<TransactionLink>,
    private val fetchLinkTypes: suspend () -> List<LinkType>,
    /** One page of transactions for a search text; the most recent ones for a blank text. */
    private val findTransactions: suspend (query: String) -> Page<TransactionGroup>,
    /** The whole group (all splits) by group id. */
    private val loadTransaction: suspend (groupId: String) -> TransactionGroup,
    private val createLink: suspend (
        linkTypeId: String,
        inwardJournalId: String,
        outwardJournalId: String,
        notes: String?,
    ) -> TransactionLink,
    /** The link was created; the caller closes the editor and shows the new row. */
    private val onCreated: (LinkRow) -> Unit,
    /** Creating failed in a way the server may still have stored it (e.g. a timeout); the caller reloads the links. */
    private val onWriteOutcomeUnknown: () -> Unit,
    private val debounceMillis: Long = SEARCH_DEBOUNCE_MS,
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))

    private val _state = MutableStateFlow(
        LinkEditorState(ownGroup = ownGroup, ownJournalId = ownGroup.first.journalId, existingLinks = existingLinks),
    )
    val state: StateFlow<LinkEditorState> = _state.asStateFlow()

    private val queryInput = MutableStateFlow("")

    /** The search to show; [SearchRequest.attempt] changes on "Zkusit znovu" to repeat the same text. */
    private val searchRequest = MutableStateFlow(SearchRequest(query = "", attempt = 0))

    private var typesJob: Job? = null
    private var pickJob: Job? = null

    init {
        loadTypes()
        scope.launch {
            // A blank text shows the most recent transactions right away; typed text waits for a pause.
            queryInput
                .debounce { text -> if (text.isBlank()) 0L else debounceMillis }
                .collect { text -> applyQuery(text.trim()) }
        }
        scope.launch {
            searchRequest.collectLatest { request -> search(request.query) }
        }
    }

    /** Stops every running request; the editor is not used afterwards. */
    fun close() {
        scope.cancel()
    }

    // ---- Link type and direction ----

    fun retryTypes() = loadTypes()

    private fun loadTypes() {
        typesJob?.cancel()
        typesJob = scope.launch {
            _state.update { it.copy(types = LoadState.Loading) }
            try {
                val types = sortLinkTypes(fetchLinkTypes())
                _state.update { current ->
                    current.copy(
                        types = LoadState.Success(types),
                        typeId = current.typeId?.takeIf { id -> types.any { it.id == id } } ?: defaultLinkTypeId(types),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(types = LoadState.Error(e)) }
            }
        }
    }

    fun selectType(typeId: String) {
        if (_state.value.creating) return
        _state.update { it.copy(typeId = typeId, error = null) }
    }

    /** "Prohodit směr": from now on the direction is the user's, also when the picked transaction changes. */
    fun swapDirection() {
        val current = _state.value
        if (current.creating || !current.canSwap) return
        _state.update { it.copy(manualDirection = current.direction.reversed(), error = null) }
    }

    /** The split of this (split) transaction that gets the link. */
    fun chooseOwnSplit(journalId: String) {
        val current = _state.value
        if (current.creating || current.ownGroup.splits.none { it.journalId == journalId }) return
        _state.update { state ->
            val target = state.target
            state.copy(
                ownJournalId = journalId,
                // A split cannot be linked to itself (two splits of this transaction can).
                target = if (target?.journalId == journalId) target.copy(journalId = null) else target,
                error = null,
            )
        }
    }

    // ---- Search ----

    fun onQueryChange(text: String) {
        _state.update { it.copy(query = text) }
        queryInput.value = text
    }

    /** Keyboard search action: search now instead of after the pause. */
    fun onSearch() = applyQuery(_state.value.query.trim())

    fun retrySearch() {
        searchRequest.update { it.copy(attempt = it.attempt + 1) }
    }

    private fun applyQuery(query: String) {
        searchRequest.update { if (it.query == query) it else it.copy(query = query) }
    }

    private suspend fun search(query: String) {
        _state.update {
            it.copy(searching = true, results = if (it.results is LoadState.Error) LoadState.Loading else it.results)
        }
        try {
            val page = findTransactions(query)
            val own = _state.value.ownGroup
            // A page may hold a split group twice (pages count splits); this transaction itself only when it has
            // several splits (two of them can be linked).
            val groups = emptyList<TransactionGroup>().mergePage(page.items).filter { it.id != own.id || own.isSplit }
            _state.update { it.copy(results = LoadState.Success(groups), searching = false, moreResults = page.hasMore) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(results = LoadState.Error(e), searching = false, moreResults = false) }
        }
    }

    // ---- Picked transaction ----

    /**
     * Picks [group] (a search result) and loads its whole group: a search result may hold only the matching
     * splits. A single split is chosen right away; for a split transaction the matching split is preselected when the
     * result held just one.
     */
    fun pick(group: TransactionGroup) {
        val current = _state.value
        if (current.creating) return
        pickJob?.cancel()
        val own = current.ownGroup
        if (group.id == own.id) {
            // Another split of this transaction: already loaded in full.
            _state.update {
                it.copy(
                    target = LinkTarget(own, journalId = initialSplit(own, preferred = null, exclude = it.ownJournalId)),
                    error = null,
                )
            }
            return
        }
        val preferred = group.splits.singleOrNull()?.journalId
        _state.update { it.copy(target = LinkTarget(group, journalId = null, loading = true), error = null) }
        pickJob = scope.launch {
            try {
                val full = loadTransaction(group.id)
                _state.update {
                    it.copy(target = LinkTarget(full, journalId = initialSplit(full, preferred, exclude = null)))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(target = it.target?.copy(loading = false, error = e)) }
            }
        }
    }

    fun retryPick() {
        val target = _state.value.target ?: return
        pick(target.group)
    }

    /** "Změnit": back to the search results. */
    fun clearTarget() {
        if (_state.value.creating) return
        pickJob?.cancel()
        _state.update { it.copy(target = null, error = null) }
    }

    fun chooseTargetSplit(journalId: String) {
        val current = _state.value
        val target = current.target ?: return
        if (current.creating || target.loading || journalId == current.ownJournalId ||
            target.group.splits.none { it.journalId == journalId }
        ) {
            return
        }
        _state.update { it.copy(target = target.copy(journalId = journalId), error = null) }
    }

    fun onNotesChange(text: String) {
        _state.update { it.copy(notes = text.take(MAX_LINK_NOTES)) }
    }

    // ---- Create ----

    fun create() {
        val current = _state.value
        if (!current.canCreate) return
        val type = current.type ?: return
        val own = current.ownSplit ?: return
        val other = current.targetSplit ?: return
        val otherGroup = current.target?.group ?: return
        val (inward, outward) = linkEndpoints(current.direction, own.journalId, other.journalId)
        val notes = current.notes.trim().ifEmpty { null }
        _state.update { it.copy(creating = true, error = null) }
        scope.launch {
            try {
                val link = createLink(type.id, inward, outward, notes)
                _state.update { it.copy(creating = false) }
                onCreated(
                    LinkRow(
                        link = link,
                        type = type,
                        direction = if (link.inwardJournalId == own.journalId) LinkDirection.OUTWARD else LinkDirection.INWARD,
                        ownJournalId = own.journalId,
                        otherGroup = otherGroup,
                        otherSplit = other,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(creating = false, error = e) }
                if (e is FireflyException && e.writeOutcomeUnknown) onWriteOutcomeUnknown()
            }
        }
    }

    /**
     * This transaction was reloaded meanwhile (e.g. after the link was stored by a timed-out request): keeps the chosen
     * split when it still exists and refreshes the links used to refuse a second link between the same splits.
     */
    fun onDetailChanged(group: TransactionGroup, links: List<TransactionLink>) {
        _state.update { current ->
            val ownJournalId = current.ownJournalId.takeIf { id -> group.splits.any { it.journalId == id } }
                ?: group.first.journalId
            current.copy(ownGroup = group, ownJournalId = ownJournalId, existingLinks = links)
        }
    }

    private data class SearchRequest(val query: String, val attempt: Int)

    internal companion object {
        const val SEARCH_DEBOUNCE_MS = 400L

        /** Firefly III accepts link notes of 1 to 32768 characters. */
        const val MAX_LINK_NOTES = 32_768

        /** The only split other than [exclude], else [preferred] when it is one of them, else none (the user chooses). */
        fun initialSplit(group: TransactionGroup, preferred: String?, exclude: String?): String? {
            val candidates = group.splits.filter { it.journalId != exclude }
            return when {
                candidates.size == 1 -> candidates.single().journalId
                preferred != null && candidates.any { it.journalId == preferred } -> preferred
                else -> null
            }
        }
    }
}
