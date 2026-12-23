package cz.vymak.lampyris.data.insights

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.data.settings.PrivateDocument
import cz.vymak.lampyris.data.settings.PrivateTexts
import cz.vymak.lampyris.data.settings.SealPrivateDocument
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val DOCUMENT = stringPreferencesKey("choices")

private fun hasOfflineData(document: String) = AppSettings.LOCAL_SOURCE_KEY in InsightChoicesCodec.decode(document)

private val Context.insightChoicesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "insight_choices",
    produceMigrations = { listOf(SealPrivateDocument(DOCUMENT, isPrivate = ::hasOfflineData)) },
)

/**
 * [InsightPreferences] in its own preferences DataStore ("insight_choices"), one JSON document ([InsightChoicesCodec])
 * keyed by the data source, encrypted while it has offline data ([PrivateTexts]). One instance per process (AppContainer).
 */
class DataStoreInsightPreferences(context: Context, settings: SettingsRepository) : InsightPreferences {

    private val document = PrivateDocument(context.applicationContext.insightChoicesDataStore, DOCUMENT, isPrivate = ::hasOfflineData)

    private val sourceKeys: Flow<String?> = settings.settings.map { it.dataSourceKey }.catch { emit(null) }.distinctUntilChanged()

    private val sources: Flow<Map<String, InsightChoices>> = document.text.map(InsightChoicesCodec::decode)

    override val choices: Flow<InsightChoices> = combine(sourceKeys, sources) { key, all -> all[key] ?: InsightChoices() }
        .distinctUntilChanged()

    override suspend fun update(transform: (InsightChoices) -> InsightChoices) {
        val key = sourceKeys.first() ?: return
        edit { all -> all + (key to transform(all[key] ?: InsightChoices())) }
    }

    override suspend fun removeSource(sourceKey: String) = edit { it - sourceKey }

    private suspend fun edit(transform: (Map<String, InsightChoices>) -> Map<String, InsightChoices>) {
        document.update { text ->
            val current = InsightChoicesCodec.decode(text)
            val updated = transform(current)
            if (updated == current) null else InsightChoicesCodec.encode(updated)
        }
    }
}
