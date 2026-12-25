package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.sorted
import cz.vymak.lampyris.ui.history.subscription
import java.time.LocalDate

/* Builders for the rules shared with Lampyris web, whose tests have the same data and numbers. */

/** The regular payments of what was paid until [asOf]. */
internal fun regularOf(
    entries: List<HistoryEntry>,
    subscriptions: List<Subscription> = emptyList(),
    recurrences: List<Recurrence> = emptyList(),
    asOf: LocalDate = TODAY,
    until: LocalDate = asOf.plusDays(90),
): RegularPayments = regularPayments(entries.upTo(asOf).sorted(), subscriptions, recurrences, asOf, until)

internal fun monitorOf(regular: RegularPayments, subscriptions: List<Subscription> = emptyList()): MonitorData = paymentMonitor(regular, subscriptions, emptySet(), CZK)

internal fun List<HistoryEntry>.upTo(day: LocalDate): List<HistoryEntry> = filter { !it.date.isAfter(day) }

/** What each payment costs, the cheapest first. */
internal fun RegularPayments.prices(): List<Int> = payments.map { it.amount.toInt() }.sorted()

/** What is left of [entries] for the usual spending. */
internal fun RegularPayments.usualOf(entries: List<HistoryEntry>): List<Int> = entries.filter { !covers(it) }.map { it.amount.toInt() }

internal fun times(count: Int, amount: Int): List<Int> = List(count) { amount }

/** Payments of [amounts] on the same day of consecutive months from [first]. */
internal fun paid(
    first: String,
    amounts: List<Int>,
    party: String = "Netflix",
    subscriptionId: String? = null,
    description: String = party,
    type: TransactionType = TransactionType.WITHDRAWAL,
): List<HistoryEntry> = amounts.mapIndexed { i, amount ->
    entry(day(first).plusMonths(i.toLong()).toString(), "$amount", party, type, subscriptionId, description = description)
}

/** This payment with other splits of its transaction, [amounts] to the same payee. */
internal fun HistoryEntry.withSplits(vararg amounts: Int): List<HistoryEntry> =
    listOf(this) + amounts.map { split(it) }

internal fun HistoryEntry.split(amount: Int, party: String = partyName.orEmpty(), description: String = party): HistoryEntry =
    entry(date.toString(), "$amount", party, type, subscriptionId, description = description, groupId = groupId)

/** A monthly subscription for [min] to [max], due on the day of [date]. */
internal fun contract(id: String, name: String, date: String, min: Int, max: Int = min, frequency: String = "monthly"): Subscription =
    subscription(id, name, date, min = "$min", max = "$max", frequency = frequency)

/** Something is bought every other day until [until]. */
internal fun shoppingUntil(until: LocalDate, account: String = "a", count: Int = 30): List<HistoryEntry> =
    (0 until count).map { entry(until.minusDays(2L * it).toString(), "${100 + 37 * it % 90}", "Obchod ${"abcdefg"[it % 7]}", account = account) }
