package cz.vymak.lampyris.payments

import android.app.Notification
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.os.BundleCompat
import cz.vymak.lampyris.LampyrisApp

/**
 * Receives the notifications Android shows once the user allowed Lampyris "Notification access". Everything but the
 * notifications of the apps picked in Settings → Platby z oznámení is dropped right away in [PaymentCapture]; nothing
 * is kept or sent.
 */
class PaymentNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        // Group summaries repeat their children; ongoing ones are progress or media, not payments.
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 || sbn.isOngoing) return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString() ?: lastMessage(extras)
        (applicationContext as LampyrisApp).container.payments
            .onNotification(sbn.packageName, sbn.key, notification.`when`, title, text, sbn.postTime)
    }

    /** The newest message of a messaging-style notification (text messages from the bank). */
    private fun lastMessage(extras: Bundle): String? {
        val messages = BundleCompat.getParcelableArray(extras, Notification.EXTRA_MESSAGES, Parcelable::class.java)
        val last = messages?.lastOrNull() as? Bundle ?: return null
        return last.getCharSequence(MESSAGE_TEXT)?.toString()
    }

    private companion object {
        /** Key of a message's text in Notification.EXTRA_MESSAGES (Notification.MessagingStyle.Message). */
        const val MESSAGE_TEXT = "text"
    }
}
