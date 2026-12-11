package cz.vymak.lampyris.ui.editor

import android.content.Context
import android.net.Uri
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.files.MediaFiles
import java.io.File

/**
 * The cache-file operations of the transaction editor (receipt photos, picked documents). [MediaEditorFiles] runs
 * them through [MediaFiles]; the ViewModel only sees this interface, so it holds no Context.
 */
interface EditorFiles {
    /** Content Uri of a file in the app cache (e.g. the camera target). */
    fun uriFor(file: File): Uri

    /** A JPEG at most [maxEdge] px on the long edge (EXIF orientation applied, no metadata) in the cache. */
    suspend fun downscaledJpeg(source: Uri, maxEdge: Int): File

    /** A cache copy of a picked document (throws for files over the upload limit). */
    suspend fun copyToCache(uri: Uri): CachedFile

    /** Deletes stale cache files except [keep]; blocking. */
    fun cleanCache(keep: Set<File>)

    /** MIME types Firefly III accepts as attachments. */
    val attachmentMimeTypes: Array<String>
}

/** [EditorFiles] over [MediaFiles] with the application context (never an Activity). */
class MediaEditorFiles(context: Context) : EditorFiles {
    private val appContext: Context = context.applicationContext

    override fun uriFor(file: File): Uri = MediaFiles.uriFor(appContext, file)

    override suspend fun downscaledJpeg(source: Uri, maxEdge: Int): File =
        MediaFiles.downscaledJpeg(appContext, source, maxEdge = maxEdge)

    override suspend fun copyToCache(uri: Uri): CachedFile = MediaFiles.copyToCache(appContext, uri)

    override fun cleanCache(keep: Set<File>) = MediaFiles.cleanCache(appContext, keep)

    override val attachmentMimeTypes: Array<String> get() = MediaFiles.ATTACHMENT_MIME_TYPES
}
