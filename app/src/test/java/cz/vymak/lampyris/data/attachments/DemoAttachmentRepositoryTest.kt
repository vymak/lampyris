package cz.vymak.lampyris.data.attachments

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

class DemoAttachmentRepositoryTest {

    @TempDir
    lateinit var dir: File

    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-10T09:00:00Z"), ZoneId.of("Europe/Prague"))

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)

    private fun file(name: String, bytes: ByteArray): File = File(dir, name).apply { writeBytes(bytes) }

    private suspend inline fun <reified T : Throwable> expectThrows(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("Expected ${T::class.java.simpleName} but got $e", e)
        }
        fail<Unit>("Expected ${T::class.java.simpleName}, nothing was thrown")
        throw IllegalStateException()
    }

    @Test
    fun `upload, list by the journals of a group, download and delete`() = runBlocking<Unit> {
        val groups = mapOf("g1" to listOf("11", "12"), "g2" to listOf("21"))
        val repository = DemoAttachmentRepository(journalIdsOfGroup = { groups.getValue(it) }, clock = clock)
        val changes = AtomicInteger()
        val job = launch(Dispatchers.Unconfined) { repository.changes.collect { changes.incrementAndGet() } }

        val receipt = repository.upload("11", file("a.png", png), "účtenka/1.png", "Účtenka")
        val notes = repository.upload("12", file("b.txt", "řádek".toByteArray()), "poznámky.txt")
        val other = repository.upload("21", file("c.pdf", "%PDF-1.4 x".toByteArray()), "jiná.pdf")
        assertEquals(3, changes.get())

        assertEquals("image/png", receipt.mime, "detected from the content")
        assertEquals("text/plain", notes.mime, "detected from the extension")
        assertEquals("application/pdf", other.mime)
        assertEquals("účtenka_1.png", receipt.filename)
        assertEquals("Účtenka", receipt.title)
        assertEquals(png.size.toLong(), receipt.size)
        assertEquals("11", receipt.journalId)

        assertEquals(listOf(receipt.id, notes.id), repository.transactionAttachments("g1").map { it.id })
        assertEquals(listOf(other.id), repository.transactionAttachments("g2").map { it.id })

        val target = File(dir, "out/receipt.png")
        repository.download(receipt.id, target)
        assertArrayEquals(png, target.readBytes())

        repository.delete(receipt.id)
        assertEquals(4, changes.get())
        assertEquals(listOf(notes.id), repository.transactionAttachments("g1").map { it.id })
        expectThrows<FireflyException.NotFound> { repository.delete(receipt.id) }
        expectThrows<FireflyException.NotFound> { repository.download(receipt.id, File(dir, "gone.png")) }
        assertEquals(4, changes.get())
        job.cancel()
    }

    @Test
    fun `memory is limited for all attachments together`() = runBlocking<Unit> {
        val repository = DemoAttachmentRepository(clock = clock, maxTotalBytes = 100)
        val first = repository.upload("1", file("a.bin", ByteArray(60) { 1 }), "a.bin")
        val error = expectThrows<FireflyException.Validation> { repository.upload("1", file("b.bin", ByteArray(50) { 2 }), "b.bin") }
        assertEquals(DemoAttachmentRepository.DEMO_FULL, error.message)
        repository.delete(first.id)
        val second = repository.upload("1", file("b.bin", ByteArray(50) { 2 }), "b.bin")
        assertEquals(listOf(second.id), repository.transactionAttachments("1").map { it.id })
    }

    @Test
    fun `attachments of deleted journals do not keep the memory full`() = runBlocking<Unit> {
        val journals = mutableSetOf("1", "2")
        val repository = DemoAttachmentRepository(clock = clock, maxTotalBytes = 100, existingJournalIds = { journals.toSet() })
        repository.upload("1", file("a.bin", ByteArray(60) { 1 }), "a.bin")
        // Transaction 1 was deleted: its attachment cannot be listed or deleted any more, but it no longer blocks.
        journals -= "1"
        val second = repository.upload("2", file("b.bin", ByteArray(50) { 2 }), "b.bin")
        assertEquals(listOf(second.id), repository.transactionAttachments("2").map { it.id })
        // Files of existing journals still count.
        expectThrows<FireflyException.Validation> { repository.upload("2", file("c.bin", ByteArray(60) { 3 }), "c.bin") }
    }

    @Test
    fun `with the demo ledger a deleted transaction frees its attachments' memory`() = runBlocking<Unit> {
        val ledger = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val repository = DemoAttachmentRepository(ledger)
        val group = ledger.transactions(1).items.first()
        repository.upload(group.first.journalId, file("a.bin", ByteArray(6 * 1024 * 1024) { 1 }), "a.bin")
        ledger.deleteTransaction(group.id)
        val other = ledger.transactions(1).items.first()
        val big = repository.upload(other.first.journalId, file("b.bin", ByteArray(5 * 1024 * 1024) { 2 }), "b.bin")
        assertEquals(listOf(big.id), repository.transactionAttachments(other.id).map { it.id })
    }

    @Test
    fun `the same local checks as on a server`() = runBlocking<Unit> {
        val repository = DemoAttachmentRepository(clock = clock)
        assertEquals(
            AttachmentRules.FILE_EMPTY,
            expectThrows<FireflyException.Validation> { repository.upload("1", file("e.txt", ByteArray(0)), "e.txt") }.message,
        )
        assertEquals(
            AttachmentRules.MISSING_JOURNAL,
            expectThrows<FireflyException.Validation> { repository.upload(" ", file("a.png", png), "a.png") }.message,
        )
        assertEquals(
            AttachmentRules.FILE_UNREADABLE,
            expectThrows<FireflyException.Validation> { repository.upload("1", File(dir, "missing"), "x") }.message,
        )
    }

    @Test
    fun `without a lookup a group id only matches the journal id itself`() = runBlocking<Unit> {
        val repository = DemoAttachmentRepository(clock = clock)
        val attachment = repository.upload("5", file("a.png", png), "a.png")
        assertEquals(listOf(attachment.id), repository.transactionAttachments("5").map { it.id })
        assertTrue(repository.transactionAttachments("6").isEmpty())
    }

    @Test
    fun `with the demo ledger the attachments of a transaction are found by its splits`() = runBlocking<Unit> {
        val ledger = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val repository = DemoAttachmentRepository(ledger)
        val group = ledger.transactions(1).items.first { it.splits.isNotEmpty() }
        val attachment = repository.upload(group.splits.last().journalId, file("a.png", png), "a.png")

        assertEquals(listOf(attachment.id), repository.transactionAttachments(group.id).map { it.id })
        val otherGroup = ledger.transactions(1).items.first { candidate -> candidate.splits.none { it.journalId == attachment.journalId } }
        assertTrue(repository.transactionAttachments(otherGroup.id).isEmpty())
    }
}
