package cz.vymak.lampyris.ui.regular

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.matching.simplifyParty
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * Payments that repeat in the transaction history, and changes of their price. Pure; the rules and the examples of the
 * tests are in docs/OUTLOOK_NOTES.md, sections 2.1 and 2.2, the same as in Lampyris web.
 */

/**
 * How often a series repeats. [gaps] are the days between two payments, [missedGaps] the days when one payment is
 * missing between them; [atLeast] payments make a series, which has ended [grace] days after a payment did not come.
 * The next date is [days] days or [months] months later.
 */
enum class SeriesFrequency(
    internal val gaps: IntRange,
    internal val missedGaps: IntRange?,
    internal val atLeast: Int,
    val perYear: Int,
    internal val grace: Long,
    internal val days: Long = 0,
    internal val months: Long = 0,
) {
    WEEKLY(6..8, 12..16, atLeast = 6, perYear = 52, grace = 4, days = 7),
    BIWEEKLY(12..16, 24..32, atLeast = 5, perYear = 26, grace = 6, days = 14),
    MONTHLY(25..36, 55..67, atLeast = 3, perYear = 12, grace = 12, months = 1),
    QUARTERLY(82..100, null, atLeast = 3, perYear = 4, grace = 20, months = 3),
    HALF_YEAR(170..195, null, atLeast = 3, perYear = 2, grace = 30, months = 6),
    YEARLY(345..385, null, atLeast = 2, perYear = 1, grace = 30, months = 12),
}

/** A new price: [old] until the payment before [since], [new] from it on. */
@Immutable
data class PriceChange(
    val old: BigDecimal,
    val new: BigDecimal,
    val since: LocalDate,
    /** What the change makes in a year; negative when it is cheaper now. */
    val perYear: BigDecimal,
    /** The transaction of the first payment with the new price: the same change however the payments are grouped. */
    val sinceJournalId: String = "",
    /** Set when the price is in another currency than the account that pays it. */
    val foreignCurrency: Currency? = null,
    /**
     * The old price was moving a little by itself (an exchange rate the import did not say, consumption) and the new one is
     * not far from it. Good enough for what the next payment will cost, but no news.
     */
    val moving: Boolean = false,
) {
    val difference: BigDecimal get() = new - old
}

/** Payments of one party that repeat. [payments] are sorted by date. */
@Immutable
data class PaymentSeries(
    /** Stable between loads: what "Hide" remembers. */
    val key: String,
    val type: TransactionType,
    val frequency: SeriesFrequency,
    val payments: List<HistoryEntry>,
    /** What the next payment will probably cost. */
    val expected: BigDecimal,
    /** When the next payment is due; not after the day of the calculation when it is late. */
    val next: LocalDate,
    /** The day of the month it is usually paid on; null for weekly ones. */
    val typicalDay: Int?,
    /** False once a payment did not come in time and would be known by now: the series has ended. */
    val active: Boolean,
    val priceChange: PriceChange?,
    /** How much the amount usually differs (a standard deviation); 0 with one price. */
    val deviation: Double = 0.0,
) {
    val last: HistoryEntry get() = payments.last()
    /** The other side; an income without a named payer goes by its description. */
    val party: String get() = if (last.hasParty) last.partyName.orEmpty() else last.description
    val currency: Currency get() = last.currency
    val yearlyCost: BigDecimal get() = expected * BigDecimal(frequency.perYear)

    /** The last day the payment due on [next] is waited for. */
    internal val lastChance: LocalDate get() = next.plusDays(frequency.grace)

    /** The due dates from [next] to [until]. */
    fun dates(until: LocalDate): List<LocalDate> =
        generateSequence(0L) { it + 1 }.map(::dueDate).takeWhile { !it.isAfter(until) }.toList()

    private fun dueDate(step: Long): LocalDate {
        val day = typicalDay ?: return next.plusDays(frequency.days * step)
        return YearMonth.from(next).plusMonths(frequency.months * step).atDayClamped(day)
    }
}

internal fun YearMonth.atDayClamped(day: Int): LocalDate = atDay(minOf(day, lengthOfMonth()))

private val SAME_PRICE = BigDecimal("0.02")
private val STEADY_SPREAD = BigDecimal("0.10")
private val CLOSE_TO_MEDIAN = BigDecimal("0.25")

/** Two payments make a yearly series only so many days apart and with amounts this close. */
private val YEARLY_PAIR = 355..376
private val YEARLY_SPREAD = BigDecimal("0.15")

/** How long a new price is news. */
private const val PRICE_CHANGE_DAYS = 90L

/** A price that was moving a little has to change by more than this part of it to be news. */
private val MOVING_PRICE = BigDecimal("0.10")

/** Of an even count the lower one. */
private fun <T : Comparable<T>> List<T>.lowerMedian(): T = sorted()[(size - 1) / 2]

/** Whether [later] is the price [earlier] was (at most 2 % off). */
internal fun samePrice(earlier: BigDecimal, later: BigDecimal): Boolean =
    (later - earlier).abs() <= earlier * SAME_PRICE

private val SERIES_TYPES = setOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)

/** So many payments show a rhythm even when the amount changes. */
private const val MIN_CHANGING = 4

/** An income this far from its usual day belongs to no month. */
private const val INCOME_DAYS_OFF = 12L

/** A month's income this far from the usual one (a share of it) is another payment. */
private val INCOME_SPREAD = BigDecimal("0.35")

/** Amounts of one income differ less than this many times; a larger step separates a salary from an allowance or a bonus. */
private val INCOME_STEP = BigDecimal("1.35")

/** Two payments this many days apart and much the same are an income too: the user has just started. */
private val NEW_INCOME_GAP = 20..45

/** Payments with a rhythm have to be this share of what a payer sends; a yearly bonus may stay aside. */
private val INCOME_EXPLAINED = BigDecimal("0.7")

/** An income by months looks at so many of the last ones, comes hardly ever more than once in one. */
private const val INCOME_MONTHS = 6
private const val INCOME_ONCE = 1.34

/** Two months of a payer are an income when one is at most this many times the other. */
private val NEW_INCOME_STEP = BigDecimal(2)

/** A payment that is late once still has one price, comes so many times and is at most so many days off. */
private const val LATE_AT_LEAST = 5
private const val LATE_DAYS_OFF = 10L

/** The first payment for a new price comes at most this many days from the expected one. */
private const val NEW_PRICE_DAYS = 5L

private val NUMBERS = Regex("[0-9]+")

/** What a payment is called, without the numbers in it ("Mzda 11/2026" and "Mzda 12/2026" are the same). */
internal fun textKey(text: String): String = simplifyParty(text.replace(NUMBERS, " "))

/** The [key] of a party for only some of its payments: with the smallest amount of them. */
private fun withAmount(key: String, payments: List<HistoryEntry>): String = "$key|${payments.minOf { it.amount }.wholeUnits()}"

/**
 * Whether the [hidden] key covers the series [key]. One more purchase at a merchant can split its payments by amount or join
 * them again, and what comes every two weeks may turn out to be two monthly payments; each part has its amount or its day added
 * to the key. What the user has hidden stays hidden: the whole hides its parts, a part the whole.
 */
internal fun hides(hidden: String, key: String): Boolean =
    hidden == key || key.startsWith("$hidden|") || hidden.startsWith("$key|")

private fun HistoryEntry.keyOf(party: String): String = "${type.apiValue}|$party|${currency.code.uppercase()}"

private fun HistoryEntry.groupKey(): String =
    keyOf(if (type == TransactionType.TRANSFER) "$sourceId>$destinationId" else partyId ?: simplifyParty(partyName))

/** The key of what [text] says, or null when it says nothing. */
private fun HistoryEntry.textGroupKey(text: String): String? = textKey(text).takeIf { it.isNotEmpty() }?.let { keyOf("text:$it") }

/** Every series in [entries] (sorted by date) as of [asOf], also those that have ended when every day is known. */
internal fun findSeries(entries: List<HistoryEntry>, asOf: LocalDate): List<PaymentSeries> {
    val (incomes, payments) = entries
        .filter { !it.date.isAfter(asOf) && it.type in SERIES_TYPES }
        .partition { it.type == TransactionType.DEPOSIT }
    return findIncomes(incomes, asOf) + findPayments(payments.filter { it.hasParty }, asOf)
}

/** Payments twice a month stay so many days around their two days, those every two weeks move through the month. */
private const val DAY_MOVES = 3L

/**
 * This series, or two monthly ones when it only looks like one every two weeks: two contracts or two wages for much the same
 * price half a month apart. Each comes at least three times. Its key always has the amount before the day, as it would when
 * something else is bought there: what the user has hidden stays hidden then.
 */
internal fun PaymentSeries.byDay(asOf: LocalDate): List<PaymentSeries> {
    // Twice a month takes longer, also in February, when the days of two months are the same.
    val everyTwoWeeks = SeriesFrequency.BIWEEKLY.days * (payments.size - 1)
    if (frequency != SeriesFrequency.BIWEEKLY || ChronoUnit.DAYS.between(payments.first().date, last.date) <= everyTwoWeeks + 2) return listOf(this)
    fun isOn(entry: HistoryEntry, day: Int) = daysApart(nominalMonth(entry.date, day).atDayClamped(day), entry.date) <= DAY_MOVES
    val one = typicalDay(payments.map { it.date })
    val (first, others) = payments.partition { isOn(it, one) }
    if (first.size < SeriesFrequency.MONTHLY.atLeast || others.size < SeriesFrequency.MONTHLY.atLeast) return listOf(this)
    val other = typicalDay(others.map { it.date })
    if (!others.all { isOn(it, other) }) return listOf(this)
    val isWholeParty = key.count { it == '|' } == 2
    return listOf(first to one, others to other).map { (half, day) ->
        series("${if (isWholeParty) withAmount(key, half) else key}|$day", half, asOf, SeriesFrequency.MONTHLY, day)
    }
}

/** This series as far as the days are known: what nobody has entered yet is no end. */
internal fun PaymentSeries.asKnownBy(knownUntil: KnownUntil): PaymentSeries =
    if (active || knownUntil.isPast(last.ownAccountId, lastChance)) this else copy(active = true)

// ---- Withdrawals and transfers ----

private fun findPayments(entries: List<HistoryEntry>, asOf: LocalDate): List<PaymentSeries> {
    val result = ArrayList<PaymentSeries>()
    val numbered = LinkedHashMap<String, MutableList<HistoryEntry>>()
    for ((key, payments) in entries.groupBy { it.groupKey() }) {
        val found = paymentSeries(key, payments, asOf)
        result += found
        // Some merchants put a number into their name ("SPOTIFY P1234"), so every payment has another one.
        val first = payments.first()
        val name = first.partyName.orEmpty()
        if (found.isEmpty() && first.type == TransactionType.WITHDRAWAL && NUMBERS.containsMatchIn(name)) {
            first.textGroupKey(name)?.let { numbered.getOrPut(it) { ArrayList() } += payments }
        }
    }
    numbered.flatMapTo(result) { (key, payments) -> paymentSeries(key, payments.sortedBy { it.date }, asOf) }
    return result
}

/** The series of one party: all its payments, else those with one price among them. */
private fun paymentSeries(key: String, payments: List<HistoryEntry>, asOf: LocalDate): List<PaymentSeries> {
    seriesOf(key, payments, asOf)?.let { return listOf(it) }
    // Two services of one merchant, a fixed payment among other purchases there, or one that came late once.
    val found = amountClusters(payments).mapNotNull { cluster ->
        val name = withAmount(key, cluster)
        // In a shop visited every week some prices repeat by chance: they have to be a good part of what is paid there.
        val meanwhile = payments.count { !it.date.isBefore(cluster.first().date) && !it.date.isAfter(cluster.last().date) }
        if (cluster.size < MIN_CHANGING || cluster.size * 4 < meanwhile) return@mapNotNull null
        seriesOf(name, cluster, asOf) ?: onceAMonth(cluster, LATE_AT_LEAST, LATE_DAYS_OFF, SAME_PRICE)
            ?.takeIf { it.payments.size == cluster.size }
            ?.let { series(name, it.payments, asOf, SeriesFrequency.MONTHLY, it.day) }
    }
    return joinPrices(found, payments, asOf)
}

/** [payments] by amount: each cluster holds the amounts at most 2 % above its smallest one, sorted by date. */
private fun amountClusters(payments: List<HistoryEntry>): List<List<HistoryEntry>> {
    val clusters = ArrayList<MutableList<HistoryEntry>>()
    for (payment in payments.sortedBy { it.amount }) {
        val cluster = clusters.lastOrNull()
        if (cluster != null && samePrice(cluster.first().amount, payment.amount)) cluster += payment else clusters += mutableListOf(payment)
    }
    return clusters.map { cluster -> cluster.sortedBy { it.date } }
}

private fun BigDecimal.wholeUnits(): String = setScale(0, RoundingMode.DOWN).toPlainString()

/**
 * A series that goes on for another price: the payments nearest to its next dates, whatever they cost from half to twice
 * as much. A service of a merchant with several of them gets dearer without its old price ending and a new one starting.
 */
private fun joinPrices(found: List<PaymentSeries>, payments: List<HistoryEntry>, asOf: LocalDate): List<PaymentSeries> {
    val used = HashSet<String>()
    val result = ArrayList<PaymentSeries>()
    for (series in found.sortedBy { it.payments.first().date }) {
        if (series.payments.all { it.journalId in used }) continue
        val own = series.payments.mapTo(HashSet()) { it.journalId }
        // What another service has been paid for all along is no new price of this one.
        val beside = found.filter { it !== series && it.payments.first().date.isBefore(series.last.date) }.flatMapTo(HashSet()) { one -> one.payments.map { it.journalId } }
        val others = payments.filter { it.journalId !in own && it.journalId !in used && it.journalId !in beside }
        var joined = series
        while (true) {
            val last = joined.last
            val next = others
                .filter { it.date.isAfter(last.date) && daysApart(it.date, joined.next) <= NEW_PRICE_DAYS }
                .filter { it.amount * BigDecimal(2) >= last.amount && it.amount <= last.amount * BigDecimal(2) }
                .minByOrNull { daysApart(it.date, joined.next) } ?: break
            joined = series(series.key, joined.payments + next, asOf, series.frequency, series.typicalDay)
        }
        joined.payments.mapTo(used) { it.journalId }
        result += joined
    }
    return result
}

private fun daysApart(a: LocalDate, b: LocalDate): Long = abs(ChronoUnit.DAYS.between(a, b))

// ---- Incomes ----

/** The incomes among [deposits]: of one payer first, then of the same description from several. */
private fun findIncomes(deposits: List<HistoryEntry>, asOf: LocalDate): List<PaymentSeries> {
    val groups = LinkedHashMap<String, MutableList<HistoryEntry>>()
    for (entry in deposits) {
        val key = if (entry.hasParty) entry.groupKey() else entry.textGroupKey(entry.description)
        if (key != null) groups.getOrPut(key) { ArrayList() } += entry
    }
    val result = groups.flatMap { (key, payments) -> incomeSeries(key, payments, asOf) }
    val taken = result.flatMapTo(HashSet()) { series -> series.payments.map { it.journalId } }
    val rest = LinkedHashMap<String, MutableList<HistoryEntry>>()
    for (entry in groups.values.flatten()) {
        if (entry.journalId in taken) continue
        entry.textGroupKey(entry.description)?.takeIf { it !in groups }?.let { rest.getOrPut(it) { ArrayList() } += entry }
    }
    return result + rest.flatMap { (key, payments) -> incomeSeries(key, payments.sortedBy { it.date }, asOf) }
}

/**
 * The incomes of one payer: all its payments, else each kind of them (a salary, an allowance, a bonus) on its own. They
 * have to explain most of what the payer sends, else its months do, else it counts only on average.
 */
private fun incomeSeries(key: String, payments: List<HistoryEntry>, asOf: LocalDate): List<PaymentSeries> {
    val series = incomeSeriesOf(key, payments, asOf).ifEmpty {
        val kinds = ArrayList<MutableList<HistoryEntry>>()
        for (payment in payments.sortedBy { it.amount }) {
            val last = kinds.lastOrNull()?.last()
            if (last != null && payment.amount <= last.amount * INCOME_STEP) kinds.last() += payment else kinds += mutableListOf(payment)
        }
        kinds.flatMap { kind ->
            val sorted = kind.sortedBy { it.date }
            incomeSeriesOf("$key|${sorted.first().amount.wholeUnits()}", sorted, asOf)
        }
    }
    val explained = series.flatMap { it.payments }.total()
    if (explained >= payments.total() * INCOME_EXPLAINED) return series
    return listOfNotNull(incomeByMonths(key, payments, asOf))
}

internal fun List<HistoryEntry>.total(): BigDecimal = fold(BigDecimal.ZERO) { sum, entry -> sum + entry.amount }

/** Every monthly income in [payments]: after the first one the rest is tried again (an advance and the rest of a salary). */
private fun incomeSeriesOf(key: String, payments: List<HistoryEntry>, asOf: LocalDate): List<PaymentSeries> {
    seriesOf(key, payments, asOf)?.let { return listOf(it) }
    val result = ArrayList<PaymentSeries>()
    var rest = payments
    while (true) {
        val month = onceAMonth(rest, atLeast = 3, INCOME_DAYS_OFF, INCOME_SPREAD) ?: break
        result += series(if (result.isEmpty()) key else "$key|${month.day}", month.payments, asOf, SeriesFrequency.MONTHLY, month.day)
        val used = month.payments.mapTo(HashSet()) { it.journalId }
        rest = rest.filter { it.journalId !in used }
    }
    if (result.isEmpty() && isNewIncome(payments)) {
        result += series(key, payments, asOf, SeriesFrequency.MONTHLY, typicalDay(payments.map { it.date }))
    }
    return result
}

/** Two payments are an income too when they are about a month apart and much the same: the user has just started. */
private fun isNewIncome(payments: List<HistoryEntry>): Boolean {
    if (payments.size != 2) return false
    val (less, more) = payments.map { it.amount }.sorted()
    return ChronoUnit.DAYS.between(payments[0].date, payments[1].date).toInt() in NEW_INCOME_GAP && more <= less * INCOME_STEP
}

/**
 * What a payer sends in a month, whatever the amount and the day: invoices of one client. Null when the payer skips more
 * than a quarter of the last months, has paid in one only, or pays several times in them on any day (that has no day).
 */
private fun incomeByMonths(key: String, payments: List<HistoryEntry>, asOf: LocalDate): PaymentSeries? {
    if (payments.size < 2) return null
    val last = YearMonth.from(payments.last().date)
    val span = (ChronoUnit.MONTHS.between(YearMonth.from(payments.first().date), last) + 1).coerceAtMost(INCOME_MONTHS.toLong()).toInt()
    val inMonth = (span - 1 downTo 0).map { back -> payments.filter { YearMonth.from(it.date) == last.minusMonths(back.toLong()) } }
    val paid = inMonth.filter { it.isNotEmpty() }
    if (paid.size < 2 || paid.size * 4 < span * 3 || paid.sumOf { it.size } > paid.size * INCOME_ONCE) return null
    var sums = inMonth.map { it.total() }
    // The running month may still get the rest.
    if (span > 2 && last == YearMonth.from(asOf) && sums.last() < sums.dropLast(1).lowerMedian()) sums = sums.dropLast(1)
    if (sums.size == 2 && sums.max() > sums.min() * NEW_INCOME_STEP) return null
    val day = paid.map { month -> month.maxBy { it.amount }.date.dayOfMonth }.lowerMedian()
    val series = series(key, payments, asOf, SeriesFrequency.MONTHLY, day)
    // The payment of the last month is there: the next one is due a month later, wherever in the month it came.
    val next = last.plusMonths(1).atDayClamped(day)
    return series.copy(
        next = next,
        expected = sums.lowerMedian(),
        deviation = sums.deviation(),
        priceChange = null,
        active = !asOf.isAfter(next.plusDays(SeriesFrequency.MONTHLY.grace)),
    )
}

/** Sample standard deviation. */
internal fun List<BigDecimal>.deviation(): Double {
    if (size < 2) return 0.0
    val mean = fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(size), MathContext.DECIMAL64)
    return sqrt(sumOf { value -> (value - mean).toDouble().let { it * it } } / (size - 1))
}

/** How much [amounts] usually differ: not at all while the last two are one price or after a [change] of it. */
internal fun usualDeviation(amounts: List<BigDecimal>, change: PriceChange?): Double =
    if (change != null || amounts.size < 2 || samePrice(amounts[amounts.size - 2], amounts.last())) 0.0 else amounts.takeLast(6).deviation()

/** One payment of every month and the [day] they are nearest to. */
private class OnceAMonth(val payments: List<HistoryEntry>, val day: Int)

/**
 * The payments of [payments] that come once a month but not on time: at most one a month (the most usual amount), at most
 * [daysOff] days from one day of the month and [spread] from the usual amount, in three of four months at least. Null when
 * there are fewer than [atLeast] such months. Employers pay early before Christmas, late after a holiday and send bonuses
 * in between, so the gaps say little.
 */
private fun onceAMonth(payments: List<HistoryEntry>, atLeast: Int, daysOff: Long, spread: BigDecimal): OnceAMonth? {
    if (payments.size < atLeast) return null
    val median = payments.map { it.amount }.lowerMedian()
    val usual = payments.filter { (it.amount - median).abs() <= median * spread }
    var best: OnceAMonth? = null
    var bestScore = 0.0
    for (day in 1..31) {
        val months = TreeMap<YearMonth, HistoryEntry>()
        for (entry in usual) {
            val month = nominalMonth(entry.date, day)
            if (daysApart(month.atDayClamped(day), entry.date) > daysOff) continue
            val other = months[month]
            if (other == null || (entry.amount - median).abs() < (other.amount - median).abs()) months[month] = entry
        }
        if (months.size < atLeast) continue
        val span = ChronoUnit.MONTHS.between(months.firstKey(), months.lastKey()) + 1
        if (months.size * 4 < span * 3) continue
        // More months first, then the day they are nearest to.
        val score = months.entries.sumOf { (month, entry) -> daysApart(month.atDayClamped(day), entry.date) }.toDouble() / months.size - months.size * 100
        if (best == null || score < bestScore) {
            best = OnceAMonth(months.values.toList(), day)
            bestScore = score
        }
    }
    return best
}

// ---- One series ----

/** [payments] (sorted by date) as one series, or null when they do not repeat regularly. */
private fun seriesOf(key: String, payments: List<HistoryEntry>, asOf: LocalDate): PaymentSeries? {
    val frequency = frequencyOf(payments) ?: return null
    return series(key, payments, asOf, frequency, if (frequency.months > 0) typicalDay(payments.map { it.date }) else null)
}

private fun frequencyOf(payments: List<HistoryEntry>): SeriesFrequency? {
    if (payments.size < 2) return null
    val gaps = payments.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date, b.date).toInt() }
    if (0 in gaps) return null
    val typicalGap = gaps.lowerMedian()
    val frequency = SeriesFrequency.entries.firstOrNull { typicalGap in it.gaps } ?: return null
    if (payments.size < frequency.atLeast) return null
    val others = gaps.filter { it !in frequency.gaps }
    if (others.size > gaps.size / 4 || others.any { gap -> frequency.missedGaps?.contains(gap) != true }) return null
    return frequency.takeIf { areRegularAmounts(payments.map { it.amount }, it, gaps) }
}

/** The series of [payments] known to come with [frequency], on [typicalDay] of the month unless it is weekly. */
private fun series(key: String, payments: List<HistoryEntry>, asOf: LocalDate, frequency: SeriesFrequency, typicalDay: Int?): PaymentSeries {
    val last = payments.last().date
    val next = if (typicalDay == null) {
        last.plusDays(frequency.days)
    } else {
        nominalMonth(last, typicalDay).plusMonths(frequency.months).atDayClamped(typicalDay)
    }
    val change = priceChange(payments, BigDecimal(frequency.perYear), asOf)
    // One quite different income after a steady one has a bonus in it, or a part is missing. It is a new wage when it comes again.
    if (change != null && payments.last().type == TransactionType.DEPOSIT && change.sinceJournalId == payments.last().journalId &&
        change.difference.abs() > change.old * MOVING_PRICE
    ) {
        val usual = payments.dropLast(1)
        return series(key, usual, usual.last().date, frequency, typicalDay).copy(payments = payments, next = next, active = !asOf.isAfter(next.plusDays(frequency.grace)))
    }
    return PaymentSeries(
        key = key,
        type = payments.last().type,
        frequency = frequency,
        payments = payments,
        expected = expectedAmount(payments, change),
        next = next,
        typicalDay = typicalDay,
        active = !asOf.isAfter(next.plusDays(frequency.grace)),
        priceChange = change,
        deviation = usualDeviation(payments.map { it.amount }, change),
    )
}

private fun areRegularAmounts(amounts: List<BigDecimal>, frequency: SeriesFrequency, gaps: List<Int>): Boolean {
    // Two purchases a year apart: only nearly on the same day and for a similar price.
    if (frequency == SeriesFrequency.YEARLY && amounts.size == 2) {
        return gaps.single() in YEARLY_PAIR && (amounts[1] - amounts[0]).abs() <= amounts[0] * YEARLY_SPREAD
    }
    val steps = amounts.zipWithNext().count { (earlier, later) -> !samePrice(earlier, later) }
    if (steps == 0) return true
    // Three purchases a month apart happen by chance; without one price it takes more of them.
    if (amounts.size < MIN_CHANGING && frequency != SeriesFrequency.QUARTERLY && frequency != SeriesFrequency.HALF_YEAR) return false
    // One price and then another one, by however much.
    if (steps == 1) return true
    val median = amounts.lowerMedian()
    return when (frequency) {
        // Otherwise a weekly shopping trip would pass.
        SeriesFrequency.WEEKLY, SeriesFrequency.BIWEEKLY -> amounts.max() - amounts.min() <= median * STEADY_SPREAD
        else -> amounts.count { (it - median).abs() <= median * CLOSE_TO_MEDIAN } * 4 >= amounts.size * 3
    }
}

/** The most frequent day of the month; of equally frequent ones the one used last. */
private fun typicalDay(dates: List<LocalDate>): Int = dates
    .groupBy { it.dayOfMonth }
    .maxWith(compareBy({ it.value.size }, { it.value.last() }))
    .key

/** The month whose [day] is nearest to [date] (a payment for the 31st may come on the 1st); the earlier one of two. */
private fun nominalMonth(date: LocalDate, day: Int): YearMonth {
    val month = YearMonth.from(date)
    return listOf(month.minusMonths(1), month, month.plusMonths(1))
        .minBy { abs(ChronoUnit.DAYS.between(it.atDayClamped(day), date)) }
}

private fun HistoryEntry.foreignPrice(): Pair<BigDecimal, Currency>? {
    val amount = foreignAmount?.takeIf { it.signum() > 0 } ?: return null
    return foreignCurrency?.let { amount to it }
}

/** The last amount when the price is steady or has just changed, else the usual one. */
internal fun expectedAmount(payments: List<HistoryEntry>, change: PriceChange?): BigDecimal {
    val last = payments.last()
    val before = payments.getOrNull(payments.size - 2)
    if (before == null || change != null || samePrice(before.amount, last.amount)) return last.amount
    // Those from before something else began to come with the payment every time say nothing about it.
    val since = payments.takeLastWhile { it.splits.size >= last.splits.size }.takeIf { it.size > 1 } ?: payments
    return since.takeLast(6).map { it.amount }.lowerMedian()
}

/**
 * The new price of [payments] (sorted by date) when a steady price changed in the last 90 days. What is paid at most
 * once a year needs only one payment with the old price. Prices in a foreign currency are compared in it: a moving
 * exchange rate is no new price.
 */
internal fun priceChange(payments: List<HistoryEntry>, perYear: BigDecimal, asOf: LocalDate): PriceChange? {
    val foreign = payments.lastOrNull()?.foreignPrice()?.second
    val abroad = foreign?.let { currency -> payments.map { entry -> entry.foreignPrice()?.takeIf { it.second.sameAs(currency) }?.first } }
    // Only when the last three have it: older ones may come from an import without the foreign amount.
    val known = abroad?.takeLastWhile { it != null }?.filterNotNull().orEmpty()
    val inForeign = known.size >= minOf(payments.size, 3)
    val compared = if (inForeign) payments.takeLast(known.size) else payments
    val prices = if (inForeign) known else payments.map { it.amount }
    val last = prices.lastOrNull() ?: return null
    val old = prices.indexOfLast { !samePrice(it, last) }
    if (old < 0) return null
    val steady = perYear <= BigDecimal.ONE || (old > 0 && samePrice(prices[old - 1], prices[old]))
    val first = compared[old + 1]
    if (!steady || first.date.isBefore(asOf.minusDays(PRICE_CHANGE_DAYS))) return null
    return PriceChange(
        old = prices[old],
        new = last,
        since = first.date,
        perYear = (last - prices[old]) * perYear,
        sinceJournalId = first.journalId,
        foreignCurrency = foreign.takeIf { inForeign },
        moving = old > 0 && prices[old - 1].compareTo(prices[old]) != 0 && (last - prices[old]).abs() <= prices[old] * MOVING_PRICE,
    )
}
