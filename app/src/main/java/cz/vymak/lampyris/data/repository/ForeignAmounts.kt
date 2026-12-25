package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.api.FireflyApi
import cz.vymak.lampyris.data.api.FireflyApi.Companion.PAGE_SIZE
import cz.vymak.lampyris.data.api.dto.InsightEntryDto
import cz.vymak.lampyris.data.api.dto.TransactionSplitDto
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.math.BigDecimal
import java.time.LocalDate

/*
 * The foreign amounts of payments in the insight breakdowns. With the conversion to the primary currency off the server
 * counts such a payment twice there (2 500 Kč paid as 100 € is both 2 500 Kč and 100 €), but once in the totals, in the
 * budgets and in the list of categories. A payment abroad would look like money spent in another currency, and an income
 * in euros with its amount in koruna like an income in koruna nobody has got.
 */

/** Pages of the search at a time, and a safety stop. */
private const val SEARCH_CONCURRENCY = 4
private const val MAX_SEARCH_PAGES = 200

/** The breakdowns with foreign amounts: how to find their payments and which field of a split the rows have as their id. */
internal enum class InsightBreakdown(val query: String, val rowId: (TransactionSplitDto) -> String?) {
    CATEGORY("type:withdrawal has_any_category:true", { it.categoryId }),
    NO_CATEGORY("type:withdrawal has_no_category:true", { it.categoryId }),
    NO_BUDGET("type:withdrawal has_no_budget:true", { it.budgetId }),
    EXPENSE_ACCOUNT("type:withdrawal", { it.destinationId }),
    REVENUE_ACCOUNT("type:deposit", { it.sourceId }),
}

/** More than one currency tells there may be some; without it nothing has to be asked. */
internal fun List<InsightEntryDto>.mayHaveForeignAmounts(): Boolean = distinctBy { it.currencyCode }.size > 1

/**
 * [rows] of [breakdown] in [start]..[end] with every payment only in its own currency. For a server that does not convert
 * to the primary currency.
 */
internal suspend fun FireflyApi.withoutForeignAmounts(
    rows: List<InsightEntryDto>,
    breakdown: InsightBreakdown,
    start: LocalDate,
    end: LocalDate,
): List<InsightEntryDto> {
    if (!rows.mayHaveForeignAmounts()) return rows
    val query = "${breakdown.query} foreign_amount_more:0 date_after:${start.toApi()} date_before:${end.toApi()}"
    val first = searchTransactions(query, 1, PAGE_SIZE)
    val others = coroutineScope {
        val semaphore = Semaphore(SEARCH_CONCURRENCY)
        (2..first.meta.pagination.totalPages.coerceAtMost(MAX_SEARCH_PAGES))
            .map { page -> async { semaphore.withPermit { searchTransactions(query, page, PAGE_SIZE) } } }
            .awaitAll()
    }
    // By split: pages are cut by split, so the splits of one group can be on several of them.
    val foreign = (listOf(first) + others).flatMap { it.data }.flatMap { it.attributes.transactions }
        .distinctBy { it.transactionJournalId }
        .groupBy { breakdown.rowId(it) to it.foreignCurrencyCode }
        .mapValues { (_, splits) -> splits.sumOf { it.foreignAmount.toDecimalOrNull()?.abs() ?: BigDecimal.ZERO } }
    return rows.mapNotNull { row ->
        val amount = row.difference.toDecimalOrNull()
        val extra = foreign[row.id to row.currencyCode]
        if (amount == null || extra == null) return@mapNotNull row
        // Expenses are negative, income is positive.
        val own = if (amount.signum() < 0) amount + extra else amount - extra
        if (own.signum() == 0) null else row.copy(difference = own.toPlainString())
    }
}
