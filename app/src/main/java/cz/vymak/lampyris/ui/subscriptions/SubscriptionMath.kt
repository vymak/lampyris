package cz.vymak.lampyris.ui.subscriptions

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.format.nameCollator
import cz.vymak.lampyris.ui.regular.isRunning
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Collator
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * Pure logic of the subscriptions screen (no Android), unit-testable.
 *
 * Firefly III semantics (docs/API_NOTES.md, section 6): `pay_dates` are the expected dates in the period that lie
 * strictly AFTER the last paid date in the period; `paid_dates` are the matched transactions in the period. The ledger
 * of the demo and of the offline mode does the same (DemoLedger.toDomain). A payment a few days before or after the
 * period settles a date in it too, so the subscriptions are loaded for a wider range ([settlingRange]) and what is not
 * paid yet comes from their own dates ([openDates]).
 */

/** Payment state of a subscription in the selected period. */
enum class SubscriptionStatus {
    /** Paid in the period, or around it for a date in it, and nothing else is expected in it. */
    PAID,

    /** A payment is still expected in the period (today or later). */
    EXPECTED,

    /** An expected payment date before today has no payment. */
    OVERDUE,

    /** Nothing is expected or paid in the period (e.g. a yearly subscription in another month). */
    NOT_DUE,

    /** The subscription is switched off in Firefly III. */
    INACTIVE,
}

/** A subscription prepared for one period. */
@Immutable
data class SubscriptionItem(
    val subscription: Subscription,
    /** What a payment not made yet counts for in the totals ([expectedPayment]). */
    val averageAmount: BigDecimal,
    val status: SubscriptionStatus,
    /** Payments matched in the period, oldest first. */
    val paidDates: List<PaidDate>,
    /** Payments made before or after the period for a date in it, oldest first. They count in the totals of their own period. */
    val paidAround: List<PaidDate>,
    /** Expected payment dates in the period that are not paid yet, oldest first. */
    val unpaidDates: List<LocalDate>,
    /** How many of [unpaidDates] lie before today. */
    val overdueCount: Int,
    /** The date shown in the row: the first unpaid date, else the next expected payment. */
    val nextDate: LocalDate?,
    /** Average amount normalised to one month; null for inactive, ended or unknown-frequency subscriptions. */
    val monthlyCost: BigDecimal?,
) {
    val id: String get() = subscription.id
    val hasRange: Boolean get() = subscription.amountMin.compareTo(subscription.amountMax) != 0
}

/** Totals of the active subscriptions in one currency. */
@Immutable
data class SubscriptionsSummary(
    val currency: Currency,
    /** Paid plus still expected in the period. */
    val expected: BigDecimal,
    /** What the payments really cost. */
    val paid: BigDecimal,
    /** What they are expected to cost. */
    val remaining: BigDecimal,
    /** Normalised monthly cost of all active subscriptions, independent of the period. */
    val monthlyTotal: BigDecimal,
    val overdueCount: Int,
    val activeCount: Int,
) {
    /** Paid / expected in 0..1, or null when nothing is expected. */
    val paidFraction: Float?
        get() = if (expected.signum() > 0) {
            (paid.toDouble() / expected.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }
}

@Immutable
data class SubscriptionsData(
    val period: Period,
    val today: LocalDate,
    /** Active subscriptions sorted by the next expected date (overdue first). */
    val active: List<SubscriptionItem>,
    /** Inactive subscriptions sorted by name. */
    val inactive: List<SubscriptionItem>,
    /** One entry per currency of the active subscriptions; the primary currency (if used) first. */
    val summaries: List<SubscriptionsSummary>,
)

private const val MAX_STEPS = 10_000

/** (min + max) / 2 with two extra decimals (rounded only when displayed). */
internal fun Subscription.averageAmount(): BigDecimal {
    val scale = currency.decimals.coerceIn(0, 8) + 2
    return amountMin.add(amountMax).divide(BigDecimal(2), scale, RoundingMode.HALF_UP)
}

/**
 * What a payment nobody has made yet will cost: the average, or as much as the last known one when that came as several
 * parts of one transaction. The rule looks at every part by itself, so the range may be the one of a part.
 */
internal fun Subscription.expectedPayment(): BigDecimal {
    val group = paidDates.maxByOrNull { it.date }?.transactionGroupId ?: return averageAmount()
    val parts = paidDates.filter { it.transactionGroupId == group }
    val known = parts.mapNotNull { part -> part.amount?.takeIf { it.currency.code == currency.code }?.amount }
    val total = known.fold(BigDecimal.ZERO, BigDecimal::add)
    return if (parts.size > 1 && known.size == parts.size && total > amountMax) total else averageAmount()
}

/** Calendar unit and its multiple for one step of [frequency] without skip; null for an unknown frequency. */
internal fun frequencyStep(frequency: String): Pair<ChronoUnit, Long>? = when (frequency.trim().lowercase()) {
    "daily" -> ChronoUnit.DAYS to 1L
    "weekly" -> ChronoUnit.WEEKS to 1L
    "monthly" -> ChronoUnit.MONTHS to 1L
    "quarterly" -> ChronoUnit.MONTHS to 3L
    "half-year", "half_year", "halfyear" -> ChronoUnit.MONTHS to 6L
    "yearly" -> ChronoUnit.YEARS to 1L
    else -> null
}

/**
 * Expected payment dates from the anchor [Subscription.date]: anchor + n × (skip + 1) periods (each counted from the
 * anchor, so the 31st stays at the end of shorter months), first on or after [from] and not after [until] or the
 * end date. Null when the anchor or the frequency is unknown.
 */
internal fun Subscription.occurrences(from: LocalDate, until: LocalDate, limit: Int = MAX_STEPS): List<LocalDate>? {
    val anchor = date ?: return null
    val (unit, multiple) = frequencyStep(repeatFrequency) ?: return null
    val step = multiple * (skip.coerceAtLeast(0) + 1)
    val last = endDate?.let { if (it.isBefore(until)) it else until } ?: until
    val result = ArrayList<LocalDate>()
    if (last.isBefore(from) || last.isBefore(anchor)) return result
    // Jump close to [from] instead of walking from the anchor (daily subscriptions started years ago).
    var index = if (from.isAfter(anchor)) (unit.between(anchor, from) / step - 1).coerceAtLeast(0) else 0L
    var guard = 0
    while (guard++ < MAX_STEPS && result.size < limit) {
        val occurrence = anchor.plus(index * step, unit)
        if (occurrence.isAfter(last)) break
        if (!occurrence.isBefore(from)) result += occurrence
        index++
    }
    return result
}

/**
 * The expected dates in [period] that the payments on [paidDates] belong to: each payment settles the expected date
 * nearest to it (a payment a few days early or late belongs to its own due date; a late payment for the previous
 * period's due date does not settle a date in this period). Null when the dates cannot be computed (unknown anchor
 * or frequency).
 */
internal fun Subscription.settledOccurrences(period: Period, paidDates: List<LocalDate>): Set<LocalDate>? {
    if (date == null) return null
    val (unit, multiple) = frequencyStep(repeatFrequency) ?: return null
    if (paidDates.isEmpty()) return emptySet()
    val step = multiple * (skip.coerceAtLeast(0) + 1)
    val around = occurrences(period.start.minus(step, unit), period.end.plus(step, unit)) ?: return null
    return paidDates
        .mapNotNull { paid -> around.minByOrNull { abs(ChronoUnit.DAYS.between(it, paid)) } }
        .filter { it in period }
        .toSet()
}

/** The first expected payment on or after [from] (respecting the end date), or null. */
internal fun Subscription.nextOccurrence(from: LocalDate): LocalDate? =
    occurrences(from, from.plusYears(40), limit = 1)?.firstOrNull()

/**
 * [average] normalised to one month: weekly × 52 / 12, quarterly / 3, half-year / 6, yearly / 12, daily × 365 / 12,
 * each divided by (skip + 1). Null for an unknown frequency.
 */
internal fun Subscription.monthlyCost(average: BigDecimal = averageAmount()): BigDecimal? {
    val steps = BigDecimal(skip.coerceAtLeast(0) + 1)
    val (perStepNumerator, perStepDenominator) = when (repeatFrequency.trim().lowercase()) {
        "daily" -> BigDecimal(365) to BigDecimal(12)
        "weekly" -> BigDecimal(52) to BigDecimal(12)
        "monthly" -> BigDecimal.ONE to BigDecimal.ONE
        "quarterly" -> BigDecimal.ONE to BigDecimal(3)
        "half-year", "half_year", "halfyear" -> BigDecimal.ONE to BigDecimal(6)
        "yearly" -> BigDecimal.ONE to BigDecimal(12)
        else -> return null
    }
    return average.multiply(perStepNumerator).divide(perStepDenominator.multiply(steps), 8, RoundingMode.HALF_UP)
}

/** Builds the row model of [subscription], loaded for [settlingRange] of [period], for [period]. */
internal fun buildSubscriptionItem(subscription: Subscription, period: Period, today: LocalDate): SubscriptionItem {
    val average = subscription.expectedPayment()
    val paid = subscription.paidDates.filter { it.date in period }.sortedBy { it.date }
    val paidAround = subscription.paymentsAround(period).sortedBy { it.date }
    val active = subscription.active
    val unpaid = subscription.openDates(period)
    val overdue = unpaid.count { it.isBefore(today) }
    val status = when {
        !active -> SubscriptionStatus.INACTIVE
        overdue > 0 -> SubscriptionStatus.OVERDUE
        unpaid.isNotEmpty() -> SubscriptionStatus.EXPECTED
        paid.isNotEmpty() || paidAround.isNotEmpty() -> SubscriptionStatus.PAID
        else -> SubscriptionStatus.NOT_DUE
    }
    val nextDate = when {
        !active -> null
        unpaid.isNotEmpty() -> unpaid.first()
        else -> {
            // Paid: the next payment comes after the period. Otherwise simply the next one from today.
            val from = if (status == SubscriptionStatus.PAID) maxOf(today, period.end.plusDays(1)) else today
            subscription.nextOpenDate(from)
                ?: subscription.nextExpectedMatch?.takeIf { !it.isBefore(from) && subscription.isRunning(it) }
        }
    }
    val ended = subscription.endDate?.isBefore(today) == true
    return SubscriptionItem(
        subscription = subscription,
        averageAmount = average,
        status = status,
        paidDates = paid,
        paidAround = paidAround,
        unpaidDates = unpaid,
        overdueCount = overdue,
        nextDate = nextDate,
        monthlyCost = if (active && !ended) subscription.monthlyCost(average) else null,
    )
}

/** Builds the whole screen model: sorted active and inactive rows and per-currency totals. */
internal fun buildSubscriptionsData(
    subscriptions: List<Subscription>,
    period: Period,
    today: LocalDate,
    primaryCurrency: Currency?,
): SubscriptionsData {
    val collator = nameCollator(Collator.SECONDARY)
    val items = subscriptions.map { buildSubscriptionItem(it, period, today) }
    val active = items
        .filter { it.status != SubscriptionStatus.INACTIVE }
        .sortedWith(
            compareBy<SubscriptionItem> { it.nextDate ?: LocalDate.MAX }
                .thenComparator { a, b -> collator.compare(a.subscription.name, b.subscription.name) },
        )
    val inactive = items
        .filter { it.status == SubscriptionStatus.INACTIVE }
        .sortedWith { a, b -> collator.compare(a.subscription.name, b.subscription.name) }
    return SubscriptionsData(
        period = period,
        today = today,
        active = active,
        inactive = inactive,
        summaries = buildSummaries(active, primaryCurrency),
    )
}

private class SummaryAccumulator(val currency: Currency) {
    var expected: BigDecimal = BigDecimal.ZERO
    var paid: BigDecimal = BigDecimal.ZERO
    var remaining: BigDecimal = BigDecimal.ZERO
    var monthly: BigDecimal = BigDecimal.ZERO
    var overdue = 0
    var count = 0
}

/**
 * What the payments of the period cost, both parts of a split transaction together. The average stands for a payment
 * without an amount in the subscription's currency, once for all parts of its transaction.
 */
private fun SubscriptionItem.paidTotal(): BigDecimal {
    val (known, others) = paidDates.partition { it.amount?.currency?.code == subscription.currency.code }
    val transactions = others.count { it.transactionGroupId == null } + others.mapNotNull { it.transactionGroupId }.distinct().size
    return known.mapNotNull { it.amount?.amount }.fold(averageAmount * BigDecimal(transactions), BigDecimal::add)
}

private fun buildSummaries(active: List<SubscriptionItem>, primaryCurrency: Currency?): List<SubscriptionsSummary> {
    val byCurrency = LinkedHashMap<String, SummaryAccumulator>()
    for (item in active) {
        val currency = item.subscription.currency
        val acc = byCurrency.getOrPut(currency.code) { SummaryAccumulator(currency) }
        val paid = item.paidTotal()
        val remaining = item.averageAmount * BigDecimal(item.unpaidDates.size)
        acc.paid += paid
        acc.remaining += remaining
        acc.expected += paid + remaining
        acc.monthly += item.monthlyCost ?: BigDecimal.ZERO
        acc.overdue += item.overdueCount
        acc.count++
    }
    return byCurrency.values
        .sortedWith(
            compareByDescending<SummaryAccumulator> { it.currency.code == primaryCurrency?.code }
                .thenByDescending { it.count },
        )
        .map {
            SubscriptionsSummary(
                currency = it.currency,
                expected = it.expected,
                paid = it.paid,
                remaining = it.remaining,
                monthlyTotal = it.monthly,
                overdueCount = it.overdue,
                activeCount = it.count,
            )
        }
}

/** Czech frequency text parts: a plain frequency or "every n units" (see [frequencyText]). */
internal sealed interface FrequencyText {
    /** Daily .. yearly without skip; [frequency] is the canonical API value. */
    data class Plain(val frequency: String) : FrequencyText

    data class EveryDays(val count: Int) : FrequencyText
    data class EveryWeeks(val count: Int) : FrequencyText
    data class EveryMonths(val count: Int) : FrequencyText
    data class EveryYears(val count: Int) : FrequencyText

    /** Unknown frequency: show the raw value. */
    data class Raw(val value: String) : FrequencyText
}

/**
 * Describes [frequency] with [skip] in natural units: monthly with skip 1 is "every 2 months", quarterly with skip 1
 * "every 6 months", half-year with skip 1 "yearly", yearly with skip 2 "every 3 years".
 */
internal fun frequencyText(frequency: String, skip: Int): FrequencyText {
    val n = skip.coerceAtLeast(0) + 1
    val (unit, multiple) = frequencyStep(frequency) ?: return FrequencyText.Raw(frequency)
    return when (unit) {
        ChronoUnit.DAYS -> if (n == 1) FrequencyText.Plain("daily") else FrequencyText.EveryDays(n)
        ChronoUnit.WEEKS -> if (n == 1) FrequencyText.Plain("weekly") else FrequencyText.EveryWeeks(n)
        ChronoUnit.YEARS -> if (n == 1) FrequencyText.Plain("yearly") else FrequencyText.EveryYears(n)
        else -> {
            val months = (multiple * n).toInt()
            when {
                months == 1 -> FrequencyText.Plain("monthly")
                months == 3 -> FrequencyText.Plain("quarterly")
                months == 6 -> FrequencyText.Plain("half-year")
                months == 12 -> FrequencyText.Plain("yearly")
                months % 12 == 0 -> FrequencyText.EveryYears(months / 12)
                else -> FrequencyText.EveryMonths(months)
            }
        }
    }
}
