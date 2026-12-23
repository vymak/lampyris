package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.insights.InsightChoicesCodec
import cz.vymak.lampyris.data.templates.TemplateCodec
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.RecentSearchRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.TemplateRepository
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.math.BigDecimal

/**
 * What the app keeps about the offline data outside the ledger: templates, the choices of the statistics, low balance
 * limits, the default account and the planned monthly income. The ids in them mean something only together with their
 * ledger, because ids start at 1 in each, and the income is in its main currency. So they travel with it in a backup
 * (a few named documents) and a restore replaces all of them, also with nothing.
 *
 * Left out on purpose: how the app looks, its lock, which notifications it shows, the AI key and the mailbox with its
 * passwords belong to the phone, recent searches and what was notified already belong to the replaced data.
 */
internal class LocalAppData(
    private val settings: SettingsRepository,
    private val templates: TemplateRepository,
    private val choices: InsightPreferences,
    private val notifications: NotificationSettingsRepository,
    private val recentSearches: RecentSearchRepository,
) {

    /** The documents for a backup. Only in the offline mode: the stores answer for the present data source. */
    suspend fun export(): Map<String, String> {
        val app = localSettings()
        return buildMap {
            // One document each, because a stored record has a size limit and notes can be long.
            templates.templates.first().forEachIndexed { index, template ->
                put("$TEMPLATE$index", TemplateCodec.encode(mapOf(KEY to listOf(template))))
            }
            // What was found belongs to the phone and is found again.
            put(CHOICES, InsightChoicesCodec.encode(mapOf(KEY to choices.choices.first().copy(findings = null))))
            val limits = notifications.settings.first().source(KEY).thresholds
            put(LOW_BALANCE, Json.encodeToString(limits.mapValues { (_, amount) -> amount.toPlainString() }))
            app.defaultAccountId?.let { put(DEFAULT_ACCOUNT, it) }
            app.plannedIncome?.let { put(PLANNED_INCOME, it.toPlainString()) }
        }
    }

    /**
     * Replaces everything with [documents] of a restored backup; what they do not mention ends up empty. Can be repeated
     * when it was interrupted. Returns the ids of the templates that are gone, for their pinned shortcuts.
     */
    suspend fun replace(documents: Map<String, String>): List<String> {
        localSettings()
        settings.setDefaultAccountId(documents[DEFAULT_ACCOUNT]?.takeIf { it.isNotBlank() })
        settings.setPlannedIncome(documents[PLANNED_INCOME]?.let(::amountOf)?.takeIf { it.signum() > 0 })
        // Nothing of the restored data has been checked or shown yet.
        notifications.updateSource(KEY) { SourceNotificationState(thresholds = limitsOf(documents[LOW_BALANCE])) }
        recentSearches.removeSource(KEY)
        choices.removeSource(KEY)
        InsightChoicesCodec.decode(documents[CHOICES])[KEY]?.let { restored -> choices.update { restored.copy(findings = null) } }
        val restored = documents.keys
            .mapNotNull { name -> name.removePrefix(TEMPLATE).takeIf { it != name }?.toIntOrNull()?.let { it to name } }
            .sortedBy { (index, _) -> index }
            .flatMap { (_, name) -> TemplateCodec.decode(documents[name])[KEY].orEmpty() }
        val removed = templates.removeSource(KEY)
        for (template in restored) {
            check(templates.add(template) != TemplateRepository.AddResult.NOT_CONNECTED) { "not in the offline mode" }
        }
        return removed - restored.mapTo(HashSet()) { it.id }
    }

    private suspend fun localSettings(): AppSettings =
        settings.settings.first().also { check(it.connectionMode == ConnectionMode.LOCAL) { "not in the offline mode" } }

    private fun limitsOf(text: String?): Map<String, BigDecimal> {
        if (text == null) return emptyMap()
        val stored = try {
            Json.decodeFromString<Map<String, String>>(text)
        } catch (_: SerializationException) {
            return emptyMap()
        }
        return stored.mapNotNull { (id, amount) -> amountOf(amount)?.let { id to it } }.toMap()
    }

    private fun amountOf(text: String): BigDecimal? = text.toBigDecimalOrNull()

    private companion object {
        const val KEY = AppSettings.LOCAL_SOURCE_KEY
        const val TEMPLATE = "template/"
        const val CHOICES = "insight_choices"
        const val LOW_BALANCE = "low_balance_limits"
        const val DEFAULT_ACCOUNT = "default_account"
        const val PLANNED_INCOME = "planned_income"
    }
}
