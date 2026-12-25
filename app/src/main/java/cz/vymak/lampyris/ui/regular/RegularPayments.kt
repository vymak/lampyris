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
import kotlin.math.abs

/*
 * Every regular payment once, whether Firefly III knows it as a recurring transaction or a subscription, or it only
 * repeats in the history. Pure; the rules are in docs/OUTLOOK_NOTES.md, section 2.3.
 */

enum class RegularSource { RECURRENCE, SUBSCRIPTION, FOUND }

/**
 * A due date. [late]: it is over and the payment has not come, so it is expected any day now; it was due on [dueOn]. [isMade]:
 * the app's own ledger has made its transaction already.
 */
@Immutable
data class DueDate(val date: LocalDate, val late: Boolean = false, val isMade: Boolean = false, val dueOn: LocalDate = date)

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
    /** What its transactions are called. */
    val description: String? = null,
    /** The subscriptions this is the payment of. */
    val subscriptionIds: Set<String> = emptySet(),
    /** What the parts cost when one payment has several, each perhaps for somebody else. */
    val parts: List<BigDecimal> = emptyList(),
    /** What is entered ahead and linked to its subscription is not among the [dates] any more. */
    val isSettled: Boolean = false,
    /** Interest or a purchase on credit: the debt grows, nothing leaves the accounts until an instalment is paid. */
    val isFromLiability: Boolean = false,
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
class RegularPayments internal constructor(
    val asOf: LocalDate,
    val payments: List<RegularPayment>,
    /**
     * The series among [payments] nobody keeps as a running subscription or recurring transaction, also those that go on without
     * the one they had.
     */
    val found: List<PaymentSeries>,
    /** Payments up to [asOf] by subscription, for every subscription there is. */
    private val bySubscription: Map<String, SubscriptionPayments>,
    /** Every series of the history, also ended ones. */
    series: List<PaymentSeries>,
    /** What the recurring transactions have made, running or not ([madeBy]). */
    made: List<HistoryEntry>,
    internal val knownUntil: KnownUntil,
    /** The whole history with the links its parts should have, when something in it is entered ahead; else empty. */
    internal val withAhead: LinkedParts,
) {
    /** What is linked to a subscription or looks like its payment, repeats or comes from a recurring transaction. */
    private val journals: Set<String> =
        (bySubscription.values.flatMap { it.all } + series.flatMap { it.payments } + made).flatMapTo(HashSet()) { it.journalIds }

    fun paymentsOf(subscriptionId: String): SubscriptionPayments = bySubscription[subscriptionId] ?: SubscriptionPayments.None

    /** Whether [entry] of the history is a regular payment, so it is no usual spending. */
    fun covers(entry: HistoryEntry): Boolean = entry.journalId in journals
}

/** A subscription's date this many days ago may still come. */
private const val SUBSCRIPTION_LATE_DAYS = 10L

/**
 * A subscription nobody has paid for so many periods has ended, though the user has left it on: when the payment goes on
 * elsewhere, on another day perhaps, it takes as many payments as make a series until it is found there. After a year the last
 * payment is out of the history, and the subscription looks like one nobody has ever linked.
 */
private fun silentPeriods(perYear: BigDecimal): Double =
    0.5 + (SeriesFrequency.entries.firstOrNull { it.perYear <= perYear.toDouble() + 0.5 }?.atLeast ?: 0).coerceAtLeast(3)

/** Payments this many days before the first examined date can settle it. */
private const val SETTLING_DAYS = 45L

/**
 * The regular payments as of [asOf] with their due dates up to [until]. [entries] is the history sorted by date; what comes
 * after [asOf] only settles the dates of the subscription it is linked to. [today]: the day the [recurrences] were read, later
 * than [asOf] for a look back. [empty]: own accounts without any money, when it is known: nothing more is paid from them.
 */
internal fun regularPayments(
    entries: List<HistoryEntry>,
    subscriptions: List<Subscription>,
    recurrences: List<Recurrence>,
    asOf: LocalDate,
    until: LocalDate,
    today: LocalDate = asOf,
    empty: Set<String> = emptySet(),
): RegularPayments {
    val (running, stopped) = subscriptions.partition { it.isRunning(asOf) }
    val past = entries.filter { !it.date.isAfter(asOf) }
    val linkedParts = past.linkedTo(subscriptions, recurrences, asOf)
    val withAhead = if (past.size < entries.size) entries.linkedTo(subscriptions, recurrences, asOf) else LinkedParts(emptyList(), emptySet())
    val ahead = withAhead.entries.filter { it.date.isAfter(asOf) && it.type == TransactionType.WITHDRAWAL && it.subscriptionId != null }.groupBy({ it.subscriptionId }, { it.date })
    val known = linkedParts.entries.asPayments(linkedParts.completed, keptContracts(linkedParts.entries, running, recurrences))
    val made = madeBy(recurrences, known, asOf)
    val ofRecurrences = made.values.flatMap { it.all }.journals()
    val linked = subscriptionPayments(subscriptions, known.filter { it.type == TransactionType.WITHDRAWAL }, asOf)

    // What repeats, and which of it has only not been entered yet.
    val repeated = findSeries(known.filter { !it.isBought }, asOf).flatMap { it.byDay(asOf) }
    val knownUntil = if (asOf.isBefore(today)) {
        KnownUntil(asOf, emptyMap(), emptyList(), complete = true)
    } else {
        val regular = repeated.flatMap { it.payments } + linked.values.flatMap { it.all }
        knownUntil(past, asOf, regular.journals(), ofRecurrences, empty + leftAccounts(repeated, past), repeated)
    }
    val series = repeated.map { it.asKnownBy(knownUntil) }
    val active = series.filter { it.active }

    // The subscriptions with their payments. One nobody pays any more costs nothing, and what goes on is not its payment.
    val splits = known.unlinkedSplits()
    val alike = seriesOfSubscriptions(running, linked, active, known, splits, ofRecurrences, knownUntil, asOf)
    // A service beside one that is paid may show only without the payments of that one.
    val unpaid = running.filter { it.id !in linked && it.id !in alike }
    val taken = if (unpaid.isEmpty()) {
        alike
    } else {
        val ofOthers = (running.flatMap { linked[it.id]?.all.orEmpty() } + alike.values.flatMap { it.payments }).journals()
        val beside = active.filter { !it.belongsTo(ofOthers) }.withBeside(known, ofOthers, asOf, knownUntil).filter { it !in active }
        alike + seriesOfSubscriptions(unpaid, linked, beside, known, splits, ofRecurrences, knownUntil, asOf)
    }
    val bySubscription = linked + running.filter { it.id in taken }.associate { it.id to (linked[it.id] ?: SubscriptionPayments.None).plus(taken.getValue(it.id), it) }
    fun paymentsOf(subscription: Subscription) = bySubscription[subscription.id] ?: SubscriptionPayments.None
    val paid = running.filter { !it.isSilent(paymentsOf(it), asOf, knownUntil) }
    fun Subscription.toRegular() =
        // The subscription may know better how often the payments come.
        taken[id]?.takeIf { paymentsPerYear()?.compareTo(BigDecimal(it.frequency.perYear)) == 0 }?.let { toRegular(it, asOf, until) }
            ?: toRegular(paymentsOf(this), ahead[id].orEmpty(), asOf, until, knownUntil)
    val owned = paid.flatMap { paymentsOf(it).all }.journals()
    val inWholes = paid.flatMapTo(HashSet()) { one -> active.goingOnIn(paymentsOf(one).all, splits) }
    // Without any link its payments are those of its name and price that have ended.
    val over = stopped.map { one ->
        one to (linked[one.id]?.all ?: series.filter { !it.active && one.isCalledLike(it) && one.isAsOftenAs(it) && one.isPricedLike(it) }.flatMap { it.payments })
    }
    val finished = recurrences.filter { it.isFinished(asOf) }
    val others = active.filter { !it.belongsTo(owned) && it !in inWholes }.withBeside(known, owned, asOf, knownUntil)
        .filter { series -> over.none { (one, own) -> one.endedWith(series, own, asOf) } && finished.none { it.finishedWith(series, asOf) } }

    // The recurring transactions and what else says the same payment.
    val liabilities = past.filter { it.isFromLiability }.map { it.sourceId }.toSet() + past.filter { it.isToLiability }.map { it.destinationId }
    val recurring = recurrences.filter { it.active && it.type in RECURRENCE_TYPES && !it.isFinished(asOf) && it.transactions.isNotEmpty() }
        .mapNotNull { one -> one.toRegular(asOf, until, today)?.let { RunningRecurrence(one, it.copy(isFromLiability = it.sourceId in liabilities), asOf) } }
    val unnamed = paid.filter { one -> recurring.none { one.id in it.payment.subscriptionIds } }
    // Those that name another subscription are not for this one.
    val free = recurring.filter { one -> one.payment.type == TransactionType.WITHDRAWAL && subscriptions.none { it.id in one.payment.subscriptionIds } }
    val ofSubscriptions = bySubscription.values.flatMap { it.all }.journals()
    val unowned = known.filter { it.type == TransactionType.WITHDRAWAL && it.subscriptionId == null && it.journalId !in ofSubscriptions }
    val unmade by lazy { unowned.filter { it.journalId !in ofRecurrences } }

    // By the day and the price alone it is what the recurring transaction makes only when that has made it and nobody else was paid.
    fun isGuessed(one: Subscription, by: RunningRecurrence): Boolean {
        if (one.id in linked || taken[one.id]?.let(one::isCalledLike) != false) return false
        val last = paymentsOf(one).all.last()
        return made.getValue(by.recurrence.id).all.none { it.journalId == last.journalId } || one.isPaidElsewhere(unmade, last.date, knownUntil.settledThrough(last.ownAccountId))
    }
    val watched = sameAsSubscriptions(free, unnamed, ::paymentsOf, unowned, asOf, ::isGuessed)
    val watching = recurring.associateWith { one -> paid.filter { it.id in one.payment.subscriptionIds } + listOfNotNull(watched[one]) }
    // One whose subscription is paid already has nothing to do with another series of the same payee.
    val settled = recurring.filterTo(HashSet()) { one -> watching.getValue(one).any { paymentsOf(it).all.isNotEmpty() } }
    val inParts = recurring.filter { it !in settled }.associateWith { it.incomeInParts(recurring, others, made) }.filterValues { it.isNotEmpty() }
    val replaced = sameAsSeries(recurring, settled + inParts.keys, others, made, owned)
    val gone = (replaced.values + inParts.values).flatten().toSet()
    val kept = owned + recurring.flatMap { made.getValue(it.recurrence.id).onDates }
    val alone = others.filter { it !in gone }.flatMap { it.without(kept, asOf, knownUntil) }

    val repeating = ofSubscriptions + (series + others).flatMap { it.payments }.journals()
    fun RunningRecurrence.toRegular(): RegularPayment {
        val own = made.getValue(recurrence.id)
        val subscribed = watching.getValue(this)
        val same = replaced[this].orEmpty()
        val instead = subscribed.mapNotNull { it.toRegular() } + same.map { it.toRegular(asOf, until) }
        val history = subscribed.flatMap { paymentsOf(it).priced } + same.flatMap { it.payments }
        fun isOthers(entry: HistoryEntry) = entry.journalId in repeating || made.any { (id, by) -> id != recurrence.id && by.all.any { it.journalId == entry.journalId } }
        val byHand = if (instead.isEmpty()) datesByHand(own, knownUntil, ::isOthers).filter { !it.isAfter(until) }.toDueDates(asOf) else emptyList()
        val last = (history + own.earlier).maxByOrNull { it.date }
        // When another one makes the payment until then, it is due there.
        val isTakenOver = recurring.any { it.isBefore(this, last, made.getValue(it.recurrence.id), asOf) }
        val before = if (isTakenOver) emptyList() else untilItBegins(instead.flatMap { it.dates } + byHand, last?.ownAccountId, knownUntil, asOf)
        val overdue = (before + missed(own, knownUntil, asOf, today)).distinctBy { it.dueOn to it.late }
        return withPriceOf(instead.singleOrNull(), history).copy(
            subscriptionIds = payment.subscriptionIds + setOfNotNull(watched[this]?.id),
            dates = (overdue + payment.dates).sortedWith(compareBy({ it.date }, { it.dueOn })),
        )
    }
    val payments = recurring.flatMap { one -> inParts[one]?.let { one.toRegular(it, asOf, until) } ?: listOf(one.toRegular()) } +
        unnamed.filter { it !in watched.values }.mapNotNull { it.toRegular() } + alone.map { it.toRegular(asOf, until) }
    return RegularPayments(asOf, payments, alone, bySubscription, series + others, made.values.flatMap { it.all + it.earlier }, knownUntil, withAhead)
}

/**
 * How the user keeps splits to one payee: together, by a recurring transaction or a subscription for all of them, or as contracts
 * paid at once, when there is a recurring transaction for one of them, or a subscription for the price of each. Null when nothing
 * says so. What a subscription costs says something only while nobody knows whom it pays, and less than a recurring transaction to
 * that payee that is nearer to the whole.
 */
private fun keptContracts(
    entries: List<HistoryEntry>,
    subscriptions: List<Subscription>,
    recurrences: List<Recurrence>,
): (List<HistoryEntry>, HistoryEntry) -> Kept? {
    val linked = entries.mapNotNullTo(HashSet()) { it.subscriptionId }
    val prices = subscriptions.filter { it.id !in linked }.map { it.currency to aboutPrice(it.amountMin, it.amountMax) }
    val parts = recurrences.flatMap { it.parts() }
    // Names are compared once for each payee, not for each of thousands of receipts.
    val toPayee = HashMap<List<Any?>, List<RecurrencePart>>()
    return { splits, together ->
        val own = toPayee.getOrPut(listOf(together.type, together.sourceId, together.destinationId, if (together.hasParty) together.partyName else together.description)) {
            parts.filter { it.isTo(together) }
        }
        fun hasPrice(entry: HistoryEntry) = prices.any { (currency, price) -> currency.sameAs(entry.currency) && entry.amount in price }
        fun RecurrencePart.isNearerTo(one: HistoryEntry, other: HistoryEntry) = (one.amount - amount).abs() < (other.amount - amount).abs()
        when {
            hasPrice(together) || own.any { it.hasWholePriceOf(together) } -> Kept.TOGETHER
            splits.any { split -> own.any { it.hasWholePriceOf(split) } } -> Kept.APART
            splits.all(::hasPrice) && own.none { part -> splits.all { part.isNearerTo(together, it) } } -> Kept.APART
            else -> null
        }
    }
}

/**
 * What the user keeps by itself that a split may be: one of the [recurrences] that has only one split and has not made its payment
 * of that time, or one of the [subscriptions] nobody has paid yet; how far the split is from each by the price and the day.
 */
private fun List<HistoryEntry>.keptAlone(subscriptions: List<Subscription>, recurrences: List<Recurrence>, asOf: LocalDate): (HistoryEntry) -> Map<String, Double> {
    // Hardly any payment has a part nobody linked. What already gets another payment for its price is no split.
    val unlinked by lazy { filter { it.type == TransactionType.WITHDRAWAL && it.subscriptionId == null } }
    val unpaid by lazy {
        val linked = mapNotNullTo(HashSet()) { it.subscriptionId }
        subscriptions.filter { it.id !in linked }.map { one -> one to unlinked.filter(one::costsAs) }
    }
    val alone by lazy {
        val payees = unlinked.groupBy { it.partyId to it.partyName }.values
        recurrences.filter { it.active && it.type == TransactionType.WITHDRAWAL && !it.isFinished(asOf) && it.transactions.size == 1 }.mapNotNull { one ->
            val running = one.toRegular(asOf, asOf, asOf)?.let { RunningRecurrence(one, it, asOf) } ?: return@mapNotNull null
            val part = running.parts.single()
            running to payees.filter { part.isTo(it.first()) }.flatten().filter(part::hasPriceOf)
        }
    }
    return { split ->
        val made = alone.filter { (one, _) -> !one.recurrence.firstDate.isAfter(split.date.plusDays(SETTLED_BEFORE)) && one.parts.single().isTo(split) }
            .filter { (one, own) -> own.none { it.journalId != split.journalId && one.areInOnePeriod(it.date, split.date) } }
            .mapNotNull { (one, _) -> one.parts.single().priceDistanceTo(split)?.let { "recurrence:${one.recurrence.id}" to it + one.daysOffFrom(split.date) / one.stepDays } }
        val due = unpaid.filter { (one, _) -> one.costsAs(split) }.mapNotNull { (one, paid) ->
            // Only a fixed price says what it costs, else it has to be called so: a wide range has the dearer services of the landlord too.
            val isKnown = samePrice(one.amountMin, one.amountMax) || sameParty(one.name, split.partyName) || sameParty(one.name, split.description)
            val distance = if (isKnown) priceDistance(one.averageAmount(), split.amount) else null
            val step = stepDays(one.paymentsPerYear() ?: return@mapNotNull null)
            val around = (step / 2).toLong()
            val dues = one.occurrences(split.date.minusDays(around), split.date.plusDays(around)).orEmpty()
            fun daysOff(day: LocalDate) = dues.minOfOrNull { abs(ChronoUnit.DAYS.between(it, day)) } ?: around
            if (distance == null || paid.any { it.groupId != split.groupId && dues.isNotEmpty() && daysOff(it.date) <= daysOff(step) }) return@mapNotNull null
            "subscription:${one.id}" to distance + daysOff(split.date) / step
        }
        (made + due).toMap()
    }
}

/** A recurring transaction begins with a payment that may have come so many days before. */
private const val SETTLED_BEFORE = 5L

/**
 * These entries with the links to [subscriptions] they should have: a server keeps the id of a deleted one on its payments, though
 * nobody looks after them any more, and its rules leave out parts of a payment ([withAllParts]).
 */
internal fun List<HistoryEntry>.linkedTo(subscriptions: List<Subscription>, recurrences: List<Recurrence>, asOf: LocalDate): LinkedParts {
    val ids = subscriptions.mapTo(HashSet()) { it.id }
    val known = map { if (it.subscriptionId == null || it.subscriptionId in ids) it else it.copy(subscriptionId = null) }
    val running = subscriptions.filter { it.isRunning(asOf) }
    return known.withAllParts(running, known.keptAlone(running, recurrences, asOf))
}

/** Whether this one makes the payment until [other] begins: it is linked to the same subscription, or has made [last]. */
private fun RunningRecurrence.isBefore(other: RunningRecurrence, last: HistoryEntry?, made: MadePayments, asOf: LocalDate): Boolean =
    this !== other && !recurrence.firstDate.isAfter(asOf) &&
        (payment.subscriptionIds.any { it in other.payment.subscriptionIds } || (last != null && made.all.any { it.journalId == last.journalId }))

/** So many of the last payments of a series say whether it is made of those of others. */
private const val RECENT_PAYMENTS = 4

/**
 * What is left of this series without the payments somebody keeps: one odd wage or two contracts at one payee make a rhythm that
 * is nobody's.
 */
private fun PaymentSeries.without(kept: Set<String>, asOf: LocalDate, knownUntil: KnownUntil): List<PaymentSeries> =
    if (payments.takeLast(RECENT_PAYMENTS).count { it.journalId in kept } < 2) {
        listOf(this)
    } else {
        findSeries(payments.filter { it.journalId !in kept }, asOf).map { it.asKnownBy(knownUntil) }.filter { it.active }
    }

/**
 * The dates in days nobody has entered yet that have no transaction among those it has [made]: the server does not make them
 * after all, so they come with the next statement.
 */
private fun RunningRecurrence.missed(made: MadePayments, knownUntil: KnownUntil, asOf: LocalDate, today: LocalDate): List<DueDate> {
    val account = (if (payment.type == TransactionType.DEPOSIT) payment.destinationId else payment.sourceId) ?: return emptyList()
    if (!knownUntil.isBehind(account)) return emptyList()
    val dues = recurrence.datesAfter(knownUntil.knownDay(account), asOf, today)
    val fits = dues.flatMap { due ->
        made.byPart.first().filter { abs(ChronoUnit.DAYS.between(due, it.date)) <= daysOff(stepDays) }.map { Fit(due, it.journalId, abs(ChronoUnit.DAYS.between(due, it.date)).toDouble()) }
    }
    val paid = pair(fits).keys
    return dues.filter { it !in paid }.toDueDates(asOf)
}

/**
 * The dates before this one begins that nobody has paid yet, though the user has paid the others by hand; none when the first of
 * them has not come and will not any more. [isOthers]: whether a payment belongs to something else.
 */
private fun RunningRecurrence.datesByHand(made: MadePayments, knownUntil: KnownUntil, isOthers: (HistoryEntry) -> Boolean): List<LocalDate> {
    val first = made.notYet.firstOrNull() ?: return emptyList()
    val last = made.earlier.last()
    if (isOthers(last) || knownUntil.isPast(last.ownAccountId, first.plusDays(daysOff(stepDays).toLong()))) return emptyList()
    return made.notYet
}

/**
 * The payment of this one with the price of [instead], the same by its history [paid], when it has an old one itself: this was
 * the steady price before, and the last two payments are another one. A single other payment has a bonus or a settlement in it,
 * and a price nobody has paid yet is a new one. So is the price the user has set since the last payment, and not on the day a
 * server made it, which changes the recurring transaction too; when nobody knows the day, that of one that makes the payments
 * itself.
 */
private fun RunningRecurrence.withPriceOf(instead: RegularPayment?, paid: List<HistoryEntry>): RegularPayment {
    if (instead == null || payment.parts.isNotEmpty() || paid.size < 2 || !instead.currency.sameAs(payment.currency)) return payment
    val (earlier, last) = paid.takeLast(2)
    val isPaid = !samePrice(payment.amount, last.amount) && samePrice(earlier.amount, last.amount)
    val wasSteady = paid.zipWithNext().any { (a, b) -> samePrice(payment.amount, a.amount) && samePrice(payment.amount, b.amount) }
    val since = recurrence.latestDate?.takeIf { !recurrence.byCalendar && it.isAfter(last.date) } ?: last.date
    val isSet = recurrence.updatedOn?.isAfter(since)
        ?: (listOfNotNull(recurrence.latestDate) + recurrence.createdOccurrences.values).any { abs(ChronoUnit.DAYS.between(it, last.date)) <= daysOff(stepDays) }
    if (!isPaid || !wasSteady || isSet) return payment
    return payment.copy(amount = instead.amount, foreignAmount = instead.foreignAmount, foreignCurrency = instead.foreignCurrency, deviation = instead.deviation)
}

/**
 * Those of the dates [due] otherwise that come before this one begins: until then the payment comes as it did, a new contract is
 * often entered ahead. One that has made something by [asOf] and begins later now has been put off on purpose. What is late comes
 * tomorrow, or it is the first one of the new day; in days of [account] nobody has entered yet it has come.
 */
private fun RunningRecurrence.untilItBegins(due: List<DueDate>, account: String?, knownUntil: KnownUntil, asOf: LocalDate): List<DueDate> {
    val hasMade = listOfNotNull(recurrence.latestDate).plus(recurrence.createdOccurrences.values).any { !it.isAfter(asOf) }
    if (hasMade) return emptyList()
    val begins = recurrence.firstDate.minusDays((stepDays / 2).toLong())
    fun isUnknown(day: LocalDate) = account != null && knownUntil.isBehind(account) && day.isAfter(knownUntil.knownDay(account))
    return due.filter { (if (isUnknown(it.dueOn)) it.dueOn else it.date).isBefore(begins) }
}

/** An income that comes in [parts], on their days and for what this recurring transaction says all of them are. */
private fun RunningRecurrence.toRegular(parts: List<PaymentSeries>, asOf: LocalDate, until: LocalDate): List<RegularPayment> {
    val total = parts.fold(BigDecimal.ZERO) { sum, one -> sum + one.expected }
    return parts.map { series ->
        val own = series.toRegular(asOf, until)
        val amount = (series.expected * payment.amount).divide(total, payment.currency.decimals.coerceIn(0, 8), RoundingMode.HALF_UP)
        own.copy(
            source = RegularSource.RECURRENCE,
            id = payment.id,
            name = payment.name,
            amount = amount,
            foreignAmount = series.payments.foreignAmountOf(amount),
            dates = own.dates.filter { recurrence.repeatUntil?.isBefore(it.dueOn) != true },
        )
    }
}

internal fun Subscription.isRunning(asOf: LocalDate): Boolean = active && endDate?.isBefore(asOf) != true

/** Whether nobody has paid this subscription for so long, in days that are all known, that it has ended. */
private fun Subscription.isSilent(paid: SubscriptionPayments, asOf: LocalDate, knownUntil: KnownUntil): Boolean {
    val last = paid.all.lastOrNull() ?: return false
    val perYear = paymentsPerYear() ?: return false
    val waited = last.date.plusDays((stepDays(perYear) * silentPeriods(perYear)).toLong())
    return asOf.isAfter(waited) && knownUntil.isPast(last.ownAccountId, waited)
}

/**
 * [owned]: the payments of the subscriptions that are paid. The last one is enough, because a new rule does not link the older
 * ones, and so is more than half, when the last one came for another price or day.
 */
private fun PaymentSeries.belongsTo(owned: Set<String>): Boolean =
    last.journalId in owned || payments.count { it.journalId in owned } * 2 > payments.size

private fun Recurrence.toRegular(asOf: LocalDate, until: LocalDate, today: LocalDate): RegularPayment? {
    val transaction = transactions.first()
    val total = amount()
    val currency = total.currency ?: return null
    val rules = repetitions.map { it.rule() to it }
    val perMonth = rules.fold(BigDecimal.ZERO) { sum, (rule, repetition) ->
        sum + (rule?.occurrencesPerMonth(repetition.skip, repetition.weekend) ?: BigDecimal.ZERO)
    }
    val dates = datesAfter(asOf, until, today)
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
        dates = dates.map { DueDate(it, isMade = it in createdOccurrences.values) },
        sourceId = transaction.sourceId,
        destinationId = transaction.destinationId,
        partyId = if (income) transaction.sourceId else transaction.destinationId,
        partyName = if (income) transaction.sourceName else transaction.destinationName,
        foreignAmount = transaction.foreignAmount.takeIf { single },
        foreignCurrency = transaction.foreignCurrencyCode?.takeIf { single }?.let { Currency(id = "", code = it, symbol = it) },
        description = transaction.description,
        subscriptionIds = transactions.mapNotNullTo(LinkedHashSet()) { one -> one.subscriptionId?.takeIf { it.isNotBlank() } },
        parts = if (single) emptyList() else transactions.map { it.amount },
    )
}

/** The due dates after [asOf] up to [until], or those the server lists when this app does not know the rule. */
internal fun Recurrence.datesAfter(asOf: LocalDate, until: LocalDate, today: LocalDate): List<LocalDate> {
    val rules = repetitions.map { (it.rule() ?: return upcomingOccurrences(asOf).filter { date -> !date.isAfter(until) }) to it }
    return dueDates(rules, asOf, until, today)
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

/** [ahead]: the days of the payments entered ahead that are linked to this one; they settle their dates by the same rule. */
private fun Subscription.toRegular(history: SubscriptionPayments, ahead: List<LocalDate>, asOf: LocalDate, until: LocalDate, knownUntil: KnownUntil): RegularPayment? {
    val perYear = paymentsPerYear() ?: return null
    val payments = history.priced
    val last = payments.lastOrNull()
    // Without any linked payment it may well be paid, only not linked.
    val lastPaid = history.all.lastOrNull()?.date
    val settled = if (last == null) null else knownUntil.settledThrough(last.ownAccountId)
    val from = asOf.minusDays(SUBSCRIPTION_LATE_DAYS).let { day -> if (settled == null) day else minOf(day, settled) }
    // Some always come days after the date the subscription says, or long before it.
    val delay = history.habit
    val open = (openDates(from.minusDays(delay), until.minusDays(delay), history.all.map { it.date } + ahead) ?: return null)
        .map { it.plusDays(delay) }.filter { !it.isBefore(from) && !it.isAfter(until) }
    val overdue = if (lastPaid == null) emptyList() else open.filter { !it.isAfter(asOf) && it.isAfter(lastPaid) }
    // One that did not come is waited for once; each of those nobody can know about has yet to be entered.
    val late = maxOf(overdue.count { settled == null || it.isAfter(settled) }, if (overdue.any { !it.isBefore(asOf.minusDays(SUBSCRIPTION_LATE_DAYS)) }) 1 else 0)
    val comparable = payments.comparable()
    val change = priceChange(payments, asOf)
    val amount = if (payments.isEmpty()) averageAmount() else expectedAmount(comparable, change)
    return RegularPayment(
        source = RegularSource.SUBSCRIPTION,
        id = id,
        type = TransactionType.WITHDRAWAL,
        name = name,
        amount = amount,
        currency = last?.currency ?: currency,
        perYear = perYear,
        dates = overdue.takeLast(late).toDueDates(asOf) + open.filter { it.isAfter(asOf) }.toDueDates(asOf),
        sourceId = last?.sourceId,
        destinationId = last?.destinationId,
        partyId = last?.destinationId,
        partyName = last?.destinationName ?: name,
        foreignAmount = comparable.foreignAmountOf(amount),
        foreignCurrency = last?.foreignCurrency,
        deviation = usualDeviation(comparable.map { it.amount }, change),
        description = last?.description,
        subscriptionIds = setOf(id),
        isSettled = true,
        isFromLiability = last?.isFromLiability == true,
    )
}

/** This subscription by the [series] that is its payment: the price, the days and the account are those that are really paid. */
private fun Subscription.toRegular(series: PaymentSeries, asOf: LocalDate, until: LocalDate): RegularPayment =
    series.toRegular(asOf, until).let { one ->
        one.copy(source = RegularSource.SUBSCRIPTION, id = id, name = name, subscriptionIds = setOf(id), dates = one.dates.filter { endDate?.isBefore(it.date) != true })
    }

private fun PaymentSeries.toRegular(asOf: LocalDate, until: LocalDate): RegularPayment =
    RegularPayment(
        source = RegularSource.FOUND,
        id = key,
        type = type,
        name = party,
        amount = expected,
        currency = currency,
        perYear = BigDecimal(frequency.perYear),
        // More than one is late only when the days since then are not known yet, else the series would have ended.
        dates = dates(until).toDueDates(asOf),
        sourceId = last.sourceId,
        destinationId = last.destinationId,
        partyId = last.partyId,
        partyName = last.partyName,
        foreignAmount = payments.foreignAmountOf(expected),
        foreignCurrency = last.foreignCurrency,
        deviation = deviation,
        description = last.description,
        isFromLiability = last.isFromLiability,
    )

/**
 * What a payment of [amount] is in the foreign currency of the last one: as much as when it last cost the same, else by the
 * rate of the last one. Null when that has none.
 */
private fun List<HistoryEntry>.foreignAmountOf(amount: BigDecimal): BigDecimal? {
    val last = lastOrNull() ?: return null
    val currency = last.foreignCurrency ?: return null
    val foreign = last.foreignAmount ?: return null
    val same = lastOrNull { it.amount.compareTo(amount) == 0 && it.foreignAmount != null && it.foreignCurrency?.sameAs(currency) == true }
    if (same != null) return same.foreignAmount
    if (last.amount.signum() == 0) return null
    return (foreign * amount).divide(last.amount, currency.decimals.coerceIn(0, 8), RoundingMode.HALF_UP)
}

/** These dates as they are due after [asOf]; what should have come already is expected on the first day. */
private fun List<LocalDate>.toDueDates(asOf: LocalDate): List<DueDate> =
    map { if (it.isAfter(asOf)) DueDate(it) else DueDate(asOf.plusDays(1), late = true, dueOn = it) }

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
