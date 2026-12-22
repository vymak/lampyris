package cz.vymak.lampyris.domain

import kotlinx.coroutines.flow.SharedFlow
import java.io.File
import java.time.OffsetDateTime

/** A file attached to a transaction split (Firefly III attachment, attachable_type TransactionJournal). */
data class Attachment(
    val id: String,
    val filename: String,
    val title: String?,
    /** Detected by the server from the content; "" until the upload finished. */
    val mime: String?,
    /** Bytes; 0 when the upload never finished. */
    val size: Long,
    /** Journal (split) id the file belongs to. */
    val journalId: String?,
    val notes: String?,
    val createdAt: OffsetDateTime?,
)

/**
 * Attachments of transactions (phase 3). Implemented by RemoteAttachmentRepository (Firefly III API, see
 * docs/AI_ATTACHMENTS_NOTES.md) and DemoAttachmentRepository (in memory), routed by RoutingAttachmentRepository.
 * Main-safe; throws [FireflyException]. Every successful write emits on [changes] (merged into
 * FireflyRepository.changes by AppContainer).
 */
interface AttachmentRepository {
    val changes: SharedFlow<Unit>

    /** False in the offline mode, which keeps no files: then nothing is offered and nothing uploaded. */
    suspend fun isAvailable(): Boolean = true

    /** Attachments of all splits of a transaction GROUP, sorted by creation. Only finished uploads (size > 0). */
    suspend fun transactionAttachments(groupId: String): List<Attachment>

    /**
     * Attaches [file] to the split with [journalId] (the JOURNAL id, not the group id): creates the record, uploads
     * the raw bytes, and deletes the record again when the upload fails. [fileName] is shown to the user.
     */
    suspend fun upload(journalId: String, file: File, fileName: String, title: String? = null): Attachment

    /** Downloads the content into [target] (streamed, never fully in memory). */
    suspend fun download(attachmentId: String, target: File)

    /** Deletes the attachment and its file on the server. Irreversible. */
    suspend fun delete(attachmentId: String)
}
