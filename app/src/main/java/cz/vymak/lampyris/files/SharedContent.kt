package cz.vymak.lampyris.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import cz.vymak.lampyris.ui.receipts.MAX_RECEIPTS
import cz.vymak.lampyris.ui.receipts.RejectReason
import cz.vymak.lampyris.ui.receipts.RejectedFile
import cz.vymak.lampyris.ui.receipts.SharedReceipts
import cz.vymak.lampyris.ui.receipts.isReceiptBatch
import cz.vymak.lampyris.ui.receipts.receiptKind
import cz.vymak.lampyris.ui.shell.SharedInput
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.Locale

/**
 * What another app shared with Lampyris ("Sdílet" → Lampyris, ACTION_SEND with an image, a PDF or plain text; see the
 * intent filter of MainActivity). A file is copied into the app cache right away (the sender's read grant may end with
 * the activity), so the editor works with a private copy.
 */
object SharedContent {

    /** The longest shared text kept (a payment SMS or confirmation is far shorter). */
    const val MAX_TEXT_LENGTH: Int = 2000

    fun isShare(intent: Intent): Boolean =
        intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE

    /**
     * The shared file as a cache copy, or else the shared text; null when there is nothing usable (no content, or a
     * file Uri that is refused, see [isAcceptableStream]). Of several files (SEND_MULTIPLE, which Samsung My Files
     * uses even for one) the first is taken; several receipts are read by [readReceipts]. Copying throws IOException
     * ([FileTooLargeException] over the upload limit).
     */
    suspend fun read(context: Context, intent: Intent): SharedInput? {
        val stream = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.firstOrNull()
        } else {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        }
        if (stream != null) {
            if (!isAcceptableStream(stream.scheme, stream.authority, context.packageName)) return null
            if (isOwnProvider(context, stream.authority)) return null
            val cached = MediaFiles.copyToCache(context, stream)
            return SharedInput(
                file = cached.file.absolutePath,
                name = cached.displayName,
                mime = cached.mime ?: MediaFiles.normalizedMime(intent.type),
            )
        }
        val text = sharedText(
            text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
        )
        return text?.let { SharedInput(text = it) }
    }

    /**
     * Several images and PDFs shared at once, as cache copies for the receipts batch; null when [intent] is anything
     * else (one file, or documents that are no receipts), which [read] handles. Files that cannot be taken are listed
     * with the reason.
     */
    internal suspend fun readReceipts(context: Context, intent: Intent): SharedReceipts? {
        if (intent.action != Intent.ACTION_SEND_MULTIPLE) return null
        val streams = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?.filterNotNull()
            ?.filter { isAcceptableStream(it.scheme, it.authority, context.packageName) && !isOwnProvider(context, it.authority) }
            .orEmpty()
        if (streams.size < 2) return null
        val taken = ArrayList<SharedInput>()
        val rejected = ArrayList<RejectedFile>()
        var failed = 0
        try {
            for ((index, stream) in streams.withIndex()) {
                if (index >= MAX_RECEIPTS) {
                    rejected += RejectedFile(MediaFiles.displayName(context, stream), RejectReason.LIMIT)
                    if (rejected.size > MAX_REPORTED) break else continue
                }
                val cached = try {
                    MediaFiles.copyToCache(context, stream)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Also a provider that refuses with a SecurityException: the other files are still taken.
                    failed++
                    val reason = if (e is FileTooLargeException) RejectReason.SIZE else RejectReason.UNREADABLE
                    rejected += RejectedFile(MediaFiles.displayName(context, stream), reason)
                    continue
                }
                val mime = cached.mime ?: MediaFiles.normalizedMime(intent.type)
                if (receiptKind(mime) == null) {
                    cached.file.delete()
                    rejected += RejectedFile(cached.displayName, RejectReason.TYPE)
                } else {
                    taken += SharedInput(file = cached.file.absolutePath, name = cached.displayName, mime = mime)
                }
            }
        } catch (e: CancellationException) {
            taken.forEach { File(it.file.orEmpty()).delete() }
            throw e
        }
        if (!isReceiptBatch(taken = taken.size, failed = failed)) {
            taken.forEach { File(it.file.orEmpty()).delete() }
            return null
        }
        val note = sharedText(
            text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
        )
        return SharedReceipts(files = taken, note = note, rejected = rejected)
    }

    /** Files over the batch limit named in the message; nobody reads a longer list. */
    private const val MAX_REPORTED = 5

    /**
     * Only a content Uri of another app is read: never a file Uri and never one of the app's own providers (whose
     * authorities start with [ownPackage]). Otherwise another app could make Lampyris attach one of its private files
     * and upload it to the server or send it to the AI. Android ignores a user before the authority
     * ("content://0@cz.vymak.lampyris.fileprovider/…" opens the app's own provider), so the check does too.
     */
    internal fun isAcceptableStream(scheme: String?, authority: String?, ownPackage: String): Boolean {
        if (!scheme.equals("content", ignoreCase = true)) return false
        val host = providerAuthority(authority) ?: return false
        return !host.startsWith(ownPackage.lowercase(Locale.ROOT))
    }

    /** The provider's authority without the user before it ("0@"), lower-case; null when blank. */
    internal fun providerAuthority(authority: String?): String? =
        authority?.substringAfterLast('@')?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }

    /** The provider belongs to Lampyris whatever its name (a second check after [isAcceptableStream]). */
    private fun isOwnProvider(context: Context, authority: String?): Boolean {
        val host = providerAuthority(authority) ?: return true
        val provider = try {
            context.packageManager.resolveContentProvider(host, 0)
        } catch (_: Exception) {
            null
        }
        return provider?.packageName == context.packageName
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
