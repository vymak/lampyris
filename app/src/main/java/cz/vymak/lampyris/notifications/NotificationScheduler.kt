package cz.vymak.lampyris.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import cz.vymak.lampyris.di.networkConstraints
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Keeps the system schedule in step with the settings:
 * - the daily reminder as an inexact alarm with a 10 minute window (no exact-alarm permission needed; unlike
 *   background work it is not deferred for hours),
 * - the periodic check of payments, budgets and balances (WorkManager, about every 6 hours), only while one of these
 *   kinds is on, and not in demo. For a server it waits for a network; the offline mode needs none.
 *
 * Idempotent: AppContainer calls [sync] on every start and change, ReminderReceiver after each reminder, reboot and
 * clock change.
 */
class NotificationScheduler(context: Context) {

    private val context: Context = context.applicationContext

    fun sync(app: AppSettings, notifications: NotificationSettings) {
        val prefs = notifications.prefs
        if (prefs.reminder && app.connectionMode != ConnectionMode.NONE) {
            val now = ZonedDateTime.now()
            val handledToday = notifications.lastReminderDate == LocalDate.now()
            val at = nextReminderAt(now, prefs.reminderTime, handledToday)
            runCatching {
                alarmManager().setWindow(
                    AlarmManager.RTC_WAKEUP,
                    at.toInstant().toEpochMilli(),
                    REMINDER_WINDOW_MS,
                    reminderIntent(),
                )
            }
        } else {
            runCatching { alarmManager().cancel(reminderIntent()) }
        }

        runCatching {
            val workManager = WorkManager.getInstance(context)
            val request = periodicCheckRequest(app.connectionMode, notifications)
            if (request != null) {
                // UPDATE: the request depends on the mode. It keeps the time of the next run.
                workManager.enqueueUniquePeriodicWork(PERIODIC_CHECK, ExistingPeriodicWorkPolicy.UPDATE, request)
            } else {
                workManager.cancelUniqueWork(PERIODIC_CHECK)
                workManager.cancelUniqueWork(SOON_CHECK)
            }
        }
    }

    /**
     * A check shortly after a write in the app (a new expense may push a budget over 80 % or a balance under its
     * threshold); later writes within the delay push it back, so a burst of edits makes one check. In the offline mode
     * also after what the data did by itself. [needsNetwork]: [ConnectionMode.needsNetwork].
     */
    fun checkSoon(needsNetwork: Boolean) {
        runCatching {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(SOON_CHECK, ExistingWorkPolicy.REPLACE, soonCheckRequest(needsNetwork))
        }
    }

    private fun alarmManager(): AlarmManager = context.getSystemService(AlarmManager::class.java)

    private fun reminderIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_REMINDER,
        Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_REMINDER),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        /** The shortest window the platform allows for an inexact alarm (Android 12+ enforces 10 minutes). */
        const val REMINDER_WINDOW_MS: Long = 10L * 60 * 1000
        const val REQUEST_REMINDER = 1

        const val PERIODIC_CHECK = "lampyris-notification-check"
        const val SOON_CHECK = "lampyris-notification-check-soon"
    }
}

private const val CHECK_INTERVAL_HOURS = 6L
private const val SOON_DELAY_SECONDS = 30L

/** The periodic check for [mode], or null when there is nothing to check in the background. */
internal fun periodicCheckRequest(mode: ConnectionMode, notifications: NotificationSettings): PeriodicWorkRequest? {
    if (!mode.checksInBackground || !notifications.prefs.anyServerCheck) return null
    return PeriodicWorkRequestBuilder<NotificationCheckWorker>(CHECK_INTERVAL_HOURS, TimeUnit.HOURS)
        .setConstraints(networkConstraints(mode.needsNetwork))
        .build()
}

internal fun soonCheckRequest(needsNetwork: Boolean): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<NotificationCheckWorker>()
        .setInitialDelay(SOON_DELAY_SECONDS, TimeUnit.SECONDS)
        .setConstraints(networkConstraints(needsNetwork))
        .build()
