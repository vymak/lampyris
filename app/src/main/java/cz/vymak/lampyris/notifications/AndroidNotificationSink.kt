package cz.vymak.lampyris.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.shell.AppShortcuts

/** Creates the channels and shows [AppNotification]s through the system. */
class AndroidNotificationSink(context: Context) : NotificationSink {

    private val context: Context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    /**
     * Creates the channels, or renames them in the current UI language (AppTexts) after a language switch; the
     * user's own channel settings (sound, importance, blocked) stay.
     */
    fun ensureChannels() {
        runCatching {
            manager.createNotificationChannelsCompat(
                NotificationChannelKind.entries.map { kind ->
                    NotificationChannelCompat.Builder(kind.id, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                        .setName(AppTexts.string(kind.nameRes))
                        .setDescription(AppTexts.string(kind.descriptionRes))
                        .build()
                },
            )
        }
    }

    /** The app may post at all: Android 13+ permission granted and notifications of the app not turned off. */
    fun appNotificationsAllowed(): Boolean {
        val permitted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return permitted && manager.areNotificationsEnabled()
    }

    /** True when the user turned [channel] off in the system settings. */
    fun isChannelBlocked(channel: NotificationChannelKind): Boolean =
        manager.getNotificationChannelCompat(channel.id)?.importance == NotificationManagerCompat.IMPORTANCE_NONE

    override fun canPost(channel: NotificationChannelKind): Boolean = appNotificationsAllowed() && !isChannelBlocked(channel)

    @SuppressLint("MissingPermission") // canPost() checks POST_NOTIFICATIONS first.
    override fun post(notification: AppNotification) {
        if (!canPost(notification.channel)) return
        val color = ContextCompat.getColor(context, R.color.lampyris_glow_cyan)
        // The lock screen (when it hides sensitive content) shows only the app and the kind, never names or amounts.
        val publicVersion = NotificationCompat.Builder(context, notification.channel.id)
            .setSmallIcon(R.drawable.ic_notification_lampyris)
            .setColor(color)
            .setContentTitle(AppTexts.string(R.string.app_name))
            .setContentText(AppTexts.string(notification.channel.nameRes))
            .build()
        val built = NotificationCompat.Builder(context, notification.channel.id)
            .setSmallIcon(R.drawable.ic_notification_lampyris)
            .setColor(color)
            .setContentTitle(notification.title)
            .setContentText(notification.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notification.text))
            .setContentIntent(contentIntent(notification))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setCategory(
                if (notification.channel == NotificationChannelKind.REMINDER) {
                    NotificationCompat.CATEGORY_REMINDER
                } else {
                    NotificationCompat.CATEGORY_STATUS
                },
            )
            .build()
        runCatching { manager.notify(notification.key, notification.channel.notificationId, built) }
    }

    /** Removes every notification of the app from the shade: after signing out none keeps names or amounts there. */
    fun cancelAll() {
        runCatching { manager.cancelAll() }
    }

    /**
     * Opens the app on [AppNotification.launch]. The data URI makes each notification's intent distinct, so
     * PendingIntents of different notifications never replace each other's extras.
     */
    private fun contentIntent(notification: AppNotification): PendingIntent {
        val intent = AppShortcuts.intentFor(context, notification.launch, notification.dataSourceKey)
            .setData(Uri.fromParts(URI_SCHEME, notification.key, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context,
            notification.key.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private companion object {
        const val URI_SCHEME = "lampyris-notification"
    }
}
