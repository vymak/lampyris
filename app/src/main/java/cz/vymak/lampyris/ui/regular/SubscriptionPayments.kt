package cz.vymak.lampyris.ui.regular

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.subscriptions.frequencyStep
import cz.vymak.lampyris.ui.subscriptions.occurrences
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * Which payments belong to a subscription. Firefly III links them with a rule, usually one that takes only the old price,
 * so the first dearer payment is not linked. Pure; the rules are in docs/OUTLOOK_NOTES.md, section 2.3.
 */

/**
 * The payments of a subscription, oldest first: those [linked] to it and those [adopted], which look like its payments but
 * nobody linked them.
 */
@Immutable
class SubscriptionPayments(
    private val linked: List<HistoryEntry>,
    val adopted: List<HistoryEntry> = emptyList(),
    /** Nothing else is bought there, so the amounts of [adopted] are its price and no chance purchase. */
    private val onlyPayments: Boolean = true,
    /** How many days after its due date a payment usually comes; negative when it comes before. */
    private val delay: Long = 0,
) {
    /** So many days after the due date it is not late yet; never negative. */
    val usualDelay: Long get() = delay.coerceAtLeast(0)

    /** So many days off the due date it is expected; before it only when it is by far and more than once. */
    val habit: Long get() = if (delay < -EARLY_DAYS && all.size > 1) delay else usualDelay

    /** Everything that settles a due date. */
    val all: List<HistoryEntry> = if (adopted.isEmpty()) linked else (linked + adopted).sortedBy { it.date }

    /** What tells the price. Among other purchases one amount may be a chance, two equal ones in a row are not. */
    val priced: List<HistoryEntry>
        get() {
            val repeats = adopted.size > 1 && adopted.sortedBy { it.date }.takeLast(2).let { (earlier, later) -> samePrice(earlier.amount, later.amount) }
            return if (onlyPayments || repeats) all else linked
        }

    /** With the payments of a [series] that turned out to be [subscription]. */
    internal fun plus(series: PaymentSeries, subscription: Subscription): SubscriptionPayments {
        val own = all.mapTo(HashSet()) { it.journalId }
        val more = series.payments.filter { it.journalId !in own }
        return SubscriptionPayments(linked, adopted + more, onlyPayments, subscription.usualDelay((all + more).sortedBy { it.date }))
    }

    companion object {
        val None = SubscriptionPayments(emptyList())
    }
}

/** A payment that comes a few days sooner settles its date and moves nothing. */
private const val EARLY_DAYS = 5L

/** Where other things are bought too, an unlinked payment comes at most this many days from its usual day. */
private const val ADOPTED_DAYS_OFF = 5L

/** The same for what is paid less often than every month: a yearly invoice comes a week or two sooner or later. */
private const val ADOPTED_DAYS_OFF_RARE = 15L

/** Other purchases at the same merchant in so many days say that an amount near a due date may be a chance. */
private const val OTHER_PURCHASES_DAYS = 120L

/** How far from the day and the price together an unlinked payment may be when the day itself does not matter. */
private const val LOOSE_DISTANCE = 0.75

/** Payments so many days around a due date tell how late the subscription is usually paid. */
private const val HABIT_DAYS = 45L

/** So many payments with one price beside the linked ones are another service of the same merchant. */
private const val PARALLEL_PAYMENTS = 2

/** A subscription that looks for its payments among those nobody linked. */
private class Claim(
    val id: String,
    val linked: List<HistoryEntry>,
    /** Unlinked withdrawals at the same merchant, in the same currency. */
    val candidates: List<HistoryEntry>,
    /** Due dates no linked payment settles. */
    val open: List<LocalDate>,
    /** Between two due dates. */
    val stepDays: Long,
    /** How many days after its due date a payment usually comes. */
    val habit: Long,
) {
    val daysOff: Long get() = minOf(if (stepDays > 31) ADOPTED_DAYS_OFF_RARE else ADOPTED_DAYS_OFF, stepDays / 2)
}

/** The payments of [subscriptions] by their id, found in [withdrawals] (sorted by date, up to [asOf]). */
internal fun subscriptionPayments(
    subscriptions: List<Subscription>,
    withdrawals: List<HistoryEntry>,
    asOf: LocalDate,
): Map<String, SubscriptionPayments> {
    val (linked, unlinked) = withdrawals.partition { it.subscriptionId != null }
    val linkedById = linked.groupBy { it.subscriptionId.orEmpty() }
    // Names are compared once for each merchant, not for each of thousands of payments.
    val merchants = unlinked.filter { it.hasParty }.groupBy { it.partyId to it.partyName }
    // One that has ended takes nothing more: what goes on at its merchant is something else.
    val (running, ended) = subscriptions.filter { it.id in linkedById }.partition { it.isRunning(asOf) }
    val claims = running.map { it.claim(linkedById.getValue(it.id), merchants, asOf) }

    // When every purchase at the merchant is a payment of a subscription, the day does not matter, as for the linked ones.
    val loose = assign(claims, emptySet(), habit = { 0 }, daysOff = { it.stepDays / 2 }, farthest = LOOSE_DISTANCE)
    val from = asOf.minusDays(OTHER_PURCHASES_DAYS)
    fun Claim.isAlone(adopted: Set<String>) = candidates.none { !it.date.isBefore(from) && it.journalId !in adopted }
    val byLoose = loose.ids()
    val (alone, shared) = claims.partition { it.isAlone(byLoose) }
    val settled = loose.filterKeys { it in alone }
    val strict = assign(shared, settled.ids(), habit = { it.habit }, daysOff = { it.daysOff })
    val byStrict = settled.ids() + strict.ids()
    return claims.associate { claim ->
        val adopted = (settled[claim] ?: strict[claim]).orEmpty()
        claim.id to SubscriptionPayments(claim.linked, adopted, claim in alone || claim.isAlone(byStrict), claim.habit)
    } + ended.associate { it.id to SubscriptionPayments(linkedById.getValue(it.id)) }
}

private fun Map<Claim, List<HistoryEntry>>.ids(): Set<String> = values.flatMapTo(HashSet()) { all -> all.map { it.journalId } }

private fun Subscription.claim(
    linked: List<HistoryEntry>,
    merchants: Map<Pair<String?, String?>, List<HistoryEntry>>,
    asOf: LocalDate,
): Claim {
    val first = linked.first()
    val last = linked.last()
    val purchases = merchants
        .filterKeys { (id, name) -> (id != null && id == last.partyId) || sameParty(name, last.partyName) }
        .values.flatten()
        .filter { it.date.isAfter(first.date) && it.currency.sameAs(last.currency) }
    val step = frequencyStep(repeatFrequency)
    val habit = usualDelay(linked)
    if (purchases.isEmpty() || step == null) return Claim(id, linked, purchases, emptyList(), stepDays = 1, habit = habit)
    val stepDays = ChronoUnit.DAYS.between(asOf, asOf.plus(step.second * (skip.coerceAtLeast(0) + 1), step.first))
    val open = openDates(first.date.plusDays(1), asOf.plusDays(stepDays / 2), linked.map { it.date }).orEmpty()
    // What was paid there also in the periods with a linked payment is another service.
    val beside = purchases.filter { entry -> open.none { abs(ChronoUnit.DAYS.between(it.plusDays(habit), entry.date)) * 2 <= stepDays } }
    val others = beside.filter { one -> beside.count { samePrice(one.amount, it.amount) } >= PARALLEL_PAYMENTS }
    return Claim(
        id = id,
        linked = linked,
        candidates = purchases.filter { entry -> !entry.isOneOf(others) },
        open = open,
        stepDays = stepDays,
        habit = habit,
    )
}

/** Whether it costs the same as the payments of another service; to the cent when that one has a fixed price. */
private fun HistoryEntry.isOneOf(others: List<HistoryEntry>): Boolean {
    val near = others.filter { samePrice(it.amount, amount) }.map { it.amount.stripTrailingZeros() }.toSet()
    return near.size > 1 || amount.stripTrailingZeros() in near
}

/** How many days after its due date a payment usually comes; negative when it comes before. */
internal fun Subscription.usualDelay(paid: List<HistoryEntry>): Long {
    val period = stepDays(paymentsPerYear() ?: return 0)
    val delays = paid.takeLast(6).mapNotNull { entry ->
        occurrences(entry.date.minusDays(HABIT_DAYS), entry.date.plusDays(HABIT_DAYS)).orEmpty()
            .map { ChronoUnit.DAYS.between(it, entry.date) }.minByOrNull { abs(it) }
            // Further away it is from before the first date.
            ?.takeIf { abs(it) * 2 <= period + 1 }
    }.sorted()
    return if (delays.isEmpty()) 0 else delays[(delays.size - 1) / 2]
}

/**
 * Gives each payment that is not [taken] to at most one due date: near the day and near the last linked price, from half to
 * twice of it. All subscriptions together, because two contracts at one insurance company are due on the same day.
 */
private fun assign(
    claims: List<Claim>,
    taken: Set<String>,
    habit: (Claim) -> Long,
    daysOff: (Claim) -> Long,
    farthest: Double = Double.MAX_VALUE,
): Map<Claim, List<HistoryEntry>> {
    val fits = claims.flatMap { claim ->
        val free = claim.candidates.filter { it.journalId !in taken }
        claim.open.flatMap { due ->
            val day = due.plusDays(habit(claim))
            val price = claim.linked.lastOrNull { it.date.isBefore(day) }?.amount?.takeIf { it.signum() > 0 }
            if (price == null) emptyList() else free.mapNotNull { claim.fit(due, day, price, it, daysOff(claim)) }
        }
    }.filter { it.distance <= farthest }
    return pair(fits).entries.groupBy({ it.key.first }, { it.value })
}

private fun Claim.fit(due: LocalDate, day: LocalDate, price: BigDecimal, entry: HistoryEntry, daysOff: Long): Fit<Pair<Claim, LocalDate>, HistoryEntry>? {
    val days = abs(ChronoUnit.DAYS.between(entry.date, day))
    val difference = priceDistance(price, entry.amount)
    return if (days > daysOff || difference == null) null else Fit(this to due, entry, difference + days.toDouble() / stepDays)
}

/** How far [amount] is from [price] as a part of it; null when it is less than a half or more than twice of it. */
internal fun priceDistance(price: BigDecimal, amount: BigDecimal): Double? {
    val two = BigDecimal(2)
    if (price.signum() <= 0 || amount * two < price || amount > price * two) return null
    return (amount - price).abs().toDouble() / price.toDouble()
}
