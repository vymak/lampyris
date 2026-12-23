package cz.vymak.lampyris.ui.plus

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.months.Change
import cz.vymak.lampyris.ui.outlook.OutlookViewModel
import cz.vymak.lampyris.ui.regular.PaymentMonitorViewModel
import cz.vymak.lampyris.ui.reserve.ReserveViewModel
import cz.vymak.lampyris.ui.year.YearViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

/** The examples of Lampyris Plus have to show everything that is sold with them, on any day of the year. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlusExampleDataTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @ParameterizedTest
    @ValueSource(strings = ["2026-12-23", "2027-01-03", "2027-03-31", "2027-06-15"])
    fun `every example is whole`(day: String, @TempDir dir: File) = runBlocking<Unit> {
        val today = LocalDate.parse(day)
        val sample = DemoFireflyRepository(Clock.fixed(today.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC), latencyMs = 0, historyMonths = 25)
        val management = DemoManagementRepository(sample)
        val history = TransactionHistoryStore(sample, scope, today = { today })
        val preferences = ExamplePreferences()

        val monitor = PaymentMonitorViewModel(sample, management, history, preferences, null, dispatcher).state.mapNotNull { it.content.dataOrNull }.first()
        assertTrue(monitor.dearer.isNotEmpty() && monitor.found.isNotEmpty())

        val reserve = ReserveViewModel(sample, management, history, preferences).state.mapNotNull { it.content.dataOrNull }.first()
        assertNotNull(reserve.reserve)

        val outlook = OutlookViewModel(sample, management, history, SavedStateHandle(), flowOf(true), dispatcher)
            .state.mapNotNull { it.content.dataOrNull }.first()
        assertTrue(outlook.outlook != null && outlook.checks.isNotEmpty())

        val year = YearViewModel(sample, DemoExtrasRepository(sample), history, SavedStateHandle(), dir, { _, _ -> }, dispatcher, dispatcher) { today }
            .state.mapNotNull { it.content.dataOrNull }.first()
        assertTrue(year.moments?.largest != null && year.netWorthStart != null && year.netWorthEnd != null)
        assertTrue(year.more != null || year.less != null)
        // The whole last year is there, so the comparison makes sense.
        assertTrue(kotlin.math.abs((year.expensesChange as Change.By).ratio) < 0.2, "${year.expensesChange}")
    }
}
