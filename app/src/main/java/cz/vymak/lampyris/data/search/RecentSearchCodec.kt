package cz.vymak.lampyris.data.search

import cz.vymak.lampyris.domain.RecentSearchItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * The recent quick search items of every data source as one JSON document in the "recent_search" DataStore: a map from
 * AppSettings.dataSourceKey to its list. A damaged document or entry is dropped instead of failing.
 */

@Serializable
internal data class StoredRecentSearches(
    val sources: Map<String, List<StoredRecentSearch>> = emptyMap(),
)

@Serializable
internal data class StoredRecentSearch(
    val key: String = "",
    val title: String = "",
    val subtitle: String? = null,
    val type: String? = null,
)

internal object RecentSearchCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun decode(text: String?): Map<String, List<RecentSearchItem>> {
        if (text.isNullOrBlank()) return emptyMap()
        val stored = runCatching { json.decodeFromString(StoredRecentSearches.serializer(), text) }.getOrNull()
            ?: return emptyMap()
        return stored.sources.mapValues { (_, list) ->
            list.filter { it.key.isNotBlank() && it.title.isNotBlank() }
                .map { RecentSearchItem(key = it.key, title = it.title, subtitle = it.subtitle, type = it.type) }
        }
    }

    fun encode(sources: Map<String, List<RecentSearchItem>>): String =
        json.encodeToString(
            StoredRecentSearches.serializer(),
            StoredRecentSearches(
                sources.filterValues { it.isNotEmpty() }.mapValues { (_, list) ->
                    list.map { StoredRecentSearch(key = it.key, title = it.title, subtitle = it.subtitle, type = it.type) }
                },
            ),
        )
}

/** [item] first, without an older entry of the same key, at most [max]. */
internal fun pushRecent(
    list: List<RecentSearchItem>,
    item: RecentSearchItem,
    max: Int = RecentSearchItem.MAX_PER_SOURCE,
): List<RecentSearchItem> = (listOf(item) + list.filter { it.key != item.key }).take(max)
