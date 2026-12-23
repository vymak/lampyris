package cz.vymak.lampyris.ui.spending

import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.history.InsightServer
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.YearMonth

@OptIn(ExperimentalCoroutinesApi::class)
class SpendingCalendarViewModelTest {

    private val december = YearMonth.of(2026, 12)
    private var today = day("2026-12-22")
    private val server = InsightServer(listOf(entry("2026-11-10", "300", "Shop"), entry("2026-12-05", "120", "Shop"), entry("2026-12-20", "80", "Shop")))
    private val plus = MutableStateFlow(true)

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(initialMonth: YearMonth? = null, plus: Flow<Boolean> = this.plus) =
        SpendingCalendarViewModel(server, initialMonth, plus) { today }

    private val SpendingCalendarViewModel.now get() = state.value

    @Test
    fun `with Plus it goes to the earlier months and starts with the asked one`() {
        val vm = viewModel(initialMonth = december.minusMonths(1))
        assertAmount("300", vm.now.data.dataOrNull?.total)
        vm.nextMonth()
        assertAmount("200", vm.now.data.dataOrNull?.total)
        vm.previousMonth()
        assertEquals(december.minusMonths(1), vm.now.month)
    }

    @Test
    fun `without Plus it is the running month only, with the expenses of its days`() {
        plus.value = false
        val vm = viewModel(initialMonth = december.minusMonths(1))
        vm.previousMonth()
        assertFalse(vm.now.plus)
        assertEquals(december, vm.now.month)
        assertAmount("200", vm.now.data.dataOrNull?.total)
        vm.selectDay(day("2026-12-05"))
        assertEquals(1, vm.now.data.dataOrNull?.groupsByDay?.get(vm.now.selectedDay)?.size)
        // The month and one question whether there is anything to offer before it.
        assertEquals(2, server.transactionRanges.size)
        assertTrue(vm.now.hasEarlier)
        server.entries = server.entries.filter { it.date.monthValue == 12 }
        assertFalse(viewModel().now.hasEarlier)
    }

    @Test
    fun `without Plus a new month replaces the old one`() {
        plus.value = false
        val vm = viewModel()
        vm.selectDay(day("2026-12-05"))
        today = day("2027-01-02")
        server.changes.tryEmit(Unit)
        assertEquals(YearMonth.of(2027, 1), vm.now.month)
        assertNull(vm.now.selectedDay)
    }

    @Test
    fun `buying Plus opens the earlier months at once and a refund closes them`() {
        plus.value = false
        val vm = viewModel()
        plus.value = true
        vm.previousMonth()
        assertAmount("300", vm.now.data.dataOrNull?.total)
        plus.value = false
        assertEquals(december, vm.now.month)
        assertAmount("200", vm.now.data.dataOrNull?.total)
    }

    @Test
    fun `nothing is loaded before it is known whether Plus is open`() {
        val vm = viewModel(plus = emptyFlow())
        vm.retry()
        assertTrue(server.transactionRanges.isEmpty())
    }
}
