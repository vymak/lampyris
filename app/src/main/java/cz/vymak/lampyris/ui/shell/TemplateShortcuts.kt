package cz.vymak.lampyris.ui.shell

import android.content.Context
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.TransactionTemplate

/**
 * Transaction templates pinned to the home screen ("Přidat na plochu"). They are pinned shortcuts, not dynamic ones,
 * so the launcher's few dynamic slots stay for the quick actions. A deleted template, or every template of a data
 * source after signing out, disables its pinned shortcut; the launcher then greys it out with a message.
 */
object TemplateShortcuts {

    private const val ID_PREFIX = "template_"

    fun shortcutId(templateId: String): String = ID_PREFIX + templateId

    /** Whether the launcher can pin shortcuts at all. */
    fun canPin(context: Context): Boolean =
        runCatching { ShortcutManagerCompat.isRequestPinShortcutSupported(context) }.getOrDefault(false)

    /**
     * Asks the launcher to pin [template] of the data source [dataSourceKey]; false when it cannot. The intent opens a
     * new transaction of the template's type filled from it, only while the app shows that data source.
     */
    fun pin(context: Context, template: TransactionTemplate, dataSourceKey: String): Boolean = runCatching {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val request = LaunchRequest.NewTransaction(type = template.type, templateId = template.id)
        val id = shortcutId(template.id)
        val shortcut = ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(template.name.take(SHORT_LABEL))
            .setLongLabel(template.name)
            .setIcon(IconCompat.createWithResource(context, R.drawable.shell_shortcut_template))
            .setIntent(AppShortcuts.intentFor(context, request, dataSourceKey))
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }.getOrDefault(false)

    /** Updates the label of a pinned [template] after it was renamed. */
    fun rename(context: Context, template: TransactionTemplate, dataSourceKey: String) {
        runCatching {
            val id = shortcutId(template.id)
            val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
            if (pinned.none { it.id == id }) return
            val request = LaunchRequest.NewTransaction(type = template.type, templateId = template.id)
            val shortcut = ShortcutInfoCompat.Builder(context, id)
                .setShortLabel(template.name.take(SHORT_LABEL))
                .setLongLabel(template.name)
                .setIcon(IconCompat.createWithResource(context, R.drawable.shell_shortcut_template))
                .setIntent(AppShortcuts.intentFor(context, request, dataSourceKey))
                .build()
            ShortcutManagerCompat.updateShortcuts(context, listOf(shortcut))
        }
    }

    /** Disables the pinned shortcuts of the templates [templateIds] (deleted, or their data source signed out). */
    fun disable(context: Context, templateIds: List<String>) {
        if (templateIds.isEmpty()) return
        runCatching {
            ShortcutManagerCompat.disableShortcuts(
                context,
                templateIds.map(::shortcutId),
                context.getString(R.string.templates_shortcut_disabled),
            )
        }
    }

    private const val SHORT_LABEL = 25
}
