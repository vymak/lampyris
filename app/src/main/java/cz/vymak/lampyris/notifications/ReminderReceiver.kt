package cz.vymak.lampyris.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cz.vymak.lampyris.LampyrisApp
import cz.vymak.lampyris.domain.ConnectionMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/**
 * The daily reminder's alarm ([ACTION_REMINDER]) shows the reminder when it is due ([shouldRemind]) and sets the next
 * one. Boot, a clock or time zone change and an app update only set the alarm again (alarms do not survive a reboot,
 * and the time of day it fires at depends on the zone).
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as LampyrisApp).container
        val pending = goAsync()
        container.backgroundScope.launch {
            try {
                // A broadcast may run for about 10 s; DataStore answers in milliseconds.
                withTimeoutOrNull(TIMEOUT_MS) {
                    val app = container.settingsRepository.settings.first()
                    var notifications = container.notifications.settings.first()
                    if (intent.action == ACTION_REMINDER) {
                        val today = LocalDate.now()
                        val remind = shouldRemind(
                            prefs = notifications.prefs,
                            connected = app.connectionMode != ConnectionMode.NONE,
                            today = today,
                            lastEntryDate = notifications.lastEntryDate,
                            lastReminderDate = notifications.lastReminderDate,
                        )
                        if (remind) container.notificationSink.post(reminderNotification())
                        // Shown or skipped: today is done either way, so re-arming the alarm today cannot repeat it.
                        if (notifications.prefs.reminder && notifications.lastReminderDate != today) {
                            // Even when it cannot be stored, the alarm of the next day must be set.
                            runCatching { container.notifications.setLastReminderDate(today) }
                            notifications = notifications.copy(lastReminderDate = today)
                        }
                    }
                    container.notificationScheduler.sync(app, notifications)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** The reminder's own alarm (explicit intent from NotificationScheduler). */
        const val ACTION_REMINDER: String = "cz.vymak.lampyris.action.DAILY_REMINDER"

        private const val TIMEOUT_MS = 8_000L
    }
}
