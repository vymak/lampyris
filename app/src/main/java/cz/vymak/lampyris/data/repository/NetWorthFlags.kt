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
 */
class NetWorthFlags(private val nowMillis: () -> Long = { SystemClock.elapsedRealtime() }) {

    /** [missing]: account id to whether it has no value. */
    private class Known(val credentials: Credentials, val missing: Map<String, Boolean>, val readAt: Long)

    private val lock = Mutex()
    private var known: Known? = null
    private var failedAt: Pair<Credentials, Long>? = null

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

    /** The accounts of [ids] (all sent with `false`) that count all the same. [fresh]: ask the server again. */
    internal suspend fun countedAmong(
        credentials: Credentials,
        ids: Set<String>,
        fresh: Boolean,
        export: suspend () -> Response<ResponseBody>,
    ): Set<String> {
        if (ids.isEmpty()) return emptySet()
        return lock.withLock {
            if (!isKnown(credentials, ids, fresh)) read(credentials, ids, export)
            val missing = known?.takeIf { it.credentials == credentials }?.missing.orEmpty()
            ids.filterTo(HashSet()) { missing[it] == true }
        }
    }

    /** The app has sent a value for the account [id]; when it is not sure to be [stored], the server has to be asked again. */
    internal suspend fun written(credentials: Credentials, id: String, stored: Boolean) = lock.withLock {
        known = known?.takeIf { it.credentials == credentials }?.let {
            Known(credentials, if (stored) it.missing + (id to false) else it.missing - id, it.readAt)
        } ?: known
    }

    private fun isKnown(credentials: Credentials, ids: Set<String>, fresh: Boolean): Boolean {
        val now = nowMillis()
        if (failedAt?.let { (server, at) -> server == credentials && now - at < RETRY_MILLIS } == true) return true
        val last = known?.takeIf { it.credentials == credentials } ?: return false
        if (fresh || ids.any { it !in last.missing }) return false
        return now - last.readAt < KEEP_MILLIS || ids.none { last.missing[it] == true }
    }

    private suspend fun read(credentials: Credentials, ids: Set<String>, export: suspend () -> Response<ResponseBody>) {
        val missing = withTimeoutOrNull(WAIT_MILLIS) {
            try {
                val response = export()
                runInterruptible { parse(response) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val now = nowMillis()
        if (missing == null) {
            failedAt = credentials to now
        } else {
            failedAt = null
            // One that is not in the export has no other word than the server's.
            known = Known(credentials, ids.associateWith { false } + missing, now)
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

        /** The accounts are on the screen without this, so nobody waits long for it. */
        private const val WAIT_MILLIS = 5_000L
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
