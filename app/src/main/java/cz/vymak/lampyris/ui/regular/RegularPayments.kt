package cz.vymak.lampyris.ui.regular

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.recurrence.RepetitionRule
import cz.vymak.lampyris.domain.recurrence.scheduleDates
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.amountIn
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.recurrences.RECURRENCE_TYPES
import cz.vymak.lampyris.ui.recurrences.amount
import cz.vymak.lampyris.ui.recurrences.isFinished
import cz.vymak.lampyris.ui.recurrences.occurrencesPerMonth
import cz.vymak.lampyris.ui.recurrences.rule
import cz.vymak.lampyris.ui.recurrences.upcomingOccurrences
import cz.vymak.lampyris.ui.subscriptions.averageAmount
import cz.vymak.lampyris.ui.subscriptions.frequencyStep
import cz.vymak.lampyris.ui.subscriptions.monthlyCost
import cz.vymak.lampyris.ui.subscriptions.occurrences
import cz.vymak.lampyris.ui.subscriptions.settledOccurrences
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/*
 * Every regular payment once, whether Firefly III knows it as a recurring transaction or a subscription, or it only
 * repeats in the history. Pure; the rules are in docs/OUTLOOK_NOTES.md, section 2.3.
 */

enum class RegularSource { RECURRENCE, SUBSCRIPTION, FOUND }

/** A due date. [late]: it is over and the payment has not come, so it is expected any day now. */
@Immutable
data class DueDate(val date: LocalDate, val late: Boolean = false)

@Immutable
data class RegularPayment(
    val source: RegularSource,
    /** Of the recurring transaction or the subscription, else [PaymentSeries.key]. */
    val id: String,
    val type: TransactionType,
    val name: String,
    /** Positive. */
    val amount: BigDecimal,
    val currency: Currency,
    val perYear: BigDecimal,
    /** Due dates after the day of the calculation, in order. */
    val dates: List<DueDate>,
    val sourceId: String? = null,
    val destinationId: String? = null,
    val partyId: String? = null,
    val partyName: String? = null,
    val foreignAmount: BigDecimal? = null,
    val foreignCurrency: Currency? = null,
    /** How much one payment usually differs from [amount]. */
    val deviation: Double = 0.0,
) {
    /** False for a subscription without any payment in the history: nobody knows which account pays it. */
    val hasOwnAccount: Boolean get() = if (type == TransactionType.DEPOSIT) destinationId != null else sourceId != null

    val yearlyCost: BigDecimal get() = amount * perYear
    val monthlyCost: BigDecimal get() = yearlyCost.divide(BigDecimal(12), MathContext.DECIMAL64)

    /** One payment in [currency]; null when it is in another one. */
    fun amountIn(currency: Currency): BigDecimal? = amountIn(currency, amount, this.currency, foreignAmount, foreignCurrency)

    /** What one payment does to the balance of [accounts] together, in their [currency]. */
    fun effect(accounts: Set<String>, currency: Currency): BigDecimal {
        val value = amountIn(currency) ?: return BigDecimal.ZERO
        var effect = BigDecimal.ZERO
        if (sourceId in accounts) effect -= value
        if (destinationId in accounts) effect += value
        return effect
    }
}

/** What the calculations know about regular payments as of one day. */
@Immutable
class RegularPayments(
    val asOf: LocalDate,
    val payments: List<RegularPayment>,
    /** The series among [payments]: neither of a subscription nor of a running recurring transaction. */
    val found: List<PaymentSeries>,
    /** Payments up to [asOf] by subscription. */
    private val bySubscription: Map<String, SubscriptionPayments>,
    /** Every series of the history, also ended ones. */
    series: List<PaymentSeries>,
    /** Every recurring transaction, running or not. */
    private val recurrences: List<Recurrence>,
    internal val knownUntil: KnownUntil,
) {
    private val adoptedJournals: Set<String> = bySubscription.values.flatMapTo(HashSet()) { one -> one.adopted.map { it.journalId } }

    private val seriesJournals: Set<String> = series.flatMapTo(HashSet()) { one -> one.payments.map { it.journalId } }

    /** Recurring transactions compare names, which is slow for thousands of payments of the same few parties. */
    private val recurring = ConcurrentHashMap<List<String?>, Boolean>()

    fun paymentsOf(subscriptionId: String): SubscriptionPayments = bySubscription[subscriptionId] ?: SubscriptionPayments.None

    /** Whether [entry] is a regular payment, so it is no usual spending. */
    fun covers(entry: HistoryEntry): Boolean =
        entry.subscriptionId != null || entry.journalId in seriesJournals || entry.journalId in adoptedJournals ||
            recurring.getOrPut(listOf(entry.type.name, entry.sourceId, entry.destinationId, entry.partyName)) {
                recurrences.any { it.pays(entry) }
            }
}

/** A subscription's date this many days ago may still come. */
private const val SUBSCRIPTION_LATE_DAYS = 10L

/** Payments this many days before the first examined date can settle it. */
private const val SETTLING_DAYS = 45L

/**
 * The regular payments as of [asOf] with their due dates up to [until]. [entries] is the history sorted by date; entries
 * after [asOf] are not looked at. [today]: the day the [recurrences] were read, later than [asOf] for a look back.
 */
internal fun regularPayments(
    entries: List<HistoryEntry>,
    subscriptions: List<Subscription>,
    recurrences: List<Recurrence>,
    asOf: LocalDate,
    until: LocalDate,
    today: LocalDate = asOf,
): RegularPayments {
    val known = entries.filter { !it.date.isAfter(asOf) }
    val taken = subscriptionPayments(subscriptions, known.filter { it.type == TransactionType.WITHDRAWAL }, asOf)
    val running = recurrences.filter { it.active && it.type in RECURRENCE_TYPES && !it.isFinished(asOf) && it.transactions.isNotEmpty() }
    val linked = running.flatMapTo(HashSet()) { recurrence -> recurrence.transactions.mapNotNull { it.subscriptionId } }
    val series = findSeries(known, asOf)
    val active = series.filter { it.active }
    // A subscription just added for a payment that has been coming all along: nothing is linked to it yet.
    val taking = taken.values.flatMapTo(HashSet()) { one -> one.all.map { it.journalId } }
    val free = active.filterTo(ArrayList()) { it.last.journalId !in taking }
    val added = HashMap<String, SubscriptionPayments>()
    for (one in subscriptions.filter { it.isRunning(asOf) && it.id !in taken }) {
        val series = free.firstOrNull { one.isFor(it) } ?: continue
        free -= series
        added[one.id] = SubscriptionPayments(emptyList(), series.payments)
    }
    val bySubscription = taken + added
    val owners = subscriptions.filter { it.isRunning(asOf) }.mapTo(HashSet()) { it.id }
    val adopted = bySubscription.values.flatMapTo(HashSet()) { one -> one.adopted.map { it.journalId } }
    val found = active.filter { one -> !one.belongsTo(subscriptions, owners, adopted) && running.none { it.pays(one.last) } }
    val payments = running.mapNotNull { it.toRegular(asOf, until, today) } +
        subscriptions.filter { it.isRunning(asOf) && it.id !in linked }
            .mapNotNull { it.toRegular(bySubscription[it.id] ?: SubscriptionPayments.None, asOf, until) } +
        found.map { it.toRegular(asOf, until) }
    return RegularPayments(asOf, payments, found, bySubscription, series, recurrences, KnownUntil(known))
}

internal fun Subscription.isRunning(asOf: LocalDate): Boolean = active && endDate?.isBefore(asOf) != true

/**
 * [running]: ids of the subscriptions that go on; [adopted]: ids of the payments that belong to one without being linked. The
 * last payment decides, because a new rule does not link the older ones.
 */
private fun PaymentSeries.belongsTo(subscriptions: List<Subscription>, running: Set<String>, adopted: Set<String>): Boolean =
    last.subscriptionId in running || last.journalId in adopted || payments.count { it.subscriptionId != null || it.journalId in adopted } * 2 > payments.size ||
        subscriptions.any { sameParty(it.name, party) || sameParty(it.name, last.description) }

/** Whether this subscription without any payment was made for [series]: as often, about the same day and for the same money. */
private fun Subscription.isFor(series: PaymentSeries): Boolean {
    if (series.type != TransactionType.WITHDRAWAL || !series.currency.sameAs(currency)) return false
    if (paymentsPerYear()?.compareTo(BigDecimal(series.frequency.perYear)) != 0) return false
    val inRange = (series.expected >= amountMin && series.expected <= amountMax) || samePrice(series.expected, averageAmount())
    return inRange && occurrences(series.next.minusDays(SAME_DAY), series.next.plusDays(SAME_DAY)).orEmpty().isNotEmpty()
}

/** A subscription and the payment it was made for are due at most so many days apart. */
private const val SAME_DAY = 5L

/** Whether [entry] looks like a payment of this recurring transaction: the same type and party. */
private fun Recurrence.pays(entry: HistoryEntry): Boolean = type == entry.type && transactions.any { transaction ->
    if (type == TransactionType.TRANSFER) {
        transaction.sourceId != null && transaction.sourceId == entry.sourceId && transaction.destinationId == entry.destinationId
    } else {
        val income = type == TransactionType.DEPOSIT
        val id = if (income) transaction.sourceId else transaction.destinationId
        val name = if (income) transaction.sourceName else transaction.destinationName
        (id != null && id == entry.partyId) || (entry.hasParty && sameParty(name, entry.partyName))
    }
}

private fun Recurrence.toRegular(asOf: LocalDate, until: LocalDate, today: LocalDate): RegularPayment? {
    val transaction = transactions.first()
    val total = amount()
    val currency = total.currency ?: return null
    val rules = repetitions.map { it.rule() to it }
    val perMonth = rules.fold(BigDecimal.ZERO) { sum, (rule, repetition) ->
        sum + (rule?.occurrencesPerMonth(repetition.skip, repetition.weekend) ?: BigDecimal.ZERO)
    }
    val known = rules.mapNotNull { (rule, repetition) -> rule?.let { it to repetition } }
    val dates = if (known.size < rules.size) {
        // A rule this app does not know: the server lists at least the next few dates.
        upcomingOccurrences(asOf).filter { !it.isAfter(until) }
    } else {
        dueDates(known, asOf, until, today)
    }
    val income = type == TransactionType.DEPOSIT
    val single = transactions.size == 1
    return RegularPayment(
        source = RegularSource.RECURRENCE,
        id = id,
        type = type,
        name = title,
        amount = total.amount,
        currency = currency,
        perYear = perMonth * BigDecimal(12),
        dates = dates.map { DueDate(it) },
        sourceId = transaction.sourceId,
        destinationId = transaction.destinationId,
        partyId = if (income) transaction.sourceId else transaction.destinationId,
        partyName = if (income) transaction.sourceName else transaction.destinationName,
        foreignAmount = transaction.foreignAmount.takeIf { single },
        foreignCurrency = transaction.foreignCurrencyCode?.takeIf { single }?.let { Currency(id = "", code = it, symbol = it) },
    )
}

/**
 * The due dates after [asOf] up to [until]. A limited number of repetitions counts the transactions that exist, not the
 * dates from the first one: a pause, a deleted payment and a moved first date make them differ.
 *
 * The app's own ledger knows the transactions. An occurrence that has one is due on the day this one is dated on: made
 * early it may be paid by now, entered for a later day or, for the look back, still ahead. What the schedule has up to
 * [today] is history; after it only as many dates come as there are transactions left.
 *
 * A server does not say how many it has made, so its dates are counted from the first one. What it lists itself comes on
 * top: it has cut that list to the number left, and it goes on after a pause.
 */
private fun Recurrence.dueDates(
    rules: List<Pair<RepetitionRule, RecurrenceRepetition>>,
    asOf: LocalDate,
    until: LocalDate,
    today: LocalDate,
): List<LocalDate> {
    val end = repeatUntil?.let { minOf(it, until) } ?: until
    val limit = nrOfRepetitions?.takeIf { it > 0 } ?: Int.MAX_VALUE
    fun dates(rule: RepetitionRule, repetition: RecurrenceRepetition) =
        scheduleDates(rule, repetition.skip, repetition.weekend, firstDate, byCalendar).takeWhile { !it.isAfter(end) }
    if (!byCalendar) {
        val listed = upcomingOccurrences(asOf).toSet()
        return rules.flatMap { (rule, repetition) ->
            dates(rule, repetition).filterIndexed { index, date -> index < limit || date in listed }.filter { it.isAfter(asOf) }.toList()
        }.distinct().sorted()
    }
    val made = createdOccurrences.values.filter { !it.isAfter(until) }
    val open = rules.flatMap { (rule, repetition) ->
        dates(rule, repetition).filter { it.isAfter(asOf) && it !in createdOccurrences }.toList()
    }.distinct().sorted()
    val (past, coming) = open.partition { !it.isAfter(today) }
    val left = if (limit == Int.MAX_VALUE) limit else (limit - createdOccurrences.size).coerceAtLeast(0)
    return (made + past + coming.take(left)).filter { it.isAfter(asOf) }.sorted()
}

private fun Subscription.toRegular(history: SubscriptionPayments, asOf: LocalDate, until: LocalDate): RegularPayment? {
    val perYear = paymentsPerYear() ?: return null
    val open = openDates(asOf.minusDays(SUBSCRIPTION_LATE_DAYS), until, history.all.map { it.date }) ?: return null
    // Without any linked payment it may well be paid, only not linked.
    val lastPaid = history.all.lastOrNull()?.date
    val late = lastPaid != null && open.any { !it.isAfter(asOf) && it.isAfter(lastPaid) }
    val payments = history.priced
    val last = payments.lastOrNull()
    val amounts = payments.comparable().map { it.amount }
    val change = priceChange(payments, asOf)
    val amount = if (payments.isEmpty()) averageAmount() else expectedAmount(amounts, change)
    return RegularPayment(
        source = RegularSource.SUBSCRIPTION,
        id = id,
        type = TransactionType.WITHDRAWAL,
        name = name,
        amount = amount,
        currency = last?.currency ?: currency,
        perYear = perYear,
        dates = open.toDueDates(asOf, late),
        sourceId = last?.sourceId,
        destinationId = last?.destinationId,
        partyId = last?.destinationId,
        partyName = last?.destinationName ?: name,
        foreignAmount = last?.foreignAmount.takeIf { last?.amount == amount },
        foreignCurrency = last?.foreignCurrency,
        deviation = usualDeviation(amounts, change),
    )
}

private fun PaymentSeries.toRegular(asOf: LocalDate, until: LocalDate) = RegularPayment(
    source = RegularSource.FOUND,
    id = key,
    type = type,
    name = party,
    amount = expected,
    currency = currency,
    perYear = BigDecimal(frequency.perYear),
    dates = dates(until).toDueDates(asOf, late = !next.isAfter(asOf)),
    sourceId = last.sourceId,
    destinationId = last.destinationId,
    partyId = last.partyId,
    partyName = last.partyName,
    foreignAmount = last.foreignAmount.takeIf { last.amount == expected },
    foreignCurrency = last.foreignCurrency,
    deviation = deviation,
)

/** The dates after [asOf]; [late]: what should have come already is expected on the first of them. */
private fun List<LocalDate>.toDueDates(asOf: LocalDate, late: Boolean): List<DueDate> =
    listOfNotNull(DueDate(asOf.plusDays(1), late = true).takeIf { late }) + filter { it.isAfter(asOf) }.map { DueDate(it) }

/**
 * How many times a year it is paid; null for a frequency this app does not know. Rounded, because the monthly part of a
 * quarterly payment (0.33333333) times 12 is not quite 4.
 */
internal fun Subscription.paymentsPerYear(): BigDecimal? =
    monthlyCost(BigDecimal.ONE)?.multiply(BigDecimal(12))?.setScale(6, RoundingMode.HALF_UP)

/** The payments in the currency of the last one: a price in another currency says nothing. */
private fun List<HistoryEntry>.comparable(): List<HistoryEntry> {
    val last = lastOrNull() ?: return this
    return filter { it.currency.sameAs(last.currency) }
}

/** The new price of a subscription with these [payments] (2.2). */
internal fun Subscription.priceChange(payments: List<HistoryEntry>, asOf: LocalDate): PriceChange? {
    val perYear = paymentsPerYear() ?: return null
    return priceChange(payments.comparable(), perYear, asOf)
}

/**
 * The expected dates from [from] to [until] that none of the days in [paid] settles (see [settledOccurrences]; a payment
 * more than half a period away from a date does not settle it). Null when the dates cannot be computed.
 */
internal fun Subscription.openDates(from: LocalDate, until: LocalDate, paid: List<LocalDate>): List<LocalDate>? {
    val period = Period(from, until)
    val expected = occurrences(from, until) ?: return null
    val (unit, multiple) = frequencyStep(repeatFrequency) ?: return null
    val step = multiple * (skip.coerceAtLeast(0) + 1)
    val near = paid.filter { day ->
        !day.isBefore(from.minusDays(SETTLING_DAYS)) && isNearDueDate(day, step, unit)
    }
    val settled = settledOccurrences(period, near) ?: return null
    return expected.filter { it !in settled }
}

/** False for a payment from before the first expected date: it belongs to none of them. */
private fun Subscription.isNearDueDate(day: LocalDate, step: Long, unit: ChronoUnit): Boolean {
    val nearest = occurrences(day.minus(step, unit), day.plus(step, unit)).orEmpty()
        .minByOrNull { abs(ChronoUnit.DAYS.between(it, day)) } ?: return false
    return abs(ChronoUnit.DAYS.between(nearest, day)) * 2 <= ChronoUnit.DAYS.between(nearest, nearest.plus(step, unit))
}
