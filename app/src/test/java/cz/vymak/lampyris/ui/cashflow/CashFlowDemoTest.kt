package cz.vymak.lampyris.ui.cashflow

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The river of the demo household: the numbers add up and every stream of the design shows. */
class CashFlowDemoTest {

    private val zone: ZoneId = ZoneId.of("Europe/Prague")
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-10T09:00:00Z"), zone)
    private val today: LocalDate = LocalDate.of(2026, 12, 10)

    private suspend fun river(period: Period): CashFlowData {
        val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val extras = DemoExtrasRepository(demo)
        val phase = cashFlowPhase(period, today)
        return buildCashFlowRiver(
            CashFlowSources(
                period = period,
                primary = demo.primaryCurrency(),
                history = demo.incomeExpenseHistory(period.start, period.end, ChartPeriod.YEAR),
                incomeBySource = extras.incomeByRevenue(period.start, period.end),
                expensesByBudget = demo.expensesByBudget(period.start, period.end),
                expensesByCategory = demo.expensesByCategory(period.start, period.end),
                budgets = demo.budgets(period.start, period.end),
                subscriptions = if (phase == CashFlowPhase.CURRENT) demo.subscriptions(period.start, period.end) else null,
            ),
            today,
        )
    }

    private fun List<CashFlowStream>.total(): BigDecimal = fold(BigDecimal.ZERO) { acc, s -> acc + s.amount }

    private fun CashFlowData.assertBalanced() {
        assertEquals(0, total.compareTo(sources.total()), "sources")
        assertEquals(0, total.compareTo(outflows.total()), "outflows")
        assertEquals(0, spent.compareTo(byBudget!!.total()), "byBudget")
        assertEquals(0, spent.compareTo(byCategory!!.total()), "byCategory")
    }

    @Test
    fun currentMonthShowsEveryStream() = runTest {
        val data = river(Period.month(YearMonth.of(2026, 12)))

        assertEquals(CashFlowPhase.CURRENT, data.phase)
        assertFalse(data.incomplete)
        assertTrue(data.income.signum() > 0, "income")
        assertTrue(data.spent.signum() > 0, "spent")
        assertTrue(data.planned.signum() > 0, "planned")
        assertTrue(data.left.signum() > 0, "left")
        assertTrue(data.hasLimits)
        assertTrue(data.sources.any { it.kind == StreamKind.SOURCE }, "a named income source")
        // The demo forces one budget over its limit.
        assertTrue(data.byBudget!!.any { it.overspent != null }, "an overspent budget")
        assertTrue(data.overspentTotal.signum() > 0)
        assertEquals(1, data.byBudget!!.count { it.kind == StreamKind.UNBUDGETED }, "spending without a budget, once")
        data.assertBalanced()
    }

    @Test
    fun lastMonthIsPast() = runTest {
        val data = river(Period.month(YearMonth.of(2026, 11)))

        assertEquals(CashFlowPhase.PAST, data.phase)
        assertEquals(0, data.planned.signum())
        assertEquals(0, data.left.signum())
        assertTrue(data.outflows.none { it.kind == StreamKind.PLANNED || it.kind == StreamKind.LEFT })
        data.assertBalanced()
    }
}
