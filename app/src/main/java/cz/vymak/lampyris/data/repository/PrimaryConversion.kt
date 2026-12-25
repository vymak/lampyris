package cz.vymak.lampyris.data.repository

import android.os.SystemClock
import cz.vymak.lampyris.data.api.FireflyApi
import cz.vymak.lampyris.domain.Credentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import retrofit2.HttpException
import java.io.IOException

/**
 * Whether Firefly III converts the other currencies to the primary one for this user ("Convert to primary currency" of the
 * preferences, app/Support/Amount.php convertToPrimary): the user's preference and the exchange rates of the whole server
 * both have to be on. Any user may read both.
 *
 * With it on the summary, the insight totals and most of the insight breakdowns are in the primary currency only, while
 * budgets, categories and transactions keep the original amounts and say the converted ones in `pc_*` fields next to them.
 * Those cannot tell the mode: the server fills `pc_spent` and `pc_earned` with it off too, with the transactions it has a
 * converted amount of from earlier and zeros for the others.
 *
 * Both can be changed in the server's own web interface, so an answer is believed for [KEEP_MILLIS] only. Off until the
 * server says otherwise; a question it does not answer leaves it as it was. One instance is shared by the repositories; when
 * the answer is another one than the screens were told, they load again ([changes]).
 */
class PrimaryConversion internal constructor(
    private val nowMillis: () -> Long,
    private val read: suspend (FireflyApi) -> Boolean = ::readConversion,
) {
    constructor() : this({ SystemClock.elapsedRealtime() })

    private class Known(val credentials: Credentials, val on: Boolean, val until: Long)

    private val lock = Mutex()
    private var known: Known? = null

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The screens were told something else than what is known now. Not a write: nothing was entered. */
    val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    /** Questions answered so far, or given up. */
    @Volatile
    private var asked = 0

    internal suspend fun isOn(credentials: Credentials, api: FireflyApi): Boolean {
        val before = asked
        return lock.withLock {
            val last = known?.takeIf { it.credentials == credentials }
            // Who waited for a question gets what came of it, also nothing: a server that hangs is not waited for again and again.
            if (asked != before || (last != null && nowMillis() < last.until)) last?.on == true else ask(credentials, api, last)
        }
    }

    private suspend fun ask(credentials: Credentials, api: FireflyApi, last: Known?): Boolean {
        val on = try {
            read(api)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val was = last?.on == true
            // Without a connection every next one asks: it may be the reload after the server is back. What the screens are told
            // now is kept in any case, so that another answer is noticed.
            known = Known(credentials, was, nowMillis() + if (e is IOException) 0 else RETRY_MILLIS)
            asked++
            return was
        }
        asked++
        known = Known(credentials, on, nowMillis() + KEEP_MILLIS)
        if (last != null && last.on != on) mutableChanges.tryEmit(Unit)
        return on
    }

    internal companion object {
        const val KEEP_MILLIS = 10 * 60_000L
        const val RETRY_MILLIS = 60_000L
    }
}

private suspend fun readConversion(api: FireflyApi): Boolean {
    val preference = try {
        api.preference("convert_to_primary")
    } catch (e: HttpException) {
        // The user has never had the preference.
        if (e.code() == 404) return false
        throw e
    }
    return preference.at("data", "attributes", "data").isTrue() &&
        api.configuration("configuration.enable_exchange_rates").at("data", "value").isTrue()
}

private fun JsonElement.at(vararg path: String): JsonElement? = path.fold<String, JsonElement?>(this) { json, key -> (json as? JsonObject)?.get(key) }

/** The server compares with ===, so "true" and 1 are no. */
private fun JsonElement?.isTrue(): Boolean = this is JsonPrimitive && !isString && booleanOrNull == true
