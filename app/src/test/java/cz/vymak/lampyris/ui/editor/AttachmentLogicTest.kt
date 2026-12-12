package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.files.FileTooLargeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

class AttachmentLogicTest {

    private val nbsp = ' '

    // ---- Names and sizes ----

    @Test
    fun `receipt and photo names`() {
        assertEquals("uctenka-20261210.jpg", receiptAttachmentName(LocalDate.of(2026, 12, 10)))
        assertEquals("uctenka-20260105.jpg", receiptAttachmentName(LocalDate.of(2026, 1, 5)))
        assertEquals("foto-20261210-090502.jpg", attachmentPhotoName(LocalDateTime.of(2026, 12, 10, 9, 5, 2)))
    }

    @Test
    fun `file sizes in Czech`() {
        assertEquals("0${nbsp}B", formatFileSize(0))
        assertEquals("0${nbsp}B", formatFileSize(-5))
        assertEquals("512${nbsp}B", formatFileSize(512))
        assertEquals("1${nbsp}kB", formatFileSize(1024))
        assertEquals("1,5${nbsp}kB", formatFileSize(1536))
        assertEquals("245${nbsp}kB", formatFileSize(245L * 1024))
        assertEquals("250${nbsp}kB", formatFileSize(250L * 1024))
        assertEquals("1,4${nbsp}MB", formatFileSize(1_468_006))
        assertEquals("20${nbsp}MB", formatFileSize(20L * 1024 * 1024))
        assertEquals("10${nbsp}MB", formatFileSize(10_480_000))
    }

    // ---- Types ----

    private val allowed = arrayOf("image/jpeg", "image/png", "application/pdf", "text/plain")

    @Test
    fun `allowed types match exactly or by wildcard`() {
        assertTrue(isAllowedAttachmentMime("image/jpeg", allowed))
        assertTrue(isAllowedAttachmentMime("Application/PDF", allowed))
        assertTrue(isAllowedAttachmentMime("text/plain; charset=utf-8", allowed))
        assertFalse(isAllowedAttachmentMime("application/zip", allowed))
        assertFalse(isAllowedAttachmentMime("image/heic", allowed))
        assertTrue(isAllowedAttachmentMime("image/heic", arrayOf("image/*")))
        assertTrue(isAllowedAttachmentMime("application/zip", arrayOf("*/*")))
    }

    @Test
    fun `a shared file needs a known allowed type`() {
        assertTrue(isAllowedSharedMime("application/pdf", allowed))
        assertTrue(isAllowedSharedMime("Image/JPEG", allowed))
        assertFalse(isAllowedSharedMime(null, allowed))
        assertFalse(isAllowedSharedMime(" ", allowed))
        assertFalse(isAllowedSharedMime("application/octet-stream", allowed))
        assertFalse(isAllowedSharedMime("application/zip", allowed))
    }

    @Test
    fun `an unknown type is left to the server`() {
        assertTrue(isAllowedAttachmentMime(null, allowed))
        assertTrue(isAllowedAttachmentMime(" ", allowed))
        assertTrue(isAllowedAttachmentMime("application/octet-stream", allowed))
    }

    @Test
    fun `too large files name the limit`() {
        val message = attachmentErrorMessage(FileTooLargeException(size = 30L * 1024 * 1024, maxBytes = 20L * 1024 * 1024))
        assertEquals(R.string.editor_attachment_too_large, message.res)
        assertEquals(listOf<Any>("20${nbsp}MB"), message.args)
        assertEquals(R.string.editor_attachment_error, attachmentErrorMessage(IOException("gone")).res)
    }

    // ---- Upload ----

    private class FakeAttachments(private val failing: Set<String> = emptySet()) : AttachmentRepository {
        val uploaded = mutableListOf<Pair<String, String>>()
        override val changes: SharedFlow<Unit> = MutableSharedFlow()
        override suspend fun transactionAttachments(groupId: String): List<Attachment> = emptyList()
        override suspend fun upload(journalId: String, file: File, fileName: String, title: String?): Attachment {
            if (fileName in failing) throw FireflyException.Validation("upload failed", emptyMap())
            if (fileName == "cancel.pdf") throw CancellationException("left")
            uploaded += journalId to fileName
            return Attachment(fileName, fileName, title, "application/pdf", 1, journalId, null, null)
        }
        override suspend fun download(attachmentId: String, target: File) = Unit
        override suspend fun delete(attachmentId: String) = Unit
    }

    private fun pending(id: Long, name: String, receipt: Boolean = false) =
        PendingAttachment(id = id, file = File(name), name = name, mime = null, size = 1, isReceipt = receipt)

    private fun savedSplit(journalId: String, order: Int) = TransactionSplit(
        journalId = journalId, type = TransactionType.WITHDRAWAL,
        date = OffsetDateTime.of(2026, 12, 10, 0, 0, 0, 0, ZoneOffset.ofHours(1)), amount = BigDecimal.TEN,
        currency = Currency(id = "31", code = "CZK", symbol = "Kč", decimals = 2, name = "Czech koruna"),
        foreignAmount = null, foreignCurrency = null, description = "Položka $journalId", sourceId = "1",
        sourceName = "Běžný účet", sourceType = "Asset account", destinationId = "10", destinationName = "Obchod",
        destinationType = "Expense account", categoryId = null, categoryName = null, budgetId = null, budgetName = null,
        subscriptionId = null, subscriptionName = null, tags = emptyList(), notes = null, reconciled = false,
        hasAttachments = false, order = order,
    )

    @Test
    fun `files go to the form's first split, not to the first split of the answer`() {
        // A new split transaction: the server lists equal orders newest journal first.
        val sameOrder = TransactionGroup("7", "Nákup", listOf(savedSplit("72", 0), savedSplit("71", 0)))
        assertEquals("71", attachmentTargetJournal(sameOrder, firstFormJournalId = null))
        // With the form position sent as order, the split with order 0 wins whatever its id.
        val ordered = TransactionGroup("7", "Nákup", listOf(savedSplit("71", 1), savedSplit("72", 0)))
        assertEquals("72", attachmentTargetJournal(ordered, firstFormJournalId = null))
        // Edit mode: the existing first split of the form, even when a newer split is listed first.
        val edited = TransactionGroup("7", "Nákup", listOf(savedSplit("90", 0), savedSplit("70", 0)))
        assertEquals("70", attachmentTargetJournal(edited, firstFormJournalId = "70"))
        // A journal id that is no longer in the answer falls back to the order.
        assertEquals("70", attachmentTargetJournal(edited, firstFormJournalId = "55"))
        assertEquals(null, attachmentTargetJournal(TransactionGroup("7", null, emptyList()), firstFormJournalId = null))
    }

    @Test
    fun `uploads every file to the journal and reports progress`() = runTest {
        val repository = FakeAttachments()
        val progress = mutableListOf<Pair<Int, Int>>()

        val failed = uploadAttachments(repository, "77", listOf(pending(1, "a.pdf"), pending(2, "b.jpg"))) { current, total ->
            progress += current to total
        }

        assertEquals(0, failed)
        assertEquals(listOf("77" to "a.pdf", "77" to "b.jpg"), repository.uploaded)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
    }

    @Test
    fun `a failed file does not stop the others`() = runTest {
        val repository = FakeAttachments(failing = setOf("b.jpg"))

        val failed = uploadAttachments(
            repository,
            "77",
            listOf(pending(1, "a.pdf"), pending(2, "b.jpg"), pending(3, "c.txt")),
        ) { _, _ -> }

        assertEquals(1, failed)
        assertEquals(listOf("77" to "a.pdf", "77" to "c.txt"), repository.uploaded)
    }

    @Test
    fun `without a journal id every file fails`() = runTest {
        val repository = FakeAttachments()
        assertEquals(2, uploadAttachments(repository, " ", listOf(pending(1, "a"), pending(2, "b"))) { _, _ -> })
        assertEquals(1, uploadAttachments(repository, null, listOf(pending(1, "a"))) { _, _ -> })
        assertTrue(repository.uploaded.isEmpty())
    }

    @Test
    fun `nothing to upload`() = runTest {
        var called = false
        assertEquals(0, uploadAttachments(FakeAttachments(), "1", emptyList()) { _, _ -> called = true })
        assertFalse(called)
    }

    @Test
    fun `cancellation is passed on`() = runTest {
        assertThrows<CancellationException> {
            uploadAttachments(FakeAttachments(), "1", listOf(pending(1, "cancel.pdf"))) { _, _ -> }
        }
    }

    @Test
    fun `the receipt photo is uploaded only when its switch is on`() {
        val state = EditorUiState(
            mode = EditorMode.NEW,
            load = cz.vymak.lampyris.ui.common.LoadState.Success(Unit),
            form = EditorForm(date = LocalDate.of(2026, 12, 10), time = null, splits = listOf(SplitForm(key = 1))),
            pendingAttachments = listOf(pending(1, "uctenka-20261210.jpg", receipt = true), pending(2, "faktura.pdf")),
        )
        assertEquals(listOf("uctenka-20261210.jpg", "faktura.pdf"), state.attachmentsToUpload.map { it.name })
        assertEquals(listOf("faktura.pdf"), state.copy(attachReceipt = false).attachmentsToUpload.map { it.name })
    }

    @Test
    fun onlyImagesAndPdfsCanBeExtracted() {
        assertEquals(ScannableKind.IMAGE, scannableKind("image/heic"))
        assertEquals(ScannableKind.IMAGE, scannableKind("IMAGE/JPEG"))
        assertEquals(ScannableKind.PDF, scannableKind("application/pdf; charset=binary"))
        assertEquals(ScannableKind.PDF, scannableKind("application/x-pdf"))
        assertEquals(null, scannableKind("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertEquals(null, scannableKind("application/octet-stream"))
        assertEquals(null, scannableKind(null))
    }
}
