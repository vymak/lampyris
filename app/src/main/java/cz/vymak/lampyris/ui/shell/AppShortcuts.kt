package cz.vymak.lampyris.ui.shell

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import cz.vymak.lampyris.MainActivity

/** The Android side of [QuickAction] and [LaunchIntents]: publishing the launcher shortcuts and building intents. */
object AppShortcuts {

    /**
     * Replaces the dynamic launcher shortcuts with [quickActions] for this state (labels in the current UI language).
     * Shortcuts pinned to the home screen stay; one whose id is published again gets the new label and icon.
     */
    fun publish(context: Context, connected: Boolean, aiReady: Boolean) {
        runCatching {
            val max = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)
            val actions = quickActions(connected = connected, aiReady = aiReady, max = max)
            if (actions.isEmpty()) {
                ShortcutManagerCompat.removeAllDynamicShortcuts(context)
            } else {
                ShortcutManagerCompat.setDynamicShortcuts(context, actions.map { it.toShortcut(context) })
            }
        }
        // Rate limiting or a launcher without shortcut support must never break the app.
    }

    /** Tells the launcher that the shortcut of [request] was used (its ranking of suggested shortcuts). */
    fun reportUsed(context: Context, request: LaunchRequest) {
        val action = QuickAction.entries.firstOrNull { it.request == request } ?: return
        runCatching { ShortcutManagerCompat.reportShortcutUsed(context, action.id) }
    }

    /**
     * An explicit intent for [MainActivity] that opens [request]; [dataSourceKey] ties ids to the data source they
     * come from (notifications).
     */
    fun intentFor(context: Context, request: LaunchRequest, dataSourceKey: String? = null): Intent {
        val (action, extras) = LaunchIntents.extrasOf(request)
        return Intent(action).setClass(context, MainActivity::class.java).apply {
            extras.forEach { (key, value) -> putExtra(key, value) }
            if (dataSourceKey != null) putExtra(LaunchIntents.EXTRA_DATA_SOURCE, dataSourceKey)
        }
    }

    /** The request of an intent that MainActivity received, or null for the launcher's MAIN and anything unknown. */
    fun parse(intent: Intent): PendingLaunch? =
        LaunchIntents.launchRequestOf(intent.action) { key -> intent.getStringExtra(key) }

    private fun QuickAction.toShortcut(context: Context): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(context.getString(shortLabel))
            .setLongLabel(context.getString(longLabel))
            .setIcon(IconCompat.createWithResource(context, icon))
            .setIntent(intentFor(context, request))
            .setRank(rank)
            .build()
}
