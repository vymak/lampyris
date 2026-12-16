package cz.vymak.lampyris.data.search

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.domain.RecentSearchItem
import cz.vymak.lampyris.domain.RecentSearchRepository
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.recentSearchDataStore: DataStore<Preferences> by preferencesDataStore(name = "recent_search")

/**
 * [RecentSearchRepository] in its own preferences DataStore ("recent_search"), one JSON document
 * ([RecentSearchCodec]) keyed by the data source. One instance per process (AppContainer).
 */
class DataStoreRecentSearchRepository(
    context: Context,
    private val settings: SettingsRepository,
) : RecentSearchRepository {

    private val dataStore = context.applicationContext.recentSearchDataStore

    override suspend fun items(): List<RecentSearchItem> {
        val key = sourceKey() ?: return emptyList()
        val prefs = dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()
        return RecentSearchCodec.decode(prefs[DOCUMENT])[key].orEmpty()
    }

    override suspend fun remember(item: RecentSearchItem) {
        val key = sourceKey() ?: return
        update { sources -> sources + (key to pushRecent(sources[key].orEmpty(), item)) }
    }

    override suspend fun removeSource(sourceKey: String) = update { it - sourceKey }

    private suspend fun sourceKey(): String? =
        settings.settings.map { it.dataSourceKey }.catch { emit(null) }.first()

    private suspend fun update(
        transform: (Map<String, List<RecentSearchItem>>) -> Map<String, List<RecentSearchItem>>,
    ) {
        dataStore.edit { prefs ->
            val current = RecentSearchCodec.decode(prefs[DOCUMENT])
            val updated = transform(current)
            if (updated != current) prefs[DOCUMENT] = RecentSearchCodec.encode(updated)
        }
    }

    private companion object {
        val DOCUMENT = stringPreferencesKey("recent")
    }
}
