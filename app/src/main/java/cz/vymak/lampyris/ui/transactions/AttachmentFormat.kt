package cz.vymak.lampyris.ui.transactions

import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.NBSP
import cz.vymak.lampyris.ui.format.formatNumber
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// Pure helpers of the attachments card (no Android imports; unit-tested in AttachmentFormatTest).

/**
 * Largest file the app copies from the document picker before uploading it (the copy into the cache is cut off
 * there). The official Firefly III image rejects bodies over 100 MB; receipts and documents are far smaller.
 */
internal const val MAX_ATTACHMENT_BYTES: Long = 20L * 1024 * 1024

/** Kind of an attachment, for its icon. */
enum class AttachmentKind { IMAGE, PDF, TEXT, OTHER }

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "tif", "tiff", "svg", "ico")
private val TEXT_EXTENSIONS = setOf("txt", "csv", "md", "xml", "json", "html", "htm", "log")

/**
 * Kind of a file by its MIME type (`image/...`, `application/pdf`, `text/...`, anything else). A missing, blank or
 * generic (`application/octet-stream`) type falls back to the extension of [fileName].
 */
internal fun attachmentKind(mime: String?, fileName: String? = null): AttachmentKind {
    val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
    return when {
        type.startsWith("image/") -> AttachmentKind.IMAGE
        type == "application/pdf" -> AttachmentKind.PDF
        type.startsWith("text/") || type == "application/json" || type == "application/xml" -> AttachmentKind.TEXT
        type.isNotEmpty() && type != "application/octet-stream" -> AttachmentKind.OTHER
        else -> attachmentKindByExtension(fileName)
    }
}

private fun attachmentKindByExtension(fileName: String?): AttachmentKind {
    val extension = fileName?.substringAfterLast('.', "")?.trim()?.lowercase(Locale.ROOT).orEmpty()
    return when (extension) {
        in IMAGE_EXTENSIONS -> AttachmentKind.IMAGE
        "pdf" -> AttachmentKind.PDF
        in TEXT_EXTENSIONS -> AttachmentKind.TEXT
        else -> AttachmentKind.OTHER
    }
}

private val FILE_SIZE_UNITS = listOf("B", "kB", "MB", "GB", "TB")
private val KIBI = BigDecimal(1024)
private val TEN = BigDecimal.TEN

/**
 * Czech file size in binary steps (1 kB = 1024 B), with a decimal comma below 10 units and a no-break space before
 * the unit: "512 B", "1,5 kB", "820 kB", "20 MB". Negative sizes count as 0.
 */
internal fun formatFileSize(bytes: Long): String {
    var value = BigDecimal.valueOf(bytes.coerceAtLeast(0L))
    var unit = 0
    while (value >= KIBI && unit < FILE_SIZE_UNITS.lastIndex) {
        value = value.divide(KIBI, MathContext.DECIMAL64)
        unit++
    }
    if (unit == 0) return formatNumber(value, 0) + NBSP + FILE_SIZE_UNITS[0]
    var rounded = value.setScale(if (value < TEN) 1 else 0, RoundingMode.HALF_UP)
    // 1023.7 kB rounds to 1024 kB: show it as 1 MB instead.
    if (rounded >= KIBI && unit < FILE_SIZE_UNITS.lastIndex) {
        value = value.divide(KIBI, MathContext.DECIMAL64)
        unit++
        rounded = value.setScale(1, RoundingMode.HALF_UP)
    }
    // "1,0 MB" reads better as "1 MB".
    val decimals = if (rounded.stripTrailingZeros().scale() <= 0) 0 else 1
    return formatNumber(rounded, decimals) + NBSP + FILE_SIZE_UNITS[unit]
}

private val FORBIDDEN_FILE_NAME_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
private val EXTENSION = Regex("\\.[A-Za-z0-9]{1,10}$")
private const val FALLBACK_FILE_NAME = "priloha"

/**
 * A file name that is safe as one path segment: path separators, characters Windows and FAT storage reject, and
 * control characters become `_`, leading dots and spaces go (no hidden files, no "..") and the name is shortened to
 * [maxUtf8Bytes] bytes in UTF-8 (file systems count bytes, Czech letters take two) while keeping its extension.
 * A blank result becomes "priloha".
 */
internal fun sanitizeFileName(name: String, maxUtf8Bytes: Int = 160): String {
    val cleaned = name.replace(FORBIDDEN_FILE_NAME_CHARS, "_").trim().trimStart('.', ' ').trimEnd()
    if (cleaned.isEmpty()) return FALLBACK_FILE_NAME
    val limit = maxUtf8Bytes.coerceAtLeast(16)
    if (cleaned.utf8Length() <= limit) return cleaned
    val extension = EXTENSION.find(cleaned)?.value.orEmpty()
    val base = cleaned.dropLast(extension.length)
    val shortened = base.truncateUtf8(limit - extension.length).trimEnd()
    return if (shortened.isEmpty()) FALLBACK_FILE_NAME + extension else shortened + extension
}

/**
 * Name of the cached download of an attachment in `cache/attachments`: "<id>-<safe name>". The id keeps two
 * attachments with the same file name apart; the extension lets a viewer recognise the type.
 */
internal fun attachmentCacheFileName(attachmentId: String, fileName: String): String {
    val id = attachmentId.filter { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }.ifEmpty { "0" }.take(20)
    return "$id-${sanitizeFileName(fileName)}"
}

/** The name sent to Firefly III for a picked file (the server stores up to 255 characters and serves its basename). */
internal fun uploadFileName(displayName: String): String = sanitizeFileName(displayName, maxUtf8Bytes = 200)

private val CAMERA_NAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)

/** Name of a photo taken in the app: "foto-20261210-153012.jpg" (ASCII, as Firefly III prefers). */
internal fun cameraFileName(now: LocalDateTime): String = "foto-${now.format(CAMERA_NAME_FORMAT)}.jpg"

/** Title of an attachment row: its title when set, else its file name ([fallback] when both are blank). */
internal fun attachmentDisplayName(attachment: Attachment, fallback: String = FALLBACK_FILE_NAME): String =
    attachment.title?.trim()?.takeIf { it.isNotEmpty() }
        ?: attachment.filename.trim().takeIf { it.isNotEmpty() }
        ?: fallback

/** 1-based number of the split an attachment belongs to, or null for a single-split transaction or an unknown split. */
internal fun splitNumberOf(group: TransactionGroup, journalId: String?): Int? {
    if (!group.isSplit || journalId == null) return null
    val index = group.splits.indexOfFirst { it.journalId == journalId }
    return if (index >= 0) index + 1 else null
}

/**
 * Whether the "Přílohy" card is shown. It is hidden only when the server lists no attachments and no split reports
 * any; while the list loads (or failed to load) it is shown only when a split reports attachments, so a transaction
 * without any does not flash a skeleton. A running, prepared or failed upload always shows it.
 */
internal fun showAttachmentsCard(state: AttachmentsUiState, anySplitHasAttachments: Boolean): Boolean {
    if (state.uploading != null || state.failedUpload != null || state.preparing) return true
    val list = (state.content as? LoadState.Success)?.data
    return if (list != null) list.isNotEmpty() || anySplitHasAttachments else anySplitHasAttachments
}

private fun String.utf8Length(): Int {
    var bytes = 0
    var index = 0
    while (index < length) {
        val codePoint = codePointAt(index)
        bytes += utf8Bytes(codePoint)
        index += Character.charCount(codePoint)
    }
    return bytes
}

/** The longest prefix (whole code points) of at most [maxBytes] UTF-8 bytes. */
private fun String.truncateUtf8(maxBytes: Int): String {
    var bytes = 0
    var index = 0
    while (index < length) {
        val codePoint = codePointAt(index)
        val size = utf8Bytes(codePoint)
        if (bytes + size > maxBytes) break
        bytes += size
        index += Character.charCount(codePoint)
    }
    return substring(0, index)
}

private fun utf8Bytes(codePoint: Int): Int = when {
    codePoint < 0x80 -> 1
    codePoint < 0x800 -> 2
    codePoint < 0x10000 -> 3
    else -> 4
}
