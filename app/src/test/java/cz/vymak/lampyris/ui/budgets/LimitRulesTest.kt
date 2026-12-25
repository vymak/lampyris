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
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import kotlin.random.Random

/**
 * What is left of limits that lie in each other, overlap, follow each other or leave gaps, in two currencies: random sets
 * of them against the definition written out day by day. The rules are in notOver, leftToSpend and spreadLeft, the same as
 * in Lampyris web (src/screens/budgets/limitRules.test.ts).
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

    /** What the screens say of one budget with [limits] and [payments] in [shown], and what they asked about. */
    private class Told(val row: String?, val plain: String?, val left: Map<String, String>, val card: List<String>?, val asked: List<Period>)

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
        val spending = if (asks) {
            loadMonthSpending(repository, budgets, shown, today) + loadRowSpending(repository, budgets, czk, shown, today)
        } else {
            emptyMap()
        }
        val asOf = AsOf(today, spending)
        val row = budgets.single().toRow(czk, shown, asOf)
        return Told(
            row = row.remaining?.plain(),
            plain = row.limit?.subtract(row.spent)?.plain(),
            left = leftToSpend(budgets, shown, asOf).associate { it.currency.code to it.amount.plain() },
            card = budgets.single().limitUse(shown, asOf) { it == czk }?.let { listOf(it.limit, it.spent, it.left).map { amount -> amount.plain() } },
            asked = asked,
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
        val currencies = listOf(czk, eur).filter { currency -> reaching.any { it.limit.currency == currency } }
        val left = currencies.associate { currency ->
            val own = counted(currency)
            currency.code to (own.map { it.limit.amount }.total() - paid(currency, own.flatMapTo(HashSet()) { it.all })).plain()
        }
        val currency = currencies.firstOrNull() ?: return listOf(null, left, null)
        val own = counted(currency)
        val share = own.map { it.limit.amount.multiply(BigDecimal(it.shownOnes.size)).divide(BigDecimal(it.all.size), 2, RoundingMode.HALF_UP) }.total()
        val days = if (today in shown) own.flatMapTo(HashSet()) { it.shownOnes } else shown.days().toSet()
        val everyOne = reaching.filter { it.limit.currency == currency }
        return listOf(
            (share - paid(currency, days)).plain(),
            left,
            listOf(
                everyOne.map { it.limit.amount }.total().plain(),
                paid(currency, everyOne.flatMapTo(HashSet()) { it.all }).plain(),
                left.getValue(currency.code),
            ),
        )
    }

    @Test
    fun `an ended limit counts inside one that is not`() = runTest {
        val year = Period.year(2026)
        val months = (1..12).map { Period.month(YearMonth.of(2026, it)) }
        val limits = months.map { limit(it.start, it.end, 5000, czk) } + limit(year.start, year.end, 12000, czk)
        val told = told(limits, months.map { Payment(it.start, 4500, czk) }, year, day("2026-12-20"))
        assertEquals(listOf("18000", "18000", listOf(year)), listOf(told.row, told.plain, told.asked))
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
            assertEquals(listOf("4500", mapOf("CZK" to "4500"), listOf("9000", "4500", "4500")), listOf(told.row, told.left, told.card), "$asks")
            assertEquals(listOf(december), told.asked)
        }
        // A week from the month before is a part of the month too, and its Monday was paid as well.
        val crossing = range("2026-11-30", "2026-12-06", 2100)
        val told = told(listOf(crossing, month), listOf(Payment(day("2026-11-30"), 100, czk), Payment(day("2026-12-02"), 200, czk)), december, today)
        assertEquals(listOf("4600", mapOf("CZK" to "4800")), listOf(told.row, told.left))
    }

    @Test
    fun `what is left is as defined by days, whatever the limits are`() = runTest {
        val random = Random(20261225)
        val lengths = listOf(1, 3, 7, 7, 14, 31, 31, 92)
        var nested = 0
        var once = 0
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
                // An amount for every day: a part of it is exact.
                limits += limit(start, start.plusDays(days - 1L), days * (1 + random.nextInt(50)), if (random.nextInt(4) > 0) czk else eur)
            }
            val payments = List(random.nextInt(25)) {
                Payment(day("2026-08-20").plusDays(random.nextLong(170)), 1 + random.nextInt(300), if (random.nextInt(4) > 0) czk else eur)
            }
            val told = told(limits, payments, shown, today)
            assertEquals(defined(limits, payments, shown, today), listOf(told.row, told.left, told.card), "set $i on $today in $shown: $limits")
            // A limit over the whole period that is not over keeps the plain result: the limits minus the spending.
            if (limits.any { it.currency == czk && !it.start.isAfter(shown.start) && !it.end.isBefore(shown.end) }) {
                assertEquals(told.plain, told.row, "set $i")
                nested++
            }
            val within = limits.none { it.start.isBefore(shown.start) || it.end.isAfter(shown.end) }
            if (within && told.left.size == 1 && today in shown) {
                assertEquals(told.left.values.single(), told.row, "set $i")
                once++
            }
        }
        assertTrue(minOf(nested, once) > 80, "$nested $once")
    }

    // ---- The amount a day ----

    private fun row(left: String, until: LocalDate) = BudgetRow(
        id = "$until", name = "$until", active = true, currency = czk, limit = BigDecimal(10000), spent = BigDecimal.ZERO,
        otherSpent = emptyList(), remaining = BigDecimal(left), limitedUntil = until, order = null,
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
    fun `the amount a day holds for any budgets`() {
        val random = Random(7)
        repeat(2000) { i ->
            val today = december.start.plusDays(random.nextLong(31))
            val rows = List(1 + random.nextInt(4)) {
                val until = minOf(today.plusDays(listOf(0L, 3L, 6L, 30L)[random.nextInt(4)]), december.end)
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
        // Twelve budgets, each with a limit from another day on and 100 spent against it.
        fun budgets(period: Period) = (1L..12L).map { i ->
            val limit = limit(december.start.plusDays(i), december.end, 1000, czk).copy(id = "l$i", budgetId = "$i", spent = BigDecimal(100))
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
        assertEquals(List(MAX_OTHER_DAYS) { "800" } + List(12 - MAX_OTHER_DAYS) { "900" }, left)
    }
}
