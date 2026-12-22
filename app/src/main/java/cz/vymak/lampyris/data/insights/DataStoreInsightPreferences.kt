package cz.vymak.lampyris.data.insights

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.insightChoicesDataStore: DataStore<Preferences> by preferencesDataStore(name = "insight_choices")

/**
 * [InsightPreferences] in its own preferences DataStore ("insight_choices"), one JSON document ([InsightChoicesCodec])
 * keyed by the data source. One instance per process (AppContainer).
 */
class DataStoreInsightPreferences(context: Context, settings: SettingsRepository) : InsightPreferences {

    private val dataStore = context.applicationContext.insightChoicesDataStore

    private val sourceKeys: Flow<String?> = settings.settings.map { it.dataSourceKey }.catch { emit(null) }.distinctUntilChanged()

    private val sources: Flow<Map<String, InsightChoices>> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { InsightChoicesCodec.decode(it[DOCUMENT]) }

    override val choices: Flow<InsightChoices> = combine(sourceKeys, sources) { key, all -> all[key] ?: InsightChoices() }
        .distinctUntilChanged()

    override suspend fun update(transform: (InsightChoices) -> InsightChoices) {
        val key = sourceKeys.first() ?: return
        edit { all -> all + (key to transform(all[key] ?: InsightChoices())) }
    }

    override suspend fun removeSource(sourceKey: String) = edit { it - sourceKey }

    private suspend fun edit(transform: (Map<String, InsightChoices>) -> Map<String, InsightChoices>) {
        dataStore.edit { prefs ->
            val current = InsightChoicesCodec.decode(prefs[DOCUMENT])
            val updated = transform(current)
            if (updated != current) prefs[DOCUMENT] = InsightChoicesCodec.encode(updated)
        }
    }

    private companion object {
        val DOCUMENT = stringPreferencesKey("choices")
    }
}
