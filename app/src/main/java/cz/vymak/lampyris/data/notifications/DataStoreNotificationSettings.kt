package cz.vymak.lampyris.data.notifications

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.LocalDate

private val Context.notificationsDataStore: DataStore<Preferences> by preferencesDataStore(name = "notifications")

/**
 * [NotificationSettingsRepository] in its own preferences DataStore ("notifications"), one JSON document
 * ([NotificationSettingsCodec]). One instance per process (AppContainer), shared by the UI and the background work.
 */
class DataStoreNotificationSettings(context: Context) : NotificationSettingsRepository {

    private val dataStore = context.applicationContext.notificationsDataStore

    override val settings: Flow<NotificationSettings> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { NotificationSettingsCodec.decode(it[DOCUMENT]) }
        .distinctUntilChanged()

    override suspend fun updatePrefs(transform: (NotificationPrefs) -> NotificationPrefs) =
        update { it.copy(prefs = transform(it.prefs)) }

    override suspend fun updateSource(
        sourceKey: String,
        transform: (SourceNotificationState) -> SourceNotificationState,
    ) = update { settings ->
        settings.copy(sources = settings.sources + (sourceKey to transform(settings.source(sourceKey))))
    }

    override suspend fun removeSource(sourceKey: String) = update { it.copy(sources = it.sources - sourceKey) }

    override suspend fun setLastEntryDate(date: LocalDate) = update { it.copy(lastEntryDate = date) }

    override suspend fun setLastReminderDate(date: LocalDate) = update { it.copy(lastReminderDate = date) }

    private suspend fun update(transform: (NotificationSettings) -> NotificationSettings) {
        dataStore.edit { prefs ->
            val current = NotificationSettingsCodec.decode(prefs[DOCUMENT])
            val updated = transform(current)
            if (updated != current) prefs[DOCUMENT] = NotificationSettingsCodec.encode(updated)
        }
    }

    private companion object {
        val DOCUMENT = stringPreferencesKey("notification_settings")
    }
}
