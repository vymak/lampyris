package cz.vymak.lampyris.ui.transactions

import android.content.Context
import android.net.Uri
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.files.MediaFiles
import java.io.File

/**
 * After a successful upload: the uploaded bytes become the cached download [target] of the new attachment, so opening it
 * needs no download. Null keeps no copy (the offline mode, which stores the file encrypted). Blocking file IO.
 */
internal fun settleUploadedFile(uploaded: File, target: File?) {
    if (target == uploaded) return
    if (target == null) {
        uploaded.delete()
        return
    }
    target.parentFile?.mkdirs()
    target.delete()
    if (!uploaded.renameTo(target)) uploaded.delete()
}

/**
 * Android file side of the attachments card: the download cache `cache/attachments` (a root of AppFileProvider, so
 * viewers can read from it) and copying picked documents into the app. Holds only the application context.
 */
class AttachmentFileStore(context: Context) {

    private val appContext: Context = context.applicationContext

    /** `cache/attachments`; may not exist yet. */
    val cacheDir: File get() = File(appContext.cacheDir, CACHE_DIR)

    /** Where the downloaded content of an attachment is kept: `cache/attachments/<id>-<safe name>`. */
    fun cacheFileFor(attachmentId: String, fileName: String): File =
        File(cacheDir, attachmentCacheFileName(attachmentId, fileName))

    /**
     * Copies a picked document into the app cache (IO dispatcher). Throws an IOException when it cannot be read or
     * is larger than [MAX_ATTACHMENT_BYTES].
     */
    suspend fun importDocument(uri: Uri): CachedFile = MediaFiles.copyToCache(appContext, uri, MAX_ATTACHMENT_BYTES)

    /**
     * A camera photo as the editor attaches it: EXIF orientation applied, at most [PHOTO_MAX_EDGE] px, written as a
     * new JPEG without metadata (no location). The original [photo] is left for the caller to delete.
     */
    suspend fun downscaledPhoto(photo: File): File =
        MediaFiles.downscaledJpeg(appContext, MediaFiles.uriFor(appContext, photo), maxEdge = PHOTO_MAX_EDGE)

    private companion object {
        const val CACHE_DIR = "attachments"

        /** Same as the editor's "Vyfotit přílohu". */
        const val PHOTO_MAX_EDGE = 2560
    }
}
