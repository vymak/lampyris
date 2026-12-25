package cz.vymak.lampyris.ui

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.ui.budgets.BudgetDetailViewModel
import cz.vymak.lampyris.ui.budgets.BudgetsViewModel
import cz.vymak.lampyris.ui.cashflow.CashFlowPhase
import cz.vymak.lampyris.ui.cashflow.CashFlowViewModel
import cz.vymak.lampyris.ui.categories.CategoriesViewModel
import cz.vymak.lampyris.ui.categories.CategoryDetailViewModel
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.insights.InsightsViewModel
import cz.vymak.lampyris.ui.piggybanks.PiggyBanksViewModel
import cz.vymak.lampyris.ui.recurrences.RecurrencesViewModel
import cz.vymak.lampyris.ui.spending.SpendingCalendarViewModel
import cz.vymak.lampyris.ui.subscriptions.SubscriptionsViewModel
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Screens left open over night count with the new day once they are shown again. */
@OptIn(ExperimentalCoroutinesApi::class)
class NewDayTest {

    private var today = LocalDate.of(2026, 12, 23)
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneId.of("Europe/Prague")
        override fun withZone(zone: ZoneId) = this
        override fun instant(): Instant = today.atTime(12, 0).atZone(zone).toInstant()
    }
    private val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
    private val repository = blocking<FireflyRepository>(demo)
    private val extras = blocking<ExtrasRepository>(DemoExtrasRepository(demo))
    private val management = blocking<ManagementRepository>(DemoManagementRepository(demo))
    private var offline = false

    /** [target] answering at once, so nothing has to be waited for; [offline] nothing answers. */
    private inline fun <reified T : Any> blocking(target: T): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            val arguments = args.orEmpty()
            if (arguments.lastOrNull() !is Continuation<*>) return@newProxyInstance method.invoke(target, *arguments)
            if (offline) throw FireflyException.Network(IOException("offline"))
            runBlocking {
                suspendCoroutineUninterceptedOrReturn<Any?> { method.invoke(target, *arguments.dropLast(1).toTypedArray(), it) }
            }
        } as T

    private val december = Period.month(YearMonth.of(2026, 12))
    private val january = Period.month(YearMonth.of(2027, 1))
    private val november = Period.month(YearMonth.of(2026, 11))

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    /** The app is left on the screen and opened again on [day]. */
    private fun ChangeGate.openOn(day: String) {
        setVisible(false)
        today = LocalDate.parse(day)
        setVisible(true)
    }

    @Test
    fun `the days left of the budgets and what is overdue are of the new day`() {
        val budgets = BudgetsViewModel(repository) { today }
        val before = budgets.state.value.content.dataOrNull!!.totals!!.daysLeft!!
        budgets.changeGate.openOn("2026-12-24")
        assertEquals(before - 1, budgets.state.value.content.dataOrNull!!.totals!!.daysLeft)

        val subscriptions = SubscriptionsViewModel(repository) { today }
        val recurrences = RecurrencesViewModel(repository, management) { today }
        val piggyBanks = PiggyBanksViewModel(repository) { today }
        for ((gate, day) in listOf(
            subscriptions.changeGate to { subscriptions.uiState.value.content.dataOrNull!!.today },
            recurrences.changeGate to { recurrences.state.value.content.dataOrNull!!.today },
            piggyBanks.changeGate to { piggyBanks.uiState.value.content.dataOrNull!!.today },
        )) {
            assertEquals(LocalDate.of(2026, 12, 24), day())
            gate.openOn("2026-12-25")
            assertEquals(LocalDate.of(2026, 12, 25), day())
            today = LocalDate.of(2026, 12, 24)
        }
    }

    @Test
    fun `the current month goes on, a period somebody has picked stays`() {
        val budgetId = runBlocking { demo.budgets(december.start, december.end).first().id }
        val categoryId = runBlocking { demo.categories(december.start, december.end).first().id }
        class Screen(val gate: ChangeGate, val setPeriod: (Period) -> Unit, val shown: () -> Pair<Period, LoadState<*>>)
        val screens: Map<String, () -> Screen> = mapOf(
            "budgets" to { BudgetsViewModel(repository) { today }.let { vm -> Screen(vm.changeGate, vm::setPeriod) { vm.state.value.let { it.period to it.content } } } },
            "budget" to { BudgetDetailViewModel(repository, budgetId, { today }).let { vm -> Screen(vm.changeGate, vm::setPeriod) { vm.state.value.let { it.period to it.content } } } },
            "categories" to { CategoriesViewModel(repository, management) { today }.let { vm -> Screen(vm.changeGate, vm::setPeriod) { vm.state.value.let { it.period to it.content } } } },
            "category" to { CategoryDetailViewModel(repository, management, categoryId, { today }).let { vm -> Screen(vm.changeGate, vm::setPeriod) { vm.state.value.let { it.period to it.content } } } },
            "statistics" to { InsightsViewModel(extras, repository, management, { today }).let { vm -> Screen(vm.changeGate, vm::setPeriod) { vm.state.value.let { it.period to it.content } } } },
            "cash flow" to { CashFlowViewModel(repository, extras) { today }.let { vm -> Screen(vm.changeGate, vm::setPeriod) { vm.state.value.let { it.period to it.content } } } },
            "subscriptions" to { SubscriptionsViewModel(repository) { today }.let { vm -> Screen(vm.changeGate, vm::setPeriod) { vm.uiState.value.let { it.period to it.content } } } },
        )
        for ((name, open) in screens) {
            today = LocalDate.of(2026, 12, 31)
            val untouched = open()
            assertEquals(december, untouched.shown().first, name)
            untouched.gate.openOn("2027-01-01")
            assertEquals(january, untouched.shown().first, name)
            assertTrue(untouched.shown().second is LoadState.Success, name)

            today = LocalDate.of(2026, 12, 31)
            val picked = open()
            picked.setPeriod(november)
            picked.gate.openOn("2027-01-01")
            assertEquals(november, picked.shown().first, name)
            assertTrue(picked.shown().second is LoadState.Success, name)
        }
    }

    @Test
    fun `a limit being typed keeps its month until the sheet is closed`() {
        today = LocalDate.of(2026, 12, 31)
        val saved = SavedStateHandle()
        val budgets = BudgetsViewModel(repository, saved) { today }
        budgets.onEditLimit()
        budgets.changeGate.openOn("2027-01-01")
        assertEquals(december, budgets.state.value.period)
        budgets.onLimitClosed()
        assertEquals(january, budgets.state.value.period)
        assertTrue(saved.keys().isEmpty())
        // One that was picked stays also without the sheet.
        budgets.setPeriod(november)
        budgets.onEditLimit()
        budgets.onLimitClosed()
        assertEquals(november, budgets.state.value.period)
    }

    @Test
    fun `going back to the current month in the budgets is no choice`() {
        val budgetId = runBlocking { demo.budgets(december.start, december.end).first().id }
        fun restored(saved: SavedStateHandle) = SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) })
        today = LocalDate.of(2026, 12, 31)
        val saved = SavedStateHandle()
        val budgets = BudgetsViewModel(repository, saved) { today }
        budgets.setPeriod(november)
        budgets.setPeriod(december)
        budgets.changeGate.openOn("2027-01-01")
        assertEquals(january, budgets.state.value.period)
        assertEquals(january, BudgetsViewModel(repository, restored(saved)) { today }.state.value.period)

        // Also in a detail opened with another month, such as that of the cash flow.
        today = LocalDate.of(2026, 12, 31)
        val inDetail = SavedStateHandle()
        fun detail(state: SavedStateHandle) = BudgetDetailViewModel(repository, budgetId, { today }, november, state)
        val budget = detail(inDetail)
        assertEquals(november, budget.state.value.period)
        budget.setPeriod(december)
        budget.changeGate.openOn("2027-01-01")
        assertEquals(january, budget.state.value.period)
        assertEquals(january, detail(restored(inDetail)).state.value.period)
        // The limit sheet changes nothing about it, and another choice counts again.
        budget.onEditLimit()
        budget.onLimitClosed()
        assertEquals(january, detail(restored(inDetail)).state.value.period)
        budget.setPeriod(december)
        assertEquals(december, detail(restored(inDetail)).state.value.period)
    }

    @Test
    fun `the river of a month that is over tells what was saved`() {
        today = LocalDate.of(2026, 12, 31)
        val cashFlow = CashFlowViewModel(repository, extras) { today }
        cashFlow.setPeriod(november)
        cashFlow.setPeriod(december)
        assertEquals(CashFlowPhase.CURRENT, cashFlow.state.value.content.dataOrNull!!.phase)
        cashFlow.changeGate.openOn("2027-01-02")
        assertEquals(december, cashFlow.state.value.period)
        assertEquals(CashFlowPhase.PAST, cashFlow.state.value.content.dataOrNull!!.phase)
        assertNull(cashFlow.state.value.content.dataOrNull!!.daysLeft)
    }

    @Test
    fun `the calendar goes on to the new month and counts the kept ones again`() {
        val calendar = SpendingCalendarViewModel(repository, null, flowOf(true)) { today }
        fun shown() = calendar.state.value
        calendar.changeGate.openOn("2026-12-24")
        assertEquals(LocalDate.of(2026, 12, 24), shown().today)
        calendar.previousMonth()
        calendar.changeGate.openOn("2027-01-01")
        assertEquals(YearMonth.of(2026, 11), shown().month)
        assertTrue(shown().canGoNext)
        calendar.nextMonth()
        calendar.nextMonth()
        assertEquals(YearMonth.of(2027, 1), shown().month)
        calendar.changeGate.openOn("2027-02-01")
        assertEquals(YearMonth.of(2027, 2), shown().month)
        assertTrue(shown().data is LoadState.Success)
    }

    @Test
    fun `without a connection the data of yesterday stay and are loaded once it is back`() {
        val budgets = BudgetsViewModel(repository) { today }
        val before = budgets.state.value.content.dataOrNull!!.totals!!.daysLeft!!
        offline = true
        budgets.changeGate.openOn("2026-12-24")
        assertEquals(before, budgets.state.value.content.dataOrNull!!.totals!!.daysLeft)
        offline = false
        budgets.changeGate.openOn("2026-12-24")
        assertEquals(before - 1, budgets.state.value.content.dataOrNull!!.totals!!.daysLeft)
        // At the end of a month there is nothing to keep: the figures of December are not those of January.
        offline = true
        budgets.changeGate.openOn("2027-01-01")
        assertTrue(budgets.state.value.content is LoadState.Error)
        offline = false
        budgets.changeGate.openOn("2027-01-01")
        assertEquals(31, budgets.state.value.content.dataOrNull!!.totals!!.daysLeft)
    }
}
