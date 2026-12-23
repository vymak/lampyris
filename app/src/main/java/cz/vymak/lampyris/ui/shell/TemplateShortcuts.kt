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
        ShortcutManagerCompat.requestPinShortcut(context, shortcutOf(context, template, dataSourceKey), null)
    }.getOrDefault(false)

    /** Updates the label of a pinned [template] after it was renamed. */
    fun rename(context: Context, template: TransactionTemplate, dataSourceKey: String) {
        runCatching {
            val pinned = pinnedOf(context, listOf(template), dataSourceKey)
            if (pinned.isNotEmpty()) ShortcutManagerCompat.updateShortcuts(context, pinned)
        }
    }

    /**
     * [templates] have come back with a backup: their pinned shortcuts work again (see [disable]), with the names they
     * have now.
     */
    fun enable(context: Context, templates: List<TransactionTemplate>, dataSourceKey: String) {
        runCatching {
            val pinned = pinnedOf(context, templates, dataSourceKey)
            if (pinned.isEmpty()) return
            ShortcutManagerCompat.enableShortcuts(context, pinned)
            ShortcutManagerCompat.updateShortcuts(context, pinned)
        }
    }

    /** Shortcuts as they should be, of those [templates] that are pinned. */
    private fun pinnedOf(context: Context, templates: List<TransactionTemplate>, dataSourceKey: String): List<ShortcutInfoCompat> {
        val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).map { it.id }
        return templates.filter { shortcutId(it.id) in pinned }.map { shortcutOf(context, it, dataSourceKey) }
    }

    private fun shortcutOf(context: Context, template: TransactionTemplate, dataSourceKey: String): ShortcutInfoCompat {
        val request = LaunchRequest.NewTransaction(type = template.type, templateId = template.id)
        return ShortcutInfoCompat.Builder(context, shortcutId(template.id))
            .setShortLabel(template.name.take(SHORT_LABEL))
            .setLongLabel(template.name)
            .setIcon(IconCompat.createWithResource(context, R.drawable.shell_shortcut_template))
            .setIntent(AppShortcuts.intentFor(context, request, dataSourceKey))
            .build()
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
