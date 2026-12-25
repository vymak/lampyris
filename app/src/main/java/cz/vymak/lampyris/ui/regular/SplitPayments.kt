package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.insights.sameAs
import java.math.BigDecimal

/*
 * One payment may be entered as several splits of one transaction: a rent and its services, the principal and the interest of a
 * mortgage. Pure; the rules are in docs/OUTLOOK_NOTES.md, section 2.
 */

/** How the user keeps splits to one payee: as contracts that are only paid at once, or as one payment. */
internal enum class Kept { APART, TOGETHER }

/** So many payments around a transaction say what is usual there; a shop has hundreds of them. */
private const val LOOKED_AT = 12

/** No bill comes in more splits than these: that is a receipt entered by its items, and looking for a rhythm in them takes long. */
private const val MOST_SPLITS = 8

/** What came instead of a part that costs at most this much of the rest leaves no gap in the price. */
private val SMALL_PART = BigDecimal("0.1")

/** Extras that cost at most this much of the rest are those of a bill that varies. */
private val VARYING_PART = BigDecimal("0.25")

/** What is called the same goes on while it costs at most so many times more or less: a cover is no next part of a phone. */
private val NAMED_STEP = BigDecimal(4)

/**
 * These entries (sorted by date) by whole payments: the splits of one transaction linked to one subscription whatever their
 * payee, the others when they have the same one. They stay apart
 * - when they are incomes, because a salary and a bonus are two kinds of them;
 * - when some of them are paid there without the others otherwise (before, or after the first ones) and these come only this
 *   once: a phone bought with the monthly bill is no new price of the bill, and no payment of its subscription;
 * - when only one of them is regular, and all of them together are not: a tariff with other extras every month;
 * - when they are contracts paid at once, which [howKept] says of the splits nobody has linked and all of them together.
 *
 * More than [MOST_SPLITS] to one payee are always one payment. A [completed] split is a part of the payment it is linked to,
 * however much it costs ([withAllParts]).
 */
internal fun List<HistoryEntry>.asPayments(
    completed: Set<String> = emptySet(),
    howKept: (List<HistoryEntry>, HistoryEntry) -> Kept? = { _, _ -> null },
): List<HistoryEntry> {
    val transactions = groupBy { it.groupId }.filterValues { it.size > 1 }
    if (transactions.isEmpty()) return this
    val partlyLinked = transactions.filterValues { splits -> splits.any { it.subscriptionId != null } }.keys
    val changed = HashMap<String, HistoryEntry>()
    val gone = HashSet<String>()
    for (ofOne in filter { it.type != TransactionType.DEPOSIT }.groupBy { it.who() }.values) {
        if (ofOne.none { it.groupId in transactions }) continue
        val groups = ofOne.groupBy { it.groupId }.values.toList()
        val wholes = groups.map { it.together() }
        val linked = linkedToPayeeOf(wholes.first())
        val paid = ArrayList<HistoryEntry>()
        groups.forEachIndexed { index, splits ->
            val together = wholes[index]
            if (splits.size == 1 || splits.size > MOST_SPLITS) {
                paid += together
                if (splits.size > 1) changed[splits.first().journalId] = together
                splits.drop(1).mapTo(gone) { it.journalId }
                return@forEachIndexed
            }
            if (together.subscriptionId == null && howKept(splits, together) == Kept.APART) {
                paid += splits
                return@forEachIndexed
            }
            // Beside a linked split they are something else than what is linked.
            val toSame = if (together.groupId in partlyLinked) emptyList() else linked
            val before = (toSame.filter { it.date.isBefore(together.date) }.takeLast(LOOKED_AT) + paid.takeLast(LOOKED_AT)).sortedByDescending { it.date }
            val after = wholes.subList(index + 1, minOf(index + 1 + LOOKED_AT, wholes.size))
            val isKnown = before.any { one -> samePrice(one.amount, together.amount) || splits.any { one.hasSplit(it.amount) } }
            val near = if (isKnown) before else after
            val known = ownSplits(splits, together, near)
            val lost = splits.filter { it.journalId in completed }
            val instead = if (known.size == splits.size && lost.isEmpty()) withoutInstead(splits, near) else null
            val usual = instead?.own ?: known
            // Without a part that has lost its link, what is left is not the payment.
            val isTorn = lost.any { one -> usual.none { it === one } }
            fun next() = after.filter { one -> samePrice(one.amount, together.amount) || usual.any { one.hasSplit(it.amount) } }
            val own = if (isTorn || (usual.size < splits.size && goesOn(splits, usual, next()))) splits else usual
            val payment = if (own.size < splits.size && instead != null) instead.payment else own.together()
            paid += payment
            changed[own.first().journalId] = payment
            own.drop(1).mapTo(gone) { it.journalId }
            for (rest in splits.filter { one -> own.none { it === one } }) {
                // What is paid there by itself too is a payment of its own, unless it only costs the same.
                val isContract = near.any { it.splits.size == 1 && samePrice(it.amount, rest.amount) } && own.none { samePrice(it.amount, rest.amount) }
                changed[rest.journalId] = rest.copy(subscriptionId = null, isBought = !isContract)
            }
        }
        // A tariff with other extras every month is regular at least by itself, unless the user keeps all of it as one payment: two
        // contracts may be paid together only for two months now.
        val last = paid.lastOrNull { it.splits.size in 2..MOST_SPLITS }?.takeIf { it.subscriptionId == null } ?: continue
        val fixed = (if (howKept(last.splits, last) == Kept.TOGETHER) null else fixedParts(paid)) ?: continue
        if (isRegular(paid, last.groupId) || !isRegular(fixed, last.groupId)) continue
        paid.forEachIndexed { index, payment ->
            for (split in payment.splits) {
                gone -= split.journalId
                if (split.journalId == fixed[index].journalId) changed -= split.journalId else changed[split.journalId] = split.copy(isBought = true)
            }
        }
    }
    return mapNotNull { if (it.journalId in gone) null else changed[it.journalId] ?: it }
}

/** Whether one of the splits of this payment cost [price]; its total may be about as much by chance. */
private fun HistoryEntry.hasSplit(price: BigDecimal): Boolean = splits.any { samePrice(it.amount, price) }

/**
 * Those of the [splits] that are the payment; the others were only bought with it. Usually all of them [together] are.
 * [payments] to the same one, the nearest first, say it: whether something else came with the last one for the price of a split.
 * It need not be the very last one: an operator sells covers too and a landlord gets the energies. What was paid more than once
 * goes first, but not before what all of them together have cost as often.
 */
private fun ownSplits(splits: List<HistoryEntry>, together: HistoryEntry, payments: List<HistoryEntry>): List<HistoryEntry> {
    fun times(price: BigDecimal) = payments.count { samePrice(it.amount, price) }
    val known = splits.map { split -> split to payments.indexOfFirst { it.hasSplit(split.amount) } }.filter { it.second >= 0 }

    // With a few crowns beside it a bill came alone just as well, unless something else comes with it every month.
    fun isAlone(split: HistoryEntry): Boolean {
        val having = payments.filter { it.hasSplit(split.amount) }
        return having.count { samePrice(it.amount, split.amount) } * 2 > having.size
    }
    val alone = known
        .filter { (split, place) -> samePrice(payments[place].amount, split.amount) && (payments[place].splits.size == 1 || isAlone(split)) }
        .minWithOrNull(compareBy({ (split, _) -> times(split.amount) <= 1 }, { (_, place) -> place }))?.first
    fun seen(split: HistoryEntry) = payments.count { it.hasSplit(split.amount) }
    // A cover may have cost by chance what the extras do this time.
    if (alone != null && splits.all { seen(it) <= seen(alone) }) {
        return if (times(together.amount) < times(alone.amount)) listOf(alone) else splits
    }
    val usual = known.minOfOrNull { it.second }?.let(payments::get) ?: return splits
    return asUsual(splits, usual)
}

/**
 * [splits] without those the [usual] payment has not, as long as the rest costs more nearly what it did: then a part that was
 * divided stays.
 */
private fun asUsual(splits: List<HistoryEntry>, usual: HistoryEntry): List<HistoryEntry> {
    fun off(list: List<HistoryEntry>) = (list.total() - usual.amount).abs()
    var own = splits
    while (own.size > usual.splits.size) {
        val fewer = own.map { one -> own.filter { it !== one } }.minBy(::off)
        if (off(fewer) >= off(own)) break
        own = fewer
    }
    return own
}

/** The splits that are the [payment], which costs what it does usually. */
private class Instead(val own: List<HistoryEntry>, val payment: HistoryEntry)

/**
 * The payment in [splits] when something for more than twice as much came instead of its usual part: a settlement instead of the
 * services is no new rent. It costs what the last two of [payments] with the same splits did; null when these are not one price,
 * because then a single payment says nothing about the next one.
 */
private fun withoutInstead(splits: List<HistoryEntry>, payments: List<HistoryEntry>): Instead? {
    val alike = payments.filter { one -> splits.any { one.hasSplit(it.amount) } }.take(2)
    if (alike.size < 2) return null
    val (usual, before) = alike
    if (!samePrice(before.amount, usual.amount)) return null
    val own = splits.filter { usual.hasSplit(it.amount) }
    val kept = own.total()
    val rest = usual.amount - kept
    val bought = splits.total() - kept
    if (rest.signum() <= 0 || bought <= rest * BigDecimal(2) || bought <= kept * VARYING_PART) return null
    val payment = own.together()
    if (rest <= kept * SMALL_PART) return Instead(own, payment)
    val asUsual = payment.copy(amount = usual.amount, foreignAmount = usual.foreignAmount, foreignCurrency = usual.foreignCurrency, inPrimary = usual.inPrimary, parts = own)
    return Instead(own, asUsual)
}

/**
 * Whether what comes with the [usual] ones of the [splits] goes on in the [next] payments to the same one, so it was no purchase:
 * for the same sum, called the same, or twice more for about as much. The energies never cost the same, but a cover may be
 * bought a month after a phone.
 */
private fun goesOn(splits: List<HistoryEntry>, usual: List<HistoryEntry>, next: List<HistoryEntry>): Boolean {
    val later = next.take(2).map { it.splits }
    if (later.isEmpty() || later.first().size < splits.size) return false
    if (samePrice(later.first().total(), splits.total())) return true
    fun List<HistoryEntry>.others() = filter { one -> usual.none { samePrice(it.amount, one.amount) } }
    val rest = splits.others()
    val others = later.map { it.others() }
    val names = rest.mapTo(HashSet()) { textKey(it.description) } - usual.map { textKey(it.description) }.toSet() - ""
    fun List<HistoryEntry>.called() = filter { textKey(it.description) in names }.total()
    val (now, then) = rest.called() to others.first().called()
    if (then.signum() > 0 && then * NAMED_STEP >= now && then <= now * NAMED_STEP) return true
    fun areAlike(one: List<HistoryEntry>, other: List<HistoryEntry>) = priceDistance(one.total(), other.total()) != null
    return others.size > 1 && later[1].size >= splits.size && areAlike(rest, others[0]) && areAlike(others[0], others[1])
}

/** Whether [payments] (sorted by date) of one payee are regular and the one with the transaction [groupId] is among them. */
private fun isRegular(payments: List<HistoryEntry>, groupId: String): Boolean =
    findSeries(payments, payments.last().date).any { series -> series.payments.any { it.groupId == groupId } }

/** [paid] with the split for a fixed price of each that has several, when half of these at least have one; else null. */
private fun fixedParts(paid: List<HistoryEntry>): List<HistoryEntry>? {
    val inSplits = paid.filter { it.splits.size > 1 }
    val (price, most) = inSplits.flatMap { one -> one.splits.map { it.amount.stripTrailingZeros() }.distinct() }.groupingBy { it }.eachCount().maxBy { it.value }
    return if (most * 2 < inSplits.size) null else paid.map { one -> one.splits.minBy { (it.amount - price).abs() } }
}

/** Every price from [min] to [max], or as good as one of them ([samePrice]). */
internal fun aboutPrice(min: BigDecimal, max: BigDecimal): ClosedRange<BigDecimal> = min * BigDecimal("0.98")..max * BigDecimal("1.02")

/** Splits of one transaction with the same one are one payment. Everybody without a name is on the one cash account. */
private fun HistoryEntry.who(): List<Any?> = listOf(type, currency.code.uppercase(), ownAccountId, subscriptionId) + when {
    subscriptionId != null && type == TransactionType.WITHDRAWAL -> listOf(null, null)
    hasParty -> listOf(partyId ?: partyName, null)
    else -> listOf(partyId ?: partyName, textKey(description))
}

/**
 * The payments linked to a subscription to the payee of [payment], which nobody has linked: a receipt with the dearer service on
 * it is not all the service.
 */
private fun List<HistoryEntry>.linkedToPayeeOf(payment: HistoryEntry): List<HistoryEntry> =
    if (payment.subscriptionId != null || !payment.hasParty) {
        emptyList()
    } else {
        filter { it.subscriptionId != null && it.type == payment.type && it.partyId == payment.partyId && it.currency.sameAs(payment.currency) }
            .groupBy { it.groupId }.values.map { it.together() }
    }

/** The payment these splits make: called like the largest one and known by the last one. */
internal fun List<HistoryEntry>.together(): HistoryEntry {
    if (size == 1) return first()
    val splits = flatMap { it.splits }
    val foreign = splits.first().foreignCurrency?.takeIf { currency -> splits.all { it.foreignAmount != null && it.foreignCurrency?.sameAs(currency) == true } }
    val largest = splits.maxBy { it.amount }
    val converted = splits.mapNotNull { it.inPrimary?.amount }
    return largest.copy(
        journalId = splits.last().journalId,
        amount = splits.total(),
        foreignAmount = if (foreign == null) null else splits.fold(BigDecimal.ZERO) { sum, one -> sum + (one.foreignAmount ?: BigDecimal.ZERO) },
        foreignCurrency = foreign,
        inPrimary = largest.inPrimary?.takeIf { converted.size == splits.size }?.copy(amount = converted.fold(BigDecimal.ZERO, BigDecimal::add)),
        parts = splits,
    )
}
