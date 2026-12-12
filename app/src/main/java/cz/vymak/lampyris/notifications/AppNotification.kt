package cz.vymak.lampyris.notifications

import androidx.annotation.StringRes
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.shell.LaunchRequest

/**
 * The notification channels, one per kind, so each can be silenced in the system settings on its own. [notificationId]
 * is the id part of (tag = [AppNotification.key], id) under which a notification is shown, so a key is replaced, never
 * shown twice.
 */
enum class NotificationChannelKind(
    val id: String,
    @param:StringRes val nameRes: Int,
    @param:StringRes val descriptionRes: Int,
    val notificationId: Int,
) {
    SUBSCRIPTIONS("subscriptions", R.string.notif_channel_subscriptions, R.string.notif_channel_subscriptions_text, 1),
    BUDGETS("budgets", R.string.notif_channel_budgets, R.string.notif_channel_budgets_text, 2),
    LOW_BALANCE("low_balance", R.string.notif_channel_low_balance, R.string.notif_channel_low_balance_text, 3),
    REMINDER("reminder", R.string.notif_channel_reminder, R.string.notif_channel_reminder_text, 4),
    /** A payment read from a bank or wallet notification, offered for saving (payments/). */
    PAYMENTS("payments", R.string.notif_channel_payments, R.string.notif_channel_payments_text, 5),
}

/**
 * A notification to show, built by pure code (texts already in the UI language). A tap opens [launch]; its ids belong
 * to [dataSourceKey] (AppSettings.dataSourceKey), so a tap after switching to another source only opens the app.
 */
data class AppNotification(
    /** Stable identity: the same key replaces the notification instead of adding another one. */
    val key: String,
    val channel: NotificationChannelKind,
    val title: String,
    val text: String,
    val launch: LaunchRequest,
    val dataSourceKey: String?,
)

/** Where notifications go: the system in the app, a list in JVM tests. */
interface NotificationSink {
    /** Notifications are allowed (permission, app and [channel] not blocked in the system settings). */
    fun canPost(channel: NotificationChannelKind): Boolean

    fun post(notification: AppNotification)
}
