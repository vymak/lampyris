package cz.vymak.lampyris.domain.notifications

import kotlinx.coroutines.flow.Flow
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Which notifications the user wants. Everything is off until the user turns it on (Settings → Notifications). */
data class NotificationPrefs(
    /** A subscription payment is due within [subscriptionLeadDays] days (checked in the background). */
    val subscriptions: Boolean = false,
    /** 0 = on the due date, 1 = a day before, 3 = three days before. */
    val subscriptionLeadDays: Int = DEFAULT_LEAD_DAYS,
    /** A budget limit reached 80 % or went over 100 % (checked in the background). */
    val budgets: Boolean = false,
    /** An asset account with a threshold fell below it (thresholds per data source, checked in the background). */
    val lowBalance: Boolean = false,
    /** A daily reminder to add the day's expenses (local, no network). */
    val reminder: Boolean = false,
    val reminderTime: LocalTime = DEFAULT_REMINDER_TIME,
    /** No reminder on a day something was saved in the app. */
    val reminderSkipIfEntered: Boolean = true,
) {
    /** At least one kind needs the periodic check of the data (on the server, or in the phone in the offline mode). */
    val anyServerCheck: Boolean get() = subscriptions || budgets || lowBalance

    val any: Boolean get() = anyServerCheck || reminder

    companion object {
        const val DEFAULT_LEAD_DAYS: Int = 1
        val LEAD_DAY_OPTIONS: List<Int> = listOf(0, 1, 3)
        val DEFAULT_REMINDER_TIME: LocalTime = LocalTime.of(20, 0)
    }
}

/**
 * What belongs to one data source (AppSettings.dataSourceKey): account ids are valid only there, so trying the demo
 * never touches the thresholds of the server.
 */
data class SourceNotificationState(
    /** Asset account id → balance below which "Nízký zůstatek" notifies, in the account's currency. */
    val thresholds: Map<String, BigDecimal> = emptyMap(),
    /** Keys of notifications already shown (deduplication), with the day they were shown. */
    val fired: Map<String, LocalDate> = emptyMap(),
    /** The last background check and whether it could read the data. */
    val lastCheck: Instant? = null,
    val lastCheckOk: Boolean? = null,
)

data class NotificationSettings(
    val prefs: NotificationPrefs = NotificationPrefs(),
    val sources: Map<String, SourceNotificationState> = emptyMap(),
    /** The last day something was saved in the app (for [NotificationPrefs.reminderSkipIfEntered]). */
    val lastEntryDate: LocalDate? = null,
    /** The last day the daily reminder was shown or skipped (it comes at most once a day). */
    val lastReminderDate: LocalDate? = null,
) {
    fun source(key: String?): SourceNotificationState =
        key?.let { sources[it] } ?: SourceNotificationState()
}

/** Persistence of the notification settings (its own DataStore in the app, an in-memory fake in JVM tests). */
interface NotificationSettingsRepository {
    val settings: Flow<NotificationSettings>

    suspend fun updatePrefs(transform: (NotificationPrefs) -> NotificationPrefs)

    suspend fun updateSource(sourceKey: String, transform: (SourceNotificationState) -> SourceNotificationState)

    /** Forgets everything stored for [sourceKey] (signing out: the key is the server URL). */
    suspend fun removeSource(sourceKey: String)

    suspend fun setLastEntryDate(date: LocalDate)

    suspend fun setLastReminderDate(date: LocalDate)
}
