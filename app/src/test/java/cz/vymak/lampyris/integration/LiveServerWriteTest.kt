package cz.vymak.lampyris.integration

import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.FireflyApi
import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.api.dto.TransactionWriteRequest
import cz.vymak.lampyris.data.attachments.RemoteAttachmentRepository
import cz.vymak.lampyris.data.extras.CsvRecordReader
import cz.vymak.lampyris.data.extras.ExportCsv
import cz.vymak.lampyris.data.extras.ExtrasRules
import cz.vymak.lampyris.data.extras.RemoteExtrasRepository
import cz.vymak.lampyris.data.repository.RemoteFireflyRepository
import cz.vymak.lampyris.data.repository.RemoteManagementRepository
import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.CreateAttempt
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
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.StoredCurrencies
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TagDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.ui.rules.ApplyOverwrite
import cz.vymak.lampyris.ui.rules.RuleSuggestionLogic
import cz.vymak.lampyris.ui.rules.SuggestionItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Write tests against a REAL Firefly III server, for a dedicated TEST user only.
 *
 * Runs only when FIREFLY_LIVE_TESTS=1 and test-server.env (project root, git-ignored) holds FIREFLY_TEST_URL and
 * FIREFLY_TEST_TOKEN. Safety guards: refuses to run for a user with role "owner" (the production owner) or for a
 * user with more than 200 transactions, unless FIREFLY_TEST_ALLOW_OWNER=yes is set in the
 * file (only for a separate, disposable test instance). Every object it creates carries the run prefix and is
 * deleted again, also when a step fails. The token is never printed.
 *
 * Run: FIREFLY_LIVE_TESTS=1 ./gradlew :app:testDebugUnitTest --tests '*LiveServerWriteTest*'
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LiveServerWriteTest {

    private lateinit var repo: FireflyRepository
    private lateinit var mgmt: ManagementRepository
    private lateinit var credentials: Credentials
    private val prefix = "SvTest-" + System.currentTimeMillis().toString().takeLast(8)
    private val today: LocalDate = LocalDate.now()
    private val cleanup = ArrayDeque<Pair<String, suspend () -> Unit>>()

    /** Attachments of the test user (created on first use, after the guards in [setUp] passed). */
    private val attachments: AttachmentRepository by lazy {
        RemoteAttachmentRepository(LiveServer.FixedSettings(credentials), enableHttpLogging = false)
    }

    /** Links, insight charts and the CSV export of the test user (created on first use, after the guards). */
    private val extras: ExtrasRepository by lazy {
        RemoteExtrasRepository(LiveServer.FixedSettings(credentials), enableHttpLogging = false)
    }

    @BeforeAll
    fun setUp() {
        credentials = LiveServer.testCredentials()
        val settings = LiveServer.FixedSettings(credentials)
        repo = RemoteFireflyRepository(settings, enableHttpLogging = false)
        mgmt = RemoteManagementRepository(settings, enableHttpLogging = false)
        println("Live tests against the test user, prefix $prefix")
    }

    @AfterAll
    fun tearDown() {
        if (!::mgmt.isInitialized) return
        runBlocking {
            while (cleanup.isNotEmpty()) {
                val (what, action) = cleanup.removeLast()
                try {
                    action()
                } catch (e: FireflyException.NotFound) {
                    // Already gone (deleted by the test itself or by a cascade).
                } catch (e: Exception) {
                    println("Cleanup of $what failed: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------- helpers

    private fun later(what: String, action: suspend () -> Unit) = cleanup.addLast(what to action)

    private suspend fun asset(
        name: String,
        opening: String = "10000",
        role: AccountRole = AccountRole.DEFAULT,
        currency: String = "CZK",
    ): Account {
        val account = mgmt.createAccount(
            AccountDraft(
                name = "$prefix $name",
                type = AccountType.ASSET,
                role = role,
                currencyCode = currency,
                openingBalance = BigDecimal(opening),
                openingBalanceDate = today.minusDays(40),
            ),
        )
        later("account ${account.id}") { mgmt.deleteAccount(account.id) }
        return account
    }

    private suspend fun expense(name: String): Account {
        val account = mgmt.createAccount(AccountDraft(name = "$prefix $name", type = AccountType.EXPENSE))
        later("account ${account.id}") { mgmt.deleteAccount(account.id) }
        return account
    }

    private fun assertAmount(expected: String, actual: BigDecimal?, message: String) {
        assertNotNull(actual, message)
        assertEquals(0, BigDecimal(expected).compareTo(actual), "$message: expected $expected, was $actual")
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now().withNano(0)

    // --------------------------------------------------------------------------------------------------- tests

    @Test
    fun `accounts of every type can be created, read back, updated and deleted`() = runBlocking<Unit> {
        val checking = asset("Běžný")
        assertEquals(AccountType.ASSET, checking.type)
        assertAmount("10000", repo.account(checking.id).balance, "opening balance")

        val draft = mgmt.accountDraft(checking.id)
        assertEquals(AccountRole.DEFAULT, draft.role)
        assertAmount("10000", draft.openingBalance, "draft opening balance")

        val renamed = mgmt.updateAccount(checking.id, draft.copy(name = "$prefix Běžný 2", notes = "poznámka", accountNumber = "123456/0100"))
        assertEquals("$prefix Běžný 2", renamed.name)
        assertEquals("poznámka", repo.account(checking.id).notes)

        val shop = expense("Obchod")
        assertEquals(AccountType.EXPENSE, shop.type)
        val employer = mgmt.createAccount(AccountDraft(name = "$prefix Zaměstnavatel", type = AccountType.REVENUE))
        later("account ${employer.id}") { mgmt.deleteAccount(employer.id) }
        assertEquals(AccountType.REVENUE, employer.type)

        val loan = mgmt.createAccount(
            AccountDraft(
                name = "$prefix Půjčka",
                type = AccountType.LIABILITY,
                currencyCode = "CZK",
                liabilityType = LiabilityType.LOAN,
                liabilityDirection = LiabilityDirection.DEBIT,
                openingBalance = BigDecimal("50000"),
                openingBalanceDate = today.minusDays(40),
                interest = BigDecimal("5.5"),
            ),
        )
        later("account ${loan.id}") { mgmt.deleteAccount(loan.id) }
        assertEquals(AccountType.LIABILITY, loan.type)
        assertTrue(repo.accounts(AccountListType.LIABILITIES).any { it.id == loan.id }, "loan listed")

        mgmt.deleteAccount(shop.id)
        try {
            repo.account(shop.id)
            fail<Unit>("deleted account is still readable")
        } catch (e: FireflyException.NotFound) {
            // expected
        }
    }

    @Test
    fun `withdrawal, deposit, transfer and split change balances and can be edited and deleted`() = runBlocking<Unit> {
        val checking = asset("Účet A", opening = "10000")
        val savings = asset("Účet B", opening = "0", role = AccountRole.SAVING)

        // Withdrawal to a NEW expense account given by name (the server creates it).
        val withdrawal = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        date = now(), amount = BigDecimal("250.50"), description = "$prefix nákup",
                        sourceId = checking.id, destinationName = "$prefix Pekárna", categoryName = "$prefix Jídlo",
                        tags = listOf("$prefix-tag"),
                    ),
                ),
            ),
        )
        later("transaction ${withdrawal.id}") { repo.deleteTransaction(withdrawal.id) }
        withdrawal.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        // The server created the category and the tag from their names; remove them at the end too.
        repo.categories(today.minusDays(1), today.plusDays(1)).firstOrNull { it.name == "$prefix Jídlo" }
            ?.let { category -> later("category ${category.id}") { mgmt.deleteCategory(category.id) } }
        repo.tags().firstOrNull { it.name == "$prefix-tag" }?.let { tag -> later("tag ${tag.id}") { mgmt.deleteTag(tag.id) } }
        assertEquals(TransactionType.WITHDRAWAL, withdrawal.type)
        assertAmount("9749.50", repo.account(checking.id).balance, "after withdrawal")

        val deposit = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.DEPOSIT,
                splits = listOf(
                    SplitDraft(
                        date = now(), amount = BigDecimal("1000"), description = "$prefix příjem",
                        sourceName = "$prefix Firma", destinationId = checking.id,
                    ),
                ),
            ),
        )
        later("transaction ${deposit.id}") { repo.deleteTransaction(deposit.id) }
        deposit.first.sourceId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        assertAmount("10749.50", repo.account(checking.id).balance, "after deposit")

        val transfer = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.TRANSFER,
                splits = listOf(
                    SplitDraft(
                        date = now(), amount = BigDecimal("2000"), description = "$prefix převod",
                        sourceId = checking.id, destinationId = savings.id,
                    ),
                ),
            ),
        )
        later("transaction ${transfer.id}") { repo.deleteTransaction(transfer.id) }
        assertAmount("8749.50", repo.account(checking.id).balance, "source after transfer")
        assertAmount("2000", repo.account(savings.id).balance, "destination after transfer")

        // Split withdrawal: group title is required with more than one split.
        val split = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                groupTitle = "$prefix velký nákup",
                splits = listOf(
                    SplitDraft(date = now(), amount = BigDecimal("100"), description = "$prefix potraviny", sourceId = checking.id, destinationName = "$prefix Market"),
                    SplitDraft(date = now(), amount = BigDecimal("50"), description = "$prefix drogerie", sourceId = checking.id, destinationName = "$prefix Market"),
                ),
            ),
        )
        later("transaction ${split.id}") { repo.deleteTransaction(split.id) }
        split.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        val splitBack = repo.transaction(split.id)
        assertEquals(2, splitBack.splits.size)
        // The form position is sent as order: the server lists the splits as typed, not newest journal first.
        assertEquals(listOf("$prefix potraviny", "$prefix drogerie"), split.splits.map { it.description }, "order in the answer")
        assertEquals(listOf("$prefix potraviny", "$prefix drogerie"), splitBack.splits.map { it.description }, "order read back")
        assertEquals(listOf(0, 1), splitBack.splits.map { it.order }, "stored order")
        assertAmount("8599.50", repo.account(checking.id).balance, "after split")

        // Edit the withdrawal: new amount, category cleared, tags removed.
        val loaded = repo.transaction(withdrawal.id)
        val edited = repo.updateTransaction(
            withdrawal.id,
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        journalId = loaded.first.journalId, date = loaded.first.date, amount = BigDecimal("300"),
                        description = loaded.first.description, sourceId = checking.id,
                        destinationId = loaded.first.destinationId, categoryName = null, tags = emptyList(),
                    ),
                ),
            ),
        )
        assertAmount("300", edited.first.amount, "edited amount")
        assertNull(edited.first.categoryName, "category cleared")
        assertTrue(edited.first.tags.isEmpty(), "tags cleared")
        assertAmount("8550.00", repo.account(checking.id).balance, "after edit")

        repo.deleteTransaction(split.id)
        assertAmount("8700.00", repo.account(checking.id).balance, "after deleting the split")

        // A validation error comes back as FireflyException.Validation.
        try {
            repo.createTransaction(
                TransactionDraft(
                    type = TransactionType.TRANSFER,
                    splits = listOf(SplitDraft(date = now(), amount = BigDecimal("1"), description = "$prefix chyba", sourceId = checking.id, destinationId = checking.id)),
                ),
            )
            fail<Unit>("a transfer to the same account was accepted")
        } catch (e: FireflyException.Validation) {
            // expected
        }
    }

    /** As the editor sends it: [group] on another account, in its currency. */
    private suspend fun moveTo(group: TransactionGroup, amount: String, change: (SplitDraft) -> SplitDraft): TransactionGroup {
        val split = group.first
        val draft = SplitDraft(
            journalId = split.journalId, date = split.date, amount = BigDecimal(amount), description = split.description,
            sourceId = split.sourceId, destinationId = split.destinationId,
            movedFrom = StoredCurrencies(split.currency.code, split.foreignCurrency?.code),
        )
        return repo.updateTransaction(group.id, TransactionDraft(type = split.type, splits = listOf(change(draft))))
    }

    @Test
    fun `an edited transaction takes the currency of its new account`() = runBlocking<Unit> {
        val crowns = asset("Koruny", opening = "10000")
        val euros = asset("Eura", opening = "1000", currency = "EUR")

        // 625 CZK (25 EUR) was paid from the other account: 25 EUR, and no foreign amount is left.
        val hotel = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(date = now(), amount = BigDecimal("625"), description = "$prefix hotel", sourceId = crowns.id,
                        destinationName = "$prefix Hotel", foreignAmount = BigDecimal("25"), foreignCurrencyCode = "EUR"),
                ),
            ),
        )
        later("transaction ${hotel.id}") { repo.deleteTransaction(hotel.id) }
        hotel.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        moveTo(hotel, "25") { it.copy(sourceId = euros.id, currencyCode = "EUR") }
        val moved = repo.transaction(hotel.id).first
        assertEquals("EUR", moved.currency.code)
        assertAmount("25", moved.amount, "amount in euros")
        assertNull(moved.foreignAmount, "foreign amount cleared")
        assertAmount("975", repo.account(euros.id).balance, "euro account")
        assertAmount("10000", repo.account(crowns.id).balance, "crown account")

        // A transfer the other way round: 100 EUR arrive as 2500 CZK.
        val transfer = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.TRANSFER,
                splits = listOf(
                    SplitDraft(date = now(), amount = BigDecimal("2500"), description = "$prefix směna", sourceId = crowns.id,
                        destinationId = euros.id, foreignAmount = BigDecimal("100"), foreignCurrencyCode = "EUR"),
                ),
            ),
        )
        later("transaction ${transfer.id}") { repo.deleteTransaction(transfer.id) }
        assertAmount("1075", repo.account(euros.id).balance, "euros arrived")
        moveTo(transfer, "100") {
            it.copy(sourceId = euros.id, destinationId = crowns.id, currencyCode = "EUR", foreignAmount = BigDecimal("2500"), foreignCurrencyCode = "CZK")
        }
        assertAmount("875", repo.account(euros.id).balance, "euros left")
        assertAmount("12500", repo.account(crowns.id).balance, "crowns arrived")
    }

    @Test
    fun `an account left out of the net worth stays so after another edit`() = runBlocking<Unit> {
        // The export of the accounts is read for this one: it has to be readable and to say "0".
        val account = asset("Mimo jmění")
        mgmt.updateAccount(account.id, mgmt.accountDraft(account.id).copy(includeInNetWorth = false))
        assertFalse(repo.account(account.id).includeInNetWorth)
        mgmt.updateAccount(account.id, mgmt.accountDraft(account.id).copy(notes = "poznámka"))
        assertFalse(repo.accounts(AccountListType.ASSET).single { it.id == account.id }.includeInNetWorth)
        mgmt.updateAccount(account.id, mgmt.accountDraft(account.id).copy(includeInNetWorth = true))
        assertTrue(repo.account(account.id).includeInNetWorth)
    }

    @Test
    fun `a create whose answer was lost is not stored twice when saved again`() = runBlocking<Unit> {
        val checking = asset("Ztracená odpověď")
        var loseAnswer = true
        // Same server and token; the first POST is stored, but its answer "is lost" on the way back.
        val flaky = RemoteFireflyRepository(
            settings = LiveServer.FixedSettings(credentials),
            apiFactory = { c ->
                val real = ApiClientFactory.create(c, enableHttpLogging = false)
                object : FireflyApi by real {
                    override suspend fun createTransaction(body: TransactionWriteRequest) =
                        real.createTransaction(body).also {
                            if (loseAnswer) {
                                loseAnswer = false
                                throw IOException("answer lost")
                            }
                        }
                }
            },
        )
        val description = "$prefix ztracená odpověď"
        val draft = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            splits = listOf(
                SplitDraft(date = now().minusHours(1), amount = BigDecimal("77"), description = description, sourceId = checking.id, destinationName = "$prefix Obchod C"),
            ),
        )
        val error = runCatching { flaky.createTransaction(draft) }.exceptionOrNull()
        assertTrue(error is FireflyException.Network, "first attempt reported as a network error: $error")

        val stored = flaky.createTransaction(draft) // Save again: resent with error_if_duplicate_hash
        later("transaction ${stored.id}") { repo.deleteTransaction(stored.id) }
        stored.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }

        val copies = repo.accountTransactions(checking.id, 1).items.filter { group -> group.splits.any { it.description == description } }
        copies.filter { it.id != stored.id }.forEach { copy -> later("transaction ${copy.id}") { repo.deleteTransaction(copy.id) } }
        assertEquals(listOf(stored.id), copies.map { it.id }, "exactly one transaction stored")
    }

    /** Same server and token; every create is stored, but its answer "is lost" on the way back. */
    private fun losingAnswers() = RemoteFireflyRepository(
        settings = LiveServer.FixedSettings(credentials),
        apiFactory = { c ->
            val real = ApiClientFactory.create(c, enableHttpLogging = false)
            object : FireflyApi by real {
                override suspend fun createTransaction(body: TransactionWriteRequest) =
                    real.createTransaction(body).also { throw IOException("answer lost") }
            }
        },
    )

    @Test
    fun `a create whose answer was lost is recognised by the next process`() = runBlocking<Unit> {
        val checking = asset("Konec procesu")
        val description = "$prefix konec procesu"
        val draft = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            splits = listOf(
                SplitDraft(date = now(), amount = BigDecimal("85"), description = description, sourceId = checking.id, destinationName = "$prefix Kavárna", dateOnly = true),
            ),
        )
        suspend fun stored() = repo.accountTransactions(checking.id, 1).items.filter { group -> group.splits.any { it.description == description } }
        // The very same transaction existed once and was deleted: the server still finds that one first.
        repo.createTransaction(draft).also { old ->
            old.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
            repo.deleteTransaction(old.id)
        }
        var kept: CreateAttempt? = null
        val error = runCatching { losingAnswers().createTransaction(draft, earlier = null) { kept = it } }.exceptionOrNull()
        assertTrue(error is FireflyException.Network, "$error")
        val lost = stored().single()
        later("transaction ${lost.id}") { repo.deleteTransaction(lost.id) }
        // Another transaction is saved meanwhile, and the payee of the first one is known by its id now.
        val other = repo.createTransaction(draft.copy(splits = draft.splits.map { it.copy(amount = BigDecimal("12"), description = "$prefix jiná") }))
        later("transaction ${other.id}") { repo.deleteTransaction(other.id) }
        val known = draft.copy(splits = draft.splits.map { it.copy(destinationId = lost.first.destinationId) })
        val next = RemoteFireflyRepository(LiveServer.FixedSettings(credentials), enableHttpLogging = false)
        assertEquals(lost.id, next.createTransaction(known, kept) { fail<Unit>("no new attempt is needed") }.id)
        assertEquals(listOf(lost.id), stored().map { it.id })
    }

    @Test
    fun `the opening balance follows an account into another currency`() = runBlocking<Unit> {
        val account = asset("Špatná měna", opening = "1000")
        mgmt.updateAccount(account.id, mgmt.accountDraft(account.id).copy(currencyCode = "EUR")).let {
            assertEquals("EUR", it.currency.code)
            assertAmount("1000", it.balance, "the answer")
        }
        assertAmount("1000", repo.account(account.id).balance, "euro account")
        val draft = mgmt.accountDraft(account.id)
        assertAmount("1000", draft.openingBalance, "opening balance")
        assertEquals(today.minusDays(40), draft.openingBalanceDate)
        // Taken away and entered again: the server's hidden opposite account is still in crowns.
        mgmt.updateAccount(account.id, draft.copy(openingBalance = null, openingBalanceDate = null))
        assertAmount("0", repo.account(account.id).balance, "without an opening balance")
        mgmt.updateAccount(account.id, mgmt.accountDraft(account.id).copy(openingBalance = BigDecimal("20"), openingBalanceDate = today.minusDays(5)))
        assertAmount("20", repo.account(account.id).balance, "entered again")

        val loan = mgmt.createAccount(
            AccountDraft(name = "$prefix Dluh", type = AccountType.LIABILITY, currencyCode = "CZK", liabilityType = LiabilityType.LOAN,
                liabilityDirection = LiabilityDirection.DEBIT, openingBalance = BigDecimal("500"), openingBalanceDate = today.minusDays(40)),
        )
        later("account ${loan.id}") { mgmt.deleteAccount(loan.id) }
        mgmt.updateAccount(loan.id, mgmt.accountDraft(loan.id).copy(currencyCode = "EUR"))
        assertAmount("-500", repo.account(loan.id).balance, "debt in euros")
    }

    @Test
    fun `a payment of a deleted subscription can still be edited`() = runBlocking<Unit> {
        val checking = asset("Zrušená služba")
        val service = mgmt.createSubscription(
            SubscriptionDraft(name = "$prefix Netflix", amountMin = BigDecimal("199"), amountMax = BigDecimal("199"), currencyCode = "CZK",
                date = today.minusMonths(1), repeatFrequency = RepeatFrequency.MONTHLY),
        )
        val paid = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(date = now().minusDays(1), amount = BigDecimal("199"), description = "$prefix Netflix", sourceId = checking.id,
                        destinationName = "$prefix Netflix", subscriptionId = service.id),
                ),
            ),
        )
        later("transaction ${paid.id}") { repo.deleteTransaction(paid.id) }
        paid.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        mgmt.deleteSubscription(service.id)
        val split = repo.transaction(paid.id).first
        assertEquals(service.id, split.subscriptionId, "the server keeps the link")
        assertTrue(repo.subscriptions(today, today).none { it.id == service.id })

        fun edited(stored: String?, wanted: String?) = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            splits = listOf(
                SplitDraft(journalId = split.journalId, date = split.date, amount = split.amount, description = "$prefix Netflix upravený",
                    sourceId = split.sourceId, destinationId = split.destinationId, currencyCode = "CZK",
                    subscriptionId = wanted, storedSubscriptionId = stored),
            ),
        )
        val refused = runCatching { repo.updateTransaction(paid.id, edited(stored = null, wanted = service.id)) }.exceptionOrNull()
        assertEquals(setOf("transactions.0.bill_id"), (refused as? FireflyException.Validation)?.fieldErrors?.keys, "$refused")
        val changed = repo.updateTransaction(paid.id, edited(stored = service.id, wanted = service.id)).first
        assertEquals("$prefix Netflix upravený" to service.id, changed.description to changed.subscriptionId)
        assertNull(repo.updateTransaction(paid.id, edited(stored = service.id, wanted = null)).first.subscriptionId)
    }

    @Test
    fun `categories, tags and object groups`() = runBlocking<Unit> {
        val category = mgmt.createCategory(CategoryDraft(name = "$prefix Kategorie", notes = "pozn."))
        later("category ${category.id}") { mgmt.deleteCategory(category.id) }
        val renamed = mgmt.updateCategory(category.id, CategoryDraft(name = "$prefix Kategorie 2", notes = "pozn. 2"))
        assertEquals("$prefix Kategorie 2", renamed.name)

        val tag = mgmt.createTag(TagDraft(name = "$prefix-štítek", description = "popis", date = today))
        later("tag ${tag.id}") { mgmt.deleteTag(tag.id) }
        val tag2 = mgmt.updateTag(tag.id, TagDraft(name = "$prefix-štítek2", description = "popis 2", date = today))
        assertEquals("$prefix-štítek2", tag2.name)

        // Groups are created implicitly by an object's group title.
        val account = asset("Skupinový")
        mgmt.updateAccount(account.id, mgmt.accountDraft(account.id).copy(groupTitle = "$prefix Skupina"))
        val group = mgmt.objectGroups().firstOrNull { it.title == "$prefix Skupina" } ?: fail("group not created")
        later("group ${group.id}") { mgmt.deleteObjectGroup(group.id) }
        assertTrue(mgmt.objectGroupMembers(group.id).accounts.any { it.id == account.id }, "account is a member")

        val renamedGroup = mgmt.updateObjectGroup(group.id, "$prefix Skupina 2")
        assertEquals("$prefix Skupina 2", renamedGroup.title)

        // Deleting a group must leave its members readable (the server would leave orphans without detaching).
        mgmt.deleteObjectGroup(group.id)
        assertNull(repo.account(account.id).groupTitle, "account detached from the deleted group")
        repo.accounts(AccountListType.ASSET) // must not fail with HTTP 500

        mgmt.deleteCategory(category.id)
        mgmt.deleteTag(tag.id)
    }

    @Test
    fun `budgets and budget limits for a month`() = runBlocking<Unit> {
        val month = YearMonth.from(today)
        val start = month.atDay(1)
        val end = month.atEndOfMonth()
        val budget = mgmt.createBudget(BudgetDraft(name = "$prefix Rozpočet"))
        later("budget ${budget.id}") { mgmt.deleteBudget(budget.id) }

        val created = mgmt.setBudgetLimit(budget.id, start, end, BigDecimal("5000"))
        assertAmount("5000", created?.amount, "created limit")
        val updated = mgmt.setBudgetLimit(budget.id, start, end, BigDecimal("6500"))
        assertAmount("6500", updated?.amount, "updated limit")
        assertEquals(created?.id, updated?.id, "same limit updated in place")

        val checking = asset("Rozpočtový")
        val spent = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(date = now(), amount = BigDecimal("420"), description = "$prefix rozpočtový nákup", sourceId = checking.id, destinationName = "$prefix Obchod B", budgetId = budget.id),
                ),
            ),
        )
        later("transaction ${spent.id}") { repo.deleteTransaction(spent.id) }
        spent.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        assertTrue(repo.autocompleteBudgets("").any { it.id == budget.id }, "blank budget query lists every active budget")
        val listed = repo.budgets(start, end).first { it.id == budget.id }
        assertTrue(listed.limits.any { it.amount.compareTo(BigDecimal("6500")) == 0 }, "limit listed")
        assertTrue(listed.spent.any { it.amount.compareTo(BigDecimal("420")) == 0 }, "spent listed: ${listed.spent}")

        assertNull(mgmt.setBudgetLimit(budget.id, start, end, null), "limit removed")
        assertTrue(repo.budgets(start, end).first { it.id == budget.id }.limits.none { it.start == start && it.end == end })

        val auto = mgmt.updateBudget(
            budget.id,
            BudgetDraft(name = "$prefix Rozpočet 2", autoBudgetType = AutoBudgetType.RESET, autoBudgetAmount = BigDecimal("3000"), autoBudgetCurrencyCode = "CZK"),
        )
        assertEquals("$prefix Rozpočet 2", auto.name)
        assertEquals(AutoBudgetType.RESET.apiValue, mgmt.budgetDraft(budget.id).autoBudgetType.apiValue)
    }

    @Test
    fun `subscriptions and piggy banks`() = runBlocking<Unit> {
        val subscription = mgmt.createSubscription(
            SubscriptionDraft(
                name = "$prefix Tarif", amountMin = BigDecimal("449"), amountMax = BigDecimal("449"),
                date = today.withDayOfMonth(1), repeatFrequency = RepeatFrequency.MONTHLY, currencyCode = "CZK",
            ),
        )
        later("subscription ${subscription.id}") { mgmt.deleteSubscription(subscription.id) }
        assertTrue(subscription.active, "new subscriptions must be active")
        val subDraft = mgmt.subscriptionDraft(subscription.id)
        val updatedSub = mgmt.updateSubscription(subscription.id, subDraft.copy(amountMax = BigDecimal("499"), notes = "pozn."))
        assertAmount("499", updatedSub.amountMax, "subscription max")

        val savings = asset("Spořicí", opening = "20000", role = AccountRole.SAVING)
        val piggy = mgmt.createPiggyBank(
            PiggyBankDraft(name = "$prefix Dovolená", accountIds = listOf(savings.id), targetAmount = BigDecimal("8000"), currencyId = savings.currency.id, startDate = today),
        )
        later("piggy ${piggy.id}") { mgmt.deletePiggyBank(piggy.id) }
        val added = repo.changePiggyBankAmount(piggy.id, savings.id, BigDecimal("1500"), expectedCurrent = BigDecimal.ZERO)
        assertAmount("1500", added.currentAmount, "after adding")
        // The same change again from the same starting point (its answer "was lost"): not applied a second time.
        val retried = repo.changePiggyBankAmount(piggy.id, savings.id, BigDecimal("1500"), expectedCurrent = BigDecimal.ZERO, lost = listOf(BigDecimal("1500")))
        assertAmount("1500", retried.currentAmount, "retry not applied twice")
        // Without a lost answer it is a change made elsewhere.
        val refused = runCatching { repo.changePiggyBankAmount(piggy.id, savings.id, BigDecimal("1500"), expectedCurrent = BigDecimal.ZERO) }.exceptionOrNull()
        assertTrue(refused is FireflyException.Validation, "$refused")
        val removed = repo.changePiggyBankAmount(piggy.id, savings.id, BigDecimal("-500"), expectedCurrent = BigDecimal("1500"))
        assertAmount("1000", removed.currentAmount, "after removing")
        val piggyDraft = mgmt.piggyBankDraft(piggy.id)
        val updatedPiggy = mgmt.updatePiggyBank(piggy.id, piggyDraft.copy(name = "$prefix Dovolená 2", targetAmount = BigDecimal("9000")))
        assertEquals("$prefix Dovolená 2", updatedPiggy.name)
        assertAmount("1000", updatedPiggy.currentAmount, "saved amount kept after update")
    }

    @Test
    fun `rules can be tested, applied, reordered and deleted`() = runBlocking<Unit> {
        val group = mgmt.createRuleGroup(RuleGroupDraft(title = "$prefix Skupina pravidel"))
        later("rule group ${group.id}") { mgmt.deleteRuleGroup(group.id) }
        val category = mgmt.createCategory(CategoryDraft(name = "$prefix Pravidlová kategorie"))
        later("category ${category.id}") { mgmt.deleteCategory(category.id) }

        val checking = asset("Pravidlový")
        val tx = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                applyRules = false,
                splits = listOf(SplitDraft(date = now(), amount = BigDecimal("99"), description = "$prefix Rohlik objednávka", sourceId = checking.id, destinationName = "$prefix Rohlik")),
            ),
        )
        later("transaction ${tx.id}") { repo.deleteTransaction(tx.id) }
        tx.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }

        val rule = mgmt.createRule(
            RuleDraft(
                groupId = group.id, title = "$prefix Rohlik", moment = RuleTriggerMoment.MANUAL,
                triggers = listOf(RuleTrigger(type = "description_contains", value = "$prefix Rohlik")),
                actions = listOf(RuleAction(type = "set_category", value = category.name)),
            ),
        )
        later("rule ${rule.id}") { mgmt.deleteRule(rule.id) }
        assertEquals(1, rule.triggers.size)
        assertTrue(rule.strict, "strict must be stored as sent")

        val second = mgmt.createRule(
            RuleDraft(
                groupId = group.id, title = "$prefix Druhé", moment = RuleTriggerMoment.MANUAL,
                triggers = listOf(RuleTrigger(type = "amount_more", value = "100000")),
                actions = listOf(RuleAction(type = "add_tag", value = "$prefix-pravidlo")),
            ),
        )
        later("rule ${second.id}") { mgmt.deleteRule(second.id) }

        val matches = mgmt.testRule(rule.id, today.minusDays(1), today.plusDays(1))
        assertTrue(matches.any { it.id == tx.id }, "test finds the transaction")
        assertNull(repo.transaction(tx.id).first.categoryName, "test changes nothing")

        mgmt.applyRule(rule.id, today.minusDays(1), today.plusDays(1))
        assertEquals(category.name, repo.transaction(tx.id).first.categoryName, "apply set the category")

        // Full update keeps triggers/actions; toggling active works.
        val updated = mgmt.updateRule(
            rule.id,
            RuleDraft(
                groupId = group.id, title = rule.title, active = false, moment = RuleTriggerMoment.MANUAL,
                triggers = rule.triggers, actions = rule.actions,
            ),
        )
        assertEquals(false, updated.active)
        assertEquals(1, updated.triggers.size)
        assertEquals(1, updated.actions.size)
        // The switch sends only `active` (partial PUT): triggers and actions stay as stored.
        val switched = mgmt.setRuleActive(rule.id, true)
        assertEquals(true, switched.active)
        assertEquals(rule.triggers.map { it.type to it.value }, mgmt.rule(rule.id).triggers.map { it.type to it.value })
        assertEquals(rule.actions.map { it.type to it.value }, mgmt.rule(rule.id).actions.map { it.type to it.value })

        val before = mgmt.rules().filter { it.groupId == group.id }.map { it.id }
        mgmt.moveRule(second.id, -1)
        val after = mgmt.rules().filter { it.groupId == group.id }.map { it.id }
        assertEquals(before.reversed(), after, "second rule moved up")

        mgmt.deleteRule(rule.id)
        assertTrue(mgmt.rules().none { it.id == rule.id })
    }

    @Test
    fun `a rule created from an AI suggestion never replaces a category that is already set`() = runBlocking<Unit> {
        val group = mgmt.createRuleGroup(RuleGroupDraft(title = "$prefix Návrhy AI"))
        later("rule group ${group.id}") { mgmt.deleteRuleGroup(group.id) }
        val suggested = mgmt.createCategory(CategoryDraft(name = "$prefix Navržená"))
        later("category ${suggested.id}") { mgmt.deleteCategory(suggested.id) }
        val own = mgmt.createCategory(CategoryDraft(name = "$prefix Vlastní"))
        later("category ${own.id}") { mgmt.deleteCategory(own.id) }

        val checking = asset("Návrhový")
        suspend fun withdrawal(description: String, category: String?) = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                applyRules = false,
                splits = listOf(
                    SplitDraft(
                        date = now(), amount = BigDecimal("45"), description = description, sourceId = checking.id,
                        destinationName = "$prefix Navrh obchod", categoryName = category,
                    ),
                ),
            ),
        ).also { tx ->
            later("transaction ${tx.id}") { repo.deleteTransaction(tx.id) }
            tx.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        }
        val uncategorised = withdrawal("$prefix Navrh objednávka", null)
        val chosen = withdrawal("$prefix Navrh drogerie", own.name)

        // Exactly what "Vytvořit vybraná pravidla" sends for a category suggestion (STORE, strict, guarded).
        val item = SuggestionItem(
            key = 0, aiTitle = "$prefix Navrh → ${suggested.name}", triggerType = "description_contains",
            triggerValue = "$prefix Navrh", actionType = SuggestionItem.SET_CATEGORY, actionValue = suggested.name,
            confidence = 0.9, exampleIds = emptyList(), matchGroupIds = emptyList(), selected = true,
        )
        val rule = mgmt.createRule(item.toDraft(group.id, item.title))
        later("rule ${rule.id}") { mgmt.deleteRule(rule.id) }
        assertEquals(
            listOf("description_contains" to "$prefix Navrh", "has_no_category" to "true"),
            mgmt.rule(rule.id).triggers.map { it.type to it.value },
            "the guard is stored with the value the validator requires",
        )

        val matches = mgmt.testRule(rule.id, today.minusDays(1), today.plusDays(1))
        assertTrue(matches.any { it.id == uncategorised.id }, "the uncategorised transaction matches")
        assertTrue(matches.none { it.id == chosen.id }, "a transaction with a category does not match")
        assertEquals(emptyList<ApplyOverwrite>(), RuleSuggestionLogic.overwrites(mgmt.rule(rule.id), matches))

        mgmt.applyRule(rule.id, today.minusDays(1), today.plusDays(1))
        assertEquals(suggested.name, repo.transaction(uncategorised.id).first.categoryName)
        assertEquals(own.name, repo.transaction(chosen.id).first.categoryName, "the user's category stays")
    }

    @Test
    fun `recurring transactions`() = runBlocking<Unit> {
        val checking = asset("Opakovaný")
        val rent = expense("Pronajímatel")
        val recurrence = mgmt.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL, title = "$prefix Nájem", firstDate = today.plusDays(1),
                repetitionType = RepetitionType.MONTHLY, repetitionMoment = "15", weekend = WeekendHandling.NEXT_MONDAY,
                amount = BigDecimal("12000"), currencyCode = "CZK", transactionDescription = "$prefix nájem",
                sourceId = checking.id, destinationId = rent.id, active = true, notes = "$prefix řádek 1\nřádek 2",
            ),
        )
        later("recurrence ${recurrence.id}") { mgmt.deleteRecurrence(recurrence.id) }
        val storedNotes = mgmt.recurrence(recurrence.id).notes
        val paused = mgmt.setRecurrenceActive(recurrence.id, false)
        assertEquals(false, paused.active, "paused")
        assertEquals(storedNotes, mgmt.recurrence(recurrence.id).notes, "pausing keeps the notes as stored")
        assertEquals(true, mgmt.setRecurrenceActive(recurrence.id, true).active, "resumed")
        assertEquals(1, recurrence.repetitions.size)
        assertEquals(1, recurrence.transactions.size)
        assertTrue(recurrence.nextOccurrence != null, "occurrences computed")

        val tId = recurrence.transactions.first().id
        val updated = mgmt.updateRecurrence(
            recurrence.id,
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL, title = "$prefix Nájem 2", firstDate = recurrence.firstDate,
                repetitionType = RepetitionType.MONTHLY, repetitionMoment = "20", weekend = WeekendHandling.NEXT_MONDAY,
                transactionId = tId, amount = BigDecimal("12500"), currencyCode = "CZK",
                transactionDescription = "$prefix nájem", sourceId = checking.id, destinationId = rent.id,
                notes = storedNotes,
            ),
        )
        assertEquals(storedNotes, mgmt.recurrence(recurrence.id).notes, "unchanged notes are not re-sent (no flattening)")
        assertEquals("$prefix Nájem 2", updated.title)
        assertAmount("12500", updated.transactions.first().amount, "recurrence amount")
        assertEquals("20", updated.repetitions.first().moment)
        assertEquals(tId, updated.transactions.first().id, "the transaction was updated, not replaced")

        mgmt.deleteRecurrence(recurrence.id)
        assertTrue(mgmt.recurrences().none { it.id == recurrence.id })
    }

    @Test
    fun `a missed recurrence occurrence can be created now, once`() = runBlocking<Unit> {
        val checking = asset("Vytvořit teď", opening = "5000")
        val publisher = expense("Vydavatel")
        // Weekly on the weekday of two days ago, starting the day before: that day is a missed occurrence (the cron
        // never catches up) and today is none, so the server's cron cannot create anything during the test.
        val occurrence = today.minusDays(2)
        val recurrence = mgmt.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL, title = "$prefix Teď", firstDate = occurrence.minusDays(1),
                repetitionType = RepetitionType.WEEKLY, repetitionMoment = occurrence.dayOfWeek.value.toString(),
                weekend = WeekendHandling.KEEP, amount = BigDecimal("123.45"), currencyCode = "CZK",
                transactionDescription = "$prefix předplatné", sourceId = checking.id, destinationId = publisher.id,
            ),
        )
        later("recurrence ${recurrence.id}") { mgmt.deleteRecurrence(recurrence.id) }
        // Runs before the recurrence is deleted: whatever it created (also by an unexpected cron run) goes too.
        later("transactions of recurrence ${recurrence.id}") {
            mgmt.recurrenceTransactions(recurrence.id, 1).items.forEach { repo.deleteTransaction(it.id) }
        }
        val latestBefore = mgmt.recurrence(recurrence.id).latestDate

        assertTrue(mgmt.triggerRecurrence(recurrence.id, occurrence.plusDays(1)).isEmpty(), "not an occurrence: nothing created")

        val group = mgmt.triggerRecurrence(recurrence.id, occurrence).single()
        later("transaction ${group.id}") { repo.deleteTransaction(group.id) }
        assertEquals(TransactionType.WITHDRAWAL, group.type)
        assertEquals("$prefix předplatné", group.first.description)
        assertAmount("123.45", group.first.amount, "created amount")
        assertEquals(checking.id, group.first.sourceId)
        assertEquals(publisher.id, group.first.destinationId)
        val day = group.first.date.toLocalDate()
        assertTrue(!day.isBefore(today.minusDays(1)) && !day.isAfter(today.plusDays(1)), "dated now, not on the occurrence: $day")
        assertEquals(listOf(group.id), mgmt.recurrenceTransactions(recurrence.id, 1).items.map { it.id }, "listed for the recurrence")
        assertEquals(group.id, repo.transaction(group.id).id)
        assertAmount("4876.55", repo.account(checking.id).balance, "balance after the created withdrawal")
        assertEquals(latestBefore, mgmt.recurrence(recurrence.id).latestDate, "the trigger restores latest_date")

        assertTrue(mgmt.triggerRecurrence(recurrence.id, occurrence).isEmpty(), "the same occurrence is not created twice")
        assertEquals(1, mgmt.recurrenceTransactions(recurrence.id, 1).total)
        try {
            mgmt.triggerRecurrence("999999999", occurrence)
            fail<Unit>("an unknown recurrence was triggered")
        } catch (e: FireflyException.NotFound) {
            // expected
        }
    }

    @Test
    fun `attachments can be uploaded to a split, listed, downloaded and deleted`() = runBlocking<Unit> {
        val checking = asset("Přílohový")
        val tx = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(SplitDraft(date = now(), amount = BigDecimal("199"), description = "$prefix nákup s účtenkou", sourceId = checking.id, destinationName = "$prefix Obchod P")),
            ),
        )
        later("transaction ${tx.id}") { repo.deleteTransaction(tx.id) }
        tx.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        assertFalse(tx.first.hasAttachments, "a new transaction has no attachments")

        val png = tinyPng()
        val source = tempFile(".png").apply { writeBytes(png) }
        val downloaded = tempFile(".png")
        try {
            // Attached to the JOURNAL (split) id, listed by the GROUP id.
            val uploaded = attachments.upload(tx.first.journalId, source, "$prefix účtenka.png", title = "$prefix účtenka")
            later("attachment ${uploaded.id}") { attachments.delete(uploaded.id) }
            assertEquals(png.size.toLong(), uploaded.size, "stored size")
            assertEquals("image/png", uploaded.mime, "type detected by the server from the content")
            assertEquals(tx.first.journalId, uploaded.journalId)
            assertEquals("$prefix účtenka.png", uploaded.filename)
            assertEquals("$prefix účtenka", uploaded.title)

            val listed = attachments.transactionAttachments(tx.id)
            assertEquals(listOf(uploaded.id), listed.map { it.id }, "listed for the transaction group")
            assertTrue(repo.transaction(tx.id).first.hasAttachments, "the split reports its attachment")

            attachments.download(uploaded.id, downloaded)
            assertArrayEquals(png, downloaded.readBytes(), "downloaded bytes equal the uploaded ones")

            attachments.delete(uploaded.id)
            assertTrue(attachments.transactionAttachments(tx.id).isEmpty(), "deleted attachment is gone")
            assertFalse(repo.transaction(tx.id).first.hasAttachments, "the split has no attachment any more")
        } finally {
            source.delete()
            downloaded.delete()
        }
    }

    @Test
    fun `a file the server refuses leaves no empty attachment behind`() = runBlocking<Unit> {
        val checking = asset("Odmítnutá příloha")
        val tx = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(SplitDraft(date = now(), amount = BigDecimal("55"), description = "$prefix odmítnutá příloha", sourceId = checking.id, destinationName = "$prefix Obchod Z")),
            ),
        )
        later("transaction ${tx.id}") { repo.deleteTransaction(tx.id) }
        tx.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }

        // application/zip is not in Firefly III's allowedMimes: the upload answers 422 [] and the record is removed.
        val zip = tempFile(".zip").apply { writeBytes(zipBytes()) }
        try {
            try {
                val stored = attachments.upload(tx.first.journalId, zip, "$prefix archiv.zip")
                later("attachment ${stored.id}") { attachments.delete(stored.id) }
                fail<Unit>("the server accepted a ZIP archive")
            } catch (e: FireflyException.Validation) {
                assertTrue(e.fieldErrors.containsKey("file"), "reported as a problem with the file: ${e.fieldErrors}")
            }
            assertTrue(attachments.transactionAttachments(tx.id).isEmpty(), "no attachment listed")
            assertFalse(repo.transaction(tx.id).first.hasAttachments, "no empty 'ghost' record left on the split")
        } finally {
            zip.delete()
        }
    }

    @Test
    fun `transactions can be linked by their journals, listed and unlinked`() = runBlocking<Unit> {
        val checking = asset("Propojení")
        val purchase = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(date = now(), amount = BigDecimal("300"), description = "$prefix původní nákup", sourceId = checking.id, destinationName = "$prefix Obchod L"),
                ),
            ),
        )
        later("transaction ${purchase.id}") { repo.deleteTransaction(purchase.id) }
        purchase.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        // A split group: at least one of its journal ids differs from the group id, so a group id sent by mistake shows.
        val related = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                groupTitle = "$prefix doplatek",
                splits = listOf(
                    SplitDraft(date = now(), amount = BigDecimal("80"), description = "$prefix doplatek A", sourceId = checking.id, destinationName = "$prefix Obchod L"),
                    SplitDraft(date = now(), amount = BigDecimal("40"), description = "$prefix doplatek B", sourceId = checking.id, destinationName = "$prefix Obchod L"),
                ),
            ),
        )
        later("transaction ${related.id}") { repo.deleteTransaction(related.id) }
        val purchaseJournal = purchase.first.journalId
        val relatedSplit = related.splits.first { it.journalId != related.id }
        val otherSplit = related.splits.first { it.journalId != relatedSplit.journalId }

        val types = extras.linkTypes()
        val type = checkNotNull(types.firstOrNull { it.name == "Refund" } ?: types.firstOrNull { it.name == "Related" }) {
            "the seeded link types are missing: ${types.map { it.name }}"
        }

        val link = extras.createLink(type.id, relatedSplit.journalId, purchaseJournal, "$prefix poznámka")
        later("link ${link.id}") { extras.deleteLink(link.id) }
        assertEquals(type.id, link.linkTypeId)
        assertEquals(relatedSplit.journalId, link.inwardJournalId)
        assertEquals(purchaseJournal, link.outwardJournalId)
        assertEquals("$prefix poznámka", link.notes)
        assertTrue(extras.linksOfJournal(purchaseJournal).any { it.id == link.id }, "listed for the outward journal")
        assertTrue(extras.linksOfJournal(relatedSplit.journalId).any { it.id == link.id }, "listed for the inward journal")
        assertTrue(extras.linksOfJournal(otherSplit.journalId).none { it.id == link.id }, "not for the other split of the group")

        val group = extras.groupOfJournal(relatedSplit.journalId)
        assertEquals(related.id, group.id, "the whole group of the journal")
        assertEquals(related.splits.map { it.journalId }.toSet(), group.splits.map { it.journalId }.toSet())

        // Only one link per pair of journals, whatever the type or the direction.
        val otherType = types.firstOrNull { it.id != type.id } ?: type
        try {
            val duplicate = extras.createLink(otherType.id, purchaseJournal, relatedSplit.journalId)
            later("link ${duplicate.id}") { extras.deleteLink(duplicate.id) }
            fail<Unit>("a second link between the same journals was stored")
        } catch (e: FireflyException.Validation) {
            assertEquals(ExtrasRules.ALREADY_LINKED, e.message)
        }

        extras.deleteLink(link.id)
        assertTrue(extras.linksOfJournal(purchaseJournal).none { it.id == link.id }, "deleted link is gone")
        assertTrue(extras.linksOfJournal(relatedSplit.journalId).none { it.id == link.id }, "gone for the other side too")
    }

    @Test
    fun `insight charts and the CSV export include a new withdrawal`() = runBlocking<Unit> {
        val checking = asset("Statistiky")
        val tagged = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        date = now(), amount = BigDecimal("432.10"), description = "$prefix statistiky, nákup",
                        sourceId = checking.id, destinationName = "$prefix Obchod S", tags = listOf("$prefix-stat"),
                        notes = "$prefix řádek 1\nřádek 2",
                    ),
                ),
            ),
        )
        later("transaction ${tagged.id}") { repo.deleteTransaction(tagged.id) }
        tagged.first.destinationId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        repo.tags().firstOrNull { it.name == "$prefix-stat" }?.let { tag -> later("tag ${tag.id}") { mgmt.deleteTag(tag.id) } }
        val untagged = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(date = now(), amount = BigDecimal("15"), description = "$prefix bez štítku", sourceId = checking.id, destinationId = tagged.first.destinationId),
                ),
            ),
        )
        later("transaction ${untagged.id}") { repo.deleteTransaction(untagged.id) }
        val income = repo.createTransaction(
            TransactionDraft(
                type = TransactionType.DEPOSIT,
                splits = listOf(
                    SplitDraft(date = now(), amount = BigDecimal("777"), description = "$prefix příjem", sourceName = "$prefix Plátce", destinationId = checking.id),
                ),
            ),
        )
        later("transaction ${income.id}") { repo.deleteTransaction(income.id) }
        income.first.sourceId?.let { id -> later("account $id") { mgmt.deleteAccount(id) } }
        // The server's calendar day of the new transactions (their dates carry the server's offset).
        val day = tagged.first.date.toLocalDate()
        val from = day.minusDays(1)
        val to = day.plusDays(1)

        val byCounterparty = extras.expensesByCounterparty(from, to)
        assertTrue(byCounterparty.all { it.amount.signum() > 0 }, "positive amounts")
        val shop = byCounterparty.single { it.id == tagged.first.destinationId && it.currency.code == "CZK" }
        assertAmount("447.10", shop.amount, "both withdrawals to the new expense account")

        val byTag = extras.expensesByTag(from, to)
        assertAmount("432.10", byTag.single { it.name == "$prefix-stat" }.amount, "the tagged withdrawal")
        val withoutTag = byTag.single { it.id == null && it.currency.code == "CZK" }
        assertEquals(ExtrasRules.NO_TAG_NAME, withoutTag.name)
        assertTrue(withoutTag.amount >= BigDecimal("15"), "the untagged withdrawal counts: ${withoutTag.amount}")

        val byRevenue = extras.incomeByRevenue(from, to)
        assertAmount("777", byRevenue.single { it.id == income.first.sourceId }.amount, "deposit from the new revenue account")

        val file = tempFile(".csv")
        try {
            extras.exportTransactionsCsv(from, to, file)
            val row = csvRows(file).single { it["journal_id"] == tagged.first.journalId }
            assertEquals(tagged.id, row["group_id"])
            assertEquals("Withdrawal", row["type"])
            assertEquals("$prefix statistiky, nákup", ExportCsv.unescapeFormula(row.getValue("description")))
            assertAmount("-432.10", BigDecimal(ExportCsv.unescapeFormula(row.getValue("amount"))), "negative amount in the export")
            assertTrue(row.getValue("notes").contains("řádek 2"), "notes with a line break: ${row["notes"]}")

            // One day only: the server needs start < end, the repository asks for day..day+1 and drops the next day.
            extras.exportTransactionsCsv(day, day, file)
            val dayRows = csvRows(file)
            assertTrue(dayRows.any { it["journal_id"] == tagged.first.journalId }, "the new withdrawal is in the day's export")
            assertTrue(dayRows.all { it.getValue("date").startsWith(day.toString()) }, "only rows of $day")
        } finally {
            file.delete()
        }
    }

    /** Records of an exported CSV keyed by the header names (the server's rows have one field fewer than its header). */
    private fun csvRows(file: File): List<Map<String, String>> {
        val reader = CsvRecordReader(StringReader(file.readText(Charsets.UTF_8)))
        val header = reader.next()?.fields ?: return emptyList()
        assertTrue(
            header.containsAll(listOf("group_id", "journal_id", "type", "amount", "description", "date", "notes")),
            "export header: $header",
        )
        return generateSequence { reader.next() }.map { record -> header.zip(record.fields).toMap() }.toList()
    }

    private fun tempFile(suffix: String): File = File.createTempFile("lampyris-live-", suffix).apply { deleteOnExit() }

    /** A valid 4x4 RGB PNG with colours from the run prefix, built by hand (no image library on the JVM test path). */
    private fun tinyPng(): ByteArray {
        val size = 4
        val seed = prefix.hashCode()
        val raw = ByteArrayOutputStream()
        for (y in 0 until size) {
            raw.write(0) // filter type None
            for (x in 0 until size) {
                raw.write((seed shr 16) + x * 40)
                raw.write((seed shr 8) + y * 40)
                raw.write(seed + (x + y) * 20)
            }
        }
        val compressed = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(raw.toByteArray()) } }.toByteArray()
        val png = ByteArrayOutputStream()
        val data = DataOutputStream(png)
        data.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, body: ByteArray) {
            val typeBytes = type.toByteArray(Charsets.US_ASCII)
            data.writeInt(body.size)
            data.write(typeBytes)
            data.write(body)
            data.writeInt(CRC32().apply { update(typeBytes); update(body) }.value.toInt())
        }
        val header = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                writeInt(size)
                writeInt(size)
                write(byteArrayOf(8, 2, 0, 0, 0)) // 8 bit, RGB, deflate, no filter method, no interlace
            }
        }.toByteArray()
        chunk("IHDR", header)
        chunk("IDAT", compressed)
        chunk("IEND", ByteArray(0))
        data.flush()
        return png.toByteArray()
    }

    /** A small ZIP archive (a type Firefly III does not accept). */
    private fun zipBytes(): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("readme.txt"))
            zip.write("$prefix archiv".toByteArray())
            zip.closeEntry()
        }
    }.toByteArray()
}
