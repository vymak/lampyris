package cz.vymak.lampyris.data.ai

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.data.settings.TokenCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * What [GeminiAiRepository] persists. [encryptedKey] is the output of [AiKeyCipher.encrypt], never the plain key.
 */
internal data class StoredAiSettings(
    val encryptedKey: String? = null,
    val modelId: String? = null,
    val modelDisplayName: String? = null,
    val consentGiven: Boolean = false,
    val textEntryConsentGiven: Boolean = false,
    val chatConsentGiven: Boolean = false,
    val importConsentGiven: Boolean = false,
    val mailConsentGiven: Boolean = false,
    val autoExtractShared: Boolean = true,
)

/** Persistence of the AI settings (a separate preferences DataStore in the app, an in-memory fake in JVM tests). */
internal interface AiSettingsStore {
    val data: Flow<StoredAiSettings>

    /** Atomically replaces the stored settings with [transform] applied to the current ones. */
    suspend fun update(transform: (StoredAiSettings) -> StoredAiSettings)
}

/** Encryption of the API key at rest (Android Keystore in the app; the JVM has no Keystore, so tests use a fake). */
internal interface AiKeyCipher {
    fun encrypt(plain: String): String

    /** Null when the stored value cannot be decrypted (Keystore key deleted or invalidated, corrupted data). */
    fun decrypt(stored: String): String?

    fun deleteKey()
}

/** AES-256/GCM in the Android Keystore through [TokenCipher], with its own key alias (not the Firefly token's). */
internal class KeystoreAiKeyCipher(
    private val cipher: TokenCipher = TokenCipher(keyAlias = KEY_ALIAS),
) : AiKeyCipher {
    override fun encrypt(plain: String): String = cipher.encrypt(plain)
    override fun decrypt(stored: String): String? = cipher.decrypt(stored)
    override fun deleteKey() = cipher.deleteKey()

    companion object {
        const val KEY_ALIAS = "lampyris_ai_key"
    }
}

/** Separate from the app settings ("settings") so signing out of Firefly III keeps the AI setup and vice versa. */
private val Context.aiDataStore: DataStore<Preferences> by preferencesDataStore(name = "ai")

internal class DataStoreAiSettingsStore(context: Context) : AiSettingsStore {

    private val dataStore = context.applicationContext.aiDataStore

    override val data: Flow<StoredAiSettings> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it.toStored() }

    override suspend fun update(transform: (StoredAiSettings) -> StoredAiSettings) {
        dataStore.edit { prefs -> prefs.write(transform(prefs.toStored())) }
    }

    private fun Preferences.toStored() = StoredAiSettings(
        encryptedKey = this[KEY_ENCRYPTED],
        modelId = this[MODEL_ID],
        modelDisplayName = this[MODEL_NAME],
        consentGiven = this[CONSENT] ?: false,
        textEntryConsentGiven = this[TEXT_ENTRY_CONSENT] ?: false,
        chatConsentGiven = this[CHAT_CONSENT] ?: false,
        importConsentGiven = this[IMPORT_CONSENT] ?: false,
        mailConsentGiven = this[MAIL_CONSENT] ?: false,
        autoExtractShared = this[AUTO_EXTRACT_SHARED] ?: true,
    )

    private fun MutablePreferences.write(settings: StoredAiSettings) {
        setOrRemove(KEY_ENCRYPTED, settings.encryptedKey)
        setOrRemove(MODEL_ID, settings.modelId)
        setOrRemove(MODEL_NAME, settings.modelDisplayName)
        if (settings.consentGiven) this[CONSENT] = true else remove(CONSENT)
        remove(CONSENT_V1)
        if (settings.textEntryConsentGiven) this[TEXT_ENTRY_CONSENT] = true else remove(TEXT_ENTRY_CONSENT)
        if (settings.chatConsentGiven) this[CHAT_CONSENT] = true else remove(CHAT_CONSENT)
        if (settings.importConsentGiven) this[IMPORT_CONSENT] = true else remove(IMPORT_CONSENT)
        if (settings.mailConsentGiven) this[MAIL_CONSENT] = true else remove(MAIL_CONSENT)
        // On is the default, so only "off" is stored.
        if (settings.autoExtractShared) remove(AUTO_EXTRACT_SHARED) else this[AUTO_EXTRACT_SHARED] = false
    }

    private fun MutablePreferences.setOrRemove(key: Preferences.Key<String>, value: String?) {
        if (value == null) remove(key) else this[key] = value
    }

    private companion object {
        val KEY_ENCRYPTED = stringPreferencesKey("api_key_encrypted")
        val MODEL_ID = stringPreferencesKey("model_id")
        val MODEL_NAME = stringPreferencesKey("model_display_name")
        /**
         * The receipt consent, version 2: its notice names PDFs and attachments read with "Vytěžit" too. The first
         * version (photos only, [CONSENT_V1]) no longer counts, so the user is asked again; it is removed on the next
         * write.
         */
        val CONSENT = booleanPreferencesKey("receipt_consent_v2")
        val CONSENT_V1 = booleanPreferencesKey("consent_given")
        val TEXT_ENTRY_CONSENT = booleanPreferencesKey("text_entry_consent_given")
        val CHAT_CONSENT = booleanPreferencesKey("chat_consent_given")
        val IMPORT_CONSENT = booleanPreferencesKey("import_consent_given")
        val MAIL_CONSENT = booleanPreferencesKey("mail_consent_given")
        val AUTO_EXTRACT_SHARED = booleanPreferencesKey("auto_extract_shared")
    }
}
