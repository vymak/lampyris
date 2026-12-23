package cz.vymak.lampyris.data.insights

import cz.vymak.lampyris.domain.Findings
import cz.vymak.lampyris.domain.InsightChoices
import java.math.BigDecimal
import java.time.LocalDate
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
    val look: StoredFindings? = null,
    val closed: Set<String> = emptySet(),
)

/** Not under "found": a test version stored something else there, and a wrong shape would drop the whole document. */
@Serializable
internal data class StoredFindings(
    /** Dates are ISO. */
    val day: String? = null,
    val tried: String? = null,
    val dearer: List<StoredDearer> = emptyList(),
    val expected: List<StoredExpected> = emptyList(),
    val missing: Set<String> = emptySet(),
    val missingDay: String? = null,
    val asked: String? = null,
    val years: Set<Int> = emptySet(),
)

@Serializable
internal data class StoredDearer(val id: String, val key: String, val since: String)

@Serializable
internal data class StoredExpected(
    val id: String,
    val key: String,
    val name: String,
    val partyId: String? = null,
    val party: String? = null,
    val subscription: String? = null,
    val account: String? = null,
    val dues: List<String>,
    val paid: String,
    val within: Long,
    val amount: String? = null,
    val currency: String? = null,
    val delay: Long = 0,
)

/** Null when a date is damaged: the next look writes it again. */
private fun StoredFindings.toFindings(): Findings? = runCatching {
    Findings(
        day = day?.let(LocalDate::parse),
        tried = tried?.let(LocalDate::parse),
        dearer = dearer.map { Findings.Dearer(it.id, it.key, LocalDate.parse(it.since)) },
        expected = expected.map {
            Findings.Expected(
                it.id, it.key, it.name, it.partyId, it.party, it.subscription, it.account, it.dues.map(LocalDate::parse),
                LocalDate.parse(it.paid), it.within, it.amount?.let(::BigDecimal), it.currency, it.delay,
            )
        },
        missing = missing,
        missingDay = missingDay?.let(LocalDate::parse),
        asked = asked?.let(LocalDate::parse),
        years = years,
    )
}.getOrNull()

private fun Findings.toStored() = StoredFindings(
    day = day?.toString(),
    tried = tried?.toString(),
    dearer = dearer.map { StoredDearer(it.id, it.key, it.since.toString()) },
    expected = expected.map {
        StoredExpected(
            it.id, it.key, it.name, it.partyId, it.partyName, it.subscriptionId, it.account, it.dues.map(LocalDate::toString),
            it.lastPaid.toString(), it.within, it.amount?.toPlainString(), it.currency, it.delay,
        )
    },
    missing = missing,
    missingDay = missingDay?.toString(),
    asked = asked?.toString(),
    years = years,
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
        return stored.sources.mapValues { (_, one) ->
            InsightChoices(one.hidden, one.excluded, one.goal, one.look?.toFindings(), one.closed)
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
