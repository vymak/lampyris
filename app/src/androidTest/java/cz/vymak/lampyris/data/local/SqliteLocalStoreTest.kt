package cz.vymak.lampyris.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The real database and the real Android Keystore, which JVM tests do not have. No screen is opened. */
@RunWith(AndroidJUnit4::class)
class SqliteLocalStoreTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file get() = context.getDatabasePath("local_ledger.db")
    private lateinit var store: SqliteLocalStore

    private fun record(id: String, text: String) = StoredRecord("account", id, text)

    @Before
    fun setUp() {
        store = SqliteLocalStore(context)
        store.destroy()
    }

    @After
    fun tearDown() = store.destroy()

    @Test
    fun writesSurviveARestart() {
        assertFalse(store.hasData())
        store.replaceAll(listOf(record("1", "tajné"), record("2", "b")))
        store.apply(listOf(record("1", "tajné 2"), record("3", "c")), listOf(RecordKey("account", "2")))
        val again = SqliteLocalStore(context)
        assertTrue(again.hasData())
        assertEquals(setOf(record("1", "tajné 2"), record("3", "c")), again.load().toSet())
        assertFalse("tajné" in String(file.readBytes(), Charsets.UTF_8))
    }

    @Test
    fun aFailedWriteLeavesEverythingAsItWas() {
        store.replaceAll(listOf(record("1", "a")))
        assertThrows(IllegalArgumentException::class.java) {
            store.apply(listOf(record("2", "b"), record("3", "x".repeat(2_000_000))), listOf(RecordKey("account", "1")))
        }
        assertEquals(listOf(record("1", "a")), SqliteLocalStore(context).load())
    }

    @Test
    fun aLostKeyOrADamagedFileIsReportedAndTheFileStays() {
        store.replaceAll(List(2_000) { record("$it", "text $it") })
        KeystoreKeyWrapper().delete()
        assertThrows(UnreadableStoreException::class.java) { SqliteLocalStore(context).load() }
        assertTrue(store.hasData())

        store.replaceAll(List(2_000) { record("$it", "text $it") })
        // Closes the file before it is damaged.
        SQLiteDatabase.releaseMemory()
        val size = file.length()
        java.io.RandomAccessFile(file, "rw").use { raw ->
            raw.seek(size / 3)
            raw.write(ByteArray((size / 3).toInt()) { 0x5A })
        }
        assertThrows(UnreadableStoreException::class.java) { SqliteLocalStore(context).load() }
        assertTrue(file.exists())
        assertEquals(size, file.length())
    }

    @Test
    fun destroyLeavesNothing() {
        store.replaceAll(listOf(record("1", "a")))
        store.destroy()
        assertFalse(file.exists())
        assertFalse(store.hasData())
        assertThrows(UnreadableStoreException::class.java) { store.load() }
    }
}
