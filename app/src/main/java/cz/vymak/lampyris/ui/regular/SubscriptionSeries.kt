package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.amountIn
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.subscriptions.averageAmount
import cz.vymak.lampyris.ui.subscriptions.occurrences
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil

/*
 * Which of the series of the history are the payments of a subscription although nothing says so, and which of them are over with
 * one or with a recurring transaction. Pure; the rules are in docs/OUTLOOK_NOTES.md, section 2.3.
 */

/** The day (by this or half a period) and the price of a payment known by its name may differ together by so much. */
private const val NAMED_DAYS = 31L
private const val NAMED_FIT = 0.75

/** A name says more than any price and day. */
private const val CALLED_LIKE = 10.0

/** A series that cost what the subscription says before is further than one that still does. */
private const val ROSE = 1.0

/** So many of its last due dates say whether a subscription known by nothing but its day and price has payments of its own. */
private const val COMPARED_DUES = 3

/** The invoice for the last weeks of a contract, or the charge of its notice, is paid at most so many days after the end. */
private const val LAST_INVOICE_DAYS = 60L

private val PaymentSeries.stepDays: Double get() = stepDays(BigDecimal(frequency.perYear))

internal fun List<HistoryEntry>.journals(): Set<String> = flatMapTo(HashSet()) { it.journalIds }

internal fun Subscription.isCalledLike(series: PaymentSeries): Boolean = sameParty(name, series.party) || sameParty(name, series.last.description)

/** What comes every four weeks looks like a monthly payment in the history. */
internal fun Subscription.isAsOftenAs(series: PaymentSeries): Boolean =
    paymentsPerYear()?.let { it.signum() > 0 && series.frequency.perYear / it.toDouble() in AS_OFTEN } == true

internal fun Subscription.isPricedLike(series: PaymentSeries): Boolean =
    series.currency.sameAs(currency) && series.expected in aboutPrice(amountMin, amountMax)

/** Whether [entry] costs what the subscription says. */
internal fun Subscription.costsAs(entry: HistoryEntry): Boolean = entry.currency.sameAs(currency) && entry.amount in aboutPrice(amountMin, amountMax)

/** Whether [series] cost that twice in a row: a chance, or what else is on a receipt, makes any sum once. */
private fun Subscription.onceCostAs(series: PaymentSeries): Boolean = series.payments.zipWithNext().any { (a, b) -> costsAs(a) && costsAs(b) }

/** Whether each of its last two payments has a split that does: the rent, when the services come with it every month. */
private fun Subscription.partCostsAs(series: PaymentSeries): Boolean =
    series.payments.size > 1 && series.payments.takeLast(2).all { one -> one.splits.size > 1 && one.splits.any(::costsAs) }

/**
 * The withdrawals of these payments nobody has linked, by their transactions: an instalment of a mortgage has the principal for
 * one payee and the interest for another one.
 */
internal fun List<HistoryEntry>.unlinkedSplits(): Map<String, List<HistoryEntry>> =
    filter { it.type == TransactionType.WITHDRAWAL && it.subscriptionId == null }.groupBy { it.groupId }

/** A [series] that may be the payment of a subscription, told from another one by itself, not by what is in it. */
private class Candidate(val series: PaymentSeries) {
    val groupId: String get() = series.last.groupId
}

/**
 * The [active] series that is the payment of a subscription of [running] although nothing says so: of one just added for a
 * payment that has been coming all along, or of one whose payments are no longer linked to it. [known]: all payments; [splits]:
 * see [unlinkedSplits]; [ofRecurrences]: the journals recurring transactions have made.
 */
internal fun seriesOfSubscriptions(
    running: List<Subscription>,
    linked: Map<String, SubscriptionPayments>,
    active: List<PaymentSeries>,
    known: List<HistoryEntry>,
    splits: Map<String, List<HistoryEntry>>,
    ofRecurrences: Set<String>,
    knownUntil: KnownUntil,
    asOf: LocalDate,
): Map<String, PaymentSeries> {
    val taken = running.flatMap { linked[it.id]?.all.orEmpty() }.journals()
    val free = active.filter { it.type == TransactionType.WITHDRAWAL && it.last.journalId !in taken }.map(::Candidate)
    val unlinked by lazy { known.filter { it.type == TransactionType.WITHDRAWAL && it.subscriptionId == null && it.journalId !in taken } }
    val named = HashMap<String, List<Set<String>>>()

    // Whether it has payments of its own which are only too few or too different for a series.
    fun Subscription.isPaidByName(series: PaymentSeries): Boolean {
        val own = series.payments.journals()
        return named.getOrPut(id) { paymentsToItsName(unlinked, knownUntil, asOf).map { it.journals() } }.any { paid -> paid.none { it in own } }
    }

    fun fitOf(one: Subscription, candidate: Candidate): Fit<String, Candidate>? {
        val distance = one.distanceTo(candidate.series, linked[one.id] ?: SubscriptionPayments.None, ofRecurrences) ?: return null
        // Below zero it is called like the subscription, else only the day and the price say that it may be it.
        return if (distance >= 0 && one.isPaidByName(candidate.series)) null else Fit(one.id, candidate, distance)
    }
    val single = running.flatMap { one -> free.mapNotNull { fitOf(one, it) } }
    val bySingle = pair(single)

    // Without a linked payment it may be for a whole transaction, when that is nearer to its price than the splits that fit it and
    // when none of them is the payment of another subscription.
    fun Subscription.priceOff(series: PaymentSeries) =
        if (isPricedLike(series)) 0.0 else priceDistance(averageAmount(), series.expected) ?: Double.POSITIVE_INFINITY
    val wholes = free.mapNotNull { it.series.byTransactions(splits, asOf)?.let(::Candidate) }.flatMap { whole ->
        running.filter { it.id !in linked }.mapNotNull { one ->
            val isNearer = single.all { it.place != one.id || it.payment.groupId != whole.groupId || one.priceOff(whole.series) < one.priceOff(it.payment.series) }
            val isOfOthers = bySingle.any { (id, other) -> id != one.id && other.groupId == whole.groupId }
            if (isNearer && !isOfOthers && (one.isCalledLike(whole.series) || one.onceCostAs(whole.series))) fitOf(one, whole) else null
        }
    }
    if (wholes.isEmpty()) return bySingle.mapValues { it.value.series }
    fun Fit<String, Candidate>.isInWhole() = wholes.any { it.place == place && it.payment.groupId == payment.groupId }
    return pair(single.filter { !it.isInWhole() } + wholes).mapValues { it.value.series }
}

/**
 * This series with whole transactions in place of its payments, for a subscription whose price is that of all their [splits], see
 * [unlinkedSplits]. Null when its last two payments are not both a part of such a transaction.
 */
private fun PaymentSeries.byTransactions(splits: Map<String, List<HistoryEntry>>, asOf: LocalDate): PaymentSeries? {
    fun splitsOf(entry: HistoryEntry) = splits[entry.groupId].orEmpty()
    if (payments.takeLast(2).any { splitsOf(it).size < 2 }) return null
    val whole = payments.map { one ->
        if (splitsOf(one).size < 2) one else splitsOf(one).together().copy(description = one.description, destinationId = one.destinationId, destinationName = one.destinationName)
    }
    val change = priceChange(whole, BigDecimal(frequency.perYear), asOf)
    return copy(payments = whole, priceChange = change, expected = expectedAmount(whole, change), deviation = usualDeviation(whole.map { it.amount }, change))
}

/**
 * The payments of each payee called like this subscription who has got one for each of its last due dates, from half to twice its
 * price on any day, one of them nearer, and hardly anything else. A new contract often begins with a fee or half a month, which
 * is no series yet.
 */
private fun Subscription.paymentsToItsName(unlinked: List<HistoryEntry>, knownUntil: KnownUntil, asOf: LocalDate): List<List<HistoryEntry>> {
    val step = stepDays(paymentsPerYear() ?: return emptyList())
    val off = daysOff(step).toLong()
    val price = averageAmount()
    val from = asOf.minusDays(ceil(step * (COMPARED_DUES + 2)).toLong())
    return unlinked.filter { it.date.isAfter(from) }.groupBy { it.destinationName }.filterKeys { sameParty(name, it) }.values.mapNotNull { paid ->
        val own = paid.filter { it.currency.sameAs(currency) && priceDistance(price, it.amount) != null }
        val last = own.lastOrNull()
        if (last == null || own.size * 2 < paid.size) return@mapNotNull null
        // It has not stopped since then.
        val knownDay = last.sourceId?.let(knownUntil::knownDay) ?: asOf
        if (last.date.isBefore(knownDay.minusDays(ceil(step * 1.5).toLong()))) return@mapNotNull null
        val until = last.date.plusDays(off)
        val dues = occurrences(until.minusDays(ceil(step * COMPARED_DUES).toLong()), until).orEmpty().takeLast(COMPARED_DUES)
        if (dues.isEmpty()) return@mapNotNull null
        val since = own.filter { !it.date.isBefore(dues.first().minusDays(off)) }
        val periods = 1 + since.zipWithNext().count { (a, b) -> ChronoUnit.DAYS.between(a.date, b.date) * 2 > step }
        // Something else once bought at such a name differs both in the price and in the day.
        val isNear = since.any { one ->
            dues.any { (priceDistance(price, one.amount) ?: LOOSE_FIT) + abs(ChronoUnit.DAYS.between(it, one.date)) / DAYS_IN_MONTH <= LOOSE_FIT }
        }
        own.takeIf { isNear && periods >= dues.size }
    }
}

/**
 * How far [series] is from this subscription with its [own] payments; null when it is something else. They are paid as often.
 * Without a payment of its own the subscription is known by the day and the price it was given, else by its name: then the price
 * may have changed, or the day may be any, but it must not be paid beside the series. It may be for one split of the payment
 * only, unless [ofRecurrences] has it: then the user keeps all of it already, and that price is a chance.
 */
private fun Subscription.distanceTo(series: PaymentSeries, own: SubscriptionPayments, ofRecurrences: Set<String>): Double? {
    if (!isAsOftenAs(series)) return null
    val around = maxOf(NAMED_DAYS, (series.stepDays / 2).toLong() + 1)
    // The last payments may come after its end.
    val days = copy(endDate = null).occurrences(series.next.minusDays(around), series.next.plusDays(around)).orEmpty()
        .minOfOrNull { abs(ChronoUnit.DAYS.between(it, series.next)) } ?: return null
    val off = days.toDouble() / around
    if (isCalledLike(series)) {
        val price = own.priced.lastOrNull()?.let { it.amount to it.currency } ?: (averageAmount() to currency)
        val expected = amountIn(price.second, series.expected, series.currency, series.last.foreignAmount, series.last.foreignCurrency)
        val difference = when {
            isPricedLike(series) -> 0.0
            expected == null -> UNKNOWN_PRICE
            else -> priceDistance(price.first, expected)
        }
        // A subscription without any payment often says the day it was added on.
        val fits = difference != null && (own.all.isEmpty() || difference == 0.0 || difference + off <= NAMED_FIT)
        if (fits && !series.isPaidBeside(own.all)) return checkNotNull(difference) + off - CALLED_LIKE
    }
    if (own.all.isNotEmpty() || days > SAME_DAY) return null
    if (isPricedLike(series)) return off
    if (series.last.journalId !in ofRecurrences && partCostsAs(series)) return off + ROSE
    // It was made for the steady price before the last rise, and before that.
    return (off + ROSE).takeIf { date?.isAfter(series.last.date) != true && onceCostAs(series) }
}

/** Whether something else than the payments of this series was [paid] in one of their periods. */
private fun PaymentSeries.isPaidBeside(paid: List<HistoryEntry>): Boolean {
    val own = payments.journals()
    return paid.any { one -> one.journalId !in own && payments.any { abs(ChronoUnit.DAYS.between(it.date, one.date)) * 2 <= stepDays } }
}

/**
 * Those of these active series that go on as parts of [payments], of a subscription: linked for the first time, the splits of one
 * transaction became one payment, which goes by the payee of the largest one, so the others seem to have stopped just before it.
 * Each part stands for the nearest one only, because a bank may also get a loan. It comes about when it was expected, or up to
 * half a period off when the last transaction with it cost as much altogether. [splits]: see [unlinkedSplits].
 */
internal fun List<PaymentSeries>.goingOnIn(payments: List<HistoryEntry>, splits: Map<String, List<HistoryEntry>>): List<PaymentSeries> {
    val wholes = payments.filter { it.splits.size > 1 }
    if (wholes.isEmpty()) return emptyList()
    val withdrawals = filter { it.type == TransactionType.WITHDRAWAL }.map(::Candidate)
    // The series of the largest part has the whole payment itself.
    val wholeOf = HashMap<Candidate, HistoryEntry>()
    for (one in withdrawals) wholes.firstOrNull { whole -> one.series.payments.any { it.journalId == whole.journalId } }?.let { wholeOf[one] = it }
    val fits = withdrawals.flatMap { one ->
        wholeOf[one]?.let { own -> return@flatMap listOf(Fit(own.splits.maxBy { it.amount }.journalId, one, -1.0)) }
        val series = one.series
        val last = series.last
        fun isLike(part: HistoryEntry) = ((last.destinationId != null && part.destinationId == last.destinationId) || sameParty(part.destinationName, series.party)) &&
            part.currency.sameAs(series.currency) && priceDistance(series.expected, part.amount) != null
        val first = wholes.firstOrNull { it.splits.any(::isLike) }?.takeIf { it.date.isAfter(last.date) } ?: return@flatMap emptyList()
        val step = series.stepDays
        val days = abs(ChronoUnit.DAYS.between(first.date, series.next))
        val before = splits[last.groupId].orEmpty()
        // What comes once a quarter is less exact than what comes every month.
        val farthest = if (before.size > 1 && samePrice(before.total(), first.amount)) step / 2 else maxOf(daysOff(step), step / 6)
        if (days > farthest) return@flatMap emptyList()
        first.splits.filter(::isLike).map { Fit(it.journalId, one, checkNotNull(priceDistance(series.expected, it.amount)) + days / step) }
    }
    return pair(fits).values.filter { it !in wholeOf }.map { it.series }
}

/**
 * These found series with those that only show without the [owned] payments of subscriptions to the same payees: of two contracts
 * paid on one day the history takes one for the new price of the other, or finds nothing when they cost about the same. So one that
 * is found already may have only its last payments. At least two of its price have come beside the payments of a subscription; for
 * one that was there before these see [isOther].
 */
internal fun List<PaymentSeries>.withBeside(known: List<HistoryEntry>, owned: Set<String>, asOf: LocalDate, knownUntil: KnownUntil): List<PaymentSeries> {
    fun HistoryEntry.payee() = destinationId ?: destinationName.orEmpty()
    val withdrawals = known.filter { it.type == TransactionType.WITHDRAWAL && !it.isBought }
    val paid = withdrawals.filter { it.journalId in owned }.groupBy { it.payee() }
    val others = withdrawals.filter { it.subscriptionId == null && it.journalId !in owned && it.payee() in paid }
    // Its next payment is the first one of a subscription: it goes on there.
    fun PaymentSeries.isLinkedNow(own: List<HistoryEntry>) = own.filter { it.subscriptionId != null }.groupBy { it.subscriptionId }.values.any { ofOne ->
        val first = ofOne.first()
        val difference = priceDistance(expected, first.amount)
        first.date.isAfter(last.date) && difference != null && fitOf(difference, abs(ChronoUnit.DAYS.between(next, first.date)), stepDays) != null
    }
    val beside = findSeries(others, asOf).map { it.asKnownBy(knownUntil) }.filter { series ->
        val payee = series.last.payee()
        val own = paid[payee].orEmpty()
        series.active && !series.isLinkedNow(own) && series.payments.filter { priceDistance(series.expected, it.amount) != null }
            .count { one -> own.any { abs(ChronoUnit.DAYS.between(one.date, it.date)) * 2 <= series.stepDays } } >= 2 &&
            series.isOther(own.first(), others.filter { it.payee() == payee })
    }
    fun PaymentSeries.size() = payments.count { it.journalId !in owned }
    val longer = beside.filter { one -> none { it.last.journalId == one.last.journalId && it.size() >= one.size() } }
    val last = longer.mapTo(HashSet()) { it.last.journalId }
    return filter { it.last.journalId !in last } + longer
}

/**
 * Whether this series, found among the [unlinked] payments to one payee, is not only what a subscription there cost before the
 * [first] payment it has, with a few chance purchases since then: it begins with that one, or it costs the same since then too, or
 * something like that payment was paid beside it before, in the same transaction or by itself.
 */
private fun PaymentSeries.isOther(first: HistoryEntry, unlinked: List<HistoryEntry>): Boolean {
    val early = payments.filter { it.date.isBefore(first.date) }
    val isSteady = payments.zipWithNext().count { (a, b) -> !b.date.isBefore(first.date) && samePrice(a.amount, b.amount) } >= 2
    if (early.isEmpty() || isSteady) return true
    fun isLike(entry: HistoryEntry) = priceDistance(first.amount, entry.amount) != null
    val own = payments.mapTo(HashSet()) { it.journalId }
    val beside = unlinked.count { it.date.isBefore(first.date) && it.journalId !in own && isLike(it) } + early.count { it.splits.size > 1 && it.splits.any(::isLike) }
    return beside * 2 >= early.size
}

/**
 * Whether this series is over since [end]. What is paid in arrears has its last invoice after it; when a monthly one ends before
 * the day it is paid on, so has the month before, and both come until the end of the next month. After them there may be a
 * settlement for another price than the steady one. Anything more says that it goes on, and so does a payment more than [days]
 * later.
 */
private fun PaymentSeries.isOverBy(end: LocalDate, days: Long = LAST_INVOICE_DAYS): Boolean {
    if (last.date.isAfter(end.plusDays(days))) return false
    val later = payments.filter { it.date.isAfter(end) }
    val (earlier, before) = payments.takeLast(3)
    val isSettled = later.size > 1 && samePrice(earlier.amount, before.amount) && !samePrice(before.amount, last.amount)
    val invoices = if (isSettled) later.dropLast(1) else later
    return invoices.size <= 1 ||
        (invoices.size == 2 && frequency == SeriesFrequency.MONTHLY && !invoices.last().date.isAfter(YearMonth.from(end).plusMonths(1).atEndOfMonth()))
}

/** The same for an end date somebody has set: what is paid once a year comes less exactly. */
private fun PaymentSeries.isOverByDate(end: LocalDate): Boolean = isOverBy(end, maxOf(LAST_INVOICE_DAYS, (stepDays / 2).toLong()))

/**
 * Whether [series] was the payment of this subscription, which does not run any more, and is over with it: since its end date, or,
 * switched off, since the day it was last changed. When nobody knows that day, only what goes on without its link is not over. For
 * the look back it was still on before that day. [own]: its payments. One of its name that is none of them is another contract,
 * the new rent called like the old one, unless only the merchant has another name now: it is over at most until something is
 * paid again.
 */
internal fun Subscription.endedWith(series: PaymentSeries, own: List<HistoryEntry>, asOf: LocalDate): Boolean {
    if (series.type != TransactionType.WITHDRAWAL) return false
    val last = series.last
    val wasLinked = series.payments.any { it.subscriptionId == id }
    val changed = updatedOn
    // The price may have risen; without any day a new contract of that name has to be told by it.
    fun hasPrice() = isPricedLike(series) || ((active || changed != null) && priceDistance(averageAmount(), series.expected) != null)
    val isNamed = !wasLinked && isCalledLike(series) && isAsOftenAs(series) && hasPrice() && !series.isPaidBeside(own)
    if (!wasLinked && !isNamed) return false
    val end = if (active) endDate else changed
    fun isRenamed(before: HistoryEntry) = before.destinationId != last.destinationId && sameParty(name, before.destinationName) && sameParty(name, last.destinationName)
    if (isNamed && own.isNotEmpty() && end != null && !isRenamed(own.last())) return !end.isAfter(asOf) && !last.date.isAfter(end)
    if (active) return endDate?.let(series::isOverByDate) == true
    if (changed != null) return !changed.isAfter(asOf) && series.isOverBy(changed)
    return isNamed || last.subscriptionId == id
}

/** Whether [series] was made by this recurring transaction, which has made all it should by [asOf]. */
internal fun Recurrence.finishedWith(series: PaymentSeries, asOf: LocalDate): Boolean {
    val end = lastMade ?: repeatUntil ?: return false
    return !end.isAfter(asOf) && parts().any { it.isTo(series.last) && it.hasPriceOf(series.last) } && series.isOverByDate(end)
}
