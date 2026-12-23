package cz.vymak.lampyris.data.local

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async

/**
 * Runs [block], whose blocking calls may take forever because they go into another app, so that a cancelled caller does not
 * wait for them: it goes on at once and [block] is left to itself, with `isActive` false. What must not happen after the
 * cancellation belongs after this call, and what [block] leaves behind then it has to clean up itself.
 */
internal suspend fun <T> abandonable(block: suspend CoroutineScope.() -> T): T {
    val running = CoroutineScope(Dispatchers.IO).async(block = block)
    try {
        return running.await()
    } catch (e: CancellationException) {
        running.cancel()
        throw e
    }
}
