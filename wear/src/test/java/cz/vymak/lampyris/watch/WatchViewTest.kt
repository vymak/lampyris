package cz.vymak.lampyris.watch

import cz.vymak.lampyris.watch.complication.complicationText
import cz.vymak.lampyris.wear.WatchAccount
import cz.vymak.lampyris.wear.WatchBudget
import cz.vymak.lampyris.wear.WatchMoney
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
}
