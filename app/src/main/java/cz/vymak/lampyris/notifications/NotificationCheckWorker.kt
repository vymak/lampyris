package cz.vymak.lampyris.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cz.vymak.lampyris.LampyrisApp
import kotlinx.coroutines.CancellationException

/**
 * The periodic background check of the server (and the one soon after a write in the app). Always succeeds: a server
 * that cannot be reached is simply checked again next time, never retried in a loop.
 */
class NotificationCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as LampyrisApp).container
        try {
            container.notificationCheck.run(manual = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Unreadable settings: nothing to show this time.
        }
        return Result.success()
    }
}
