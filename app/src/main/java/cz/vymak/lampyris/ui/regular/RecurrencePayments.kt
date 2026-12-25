package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.matching.isCashAccountName
import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceTransaction
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.recurrence.RepetitionRule
import cz.vymak.lampyris.domain.recurrence.scheduleDates
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.amountIn
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.recurrences.isFinished
import cz.vymak.lampyris.ui.recurrences.rule
import cz.vymak.lampyris.ui.recurrences.upcomingOccurrences
import cz.vymak.lampyris.ui.subscriptions.averageAmount
import cz.vymak.lampyris.ui.subscriptions.occurrences
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil

/*
 * Which payments a recurring transaction makes, and which subscription or found series is the same payment. The payee alone
 * says little: a landlord gets the rent and the energy, a bank a loan and an insurance. Pure; the rules are in
 * docs/OUTLOOK_NOTES.md, section 2.3.
 */

/** Two descriptions of one payment are due at most so many days apart. */
internal const val SAME_DAY = 5L

/** Those further apart are still one payment when the price and the day together differ at most this much of a month. */
internal const val LOOSE_FIT = 0.55
internal const val DAYS_IN_MONTH = 31.0

/** Distances of prices: one nobody can compare, and what is still the same one. */
internal const val UNKNOWN_PRICE = 0.05
internal const val SAME_PRICE_DISTANCE = 0.02

/** As often: a recurring transaction that skips weekends comes a little less than every day or week. */
internal val AS_OFTEN = 0.8..1.25

/** Payments in so many last days say whether two contracts are both paid. */
private const val BOTH_PAID_DAYS = 130L

/** So many last payments of a subscription are compared with what a recurring transaction makes. */
private const val COMPARED_PAYMENTS = 3

/** So many next dates of a recurring transaction are compared. */
private const val COMPARED_DATES = 3

/** Days between payments of which one has no date at all. */
private const val FAR = 10_000L

/** What a recurring transaction sends to one payee at once. */
internal class RecurrencePart(private val type: TransactionType, private val transactions: List<RecurrenceTransaction>) {
    val currency: Currency? = transactions.first().currency
    val amount: BigDecimal = transactions.filter { it.currency?.code == currency?.code }.fold(BigDecimal.ZERO) { sum, one -> sum + one.amount }

    /** Whether this pays the one [entry] paid. */
    fun isTo(entry: HistoryEntry): Boolean = type == entry.type && transactions.any { transaction ->
        val (id, name) = transaction.party()
        when {
            type == TransactionType.TRANSFER ->
                transaction.sourceId != null && transaction.sourceId == entry.sourceId && transaction.destinationId == entry.destinationId
            entry.hasParty -> !isCashAccountName(name) && ((id != null && id == entry.partyId) || sameParty(name, entry.partyName))
            // Everything without a payee ends up on the cash account, so there it has to be called the same.
            else -> isCashName(name) && textKey(transaction.description).let { it.isNotEmpty() && it == textKey(entry.description) }
        }
    }

    /** Whether both go to the cash account, or come from it. */
    fun isCash(entry: HistoryEntry): Boolean =
        type == entry.type && type != TransactionType.TRANSFER && !entry.hasParty && transactions.any { isCashName(it.party().second) }

    /** Whether one of its transactions is called like [entry]. */
    fun isCalledLike(entry: HistoryEntry): Boolean = transactions.any { sameParty(it.description, entry.description) }

    /** How far the price of [entry] is from this one, or from one of its splits; null when it is less than a half or more than twice. */
    fun priceDistanceTo(entry: HistoryEntry): Double? =
        (transactions.map { distance(it.amount, it.currency?.code, entry) } + distance(amount, currency?.code, entry) +
            transactions.mapNotNull { one -> one.foreignAmount?.let { distance(it, one.foreignCurrencyCode, entry) } })
            .filterNotNull().minOrNull()

    fun hasPriceOf(entry: HistoryEntry): Boolean = priceDistanceTo(entry)?.let { it <= SAME_PRICE_DISTANCE } == true

    /** The same for the whole of it, not for one of its splits. */
    fun hasWholePriceOf(entry: HistoryEntry): Boolean =
        entry.currency.code.equals(currency?.code, ignoreCase = true) && samePrice(amount, entry.amount)

    private fun RecurrenceTransaction.party() = if (type == TransactionType.DEPOSIT) sourceId to sourceName else destinationId to destinationName
}

private fun isCashName(name: String?): Boolean = name.isNullOrBlank() || isCashAccountName(name)

/** A part for each payee; of incomes one for each transaction, because the splits of an income stay apart ([asPayments]). */
internal fun Recurrence.parts(): List<RecurrencePart> = when (type) {
    TransactionType.DEPOSIT -> transactions.map { listOf(it) }
    TransactionType.TRANSFER -> transactions.groupBy { it.sourceId to it.destinationId }.values
    else -> transactions.groupBy { it.destinationId ?: it.destinationName }.values
}.map { RecurrencePart(type, it) }

private fun distance(price: BigDecimal, currencyCode: String?, entry: HistoryEntry): Double? {
    val paid = when {
        currencyCode.isNullOrBlank() -> null
        entry.currency.code.equals(currencyCode, ignoreCase = true) -> entry.amount
        entry.foreignCurrency?.code.equals(currencyCode, ignoreCase = true) -> entry.foreignAmount
        else -> null
    }
    // Two currencies without a rate say nothing.
    return if (paid == null) UNKNOWN_PRICE else priceDistance(price, paid)
}

/** The last day this recurring transaction has made something on, when it is known. */
internal val Recurrence.lastMade: LocalDate? get() = latestDate ?: createdOccurrences.values.maxOrNull()

/**
 * The payments a recurring transaction has made, by its [parts]; [onDates]: the journals of those that came on its dates.
 * [earlier]: what was paid before a running one began, oldest first: it stands for these in the days to come, but has not made
 * them. [notYet]: the dates between the last of them and its first one.
 */
internal class MadePayments(
    val byPart: List<List<HistoryEntry>>,
    val onDates: Set<String>,
    val earlier: List<HistoryEntry> = emptyList(),
    val notYet: List<LocalDate> = emptyList(),
) {
    val all: List<HistoryEntry> get() = byPart.flatten()
}

/** One that does not run any more: the last day it may have made a payment on, when it is known, and what others have made. */
private class Over(val end: LocalDate?, val taken: Set<String>)

/**
 * The payments of [known] that [recurrences], running or not, have made, by the id of each: for the same price on any day, for
 * a similar one the nearest to each of their dates. Other purchases of that payee are usual spending, and so is what comes after
 * the end of one that is over.
 */
internal fun madeBy(recurrences: List<Recurrence>, known: List<HistoryEntry>, asOf: LocalDate): Map<String, MadePayments> {
    if (recurrences.isEmpty()) return emptyMap()
    // Names are compared once for each party, not for each of thousands of payments.
    val parties = known.groupBy { listOf(it.type.name, it.sourceId, it.destinationId, if (it.hasParty) it.partyName else it.description) }.values
    val (over, running) = recurrences.partition { !it.active || it.isFinished(asOf) }
    // The payments to others say until when an account is known: these may be made by the server.
    val runningParts = running.flatMap { it.parts() }
    val lastDays = HashMap<String, LocalDate>()
    for (list in parties.sortedByDescending { it.last().date }) {
        val account = list.first().ownAccountId ?: continue
        if (account !in lastDays && runningParts.none { it.isTo(list.first()) }) lastDays[account] = list.last().date
    }
    fun Recurrence.knownDays(): ClosedRange<LocalDate> {
        val account = transactions.firstOrNull()?.let { if (type == TransactionType.DEPOSIT) it.destinationId else it.sourceId }
        return (known.firstOrNull()?.date ?: asOf)..(lastDays[account] ?: known.lastOrNull()?.date ?: asOf)
    }
    val made = running.associate { it.id to it.madeOf(parties, asOf, it.knownDays()) }
    // What a running one has made does not say that one that is over goes on.
    val taken = made.values.flatMapTo(HashSet()) { one -> one.all.map { it.journalId } }
    return made + over.associate { it.id to it.madeOf(parties, asOf, it.knownDays(), Over(it.endOf(asOf), taken)) }
}

/** The last day this one may have made a payment on when it is over; null when nobody knows. */
private fun Recurrence.endOf(asOf: LocalDate): LocalDate? {
    val latest = lastMade
    if (!active && latest != null) return latest
    val count = nrOfRepetitions ?: 0
    val dates = if (repeatUntil == null && latest == null && count > 0) datesAfter(firstDate.minusDays(1), asOf, asOf).take(count) else emptyList()
    // One switched off before its end, which may be years away, has made nothing.
    if (!active && (repeatUntil?.isAfter(asOf) ?: (dates.size < count))) return null
    return repeatUntil ?: latest ?: dates.lastOrNull()
}

/** Every date of this one by its rules alone, up to [until]; null when the app cannot read one of them. */
private fun Recurrence.scheduled(until: LocalDate): List<LocalDate>? {
    val rules = repetitions.map { (it.rule() ?: return null) to it }
    return rules.flatMap { (rule, repetition) ->
        scheduleDates(rule, repetition.skip, repetition.weekend, firstDate, byCalendar).takeWhile { !it.isAfter(until) }.toList()
    }.distinct().sorted()
}

/** The dates this one would have had before its first one, as far back as the history that is loaded goes. */
private fun Recurrence.datesBefore(): List<LocalDate> {
    val rules = repetitions.map { (it.rule() ?: return emptyList()) to it }
    val first = nextDates(firstDate.minusDays(1)).firstOrNull() ?: return emptyList()
    return rules.flatMap { (rule, repetition) ->
        val (unit, periods) = when (rule) {
            RepetitionRule.Daily -> ChronoUnit.DAYS to 420
            is RepetitionRule.Weekly -> ChronoUnit.WEEKS to 60
            is RepetitionRule.Monthly, is RepetitionRule.NthWeekday -> ChronoUnit.MONTHS to 14
            is RepetitionRule.Yearly -> ChronoUnit.YEARS to 2
        }
        val every = repetition.skip.coerceAtLeast(0) + 1
        val from = firstDate.minus((periods + every - 1) / every * every.toLong(), unit)
        scheduleDates(rule, repetition.skip, repetition.weekend, from, byCalendar).takeWhile { it.isBefore(first) }.toList()
    }.distinct().sorted()
}

/** So many dates after the end say whether the payments of a recurring transaction go on without it. */
private const val LATER_DATES = 2

/** They are compared with as many dates before it, but with so many at least. */
private const val EARLIER_DATES = 4

/** So many of one that never ended: fewer payments may still be its own. */
private const val UNENDED_DATES = 6

/** Payments at so many of the dates (a part of them) are no chance. */
private const val HALF = 0.5

/** A payment with how far its price is from the one it is compared with. */
private class Priced(val entry: HistoryEntry, val difference: Double)

/** Those of [payments] that cost from half to twice what this part does. */
private fun RecurrencePart.pricedLike(payments: List<HistoryEntry>): List<Priced> =
    payments.mapNotNull { entry -> priceDistanceTo(entry)?.let { Priced(entry, it) } }

/** One of these payments for each of the [places] at most, no more than [off] days from it: the nearest by the price and the day. */
private fun List<Priced>.nearestTo(places: List<LocalDate>, off: Double, step: Double): Map<LocalDate, HistoryEntry> {
    val byId = associate { it.entry.journalId to it.entry }
    val fits = flatMap { one ->
        places.near(one.entry.date, off.toLong()).map { Fit(it, one.entry.journalId, one.difference + abs(ChronoUnit.DAYS.between(it, one.entry.date)) / step) }
    }
    return pair(fits).mapValues { byId.getValue(it.value) }
}

/** [days]: those anything is known of; [over]: set when this one does not run any more. */
private fun Recurrence.madeOf(parties: Collection<List<HistoryEntry>>, asOf: LocalDate, days: ClosedRange<LocalDate>, over: Over? = null): MadePayments {
    val end = over?.end
    val dates = scheduled(asOf.plusDays(SAME_DAY))
    val before = if (over == null) datesBefore() else emptyList()
    val step = (before + dates.orEmpty()).zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b) }.minOrNull()?.toDouble() ?: DAYS_IN_MONTH
    val beforeKnown = before.filter { !it.isBefore(days.start.minusDays(step.toLong())) }
    val passed = if (over == null) emptyList() else dates.orEmpty().filter { it in days }
    // One switched off that has made nothing itself has no end: whether the user still pays by hand is told by its last dates.
    val later = when {
        end != null -> passed.filter { it.isAfter(end) }
        passed.size >= UNENDED_DATES -> passed.takeLast(UNENDED_DATES)
        else -> emptyList()
    }
    val lately = if (end == null) emptyList() else passed.filter { !it.isAfter(end) }.takeLast(maxOf(later.size, EARLIER_DATES))
    val off = daysOff(step)
    val onDates = HashSet<String>()
    val instead = ArrayList<Pair<LocalDate, HistoryEntry>>()
    val byPart = parts().map { part ->
        val toPayee = parties.filter { part.isTo(it.first()) }.flatten()
        val own = part.pricedLike(toPayee)
        // A rule the app cannot read has no dates to compare.
        if (dates == null) return@map own.map { it.entry }.onEach { onDates += it.journalId }
        // Cash is often called otherwise; then only the same price on the very days says it, of an income a similar one.
        val cash = part.pricedLike(parties.filter { part.isCash(it.first()) && !part.isTo(it.first()) }.flatten())
            .filter { type == TransactionType.DEPOSIT || part.hasPriceOf(it.entry) }.map { Priced(it.entry, it.difference + SAME_PRICE_DISTANCE) }

        // How many such payments came at each of the last dates beside its own: these are another habit.
        val others = if (over == null) emptyList() else (own + cash).filter { it.entry.journalId !in over.taken }
        fun countAt(places: List<LocalDate>) = others.count { places.near(it.entry.date, off.toLong()).isNotEmpty() }
        val beside = if (lately.isEmpty()) 0.0 else (countAt(lately) - others.nearestTo(lately, off, step).size).toDouble() / lately.size
        // With more of them later the user goes on by hand, so nothing stands for these payments any more: all of them say what is usual.
        fun goesOn() = others.nearestTo(later, off, step).size * 2 >= later.size && countAt(later).toDouble() / later.size - beside >= HALF
        if (later.size >= LATER_DATES && goesOn()) return@map emptyList()
        fun isBefore(one: Priced) = end == null || !one.entry.date.isAfter(end.plusDays(off.toLong()))
        // One that is over is not expected instead of the cash it would take. An income that has ended comes no more.
        val candidates = (if (over != null && type != TransactionType.DEPOSIT) own else own + cash).filter(::isBefore)
        val paid = candidates.nearestTo(if (end == null) dates else dates.filter { !it.isAfter(end) }, off, step).values
        paid.mapTo(onDates) { it.journalId }
        if (beforeKnown.isNotEmpty()) instead += byHandBefore(part, toPayee.filter { it.journalId !in onDates }, beforeKnown, dates, days.endInclusive, step)
        (own.filter { it.difference <= SAME_PRICE_DISTANCE && isBefore(it) && beside < HALF }.map { it.entry } + paid).distinctBy { it.journalId }
    }
    val earlier = instead.map { it.second }.sortedBy { it.date }
    // One payment says nothing about the next one. The others came on their own day, which may be another one.
    if (earlier.size < 2) return MadePayments(byPart, onDates, earlier)
    val usualOff = instead.map { (date, entry) -> ChronoUnit.DAYS.between(date, entry.date) }.sorted().let { it[(it.size - 1) / 2] }
    val last = instead.maxOf { it.first }
    return MadePayments(byPart, onDates, earlier, before.filter { it.isAfter(last) }.map { if (abs(usualOff) <= off) it else it.plusDays(usualOff) })
}

/** About one payment in a period, and hardly more than two of them; a shop has more. */
private const val ONCE = 1.34
private const val TWICE = 2.5

/** Paid on any day, a payment may be the second one between two dates: it may be so much of the time between them off. */
private const val ANY_DAY = 0.75

/** When fewer than this part of the payments are called like the recurring transaction, or like nothing, they are something else. */
private const val CALLED_SO = 0.25

/**
 * What the user has paid by hand instead of the [part] of this one until its first of [dates], for less or more, by those of the
 * dates [before] it. [others]: the payments to the same one it has not made on its dates; [until]: the last day known.
 * - A period with a payment for its very price has it.
 * - Fewer of them must have come since it began. What goes on beside it is something else: energies beside a garage. As long as
 *   nobody knows, those of another name are; but one payer hardly ever starts to pay twice, nor do the user's own accounts.
 * - Where only some of the payments fit, it is a shop. The day may be any only when there is about one in a period, or two of
 *   which one comes no more.
 */
private fun Recurrence.byHandBefore(
    part: RecurrencePart,
    others: List<HistoryEntry>,
    before: List<LocalDate>,
    dates: List<LocalDate>,
    until: LocalDate,
    step: Double,
): List<Pair<LocalDate, HistoryEntry>> {
    val close = daysOff(step)
    val half = (step / 2).toLong()
    val anyDay = step * ANY_DAY
    val (earlier, since) = others.partition { dates.isEmpty() || it.date.isBefore(dates.first()) }
    val priced = part.pricedLike(earlier)
    val (exactly, similar) = priced.partition { it.difference <= SAME_PRICE_DISTANCE }
    val exact = exactly.nearestTo(before, anyDay, step)
    val places = before.filter { it !in exact }
    val fixed = if (exactly.size * TWICE >= priced.size) exact.toList() else emptyList()
    val exactDays = exactly.map { it.entry.date }.sorted()
    val byHand = similar.filter { exactDays.near(it.entry.date, anyDay.toLong()).isEmpty() }
    if (byHand.isEmpty()) return fixed

    fun HistoryEntry.isNear(list: List<LocalDate>, reach: Long) = list.near(date, reach).isNotEmpty()
    val beside = since.filter { !part.hasPriceOf(it) }
    // The period of the last date may not be over yet, and a payment just before the first one may be for either of them.
    val begun = dates.filter { date ->
        beside.any { it.isNear(listOf(date), half) } ||
            (!date.plusDays(half).isAfter(until) && earlier.none { !part.hasPriceOf(it) && it.isNear(listOf(date), half) })
    }
    fun isFewer(reach: Long): Boolean {
        fun rate(list: List<HistoryEntry>, places: List<LocalDate>) = list.count { it.isNear(places, reach) }.toDouble() / places.size
        fun isLike(entry: HistoryEntry) = part.priceDistanceTo(entry) != null
        // All of them too, because the energies may cost much less in summer.
        return rate(earlier, before) - rate(beside, begun) >= HALF && rate(earlier.filter(::isLike), before) - rate(beside.filter(::isLike), begun) >= HALF
    }
    val named = byHand.filter { one ->
        val entry = one.entry
        listOf(title, entry.partyName).any { sameParty(it, entry.description) } || part.isCalledLike(entry) || textKey(entry.description).isEmpty()
    }
    val isCalledSo = named.size >= byHand.size * CALLED_SO
    val isInstead = if (begun.isEmpty()) isCalledSo || type != TransactionType.WITHDRAWAL else isFewer(half) || (begun.size > 1 && isFewer(close.toLong()))
    if (!isInstead) return fixed
    val own = if (isCalledSo) named else byHand
    val isAnyDay = type == TransactionType.DEPOSIT || own.size <= places.size * (if (begun.size > 1) TWICE else ONCE)
    val found = own.nearestTo(places, if (isAnyDay) anyDay else close, step)
    return if (found.size * TWICE >= own.size) exact.toList() + found.toList() else fixed
}

/** Those of these sorted dates that are at most [days] from [day]. */
private fun List<LocalDate>.near(day: LocalDate, days: Long): List<LocalDate> {
    val from = binarySearch(day.minusDays(days)).let { if (it < 0) -it - 1 else it }
    val until = day.plusDays(days)
    var end = from
    while (end < size && !this[end].isAfter(until)) end++
    return subList(from, end)
}

/** The next dates after [asOf], whatever the end of the calculation is. */
private fun Recurrence.nextDates(asOf: LocalDate): List<LocalDate> {
    val rules = repetitions.map { it.rule() to it }
    if (rules.any { it.first == null }) return upcomingOccurrences(asOf).take(COMPARED_DATES)
    return rules.flatMap { (rule, repetition) ->
        scheduleDates(checkNotNull(rule), repetition.skip, repetition.weekend, firstDate, byCalendar)
            .dropWhile { !it.isAfter(asOf) }.take(COMPARED_DATES).toList()
    }.sorted().take(COMPARED_DATES)
}

/** A running recurring transaction with the [payment] it makes. */
internal class RunningRecurrence(val recurrence: Recurrence, val payment: RegularPayment, asOf: LocalDate) {
    val dates: List<LocalDate> by lazy { recurrence.nextDates(asOf) }
    val stepDays: Double = stepDays(payment.perYear)
    val parts: List<RecurrencePart> = recurrence.parts()

    /** True when nobody knows how often this one comes, because the app cannot read its rule. */
    fun isAsOften(perYear: BigDecimal?): Boolean =
        payment.perYear.signum() <= 0 || (perYear != null && perYear.signum() > 0 && payment.perYear.toDouble() / perYear.toDouble() in AS_OFTEN)

    /**
     * How far a payment for [price] due on [dues] is from this one for [own]; null when it is another one. The day of an income
     * does not matter: somebody who enters the salary by hand writes the first, and one payer hardly ever has two alike.
     */
    fun distance(own: BigDecimal, price: BigDecimal, dues: List<LocalDate>): Double? = priceDistance(own, price)?.let {
        if (payment.type == TransactionType.DEPOSIT) it + daysFrom(dues) / stepDays else fitOf(it, daysFrom(dues), stepDays)
    }

    fun areInOnePeriod(a: LocalDate, b: LocalDate): Boolean = abs(ChronoUnit.DAYS.between(a, b)) * 2 <= stepDays

    /** Months between two payments; null when they come every so many days. */
    private val months: Long? = listOf(1L, 3L, 6L, 12L).firstOrNull { abs(payment.perYear.toDouble() * it - 12) < 0.1 }

    /** How far [day] in the past is from the days it comes on, also before it began. */
    fun daysOffFrom(day: LocalDate): Double {
        val next = dates.firstOrNull() ?: return stepDays
        if (months != null) {
            val periods = ChronoUnit.MONTHS.between(day, next) / months
            return listOf(periods, periods + 1).minOf { abs(ChronoUnit.DAYS.between(day, next.minusMonths(it * months))) }.toDouble()
        }
        val rest = abs(ChronoUnit.DAYS.between(day, next)) % stepDays
        return minOf(rest, stepDays - rest)
    }

    /** How far a payment of the past is from this one by its price and day. */
    fun distanceOf(entry: HistoryEntry): Double =
        (entry.amount - payment.amount).abs().toDouble() / payment.amount.toDouble().coerceAtLeast(1.0) + daysOffFrom(entry.date) / stepDays

    /** The days between a next date and the nearest of [dues]. */
    fun daysFrom(dues: List<LocalDate>): Long =
        dates.flatMap { date -> dues.map { abs(ChronoUnit.DAYS.between(it, date)) } }.minOrNull() ?: FAR
}

/**
 * How well a payment fits a due date, both of the same party, by the [difference] of the price (a part of it) and the [days]
 * between them; null when it is too far. The day alone does not matter: a subscription may say the first and the payment go
 * on the fifteenth.
 */
internal fun fitOf(difference: Double, days: Long, stepDays: Double): Double? {
    if (days > daysOff(stepDays) && (days * 2 > stepDays + 1 || difference + days / DAYS_IN_MONTH > LOOSE_FIT)) return null
    return difference + days / stepDays
}

/** Days between two payments that come [perYear] times a year. */
internal fun stepDays(perYear: BigDecimal): Double = if (perYear.signum() <= 0) 365.0 else 365.0 / perYear.toDouble()

/** How far from its day a payment is still the same one: less when it comes every week. */
internal fun daysOff(stepDays: Double): Double = minOf(SAME_DAY.toDouble(), stepDays / 2)

/**
 * The subscriptions that are the same payment as one of [running], none of which names another one, although nobody linked them, by
 * the recurring transaction. It makes the payment and the subscription watches it: counted both, a rent would be paid twice.
 * [unowned]: the payments that belong to no subscription. [isGuessed]: whether the payments of a subscription are known neither by
 * a link nor by the name, and it may have others.
 */
internal fun sameAsSubscriptions(
    running: List<RunningRecurrence>,
    subscriptions: List<Subscription>,
    paymentsOf: (Subscription) -> SubscriptionPayments,
    unowned: List<HistoryEntry>,
    asOf: LocalDate,
    isGuessed: (Subscription, RunningRecurrence) -> Boolean,
): Map<RunningRecurrence, Subscription> {
    if (running.isEmpty() || subscriptions.isEmpty()) return emptyMap()
    // What was only bought with a bill is no second payment beside it, whatever it cost.
    val others = unowned.filter { !it.isBought }
    val fits = running.flatMap { one ->
        val from = asOf.minusDays(maxOf(BOTH_PAID_DAYS, (one.stepDays * 1.5).toLong()))
        val unlinked by lazy { others.filter { entry -> !entry.date.isBefore(from) && one.parts.any { it.priceDistanceTo(entry) != null && it.isTo(entry) } } }
        subscriptions.mapNotNull { subscription ->
            val paid = paymentsOf(subscription).all
            val last = paid.lastOrNull()
            val isNamed = sameParty(subscription.name, one.payment.name) || sameParty(subscription.name, one.payment.description)
            val sameParty = if (last != null) one.parts.any { it.isTo(last) } else isNamed || sameParty(subscription.name, one.payment.partyName)
            if (!sameParty || !one.isAsOften(subscription.paymentsPerYear())) return@mapNotNull null
            if (!one.payment.currency.sameAs(last?.currency ?: subscription.currency)) return@mapNotNull null
            val price = paymentsOf(subscription).priced.lastOrNull()?.amount ?: subscription.averageAmount()
            // One that has yet to begin, for another price, may be a second contract at the same company.
            if (last != null && one.recurrence.firstDate.isAfter(asOf) && !isNamed && !samePrice(price, one.payment.amount)) return@mapNotNull null
            val around = DAYS_IN_MONTH.toLong()
            val dues = one.dates.flatMap { subscription.occurrences(it.minusDays(around), it.plusDays(around)).orEmpty() }
            val distance = one.distance(one.payment.amount, price, dues) ?: return@mapNotNull null
            // One that got its payments only by the day and the price may be something new at another company, unless it costs the
            // same (the middle of a range does) on the same day.
            val isExact = samePrice(subscription.averageAmount(), one.payment.amount) && one.daysFrom(dues) <= 1
            if (!isNamed && !isExact && isGuessed(subscription, one)) return@mapNotNull null
            val areTwo = if (last != null) one.isPaidBeside(paid.filter { !it.date.isBefore(from) }, unlinked) else one.leavesPaymentsTo(subscription, unlinked)
            if (areTwo) null else Fit(one, subscription, distance)
        }
    }
    return pair(fits)
}

/**
 * Whether the history has payments of this one next to those in [paid], which are the subscription's: then they are two
 * contracts. In at least two periods, or in all when these are fewer, another payment is nearer to this one by price and day,
 * or by the day alone when the subscription costs something else: the recurring transaction may have an old price or a new one.
 * Once is enough when the subscription costs something else and what came with it is just what this one makes.
 */
private fun RunningRecurrence.isPaidBeside(paid: List<HistoryEntry>, unlinked: List<HistoryEntry>): Boolean {
    fun isNearer(other: HistoryEntry, own: HistoryEntry) = distanceOf(other) <= distanceOf(own) ||
        (!samePrice(payment.amount, own.amount) && daysOffFrom(other.date) <= minOf(daysOffFrom(own.date), daysOff(stepDays)))
    val isMade = paid.takeLast(COMPARED_PAYMENTS).any { own ->
        !samePrice(payment.amount, own.amount) && unlinked.any { samePrice(payment.amount, it.amount) && abs(ChronoUnit.DAYS.between(it.date, own.date)) <= daysOff(stepDays) }
    }
    if (isMade) return true
    val beside = paid.count { own -> unlinked.any { areInOnePeriod(it.date, own.date) && isNearer(it, own) } }
    return beside >= 2 || (beside > 0 && beside == paid.size)
}

/**
 * Whether [subscription], which nobody has linked any payment to, has at least two in the history besides those this one makes, or
 * as many as this one: on its days, and for its price when they are the same days.
 */
private fun RunningRecurrence.leavesPaymentsTo(subscription: Subscription, unlinked: List<HistoryEntry>): Boolean {
    val made = ArrayList<LocalDate>()
    val prices = aboutPrice(subscription.amountMin, subscription.amountMax)
    val off = daysOff(stepDays).toLong()
    val left = unlinked.sortedBy(::distanceOf).count { entry ->
        val isOnDays = daysOffFrom(entry.date) <= daysOff(stepDays) + 1
        val isMade = isOnDays && made.none { areInOnePeriod(it, entry.date) }
        if (isMade) made += entry.date
        !isMade && (!isOnDays || entry.amount in prices) &&
            subscription.occurrences(entry.date.minusDays(off), entry.date.plusDays(off)).orEmpty().isNotEmpty()
    }
    return left >= 2 || (left > 0 && left == made.size)
}

/**
 * Whether this subscription may be for somebody else than the company whose payments up to [last] fit it: that one got what it
 * costs on two of its last due dates ([others]: the payments nothing else stands for), and so it may be when none of them is over
 * in the [known] days, or only one with such a purchase. A shop that gets any sum is nobody to pay regularly.
 */
internal fun Subscription.isPaidElsewhere(others: List<HistoryEntry>, last: LocalDate, known: LocalDate?): Boolean {
    val step = stepDays(paymentsPerYear() ?: return false)
    val until = known?.let { minOf(it, last.plusDays(SAME_DAY)) }
    val dues = until?.let { occurrences(it.minusDays(ceil(step * COMPARED_DATES).toLong()), it) }.orEmpty().takeLast(COMPARED_DATES)
    val prices = aboutPrice(amountMin, amountMax)
    val off = daysOff(step).toLong()
    val most = others
        .mapNotNull { entry -> dues.firstOrNull { abs(ChronoUnit.DAYS.between(it, entry.date)) <= off }?.let { entry to it } }
        .groupBy { it.first.partyName }.values
        .maxOfOrNull { paid ->
            val fitting = paid.filter { (entry, _) -> entry.currency.sameAs(currency) && entry.amount in prices }
            if (fitting.size * 2 < paid.size) 0 else fitting.distinctBy { it.second }.size
        } ?: 0
    return most >= minOf(dues.size, 2)
}

/** The payment of a recurring transaction that costs up to so much (a part of it) more or less was corrected, or it will be. */
private val CORRECTED_PRICE = BigDecimal("0.1")

/**
 * The incomes among [others] that are together what this one says, the largest first: an advance and the rest of a salary the user
 * keeps as one. None when one of them is about as much itself, when this one has made its payment lately or the payer has another
 * one of the [running].
 */
internal fun RunningRecurrence.incomeInParts(
    running: List<RunningRecurrence>,
    others: List<PaymentSeries>,
    made: Map<String, MadePayments>,
): List<PaymentSeries> {
    val part = parts.singleOrNull()?.takeIf { payment.type == TransactionType.DEPOSIT } ?: return emptyList()
    val currency = part.currency ?: return emptyList()
    val priced = others.filter { it.currency.sameAs(currency) && part.isTo(it.last) && isAsOften(BigDecimal(it.frequency.perYear)) }.sortedByDescending { it.expected }
    if (priced.size < 2) return emptyList()
    fun off(price: BigDecimal) = (price - part.amount).abs()
    fun isAbout(price: BigDecimal) = off(price) <= part.amount * CORRECTED_PRICE
    val last = priced.first().last
    val lately = last.date.minusDays((stepDays * 1.5).toLong())
    val isMade = made[recurrence.id]?.all.orEmpty().any { it.date.isAfter(lately) && part.hasWholePriceOf(it) }
    if (isMade || priced.any { isAbout(it.expected) } || running.any { other -> other !== this && other.parts.any { it.isTo(last) } }) return emptyList()
    // An allowance that comes on top is none of them.
    var total = BigDecimal.ZERO
    val own = priced.filter { one -> (off(total + one.expected) < off(total)).also { if (it) total += one.expected } }
    return if (own.size > 1 && isAbout(total)) own else emptyList()
}

/**
 * The [series] each of [running] stands for, one for each of its payees at most. Not of those in [paid], whose subscription has its
 * payments already. [made]: what each has made ([madeBy]); [owned]: the payments of subscriptions. One whose last payments are
 * others does not stand for it: a landlord gets the rent and the energies.
 */
internal fun sameAsSeries(
    running: List<RunningRecurrence>,
    paid: Set<RunningRecurrence>,
    series: List<PaymentSeries>,
    made: Map<String, MadePayments>,
    owned: Set<String>,
): Map<RunningRecurrence, List<PaymentSeries>> {
    val fits = running.filter { it !in paid }.flatMap { one ->
        one.parts.flatMapIndexed { index, part ->
            val payments = made[one.recurrence.id]?.byPart?.get(index).orEmpty()
            val ids = payments.mapTo(HashSet()) { it.journalId }
            val candidates = series.withIndex().filter { (_, found) ->
                (part.isTo(found.last) || found.last.journalId in ids) && one.isAsOften(BigDecimal(found.frequency.perYear))
            }
            candidates.mapNotNull { (place, found) ->
                val lately = found.last.date.minusDays((one.stepDays * 1.5).toLong())
                val isMade = found.payments.any { it.journalId in ids && it.date.isAfter(lately) }
                // What a subscription has got or what costs exactly what another one makes is not of this one.
                val hasOthers = !isMade && payments.any { payment ->
                    payment.date.isAfter(lately) && payment.journalId !in owned && running.none { other -> other !== one && other.parts.any { it.hasPriceOf(payment) && it.isTo(payment) } }
                }
                if (hasOthers) return@mapNotNull null
                val dues = found.dates(maxOf(one.dates.lastOrNull() ?: found.next, found.next).plusDays(DAYS_IN_MONTH.toLong()))
                val price = part.currency?.let { amountIn(it, found.expected, found.currency, found.last.foreignAmount, found.last.foreignCurrency) }
                // It has been due and has made nothing but these for quite another price: the user has changed the one or the other a lot.
                val isChanged = !one.recurrence.firstDate.isAfter(found.last.date) && (candidates.size == 1 || one.daysFrom(dues) <= daysOff(one.stepDays))
                (price?.let { one.distance(part.amount, it, dues) } ?: OTHER_PRICE.takeIf { isMade || isChanged })
                    ?.let { Fit(one to index, place, it) }
            }
        }
    }
    return pair(fits).entries.groupBy({ it.key.first }, { series[it.value] })
}

/** Further than any payment for a similar price. */
private const val OTHER_PRICE = 2.0
