package cz.vymak.lampyris.domain

import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * Bulk edits of many transaction groups: what a change means for one group (planBulkChange) and the runner that
 * applies it to many groups with a concurrency limit and one result per group (runBulk). Shared by the remote and the
 * demo repository.
 *
 * Firefly III has no API for this (POST data/bulk/transactions only moves every transaction of one account to
 * another), so every group is updated or deleted on its own and the caller learns which ones failed and why. Nothing
 * is retried automatically.
 */

/** One change applied to every selected group. */
sealed interface BulkChange {
    /**
     * The only splits to change, by journal id; null = every split of the groups. A search lists only the splits it has
     * found, and what the user has not seen must not change with them.
     */
    val journalIds: Set<String>?

    /** Sets the category (by name; the server creates a missing one). Null removes it. */
    data class SetCategory(val categoryName: String?, override val journalIds: Set<String>? = null) : BulkChange

    /** Sets the budget of WITHDRAWAL splits (budgets exist only on withdrawals). Null removes it. */
    data class SetBudget(val budgetId: String?, override val journalIds: Set<String>? = null) : BulkChange

    /** Adds the tags (the server creates missing ones). */
    data class AddTags(val tags: List<String>, override val journalIds: Set<String>? = null) : BulkChange

    /** Removes the tags (ignoring case). */
    data class RemoveTags(val tags: List<String>, override val journalIds: Set<String>? = null) : BulkChange

    /** Marks the splits [journalIds] as reconciled with the bank, or takes the mark off again. */
    data class SetReconciled(override val journalIds: Set<String>, val reconciled: Boolean) : BulkChange
}

enum class BulkStatus {
    /** Changed or deleted. */
    DONE,

    /** Nothing to change, e.g. it already had the category. */
    UNCHANGED,

    /** The change does not apply, see [BulkItemResult.reason]. */
    SKIPPED,

    /** See [BulkItemResult.error]. */
    FAILED,

    /** Not started because the run was stopped. */
    CANCELLED,
}

enum class BulkSkipReason {
    /** A budget change on a group without withdrawal splits. */
    NO_WITHDRAWAL,

    /** A delete answered 404. */
    ALREADY_DELETED,
}

/** The outcome of one transaction group. */
data class BulkItemResult(
    val id: String,
    val status: BulkStatus,
    val reason: BulkSkipReason? = null,
    /** Set when [status] is [BulkStatus.FAILED]. */
    val error: FireflyException? = null,
)

/** One result per requested id, in the order of the ids (duplicate ids are processed once). */
data class BulkResult(val items: List<BulkItemResult>) {
    fun count(status: BulkStatus): Int = items.count { it.status == status }
}

/**
 * @param concurrency groups processed at the same time (at least 1).
 * @param isStopped asked before each group; once true, the remaining groups are reported as [BulkStatus.CANCELLED]
 *   (running requests finish).
 * @param stopWhenDisconnected after a group failed because the server cannot be reached or refuses the token, the
 *   remaining groups are reported as [BulkStatus.CANCELLED] instead of each waiting for its own timeout.
 * @param onProgress called after every finished group, one call at a time.
 */
class BulkOptions(
    val concurrency: Int = DEFAULT_CONCURRENCY,
    val isStopped: () -> Boolean = { false },
    val stopWhenDisconnected: Boolean = false,
    val onProgress: (finished: Int, total: Int) -> Unit = { _, _ -> },
) {
    companion object {
        const val DEFAULT_CONCURRENCY = 4
    }
}

/** The new values of one split; null keeps the stored value. */
data class SplitPatch(
    val journalId: String,
    /** "" removes the category. */
    val categoryName: String? = null,
    /** "" removes the budget. */
    val budgetId: String? = null,
    val tags: List<String>? = null,
    val reconciled: Boolean? = null,
)

sealed interface BulkPlan {
    /** One patch per split that changes; splits that stay as they are get none. */
    data class Change(val patches: List<SplitPatch>) : BulkPlan
    data object Unchanged : BulkPlan
    data class Skipped(val reason: BulkSkipReason) : BulkPlan
}

/**
 * What [change] does to [group], which must be the FULL group ([FireflyRepository.transaction]), not a copy from a
 * paged list. Only withdrawals carry a budget, so a budget change on a group without withdrawals is skipped.
 */
fun planBulkChange(group: TransactionGroup, change: BulkChange): BulkPlan {
    val splits = group.splits.filter { split -> change.journalIds?.contains(split.journalId) ?: true }
    val patches = when (change) {
        is BulkChange.SetCategory -> {
            val name = change.categoryName.clean()
            // The server matches category names exactly (case included), so a different case is a change.
            splits.filter { it.categoryName.clean() != name }
                .map { SplitPatch(it.journalId, categoryName = name.orEmpty()) }
        }
        is BulkChange.SetBudget -> {
            val id = change.budgetId.clean()
            val withdrawals = splits.filter { it.type == TransactionType.WITHDRAWAL }
            if (withdrawals.isEmpty()) return BulkPlan.Skipped(BulkSkipReason.NO_WITHDRAWAL)
            withdrawals.filter { it.budgetId.clean() != id }.map { SplitPatch(it.journalId, budgetId = id.orEmpty()) }
        }
        is BulkChange.AddTags -> {
            val add = cleanTags(change.tags)
            splits.mapNotNull { split ->
                val missing = add.filter { tag -> split.tags.none { it.equals(tag, ignoreCase = true) } }
                if (missing.isEmpty()) null else SplitPatch(split.journalId, tags = split.tags + missing)
            }
        }
        is BulkChange.RemoveTags -> {
            val remove = cleanTags(change.tags)
            splits.mapNotNull { split ->
                val kept = split.tags.filter { tag -> remove.none { it.equals(tag, ignoreCase = true) } }
                if (kept.size == split.tags.size) null else SplitPatch(split.journalId, tags = kept)
            }
        }
        is BulkChange.SetReconciled ->
            splits.filter { it.reconciled != change.reconciled }
                .map { SplitPatch(it.journalId, reconciled = change.reconciled) }
    }
    return if (patches.isEmpty()) BulkPlan.Unchanged else BulkPlan.Change(patches)
}

private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

private fun cleanTags(tags: List<String>): List<String> = tags.mapNotNull { it.clean() }.distinctBy { it.lowercase() }

/**
 * Runs [work] for every distinct id, at most [BulkOptions.concurrency] at once. A single group never ends the run:
 * its failure becomes a [BulkStatus.FAILED] result, unless a backup is being restored, which would refuse all the others
 * too ([refusedByRestore]). The results keep the order of [ids].
 *
 * [onMayHaveChanged] is called once, at the end, when the run may have changed data: something was done, a write
 * failed in a way it may have been stored anyway, or the calling coroutine was cancelled while groups were running.
 */
suspend fun runBulk(
    ids: List<String>,
    options: BulkOptions = BulkOptions(),
    onMayHaveChanged: () -> Unit = {},
    work: suspend (id: String) -> BulkItemResult,
): BulkResult {
    val unique = ids.filter { it.isNotBlank() }.distinct()
    val results = arrayOfNulls<BulkItemResult>(unique.size)
    val lock = Mutex()
    var next = 0
    var finished = 0
    var interrupted = false
    var hopeless = false
    try {
        coroutineScope {
            repeat(minOf(options.concurrency.coerceAtLeast(1), unique.size)) {
                launch {
                    while (true) {
                        val index = lock.withLock { next++ }
                        if (index >= unique.size) break
                        val id = unique[index]
                        results[index] = if (hopeless || options.isStopped()) {
                            BulkItemResult(id, BulkStatus.CANCELLED)
                        } else {
                            try {
                                work(id)
                            } catch (e: CancellationException) {
                                interrupted = true
                                throw e
                            } catch (e: Exception) {
                                BulkItemResult(id, BulkStatus.FAILED, error = e.asFireflyException())
                            }
                        }
                        val error = results[index]?.error
                        if (options.stopWhenDisconnected && (error is FireflyException.Network || error is FireflyException.Unauthorized)) {
                            hopeless = true
                        }
                        if (error?.refusedByRestore == true) hopeless = true
                        lock.withLock { options.onProgress(++finished, unique.size) }
                    }
                }
            }
        }
    } finally {
        if (interrupted || results.any { it != null && it.mayHaveChanged }) onMayHaveChanged()
    }
    return BulkResult(results.map { checkNotNull(it) })
}

/** The group was changed, or its write failed in a way it may have been stored anyway. */
val BulkItemResult.mayHaveChanged: Boolean
    get() = status == BulkStatus.DONE || (status == BulkStatus.FAILED && error?.writeOutcomeUnknown == true)

private fun Exception.asFireflyException(): FireflyException =
    this as? FireflyException ?: FireflyException.Server(0, message ?: toString())
