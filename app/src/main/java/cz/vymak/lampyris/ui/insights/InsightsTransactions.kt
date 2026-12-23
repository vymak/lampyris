package cz.vymak.lampyris.ui.insights

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.matching.isCashAccountName
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period

/*
 * The transactions behind a part of the statistics: one merchant, tag or income source, the folded "Ostatní" slice or
 * the untagged rest.
 *
 * One merchant, source or tag is asked for on the server; the rest filters the pages of the period's withdrawals or
 * deposits, so a page may come out empty while later ones are not. Of a split transaction only the splits that belong
 * there are kept, so the amounts agree with the chart.
 */

sealed interface InsightSelection {
    /** Nothing narrower than the whole mode and period. */
    data object All : InsightSelection

    data class Row(val key: String, val row: InsightRow) : InsightSelection

    /** Everything outside the [named] slices. */
    data class Other(val named: List<InsightRow>, val slice: InsightSlice) : InsightSelection
}

/** State of the transactions shown instead of the ranking while something is selected. */
@Immutable
data class InsightTransactions(
    /** A [InsightSelection.Row] or [InsightSelection.Other]. */
    val selection: InsightSelection,
    val items: List<TransactionGroup> = emptyList(),
    val nextPage: Int = 1,
    /** The first page is loading and there is nothing to show yet. */
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    /** The shown items are being reloaded in the background. */
    val reloading: Boolean = false,
    val endReached: Boolean = false,
    /** The first page (when [items] is empty) or the next one failed. */
    val error: Throwable? = null,
) {
    val canLoadMore: Boolean get() = !loading && !loadingMore && !reloading && !endReached && error == null
}

internal const val OTHER_KEY = "other"
internal const val UNTAGGED_KEY = "untagged"

/** Identity of the row across reloads of the breakdown and across periods. */
internal val InsightRow.key: String
    get() = when {
        kind == InsightRowKind.UNTAGGED -> UNTAGGED_KEY
        id != null -> "id:$id"
        else -> "name:$name"
    }

/** What [key] means in this breakdown; a part that is not there (another period) means everything. */
internal fun InsightsBreakdown.selectionOf(key: String?): InsightSelection {
    if (key == null) return InsightSelection.All
    if (key == OTHER_KEY) {
        val other = slices.firstOrNull { it.isOther } ?: return InsightSelection.All
        return InsightSelection.Other(named = rows.filter { it.sliceIndex != null }, slice = other)
    }
    val row = (rows + listOfNotNull(untagged)).firstOrNull { it.key == key } ?: return InsightSelection.All
    return InsightSelection.Row(key, row)
}

/** The donut slice of the selection, or null. */
internal fun InsightsBreakdown.sliceOf(selection: InsightSelection): Int? = when (selection) {
    InsightSelection.All -> null
    is InsightSelection.Row -> selection.row.sliceIndex
    is InsightSelection.Other -> slices.indexOfFirst { it.isOther }.takeIf { it >= 0 }
}

/** What a tap on slice [index] selects: the key of its row, [OTHER_KEY], or null. */
internal fun InsightsBreakdown.keyOfSlice(index: Int?): String? = when {
    index == null -> null
    slices.getOrNull(index)?.isOther == true -> OTHER_KEY
    else -> rows.firstOrNull { it.sliceIndex == index }?.key
}

private fun TransactionSplit.isPartyOf(row: InsightRow, mode: InsightsMode): Boolean {
    val id = if (mode == InsightsMode.INCOME) sourceId else destinationId
    val name = (if (mode == InsightsMode.INCOME) sourceName else destinationName).orEmpty().trim()
    return when {
        row.id != null -> id == row.id
        row.kind == InsightRowKind.CASH -> isCashAccountName(name)
        else -> name == row.name.trim()
    }
}

/** The group with only the splits that belong to [selection], or null when none does. */
internal fun TransactionGroup.pickSplits(
    mode: InsightsMode,
    selection: InsightSelection,
    period: Period,
): TransactionGroup? {
    val type = if (mode == InsightsMode.INCOME) TransactionType.DEPOSIT else TransactionType.WITHDRAWAL
    val picked = splits.filter { split ->
        split.type == type && split.date.toLocalDate() in period && when (selection) {
            InsightSelection.All -> true
            is InsightSelection.Other -> selection.named.none { split.isPartyOf(it, mode) }
            is InsightSelection.Row -> when {
                mode != InsightsMode.TAGS -> split.isPartyOf(selection.row, mode)
                selection.row.kind == InsightRowKind.UNTAGGED -> split.tags.isEmpty()
                else -> split.tags.any { it.trim().equals(selection.row.name.trim(), ignoreCase = true) }
            }
        }
    }
    return when (picked.size) {
        0 -> null
        splits.size -> this
        else -> copy(splits = picked)
    }
}

/** Matching groups found from some page on. */
internal class InsightPage(val items: List<TransactionGroup>, val nextPage: Int, val endReached: Boolean)

/**
 * The transactions of [selection], newest first, from [firstPage] on: the first page with a match, or the end of the
 * list (pages without a match are skipped). Pages may repeat a group with other splits, so append them with
 * [cz.vymak.lampyris.domain.model.mergePage].
 */
internal suspend fun loadInsightTransactions(
    repository: FireflyRepository,
    management: ManagementRepository,
    mode: InsightsMode,
    selection: InsightSelection,
    period: Period,
    firstPage: Int,
): InsightPage {
    val id = (selection as? InsightSelection.Row)?.row?.id
    var page = firstPage
    while (true) {
        val result = when {
            id == null -> {
                val type = if (mode == InsightsMode.INCOME) TransactionListType.DEPOSIT else TransactionListType.WITHDRAWAL
                repository.transactions(page, type, period.start, period.end)
            }
            mode == InsightsMode.TAGS -> management.tagTransactions(id, page, period.start, period.end)
            else -> repository.accountTransactions(id, page, period.start, period.end)
        }
        page++
        val matches = result.items.mapNotNull { it.pickSplits(mode, selection, period) }
        val endReached = !result.hasMore || result.items.isEmpty()
        if (matches.isNotEmpty() || endReached) return InsightPage(matches, nextPage = page, endReached = endReached)
    }
}
