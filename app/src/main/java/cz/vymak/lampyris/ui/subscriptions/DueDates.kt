package cz.vymak.lampyris.ui.subscriptions

import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.regular.isRunning
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/*
 * Which due date a payment of a subscription is for, the same for the subscriptions, the overview, the watch, the cash
 * flow, the notifications and the AI chat (docs/ARCHITECTURE.md, the subscriptions screen). Pure.
 */

/** Payments this long before a range settle its dates or say how long before them the subscription is usually paid. */
private const val BEFORE_DAYS = 140L

/** Payments this long after a range may settle a date in it. */
private const val AFTER_DAYS = 45L

/** Nothing is paid longer ahead than this, however seldom it is due. */
private const val EARLY_DAYS = 92L

/** Payments so many days around another one say what is usual, unless they are for fewer dates than that. */
private const val HABIT_AROUND_DAYS = 100L
private const val HABIT_DATES = 3

/**
 * An invoice due in two weeks is often paid the day it comes. What comes sooner than that is rather late. Not where the
 * dates are farther apart than a month: a quarterly invoice comes a month or six weeks before its date.
 */
private const val USUALLY_EARLY_DAYS = 14L

/**
 * The range to load subscriptions for on [today] when their due dates in [period] matter: payments from around it settle
 * them too, and without those made until today the next date would be one that is paid already.
 */
internal fun settlingRange(period: Period, today: LocalDate): Period =
    Period(minOf(period.start, today).minusDays(BEFORE_DAYS), maxOf(period.end.plusDays(AFTER_DAYS), today))

/**
 * What the subscription (loaded for [settlingRange]) still waits for in [period], oldest first. The dates are its own: the
 * server's pay_dates start only after the last payment it was asked for. As there, what was due before the last paid date
 * in [period] is not waited for.
 */
internal fun Subscription.openDates(period: Period): List<LocalDate> {
    if (!active) return emptyList()
    val dates = occurrences(period.start, period.end)
        ?: return payDates.distinct().sorted().filter { due ->
            due in period && isRunning(due) && paidDates.none { it.date in period && !it.date.isBefore(due) }
        }
    val settled = dueDates().values.toSet()
    return dates.drop(dates.indexOfLast { it in settled } + 1)
}

/** Payments made before or after [period] for a date in it, such as the rent for the 1st sent on the 30th. */
internal fun Subscription.paymentsAround(period: Period): List<PaidDate> {
    val dues = dueDates()
    return paidDates.filter { it.date !in period && dues[it.date]?.let { due -> due in period } == true }
}

/** The first date from [from] on that no loaded payment settles; null when nothing comes any more or it is not known. */
internal fun Subscription.nextOpenDate(from: LocalDate): LocalDate? {
    if (!active) return null
    val settled = dueDates().values.toSet()
    return generateSequence(nextOccurrence(from)) { nextOccurrence(it.plusDays(1)) }.firstOrNull { it !in settled }
}

private class NearDate(val day: LocalDate, val due: LocalDate) {
    val ahead: Long = ChronoUnit.DAYS.between(day, due)
}

/**
 * The due date each payment is for, by the day it was made: the last one until then, or the next one when that is at most a
 * quarter of the time between two dates away (a week of a month, two days of a week). What comes sooner is late or the
 * second half of a payment and must not settle a date nobody has paid yet, unless the subscription is usually paid about so
 * long before its date or every date until then has had its payment (of what is due less often than every month the last
 * one: older ones may not be loaded). Null for a payment from before the first date.
 *
 * Always paid 11 days before the date and always 19 days after it look the same. It is taken for the former: an invoice is
 * often paid when it comes, and calling a paid date overdue does more harm than calling one paid too soon.
 */
private fun Subscription.dueDates(): Map<LocalDate, LocalDate?> {
    val (unit, multiple) = frequencyStep(repeatFrequency) ?: return emptyMap()
    val step = multiple * (skip.coerceAtLeast(0) + 1)
    val days = paidDates.map { it.date }.distinct().sorted()
    // After the end only the last date is left to pay for.
    fun paidFor(day: LocalDate): LocalDate = endDate?.let { minOf(it, day) } ?: day
    val around = days.map(::paidFor).distinct().associateWith { occurrences(it.minus(step, unit), it.plus(step, unit)).orEmpty() }

    /** The payments nearest to each date, the closest first. */
    val nearest = days.mapNotNull { day ->
        around.getValue(paidFor(day)).minByOrNull { abs(ChronoUnit.DAYS.between(it, paidFor(day))) }?.let { NearDate(day, it) }
    }.groupBy { it.due }.mapValues { (_, near) -> near.sortedBy { abs(it.ahead) } }
    // One payment for each date: the second half of a payment is no habit.
    val ones = nearest.values.map { it.first() }

    fun usuallyAhead(day: LocalDate, soon: Long): Long? {
        val near = ones.filter { abs(ChronoUnit.DAYS.between(it.day, day)) <= HABIT_AROUND_DAYS }.sortedByDescending { it.ahead }
        // A new subscription has only two: both paid long before, and the one for its first date cannot be late.
        val isNew = near.size == 2 && near.any { it.due == date } && near[1].ahead > soon
        val usual = if (isNew || near.size >= HABIT_DATES) near[near.size / 2].ahead else 0
        return usual.takeIf { it in 1..USUALLY_EARLY_DAYS }
    }

    fun isPaidUntil(last: LocalDate, isRare: Boolean): Boolean {
        val dates = if (isRare) listOf(last) else occurrences(last.minusDays(HABIT_AROUND_DAYS), last).orEmpty()
        return (isRare || dates.size >= HABIT_DATES) && dates.all { nearest[it]?.size == 1 }
    }

    fun isAhead(day: LocalDate, last: LocalDate?, next: LocalDate): Boolean {
        val ahead = ChronoUnit.DAYS.between(paidFor(day), next)
        val between = ChronoUnit.DAYS.between(next.minus(step, unit), next)
        val soon = (between / 4.0).roundToLong().coerceAtMost(EARLY_DAYS)
        if (ahead <= soon) return true
        // Before the first date there is none it could be late for.
        if (last == null) return ahead * 2 <= between && ahead <= EARLY_DAYS
        val isRare = between > 31
        val usual = usuallyAhead(day, soon)
        if (usual != null && abs(ahead - usual) <= (between / 7.0).roundToLong()) return true
        return ahead * 2 < between && ahead <= (if (isRare) EARLY_DAYS else USUALLY_EARLY_DAYS) && isPaidUntil(last, isRare)
    }

    return days.associateWith { day ->
        val dates = around.getValue(paidFor(day))
        val last = dates.lastOrNull { !it.isAfter(paidFor(day)) }
        dates.firstOrNull { it.isAfter(paidFor(day)) }?.takeIf { isAhead(day, last, it) } ?: last
    }
}
