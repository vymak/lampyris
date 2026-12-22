package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.ExtrasRepository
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
import java.time.LocalDate

/**
 * Sends every call to the server, to demo data or to the offline data by the current [ConnectionMode] (SERVER -> [remote],
 * DEMO -> [demo], LOCAL -> [local], NONE -> [FireflyException.NotConfigured]), like the other routing repositories. [changes] merges
 * the writes of both.
 */
class RoutingExtrasRepository(
    private val settings: SettingsRepository,
    private val remote: ExtrasRepository,
    private val demo: ExtrasRepository,
    private val local: ExtrasRepository,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : ExtrasRepository {

    override val changes: SharedFlow<Unit> = merge(remote.changes, demo.changes, local.changes).shareIn(scope, SharingStarted.Eagerly)

    private suspend fun route(): ExtrasRepository = when (settings.settings.first().connectionMode) {
        ConnectionMode.SERVER -> remote
        ConnectionMode.DEMO -> demo
        ConnectionMode.LOCAL -> local
        ConnectionMode.NONE -> throw FireflyException.NotConfigured()
    }

    override suspend fun linkTypes() = route().linkTypes()

    override suspend fun linksOfJournal(journalId: String) = route().linksOfJournal(journalId)

    override suspend fun groupOfJournal(journalId: String) = route().groupOfJournal(journalId)

    override suspend fun createLink(
        linkTypeId: String,
        inwardJournalId: String,
        outwardJournalId: String,
        notes: String?,
    ) = route().createLink(linkTypeId, inwardJournalId, outwardJournalId, notes)

    override suspend fun deleteLink(linkId: String) = route().deleteLink(linkId)

    override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate) =
        route().expensesByCounterparty(start, end)

    override suspend fun expensesByTag(start: LocalDate, end: LocalDate) = route().expensesByTag(start, end)

    override suspend fun incomeByRevenue(start: LocalDate, end: LocalDate) = route().incomeByRevenue(start, end)

    override suspend fun exportTransactionsCsv(start: LocalDate, end: LocalDate, target: File) =
        route().exportTransactionsCsv(start, end, target)
}
