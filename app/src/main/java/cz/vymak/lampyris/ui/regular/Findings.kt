package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.Findings
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.subscriptions.occurrences
import java.math.BigDecimal
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * The one card of the Overview that says something was found: a regular payment did not come or got dearer, or it is the
 * time of the year in review. Pure; the design is in docs/PLUS_NOTES.md, section 3.
 */

/** A look through the whole history serves so many days; then it is repeated. */
internal const val LOOK_DAYS = 7L

/** The review is offered from this day of December to the end of January. */
private const val REVIEW_FROM_DECEMBER = 20

/** A year with fewer months with transactions is not worth a review. */
private const val REVIEW_MIN_MONTHS = 3

/** How long a new price is news on the Overview. */
private const val DEARER_DAYS = 90L

/** A payment comes at most this many days before its due date. */
private const val EARLY_DAYS = 20L

private val NUMBERS = Regex("[0-9]+")

/** The year to look back at on [today]; null outside the turn of the year. */
internal fun reviewYear(today: LocalDate): Int? = when {
    today.month == Month.DECEMBER && today.dayOfMonth >= REVIEW_FROM_DECEMBER -> today.year
    today.month == Month.JANUARY -> today.year - 1
    else -> null
}

/** What is worth keeping of [regular], which was calculated from [entries] as of today. */
internal fun findingsOf(regular: RegularPayments, subscriptions: List<Subscription>, entries: List<HistoryEntry>): Findings {
    val today = regular.asOf
    val primary = entries.lastOrNull()?.currency
    val data = primary?.let { paymentMonitor(regular, subscriptions, emptySet(), it) }
    return Findings(
        day = today,
        tried = today,
        dearer = data?.dearer.orEmpty().map { Findings.Dearer("dearer:${it.change.sinceJournalId}", it.key, it.change.since) },
        expected = expectedPayments(regular, subscriptions),
        missing = data?.missing.orEmpty().mapTo(LinkedHashSet()) { missingId("missing:${it.lastJournalId}", it.expected) },
        missingDay = today,
        asked = today,
        years = entries.filter { !it.date.isAfter(today) }.groupBy { it.date.year }
            .filterValues { ofYear -> ofYear.distinctBy { YearMonth.from(it.date) }.size >= REVIEW_MIN_MONTHS }.keys,
        used = regular.knownUntil.used,
        booked = regular.payments.filter { it.source == RegularSource.RECURRENCE }
            .flatMap { one -> (one.parts + one.amount).map { Findings.Booked(one.partyId, one.partyName, it) } },
    )
}

/** The withdrawals due since the last ones came, until the next look through the history. */
private fun expectedPayments(regular: RegularPayments, subscriptions: List<Subscription>): List<Findings.Expected> {
    val asOf = regular.asOf
    val until = asOf.plusDays(LOOK_DAYS)
    fun expected(last: HistoryEntry, key: String, name: String, subscriptionId: String?, dues: List<LocalDate>, within: Long, delay: Long) =
        Findings.Expected("missing:${last.journalId}", key, name, last.partyId, last.partyName, subscriptionId, last.sourceId, dues, last.date, within, last.amount, last.currency.code, delay)

    val ofSubscriptions = subscriptions.filter { it.isRunning(asOf) }.mapNotNull { subscription ->
        val known = regular.paymentsOf(subscription.id)
        val payments = known.all
        val last = payments.lastOrNull() ?: return@mapNotNull null
        val dues = subscription.openDates(asOf.minusDays(MISSING_WITHIN_DAYS + known.usualDelay), until, payments.map { it.date }).orEmpty()
            .filter { it.isAfter(last.date) }
        expected(last, "subscription:${subscription.id}", subscription.name, subscription.id, dues, MISSING_WITHIN_DAYS, known.usualDelay)
    }
    val ofSeries = regular.found.filter { it.type == TransactionType.WITHDRAWAL }.map { one ->
        expected(one.last, one.key, one.party, null, listOf(one.next).filter { !it.isAfter(until) }, one.frequency.grace, delay = 0)
    }
    return (ofSubscriptions + ofSeries).filter { it.dues.isNotEmpty() }
}

/** One missing payment: the last one that came and the month it should have come in. */
private fun missingId(expected: String, due: LocalDate): String = "$expected:${YearMonth.from(due)}"

/** What it is called among the missing ones on [today]; null when nothing should have come yet. */
private fun Findings.Expected.missingId(today: LocalDate): String? = overdue(today)?.let { missingId(id, it) }

/** The due date to ask about on [today]; null when nothing should have come yet or it is no news any more. */
private fun Findings.Expected.overdue(today: LocalDate): LocalDate? =
    dues.lastOrNull { !it.plusDays(delay).isAfter(today.minusDays(MISSING_AFTER_DAYS)) }?.takeIf { !it.plusDays(delay + within).isBefore(today) }

/**
 * The first day a payment that is overdue on [today] could have come; null when nothing is overdue. [known]: ids of those
 * nobody has to ask about.
 */
internal fun Findings.askFrom(today: LocalDate, known: Set<String> = emptySet()): LocalDate? =
    expected.filter { it.id !in known }.mapNotNull { one -> one.overdue(today)?.let { maxOf(one.lastPaid.plusDays(1), it.minusDays(EARLY_DAYS)) } }.minOrNull()

/** The overdue payments of [today] that are not in [recent], every transaction since [askFrom]; the [known] ones stay. */
internal fun Findings.stillMissing(recent: List<HistoryEntry>, today: LocalDate, known: Set<String> = emptySet()): Set<String> {
    val knownUntil = knownUntil(recent.filter { !it.date.isAfter(today) }, today)
    val paid = paidBy(recent)
    return expected.mapNotNullTo(LinkedHashSet()) { one ->
        val due = one.overdue(today) ?: return@mapNotNullTo null
        val id = missingId(one.id, due)
        val isMissing = if (one.id in known) id in missing else knownUntil.reaches(one.account, due.plusDays(one.delay)) && one.id !in paid
        id.takeIf { isMissing }
    }
}

/**
 * The same as in the look through the whole history ([knownUntil]): a few [recent] transactions do not say how often an account
 * is used, so this is kept from then, and only the last day is new.
 */
private fun Findings.knownUntil(recent: List<HistoryEntry>, today: LocalDate): KnownUntil {
    fun isBooked(entry: HistoryEntry) = booked.any { one ->
        samePrice(one.amount, entry.amount) && ((one.partyId != null && one.partyId == entry.partyId) || (one.partyName != null && one.partyName == entry.partyName))
    }
    val says = if (used.isEmpty()) recent else recent.filter { it.type != TransactionType.TRANSFER && !isBooked(it) }
    val now = says.lastDays()
    val used = used.map { one ->
        val until = now[one.account]?.takeIf { it.isAfter(one.until) } ?: return@map one
        one.copy(until = until, behindFrom = one.behindFrom?.plusDays(ChronoUnit.DAYS.between(one.until, until)))
    }
    return KnownUntil(today, now + used.associate { it.account to it.until }, used)
}

/** The ids of the subscriptions with an overdue payment nobody has [known] of today. */
internal fun Findings.overdueSubscriptions(today: LocalDate, known: Set<String>): Set<String> =
    expected.filter { it.id !in known && it.overdue(today) != null }.mapNotNullTo(HashSet()) { it.subscriptionId }

/** Without the payments of subscriptions that have ended since or are due on other days now. */
internal fun Findings.checkedAgainst(subscriptions: List<Subscription>, today: LocalDate): Findings {
    val byId = subscriptions.associateBy { it.id }
    val running = expected.mapNotNull { one ->
        if (one.subscriptionId == null) return@mapNotNull one
        val subscription = byId[one.subscriptionId]?.takeIf { it.isRunning(today) } ?: return@mapNotNull null
        one.copy(dues = one.dues.filter { day -> subscription.occurrences(day, day)?.isEmpty() != true }).takeIf { it.dues.isNotEmpty() }
    }
    return copy(expected = running)
}

/**
 * The ids of the expected payments that are in [recent]. What is linked to a subscription is its payment. Each of the others
 * is at most one of those expected at the same merchant, as in the look through the whole history ([pair]).
 */
private fun Findings.paidBy(recent: List<HistoryEntry>): Set<String> {
    fun isExpected(entry: HistoryEntry) = expected.any { one -> one.partyId == entry.partyId && one.amount?.let { samePrice(it, entry.amount) } == true }
    val withdrawals = recent.asPayments { splits, together -> Kept.APART.takeIf { splits.any(::isExpected) && !isExpected(together) } }
        .filter { it.type == TransactionType.WITHDRAWAL }
    val linked = withdrawals.filter { it.subscriptionId != null }.groupBy { it.subscriptionId }
    val (paid, open) = expected.partition { one -> one.subscriptionId != null && linked[one.subscriptionId].orEmpty().any { it.date.isAfter(one.lastPaid) } }
    val known = expected.mapNotNullTo(HashSet()) { it.subscriptionId }
    // What came in parts for several payees may have come so again, and nobody has linked them.
    val totals = withdrawals.filter { it.subscriptionId == null }.groupBy { it.groupId to it.currency.code }.filterValues { it.size > 1 }.mapValues { it.value.total() }
    val fits = open.flatMap { one ->
        withdrawals.filter { it.date.isAfter(one.lastPaid) && it.subscriptionId !in known }
            .mapNotNull { entry -> one.fit(entry, totals[entry.groupId to entry.currency.code]) }
    }
    return paid.mapTo(HashSet()) { it.id } + pair(fits).keys.map { it.id }
}

/** [together]: what [entry] and the other splits of its transaction cost. */
private fun Findings.Expected.fit(entry: HistoryEntry, together: BigDecimal?): Fit<Findings.Expected, HistoryEntry>? {
    // Some merchants put another number into their name every time.
    fun plain(text: String?) = text?.replace(NUMBERS, " ")
    val sameMerchant = (partyId != null && entry.partyId == partyId) ||
        (entry.hasParty && (sameParty(plain(partyName), plain(entry.partyName)) || sameParty(name, entry.partyName)))
    if (!sameMerchant) return null
    val price = amount?.takeIf { currency.equals(entry.currency.code, ignoreCase = true) }
    // A coffee at the merchant is not the subscription.
    val difference = if (price == null) UNKNOWN_PRICE else (entry.parts.map { it.amount } + listOfNotNull(entry.amount, together)).mapNotNull { priceDistance(price, it) }.minOrNull() ?: return null
    // Linked to a subscription added since the last look: it was made for a payment that repeats, for the same price.
    if (entry.subscriptionId != null && (subscriptionId != null || difference > ABOUT_SAME_PRICE)) return null
    val days = dues.minOf { abs(ChronoUnit.DAYS.between(it.plusDays(delay), entry.date)) }
    return Fit(this, entry, difference + days / DAYS_IN_MONTH)
}

/** How far a payment for the same price may be. */
private const val ABOUT_SAME_PRICE = 0.1
private const val DAYS_IN_MONTH = 31.0

/** What the card is about; [ids] are what closing it forgets. */
sealed interface Finding {
    val ids: Set<String>

    /** [names]: who should have been paid. */
    data class Missing(override val ids: Set<String>, val names: List<String>) : Finding

    data class Dearer(override val ids: Set<String>) : Finding

    /** In December the year is not over, so the finished one is offered again in January. */
    data class Review(val year: Int, val finished: Boolean) : Finding {
        override val ids: Set<String> get() = setOf(if (finished) "review:$year" else "review:$year:early")
    }
}

private fun InsightChoices.isHidden(key: String): Boolean = hiddenPayments.any { hides(it, key) }

/**
 * The overdue payments that need no other question today: the user has closed or hidden them and the day's answer is known.
 * A cancelled subscription nobody ended would otherwise be asked about after every write.
 */
internal fun InsightChoices.settledToday(today: LocalDate): Set<String> {
    val found = findings?.takeIf { it.asked == today } ?: return emptySet()
    return found.expected.filter { it.missingId(today) in closedFindings || isHidden(it.key) }.mapTo(HashSet()) { it.id }
}

private fun InsightChoices.missingOn(today: LocalDate): List<Findings.Expected> {
    val found = findings?.takeIf { it.missingDay == today } ?: return emptyList()
    return found.expected.filter { it.missingId(today) in found.missing && !isHidden(it.key) }
}

private fun InsightChoices.dearerOn(today: LocalDate): List<Findings.Dearer> =
    findings?.dearer.orEmpty().filter { !it.since.isBefore(today.minusDays(DEARER_DAYS)) && !isHidden(it.key) }

/**
 * The most urgent finding the user has not closed yet. A missing payment goes first and is told only on the day it was
 * found out; a new price stays news for 90 days.
 */
internal fun InsightChoices.finding(today: LocalDate): Finding? {
    val missing = missingOn(today).filter { it.missingId(today) !in closedFindings }
    if (missing.isNotEmpty()) return Finding.Missing(missing.mapNotNullTo(LinkedHashSet()) { it.missingId(today) }, missing.map { it.name })
    val review = reviewYear(today)?.takeIf { it in findings?.years.orEmpty() }
        ?.let { Finding.Review(it, finished = it < today.year) }
        ?.takeIf { it.ids.none(closedFindings::contains) }
    val dearer = dearerOn(today).filter { it.id !in closedFindings }
    return if (dearer.isNotEmpty()) Finding.Dearer(dearer.mapTo(LinkedHashSet()) { it.id }) else review
}

/** How many payments the payment monitor shows as missing or dearer, also those closed on the Overview. */
internal fun InsightChoices.paymentFindings(today: LocalDate): Int = missingOn(today).size + dearerOn(today).size
