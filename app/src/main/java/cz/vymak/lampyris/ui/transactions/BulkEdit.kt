package cz.vymak.lampyris.ui.transactions

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkItemResult
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.BulkResult
import cz.vymak.lampyris.domain.BulkSkipReason
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.editor.mergeTags
import cz.vymak.lampyris.ui.editor.parseTagInput
import cz.vymak.lampyris.ui.format.nameCollator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/*
 * Bulk edits of the transactions selected in the list: the value to set, the run with its progress and the summary of
 * what was done, skipped or failed. The dialog is in BulkEditDialog.kt.
 */

enum class BulkKind { CATEGORY, BUDGET, ADD_TAGS, REMOVE_TAGS, DELETE }

sealed interface BulkPhase {
    /** Asking for the value (or for the confirmation of a delete). */
    data object Input : BulkPhase

    data class Running(val finished: Int, val total: Int, val stopping: Boolean = false) : BulkPhase

    data class Result(val summary: BulkSummary) : BulkPhase
}

/** State of the open bulk edit dialog. */
@Immutable
data class BulkEditState(
    val kind: BulkKind,
    /**
     * The selected groups in the order shown. Copies from the paged list, so a split group may lack some splits: only
     * for texts and counts, the repository loads every group in full.
     */
    val groups: List<TransactionGroup>,
    val phase: BulkPhase = BulkPhase.Input,
    /** Existing categories, active budgets or tags, depending on [kind]; null until loaded (or when that failed). */
    val suggestions: List<Suggestion>? = null,
    val categoryText: String = "",
    val budget: Suggestion? = null,
    /** Tags to add. */
    val tags: List<String> = emptyList(),
    /** Text typed in the tag field and not added yet; it counts as chosen. */
    val tagInput: String = "",
    /** Tags picked for removal, out of [presentTags]. */
    val removedTags: List<String> = emptyList(),
    /** The [groups] come from a search and have only the splits it has found; only these change. */
    val partsOnly: Boolean = false,
    /**
     * Reads those of the [groups] that may lack splits the search finds too, because it is not loaded to its end. Null when
     * no group can be cut, or once they were read ([completed]).
     */
    val readCut: (suspend () -> List<TransactionGroup>)? = null,
) {
    /**
     * Some of the groups may be only parts of split transactions, as a search lists them. A part keeps the title of its
     * transaction, but so does one the search has found whole; one entered as a single split has none.
     */
    val hasParts: Boolean by lazy { partsOnly && groups.any { !it.title.isNullOrBlank() } }

    /** The splits to change ([BulkChange.journalIds]). */
    private val journalIds: Set<String>?
        get() = groups.flatMap { it.splits }.map { it.journalId }.takeIf { partsOnly && it.none(String::isBlank) }?.toSet()

    /** What "remove tags" offers. */
    val presentTags: List<String> by lazy { tagsOf(groups) }

    /** The typed category does not exist yet: the server creates it. */
    val isNewCategory: Boolean
        get() = categoryText.isNotBlank() && suggestions != null && matchingName(suggestions, categoryText) == null

    /** The change clears the field everywhere; its button says so. */
    val isRemoval: Boolean
        get() = when (val change = change) {
            is BulkChange.SetCategory -> change.categoryName == null
            is BulkChange.SetBudget -> change.budgetId == null
            else -> false
        }

    /** The change to apply; null while nothing is chosen (or for a delete). */
    val change: BulkChange?
        get() = when (kind) {
            BulkKind.CATEGORY -> BulkChange.SetCategory(existingOrTyped(categoryText).takeIf { it.isNotEmpty() }, journalIds)
            BulkKind.BUDGET -> BulkChange.SetBudget(budget?.id, journalIds)
            BulkKind.ADD_TAGS -> withTags(parseTagInput(tagInput)).takeIf { it.isNotEmpty() }?.let { BulkChange.AddTags(it, journalIds) }
            BulkKind.REMOVE_TAGS -> removedTags.takeIf { it.isNotEmpty() }?.let { BulkChange.RemoveTags(it, journalIds) }
            BulkKind.DELETE -> null
        }

    /**
     * This state with the cut groups read again. Throws when that fails: a change of the parts that happen to be loaded
     * must not pass as done.
     */
    suspend fun completed(): BulkEditState {
        val read = readCut ?: return this
        val whole = read().associateBy { it.id }
        return copy(groups = groups.map { whole[it.id] ?: it }, readCut = null)
    }

    /** [tags] plus [added], which take the spelling of existing tags that differ only in case. */
    fun withTags(added: List<String>): List<String> = mergeTags(tags, added.map(::existingOrTyped))

    private fun existingOrTyped(text: String): String = matchingName(suggestions.orEmpty(), text) ?: text.trim()
}

/** The existing name equal to [text], else the one that differs only in case, else null. */
internal fun matchingName(items: List<Suggestion>, text: String): String? {
    val typed = text.trim()
    if (typed.isEmpty()) return null
    return (items.firstOrNull { it.name == typed } ?: items.firstOrNull { it.name.equals(typed, ignoreCase = true) })?.name
}

// ---- Summary ----

/** A group that was not changed. */
@Immutable
data class BulkProblem(
    val id: String,
    val title: String,
    val status: BulkStatus,
    val reason: BulkSkipReason? = null,
    val error: FireflyException? = null,
)

@Immutable
data class BulkSummary(
    val done: Int = 0,
    val unchanged: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val cancelled: Int = 0,
    /** Everything that was not done or unchanged, failures first, in the order of the run. */
    val problems: List<BulkProblem> = emptyList(),
    /** What stays selected after the run: the failed and the cancelled groups, which may be tried again. */
    val keepSelected: Set<String> = emptySet(),
)

/** The result of a run for the dialog; [titleOf] names a group by its id. */
internal fun bulkSummary(result: BulkResult, titleOf: (String) -> String): BulkSummary {
    val (failures, others) = result.items
        .filter { it.status != BulkStatus.DONE && it.status != BulkStatus.UNCHANGED }
        .map { BulkProblem(it.id, titleOf(it.id), it.status, it.reason, it.error) }
        .partition { it.status == BulkStatus.FAILED }
    return BulkSummary(
        done = result.count(BulkStatus.DONE),
        unchanged = result.count(BulkStatus.UNCHANGED),
        skipped = result.count(BulkStatus.SKIPPED),
        failed = result.count(BulkStatus.FAILED),
        cancelled = result.count(BulkStatus.CANCELLED),
        problems = failures + others,
        keepSelected = result.items
            .filter { it.status == BulkStatus.FAILED || it.status == BulkStatus.CANCELLED }
            .mapTo(LinkedHashSet()) { it.id },
    )
}

/** How many of [groups] a budget change would touch (those with a withdrawal split). */
internal fun budgetApplicableCount(groups: List<TransactionGroup>): Int =
    groups.count { group -> group.splits.any { it.type == TransactionType.WITHDRAWAL } }

/** Tags of [groups], each name once (ignoring case, the first spelling wins), sorted. */
internal fun tagsOf(groups: List<TransactionGroup>): List<String> =
    groups.flatMap { group -> group.splits.flatMap { it.tags } }
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }
        .sortedWith(nameCollator())

// ---- Controller ----

/**
 * Runs the bulk edit dialog of one screen. [onFinished] gets the ids that stay selected, once per run and before the
 * result is shown.
 */
internal class BulkEditController(
    private val repository: FireflyRepository,
    private val scope: CoroutineScope,
    private val onFinished: (keepSelected: Set<String>) -> Unit,
) {
    private val _state = MutableStateFlow<BulkEditState?>(null)

    /** The open dialog, or null. */
    val state: StateFlow<BulkEditState?> = _state.asStateFlow()

    private var stopRequested = AtomicBoolean(false)

    /**
     * [partsOnly]: the [groups] may have only some of their splits (from a search), and only these are to change.
     * [readCut]: see [BulkEditState.readCut].
     */
    fun open(
        kind: BulkKind,
        groups: List<TransactionGroup>,
        partsOnly: Boolean = false,
        readCut: (suspend () -> List<TransactionGroup>)? = null,
    ) {
        if (groups.isEmpty() || _state.value != null) return
        val opened = BulkEditState(kind, groups, partsOnly = partsOnly, readCut = readCut)
        _state.value = opened
        if (kind == BulkKind.DELETE) return
        if (kind == BulkKind.REMOVE_TAGS) {
            if (readCut != null) scope.launch { completeTags(opened) }
            return
        }
        scope.launch {
            val loaded = try {
                when (kind) {
                    BulkKind.CATEGORY -> repository.autocompleteCategories("")
                    BulkKind.BUDGET -> repository.autocompleteBudgets("")
                    // Every tag: the autocomplete gives only the first 20.
                    else -> repository.tags().map { Suggestion(it.id, it.name) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The dialog works without suggestions: names can be typed.
                return@launch
            }
            _state.update { if (it?.kind == kind) it.copy(suggestions = loaded) else it }
        }
    }

    /** Offers also the tags of the splits that are not loaded yet. */
    private suspend fun completeTags(opened: BulkEditState) {
        val whole = try {
            opened.completed()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The run reads them again and reports the failure.
            return
        }
        input { if (it.readCut === opened.readCut) it.copy(groups = whole.groups, readCut = null) else it }
    }

    fun onCategoryChange(text: String) = input { it.copy(categoryText = text) }

    fun onBudgetChange(budget: Suggestion?) = input { it.copy(budget = budget) }

    /** A comma adds the typed tags. */
    fun onTagInputChange(text: String) = input {
        if (',' in text) it.copy(tags = it.withTags(parseTagInput(text)), tagInput = "") else it.copy(tagInput = text)
    }

    fun onTagInputCommit() = input { it.copy(tags = it.withTags(parseTagInput(it.tagInput)), tagInput = "") }

    fun onTagPick(tag: String) = input { it.copy(tags = it.withTags(listOf(tag)), tagInput = "") }

    fun onTagRemove(tag: String) = input { it.copy(tags = it.tags - tag) }

    fun onRemovedTagToggle(tag: String) = input {
        it.copy(removedTags = if (tag in it.removedTags) it.removedTags - tag else it.removedTags + tag)
    }

    /** Closes the dialog; a run must be stopped first. */
    fun dismiss() {
        if (_state.value?.phase !is BulkPhase.Running) _state.value = null
    }

    /** The groups not started yet are left alone; the running ones finish. */
    fun stop() {
        stopRequested.set(true)
        _state.update { current ->
            val phase = current?.phase
            if (phase is BulkPhase.Running) current.copy(phase = phase.copy(stopping = true)) else current
        }
    }

    fun run() {
        val current = _state.value ?: return
        if (current.phase != BulkPhase.Input) return
        if (current.change == null && current.kind != BulkKind.DELETE) return
        val ids = current.groups.map { it.id }
        val stopped = AtomicBoolean(false)
        stopRequested = stopped
        _state.value = current.copy(phase = BulkPhase.Running(finished = 0, total = ids.size))
        val options = BulkOptions(
            isStopped = stopped::get,
            onProgress = { finished, total ->
                _state.update { state ->
                    val phase = state?.phase
                    if (phase is BulkPhase.Running) state.copy(phase = phase.copy(finished = finished, total = total)) else state
                }
            },
        )
        scope.launch {
            val result = try {
                if (current.kind == BulkKind.DELETE) {
                    // Always whole transactions, so it does not matter which parts are loaded.
                    repository.deleteTransactions(ids, options)
                } else {
                    repository.updateTransactions(ids, checkNotNull(current.completed().change), options)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The repositories report per group; this is a failure before any group ran (e.g. no connection set up, or
                // the cut groups could not be read).
                val error = e as? FireflyException ?: FireflyException.Server(0, e.message ?: e.toString())
                BulkResult(ids.map { BulkItemResult(it, BulkStatus.FAILED, error = error) })
            }
            val titles = current.groups.associate { it.id to it.displayTitle }
            val summary = bulkSummary(result) { titles[it] ?: it }
            onFinished(summary.keepSelected)
            _state.update { it?.copy(phase = BulkPhase.Result(summary)) }
        }
    }

    private fun input(transform: (BulkEditState) -> BulkEditState) =
        _state.update { if (it?.phase == BulkPhase.Input) transform(it) else it }
}
