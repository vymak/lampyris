package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.Findings
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.ui.history.HISTORY_AHEAD_DAYS
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.history.loadHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

/**
 * Looks for the findings of the Overview ([Finding]) and keeps them ([Findings]). One per process, so it learns of every
 * write, also of one made while the Overview does not exist.
 *
 * With a server a look through the whole history costs up to 60 requests and several megabytes. It is made at most once in
 * [LOOK_DAYS] days, not on a metered network, and after a failure not before the next day. On the other days only the
 * payments due about now are asked about, which is a page or two, or nothing. The offline mode and the demo calculate
 * again whenever something changes. Everything is an extra: a failure shows nothing.
 */
class FindingsKeeper(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    /** Created only when it is needed. */
    private val history: () -> TransactionHistoryStore,
    private val preferences: InsightPreferences,
    private val settings: Flow<AppSettings>,
    private val isMetered: () -> Boolean,
    private val scope: CoroutineScope,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
    private val today: () -> LocalDate = LocalDate::now,
) {
    private val mutex = Mutex()

    /** Counts the writes: a look that began before one does not know it. */
    private val writes = AtomicInteger()

    /** Follows the writes from the start of the process. */
    fun start() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { repository.changes.collect { onWrite() } }
    }

    /**
     * Something was saved, maybe the very payment that did not come: what is missing has to be found out again. Stored, so
     * that it holds also when the app is ended before that.
     */
    suspend fun onWrite() {
        writes.incrementAndGet()
        store { choices -> choices.copy(findings = choices.findings?.copy(missingDay = null)) }
    }

    /** The Overview is shown: finds out what is not known yet. Runs on when the Overview is left. */
    fun check() {
        scope.launch { quietly { mutex.withLock { look() } } }
    }

    /**
     * Pull to refresh: a missing payment may have come to the server meanwhile. The kept history does not know it, and the
     * payment monitor would bring the finding back.
     */
    fun refresh() {
        scope.launch {
            history().drop()
            store { choices -> choices.copy(findings = choices.findings?.copy(missingDay = null, asked = null)) }
            quietly { mutex.withLock { look() } }
        }
    }

    /** The payment monitor has just gone through the whole history: its answer costs nothing more. */
    internal suspend fun learn(inputs: RegularInputs, regular: RegularPayments, before: Int) {
        val found = withContext(computation) { findingsOf(regular, inputs.subscriptions, inputs.history.entries) }
        keep(found, before)
    }

    /** For [learn]: how many writes there were before its history was loaded. */
    internal fun writesSoFar(): Int = writes.get()

    private suspend fun look() {
        val app = settings.first()
        val source = app.dataSourceKey ?: return
        val found = preferences.choices.first().findings
        val day = today()
        if (needsWholeHistory(app.connectionMode, found, day)) {
            // Stored first: also a look the system ends in the middle counts as an attempt.
            store { it.copy(findings = (it.findings ?: Findings()).copy(tried = day)) }
            val before = writes.get()
            val inputs = loadRegularInputs(repository, management, history(), fresh = false, quietly = true)
            if (settings.first().dataSourceKey != source) return
            val learned = withContext(computation) { findingsOf(regularOf(inputs), inputs.subscriptions, inputs.history.entries) }
            keep(learned, before)
        }
        askAboutMissing(source, day)
    }

    private fun needsWholeHistory(mode: ConnectionMode, found: Findings?, day: LocalDate): Boolean {
        if (mode != ConnectionMode.SERVER) return found?.day != day || found.missingDay != day
        if (found?.day == day) return false
        if (history().isKept()) return true
        val last = found?.day
        // A day in the future: the clock was wrong.
        val recent = last != null && !last.isAfter(day) && last.isAfter(day.minusDays(LOOK_DAYS))
        return !recent && found?.tried != day && !isMetered()
    }

    /** Finds out about the overdue payments with the few transactions since they were due. */
    private suspend fun askAboutMissing(source: String, day: LocalDate) {
        repeat(ASK_ATTEMPTS) {
            val choices = preferences.choices.first()
            val found = choices.findings ?: return
            if (found.day == null || found.missingDay == day) return
            val before = writes.get()
            val known = choices.settledToday(day)
            // A subscription may have been switched off or moved since the last look through the history.
            val due = if (found.overdueSubscriptions(day, known).isEmpty()) {
                found
            } else {
                found.checkedAgainst(repository.subscriptions(day.withDayOfMonth(1), day), day)
            }
            val from = due.askFrom(day, known)
            val recent = from?.let { loadHistory(repository, it, day, day, concurrency = 1).entries }.orEmpty()
            if (settings.first().dataSourceKey != source) return
            val missing = withContext(computation) { due.stillMissing(recent, day, known) }
            store { stored ->
                val current = stored.findings
                // A write meanwhile: the next round asks again.
                if (current == null || writes.get() != before) {
                    stored
                } else {
                    stored.copy(findings = current.copy(expected = due.expected, missing = missing, missingDay = day, asked = day))
                }
            }
        }
    }

    private suspend fun keep(found: Findings, before: Int) =
        store { it.copy(findings = if (writes.get() == before) found else found.copy(missingDay = null, asked = null)) }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Nothing to show: the Overview reports its own errors.
        }
    }

    private suspend fun store(change: (InsightChoices) -> InsightChoices) {
        try {
            preferences.update(change)
        } catch (_: IOException) {
            // Not stored: the card follows the stored choices.
        }
    }

    private companion object {
        const val ASK_ATTEMPTS = 2
    }
}

/** The regular payments of [inputs] as of the day they were loaded. */
internal fun regularOf(inputs: RegularInputs): RegularPayments = regularPayments(
    entries = inputs.history.entries,
    subscriptions = inputs.subscriptions,
    recurrences = inputs.recurrences,
    asOf = inputs.history.today,
    until = inputs.history.today.plusDays(HISTORY_AHEAD_DAYS),
)
