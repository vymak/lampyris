package cz.vymak.lampyris.data.search

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.data.settings.PrivateDocument
import cz.vymak.lampyris.data.settings.PrivateTexts
import cz.vymak.lampyris.data.settings.SealPrivateDocument
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.RecentSearchItem
import cz.vymak.lampyris.domain.RecentSearchRepository
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val DOCUMENT = stringPreferencesKey("recent")

private fun hasOfflineData(document: String) = AppSettings.LOCAL_SOURCE_KEY in RecentSearchCodec.decode(document)

private val Context.recentSearchDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "recent_search",
    produceMigrations = { listOf(SealPrivateDocument(DOCUMENT, isPrivate = ::hasOfflineData)) },
)

/**
 * [RecentSearchRepository] in its own preferences DataStore ("recent_search"), one JSON document
 * ([RecentSearchCodec]) keyed by the data source, encrypted while it has offline data ([PrivateTexts]). One instance per process (AppContainer).
 */
class DataStoreRecentSearchRepository(
    context: Context,
    private val settings: SettingsRepository,
) : RecentSearchRepository {

    private val document = PrivateDocument(context.applicationContext.recentSearchDataStore, DOCUMENT, isPrivate = ::hasOfflineData)

    override suspend fun items(): List<RecentSearchItem> {
        val key = sourceKey() ?: return emptyList()
        return RecentSearchCodec.decode(document.text.first())[key].orEmpty()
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
    ) = document.update { text ->
        val current = RecentSearchCodec.decode(text)
        val updated = transform(current)
        if (updated == current) null else RecentSearchCodec.encode(updated)
    }
}
