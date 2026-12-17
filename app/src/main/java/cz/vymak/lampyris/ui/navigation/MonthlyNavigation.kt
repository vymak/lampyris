package cz.vymak.lampyris.ui.navigation

import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.insights.InsightsMode
import cz.vymak.lampyris.ui.insights.UNTAGGED_KEY
import cz.vymak.lampyris.ui.months.MonthlyRow
import cz.vymak.lampyris.ui.months.MonthlyRows
import cz.vymak.lampyris.ui.transactions.buildSearchQuery

/** The route with the transactions of an amount of the monthly comparison. */
internal fun monthlyTarget(rows: MonthlyRows, row: MonthlyRow, period: Period): Any {
    val start = period.start.toString()
    val end = period.end.toString()

    // Without a category (budget) there is no page of its own.
    fun without(operator: String) =
        TransactionSearchRoute(buildSearchQuery("$operator:true", TransactionListType.WITHDRAWAL, period))

    // The statistics show exactly the month; the detail of an account or a tag would start with everything.
    fun insights(mode: InsightsMode, key: String) = InsightsRoute(mode.name, start, end, key)

    return when (rows) {
        MonthlyRows.CATEGORIES ->
            row.id?.let { CategoryDetailRoute(it, start, end) } ?: without("has_no_category")
        MonthlyRows.BUDGETS ->
            row.id?.let { BudgetDetailRoute(it, start, end) } ?: without("has_no_budget")
        MonthlyRows.MERCHANTS -> insights(InsightsMode.MERCHANTS, row.key)
        MonthlyRows.TAGS -> insights(InsightsMode.TAGS, if (row.id == null) UNTAGGED_KEY else row.key)
    }
}
