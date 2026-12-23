package cz.vymak.lampyris.data.templates

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.data.settings.PrivateDocument
import cz.vymak.lampyris.data.settings.PrivateTexts
import cz.vymak.lampyris.data.settings.SealPrivateDocument
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.TemplateRepository
import cz.vymak.lampyris.domain.model.TransactionTemplate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val DOCUMENT = stringPreferencesKey("templates")

private fun hasOfflineData(document: String) = AppSettings.LOCAL_SOURCE_KEY in TemplateCodec.decode(document)

private val Context.templatesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "templates",
    produceMigrations = { listOf(SealPrivateDocument(DOCUMENT, isPrivate = ::hasOfflineData)) },
)

/**
 * [TemplateRepository] in its own preferences DataStore ("templates"), one JSON document ([TemplateCodec]) keyed by
 * the data source, encrypted while it has offline data ([PrivateTexts]). One instance per process (AppContainer).
 */
class DataStoreTemplateRepository(
    context: Context,
    private val settings: SettingsRepository,
) : TemplateRepository {

    private val document = PrivateDocument(context.applicationContext.templatesDataStore, DOCUMENT, isPrivate = ::hasOfflineData)

    private val sources: Flow<Map<String, List<TransactionTemplate>>> = document.text.map(TemplateCodec::decode)

    private val sourceKey: Flow<String?> = settings.settings
        .map { it.dataSourceKey }
        .catch { emit(null) }

    override val templates: Flow<List<TransactionTemplate>> =
        combine(sources, sourceKey) { sources, key -> key?.let { sources[it] }.orEmpty() }
            .distinctUntilChanged()

    override suspend fun template(id: String): TransactionTemplate? = templates.first().firstOrNull { it.id == id }

    override suspend fun add(template: TransactionTemplate): TemplateRepository.AddResult {
        val key = sourceKey.first() ?: return TemplateRepository.AddResult.NOT_CONNECTED
        var added = false
        update { sources ->
            val list = sources[key].orEmpty()
            if (list.size >= TransactionTemplate.MAX_PER_SOURCE) {
                sources
            } else {
                added = true
                sources + (key to list.filterNot { it.id == template.id } + template)
            }
        }
        return if (added) TemplateRepository.AddResult.ADDED else TemplateRepository.AddResult.FULL
    }

    override suspend fun rename(id: String, name: String) {
        val clean = name.trim().take(TransactionTemplate.MAX_NAME_LENGTH)
        if (clean.isEmpty()) return
        val key = sourceKey.first() ?: return
        update { sources ->
            val list = sources[key] ?: return@update sources
            sources + (key to list.map { if (it.id == id) it.copy(name = clean) else it })
        }
    }

    override suspend fun delete(id: String) {
        val key = sourceKey.first() ?: return
        update { sources ->
            val list = sources[key] ?: return@update sources
            sources + (key to list.filterNot { it.id == id })
        }
    }

    override suspend fun removeSource(sourceKey: String): List<String> {
        var removed = emptyList<String>()
        update { sources ->
            removed = sources[sourceKey].orEmpty().map { it.id }
            sources - sourceKey
        }
        return removed
    }

    private suspend fun update(transform: (Map<String, List<TransactionTemplate>>) -> Map<String, List<TransactionTemplate>>) {
        document.update { text ->
            val current = TemplateCodec.decode(text)
            val updated = transform(current)
            if (updated == current) null else TemplateCodec.encode(updated)
        }
    }
}
