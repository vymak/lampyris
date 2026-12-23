package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.security.InvalidKeyException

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
