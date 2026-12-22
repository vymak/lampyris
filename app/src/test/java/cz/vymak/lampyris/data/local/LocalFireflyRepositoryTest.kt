package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.DemoLedger
import cz.vymak.lampyris.data.demo.DemoSeed
import cz.vymak.lampyris.data.demo.PiggyEvent
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** The offline mode: what is written survives a restart, what fails changes nothing, and nothing is lost silently. */
class LocalFireflyRepositoryTest {

    private val zone = ZoneId.of("Europe/Prague")
    private val clock = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), zone)
    private val today = LocalDate.of(2026, 12, 20)
    private val monthStart = today.withDayOfMonth(1)
    private val store = MemoryStore()

    @TempDir
    lateinit var directory: File

    private val files by lazy { LocalFiles(File(directory, "files")) }
    private lateinit var repository: LocalFireflyRepository
    private lateinit var management: LocalManagementRepository
    private lateinit var attachments: LocalAttachmentRepository
    private lateinit var extras: DemoExtrasRepository

    @BeforeEach
    fun restart() {
        repository = LocalFireflyRepository(store, files, clock)
        management = LocalManagementRepository(repository)
        attachments = LocalAttachmentRepository(repository, clock)
        extras = DemoExtrasRepository(repository)
    }

    private suspend fun backup(password: String): Pair<ByteArray, LocalBackup> {
        val out = ByteArrayOutputStream()
        val backup = repository.exportBackup(out, password)
        return out.toByteArray() to backup
    }

    /** Another phone: its own store and files. */
    private fun otherPhone() = LocalFireflyRepository(MemoryStore(), LocalFiles(File(directory, "other")), clock)

    private fun testFile(content: ByteArray = ByteArray(200_000) { (it * 31).toByte() }, name: String = "uctenka.pdf") =
        File(directory, name).apply { writeBytes("%PDF".toByteArray() + content) }

    private fun storedFiles() = File(directory, "files").list().orEmpty().toList()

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
        val (file, backup) = backup("žluťoučký kůň")
        repository.createTransaction(expense(bank, "1")) // written while the file was being saved
        repository.markBackedUp(backup)
        assertEquals(LocalBackupStatus(clock.instant(), 1), repository.backupStatus.value)
        restart()
        repository.accounts(AccountListType.ALL)
        assertEquals(LocalBackupStatus(clock.instant(), 1), repository.backupStatus.value)

        val other = otherPhone()
        // The same password as another keyboard types it (letters and carons apart).
        other.restore(file.inputStream(), java.text.Normalizer.normalize("žluťoučký kůň", java.text.Normalizer.Form.NFD))
        assertEquals(saved, other.transaction(saved.id))
        assertMoney("749.50", other.account(bank.id).balance)
        assertEquals(LocalBackupStatus(clock.instant(), 0), other.backupStatus.value)
    }

    @Test
    fun `a bad backup or password changes nothing`() = runBlocking<Unit> {
        repository.create("CZK")
        account("Banka")
        val backup = backup("správné heslo").first
        account("Druhá")
        fun reasonOf(file: ByteArray, password: String) =
            assertThrows(BackupException::class.java) { runBlocking { repository.restore(file.inputStream(), password) } }.reason

        assertEquals(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, reasonOf(backup, "špatné heslo"))
        val damaged = backup.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        assertEquals(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, reasonOf(damaged, "správné heslo"))
        assertEquals(BackupException.Reason.DAMAGED, reasonOf(backup.copyOf(30), "správné heslo"))
        assertEquals(BackupException.Reason.NOT_A_BACKUP, reasonOf("něco jiného, dost dlouhého".toByteArray(), "správné heslo"))
        assertEquals(BackupException.Reason.TOO_NEW, reasonOf(backup.copyOf().also { it[16] = 9 }, "správné heslo"))
        store.failWrites = true
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { repository.restore(backup.inputStream(), "správné heslo") } }
        store.failWrites = false
        assertEquals(setOf("Banka", "Druhá"), repository.accounts(AccountListType.ASSET).map { it.name }.toSet())
    }

    @Test
    fun `nothing readable is stored and records cannot be swapped`() = runBlocking<Unit> {
        repository.create("CZK")
        repository.createTransaction(expense(account("Tajná banka"), "250"))
        val stored = store.rows.values.joinToString { String(it, Charsets.UTF_8) } +
            String(backup("dlouhé heslo").first, Charsets.UTF_8)
        for (secret in listOf("Tajná", "Nákup", "Obchod", "Jídlo", "250")) assertFalse(secret in stored, secret)

        val categories = store.rows.keys.first { it.kind == RecordKind.CATEGORY }
        store.rows[categories.copy(id = "99")] = store.rows.remove(categories)!!
        restart()
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { repository.tags() } }
    }

    /** The sample data has every kind of object in all its shapes: nothing may get lost on the way there and back. */
    @Test
    fun `every kind of object survives being stored`() {
        val sample = DemoSeed.create(today, zone)
        val journals = sample.groups.take(2).map { it.first.journalId }
        sample.links += TransactionLink(sample.nextId(DemoLedger.KIND_LINK), "2", journals[0], journals[1], "poznámka")
        sample.suppressedAutoLimits += "1|2026-11-01|2026-11-30"
        sample.piggyEvents += PiggyEvent(sample.piggyBanks.first().id, journals[0])
        sample.triggeredOccurrences[sample.recurrenceOfGroup.keys.first()] = LocalDate.of(2026, 12, 1)
        val records = LedgerRecords.all(sample)
        val again = LedgerRecords.ledgerOf(records)

        assertEquals(records.toSet(), LedgerRecords.all(again).toSet())
        for (kind in listOf(sample.budgets, sample.budgetLimits, sample.piggyBanks, sample.subscriptions, sample.ruleGroups, sample.rules, sample.recurrences)) {
            assertTrue(kind.isNotEmpty())
        }
        assertEquals(sample.recurrenceOfGroup, again.recurrenceOfGroup)
        assertEquals(sample.triggeredOccurrences, again.triggeredOccurrences)
        assertEquals(sample.suppressedAutoLimits, again.suppressedAutoLimits)
        assertEquals(sample.piggyEvents, again.piggyEvents)
        assertEquals(sample.rules, again.rules)
        fun limits(ledger: DemoLedger) = ledger.budgetLimits.map { listOf(it.id, it.budgetId, it.start, it.end, it.amount, it.automatic) }
        assertEquals(limits(sample), limits(again))
        assertTrue(sample.budgetLimits.all { it.automatic })
        // Budgets and subscriptions of transactions are stored by id and get their names back.
        fun names(ledger: DemoLedger) = ledger.groups.flatMap { it.splits }.map { Triple(it.journalId, it.budgetName, it.subscriptionName) }.toSet()
        assertEquals(names(sample), names(again))
    }

    @Test
    fun `data of the first version is read and gets the new version at once`() = runBlocking<Unit> {
        repository.create("CZK")
        account("Banka")
        fun version() = store.load().first { it.kind == RecordKind.META && it.id == "ledger" }
        store.apply(listOf(version().copy(json = """{"schema":1,"primaryCurrency":"CZK"}""")), listOf(RecordKey(RecordKind.META, "schedule")))
        restart()
        assertEquals(listOf("Banka"), repository.accounts(AccountListType.ASSET).map { it.name })
        assertTrue("\"schema\":2" in version().json)
        store.apply(listOf(version().copy(json = """{"schema":3,"primaryCurrency":"CZK"}""")), emptyList())
        restart()
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { repository.accounts(AccountListType.ASSET) } }
    }

    @Test
    fun `a backup of the first version can still be restored`() = runBlocking<Unit> {
        repository.create("CZK")
        account("Banka")
        val old = versionOneBackup(LedgerRecords.all(repository.readLedger { this }), "dlouhé heslo")
        val other = otherPhone()
        other.restore(old.inputStream(), "dlouhé heslo")
        assertEquals(listOf("Banka"), other.accounts(AccountListType.ASSET).map { it.name })
        assertThrows(BackupException::class.java) { runBlocking { other.restore(old.inputStream(), "jiné heslo") } }
    }

    /** Written the way version 1 of the app did. */
    private fun versionOneBackup(records: List<StoredRecord>, password: String): ByteArray {
        val content = buildJsonObject {
            putJsonArray("records") {
                for (record in records) addJsonObject { put("kind", record.kind); put("id", record.id); put("data", record.json) }
            }
        }.toString()
        val salt = ByteArray(16) { it.toByte() }
        val header = ByteBuffer.allocate(16 + 1 + 4 + 16 + 12).put("LAMPYRIS-BACKUP\n".toByteArray()).put(1).putInt(1_000).put(salt).put(ByteArray(12)).array()
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, 1_000, 256)).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(12)))
        cipher.updateAAD(header)
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(content.toByteArray()) } }.toByteArray()
        return header + cipher.doFinal(packed)
    }

    @Test
    fun `an attachment is stored encrypted and goes with its transaction`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(expense(account("Banka"), "250"))
        val file = testFile()
        val attachment = attachments.upload(saved.first.journalId, file, "účtenka.pdf", null)
        assertEquals("application/pdf", attachment.mime)
        assertTrue(repository.transaction(saved.id).first.hasAttachments)
        restart()
        assertEquals(listOf(attachment), attachments.transactionAttachments(saved.id))
        assertTrue(repository.transaction(saved.id).first.hasAttachments)
        val target = File(directory, "copy.pdf")
        attachments.download(attachment.id, target)
        assertArrayEquals(file.readBytes(), target.readBytes())
        val sealed = File(directory, "files/${storedFiles().single()}").readBytes()
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("%PDF"))

        // A copy of the transaction's second version keeps it, deleting the transaction takes the file along.
        repository.updateTransaction(saved.id, expense(repository.accounts(AccountListType.ASSET).single(), "300").let { draft ->
            draft.copy(splits = draft.splits.map { it.copy(journalId = saved.first.journalId) })
        })
        assertEquals(1, attachments.transactionAttachments(saved.id).size)
        repository.deleteTransaction(saved.id)
        assertTrue(storedFiles().isEmpty())
    }

    @Test
    fun `a deleted, failed or orphaned attachment leaves no file`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(expense(account("Banka"), "250"))
        val attachment = attachments.upload(saved.first.journalId, testFile(), "a.pdf", null)
        attachments.delete(attachment.id)
        assertFalse(repository.transaction(saved.id).first.hasAttachments)
        assertTrue(storedFiles().isEmpty())

        store.failWrites = true
        assertThrows(FireflyException.LocalData::class.java) {
            runBlocking { attachments.upload(saved.first.journalId, testFile(), "a.pdf", null) }
        }
        store.failWrites = false
        assertThrows(FireflyException.NotFound::class.java) { runBlocking { attachments.upload("999", testFile(), "a.pdf", null) } }
        assertTrue(storedFiles().isEmpty())

        // The app was killed after the file and before its record: the next start cleans up, but keeps what is used.
        attachments.upload(saved.first.journalId, testFile(), "a.pdf", null)
        files.store(testFile())
        assertEquals(2, storedFiles().size)
        LocalFireflyRepository(store, LocalFiles(File(directory, "files")), clock).accounts(AccountListType.ALL)
        assertEquals(1, storedFiles().size)
    }

    @Test
    fun `a backup carries the attachments, and a failed restore leaves everything as it was`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(expense(account("Banka"), "250"))
        val file = testFile()
        val attachment = attachments.upload(saved.first.journalId, file, "a.pdf", null)
        val missing = attachments.upload(saved.first.journalId, testFile(ByteArray(10), "b.pdf"), "b.pdf", null)
        val lost = repository.readLedger { attachments.first { it.attachment.id == missing.id }.file }
        File(directory, "files/$lost").delete()
        val (bytes, _) = backup("dlouhé heslo")

        val other = otherPhone()
        other.create("EUR")
        // Cut off after the attachments: found out only at the very end.
        assertThrows(BackupException::class.java) {
            runBlocking { other.restore(bytes.copyOf(bytes.size - 40).inputStream(), "dlouhé heslo") }
        }
        assertEquals("EUR", other.primaryCurrency().code)
        assertTrue(File(directory, "other").list().orEmpty().isEmpty())

        other.restore(bytes.inputStream(), "dlouhé heslo")
        val otherAttachments = LocalAttachmentRepository(other, clock)
        assertEquals(2, otherAttachments.transactionAttachments(saved.id).size)
        val target = File(directory, "copy.pdf")
        otherAttachments.download(attachment.id, target)
        assertArrayEquals(file.readBytes(), target.readBytes())
        val error = assertThrows(FireflyException.LocalData::class.java) { runBlocking { otherAttachments.download(missing.id, target) } }
        assertEquals(FireflyException.LocalData.Reason.FILE_UNREADABLE, error.reason)

        other.deleteAll()
        assertTrue(File(directory, "other").list().orEmpty().isEmpty())
    }

    @Test
    fun `links are stored and go with their transactions`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val first = repository.createTransaction(expense(bank, "10"))
        val second = repository.createTransaction(expense(bank, "20"))
        val link = extras.createLink("2", first.first.journalId, second.first.journalId, "vráceno")
        restart()
        assertEquals(listOf(link), extras.linksOfJournal(first.first.journalId))
        repository.deleteTransaction(second.id)
        restart()
        assertTrue(extras.linksOfJournal(first.first.journalId).isEmpty())
        assertTrue(store.rows.keys.none { it.kind == RecordKind.LINK })
    }

    @Test
    fun `a failing automatic run never closes the door to the data`() = runBlocking<Unit> {
        repository.create("CZK")
        account("Banka")
        // The cursor of the automatic run cannot be stored on the next day.
        repository = LocalFireflyRepository(store, files, Clock.offset(clock, java.time.Duration.ofDays(1)))
        store.failWrites = true
        assertEquals(listOf("Banka"), repository.accounts(AccountListType.ASSET).map { it.name })
        store.failWrites = false
        assertEquals(listOf("Banka"), repository.accounts(AccountListType.ASSET).map { it.name })
        assertEquals(1, repository.backupStatus.value?.changes)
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
        val size = backup("dlouhé heslo").first.size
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
