package cz.vymak.lampyris.widget

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.dashboard.SummaryData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

class WidgetModelTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val server = AppSettings(connectionMode = ConnectionMode.SERVER, serverUrl = "https://firefly.example.com")
    private val now = LocalDateTime.of(2026, 12, 12, 9, 30)
    private val month = YearMonth.of(2026, 12)

    private fun money(value: String) = Money(BigDecimal(value), czk)

    private fun summary(left: String? = "8344.10", spent: String = "11754.40", earned: String = "51864") = SummaryData(
        netWorth = listOf(money("115097.50")),
        earned = money(earned),
        spent = money(spent),
        leftToSpend = left?.let(::money),
        unpaidBills = null,
    )

    private fun snapshot(left: String? = "8344.10", key: String = server.serverUrl!!, of: YearMonth = month) =
        widgetSnapshotOf(summary(left = left), key, of, updatedAt = now.toInstant(ZoneOffset.UTC).toEpochMilli())

    @Test
    fun amountsSurviveTheSnapshotExactly() {
        val stored = snapshot()
        assertEquals("8344.10", stored.leftToSpend?.amount)
        assertEquals(0, BigDecimal("8344.10").compareTo(stored.leftToSpend!!.toMoney().amount))
        assertEquals("Kč", stored.spent!!.toMoney().currency.symbol)
        assertEquals("2026-12", stored.month)
    }

    @Test
    fun leftToSpendLeadsWhenThereAreBudgetLimits() {
        val view = widgetView(server, snapshot(), now, ZoneOffset.UTC) as WidgetView.Figures
        assertEquals(WidgetView.Headline.LEFT_TO_SPEND, view.headline)
        assertEquals(0, BigDecimal("8344.10").compareTo(view.main!!.amount))
        assertEquals(now, view.updatedAt)
        assertFalse(view.hidden)
        assertFalse(view.demo)
    }

    @Test
    fun withoutBudgetLimitsTheMonthsSpendingLeads() {
        val view = widgetView(server, snapshot(left = null), now, ZoneOffset.UTC) as WidgetView.Figures
        assertEquals(WidgetView.Headline.SPENT_THIS_MONTH, view.headline)
        assertEquals(0, BigDecimal("11754.40").compareTo(view.main!!.amount))
    }

    @Test
    fun notConnectedOrForeignOrOldFiguresAreNotShown() {
        assertEquals(WidgetView.NotConnected, widgetView(AppSettings(), snapshot(), now))
        assertEquals(WidgetView.NoData, widgetView(server, null, now))
        // Another data source (switched to the demo or another server).
        val demo = AppSettings(connectionMode = ConnectionMode.DEMO)
        assertEquals(WidgetView.NoData, widgetView(demo, snapshot(), now))
        // Last month's figures on the 1st, before the next refresh.
        assertEquals(WidgetView.NoData, widgetView(server, snapshot(of = month.minusMonths(1)), now))
    }

    @Test
    fun hideAmountsOrTheAppLockMaskTheFigures() {
        val hidden = widgetView(server.copy(hideAmounts = true), snapshot(), now) as WidgetView.Figures
        assertTrue(hidden.hidden)
        val locked = widgetView(server.copy(appLock = true), snapshot(), now) as WidgetView.Figures
        assertTrue(locked.hidden)
    }

    @Test
    fun theDemoIsLabelled() {
        val demo = AppSettings(connectionMode = ConnectionMode.DEMO)
        val view = widgetView(demo, snapshot(key = AppSettings.DEMO_SOURCE_KEY), now) as WidgetView.Figures
        assertTrue(view.demo)
    }

    @Test
    fun figuresLoadedMinutesAgoAreFresh() {
        val now = 1_000_000_000L
        assertTrue(isFresh(now - 60_000, now))
        assertFalse(isFresh(now - WIDGET_FRESH_MILLIS, now))
        assertFalse(isFresh(null, now))
        // A clock set back: not fresh forever.
        assertFalse(isFresh(now + 60_000, now))
    }
}
