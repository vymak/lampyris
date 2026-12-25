package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.spentIn
import cz.vymak.lampyris.ui.common.Period
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** The same cases as in Lampyris web (src/screens/budgets/budgetModels.test.ts). */
class BudgetModelsTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    private val eur = Currency(id = "2", code = "EUR", symbol = "€")
    private val december = Period.month(YearMonth.of(2026, 12))

    private fun day(text: String) = LocalDate.parse(text)

    private fun money(amount: String, currency: Currency = czk) = Money(BigDecimal(amount), currency)

    private fun limit(
        amount: String,
        start: String = "2026-12-01",
        end: String = "2026-12-31",
        currency: Currency = czk,
        spent: String? = null,
    ) = BudgetLimit("$start-$amount", "b", day(start), day(end), BigDecimal(amount), currency, spent?.let(::BigDecimal), null)

    private fun budget(
        id: String,
        name: String,
        limits: List<BudgetLimit> = emptyList(),
        spent: List<Money> = emptyList(),
    ) = Budget(
        id = id, name = name, active = true, spent = spent, limits = limits, autoBudgetType = null, autoBudgetAmount = null,
        autoBudgetPeriod = null, notes = null, order = null,
    )

    private fun BigDecimal?.plain(): String? = this?.stripTrailingZeros()?.toPlainString()

    // --- pace ---

    @Test
    fun statsAverageProjectAndSpreadWhatIsLeft() {
        val row = budget("1", "Jídlo", listOf(limit("3100")), listOf(money("-1500"))).toRow(czk, december)
        val stats = budgetStats(row, december, day("2026-12-15"))
        assertEquals(15, stats.elapsedDays)
        assertEquals(
            listOf("100", "3100", "94.11"),
            listOf(stats.dailyAverage, stats.projection, stats.perDayLeft).map { it.plain() },
        )
        assertEquals(17L, stats.daysLeft)

        // No projection on the first two days or after the period.
        assertNull(budgetStats(row, december, day("2026-12-02")).projection)
        val after = budgetStats(row, december, day("2027-01-10"))
        assertEquals(31, after.elapsedDays)
        assertNull(after.projection)
        assertNull(after.daysLeft)
        assertNull(budgetStats(row, december, day("2026-11-30")).dailyAverage)
    }

    @Test
    fun aPaymentEnteredAheadIsNotThePace() {
        val today = day("2026-12-10")
        val whole = budget("1", "Jídlo", listOf(limit("20000")), listOf(money("15000"))).toRow(czk, december)
        assertEquals(Period(december.start, today), periodSoFar(december, today))
        val soFar = budget("1", "Jídlo", spent = listOf(money("-3000"), money("7", eur)))
        val stats = budgetStats(whole, december, today, soFar.spentIn(czk))
        assertEquals("300", stats.dailyAverage.plain())
        // 300 a day for 31 days and 12 000 once.
        assertEquals("21300", stats.projection.plain())
        // What is left counts the payment as spent.
        assertEquals("227.27", stats.perDayLeft.plain())

        // Asked for only when something can follow in the period.
        for (other in listOf("2026-11-30", "2026-12-31", "2027-01-01")) assertNull(periodSoFar(december, day(other)), other)
    }
}
