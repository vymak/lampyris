package cz.vymak.lampyris.data.attachments

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.i18n.AppTexts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Clock
import java.time.OffsetDateTime

/**
 * [AttachmentRepository] of the offline demo: files are kept in memory (lost when the process ends), at most
 * [maxTotalBytes] together, and each file is subject to the same checks as on a server
 * ([AttachmentRules.checkUploadable]). There are no seeded sample attachments.
 *
 * Attachments belong to a split (journal id) like on the server. To list the attachments of a transaction GROUP the
 * demo needs the journal ids of that group: pass [journalIdsOfGroup] (or use the constructor that takes the demo
 * [FireflyRepository]). Without it, a group id is only matched against the journal id an attachment was stored
 * under, which is right only for single-split transactions whose ids happen to be equal (tests).
 * The demo ledger's `hasAttachments` flags are not updated.
 *
 * Deleting a demo transaction or one of its splits does not touch its attachments; they can no longer be listed or
 * deleted. When the memory limit is reached, attachments of journals that are not in [existingJournalIds] any more
 * are dropped first, so they never block new files.
 */
class DemoAttachmentRepository(
    private val journalIdsOfGroup: (suspend (groupId: String) -> Collection<String>)? = null,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val maxTotalBytes: Long = MAX_TOTAL_BYTES,
    private val existingJournalIds: (suspend () -> Set<String>)? = null,
) : AttachmentRepository {

    /**
     * Lists a group's attachments through the splits of the demo transaction ([FireflyRepository.transaction]); with
     * the demo ledger itself ([DemoFireflyRepository]) also frees the memory of deleted transactions' attachments.
     */
    constructor(transactions: FireflyRepository) : this(
        journalIdsOfGroup = { groupId -> transactions.transaction(groupId).splits.map { it.journalId } },
        existingJournalIds = (transactions as? DemoFireflyRepository)?.let { demo -> { demo.journalIds() } },
    )

    private class Stored(val attachment: Attachment, val bytes: ByteArray)

    private val mutex = Mutex()

    private val stored = LinkedHashMap<String, Stored>()

    private var lastId = 0L

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    override suspend fun transactionAttachments(groupId: String): List<Attachment> {
        val id = groupId.trim()
        val journals = journalIdsOfGroup?.invoke(id)?.toSet() ?: setOf(id)
        return mutex.withLock {
            stored.values.map { it.attachment }.filter { it.journalId in journals && it.size > 0 }
        }.sortedWith(AttachmentRules.order)
    }

    override suspend fun upload(journalId: String, file: File, fileName: String, title: String?): Attachment {
        val journal = AttachmentRules.journalIdOf(journalId)
        val name = AttachmentRules.safeFileName(fileName, file)
        val bytes = withContext(Dispatchers.IO) {
            AttachmentRules.checkUploadable(file)
            try {
                file.readBytes()
            } catch (e: java.io.IOException) {
                throw AttachmentRules.fileError(AttachmentRules.FILE_UNREADABLE)
            }
        }
        if (bytes.isEmpty()) throw AttachmentRules.fileError(AttachmentRules.FILE_EMPTY)
        val attachment = mutex.withLock {
            if (usedBytes() + bytes.size > maxTotalBytes) dropOrphans()
            if (usedBytes() + bytes.size > maxTotalBytes) throw AttachmentRules.fileError(DEMO_FULL)
            lastId++
            val attachment = Attachment(
                id = lastId.toString(),
                filename = name,
                title = AttachmentRules.titleOf(title),
                mime = sniffMime(bytes.copyOf(minOf(bytes.size, SNIFF_BYTES)), name),
                size = bytes.size.toLong(),
                journalId = journal,
                notes = null,
                createdAt = OffsetDateTime.now(clock).withNano(0),
            )
            stored[attachment.id] = Stored(attachment, bytes)
            attachment
        }
        mutableChanges.tryEmit(Unit)
        return attachment
    }

    private fun usedBytes(): Long = stored.values.sumOf { it.bytes.size.toLong() }

    /** Removes attachments of journals that no longer exist (deleted transaction or split); call under [mutex]. */
    private suspend fun dropOrphans() {
        val existing = existingJournalIds?.invoke() ?: return
        stored.values.removeAll { it.attachment.journalId !in existing }
    }

    override suspend fun download(attachmentId: String, target: File) {
        val bytes = mutex.withLock { stored[attachmentId.trim()]?.bytes } ?: throw FireflyException.NotFound()
        withContext(Dispatchers.IO) {
            try {
                writeAtomically(target) { output -> output.write(bytes) }
            } catch (e: java.io.IOException) {
                throw FireflyException.Network(e)
            }
        }
    }

    override suspend fun delete(attachmentId: String) {
        mutex.withLock { stored.remove(attachmentId.trim()) } ?: throw FireflyException.NotFound()
        mutableChanges.tryEmit(Unit)
    }

    internal companion object {
        /** Memory the demo keeps for attachments (all files together). */
        const val MAX_TOTAL_BYTES: Long = 10L * 1024 * 1024

        private const val SNIFF_BYTES = 16

        val DEMO_FULL: String get() = AppTexts.string(R.string.data_attachment_demo_full)
    }
}
