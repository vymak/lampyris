package cz.vymak.lampyris.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import cz.vymak.lampyris.ui.shell.SharedInput
import java.util.Locale

/**
 * What another app shared with Lampyris ("Sdílet" → Lampyris, ACTION_SEND with an image, a PDF or plain text; see the
 * intent filter of MainActivity). A file is copied into the app cache right away (the sender's read grant may end with
 * the activity), so the editor works with a private copy.
 */
object SharedContent {

    /** The longest shared text kept (a payment SMS or confirmation is far shorter). */
    const val MAX_TEXT_LENGTH: Int = 2000

    fun isShare(intent: Intent): Boolean = intent.action == Intent.ACTION_SEND

    /**
     * The shared file as a cache copy, or else the shared text; null when there is nothing usable (no content, or a
     * file Uri that is refused, see [isAcceptableStream]). Copying throws IOException ([FileTooLargeException] over
     * the upload limit).
     */
    suspend fun read(context: Context, intent: Intent): SharedInput? {
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        if (stream != null) {
            if (!isAcceptableStream(stream.scheme, stream.authority, context.packageName)) return null
            val cached = MediaFiles.copyToCache(context, stream)
            return SharedInput(
                file = cached.file.absolutePath,
                name = cached.displayName,
                mime = cached.mime ?: intent.type,
            )
        }
        val text = sharedText(
            text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
        )
        return text?.let { SharedInput(text = it) }
    }

    /**
     * Only a content Uri of another app is read: never a file Uri and never one of the app's own providers (whose
     * authorities start with [ownPackage]). Otherwise another app could make Lampyris attach one of its private files
     * and upload it to the server.
     */
    internal fun isAcceptableStream(scheme: String?, authority: String?, ownPackage: String): Boolean {
        if (!scheme.equals("content", ignoreCase = true)) return false
        val host = authority?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null } ?: return false
        return !host.startsWith(ownPackage.lowercase(Locale.ROOT))
    }

    /**
     * The shared text, trimmed and at most [MAX_TEXT_LENGTH] characters; a [subject] that the text does not already
     * contain goes first (an e-mail's subject often names the shop). Null when both are blank.
     */
    internal fun sharedText(text: String?, subject: String?): String? {
        val body = text?.trim().orEmpty()
        val title = subject?.trim().orEmpty()
        val combined = when {
            title.isEmpty() -> body
            body.isEmpty() -> title
            body.contains(title, ignoreCase = true) -> body
            else -> "$title\n$body"
        }
        return combined.take(MAX_TEXT_LENGTH).trim().ifEmpty { null }
    }
}
