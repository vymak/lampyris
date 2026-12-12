package cz.vymak.lampyris.data.attachments

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.api.dto.Resource
import cz.vymak.lampyris.data.repository.parseOffsetDateTime
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.i18n.AppTexts
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Rules and helpers shared by [RemoteAttachmentRepository] and [DemoAttachmentRepository]: local checks before an
 * upload, the file name sent to the server, mapping to [Attachment], and writing downloads without leaving a
 * half-written target behind.
 */
internal object AttachmentRules {

    /**
     * Largest file the app uploads (20 MiB). Firefly III itself has no size check on the API path; the limit comes
     * from nginx / PHP / a reverse proxy in front of it (official image: 100M), so stay well below that.
     */
    const val MAX_UPLOAD_BYTES: Long = 20L * 1024 * 1024

    /**
     * Largest attachment the app downloads (100 MiB, the upload limit of the official image): what the web UI could
     * store is still opened, a response without an end is not.
     */
    const val MAX_DOWNLOAD_BYTES: Long = 100L * 1024 * 1024

    /** Longest `filename` and `title` Firefly III accepts (`max:255`). */
    const val MAX_NAME_LENGTH = 255

    /** Key of [FireflyException.Validation.fieldErrors] for every problem with the file itself. */
    const val FIELD_FILE = "file"

    // Messages in the UI language (read on every use, so a language change applies at once).
    val FILE_TOO_LARGE: String get() = AppTexts.string(R.string.data_attachment_too_large)
    val FILE_EMPTY: String get() = AppTexts.string(R.string.data_attachment_empty)
    val FILE_UNREADABLE: String get() = AppTexts.string(R.string.data_attachment_unreadable)
    val MISSING_JOURNAL: String get() = AppTexts.string(R.string.data_attachment_missing_journal)
    val UPLOAD_REJECTED: String get() = AppTexts.string(R.string.data_attachment_rejected)
    val SERVER_TOO_LARGE: String get() = AppTexts.string(R.string.data_attachment_server_too_large)

    private const val FALLBACK_NAME = "priloha"

    /** A [FireflyException.Validation] about the file, with [message] also as the field error of [FIELD_FILE]. */
    fun fileError(message: String): FireflyException.Validation =
        FireflyException.Validation(message, mapOf(FIELD_FILE to listOf(message)))

    /** Checks [file] before any request (blocking: call on the IO dispatcher). Returns its length. */
    fun checkUploadable(file: File): Long {
        if (!file.isFile || !file.canRead()) throw fileError(FILE_UNREADABLE)
        val length = file.length()
        if (length <= 0L) throw fileError(FILE_EMPTY)
        if (length > MAX_UPLOAD_BYTES) throw fileError(FILE_TOO_LARGE)
        return length
    }

    /** The journal id trimmed; a blank id is a [FireflyException.Validation]. */
    fun journalIdOf(journalId: String): String =
        journalId.trim().takeIf { it.isNotEmpty() } ?: throw fileError(MISSING_JOURNAL)

    /** Trimmed, at most [MAX_NAME_LENGTH] characters, null when blank (Firefly rejects an empty title). */
    fun titleOf(title: String?): String? = title?.trim()?.take(MAX_NAME_LENGTH)?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The `filename` sent to Firefly III: [fileName] (or the name of [file]) without path separators, characters
     * that are invalid in file names on common systems and control characters, at most [MAX_NAME_LENGTH]
     * characters with the extension kept. The server sends `basename(filename)` back on download.
     */
    fun safeFileName(fileName: String, file: File? = null): String {
        val cleaned = clean(fileName).ifEmpty { file?.name?.let(::clean).orEmpty() }.ifEmpty { FALLBACK_NAME }
        if (cleaned.length <= MAX_NAME_LENGTH) return cleaned
        val extension = cleaned.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 16 }
        return if (extension != null) {
            cleaned.take(MAX_NAME_LENGTH - extension.length - 1).trimEnd() + "." + extension
        } else {
            cleaned.take(MAX_NAME_LENGTH).trimEnd()
        }
    }

    private val invalidNameChars = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    private fun clean(name: String): String = name.replace(invalidNameChars, "_").trim().trim('.').trim()

    /** Order of every attachment list: by creation time (unknown last), then by numeric id. */
    val order: Comparator<Attachment> = compareBy<Attachment, java.time.Instant?>(nullsLast()) { it.createdAt?.toInstant() }
        .thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
        .thenBy { it.id }
}

/** Domain model of an API attachment. Blank strings become null. */
internal fun Resource<AttachmentAttributes>.toAttachment(): Attachment {
    val a = attributes
    return Attachment(
        id = id,
        filename = a.filename?.trim()?.takeIf { it.isNotEmpty() } ?: "attachment-$id",
        title = a.title?.trim()?.takeIf { it.isNotEmpty() },
        mime = a.mime?.trim()?.takeIf { it.isNotEmpty() },
        size = a.size.coerceAtLeast(0L),
        journalId = a.attachableId?.trim()?.takeIf { it.isNotEmpty() },
        notes = a.notes?.takeIf { it.isNotBlank() },
        createdAt = parseOffsetDateTime(a.createdAt),
    )
}

/**
 * Writes [target] through a temporary file in the same directory that replaces [target] only when [write]
 * finished, so a failed or cancelled download never leaves a truncated file under the final name.
 */
internal suspend fun writeAtomically(target: File, write: suspend (OutputStream) -> Unit) {
    val dir = target.absoluteFile.parentFile ?: throw IOException("No parent directory for the download")
    if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create the download directory")
    val temp = File.createTempFile("download-", ".part", dir)
    try {
        FileOutputStream(temp).use { output -> write(output) }
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } catch (t: Throwable) {
        temp.delete()
        throw t
    }
}

/** Copies [input] to [output] in chunks and stops between chunks when the coroutine was cancelled. */
internal suspend fun copyCancellable(input: InputStream, output: OutputStream): Long {
    val buffer = ByteArray(COPY_BUFFER_SIZE)
    var total = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = input.read(buffer)
        if (read < 0) break
        output.write(buffer, 0, read)
        total += read
    }
    output.flush()
    return total
}

private const val COPY_BUFFER_SIZE = 64 * 1024

/**
 * A response body that may be at most [maxBytes] long: reading past it throws [FireflyException.Server] (not an
 * IOException, which the callers would report as a network problem). Downloads have no natural end the app could
 * trust, so a broken or hostile server must not be able to fill the device's storage; with [writeAtomically] the
 * partial file is removed.
 */
internal class SizeLimitedInputStream(input: InputStream, private val maxBytes: Long) : FilterInputStream(input) {

    private var total = 0L

    override fun read(): Int {
        val byte = super.read()
        if (byte >= 0) count(1)
        return byte
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val read = super.read(b, off, len)
        if (read > 0) count(read.toLong())
        return read
    }

    override fun skip(n: Long): Long {
        val skipped = super.skip(n)
        if (skipped > 0) count(skipped)
        return skipped
    }

    /** No going back: every byte counts once. */
    override fun markSupported(): Boolean = false

    private fun count(bytes: Long) {
        total += bytes
        if (total > maxBytes) {
            throw FireflyException.Server(0, "The server sent more than ${maxBytes / (1024 * 1024)} MiB")
        }
    }
}

/** [SizeLimitedInputStream] over this stream. */
internal fun InputStream.limitedTo(maxBytes: Long): InputStream = SizeLimitedInputStream(this, maxBytes)

/**
 * MIME type of a file by its first bytes (the formats the app can create or the picker offers), else by the
 * extension of [fileName]. Used by the demo, which has no server to detect it.
 */
internal fun sniffMime(head: ByteArray, fileName: String): String {
    fun startsWith(vararg bytes: Int, offset: Int = 0): Boolean =
        head.size >= offset + bytes.size && bytes.indices.all { head[offset + it] == bytes[it].toByte() }
    return when {
        startsWith(0xFF, 0xD8, 0xFF) -> "image/jpeg"
        startsWith(0x89, 0x50, 0x4E, 0x47) -> "image/png"
        startsWith(0x47, 0x49, 0x46, 0x38) -> "image/gif"
        startsWith(0x52, 0x49, 0x46, 0x46) && startsWith(0x57, 0x45, 0x42, 0x50, offset = 8) -> "image/webp"
        startsWith(0x25, 0x50, 0x44, 0x46) -> "application/pdf"
        else -> EXTENSION_MIME[fileName.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"
    }
}

private val EXTENSION_MIME = mapOf(
    "jpg" to "image/jpeg",
    "jpeg" to "image/jpeg",
    "png" to "image/png",
    "gif" to "image/gif",
    "webp" to "image/webp",
    "pdf" to "application/pdf",
    "txt" to "text/plain",
    "csv" to "text/csv",
    "doc" to "application/msword",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xls" to "application/vnd.ms-excel",
    "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "ppt" to "application/vnd.ms-powerpoint",
    "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "odt" to "application/vnd.oasis.opendocument.text",
    "ods" to "application/vnd.oasis.opendocument.spreadsheet",
    "odp" to "application/vnd.oasis.opendocument.presentation",
)
