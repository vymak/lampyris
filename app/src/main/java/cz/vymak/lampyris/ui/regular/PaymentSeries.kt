package cz.vymak.lampyris.ui.regular

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.matching.simplifyParty
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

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
    /** False once a payment did not come in time: the series has ended. */
    val active: Boolean,
    val priceChange: PriceChange?,
) {
    val last: HistoryEntry get() = payments.last()
    val party: String get() = last.partyName.orEmpty()
    val currency: Currency get() = last.currency
    val yearlyCost: BigDecimal get() = expected * BigDecimal(frequency.perYear)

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

/** How long a new price is news. */
private const val PRICE_CHANGE_DAYS = 90L

/** Of an even count the lower one. */
private fun <T : Comparable<T>> List<T>.lowerMedian(): T = sorted()[(size - 1) / 2]

/** Whether [later] is the price [earlier] was (at most 2 % off). */
private fun samePrice(earlier: BigDecimal, later: BigDecimal): Boolean =
    (later - earlier).abs() <= earlier * SAME_PRICE

private val SERIES_TYPES = setOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)

/** Every series in [entries] (sorted by date) as of [asOf], also those that have ended. */
internal fun findSeries(entries: List<HistoryEntry>, asOf: LocalDate): List<PaymentSeries> = entries
    .filter { !it.date.isAfter(asOf) && it.hasParty && it.type in SERIES_TYPES }
    .groupBy { it.groupKey() }
    .flatMap { (key, payments) ->
        val whole = seriesOf(key, payments, asOf)
        if (whole != null) {
            listOf(whole)
        } else {
            amountClusters(payments).mapNotNull { cluster ->
                val smallest = cluster.first().amount.setScale(0, RoundingMode.DOWN).toPlainString()
                seriesOf("$key|$smallest", cluster.sortedBy { it.date }, asOf)
            }
        }
    }

private fun HistoryEntry.groupKey(): String {
    val party = if (type == TransactionType.TRANSFER) "$sourceId>$destinationId" else partyId ?: simplifyParty(partyName)
    return "${type.apiValue}|$party|${currency.code.uppercase()}"
}

/** [payments] by amount: each cluster holds the amounts at most 2 % above its smallest one, which comes first. */
private fun amountClusters(payments: List<HistoryEntry>): List<List<HistoryEntry>> {
    val clusters = ArrayList<MutableList<HistoryEntry>>()
    for (payment in payments.sortedBy { it.amount }) {
        val cluster = clusters.lastOrNull()
        if (cluster != null && samePrice(cluster.first().amount, payment.amount)) cluster += payment else clusters += mutableListOf(payment)
    }
    return clusters
}

/** [payments] (sorted by date) as one series, or null when they do not repeat regularly. */
private fun seriesOf(key: String, payments: List<HistoryEntry>, asOf: LocalDate): PaymentSeries? {
    if (payments.size < 2) return null
    val gaps = payments.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date, b.date).toInt() }
    if (0 in gaps) return null
    val typicalGap = gaps.lowerMedian()
    val frequency = SeriesFrequency.entries.firstOrNull { typicalGap in it.gaps } ?: return null
    if (payments.size < frequency.atLeast) return null
    val others = gaps.filter { it !in frequency.gaps }
    if (others.size > gaps.size / 4 || others.any { gap -> frequency.missedGaps?.contains(gap) != true }) return null
    val amounts = payments.map { it.amount }
    if (!areRegularAmounts(amounts, frequency)) return null

    val last = payments.last().date
    val typicalDay = if (frequency.months > 0) typicalDay(payments.map { it.date }) else null
    val next = if (typicalDay == null) {
        last.plusDays(frequency.days)
    } else {
        nominalMonth(last, typicalDay).plusMonths(frequency.months).atDayClamped(typicalDay)
    }
    val change = priceChange(payments, BigDecimal(frequency.perYear), asOf)
    return PaymentSeries(
        key = key,
        type = payments.last().type,
        frequency = frequency,
        payments = payments,
        expected = expectedAmount(amounts, change),
        next = next,
        typicalDay = typicalDay,
        active = !asOf.isAfter(next.plusDays(frequency.grace)),
        priceChange = change,
    )
}

private fun areRegularAmounts(amounts: List<BigDecimal>, frequency: SeriesFrequency): Boolean {
    if (frequency == SeriesFrequency.YEARLY && amounts.size == 2) {
        return (amounts[1] - amounts[0]).abs() <= amounts[0] * CLOSE_TO_MEDIAN
    }
    // One steady price, or one that changed once, by however much.
    if (amounts.zipWithNext().count { (earlier, later) -> !samePrice(earlier, later) } <= 1) return true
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

/** The last amount when the price is steady or has just changed, else the usual one. */
internal fun expectedAmount(amounts: List<BigDecimal>, change: PriceChange?): BigDecimal {
    val last = amounts.last()
    val before = amounts.getOrNull(amounts.size - 2)
    return if (before == null || change != null || samePrice(before, last)) last else amounts.takeLast(6).lowerMedian()
}

/**
 * The new price of [payments] (sorted by date) when a steady price changed in the last 90 days. What is paid at most
 * once a year needs only one payment with the old price.
 */
internal fun priceChange(payments: List<HistoryEntry>, perYear: BigDecimal, asOf: LocalDate): PriceChange? {
    val last = payments.lastOrNull()?.amount ?: return null
    val old = payments.indexOfLast { !samePrice(it.amount, last) }
    if (old < 0) return null
    val oldPrice = payments[old].amount
    val steady = perYear <= BigDecimal.ONE || (old > 0 && samePrice(payments[old - 1].amount, oldPrice))
    val since = payments[old + 1].date
    if (!steady || since.isBefore(asOf.minusDays(PRICE_CHANGE_DAYS))) return null
    return PriceChange(old = oldPrice, new = last, since = since, perYear = (last - oldPrice) * perYear)
}
