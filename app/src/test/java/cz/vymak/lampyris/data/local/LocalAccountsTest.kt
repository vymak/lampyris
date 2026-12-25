package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.data.demo.LedgerFireflyRepository
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import cz.vymak.lampyris.statements.ImportContext
import cz.vymak.lampyris.statements.ImportPlan
import cz.vymak.lampyris.statements.StatementRow
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.dashboard.summaryData
import cz.vymak.lampyris.ui.reconcile.balanceAt
import cz.vymak.lampyris.ui.reconcile.reconcileRows
import cz.vymak.lampyris.ui.reconcile.reconcileSums
import cz.vymak.lampyris.ui.reconcile.unmarkedRows
import java.io.File
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Accounts of the offline mode: opening and virtual balances, liabilities, currencies, and when something was entered. */
class LocalAccountsTest {

    private val zone = ZoneId.of("Europe/Prague")
    private var clock = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), zone)
    private val today = LocalDate.of(2026, 12, 20)
    private val store = MemoryStore()

    @TempDir
    lateinit var directory: File

    private lateinit var repository: LocalFireflyRepository
    private lateinit var management: ManagementRepository
    private lateinit var extras: DemoExtrasRepository

    @BeforeEach
    fun restart() {
        repository = LocalFireflyRepository(store, LocalFiles(File(directory, "files")), clock)
        management = LocalManagementRepository(repository)
        extras = DemoExtrasRepository(repository)
    }

    private fun day(text: String): LocalDate = LocalDate.parse(text)

    private fun money(text: String) = BigDecimal(text)

    private fun assertMoney(expected: String, actual: BigDecimal?, message: String = "") =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "$message expected $expected, was $actual")

    private suspend fun account(
        name: String,
        currency: String? = null,
        opening: String? = null,
        since: String = "2026-12-01",
        virtual: String? = null,
    ) = management.createAccount(
        AccountDraft(
            name = name,
            type = AccountType.ASSET,
            role = AccountRole.DEFAULT,
            currencyCode = currency,
            openingBalance = opening?.let(::money),
            openingBalanceDate = opening?.let { day(since) },
            virtualBalance = virtual?.let(::money),
        ),
    )

    private suspend fun liability(
        name: String,
        opening: String? = null,
        direction: LiabilityDirection = LiabilityDirection.DEBIT,
        type: LiabilityType = LiabilityType.LOAN,
        currency: String? = null,
    ) = management.createAccount(
        AccountDraft(
            name = name,
            type = AccountType.LIABILITY,
            currencyCode = currency,
            openingBalance = opening?.let(::money),
            openingBalanceDate = opening?.let { day("2026-12-01") },
            liabilityType = type,
            liabilityDirection = direction,
        ),
    )

    private fun split(amount: String, on: LocalDate, description: String = "Platba") =
        SplitDraft(date = on.atTime(12, 0).atZone(zone).toOffsetDateTime(), amount = money(amount), description = description)

    private suspend fun save(type: TransactionType, split: SplitDraft) =
        repository.createTransaction(TransactionDraft(type = type, splits = listOf(split)))

    private suspend fun pay(
        from: Account,
        amount: String,
        on: LocalDate = today,
        to: String? = "Obchod",
        foreign: Pair<String, String>? = null,
        category: String? = null,
        budgetId: String? = null,
    ) = save(
        TransactionType.WITHDRAWAL,
        split(amount, on).copy(
            sourceId = from.id,
            destinationName = to,
            foreignAmount = foreign?.let { money(it.first) },
            foreignCurrencyCode = foreign?.second,
            categoryName = category,
            budgetId = budgetId,
        ),
    )

    private suspend fun move(type: TransactionType, from: Account, to: Account, amount: String = "100") =
        save(type, split(amount, today).copy(sourceId = from.id, destinationId = to.id))

    private fun invalid(block: suspend () -> Unit): Map<String, List<String>> =
        assertThrows(FireflyException.Validation::class.java) { runBlocking { block() } }.fieldErrors

    private suspend fun list(account: Account) = repository.accountTransactions(account.id, 1).items

    private suspend fun openingOf(account: Account): TransactionGroup? =
        list(account).singleOrNull { it.type == TransactionType.OPENING_BALANCE }

    private suspend fun balance(account: Account) = repository.account(account.id).balance

    private suspend fun byName(name: String, type: AccountListType = AccountListType.ALL) =
        repository.accounts(type).single { it.name == name }

    private suspend fun edit(account: Account, change: (AccountDraft) -> AccountDraft) =
        management.updateAccount(account.id, change(management.accountDraft(account.id)))

    /** The rule engine: one rule of the kind the editor makes, applied to the whole December. */
    private suspend fun rule(trigger: RuleTrigger, action: RuleAction): String {
        val group = management.ruleGroups().firstOrNull() ?: management.createRuleGroup(RuleGroupDraft(title = "Pravidla"))
        val number = management.rules().size + 1
        return management.createRule(
            RuleDraft(groupId = group.id, title = "Pravidlo $number", triggers = listOf(trigger), actions = listOf(action)),
        ).id
    }

    private suspend fun matches(type: String, value: String, prohibited: Boolean = false): Set<String> {
        val id = rule(RuleTrigger(type = type, value = value, prohibited = prohibited), RuleAction(type = "add_tag", value = "x"))
        return management.testRule(id, day("2026-01-01"), day("2027-12-31")).map { it.id }.toSet()
    }

    // ---- Opening balance ----

    @Test
    fun `an opening balance is a transaction of its account and of nothing else`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "50000")
        assertMoney("50000", bank.balance)
        assertEquals(day("2026-12-01"), bank.lastActivity?.toLocalDate())
        restart()

        val opening = list(bank).single()
        assertEquals(TransactionType.OPENING_BALANCE, opening.type)
        assertEquals(day("2026-12-01"), opening.date.toLocalDate())
        assertMoney("50000", opening.first.amount)
        assertEquals(bank.id, opening.first.destinationId)
        assertEquals("Initial balance account", opening.first.sourceType)
        assertTrue(opening.first.sourceName!!.contains("Banka"))
        assertFalse(opening.first.reconciled)

        // Listed for the account and found by the search, but in no list, sum or suggestion of payments.
        for (type in TransactionListType.entries) assertTrue(repository.transactions(1, type).items.isEmpty(), type.name)
        assertEquals(listOf(opening.id), repository.searchTransactions("Banka", 1).items.map { it.id })
        val summary = repository.summary(day("2026-12-01"), day("2026-12-31"))
        assertMoney("0", summary.earned.single().amount)
        assertMoney("0", summary.spent.single().amount)
        assertMoney("50000", summary.netWorth.single().amount)
        val history = repository.incomeExpenseHistory(day("2026-12-01"), day("2026-12-31"), ChartPeriod.MONTH)
        assertTrue(history.all { line -> line.points.all { it.value.signum() == 0 } })
        assertEquals(listOf("Banka"), repository.accounts(AccountListType.ALL).map { it.name })
        assertEquals(listOf("Banka"), repository.autocompleteAccounts("", emptyList()).map { it.name })
        assertTrue(repository.autocompleteDescriptions("").isEmpty())

        assertMoney("0", repository.balanceAt(bank.id, day("2026-11-30")))
        assertMoney("50000", repository.balanceAt(bank.id, day("2026-12-01")))
    }

    @Test
    fun `a category or a tag on an opening balance makes it no income`() = runBlocking<Unit> {
        repository.create("CZK")
        val opening = checkNotNull(openingOf(account("Banka", opening = "50000")))
        repository.updateTransactions(listOf(opening.id), BulkChange.SetCategory("Start"))
        repository.updateTransactions(listOf(opening.id), BulkChange.AddTags(listOf("start")))
        restart()
        assertEquals("Start", repository.transaction(opening.id).first.categoryName)
        val category = repository.categories(day("2026-12-01"), today).single()
        assertTrue(category.earned.isEmpty() && category.spent.isEmpty())
        assertTrue(repository.categoryTransactions(category.id, 1, day("2026-12-01"), today).items.isEmpty())
        assertTrue(management.tagTransactions(repository.tags().single().id, 1).items.isEmpty())
    }

    @Test
    fun `the first statement of an account reconciles without a correction`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "50000")
        pay(bank, "2000", on = day("2026-12-10"))
        val period = Period(day("2026-12-01"), day("2026-12-31"))
        val before = checkNotNull(repository.balanceAt(bank.id, day("2026-11-30")))
        val rows = reconcileRows(list(bank), bank, period)
        val sums = reconcileSums(rows, emptyMap(), opening = money("0"), closing = money("48000"), storedBefore = before)
        assertTrue(sums.fits)
        assertFalse(sums.hasGap)

        val unmarked = unmarkedRows(rows, emptyMap())
        assertEquals(2, unmarked.size)
        repository.updateTransactions(
            unmarked.map { it.groupId },
            BulkChange.SetReconciled(unmarked.map { it.journalId }.toSet(), reconciled = true),
        )
        restart()
        assertTrue(list(bank).all { it.first.reconciled })

        // Editing the account's name or its opening balance keeps the mark, as on the server.
        edit(bank) { it.copy(name = "Nová banka") }
        edit(bank) { it.copy(openingBalance = money("50500")) }
        restart()
        val opening = checkNotNull(openingOf(bank))
        assertTrue(opening.first.reconciled)
        assertMoney("50500", opening.first.amount)
        assertEquals("Nová banka", opening.first.destinationName)
        assertTrue(opening.first.sourceName!!.contains("Nová banka"))
        assertTrue(opening.first.description.contains("Nová banka"))
    }

    @Test
    fun `the direction of a liability gives its opening balance the sign`() = runBlocking<Unit> {
        repository.create("CZK")
        val debt = liability("Půjčka", opening = "1000")
        val claim = liability("Dluží mi soused", opening = "300", direction = LiabilityDirection.CREDIT)
        assertMoney("-1000", debt.balance)
        assertMoney("300", claim.balance)
        assertEquals(debt.id, checkNotNull(openingOf(debt)).first.sourceId)
        assertEquals(claim.id, checkNotNull(openingOf(claim)).first.destinationId)
        assertMoney("1000", management.accountDraft(debt.id).openingBalance)

        val id = checkNotNull(openingOf(debt)).id
        edit(debt) { it.copy(liabilityDirection = LiabilityDirection.CREDIT) }
        restart()
        assertMoney("1000", balance(debt))
        assertEquals(id, openingOf(debt)?.id)
    }

    @Test
    fun `the account editor changes, moves and removes the same transaction`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "50000")
        val first = checkNotNull(openingOf(bank))
        val unchanged = store.writes
        edit(bank) { it }
        assertEquals(unchanged, store.writes, "saving an unchanged account writes nothing")

        edit(bank) { it.copy(openingBalance = money("-1200.50"), openingBalanceDate = day("2026-11-15")) }
        restart()
        val second = checkNotNull(openingOf(bank))
        assertEquals(first.id to first.first.journalId, second.id to second.first.journalId)
        assertEquals(day("2026-11-15"), second.date.toLocalDate())
        assertEquals(bank.id, second.first.sourceId)
        assertMoney("-1200.50", balance(bank))
        assertMoney("-1200.50", management.accountDraft(bank.id).openingBalance)

        edit(bank) { it.copy(openingBalance = null, openingBalanceDate = null) }
        restart()
        assertTrue(list(bank).isEmpty())
        assertMoney("0", balance(bank))
        assertNull(management.accountDraft(bank.id).openingBalance)
        assertNull(management.accountDraft(bank.id).openingBalanceDate)
        assertEquals(1, store.rows.keys.count { it.kind == RecordKind.ACCOUNT }, "the hidden account is gone too")
    }

    @Test
    fun `an opening balance can be edited and deleted like any other transaction`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "50000")
        val opening = checkNotNull(openingOf(bank))
        fun draft(amount: String, type: TransactionType = TransactionType.OPENING_BALANCE) = TransactionDraft(
            type = type,
            splits = listOf(
                split(amount, day("2026-12-02"), "Převod z papíru").copy(
                    journalId = opening.first.journalId, sourceId = bank.id, categoryName = "Start", tags = listOf("start"), notes = "p.",
                ),
            ),
        )
        assertTrue("transactions.0.amount" in invalid { repository.updateTransaction(opening.id, draft("0")) })
        assertTrue("transactions.0.type" in invalid { repository.updateTransaction(opening.id, draft("1", TransactionType.DEPOSIT)) })
        assertTrue("transactions.0.type" in invalid { repository.createTransaction(draft("1")) })
        repository.updateTransaction(opening.id, draft("60000"))
        restart()
        val edited = repository.transaction(opening.id).first
        assertEquals(opening.first.journalId, edited.journalId)
        assertEquals("Převod z papíru", edited.description)
        assertEquals(opening.first.sourceId to bank.id, edited.sourceId to edited.destinationId, "its accounts stay")
        assertEquals(listOf("start"), edited.tags)
        assertMoney("60000", management.accountDraft(bank.id).openingBalance)
        assertEquals(day("2026-12-02"), management.accountDraft(bank.id).openingBalanceDate)
        edit(bank) { it.copy(name = "Jiná banka") }
        assertEquals("Převod z papíru", repository.transaction(opening.id).first.description, "the user's own text stays")

        repository.deleteTransaction(opening.id)
        restart()
        assertMoney("0", balance(bank))
        assertNull(management.accountDraft(bank.id).openingBalance)
    }

    @Test
    fun `a bulk delete and a rule take the opening balance off for good`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "100")
        val other = account("Jiná", opening = "200")
        repository.deleteTransactions(listOf(checkNotNull(openingOf(bank)).id))
        val rule = rule(RuleTrigger("transaction_type", "opening balance"), RuleAction(type = "delete_transaction", value = ""))
        management.applyRule(rule, day("2026-12-01"), today)
        repeat(2) {
            restart()
            for (account in listOf(bank, other)) {
                assertMoney("0", balance(account))
                assertNull(management.accountDraft(account.id).openingBalance)
                assertTrue(list(account).isEmpty())
            }
        }
        assertEquals(2, store.rows.keys.count { it.kind == RecordKind.ACCOUNT })
    }

    @Test
    fun `deleting an account takes its opening balance along`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "100")
        assertEquals(1, repository.accountTransactions(bank.id, 1).total)
        management.deleteAccount(bank.id)
        restart()
        assertTrue(repository.accounts(AccountListType.ALL).isEmpty())
        val left = store.rows.keys.map { it.kind }
        for (kind in listOf(RecordKind.ACCOUNT, RecordKind.TRANSACTION, RecordKind.TRANSACTION_TIMES)) assertFalse(kind in left, kind)
    }

    @Test
    fun `the hidden account of an opening balance can be edited and deleted without harm`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "100")
        val hidden = repository.account(checkNotNull(openingOf(bank)?.first?.sourceId))
        assertEquals(AccountType.INITIAL_BALANCE, hidden.type)
        edit(hidden) { it.copy(name = "Papírový sešit") }
        restart()
        assertEquals("Banka" to "Papírový sešit", openingOf(bank)?.first?.run { destinationName to sourceName })
        assertEquals("Banka", repository.account(bank.id).name)
        assertMoney("100", balance(bank))
        management.deleteAccount(hidden.id)
        restart()
        assertMoney("0", balance(bank))
        assertNull(management.accountDraft(bank.id).openingBalance)
    }

    @Test
    fun `the export has the opening balance once`() = runBlocking<Unit> {
        repository.create("CZK")
        account("Banka", opening = "-1200.50")
        liability("Půjčka", opening = "300")
        val file = File(directory, "export.csv")
        extras.exportTransactionsCsv(day("2026-12-01"), today, file)
        val rows = file.readLines().drop(1)
        assertEquals(2, rows.size)
        assertTrue(rows.all { "Opening balance" in it })
        assertTrue(rows.any { "-1200.50" in it }, "taken from an asset account: negative")
        assertTrue(rows.any { "300.00" in it && "-300.00" !in it })
    }

    // ---- Data of the first offline version ----

    private fun firstVersion() = listOf(
        StoredRecord("meta", "ledger", """{"schema":1,"primaryCurrency":"CZK"}"""),
        StoredRecord("meta", "ids", """{"account":4,"transaction_group":1,"transaction_journal":1}"""),
        StoredRecord("meta", "backup", """{"changes":3}"""),
        StoredRecord(
            "account", "1",
            """{"name":"Banka","type":"ASSET","currency":"CZK","role":"defaultAsset","openingBalance":"50000.00","openingBalanceDate":"2026-12-01","order":1}""",
        ),
        StoredRecord(
            "account", "2",
            """{"name":"Půjčka","type":"LIABILITY","currency":"CZK","openingBalance":"-900.00","openingBalanceDate":"2026-12-05","liabilityType":"loan","liabilityDirection":"debit","order":1}""",
        ),
        StoredRecord("account", "3", """{"name":"Obchod","type":"EXPENSE","currency":"EUR","openingBalance":"0.00"}"""),
        StoredRecord("account", "4", """{"name":"Bez začátku","type":"ASSET","currency":"EUR","role":"defaultAsset","openingBalance":"0.00","order":2}"""),
        StoredRecord(
            "transaction", "1",
            """{"splits":[{"journalId":"1","type":"WITHDRAWAL","date":"2026-12-10T12:00+01:00","amount":"2000.00","currency":"CZK","description":"Nákup","sourceId":"1","destinationId":"3"}]}""",
        ),
    )

    @Test
    fun `the first version's opening balances become transactions once`() = runBlocking<Unit> {
        store.replaceAll(firstVersion())
        val bank = repository.account("1")
        assertMoney("48000", bank.balance)
        assertMoney("-900", repository.account("2").balance)
        assertMoney("2000", repository.account("3").balance, "a payee counts in the main currency")
        assertEquals("CZK", repository.account("3").currency.code)
        assertEquals("EUR", repository.account("4").currency.code, "an own account keeps its currency")
        val opening = checkNotNull(openingOf(bank))
        assertEquals(day("2026-12-01"), opening.date.toLocalDate())
        assertMoney("0", repository.balanceAt("1", day("2026-11-30")))
        assertEquals(3, repository.backupStatus.value?.changes, "the app's own change is no reason for a backup")
        assertEquals(1, store.writes)
        assertTrue(store.load().first { it.kind == RecordKind.ACCOUNT && it.id == "1" }.json.contains("\"openingBalanceDate\"").not())

        val attachments = LocalAttachmentRepository(repository, clock)
        val file = File(directory, "vypis.pdf").apply { writeText("%PDF obsah") }
        attachments.upload(opening.first.journalId, file, "vypis.pdf", null)
        val writes = store.writes
        restart()
        assertEquals(opening.id to opening.first.journalId, openingOf(bank)?.let { it.id to it.first.journalId })
        assertMoney("48000", balance(bank))
        assertEquals(writes, store.writes, "the second start has nothing to change")
        assertEquals(1, LocalAttachmentRepository(repository, clock).transactionAttachments(opening.id).size)
        assertMoney("50000", management.accountDraft("1").openingBalance)
        assertMoney("900", management.accountDraft("2").openingBalance)
    }

    @Test
    fun `the first version's data works also while its change cannot be stored`() = runBlocking<Unit> {
        store.replaceAll(firstVersion())
        store.failWrites = true
        assertMoney("48000", repository.account("1").balance)
        assertMoney("50000", management.accountDraft("1").openingBalance)
        store.failWrites = false
        // The next attempt is minutes away; an edit meanwhile already writes the transaction and counts nothing twice.
        val bank = edit(repository.account("1")) { it.copy(openingBalance = money("51000")) }
        assertMoney("49000", bank.balance)
        restart()
        assertMoney("49000", balance(bank))
        assertMoney("51000", openingOf(bank)?.first?.amount)
        assertMoney("-900", repository.account("2").balance)
    }

    @Test
    fun `a backup of the first version gets its transactions after the restore`() = runBlocking<Unit> {
        repository.create("EUR")
        val out = java.io.ByteArrayOutputStream()
        val old = MemoryStore().apply { replaceAll(firstVersion()) }
        // Exported before the first read, so the backup holds the old shapes.
        LocalFireflyRepository(old, LocalFiles(File(directory, "old")), clock).exportBackup(out, "dlouhé heslo")
        repository.restore(out.toByteArray().inputStream(), "dlouhé heslo")
        assertMoney("48000", repository.account("1").balance)
        val id = checkNotNull(openingOf(repository.account("1"))).id
        restart()
        assertEquals(id, openingOf(repository.account("1"))?.id)
    }

    @Test
    fun `the demo's own accounts keep their balance before all history`() = runBlocking<Unit> {
        val demo = DemoFireflyRepository(clock, latencyMs = 0)
        val demoManagement = DemoManagementRepository(demo)
        val checking = demo.account("1")
        assertTrue(demo.allOf("1").none { it.type == TransactionType.OPENING_BALANCE })
        demoManagement.updateAccount("1", demoManagement.accountDraft("1").copy(notes = "x"))
        assertTrue(demo.allOf("1").none { it.type == TransactionType.OPENING_BALANCE })
        assertMoney(checking.balance.toPlainString(), demo.account("1").balance)
        // A new amount for it makes it an ordinary opening balance with a date.
        demoManagement.updateAccount("1", demoManagement.accountDraft("1").copy(openingBalance = money("1"), openingBalanceDate = day("2026-08-01")))
        assertEquals(1, demo.allOf("1").count { it.type == TransactionType.OPENING_BALANCE })
        assertMoney((checking.balance - money("38450") + money("1")).toPlainString(), demo.account("1").balance)
    }

    private suspend fun LedgerFireflyRepository.allOf(accountId: String): List<TransactionGroup> {
        val pages = accountTransactions(accountId, 1).totalPages
        return (1..pages).flatMap { accountTransactions(accountId, it).items }
    }

    // ---- Virtual balance ----

    @Test
    fun `a virtual balance counts into every balance but the net worth`() = runBlocking<Unit> {
        repository.create("CZK")
        val card = account("Karta", opening = "1000", virtual = "50000")
        restart()
        val stored = repository.account(card.id)
        assertMoney("51000", stored.balance)
        assertMoney("50000", stored.virtualBalance)
        assertMoney("51000", repository.accounts(AccountListType.ASSET).single().balance)
        val history = repository.accountBalanceHistory(day("2026-11-29"), today, ChartPeriod.DAY, listOf(card.id)).single()
        for (point in history.points) assertMoney(if (point.date < day("2026-12-01")) "50000" else "51000", point.value, "${point.date}")
        assertMoney("1000", repository.summary(day("2026-12-01"), today).netWorth.single().amount)

        // The bank does not know it: a statement fits after taking it off, as the reconciliation does.
        val period = Period(day("2026-12-01"), day("2026-12-31"))
        val before = checkNotNull(repository.balanceAt(card.id, day("2026-11-30"))) - stored.virtualBalance
        val rows = reconcileRows(list(card), stored, period)
        assertTrue(reconcileSums(rows, emptyMap(), money("0"), money("1000"), before).run { fits && !hasGap })

        // Free money for piggy banks includes it.
        val piggy = management.createPiggyBank(PiggyBankDraft(name = "Kolo", accountIds = listOf(card.id), targetAmount = null))
        repository.changePiggyBankAmount(piggy.id, card.id, money("51000"))
        assertThrows(FireflyException.Validation::class.java) {
            runBlocking { repository.changePiggyBankAmount(piggy.id, card.id, money("1")) }
        }

        edit(card) { it.copy(virtualBalance = null) }
        restart()
        assertMoney("1000", balance(card))
        assertMoney("0", repository.account(card.id).virtualBalance)
    }

    // ---- Which accounts go together ----

    @Test
    fun `money moves between liabilities as a transfer and only as a transfer`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "1000")
        val loan = liability("Půjčka", opening = "1000")
        val debt = liability("Dluh", opening = "500", type = LiabilityType.DEBT)
        val moved = move(TransactionType.TRANSFER, loan, debt)
        restart()
        assertEquals("Loan" to "Debt", repository.transaction(moved.id).first.run { sourceType to destinationType })
        assertMoney("-1100", balance(loan))
        assertMoney("-400", balance(debt))
        val summary = repository.summary(day("2026-12-01"), today)
        assertMoney("0", summary.earned.single().amount)
        assertMoney("0", summary.spent.single().amount)

        val field = "transactions.0.destination_id"
        for ((type, from, to) in listOf(
            Triple(TransactionType.TRANSFER, bank, loan),
            Triple(TransactionType.TRANSFER, loan, bank),
            Triple(TransactionType.WITHDRAWAL, loan, debt),
            Triple(TransactionType.DEPOSIT, loan, debt),
        )) {
            assertEquals(setOf(field), invalid { move(type, from, to) }.keys, "$type ${from.name} -> ${to.name}")
        }
        move(TransactionType.WITHDRAWAL, bank, loan, "100")
        move(TransactionType.DEPOSIT, loan, bank, "30")
        assertMoney("930", balance(bank))
        assertMoney("-1030", balance(loan))
    }

    @Test
    fun `a name is looked up among the accounts that go with the other side`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val loan = liability("Půjčka")
        liability("Pojišťovna")
        // From an asset account the liability of that name is paid off, from a liability it cannot be: a payee is made.
        val paidOff = pay(bank, "10", to = "Pojišťovna")
        assertEquals("Loan", paidOff.first.destinationType)
        val spent = pay(loan, "10", to = "Pojišťovna")
        assertEquals("Expense account", spent.first.destinationType)
        val borrowed = save(TransactionType.DEPOSIT, split("5", today).copy(sourceName = "Pojišťovna", destinationId = loan.id))
        assertEquals("Revenue account", borrowed.first.sourceType)
        val transfer = invalid {
            save(TransactionType.TRANSFER, split("5", today).copy(sourceId = bank.id, destinationName = "Půjčka"))
        }
        assertEquals(setOf("transactions.0.destination_id"), transfer.keys)
        val moved = save(TransactionType.TRANSFER, split("5", today).copy(sourceName = "Pojišťovna", destinationId = loan.id))
        assertEquals("Loan", moved.first.sourceType)
    }

    @Test
    fun `every pair a recurrence accepts can be created`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val other = account("Druhá")
        val loan = liability("Půjčka")
        val debt = liability("Dluh", type = LiabilityType.DEBT)
        pay(bank, "1", to = "Obchod")
        pay(bank, "1", to = null)
        save(TransactionType.DEPOSIT, split("1", today).copy(sourceName = "Práce", destinationId = bank.id))
        val accounts = listOf(bank, other, loan, debt) + byName("Obchod") + byName("Práce") +
            repository.accounts(AccountListType.ALL).single { it.type == AccountType.CASH }
        var accepted = 0
        for (type in listOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)) {
            for (source in accounts) for (destination in accounts) {
                val recurrence = try {
                    management.createRecurrence(
                        RecurrenceDraft(
                            type = type, title = "$type ${source.id} ${destination.id}", firstDate = today,
                            repetitionType = RepetitionType.MONTHLY, repetitionMoment = "20", amount = money("7"),
                            transactionDescription = "Splátka", sourceId = source.id, destinationId = destination.id,
                        ),
                    )
                } catch (_: FireflyException.Validation) {
                    continue
                }
                accepted++
                val created = management.triggerRecurrence(recurrence.id, today).single().first
                assertEquals(source.id to destination.id, created.sourceId to created.destinationId, recurrence.title)
            }
        }
        // Withdrawals 2×(shop, loan, debt, cash) + 2×(shop, cash), deposits 2×(work, cash)×(4 own) + ..., transfers 2 + 2.
        assertEquals(12 + 12 + 4, accepted)
    }

    @Test
    fun `another kind of liability shows in its transactions at once`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val loan = liability("Půjčka", opening = "1000")
        val paid = move(TransactionType.WITHDRAWAL, bank, loan)
        val borrowed = move(TransactionType.DEPOSIT, loan, bank)
        edit(loan) { it.copy(liabilityType = LiabilityType.MORTGAGE) }
        repeat(2) {
            assertEquals("Mortgage", repository.transaction(paid.id).first.destinationType)
            assertEquals("Mortgage", repository.transaction(borrowed.id).first.sourceType)
            restart()
        }
    }

    // ---- Balance history ----

    @Test
    fun `a balance history begins with the balance of its first day`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "1000")
        pay(bank, "100", on = day("2026-12-14"))
        pay(bank, "10", on = day("2026-12-20"))
        suspend fun points(from: String, to: String, period: ChartPeriod) =
            repository.accountBalanceHistory(day(from), day(to), period, listOf(bank.id)).single().points
                .map { "${it.date} ${it.value.toPlainString()}" }

        assertEquals(listOf("2026-12-14 900.00", "2026-12-31 890.00"), points("2026-12-14", "2026-12-31", ChartPeriod.MONTH))
        val weeks = points("2026-06-23", "2026-12-20", ChartPeriod.WEEK)
        assertEquals("2026-06-23 0.00", weeks.first())
        assertEquals("2026-12-20 890.00", weeks.last())
        assertTrue("2026-12-15 900.00" in weeks)
        assertEquals(listOf("2026-12-20 890.00"), points("2026-12-20", "2026-12-20", ChartPeriod.MONTH))
        assertEquals(
            listOf("2027-01-31", "2027-02-28", "2027-03-28", "2027-04-05"),
            points("2027-01-31", "2027-04-05", ChartPeriod.MONTH).map { it.take(10) },
        )
    }

    // ---- Currencies ----

    @Test
    fun `payees, payers and cash count in the main currency`() = runBlocking<Unit> {
        repository.create("CZK")
        val euros = account("Eura", currency = "EUR")
        val crowns = account("Koruny")
        pay(euros, "4", to = "Obchod")
        pay(crowns, "100", to = "Obchod")
        restart()
        assertEquals("CZK", byName("Obchod").currency.code)
        assertMoney("100", byName("Obchod").balance)
        pay(euros, "10", to = "Obchod", foreign = "250" to "CZK")
        assertMoney("350", byName("Obchod").balance)
        pay(euros, "20", to = null)
        save(TransactionType.DEPOSIT, split("5", today).copy(sourceName = "Práce", destinationId = euros.id))
        for (account in repository.accounts(AccountListType.ALL).filter { it.type == AccountType.CASH || it.name == "Práce" }) {
            assertEquals("CZK", account.currency.code, account.name)
        }
    }

    @Test
    fun `a month only in another currency is not shown as zero`() = runBlocking<Unit> {
        repository.create("CZK")
        val euros = account("Eura", currency = "EUR")
        pay(euros, "120")
        management.createSubscription(
            SubscriptionDraft(
                name = "Hudba", amountMin = money("12"), amountMax = money("12"), date = day("2026-12-28"),
                repeatFrequency = RepeatFrequency.MONTHLY, currencyCode = "EUR",
            ),
        )
        suspend fun december() = repository.summary(day("2026-12-01"), day("2026-12-31"))
        val data = summaryData(december(), repository.primaryCurrency())
        assertEquals("EUR", data.spent?.currency?.code)
        assertMoney("120", data.spent?.amount)
        assertEquals("EUR", data.unpaidBills?.currency?.code)
        assertMoney("12", data.unpaidBills?.amount)
        assertEquals("CZK", data.earned?.currency?.code, "nothing at all is a zero in the main currency")
        assertEquals(listOf("CZK", "EUR"), data.netWorth.map { it.currency.code })

        // A sum that comes out at zero is there, unlike a currency nobody has used.
        val crowns = account("Koruny")
        pay(crowns, "100")
        save(TransactionType.DEPOSIT, split("100", today).copy(sourceName = "Práce", destinationId = crowns.id))
        assertEquals(listOf("CZK", "EUR"), december().balance.map { it.currency.code })
        assertMoney("0", december().balance.first().amount)
        assertMoney("100", summaryData(december(), repository.primaryCurrency()).spent?.amount)
    }

    @Test
    fun `the charts give the same sums as the summary`() = runBlocking<Unit> {
        repository.create("CZK")
        val euros = account("Eura", currency = "EUR")
        val budget = management.createBudget(cz.vymak.lampyris.domain.model.BudgetDraft(name = "Jídlo"))
        pay(euros, "10", foreign = "250" to "CZK", category = "Jídlo", budgetId = budget.id)
        val start = day("2026-12-01")
        fun euro(amount: String) = listOf("EUR $amount")
        assertEquals("EUR -10.00", repository.summary(start, today).spent.last().run { "${currency.code} $amount" })
        val spent = repository.incomeExpenseHistory(start, today, ChartPeriod.MONTH).filter { it.label == "spent" }
        assertEquals(euro("10.00"), spent.map { "${it.currency.code} ${it.points.single().value}" })
        assertEquals(euro("10.00"), repository.expensesByCategory(start, today).map { "${it.currency.code} ${it.amount}" })
        assertEquals(euro("10.00"), repository.expensesByBudget(start, today).map { "${it.currency.code} ${it.amount}" })
        assertEquals(euro("10.00"), repository.categories(start, today).single().spent.map { "${it.currency.code} ${it.amount}" })

        val demo = DemoFireflyRepository(clock, latencyMs = 0)
        assertEquals(setOf("CZK"), demo.expensesByCategory(day("2026-08-01"), today).map { it.currency.code }.toSet())
    }

    @Test
    fun `an imported instalment pays off the loan and borrowed money comes from it, also in another currency`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "10000")
        val loan = liability("Půjčka", opening = "5000")
        val euros = liability("Eurová půjčka", opening = "100", currency = "EUR")
        suspend fun import(amount: String, liability: Account, entered: String? = null) {
            val row = StatementRow(
                index = 0, date = today, valueDate = today, amount = money(amount), currency = "CZK",
                description = "Platba", counterpartyName = liability.name,
            )
            val planned = ImportPlan.plan(
                listOf(row), ImportContext(bank, listOf(bank), listOf(loan, euros), emptyList(), emptyList(), emptyList(), emptyList()),
            ).single()
            repository.createTransaction(planned.copy(enteredAmount = entered?.let(::money)).draft(bank, zone))
        }
        import("-1000", loan)
        import("-500", euros, entered = "20")
        import("2500", euros, entered = "100")
        restart()
        assertMoney("11000", balance(bank))
        assertMoney("-4000", balance(loan))
        assertMoney("-180", balance(euros))
        val borrowed = list(euros).first { it.type == TransactionType.DEPOSIT }.first
        assertEquals("2500.00 CZK 100.00 EUR", borrowed.run { "$amount ${currency.code} $foreignAmount ${foreignCurrency?.code}" })
        assertEquals(0, repository.accounts(AccountListType.EXPENSE).size + repository.accounts(AccountListType.REVENUE).size)
    }

    @Test
    fun `a payment abroad is kept with its own currency`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val row = StatementRow(
            index = 0, date = today, valueDate = today, amount = money("-480.20"), currency = "CZK",
            description = "Káhira", foreignAmount = money("1000"), foreignCurrency = "EGP",
        )
        suspend fun plan() =
            ImportPlan.plan(listOf(row), ImportContext(bank, listOf(bank), emptyList(), list(bank), emptyList(), emptyList(), emptyList())).single()
        val draft = plan().also { assertNull(it.duplicate) }.draft(bank, zone)
        val saved = repository.createTransaction(draft)
        val dinar = pay(bank, "100", foreign = "12.345" to "TND")
        val kuna = pay(bank, "100", foreign = "30" to "HRK")
        restart()
        assertEquals("1000.00 EGP", repository.transaction(saved.id).first.run { "$foreignAmount ${foreignCurrency?.code}" })
        assertNotNull(plan().duplicate)
        assertEquals("12.345 TND 3", repository.transaction(dinar.id).first.run { "$foreignAmount ${foreignCurrency?.code} ${foreignCurrency?.decimals}" })
        assertEquals("HRK", repository.transaction(kuna.id).first.foreignCurrency?.code)

        for (code in listOf("ABC", "XAU", "XXX")) {
            val errors = invalid { pay(bank, "1", foreign = "1" to code) }
            assertEquals(listOf(cz.vymak.lampyris.i18n.AppTexts.string(cz.vymak.lampyris.R.string.demo_currency_unknown)), errors["transactions.0.foreign_currency_code"], code)
        }
        // No account can be kept in a currency with three decimals or in one that is no longer in use.
        for (code in listOf("TND", "HRK")) assertTrue("currency_code" in invalid { account("Účet $code", currency = code) }, code)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.create("ABC") } }
        assertMoney("-680.20", balance(bank))
    }

    @Test
    fun `the offered currencies are the current ones, the common first`() {
        val offered = LocalCurrencies("CZK").all
        assertEquals(
            "CZK EUR USD GBP PLN HUF CHF SEK NOK DKK RON RSD UAH TRY ISK CAD AUD NZD JPY CNY KRW INR SGD HKD TWD THB MYR IDR PHP VND " +
                "ILS AED SAR ZAR BRL MXN",
            offered.take(36).joinToString(" ") { it.code },
        )
        val others = offered.drop(36).map { it.code }
        assertEquals(others.sorted(), others)
        assertEquals(offered.size, offered.map { it.code }.toSet().size)
        assertTrue(offered.all { it.decimals <= 2 && it.name.isNotBlank() })
        for (code in listOf("XAU", "XXX", "TND", "DEM")) assertFalse(offered.any { it.code == code }, code)
        // Every currency of a country can be paid with, in the decimals Java knows for it.
        for (country in Locale.getISOCountries()) {
            val currency = java.util.Currency.getInstance(Locale.Builder().setRegion(country).build()) ?: continue
            val known = LocalCurrencies("CZK").foreignByCode(currency.currencyCode)
            assertEquals(currency.defaultFractionDigits, known?.decimals, currency.currencyCode)
        }
        fun suggested(vararg phone: String) = LocalCurrencies.suggestedCode(phone.map(Locale::forLanguageTag))
        assertEquals(listOf("GEL", "CZK", "EUR", "PLN", "CHF"), listOf("en-GE", "cs-CZ", "de-DE", "pl-PL", "de-CH").map { suggested(it) })
        assertEquals("CZK", suggested("cs", "es-419", "ar-TN", "cs-CZ", "en-US"), "the first region with a currency to offer")
        assertEquals("EUR", suggested("cs"))
        assertEquals("EUR", suggested())
    }

    @Test
    fun `an amount in a currency this phone does not know can be read and edited`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val saved = pay(bank, "100", foreign = "5" to "EGP")
        val record = store.load().first { it.kind == RecordKind.TRANSACTION && it.id == saved.id }
        store.apply(listOf(record.copy(json = record.json.replace("EGP", "QQQ"))), emptyList())
        restart()
        assertEquals("QQQ", repository.transaction(saved.id).first.foreignCurrency?.code)
        val draft = split("90", today).copy(
            journalId = saved.first.journalId, sourceId = bank.id, destinationName = "Obchod", foreignAmount = money("5"), foreignCurrencyCode = "QQQ",
        )
        repository.updateTransaction(saved.id, TransactionDraft(TransactionType.WITHDRAWAL, splits = listOf(draft)))
        restart()
        assertEquals("5.00 QQQ", repository.transaction(saved.id).first.run { "$foreignAmount ${foreignCurrency?.code}" })
    }

    @Test
    fun `the currency of an account is fixed by payments and recurrences, not by its opening balance`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "100")
        edit(bank) { it.copy(currencyCode = "EUR") }
        restart()
        assertEquals("EUR", repository.account(bank.id).currency.code)
        assertMoney("100", balance(bank))
        assertEquals("EUR", openingOf(bank)?.first?.currency?.code)

        pay(account("Jiná"), "1", to = "Nájem")
        val recurrence = management.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL, title = "Nájem", firstDate = day("2027-01-01"), repetitionType = RepetitionType.MONTHLY,
                repetitionMoment = "1", amount = money("500"), transactionDescription = "Nájem", sourceId = bank.id,
                destinationId = byName("Nájem").id,
            ),
        )
        assertEquals(setOf("currency_code"), invalid { edit(bank) { it.copy(currencyCode = "USD") } }.keys)
        edit(bank) { it.copy(currencyCode = "eur", notes = "stejná měna") }
        management.deleteRecurrence(recurrence.id)
        edit(bank) { it.copy(currencyCode = "USD") }
        pay(bank, "1")
        assertEquals(setOf("currency_code"), invalid { edit(bank) { it.copy(currencyCode = "EUR") } }.keys)
        restart()
        assertEquals("USD", repository.account(bank.id).currency.code)
    }

    @Test
    fun `cash stays one account when a rule asks for it in another language`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        pay(bank, "5", to = null)
        val shop = pay(bank, "7", to = "Obchod")
        val rule = rule(RuleTrigger("destination_account_is", "Obchod"), RuleAction(type = "set_destination_to_cash", value = ""))
        XmlTexts.withLanguage(UiLanguage.EN) {
            runBlocking {
                repository.onLanguageChanged()
                management.applyRule(rule, day("2026-12-01"), today)
            }
        }
        restart()
        val cash = repository.accounts(AccountListType.ALL).single { it.type == AccountType.CASH }
        assertEquals(cash.id, repository.transaction(shop.id).first.destinationId)
        assertMoney("12", cash.balance)
    }

    // ---- When something was entered ----

    @Test
    fun `rules can ask when a transaction was entered and changed`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val first = pay(bank, "5", on = day("2026-11-01"))
        assertEquals(setOf(first.id), matches("created_at_on", "today"))
        assertEquals(setOf(first.id), matches("updated_at_on", "2026-12-20"))
        assertTrue(matches("created_at_before", "2026-12-19").isEmpty())

        clock = Clock.offset(clock, Duration.ofDays(3))
        restart()
        val second = pay(bank, "6")
        repository.updateTransaction(
            first.id,
            TransactionDraft(
                TransactionType.WITHDRAWAL,
                splits = listOf(split("8", day("2026-11-01")).copy(journalId = first.first.journalId, sourceId = bank.id, destinationName = "Obchod")),
            ),
        )
        clock = Clock.offset(clock, Duration.ofDays(1))
        restart()
        edit(bank) { it.copy(name = "Přejmenovaná") } // no change of its transactions
        assertEquals(setOf(first.id), matches("created_at_on", "2026-12-20"))
        assertEquals(setOf(second.id), matches("created_at_after", "2026-12-21"))
        assertEquals(setOf(first.id, second.id), matches("updated_at_on", "2026-12-23"))
        assertEquals(setOf(second.id), matches("created_at_on", "2026-12-20", prohibited = true))
        repository.updateTransactions(listOf(second.id), BulkChange.SetCategory("Jídlo"))
        restart()
        assertEquals(setOf(second.id), matches("updated_at_on", "2026-12-24"))
        assertEquals(setOf(second.id), matches("created_at_on", "2026-12-23"))

        val file = File(directory, "export.csv")
        extras.exportTransactionsCsv(day("2026-11-01"), day("2026-11-30"), file)
        assertTrue(file.readLines()[1].contains("2026-12-20T11:00:00+01:00"), "created")
        assertTrue(file.readLines()[1].contains("2026-12-23T11:00:00+01:00"), "changed")
    }

    @Test
    fun `transactions of older versions match no condition on these times`() = runBlocking<Unit> {
        store.replaceAll(firstVersion())
        for (type in listOf("created_at", "updated_at")) for (suffix in listOf("_on", "_before", "_after")) {
            for (prohibited in listOf(false, true)) assertTrue(matches(type + suffix, "2026-12-20", prohibited).isEmpty(), "$type$suffix")
        }
        // An edit is known from now on, the day it was entered stays unknown.
        repository.updateTransactions(listOf("1"), BulkChange.SetCategory("Jídlo"))
        restart()
        assertEquals(setOf("1"), matches("updated_at_on", "2026-12-20"))
        assertTrue(matches("created_at_on", "2026-12-20").isEmpty())
    }

    @Test
    fun `an attached file is no change of its transaction`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = pay(account("Banka"), "5")
        clock = Clock.offset(clock, Duration.ofDays(1))
        restart()
        val file = File(directory, "a.pdf").apply { writeText("%PDF obsah") }
        LocalAttachmentRepository(repository, clock).upload(saved.first.journalId, file, "a.pdf", null)
        assertTrue(repository.transaction(saved.id).first.hasAttachments)
        assertTrue(matches("updated_at_on", "2026-12-21").isEmpty())
        repository.deleteTransaction(saved.id)
        assertTrue(store.rows.keys.none { it.kind == RecordKind.TRANSACTION_TIMES })
    }
}
