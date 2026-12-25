package cz.vymak.lampyris.ui.dashboard

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.statements.assetAccount
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    private var today = LocalDate.of(2026, 12, 31)
    private var offline = false
    private val historyEnds = mutableListOf<LocalDate>()

    /** Answers at once and on the test's thread; what the tests do not look at fails like an error of the server. */
    private val repository = object : FireflyRepository by unsupported<FireflyRepository>() {
        override val changes: SharedFlow<Unit> = MutableSharedFlow()

        override suspend fun summary(start: LocalDate, end: LocalDate): Summary {
            if (offline) throw FireflyException.Network(IOException("offline"))
            return Summary(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        }

        override suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod): List<ChartSeries> {
            historyEnds += end
            return emptyList()
        }
    }

    private val stored = MutableStateFlow(AppSettings())
    private val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
        override val settings: Flow<AppSettings> = stored
    }

    private inline fun <reified T : Any> unsupported(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            throw FireflyException.Server(500, method.name)
        } as T

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a user without any account is told to create the first one, not one with inactive accounts`() = runTest {
        var accounts = emptyList<Account>()
        val answering = object : FireflyRepository by repository {
            override suspend fun accounts(type: AccountListType) = accounts
        }
        val vm = DashboardViewModel(answering, settings, unsupported<ExtrasRepository>()) { today }
        advanceUntilIdle()
        assertEquals(LoadState.Success(emptyList<Account>()) to false, vm.state.value.accounts to vm.state.value.hasAccounts)

        accounts = listOf(assetAccount("1", "Starý účet").copy(active = false))
        vm.refresh()
        advanceUntilIdle()
        assertEquals(LoadState.Success(emptyList<Account>()) to true, vm.state.value.accounts to vm.state.value.hasAccounts)
    }

    @Test
    fun `the net worth is of today and its change has the loans in it`() = runTest {
        today = LocalDate.of(2026, 12, 24)
        val zone = ZoneId.of("Europe/Prague")
        val now = today.atTime(10, 0).atZone(zone)
        val demo = DemoFireflyRepository(clock = Clock.fixed(now.toInstant(), zone), latencyMs = 0)
        suspend fun worth(day: LocalDate) = demo.summary(day, day).netWorth.first().amount
        demo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        date = now.plusDays(4).toOffsetDateTime(), amount = BigDecimal(15000), description = "Dovolená",
                        sourceId = demo.accounts(AccountListType.ASSET).first().id, destinationName = "Cestovka",
                    ),
                ),
            ),
        )
        val vm = DashboardViewModel(demo, settings, unsupported<ExtrasRepository>()) { today }
        val shown = vm.state.first { it.summary is LoadState.Success && it.balanceTrend is LoadState.Success }
        assertEquals(0, worth(today).compareTo(shown.summary.dataOrNull!!.netWorth.first().amount))
        assertEquals(0, (worth(today) - worth(LocalDate.of(2026, 11, 24))).compareTo(shown.balanceTrend.dataOrNull!!.change))
    }

    /** With the rent of the 28th entered on the 22nd the tiles and the card have to say the same. */
    @Test
    fun `the balance of the month covers the whole month like the tiles`() = runTest {
        today = LocalDate.of(2026, 12, 22)
        DashboardViewModel(repository, settings, unsupported<ExtrasRepository>()) { today }
        advanceUntilIdle()
        assertEquals(LocalDate.of(2026, 12, 31), historyEnds.last())
    }

    @Test
    fun `a new month never shows the figures of the last one`() = runTest {
        val vm = DashboardViewModel(repository, settings, unsupported<ExtrasRepository>()) { today }
        advanceUntilIdle()
        assertTrue(vm.state.value.summary is LoadState.Success)
        offline = true
        // The same month: what was loaded stays when the reload fails.
        vm.refresh()
        advanceUntilIdle()
        assertTrue(vm.state.value.summary is LoadState.Success)
        today = LocalDate.of(2027, 1, 1)
        vm.onResumed()
        advanceUntilIdle()
        assertEquals(today, vm.state.value.today)
        assertTrue(vm.state.value.summary is LoadState.Error)
    }
}
