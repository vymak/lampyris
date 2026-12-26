package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.i18n.StringResources
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.random.Random

/**
 * What the screens say about limits that lie in each other, overlap, follow each other or leave gaps, also beyond the period
 * shown, in two currencies: random sets of them against the definition written out day by day. The rules are in notOver,
 * toRow, leftToSpend and spreadLeft, the same as in Lampyris web (src/screens/budgets/limitRules.test.ts).
 */
class LimitRulesTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    private val eur = Currency(id = "2", code = "EUR", symbol = "€")
    private val december = Period.month(YearMonth.of(2026, 12))

    private class Payment(val day: LocalDate, val amount: Int, val currency: Currency)

    private fun day(text: String) = LocalDate.parse(text)

    private fun Period.days(): List<LocalDate> = (0 until lengthInDays).map { start.plusDays(it) }

    private fun List<BigDecimal>.total(): BigDecimal = fold(BigDecimal.ZERO, BigDecimal::add)

    private fun BigDecimal.plain(): String = stripTrailingZeros().toPlainString()

    private fun range(start: String, end: String, amount: Int, currency: Currency = czk) = limit(day(start), day(end), amount, currency)

    private fun limit(start: LocalDate, end: LocalDate, amount: Int, currency: Currency) =
        BudgetLimit("$start $end $amount", "1", start, end, BigDecimal(amount), currency, null, null)

    /** A row in plain numbers; [days] are each of its limited days. */
    private data class Row(
        val limit: String?,
        val spent: String,
        val spentInPeriod: String,
        val left: String?,
        val until: LocalDate?,
        val limitPeriod: Period?,
        val days: List<LocalDate>,
    )

    /** What the screens say of one budget with [limits] and [payments] in [shown], and what they asked about. */
    private class Told(val row: Row, val left: Map<String, String>, val card: List<Any?>?, val asked: List<Period>)

    private suspend fun told(limits: List<BudgetLimit>, payments: List<Payment>, shown: Period, today: LocalDate, asks: Boolean = true): Told {
        fun spent(period: Period, currency: Currency) =
            BigDecimal(payments.filter { it.day in period && it.currency == currency }.sumOf { it.amount })
        val asked = mutableListOf<Period>()
        val repository = object : FireflyRepository by unsupported<FireflyRepository>() {
            override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
                val period = Period(start, end).also { asked += it }
                val own = limits.filter { !it.start.isAfter(end) && !it.end.isBefore(start) }
                    .map { it.copy(spent = spent(Period(it.start, it.end), it.currency)) }
                val money = listOf(czk, eur).map { Money(spent(period, it), it) }
                return listOf(Budget("1", "Jídlo", true, money, own, null, null, null, null, null))
            }
        }
        val budgets = repository.budgets(shown.start, shown.end)
        val rowOf = AsOf(today, if (asks) loadRowSpending(repository, budgets, czk, shown, today) else emptyMap())
        val row = budgets.single().toRow(czk, shown, rowOf)
        val askedForRow = asked.toList()
        val asOf = AsOf(today, if (asks) loadMonthSpending(repository, budgets, shown, today) else emptyMap())
        return Told(
            row = Row(
                row.limit?.plain(), row.spent.plain(), row.spentInPeriod.plain(), row.remaining?.plain(), row.limitedUntil, row.limitPeriod,
                row.limitedDays.flatMap { it.days() },
            ),
            left = leftToSpend(budgets, shown, asOf).associate { it.currency.code to it.amount.plain() },
            card = budgets.single().limitUse(shown, asOf) { it == czk }
                ?.let { listOf(it.limit.plain(), it.spent.plain(), it.left.plain(), it.limitPeriod) },
            asked = askedForRow,
        )
    }

    /** The same by days: the row, left to spend and the card. */
    private fun defined(limits: List<BudgetLimit>, payments: List<Payment>, shown: Period, today: LocalDate): List<Any?> {
        class Days(val limit: BudgetLimit) {
            val all = Period(limit.start, limit.end).days().toSet()
            val shownOnes = all.filterTo(HashSet()) { it in shown }
        }
        val reaching = limits.map(::Days).filter { it.shownOnes.isNotEmpty() }
        fun counted(currency: Currency): List<Days> {
            val own = reaching.filter { it.limit.currency == currency }
            val running = own.filter { !it.limit.end.isBefore(today) }
            return own.filter { days -> today !in shown || days in running || running.any { it.shownOnes.containsAll(days.shownOnes) } }
        }
        fun paid(currency: Currency, on: Set<LocalDate>) = BigDecimal(payments.filter { it.currency == currency && it.day in on }.sumOf { it.amount })
        fun List<Days>.days() = flatMapTo(sortedSetOf<LocalDate>()) { it.all }
        val shownDays = shown.days().toSet()
        val currencies = listOf(czk, eur).filter { currency -> reaching.any { it.limit.currency == currency } }
        val left = currencies.associate { currency ->
            val own = counted(currency)
            currency.code to (own.map { it.limit.amount }.total() - paid(currency, own.days())).plain()
        }
        val currency = currencies.firstOrNull()
        if (currency == null) {
            val spent = listOf(czk, eur).map { paid(it, shownDays) }.firstOrNull { it.signum() > 0 } ?: BigDecimal.ZERO
            return listOf(Row(null, spent.plain(), spent.plain(), null, null, null, emptyList()), left, null)
        }
        val everyOne = reaching.filter { it.limit.currency == currency }
        val days = everyOne.days()
        val limit = everyOne.map { it.limit.amount }.total().plain()
        val limitPeriod = Period(days.first(), days.last()).takeIf { it != shown }
        return listOf(
            Row(
                limit = limit,
                spent = paid(currency, days).plain(),
                spentInPeriod = paid(currency, shownDays).plain(),
                left = left.getValue(currency.code),
                until = counted(currency).maxOfOrNull { it.limit.end },
                limitPeriod = limitPeriod,
                days = days.toList(),
            ),
            left,
            listOf(limit, paid(currency, days).plain(), left.getValue(currency.code), limitPeriod),
        )
    }

    private fun month(month: Int, year: Int = 2026) = Period.month(YearMonth.of(year, month))

    private fun monthly(months: IntRange, amount: Int) = months.map { month(it) }.map { limit(it.start, it.end, amount, czk) }

    /** What the row says of [limits] in [shown]: limit, spent, spent in the period, left, until and the period of the limits. */
    private suspend fun row(limits: List<BudgetLimit>, payments: List<Payment>, shown: Period, today: String, asks: Boolean = true): List<Any?> =
        told(limits, payments, shown, day(today), asks).row.let { listOf(it.limit, it.spent, it.spentInPeriod, it.left, it.until, it.limitPeriod) }

    private val year = Period.year(2026)

    @Test
    fun `a limit for the year is whole in every month`() = runTest {
        val insurance = listOf(limit(year.start, year.end, 12000, czk))
        val paid = listOf(Payment(day("2026-03-10"), 12000, czk))
        // Paid at once in March: used up, not exceeded, and nothing more is left in the months after.
        assertEquals(listOf("12000", "12000", "12000", "0", year.end, year), row(insurance, paid, month(3), "2026-03-15"))
        assertEquals(listOf("12000", "12000", "0", "0", year.end, year), row(insurance, paid, month(4), "2026-04-15"))
        // The same in the months that are over and in those that have not begun.
        assertEquals(listOf("12000", "12000", "0", "0", year.end, year), row(insurance, paid, month(2), "2026-04-15"))
        assertEquals(listOf("12000", "12000", "0", "0", year.end, year), row(insurance, paid, december, "2026-04-15"))
        // It does not reach into the next year.
        assertEquals(listOf(null, "0", "0", null, null, null), row(insurance, paid, month(12, 2027), "2026-04-15"))
        // Nothing to add in the year itself.
        assertEquals(listOf("12000", "12000", "12000", "0", year.end, null), row(insurance, paid, year, "2026-04-15"))
    }

    @Test
    fun `a week across the end of the month is whole in both`() = runTest {
        val weeks = listOf(range("2026-11-23", "2026-11-29", 700), range("2026-11-30", "2026-12-06", 700))
        val paid = listOf(Payment(day("2026-11-24"), 500, czk), Payment(day("2026-11-30"), 300, czk), Payment(day("2026-12-02"), 200, czk))
        val november = month(11)
        val both = Period(day("2026-11-23"), day("2026-12-06"))
        assertEquals(listOf("1400", "1000", "800", "400", both.end, both), row(weeks, paid, november, "2026-12-03"))
        assertEquals(listOf("1400", "1000", "800", "200", both.end, both), row(weeks, paid, november, "2026-11-30"))
        assertEquals(listOf("700", "500", "200", "200", both.end, Period(day("2026-11-30"), both.end)), row(weeks, paid, december, "2026-12-03"))
    }

    @Test
    fun `a year of monthly limits has what this month has left`() = runTest {
        val payments = (1..12).map { Payment(month(it).start, if (it == 12) 5000 else 8000, czk) }
        assertEquals(listOf("120000", "93000", "93000", "5000", year.end, null), row(monthly(1..12, 10000), payments, year, "2026-12-20"))
        assertEquals(listOf("120000", "93000", "93000", "27000", year.end, null), row(monthly(1..12, 10000), payments, year, "2027-01-05"))
        // Limits since October are compared with what was spent since then.
        val autumn = Period(month(10).start, year.end)
        assertEquals(listOf("30000", "21000", "93000", "5000", year.end, autumn), row(monthly(10..12, 10000), payments, year, "2026-12-20"))
        assertEquals(listOf("30000", "21000", "93000", "9000", year.end, autumn), row(monthly(10..12, 10000), payments, year, "2027-01-05"))
        // A year with a gap is still the year on the screen: no note about another period.
        val gap = monthly(1..3, 10000) + monthly(10..12, 10000)
        assertEquals(listOf("60000", "45000", "93000", "5000", year.end, null), row(gap, payments, year, "2026-12-20"))
    }

    @Test
    fun `a year of limits that begin and end in different months has all that was spent on their days`() = runTest {
        val months = (2..12).map { it..12 } + (1..11).map { 1..it }
        // 500 on the last day of every month, which is missing in what is held against its limit.
        fun budgets(period: Period) = months.mapIndexed { i, own ->
            val spent = Money(BigDecimal(500 * (1..12).count { month(it).end in period }), czk)
            Budget("$i", "B$i", true, listOf(spent), monthly(own, 400).map { it.copy(spent = BigDecimal.ZERO) }, null, null, null, null, null)
        }
        val repository = object : FireflyRepository by unsupported<FireflyRepository>() {
            override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?) = budgets(Period(start, end))
        }
        for (today in listOf(day("2026-12-20"), day("2027-01-20"))) {
            val asOf = AsOf(today, loadRowSpending(repository, budgets(year), czk, year, today))
            val rows = budgets(year).map { it.toRow(czk, year, asOf) }
            assertEquals(months.map { "${it.count() * 400}" to "${it.count() * 500}" }, rows.map { it.limit?.plain() to it.spent.plain() }, "$today")
        }
    }

    @Test
    fun `a limit for the year beside one for the month`() = runTest {
        val both = monthly(3..3, 1000) + limit(year.start, year.end, 12000, czk)
        val paid = listOf(Payment(day("2026-01-10"), 2000, czk), Payment(day("2026-03-10"), 1500, czk))
        assertEquals(listOf("13000", "3500", "1500", "9500", year.end, year), row(both, paid, month(3), "2026-03-15"))
        assertEquals(listOf("12000", "3500", "0", "8500", year.end, year), row(both, paid, month(4), "2026-04-15"))
    }

    @Test
    fun `limits in two currencies are never added up`() = runTest {
        val limits = listOf(range("2026-01-01", "2026-12-31", 400, eur), range("2026-12-01", "2026-12-31", 5000))
        val paid = listOf(Payment(day("2026-06-10"), 150, eur), Payment(day("2026-12-10"), 2000, czk), Payment(day("2026-12-11"), 50, eur))
        assertEquals(listOf("5000", "2000", "2000", "3000", december.end, null), row(limits, paid, december, "2026-12-15"))
        assertEquals(mapOf("EUR" to "200", "CZK" to "3000"), told(limits, paid, december, day("2026-12-15")).left)
        assertEquals(listOf("400", "200", "0", "200", year.end, year), row(limits, paid, month(11), "2026-12-15"))
    }

    @Test
    fun `without the spending of those days it is what is held against the limits`() = runTest {
        val limits = monthly(12..12, 1000) + limit(year.start, year.end, 12000, czk) + range("2026-11-30", "2026-12-06", 700)
        val paid = listOf(Payment(day("2026-03-10"), 9000, czk), Payment(day("2026-12-02"), 500, czk))
        // Of limits inside each other that of the longest one.
        val expected = listOf("13700", "9500", "500", "4200", year.end, year)
        for (asks in listOf(true, false)) assertEquals(expected, row(limits, paid, december, "2026-12-15", asks), "$asks")
    }

    @Test
    fun `limits for exactly the period need nothing else`() = runTest {
        val inTwoCurrencies = monthly(12..12, 1000) + range("2026-12-01", "2026-12-31", 40, eur)
        for (today in listOf("2026-11-15", "2026-12-15", "2027-01-15")) {
            assertEquals(listOf(december), told(inTwoCurrencies, emptyList(), december, day(today)).asked, today)
            val budget = Budget("1", "Jídlo", true, emptyList(), inTwoCurrencies, null, null, null, null, null)
            assertEquals(emptyList<Period>(), budget.daysOfLimitUse(december, day(today)) + budget.daysOfLeftToSpend(december, day(today)), today)
        }
        // One request for the days of a year, whatever the day is.
        val insurance = listOf(limit(year.start, year.end, 12000, czk))
        for (today in listOf("2026-11-15", "2026-12-15")) assertEquals(listOf(december, year), told(insurance, emptyList(), december, day(today)).asked, today)
    }

    @Test
    fun `an ended limit counts inside one that is not`() = runTest {
        val limits = monthly(1..12, 5000) + limit(year.start, year.end, 12000, czk)
        val told = told(limits, (1..12).map { Payment(month(it).start, 4500, czk) }, year, day("2026-12-20"))
        assertEquals(listOf("72000", "54000", "18000", listOf(year)), listOf(told.row.limit, told.row.spent, told.row.left, told.asked))
    }

    @Test
    fun `every payment counts once`() = runTest {
        val weeks = listOf(range("2026-12-01", "2026-12-07", 2000), range("2026-12-08", "2026-12-14", 2000), range("2026-12-15", "2026-12-21", 2000))
        val month = range("2026-12-01", "2026-12-31", 3000)
        val payments = weeks.map { Payment(it.start, 1500, czk) }
        val today = day("2026-12-20")
        // Also from what is held against the limits, when nothing else is known.
        for (asks in listOf(true, false)) {
            val told = told(weeks + month, payments, december, today, asks)
            assertEquals(listOf("4500", mapOf("CZK" to "4500"), listOf("9000", "4500", "4500", null)), listOf(told.row.left, told.left, told.card), "$asks")
            assertEquals(listOf(december), told.asked)
        }
        // A week from the month before is a part of the month too, and its Monday was paid as well.
        val crossing = range("2026-11-30", "2026-12-06", 2100)
        val told = told(listOf(crossing, month), listOf(Payment(day("2026-11-30"), 100, czk), Payment(day("2026-12-02"), 200, czk)), december, today)
        assertEquals(listOf("4800", mapOf("CZK" to "4800")), listOf(told.row.left, told.left))
    }

    @Test
    fun `the row and what is left are as defined by days, whatever the limits are`() = runTest {
        val random = Random(20261225)
        val lengths = listOf(1, 3, 7, 7, 14, 31, 31, 92)
        var nested = 0
        var beyond = 0
        repeat(2000) { i ->
            val shown = if (random.nextInt(3) > 0) december else Period(day("2026-10-01"), day("2026-12-31"))
            val length = shown.lengthInDays.toInt()
            val today = shown.start.plusDays(random.nextLong(length + 20L) - 10)
            val limits = mutableListOf<BudgetLimit>()
            repeat(random.nextInt(6) + 1) {
                val days = lengths[random.nextInt(lengths.size)]
                // Half of them right after the last one, as automatic limits are.
                val start = limits.lastOrNull()?.takeIf { random.nextBoolean() }?.end?.plusDays(1)
                    ?: shown.start.plusDays(random.nextLong(length + 19L) - 15)
                limits += limit(start, start.plusDays(days - 1L), 1 + random.nextInt(4000), if (random.nextInt(4) > 0) czk else eur)
            }
            val payments = List(random.nextInt(25)) {
                Payment(day("2026-08-20").plusDays(random.nextLong(170)), 1 + random.nextInt(300), if (random.nextInt(4) > 0) czk else eur)
            }
            val told = told(limits, payments, shown, today)
            assertEquals(defined(limits, payments, shown, today), listOf(told.row, told.left, told.card), "set $i on $today in $shown: $limits")
            val row = told.row
            if (row.limit == null) return@repeat
            // The row, the card and left to spend agree.
            assertEquals(listOf(row.limit, row.spent, row.left, row.limitPeriod), told.card, "set $i")
            assertTrue(row.left in told.left.values, "set $i")
            // A limit over the whole period that is not over keeps the plain result: the limits minus the spending.
            if (limits.any { it.currency == czk && !it.start.isAfter(shown.start) && !it.end.isBefore(shown.end) }) {
                assertEquals((BigDecimal(row.limit) - BigDecimal(row.spent)).plain(), row.left, "set $i")
                nested++
            }
            if (row.spent != row.spentInPeriod && today !in shown) beyond++
        }
        assertTrue(minOf(nested, beyond) > 80, "$nested $beyond")
    }

    // ---- The amount a day ----

    private fun row(left: String, until: LocalDate) = BudgetRow(
        id = "$until", name = "$until", active = true, currency = czk, limit = BigDecimal(10000), spent = BigDecimal.ZERO,
        spentInPeriod = BigDecimal.ZERO, otherSpent = emptyList(), remaining = BigDecimal(left), limitedUntil = until,
        limitedDays = listOf(december), limitPeriod = null, order = null,
    )

    private fun spread(today: LocalDate, vararg rows: BudgetRow) =
        spreadLeft(rows.toList(), december, today, czk).let { it.daysLeft to it.perDay?.plain() }

    private val sunday = day("2026-12-20")

    @Test
    fun `the amount a day never promises more than is left`() {
        assertEquals(1L to "10", spread(sunday, row("100", sunday), row("-90", december.end)))
        // Also not when it is for today only.
        assertEquals(null to "15", spread(sunday, row("100", sunday), row("5", december.end), row("-90", december.end)))
    }

    @Test
    fun `the days are told only when all that have something left have the same`() {
        assertEquals(null to "950", spread(sunday, row("700", sunday), row("3000", december.end)))
        assertEquals(12L to "308.33", spread(sunday, row("3000", december.end), row("700", december.end), row("0", sunday)))
        // What is overspent for the month comes from the week that has something left.
        assertEquals(7L to "85.71", spread(day("2026-12-14"), row("1200", sunday), row("-600", december.end)))
        // Nothing is left: how long that lasts.
        assertEquals(12L to null, spread(sunday, row("100", sunday), row("-300", december.end)))
        assertEquals(null to null, spread(sunday, row("0", day("2026-12-13"))))
    }

    @Test
    fun `a used-up year does not hide that new months come`() {
        val june = day("2027-06-30")
        assertEquals(12L to null, spread(sunday, row("0", june), row("0", december.end)))
        assertEquals(1L to null, spread(sunday, row("-50", june), row("20", sunday)))
        assertEquals(193L to null, spread(sunday, row("0", june)))
    }

    @Test
    fun `a limit that lasts beyond the period is spread to its own end`() {
        val june = day("2027-06-30")
        assertEquals(193L to "31.08", spread(sunday, row("6000", june)))
        assertEquals(null to "281.08", spread(sunday, row("6000", june), row("3000", december.end)))
        // Only in the current period.
        assertEquals(null to null, spread(day("2027-01-10"), row("6000", june)))
    }

    @Test
    fun `the amount a day holds for any budgets`() {
        val random = Random(7)
        repeat(2000) { i ->
            val today = december.start.plusDays(random.nextLong(31))
            val rows = List(1 + random.nextInt(4)) {
                val until = today.plusDays(listOf(0L, 3L, 6L, 30L, 300L)[random.nextInt(5)])
                row(BigDecimal(random.nextInt(200000) - 60000).movePointLeft(2).toPlainString(), until)
            }
            val left = rows.map { it.remaining!! }.total()
            val told = spreadLeft(rows, december, today, czk)
            val perDay = told.perDay
            assertEquals(left.signum() <= 0, perDay == null, "set $i")
            if (perDay == null) return@repeat
            assertEquals(rows.filter { it.remaining!!.signum() > 0 }.map { it.limitedUntil }.distinct().size == 1, told.daysLeft != null, "set $i")
            val promised = perDay.multiply(BigDecimal(told.daysLeft ?: 1))
            assertTrue(perDay.signum() > 0 && promised <= left, "set $i: $promised of $left")
            // To the haléř for every day.
            told.daysLeft?.let { assertTrue(left - promised < BigDecimal(it).movePointLeft(2), "set $i") }
        }
    }

    @Test
    fun `the days of a used-up limit are those of the limit, not of the period on the screen`() {
        // A week of December used up on its last day; the month has 12 days left.
        assertEquals(1L to null, spread(sunday, row("0", sunday)))
        for (lang in StringResources.LANGUAGES) {
            val texts = StringResources.load(lang).plurals.getValue("budgets_days_left_exhausted").values
            assertTrue(texts.none { "period" in it || "obdob" in it }, "$texts")
        }
    }

    @Test
    fun `budgets with dates of their own do not flood the server`() = runTest {
        // Each budget has a limit from another day on and 100 spent against it.
        fun budgets(period: Period) = (1L..MAX_OTHER_DAYS + 4L).map { i ->
            val limit = limit(december.start.minusDays(i), december.end, 1000, czk).copy(id = "l$i", budgetId = "$i", spent = BigDecimal(100))
            // The days asked about say 200: what was held lacks the last day.
            Budget("$i", "B$i", true, listOf(Money(BigDecimal(if (period == december) 300 else 200), czk)), listOf(limit), null, null, null, null, null)
        }
        var asked = 0
        var running = 0
        var most = 0
        val repository = object : FireflyRepository by unsupported<FireflyRepository>() {
            override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
                asked++
                most = maxOf(most, ++running)
                delay(100)
                running--
                return budgets(Period(start, end))
            }
        }
        val shown = budgets(december)
        val asOf = AsOf(sunday, loadRowSpending(repository, shown, czk, december, sunday))
        assertEquals(MAX_OTHER_DAYS to 2, asked to most)
        val left = shown.map { it.toRow(czk, december, asOf).remaining?.plain() }
        assertEquals(List(MAX_OTHER_DAYS) { "800" } + List(4) { "900" }, left)
    }
}
