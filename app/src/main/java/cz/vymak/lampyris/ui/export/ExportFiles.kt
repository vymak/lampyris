package cz.vymak.lampyris.ui.export

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import cz.vymak.lampyris.files.MediaFiles
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream

/**
 * Directory of the exported files: `cache/attachments`, one of the roots AppFileProvider shares
 * (res/xml/file_paths.xml), so other apps can read a shared export. MediaFiles.cleanCache removes exports older than
 * a day. May not exist yet (the ViewModel creates it).
 */
fun exportDirectory(context: Context): File = File(context.applicationContext.cacheDir, EXPORT_DIR)

private const val EXPORT_DIR = "attachments"

/**
 * ACTION_SEND of [file] through the system chooser. The content Uri goes in EXTRA_STREAM and in the
 * ClipData, with FLAG_GRANT_READ_URI_PERMISSION, so the read grant reaches the app picked in the chooser.
 * [file] must be in [exportDirectory] ([MediaFiles.uriFor] throws IllegalArgumentException otherwise).
 */
fun exportShareIntent(context: Context, file: File, mimeType: String, subject: String, chooserTitle: String): Intent {
    val uri = MediaFiles.uriFor(context, file)
    val send = Intent(Intent.ACTION_SEND)
        .setType(mimeType)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(file.name, uri)
    return Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** [ExportSaveTarget] for a document created with ActivityResultContracts.CreateDocument. */
class ContentUriSaveTarget(
    private val resolver: ContentResolver,
    private val uri: Uri,
) : ExportSaveTarget {

    override fun openOutput(): OutputStream {
        // "wt" truncates; some providers only know "w" (a freshly created document is empty anyway).
        val stream = try {
            resolver.openOutputStream(uri, "wt")
        } catch (e: FileNotFoundException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: UnsupportedOperationException) {
            null
        }
        return stream ?: resolver.openOutputStream(uri, "w") ?: throw FileNotFoundException("Cannot open the target document")
    }

    override fun discard() {
        try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (e: Exception) {
            // Best effort: the provider may not support deleting, or the grant has ended.
        }
    }
}
