package cz.vymak.lampyris.ui.cashflow

import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.budgets.SpendingOnDays
import cz.vymak.lampyris.ui.common.Period
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

class CashFlowModelsTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)
    private val december = Period(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
    private val inDecember = LocalDate.of(2026, 12, 12)
    private val inJanuary = LocalDate.of(2027, 1, 5)

    private fun d(value: String) = BigDecimal(value)

    private fun assertAmount(expected: String, actual: BigDecimal?, message: String = "") =
        assertEquals(0, d(expected).compareTo(actual ?: error("null amount $message")), "$message: expected $expected, was $actual")

    private fun history(earned: String, spent: String, currency: Currency = czk) = listOf(
        ChartSeries("earned", currency, listOf(ChartPoint(december.start, d(earned)))),
        ChartSeries("spent", currency, listOf(ChartPoint(december.start, d(spent)))),
    )

    private fun named(id: String?, name: String, amount: String, currency: Currency = czk) =
        NamedAmount(id = id, name = name, amount = d(amount), currency = currency)

    private fun budget(id: String, name: String, limit: String?, spent: String, active: Boolean = true) = Budget(
        id = id,
        name = name,
        active = active,
        spent = listOf(Money(d(spent), czk)),
        limits = listOfNotNull(
            limit?.let {
                BudgetLimit(
                    id = "l$id",
                    budgetId = id,
                    start = december.start,
                    end = december.end,
                    amount = d(it),
                    currency = czk,
                    spent = d(spent),
                    period = "monthly",
                )
            },
        ),
        autoBudgetType = null,
        autoBudgetAmount = null,
        autoBudgetPeriod = null,
        notes = null,
        order = null,
    )

    private fun subscription(
        id: String,
        name: String,
        min: String,
        max: String = min,
        payDates: List<LocalDate>,
        currency: Currency = czk,
        active: Boolean = true,
    ) = Subscription(
        id = id,
        name = name,
        currency = currency,
        amountMin = d(min),
        amountMax = d(max),
        date = LocalDate.of(2026, 1, payDates.firstOrNull()?.dayOfMonth ?: 1),
        endDate = null,
        repeatFrequency = "monthly",
        skip = 0,
        active = active,
        payDates = payDates,
        paidDates = emptyList(),
        nextExpectedMatch = null,
        notes = null,
        groupTitle = null,
    )

    private val budgets = listOf(
        budget("10", "Jídlo", limit = "9000", spent = "8000"),
        budget("11", "Zábava", limit = "2000", spent = "2500"),
        budget("12", "Domácnost", limit = null, spent = "0"),
    )

    private fun sources(
        earned: String = "50000",
        spent: String = "20000",
        incomeBySource: List<NamedAmount>? = listOf(named("100", "Zaměstnavatel", "50000")),
        byBudget: List<NamedAmount>? = listOf(
            named("10", "Jídlo", "8000"),
            named("11", "Zábava", "2500"),
            named(null, "Bez rozpočtu", "9500"),
        ),
        byCategory: List<NamedAmount>? = listOf(named("20", "Potraviny", "12000"), named("21", "Bydlení", "8000")),
        budgetList: List<Budget>? = budgets,
        subscriptions: List<Subscription>? = listOf(
            subscription("30", "Telefon", "1000", payDates = listOf(LocalDate.of(2026, 12, 20))),
        ),
        primary: Currency? = czk,
        period: Period = december,
        spending: SpendingOnDays = emptyMap(),
    ) = CashFlowSources(
        period = period,
        primary = primary,
        history = history(earned, spent),
        incomeBySource = incomeBySource,
        expensesByBudget = byBudget,
        expensesByCategory = byCategory,
        budgets = budgetList,
        subscriptions = subscriptions,
        spending = spending,
    )

    private fun CashFlowData.assertBalanced() {
        val inflow = sources.fold(BigDecimal.ZERO) { acc, s -> acc + s.amount }
        val outflow = outflows.fold(BigDecimal.ZERO) { acc, s -> acc + s.amount }
        assertAmount(total.toPlainString(), inflow, "sources")
        assertAmount(total.toPlainString(), outflow, "outflows")
        byBudget?.let { list -> assertAmount(spent.toPlainString(), list.fold(BigDecimal.ZERO) { acc, s -> acc + s.amount }, "byBudget") }
        byCategory?.let { list -> assertAmount(spent.toPlainString(), list.fold(BigDecimal.ZERO) { acc, s -> acc + s.amount }, "byCategory") }
    }

    @Test
    fun currentPeriodHasPlannedLeftAndProjectedSaving() {
        val data = buildCashFlowRiver(sources(), inDecember)

        assertEquals(CashFlowPhase.CURRENT, data.phase)
        assertAmount("50000", data.income)
        assertAmount("20000", data.spent)
        assertAmount("1000", data.planned)
        // Jídlo has 1000 left; Zábava is overspent and adds nothing.
        assertAmount("1000", data.left)
        assertAmount("28000", data.saved)
        assertAmount("0", data.deficit)
        assertEquals(listOf("saved", "spent", "planned", "left"), data.outflows.map { it.key })
        assertEquals(listOf(BudgetLeft("10", "Jídlo", d("1000.00"))).map { it.budgetId }, data.budgetsLeft.map { it.budgetId })
        assertAmount("500", data.overspentTotal)
        assertTrue(data.hasLimits)
        assertEquals(20L, data.daysLeft)
        assertFalse(data.incomplete)
        data.assertBalanced()
    }

    @Test
    fun pastPeriodHasOnlySpentAndSaved() {
        val data = buildCashFlowRiver(sources(), inJanuary)

        assertEquals(CashFlowPhase.PAST, data.phase)
        assertAmount("0", data.planned)
        assertAmount("0", data.left)
        assertAmount("30000", data.saved)
        assertEquals(listOf("saved", "spent"), data.outflows.map { it.key })
        assertTrue(data.plannedPayments.isEmpty())
        assertTrue(data.budgetsLeft.isEmpty())
        assertFalse(data.hasLimits)
        assertNull(data.daysLeft)
        // Subscriptions are not needed for a past period.
        assertFalse(buildCashFlowRiver(sources(subscriptions = null), inJanuary).incomplete)
        data.assertBalanced()
    }

    @Test
    fun spendingAboveIncomeFlowsInAsDeficit() {
        val data = buildCashFlowRiver(sources(earned = "15000", incomeBySource = listOf(named("100", "Zaměstnavatel", "15000"))), inJanuary)

        assertAmount("5000", data.deficit)
        assertAmount("0", data.saved)
        assertEquals("deficit", data.sources.last().key)
        assertEquals(StreamKind.DEFICIT, data.sources.last().kind)
        assertEquals(listOf("spent"), data.outflows.map { it.key })
        data.assertBalanced()
    }

    @Test
    fun noIncomeMeansTheDeficitIsTheOnlySource() {
        val data = buildCashFlowRiver(sources(earned = "0", incomeBySource = emptyList()), inJanuary)

        assertEquals(listOf("deficit"), data.sources.map { it.key })
        assertAmount("20000", data.deficit)
        data.assertBalanced()
    }

    @Test
    fun missingNoBudgetRowIsFilledFromTheRemainder() {
        // The demo leaves the "no budget" row out.
        val data = buildCashFlowRiver(
            sources(byBudget = listOf(named("10", "Jídlo", "8000"), named("11", "Zábava", "2500"))),
            inJanuary,
        )

        val none = data.byBudget!!.last()
        assertEquals("b:none", none.key)
        assertEquals(StreamKind.UNBUDGETED, none.kind)
        assertAmount("9500", none.amount)
        data.assertBalanced()
    }

    @Test
    fun serverNoBudgetRowBecomesUnbudgeted() {
        val data = buildCashFlowRiver(sources(), inJanuary)

        assertEquals(listOf("b:10", "b:11", "b:none"), data.byBudget!!.map { it.key })
        assertAmount("9500", data.byBudget!!.last().amount)
    }

    @Test
    fun breakdownLargerThanTheHistoryWins() {
        val data = buildCashFlowRiver(
            sources(spent = "1000", byBudget = listOf(named("10", "Jídlo", "1500")), byCategory = listOf(named("20", "Potraviny", "1200"))),
            inJanuary,
        )

        assertAmount("1500", data.spent)
        assertEquals("c:none", data.byCategory!!.last().key)
        assertAmount("300", data.byCategory!!.last().amount)
        data.assertBalanced()
    }

    @Test
    fun uncategorizedRowWithoutIdIsItsOwnStream() {
        val data = buildCashFlowRiver(
            sources(byCategory = listOf(named("20", "Potraviny", "15000"), named(null, "(žádná kategorie)", "5000"))),
            inJanuary,
        )

        assertEquals(listOf("c:20", "c:none"), data.byCategory!!.map { it.key })
        assertEquals(StreamKind.UNCATEGORIZED, data.byCategory!!.last().kind)
    }

    @Test
    fun ofAYearIsLeftWhatThisMonthHasLeft() {
        val limits = (1..12).map {
            val month = Period.month(YearMonth.of(2026, it))
            BudgetLimit("$it", "10", month.start, month.end, d("10000"), czk, spent = null, period = "monthly")
        }
        val food = budget("10", "Jídlo", limit = null, spent = "93000").copy(limits = limits)
        fun river(inDecember: String) = buildCashFlowRiver(
            sources(
                earned = "240000", spent = "93000", byBudget = listOf(named("10", "Jídlo", "93000")), byCategory = emptyList(),
                incomeBySource = emptyList(), budgetList = listOf(food), subscriptions = emptyList(), period = Period.year(2026),
                spending = mapOf(december to mapOf("10" to food.copy(spent = listOf(Money(d(inDecember), czk))))),
            ),
            LocalDate.of(2026, 12, 20),
        )
        val data = river("5000")
        assertAmount("5000", data.left)
        assertAmount("416.66", data.perDayLeft)
        assertAmount("142000", data.saved)
        assertAmount("0", data.overspentTotal)
        assertEquals(12L, data.daysLeft)
        assertAmount("5000", data.budgetsLeft.single().remaining)

        val over = river("11000")
        assertAmount("0", over.left)
        assertNull(over.perDayLeft)
        assertAmount("1000", over.overspentTotal)
    }

    /** On Sunday 20 December with a week of 700 of which 600 is spent, beside [months]: the limit and the spending of each. */
    private fun besideAWeek(vararg months: Pair<String, String>): CashFlowData {
        val week = Period(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 20))
        val pocketMoney = budget("w", "Kapesné", limit = null, spent = "600")
            .copy(limits = listOf(BudgetLimit("w", "w", week.start, week.end, d("700"), czk, d("600"), "weekly")))
        val others = months.mapIndexed { i, (limit, spent) -> budget("m$i", "Měsíc $i", limit, spent) }
        return buildCashFlowRiver(
            sources(budgetList = others + pocketMoney, spending = mapOf(week to mapOf("w" to pocketMoney))),
            LocalDate.of(2026, 12, 20),
        )
    }

    @Test
    fun theDaysAndTheAmountADayAreOfTheSameBudgets() {
        // Overspent by more than the week has left: the week still has its 100, for today.
        val week = besideAWeek("3000" to "3600")
        assertAmount("100", week.left)
        assertEquals(1L, week.daysLeft)
        assertAmount("100", week.perDayLeft)
        assertAmount("600", week.overspentTotal)
        // 100 for today and 300 for 12 days: no number of days fits both.
        val both = besideAWeek("3000" to "3600", "1000" to "700")
        assertAmount("400", both.left)
        assertNull(both.daysLeft)
        assertAmount("125", both.perDayLeft)
        // Nothing left at all: how long the limits run.
        val none = buildCashFlowRiver(sources(budgetList = listOf(budget("m", "Měsíc", "3000", "3600"))), LocalDate.of(2026, 12, 20))
        assertEquals(12L, none.daysLeft)
        assertNull(none.perDayLeft)
    }

    /** In January a holiday budget of 60 000 for the year: [inJanuary] of [inYear] was spent this month. */
    private fun holiday(inJanuary: String, inYear: String, today: LocalDate = LocalDate.of(2026, 1, 12)): CashFlowData {
        val year = Period.year(2026)
        val budget = budget("h", "Dovolená", limit = null, spent = inJanuary)
            .copy(limits = listOf(BudgetLimit("h", "h", year.start, year.end, d("60000"), czk, spent = null, period = "yearly")))
        return buildCashFlowRiver(
            sources(
                byBudget = listOf(named("h", "Dovolená", inJanuary)), budgetList = listOf(budget), subscriptions = emptyList(),
                period = Period.month(YearMonth.of(2026, 1)),
                spending = mapOf(year to mapOf("h" to budget.copy(spent = listOf(Money(d(inYear), czk))))),
            ),
            today,
        )
    }

    @Test
    fun ofALimitForTheYearOnlyThePartForTheMonthIsLeftInTheRiver() {
        val untouched = holiday("0", "0")
        // 20 of the 354 days to the end of the year are in January.
        assertAmount("3389.83", untouched.left)
        assertAmount("3389.83", untouched.budgetsLeft.single().remaining)
        assertTrue(untouched.leftIsShare)
        assertAmount("0", untouched.deficit)
        assertAmount("26610.17", untouched.saved)
        // The amount a day is the same as in the budgets.
        assertEquals(354L, untouched.daysLeft)
        assertAmount("169.49", untouched.perDayLeft)
        untouched.assertBalanced()

        val usedUp = holiday("60000", "60000")
        assertAmount("0", usedUp.left)
        assertAmount("0", usedUp.overspentTotal)
        assertFalse(usedUp.leftIsShare)
        assertFalse(buildCashFlowRiver(sources(), inDecember).leftIsShare)
    }

    @Test
    fun aLimitForTheYearIsOverspentAtMostByWhatTheMonthSpent() {
        fun CashFlowData.stream() = byBudget!!.first { it.key == "b:h" }
        // Paid at once: all of the limit, nothing above it.
        assertAmount("60000", holiday("60000", "60000").stream().limit)
        assertNull(holiday("60000", "60000").stream().overspent)
        for (today in listOf(LocalDate.of(2026, 1, 12), LocalDate.of(2026, 8, 1))) {
            val over = holiday("1500", "62000", today)
            assertAmount("1500", over.stream().overspent, "$today")
            // The detail of the stream tells the same as the headline, and for which period the limit is.
            assertAmount("2000", over.stream().overLimit, "$today")
            assertEquals(Period.year(2026), over.stream().limitPeriod, "$today")
            assertAmount("2000", over.overspentTotal, "$today")
        }
        assertAmount("2000", holiday("5000", "62000").stream().overspent)
    }

    @Test
    fun sixBudgetsAreAllShownNineAreFolded() {
        val six = (1..6).map { named("$it", "R$it", "${1000 * it}") }
        val sixData = buildCashFlowRiver(sources(spent = "21000", byBudget = six), inJanuary)
        assertEquals(6, sixData.byBudget!!.size)
        assertTrue(sixData.byBudget!!.none { it.kind == StreamKind.OTHER_CHILD })

        val nine = (1..9).map { named("$it", "R$it", "${1000 * it}") }
        val nineData = buildCashFlowRiver(sources(spent = "50000", byBudget = nine), inJanuary)
        val keys = nineData.byBudget!!.map { it.key }
        assertEquals(listOf("b:9", "b:8", "b:7", "b:6", "b:5", "b:other", "b:none"), keys)
        val other = nineData.byBudget!!.first { it.key == "b:other" }
        assertEquals(4, other.members.size)
        assertAmount("10000", other.amount)
        assertAmount("5000", nineData.byBudget!!.last().amount)
        nineData.assertBalanced()
    }

    @Test
    fun overspentBudgetCarriesItsLimitAndExcess() {
        val data = buildCashFlowRiver(sources(), inDecember)

        val fun_ = data.byBudget!!.first { it.key == "b:11" }
        assertAmount("2000", fun_.limit)
        assertAmount("500", fun_.overspent)
        assertAmount("500", fun_.overLimit)
        assertNull(fun_.limitPeriod)
        val food = data.byBudget!!.first { it.key == "b:10" }
        assertAmount("9000", food.limit)
        assertNull(food.overspent)
        assertNull(food.overLimit)
    }

    @Test
    fun tributariesKeepCashAndFoldTheRemainder() {
        val data = buildCashFlowRiver(
            sources(incomeBySource = listOf(named("100", "Zaměstnavatel", "45000"), named("101", "Cash account", "1000"))),
            inJanuary,
        )

        assertEquals(listOf("src:100", "src:101", "src:other"), data.sources.map { it.key })
        assertEquals(StreamKind.CASH_SOURCE, data.sources[1].kind)
        assertNull(data.sources[1].targetId)
        assertEquals("100", data.sources[0].targetId)
        assertAmount("4000", data.sources[2].amount)
        data.assertBalanced()
    }

    @Test
    fun manySourcesAreFolded() {
        val rows = (1..7).map { named("$it", "Z$it", "${1000 * it}") }
        val data = buildCashFlowRiver(sources(earned = "28000", incomeBySource = rows), inJanuary)

        assertEquals(listOf("src:7", "src:6", "src:5", "src:4", "src:other"), data.sources.map { it.key })
        assertEquals(3, data.sources.last().members.size)
        data.assertBalanced()
    }

    @Test
    fun missingSourcesGiveOneIncomeStreamAndMarkIncomplete() {
        val data = buildCashFlowRiver(sources(incomeBySource = null), inJanuary)

        assertEquals(listOf(StreamKind.INCOME_TOTAL), data.sources.map { it.kind })
        assertTrue(data.incomplete)
        data.assertBalanced()
    }

    @Test
    fun missingBreakdownsAreNullAndMarkIncomplete() {
        val data = buildCashFlowRiver(sources(byBudget = null, byCategory = null), inJanuary)

        assertNull(data.byBudget)
        assertNull(data.byCategory)
        assertTrue(data.incomplete)
        assertAmount("20000", data.spent)
    }

    @Test
    fun plannedCountsOnlyActivePrimaryCurrencyPaymentsFromToday() {
        val subscriptions = listOf(
            subscription("1", "Telefon", "99.99", "100", payDates = listOf(LocalDate.of(2026, 12, 20))),
            // Every two weeks: two dates in the rest of the month.
            subscription("2", "Úklid", "500", payDates = listOf(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 28)))
                .copy(date = LocalDate.of(2026, 12, 14), repeatFrequency = "weekly", skip = 1),
            // Overdue: before today.
            subscription("3", "Nájem", "15000", payDates = listOf(LocalDate.of(2026, 12, 5))),
            subscription("4", "Spotify", "10", payDates = listOf(LocalDate.of(2026, 12, 18)), currency = eur),
            subscription("5", "Vypnuté", "300", payDates = listOf(LocalDate.of(2026, 12, 22)), active = false),
        )
        val data = buildCashFlowRiver(sources(subscriptions = subscriptions), inDecember)

        assertEquals(listOf("2", "1"), data.plannedPayments.map { it.subscriptionId })
        // 99.995 rounds to 100.00 per payment.
        assertAmount("100.00", data.plannedPayments.first { it.subscriptionId == "1" }.amount)
        assertAmount("1000", data.plannedPayments.first { it.subscriptionId == "2" }.amount)
        assertAmount("1100", data.planned)
        assertEquals(listOf("EUR"), data.omittedCurrencies)
        data.assertBalanced()
    }

    @Test
    fun aPaymentMadeAroundTheMonthSettlesItsOwnDueDate() {
        fun planned(date: String, today: LocalDate, vararg paid: String): Int {
            val rent = subscription("1", "Nájem", "15000", payDates = emptyList())
                .copy(date = LocalDate.parse(date), paidDates = paid.map { PaidDate(it, it, LocalDate.parse(it)) })
            return buildCashFlowRiver(sources(subscriptions = listOf(rent)), today).plannedPayments.size
        }
        val first = LocalDate.of(2026, 12, 1)
        // Sent at the end of the last month; not sent at all.
        assertEquals(0, planned("2026-01-01", first, "2026-11-29"))
        assertEquals(1, planned("2026-01-01", first))
        // A late payment of the last month leaves the next one planned.
        assertEquals(1, planned("2026-01-05", first, "2026-11-23"))
        // An invoice always paid as soon as it comes is not planned again.
        assertEquals(0, planned("2026-01-19", inDecember, "2026-09-06", "2026-10-06", "2026-11-06", "2026-12-06"))
    }

    @Test
    fun otherCurrenciesAreListedNotAdded() {
        val src = CashFlowSources(
            period = december,
            primary = czk,
            history = history("50000", "20000") + history("100", "40", eur),
            incomeBySource = listOf(named("100", "Zaměstnavatel", "50000")),
            expensesByBudget = listOf(named("10", "Jídlo", "8000"), named("13", "Dovolená", "40", eur)),
            expensesByCategory = emptyList(),
            budgets = budgets,
            subscriptions = emptyList(),
        )
        val data = buildCashFlowRiver(src, inJanuary)

        assertAmount("50000", data.income)
        assertAmount("20000", data.spent)
        assertEquals(listOf("EUR"), data.omittedCurrencies)
        assertTrue(data.byBudget!!.none { it.key == "b:13" })
        data.assertBalanced()
    }

    @Test
    fun missingPrimaryFallsBackToTheEarnedCurrency() {
        val data = buildCashFlowRiver(sources(primary = null), inJanuary)

        assertEquals("CZK", data.currency.code)
        assertAmount("50000", data.income)
    }

    @Test
    fun nothingHappenedIsEmpty() {
        val data = buildCashFlowRiver(
            sources(earned = "0", spent = "0", incomeBySource = emptyList(), byBudget = emptyList(), byCategory = emptyList(), subscriptions = emptyList(), budgetList = emptyList()),
            inJanuary,
        )

        assertTrue(data.isEmpty)
        assertTrue(data.sources.isEmpty())
        assertTrue(data.outflows.isEmpty())
    }

    @Test
    fun futurePeriodIsEmpty() {
        val data = buildCashFlowRiver(sources(), LocalDate.of(2026, 11, 20))

        assertEquals(CashFlowPhase.FUTURE, data.phase)
        assertTrue(data.isEmpty)
    }

    @Test
    fun phaseFollowsToday() {
        assertEquals(CashFlowPhase.PAST, cashFlowPhase(december, LocalDate.of(2027, 1, 1)))
        assertEquals(CashFlowPhase.CURRENT, cashFlowPhase(december, december.end))
        assertEquals(CashFlowPhase.CURRENT, cashFlowPhase(december, december.start))
        assertEquals(CashFlowPhase.FUTURE, cashFlowPhase(december, LocalDate.of(2026, 11, 30)))
    }
}
