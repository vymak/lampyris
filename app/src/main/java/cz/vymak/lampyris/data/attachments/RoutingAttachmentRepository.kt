package cz.vymak.lampyris.data.attachments

import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import java.io.File

/**
 * Sends every attachment call to the server, to demo data or to the offline data by the current [ConnectionMode] (SERVER -> [remote],
 * DEMO -> [demo], LOCAL -> [local], NONE -> [FireflyException.NotConfigured]), like the other routing repositories. [changes] merges
 * the writes of both.
 */
class RoutingAttachmentRepository(
    private val settings: SettingsRepository,
    private val remote: AttachmentRepository,
    private val demo: AttachmentRepository,
    private val local: AttachmentRepository,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AttachmentRepository {

    override val changes: SharedFlow<Unit> = merge(remote.changes, demo.changes, local.changes).shareIn(scope, SharingStarted.Eagerly)

    private suspend fun route(): AttachmentRepository = when (settings.settings.first().connectionMode) {
        ConnectionMode.SERVER -> remote
        ConnectionMode.DEMO -> demo
        ConnectionMode.LOCAL -> local
        ConnectionMode.NONE -> throw FireflyException.NotConfigured()
    }

    override suspend fun isAvailable() = route().isAvailable()

    override suspend fun transactionAttachments(groupId: String) = route().transactionAttachments(groupId)

    override suspend fun upload(journalId: String, file: File, fileName: String, title: String?) =
        route().upload(journalId, file, fileName, title)

    override suspend fun download(attachmentId: String, target: File) = route().download(attachmentId, target)

    override suspend fun delete(attachmentId: String) = route().delete(attachmentId)
}
