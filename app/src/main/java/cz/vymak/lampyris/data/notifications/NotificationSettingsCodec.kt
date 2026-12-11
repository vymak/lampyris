package cz.vymak.lampyris.data.notifications

import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/*
 * The notification settings as one JSON document in the "notifications" DataStore. Amounts are plain strings
 * (BigDecimal.toPlainString), dates ISO strings, the reminder time "HH:mm", instants epoch milliseconds. Values that do
 * not parse fall back to the defaults instead of failing, so a damaged entry never breaks the app or the check.
 */

@Serializable
internal data class StoredNotificationSettings(
    val subscriptions: Boolean = false,
    val subscriptionLeadDays: Int = NotificationPrefs.DEFAULT_LEAD_DAYS,
    val budgets: Boolean = false,
    val lowBalance: Boolean = false,
    val reminder: Boolean = false,
    val reminderTime: String? = null,
    val reminderSkipIfEntered: Boolean = true,
    val lastEntryDate: String? = null,
    val lastReminderDate: String? = null,
    val sources: Map<String, StoredSourceState> = emptyMap(),
)

@Serializable
internal data class StoredSourceState(
    val thresholds: Map<String, String> = emptyMap(),
    val fired: Map<String, String> = emptyMap(),
    val lastCheck: Long? = null,
    val lastCheckOk: Boolean? = null,
)

internal object NotificationSettingsCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun decode(text: String?): NotificationSettings {
        if (text.isNullOrBlank()) return NotificationSettings()
        val stored = runCatching { json.decodeFromString(StoredNotificationSettings.serializer(), text) }
            .getOrNull() ?: return NotificationSettings()
        return stored.toDomain()
    }

    fun encode(settings: NotificationSettings): String =
        json.encodeToString(StoredNotificationSettings.serializer(), settings.toStored())

    private fun StoredNotificationSettings.toDomain() = NotificationSettings(
        prefs = NotificationPrefs(
            subscriptions = subscriptions,
            subscriptionLeadDays = subscriptionLeadDays.takeIf { it in NotificationPrefs.LEAD_DAY_OPTIONS }
                ?: NotificationPrefs.DEFAULT_LEAD_DAYS,
            budgets = budgets,
            lowBalance = lowBalance,
            reminder = reminder,
            reminderTime = reminderTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                ?: NotificationPrefs.DEFAULT_REMINDER_TIME,
            reminderSkipIfEntered = reminderSkipIfEntered,
        ),
        sources = sources.mapValues { (_, source) -> source.toDomain() },
        lastEntryDate = lastEntryDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        lastReminderDate = lastReminderDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    )

    private fun StoredSourceState.toDomain() = SourceNotificationState(
        thresholds = thresholds.mapNotNull { (id, amount) -> amount.toBigDecimalOrNull()?.let { id to it } }.toMap(),
        fired = fired.mapNotNull { (key, date) -> runCatching { LocalDate.parse(date) }.getOrNull()?.let { key to it } }
            .toMap(),
        lastCheck = lastCheck?.let { Instant.ofEpochMilli(it) },
        lastCheckOk = lastCheckOk,
    )

    private fun NotificationSettings.toStored() = StoredNotificationSettings(
        subscriptions = prefs.subscriptions,
        subscriptionLeadDays = prefs.subscriptionLeadDays,
        budgets = prefs.budgets,
        lowBalance = prefs.lowBalance,
        reminder = prefs.reminder,
        reminderTime = prefs.reminderTime.withSecond(0).withNano(0).toString(),
        reminderSkipIfEntered = prefs.reminderSkipIfEntered,
        lastEntryDate = lastEntryDate?.toString(),
        lastReminderDate = lastReminderDate?.toString(),
        sources = sources.mapValues { (_, source) -> source.toStored() },
    )

    private fun SourceNotificationState.toStored() = StoredSourceState(
        thresholds = thresholds.mapValues { (_, amount) -> amount.toPlainString() },
        fired = fired.mapValues { (_, date) -> date.toString() },
        lastCheck = lastCheck?.toEpochMilli(),
        lastCheckOk = lastCheckOk,
    )

    private fun String.toBigDecimalOrNull(): BigDecimal? = runCatching { BigDecimal(this) }.getOrNull()
}
