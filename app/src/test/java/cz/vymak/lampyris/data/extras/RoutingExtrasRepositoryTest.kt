package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File
import java.time.LocalDate

class RoutingExtrasRepositoryTest {

    private val settings = ModeSettings()
    private val remote = RecordingRepository("remote")
    private val demo = RecordingRepository("demo")
    private val local = RecordingRepository("local")
    private val day = LocalDate.of(2026, 12, 10)

    @Test
    fun `calls go to the server, to the demo or fail when nothing is configured`() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val routing = RoutingExtrasRepository(settings, remote, demo, local, scope)

        settings.mode.value = ConnectionMode.SERVER
        assertEquals("remote", routing.linkTypes().single().name)
        routing.linksOfJournal("1")
        routing.groupOfJournal("2")
        routing.createLink("3", "4", "5", "n")
        routing.deleteLink("6")
        routing.expensesByCounterparty(day, day)
        routing.expensesByTag(day, day)
        routing.incomeByRevenue(day, day)
        routing.exportTransactionsCsv(day, day, File("x.csv"))
        assertEquals(
            listOf("types", "links 1", "group 2", "create 3 4 5 n", "delete 6", "counterparty", "tag", "revenue", "export x.csv"),
            remote.calls,
        )

        settings.mode.value = ConnectionMode.DEMO
        assertEquals("demo", routing.linkTypes().single().name)
        assertEquals(listOf("types"), demo.calls)

        settings.mode.value = ConnectionMode.NONE
        try {
            routing.deleteLink("7")
            throw AssertionError("NotConfigured expected")
        } catch (e: FireflyException.NotConfigured) {
            // expected
        }
        assertEquals(9, remote.calls.size)
        assertEquals(1, demo.calls.size)
        scope.cancel()
    }

    @Test
    fun `changes of both repositories are merged`() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val routing = RoutingExtrasRepository(settings, remote, demo, local, scope)
        val received = mutableListOf<Unit>()
        val collector = launch(Dispatchers.Unconfined) { routing.changes.collect { synchronized(received) { received += it } } }
        withTimeout(5_000) {
            remote.changes.subscriptionCount.first { it > 0 }
            demo.changes.subscriptionCount.first { it > 0 }
        }

        remote.changes.emit(Unit)
        demo.changes.emit(Unit)

        withTimeout(5_000) { while (synchronized(received) { received.size } < 2) delay(10) }
        assertEquals(2, synchronized(received) { received.size })
        collector.cancel()
        scope.cancel()
    }

    private class ModeSettings : SettingsRepository {
        val mode = MutableStateFlow(ConnectionMode.NONE)
        override val settings = mode.map { AppSettings(connectionMode = it) }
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

    private class RecordingRepository(private val name: String) : ExtrasRepository {
        val calls = mutableListOf<String>()
        override val changes = MutableSharedFlow<Unit>()

        override suspend fun linkTypes(): List<LinkType> {
            calls += "types"
            return listOf(LinkType(id = "1", name = name, inward = "i", outward = "o", editable = false))
        }

        override suspend fun linksOfJournal(journalId: String): List<TransactionLink> {
            calls += "links $journalId"
            return emptyList()
        }

        override suspend fun groupOfJournal(journalId: String): TransactionGroup {
            calls += "group $journalId"
            return TransactionGroup(id = journalId, title = null, splits = emptyList())
        }

        override suspend fun createLink(linkTypeId: String, inwardJournalId: String, outwardJournalId: String, notes: String?): TransactionLink {
            calls += "create $linkTypeId $inwardJournalId $outwardJournalId $notes"
            return TransactionLink(id = "1", linkTypeId = linkTypeId, inwardJournalId = inwardJournalId, outwardJournalId = outwardJournalId, notes = notes)
        }

        override suspend fun deleteLink(linkId: String) {
            calls += "delete $linkId"
        }

        override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate): List<NamedAmount> {
            calls += "counterparty"
            return emptyList()
        }

        override suspend fun expensesByTag(start: LocalDate, end: LocalDate): List<NamedAmount> {
            calls += "tag"
            return emptyList()
        }

        override suspend fun incomeByRevenue(start: LocalDate, end: LocalDate): List<NamedAmount> {
            calls += "revenue"
            return emptyList()
        }

        override suspend fun exportTransactionsCsv(start: LocalDate, end: LocalDate, target: File) {
            calls += "export ${target.name}"
        }
    }
}
