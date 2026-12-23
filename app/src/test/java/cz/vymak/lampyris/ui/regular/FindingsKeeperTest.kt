package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.history.FakeInsightPreferences
import cz.vymak.lampyris.ui.history.InsightServer
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.monthly
import cz.vymak.lampyris.ui.history.sorted
import cz.vymak.lampyris.ui.history.subscription
import cz.vymak.lampyris.ui.history.unsupported
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** The card of the Overview over days, writes, failures and data sources. */
@OptIn(ExperimentalCoroutinesApi::class)
class FindingsKeeperTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private var today = TODAY
    private var metered = false
    private val rent = monthly("2026-08", 15, "8000", "8000", "8000", "8000", party = "Landlord")
    private val netflix = monthly("2026-08", 5, "199", "199", "199", "239", "239", party = "Netflix")
    private val coffee = entry("2026-12-20", "65", "Coffee")
    private val server = InsightServer((rent + netflix + coffee).sorted())
    private val preferences = FakeInsightPreferences()
    private val settings = MutableStateFlow(AppSettings(connectionMode = ConnectionMode.SERVER, serverUrl = "https://a"))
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

    private fun keeper(management: ManagementRepository = server.management) =
        FindingsKeeper(server, management, { store }, preferences, settings, { metered }, scope, dispatcher) { today }.also { it.start() }

    private fun overview(keeper: FindingsKeeper) = FindingViewModel(keeper, preferences, server.changes) { today }

    /** How many days of transactions every request asked for. */
    private val asked get() = server.transactionRanges.map { (from, to) -> ChronoUnit.DAYS.between(from, to).toInt() }

    private fun save(vararg entries: cz.vymak.lampyris.ui.history.HistoryEntry) {
        server.entries = (server.entries + entries).sorted()
        server.changes.tryEmit(Unit)
    }

    @Test
    fun `the whole history once a week, on the other days only what is due`() {
        val card = overview(keeper())
        card.check()
        assertTrue(card.finding.value is Finding.Missing)
        assertEquals(listOf(490), asked)
        repeat(3) { card.check() }
        assertEquals(1, asked.size)
        for (day in 1..6) {
            today = TODAY.plusDays(day.toLong())
            card.check()
            card.check()
        }
        // One small question a day while the rent is overdue (12 days after its date the series has ended).
        assertTrue(asked.drop(1).all { it < 40 }, "$asked")
        assertTrue(asked.size <= 7, "$asked")
        today = TODAY.plusDays(7)
        store.drop()
        card.check()
        assertEquals(1, asked.drop(1).count { it == 490 }, "$asked")
    }

    @Test
    fun `an unrelated write does not lose the missing payment, the payment itself does`() {
        val card = overview(keeper())
        card.check()
        val missing = card.finding.value
        save(entry("2026-12-22", "65", "Coffee"))
        assertEquals(missing, card.finding.value)
        save(entry("2026-12-22", "8000", "Landlord"))
        assertTrue(card.finding.value is Finding.Dearer)
        assertEquals(1, asked.count { it == 490 }, "a write asks for a few days only")
    }

    @Test
    fun `a payment saved while the history is loading is not called missing`() {
        val card = overview(keeper())
        var first = true
        server.beforeAnswer = {
            if (first) {
                first = false
                save(entry("2026-12-22", "8000", "Landlord"))
            }
        }
        card.check()
        assertTrue(card.finding.value is Finding.Dearer, "${card.finding.value}")
    }

    @Test
    fun `a write without the Overview is noticed too`() {
        val keeper = keeper()
        keeper.check()
        assertEquals(TODAY, preferences.choices.value.findings?.missingDay)
        // The editor above an Overview the system has not restored yet: only the keeper hears of the payment.
        save(entry("2026-12-22", "8000", "Landlord"))
        val card = overview(keeper)
        assertTrue(card.finding.value is Finding.Dearer)
        card.check()
        assertTrue(card.finding.value is Finding.Dearer)
        assertEquals(1, preferences.choices.value.paymentFindings(today))
    }

    @Test
    fun `after a failure the whole history is not asked for again on the same day`() {
        val broken = object : ManagementRepository by unsupported<ManagementRepository>() {}
        val card = overview(keeper(broken))
        repeat(5) {
            card.check()
            store.drop()
        }
        assertEquals(1, asked.size)
        assertNull(preferences.choices.value.findings?.day)
        today = TODAY.plusDays(1)
        card.check()
        assertEquals(2, asked.size)
    }

    @Test
    fun `a metered network does not load the history, but the monitor teaches the card`() {
        metered = true
        val keeper = keeper()
        val card = overview(keeper)
        card.check()
        assertEquals(0, asked.size)
        assertNull(card.finding.value)
        val monitor = PaymentMonitorViewModel(server, server.management, store, preferences, keeper, dispatcher)
        assertTrue(monitor.state.value.content is LoadState.Success)
        assertTrue(card.finding.value is Finding.Missing)
        assertEquals(1, asked.size)
    }

    @Test
    fun `hiding in the monitor takes the payment from the card and the number at once`() {
        val keeper = keeper()
        val card = overview(keeper)
        card.check()
        assertEquals(2, preferences.choices.value.paymentFindings(today))
        val monitor = PaymentMonitorViewModel(server, server.management, store, preferences, keeper, dispatcher)
        val data = (monitor.state.value.content as LoadState.Success).data
        for (series in data.found) monitor.setHidden(series.key, hidden = true)
        assertEquals(0, preferences.choices.value.paymentFindings(today))
        assertEquals(Finding.Review(2026, finished = false), card.finding.value)
        monitor.setHidden(data.found.first { it.party == "Landlord" }.key, hidden = false)
        assertTrue(card.finding.value is Finding.Missing)
    }

    @Test
    fun `what was found in one data source never lands in another`() {
        val keeper = keeper()
        server.beforeAnswer = { settings.value = settings.value.copy(connectionMode = ConnectionMode.DEMO) }
        keeper.check()
        assertNull(preferences.choices.value.findings?.day)
    }

    @Test
    fun `without a server everything is calculated again after a write`() {
        settings.value = AppSettings(connectionMode = ConnectionMode.LOCAL)
        metered = true
        val card = overview(keeper())
        card.check()
        assertTrue(card.finding.value is Finding.Missing)
        save(entry("2026-12-22", "8000", "Landlord"))
        assertTrue(card.finding.value is Finding.Dearer)
        assertEquals(listOf(490, 490), asked)
    }

    @Test
    fun `an opened price rise is seen, a missing payment stays until it comes`() {
        val card = overview(keeper())
        card.check()
        val missing = checkNotNull(card.finding.value)
        card.opened(missing)
        assertEquals(missing, card.finding.value)
        card.close(missing)
        val dearer = card.finding.value as Finding.Dearer
        card.opened(dearer)
        assertEquals(Finding.Review(2026, finished = false), card.finding.value)
        // Still in the number of the subscriptions, which counts what the monitor shows.
        assertEquals(2, preferences.choices.value.paymentFindings(today))
    }

    @Test
    fun `pull to refresh finds a payment an importer has brought`() {
        val card = overview(keeper())
        card.check()
        server.entries = (server.entries + entry("2026-12-21", "8000", "Landlord")).sorted()
        card.refresh()
        assertTrue(card.finding.value is Finding.Dearer)
        assertNotNull(preferences.choices.value.findings?.missingDay)
    }

    @Test
    fun `after pull to refresh the monitor does not bring the paid one back`() {
        val keeper = keeper()
        val card = overview(keeper)
        card.check()
        server.entries = (server.entries + entry("2026-12-21", "8000", "Landlord")).sorted()
        card.refresh()
        val monitor = PaymentMonitorViewModel(server, server.management, store, preferences, keeper, dispatcher)
        assertEquals(emptyList<MissingItem>(), (monitor.state.value.content as LoadState.Success).data.missing)
        assertTrue(card.finding.value is Finding.Dearer)
    }

    @Test
    fun `a subscription switched off since is not missing`() {
        server.subscriptions = listOf(subscription("g", "Gym", "2026-01-16", min = "890"))
        server.entries = (monthly("2026-08", 16, "890", "890", "890", "890", party = "Fitness", subscriptionId = "g") + coffee).sorted()
        val card = overview(keeper())
        card.check()
        assertEquals(listOf("Gym"), (card.finding.value as Finding.Missing).names)
        server.subscriptions = listOf(subscription("g", "Gym", "2026-01-16", min = "890", active = false))
        server.changes.tryEmit(Unit)
        assertTrue(card.finding.value !is Finding.Missing, "${card.finding.value}")
        assertEquals(0, preferences.choices.value.paymentFindings(today))
        assertEquals(1, asked.count { it == 490 })
    }

    @Test
    fun `a closed finding is not asked about after every write`() {
        val card = overview(keeper())
        card.check()
        card.close(checkNotNull(card.finding.value))
        val before = asked.size
        repeat(3) { save(entry("2026-12-22", "65", "Coffee")) }
        assertEquals(before, asked.size, "$asked")
        // Still in the number, and asked about once on the next day.
        assertEquals(2, preferences.choices.value.paymentFindings(today))
        today = TODAY.plusDays(1)
        repeat(2) { card.check() }
        assertEquals(before + 1, asked.size, "$asked")
    }
}
