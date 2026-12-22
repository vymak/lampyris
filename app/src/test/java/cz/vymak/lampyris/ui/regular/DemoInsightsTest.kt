package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.loadHistory
import cz.vymak.lampyris.ui.outlook.OutlookSource
import cz.vymak.lampyris.ui.outlook.lookBack
import cz.vymak.lampyris.ui.outlook.outlook
import cz.vymak.lampyris.ui.outlook.outlookScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** The demo has something to show in the payment monitor and the outlook, on any day. */
class DemoInsightsTest {

    private val zone = ZoneId.of("Europe/Prague")

    private fun demoOn(today: LocalDate) =
        DemoFireflyRepository(clock = Clock.fixed(today.atTime(9, 0).atZone(zone).toInstant(), zone), latencyMs = 0)

    private suspend fun sourceOn(today: LocalDate): OutlookSource {
        val demo = demoOn(today)
        val month = Period.thisMonth(today)
        return OutlookSource(
            history = loadHistory(demo, today.minusDays(400), today.plusDays(90), today),
            accounts = demo.accounts(AccountListType.ASSET),
            subscriptions = demo.subscriptions(month.start, month.end),
            recurrences = DemoManagementRepository(demo).recurrences(),
            primary = demo.primaryCurrency(),
        )
    }

    @Test
    fun `the monitor finds a new price and payments that are no subscription`() = runTest {
        for (today in listOf("2026-12-22", "2026-12-03", "2027-03-01", "2026-07-31").map(::day)) {
            val source = sourceOn(today)
            val regular = regularPayments(source.history.entries, source.subscriptions, source.recurrences, today, today.plusDays(90))
            val data = paymentMonitor(regular, source.subscriptions, emptySet(), source.primary)
            val change = data.changes.single()
            assertAmount("229", change.change.old)
            assertAmount("259", change.change.new)
            assertAmount("360", change.change.perYear)
            assertTrue(data.found.size >= 2, "$today: ${data.found.map { it.party }}")
            assertEquals(emptyList<MissingItem>(), data.missing, "$today")
            assertTrue(regular.found.any { it.type == TransactionType.DEPOSIT }, "$today: a salary")
        }
    }

    @Test
    fun `the outlook has an answer and can be checked`() = runTest {
        val source = sourceOn(day("2026-12-22"))
        val scope = checkNotNull(outlookScope(source.accounts, null, source.primary))
        val outlook = checkNotNull(outlook(source, scope, 90))
        assertEquals(90, outlook.days.size)
        assertTrue(outlook.usual.perWeek.signum() > 0)
        assertTrue(outlook.events.any { it.effect.signum() > 0 })
        assertNotNull(lookBack(source, scope).firstOrNull())
    }
}
