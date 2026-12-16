package cz.vymak.lampyris.ui.receipts

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.ui.editor.ScannableKind
import cz.vymak.lampyris.ui.editor.scannableKind
import cz.vymak.lampyris.ui.shell.SharedInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

/*
 * Files that come into the receipts batch: which are taken, why others are not, and receipts shared from another app
 * on their way to the screen.
 */

/** Why a file was left out of the batch. */
enum class RejectReason { TYPE, SIZE, EMPTY, DUPLICATE, UNREADABLE, LIMIT }

@Immutable
data class RejectedFile(val name: String, val reason: RejectReason)

/** What the AI reads: an image or a PDF. An SVG is neither (Android cannot decode it, the AI does not take it). */
internal fun receiptKind(mime: String?): ScannableKind? =
    scannableKind(mime)?.takeUnless { mime.orEmpty().trim().startsWith("image/svg", ignoreCase = true) }

/**
 * Why a copied file is not taken, or null when it is: a wrong type, an empty file, one whose content ([digest]) is
 * already in the batch ([known]), or one over the batch's limit ([count] receipts are in it).
 */
internal fun rejectReason(mime: String?, size: Long, digest: String, known: Set<String>, count: Int): RejectReason? = when {
    receiptKind(mime) == null -> RejectReason.TYPE
    size <= 0L -> RejectReason.EMPTY
    digest in known -> RejectReason.DUPLICATE
    count >= MAX_RECEIPTS -> RejectReason.LIMIT
    else -> null
}

/**
 * Several receipts shared from another app at once: [files] are copies in the app cache, [note] is the text shared
 * with them (kept in their notes), [rejected] what could not be taken.
 */
@Immutable
data class SharedReceipts(
    val files: List<SharedInput>,
    val note: String? = null,
    val rejected: List<RejectedFile> = emptyList(),
)

/**
 * Whether shared files make a batch: [taken] receipts (images and PDFs) next to [failed] files that might have been
 * receipts too (too large, unreadable). One receipt alone opens the transaction editor as before.
 */
internal fun isReceiptBatch(taken: Int, failed: Int): Boolean = taken >= 1 && taken + failed >= 2

/**
 * Shared receipts waiting for the receipts screen. The screen may already be open with a batch (they are added to it),
 * so they do not travel in its route. Main thread only.
 */
class ReceiptInbox {
    private val _pending = MutableStateFlow<List<SharedReceipts>>(emptyList())
    val pending: StateFlow<List<SharedReceipts>> = _pending.asStateFlow()

    fun offer(shared: SharedReceipts) {
        if (shared.files.isNotEmpty() || shared.rejected.isNotEmpty()) _pending.update { it + shared }
    }

    fun takeAll(): List<SharedReceipts> = _pending.getAndUpdate { emptyList() }
}
