package cz.vymak.lampyris.ui.export

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.pdf.printable
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** The figures of the financial overview; the same cases as in Lampyris web (screens/export/report.test.ts). */
class FinancialReportTest {

    private val czk = Currency("1", "CZK", "Kč")
    private val eur = Currency("2", "EUR", "€")
    private val today = LocalDate.of(2026, 12, 16)
    private val demo = DemoFireflyRepository(
        clock = Clock.fixed(Instant.parse("2026-12-16T09:00:00Z"), ZoneId.of("Europe/Prague")),
        latencyMs = 0,
    )
    private val extras = DemoExtrasRepository(demo)

    private fun big(value: Int) = BigDecimal(value)
    private fun named(name: String, amount: Int, currency: Currency = czk) = NamedAmount(name, name, big(amount), currency)
    private fun period(start: String, end: String) = Period(LocalDate.parse(start), LocalDate.parse(end))
    private suspend fun report(period: Period, withTransactions: Boolean = false) =
        loadReport(demo, extras, period, today, withTransactions, "Ostatní")

    @Test
    fun `ranks the main currency and sums up the rest`() {
        val many = (0 until 12).map { named("n$it", 100 - it) }
        val lines = ranked(many + named("euro", 999, eur), czk, "Ostatní")
        assertEquals(9, lines.size)
        assertTrue(lines.last().isOther)
        assertEquals("Ostatní", lines.last().name)
        assertEquals(1.0, lines.sumOf { it.share }, 0.0001)
        assertFalse(ranked(many.take(9), czk, "Ostatní").any { it.isOther })
        assertTrue(ranked(emptyList(), czk, "x").isEmpty())
    }

    @Test
    fun `compares with the period before`() {
        fun text(amount: Int, before: Int?) = comparisonText(ReportFigure(big(amount), emptyList(), before?.let(::big)))
        assertEquals("o 12 % víc než předtím", text(112, 100))
        assertEquals("o 20 % míň než předtím", text(80, 100))
        assertEquals("stejně jako předtím", text(100, 100))
        assertNull(text(5, null))
        assertNull(text(5, 0))
    }

    @Test
    fun `budgets need a limit or spending, and a limit only of the same stretch of time`() {
        val november = period("2026-11-01", "2026-11-30")
        fun limit(currency: Currency) =
            BudgetLimit("l", "c", november.start, november.end, big(100), currency, spent = big(60), period = "monthly")
        fun budget(name: String, spent: Int, vararg limits: BudgetLimit) =
            Budget(name, name, true, listOf(Money(big(spent), czk)), limits.toList(), null, null, null, null, null)
        fun lines(period: Period, vararg budgets: Budget) =
            reportBudgets(budgets.toList(), czk, period, today).map { "${it.name} ${it.currency.code} ${it.spent} ${it.limit}" }

        assertEquals(listOf("b CZK 5 null"), lines(november, budget("a", 0), budget("b", 5)))
        val limited = budget("c", 5, limit(czk), limit(eur))
        assertEquals(listOf("c CZK 5 100", "c EUR 0 100"), lines(november, limited))
        // A week against the limit of a month would say nothing.
        assertEquals(listOf("c CZK 5 null"), lines(period("2026-11-28", "2026-12-04"), limited))
    }

    @Test
    fun `a limit is shown only when the limits leave no day of the period out`() {
        fun limited(period: Period, vararg limits: Pair<String, String>): BigDecimal? {
            val list = limits.map { (start, end) ->
                BudgetLimit("l", "c", LocalDate.parse(start), LocalDate.parse(end), big(100), czk, spent = null, period = null)
            }
            val budget = Budget("c", "c", true, listOf(Money(big(-5), czk)), list, null, null, null, null, null)
            return reportBudgets(listOf(budget), czk, period, today).single().limit
        }
        val autumn = period("2026-09-01", "2026-11-30")
        val september = "2026-09-01" to "2026-09-30"
        val october = "2026-10-01" to "2026-10-31"
        val november = "2026-11-01" to "2026-11-30"
        assertEquals(big(300), limited(autumn, november, september, october))
        assertNull(limited(autumn, october), "one month of three")
        assertNull(limited(autumn, september, november), "a gap")
        assertNull(limited(autumn, september, september, october), "a month twice is not two months")
        assertEquals(big(400), limited(autumn, september, september, october, november))
        assertNull(limited(autumn, "2026-09-02" to "2026-09-30", october, november), "the first day")

        // A running period needs limits up to today (2026-12-16), a finished or a coming one all of them.
        val winter = period("2026-12-01", "2027-02-28")
        assertEquals(big(100), limited(winter, "2026-12-01" to "2026-12-31"))
        assertEquals(big(100), limited(winter, "2026-12-01" to "2026-12-16"))
        assertNull(limited(winter, "2026-12-01" to "2026-12-15"))
        assertNull(limited(winter, "2026-12-01" to "2026-12-31", "2027-02-01" to "2027-02-28"), "a gap ahead")
        assertNull(limited(period("2027-01-01", "2027-02-28"), "2027-01-01" to "2027-01-31"))
    }

    @Test
    fun `picks the bars by the length and knows how many months one has`() {
        assertEquals(ChartPeriod.DAY, flowPeriodOf(period("2026-12-01", "2026-12-10")))
        assertEquals(ChartPeriod.WEEK, flowPeriodOf(period("2026-12-01", "2026-12-31")))
        assertEquals(ChartPeriod.MONTH, flowPeriodOf(period("2026-01-01", "2026-12-31")))
        fun flow(vararg dates: String) = dates.map { ReportFlow(LocalDate.parse(it), BigDecimal.ONE, BigDecimal.ONE) }
        assertEquals(1, monthsPerBar(flow("2026-01-01", "2026-02-01", "2026-03-01")))
        assertEquals(3, monthsPerBar(flow("2024-02-15", "2024-04-01", "2024-07-01")))
        assertEquals(1, monthsPerBar(flow("2026-01-01")))
    }

    @Test
    fun `drops what the PDF font cannot print`() {
        assertEquals("Kavárna – oběd pro dva", printable("Kavárna ☕️🎉 – oběd\n  pro dva"))
        assertEquals("1 234,50 Kč → €", printable("1 234,50 Kč → €"))
        assertEquals("–", printable("🎉🎉"))
        assertEquals("", printable(" "))
        assertEquals("𠀋", printable("𠀋"))
    }

    @Test
    fun `a finished month is compared and its accounts explain the net worth`() = runTest {
        val november = period("2026-11-01", "2026-11-30")
        val report = report(november)
        assertEquals(demo.summary(november.start, november.end).earned.first().amount, report.income.amount)
        assertTrue(report.expenses.amount.signum() > 0)
        assertNotNull(report.expenses.before)
        assertEquals(november.end, report.balancesAt)
        // Liabilities belong to the net worth, so they are in the table too.
        val own = report.accounts.filter { it.account.includeInNetWorth && it.account.currency.code == "CZK" }
            .fold(BigDecimal.ZERO) { sum, line -> sum + line.end }
        assertEquals(0, own.compareTo(report.netWorth.amount))
        assertEquals(0, report.flow.fold(BigDecimal.ZERO) { sum, f -> sum + f.income }.compareTo(report.income.amount))
        assertNull(report.transactions)
    }

    @Test
    fun `compares only with a period before that is known from its first month`() = runTest {
        // The demo data start on 1 August 2026.
        suspend fun before(start: String, end: String): List<Boolean> {
            val report = report(period(start, end))
            return listOf(report.income.before, report.expenses.before).map { it != null }
        }
        assertEquals(listOf(true, true), before("2026-10-01", "2026-11-30")) // August and September
        assertEquals(listOf(false, false), before("2026-09-01", "2026-11-30")) // June to August
        assertEquals(listOf(false, false), before("2026-08-01", "2026-08-31")) // July
    }

    @Test
    fun `a running month takes the net worth and the balances of today`() = runTest {
        val own = demo.accounts(AccountListType.ASSET).first()
        val december = period("2026-12-01", "2026-12-31")
        val before = report(december)
        demo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        date = OffsetDateTime.parse("2026-12-28T10:00:00+01:00"),
                        amount = big(15000),
                        description = "Dopředu",
                        sourceId = own.id,
                        destinationName = "Obchod",
                    ),
                ),
            ),
        )
        val after = report(december)
        assertEquals(today, after.balancesAt)
        assertNull(after.expenses.before)
        assertEquals(before.netWorth.amount, after.netWorth.amount)
        assertEquals(before.accounts.map { it.end }, after.accounts.map { it.end })
        assertEquals(0, (after.expenses.amount - before.expenses.amount).compareTo(big(15000)))
    }

    @Test
    fun `a year can list every transaction`() = runTest {
        val report = report(period("2026-01-01", "2026-12-31"), withTransactions = true)
        assertEquals(ChartPeriod.MONTH, report.flowPeriod)
        val splits = report.transactions.orEmpty()
        assertTrue(splits.size > 100)
        assertEquals(splits.size, splits.distinctBy { it.journalId }.size)
        assertFalse(report.truncated)
    }
}
