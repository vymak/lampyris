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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    /**
     * Held while the key is made, used to seal or replaced: the stores write at the same time, and two of them would each
     * make a key of their own. It is taken inside a store's edit, and nothing under it touches a store.
     */
    private val mutex = Mutex()

    /** Texts opened or sealed lately, by what is stored: the same few are read over and over, and the Keystore is slow. */
    private val opened = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>?): Boolean = size > REMEMBERED
    }

    /** Stored texts that did not open the last time: they are tried again, but nobody waits for them any more. */
    private val refused = HashSet<String>()

    fun isSealed(stored: String): Boolean = stored.startsWith(PREFIX)

    /** The text in [stored], sealed or not; null when there is none or it cannot be opened. */
    suspend fun open(stored: String?): String? {
        if (stored == null || !isSealed(stored)) return stored
        synchronized(opened) { opened[stored] }?.let { return it }
        return withContext(Dispatchers.IO) {
            decrypt(stored) ?: if (synchronized(opened) { refused.add(stored) }) {
                delay(RETRY_MILLIS)
                decrypt(stored)
            } else {
                null
            }
        }
    }

    /**
     * Like [open], for a text that will be replaced by a changed one: null only when nothing can be lost by that, because
     * there is none or its key is gone for good. Throws [IOException] while the Keystore does not work.
     */
    suspend fun openToChange(stored: String?): String? {
        if (stored == null) return null
        open(stored)?.let { return it }
        return exclusively {
            repeat(ATTEMPTS) { attempt ->
                delay(RETRY_MILLIS * (attempt + 1))
                decrypt(stored)?.let { return@exclusively it }
                // It works (maybe with a key made just now), so another try would not open this text either.
                if (encrypt(PROBE)?.let(cipher::decrypt) == PROBE) return@exclusively decrypt(stored)
            }
            if (cipher.isKeyBroken()) null else throw IOException("the Keystore does not answer")
        }
    }

    /** Throws [IOException] when the Keystore refuses: the text is then not stored, and never in plain. */
    suspend fun seal(text: String): String = exclusively {
        var sealed = encrypt(text)
        for (attempt in 1..ATTEMPTS) {
            if (sealed != null) break
            delay(RETRY_MILLIS * attempt)
            sealed = encrypt(text)
        }
        if (sealed == null && cipher.isKeyBroken()) {
            // Certain now: what this key has sealed is lost already, and a new one loses nothing more.
            cipher.deleteKey()
            sealed = encrypt(text)
        }
        (PREFIX + (sealed ?: throw IOException("the Keystore refuses to encrypt"))).also { remember(it, text) }
    }

    /** The offline data was deleted: nothing sealed is needed any more. */
    suspend fun forget() = exclusively {
        synchronized(opened) {
            opened.clear()
            refused.clear()
        }
        cipher.deleteKey()
    }

    private suspend fun <T> exclusively(block: suspend () -> T): T = mutex.withLock { withContext(Dispatchers.IO) { block() } }

    private fun encrypt(text: String): String? = runCatching { cipher.encrypt(text) }.getOrNull()

    private fun decrypt(stored: String): String? =
        cipher.decrypt(stored.removePrefix(PREFIX))?.also { remember(stored, it) }

    private fun remember(stored: String, text: String) = synchronized(opened) {
        opened[stored] = text
        refused -= stored
    }

    companion object {
        /** No JSON document and no number begins like this. */
        private const val PREFIX = "sealed:"
        private const val RETRY_MILLIS = 150L
        private const val ATTEMPTS = 3
        private const val REMEMBERED = 8
        private const val PROBE = "probe"

        /** The one of the app; its stores live outside the container because of DataStore's property delegates. */
        val shared = PrivateTexts(TokenCipher(keyAlias = "lampyris_local_texts", strictLookup = true))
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

    /**
     * Stores what [transform] makes of the present text; null from it changes nothing. Throws [IOException] when it cannot
     * be stored, also while the Keystore does not work.
     */
    suspend fun update(transform: (String?) -> String?) {
        dataStore.edit { prefs ->
            val updated = transform(texts.openToChange(prefs[key])) ?: return@edit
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
