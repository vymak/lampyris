package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.Findings
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * Until when the transactions of an account are known. Somebody who imports a statement once a month has not missed the
 * payments of this month, has not stopped paying the rent and has not stopped spending. Pure; the rules are in
 * docs/OUTLOOK_NOTES.md, section 1.1.
 */

/** The account of a payment has to have a transaction so many days after the due date: a weekend moves a payment. */
private const val SETTLED_DAYS = 2L

/** Transactions of other accounts this many days after the due date say that the user goes on entering them. */
private const val ALIVE_DAYS = 7L

/** An account is really used with payments on so many days among so many before the last one. */
private const val USED_LEAST = 5
private const val PACE_DAYS = 56L

/** What happened in fewer days than these says nothing about how often an account is used. */
private const val PACE_LEAST_DAYS = 28L

/**
 * Such an account is behind after more than so many days without a transaction, and so many times more than is usual there;
 * the more beside another one that goes on: a card may just be out of use for a while.
 */
private const val GAP_DAYS = 7L
private const val GAP_TIMES = 4
private const val GAP_TIMES_BESIDE = 6

/** With regular payments to (or from) so many it is behind already when two of them are missing. */
private const val MANY_PAYEES = 3

/** What was due within so many days before its last payment and did not come had stopped before that. */
private const val STOPPED_DAYS = 28L

/** When the others go on for so long, the account is no longer used: a statement comes every month. */
private const val CLOSED_DAYS = 45L

private val PAYMENTS = setOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT)

/**
 * [lastDays]: the last day that says something about each account; [used]: the accounts that are really used, only these
 * can be behind; [complete]: nothing is missing, because [asOf] is a day in the past and there are later transactions.
 */
class KnownUntil(
    private val asOf: LocalDate,
    private val lastDays: Map<String, LocalDate>,
    val used: List<Findings.Used>,
    private val complete: Boolean = false,
) {
    /** The last day anything was entered on. */
    private val last: LocalDate? = used.maxOfOrNull { it.until } ?: lastDays.values.maxOrNull()

    private val behind: Set<String> = if (complete) {
        emptySet()
    } else {
        used.filter { it.behindFrom?.isAfter(asOf) == false && !checkNotNull(last).minusDays(CLOSED_DAYS).isAfter(it.until) }.mapTo(HashSet()) { it.account }
    }

    /** Whether transactions of [account] have yet to be entered: they stop too long ago for how often it is used. */
    fun isBehind(account: String?): Boolean = account in behind

    /** The last day the transactions of [account] are known of: today, unless it [isBehind]. */
    fun knownDay(account: String): LocalDate = if (isBehind(account)) lastDays.getValue(account) else asOf

    /** The last due date whose payment from [account] would be known by now; null when nothing is known. */
    fun settledThrough(account: String?): LocalDate? {
        if (complete) return asOf
        val own = lastDays[account]?.minusDays(SETTLED_DAYS)
        return if (isBehind(account)) own else listOfNotNull(own, last?.minusDays(ALIVE_DAYS)).maxOrNull()
    }

    /** Whether a payment from [account] due on [day] would be known by now. */
    fun reaches(account: String?, day: LocalDate): Boolean = settledThrough(account)?.isBefore(day) == false

    /** Whether all of [day] is known, so a payment waited for until then will not come any more. */
    fun isPast(account: String?, day: LocalDate): Boolean = reaches(account, day.minusDays(SETTLED_DAYS))
}

/**
 * The day two regular payments of [account] to different payees are missing after [until] and nothing has come since its [last]
 * payment; else null. It has to have several of them, or an income has to be one of the two: one contract that stops has ended,
 * but the rent and the salary never end at once. The payments of a flat somebody leaves end one after another, so what had
 * already stopped while the others still came must not be more money than what is missing since.
 */
private fun missingTogether(account: String, last: LocalDate, until: LocalDate, series: List<PaymentSeries>, booked: Set<String>): LocalDate? {
    fun payeesOf(list: List<PaymentSeries>) = list.distinctBy { it.last.partyId ?: it.party }.size
    fun List<PaymentSeries>.total() = fold(BigDecimal.ZERO) { sum, one -> sum + one.expected }
    val own = series.filter { it.type in PAYMENTS && it.last.ownAccountId == account }
    val going = own.filter { it.next.isAfter(last) }
    val stopped = own
        .filter { it.type == TransactionType.WITHDRAWAL && !it.next.isAfter(last.minusDays(SETTLED_DAYS)) && it.next.isAfter(last.minusDays(STOPPED_DAYS)) }
        .total()
    // What a server enters by itself does not wait for a statement.
    val dues = going.filter { it.next.isAfter(until) && it.last.journalId !in booked }.sortedBy { it.next }
    val isMany = payeesOf(going) >= MANY_PAYEES
    val at = dues.indices.firstOrNull { index ->
        val missing = dues.take(index + 1)
        payeesOf(missing) >= 2 && (isMany || missing.distinctBy { it.type }.size > 1) && missing.total() > stopped
    }
    return at?.let { dues[it].next.plusDays(SETTLED_DAYS) }
}

/**
 * Until when [entries], the history up to [asOf], is known. Where the user really uses an account, neither transfers, which may
 * come from the statement of the other one, nor what a server enters by itself ([booked], by journals) say that the user is up
 * to date. [regular]: the regular payments, [series]: those that repeat; [left]: accounts that are no longer used.
 */
internal fun knownUntil(
    entries: List<HistoryEntry>,
    asOf: LocalDate,
    regular: Set<String>,
    booked: Set<String>,
    left: Set<String>,
    series: List<PaymentSeries>,
): KnownUntil {
    val entered = entries.filter { it.type in PAYMENTS && it.journalId !in booked }
    // A corrected balance is right on that day, whatever has been entered.
    val corrected = entries.filter { it.type !in PAYMENTS && it.type != TransactionType.TRANSFER }
    val correctedOn = corrected.lastDays()
    val byAccount = entered.filter { it.ownAccountId != null }.groupBy { it.ownAccountId.orEmpty() }
    val used = byAccount.mapNotNull { (account, own) ->
        val last = own.last().date
        val isOnlyOne = byAccount.none { (other, payments) -> other != account && payments.last().date.isAfter(last.plusDays(ALIVE_DAYS)) }
        val until = maxOf(last, correctedOn[account] ?: last)
        // When another account has gone on, a rent or lessons that stop say that they have ended, not that a statement is missing.
        val days = own.filter { it.date.isAfter(last.minusDays(PACE_DAYS)) && (isOnlyOne || it.journalId !in regular) }.mapTo(HashSet()) { it.date }.size
        val silent = if (days < USED_LEAST) {
            null
        } else {
            val span = (ChronoUnit.DAYS.between(own.first().date, last) + 1).coerceIn(PACE_LEAST_DAYS, PACE_DAYS)
            until.plusDays(maxOf(GAP_DAYS, span * (if (isOnlyOne) GAP_TIMES else GAP_TIMES_BESIDE) / days) + 1)
        }
        val missing = if (isOnlyOne) null else missingTogether(account, last, until, series, booked)?.let { maxOf(it, until.plusDays(GAP_DAYS + 1)) }
        val behindFrom = listOfNotNull(silent, missing).minOrNull() ?: return@mapNotNull null
        Findings.Used(account, until, behindFrom.takeIf { account !in left })
    }
    return KnownUntil(asOf, (if (used.isEmpty()) entries else entered + corrected).lastDays(), used)
}

/** The last day of each account in these entries. */
internal fun List<HistoryEntry>.lastDays(): Map<String, LocalDate> {
    val result = HashMap<String, LocalDate>()
    for (entry in this) for (account in listOfNotNull(entry.sourceId, entry.destinationId)) result.merge(account, entry.date, ::maxOf)
    return result
}

/**
 * The accounts that are no longer used: most of the money that went through one before its last transaction goes regularly
 * through another one since, and so does at least half of its bills. One service moved to another card says nothing about the rent
 * and the salary that are still there, and the salary, the most of the money, often moves some months before the rent.
 */
internal fun leftAccounts(series: List<PaymentSeries>, entries: List<HistoryEntry>): Set<String> {
    val payments = entries.filter { it.type != TransactionType.TRANSFER }
    val last = HashMap<String, LocalDate>()
    for (entry in payments) entry.ownAccountId?.let { last.merge(it, entry.date, ::maxOf) }
    val regular = series.flatMap { it.payments }.journals()
    return last.filter { (account, day) ->
        fun HistoryEntry.isOwn() = ownAccountId == account
        val moved = series.filter { one -> one.last.date.isAfter(day) && !one.last.isOwn() && one.payments.count { it.isOwn() } >= 2 }.flatMap { it.payments }.journals()
        if (moved.isEmpty()) return@filter false
        val through = payments.filter { it.type in PAYMENTS && it.isOwn() && it.date.isAfter(day.minusDays(PACE_DAYS)) }
        val bills = through.filter { it.type == TransactionType.WITHDRAWAL && it.journalId in regular }
        fun List<HistoryEntry>.areMoved() = filter { it.journalId in moved }.total() * BigDecimal(2)
        through.areMoved() > through.total() && bills.areMoved() >= bills.total()
    }.keys
}
