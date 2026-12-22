package cz.vymak.lampyris.data.insights

import cz.vymak.lampyris.domain.InsightChoices
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * The choices of every data source as one JSON document in the "insight_choices" DataStore: a map from
 * AppSettings.dataSourceKey. A damaged document is dropped instead of failing.
 */

@Serializable
internal data class StoredInsightChoices(
    val sources: Map<String, StoredChoices> = emptyMap(),
)

@Serializable
internal data class StoredChoices(
    val hidden: Set<String> = emptySet(),
    val excluded: Set<String> = emptySet(),
    val goal: Int? = null,
)

internal object InsightChoicesCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun decode(text: String?): Map<String, InsightChoices> {
        if (text.isNullOrBlank()) return emptyMap()
        val stored = runCatching { json.decodeFromString(StoredInsightChoices.serializer(), text) }.getOrNull()
            ?: return emptyMap()
        return stored.sources.mapValues { (_, one) -> InsightChoices(one.hidden, one.excluded, one.goal) }
    }

    fun encode(sources: Map<String, InsightChoices>): String = json.encodeToString(
        StoredInsightChoices.serializer(),
        StoredInsightChoices(
            sources.filterValues { it != InsightChoices() }
                .mapValues { (_, one) -> StoredChoices(one.hiddenPayments, one.excludedAccounts, one.goalMonths) },
        ),
    )
}
