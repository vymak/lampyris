package cz.vymak.lampyris.ui.transactions

import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.NBSP
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.LocalDateTime

class AttachmentFormatTest {

    // ---- formatFileSize ----

    @Test
    fun `bytes below one kilobyte are shown as bytes`() {
        assertEquals("0${NBSP}B", formatFileSize(0))
        assertEquals("0${NBSP}B", formatFileSize(-5))
        assertEquals("512${NBSP}B", formatFileSize(512))
        assertEquals("1${NBSP}023${NBSP}B", formatFileSize(1023))
    }

    @Test
    fun `kilobytes have one decimal below ten and none above`() {
        assertEquals("1${NBSP}kB", formatFileSize(1024))
        assertEquals("1,5${NBSP}kB", formatFileSize(1536))
        assertEquals("9,9${NBSP}kB", formatFileSize(10_137))
        assertEquals("10${NBSP}kB", formatFileSize(10 * 1024))
        assertEquals("84${NBSP}kB", formatFileSize(86_016))
        assertEquals("820${NBSP}kB", formatFileSize(820L * 1024))
    }

    @Test
    fun `rounding up to the next step changes the unit`() {
        // 9.999 kB rounds to "10 kB", not "10,0 kB".
        assertEquals("10${NBSP}kB", formatFileSize(10_239))
        // 1023.999 kB is shown as 1 MB, not as 1 024 kB.
        assertEquals("1${NBSP}MB", formatFileSize(1_048_575))
    }

    @Test
    fun `megabytes and gigabytes`() {
        assertEquals("1${NBSP}MB", formatFileSize(1_048_576))
        assertEquals("1,4${NBSP}MB", formatFileSize(1_482_113))
        assertEquals("20${NBSP}MB", formatFileSize(MAX_ATTACHMENT_BYTES))
        assertEquals("5${NBSP}GB", formatFileSize(5L * 1024 * 1024 * 1024))
    }

    // ---- attachmentKind ----

    @Test
    fun `kind follows the mime type`() {
        assertEquals(AttachmentKind.IMAGE, attachmentKind("image/jpeg"))
        assertEquals(AttachmentKind.IMAGE, attachmentKind(" IMAGE/PNG "))
        assertEquals(AttachmentKind.PDF, attachmentKind("application/pdf"))
        assertEquals(AttachmentKind.TEXT, attachmentKind("text/plain; charset=utf-8"))
        assertEquals(AttachmentKind.TEXT, attachmentKind("text/csv"))
        assertEquals(AttachmentKind.TEXT, attachmentKind("application/json"))
        assertEquals(AttachmentKind.OTHER, attachmentKind("application/vnd.ms-excel", "tabulka.pdf"))
    }

    @Test
    fun `missing or generic mime type falls back to the extension`() {
        assertEquals(AttachmentKind.PDF, attachmentKind("application/octet-stream", "scan.PDF"))
        assertEquals(AttachmentKind.IMAGE, attachmentKind(null, "foto.jpeg"))
        assertEquals(AttachmentKind.IMAGE, attachmentKind("", "uctenka.heic"))
        assertEquals(AttachmentKind.TEXT, attachmentKind(null, "poznamky.txt"))
        assertEquals(AttachmentKind.OTHER, attachmentKind(null, "archiv.zip"))
        assertEquals(AttachmentKind.OTHER, attachmentKind(null, "bez-pripony"))
        assertEquals(AttachmentKind.OTHER, attachmentKind(null, null))
    }

    // ---- file names ----

    @Test
    fun `ordinary names stay as they are`() {
        assertEquals("faktura.pdf", sanitizeFileName("faktura.pdf"))
        assertEquals("Účtenka Albert 2026.jpg", sanitizeFileName("  Účtenka Albert 2026.jpg  "))
    }

    @Test
    fun `path separators and reserved characters are replaced`() {
        assertEquals("a_b_c_d_e_f_g_h_i_j.pdf", sanitizeFileName("a/b\\c:d*e?f\"g<h>i|j.pdf"))
        assertEquals("tab_name.txt", sanitizeFileName("tab\tname.txt"))
        val traversal = sanitizeFileName("../../etc/passwd")
        assertFalse(traversal.contains('/'))
        assertFalse(traversal.startsWith("."))
    }

    @Test
    fun `hidden and blank names are made visible`() {
        assertEquals("hidden", sanitizeFileName(".hidden"))
        assertEquals("priloha", sanitizeFileName(""))
        assertEquals("priloha", sanitizeFileName("   "))
        assertEquals("priloha", sanitizeFileName("..."))
    }

    @Test
    fun `long names are shortened in utf-8 bytes and keep their extension`() {
        val ascii = sanitizeFileName("a".repeat(300) + ".pdf")
        assertEquals("a".repeat(156) + ".pdf", ascii)

        val czech = sanitizeFileName("č".repeat(200) + ".jpg")
        assertTrue(czech.toByteArray(Charsets.UTF_8).size <= 160)
        assertEquals("č".repeat(78) + ".jpg", czech)

        // Surrogate pairs are never cut in half.
        val emoji = sanitizeFileName("😀".repeat(100) + ".png")
        assertEquals("😀".repeat(39) + ".png", emoji)
    }

    @Test
    fun `cache file name starts with the attachment id`() {
        assertEquals("42-Účtenka Albert.jpg", attachmentCacheFileName("42", "Účtenka Albert.jpg"))
        assertEquals("42-x.pdf", attachmentCacheFileName("4/2", "x.pdf"))
        assertEquals("0-priloha", attachmentCacheFileName("", ""))
        assertEquals("7-_etc_passwd", attachmentCacheFileName("7", "/etc/passwd"))
    }

    @Test
    fun `upload name has no path and at most 200 bytes`() {
        assertEquals("Downloads_scan.pdf", uploadFileName("Downloads/scan.pdf"))
        val long = uploadFileName("ř".repeat(300) + ".docx")
        assertTrue(long.toByteArray(Charsets.UTF_8).size <= 200)
        assertTrue(long.endsWith(".docx"))
    }

    @Test
    fun `camera photo name is ascii with date and time`() {
        assertEquals("foto-20261210-153012.jpg", cameraFileName(LocalDateTime.of(2026, 12, 10, 15, 30, 12)))
        assertEquals("foto-20260105-080900.jpg", cameraFileName(LocalDateTime.of(2026, 1, 5, 8, 9, 0)))
    }

    // ---- display ----

    private fun attachment(
        id: String = "1",
        filename: String = "uctenka.jpg",
        title: String? = null,
        journalId: String? = "411",
    ) = Attachment(
        id = id,
        filename = filename,
        title = title,
        mime = "image/jpeg",
        size = 1000,
        journalId = journalId,
        notes = null,
        createdAt = null,
    )

    @Test
    fun `row title is the title when set, else the file name`() {
        assertEquals("Faktura", attachmentDisplayName(attachment(title = " Faktura ")))
        assertEquals("uctenka.jpg", attachmentDisplayName(attachment(title = "  ")))
        assertEquals("uctenka.jpg", attachmentDisplayName(attachment(title = null)))
        assertEquals("Bez názvu", attachmentDisplayName(attachment(filename = " ", title = null), fallback = "Bez názvu"))
    }

    @Test
    fun `split number only for split transactions`() {
        val split = previewSplitGroup()
        assertEquals(1, splitNumberOf(split, "411"))
        assertEquals(3, splitNumberOf(split, "413"))
        assertNull(splitNumberOf(split, "999"))
        assertNull(splitNumberOf(split, null))

        val single = TransactionGroup(
            id = "9",
            title = null,
            splits = listOf(
                previewSplit(
                    journalId = "91",
                    type = TransactionType.WITHDRAWAL,
                    amount = "10",
                    description = "Káva",
                    source = "a1" to "Běžný účet",
                    destination = "e1" to "Kavárna",
                ),
            ),
        )
        assertNull(splitNumberOf(single, "91"))
    }

    // ---- card visibility ----

    @Test
    fun `card is hidden only when neither the server nor a split reports attachments`() {
        val none = LoadState.Success(emptyList<Attachment>())
        assertFalse(showAttachmentsCard(AttachmentsUiState(content = none), anySplitHasAttachments = false))
        assertTrue(showAttachmentsCard(AttachmentsUiState(content = none), anySplitHasAttachments = true))
        assertTrue(
            showAttachmentsCard(
                AttachmentsUiState(content = LoadState.Success(listOf(attachment()))),
                anySplitHasAttachments = false,
            ),
        )
    }

    @Test
    fun `loading or failed list shows the card only when a split reports attachments`() {
        assertFalse(showAttachmentsCard(AttachmentsUiState(content = LoadState.Loading), anySplitHasAttachments = false))
        assertTrue(showAttachmentsCard(AttachmentsUiState(content = LoadState.Loading), anySplitHasAttachments = true))
        val failed = LoadState.Error(IllegalStateException())
        assertFalse(showAttachmentsCard(AttachmentsUiState(content = failed), anySplitHasAttachments = false))
        assertTrue(showAttachmentsCard(AttachmentsUiState(content = failed), anySplitHasAttachments = true))
    }

    @Test
    fun `running or failed upload always shows the card`() {
        val none = LoadState.Success(emptyList<Attachment>())
        val file = PendingAttachment(file = File("x.jpg"), name = "x.jpg", journalId = "411")
        assertTrue(showAttachmentsCard(AttachmentsUiState(content = none, preparing = true), false))
        assertTrue(showAttachmentsCard(AttachmentsUiState(content = none, uploading = file), false))
        assertTrue(showAttachmentsCard(AttachmentsUiState(content = none, failedUpload = file), false))
        // A file waiting for its split is asked about in a dialog, not shown in the card.
        assertFalse(showAttachmentsCard(AttachmentsUiState(content = none, pendingUpload = file.copy(journalId = null)), false))
    }

    @Test
    fun `busy blocks adding another file`() {
        val file = PendingAttachment(file = File("x.jpg"), name = "x.jpg")
        assertFalse(AttachmentsUiState().busy)
        assertTrue(AttachmentsUiState(preparing = true).busy)
        assertTrue(AttachmentsUiState(pendingUpload = file).busy)
        assertTrue(AttachmentsUiState(uploading = file).busy)
        assertFalse(AttachmentsUiState(failedUpload = file).busy)
    }
}
