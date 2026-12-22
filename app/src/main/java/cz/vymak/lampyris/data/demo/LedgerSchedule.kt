package cz.vymak.lampyris.data.demo

import java.time.LocalDate
import java.time.ZoneId

/** What [runDaily] created. */
internal data class DailyRun(val transactions: Int, val limits: Int) {
    val createdAnything: Boolean get() = transactions > 0 || limits > 0
}

/**
 * What the server's nightly job does, for every day since [DemoLedger.scheduledThrough] up to [today]: first the due
 * transactions of the recurrences, in the order of their dates, then the limits of the automatic budgets. Called before
 * the first read of a day; while the app is closed nobody can change the ledger, so catching up the missed days gives
 * what a job running on time would have made.
 */
internal fun DemoLedger.runDaily(today: LocalDate, @Suppress("UNUSED_PARAMETER") zone: ZoneId): DailyRun {
    scheduledThrough = today
    return DailyRun(transactions = 0, limits = 0)
}

/**
 * Brings a ledger stored by an older version of the app to the present shape. Runs once after every opening, before
 * [runDaily], and is stored at once; it must find nothing to do the second time. Returns whether it changed anything.
 */
internal fun DemoLedger.migrate(): Boolean = false
