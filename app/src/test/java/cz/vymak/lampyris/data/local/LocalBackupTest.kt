package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.TransactionGroup
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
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
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.math.BigDecimal
import java.util.UUID

/** The backup is the only copy outside the phone: it holds everything, and nothing but a whole one is taken in. */
class LocalBackupTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(File(directory, "phone").apply { mkdirs() }) }
    private val other by lazy { TestPhone(File(directory, "other").apply { mkdirs() }) }

    private suspend fun TestPhone.saved(amount: String = "250"): TransactionGroup {
        val bank = repository.accounts(AccountListType.ASSET).firstOrNull() ?: account("Banka")
        return repository.createTransaction(expense(split(bank, amount)))
    }

    private suspend fun TestPhone.attach(group: TransactionGroup, content: ByteArray) =
        attachments.upload(group.first.journalId, picked(content), "uctenka.pdf", null)

    private suspend fun TestPhone.contentOf(attachmentId: String): ByteArray {
        val target = File(directory, "opened-${UUID.randomUUID()}.pdf")
        attachments.download(attachmentId, target)
        return target.readBytes().also { target.delete() }
    }

    private fun TestPhone.reasonOf(backup: ByteArray, password: String = TestPhone.PASSWORD): BackupException.Reason =
        assertThrows(BackupException::class.java) { runBlocking { repository.restore(backup.inputStream(), password) } }.reason

    @Test
    fun `a file made by the first version of the app is restored`() = runBlocking<Unit> {
        // Written by BackupFile of the commit that introduced version 1.
        val file = checkNotNull(javaClass.getResourceAsStream("/fixtures/backup/version1.lampyris")).use { it.readBytes() }
        phone.repository.restore(file.inputStream(), TestPhone.PASSWORD)
        phone.restart()

        val bank = phone.repository.accounts(AccountListType.ASSET).single()
        assertEquals("Banka", bank.name)
        assertEquals("Domácnost", bank.groupTitle)
        assertEquals(0, BigDecimal("30700").compareTo(bank.balance), "was ${bank.balance}")
        val shopping = phone.repository.transaction("2")
        assertEquals("Velký nákup", shopping.title)
        assertEquals(listOf("250.50", "49.50"), shopping.splits.map { it.amount.toPlainString() })
        assertEquals(listOf("Jídlo", null), shopping.splits.map { it.categoryName })
        assertEquals("banka-1", shopping.first.externalId)
        assertEquals("EUR", shopping.splits[1].foreignCurrency?.code)
        // It had no app part: whatever the app kept about replaced data has to go.
        assertEquals(emptyMap<String, String>(), phone.repository.restoredAppData.value)
        assertEquals(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, phone.reasonOf(file, "jiné heslo"))
        assertEquals(BackupException.Reason.DAMAGED, phone.reasonOf(file.copyOf(40)))
    }

    @Test
    fun `links and every attachment come back on an empty phone`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val first = phone.saved("10")
        val second = phone.saved("20")
        val link = phone.extras.createLink("2", first.first.journalId, second.first.journalId, "vráceno")
        val contents = listOf(ByteArray(1) { 7 }, ByteArray(64 * 1024) { it.toByte() }, ByteArray(300_000) { (it * 13).toByte() })
        val files = contents.map { phone.attach(first, it) to it } + (phone.attach(second, contents[2]) to contents[2])
        val progress = ArrayList<Float>()
        val out = ByteArrayOutputStream()
        val backup = phone.repository.exportBackup(out, TestPhone.PASSWORD) { progress += it }
        assertEquals(0, backup.missingAttachments)
        assertEquals(1f, progress.last())
        assertEquals(progress.sorted(), progress)

        other.repository.restore(out.toByteArray().inputStream(), TestPhone.PASSWORD, size = out.size().toLong())
        other.restart()
        for ((attachment, content) in files) assertArrayEquals(content, other.contentOf(attachment.id))
        assertEquals(3, other.attachments.transactionAttachments(first.id).size)
        assertTrue(other.repository.transaction(second.id).first.hasAttachments)
        assertEquals(listOf(link), other.extras.linksOfJournal(second.first.journalId))
        assertEquals(phone.storedFiles(), other.storedFiles())
    }

    /** More than the whole memory of the test, so it can only pass as a stream. */
    @Test
    fun `a backup larger than the memory is written and read`() = runBlocking<Unit> {
        val size = Runtime.getRuntime().maxMemory() + 64L * 1024 * 1024
        val name = UUID.randomUUID().toString()
        val pipe = PipedInputStream(1024 * 1024)
        val out = PipedOutputStream(pipe)
        val writing = async(Dispatchers.IO) {
            out.use { BackupFile.write(it, TestPhone.PASSWORD, emptyList(), listOf(name), { GeneratedStream(size) }, iterations = 10) }
        }
        var read = 0L
        BackupFile.read(pipe, TestPhone.PASSWORD, object : BackupFile.Reader {
            override suspend fun records(records: List<StoredRecord>) = Unit
            override suspend fun file(name: String, content: InputStream) {
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val count = content.read(buffer)
                    if (count < 0) break
                    read += count
                }
            }
        })
        assertEquals(0, writing.await())
        assertEquals(size, read)
    }

    private class GeneratedStream(private var left: Long) : InputStream() {
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left == 0L) return -1
            val count = minOf(left, len.toLong()).toInt()
            left -= count
            return count
        }
    }

    @Test
    fun `anything but the whole file is refused and the present data stays with its files`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val attached = phone.saved()
        phone.attach(attached, ByteArray(200_000) { (it * 31).toByte() })
        val backup = phone.backup()

        other.repository.create("EUR")
        val present = other.saved("7")
        val content = ByteArray(100_000) { it.toByte() }
        val attachment = other.attach(present, content)
        val filesBefore = other.storedFiles()
        val header = 16 + 1 + 4 + 16
        val chunk = 64 * 1024 + 16
        val border = header + 7 + chunk
        assertTrue(backup.size > border + 2 * chunk)
        val damaged = listOf(
            backup.copyOf(20), // nothing but the header: no password can help
            backup.copyOf(border + 100),
            backup.copyOf(border + chunk),
            backup.copyOf(backup.size - 1),
            backup + 0,
            backup.copyOf().also { it[border + chunk + 500] = (it[border + chunk + 500] + 1).toByte() },
            backup.copyOf().also { it[backup.size - 1] = (it[backup.size - 1] + 1).toByte() },
        )
        damaged.forEachIndexed { index, file -> assertEquals(BackupException.Reason.DAMAGED, other.reasonOf(file), "file $index") }
        // Wrong password or a damaged start: nobody can tell, so asking again is right.
        val unclear = listOf(backup to "jiné heslo", backup.copyOf(border - 10) to TestPhone.PASSWORD, backup.copyOf(border) to TestPhone.PASSWORD)
        for ((file, password) in unclear) {
            assertEquals(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, other.reasonOf(file, password))
        }

        assertEquals(filesBefore, other.storedFiles())
        assertNull(other.repository.restoredAppData.value)
        other.restart()
        assertEquals("EUR", other.repository.primaryCurrency().code)
        assertArrayEquals(content, other.contentOf(attachment.id))
    }

    @Test
    fun `a failed restore on a phone without data leaves nothing behind`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        phone.attach(phone.saved(), ByteArray(200_000))
        val backup = phone.backup()
        other.reasonOf(backup.copyOf(backup.size - 1))
        assertFalse(other.repository.hasData())
        assertTrue(other.storedFiles().isEmpty())
        // The phone is full: found out before anything is written, and while writing.
        fun notSaved(size: Long?) = assertThrows(FireflyException.LocalData::class.java) {
            runBlocking { other.repository.restore(backup.inputStream(), TestPhone.PASSWORD, size) }
        }.reason
        assertEquals(FireflyException.LocalData.Reason.NOT_SAVED, notSaved(Long.MAX_VALUE / 2))
        other.store.failWrites = true
        assertEquals(FireflyException.LocalData.Reason.NOT_SAVED, notSaved(null))
        assertTrue(other.storedFiles().isEmpty())
    }

    @Test
    fun `data of a newer version is told from a malformed record`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val records = LedgerRecords.all(phone.repository.readLedger { this })
        suspend fun file(change: (StoredRecord) -> StoredRecord) =
            ByteArrayOutputStream().also { BackupFile.write(it, TestPhone.PASSWORD, records.map(change), iterations = 10) }.toByteArray()
        val newer = file { if (LedgerRecords.isVersion(it)) it.copy(json = """{"schema":99,"primaryCurrency":"CZK"}""") else it }
        val malformed = file { if (LedgerRecords.isVersion(it)) it.copy(json = """{"schema":""") else it }
        assertEquals(BackupException.Reason.TOO_NEW, phone.reasonOf(newer))
        assertEquals(BackupException.Reason.DAMAGED, phone.reasonOf(malformed))
    }

    @Test
    fun `an attachment deleted while the backup runs is still in it`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val saved = phone.saved()
        val content = ByteArray(100_000) { (it * 7).toByte() }
        val attachment = phone.attach(saved, content)
        val file = ByteArrayOutputStream()
        var deleted = false
        val target = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (!deleted) {
                    deleted = true
                    runBlocking { phone.attachments.delete(attachment.id) }
                    assertEquals(1, phone.storedFiles().size)
                }
                file.write(b, off, len)
            }
        }
        phone.repository.exportBackup(target, TestPhone.PASSWORD)
        assertTrue(phone.storedFiles().isEmpty())
        assertTrue(phone.attachments.transactionAttachments(saved.id).isEmpty())
        other.repository.restore(file.toByteArray().inputStream(), TestPhone.PASSWORD)
        assertArrayEquals(content, other.contentOf(attachment.id))
    }

    @Test
    fun `a missing file does not stop the backup and is counted`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val saved = phone.saved()
        val lost = phone.attach(saved, ByteArray(10))
        File(phone.filesDirectory, phone.storedFiles().single()).delete()
        val kept = phone.attach(saved, ByteArray(20))
        val out = ByteArrayOutputStream()
        assertEquals(1, phone.repository.exportBackup(out, TestPhone.PASSWORD).missingAttachments)
        phone.repository.checkBackup(out.toByteArray().inputStream(), TestPhone.PASSWORD)
        other.repository.restore(out.toByteArray().inputStream(), TestPhone.PASSWORD)
        assertEquals(20, other.contentOf(kept.id).size)
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { other.contentOf(lost.id) } }
    }

    @Test
    fun `a file that cannot be read to its end does not prevent the backup`() = runBlocking<Unit> {
        val (broken, gone, whole) = List(3) { UUID.randomUUID().toString() }
        val out = ByteArrayOutputStream()
        val notWhole = BackupFile.write(out, TestPhone.PASSWORD, emptyList(), listOf(broken, gone, whole), iterations = 10, open = { name ->
            when (name) {
                broken -> object : InputStream() {
                    private var calls = 0
                    override fun read(): Int = throw UnsupportedOperationException()
                    override fun read(b: ByteArray, off: Int, len: Int): Int = if (calls++ == 0) 100 else throw IOException("bad sector")
                }
                gone -> throw IOException("no access")
                else -> ByteArray(500).inputStream()
            }
        })
        assertEquals(2, notWhole)
        val sizes = HashMap<String, Int>()
        val summary = BackupFile.read(out.toByteArray().inputStream(), TestPhone.PASSWORD, object : BackupFile.Reader {
            override suspend fun records(records: List<StoredRecord>) = Unit
            override suspend fun file(name: String, content: InputStream) {
                sizes[name] = content.readBytes().size
            }
        })
        assertEquals(mapOf(broken to 100, whole to 500), sizes)
        assertEquals(setOf(gone), summary.missing)
    }

    @Test
    fun `checking a backup finds what a restore would refuse and changes nothing`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        phone.attach(phone.saved(), ByteArray(100_000))
        val backup = phone.backup()
        val rows = phone.store.rows.toMap()
        val files = phone.storedFiles()
        phone.repository.checkBackup(backup.inputStream(), TestPhone.PASSWORD)
        assertThrows(BackupException::class.java) {
            runBlocking { phone.repository.checkBackup(backup.copyOf(backup.size - 1).inputStream(), TestPhone.PASSWORD) }
        }
        assertEquals(rows, phone.store.rows.toMap())
        assertEquals(files, phone.storedFiles())
    }

    @Test
    fun `the app part waits with the restored ledger until it is taken over`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        phone.saved()
        val app = mapOf("template/0" to "{}", "default_account" to "1")
        val backup = phone.backup(app = app)
        assertNull(phone.repository.restoredAppData.value)

        other.repository.restore(backup.inputStream(), TestPhone.PASSWORD)
        assertEquals(app, other.repository.restoredAppData.value)
        // The app was killed before it was taken over; writes meanwhile do not touch it.
        other.restart()
        assertNull(other.repository.restoredAppData.value)
        other.saved("5")
        assertEquals(app, other.repository.restoredAppData.value)
        // It is no part of the ledger, so another backup does not carry it along.
        assertNotNull(other.store.rows.keys.firstOrNull { it.kind == RecordKind.RESTORED_APP_DATA })
        val second = other.backup()
        other.repository.restoredAppDataTaken()
        assertNull(other.repository.restoredAppData.value)
        other.restart()
        other.repository.tags()
        assertNull(other.repository.restoredAppData.value)
        assertEquals(2, other.repository.transactions(1).items.count { it.first.description == "Nákup" })
        other.repository.restore(second.inputStream(), TestPhone.PASSWORD)
        assertEquals(emptyMap<String, String>(), other.repository.restoredAppData.value)
    }

    @Test
    fun `a start and a restore reload the screens but are no entry of the user`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val backup = phone.backup()
        var changes = 0
        var entries = 0
        val listening = listOf(
            launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { other.repository.changes.collect { changes++ } },
            launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { other.repository.userWrites.collect { entries++ } },
        )
        other.repository.create("EUR")
        other.repository.restore(backup.inputStream(), TestPhone.PASSWORD)
        assertEquals(2, changes)
        assertEquals(0, entries)
        other.saved()
        assertTrue(entries > 0)
        listening.forEach { it.cancel() }
    }
}
