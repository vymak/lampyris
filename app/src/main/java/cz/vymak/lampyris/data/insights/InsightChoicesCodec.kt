package cz.vymak.lampyris.data.insights

import cz.vymak.lampyris.domain.DayFindings
import cz.vymak.lampyris.domain.InsightChoices
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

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
    val found: StoredFindings? = null,
    val closed: Set<String> = emptySet(),
)

@Serializable
internal data class StoredFindings(
    /** ISO date. */
    val day: String,
    val dearer: Set<String> = emptySet(),
    val missing: Set<String> = emptySet(),
    val year: Int? = null,
)

/** Null for a damaged date: the next check writes it again. */
private fun StoredFindings.toFindings(): DayFindings? =
    runCatching { LocalDate.parse(day) }.getOrNull()?.let { DayFindings(it, dearer, missing, year) }

private fun DayFindings.toStored() = StoredFindings(day.toString(), dearer, missing, reviewYear)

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
        return stored.sources.mapValues { (_, one) ->
            InsightChoices(one.hidden, one.excluded, one.goal, one.found?.toFindings(), one.closed)
        }
    }

    fun encode(sources: Map<String, InsightChoices>): String = json.encodeToString(
        StoredInsightChoices.serializer(),
        StoredInsightChoices(
            sources.filterValues { it != InsightChoices() }
                .mapValues { (_, one) ->
                    StoredChoices(one.hiddenPayments, one.excludedAccounts, one.goalMonths, one.findings?.toStored(), one.closedFindings)
                },
        ),
    )
}
