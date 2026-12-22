package cz.vymak.lampyris.data.demo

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

/**
 * The user has written something, or this run was done, on a later day than [today]. Either the clock is wrong now: a
 * phone that lost its time (an empty battery) starts years back. Or it was ahead before. Nothing may happen by itself
 * until the user writes something, which says that today is right ([trustClock]): the years until the right time would
 * be made up for a second time. Meanwhile nothing is missing, as the days up to the later one are done.
 */
internal fun DemoLedger.clockIsBehind(today: LocalDate): Boolean {
    val latest = today.plusDays(JOURNEY_DAYS)
    return lastWriteDay?.isAfter(latest) == true || scheduledThrough?.isAfter(latest) == true
}

/**
 * The user has written something [today]. After a clock that was ahead the runs go on from here, and what they made for
 * days that have not come yet is taken back: the transactions at once, the limits by the next run ([createDueLimits]).
 */
internal fun DemoLedger.trustClock(today: LocalDate) {
    lastWriteDay = today
    if (scheduledThrough?.isAfter(today.plusDays(JOURNEY_DAYS)) != true) return
    scheduledThrough = today
    takeBackFutureTransactions(today)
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
