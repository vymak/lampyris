package cz.vymak.lampyris.watch

import cz.vymak.lampyris.watch.complication.complicationText
import cz.vymak.lampyris.watch.tile.TILE_ACCOUNTS
import cz.vymak.lampyris.watch.tile.fitsTile
import cz.vymak.lampyris.watch.tile.tileAccountCount
import cz.vymak.lampyris.watch.tile.tileAccounts
import cz.vymak.lampyris.wear.WatchAccount
import cz.vymak.lampyris.wear.WatchBudget
import cz.vymak.lampyris.wear.WatchMoney
import cz.vymak.lampyris.wear.WatchPayment
import cz.vymak.lampyris.wear.WatchPiggyBank
import cz.vymak.lampyris.wear.WatchSnapshot
import cz.vymak.lampyris.wear.WatchTransaction
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class WatchViewTest {

    private val zone: ZoneId = ZoneOffset.UTC
    private val now: Long = LocalDate.of(2026, 12, 12).atTime(10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun czk(amount: String) = WatchMoney(amount, "CZK", "Kč", 2)
    private val czkCurrency = Currency(id = "", code = "CZK", symbol = "Kč", decimals = 2)

    private fun snapshot(
        hidden: Boolean = false,
        month: String = "2026-12",
        updatedAt: Long = now - 60_000,
        left: WatchMoney? = czk("8343.60"),
        hasLimits: Boolean = true,
    ) = WatchSnapshot(
        state = WatchSnapshot.State.READY,
        language = "cs",
        hidden = hidden,
        month = month,
        leftToSpend = if (hidden) null else left,
        spent = if (hidden) null else czk("11754.40"),
        earned = if (hidden) null else czk("51864"),
        hasBudgetLimits = hasLimits,
        recent = listOf(
            WatchTransaction("1", "2026-12-11", "Nákup potravin", "withdrawal", if (hidden) null else czk("349.90")),
            WatchTransaction("2", "2026-12-05", "Výplata", "deposit", if (hidden) null else czk("51864")),
            WatchTransaction("3", "bad date", "Převod", "transfer"),
        ),
        accounts = listOf(
            WatchAccount("Běžný účet", if (hidden) null else czk("24310.55")),
            WatchAccount("Kreditka", if (hidden) null else czk("-1200")),
        ),
        budgets = listOf(
            WatchBudget("Potraviny", 0.5),
            WatchBudget("Zábava", 0.85),
            WatchBudget("Restaurace", 1.32),
        ),
        budgetRatio = 0.7,
        updatedAt = updatedAt,
    )

    @Test
    fun `no snapshot, not connected and another month`() {
        assertEquals(WatchView.Waiting, watchView(null, now, zone))
        assertEquals(
            WatchView.NotConnected,
            watchView(WatchSnapshot(state = WatchSnapshot.State.NOT_CONNECTED, language = "en", updatedAt = 0), now, zone),
        )
        // November's figures on 12 December are not shown as this month's.
        assertEquals(WatchView.Waiting, watchView(snapshot(month = "2026-11"), now, zone))
        assertTrue(WatchView.Waiting.needsRefresh())
        assertFalse(WatchView.NotConnected.needsRefresh())
    }

    @Test
    fun `figures of this month`() {
        val view = watchView(snapshot(), now, zone) as WatchView.Ready
        assertEquals(WatchView.Headline.LEFT_TO_SPEND, view.headline)
        assertEquals(0, BigDecimal("8343.60").compareTo(view.main?.amount))
        assertFalse(view.stale)
        assertEquals(TransactionRow.Kind.EXPENSE, view.transactions[0].kind)
        assertEquals(TransactionRow.Kind.INCOME, view.transactions[1].kind)
        assertNull(view.transactions[2].date) // an unreadable date is left out, not a crash
        assertEquals(listOf(BudgetLevel.OK, BudgetLevel.WARNING, BudgetLevel.OVER), view.budgets.map { it.level })
    }

    @Test
    fun `what is left of a budget is what the phone says, an older one leaves it to the watch`() {
        val weeks = WatchBudget("Kapesné", 0.5, spent = czk("1400"), limit = czk("2800"), left = czk("1200"))
        val view = watchView(snapshot().copy(budgets = listOf(weeks, weeks.copy(left = null), WatchBudget("Skryté", 0.5))), now, zone)
        val left = (view as WatchView.Ready).budgets.map { it.left?.amount?.toPlainString() }
        assertEquals(listOf("1200", "1400", null), left)
    }

    @Test
    fun `without budget limits the headline is the spending`() {
        val view = watchView(snapshot(left = null, hasLimits = false), now, zone) as WatchView.Ready
        assertEquals(WatchView.Headline.SPENT_THIS_MONTH, view.headline)
        assertEquals(0, BigDecimal("11754.40").compareTo(view.main?.amount))
    }

    @Test
    fun `hidden amounts keep the headline and show no amount`() {
        val view = watchView(snapshot(hidden = true), now, zone) as WatchView.Ready
        assertTrue(view.hidden)
        assertEquals(WatchView.Headline.LEFT_TO_SPEND, view.headline)
        assertNull(view.main)
        assertTrue(view.transactions.all { it.amount == null })
        assertEquals("•••", complicationText(view.main, hidden = true))
    }

    @Test
    fun `figures older than an hour are stale`() {
        val view = watchView(snapshot(updatedAt = now - STALE_MILLIS - 1), now, zone) as WatchView.Ready
        assertTrue(view.stale)
        assertTrue(view.needsRefresh())
    }

    @Test
    fun `complication text is the compact amount`() {
        val czk = Currency(id = "", code = "CZK", symbol = "Kč", decimals = 2)
        assertEquals("–", complicationText(null, hidden = false))
        assertTrue(complicationText(Money(BigDecimal("8343.60"), czk), hidden = false).length <= 8)
    }

    @Test
    fun `accounts keep the phone order and hide balances`() {
        val ready = watchView(snapshot(), now, zone) as WatchView.Ready
        assertEquals(listOf("Běžný účet", "Kreditka"), ready.accounts.map { it.name })
        assertEquals(BigDecimal("-1200"), ready.accounts[1].balance?.amount)
        val hidden = watchView(snapshot(hidden = true), now, zone) as WatchView.Ready
        assertEquals(2, hidden.accounts.size)
        assertTrue(hidden.accounts.all { it.balance == null })
    }
    @Test
    fun `even pace is the share of the month gone by the end of today`() {
        assertEquals(1.0 / 31, monthProgress(LocalDate.of(2026, 12, 1)), 1e-9)
        assertEquals(12.0 / 31, monthProgress(LocalDate.of(2026, 12, 12)), 1e-9)
        assertEquals(1.0, monthProgress(LocalDate.of(2026, 2, 28)), 1e-9)
        val ready = watchView(snapshot(), now, zone) as WatchView.Ready
        assertEquals(12.0 / 31, ready.monthProgress, 1e-9)
    }

    @Test
    fun `piggy banks, payments and today's spending`() {
        val s = snapshot().copy(
            piggyBanks = listOf(
                WatchPiggyBank("Dovolená", 0.64, czk("32000"), czk("50000"), "2027-06-30"),
                WatchPiggyBank("Telefon", 1.0, czk("18000"), czk("18000")),
                WatchPiggyBank("Rezerva", null, czk("12500"), targetDate = "bad date"),
            ),
            payments = listOf(
                WatchPayment("Nájem", "2026-12-13", czk("15500")),
                WatchPayment("Rozbitá", "bad date", czk("1")),
            ),
            spentToday = czk("842.50"),
        )
        val ready = watchView(s, now, zone) as WatchView.Ready
        val (holiday, phone, reserve) = ready.piggyBanks
        assertEquals(LocalDate.of(2027, 6, 30), holiday.targetDate)
        assertFalse(holiday.reached)
        assertTrue(phone.reached)
        assertNull(reserve.ratio)
        assertNull(reserve.targetDate)
        assertFalse(reserve.reached)
        assertEquals(listOf(PaymentRow("Nájem", LocalDate.of(2026, 12, 13), Money(BigDecimal("15500"), czkCurrency))), ready.payments)
        assertEquals(BigDecimal("842.50"), ready.spentToday?.amount)
    }

    @Test
    fun `today's spending from yesterday's snapshot is not shown`() {
        val yesterday = now - 12 * 60 * 60 * 1000L // 2026-12-11 22:00 UTC
        val s = snapshot(updatedAt = yesterday).copy(spentToday = czk("842.50"))
        assertNull((watchView(s, now, zone) as WatchView.Ready).spentToday)
    }

    @Test
    fun `a complication shows the chosen item, the first without a choice, nothing when it is gone`() {
        val names = listOf("Jídlo", "Doprava")
        assertEquals("Jídlo", chosenByName(names, null) { it })
        assertEquals("Doprava", chosenByName(names, "Doprava") { it })
        assertNull(chosenByName(names, "Zrušený") { it })
        assertNull(chosenByName(emptyList<String>(), null) { it })
    }

    @Test
    fun `the accounts tile shows the first accounts in the phone's order`() {
        val accounts = (1..5).map { WatchAccount("Účet $it", czk("$it")) }
        val ready = watchView(snapshot().copy(accounts = accounts), now, zone) as WatchView.Ready
        assertEquals(listOf("Účet 1", "Účet 2", "Účet 3"), tileAccounts(ready, TILE_ACCOUNTS).map { it.name })
        assertEquals(listOf("Účet 1", "Účet 2"), tileAccounts(ready, 2).map { it.name })
    }

    @Test
    fun `the accounts tile shows only what fits over its button`() {
        assertEquals(3, tileAccountCount(heightDp = 227, fontScale = 1f))
        assertEquals(2, tileAccountCount(heightDp = 227, fontScale = 1.24f))
        assertEquals(2, tileAccountCount(heightDp = 192, fontScale = 1f))
        assertEquals(2, tileAccountCount(heightDp = 192, fontScale = 1.24f))
        assertEquals(1, tileAccountCount(heightDp = 192, fontScale = 1.3f))
    }

    @Test
    fun `a long amount on the tile gets smaller`() {
        assertTrue(fitsTile("5 020,00 Kč", widthDp = 192))
        assertFalse(fitsTile("1 118 352,60 Kč", widthDp = 192))
    }
}
