package cz.vymak.lampyris.data.settings

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * What the app keeps about the offline data beside its encrypted database (templates, limits, recent searches, figures of
 * the widget) says as much about the user as the data does, so it is encrypted too, with a Keystore key of its own. Texts
 * without offline data stay plain, as they are with a server: everything in the app's private storage was always so.
 *
 * When the key is lost, such a text reads as if there were none. That cannot be helped and is not the worst of it: the key
 * of the offline data lies in the same Keystore, the app says that the data cannot be read, and the backup has both.
 */
class PrivateTexts(private val cipher: TextCipher) {

    /** The last text opened; the same few are read over and over, and the Keystore is slow. */
    @Volatile
    private var lastOpened: Pair<String, String>? = null

    fun isSealed(stored: String): Boolean = stored.startsWith(PREFIX)

    /** The text in [stored], sealed or not; null when there is none or it cannot be opened. */
    suspend fun open(stored: String?): String? {
        if (stored == null || !isSealed(stored)) return stored
        lastOpened?.let { (sealed, text) -> if (sealed == stored) return text }
        return withContext(Dispatchers.IO) { cipher.decrypt(stored.removePrefix(PREFIX)) }?.also { lastOpened = stored to it }
    }

    /** Throws [IOException] when the Keystore refuses: the text is then not stored, and never in plain. */
    suspend fun seal(text: String): String = withContext(Dispatchers.IO) {
        val sealed = tryToEncrypt(text) ?: run {
            delay(RETRY_MILLIS) // the Keystore may only be busy
            tryToEncrypt(text)
        } ?: run {
            // A key the Keystore can no longer use opens nothing either, so a new one loses nothing more.
            cipher.deleteKey()
            tryToEncrypt(text)
        } ?: throw IOException("the Keystore refuses to encrypt")
        PREFIX + sealed
    }.also { lastOpened = it to text }

    private fun tryToEncrypt(text: String): String? = runCatching { cipher.encrypt(text) }.getOrNull()

    /** The offline data was deleted: nothing sealed is needed any more. */
    suspend fun forget() {
        lastOpened = null
        withContext(Dispatchers.IO) { cipher.deleteKey() }
    }

    companion object {
        /** No JSON document and no number begins like this. */
        private const val PREFIX = "sealed:"
        private const val RETRY_MILLIS = 200L

        /** The one of the app; its stores live outside the container because of DataStore's property delegates. */
        val shared = PrivateTexts(TokenCipher(keyAlias = "lampyris_local_texts"))
    }
}

/**
 * One text [key] in [dataStore], a document of one of the app's small stores. It is sealed by [texts] whenever it
 * [isPrivate], i.e. holds something about the offline data.
 */
internal class PrivateDocument(
    private val dataStore: DataStore<Preferences>,
    private val key: Preferences.Key<String>,
    private val texts: PrivateTexts = PrivateTexts.shared,
    private val isPrivate: (String) -> Boolean,
) {
    val text: Flow<String?> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { texts.open(it[key]) }

    /** Stores what [transform] makes of the present text; null from it changes nothing. */
    suspend fun update(transform: (String?) -> String?) {
        dataStore.edit { prefs ->
            val updated = transform(texts.open(prefs[key])) ?: return@edit
            prefs[key] = if (isPrivate(updated)) texts.seal(updated) else updated
        }
    }

    suspend fun clear() {
        dataStore.edit { it.remove(key) }
    }
}

/**
 * Seals a document an older version has stored in plain, when its store is first read. A failure leaves it for the next
 * start. [inStore] looks at the rest of the store when the document alone does not say whose it is.
 */
internal class SealPrivateDocument(
    private val key: Preferences.Key<String>,
    private val texts: PrivateTexts = PrivateTexts.shared,
    private val inStore: (Preferences) -> Boolean = { true },
    private val isPrivate: (String) -> Boolean,
) : DataMigration<Preferences> {

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[key]?.let { !texts.isSealed(it) && isPrivate(it) } == true && inStore(currentData)

    override suspend fun migrate(currentData: Preferences): Preferences {
        val plain = currentData[key] ?: return currentData
        val sealed = try {
            texts.seal(plain)
        } catch (_: IOException) {
            return currentData
        }
        return currentData.toMutablePreferences().apply { this[key] = sealed }
    }

    override suspend fun cleanUp() = Unit
}
