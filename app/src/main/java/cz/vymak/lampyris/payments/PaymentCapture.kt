package cz.vymak.lampyris.payments

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationManagerCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.notifications.NotificationChannelKind
import cz.vymak.lampyris.notifications.NotificationSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

private val Context.paymentsDataStore: DataStore<Preferences> by preferencesDataStore(name = "payments")

/** Settings → Platby z oznámení: off by default; [packages] are the apps whose notifications are read. */
data class PaymentCaptureSettings(
    val enabled: Boolean = false,
    val packages: Set<String> = emptySet(),
    /** When a payment was last recognized and in which app (shown in the settings; no amount is stored). */
    val lastMatchAt: Long? = null,
    val lastMatchPackage: String? = null,
)

/**
 * Turns payment notifications of the chosen apps into offers ("Zapsat výdaj?"): PaymentNotificationListener hands
 * every notification over; this drops all but those of [PaymentCaptureSettings.packages], reads the payment locally
 * ([parsePaymentNotification]) and posts the offer. Nothing is stored but the time and app of the last match, nothing is sent
 * anywhere; the user saves the transaction (or not) in the editor.
 */
class PaymentCapture(
    context: Context,
    private val settingsRepository: SettingsRepository,
    private val sink: NotificationSink,
    private val scope: CoroutineScope,
) {
    private val context: Context = context.applicationContext
    private val store = context.applicationContext.paymentsDataStore

    val settings: Flow<PaymentCaptureSettings> = store.data
        .map { prefs ->
            PaymentCaptureSettings(
                enabled = prefs[ENABLED] ?: false,
                packages = prefs[PACKAGES].orEmpty(),
                lastMatchAt = prefs[LAST_MATCH_AT],
                lastMatchPackage = prefs[LAST_MATCH_PACKAGE],
            )
        }
        .catch { emit(PaymentCaptureSettings()) }

    suspend fun setEnabled(enabled: Boolean) {
        store.edit { it[ENABLED] = enabled }
    }

    suspend fun setPackage(packageName: String, watched: Boolean) {
        store.edit { prefs ->
            val current = prefs[PACKAGES].orEmpty()
            prefs[PACKAGES] = if (watched) current + packageName else current - packageName
        }
    }

    /** Lampyris may read notifications (Settings → Notification access). */
    fun hasAccess(): Boolean = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    /** Lampyris can show the offers (notifications allowed and the channel not turned off). */
    fun canOffer(): Boolean = sink.canPost(NotificationChannelKind.PAYMENTS)

    /** The app's name as the launcher shows it, or the package name when it is not installed any more. */
    fun appLabel(packageName: String): String = try {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }

    /**
     * A notification of [packageName] ([notificationKey]: the system's key of that notification, [shownAt]: its own
     * time, `Notification.when`; called on the listener's thread, the work runs in the background).
     */
    fun onNotification(
        packageName: String,
        notificationKey: String,
        shownAt: Long,
        title: String?,
        text: String?,
        postedAt: Long,
    ) {
        if (packageName == context.packageName) return
        // A payment notification is a line or two. A chat app the user allowed can post pages of text: only its
        // start is parsed, and nothing longer is kept in memory.
        val shortTitle = title?.take(MAX_TITLE_CHARS)
        val shortText = text?.take(MAX_TEXT_CHARS)
        scope.launch {
            try {
                val prefs = settings.first()
                if (!prefs.enabled || packageName !in prefs.packages) return@launch
                val dedupeKey = paymentDedupeKey(notificationKey, shownAt, shortTitle, shortText)
                offer(packageName, shortTitle, shortText, postedAt, dedupeKey)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An unreadable notification or settings: no offer this time.
            }
        }
    }

    /**
     * "Ukázat ukázkovou nabídku": a sample payment in the UI language through the same path. False when it cannot be
     * shown.
     */
    suspend fun offerSample(): Boolean {
        if (!canOffer()) return false
        val text = AppTexts.pick(SAMPLE_TEXT_CS, SAMPLE_TEXT_EN)
        return offer(context.packageName, SAMPLE_TITLE, text, System.currentTimeMillis(), dedupeKey = null)
    }

    /** Offers the payment in a notification; [dedupeKey] null = the sample (not remembered, not recorded). */
    private suspend fun offer(packageName: String, title: String?, text: String?, postedAt: Long, dedupeKey: String?): Boolean {
        val app = settingsRepository.settings.first()
        if (app.connectionMode == ConnectionMode.NONE) return false
        val label = appLabel(packageName)
        val draft = parsePaymentNotification(title, text, label) ?: return false
        val record = dedupeKey != null
        if (dedupeKey != null && !remember(dedupeKey, postedAt)) return false
        val key = "payment:$packageName:$postedAt"
        sink.post(paymentOffer(draft, label, postedAt, hideAmounts = app.hidesAmountsOutsideApp, key = key))
        if (record) {
            store.edit {
                it[LAST_MATCH_AT] = postedAt
                it[LAST_MATCH_PACKAGE] = packageName
            }
        }
        return true
    }

    private val recentMutex = Mutex()
    private val recent = ArrayDeque<Recent>()

    /**
     * False for the same notification again: apps update or repost a notification with the same key, time and text.
     * Two equal payments are two notifications, or two messages of one conversation with their own times, and are both
     * offered.
     */
    private suspend fun remember(dedupeKey: String, postedAt: Long): Boolean = recentMutex.withLock {
        recent.removeAll { postedAt - it.at > DUPLICATE_WINDOW_MS || it.at - postedAt > DUPLICATE_WINDOW_MS }
        val duplicate = recent.any { it.key == dedupeKey }
        if (!duplicate) {
            recent.addLast(Recent(dedupeKey, postedAt))
            while (recent.size > MAX_RECENT) recent.removeFirst()
        }
        !duplicate
    }

    private class Recent(val key: String, val at: Long)

    private companion object {
        val ENABLED = booleanPreferencesKey("enabled")
        val PACKAGES = stringSetPreferencesKey("packages")
        val LAST_MATCH_AT = longPreferencesKey("last_match_at")
        val LAST_MATCH_PACKAGE = stringPreferencesKey("last_match_package")
        const val DUPLICATE_WINDOW_MS = 30L * 60 * 1000
        const val MAX_RECENT = 20

        // The sample goes through the parser like a real notification.
        const val SAMPLE_TITLE = "Lampyris"
        const val SAMPLE_TEXT_CS = "Platba kartou 349,90 CZK, Kavárna U Lampy, dne 12.12."
        const val SAMPLE_TEXT_EN = "Card payment CZK 349.90 at Lamp Café on 12/12"
    }
}

/** How much of a notification is read: a payment notification is a line or two, a chat message can be pages. */
internal const val MAX_TITLE_CHARS = 200
internal const val MAX_TEXT_CHARS = 1000

/**
 * Identity of one notification for the duplicate check: a SHA-256 of its key, its own time and its text, so the
 * check does not keep the text of the notification in memory.
 */
internal fun paymentDedupeKey(notificationKey: String, shownAt: Long, title: String?, text: String?): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("$notificationKey|$shownAt|$title|$text".toByteArray(Charsets.UTF_8))
    return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }
}
