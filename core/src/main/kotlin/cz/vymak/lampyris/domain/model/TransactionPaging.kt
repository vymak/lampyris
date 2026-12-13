package cz.vymak.lampyris.domain.model

/*
 * Paging helpers for transaction lists.
 *
 * Firefly III pages transaction lists by SPLIT (journal) rows, ordered by date, split order and id. The splits of one
 * split group can therefore land on different, even non-adjacent pages, each time as a copy of the group that holds
 * only some of its splits. Keeping the first copy of a group id ("dedupe") keeps a partial group with a wrong total
 * and split count; pages must be MERGED instead. Filtered lists (account, budget, category, search) only ever return
 * the matching splits, so merging gives exactly the splits of the filter. Detail screens load the full group with
 * FireflyRepository.transaction(id).
 */

/**
 * This copy of a group plus the splits of [other] (a copy of the same group from another page) that it does not
 * have yet, matched by journal id. Splits are kept in their split order; the first non-null title wins.
 */
fun TransactionGroup.mergedWith(other: TransactionGroup): TransactionGroup {
    if (other.id != id || other === this) return this
    val known = splits.mapNotNullTo(HashSet()) { split -> split.journalId.takeIf { it.isNotBlank() } }
    val added = other.splits.filter { split ->
        if (split.journalId.isNotBlank()) split.journalId !in known else split !in splits
    }
    if (added.isEmpty() && (title != null || other.title == null)) return this
    return copy(
        title = title ?: other.title,
        splits = (splits + added).sortedBy { it.order }, // stable: equal orders keep their page order
    )
}

/**
 * Appends a loaded [page] to the groups loaded so far: a group that is already in the list gets the splits it was
 * missing (see [mergedWith]) and keeps its position; new groups are appended in page order.
 */
fun List<TransactionGroup>.mergePage(page: List<TransactionGroup>): List<TransactionGroup> {
    if (page.isEmpty()) return this
    val merged = LinkedHashMap<String, TransactionGroup>(size + page.size)
    for (group in this) merged[group.id] = merged[group.id]?.mergedWith(group) ?: group
    for (group in page) merged[group.id] = merged[group.id]?.mergedWith(group) ?: group
    return merged.values.toList()
}
