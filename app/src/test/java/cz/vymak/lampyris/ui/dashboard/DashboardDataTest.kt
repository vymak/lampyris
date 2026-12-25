package cz.vymak.lampyris.ui.dashboard

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** The same cases as in Lampyris web (src/screens/dashboard/dashboardData.test.ts). */
class DashboardDataTest {

    private val zone = ZoneId.of("Europe/Prague")

    private fun demoOn(today: LocalDate) =
        DemoFireflyRepository(clock = Clock.fixed(today.atTime(10, 0).atZone(zone).toInstant(), zone), latencyMs = 0)

    private fun split(day: LocalDate, amount: String, description: String) =
        SplitDraft(date = day.atTime(10, 0).atZone(zone).toOffsetDateTime(), amount = BigDecimal(amount), description = description)

    private fun BigDecimal.plain() = stripTrailingZeros().toPlainString()

    private suspend fun FireflyRepository.worth(day: LocalDate) = summary(day, day).netWorth.first().amount

    @Test
    fun `the net worth is of today and the rest of the whole month`() = runTest {
        val today = LocalDate.of(2026, 12, 10)
        val demo = demoOn(today)
        suspend fun load() = loadSummary(demo, today) { demo.primaryCurrency() }
        val before = load()
        demo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    split(LocalDate.of(2026, 12, 28), "15000", "Dovolená")
                        .copy(sourceId = demo.accounts(AccountListType.ASSET).first().id, destinationName = "Cestovka"),
                ),
            ),
        )
        val after = load()
        assertEquals(before.netWorth, after.netWorth)
        assertEquals(demo.worth(today).plain(), after.netWorth.first().amount.plain())
        assertEquals("15000", (after.spent!!.amount - before.spent!!.amount).plain())
    }

    @Test
    fun `one request is enough on the last day of the month`() = runTest {
        val today = LocalDate.of(2026, 11, 30)
        val demo = demoOn(today)
        val asked = mutableListOf<String>()
        val counting = object : FireflyRepository by demo {
            override suspend fun summary(start: LocalDate, end: LocalDate): Summary {
                asked += "$start..$end"
                return demo.summary(start, end)
            }
        }
        loadSummary(counting, today) { demo.primaryCurrency() }
        assertEquals(listOf("2026-11-01..2026-11-30"), asked)
    }

    @Test
    fun `the trend is the change of the net worth, with debts and without accounts it does not count`() = runTest {
        val today = LocalDate.of(2026, 12, 24)
        val demo = demoOn(today)
        suspend fun change() = loadTrend(demo, today) { demo.primaryCurrency() }!!.change
        val expected = demo.worth(today) - demo.worth(LocalDate.of(2026, 11, 24))
        assertEquals(expected.plain(), change().plain())
        // Not that of the asset accounts: a loan is paid off meanwhile.
        val assets = balanceTrend(demo.accountBalanceHistory(today.minusDays(30), today, ChartPeriod.DAY), demo.primaryCurrency())
        assertNotEquals(expected.plain(), assets!!.change.plain())

        val club = DemoManagementRepository(demo).createAccount(
            AccountDraft("Spolek", AccountType.ASSET, AccountRole.DEFAULT, currencyCode = "CZK", includeInNetWorth = false),
        )
        demo.createTransaction(
            TransactionDraft(
                type = TransactionType.DEPOSIT,
                splits = listOf(split(LocalDate.of(2026, 12, 20), "100000", "Příspěvky").copy(sourceName = "Členové", destinationId = club.id)),
            ),
        )
        assertEquals(expected.plain(), change().plain())
    }
}
