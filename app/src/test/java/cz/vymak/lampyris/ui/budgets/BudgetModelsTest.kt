package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.spentIn
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.test.runTest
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

    // --- limits of which some are over ---

    private val year = Period.year(2026)

    private fun monthly(months: IntRange = 1..12, amount: String = "10000") = months.map {
        val month = Period.month(YearMonth.of(2026, it))
        limit(amount, month.start.toString(), month.end.toString())
    }

    /** The food of a year: 8 000 a month until November, 5 000 in December. */
    private fun food(limits: List<BudgetLimit> = monthly(), spent: String = "-93000") = budget("1", "Jídlo", limits, listOf(money(spent)))

    /** On [today], with what [budgets] spent on [days]. */
    private fun asOf(today: String, days: Period = december, vararg budgets: Budget) =
        AsOf(day(today), if (budgets.isEmpty()) emptyMap() else mapOf(days to budgets.associateBy { it.id }))

    /** What is left, for how many days and how much a day. */
    private fun told(row: BudgetRow, today: String, period: Period = year) =
        budgetStats(row, period, day(today)).let { listOf(row.remaining.plain(), it.daysLeft, it.perDayLeft.plain()) }

    @Test
    fun ofAYearIsLeftWhatThisMonthHasLeft() {
        val today = "2026-12-20"
        val inDecember = budget("1", "Jídlo", spent = listOf(money("-5000")))
        assertEquals(listOf(december), food().daysOfRow(czk, year, day(today)))
        val row = food().toRow(czk, year, asOf(today, december, inDecember))
        assertEquals(listOf("5000", 12L, "416.66"), told(row, today))
        // The whole year is still beside it.
        assertEquals(listOf("120000", "93000", 0.775f), listOf(row.limit.plain(), row.spent.plain(), row.fraction))
        val totals = buildBudgetsData(listOf(food()), czk, emptyList(), year, day(today), asOf(today, december, inDecember).spending).totals
        assertEquals(
            listOf("5000", 12L, "416.66", "120000", "93000"),
            listOf(totals.remaining.plain(), totals.daysLeft, totals.perDayLeft.plain(), totals.budgeted.plain(), totals.spent.plain()),
        )
        // Spending from before the first limit is not taken from it.
        assertEquals("5000", food(monthly(12..12)).toRow(czk, year, asOf(today, december, inDecember)).remaining.plain())
    }

    @Test
    fun aMonthOverspentInAYearThatIsNotSaysSoAndTheOtherWayRound() {
        val over = food().toRow(czk, year, asOf("2026-12-20", december, budget("1", "Jídlo", spent = listOf(money("-11000")))))
        assertEquals(listOf("-1000", true, false), listOf(over.remaining.plain(), over.overspent, over.overLimit))
        val inYear = food(spent = "-125000").toRow(czk, year, asOf("2026-12-20", december, budget("1", "Jídlo", spent = listOf(money("-5000")))))
        assertEquals(listOf("5000", false, true), listOf(inYear.remaining.plain(), inYear.overspent, inYear.overLimit))
    }

    @Test
    fun aYearThatIsOverKeepsItsResultAndAMonthNeedsNothingElse() {
        assertEquals(emptyList<Period>(), food().daysOfRow(czk, year, day("2027-01-05")))
        assertEquals(listOf("27000", null, null), told(food().toRow(czk, year, asOf("2027-01-05")), "2027-01-05"))
        val month = food(monthly(12..12), "-5000")
        assertEquals(emptyList<Period>(), month.daysOfRow(czk, december, day("2026-12-20")))
        assertEquals(listOf("5000", 12L, "416.66"), told(month.toRow(czk, december, asOf("2026-12-20")), "2026-12-20", december))
        // Nothing is left of limits that are all over.
        assertEquals(listOf("0", null, null), told(food(monthly(10..11)).toRow(czk, year, asOf("2026-12-20")), "2026-12-20"))
    }

    @Test
    fun withoutTheSpendingOfThoseDaysItIsWhatIsHeldAgainstTheLimits() {
        val limits = listOf(limit("10000", "2026-11-01", "2026-11-30", spent = "8000"), limit("10000", spent = "5000"))
        assertEquals("5000", food(limits).toRow(czk, year, asOf("2026-12-20")).remaining.plain())
    }

    // Automatic limits for a week, the next made as it begins: Monday 7 December, 200 a day.
    private val monday = "2026-12-07"
    private val weeks = listOf(limit("1400", "2026-11-30", "2026-12-06"), limit("1400", "2026-12-07", "2026-12-13"))

    private fun pocketMoney(spent: String) = budget("2", "Kapesné", weeks, listOf(money(spent)))

    private val week = Period(day("2026-12-07"), day("2026-12-13"))

    private fun thisWeek(spent: String) = asOf(monday, week, budget("2", "Kapesné", spent = listOf(money(spent))))

    @Test
    fun aWeekOfMoneyIsForAWeek() {
        assertEquals(listOf(week), pocketMoney("1200").daysOfRow(czk, december, day(monday)))
        assertEquals(listOf("1400", 7L, "200"), told(pocketMoney("1200").toRow(czk, december, thisWeek("0")), monday, december))
        assertEquals(listOf("1200", 7L, "171.42"), told(pocketMoney("1400").toRow(czk, december, thisWeek("200")), monday, december))
    }

    @Test
    fun thePaceIsComparedOnlyWithLimitsToTheEndOfThePeriod() {
        val stats = budgetStats(pocketMoney("1400").toRow(czk, december, thisWeek("200")), december, day(monday))
        assertEquals(listOf("6200", null), listOf(stats.projection.plain(), stats.projectionOver))
        val month = budget("2", "Kapesné", listOf(limit("5000")), listOf(money("1400"))).toRow(czk, december, asOf(monday))
        assertEquals("1200", budgetStats(month, december, day(monday)).projectionOver.plain())

        // Nor the pace of a year with the months made so far.
        val june = food(monthly(1..6), "55000").toRow(czk, year, asOf("2026-06-20", Period.month(YearMonth.of(2026, 6)), budget("1", "Jídlo", spent = listOf(money("5000")))))
        val inJune = budgetStats(june, year, day("2026-06-20"))
        assertEquals(listOf(11L, null), listOf(inJune.daysLeft, inJune.projectionOver))
    }

    @Test
    fun besideABudgetForTheMonthEachHasItsOwnDays() {
        val month = budget("3", "Jídlo", listOf(limit("9000")), listOf(money("6500")))
        fun totals(spent: String) =
            buildBudgetsData(listOf(pocketMoney("1400"), month), czk, emptyList(), december, day(monday), thisWeek(spent).spending).totals
                .let { listOf(it.remaining.plain(), it.daysLeft, it.perDayLeft.plain()) }
        // 1 200 for 7 days and 2 500 for 25: no number of days fits both.
        assertEquals(listOf("3700", null, "271.42"), totals("200"))
        // 600 too much this week comes from what is left for the month.
        assertEquals(listOf("1900", 25L, "76"), totals("2000"))
        assertEquals(listOf("-500", 25L, null), totals("4400"))
    }

    @Test
    fun whatIsLeftNeedsOneRequestForThoseDays() = runTest {
        val months = monthly(10..12, "1000")
        fun of(id: String, limits: List<BudgetLimit>) = budget(id, id, limits)
        val budgets = listOf(
            of("food", months), of("fun", months),
            of("week", listOf(limit("1000", "2026-12-07", "2026-12-13"), limit("1000", "2026-12-14", "2026-12-20"))),
            of("year", listOf(limit("1000", "2026-01-01", "2026-12-31"))), of("over", months.take(2)), of("none", emptyList()),
        )
        val asked = mutableListOf<String>()
        val repository = object : FireflyRepository by unsupported<FireflyRepository>() {
            override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
                asked += "$start $end"
                return budgets.map { it.copy(spent = listOf(money(start.dayOfMonth.toString()))) }
            }
        }
        suspend fun load(today: String) = loadRowSpending(repository, budgets, czk, year, day(today))
        val thisWeek = Period(day("2026-12-14"), day("2026-12-20"))
        assertEquals("14", load("2026-12-16").getValue(thisWeek).getValue("week").spentIn(czk).plain())
        assertEquals(listOf("2026-12-01 2026-12-31", "2026-12-14 2026-12-20"), asked)
        asked.clear()
        assertEquals(emptyMap<Period, Any>(), load("2027-01-02"))
        assertEquals(emptyList<String>(), asked)
    }
}
