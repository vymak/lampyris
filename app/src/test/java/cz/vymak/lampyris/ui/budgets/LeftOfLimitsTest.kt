package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.cashflow.CashFlowViewModel
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.dashboard.DashboardBudgets
import cz.vymak.lampyris.ui.dashboard.DashboardViewModel
import cz.vymak.lampyris.ui.history.unsupported
import cz.vymak.lampyris.widget.loadWidgetSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

private val CZK = Currency(id = "1", code = "CZK", symbol = "Kč")

/** One budget with a limit of [amount] for each of [ranges] and these [payments]. */
private class OneBudget(
    var amount: Int,
    private val ranges: List<Period>,
    private val payments: List<Pair<LocalDate, Int>>,
) : FireflyRepository by unsupported<FireflyRepository>() {
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private fun spent(start: LocalDate, end: LocalDate) =
        BigDecimal(payments.filter { (day) -> !day.isBefore(start) && !day.isAfter(end) }.sumOf { it.second })

    override suspend fun primaryCurrency() = CZK

    /** Left to spend is of the yearly view set on the server. */
    override suspend fun summary(start: LocalDate, end: LocalDate) =
        Summary(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), listOf(Money(BigDecimal(25000), CZK)), emptyList())

    /** The days asked about, as many times as they were. */
    val asked = mutableListOf<Period>()

    /** The days nothing comes for. */
    var failing: Period? = null

    override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
        asked += Period(start, end)
        if (Period(start, end) == failing) throw FireflyException.Network(IOException("offline"))
        return listOf(budget(start, end, limitSpendingFrom))
    }

    private fun budget(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?) =
        Budget(
            id = "1", name = "Jídlo", active = true, spent = listOf(Money(spent(start, end), CZK)), autoBudgetType = null,
            autoBudgetAmount = null, autoBudgetPeriod = null, notes = null, order = null,
            limits = ranges.filter { !it.start.isAfter(end) && !it.end.isBefore(start) }.map {
                // The server leaves the last day of a limit out unless it is asked about its period.
                val whole = limitSpendingFrom != null && !it.end.isBefore(limitSpendingFrom) || it == Period(start, end)
                val spent = spent(it.start, if (whole) it.end else it.end.minusDays(1))
                BudgetLimit("${it.start}", "1", it.start, it.end, BigDecimal(amount), CZK, spent, null)
            },
        )

    override suspend fun budgetTransactions(budgetId: String, page: Int, start: LocalDate, end: LocalDate) =
        Page(emptyList<TransactionGroup>(), currentPage = 1, totalPages = 1, total = 0)

    override suspend fun expensesByBudget(start: LocalDate, end: LocalDate) = emptyList<NamedAmount>()

    override suspend fun expensesByCategory(start: LocalDate, end: LocalDate) = emptyList<NamedAmount>()

    override suspend fun subscriptions(start: LocalDate, end: LocalDate) = emptyList<Subscription>()

    override suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod) =
        listOf(ChartSeries("spent", CZK, listOf(ChartPoint(start, spent(start, end)))))
}

/**
 * What is left of the budgets on the screens as they load it: the budgets, the detail, the cash flow and the Overview say
 * the same about limits of which some are over.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LeftOfLimitsTest {

    private val today = LocalDate.of(2026, 12, 20)
    private val december = Period.month(YearMonth.of(2026, 12))

    private val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
        override val settings: Flow<AppSettings> = flowOf(AppSettings())
    }

    private val extras = object : ExtrasRepository by unsupported<ExtrasRepository>() {
        override suspend fun incomeByRevenue(start: LocalDate, end: LocalDate) = emptyList<NamedAmount>()
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun <T> LoadState<T>.data(): T = (this as LoadState.Success).data

    private fun BigDecimal?.plain(): String? = this?.stripTrailingZeros()?.toPlainString()

    /** What is left, for how many days and how much a day on every screen that says so. */
    private fun told(repository: FireflyRepository, period: Period, today: LocalDate = this.today): Map<String, List<Any?>> {
        val totals = BudgetsViewModel(repository) { today }.also { it.setPeriod(period) }.state.value.content.data().totals
        val detail = BudgetDetailViewModel(repository, "1", { today }, period).state.value.content.data()
        val river = CashFlowViewModel(repository, extras) { today }.also { it.setPeriod(period) }.state.value.content.data()
        return mapOf(
            "budgets" to listOf(totals.remaining.plain(), totals.daysLeft, totals.perDayLeft.plain()),
            "detail" to listOf(detail.row.remaining.plain(), detail.stats.daysLeft, detail.stats.perDayLeft.plain()),
            "cash flow" to listOf(river.left.plain(), river.daysLeft, river.perDayLeft.plain()),
        )
    }

    private fun overview(repository: FireflyRepository): DashboardBudgets =
        DashboardViewModel(repository, settings, extras) { today }.state.value.budgets.data()

    private fun everywhere(vararg figures: Any?) = listOf("budgets", "detail", "cash flow").associateWith { figures.toList() }

    @Test
    fun `in a year of monthly limits it is what this month has left`() = runTest {
        val months = (1..12).map { Period.month(YearMonth.of(2026, it)) }
        val repository = OneBudget(10000, months, months.map { it.start to if (it == december) 5000 else 8000 })
        assertEquals(everywhere("5000", 12L, "416.66"), told(repository, Period.year(2026)))
        assertEquals(listOf("5000", "5000"), overview(repository).let { listOf(it.leftToSpend?.amount, it.limited.single().remaining) }.map { it.plain() })
        // The widget too, whatever the view range of the server is.
        assertEquals("5000", loadWidgetSnapshot(repository, "server", today, updatedAt = 0).leftToSpend?.toMoney()?.amount.plain())
        advanceUntilIdle()
    }

    @Test
    fun `in a month of weekly limits it is what this week has left, with what was bought today`() = runTest {
        fun day(text: String) = LocalDate.parse(text)
        val weeks = listOf("2026-11-30", "2026-12-07", "2026-12-14").map { Period(day(it), day(it).plusDays(6)) }
        val payments = listOf("2026-12-02" to 500, "2026-12-09" to 900, "2026-12-15" to 800, "2026-12-20" to 300)
        val repository = OneBudget(1400, weeks, payments.map { (date, amount) -> day(date) to amount })
        assertEquals(everywhere("300", 1L, "300"), told(repository, december))
        repository.asked.clear()
        val overview = overview(repository)
        // The month, all its weeks together and this week.
        assertEquals(3, repository.asked.size)
        val card = overview.limited.single()
        assertEquals(
            listOf("300", "300", "2500", "4200"),
            listOf(overview.leftToSpend?.amount, card.remaining, card.spent, card.limit).map { it.plain() },
        )
        assertEquals("300", loadWidgetSnapshot(repository, "server", today, updatedAt = 0).leftToSpend?.toMoney()?.amount.plain())
        advanceUntilIdle()
    }

    private val year = Period.year(2026)

    /** 12 000 for the year: 11 000 in March and 400 in December. */
    private fun insurance() = OneBudget(12000, listOf(year), listOf(LocalDate.of(2026, 3, 10) to 11000, LocalDate.of(2026, 12, 5) to 400))

    @Test
    fun `a limit for the year is whole on every screen, in the river only its part for the month`() = runTest {
        val repository = insurance()
        assertEquals(everywhere("600", 12L, "50"), told(repository, december))
        assertEquals(listOf("600", year), overview(repository).limited.single().let { listOf(it.remaining.plain(), it.limitPeriod) })
        // In March 1 000 is left for 292 days, 17 of them are in March.
        val march = Period.month(YearMonth.of(2026, 3))
        val paid = OneBudget(12000, listOf(year), listOf(LocalDate.of(2026, 3, 10) to 11000))
        val inMarch = listOf("1000", 292L, "3.42")
        assertEquals(
            mapOf("budgets" to inMarch, "detail" to inMarch, "cash flow" to listOf("58.21", 292L, "3.42")),
            told(paid, march, LocalDate.of(2026, 3, 15)),
        )
        advanceUntilIdle()
    }

    @Test
    fun `without the days of the limit the budgets show what is held against it and say that something is missing`() = runTest {
        val repository = insurance().apply { failing = year }
        val list = BudgetsViewModel(repository) { today }
        val detail = BudgetDetailViewModel(repository, "1", { today })
        fun rows() = listOf(list.state.value.content.data().limited.single(), detail.state.value.content.data().row)
            .map { listOf(it.limit.plain(), it.spent.plain(), it.remaining.plain()) }
        fun missing() = listOf(list.state.value.transientError, detail.state.value.transientError).map { it is FireflyException.Network }
        assertEquals(List(2) { listOf("12000", "11400", "600") } to listOf(true, true), rows() to missing())
        // Also after a changed limit, when the reload is silent.
        list.onTransientErrorShown()
        detail.onTransientErrorShown()
        repository.amount = 15000
        repository.changes.tryEmit(Unit)
        assertEquals(List(2) { listOf("15000", "11400", "3600") } to listOf(true, true), rows() to missing())
        // The next visit asks again.
        list.onTransientErrorShown()
        detail.onTransientErrorShown()
        repository.failing = null
        repository.asked.clear()
        list.changeGate.setVisible(true)
        detail.changeGate.setVisible(true)
        assertEquals(2 to listOf(false, false), repository.asked.count { it == year } to missing())
        list.changeGate.setVisible(true)
        assertEquals(2, repository.asked.count { it == year })
        advanceUntilIdle()
    }

    /** The first and the last value of the chart in the detail and the days asked about. */
    private fun chart(repository: OneBudget, period: Period): Pair<List<Double>, List<Period>> {
        repository.asked.clear()
        val line = BudgetDetailViewModel(repository, "1", { today }, period).state.value.chart.data().cumulative.filterNot { it.isNaN() }
        return listOf(line.first(), line.last()) to repository.asked.toList()
    }

    @Test
    fun `the chart of the detail begins where the limit was before`() = runTest {
        val november = Period.month(YearMonth.of(2026, 11))
        val before = Period(year.start, november.start.minusDays(1))
        assertEquals(listOf(11000.0, 11000.0) to listOf(november, year, before), chart(insurance(), november))
        // Not read: all that was spent outside of November.
        assertEquals(listOf(11400.0, 11400.0), chart(insurance().apply { failing = before }, november).first)
        // A limit for the month asks for nothing more than before.
        val monthly = OneBudget(5000, listOf(december), listOf(december.start to 400))
        assertEquals(listOf(december, Period(december.start, today)), chart(monthly, december).second)
        advanceUntilIdle()
    }

    @Test
    fun `the sheet for a limit of the year has all that was spent against it`() = runTest {
        val repository = insurance()
        val list = BudgetsViewModel(repository) { today }.state.value.content.data()
        val request = list.limitRequest("1", december)!!
        assertEquals(LimitRequest("1", december, year), request)
        assertEquals("11400", list.budgetIn(request)?.limits?.single()?.spent.plain())
        val detail = BudgetDetailViewModel(repository, "1", { today }).state.value.content.data()
        assertEquals(request, detail.limitRequest(december))
        assertEquals("11400", detail.budgetIn(request).limits.single().spent.plain())
        advanceUntilIdle()
    }

    @Test
    fun `the detail leaves payments entered ahead out of the pace`() = runTest {
        val payments = listOf(LocalDate.of(2026, 12, 5) to 4000, LocalDate.of(2026, 12, 28) to 3000)
        val detail = BudgetDetailViewModel(OneBudget(10000, listOf(december), payments), "1", { today }).state.value.content.data()
        // 4 000 in 20 days and 3 000 once.
        assertEquals(listOf("200", "9200", "-800"), listOf(detail.stats.dailyAverage, detail.stats.projection, detail.stats.projectionOver).map { it.plain() })
        advanceUntilIdle()
    }
}
