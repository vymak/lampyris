package cz.vymak.lampyris.ui.cashflow

import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.subscriptions.settlingRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

private val czk = Currency(id = "31", code = "CZK", symbol = "Kč")

/** An implementation of [T] whose every member throws; fakes delegate to it and override what a test needs. */
private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

/** Records the calls (name and start date); [failing] names calls that throw. */
private class FakeRepository : FireflyRepository by unsupported<FireflyRepository>() {
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val calls = mutableListOf<Pair<String, LocalDate?>>()
    val failing = mutableSetOf<String>()
    var budgets = emptyList<Budget>()

    /** The budgets of the days since this one do not load. */
    var failingDays: LocalDate? = null

    private fun record(name: String, start: LocalDate?) {
        calls += name to start
        if (name in failing) throw FireflyException.Network(RuntimeException("offline"))
    }

    override suspend fun primaryCurrency(): Currency {
        record("primary", null)
        return czk
    }

    override suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod): List<ChartSeries> {
        record("history", start)
        return listOf(
            ChartSeries("earned", czk, listOf(ChartPoint(start, BigDecimal("40000")))),
            ChartSeries("spent", czk, listOf(ChartPoint(start, BigDecimal("15000")))),
        )
    }

    override suspend fun expensesByBudget(start: LocalDate, end: LocalDate): List<NamedAmount> {
        record("byBudget", start)
        return listOf(NamedAmount("10", "Jídlo", BigDecimal("6000"), czk))
    }

    override suspend fun expensesByCategory(start: LocalDate, end: LocalDate): List<NamedAmount> {
        record("byCategory", start)
        return listOf(NamedAmount("20", "Potraviny", BigDecimal("6000"), czk))
    }

    override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
        record("budgets", start)
        if (start == failingDays) throw FireflyException.Network(RuntimeException("offline"))
        return budgets
    }

    override suspend fun subscriptions(start: LocalDate, end: LocalDate): List<Subscription> {
        record("subscriptions", start)
        return emptyList()
    }
}

private class FakeExtras(private val repository: FakeRepository) : ExtrasRepository by unsupported<ExtrasRepository>() {
    override suspend fun incomeByRevenue(start: LocalDate, end: LocalDate): List<NamedAmount> {
        repository.calls += "income" to start
        if ("income" in repository.failing) throw FireflyException.Network(RuntimeException("offline"))
        return listOf(NamedAmount("9", "Zaměstnavatel", BigDecimal("40000"), czk))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CashFlowViewModelTest {

    private val today = LocalDate.of(2026, 12, 12)
    private val december = Period.month(YearMonth.of(2026, 12))
    private val november = Period.month(YearMonth.of(2026, 11))
    private val january = Period.month(YearMonth.of(2027, 1))
    private val repository = FakeRepository()
    private val extras = FakeExtras(repository)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = CashFlowViewModel(repository, extras, today = { today })

    private fun CashFlowViewModel.data(): CashFlowData =
        assertInstanceOf(LoadState.Success::class.java, state.value.content).data as CashFlowData

    private fun callNames(start: LocalDate) = repository.calls.filter { it.second == start }.map { it.first }.toSet()

    @Test
    fun currentMonthLoadsEverythingIncludingSubscriptions() {
        val vm = viewModel()

        assertEquals(december, vm.state.value.period)
        assertEquals(CashFlowPhase.CURRENT, vm.data().phase)
        assertEquals(setOf("history", "income", "byBudget", "byCategory", "budgets"), callNames(december.start))
        // Payments made around the month settle its due dates too.
        assertEquals(setOf("subscriptions"), callNames(settlingRange(december, today).start))
        assertFalse(vm.data().incomplete)
    }

    @Test
    fun pastMonthSkipsSubscriptions() {
        val vm = viewModel()
        vm.setPeriod(november)

        assertEquals(CashFlowPhase.PAST, vm.data().phase)
        assertEquals(setOf("history", "income", "byBudget", "byCategory", "budgets"), callNames(november.start))
        assertFalse(vm.data().incomplete)
    }

    @Test
    fun futureMonthLoadsNothing() {
        val vm = viewModel()
        vm.setPeriod(january)

        assertEquals(CashFlowPhase.FUTURE, vm.data().phase)
        assertTrue(callNames(january.start).isEmpty())
    }

    @Test
    fun switchingBackUsesTheCache() {
        val vm = viewModel()
        vm.setPeriod(november)
        vm.setPeriod(december)

        assertEquals(1, repository.calls.count { it == "history" to december.start })
        assertEquals(december, vm.data().period)
    }

    @Test
    fun changesDropTheCacheAndReloadSilently() {
        val vm = viewModel()
        vm.changeGate.setVisible(true)
        repository.changes.tryEmit(Unit)

        assertEquals(2, repository.calls.count { it == "history" to december.start })
        assertInstanceOf(LoadState.Success::class.java, vm.state.value.content)
    }

    @Test
    fun optionalFailureMarksTheRiverIncomplete() {
        repository.failing += "byBudget"
        val vm = viewModel()

        val data = vm.data()
        assertTrue(data.incomplete)
        assertNull(data.byBudget)
        assertEquals(1, data.byCategory?.count { it.key == "c:20" })
    }

    @Test
    fun withoutTheSpendingOfTheRunningLimitsNothingIsSaidAboutWhatIsLeft() {
        val week = LocalDate.of(2026, 12, 7)
        val limit = BudgetLimit("l", "10", week, week.plusDays(6), BigDecimal("700"), czk, BigDecimal("100"), "weekly")
        repository.budgets = listOf(Budget("10", "Jídlo", true, listOf(Money(BigDecimal("600"), czk)), listOf(limit), null, null, null, null, null))
        assertTrue(viewModel().data().let { it.hasLimits && !it.incomplete })

        repository.failingDays = week
        val data = viewModel().data()
        assertTrue(data.incomplete)
        assertFalse(data.hasLimits)
        assertEquals(0, data.left.signum())
    }

    @Test
    fun aPastMonthNeedsWhatWasSpentAgainstTheLimitForTheYear() {
        val limit = BudgetLimit("l", "10", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), BigDecimal("6000"), czk, null, "yearly")
        repository.budgets = listOf(Budget("10", "Jídlo", true, listOf(Money(BigDecimal("6000"), czk)), listOf(limit), null, null, null, null, null))
        val vm = viewModel()
        repository.calls.clear()
        vm.setPeriod(november)

        assertEquals(setOf("budgets"), callNames(limit.start))
        val stream = vm.data().byBudget!!.first { it.key == "b:10" }
        assertEquals(BigDecimal("6000") to null, stream.limit to stream.overspent)
    }

    @Test
    fun historyFailureIsAnError() {
        repository.failing += "history"
        val vm = viewModel()

        assertInstanceOf(LoadState.Error::class.java, vm.state.value.content)
    }

    @Test
    fun failedRefreshKeepsTheRiverAndReportsOnce() {
        val vm = viewModel()
        repository.failing += "history"
        vm.refresh()

        assertInstanceOf(LoadState.Success::class.java, vm.state.value.content)
        assertTrue(vm.state.value.transientError != null)
        assertFalse(vm.state.value.isRefreshing)
        vm.onTransientErrorShown()
        assertNull(vm.state.value.transientError)
    }

    @Test
    fun switchingTheBreakdownLoadsNothing() {
        val vm = viewModel()
        val before = repository.calls.size
        vm.setBreakdown(CashFlowBreakdown.CATEGORIES)

        assertEquals(CashFlowBreakdown.CATEGORIES, vm.state.value.breakdown)
        assertEquals(before, repository.calls.size)
    }
}
