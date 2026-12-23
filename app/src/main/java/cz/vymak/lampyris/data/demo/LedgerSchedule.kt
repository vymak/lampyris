package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.FireflyException
import java.time.LocalDate
import java.time.ZoneId

/** What [runDaily] did: transactions created, limits created or taken back. */
internal data class DailyRun(val transactions: Int, val limits: Int) {
    val createdAnything: Boolean get() = transactions > 0 || limits > 0
}

/**
 * What the server's nightly job does, for every day since [DemoLedger.scheduledThrough] up to [today]: first the due
 * transactions of the recurrences, in the order of their dates, then the limits of the automatic budgets. Called before
 * the first read of a day; while the app is closed nobody can change the ledger, so catching up the missed days gives
 * what a job running on time would have made.
 */
internal fun DemoLedger.runDaily(today: LocalDate, zone: ZoneId): DailyRun {
    if (clockIsBehind(today)) return DailyRun(transactions = 0, limits = 0)
    val transactions = createDueTransactions(today, zone)
    // After the transactions: what is left of a budget's period depends on them.
    val limits = createDueLimits(today)
    scheduledThroughAtLeast(today)
    return DailyRun(transactions, limits)
}

/**
 * Before a recurrence changes: the days up to [today] go by what it was. There is something to do only when the run of
 * [today] has failed; a paused recurrence resumed then would create the payments of the whole pause. Nothing in a ledger
 * that creates nothing by itself (the demo).
 */
internal fun DemoLedger.settleRecurrences(today: LocalDate) {
    if (scheduledThrough == null || clockIsBehind(today)) return
    createDueTransactions(today, clock.zone)
    scheduledThroughAtLeast(today)
}

/** Never back: after a journey to the west a day comes for the second time, but it has its transactions. */
private fun DemoLedger.scheduledThroughAtLeast(today: LocalDate) {
    if (scheduledThrough?.isAfter(today) != true) scheduledThrough = today
}

/** A clock that was this much further on is a journey to the west; more than that was a wrong one. */
internal const val JOURNEY_DAYS = 2L

/**
 * The runs have got to a later day than [today]. Either the clock is wrong now: a phone that lost its time (an empty
 * battery) starts years back. Or it was ahead before. Nothing in the ledger can tell which, not even something the user
 * writes meanwhile, and a wrong guess would delete payments of the real past. So nothing happens by itself: when the
 * right time comes back, the runs go on from [DemoLedger.scheduledThrough] and nothing was missed; when today is right,
 * the user has to say so ([goBackTo]).
 */
internal fun DemoLedger.clockIsBehind(today: LocalDate): Boolean =
    scheduledThrough?.isAfter(today.plusDays(JOURNEY_DAYS)) == true

/**
 * What the runs depend on (recurrences, automatic amounts of budgets) changes only on a day that is certain. While it is
 * in doubt nothing runs, so when the answer comes, what was made for the days in between is still right, and no change
 * reaches back to a day it was not meant for. Everything else can be written.
 */
internal fun DemoLedger.requireCertainDate(today: LocalDate) {
    if (clockIsBehind(today)) throw FireflyException.LocalData(FireflyException.LocalData.Reason.DATE_IN_DOUBT)
}

/**
 * The user says that [today] is right, so the clock was ahead before. The runs go on from here, and what they made for
 * days that have not come yet is taken back, unless somebody has touched it. It comes again on its day.
 *
 * What was made for the days between the correction of the clock and this answer stays ([requireCertainDate]). One thing is
 * not exact then: a limit with the leftover of the period before was worked out before that period was spent.
 */
internal fun DemoLedger.goBackTo(today: LocalDate) {
    scheduledThrough = today
    takeBackFutureTransactions(today)
    takeBackFutureLimits(today)
    invalidate()
}

/**
 * Brings a ledger stored by an older version of the app to the present shape. Runs once after every opening, before
 * [runDaily], and is stored at once; it must find nothing to do the second time. Returns whether it changed anything.
 */
internal fun DemoLedger.migrate(): Boolean {
    val counterparties = migrateCounterparties()
    val openingBalances = migrateOpeningBalances()
    return counterparties || openingBalances
}

/**
 * The first offline version gave a payee or payer the currency of its first payment, so every payment in another
 * currency counted as 0 in its balance. They have none of their own ([DemoLedger.counterparty]); nothing is lost, the
 * amounts are in the transactions.
 */
private fun DemoLedger.migrateCounterparties(): Boolean {
    val wrong = accounts.filter { it.type in DemoLedger.COUNTERPARTIES && it.currency.code != primary.code }
    for (account in wrong) replaceAccount(account.id) { it.copy(currency = primary) }
    return wrong.isNotEmpty()
}
