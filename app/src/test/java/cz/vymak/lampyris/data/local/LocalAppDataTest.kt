package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.Findings
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.RecentSearchItem
import cz.vymak.lampyris.domain.RecentSearchRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.TemplateRepository
import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import cz.vymak.lampyris.ui.history.unsupported
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Templates, limits and choices point to objects by ids that mean something only with their ledger. */
class LocalAppDataTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }

    /** The stores of one phone, keyed by the data source like the real ones. */
    private class Stores(mode: ConnectionMode = ConnectionMode.LOCAL) {
        val app = MutableStateFlow(AppSettings(connectionMode = mode, serverUrl = SERVER))
        val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
            override val settings = app
            override suspend fun setDefaultAccountId(id: String?) = app.update { it.copy(defaultAccountId = id) }
            override suspend fun setPlannedIncome(amount: BigDecimal?) = app.update { it.copy(plannedIncome = amount) }
        }
        private fun source() = app.value.dataSourceKey

        val storedTemplates = MutableStateFlow(emptyMap<String, List<TransactionTemplate>>())
        val templates = object : TemplateRepository {
            override val templates = storedTemplates.map { it[source()].orEmpty() }
            override suspend fun template(id: String) = templates.first().firstOrNull { it.id == id }
            override suspend fun add(template: TransactionTemplate): TemplateRepository.AddResult {
                val key = source() ?: return TemplateRepository.AddResult.NOT_CONNECTED
                storedTemplates.update { it + (key to it[key].orEmpty() + template) }
                return TemplateRepository.AddResult.ADDED
            }
            override suspend fun rename(id: String, name: String) = Unit
            override suspend fun delete(id: String) = Unit
            override suspend fun removeSource(sourceKey: String): List<String> {
                val removed = storedTemplates.value[sourceKey].orEmpty().map { it.id }
                storedTemplates.update { it - sourceKey }
                return removed
            }
        }

        val storedChoices = MutableStateFlow(emptyMap<String, InsightChoices>())
        var failChoices = false
        val choices = object : InsightPreferences {
            override val choices = storedChoices.map { it[source()] ?: InsightChoices() }
            override suspend fun update(transform: (InsightChoices) -> InsightChoices) {
                if (failChoices) throw java.io.IOException("disk full")
                val key = source() ?: return
                storedChoices.update { it + (key to transform(it[key] ?: InsightChoices())) }
            }
            override suspend fun removeSource(sourceKey: String) = storedChoices.update { it - sourceKey }
        }

        val notificationSettings = MutableStateFlow(NotificationSettings(prefs = NotificationPrefs(lowBalance = true)))
        val notifications = object : NotificationSettingsRepository {
            override val settings = notificationSettings
            override suspend fun updatePrefs(transform: (NotificationPrefs) -> NotificationPrefs) = Unit
            override suspend fun updateSource(sourceKey: String, transform: (SourceNotificationState) -> SourceNotificationState) =
                notificationSettings.update { it.copy(sources = it.sources + (sourceKey to transform(it.source(sourceKey)))) }
            override suspend fun removeSource(sourceKey: String) = notificationSettings.update { it.copy(sources = it.sources - sourceKey) }
            override suspend fun setLastEntryDate(date: LocalDate) = Unit
            override suspend fun setLastReminderDate(date: LocalDate) = Unit
        }

        val recent = mutableMapOf<String, List<RecentSearchItem>>()
        val searches = object : RecentSearchRepository {
            override suspend fun items() = recent[source()].orEmpty()
            override suspend fun remember(item: RecentSearchItem) = Unit
            override suspend fun removeSource(sourceKey: String) {
                recent.remove(sourceKey)
            }
        }
        val data = LocalAppData(settings, templates, choices, notifications, searches)
        val state get() = notificationSettings.value.source(LOCAL)

        suspend fun fill(number: Int) {
            templates.add(template("t$number", "Šablona $number", account = "$number", notes = "řádek\n\"uvozovky\""))
            templates.add(template("u$number", "Druhá $number", account = "$number"))
            choices.update {
                InsightChoices(setOf("nájem|$number"), setOf("$number"), goalMonths = number, Findings(day = LocalDate.EPOCH), setOf("dearer:$number"))
            }
            notifications.updateSource(LOCAL) {
                SourceNotificationState(
                    thresholds = mapOf("$number" to BigDecimal("${number}000.50")),
                    fired = mapOf("sub:$number:2026-12-20" to LocalDate.of(2026, 12, 20)),
                    lastCheck = Instant.EPOCH,
                    lastCheckOk = true,
                )
            }
            recent[LOCAL] = listOf(RecentSearchItem("account:$number", "Účet"))
            settings.setDefaultAccountId("$number")
            settings.setPlannedIncome(BigDecimal("${number}0000"))
        }
    }

    private suspend fun Stores.assertEmpty() {
        assertEquals(emptyList<TransactionTemplate>(), templates.templates.first())
        assertEquals(InsightChoices(), choices.choices.first())
        assertEquals(SourceNotificationState(), state)
        assertTrue(searches.items().isEmpty())
        assertEquals(null, app.value.defaultAccountId)
        assertEquals(null, app.value.plannedIncome)
    }

    /** The whole way: from the stores into a backup file, out of it on [target]'s phone and into its stores. */
    private suspend fun restoreInto(target: Stores, app: Map<String, String>): List<String> {
        phone.repository.create("CZK")
        val file = phone.backup(app = app)
        phone.repository.restore(file.inputStream(), TestPhone.PASSWORD)
        phone.restart() // the app was killed before it took the rest over
        phone.repository.tags()
        val gone = target.data.replace(checkNotNull(phone.repository.restoredAppData.value))
        phone.repository.restoredAppDataTaken()
        return gone
    }

    @Test
    fun `everything comes back on an empty phone`() = runBlocking<Unit> {
        val old = Stores().apply { fill(1) }
        val fresh = Stores()
        assertEquals(emptyList<String>(), restoreInto(fresh, old.data.export()))
        assertEquals(old.templates.templates.first(), fresh.templates.templates.first())
        assertEquals(listOf("t1", "u1"), fresh.templates.templates.first().map { it.id })
        // What was found is found again; what was closed stays closed.
        assertEquals(InsightChoices(setOf("nájem|1"), setOf("1"), 1, closedFindings = setOf("dearer:1")), fresh.choices.choices.first())
        assertEquals(mapOf("1" to BigDecimal("1000.50")), fresh.state.thresholds)
        assertEquals("1", fresh.app.value.defaultAccountId)
        assertEquals(BigDecimal("10000"), fresh.app.value.plannedIncome)
        // What was shown or searched belonged to the phone, not to the data.
        assertTrue(fresh.state.fired.isEmpty())
        assertEquals(null, fresh.state.lastCheck)
        assertTrue(fresh.searches.items().isEmpty())
    }

    @Test
    fun `nothing that points to the replaced data stays`() = runBlocking<Unit> {
        val backedUp = Stores().apply { fill(2) }
        val present = Stores().apply { fill(3) }
        present.storedTemplates.update { it + (SERVER to listOf(template("s", "Server", account = "3"))) }
        // Restored templates keep their pinned shortcuts, only the others are reported.
        assertEquals(listOf("t3", "u3"), restoreInto(present, backedUp.data.export()))
        assertEquals(listOf("2", "2"), present.templates.templates.first().map { it.assetAccountId })
        assertEquals(setOf("2"), present.state.thresholds.keys)
        assertTrue(present.state.fired.isEmpty())
        assertEquals("2", present.app.value.defaultAccountId)
        assertEquals(BigDecimal("20000"), present.app.value.plannedIncome)
        assertTrue(present.searches.items().isEmpty())
        // Other data sources and the switches of the notifications are not part of it.
        assertEquals(1, present.storedTemplates.value[SERVER]?.size)
        assertTrue(present.notificationSettings.value.prefs.lowBalance)
        assertEquals(emptyList<String>(), present.data.replace(backedUp.data.export()))
    }

    @Test
    fun `a backup without the app part clears it`() = runBlocking<Unit> {
        val present = Stores().apply { fill(1) }
        assertEquals(listOf("t1", "u1"), restoreInto(present, emptyMap()))
        present.assertEmpty()
    }

    @Test
    fun `what failed half way is finished by the next attempt`() = runBlocking<Unit> {
        val documents = Stores().apply { fill(2) }.data.export()
        val present = Stores().apply { fill(1); failChoices = true }
        assertThrows(java.io.IOException::class.java) { runBlocking { present.data.replace(documents) } }
        present.failChoices = false
        present.data.replace(documents)
        assertEquals(documents, present.data.export())
    }

    @Test
    fun `a damaged or unknown document never breaks a restore`() = runBlocking<Unit> {
        val present = Stores().apply { fill(1) }
        present.data.replace(
            mapOf(
                "template/0" to "{", "template/x" to "{}", "insight_choices" to "nic", "low_balance_limits" to "[1]",
                "planned_income" to "hodně", "default_account" to " ", "from_the_future" to "{}",
            ),
        )
        present.assertEmpty()
    }

    @Test
    fun `it holds only the known documents and only of the offline data`() = runBlocking<Unit> {
        val names = Stores().apply { fill(1) }.data.export().keys
        // No password of the mailbox, no AI key, no server: none of their stores is even known here.
        assertEquals(
            setOf("template/0", "template/1", "insight_choices", "low_balance_limits", "default_account", "planned_income"),
            names,
        )
        val server = Stores(ConnectionMode.SERVER)
        assertThrows(IllegalStateException::class.java) { runBlocking { server.data.export() } }
        assertThrows(IllegalStateException::class.java) { runBlocking { server.data.replace(emptyMap()) } }
    }

    @Test
    fun `nothing of it is readable in the backup file`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val file = String(phone.backup(app = Stores().apply { fill(1) }.data.export()), Charsets.UTF_8)
        assertFalse("Šablona" in file)
    }

    private companion object {
        const val LOCAL = AppSettings.LOCAL_SOURCE_KEY
        const val SERVER = "https://firefly.example.com"

        fun template(id: String, name: String, account: String, notes: String? = null) = TransactionTemplate(
            id = id, name = name, type = TransactionType.WITHDRAWAL, amount = BigDecimal("851.00"), currencyCode = "CZK",
            currencySymbol = "Kč", description = "Oběd", assetAccountId = account, assetAccountName = "Banka",
            otherAccountId = "9", otherAccountName = "Jídelna", categoryName = "Jídlo", budgetId = account, budgetName = "Jídlo",
            tags = listOf("doma"), notes = notes,
        )
    }
}
