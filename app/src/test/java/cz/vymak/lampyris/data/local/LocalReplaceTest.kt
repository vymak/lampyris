package cz.vymak.lampyris.data.local

import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountListType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.InvalidKeyException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What may go wrong around replacing or deleting the whole offline data. */
class LocalReplaceTest {

    @TempDir
    lateinit var directory: File

    private val content = ByteArray(100_000) { (it * 7).toByte() }

    // ---- Files under a running backup ----

    /** Calls [action] in the middle of a backup. */
    private suspend fun TestPhone.backupWith(action: suspend () -> Unit): ByteArray {
        val target = ByteArrayOutputStream()
        var once = true
        val out = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (once) {
                    once = false
                    runBlocking { action() }
                }
                target.write(b, off, len)
            }
        }
        repository.exportBackup(out, TestPhone.PASSWORD)
        return target.toByteArray()
    }

    @Test
    fun `an attachment that a restore brings back survives the end of a backup`() = runBlocking<Unit> {
        val phone = TestPhone(directory)
        phone.repository.create("CZK")
        val saved = phone.repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "250")))
        val attachment = phone.attachments.upload(saved.first.journalId, phone.picked(content), "uctenka.pdf", null)
        val good = phone.backup()
        phone.backupWith {
            phone.repository.deleteTransaction(saved.id) // by mistake, so the last backup is restored
            phone.repository.restore(good.inputStream(), TestPhone.PASSWORD)
        }
        val target = File(directory, "opened.pdf")
        phone.attachments.download(attachment.id, target)
        assertArrayEquals(content, target.readBytes())
    }

    /** The screens do not allow it, but a backup must never look good without its attachments. */
    @Test
    fun `a backup is whole although everything is deleted under it`() = runBlocking<Unit> {
        val phone = TestPhone(directory)
        phone.repository.create("CZK")
        val saved = phone.repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "250")))
        phone.attachments.upload(saved.first.journalId, phone.picked(content), "uctenka.pdf", null)
        val backup = phone.backupWith { phone.repository.deleteAll() }
        assertEquals(emptyList<String>(), phone.storedFiles(), "gone when the backup has ended")
        val other = TestPhone(File(directory, "other").apply { mkdirs() })
        other.repository.restore(backup.inputStream(), TestPhone.PASSWORD)
        val target = File(directory, "opened.pdf")
        other.attachments.download(other.attachments.transactionAttachments(saved.id).single().id, target)
        assertArrayEquals(content, target.readBytes())
    }

    // ---- Changes while a backup is being restored ----

    /** The backup as a file that calls [action] when it is first read. */
    private fun ByteArray.readWith(action: () -> Unit): InputStream = object : FilterInputStream(inputStream()) {
        private var once = true
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (once) {
                once = false
                action()
            }
            return super.read(b, off, len)
        }
    }

    private fun phoneIn(name: String) = TestPhone(File(directory, name).apply { mkdirs() })

    private suspend fun TestPhone.accountNames() = repository.accounts(AccountListType.ASSET).map { it.name }.toSet()

    private fun refused(change: suspend () -> Unit) {
        val failure = assertThrows(FireflyException.LocalData::class.java) { runBlocking { change() } }
        assertEquals(FireflyException.LocalData.Reason.RESTORING, failure.reason)
    }

    @Test
    fun `a change made while a backup is being restored is refused, never lost after it was reported as saved`() = runBlocking<Unit> {
        val old = phoneIn("old")
        old.repository.create("CZK")
        old.account("Stará banka")
        val backup = old.backup()
        val phone = phoneIn("new")
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val saved = phone.repository.createTransaction(phone.expense(phone.split(bank, "100")))
        var tried = false
        val file = backup.readWith {
            refused { phone.repository.createTransaction(phone.expense(phone.split(bank, "250"))) }
            refused { phone.account("Druhá banka") }
            refused { phone.attachments.upload(saved.first.journalId, phone.picked(content), "uctenka.pdf", null) }
            // The present data is as it was and can be read.
            assertEquals(setOf("Banka"), runBlocking { phone.accountNames() })
            assertEquals(emptyList<String>(), phone.storedFiles())
            tried = true
        }
        phone.repository.restore(file, TestPhone.PASSWORD)
        assertTrue(tried)
        assertEquals(setOf("Stará banka"), phone.accountNames())
        phone.account("Nová banka")
        phone.restart()
        assertEquals(setOf("Stará banka", "Nová banka"), phone.accountNames())
    }

    /** Ids start at 1 in every ledger: the draft of an editor that is still open would overwrite another transaction. */
    @Test
    fun `a screen of the replaced data does not write into the restored one`() = runBlocking<Unit> {
        val old = phoneIn("old")
        old.repository.create("CZK")
        val rent = old.repository.createTransaction(old.expense(old.split(old.account("Stará banka"), "9000", "Nájem")))
        val backup = old.backup()
        val phone = phoneIn("new")
        phone.repository.create("CZK")
        val draft = phone.expense(phone.split(phone.account("Banka"), "250", "Oběd"))
        val lunch = phone.repository.createTransaction(draft)
        assertEquals(rent.id, lunch.id)
        // The app closes the screens in here, after the data was replaced.
        phone.repository.whileRestoring {
            phone.repository.restore(backup.inputStream(), TestPhone.PASSWORD)
            refused { phone.repository.updateTransaction(lunch.id, draft) }
        }
        assertEquals("Nájem", phone.repository.transaction(rent.id).first.description)
        phone.restart()
        assertEquals("Nájem", phone.repository.transaction(rent.id).first.description)
    }

    @Test
    fun `after a restore that failed or was cancelled the present data can be changed again`() = runBlocking<Unit> {
        val phone = TestPhone(directory)
        phone.repository.create("CZK")
        val saved = phone.repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "250")))
        phone.attachments.upload(saved.first.journalId, phone.picked(content), "uctenka.pdf", null)
        val backup = phone.backup()
        assertThrows(BackupException::class.java) {
            runBlocking { phone.repository.restore(backup.readWith { refused { phone.account("Druhá") } }, "jiné heslo") }
        }
        phone.account("Druhá")
        assertThrows(IOException::class.java) {
            runBlocking { phone.repository.restore(backup.readWith { throw IOException("the cloud") }, TestPhone.PASSWORD) }
        }
        phone.account("Třetí")
        lateinit var job: Job
        job = launch(Dispatchers.IO, CoroutineStart.LAZY) {
            phone.repository.restore(backup.readWith { job.cancel() }, TestPhone.PASSWORD)
        }
        job.join()
        assertTrue(job.isCancelled)
        phone.account("Čtvrtá")
        assertEquals(setOf("Banka", "Druhá", "Třetí", "Čtvrtá"), phone.accountNames())
    }

    // ---- A restore that was given up while its file hangs ----

    /** The backup of a cloud drive that stops answering before the byte [from] until [answers]. */
    private class HangingFile(private val content: ByteArray, private val from: Int) : InputStream() {
        private val hangs = CountDownLatch(1)
        val answers = CountDownLatch(1)
        private var position = 0
        fun waitUntilItHangs() = assertTrue(hangs.await(10, TimeUnit.SECONDS))
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (position == from) {
                hangs.countDown()
                answers.await()
            }
            if (position == content.size) return -1
            val end = if (position < from) from else content.size
            val count = minOf(len, end - position)
            content.copyInto(b, off, position, position + count)
            position += count
            return count
        }
    }

    /** The test does not wait for what runs in here. */
    private val alone = CoroutineScope(Dispatchers.IO)

    /** A phone with data, and a backup of another one with two attachments. */
    private suspend fun phoneAndBackup(): Pair<TestPhone, ByteArray> {
        val old = phoneIn("old")
        old.repository.create("CZK")
        val saved = old.repository.createTransaction(old.expense(old.split(old.account("Stará banka"), "9000")))
        repeat(2) { old.attachments.upload(saved.first.journalId, old.picked(ByteArray(300_000) { i -> (i * 13).toByte() }), "uctenka$it.pdf", null) }
        val phone = phoneIn("new")
        phone.repository.create("CZK")
        phone.account("Banka")
        return phone to old.backup()
    }

    /** Eventually: the thread that was left alone ends when it can. */
    private fun waitUntil(condition: () -> Boolean) {
        repeat(500) { if (condition()) return else Thread.sleep(10) }
        assertTrue(condition())
    }

    @Test
    fun `a cancelled restore does not wait for its file and never replaces anything`() = runBlocking<Unit> {
        val (phone, backup) = phoneAndBackup()
        // Hangs in the second attachment, so the first one is already written.
        val file = HangingFile(backup, from = backup.size - 100_000)
        var replacing = false
        val job = alone.launch { phone.repository.restore(file, TestPhone.PASSWORD, onReplacing = { replacing = true }) }
        file.waitUntilItHangs()
        assertEquals(1, phone.storedFiles().count { LocalFiles.isName(it) })
        refused { phone.account("Druhá") }
        withTimeout(10_000) { job.cancelAndJoin() }
        // It still hangs, but the data can be changed and nothing of the backup is left.
        phone.account("Třetí")
        assertEquals(0, phone.storedFiles().count { LocalFiles.isName(it) })
        file.answers.countDown()
        waitUntil { phone.storedFiles().isEmpty() }
        assertFalse(replacing)
        assertNull(phone.repository.restoredAppData.value)
        phone.restart()
        assertEquals(setOf("Banka", "Třetí"), phone.accountNames())
    }

    /** Both write files of the same names. */
    @Test
    fun `the end of a cancelled restore takes nothing from the next one`() = runBlocking<Unit> {
        val (phone, backup) = phoneAndBackup()
        val abandoned = HangingFile(backup, from = backup.size - 100_000)
        val first = alone.launch { phone.repository.restore(abandoned, TestPhone.PASSWORD) }
        abandoned.waitUntilItHangs()
        withTimeout(10_000) { first.cancelAndJoin() }
        val next = HangingFile(backup, from = backup.size - 100_000)
        val second = alone.launch { phone.repository.restore(next, TestPhone.PASSWORD) }
        next.waitUntilItHangs()
        assertEquals(2, phone.storedFiles().count { !LocalFiles.isName(it) }, "each has a part of its own")
        abandoned.answers.countDown()
        waitUntil { phone.storedFiles().count { !LocalFiles.isName(it) } == 1 }
        Thread.sleep(200) // and its clean-up
        next.answers.countDown()
        second.join()
        assertFalse(second.isCancelled)
        assertEquals(setOf("Stará banka"), phone.accountNames())
        val group = phone.repository.transactions(1).items.single { it.first.hasAttachments }
        val target = File(directory, "opened.pdf")
        for (attachment in phone.attachments.transactionAttachments(group.id)) phone.attachments.download(attachment.id, target)
        assertEquals(300_000, target.length())
    }

    /** The user was faster than the last moment. */
    @Test
    fun `a restore that may not begin to replace changes nothing`() = runBlocking<Unit> {
        val (phone, backup) = phoneAndBackup()
        assertThrows(CancellationException::class.java) {
            runBlocking {
                phone.repository.restore(backup.inputStream(), TestPhone.PASSWORD, onReplacing = { throw CancellationException("cancelled") })
            }
        }
        assertEquals(emptyList<String>(), phone.storedFiles())
        phone.account("Druhá")
        assertEquals(setOf("Banka", "Druhá"), phone.accountNames())
    }

    // ---- A damaged database file (the database itself: SqliteLocalStoreTest on a device) ----

    private fun database(name: String, content: String, vararg besides: Pair<String, String>): File {
        for ((suffix, text) in besides) File(directory, name + suffix).writeText(text)
        return File(directory, name).apply { writeText(content) }
    }

    private fun filesHere(): Map<String, String> = directory.listFiles().orEmpty().filter { it.isFile }.associate { it.name to it.readText() }

    /** A journal of the damaged database would be rolled into the new one. */
    @Test
    fun `a new database takes the place of a damaged one and of all its files`() {
        val damaged = database("a.db", "damaged", "-journal" to "old changes", "-wal" to "old log", "-shm" to "old index")
        val fresh = database("a.new.db", "new", "-journal" to "", "-wal" to "")
        replaceDatabaseFile(damaged, fresh)
        assertEquals(mapOf("a.db" to "new"), filesHere())
    }

    @Test
    fun `a damaged database stays when the new one cannot take its place`() {
        // A part of the new content is only in its log.
        val damaged = database("a.db", "damaged", "-journal" to "old changes")
        val fresh = database("a.new.db", "new", "-wal" to "the rest")
        val before = filesHere()
        assertThrows(IOException::class.java) { replaceDatabaseFile(damaged, fresh) }
        assertEquals(before, filesHere())
        // The journal does not go away.
        File(directory, "a.new.db-wal").delete()
        File(directory, "a.db-journal").delete()
        File(directory, "a.db-journal/stays").mkdirs()
        assertThrows(IOException::class.java) { replaceDatabaseFile(damaged, fresh) }
        assertEquals(mapOf("a.db" to "damaged", "a.new.db" to "new"), filesHere())
    }

    @Test
    fun `only a damaged file is given up, not one on a full storage`() {
        assertTrue(SQLiteDatabaseCorruptException().saysDamagedFile())
        assertTrue(SQLiteException("table vault already exists").saysDamagedFile())
        assertFalse(SQLiteFullException().saysDamagedFile())
        assertFalse(SQLiteDatabaseLockedException().saysDamagedFile())
        assertFalse(SQLiteDiskIOException().saysDamagedFile())
    }

    // ---- The app part of a restored backup ----

    /** Templates and limits were replaced, only the last step failed: nothing the user sets from then on is replaced. */
    @Test
    fun `an app part that was taken over is not offered again`() = runBlocking<Unit> {
        val phone = TestPhone(directory)
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val backup = phone.backup(app = mapOf("default_account" to bank.id))
        phone.repository.restore(backup.inputStream(), TestPhone.PASSWORD)
        assertNotNull(phone.repository.restoredAppData.value)
        phone.store.failWrites = true
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { phone.repository.restoredAppDataTaken() } }
        assertNull(phone.repository.restoredAppData.value)
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { phone.account("Druhý") } }
        phone.store.failWrites = false
        phone.repository.catchUp()
        assertNull(phone.repository.restoredAppData.value, "nor when the data was read again")
        phone.account("Třetí") // any write finishes it
        phone.restart()
        phone.repository.catchUp()
        assertNull(phone.repository.restoredAppData.value)
        // The next restore is a new one.
        phone.repository.restore(backup.inputStream(), TestPhone.PASSWORD)
        assertNotNull(phone.repository.restoredAppData.value)
        phone.restart()
        phone.repository.catchUp()
        assertNotNull(phone.repository.restoredAppData.value)
    }

    // ---- A Keystore key the system has broken ----

    private class Keystore(var broken: Boolean) : KeyWrapper {
        var deleted = 0
        override fun wrap(key: ByteArray): String = if (broken) throw InvalidKeyException("blob") else "wrapped"
        override fun unwrap(wrapped: String): ByteArray? = if (broken || wrapped != "wrapped") null else ByteArray(32)
        override fun delete() {
            deleted++
            broken = false
        }
    }

    @Test
    fun `a broken key does not stand in the way of a restore, but nothing readable is given up`() {
        fun wrap(keys: KeyWrapper, readable: Boolean = false, stored: String? = "wrapped") =
            keys.wrapForReplacement(ByteArray(32), readable) { stored }
        val broken = Keystore(broken = true)
        assertEquals("wrapped", wrap(broken))
        assertEquals(1, broken.deleted)
        assertEquals("wrapped", wrap(Keystore(broken = true), stored = null))
        // The data was read a moment ago: the trouble may pass, and the key with it would not.
        val busy = Keystore(broken = true)
        assertThrows(InvalidKeyException::class.java) { wrap(busy, readable = true) }
        assertEquals(0, busy.deleted)
        val refusing = object : KeyWrapper by Keystore(broken = false) {
            override fun wrap(key: ByteArray): String = throw InvalidKeyException("busy")
            override fun delete() = throw AssertionError("the present data can still be read")
        }
        assertThrows(InvalidKeyException::class.java) { wrap(refusing) }
        val good = Keystore(broken = false)
        wrap(good)
        assertEquals(0, good.deleted)
    }

    @Test
    fun `a failure of the key does not speak of free space`() = runBlocking<Unit> {
        val phone = TestPhone(directory)
        val store = object : LocalStore by phone.store {
            override fun replaceAll(records: List<StoredRecord>) = throw InvalidKeyException("blob")
        }
        val repository = LocalFireflyRepository(store, phone.files, phone.clock)
        val failure = assertThrows(FireflyException.LocalData::class.java) { runBlocking { repository.create("CZK") } }
        assertEquals(FireflyException.LocalData.Reason.KEY_FAILED, failure.reason)
    }
}
