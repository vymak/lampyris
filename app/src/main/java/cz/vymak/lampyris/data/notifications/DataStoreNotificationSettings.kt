package cz.vymak.lampyris.data.notifications

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.data.settings.PrivateDocument
import cz.vymak.lampyris.data.settings.PrivateTexts
import cz.vymak.lampyris.data.settings.SealPrivateDocument
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val DOCUMENT = stringPreferencesKey("notification_settings")

private fun hasOfflineData(document: String) = AppSettings.LOCAL_SOURCE_KEY in NotificationSettingsCodec.decode(document).sources

private val Context.notificationsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "notifications",
    produceMigrations = { listOf(SealPrivateDocument(DOCUMENT, isPrivate = ::hasOfflineData)) },
)

/**
 * [NotificationSettingsRepository] in its own preferences DataStore ("notifications"), one JSON document
 * ([NotificationSettingsCodec]), encrypted while it has offline data ([PrivateTexts]). One instance per process (AppContainer), shared by the UI and the background work.
 */
class DataStoreNotificationSettings(context: Context) : NotificationSettingsRepository {

    private val document = PrivateDocument(context.applicationContext.notificationsDataStore, DOCUMENT, isPrivate = ::hasOfflineData)

    override val settings: Flow<NotificationSettings> = document.text
        .map(NotificationSettingsCodec::decode)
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
        document.update { text ->
            val current = NotificationSettingsCodec.decode(text)
            val updated = transform(current)
            if (updated == current) null else NotificationSettingsCodec.encode(updated)
        }
    }
}
