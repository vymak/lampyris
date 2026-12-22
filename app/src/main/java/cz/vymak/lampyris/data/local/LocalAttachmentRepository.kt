package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.attachments.AttachmentRules
import cz.vymak.lampyris.data.attachments.sniffMime
import cz.vymak.lampyris.data.demo.DemoLedger
import cz.vymak.lampyris.data.demo.LedgerAttachment
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.OffsetDateTime

/**
 * Attachments of the offline mode: the description in the ledger, the content in an encrypted file ([LocalFiles]). They
 * belong to a split (journal) and go with it, see [DemoLedger.dropOrphans]. The same checks as before an upload to a
 * server apply.
 */
internal class LocalAttachmentRepository(
    private val local: LocalFireflyRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
) : AttachmentRepository {

    /** Silent: a write of the ledger is announced by [LocalFireflyRepository.changes] already. */
    override val changes: SharedFlow<Unit> = MutableSharedFlow<Unit>().asSharedFlow()

    override suspend fun transactionAttachments(groupId: String): List<Attachment> = local.readLedger {
        val journals = transaction(groupId.trim()).splits.mapTo(HashSet()) { it.journalId }
        attachments.map { it.attachment }.filter { it.journalId in journals }.sortedWith(AttachmentRules.order)
    }

    override suspend fun upload(journalId: String, file: File, fileName: String, title: String?): Attachment {
        val journal = AttachmentRules.journalIdOf(journalId)
        val name = AttachmentRules.safeFileName(fileName, file)
        return withContext(Dispatchers.IO) {
            val size = AttachmentRules.checkUploadable(file)
            val mime = try {
                file.inputStream().use { input ->
                    val head = ByteArray(SNIFF_BYTES)
                    sniffMime(head.copyOf(input.read(head).coerceAtLeast(0)), name)
                }
            } catch (e: IOException) {
                throw AttachmentRules.fileError(AttachmentRules.FILE_UNREADABLE)
            }
            val sealed = try {
                local.files.store(file)
            } catch (e: IOException) {
                throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED, e)
            }
            try {
                local.writeLedger {
                    if (groups.none { group -> group.splits.any { it.journalId == journal } }) throw FireflyException.NotFound()
                    val attachment = Attachment(
                        id = nextId(DemoLedger.KIND_ATTACHMENT),
                        filename = name,
                        title = AttachmentRules.titleOf(title),
                        mime = mime,
                        size = size,
                        journalId = journal,
                        notes = null,
                        createdAt = OffsetDateTime.now(clock).withNano(0),
                    )
                    attachments += LedgerAttachment(attachment, sealed.name, sealed.key)
                    markAttachments(journal)
                    attachment
                }
            } catch (e: Exception) {
                local.files.delete(listOf(sealed.name))
                throw e
            } finally {
                local.files.settle(listOf(sealed.name))
            }
        }
    }

    override suspend fun download(attachmentId: String, target: File) {
        val stored = local.readLedger { attachments.firstOrNull { it.attachment.id == attachmentId.trim() } }
            ?: throw FireflyException.NotFound()
        withContext(Dispatchers.IO) {
            try {
                local.files.open(SealedFile(stored.file, stored.key), target)
            } catch (e: IOException) {
                // Missing or damaged: say so, the rest of the data is fine.
                throw FireflyException.LocalData(FireflyException.LocalData.Reason.FILE_UNREADABLE, e)
            }
        }
    }

    override suspend fun delete(attachmentId: String) {
        local.writeLedger {
            val stored = attachments.firstOrNull { it.attachment.id == attachmentId.trim() } ?: throw FireflyException.NotFound()
            attachments -= stored
            markAttachments(stored.attachment.journalId)
        }
    }

    /** Keeps [cz.vymak.lampyris.domain.model.TransactionSplit.hasAttachments] of one split true to the list. */
    private fun DemoLedger.markAttachments(journalId: String?) {
        val group = groups.firstOrNull { group -> group.splits.any { it.journalId == journalId } } ?: return
        val has = attachments.any { it.attachment.journalId == journalId }
        replaceGroup(group.copy(splits = group.splits.map { if (it.journalId == journalId) it.copy(hasAttachments = has) else it }))
    }

    private companion object {
        const val SNIFF_BYTES = 16
    }
}
