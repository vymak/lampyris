package cz.vymak.lampyris.ui.plan

import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import cz.vymak.lampyris.ui.budgets.AmountInput
import cz.vymak.lampyris.ui.budgets.parseAmountInput
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.format.amountInputFilter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

internal val CZK = Currency(id = "1", code = "CZK", symbol = "Kč")
internal val EUR = Currency(id = "2", code = "EUR", symbol = "€")
internal val TODAY: LocalDate = LocalDate.of(2026, 12, 17)

internal fun limit(amount: String, start: String, end: String, currency: Currency = CZK) =
    BudgetLimit("$start/$amount", "b", LocalDate.parse(start), LocalDate.parse(end), BigDecimal(amount), currency, null, null)

internal fun monthly(amount: String, month: Period, currency: Currency = CZK) =
    limit(amount, month.start.toString(), month.end.toString(), currency)

internal fun budget(
    id: String,
    name: String = id,
    order: Int? = null,
    active: Boolean = true,
    spent: List<Money> = emptyList(),
    limits: List<BudgetLimit> = emptyList(),
    autoType: String? = null,
    autoAmount: String? = null,
    autoPeriod: String? = "monthly",
    autoCurrency: String? = null,
) = Budget(id, name, active, spent, limits, autoType, autoAmount?.let(::BigDecimal), autoPeriod.takeIf { autoType != null }, null, order, autoCurrency)

private fun spent(amount: String, currency: Currency = CZK) = listOf(Money(BigDecimal(amount), currency))

class BudgetPlanLogicTest {

    private val months = plannableMonths(TODAY)
    private val dec = months[0]
    private val jan = months[1]
    private val feb = months[2]

    /** Spending of September to December and the limit of every past month. */
    private fun past(id: String, vararg values: String, limit: String? = null) = pastMonths(TODAY).mapIndexed { i, month ->
        PastBudgets(month, listOf(budget(id, spent = spent(values[i]), limits = listOfNotNull(limit?.let { monthly(it, month) }))))
    }

    private fun rows(planned: List<Budget>, past: List<PastBudgets> = emptyList()) = planRows(planned, months, past, CZK, TODAY)

    private fun assertAmount(expected: String?, actual: BigDecimal?) =
        assertEquals(expected, actual?.stripTrailingZeros()?.toPlainString())

    private val food = rows(
        listOf(budget("1", "Jídlo", order = 1, limits = listOf(monthly("10000", jan))), budget("2", "Doprava", order = 2)),
        past("1", "9000", "9600", "10260", "4000"),
    )

    @Test
    fun `three whole months, the current one and a year ahead`() {
        assertEquals(listOf(9, 10, 11, 12), pastMonths(TODAY).map { it.start.monthValue })
        assertEquals(13, months.size)
        assertEquals(Period.month(YearMonth.of(2027, 12)), months.last())
    }

    @Test
    fun `active budgets in the user's order with the average of whole months`() {
        val planned = listOf(
            budget("2", "Zábava", order = 2),
            budget("1", "Jídlo", order = 1, limits = listOf(monthly("10000", jan))),
            budget("3", "Staré", active = false),
        )
        val rows = rows(planned, past("1", "9000", "9600", "10200", "4000", limit = "9500"))
        assertEquals(listOf("Jídlo", "Zábava"), rows.map { it.name })
        assertAmount("9600", rows[0].average)
        assertEquals(listOf("9000", "9600", "10200", "4000"), rows[0].past.map { it.spent.toPlainString() })
        assertTrue(rows[0].past.all { it.limit?.toPlainString() == "9500" })
        assertEquals(PlanCell.Limit(BigDecimal("10000"), null), rows[0].cells[jan.start])
        assertEquals(PlanCell.Limit(null, null), rows[0].cells[feb.start])
        assertNull(rows[1].average)
    }

    @Test
    fun `months before the first spending are not averaged`() =
        assertAmount("2000", rows(listOf(budget("1")), past("1", "0", "4000", "0", "100"))[0].average)

    @Test
    fun `a limit with other dates is only shown by its share`() {
        val (row) = rows(listOf(budget("1", limits = listOf(limit("36500", "2027-01-01", "2027-12-31")))))
        assertAmount("3100", (row.cells[jan.start] as PlanCell.Covered).amount)
        assertTrue(row.cells[dec.start] is PlanCell.Limit)
        assertEquals(emptyList<PlanChange>(), planChanges(listOf(row), months, mapOf(cellKey("1", jan) to "5")))
    }

    @Test
    fun `a past month has what was spent in it and its share of a limit with other dates`() {
        val yearly = limit("36500", "2026-01-01", "2026-12-31")
        val history = pastMonths(TODAY).zip(listOf("0", "0", "36500", "100")) { month, amount ->
            PastBudgets(month, listOf(budget("1", spent = spent(amount) + spent("7", EUR), limits = listOf(yearly))))
        }
        val (row) = rows(listOf(budget("1", limits = listOf(yearly))), history)
        assertEquals(
            listOf("0" to "3000", "0" to "3100", "36500" to "3000", "100" to "3100"),
            row.past.map { it.spent.toPlainString() to it.limit!!.stripTrailingZeros().toPlainString() },
        )
    }

    @Test
    fun `a monthly auto-budget is announced for the months to come`() {
        val rows = rows(listOf(budget("1", autoType = "reset", autoAmount = "3000"), budget("2")))
        assertAmount("3000", expectedLimit(rows[0], jan, emptyMap()))
        assertNull(expectedLimit(rows[1], jan, emptyMap()))
        assertAmount("3000", plannedTotal(rows, jan, emptyMap(), CZK))
        // The first day of the running month is over.
        assertNull(expectedLimit(rows[0], dec, emptyMap()))
    }

    /** Kind, amount and whether the auto-budget is yet to set it: the cell of a budget with an automatic limit. */
    private fun cellOf(
        period: String,
        amount: String,
        month: Period = jan,
        type: String = "reset",
        ownLedger: Boolean = false,
        limits: List<BudgetLimit> = emptyList(),
    ): String {
        val budget = budget("1", limits = limits, autoType = type, autoAmount = amount, autoPeriod = period, autoCurrency = "CZK")
        fun BigDecimal?.plain() = this?.stripTrailingZeros()?.toPlainString()
        return when (val cell = planRows(listOf(budget), months, emptyList(), CZK, TODAY, ownLedger).single().cells.getValue(month.start)) {
            is PlanCell.Limit -> "limit ${cell.amount.plain()} ${cell.auto.plain()}"
            is PlanCell.Covered -> "covered ${cell.amount.plain()} ${cell.auto}"
        }
    }

    @Test
    fun `other auto-budgets count with their share of the months to come`() {
        val same = listOf("daily" to "100", "weekly" to "700", "quarterly" to "9000", "half_year" to "18100", "yearly" to "36500")
        for ((period, amount) in same) assertEquals("covered 3100 true", cellOf(period, amount), period)
        // Of the running month those yet to be set: from the Mondays 21 and 28 December 7 days and 4 of the next 7.
        assertEquals("covered 1100 true", cellOf("weekly", "700", dec))
        assertEquals("limit null null", cellOf("quarterly", "9000", dec), "the quarter has begun long ago")
    }

    @Test
    fun `an auto-budget adds to other limits, but not over one with the same dates`() {
        val year = limit("36500", "2027-01-01", "2027-12-31")
        assertEquals("covered 3600 true", cellOf("monthly", "500", limits = listOf(year)))
        assertEquals("covered 3100 false", cellOf("yearly", "99", limits = listOf(year)))
        val inEuros = limit("1", "2027-01-01", "2027-12-31", EUR)
        assertEquals("limit 500 null", cellOf("yearly", "99", limits = listOf(monthly("500", jan), inEuros)))
    }

    @Test
    fun `a half-year limit the server fails to set is not promised, the phone sets it`() {
        for (type in listOf("rollover", "adjusted")) {
            assertEquals("limit null null", cellOf("half_year", "18100", type = type))
            assertEquals("covered 3100 true", cellOf("half_year", "18100", type = type, ownLedger = true))
        }
        assertEquals("covered 3100 true", cellOf("quarterly", "9000", type = "rollover"))
    }

    @Test
    fun `the share of a quarterly auto-budget is neither copied nor filled over`() {
        val quarter = rows(
            listOf(budget("1", limits = listOf(limit("9000", "2026-10-01", "2026-12-31")), autoType = "reset", autoAmount = "9000", autoPeriod = "quarterly")),
            past("1", "500", "500", "500", "500"),
        )
        assertAmount("3032.61", expectedLimit(quarter[0], dec, emptyMap()))
        assertAmount("3100", plannedTotal(quarter, jan, emptyMap(), CZK))
        for (source in FillSource.entries) assertTrue(fillMonth(quarter, months, emptyMap(), jan, source).isEmpty(), "$source")
        assertEquals(emptyList<PlanChange>(), planChanges(quarter, months, mapOf(cellKey("1", jan) to "5")))
    }

    @Test
    fun `a budget stays in its currency when no future limit says which`() {
        val euros = pastMonths(TODAY).map { PastBudgets(it, listOf(budget("1", spent = spent("5", EUR), limits = listOf(monthly("100", it, EUR))))) }
        assertEquals("EUR", rows(listOf(budget("1")), euros)[0].currency.code)
        val onlySpent = listOf(PastBudgets(dec, listOf(budget("1", spent = spent("5", EUR)))))
        assertEquals("EUR", rows(listOf(budget("1")), onlySpent)[0].currency.code)

        val both = listOf(PastBudgets(dec, listOf(budget("1", spent = spent("5") + spent("5", EUR)))))
        val (auto) = rows(listOf(budget("1", autoType = "reset", autoAmount = "10", autoCurrency = "EUR")), both)
        assertEquals("EUR", auto.currency.code)
        assertAmount("10", expectedLimit(auto, jan, emptyMap()))
        // Its amount is never taken for crowns.
        val (limited) = rows(
            listOf(budget("1", limits = listOf(monthly("500", jan)), autoType = "reset", autoAmount = "10", autoCurrency = "EUR")),
            both,
        )
        assertEquals("CZK", limited.currency.code)
        assertNull(expectedLimit(limited, feb, emptyMap()))
    }

    @Test
    fun `currencies are never added up`() {
        val rows = rows(
            listOf(
                budget("1", "A", limits = listOf(monthly("100", jan, EUR))),
                budget("2", "B", limits = listOf(monthly("500", jan), monthly("20", jan, EUR))),
            ),
            past("1", "50", "50", "50", "50"),
        )
        assertEquals(listOf("EUR", "CZK"), rows.map { it.currency.code })
        assertEquals(listOf(false, true), rows.map { it.otherCurrencies })
        assertAmount("500", plannedTotal(rows, jan, emptyMap(), CZK))
        // Spent in crowns, limited in euros: no average in euros.
        assertNull(rows[0].average)
    }

    @Test
    fun `typed texts become changes`() {
        val edits = mapOf(cellKey("1", jan) to "10 500", cellKey("1", feb) to "9000+500", cellKey("2", jan) to "")
        val changes = planChanges(food, months, edits)
        assertEquals(listOf(jan to "10500", feb to "9500"), changes.map { it.month to it.to?.stripTrailingZeros()?.toPlainString() })
        assertEquals(listOf("10000", null), changes.map { it.from?.toPlainString() })
        assertAmount("10500", plannedTotal(food, jan, edits, CZK))
    }

    @Test
    fun `an emptied field removes the limit, the stored amount is no change`() {
        assertEquals(listOf(null), planChanges(food, months, mapOf(cellKey("1", jan) to " ")).map { it.to })
        assertTrue(planChanges(food, months, mapOf(cellKey("1", jan) to "10000,00")).isEmpty())
    }

    @Test
    fun `what is no limit is reported and not written`() {
        val problems = mapOf("abc" to AmountInput.Invalid, "-5" to AmountInput.Negative, "0" to AmountInput.Zero)
        for ((typed, problem) in problems) {
            val edits = mapOf(cellKey("1", jan) to typed)
            assertEquals(problem, planProblem(food, months, edits)?.input)
            assertTrue(planChanges(food, months, edits).isEmpty())
            // The total keeps counting with the stored limit.
            assertAmount("10000", plannedTotal(food, jan, edits, CZK))
        }
    }

    @Test
    fun `stored edits are forgotten`() {
        val edits = mapOf(cellKey("1", jan) to "10000", cellKey("2", jan) to "300", cellKey("2", feb) to "x")
        assertEquals(setOf(cellKey("2", jan), cellKey("2", feb)), pruneEdits(food, months, edits).keys)
    }

    @Test
    fun `copying takes the month before, also what was just typed`() {
        val filled = fillMonth(food, months, mapOf(cellKey("2", jan) to "700"), feb, FillSource.PREVIOUS)
        assertEquals(mapOf(cellKey("1", feb) to BigDecimal("10000"), cellKey("2", feb) to BigDecimal("700")), filled)
        assertTrue(fillMonth(food, months, mapOf(cellKey("1", feb) to "10000"), feb, FillSource.PREVIOUS).isEmpty())
        // The current month takes the last whole one.
        val limited = rows(listOf(budget("1")), past("1", "1", "1", "1", "1", limit = "9500"))
        assertAmount("9500", fillMonth(limited, months, emptyMap(), dec, FillSource.PREVIOUS)[cellKey("1", dec)])
    }

    @Test
    fun `copying leaves a month to the auto-budget`() {
        val growing = rows(
            listOf(budget("1", limits = listOf(monthly("900", jan)), autoType = "rollover", autoAmount = "800")),
            past("1", "500", "500", "500", "500"),
        )
        assertTrue(growing[0].carriesOver)
        assertTrue(fillMonth(growing, months, emptyMap(), feb, FillSource.PREVIOUS).isEmpty())
        assertAmount("500", fillMonth(growing, months, emptyMap(), feb, FillSource.AVERAGE)[cellKey("1", feb)])
        val removed = planChanges(growing, months, mapOf(cellKey("1", jan) to "")).single()
        assertNull(removed.to)
        assertAmount("800", removed.auto)
    }

    @Test
    fun `the average is rounded up`() {
        assertAmount("9700", fillMonth(food, months, emptyMap(), feb, FillSource.AVERAGE)[cellKey("1", feb)])
        assertEquals(listOf("9700", "9600", "440", "43"), listOf("9620", "9600", "431", "42.1").map { roundUpLimit(BigDecimal(it)).toPlainString() })
    }

    @Test
    fun `limits changed elsewhere are noticed`() {
        val changes = planChanges(food, months, mapOf(cellKey("1", jan) to "10500", cellKey("2", jan) to "300"))
        fun names(vararg fresh: Budget) = changedElsewhere(changes, fresh.toList(), TODAY).map { it.budgetName }
        val same = budget("1", limits = listOf(monthly("10000.00", jan)))
        assertEquals(emptyList<String>(), names(same, budget("2")))
        assertEquals(listOf("Jídlo", "Doprava"), names(budget("1", limits = listOf(monthly("9000", jan))), budget("2", limits = listOf(monthly("200", jan)))))
        assertEquals(listOf("Jídlo", "Doprava"), names(budget("1"), budget("2", limits = listOf(limit("3650", "2027-01-01", "2027-12-31")))))
        assertEquals(listOf("Jídlo", "Doprava"), names(same.copy(active = false)))
    }

    @Test
    fun `income is averaged since the first month with any`() {
        val whole = pastMonths(TODAY).dropLast(1)
        fun earned(vararg values: String, currency: Currency = CZK, label: String = "earned") =
            ChartSeries(label, currency, whole.mapIndexed { i, month -> ChartPoint(month.start, BigDecimal(values[i])) })
        assertAmount("53000", averageIncome(listOf(earned("50000", "54000", "55000.5"), earned("1", "1", "1", label = "spent")), whole, CZK))
        assertAmount("20000", averageIncome(listOf(earned("0", "40000", "0")), whole, CZK))
        assertNull(averageIncome(listOf(earned("0", "0", "0"), earned("9", "9", "9", currency = EUR)), whole, CZK))
        assertNull(averageIncome(emptyList(), whole, CZK))
    }

    @Test
    fun `the text of a limit reads back as the same amount, also with a digit deleted`() {
        val bitcoin = Currency(id = "3", code = "BTC", symbol = "₿", decimals = 8)
        fun read(text: String, currency: Currency) = (parseAmountInput(text, currency.decimals) as AmountInput.Valid).amount
        for (language in UiLanguage.entries) {
            XmlTexts.withLanguage(language) {
                for ((amount, currency) in listOf("9500" to CZK, "1234567.5" to CZK, "12" to CZK, "1.234" to bitcoin, "0.5" to bitcoin)) {
                    val text = limitText(BigDecimal(amount), currency)
                    assertEquals(text, amountInputFilter(text))
                    assertAmount(BigDecimal(amount).stripTrailingZeros().toPlainString(), read(text, currency))
                }
                // Never 9.50.
                assertAmount("950", read(limitText(BigDecimal("9500"), CZK).dropLast(1), CZK))
            }
        }
    }
}
