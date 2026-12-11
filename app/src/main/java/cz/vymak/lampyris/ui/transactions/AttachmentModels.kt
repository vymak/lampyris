package cz.vymak.lampyris.ui.transactions

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.ui.common.LoadState
import java.io.File

/**
 * A local file on its way to the server: a photo from the camera (cache/camera) or a picked document copied into
 * cache/attachments. [journalId] is the split it goes to; null while the user has not chosen one yet.
 */
@Immutable
data class PendingAttachment(
    val file: File,
    val name: String,
    val journalId: String? = null,
)

/**
 * The "Přílohy" card of [TransactionDetailScreen].
 *
 * @param content attachments of all splits (finished uploads only), sorted by creation.
 * @param openingIds attachments being downloaded to be opened (progress on their row).
 * @param deletingIds attachments being deleted.
 * @param preparing a picked document is being copied into the app cache.
 * @param pendingUpload a file waiting for its split: a split transaction asks which one in a dialog; for a single
 *   split it is uploaded as soon as the transaction has loaded.
 * @param uploading the file being uploaded.
 * @param failedUpload the last upload that failed; the card offers to try again or to discard the file.
 */
@Immutable
data class AttachmentsUiState(
    val content: LoadState<List<Attachment>> = LoadState.Loading,
    val openingIds: Set<String> = emptySet(),
    val deletingIds: Set<String> = emptySet(),
    val preparing: Boolean = false,
    val pendingUpload: PendingAttachment? = null,
    val uploading: PendingAttachment? = null,
    val failedUpload: PendingAttachment? = null,
) {
    /** A file is being prepared, waits for a split or is uploading: "Přidat přílohu" is disabled meanwhile. */
    val busy: Boolean get() = preparing || pendingUpload != null || uploading != null
}

/** Callbacks of the attachments card; [None] for previews. */
@Immutable
class AttachmentActions(
    val onOpen: (Attachment) -> Unit,
    val onDelete: (attachmentId: String) -> Unit,
    val onTakePhoto: () -> Unit,
    val onPickFile: () -> Unit,
    val onChooseSplit: (journalId: String) -> Unit,
    val onCancelPending: () -> Unit,
    val onRetryUpload: () -> Unit,
    val onDiscardFailed: () -> Unit,
    val onRetryLoad: () -> Unit,
) {
    companion object {
        val None = AttachmentActions(
            onOpen = {},
            onDelete = {},
            onTakePhoto = {},
            onPickFile = {},
            onChooseSplit = {},
            onCancelPending = {},
            onRetryUpload = {},
            onDiscardFailed = {},
            onRetryLoad = {},
        )
    }
}
