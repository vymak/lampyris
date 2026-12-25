package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.insights.sameAs
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/*
 * The parts of a payment the server has not linked to its subscription. Pure; the rules are in docs/OUTLOOK_NOTES.md, section 2.
 */

/** The [entries] with the links they should have; [completed]: the journals of the splits that got one here. */
internal class LinkedParts(val entries: List<HistoryEntry>, val completed: Set<String>)

/** Two of what a split may be the next payment of fit the same: what was on the bill before comes first, then what the user keeps. */
private const val ON_BILL = -2e-6
private const val KEPT = -1e-6

/** What costs the same as before stays in its place, though two others together would be nearer then. */
private const val SAME_PRICE_FIRST = 0.5

/** What nobody has linked bill after bill stays what it is, however its price moves. */
private const val REGULAR_FIRST = 1.0

/** A linked split that costs so much more or less than the part before may be something else that was bought with it. */
private const val OTHER_PART_PRICE = 0.25

/** Further than any price a split may have in the place of another one. */
private const val NEW_PART = 2.0

/** Of what is paid less often than this the history has only a few payments. */
private const val RARE_DAYS = 45

/** Two ways that differ less are the same. */
private const val EPSILON = 1e-9

/** For so many periods a subscription waits for a payment, or for a part that has not come. */
private const val KNOWN_PERIODS = 3

/**
 * A part of the payments of a subscription: its last [split], how many of the [bills] since it was there first had it [linked],
 * and whether the last one is linked only here ([isCompleted]).
 */
private class Part(val split: HistoryEntry, val linked: Int, val bills: Int, val isCompleted: Boolean)

/**
 * The payments of a subscription until the last one, on [date], by their transactions ([groups]). [isRare]: it is paid so seldom
 * that one payment has to be enough. [isOnBill]: something else was in the last transaction, or it had more parts: only then its
 * next one is looked for here.
 */
private class Payments(val date: LocalDate, val groups: List<String>, val parts: List<Part>, isRare: Boolean, val isOnBill: Boolean) {
    val groupId: String get() = groups.last()

    /** Something linked once by chance, or every third month, does not belong to every payment. */
    val regular: List<Part> = parts.filter { it.linked * 2 > it.bills && (it.linked > 1 || (isRare && it.linked == groups.size)) }

    /** What the last payment was made of. */
    val whole: List<HistoryEntry> = regular.map { it.split }.filter { it.groupId == groupId }
}

/** Something a split may be the next payment of: a [part] of the payment of the subscription [owner], or anything else (null). */
private class Place(val owner: String?, val part: HistoryEntry?)

/**
 * What the splits of one transaction are: those of each subscription, each with the part whose place it took, and those that are
 * nothing known. [again]: how many of them were there on the last bills.
 */
private class Bill(val own: Map<String, List<Pair<HistoryEntry, HistoryEntry>>>, val rest: List<HistoryEntry>, val again: Int)

/** The splits that take places anew, and how much further from their places all of them are then. */
private class Moves(val splits: Map<Place, HistoryEntry>, val distance: Double)

/** How far the nearest way to a place is, and the place whose split moves there; null for the one that has none yet. */
private class Way(val distance: Double, val from: Place?)

/**
 * These entries (sorted by date) with the parts of the payments of [running] subscriptions that nobody linked. A rule looks at
 * every split by itself, so when one gets dearer it may take only the others, or none. The payments before say which parts there
 * are: a split takes the place of the one with its payee and about its price, unless it fits something else better. A transaction
 * without any link is the payment only when all parts are there, at the time for the next one, and no other transaction fits
 * better. Where no link is missing nothing changes. [keeps]: what the user keeps by itself that a split may be, with its distance
 * from that.
 */
internal fun List<HistoryEntry>.withAllParts(running: List<Subscription>, keeps: (HistoryEntry) -> Map<String, Double>): LinkedParts {
    val transactions = filter { it.type == TransactionType.WITHDRAWAL }.groupBy { it.groupId }.values.toList()
    val steps = running.associate { one -> one.id to one.paymentsPerYear()?.let(::stepDays) }
    val hasBills = transactions.any { splits -> splits.size > 1 && splits.any { it.subscriptionId in steps } }
    return if (hasBills) PartsLinker(transactions, steps, keeps).linked(this) else LinkedParts(this, emptySet())
}

private class PartsLinker(
    private val transactions: List<List<HistoryEntry>>,
    /** The days between two payments of every running subscription; null when nobody knows. */
    private val steps: Map<String, Double?>,
    private val keeps: (HistoryEntry) -> Map<String, Double>,
) {
    private val byGroup = transactions.associateBy { it.first().groupId }
    private val paidOn = transactions.flatMap { splits -> splits.mapNotNull { it.subscriptionId }.distinct().map { it to splits.date } }
        .groupBy({ it.first }, { it.second })
    private val last = LinkedHashMap<String, Payments>()
    private val found = HashMap<String, String>()
    private val payees = Payees()

    private val List<HistoryEntry>.date: LocalDate get() = first().date

    /** The splits nobody has linked, neither the server nor this. */
    private fun List<HistoryEntry>.free() = filter { it.subscriptionId == null && it.hasParty && it.journalId !in found }

    fun linked(entries: List<HistoryEntry>): LinkedParts {
        for (splits in transactions) {
            val linked = splits.filter { it.subscriptionId in steps }.groupBy { it.subscriptionId.orEmpty() }
            val completed = when {
                splits.size == 1 -> emptyMap()
                splits.any { it.subscriptionId != null } -> completedOf(splits, linked)
                else -> wholeOf(splits)
            }
            for ((id, parts) in completed) parts.forEach { found[it.journalId] = id }
            for (id in linked.keys + completed.keys) remember(id, splits, linked[id].orEmpty() + completed[id].orEmpty())
        }
        return LinkedParts(
            entries = entries.map { if (it.journalId in found) it.copy(subscriptionId = found[it.journalId]) else it },
            completed = found.keys,
        )
    }

    private fun remember(id: String, transaction: List<HistoryEntry>, splits: List<HistoryEntry>) {
        val before = last[id]
        val groups = before?.groups.orEmpty()
        val old = before?.parts.orEmpty()
        val places = old.associateWith { Place(id, it.split) }
        val fits = places.values.flatMap { place -> splits.mapNotNull { split -> distance(checkNotNull(place.part), split)?.let { Fit(place, split, it) } } }
        val next = pair(fits).completeRise(fits)
        val stayed = old.map { part ->
            val split = next[places.getValue(part)]
            if (split == null) Part(part.split, part.linked, part.bills + 1, part.isCompleted) else Part(split, part.linked + 1, part.bills + 1, split.journalId in found)
        }.filter { it.split.date == transaction.date || isRecent(id, it.split.date, transaction.date, KNOWN_PERIODS) }
        // It may have been there before the rule took it for the first time.
        val new = splits.filter { it !in next.values }.map { split ->
            val without = groups.count { group -> byGroup.getValue(group).free().any { distance(it, split) != null } }
            Part(split, linked = 1, bills = 1 + without, isCompleted = false)
        }
        val isRare = steps[id].let { it != null && it > RARE_DAYS }
        last[id] = Payments(transaction.date, groups + transaction.first().groupId, stayed + new, isRare, isOnBill = transaction.size > 1)
    }

    /** Whether the last bill with a part, on [date], is at most so many [periods] before [day]. */
    private fun isRecent(id: String, date: LocalDate, day: LocalDate, periods: Int): Boolean =
        steps[id].let { step -> step != null && ChronoUnit.DAYS.between(date, day) < (periods + 0.5) * step }

    /** How far the price of [split] is from [part]; null when it goes to somebody else or is another price. */
    private fun distance(part: HistoryEntry, split: HistoryEntry): Double? =
        if (part.currency.sameAs(split.currency) && payees.areSame(part, split)) priceDistance(part.amount, split.amount) else null

    /** The same with what costs as much as before in front. */
    private fun ranked(part: HistoryEntry, split: HistoryEntry): Double? =
        distance(part, split)?.let { if (it <= SAME_PRICE_DISTANCE) it - SAME_PRICE_FIRST else it }

    /** How far [day] is from the next date of a subscription, in its periods; null when it is paid already or nobody knows. */
    private fun waits(id: String, day: LocalDate): Double? {
        val step = steps[id] ?: return null
        val before = last[id]?.date ?: return null
        val periods = ChronoUnit.DAYS.between(before, day) / step
        if (periods.roundToLong() !in 1..KNOWN_PERIODS) return null
        return abs(periods - periods.roundToLong()).takeIf { paidOn[id].orEmpty().none { abs(ChronoUnit.DAYS.between(it, day)) * 2 < step } }
    }

    /**
     * What the splits of [transaction] are when it is the next one of the payments of [owners] (with their days from its date):
     * each split goes to the nearest place, also to what was there on the bill before or what the user keeps by itself.
     */
    private fun read(transaction: List<HistoryEntry>, owners: Map<String, Double>): Bill {
        val free = transaction.free()
        val fits = ArrayList<Fit<Place, HistoryEntry>>()
        for ((id, days) in owners) {
            val payments = last.getValue(id)
            val own = transaction.filter { it.subscriptionId == id }
            for (part in payments.parts) {
                val place = Place(id, part.split)
                own.forEach { split -> fits += Fit(place, split, linkedDistance(part, split)) }
                if (part !in payments.regular) continue
                // What has not come lately comes again for the same price.
                val isLate = part.split.groupId != payments.groupId && !isRecent(id, part.split.date, transaction.date, 1)
                free.forEach { split -> ranked(part.split, split)?.takeIf { it < 0 || !isLate }?.let { fits += Fit(place, split, it + days) } }
            }
        }
        for ((one, isRegular) in unlinkedOn(owners.keys.map(last::getValue))) {
            val place = Place(null, one)
            free.forEach { split -> ranked(one, split)?.let { fits += Fit(place, split, it + if (isRegular) -REGULAR_FIRST else ON_BILL) } }
        }
        val kept = HashMap<String, Place>()
        free.forEach { split ->
            keeps(split).forEach { (key, distance) ->
                val first = if (distance <= SAME_PRICE_DISTANCE) SAME_PRICE_FIRST else 0.0
                fits += Fit(kept.getOrPut(key) { Place(null, null) }, split, distance - first + KEPT)
            }
        }
        val given = pair(fits).completeRise(fits)
        val own = given.entries.filter { it.key.owner != null }.groupBy({ it.key.owner.orEmpty() }, { checkNotNull(it.key.part) to it.value })
        val known = given.values.mapTo(HashSet()) { it.journalId }
        return Bill(own, free.filter { it.journalId !in known }, again = given.keys.count { it.part != null })
    }

    /**
     * These places when the parts of a subscription go up so much that the new price of a smaller one is nearer to the old price of
     * a larger one: then the largest split would be left without a place, and the smallest part without a payment.
     */
    private fun Map<Place, HistoryEntry>.completeRise(fits: List<Fit<Place, HistoryEntry>>): Map<Place, HistoryEntry> {
        val given = LinkedHashMap(this)
        val placed = values.mapTo(HashSet()) { it.journalId }
        for (own in fits.filter { it.place.owner != null }.groupBy { it.place.owner }.values) {
            val places = own.groupBy({ it.place }, { it.payment.journalId }).mapValues { it.value.toSet() }
            for (split in own.map { it.payment }.distinctBy { it.journalId }) {
                if (split.journalId in placed || places.keys.all { it in given }) continue
                val moves = given.placeFor(split, places) ?: continue
                // On average each of them has moved by less than half of its price.
                if (moves.distance * 2 >= moves.splits.size) continue
                given += moves.splits
                placed += split.journalId
            }
        }
        return given
    }

    /**
     * The moves that make one of [places] (each with the splits it is for, by their journals) free for [split]; null when there are
     * none. What costs the same as before stays where it is. The shortest way to an empty place, step by step: trying every order would take years for a dozen cards that cost about
     * the same.
     */
    private fun Map<Place, HistoryEntry>.placeFor(split: HistoryEntry, places: Map<Place, Set<String>>): Moves? {
        val ways = HashMap<Place, Way>()
        fun isOnWay(place: Place, last: Place) = generateSequence(last) { ways.getValue(it).from }.any { it === place }
        fun go(moved: HistoryEntry, from: Place?, before: Double): Boolean {
            var isShorter = false
            for ((place, own) in places) {
                val all = before + (if (moved.journalId in own) distance(checkNotNull(place.part), moved) ?: continue else continue)
                if (all >= (ways[place]?.distance ?: Double.POSITIVE_INFINITY) - EPSILON || (from != null && isOnWay(place, from))) continue
                ways[place] = Way(all, from)
                isShorter = true
            }
            return isShorter
        }
        var isShorter = go(split, null, 0.0)
        var round = 1
        while (isShorter && round++ < places.size) {
            isShorter = false
            for (place in places.keys) {
                val way = ways[place] ?: continue
                val other = this[place] ?: continue
                val near = distance(checkNotNull(place.part), other)?.takeIf { it > SAME_PRICE_DISTANCE } ?: continue
                if (go(other, place, way.distance - near)) isShorter = true
            }
        }
        val nearest = places.keys.filter { it !in this && it in ways }.minByOrNull { ways.getValue(it).distance } ?: return null
        val moves = generateSequence(nearest) { ways.getValue(it).from }.associateWith { place -> ways.getValue(place).from?.let(this::getValue) ?: split }
        return Moves(moves, ways.getValue(nearest).distance)
    }

    /**
     * What nobody has linked on the last bills of these payments, and whether it was on one of the two bills before too. What is on
     * two of them is one thing, for the price of the later one.
     */
    private fun unlinkedOn(payments: List<Payments>): List<Pair<HistoryEntry, Boolean>> {
        val bills = payments.flatMap { one -> (one.regular.map { it.split.groupId } + one.groupId).map { one to it } }.distinctBy { it.second }
        val result = ArrayList<Pair<HistoryEntry, Boolean>>()
        for ((one, group) in bills.sortedByDescending { (_, group) -> byGroup.getValue(group).date }) {
            val before = one.groups.takeWhile { it != group }.takeLast(2).map { byGroup.getValue(it).free() }
            val free = byGroup.getValue(group).free()
            val later = pair(result.flatMap { (split, _) -> free.mapNotNull { entry -> distance(entry, split)?.let { Fit(split.journalId, entry.journalId, it) } } }).values.toSet()
            free.filter { it.journalId !in later }.mapTo(result) { split -> split to before.any { bill -> bill.any { distance(it, split) != null } } }
        }
        return result
    }

    /**
     * A linked split comes before any other, unless it costs quite another price: then it goes by that like the others, because the
     * rule may have taken a purchase too. Nor does it where the server does not link the part any more and another split costs the
     * same.
     */
    private fun linkedDistance(part: Part, split: HistoryEntry): Double {
        val difference = distance(part.split, split) ?: return NEW_PART
        return when {
            part.isCompleted && difference > SAME_PRICE_DISTANCE -> SAME_PRICE_DISTANCE + difference / 1000
            difference > OTHER_PART_PRICE -> difference
            else -> difference - 1
        }
    }

    /** The subscriptions whose last payment was on the same bill as that of one of [ids], when they wait for the next one. */
    private fun besides(ids: Set<String>, day: LocalDate): Map<String, Double> {
        val bills = ids.mapNotNullTo(HashSet()) { last[it]?.groupId }
        return last.filter { (id, one) -> id !in ids && one.groupId in bills }.keys.mapNotNull { id -> waits(id, day)?.let { id to it } }.toMap()
    }

    /** Whether [own] splits, each with the part whose place it took, are a whole payment [days] (in periods) from its date. */
    private fun isWhole(id: String, own: List<Pair<HistoryEntry, HistoryEntry>>, rest: List<HistoryEntry>, days: Double): Boolean {
        val before = last.getValue(id).whole
        val step = steps[id] ?: return false
        // A part that is not there has ended only when everything else costs as much as before.
        val there = before.filter { part -> own.any { it.first === part } }
        if (there.isEmpty() || before.any { !it.currency.sameAs(before.first().currency) }) return false
        if (there.size < before.size && own.any { (part, split) -> distance(part, split)?.let { it <= SAME_PRICE_DISTANCE } != true }) return false
        val usual = there.total()
        val price = own.map { it.second }.total()
        // One part may be two now: the splits of one payee are put together anyway.
        val more = rest.filter { split -> before.any { it.currency.sameAs(split.currency) && payees.areSame(it, split) } }
        if (more.isNotEmpty() && (price + more.total() - usual).abs() < (price - usual).abs()) return false
        return fitOf((price - usual).abs().toDouble() / usual.toDouble(), (days * step).roundToLong(), step) != null
    }

    /** The parts by their subscription in a transaction with some [linked] splits. */
    private fun completedOf(transaction: List<HistoryEntry>, linked: Map<String, List<HistoryEntry>>): Map<String, List<HistoryEntry>> {
        val known = linked.keys.filterTo(HashSet()) { it in last }
        val beside = besides(known, transaction.date)
        val parts = (known.map { last.getValue(it).regular }.filter { it.size > 1 } + beside.keys.map { last.getValue(it).regular }).flatten().map { it.split }
        if (transaction.free().none { split -> parts.any { payees.areSame(it, split) } }) return emptyMap()
        val bill = read(transaction, known.associateWith { 0.0 } + beside.mapValues { 0.0 })
        return bill.own.filter { (id, own) ->
            if (id in known) last.getValue(id).regular.size > 1 else isWhole(id, own, bill.rest, beside.getValue(id))
        }.mapValues { (id, own) ->
            // The price of a payment is in one currency.
            own.map { it.second }.filter { split -> split.subscriptionId == null && linked[id].orEmpty().all { it.currency.sameAs(split.currency) } }
        }
    }

    /** A transaction nobody has linked as the next one of a bill, the parts of each subscription on it, and how far it is from it. */
    private class Offer(val parts: Map<String, List<HistoryEntry>>, val distance: Double)

    /** Whether each part of the last payment of the subscription [id] has something like it among the [free] splits, or one of them has the same. */
    private fun isLike(id: String, free: List<HistoryEntry>): Boolean {
        val whole = last.getValue(id).whole
        fun nearest(part: HistoryEntry) = free.mapNotNull { distance(part, it) }.minOrNull()
        return whole.isNotEmpty() && (whole.all { nearest(it) != null } || whole.any { part -> nearest(part)?.let { it <= SAME_PRICE_DISTANCE } == true })
    }

    private fun offer(groupId: String, transaction: List<HistoryEntry>): Offer? {
        val day = transaction.date
        val owners = last.filterValues { it.groupId == groupId }.keys.mapNotNull { id -> waits(id, day)?.let { id to it } }.toMap()
        val free = transaction.free()
        if (owners.keys.none { isLike(it, free) }) return null
        // Two contracts kept by themselves may look like the parts of one.
        val others = last.filter { (id, one) -> one.groupId != groupId && one.whole.size == 1 && id !in owners }.keys
            .mapNotNull { id -> waits(id, day)?.let { id to it } }
        val bill = read(transaction, owners + others)
        val whole = bill.own.filter { (id, own) -> id in owners && isWhole(id, own, bill.rest, owners.getValue(id)) }
        // One split for about the same price says nothing yet: something else that was on the last bill has to be there again.
        if (whole.isEmpty() || bill.again < 2) return null
        val usual = whole.keys.flatMap { last.getValue(it).whole }.total()
        val price = whole.values.flatten().map { it.second }.total()
        val off = (price - usual).abs().toDouble() / usual.toDouble() + whole.keys.minOf(owners::getValue)
        return Offer(whole.mapValues { (_, own) -> own.map { it.second } }, off)
    }

    /** The parts by their subscription in a [transaction] without any link, when it is the best one for them. */
    private fun wholeOf(transaction: List<HistoryEntry>): Map<String, List<HistoryEntry>> {
        val free = transaction.free()
        val bills = last.filter { (id, one) -> one.isOnBill && isLike(id, free) && waits(id, transaction.date) != null }.values.map { it.groupId }.distinct()
        val offers = bills.mapNotNull { bill -> offer(bill, transaction)?.let { bill to it } }.toMap()
        if (offers.isEmpty()) return emptyMap()
        val fits = offers.flatMap { (bill, offer) ->
            val step = offer.parts.keys.minOf { steps.getValue(it) ?: 0.0 }
            val near = around(transaction.date, step).filter { one -> one.none { it.subscriptionId != null } }
            val parts = offer.parts.keys.flatMap { last.getValue(it).whole }
            near.mapNotNull { one -> (if (one === transaction) offer else offer(bill, one))?.let { Fit(bill, one.first().groupId, it.distance) } } +
                alike(bill, parts, transaction.date, step).flatMap { (other, own) -> near.mapNotNull { fitOfOther(other, own, it, step) } }
        }
        val best = pair(fits).entries.firstOrNull { it.value == transaction.first().groupId }?.key
        return offers[best]?.parts.orEmpty()
    }

    /** The transactions with more splits less than half of [step] days from [day]. */
    private fun around(day: LocalDate, step: Double) = transactions.filter { it.size > 1 && abs(ChronoUnit.DAYS.between(it.date, day)) * 2 < step }

    /** What looks like [parts] of the last [bill] and came around it, without a link: another flat has such bills too. */
    private fun alike(bill: String, parts: List<HistoryEntry>, day: LocalDate, step: Double): List<Pair<List<HistoryEntry>, List<HistoryEntry>>> =
        around(byGroup.getValue(bill).date, step).filter { it.first().groupId != bill && it.date.isBefore(day) }
            .mapNotNull { other -> other.free().likeAll(parts)?.let { other to it } }

    /** How well [one] is the next bill of that other flat, whose last one was [other] with these [own] parts. */
    private fun fitOfOther(other: List<HistoryEntry>, own: List<HistoryEntry>, one: List<HistoryEntry>, step: Double): Fit<String, String>? {
        val periods = ChronoUnit.DAYS.between(other.date, one.date) / step
        val price = one.free().likeAll(own)?.total()
        if (price == null || periods.roundToLong() < 1) return null
        val off = abs(periods - periods.roundToLong()) + (price - own.total()).abs().toDouble() / own.total().toDouble()
        return Fit(other.first().groupId, one.first().groupId, off + ON_BILL)
    }

    /** Those of these splits that are like [parts], one for each of them; null when one has none. */
    private fun List<HistoryEntry>.likeAll(parts: List<HistoryEntry>): List<HistoryEntry>? {
        val places = parts.map { Place(null, it) }
        val given = pair(places.flatMap { place -> mapNotNull { split -> distance(checkNotNull(place.part), split)?.let { Fit(place, split, it) } } })
        return given.values.toList().takeIf { it.size == parts.size }
    }
}

/** Who is the same payee; names are compared once for each pair of them, not for each of thousands of receipts. */
private class Payees {
    private val known = HashMap<Pair<String?, String?>, Boolean>()

    fun areSame(one: HistoryEntry, other: HistoryEntry): Boolean =
        (one.partyId != null && one.partyId == other.partyId) || known.getOrPut(one.partyName to other.partyName) { sameParty(one.partyName, other.partyName) }
}
