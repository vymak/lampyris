package cz.vymak.lampyris.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

/** What the app keeps about the offline data outside its database is encrypted; what it keeps about a server is as before. */
class PrivateTextsTest {

    @TempDir
    lateinit var directory: File

    /** A Keystore: a deleted key opens nothing any more, a broken one also encrypts nothing. */
    private class Keystore : TextCipher {
        var key = 1
        /** The key does not work, any other would; with [outage] nothing does. */
        var broken = false
        var outage = false
        var failures = 0
        var opened = 0
        override fun encrypt(plain: String): String {
            if (broken || outage || failures-- > 0) throw IllegalStateException("Keystore")
            return "$key:" + plain.reversed()
        }
        override fun decrypt(stored: String): String? {
            opened++
            return if (!broken && !outage && stored.startsWith("$key:")) stored.substringAfter(':').reversed() else null
        }
        override fun isKeyBroken() = broken && !outage
        override fun deleteKey() {
            key++
            broken = false // a new key works
        }
    }

    private val key = stringPreferencesKey("document")
    private val keystore = Keystore()

    /** The app is started: [block] uses the store of the same file. */
    private suspend fun <T> app(block: suspend (PrivateDocument, DataStore<Preferences>) -> T): T {
        val scope = CoroutineScope(Dispatchers.IO + Job())
        val texts = PrivateTexts(keystore)
        val offline = { text: String -> "offline" in text }
        try {
            val store = PreferenceDataStoreFactory.create(
                migrations = listOf(SealPrivateDocument(key, texts, isPrivate = offline)),
                scope = scope,
            ) { File(directory, "store.preferences_pb") }
            return block(PrivateDocument(store, key, texts, offline), store)
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    private fun onDisk() = File(directory, "store.preferences_pb").readText(Charsets.ISO_8859_1)

    @Test
    fun `only a document with offline data is sealed`() = runBlocking<Unit> {
        app { document, _ ->
            document.update { "server: obed" }
            assertTrue("server: obed" in onDisk())
            document.update { "$it, offline: vyplata" }
            assertFalse("obed" in onDisk() || "vyplata" in onDisk())
        }
        app { document, _ ->
            assertEquals("server: obed, offline: vyplata", document.text.first())
            document.update { null }
            assertFalse("obed" in onDisk())
            document.update { "server: obed" } // the offline data was deleted
            assertTrue("server: obed" in onDisk())
            document.clear()
            assertNull(document.text.first())
        }
    }

    @Test
    fun `what an older version left in plain is sealed at the next start`() = runBlocking<Unit> {
        val plain = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO)) { File(directory, "old.preferences_pb") }
        plain.edit { it[key] = "offline: vyplata" }
        File(directory, "old.preferences_pb").copyTo(File(directory, "store.preferences_pb"))
        keystore.outage = true
        app { document, _ -> assertEquals("offline: vyplata", document.text.first()) } // nothing is lost, only later
        assertTrue("vyplata" in onDisk())
        keystore.outage = false
        app { document, _ -> assertEquals("offline: vyplata", document.text.first()) }
        assertFalse("vyplata" in onDisk())
        app { document, _ -> assertEquals("offline: vyplata", document.text.first()) }
    }

    @Test
    fun `nothing is stored in plain when the Keystore refuses`() = runBlocking<Unit> {
        app { document, _ ->
            document.update { "offline: prvni" }
            keystore.outage = true
            assertThrows(IOException::class.java) { runBlocking { document.update { "offline: druhy" } } }
            assertFalse("druhy" in onDisk())
            assertEquals(1, keystore.key)
        }
    }

    @Test
    fun `a Keystore that is only busy keeps its key`() = runBlocking<Unit> {
        app { document, _ ->
            keystore.failures = 1
            document.update { "offline: prvni" }
            assertEquals(1, keystore.key)
            keystore.failures = 3
            document.update { "offline: druhy" }
            assertEquals(1, keystore.key)
            keystore.broken = true
            document.update { "offline: treti" }
            assertEquals(2, keystore.key, "a key that is surely broken is replaced")
        }
        app { document, _ -> assertEquals("offline: treti", document.text.first()) }
    }

    @Test
    fun `a lost key reads as no document, and reading asks the Keystore once`() = runBlocking<Unit> {
        app { document, _ -> document.update { "offline: vyplata" } }
        app { document, _ ->
            keystore.opened = 0
            repeat(5) { assertEquals("offline: vyplata", document.text.first()) }
            assertEquals(1, keystore.opened)
        }
        keystore.deleteKey()
        app { document, _ ->
            assertNull(document.text.first())
            document.update { "offline: nova" }
            assertEquals("offline: nova", document.text.first())
        }
    }
}
