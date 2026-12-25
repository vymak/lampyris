package cz.vymak.lampyris.data.repository

import android.os.SystemClock
import cz.vymak.lampyris.data.api.ApiErrors
import cz.vymak.lampyris.data.attachments.limitedTo
import cz.vymak.lampyris.data.extras.CsvRecordReader
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ResponseBody
import retrofit2.Response
import java.io.Reader

/**
 * Which accounts count towards the net worth although the server's `/accounts` says they do not.
 *
 * An account made by the first-run wizard of Firefly III has no `include_net_worth` at all. The server counts it (its
 * net worth and its web form take a missing value for yes), but AccountTransformer answers `false`, the same as for an
 * account the user has left out. Only the account export tells the two apart: its `in_net_worth` is empty for the first
 * and "0" for the other (seen in the source of v6.7.15 and v6.7.23).
 *
 * The export is read only when an own account comes with `false`. An account that has a value never loses it, so from then
 * on the server's word is right; one without a value may be left out on the web meanwhile, so that answer is kept for
 * [KEEP_MILLIS] only. When the export cannot be read, the accounts stay as the server sent them. One instance is shared
 * by the repositories.
 *
 * The export covers every account of every type and can take long, so it is read in the background ([scope]). The lists
 * wait for it shortly, and once it has proven slow not at all; the last answer stays until a newer one. When a late answer
 * changes what the screens were told, they load again ([changes]).
 */
class NetWorthFlags(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val nowMillis: () -> Long = { SystemClock.elapsedRealtime() },
) {

    /** What is known of one server. */
    private class Known(val credentials: Credentials) {
        /** Account id to whether it has no value; null = not read yet. */
        var missing: Map<String, Boolean>? = null
        var readAt = 0L
        var failedAt: Long? = null

        /** The read whose answer counts. */
        var reading: Job? = null
        var isSlow = false

        /** Account id to whether the screens were told that it counts, for those that come with `false`. */
        val told = HashMap<String, Boolean>()
    }

    private val lock = Mutex()
    private var known: Known? = null

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The screens were told something else than what is known now. */
    val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    /** [accounts] with the right [Account.includeInNetWorth]. */
    internal suspend fun correct(
        credentials: Credentials,
        accounts: List<Account>,
        export: suspend () -> Response<ResponseBody>,
    ): List<Account> {
        val doubtful = accounts.filter { !it.includeInNetWorth && it.type in COUNTED_TYPES }.mapTo(LinkedHashSet()) { it.id }
        val counted = countedAmong(credentials, doubtful, fresh = false, export)
        return if (counted.isEmpty()) accounts else accounts.map { if (it.id in counted) it.copy(includeInNetWorth = true) else it }
    }

    /**
     * The accounts of [ids] (all sent with `false`) that count all the same. [fresh]: ask the server again, and wait longer
     * when nothing is known yet.
     */
    internal suspend fun countedAmong(
        credentials: Credentials,
        ids: Set<String>,
        fresh: Boolean,
        export: suspend () -> Response<ResponseBody>,
    ): Set<String> {
        if (ids.isEmpty()) return emptySet()
        var reading: Job? = null
        var wait = 0L
        val known = lock.withLock {
            knownOf(credentials).also {
                if (it.reading == null && !it.isSettled(ids, fresh)) it.reading = read(it, ids, export)
                reading = it.reading
                wait = when {
                    fresh && it.missing?.keys?.containsAll(ids) != true -> FRESH_WAIT_MILLIS
                    it.isSlow -> 0L
                    else -> WAIT_MILLIS
                }
            }
        }
        val isLate = reading?.let { withTimeoutOrNull(wait) { it.join() } == null } == true
        return lock.withLock {
            if (isLate) known.isSlow = true
            ids.filterTo(HashSet()) { known.missing?.get(it) == true }.also { counted -> ids.forEach { known.told[it] = it in counted } }
        }
    }

    /** The app has sent a value for the account [id]; when it is not sure to be [stored], the server has to be asked again. */
    internal suspend fun written(credentials: Credentials, id: String, stored: Boolean) = lock.withLock {
        val known = known?.takeIf { it.credentials == credentials } ?: return@withLock
        // A read that has already started may not know it.
        known.reading?.cancel()
        known.reading = null
        known.missing = known.missing?.let { if (stored) it + (id to false) else it - id }
        known.told -= id
    }

    private fun knownOf(credentials: Credentials): Known {
        known?.let { if (it.credentials == credentials) return it else it.reading?.cancel() }
        return Known(credentials).also { known = it }
    }

    private fun Known.isSettled(ids: Set<String>, fresh: Boolean): Boolean {
        val now = nowMillis()
        if (failedAt?.let { now - it < RETRY_MILLIS } == true) return true
        val missing = missing ?: return false
        if (fresh || ids.any { it !in missing }) return false
        return now - readAt < KEEP_MILLIS || ids.none { missing[it] == true }
    }

    private fun read(known: Known, ids: Set<String>, export: suspend () -> Response<ResponseBody>): Job = scope.launch {
        val missing = try {
            val response = export()
            runInterruptible { parse(response) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        lock.withLock {
            if (known.reading !== coroutineContext.job) return@launch
            known.reading = null
            // One that is not in the export has no other word than the server's.
            if (missing == null) known.failedAt = nowMillis() else known.accept(ids.associateWith { false } + missing)
        }
    }

    private fun Known.accept(answer: Map<String, Boolean>) {
        missing = answer
        readAt = nowMillis()
        failedAt = null
        if (told.any { (id, counted) -> (answer[id] == true) != counted }) {
            told.clear()
            mutableChanges.tryEmit(Unit)
        }
    }

    private fun parse(response: Response<ResponseBody>): Map<String, Boolean> {
        if (!response.isSuccessful) throw ApiErrors.fromHttp(response.code(), response.errorBody()?.string())
        val body = response.body() ?: throw FireflyException.Server(response.code(), "Empty export")
        return body.use { parse(it.byteStream().limitedTo(MAX_BYTES).bufferedReader()) }
    }

    internal companion object {
        private val COUNTED_TYPES = setOf(AccountType.ASSET, AccountType.LIABILITY)
        const val KEEP_MILLIS = 30 * 60_000L
        const val RETRY_MILLIS = 5 * 60_000L

        /** How long the lists wait, so that a usual server shows the right total at once. */
        const val WAIT_MILLIS = 1_500L

        /** The account editor shows the flag as a switch: a wrong one could not be told from the user's own choice. */
        const val FRESH_WAIT_MILLIS = 5_000L
        private const val MAX_BYTES = 20L * 1024 * 1024

        /** Account id to whether it has no value, from the CSV of `data/export/accounts`. */
        fun parse(csv: Reader): Map<String, Boolean> {
            val records = CsvRecordReader(csv)
            val header = records.next()?.fields.orEmpty().map { it.trim() }
            val id = header.indexOf("account_id")
            val flag = header.indexOf("in_net_worth")
            if (id < 0 || flag < 0) throw FireflyException.Server(0, "No accounts in the export")
            val missing = HashMap<String, Boolean>()
            while (true) {
                val fields = records.next()?.fields ?: return missing
                if (fields.size > maxOf(id, flag)) missing[fields[id].trim()] = fields[flag].isBlank()
            }
        }
    }
}
