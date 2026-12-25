package cz.vymak.lampyris.ui.history

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.outlook.FREE_HORIZON
import cz.vymak.lampyris.ui.outlook.IncomeKind
import cz.vymak.lampyris.ui.outlook.LookBack
import cz.vymak.lampyris.ui.outlook.OutlookViewModel
import cz.vymak.lampyris.ui.outlook.Purchase
import cz.vymak.lampyris.ui.regular.PaymentMonitorViewModel
import cz.vymak.lampyris.ui.reserve.GoalProgress
import cz.vymak.lampyris.ui.reserve.ReserveViewModel
import cz.vymak.lampyris.ui.year.YearCard
import cz.vymak.lampyris.ui.year.YearNotice
import cz.vymak.lampyris.ui.year.YearViewModel
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** The payment monitor, the emergency fund, the outlook and the year on one fake server. */
@OptIn(ExperimentalCoroutinesApi::class)
class InsightViewModelsTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private var today: LocalDate = TODAY

    /** A rent and, every week, another shop. */
    private val payments = (monthly("2026-07", 5, "8000", "8000", "8000", "8000", "8000", "8000", party = "Landlord") +
        (0 until 28).map { entry(TODAY.minusWeeks(it.toLong()).toString(), "700", "Shop ${'a' + it % 26}${'a' + it / 26}") }).sorted()

    private val server = InsightServer(payments)
    private val preferences = FakeInsightPreferences()
    private lateinit var store: TransactionHistoryStore

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        store = TransactionHistoryStore(server, scope, today = { today })
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun monitor() = PaymentMonitorViewModel(server, server.management, store, preferences, findings = null, dispatcher)
    private fun reserve() = ReserveViewModel(server, server.management, store, preferences, dispatcher) { today }
    private val plus = MutableStateFlow(true)
    private fun outlook(saved: SavedStateHandle = SavedStateHandle()) =
        OutlookViewModel(server, server.management, store, saved, plus, dispatcher)

    @Test
    fun `hiding and restoring a payment needs no load`() = runTest(dispatcher) {
        val vm = monitor()
        val found = checkNotNull(vm.state.value.content.dataOrNull).found.single()
        assertEquals("Landlord", found.party)
        vm.setHidden(found.key, hidden = true)
        val data = checkNotNull(vm.state.value.content.dataOrNull)
        assertEquals(listOf(found), data.hidden)
        assertTrue(data.isQuiet)
        assertEquals(setOf(found.key), preferences.choices.value.hiddenPayments)
        vm.setHidden(found.key, hidden = false)
        assertEquals(1, vm.state.value.content.dataOrNull?.found?.size)
        assertEquals(1, server.transactionRanges.size)
    }

    @Test
    fun `a write reloads, a failed reload keeps the data`() = runTest(dispatcher) {
        val vm = monitor()
        server.entries = payments.filter { it.partyName != "Landlord" }
        server.changes.emit(Unit)
        advanceUntilIdle()
        assertTrue(checkNotNull(vm.state.value.content.dataOrNull).isQuiet)

        server.offline = true
        vm.refresh()
        assertNotNull(vm.state.value.reloadError)
        assertFalse(vm.state.value.refreshing)
        assertTrue(vm.state.value.content is LoadState.Success)
        vm.onReloadErrorShown()
        assertNull(vm.state.value.reloadError)
    }

    @Test
    fun `the first load can fail and be repeated`() = runTest(dispatcher) {
        server.offline = true
        val vm = outlook()
        assertTrue(vm.state.value.content is LoadState.Error)
        server.offline = false
        vm.retry()
        assertTrue(vm.state.value.content is LoadState.Success)
    }

    @Test
    fun `the screens share one history`() = runTest(dispatcher) {
        monitor()
        reserve()
        outlook()
        assertEquals(1, server.transactionRanges.size)
    }

    @Test
    fun `the fund counts what is paid from a card repaid in full whose statement has yet to come`() = runTest(dispatcher) {
        today = LocalDate.of(2027, 1, 5)
        val since = listOf("2026-12-29", "2027-01-04").map { entry(it, "700", "Shop $it") }
        val card = (0 until 60).map { entry(LocalDate.of(2026, 11, 30).minusDays(2L * it).toString(), "${100 + 37 * it % 90}", "Market", account = "c") } +
            monthly("2026-06", 12, *Array(6) { "299" }).map { it.copy(sourceId = "c", sourceName = "c") }
        server.entries = (payments + since + card).sorted()
        server.accounts = listOf(account("a", "180000"), account("c", "0", role = "ccAsset"))
        assertAmount("8299", reserve().state.value.content.dataOrNull?.reserve?.regular)
    }

    @Test
    fun `the accounts and the goal of the fund are kept`() = runTest(dispatcher) {
        server.accounts = listOf(account("a", "30000"), account("s", "150000", role = "savingAsset"))
        val vm = reserve()
        val view = checkNotNull(vm.state.value.content.dataOrNull)
        assertAmount("180000", view.reserve?.fund)
        assertAmount("8000", view.reserve?.regular)
        assertEquals(6, view.goalMonths)
        assertEquals(GoalProgress.Reached, view.goal)
        vm.setIncluded("s", included = false)
        vm.setGoal(12)
        val changed = checkNotNull(vm.state.value.content.dataOrNull)
        assertAmount("30000", changed.reserve?.fund)
        assertEquals(33, (changed.goal as GoalProgress.Missing).months)
        assertEquals(setOf("s"), preferences.choices.value.excludedAccounts)
        vm.setIncluded("s", included = true)
        assertAmount("180000", vm.state.value.content.dataOrNull?.reserve?.fund)
    }

    @Test
    fun `the free days say the same about the income as the whole outlook, also in the week of the rent`() = runTest(dispatcher) {
        val tips = listOf(
            "2026-09-25" to "14000", "2026-10-02" to "9000", "2026-10-14" to "28000", "2026-11-05" to "5000", "2026-11-26" to "14000", "2026-12-03" to "14000",
        ).map { (date, amount) -> entry(date, amount, "Employer", TransactionType.DEPOSIT) }
        val rent = monthly("2026-07", 26, "12000", "12000", "12000", "12000", "12000", party = "Landlord")
        server.entries = (payments.filter { it.partyName != "Landlord" } + rent + tips).sorted()
        plus.value = false
        val vm = outlook()
        val free = checkNotNull(vm.state.value.content.dataOrNull)
        assertEquals(FREE_HORIZON, free.outlook?.days?.size)
        assertEquals(listOf("Landlord"), free.outlook?.events?.map { it.name })
        assertEquals(IncomeKind.NONE, free.outlook?.incomeKind, "the rent alone would hide the income")
        assertEquals(IncomeKind.AVERAGE, free.incomeKind)
        plus.value = true
        val whole = checkNotNull(vm.state.value.content.dataOrNull)
        assertEquals(30, whole.outlook?.days?.size)
        assertEquals(free.incomeKind, whole.incomeKind)
    }

    @Test
    fun `the outlook changes its accounts and length and survives a lost process`() = runTest(dispatcher) {
        server.accounts = listOf(account("a", "50000"), account("b", "1"))
        val saved = SavedStateHandle()
        val vm = outlook(saved)
        assertEquals(30, vm.state.value.content.dataOrNull?.outlook?.days?.size)
        vm.setHorizon(90)
        vm.setAccount("b")
        assertEquals("b", vm.state.value.content.dataOrNull?.accountId)
        assertNull(vm.state.value.content.dataOrNull?.outlook)
        vm.setAccount("a")
        assertEquals(90, vm.state.value.content.dataOrNull?.outlook?.days?.size)
        assertEquals(90 to "a", outlook(saved).state.value.let { it.horizon to it.accountId })
        // An account that is gone.
        server.accounts = listOf(account("c", "5"), account("a", "5", active = false))
        assertNull(outlook(saved).state.value.accountId)
    }

    @Test
    fun `a trial purchase lowers the balance and is never outside the outlook`() = runTest(dispatcher) {
        server.accounts = listOf(account("a", "20000"))
        val vm = outlook()
        val plain = checkNotNull(vm.state.value.content.dataOrNull?.outlook)
        vm.setPurchase(Purchase("abc"))
        assertNull(vm.state.value.trial)
        vm.setPurchase(Purchase("10000+5000"))
        assertEquals(TODAY.plusDays(1), vm.state.value.purchaseDay)
        assertAmount((plain.end.balance - big("15000")).toPlainString(), vm.state.value.trial?.end?.balance)
        vm.setPurchase(Purchase("1", TODAY.plusDays(500)))
        assertEquals(TODAY.plusDays(30), vm.state.value.purchaseDay)
    }

    @Test
    fun `without Plus the outlook has 7 days, no trial purchase and no look back`() = runTest(dispatcher) {
        server.accounts = listOf(account("a", "50000"))
        val vm = outlook()
        vm.setHorizon(90)
        vm.setPurchase(Purchase("1000"))
        assertTrue(checkNotNull(vm.state.value.content.dataOrNull).checks.isNotEmpty())

        plus.value = false
        val free = checkNotNull(vm.state.value.content.dataOrNull)
        assertFalse(free.plus)
        assertEquals(7, free.outlook?.days?.size)
        assertEquals(emptyList<LookBack>(), free.checks)
        // The offer may say that Plus tells how accurate it would have been: there is enough history for it.
        assertTrue(free.canLookBack)
        assertNull(vm.state.value.trial)

        // Bought: the length chosen before is back.
        plus.value = true
        assertEquals(90, vm.state.value.content.dataOrNull?.outlook?.days?.size)
    }

    private fun year(dir: File, saved: SavedStateHandle = SavedStateHandle(), draw: (YearCard, File) -> Unit = { _, file -> file.writeText("png") }) =
        YearViewModel(server, server.extras, store, saved, dir, draw, dispatcher, dispatcher) { today }

    @Test
    fun `a year is loaded once and older ones on their own`(@TempDir dir: File) = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val vm = year(dir, saved)
        val review = checkNotNull(vm.state.value.content.dataOrNull)
        assertEquals(2026, review.year)
        assertAmount("280000", review.income)
        assertNotNull(review.moments)
        assertAmount("2025", review.netWorthStart)
        assertFalse(vm.state.value.canGoNext)
        vm.move(1)
        assertEquals(2026, vm.state.value.year)
        vm.move(-1)
        assertEquals(day("2025-01-01") to day("2025-12-31"), server.transactionRanges.last())
        assertTrue(checkNotNull(vm.state.value.content.dataOrNull).isEmpty)
        val loads = server.transactionRanges.size
        vm.move(1)
        assertEquals(loads, server.transactionRanges.size)
        vm.move(-1)
        assertEquals(2025, year(dir, saved).state.value.year)
    }

    @Test
    fun `January opens the year that has just ended`(@TempDir dir: File) = runTest(dispatcher) {
        today = day("2027-01-10")
        val state = year(dir).state.value
        assertEquals(2026, state.year)
        assertTrue(state.canGoNext)
        assertEquals(true, state.content.dataOrNull?.isWholeYear)
    }

    @Test
    fun `the picture is made on request and may fail`(@TempDir dir: File) = runTest(dispatcher) {
        var card: YearCard? = null
        val target = File(dir, "sub")
        val vm = year(target, draw = { one, file ->
            card = one
            file.writeText("png")
        })
        vm.makePicture()
        assertEquals("lampyris-2026.png", vm.state.value.picture?.name)
        assertEquals("Groceries", card?.topCategory)
        vm.closePicture()
        assertNull(vm.state.value.picture)
        val failing = year(target, draw = { _, _ -> throw IOException("full") })
        failing.makePicture()
        assertNull(failing.state.value.picture)
        assertEquals(YearNotice.PictureFailed, failing.state.value.notice)
    }
}
