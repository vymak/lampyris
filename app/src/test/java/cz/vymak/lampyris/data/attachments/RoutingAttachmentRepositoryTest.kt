package cz.vymak.lampyris.data.attachments

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class RoutingAttachmentRepositoryTest {

    private val settings = ModeSettings()
    private val remote = RecordingRepository("remote")
    private val demo = RecordingRepository("demo")
    private val local = RecordingRepository("local")

    @Test
    fun `calls go to the server, to the demo or fail when nothing is configured`() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val routing = RoutingAttachmentRepository(settings, remote, demo, local, scope)

        settings.mode.value = ConnectionMode.SERVER
        assertEquals("remote", routing.transactionAttachments("1").single().filename)
        routing.upload("2", File("x"), "x.png", "t")
        routing.download("3", File("y"))
        routing.delete("4")
        assertEquals(listOf("list 1", "upload 2 x.png t", "download 3", "delete 4"), remote.calls)

        settings.mode.value = ConnectionMode.DEMO
        assertEquals("demo", routing.transactionAttachments("5").single().filename)
        assertEquals(listOf("list 5"), demo.calls)

        settings.mode.value = ConnectionMode.NONE
        try {
            routing.delete("6")
            throw AssertionError("NotConfigured expected")
        } catch (e: FireflyException.NotConfigured) {
            // expected
        }
        assertEquals(4, remote.calls.size)
        assertEquals(1, demo.calls.size)
        scope.cancel()
    }

    @Test
    fun `changes of both repositories are merged`() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val routing = RoutingAttachmentRepository(settings, remote, demo, local, scope)
        val received = mutableListOf<Unit>()
        val collector = launch(Dispatchers.Unconfined) { routing.changes.collect { synchronized(received) { received += it } } }
        // Eagerly shared: wait until the upstream subscribed to both sources.
        withTimeout(5_000) {
            remote.changes.subscriptionCount.first { it > 0 }
            demo.changes.subscriptionCount.first { it > 0 }
        }

        remote.changes.emit(Unit)
        demo.changes.emit(Unit)

        withTimeout(5_000) { while (synchronized(received) { received.size } < 2) kotlinx.coroutines.delay(10) }
        assertTrue(synchronized(received) { received.size } == 2)
        collector.cancel()
        scope.cancel()
    }

    private class RecordingRepository(private val name: String) : AttachmentRepository {
        val calls = mutableListOf<String>()
        override val changes = MutableSharedFlow<Unit>()

        override suspend fun transactionAttachments(groupId: String): List<Attachment> {
            calls += "list $groupId"
            return listOf(Attachment(id = "1", filename = name, title = null, mime = null, size = 1, journalId = null, notes = null, createdAt = null))
        }

        override suspend fun upload(journalId: String, file: File, fileName: String, title: String?): Attachment {
            calls += "upload $journalId $fileName $title"
            return Attachment(id = "2", filename = fileName, title = title, mime = null, size = 1, journalId = journalId, notes = null, createdAt = null)
        }

        override suspend fun download(attachmentId: String, target: File) {
            calls += "download $attachmentId"
        }

        override suspend fun delete(attachmentId: String) {
            calls += "delete $attachmentId"
        }
    }

    private class ModeSettings : SettingsRepository {
        val mode = MutableStateFlow(ConnectionMode.NONE)
        private val state = MutableStateFlow(AppSettings())
        override val settings = kotlinx.coroutines.flow.combine(mode, state) { m, s -> s.copy(connectionMode = m) }
        override suspend fun credentials(): Credentials? = null
        override suspend fun saveCredentials(baseUrl: String, token: String) = Unit
        override suspend fun enableDemo() = Unit
        override suspend fun signOut() = Unit
        override suspend fun setThemeMode(mode: ThemeMode) = Unit
        override suspend fun setDynamicColor(enabled: Boolean) = Unit
        override suspend fun setAppLock(enabled: Boolean) = Unit
        override suspend fun setDefaultAccountId(id: String?) = Unit
        override suspend fun setHideAmounts(enabled: Boolean) = Unit
        override suspend fun setAiTipDismissed(dismissed: Boolean) = Unit
        override suspend fun setLocalNetworkDeclinedFor(serverUrl: String?) = Unit
    }
}
