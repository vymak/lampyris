package cz.vymak.lampyris.ui.receipts

import android.content.Context
import android.net.Uri
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.files.MediaFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Cache-file operations of the receipts batch; the ViewModel holds no Context. Suspending calls are main-safe. */
interface ReceiptFiles {
    /** The picked file's name, for a message about a file that could not be copied. */
    suspend fun displayName(uri: Uri): String

    /** A cache copy of a picked photo or document (FileTooLargeException over the upload limit, else IOException). */
    suspend fun copyToCache(uri: Uri): CachedFile

    /** A JPEG at most [RECEIPT_MAX_EDGE] px on the long edge, without metadata; IOException when it cannot be decoded. */
    suspend fun downscaledJpeg(file: File): File

    suspend fun digest(file: File): String

    suspend fun readBytes(file: File): ByteArray

    companion object {
        /** Long edge of the photo sent to the AI and attached, as in the transaction editor. */
        const val RECEIPT_MAX_EDGE = 1600
    }
}

/** [ReceiptFiles] over [MediaFiles] with the application context. */
class MediaReceiptFiles(context: Context) : ReceiptFiles {
    private val appContext: Context = context.applicationContext

    override suspend fun displayName(uri: Uri): String = MediaFiles.displayName(appContext, uri)

    override suspend fun copyToCache(uri: Uri): CachedFile = MediaFiles.copyToCache(appContext, uri)

    override suspend fun downscaledJpeg(file: File): File =
        MediaFiles.downscaledJpeg(appContext, MediaFiles.uriFor(appContext, file), maxEdge = ReceiptFiles.RECEIPT_MAX_EDGE)

    override suspend fun digest(file: File): String = withContext(Dispatchers.IO) {
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                sha.update(buffer, 0, read)
            }
        }
        sha.digest().joinToString("") { "%02x".format(it) }
    }

    override suspend fun readBytes(file: File): ByteArray = withContext(Dispatchers.IO) { file.readBytes() }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
