package cz.vymak.lampyris.data.local

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabase.CursorFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cz.vymak.lampyris.data.settings.TokenCipher
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile

/**
 * The real database and the real Android Keystore, which JVM tests do not have. No screen is opened. The database file and
 * the key are of the test only: the debug app may hold somebody's own offline data, and these tests delete theirs.
 */
@RunWith(AndroidJUnit4::class)
class SqliteLocalStoreTest {

    private val context: Context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        override fun getApplicationContext(): Context = this
        override fun getDatabasePath(name: String): File = super.getDatabasePath(PREFIX + name)
        override fun deleteDatabase(name: String): Boolean = super.deleteDatabase(PREFIX + name)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: CursorFactory?, handler: DatabaseErrorHandler?) =
            super.openOrCreateDatabase(PREFIX + name, mode, factory, handler)
    }
    private val file get() = context.getDatabasePath("local_ledger.db")

    /** Where a replacement of a damaged database is written before it takes its place. */
    private val secondFile get() = context.getDatabasePath("local_ledger.new.db")
    private lateinit var store: SqliteLocalStore

    private fun keys() = KeystoreKeyWrapper(TokenCipher("lampyris_test_local_data"))

    private fun newStore() = SqliteLocalStore(context, keys())

    private fun record(id: String, text: String) = StoredRecord("account", id, text)

    @Before
    fun setUp() {
        store = newStore()
        store.destroy()
    }

    @After
    fun tearDown() = store.destroy()

    @Test
    fun writesSurviveARestart() {
        assertFalse(store.hasData())
        store.replaceAll(listOf(record("1", "tajné"), record("2", "b")))
        store.apply(listOf(record("1", "tajné 2"), record("3", "c")), listOf(RecordKey("account", "2")))
        val again = newStore()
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
        assertEquals(listOf(record("1", "a")), newStore().load())
    }

    /** The app goes on after it, so the transaction must not stay open. */
    @Test
    fun aReplacementThatRunsOutOfMemoryLeavesEverythingAsItWas() {
        store.replaceAll(listOf(record("1", "a")))
        val tooMany = object : AbstractList<StoredRecord>() {
            override val size = 2
            override fun get(index: Int) = if (index == 0) record("1", "b") else throw OutOfMemoryError()
        }
        assertThrows(OutOfMemoryError::class.java) { store.replaceAll(tooMany) }
        store.apply(listOf(record("2", "c")), emptyList())
        assertEquals(setOf(record("1", "a"), record("2", "c")), newStore().load().toSet())
    }

    @Test
    fun aLostKeyOrADamagedFileIsReportedAndTheFileStays() {
        store.replaceAll(List(2_000) { record("$it", "text $it") })
        keys().delete()
        assertThrows(UnreadableStoreException::class.java) { newStore().load() }
        assertTrue(store.hasData())

        store.replaceAll(List(2_000) { record("$it", "text $it") })
        val size = file.length()
        damage { it.overwrite(size / 3, size / 3) }
        assertThrows(UnreadableStoreException::class.java) { newStore().load() }
        assertTrue(file.exists())
        assertEquals(size, file.length())
    }

    private fun damage(how: (RandomAccessFile) -> Unit) {
        // Closes the file before it is damaged.
        SQLiteDatabase.releaseMemory()
        RandomAccessFile(file, "rw").use(how)
    }

    private fun RandomAccessFile.overwrite(from: Long, count: Long) {
        seek(from)
        write(ByteArray(count.toInt()) { 0x5A })
    }

    private fun RandomAccessFile.overwritePage(number: (count: Long) -> Long) {
        seek(16)
        val size = readUnsignedShort().let { if (it == 1) 65_536L else it.toLong() }
        overwrite(number(length() / size) * size, size)
    }

    private fun leftovers() = checkNotNull(file.parentFile).list().orEmpty().filter { it.startsWith(secondFile.name) }

    /** The way out the app itself recommends: "You can restore a backup in Settings." */
    @Test
    fun aBackupReplacesADamagedFile() {
        val damages = mapOf<String, (RandomAccessFile) -> Unit>(
            "the header" to { it.overwrite(0, 100) },
            "the first page" to { raw -> raw.overwritePage { 0 } },
            "the second page" to { raw -> raw.overwritePage { 1 } },
            "a page in the first third" to { raw -> raw.overwritePage { it / 3 } },
            "the page in the middle" to { raw -> raw.overwritePage { it / 2 } },
            "the last page" to { raw -> raw.overwritePage { it - 1 } },
            "a third of the file" to { it.overwrite(it.length() / 3, it.length() / 3) },
            "the second half is missing" to { it.setLength(it.length() / 2) },
        )
        for ((what, how) in damages) {
            // The file went bad while the app ran, or the app has never read it.
            for (running in listOf(true, false)) {
                store.destroy()
                store.replaceAll(List(2_000) { record("$it", "text $it") })
                damage(how)
                val used = if (running) store else newStore()
                runCatching { used.load() }
                assertTrue(what, used.hasData())
                used.replaceAll(listOf(record("1", "a"), record("2", "b")))
                val restored = setOf(record("1", "a"), record("2", "b"))
                assertEquals(what, restored, used.load().toSet())
                assertEquals(what, restored, newStore().load().toSet())
                used.apply(listOf(record("3", "c")), listOf(RecordKey("account", "1")))
                assertEquals(what, setOf(record("2", "b"), record("3", "c")), newStore().load().toSet())
                assertEquals(what, emptyList<String>(), leftovers())
            }
        }
    }

    @Test
    fun aReplacementThatFailsLeavesTheDamagedFileAsItIs() {
        store.replaceAll(List(2_000) { record("$it", "text $it") })
        damage { it.overwrite(0, 100) }
        val before = file.readBytes()
        val again = newStore()
        assertThrows(IllegalArgumentException::class.java) {
            again.replaceAll(listOf(record("1", "a"), record("2", "x".repeat(2_000_000))))
        }
        assertArrayEquals(before, file.readBytes())
        assertTrue(again.hasData())
        assertEquals(emptyList<String>(), leftovers())
        again.replaceAll(listOf(record("1", "a")))
        assertEquals(listOf(record("1", "a")), newStore().load())
    }

    @Test
    fun whatAnInterruptedReplacementLeavesIsNoData() {
        fun leave() {
            checkNotNull(secondFile.parentFile).mkdirs()
            secondFile.writeText("half of it")
            File(secondFile.path + "-journal").writeText("half of it")
        }
        leave()
        assertFalse(store.hasData())
        store.replaceAll(listOf(record("1", "a")))
        assertEquals(emptyList<String>(), leftovers())
        leave()
        assertEquals(listOf(record("1", "a")), newStore().load())
        store.destroy()
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun destroyLeavesNothing() {
        store.replaceAll(listOf(record("1", "a")))
        store.destroy()
        assertFalse(file.exists())
        assertFalse(store.hasData())
        assertThrows(UnreadableStoreException::class.java) { store.load() }
    }

    private companion object {
        const val PREFIX = "test_"
    }
}
