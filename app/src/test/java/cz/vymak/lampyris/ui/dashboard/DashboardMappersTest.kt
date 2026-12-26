package cz.vymak.lampyris.ui.dashboard

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.ConvertedPoints
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.budgets.AsOf
import cz.vymak.lampyris.ui.budgets.LimitRequest
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

class DashboardMappersTest {

    private val czk = Currency(id = "31", code = "CZK", symbol = "Kč")
    private val eur = Currency(id = "1", code = "EUR", symbol = "€")

    private val december = Period.month(YearMonth.of(2026, 12))
    private val today = LocalDate.of(2026, 12, 10)

    private fun czk(value: String) = Money(BigDecimal(value), czk)
    private fun eur(value: String) = Money(BigDecimal(value), eur)

    private fun assertAmount(expected: String, actual: BigDecimal?, message: String? = null) {
        assertTrue(actual != null && BigDecimal(expected).compareTo(actual) == 0, "${message ?: ""} expected $expected, was $actual")
    }

    private fun summary(
        spent: List<Money> = emptyList(),
        earned: List<Money> = emptyList(),
        billsUnpaid: List<Money> = emptyList(),
        netWorth: List<Money> = emptyList(),
    ) = Summary(
        balance = emptyList(),
        spent = spent,
        earned = earned,
        billsPaid = emptyList(),
        billsUnpaid = billsUnpaid,
        leftToSpend = emptyList(),
        netWorth = netWorth,
    )

    // --- summary ---

    @Test
    fun summaryPicksPrimaryCurrencyAndPutsItsNetWorthFirst() {
        val data = summaryData(
            summary(
                spent = listOf(eur("-10"), czk("-2500.50")),
                earned = listOf(czk("40000")),
                billsUnpaid = listOf(czk("-1747")),
                netWorth = listOf(eur("1250"), czk("486210.55")),
            ),
            primary = czk,
        )
        assertEquals(listOf("CZK", "EUR"), data.netWorth.map { it.currency.code })
        assertAmount("486210.55", data.netWorth.first().amount)
        assertAmount("2500.50", data.spent?.amount, "spent is shown positive")
        assertEquals("CZK", data.spent?.currency?.code)
        assertAmount("40000", data.earned?.amount)
        assertAmount("1747", data.unpaidBills?.amount, "unpaid bills are shown positive")
    }

    @Test
    fun summaryHidesZeroUnpaidBills() {
        val month = summary(spent = listOf(czk("-5000")), billsUnpaid = listOf(czk("0")), netWorth = listOf(czk("1000")))
        assertNull(summaryData(month, primary = czk).unpaidBills)
    }

    @Test
    fun summaryFallsBackToZeroInPrimaryAndToFirstEntry() {
        val empty = summaryData(summary(), primary = czk)
        assertEquals(1, empty.netWorth.size)
        assertAmount("0", empty.netWorth.first().amount)
        assertAmount("0", empty.earned?.amount)
        assertAmount("0", empty.spent?.amount)

        val euroOnly = summaryData(summary(earned = listOf(eur("12"))), primary = null)
        assertEquals("EUR", euroOnly.earned?.currency?.code)

        val nothing = summaryData(summary(), primary = null)
        assertTrue(nothing.netWorth.isEmpty())
        assertNull(nothing.earned)
    }

    // --- balance trend ---

    @Test
    fun balanceTrendSumsPrimarySeriesPerDate() {
        val d1 = LocalDate.of(2026, 11, 10)
        val d2 = d1.plusDays(1)
        val series = listOf(
            ChartSeries("A", czk, listOf(ChartPoint(d1, BigDecimal("100")), ChartPoint(d2, BigDecimal("150"))), "1"),
            ChartSeries("B", eur, listOf(ChartPoint(d1, BigDecimal("999")), ChartPoint(d2, BigDecimal("999"))), "2"),
            ChartSeries("C", czk, listOf(ChartPoint(d1, BigDecimal("-20")), ChartPoint(d2, BigDecimal("-10"))), "3"),
        )
        val trend = balanceTrend(series, czk)!!
        assertEquals("CZK", trend.currency.code)
        assertEquals(2, trend.values.size)
        assertAmount("80", trend.values[0])
        assertAmount("140", trend.values[1])
        assertAmount("60", trend.change)
        assertAmount("140", trend.latest)
    }

    @Test
    fun balanceTrendSumsTheConvertedBalancesWhereTheServerConverts() {
        val d1 = LocalDate.of(2026, 11, 24)
        val d2 = LocalDate.of(2026, 12, 24)
        // 25 000 Kč moved to the account in euros: the net worth has not changed.
        fun line(currency: Currency, rate: Int, before: String, after: String): ChartSeries {
            fun points(times: Int) = listOf(d1 to before, d2 to after).map { (day, value) -> ChartPoint(day, BigDecimal(value) * BigDecimal(times)) }
            return ChartSeries("A", currency, points(1), inPrimary = ConvertedPoints(czk, points(rate)))
        }
        val trend = balanceTrend(listOf(line(eur, 25, "0", "1000"), line(czk, 1, "60000", "35000")), czk)!!
        assertEquals("CZK", trend.currency.code)
        assertAmount("60000", trend.latest)
        assertAmount("0", trend.change)
    }

    @Test
    fun balanceTrendIsNullWithoutSeries() {
        assertNull(balanceTrend(emptyList(), czk))
        assertNull(balanceTrend(listOf(ChartSeries("A", czk, emptyList())), czk))
    }

    // --- accounts ---

    private fun account(id: String, name: String, order: Int?, active: Boolean = true) = Account(
        id = id,
        name = name,
        type = AccountType.ASSET,
        role = "defaultAsset",
        currency = czk,
        balance = BigDecimal.ONE,
        balanceInPrimary = null,
        active = active,
        includeInNetWorth = true,
        accountNumber = null,
        iban = null,
        liabilityType = null,
        liabilityDirection = null,
        notes = null,
        lastActivity = null,
        order = order,
        groupTitle = null,
    )

    @Test
    fun accountsAreActiveAndOrderedByOrderThenCzechName() {
        val result = dashboardAccounts(
            listOf(
                account("1", "Čtvrtý", null),
                account("2", "Cestovní", null),
                account("3", "Hlavní", 2),
                account("4", "Archiv", 1, active = false),
                account("5", "Běžný", 1),
            ),
        )
        assertEquals(listOf("5", "3", "2", "1"), result.map { it.id })
    }

    // --- cash flow ---

    @Test
    fun cashFlowHasSixMonthsWithZerosForMissingOnes() {
        val month = YearMonth.of(2026, 12)
        val series = listOf(
            ChartSeries(
                "earned",
                czk,
                listOf(
                    ChartPoint(LocalDate.of(2026, 7, 1), BigDecimal("50000")),
                    ChartPoint(LocalDate.of(2026, 12, 1), BigDecimal("58400")),
                ),
            ),
            ChartSeries("spent", czk, listOf(ChartPoint(LocalDate.of(2026, 12, 1), BigDecimal("23718.40")))),
        )
        val data = cashFlowData(series, month)!!
        assertEquals((7..12).map { YearMonth.of(2026, it) }, data.months)
        assertAmount("50000", data.earned.first())
        assertAmount("0", data.earned[1])
        assertAmount("0", data.spent.first())
        assertAmount("34681.60", data.currentNet)
        assertNull(cashFlowData(emptyList(), month))
    }

    @Test
    fun cashFlowLeavesOutLeadingEmptyMonthsButKeepsGaps() {
        val month = YearMonth.of(2026, 12)
        val series = listOf(
            ChartSeries(
                "earned",
                czk,
                listOf(
                    ChartPoint(LocalDate.of(2026, 7, 1), BigDecimal.ZERO),
                    ChartPoint(LocalDate.of(2026, 9, 1), BigDecimal("50000")),
                    ChartPoint(LocalDate.of(2026, 12, 1), BigDecimal("58400")),
                ),
            ),
            ChartSeries("spent", czk, listOf(ChartPoint(LocalDate.of(2026, 9, 1), BigDecimal("1200")))),
        )
        val data = cashFlowData(series, month)!!
        // July and August have nothing; October and November are gaps after the first month with data.
        assertEquals((9..12).map { YearMonth.of(2026, it) }, data.months)
        assertEquals(4, data.earned.size)
        assertEquals(4, data.spent.size)
        assertAmount("50000", data.earned.first())
        assertAmount("0", data.earned[1])
        assertAmount("58400", data.currentNet)
    }

    @Test
    fun cashFlowWithoutAnyDataKeepsOnlyTheCurrentMonth() {
        val month = YearMonth.of(2026, 12)
        val data = cashFlowData(listOf(ChartSeries("earned", czk, emptyList()), ChartSeries("spent", czk, emptyList())), month)!!
        assertEquals(listOf(month), data.months)
        assertAmount("0", data.currentNet)
    }

    // --- categories ---

    private fun named(id: String?, name: String, amount: String, currency: Currency = czk) =
        NamedAmount(id = id, name = name, amount = BigDecimal(amount), currency = currency)

    @Test
    fun categoriesFoldTheRestIntoOther() {
        val items = (1..8).map { named(it.toString(), "K$it", (1000 - it * 100).toString()) } +
            named("x", "Euro", "5000", eur)
        val data = categoryBreakdown(items, czk)!!
        assertEquals(6, data.slices.size)
        assertEquals(listOf("1", "2", "3", "4", "5"), data.slices.take(5).map { it.id })
        assertTrue(data.slices.last().isOther)
        assertAmount("900", data.slices.last().amount, "400 + 300 + 200")
        assertAmount("4400", data.total)
    }

    @Test
    fun categoriesUseOnlyThePrimaryCurrencyAndNameTheOmittedOnes() {
        val usd = Currency(id = "2", code = "USD", symbol = "$")
        val items = listOf(
            named("e", "Dovolená", "5000", eur),
            named("1", "Potraviny", "8631.31"),
            named("u", "Předplatné", "12", usd),
            named("2", "Doprava", "400"),
            named("e2", "Jídlo v zahraničí", "30", eur),
        )
        val data = categoryBreakdown(items, czk)!!
        assertEquals("CZK", data.currency.code)
        assertEquals(listOf("1", "2"), data.slices.map { it.id })
        assertAmount("9031.31", data.total, "only CZK is added up")
        assertEquals(listOf("EUR", "USD"), data.omittedCurrencies)

        val single = categoryBreakdown(listOf(named("1", "Potraviny", "10")), czk)!!
        assertTrue(single.omittedCurrencies.isEmpty())
    }

    @Test
    fun categoriesWithoutPrimaryExpensesShowOneOtherCurrency() {
        val data = categoryBreakdown(listOf(named("e", "Dovolená", "50", eur), named("e2", "Vlak", "20", eur)), czk)!!
        assertEquals("EUR", data.currency.code)
        assertAmount("70", data.total)
        assertTrue(data.omittedCurrencies.isEmpty())
    }

    @Test
    fun categoriesShowASingleLeftoverAsItself() {
        val items = (1..6).map { named(it.toString(), "K$it", "10") }
        val data = categoryBreakdown(items, czk)!!
        assertEquals(6, data.slices.size)
        assertFalse(data.slices.any { it.isOther })
        assertNull(categoryBreakdown(emptyList(), czk))
    }

    // --- budgets ---

    private fun limit(
        amount: String,
        spent: String?,
        currency: Currency = czk,
        start: String = "2026-12-01",
        end: String = "2026-12-31",
    ) = BudgetLimit(
        id = "l$amount$start",
        budgetId = "b",
        start = LocalDate.parse(start),
        end = LocalDate.parse(end),
        amount = BigDecimal(amount),
        currency = currency,
        spent = spent?.let { BigDecimal(it) },
        period = "monthly",
    )

    /** Spent this month what is held against its limits, unless [spent] says otherwise. */
    private fun budget(
        id: String,
        limits: List<BudgetLimit>,
        spent: List<Money> = limits.mapNotNull { limit -> limit.spent?.let { Money(it, limit.currency) } },
        active: Boolean = true,
    ) =
        Budget(
            id = id,
            name = "B$id",
            active = active,
            spent = spent,
            limits = limits,
            autoBudgetType = null,
            autoBudgetAmount = null,
            autoBudgetPeriod = null,
            notes = null,
            order = null,
        )

    @Test
    fun budgetsAreSortedByConsumptionAndSkipThoseWithoutLimits() {
        val result = budgetProgress(
            listOf(
                budget("1", listOf(limit("1000", "500"))),
                budget("2", listOf(limit("1000", "1200"))),
                budget("3", emptyList(), spent = listOf(czk("300"))),
                budget("4", listOf(limit("1000", "900")), active = false),
                budget("5", listOf(limit("2000", null)), spent = listOf(czk("1500"), eur("10"))),
            ),
            czk, december, AsOf(today),
        )
        assertEquals(listOf("2", "5", "1"), result.map { it.budgetId })
        assertTrue(result.first().overspent)
        assertAmount("-200", result.first().remaining)
        assertAmount("1500", result[1].spent, "falls back to the budget's spent in the currency")
    }

    @Test
    fun dashboardBudgetsOfferActiveBudgetsWithoutLimit() {
        val result = dashboardBudgets(
            listOf(
                budget("1", listOf(limit("1000", "500"))),
                budget("2", emptyList(), spent = listOf(czk("300"))),
                budget("3", emptyList(), spent = listOf(czk("900"), eur("5"))),
                budget("4", emptyList(), active = false),
                budget("5", emptyList()),
                budget("6", emptyList(), spent = listOf(czk("10"))),
                budget("7", emptyList(), spent = listOf(eur("1"))),
            ),
            czk, december, AsOf(today),
        )
        assertEquals(listOf("1"), result.limited.map { it.budgetId })
        assertEquals(listOf("3", "2", "6"), result.unlimited.map { it.budgetId }, "most spent first, at most three")
        assertEquals(2, result.moreUnlimited)
        assertAmount("900", result.unlimited.first().spent?.amount, "spent in the primary currency only")
        assertEquals("CZK", result.unlimited.first().spent?.currency?.code)
        assertEquals(7, result.byId.size)
        assertFalse(result.isEmpty)
        assertTrue(dashboardBudgets(emptyList(), czk, december, AsOf(today)).isEmpty)
    }

    private fun left(vararg budgets: Budget, primary: Currency? = czk, today: LocalDate = LocalDate.of(2026, 12, 20)) =
        dashboardBudgets(budgets.toList(), primary, december, AsOf(today)).leftToSpend?.let { "${it.amount.toPlainString()} ${it.currency.code}" }

    @Test
    fun leftToSpendIsWhatTheLimitsOfTheMonthHaveMinusWhatWasSpentInTheirOwnPeriods() {
        val food = budget("1", listOf(limit("10000", "7000")), listOf(czk("7000")))
        assertEquals("3000 CZK", left(food))
        // A year counts whole; a budget without a limit and an inactive one do not.
        val insurance = budget("2", listOf(limit("12000", "10000", start = "2026-01-01")), listOf(czk("10000")))
        val inactive = budget("4", listOf(limit("900", "0")), active = false)
        assertEquals("5000 CZK", left(food, insurance, budget("3", emptyList(), listOf(czk("500"))), inactive))
        assertEquals("-700 CZK", left(budget("1", listOf(limit("10000", "11200"))), budget("2", listOf(limit("500", "0")))))
        assertNull(left(budget("1", emptyList(), listOf(czk("5000")))), "not told without a limit")
    }

    @Test
    fun leftToSpendSaysTheSameAsTheBudgetsAboutWeeksThatAreOver() {
        val pocketMoney = budget(
            "1",
            listOf(
                limit("1400", "400", start = "2026-12-07", end = "2026-12-13"),
                limit("1400", "200", start = "2026-12-14", end = "2026-12-20"),
            ),
            listOf(czk("600")),
        )
        val shown = dashboardBudgets(listOf(pocketMoney), czk, december, AsOf(LocalDate.of(2026, 12, 16)))
        assertAmount("1200", shown.leftToSpend?.amount)
        assertAmount("1200", shown.limited.single().remaining)
        // The new week has no limit yet.
        assertEquals("0 CZK", left(pocketMoney, today = LocalDate.of(2026, 12, 21)))
    }

    @Test
    fun leftToSpendIsInThePrimaryCurrencyOrInTheOneTheLimitsHave() {
        val koruna = budget("1", listOf(limit("1000", "100")))
        val euro = budget("2", listOf(limit("50", "20", eur)))
        assertEquals(listOf("900 CZK", "30 EUR", "30 EUR"), listOf(left(euro, koruna), left(euro), left(euro, primary = null)))
    }

    @Test
    fun limitsInsideAnotherOneCountEveryPaymentOnce() {
        val weeks = listOf("2026-12-01" to "2026-12-07", "2026-12-08" to "2026-12-14", "2026-12-15" to "2026-12-21")
            .map { (start, end) -> limit("2000", "1500", start = start, end = end) }
        val food = budget("1", weeks + limit("3000", "4500"), listOf(czk("4500")))
        val shown = dashboardBudgets(listOf(food), czk, december, AsOf(LocalDate.of(2026, 12, 20)))
        val card = shown.limited.single()
        assertEquals(listOf("4500", "9000", "4500"), listOf(card.spent, card.limit, card.remaining).map { it.toPlainString() })
        assertAmount("4500", shown.leftToSpend?.amount)
        assertEquals(0.5, card.ratio)
    }

    @Test
    fun aLimitForTheYearIsWholeAndSaysSo() {
        val insurance = budget("1", listOf(limit("12000", "12000", start = "2026-01-01")), listOf(czk("0")))
        val year = Period.year(2026)
        val card = dashboardBudgets(listOf(insurance, budget("2", listOf(limit("500", "100")))), czk, december, AsOf(LocalDate.of(2026, 12, 20))).limited
        assertEquals(listOf(year, null), card.map { it.limitPeriod })
        assertEquals(listOf("12000", "12000", "0"), listOf(card[0].limit, card[0].spent, card[0].remaining).map { it.toPlainString() })
        assertEquals(listOf(false, false, 1.0), listOf(card[0].overspent, card[0].overLimit, card[0].ratio))
    }

    @Test
    fun theLimitSheetKeepsTheMonthItWasOpenedFor() {
        fun state(today: LocalDate, vararg budgets: Budget) = DashboardUiState(
            today = today,
            budgets = LoadState.Success(DashboardBudgets(limited = emptyList(), byId = budgets.associateBy { it.id })),
        )
        val inDecember = budget("1", listOf(limit("5000", "0")))
        val december = state(LocalDate.of(2026, 12, 31), inDecember)
        val month = Period.month(YearMonth.of(2026, 12))
        val request = december.limitRequest("1")!!
        assertEquals(LimitRequest("1", month, month), request)
        assertEquals(inDecember, december.budgetIn(request, last = null))

        // A new month begins under the open sheet: it is still for December, with the budget of December.
        val january = state(LocalDate.of(2027, 1, 1), budget("1", listOf(limit("7000", "0", start = "2027-01-01", end = "2027-01-31"))))
        assertEquals(inDecember, january.budgetIn(request, last = inDecember))
        assertFalse(january.isLost(request, last = inDecember))
        // Back in January after the process was ended: no sheet rather than one for January.
        assertNull(january.budgetIn(request, last = null))
        assertTrue(january.isLost(request, last = null))

        // Loading is waited for, a deleted budget is not.
        val loading = december.copy(budgets = LoadState.Loading)
        assertEquals(null to false, loading.budgetIn(request, null) to loading.isLost(request, null))
        val deleted = state(LocalDate.of(2026, 12, 31))
        assertEquals(null to true, deleted.budgetIn(request, inDecember) to deleted.isLost(request, inDecember))
    }

    @Test
    fun theLimitSheetForAYearHasTheBudgetOfTheYear() {
        val today = LocalDate.of(2026, 12, 20)
        val year = Period.year(2026)
        val yearly = limit("12000", "9000", start = "2026-01-01")
        val inMarch = limit("1000", "0", start = "2026-03-01", end = "2026-03-31")
        val inDecember = budget("1", listOf(yearly), listOf(czk("500")))
        val inYear = budget("1", listOf(yearly.copy(spent = BigDecimal("9500")), inMarch), listOf(czk("9500")))
        val shown = DashboardUiState(
            today = today,
            budgets = LoadState.Success(dashboardBudgets(listOf(inDecember, budget("2", emptyList())), czk, december, AsOf(today, mapOf(year to mapOf("1" to inYear))))),
        )
        val request = shown.limitRequest("1")!!
        assertEquals(LimitRequest("1", december, year), request)
        // All that was spent against it, and the limit in March that is added to it.
        assertEquals(inYear, shown.budgetIn(request, last = null))
        assertEquals(december, shown.limitRequest("2")!!.period)

        // Removed: the reloaded budget would open the sheet for December, the open one stays for the year.
        val removed = shown.copy(budgets = LoadState.Success(dashboardBudgets(listOf(budget("1", emptyList())), czk, december, AsOf(today))))
        assertEquals(december, removed.limitRequest("1")!!.period)
        assertEquals("1", removed.budgetIn(request, last = null)?.id)
        assertFalse(removed.isLost(request, last = null))
    }

    @Test
    fun budgetsShowAtMostFive() {
        val result = budgetProgress((1..8).map { budget(it.toString(), listOf(limit("100", it.toString()))) }, czk, december, AsOf(today))
        assertEquals(MAX_BUDGETS, result.size)
        assertEquals("8", result.first().budgetId)
    }

    // --- subscriptions ---

    private fun subscription(
        id: String,
        payDates: List<LocalDate>,
        paidDates: List<LocalDate> = emptyList(),
        active: Boolean = true,
        frequency: String = "monthly",
    ) = Subscription(
        id = id,
        name = "S$id",
        currency = czk,
        amountMin = BigDecimal("100.00"),
        amountMax = BigDecimal("201.00"),
        date = null,
        endDate = null,
        repeatFrequency = frequency,
        skip = 0,
        active = active,
        payDates = payDates,
        paidDates = paidDates.map { PaidDate(transactionGroupId = "g", transactionJournalId = "j", date = it) },
        nextExpectedMatch = null,
        notes = null,
        groupTitle = null,
    )

    @Test
    fun upcomingPaymentsSkipPaidOutOfRangeAndInactive() {
        val today = LocalDate.of(2026, 12, 10)
        val end = today.plusDays(30)
        val result = upcomingPayments(
            listOf(
                subscription("1", listOf(today.plusDays(5))),
                subscription("2", listOf(today), paidDates = listOf(today)),
                subscription("3", listOf(today.plusDays(2)), active = false),
                subscription("4", listOf(today.minusDays(1), end.plusDays(1))),
                subscription("5", listOf(today.plusDays(1), today.plusDays(8)), paidDates = listOf(today.plusDays(3)), frequency = "weekly"),
            ),
            today,
            end,
        )
        assertEquals(listOf("5" to today.plusDays(8), "1" to today.plusDays(5)).sortedBy { it.second }, result.map { it.subscriptionId to it.date })
        assertAmount("150.50", result.first().amount, "average of min and max")
    }

    // --- recent ---

    @Test
    fun recentTransactionsAreDedupedAndCapped() {
        val groups = listOf("1", "1", "2", "3", "4", "5", "6", "7").map { TransactionGroup(id = it, title = null, splits = emptyList()) }
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), recentTransactions(groups).map { it.id })
    }
}
