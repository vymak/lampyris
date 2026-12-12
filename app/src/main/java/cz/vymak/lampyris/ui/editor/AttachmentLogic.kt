package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.files.FileTooLargeException
import cz.vymak.lampyris.ui.format.NBSP
import cz.vymak.lampyris.ui.format.formatNumber
import kotlinx.coroutines.CancellationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Pure logic of the editor's pending attachments (no Android, no Compose): file names, sizes, the MIME check, the
 * Czech message for a file that cannot be added, and the sequential upload after the transaction was saved.
 */

// ---- Names, sizes and types ----

private val FILE_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT)
private val FILE_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)

/** Name of the receipt photo attachment, e.g. "uctenka-20261210.jpg". */
internal fun receiptAttachmentName(date: LocalDate): String = "uctenka-${date.format(FILE_DATE)}.jpg"

/** Name of a photo taken as an attachment, e.g. "foto-20261210-140512.jpg". */
internal fun attachmentPhotoName(time: LocalDateTime): String = "foto-${time.format(FILE_DATE_TIME)}.jpg"

/** What the AI can read of an attachment ("Vytěžit"). */
internal enum class ScannableKind { IMAGE, PDF }

/** An image (sent as a downscaled JPEG) or a PDF; null for anything else (Word, Excel, text). */
internal fun scannableKind(mime: String?): ScannableKind? {
    val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
    return when {
        type.startsWith("image/") -> ScannableKind.IMAGE
        type == "application/pdf" || type == "application/x-pdf" -> ScannableKind.PDF
        else -> null
    }
}

/** [name] of an image converted to JPEG: its extension replaced by ".jpg" ("IMG_0042.HEIC" → "IMG_0042.jpg"). */
internal fun jpegNameOf(name: String): String {
    val base = name.trim().substringBeforeLast('.', missingDelimiterValue = name.trim()).ifBlank { "foto" }
    return "$base.jpg"
}

private const val KIB = 1024L
private const val MIB = 1024L * 1024L

/**
 * Size of a file the Czech way, with NBSP before the unit: "512 B", "1,5 kB", "245 kB", "1,4 MB", "20 MB"
 * (binary multiples like the 20 MB upload limit, one decimal below 10, a trailing ",0" dropped).
 */
internal fun formatFileSize(bytes: Long): String {
    val size = bytes.coerceAtLeast(0L)
    if (size < KIB) return "$size${NBSP}B"
    val (value, unit) = if (size < MIB) {
        BigDecimal.valueOf(size).divide(BigDecimal.valueOf(KIB), 3, RoundingMode.HALF_UP) to "kB"
    } else {
        BigDecimal.valueOf(size).divide(BigDecimal.valueOf(MIB), 3, RoundingMode.HALF_UP) to "MB"
    }
    val decimals = if (value < BigDecimal.TEN) 1 else 0
    val rounded = value.setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros()
    return formatNumber(rounded, rounded.scale().coerceAtLeast(0)) + NBSP + unit
}

/**
 * Whether Firefly III accepts a file of [mime]; entries of [allowed] may use a wildcard subtype (e.g. any image). An
 * unknown type (null, blank or application/octet-stream) is let through: the server decides.
 */
internal fun isAllowedAttachmentMime(mime: String?, allowed: Array<String>): Boolean {
    val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null } ?: return true
    if (type == "application/octet-stream") return true
    return allowed.any { pattern ->
        val wanted = pattern.trim().lowercase(Locale.ROOT)
        when {
            wanted == "*/*" -> true
            wanted.endsWith("/*") -> type.startsWith(wanted.dropLast(1))
            else -> wanted == type
        }
    }
}

/**
 * Whether a file shared from another app is kept: unlike a picked file, an unknown type (null, blank or
 * application/octet-stream, which the content did not tell either) is refused. The share sheet offers Lampyris for
 * such files too, and the server would refuse a zip or an APK only after the transaction was saved.
 */
internal fun isAllowedSharedMime(mime: String?, allowed: Array<String>): Boolean {
    val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
    if (type.isNullOrEmpty() || type == "application/octet-stream") return false
    return isAllowedAttachmentMime(type, allowed)
}

/** The Czech message for a file that could not be added as an attachment. */
internal fun attachmentErrorMessage(error: Throwable): EditorEvent.Message = when (error) {
    is FileTooLargeException -> EditorEvent.Message(
        R.string.editor_attachment_too_large,
        long = true,
        args = listOf(formatFileSize(error.maxBytes)),
    )
    else -> EditorEvent.Message(R.string.editor_attachment_error, long = true)
}

// ---- Upload ----

/**
 * Journal of [saved] that gets the editor's files and receipt photo: the form's first split. That is
 * [firstFormJournalId] when it is an existing split that is still there (edit mode); otherwise the split with the
 * lowest `order` (the app sends the form position as order), then the lowest journal id. Never simply the first
 * split of the answer: the server lists splits with the same order newest journal first.
 */
internal fun attachmentTargetJournal(saved: TransactionGroup, firstFormJournalId: String?): String? {
    val known = firstFormJournalId?.takeIf { id -> saved.splits.any { it.journalId == id } }
    if (known != null) return known
    return saved.splits.minWithOrNull(
        compareBy<TransactionSplit>({ it.order }, { it.journalId.toLongOrNull() ?: Long.MAX_VALUE }, { it.journalId }),
    )?.journalId
}

/**
 * Uploads [files] one after another to the split [journalId] (see [attachmentTargetJournal]) and returns
 * how many failed. A failed file does not stop the others; without a journal id every file fails. [onProgress] is
 * called before each file with its 1-based position. Cancellation is passed on.
 */
internal suspend fun uploadAttachments(
    attachments: AttachmentRepository,
    journalId: String?,
    files: List<PendingAttachment>,
    onProgress: (current: Int, total: Int) -> Unit,
): Int {
    val target = journalId?.takeIf { it.isNotBlank() }
    var failed = 0
    files.forEachIndexed { index, item ->
        onProgress(index + 1, files.size)
        if (target == null) {
            failed++
            return@forEachIndexed
        }
        try {
            attachments.upload(target, item.file, item.name)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The repository already removed the half-created attachment; the user adds the file in the detail.
            failed++
        }
    }
    return failed
}
