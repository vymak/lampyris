package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The offline mode: what is written survives a restart, what fails changes nothing, and nothing is lost silently. */
class LocalFireflyRepositoryTest {

    private val zone = ZoneId.of("Europe/Prague")
    private val clock = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), zone)
    private val today = LocalDate.of(2026, 12, 20)
    private val monthStart = today.withDayOfMonth(1)
    private val store = MemoryStore()
    private var repository = LocalFireflyRepository(store, clock)
    private var management = LocalManagementRepository(repository)

    private fun restart() {
        repository = LocalFireflyRepository(store, clock)
        management = LocalManagementRepository(repository)
    }

    private suspend fun account(name: String, currency: String? = null, opening: String = "1000") = management.createAccount(
        AccountDraft(
            name = name,
            type = AccountType.ASSET,
            role = AccountRole.DEFAULT,
            currencyCode = currency,
            openingBalance = BigDecimal(opening),
            openingBalanceDate = LocalDate.of(2026, 1, 1),
        ),
    )

    private fun expense(from: Account, amount: String, category: String? = "Jídlo", day: LocalDate = today) = TransactionDraft(
        type = TransactionType.WITHDRAWAL,
        splits = listOf(
            SplitDraft(
                date = day.atTime(12, 0).atZone(zone).toOffsetDateTime(),
                amount = BigDecimal(amount),
                description = "Nákup",
                sourceId = from.id,
                destinationName = "Obchod",
                categoryName = category,
                tags = listOf("doma"),
                notes = "poznámka",
                externalId = "banka-1",
            ),
        ),
    )

    private fun assertMoney(expected: String, actual: BigDecimal?) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected, was $actual")

    @Test
    fun `everything written is there after a restart`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val saved = repository.createTransaction(expense(bank, "250.50"))
        restart()

        assertEquals(saved, repository.transaction(saved.id))
        assertMoney("749.50", repository.account(bank.id).balance)
        assertEquals("CZK", repository.primaryCurrency().code)
        assertEquals(listOf("Jídlo"), repository.categories(monthStart, today).map { it.name })
        assertEquals(listOf("doma"), repository.tags().map { it.name })
        assertMoney("-250.50", repository.summary(monthStart, today).spent.single().amount)
        // Ids go on after the stored ones, so no object replaces another.
        assertTrue(repository.createTransaction(expense(bank, "1")).id.toInt() > saved.id.toInt())
    }

    @Test
    fun `edits, renames and deletes are stored too`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val first = repository.createTransaction(expense(bank, "10"))
        val second = repository.createTransaction(expense(bank, "20"))
        val third = repository.createTransaction(expense(bank, "30"))
        repository.updateTransaction(first.id, expense(bank, "15", category = "Auto"))
        repository.deleteTransaction(second.id)
        repository.updateTransactions(listOf(third.id), BulkChange.SetCategory("Dárky"))
        management.updateAccount(bank.id, management.accountDraft(bank.id).copy(name = "Nová banka"))
        val food = repository.categories(monthStart, today).first { it.name == "Jídlo" }
        management.updateCategory(food.id, CategoryDraft(name = "Potraviny"))
        restart()

        assertMoney("955", repository.account(bank.id).balance)
        assertEquals("Auto", repository.transaction(first.id).first.categoryName)
        assertEquals("Dárky", repository.transaction(third.id).first.categoryName)
        assertEquals("Nová banka", repository.transaction(first.id).first.sourceName)
        assertThrows(FireflyException.NotFound::class.java) { runBlocking { repository.transaction(second.id) } }
        assertEquals(setOf("Auto", "Dárky", "Potraviny"), repository.categories(monthStart, today).map { it.name }.toSet())

        management.deleteAccount(bank.id)
        restart()
        assertTrue(repository.transactions(1).items.isEmpty())
        assertTrue(repository.accounts(AccountListType.ASSET).isEmpty())
    }

    @Test
    fun `a write that cannot be stored is reported and taken back`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        store.failWrites = true
        val error = assertThrows(FireflyException.LocalData::class.java) {
            runBlocking { repository.createTransaction(expense(bank, "250")) }
        }
        assertEquals(FireflyException.LocalData.Reason.NOT_SAVED, error.reason)
        assertTrue(repository.transactions(1).items.isEmpty())
        assertMoney("1000", repository.account(bank.id).balance)
        store.failWrites = false
        repository.createTransaction(expense(bank, "250"))
        assertMoney("750", repository.account(bank.id).balance)
    }

    @Test
    fun `a rejected write stores nothing`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val before = store.writes
        assertThrows(FireflyException.Validation::class.java) { runBlocking { repository.createTransaction(expense(bank, "0")) } }
        assertEquals(before, store.writes)
    }

    @Test
    fun `unreadable data is neither replaced nor deleted`() = runBlocking<Unit> {
        repository.create("CZK")
        account("Banka")
        val key = store.key
        store.key = RecordCipher.newKey()
        restart()
        val rows = store.rows.toMap()
        val error = assertThrows(FireflyException.LocalData::class.java) { runBlocking { repository.accounts(AccountListType.ALL) } }
        assertEquals(FireflyException.LocalData.Reason.UNREADABLE, error.reason)
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { account("Jiná") } }
        assertTrue(repository.hasData())
        assertEquals(rows, store.rows)
        store.key = key
        assertEquals(listOf("Banka"), repository.accounts(AccountListType.ASSET).map { it.name })
    }

    @Test
    fun `currencies without a rate are never added up`() = runBlocking<Unit> {
        repository.create("CZK")
        val crowns = account("Koruny")
        val euros = account("Eura", currency = "EUR")
        repository.createTransaction(expense(crowns, "100"))
        repository.createTransaction(expense(euros, "7"))

        assertNull(repository.account(euros.id).balanceInPrimary)
        assertEquals(
            listOf("CZK" to "100.00", "EUR" to "7.00"),
            repository.expensesByCategory(monthStart, today).map { it.currency.code to it.amount.toPlainString() },
        )
        val history = repository.incomeExpenseHistory(monthStart, today, ChartPeriod.MONTH)
        assertEquals(listOf("earned CZK", "spent CZK", "earned EUR", "spent EUR"), history.map { "${it.label} ${it.currency.code}" })
        assertMoney("100", history[1].points.single().value)
        assertMoney("7", history[3].points.single().value)

        // A transfer between them needs both amounts, and an account with transactions keeps its currency.
        val transfer = TransactionDraft(
            type = TransactionType.TRANSFER,
            splits = listOf(
                SplitDraft(
                    date = today.atTime(9, 0).atZone(zone).toOffsetDateTime(),
                    amount = BigDecimal("250"),
                    description = "Směna",
                    sourceId = crowns.id,
                    destinationId = euros.id,
                ),
            ),
        )
        assertThrows(FireflyException.Validation::class.java) { runBlocking { repository.createTransaction(transfer) } }
        val withRate = transfer.copy(splits = transfer.splits.map { it.copy(foreignAmount = BigDecimal("10"), foreignCurrencyCode = "EUR") })
        repository.createTransaction(withRate)
        assertMoney("650", repository.account(crowns.id).balance)
        assertMoney("1003", repository.account(euros.id).balance)
        val draft = management.accountDraft(euros.id).copy(currencyCode = "USD")
        assertThrows(FireflyException.Validation::class.java) { runBlocking { management.updateAccount(euros.id, draft) } }
    }

    @Test
    fun `a backup restores everything on another phone`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val saved = repository.createTransaction(expense(bank, "250.50"))
        assertEquals(LocalBackupStatus(null, 2), repository.backupStatus.value)
        val backup = repository.exportBackup("žluťoučký kůň")
        repository.createTransaction(expense(bank, "1")) // written while the file was being saved
        repository.markBackedUp(backup)
        assertEquals(LocalBackupStatus(clock.instant(), 1), repository.backupStatus.value)
        restart()
        repository.accounts(AccountListType.ALL)
        assertEquals(LocalBackupStatus(clock.instant(), 1), repository.backupStatus.value)

        val other = LocalFireflyRepository(MemoryStore(), clock)
        // The same password as another keyboard types it (letters and carons apart).
        other.restore(backup.bytes, java.text.Normalizer.normalize("žluťoučký kůň", java.text.Normalizer.Form.NFD))
        assertEquals(saved, other.transaction(saved.id))
        assertMoney("749.50", other.account(bank.id).balance)
        assertEquals(LocalBackupStatus(clock.instant(), 0), other.backupStatus.value)
    }

    @Test
    fun `a bad backup or password changes nothing`() = runBlocking<Unit> {
        repository.create("CZK")
        account("Banka")
        val backup = repository.exportBackup("správné heslo").bytes
        account("Druhá")
        fun reasonOf(file: ByteArray, password: String) =
            assertThrows(BackupException::class.java) { runBlocking { repository.restore(file, password) } }.reason

        assertEquals(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, reasonOf(backup, "špatné heslo"))
        val damaged = backup.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        assertEquals(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, reasonOf(damaged, "správné heslo"))
        assertEquals(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, reasonOf(backup.copyOf(30), "správné heslo"))
        assertEquals(BackupException.Reason.NOT_A_BACKUP, reasonOf("něco jiného, dost dlouhého".toByteArray(), "správné heslo"))
        assertEquals(BackupException.Reason.TOO_NEW, reasonOf(backup.copyOf().also { it[16] = 9 }, "správné heslo"))
        store.failWrites = true
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { repository.restore(backup, "správné heslo") } }
        store.failWrites = false
        assertEquals(setOf("Banka", "Druhá"), repository.accounts(AccountListType.ASSET).map { it.name }.toSet())
    }

    @Test
    fun `nothing readable is stored and records cannot be swapped`() = runBlocking<Unit> {
        repository.create("CZK")
        repository.createTransaction(expense(account("Tajná banka"), "250"))
        val stored = store.rows.values.joinToString { String(it, Charsets.UTF_8) } +
            String(repository.exportBackup("dlouhé heslo").bytes, Charsets.UTF_8)
        for (secret in listOf("Tajná", "Nákup", "Obchod", "Jídlo", "250")) assertFalse(secret in stored, secret)

        val categories = store.rows.keys.first { it.kind == RecordKind.CATEGORY }
        store.rows[categories.copy(id = "99")] = store.rows.remove(categories)!!
        restart()
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { repository.tags() } }
    }

    @Test
    fun `what only a server has is refused and the lists are empty`() = runBlocking<Unit> {
        repository.create("CZK")
        val error = assertThrows(FireflyException.LocalData::class.java) {
            runBlocking { management.createBudget(BudgetDraft(name = "Jídlo")) }
        }
        assertEquals(FireflyException.LocalData.Reason.NOT_AVAILABLE, error.reason)
        assertTrue(repository.budgets(monthStart, today).isEmpty())
        assertTrue(repository.summary(monthStart, today).leftToSpend.isEmpty())
        assertTrue(repository.subscriptions(monthStart, today).isEmpty())
        assertTrue(repository.piggyBanks().isEmpty())
        assertTrue(management.rules().isEmpty())
        assertTrue(management.recurrences().isEmpty())
    }

    @Test
    fun `cash stays one account after the language changed`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        fun cash() = expense(bank, "5").let { it.copy(splits = it.splits.map { split -> split.copy(destinationName = null) }) }
        repository.createTransaction(cash())
        XmlTexts.withLanguage(UiLanguage.EN) {
            runBlocking {
                repository.onLanguageChanged()
                repository.createTransaction(cash())
            }
        }
        assertEquals(1, repository.accounts(AccountListType.ALL).count { it.type == AccountType.CASH })
    }

    /** Ten years of a busy household: opening and writing must stay quick (generous limits for a slow machine). */
    @Test
    fun `stays quick with 15 000 transactions`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        repository.writeLedger { _ ->
            repeat(15_000) { createGroup(expense(bank, "${it % 900 + 1}", category = "K${it % 30}", day = today.minusDays(it / 4L))) }
        }
        restart()
        val opening = measure { repository.summary(monthStart, today) }
        val writing = measure { repeat(20) { repository.createTransaction(expense(bank, "1")) } } / 20
        val ids = repository.transactions(1).items.map { it.id }
        val bulk = measure { repository.updateTransactions(ids, BulkChange.SetCategory("Nová")) } / ids.size
        val size = repository.exportBackup("dlouhé heslo").bytes.size
        println("15 000 transactions: opened in $opening ms, a write $writing ms, a bulk edit $bulk ms, backup ${size / 1024} kB")
        assertTrue(opening < 10_000, "opening took $opening ms")
        assertTrue(writing < 500, "a write took $writing ms")
        assertTrue(bulk < 1_000, "a bulk edit took $bulk ms")
    }

    private suspend fun measure(block: suspend () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }
}
