package cz.vymak.lampyris.files

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/** A file copied into the app cache from a content Uri. */
data class CachedFile(val file: File, val displayName: String, val mime: String?, val size: Long)

/** [MediaFiles.copyToCache] refused a file larger than [maxBytes] ([size]: declared size or bytes read so far). */
class FileTooLargeException(val size: Long, val maxBytes: Long) :
    IOException("File too large: $size bytes (limit $maxBytes)")

/**
 * Shared Android file helpers for receipt photos and transaction attachments (see the Android part of
 * docs/AI_ATTACHMENTS_NOTES.md). Every file lives in a sub-directory of the app cache that [AppFileProvider] shares:
 * `cache/camera` (camera output), `cache/receipts` (downscaled JPEGs), `cache/attachments` (picked files and
 * downloads). Android may clear the cache when storage runs low; [cleanCache] removes files older than one day,
 * [clearOpenedAttachments] the readable copies of the offline mode's encrypted attachments at every start.
 */
object MediaFiles {

    private const val DIR_CAMERA = "camera"
    private const val DIR_RECEIPTS = "receipts"
    private const val DIR_ATTACHMENTS = "attachments"

    /** Default limit of [copyToCache]: the largest file the app uploads as an attachment. */
    private const val DEFAULT_MAX_BYTES = 20L * 1024 * 1024

    private val STALE_AFTER_MS = TimeUnit.DAYS.toMillis(1)

    private const val OCTET_STREAM = "application/octet-stream"

    private const val FALLBACK_NAME = "priloha"

    private const val MAX_NAME_LENGTH = 200

    private const val COPY_BUFFER_SIZE = 64 * 1024

    /** How much of a file [sniffMime] looks at (a PDF header may come after up to a kilobyte of junk). */
    private const val SNIFF_BYTES = 1024

    /**
     * Types Firefly III accepts (`config/firefly.php` allowedMimes, checked by the server on the CONTENT): JPEG, PNG,
     * WebP and GIF images, PDF, plain text and CSV, MS Office and OpenDocument files. HEIC is left out on purpose
     * (whether the server's libmagic recognizes it is uncertain; receipts are converted to JPEG instead).
     */
    private val MIME_TYPES = arrayOf(
        "image/jpeg",
        "image/png",
        "image/webp",
        "image/gif",
        "application/pdf",
        "text/plain",
        "text/csv",
        "text/comma-separated-values",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
    )

    /** MIME types the attachment picker offers (Firefly III allowed types: images, PDF, text, office docs). A copy. */
    val ATTACHMENT_MIME_TYPES: Array<String>
        get() = MIME_TYPES.copyOf()

    /**
     * New empty file in cache/camera for ActivityResultContracts.TakePicture; returns it and its content Uri.
     * Keep the file's path in saved state (rememberSaveable) so the result still finds it after process death, and
     * treat the photo as taken only when the result is true AND the file is not empty.
     */
    fun newCameraTarget(context: Context): Pair<File, Uri> {
        val file = File(cacheSubDir(context, DIR_CAMERA), "photo-${UUID.randomUUID()}.jpg")
        if (!file.createNewFile()) throw IOException("Cannot create the camera file")
        return file to uriFor(context, file)
    }

    /**
     * Content Uri of [file] through [AppFileProvider]. [file] must be inside cache/camera, cache/receipts or
     * cache/attachments, otherwise FileProvider throws IllegalArgumentException.
     */
    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, AppFileProvider.authority(context.packageName), file)

    /**
     * Copies a picked document/photo into cache/attachments (IO dispatcher); throws IOException when larger than
     * [maxBytes] ([FileTooLargeException]; the size is checked before copying when the provider reports it, and
     * while copying in any case). Call it right in the picker result: the read grant ends when the app stops.
     * [CachedFile.displayName] is the provider's name (sanitized; may not be a real file name), [CachedFile.mime]
     * the provider's type or a type from the name's extension, null when unknown. Every failure (unreadable Uri,
     * ended grant, full disk) is an IOException; a partly copied file is deleted.
     */
    suspend fun copyToCache(context: Context, uri: Uri, maxBytes: Long = DEFAULT_MAX_BYTES): CachedFile =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            var name: String? = null
            var declaredSize: Long? = null
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) declaredSize = cursor.getLong(sizeIndex)
                        }
                    }
            } catch (e: IllegalArgumentException) {
                // Not a content Uri or no such columns: fall back to the Uri itself.
            } catch (e: UnsupportedOperationException) {
                // Same.
            }
            declaredSize?.let { if (it > maxBytes) throw FileTooLargeException(it, maxBytes) }

            val displayName = safeDisplayName(name ?: uri.lastPathSegment)
            val providerType = try {
                resolver.getType(uri)
            } catch (e: Exception) {
                null
            }
            val mime = normalizedMime(providerType)?.takeIf { it != OCTET_STREAM }
                ?: mimeFromName(displayName)
                ?: normalizedMime(providerType)
            val target = File(cacheSubDir(context, DIR_ATTACHMENTS), "picked-${UUID.randomUUID()}${extensionFor(displayName, mime)}")
            try {
                val input = try {
                    resolver.openInputStream(uri)
                } catch (e: SecurityException) {
                    throw IOException("No permission to read the picked file", e)
                } ?: throw FileNotFoundException("Cannot open the picked file")
                input.use { source ->
                    FileOutputStream(target).use { output ->
                        val buffer = ByteArray(COPY_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            ensureActive()
                            val read = source.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > maxBytes) throw FileTooLargeException(total, maxBytes)
                            output.write(buffer, 0, read)
                        }
                    }
                }
            } catch (t: Throwable) {
                target.delete()
                throw t
            }
            // No type, or only "a file" (application/octet-stream) and a name without an extension, e.g. an invoice
            // from a shopping app: the content tells an image or a PDF, and the name gets the extension it lacked.
            if (mime == null || mime == OCTET_STREAM) {
                val sniffed = sniffMime(readHeader(target))
                if (sniffed != null) {
                    return@withContext CachedFile(
                        file = target,
                        displayName = withExtension(displayName, sniffed),
                        mime = sniffed,
                        size = target.length(),
                    )
                }
            }
            CachedFile(file = target, displayName = displayName, mime = mime, size = target.length())
        }

    /** The name of a picked or shared file for messages about it (sanitized, never empty); [copyToCache] may have failed. */
    suspend fun displayName(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val name = try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
        safeDisplayName(name ?: uri.lastPathSegment)
    }

    private fun readHeader(file: File): ByteArray = try {
        file.inputStream().use { input ->
            val buffer = ByteArray(SNIFF_BYTES)
            val read = input.read(buffer)
            if (read <= 0) ByteArray(0) else buffer.copyOf(read)
        }
    } catch (e: IOException) {
        ByteArray(0)
    }

    /**
     * The type of a file from its first bytes: a PDF ("%PDF-" within the first kilobyte, as the format allows), JPEG,
     * PNG, GIF, WebP or HEIC; null for anything else.
     */
    internal fun sniffMime(header: ByteArray): String? {
        fun startsWith(vararg bytes: Int, at: Int = 0): Boolean =
            header.size >= at + bytes.size && bytes.indices.all { header[at + it] == bytes[it].toByte() }
        fun ascii(text: String, at: Int = 0): Boolean = startsWith(*text.map { it.code }.toIntArray(), at = at)
        return when {
            String(header, Charsets.ISO_8859_1).contains("%PDF-") -> "application/pdf"
            startsWith(0xFF, 0xD8, 0xFF) -> "image/jpeg"
            startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
            ascii("GIF87a") || ascii("GIF89a") -> "image/gif"
            ascii("RIFF") && ascii("WEBP", at = 8) -> "image/webp"
            ascii("ftyp", at = 4) && (ascii("heic", at = 8) || ascii("heix", at = 8) || ascii("mif1", at = 8)) -> "image/heic"
            else -> null
        }
    }

    /** [name] with the extension of [mime] when it has none ("faktura" → "faktura.pdf"). */
    internal fun withExtension(name: String, mime: String): String {
        if (name.substringAfterLast('.', "").isNotEmpty()) return name
        val extension = when (mime) {
            "application/pdf" -> "pdf"
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "image/heic" -> "heic"
            else -> return name
        }
        return "$name.$extension"
    }

    /**
     * Decodes [source] (respecting EXIF orientation), downscales to [maxEdge] px and writes a JPEG into
     * cache/receipts. [source] may be a content or file Uri (camera target, photo picker, document picker).
     * Never decodes at full size: ImageDecoder with a target size on API 28+ (it applies EXIF orientation itself),
     * BitmapFactory with inSampleSize plus EXIF rotation/flip on API 26-27. Transparent pixels become white.
     * The output has no EXIF block (no GPS). Throws IOException when the image cannot be read or decoded (also when
     * memory runs out or the read grant ended).
     */
    suspend fun downscaledJpeg(context: Context, source: Uri, maxEdge: Int = 1600, quality: Int = 85): File =
        withContext(Dispatchers.IO) {
            require(maxEdge > 0) { "maxEdge must be positive" }
            val bitmap = try {
                val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    decodeWithImageDecoder(context, source, maxEdge)
                } else {
                    decodeLegacy(context, source, maxEdge)
                }
                if (decoded.hasAlpha()) flattenOnWhite(decoded).also { decoded.recycle() } else decoded
            } catch (e: OutOfMemoryError) {
                throw IOException("Not enough memory to decode the image", e)
            } catch (e: SecurityException) {
                // A picker grant that ended (e.g. after process death) or a Uri we were never allowed to read.
                throw IOException("No permission to read the image", e)
            }
            val target = File(cacheSubDir(context, DIR_RECEIPTS), "receipt-${UUID.randomUUID()}.jpg")
            try {
                ensureActive()
                FileOutputStream(target).use { output ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), output)) {
                        throw IOException("JPEG encoding failed")
                    }
                }
                if (target.length() == 0L) throw IOException("JPEG encoding produced no data")
                target
            } catch (t: Throwable) {
                target.delete()
                throw t
            } finally {
                bitmap.recycle()
            }
        }

    /**
     * Opens [file] in another app (ACTION_VIEW + read grant); returns false when no app can open it. [mime] is the
     * type the server detected (Firefly III downloads are always octet-stream); without a useful one the type comes
     * from the file extension. [file] must be in one of the shared cache directories (see [uriFor]).
     *
     * Both the type and the file name come from the server, so a file that another app would install or run
     * ([isViewableAttachment]) is not handed over at all; the caller reports it like a file no app can open.
     */
    fun openWithViewer(context: Context, file: File, mime: String?): Boolean {
        if (!isViewableAttachment(mime, file.name)) return false
        val uri = uriFor(context, file)
        val fromName = mimeFromName(file.name)
        val given = normalizedMime(mime)?.takeIf { it != OCTET_STREAM }
        val candidates = listOfNotNull(given, fromName).distinct().ifEmpty { listOf(OCTET_STREAM) }
        val newTask = context.findActivity() == null
        for (type in candidates) {
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (newTask) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return true
            } catch (e: ActivityNotFoundException) {
                // Try the next type.
            } catch (e: SecurityException) {
                // The only matching app is not allowed to be started by us.
            }
        }
        return false
    }

    /**
     * False for what must not be opened straight from an attachment: an app package (the viewer would be the system
     * installer), web pages, scripts, SVG and XML (a browser would run the script in them) and certificates or key
     * stores (the viewer would be the system's certificate installer, and the app trusts user-installed authorities).
     * Judged by the MIME type the server names and by the extension of [fileName], whichever is worse. A deny list on
     * purpose: Firefly III stores any file type through its web UI, and documents, images, archives or plain text
     * stay viewable.
     */
    internal fun isViewableAttachment(mime: String?, fileName: String): Boolean {
        val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val extension = fileName.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)
        return type !in BLOCKED_VIEW_TYPES && extension !in BLOCKED_VIEW_EXTENSIONS
    }

    private val BLOCKED_VIEW_TYPES = setOf(
        "application/vnd.android.package-archive",
        "text/html",
        "application/xhtml+xml",
        "text/javascript",
        "application/javascript",
        "application/x-javascript",
        "application/ecmascript",
        "image/svg+xml",
        "text/xml",
        "application/xml",
        "application/x-x509-ca-cert",
        "application/x-x509-user-cert",
        "application/x-x509-server-cert",
        "application/pkix-cert",
        "application/x-pem-file",
        "application/x-pkcs12",
        "application/pkcs12",
        "application/x-pkcs7-certificates",
    )

    private val BLOCKED_VIEW_EXTENSIONS = setOf(
        "apk", "apks", "apkm", "xapk", "apex",
        "html", "htm", "shtml", "xhtml", "xht", "mht", "mhtml",
        "js", "mjs",
        "svg", "svgz", "xml", "xsl", "xslt",
        "crt", "cer", "der", "pem", "p7b", "p12", "pfx",
    )

    /**
     * Deletes stale files (older than 1 day) in the cache dirs, except [keep] (a kept directory keeps everything in
     * it). Also removes stale empty sub-directories. Blocking file IO; never throws. Run it off the main thread,
     * e.g. once at start-up, and keep the pending camera file (its path from saved state): after process death the
     * app starts before the camera result is delivered.
     */
    fun cleanCache(context: Context, keep: Set<File> = emptySet()) {
        val keepPaths = keep.mapNotNull { canonicalPath(it) }.toSet()
        cleanCacheDirs(context.cacheDir, System.currentTimeMillis() - STALE_AFTER_MS, keepPaths)
    }

    /**
     * Deletes everything in the cache dirs whatever its age: after signing out no downloaded attachment, receipt
     * photo or CSV export of the left data source stays on the device (and none can be mistaken for a file of the
     * next one). Blocking file IO; never throws.
     */
    fun clearCache(context: Context) = clearCache(context.cacheDir)

    internal fun clearCache(cacheDir: File) = cleanCacheDirs(cacheDir, Long.MAX_VALUE, emptySet())

    /**
     * The offline mode keeps attachments encrypted, so what was opened must not stay readable for a day: deletes the
     * copies of attachments ("<id>-<name>") and what interrupted writes left, of any age but written before [startedAt]
     * (the start of the app: nothing older is being written). Picked files wait for their upload and exports are
     * readable on purpose, both keep the rule of [cleanCache]. Only at the start: later another app may be reading a
     * copy. Blocking file IO; never throws.
     */
    fun clearOpenedAttachments(context: Context, startedAt: Long) = clearOpenedAttachments(context.cacheDir, startedAt)

    internal fun clearOpenedAttachments(cacheDir: File, startedAt: Long) {
        File(cacheDir, DIR_ATTACHMENTS).listFiles().orEmpty()
            .filter { it.isFile && it.lastModified() < startedAt && OPENED_COPY.containsMatchIn(it.name) }
            .forEach { it.delete() }
    }

    /** `attachmentCacheFileName` and the temporary files of `writeAtomically`. */
    private val OPENED_COPY = Regex("^[0-9]+-|^download-.*\\.part$")

    private fun cleanCacheDirs(cacheDir: File, cutoff: Long, keepPaths: Set<String>) {
        for (name in listOf(DIR_CAMERA, DIR_RECEIPTS, DIR_ATTACHMENTS)) {
            try {
                val root = File(cacheDir, name)
                if (root.isDirectory) cleanDirectory(root, cutoff, keepPaths)
            } catch (e: Exception) {
                // Best effort: a file that cannot be removed now is tried again next time.
            }
        }
    }

    // ---- Helpers ----

    private fun cleanDirectory(dir: File, cutoff: Long, keep: Set<String>) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (canonicalPath(child) in keep) continue
            if (child.isDirectory) {
                cleanDirectory(child, cutoff, keep)
                if (child.list()?.isEmpty() == true && child.lastModified() < cutoff) child.delete()
            } else if (child.lastModified() < cutoff) {
                child.delete()
            }
        }
    }

    private fun canonicalPath(file: File): String? = try {
        file.canonicalPath
    } catch (e: IOException) {
        null
    }

    private fun cacheSubDir(context: Context, name: String): File {
        val dir = File(context.cacheDir, name)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create cache/$name")
        return dir
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeWithImageDecoder(context: Context, source: Uri, maxEdge: Int): Bitmap {
        val imageSource = ImageDecoder.createSource(context.contentResolver, source)
        return ImageDecoder.decodeBitmap(imageSource) { decoder, info, _ ->
            // Software pixels: a HARDWARE bitmap cannot be drawn on a Canvas or reliably compressed.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // info.size is already in display orientation (EXIF applied), and so is the target size.
            scaledSize(info.size.width, info.size.height, maxEdge)?.let { (width, height) ->
                decoder.setTargetSize(width, height)
            }
        }
    }

    /** API 26-27: BitmapFactory ignores EXIF, so the orientation is read with the framework ExifInterface. */
    private fun decodeLegacy(context: Context, source: Uri, maxEdge: Int): Bitmap {
        val resolver = context.contentResolver
        fun open(): InputStream = resolver.openInputStream(source) ?: throw FileNotFoundException("Cannot open the image")

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Not a decodable image")
        val orientation = exifOrientation(::open)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(max(bounds.outWidth, bounds.outHeight), maxEdge) }
        val decoded = open().use { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("Decoding failed")

        val (degrees, flip) = orientationTransform(orientation)
        val scale = minOf(1f, maxEdge.toFloat() / max(decoded.width, decoded.height))
        if (degrees == 0 && !flip && scale >= 1f) return decoded
        val matrix = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (flip) postScale(-1f, 1f) // flip first ...
            if (degrees != 0) postRotate(degrees.toFloat()) // ... then rotate clockwise
        }
        val transformed = try {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } catch (t: Throwable) {
            decoded.recycle()
            throw t
        }
        if (transformed !== decoded) decoded.recycle()
        return transformed
    }

    /** EXIF orientation tag; NORMAL when missing or unreadable (the framework class has known issues on some versions). */
    @SuppressLint("ExifInterface") // androidx.exifinterface would be a new dependency; only used on API 26-27.
    private fun exifOrientation(open: () -> InputStream): Int = try {
        open().use { input ->
            android.media.ExifInterface(input).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL,
            )
        }
    } catch (e: Exception) {
        android.media.ExifInterface.ORIENTATION_NORMAL
    }

    /**
     * Clockwise rotation in degrees and whether to flip horizontally FIRST, for an EXIF orientation value
     * (2 = flip, 3 = 180, 4 = 180 + flip, 5 = 270 + flip, 6 = 90, 7 = 90 + flip, 8 = 270; anything else = none).
     */
    internal fun orientationTransform(orientation: Int): Pair<Int, Boolean> = when (orientation) {
        2 -> 0 to true
        3 -> 180 to false
        4 -> 180 to true
        5 -> 270 to true
        6 -> 90 to false
        7 -> 90 to true
        8 -> 270 to false
        else -> 0 to false
    }

    /** Largest power-of-two sample size that keeps the long edge at least [maxEdge] (the rest is scaled exactly). */
    internal fun sampleSize(longEdge: Int, maxEdge: Int): Int {
        var sample = 1
        while (longEdge / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }

    /** Size that fits [width] x [height] into [maxEdge] on the long edge keeping the aspect ratio; null when it fits. */
    internal fun scaledSize(width: Int, height: Int, maxEdge: Int): Pair<Int, Int>? {
        val longEdge = max(width, height)
        if (longEdge <= maxEdge || longEdge <= 0) return null
        val scale = maxEdge.toDouble() / longEdge
        return (width * scale).roundToInt().coerceIn(1, maxEdge) to (height * scale).roundToInt().coerceIn(1, maxEdge)
    }

    /** JPEG has no alpha: transparent pixels (PNG screenshots) would turn black, so draw them on white. */
    private fun flattenOnWhite(source: Bitmap): Bitmap =
        createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888).also { result ->
            Canvas(result).apply {
                drawColor(Color.WHITE)
                drawBitmap(source, 0f, 0f, null)
            }
        }

    /** A name that is safe to show and to send as a file name; never empty. */
    internal fun safeDisplayName(raw: String?): String {
        val cleaned = raw.orEmpty()
            .substringAfterLast('/')
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trim('.')
            .trim()
        if (cleaned.isEmpty()) return FALLBACK_NAME
        if (cleaned.length <= MAX_NAME_LENGTH) return cleaned
        val extension = cleaned.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 16 }
        return if (extension != null) {
            cleaned.take(MAX_NAME_LENGTH - extension.length - 1).trimEnd() + "." + extension
        } else {
            cleaned.take(MAX_NAME_LENGTH).trimEnd()
        }
    }

    /** ".ext" for a cache file: the name's extension when it is short and plain, else one for [mime], else "". */
    private fun extensionFor(displayName: String, mime: String?): String {
        val fromName = displayName.substringAfterLast('.', "").lowercase()
        if (fromName.isNotEmpty() && fromName.length <= 10 && fromName.all { it in 'a'..'z' || it in '0'..'9' }) {
            return ".$fromName"
        }
        val fromMime = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        return if (fromMime.isNullOrEmpty()) "" else ".$fromMime"
    }

    private fun mimeFromName(name: String): String? {
        val extension = name.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() } ?: return null
        return normalizedMime(MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension))
    }

    /**
     * Lower-case MIME type without parameters, an alias as its usual name ("application/x-pdf" is a PDF); null when
     * blank. MIME matching in intents is case-sensitive.
     */
    fun normalizedMime(mime: String?): String? =
        mime?.takeIf { it.isNotBlank() }?.let { Intent.normalizeMimeType(it.trim()) }?.takeIf { it.isNotBlank() }
            ?.let { MIME_ALIASES[it] ?: it }

    private val MIME_ALIASES = mapOf(
        "application/x-pdf" to "application/pdf",
        "image/jpg" to "image/jpeg",
        "image/pjpeg" to "image/jpeg",
    )

    private fun Context.findActivity(): Activity? {
        var current: Context? = this
        while (current != null) {
            if (current is Activity) return current
            current = (current as? ContextWrapper)?.baseContext
        }
        return null
    }
}

/**
 * [ActivityResultContracts.OpenDocument] that adds CATEGORY_OPENABLE, so the picker offers only files that can be
 * read with ContentResolver.openInputStream (no virtual cloud documents). Launch it with
 * [MediaFiles.ATTACHMENT_MIME_TYPES], wrapped in try/catch ActivityNotFoundException, and pass the Uri to
 * [MediaFiles.copyToCache] right away.
 */
class OpenAttachmentDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
}

/** [ActivityResultContracts.OpenMultipleDocuments] limited to readable files, like [OpenAttachmentDocument]. */
class OpenAttachmentDocuments : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
}
