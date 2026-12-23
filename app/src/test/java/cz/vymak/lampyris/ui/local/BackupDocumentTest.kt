package cz.vymak.lampyris.ui.local

import cz.vymak.lampyris.data.local.LocalBackup
import cz.vymak.lampyris.data.local.TestPhone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A backup counts only when the file at the chosen place could really be restored. */
class BackupDocumentTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }

    /** A document in memory. [room]: a full storage after so many bytes. [damages]: the provider stores something else. */
    private class Document(var content: ByteArray?, val room: Int = Int.MAX_VALUE, val damages: Boolean = false) : BackupDocument {
        var opens = true
        var deletable = true

        /** Its app does not answer until then. */
        var answers: CountDownLatch? = null
        val closed = CountDownLatch(1)
        var givenUp = false

        override fun openForReading(): InputStream {
            answers?.await()
            return object : FilterInputStream((content ?: throw IOException("gone")).inputStream()) {
                override fun close() = closed.countDown()
            }
        }

        override fun giveUp() {
            givenUp = true
        }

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

    /** Too many records for the memory: a message, not a crash. */
    @Test
    fun `a backup that does not fit into the memory fails like any other`() = runBlocking<Unit> {
        fun save(document: Document) = assertThrows(BackupFailedException::class.java) {
            runBlocking {
                document.writeBackup(
                    onProgress = {},
                    write = { out, _ ->
                        out.write(1)
                        throw OutOfMemoryError()
                    },
                    check = {},
                )
            }
        }
        val new = Document(ByteArray(0))
        assertFalse(save(new).fileLeft)
        assertNull(new.content)
        assertTrue(save(Document(ByteArray(10))).fileLeft)
    }

    @Test
    fun `a document is given with its size and closed`() = runBlocking<Unit> {
        val document = Document(ByteArray(100) { it.toByte() })
        val progress = ArrayList<Float>()
        document.reading({ progress += it }) { input, size ->
            assertEquals(100L, size)
            assertArrayEquals(document.content, input.readBytes())
        }
        assertEquals(1f, progress.last())
        assertTrue(document.closed.await(10, TimeUnit.SECONDS))
        assertFalse(document.givenUp)
        assertThrows(IOException::class.java) { runBlocking { Document(null).reading { _, _ -> } } }
    }

    @Test
    fun `nobody waits for a document whose app does not answer, and it is closed when it does`() = runBlocking<Unit> {
        val answers = CountDownLatch(1)
        val document = Document(ByteArray(100)).apply { this.answers = answers }
        val job = CoroutineScope(Dispatchers.IO).launch { document.reading { _, _ -> throw AssertionError("cancelled") } }
        delay(50)
        withTimeout(10_000) { job.cancelAndJoin() }
        assertTrue(document.givenUp)
        assertEquals(1, document.closed.count)
        answers.countDown()
        assertTrue(document.closed.await(10, TimeUnit.SECONDS))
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
