package cz.vymak.lampyris.ui.history

import android.os.SystemClock
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.mergePage
import java.time.LocalDate
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** How far back the history goes: a yearly payment is in it twice. */
internal const val HISTORY_DAYS = 400L

/** Payments entered ahead belong to the outlook. */
internal const val HISTORY_AHEAD_DAYS = 90L

/** At most this many pages of 50 splits. */
internal const val MAX_HISTORY_PAGES = 60

/** Pages loaded at a time. */
private const val PAGE_CONCURRENCY = 4
private const val QUIET_CONCURRENCY = 1

/** How long a loaded history is good for without a write. */
private const val MAX_AGE_MILLIS = 10 * 60 * 1000L

/**
 * Every transaction from [from] to [until]. [today] is the day it was loaded on.
 *
 * @param complete false when there were more than [MAX_HISTORY_PAGES] pages; [from] is then the first day that was
 *   loaded as a whole.
 */
data class TransactionHistory(
    val from: LocalDate,
    val until: LocalDate,
    val today: LocalDate,
    val entries: List<HistoryEntry>,
    val complete: Boolean = true,
)

/**
 * Loads the transactions of [from]..[until], the first page alone and the others [concurrency] at a time; once [hurry] is
 * completed as many as for a screen.
 */
internal suspend fun loadHistory(
    repository: FireflyRepository,
    from: LocalDate,
    until: LocalDate,
    today: LocalDate,
    concurrency: Int = PAGE_CONCURRENCY,
    hurry: Job? = null,
): TransactionHistory {
    suspend fun page(number: Int): Page<TransactionGroup> =
        repository.transactions(page = number, type = TransactionListType.ALL, start = from, end = until)

    val first = page(1)
    val last = minOf(first.totalPages, MAX_HISTORY_PAGES)
    val others = coroutineScope {
        val held = PAGE_CONCURRENCY - concurrency
        val semaphore = Semaphore(PAGE_CONCURRENCY, acquiredPermits = held)
        val hurrying = hurry?.takeIf { held > 0 }?.let { launch { it.join(); repeat(held) { semaphore.release() } } }
        (2..last).map { number -> async { semaphore.withPermit { page(number).items } } }.awaitAll().also { hurrying?.cancel() }
    }
    val groups = others.fold(emptyList<TransactionGroup>().mergePage(first.items)) { merged, items -> merged.mergePage(items) }
    val entries = entriesOf(groups)
    val complete = first.totalPages <= MAX_HISTORY_PAGES
    // Newest first: the oldest loaded day may be cut in the middle.
    val start = if (complete || entries.isEmpty()) from else entries.first().date.plusDays(1)
    return TransactionHistory(
        from = start,
        until = until,
        today = today,
        entries = if (complete) entries else entries.filter { !it.date.isBefore(start) },
        complete = complete,
    )
}

/**
 * The transactions of the last [HISTORY_DAYS] days, loaded once for the screens that need them and kept in memory only,
 * for a few minutes or until something changes ([FireflyRepository.changes]: a write, another connection, another
 * language). [changes] then tells the screens to load again. Loads run in [scope], so leaving a screen does not throw
 * away a finished answer.
 */
class TransactionHistoryStore(
    private val repository: FireflyRepository,
    private val scope: CoroutineScope,
    private val today: () -> LocalDate = LocalDate::now,
    private val nowMillis: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private class Kept(
        val load: Deferred<Result<TransactionHistory>>,
        val day: LocalDate,
        val atMillis: Long,
        /** Completed when a screen waits for the load. */
        val hurry: CompletableJob,
    )

    private val lock = Any()
    private var kept: Kept? = null

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /** Emits after the kept history was dropped: a load started on it never gets the old one. */
    val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    init {
        // Undispatched: subscribed before anything is loaded.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { repository.changes.collect { drop() } }
    }

    /** Forgets the history; the next [get] loads it again. */
    fun drop() {
        synchronized(lock) { kept = null }
        mutableChanges.tryEmit(Unit)
    }

    /**
     * The kept history, else a new one ([fresh] asks for a new one in any case). Callers at the same time share a load.
     * [quietly]: nobody waits for it, so it leaves most of the connections to the server to the screens, until one of them
     * asks for the same history.
     */
    suspend fun get(fresh: Boolean = false, quietly: Boolean = false): TransactionHistory = load(fresh, quietly).await().getOrThrow()

    /** Whether [get] would answer without asking the server. */
    fun isKept(): Boolean = synchronized(lock) { kept?.let { it.isUsable() && it.load.isCompleted } == true }

    private fun Kept.isUsable() = day == today() && nowMillis() - atMillis < MAX_AGE_MILLIS

    private fun load(fresh: Boolean, quietly: Boolean): Deferred<Result<TransactionHistory>> = synchronized(lock) {
        val day = today()
        val current = kept
        if (current != null) {
            if (current.isUsable() && (!fresh || !current.load.isCompleted)) {
                if (!quietly) current.hurry.complete()
                return@synchronized current.load
            }
        }
        val hurry = Job()
        lateinit var load: Deferred<Result<TransactionHistory>>
        load = scope.async(start = CoroutineStart.LAZY) {
            runCatching {
                val concurrency = if (quietly) QUIET_CONCURRENCY else PAGE_CONCURRENCY
                loadHistory(repository, day.minusDays(HISTORY_DAYS), day.plusDays(HISTORY_AHEAD_DAYS), day, concurrency, hurry)
            }.onFailure {
                synchronized(lock) { if (kept?.load === load) kept = null }
            }
        }
        kept = Kept(load, day, nowMillis(), hurry)
        load.start()
        load
    }
}
