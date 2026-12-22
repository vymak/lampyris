package cz.vymak.lampyris.ui.local

import cz.vymak.lampyris.data.local.LocalBackup
import cz.vymak.lampyris.data.local.TestPhone
import kotlinx.coroutines.runBlocking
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
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A backup counts only when the file at the chosen place could really be restored. */
class BackupDocumentTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }

    /** A document in memory. [room]: a full storage after so many bytes. [damages]: the provider stores something else. */
    private class Document(var content: ByteArray?, val room: Int = Int.MAX_VALUE, val damages: Boolean = false) : BackupDocument {
        var opens = true
        var deletable = true

        override fun openForReading(): InputStream = (content ?: throw IOException("gone")).inputStream()

        override fun openForWriting(): OutputStream {
            if (!opens) throw IOException("read only")
            content = ByteArray(0)
            return object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (size() + len > room) throw IOException("no space left")
                    super.write(b, off, len)
                    content = toByteArray()
                }

                override fun close() {
                    if (damages) content = content!!.also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
                }
            }
        }

        override fun size(): Long? = content?.size?.toLong()

        override fun delete(): Boolean {
            if (deletable) content = null
            return deletable
        }
    }

    private suspend fun BackupDocument.save(progress: MutableList<Float> = ArrayList()): LocalBackup {
        val backup = writeBackup(
            onProgress = { progress += it },
            write = { out, onProgress -> phone.repository.exportBackup(out, TestPhone.PASSWORD, onProgress = onProgress) },
            check = { phone.repository.checkBackup(it, TestPhone.PASSWORD) },
        )
        phone.repository.markBackedUp(backup)
        return backup
    }

    private fun failure(document: Document) = assertThrows(BackupFailedException::class.java) { runBlocking { document.save() } }

    @Test
    fun `a whole backup counts`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val saved = phone.repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "10")))
        phone.attachments.upload(saved.first.journalId, phone.picked(ByteArray(300_000)), "a.pdf", null)
        val document = Document(ByteArray(0))
        val progress = ArrayList<Float>()
        assertEquals(0, document.save(progress).missingAttachments)
        assertEquals(0, phone.repository.backupStatus.value?.changes)
        assertNotNull(phone.repository.backupStatus.value?.lastBackup)
        assertEquals(progress.sorted(), progress)
        assertEquals(1f, progress.last())
        phone.repository.restore(document.content!!.inputStream(), TestPhone.PASSWORD)
        assertTrue(phone.repository.transaction(saved.id).first.hasAttachments)
    }

    @Test
    fun `a failed one leaves no file that looks like a backup and changes no status`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        phone.account("Banka")
        val before = phone.repository.backupStatus.value
        for (document in listOf(Document(ByteArray(0), room = 100), Document(ByteArray(0), damages = true))) {
            assertFalse(failure(document).fileLeft)
            assertNull(document.content, "a new document is deleted again")
        }
        val stuck = Document(ByteArray(0), room = 100).apply { deletable = false }
        assertTrue(failure(stuck).fileLeft)
        assertEquals(before, phone.repository.backupStatus.value)
        assertNull(before?.lastBackup)
        assertEquals(1, before?.changes)
    }

    @Test
    fun `somebody's file is never deleted`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val older = "starší záloha".toByteArray()
        val replaced = Document(older, room = 100)
        assertTrue(failure(replaced).fileLeft)
        assertNotNull(replaced.content)
        // One that could not even be opened for writing is as it was, nothing to warn about.
        val untouched = Document(older).apply { opens = false }
        assertFalse(failure(untouched).fileLeft)
        assertArrayEquals(older, untouched.content)
    }
}
