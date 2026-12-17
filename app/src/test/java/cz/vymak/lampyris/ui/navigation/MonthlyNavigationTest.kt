package cz.vymak.lampyris.ui.navigation

import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.months.MonthlyRow
import cz.vymak.lampyris.ui.months.MonthlyRows
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.YearMonth

class MonthlyNavigationTest {

    private val november = Period.month(YearMonth.of(2026, 11))
    private val named = MonthlyRow("id:5", "5", "Jídlo", emptyList(), null)
    private val rest = MonthlyRow("name:Bez", null, "Bez", emptyList(), null)

    private fun target(rows: MonthlyRows, row: MonthlyRow) = monthlyTarget(rows, row, november)

    @Test
    fun `an amount leads to its transactions of that month`() {
        assertEquals(CategoryDetailRoute("5", "2026-11-01", "2026-11-30"), target(MonthlyRows.CATEGORIES, named))
        assertEquals(BudgetDetailRoute("5", "2026-11-01", "2026-11-30"), target(MonthlyRows.BUDGETS, named))
        assertEquals(
            InsightsRoute("MERCHANTS", "2026-11-01", "2026-11-30", "id:5"),
            target(MonthlyRows.MERCHANTS, named),
        )
        assertEquals(
            InsightsRoute("TAGS", "2026-11-01", "2026-11-30", "untagged"),
            target(MonthlyRows.TAGS, rest),
        )
    }

    @Test
    fun `without a category or a budget they are searched for`() {
        val dates = "type:withdrawal date_after:2026-11-01 date_before:2026-11-30"
        assertEquals(TransactionSearchRoute("has_no_category:true $dates"), target(MonthlyRows.CATEGORIES, rest))
        assertEquals(TransactionSearchRoute("has_no_budget:true $dates"), target(MonthlyRows.BUDGETS, rest))
    }
}
