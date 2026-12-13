package cz.vymak.lampyris.wear

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.dashboard.BudgetProgress
import cz.vymak.lampyris.ui.dashboard.SummaryData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneOffset

class WatchSnapshotTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val month = YearMonth.of(2026, 12)
    private val server = AppSettings(connectionMode = ConnectionMode.SERVER, serverUrl = "https://firefly.example.com")

    private fun money(value: String) = Money(BigDecimal(value), czk)

    private val summary = SummaryData(
        netWorth = listOf(money("100000")),
        earned = money("51864"),
        spent = money("11754.40"),
        leftToSpend = money("8343.60"),
        unpaidBills = null,
    )

    private fun group(id: String, type: TransactionType = TransactionType.WITHDRAWAL) = TransactionGroup(
        id = id,
        title = null,
        splits = listOf(
            TransactionSplit(
                journalId = id, type = type, date = OffsetDateTime.of(2026, 12, 11, 23, 30, 0, 0, ZoneOffset.ofHours(1)),
                amount = BigDecimal("349.90"), currency = czk, foreignAmount = null, foreignCurrency = null,
                description = "Nákup $id", sourceId = "1", sourceName = "Účet", sourceType = null, destinationId = "2",
                destinationName = "Obchod", destinationType = null, categoryId = null, categoryName = null, budgetId = null,
                budgetName = null, subscriptionId = null, subscriptionName = null, tags = emptyList(), notes = null,
                reconciled = false, hasAttachments = false, order = 0,
            ),
        ),
    )

    private val budgets = (1..8).map { i ->
        BudgetProgress(budgetId = "$i", name = "Rozpočet $i", spent = BigDecimal(i * 100), limit = BigDecimal(400), currency = czk)
    }

    private fun snapshot(settings: AppSettings = server, recent: List<TransactionGroup> = (1..10).map { group("$it") }) =
        watchSnapshotOf(settings, "cs", summary, recent, budgets, month, updatedAt = 1_000L, accounts = accounts)

    private fun account(id: String, balance: String) = Account(
        id = id, name = "Účet $id", type = AccountType.ASSET, role = "defaultAsset", currency = czk,
        balance = BigDecimal(balance), balanceInPrimary = null, active = true, includeInNetWorth = true,
        accountNumber = "123456789/0100", iban = "CZ6508000000192000145399", liabilityType = null,
        liabilityDirection = null, notes = null, lastActivity = null, order = id.toInt(), groupTitle = null,
    )

    private val accounts = (1..10).map { account("$it", "1${it}00.50") }

    @Test
    fun `figures of the month with limits on the lists`() {
        val s = snapshot()
        assertEquals(WatchSnapshot.State.READY, s.state)
        assertEquals("2026-12", s.month)
        assertEquals("8343.60", s.leftToSpend?.amount)
        assertEquals(WearProtocol.MAX_TRANSACTIONS, s.recent.size)
        assertEquals("2026-12-11", s.recent.first().date) // the transaction's own date, not converted to UTC
        assertEquals("withdrawal", s.recent.first().type)
        assertEquals(WearProtocol.MAX_BUDGETS, s.budgets.size)
        assertEquals(0.25, s.budgets.first().ratio)
        assertFalse(s.demo)
        // All 8 budgets count: spent 3600 of limits 3200.
        assertEquals(3600.0 / 3200.0, s.budgetRatio)
    }

    @Test
    fun `hidden amounts send no amount at all`() {
        val hiding = listOf(
            server.copy(hideAmounts = true),
            server.copy(appLock = true),
            // Amounts despite the app lock do not override Hide amounts.
            server.copy(appLock = true, hideAmounts = true, wearAmountsWithLock = true),
        )
        for (settings in hiding) {
            val s = snapshot(settings)
            assertTrue(s.hidden)
            assertTrue(s.hasBudgetLimits) // the watch still says "Zbývá utratit"
            assertNull(s.leftToSpend)
            assertNull(s.spent)
            assertNull(s.earned)
            assertTrue(s.recent.all { it.amount == null })
            assertTrue(s.budgets.all { it.spent == null && it.limit == null })
            assertEquals(0.25, s.budgets.first().ratio) // the bar still shows how far the budget is
            assertFalse(WearProtocol.encode(s).contains("8343"))
        }
    }

    @Test
    fun `amounts despite the app lock when allowed in Settings`() {
        val s = snapshot(server.copy(appLock = true, wearAmountsWithLock = true))
        assertFalse(s.hidden)
        assertEquals("8343.60", s.leftToSpend?.amount)
        assertTrue(s.recent.all { it.amount != null })
    }

    @Test
    fun `the server address never goes to the watch`() {
        assertFalse(WearProtocol.encode(snapshot()).contains("firefly.example.com"))
    }

    @Test
    fun `not connected sends only the state`() {
        val s = watchSnapshotOf(AppSettings(), "en", summary, listOf(group("1")), budgets, month, 1L)
        assertEquals(WatchSnapshot.State.NOT_CONNECTED, s.state)
        assertNull(s.month)
        assertTrue(s.recent.isEmpty() && s.budgets.isEmpty())
        assertNull(s.spent)
    }

    @Test
    fun `demo and an overspent or zero limit budget`() {
        val demo = AppSettings(connectionMode = ConnectionMode.DEMO)
        val zero = BudgetProgress("z", "Nula", spent = BigDecimal(50), limit = BigDecimal.ZERO, currency = czk)
        val s = watchSnapshotOf(demo, "cs", summary, emptyList(), listOf(zero), month, 1L)
        assertTrue(s.demo)
        assertEquals(WearProtocol.MAX_RATIO, s.budgets.single().ratio) // infinite ratio capped, JSON has no Infinity
        assertEquals(s, WearProtocol.decode(WearProtocol.encode(s)))
    }

    @Test
    fun `masked keeps names and ratios but no amount`() {
        val m = snapshot().masked()
        assertTrue(m.hidden)
        assertNull(m.leftToSpend)
        assertTrue(m.recent.all { it.amount == null } && m.recent.isNotEmpty())
        assertTrue(m.budgets.all { it.spent == null && it.limit == null })
        assertEquals(snapshot().budgets.map { it.name to it.ratio }, m.budgets.map { it.name to it.ratio })
        assertFalse(WearProtocol.encode(m).contains("8343"))
    }

    @Test
    fun `budget ratio is in the primary currency`() {
        val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)
        val list = listOf(
            BudgetProgress("e", "Dovolená", spent = BigDecimal(900), limit = BigDecimal(100), currency = eur),
            BudgetProgress("c", "Jídlo", spent = BigDecimal(100), limit = BigDecimal(400), currency = czk),
        )
        assertEquals(0.25, budgetRatioOf(list, primary = czk))
        assertEquals(9.0, budgetRatioOf(list, primary = null)) // no primary: the first budget's currency
    }

    @Test
    fun `a snapshot of another protocol version is ignored`() {
        val other = WearProtocol.encode(snapshot()).replace("\"version\":1", "\"version\":2")
        assertNull(WearProtocol.decode(other))
        assertNull(WearProtocol.decode("{broken"))
        assertNull(WearProtocol.decode(null))
    }

    @Test
    fun `accounts with balances, no numbers, hidden without balances`() {
        val s = snapshot()
        assertEquals(WearProtocol.MAX_ACCOUNTS, s.accounts.size)
        assertEquals("Účet 1", s.accounts.first().name)
        assertEquals("1100.50", s.accounts.first().balance?.amount)
        val json = WearProtocol.encode(s)
        assertFalse(json.contains("CZ6508")) // account numbers and IBANs never go to the watch
        assertFalse(json.contains("123456789"))
        val hidden = snapshot(server.copy(hideAmounts = true))
        assertTrue(hidden.accounts.all { it.balance == null })
        assertTrue(s.masked().accounts.all { it.balance == null })
    }
}
