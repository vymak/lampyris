package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.CategoryDraft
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
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TagDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.domain.recurrence.parseRepetitionRule
import cz.vymak.lampyris.ui.recurrences.previewOccurrences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class DemoManagementRepositoryTest {

    private val zone: ZoneId = ZoneId.of("Europe/Prague")
    private var now: Instant = Instant.parse("2026-12-10T09:00:00Z")
    private val clock: Clock = object : Clock() {
        override fun getZone(): ZoneId = this@DemoManagementRepositoryTest.zone
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
        override fun instant(): Instant = now
    }
    private val today: LocalDate = LocalDate.of(2026, 12, 10)
    private val monthStart: LocalDate = today.withDayOfMonth(1)
    private val monthEnd: LocalDate = today.withDayOfMonth(today.lengthOfMonth())
    private val historyStart: LocalDate = LocalDate.of(2026, 8, 1)

    private class Fixture(val demo: DemoFireflyRepository, val management: DemoManagementRepository) {
        val demoEmissions = mutableListOf<Unit>()
        val managementEmissions = mutableListOf<Unit>()
    }

    /** Repositories without latency, with collectors counting the emissions of both change flows. */
    private fun TestScope.fixture(): Fixture {
        val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val fixture = Fixture(demo, DemoManagementRepository(demo))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { demo.changes.collect { fixture.demoEmissions += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            fixture.management.changes.collect { fixture.managementEmissions += it }
        }
        return fixture
    }

    private suspend fun allTransactions(demo: DemoFireflyRepository): List<TransactionGroup> {
        val result = mutableListOf<TransactionGroup>()
        var page = 1
        while (true) {
            val current = demo.transactions(page)
            result += current.items
            if (!current.hasMore) break
            page++
        }
        return result
    }

    private inline fun validation(block: () -> Unit): FireflyException.Validation {
        val error = runCatching(block).exceptionOrNull()
        assertTrue(error is FireflyException.Validation, "expected a validation error, got $error")
        return error as FireflyException.Validation
    }

    private inline fun notFound(block: () -> Unit) {
        val error = runCatching(block).exceptionOrNull()
        assertTrue(error is FireflyException.NotFound, "expected NotFound, got $error")
    }

    private fun assertSameAmount(expected: BigDecimal, actual: BigDecimal?, message: String = "") {
        assertNotNull(actual, message)
        assertEquals(0, expected.compareTo(actual), "$message expected $expected but was $actual")
    }

    private fun dates(vararg isoDates: String): List<LocalDate> = isoDates.map { LocalDate.parse(it) }

    private fun assertKeys(error: FireflyException.Validation, vararg keys: String) {
        for (key in keys) assertTrue(key in error.fieldErrors, "missing $key in ${error.fieldErrors}")
        assertTrue(error.message!!.isNotBlank())
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Accounts

    @Test
    fun `account create update and delete round trip`() = runTest {
        val f = fixture()
        val (demo, management) = f.demo to f.management
        val assetsBefore = demo.accounts(AccountListType.ASSET).size

        val noRole = validation { management.createAccount(AccountDraft(name = "Nový účet", type = AccountType.ASSET)) }
        assertKeys(noRole, "account_role")
        val duplicate = validation {
            management.createAccount(AccountDraft(name = "běžný ÚČET", type = AccountType.ASSET, role = AccountRole.DEFAULT))
        }
        assertKeys(duplicate, "name")
        val cash = validation { management.createAccount(AccountDraft(name = "Peněženka", type = AccountType.CASH)) }
        assertKeys(cash, "type")
        val badIban = validation {
            management.createAccount(
                AccountDraft(name = "S IBAN", type = AccountType.ASSET, role = AccountRole.DEFAULT, iban = "CZ00 1234"),
            )
        }
        assertKeys(badIban, "iban")
        val noDate = validation {
            management.createAccount(
                AccountDraft(name = "Bez data", type = AccountType.ASSET, role = AccountRole.DEFAULT, openingBalance = BigDecimal.TEN),
            )
        }
        assertKeys(noDate, "opening_balance_date")
        val card = validation {
            management.createAccount(AccountDraft(name = "Karta 2", type = AccountType.ASSET, role = AccountRole.CREDIT_CARD))
        }
        assertKeys(card, "monthly_payment_date")
        runCurrent()
        assertTrue(f.demoEmissions.isEmpty() && f.managementEmissions.isEmpty(), "failed writes do not emit")

        val created = management.createAccount(
            AccountDraft(
                name = "Dětský účet",
                type = AccountType.ASSET,
                role = AccountRole.SAVING,
                iban = "CZ65 0800 0000 1920 0014 5399",
                openingBalance = BigDecimal("5000"),
                openingBalanceDate = today.minusDays(10),
                groupTitle = DemoSeed.GROUP_SAVINGS,
            ),
        )
        runCurrent()
        assertEquals(1, f.demoEmissions.size, "demo changes")
        assertEquals(1, f.managementEmissions.size, "management changes")
        assertEquals("CZ6508000000192000145399", created.iban)
        assertSameAmount(BigDecimal("5000"), created.balance)
        assertEquals(DemoSeed.GROUP_SAVINGS, created.groupTitle)
        val listed = demo.accounts(AccountListType.ASSET)
        assertEquals(assetsBefore + 1, listed.size)
        assertEquals(created.id, listed.single { it.name == "Dětský účet" }.id)
        assertEquals(management.objectGroups().single { it.title == DemoSeed.GROUP_SAVINGS }.id, created.groupId)
        // The opening balance applies from its date on.
        val history = demo.accountBalanceHistory(today.minusDays(20), today, ChartPeriod.DAY, listOf(created.id)).single()
        assertSameAmount(BigDecimal.ZERO, history.points.first().value)
        assertSameAmount(BigDecimal("5000"), history.points.last().value)

        val draft = management.accountDraft(created.id)
        assertEquals("Dětský účet", draft.name)
        assertEquals(AccountRole.SAVING, draft.role)
        assertEquals("CZK", draft.currencyCode)
        assertSameAmount(BigDecimal("5000"), draft.openingBalance)
        assertEquals(today.minusDays(10), draft.openingBalanceDate)
        assertEquals(DemoSeed.GROUP_SAVINGS, draft.groupTitle)

        val updated = management.updateAccount(
            created.id,
            draft.copy(name = "Účet pro děti", groupTitle = "Děti", type = AccountType.EXPENSE),
        )
        assertEquals(AccountType.ASSET, updated.type, "the family never changes")
        assertEquals("Účet pro děti", updated.name)
        assertEquals("Děti", updated.groupTitle)
        assertEquals(listOf(DemoSeed.GROUP_HOME, DemoSeed.GROUP_SAVINGS, "Děti"), management.objectGroups().map { it.title })
        val sameIban = validation {
            management.createAccount(
                AccountDraft(name = "Jiný", type = AccountType.ASSET, role = AccountRole.DEFAULT, iban = "CZ6508000000192000145399"),
            )
        }
        assertKeys(sameIban, "iban")

        // A seeded account keeps its opening balance "before all history" when saved unchanged.
        val checkingDraft = management.accountDraft("1")
        assertEquals(historyStart.minusDays(1), checkingDraft.openingBalanceDate)
        val checkingBefore = demo.account("1")
        management.updateAccount("1", checkingDraft.copy(notes = "Hlavní účet"))
        assertSameAmount(checkingBefore.balance, demo.account("1").balance)
        assertEquals("Hlavní účet", demo.account("1").notes)
        assertEquals("CZ1120100000002801234567", checkingDraft.iban)
        // Every seeded account can be saved unchanged (the credit card has its payment day, loans their interest).
        for (account in demo.accounts(AccountListType.ALL)) management.updateAccount(account.id, management.accountDraft(account.id))
        assertSameAmount(checkingBefore.balance, demo.account("1").balance)

        management.deleteAccount(created.id)
        notFound { demo.account(created.id) }
        notFound { management.deleteAccount(created.id) }
        assertEquals(assetsBefore, demo.accounts(AccountListType.ASSET).size)
        runCurrent()
        val writes = 4 + demo.accounts(AccountListType.ALL).size + 1
        assertEquals(writes, f.demoEmissions.size)
        assertEquals(writes, f.managementEmissions.size)
        assertEquals(DemoCurrencies.all, management.currencies())
    }

    @Test
    fun `liabilities get the sign from their direction and expense accounts the primary currency`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val missing = validation { management.createAccount(AccountDraft(name = "Půjčka od táty", type = AccountType.LIABILITY)) }
        assertKeys(missing, "liability_type", "liability_direction")

        val debt = management.createAccount(
            AccountDraft(
                name = "Půjčka od táty",
                type = AccountType.LIABILITY,
                openingBalance = BigDecimal("50000"),
                openingBalanceDate = today.minusMonths(1),
                liabilityType = LiabilityType.DEBT,
                liabilityDirection = LiabilityDirection.DEBIT,
                interest = BigDecimal("2.5"),
            ),
        )
        assertSameAmount(BigDecimal("-50000"), debt.balance)
        assertEquals("debt", debt.liabilityType)
        assertTrue(demo.accounts(AccountListType.LIABILITIES).any { it.id == debt.id })
        assertSameAmount(BigDecimal("50000"), management.accountDraft(debt.id).openingBalance, "the draft shows a positive amount")
        val switched = management.updateAccount(debt.id, management.accountDraft(debt.id).copy(liabilityType = LiabilityType.LOAN))
        assertEquals("loan", switched.liabilityType)

        val owed = management.createAccount(
            AccountDraft(
                name = "Dluží mi soused",
                type = AccountType.LIABILITY,
                openingBalance = BigDecimal("1200"),
                openingBalanceDate = today,
                liabilityType = LiabilityType.LOAN,
                liabilityDirection = LiabilityDirection.CREDIT,
            ),
        )
        assertSameAmount(BigDecimal("1200"), owed.balance)

        val shop = management.createAccount(AccountDraft(name = "Řeznictví", type = AccountType.EXPENSE, currencyCode = "EUR"))
        assertEquals("CZK", shop.currency.code)
        assertNull(shop.order)
        assertTrue(demo.autocompleteAccounts("řezn", listOf("Expense account")).any { it.id == shop.id })
    }

    @Test
    fun `deleting an account removes its transactions recurrences and piggy bank shares`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val before = allTransactions(demo)
        val checkingBefore = demo.account("1").balance
        val savingsId = "2"
        val toSavings = before.flatMap { it.splits }.filter { it.sourceId == "1" && it.destinationId == savingsId }
            .fold(BigDecimal.ZERO) { sum, split -> sum + split.amount }
        assertTrue(toSavings.signum() > 0)
        val touchingSavings = before.count { group -> group.splits.any { it.sourceId == savingsId || it.destinationId == savingsId } }

        management.deleteAccount(savingsId)
        val after = allTransactions(demo)
        assertEquals(before.size - touchingSavings, after.size)
        assertTrue(after.none { group -> group.splits.any { it.sourceId == savingsId || it.destinationId == savingsId } })
        assertSameAmount(checkingBefore + toSavings, demo.account("1").balance, "transfers to savings are gone too")
        notFound { demo.accountTransactions(savingsId, 1) }
        // Piggy banks only on the savings account are gone; the laptop keeps its share on the checking account.
        val piggyBanks = demo.piggyBanks()
        assertEquals(listOf("Nový notebook"), piggyBanks.map { it.name })
        assertEquals(listOf("1"), piggyBanks.single().accounts.map { it.accountId })
        assertSameAmount(BigDecimal("4000"), piggyBanks.single().currentAmount)
        assertEquals(4, management.recurrences().size, "no recurrence used the savings account")

        management.deleteAccount("1")
        assertEquals(listOf(DemoSeed.RECURRENCE_POCKET_MONEY), management.recurrences().map { it.title })
        assertTrue(demo.piggyBanks().isEmpty())
        val remaining = allTransactions(demo)
        assertTrue(remaining.none { group -> group.splits.any { it.sourceId == "1" || it.destinationId == "1" } })
        // Balances stay consistent: every remaining account = opening + its remaining transactions.
        val cash = demo.account("3")
        var expected = DemoSeed.OPENING_BALANCES.getValue(DemoSeed.CASH)
        for (split in remaining.flatMap { it.splits }) {
            if (split.sourceId == cash.id) expected -= split.amount
            if (split.destinationId == cash.id) expected += split.amount
        }
        assertSameAmount(expected, cash.balance)
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Categories, tags, object groups

    @Test
    fun `a blank category query lists every category, a search only the first suggestions`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        repeat(DEMO_AUTOCOMPLETE_LIMIT + 5) { management.createCategory(CategoryDraft(name = "Extra kategorie $it")) }
        val total = demo.categories(monthStart, monthEnd).size
        assertTrue(total > DEMO_AUTOCOMPLETE_LIMIT)
        // The AI receipt prompt and the pickers ask with a blank query and need the whole list.
        assertEquals(total, demo.autocompleteCategories("").size)
        assertEquals(DEMO_AUTOCOMPLETE_LIMIT, demo.autocompleteCategories("Extra").size)
    }

    @Test
    fun `categories round trip renames transactions and rules`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        assertKeys(validation { management.createCategory(CategoryDraft(name = "POTRAVINY")) }, "name")
        assertKeys(validation { management.createCategory(CategoryDraft(name = "  ")) }, "name")

        val gifts = management.createCategory(
            CategoryDraft(name = "Dárky", notes = "Narozeniny\na Vánoce", groupTitle = DemoSeed.GROUP_HOME),
        )
        assertEquals(DemoSeed.GROUP_HOME, gifts.groupTitle)
        val listed = demo.categories(monthStart, monthEnd).single { it.id == gifts.id }
        assertEquals("Narozeniny\na Vánoce", listed.notes)
        assertTrue(demo.autocompleteCategories("dár").any { it.id == gifts.id })

        val groceries = demo.categories(historyStart, today).single { it.name == DemoSeed.CAT_GROCERIES }
        val renamed = management.updateCategory(groceries.id, CategoryDraft(name = "Jídlo domů", groupTitle = ""))
        assertNull(renamed.groupTitle, "\"\" removes the group")
        val page = demo.categoryTransactions(groceries.id, 1, historyStart, today)
        assertTrue(page.total > 0)
        assertTrue(page.items.flatMap { it.splits }.filter { it.categoryId == groceries.id }.all { it.categoryName == "Jídlo domů" })
        val supermarketRule = management.rules().single { it.title == "Supermarket" }
        assertTrue(
            supermarketRule.actions.any { it.type == "set_category" && it.value == "Jídlo domů" },
            "rule actions follow the rename",
        )

        val fun_ = demo.categories(historyStart, today).single { it.name == DemoSeed.CAT_ENTERTAINMENT }
        management.deleteCategory(fun_.id)
        assertTrue(demo.categories(historyStart, today).none { it.id == fun_.id })
        assertTrue(allTransactions(demo).flatMap { it.splits }.none { it.categoryId == fun_.id })
        assertTrue(demo.expensesByCategory(historyStart, today).none { it.name == DemoSeed.CAT_ENTERTAINMENT })
        notFound { management.deleteCategory(fun_.id) }
        notFound { demo.categoryTransactions(fun_.id, 1, historyStart, today) }
    }

    @Test
    fun `tags round trip with tag transactions`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        assertKeys(validation { management.createTag(TagDraft(name = "PRÁCE")) }, "tag")
        val christmas = management.createTag(
            TagDraft(name = "Vánoce", description = "Dárky\na cukroví", date = LocalDate.of(2026, 12, 24)),
        )
        assertEquals("Dárky a cukroví", christmas.description, "line breaks are removed like on the server")
        assertTrue(demo.tags().any { it.id == christmas.id && it.date == LocalDate.of(2026, 12, 24) })
        assertEquals(0, management.tagTransactions(christmas.id, 1).total)

        val work = demo.tags().single { it.name == DemoSeed.TAG_WORK }
        val tagged = management.tagTransactions(work.id, 1)
        assertTrue(tagged.total > 0)
        management.updateTag(work.id, TagDraft(name = "zaměstnání"))
        val retagged = management.tagTransactions(work.id, 1)
        assertEquals(tagged.total, retagged.total)
        assertTrue(retagged.items.all { group -> group.splits.any { "zaměstnání" in it.tags } })
        assertTrue(allTransactions(demo).flatMap { it.splits }.none { DemoSeed.TAG_WORK in it.tags })

        management.deleteTag(work.id)
        assertTrue(allTransactions(demo).flatMap { it.splits }.none { "zaměstnání" in it.tags })
        notFound { management.tagTransactions(work.id, 1) }
    }

    @Test
    fun `object groups are seeded renamed reordered and deleting one detaches its members`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val groups = management.objectGroups()
        assertEquals(listOf(DemoSeed.GROUP_HOME, DemoSeed.GROUP_SAVINGS), groups.map { it.title })
        assertEquals(listOf(1, 2), groups.map { it.order })
        val home = groups.first()
        val members = management.objectGroupMembers(home.id)
        assertEquals(setOf(DemoSeed.CHECKING, DemoSeed.CASH, DemoSeed.CREDIT_CARD), members.accounts.map { it.name }.toSet())
        assertEquals(4, members.categories.size)
        assertEquals(listOf("Nový notebook"), members.piggyBanks.map { it.name })
        assertEquals(setOf("Mobilní tarif", "Streamovací služba"), members.subscriptions.map { it.name }.toSet())
        assertFalse(members.isEmpty)
        // The existing lists carry the group too.
        assertEquals(home.id, demo.accounts(AccountListType.ASSET).single { it.name == DemoSeed.CHECKING }.groupId)
        assertEquals(DemoSeed.GROUP_SAVINGS, demo.piggyBanks().single { it.name == "Rezerva" }.groupTitle)
        assertEquals(DemoSeed.GROUP_HOME, demo.subscriptions(monthStart, monthEnd).single { it.name == "Mobilní tarif" }.groupTitle)
        assertEquals(DemoSeed.GROUP_HOME, demo.categories(monthStart, monthEnd).single { it.name == DemoSeed.CAT_ENERGY }.groupTitle)

        assertKeys(validation { management.updateObjectGroup(home.id, "spoření") }, "title")
        assertKeys(validation { management.updateObjectGroup(home.id, " ") }, "title")
        val savings = management.updateObjectGroup(groups[1].id, "Úspory", order = 1)
        assertEquals(1, savings.order)
        assertEquals(listOf("Úspory", DemoSeed.GROUP_HOME), management.objectGroups().map { it.title })
        assertEquals("Úspory", demo.accounts(AccountListType.ASSET).single { it.name == DemoSeed.SAVINGS }.groupTitle)

        management.deleteObjectGroup(home.id)
        assertEquals(listOf("Úspory" to 1), management.objectGroups().map { it.title to it.order })
        assertTrue(demo.accounts(AccountListType.ALL).none { it.groupId == home.id })
        assertNull(demo.accounts(AccountListType.ASSET).single { it.name == DemoSeed.CHECKING }.groupTitle)
        assertTrue(demo.categories(monthStart, monthEnd).none { it.groupId == home.id })
        assertTrue(demo.piggyBanks().none { it.groupId == home.id })
        assertTrue(demo.subscriptions(monthStart, monthEnd).none { it.groupId == home.id })
        notFound { management.objectGroupMembers(home.id) }
        notFound { management.deleteObjectGroup(home.id) }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Budgets

    @Test
    fun `budgets round trip with auto budget and limits`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        assertKeys(validation { management.createBudget(BudgetDraft(name = "jídlo")) }, "name")
        assertKeys(
            validation { management.createBudget(BudgetDraft(name = "Dovolená", autoBudgetType = AutoBudgetType.RESET)) },
            "auto_budget_amount",
        )

        val holiday = management.createBudget(
            BudgetDraft(name = "Dovolená", autoBudgetType = AutoBudgetType.RESET, autoBudgetAmount = BigDecimal("5000")),
        )
        assertEquals("reset", holiday.autoBudgetType)
        assertEquals("monthly", holiday.autoBudgetPeriod)
        val limit = holiday.limits.single()
        assertEquals(monthStart to monthEnd, limit.start to limit.end)
        assertSameAmount(BigDecimal("5000"), limit.amount)
        assertTrue(demo.budgets(monthStart.minusMonths(1), monthStart.minusDays(1)).single { it.id == holiday.id }.limits.isEmpty(),
            "no limits before the budget existed")
        assertEquals(5, demo.budgets(monthStart, monthEnd).size)
        val draft = management.budgetDraft(holiday.id)
        assertEquals(AutoBudgetType.RESET, draft.autoBudgetType)
        assertSameAmount(BigDecimal("5000"), draft.autoBudgetAmount)
        assertEquals("CZK", draft.autoBudgetCurrencyCode)

        val plain = management.createBudget(BudgetDraft(name = "Rezerva na opravy", notes = "Bez\nlimitu"))
        assertNull(plain.autoBudgetType)
        assertTrue(plain.limits.isEmpty())
        assertEquals("Bez limitu", plain.notes)

        // Setting the amount of the current month replaces the automatic limit; null deletes it.
        val food = demo.budgets(monthStart, monthEnd).single { it.name == DemoSeed.BUDGET_FOOD }
        val leftBefore = demo.summary(monthStart, monthEnd).leftToSpend.first().amount
        val set = management.setBudgetLimit(food.id, monthStart, monthEnd, BigDecimal("12000"))
        assertNotNull(set)
        assertSameAmount(BigDecimal("12000"), management.budget(food.id).limits.single().amount)
        assertSameAmount(leftBefore + BigDecimal("3000"), demo.summary(monthStart, monthEnd).leftToSpend.first().amount)
        assertSameAmount(food.spent.single().amount, set!!.spent)
        assertNull(management.setBudgetLimit(food.id, monthStart, monthEnd, null))
        assertTrue(management.budget(food.id).limits.isEmpty(), "deleted, also the automatic one")
        val previousMonth = demo.budgets(monthStart.minusMonths(1), monthStart.minusDays(1)).single { it.id == food.id }
        assertSameAmount(BigDecimal("9000"), previousMonth.limits.single().amount, "other months unchanged")
        assertKeys(validation { management.setBudgetLimit(food.id, monthEnd, monthStart, BigDecimal.TEN) }, "start")
        notFound { management.setBudgetLimit("999", monthStart, monthEnd, BigDecimal.TEN) }

        // A changed auto-budget keeps the limits that exist and applies from the next period on, once it has begun.
        val transport = demo.budgets(monthStart, monthEnd).single { it.name == DemoSeed.BUDGET_TRANSPORT }
        management.updateBudget(transport.id, management.budgetDraft(transport.id).copy(autoBudgetAmount = BigDecimal("4200")))
        assertSameAmount(BigDecimal("3500"), management.budget(transport.id).limits.single().amount)
        suspend fun nextMonth(id: String) = demo.budgets(monthStart.plusMonths(1), monthEnd.plusMonths(1)).single { it.id == id }
        assertTrue(demo.budgets(monthStart.plusMonths(1), monthEnd.plusMonths(1)).all { it.limits.isEmpty() })
        now = Instant.parse("2027-01-01T09:00:00Z")
        assertSameAmount(BigDecimal("4200"), nextMonth(transport.id).limits.single().amount)
        assertSameAmount(BigDecimal("9000"), nextMonth(food.id).limits.single().amount, "the removed one was only December's")
        assertTrue(demo.budgets(monthStart, monthEnd).single { it.id == food.id }.limits.isEmpty())
        now = Instant.parse("2026-12-10T09:00:00Z")

        // Renaming renames transactions and rules; deleting clears the budget from transactions.
        val renamed = management.updateBudget(food.id, management.budgetDraft(food.id).copy(name = "Strava"))
        assertEquals("Strava", renamed.name)
        assertTrue(management.rules().single { it.title == "Pekárna" }.actions.any { it.type == "set_budget" && it.value == "Strava" })
        assertTrue(
            demo.budgetTransactions(food.id, 1, monthStart, monthEnd).items.flatMap { it.splits }
                .filter { it.budgetId == food.id }.all { it.budgetName == "Strava" },
        )
        management.deleteBudget(food.id)
        notFound { management.budget(food.id) }
        notFound { demo.budgetTransactions(food.id, 1, monthStart, monthEnd) }
        assertTrue(allTransactions(demo).flatMap { it.splits }.none { it.budgetId == food.id })
        assertTrue(demo.budgets(monthStart, monthEnd).none { it.id == food.id })
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Subscriptions and piggy banks

    @Test
    fun `subscriptions round trip`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        fun draft(name: String = "Internet") = SubscriptionDraft(
            name = name,
            amountMin = BigDecimal("599"),
            amountMax = BigDecimal("599"),
            date = LocalDate.of(2026, 12, 20),
            repeatFrequency = RepeatFrequency.MONTHLY,
        )
        assertKeys(validation { management.createSubscription(draft().copy(amountMin = BigDecimal("700"))) }, "amount_min")
        assertKeys(validation { management.createSubscription(draft().copy(endDate = LocalDate.of(2026, 12, 1))) }, "end_date")
        assertKeys(validation { management.createSubscription(draft(name = "posilovna")) }, "name")
        assertKeys(validation { management.createSubscription(draft().copy(amountMax = BigDecimal.ZERO)) }, "amount_max")

        val internet = management.createSubscription(draft().copy(groupTitle = DemoSeed.GROUP_HOME, notes = "Optika"))
        assertEquals(dates("2026-12-20"), internet.payDates)
        assertEquals(DemoSeed.GROUP_HOME, internet.groupTitle)
        assertTrue(demo.subscriptions(monthStart, monthEnd).any { it.id == internet.id })
        assertSameAmount(BigDecimal("-1048"), demo.summary(monthStart, monthEnd).billsUnpaid.first().amount, "449 + 599 expected")
        assertEquals(
            draft().copy(
                amountMin = BigDecimal("599.00"),
                amountMax = BigDecimal("599.00"),
                groupTitle = DemoSeed.GROUP_HOME,
                notes = "Optika",
                currencyCode = "CZK",
            ),
            management.subscriptionDraft(internet.id),
        )

        val gym = demo.subscriptions(monthStart, monthEnd).single { it.name == "Posilovna" }
        management.updateSubscription(gym.id, management.subscriptionDraft(gym.id).copy(name = "Fitko"))
        val gymSplits = allTransactions(demo).flatMap { it.splits }.filter { it.subscriptionId == gym.id }
        assertTrue(gymSplits.isNotEmpty() && gymSplits.all { it.subscriptionName == "Fitko" })
        assertTrue(management.rules().single { it.title == "Posilovna" }.actions.any { it.type == "link_to_bill" && it.value == "Fitko" })
        assertNull(gym.updatedOn)
        assertNotNull(demo.subscriptions(monthStart, monthEnd).single { it.id == gym.id }.updatedOn, "the day it was changed")

        management.deleteSubscription(gym.id)
        assertTrue(demo.subscriptions(monthStart, monthEnd).none { it.id == gym.id })
        assertTrue(allTransactions(demo).flatMap { it.splits }.none { it.subscriptionId == gym.id }, "transactions stay without the link")
        notFound { management.subscriptionDraft(gym.id) }
    }

    @Test
    fun `piggy banks round trip`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val draft = PiggyBankDraft(name = "Nové kolo", accountIds = listOf("1"), targetAmount = BigDecimal("15000"))
        assertKeys(validation { management.createPiggyBank(draft.copy(accountIds = emptyList())) }, "accounts")
        assertKeys(validation { management.createPiggyBank(draft.copy(accountIds = listOf("1", "5"))) }, "accounts")
        assertKeys(validation { management.createPiggyBank(draft.copy(accountIds = listOf("11"))) }, "accounts.0.account_id")
        assertKeys(validation { management.createPiggyBank(draft.copy(name = "REZERVA")) }, "name")
        assertKeys(validation { management.createPiggyBank(draft.copy(startDate = today, targetDate = today)) }, "target_date")

        val bike = management.createPiggyBank(draft.copy(groupTitle = "Sport"))
        assertEquals(today, bike.startDate)
        assertSameAmount(BigDecimal.ZERO, bike.currentAmount)
        assertEquals("Sport", bike.groupTitle)
        assertEquals(4, demo.piggyBanks().size)
        demo.changePiggyBankAmount(bike.id, "1", BigDecimal("2000"))

        val moved = management.updatePiggyBank(bike.id, management.piggyBankDraft(bike.id).copy(accountIds = listOf("1", "2")))
        assertEquals(listOf("1", "2"), moved.accounts.map { it.accountId })
        assertSameAmount(BigDecimal("2000"), moved.currentAmount, "kept accounts keep their money")

        val holiday = demo.piggyBanks().single { it.name == "Dovolená u moře" }
        val low = management.piggyBankDraft(holiday.id).copy(targetAmount = BigDecimal("10000"))
        assertKeys(validation { management.updatePiggyBank(holiday.id, low) }, "target_amount")
        assertKeys(validation { management.updatePiggyBank(bike.id, management.piggyBankDraft(bike.id).copy(accountIds = listOf("2"))) }, "accounts")
        val lowered = management.updatePiggyBank(holiday.id, low.copy(moneyRemovalConfirmed = true))
        assertSameAmount(BigDecimal("10000"), lowered.currentAmount, "the excess over a lower target is removed")
        assertEquals(100.0, lowered.percentage!!, 0.001)
        val noTarget = management.updatePiggyBank(holiday.id, management.piggyBankDraft(holiday.id).copy(targetAmount = null))
        assertNull(noTarget.targetAmount)

        management.deletePiggyBank(bike.id)
        assertEquals(3, demo.piggyBanks().size)
        notFound { management.piggyBankDraft(bike.id) }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Rules

    @Test
    fun `seeded rules test and apply`() = runTest {
        val f = fixture()
        val (demo, management) = f.demo to f.management
        assertEquals(listOf(DemoSeed.RULE_GROUP_DEFAULT, DemoSeed.RULE_GROUP_SHOPPING), management.ruleGroups().map { it.title })
        val rules = management.rules()
        assertEquals(7, rules.size)
        assertEquals(listOf(DemoSeed.RULE_GROUP_DEFAULT), rules.take(4).map { it.groupTitle }.distinct())
        assertEquals(listOf(1, 2, 3, 4, 1, 2, 3), rules.map { it.order })

        val small = rules.single { it.title == DemoSeed.RULE_SMALL_PURCHASES }
        assertEquals(RuleTriggerMoment.MANUAL, small.moment)
        val preview = management.testRule(small.id, historyStart, today)
        assertTrue(preview.isNotEmpty())
        for (group in preview) {
            assertTrue(group.splits.any { it.type == TransactionType.WITHDRAWAL && it.categoryId == null && it.amount <= BigDecimal(200) })
        }
        runCurrent()
        assertTrue(f.demoEmissions.isEmpty(), "testing changes nothing")
        assertEquals(preview, management.testRule(small.id, historyStart, today), "test is repeatable")
        val outside = management.testRule(small.id, today.plusDays(1), today.plusDays(30))
        assertTrue(outside.isEmpty(), "date range is honoured")

        management.applyRule(small.id, historyStart, today)
        runCurrent()
        assertEquals(1, f.demoEmissions.size)
        assertEquals(1, f.managementEmissions.size)
        for (group in preview) {
            assertEquals(DemoSeed.CAT_OTHER, demo.transaction(group.id).first.categoryName)
        }
        assertTrue(management.testRule(small.id, historyStart, today).isEmpty(), "nothing left to change")

        // Prohibited trigger: fuel bought on the holiday (tag "dovolená") is excluded.
        val fuel = management.testRule(rules.single { it.title == "Tankování mimo dovolenou" }.id, historyStart, today)
        assertTrue(fuel.isNotEmpty())
        assertTrue(fuel.all { group -> group.splits.any { "Tankování" in it.description } })
        assertTrue(fuel.none { group -> group.splits.any { DemoSeed.TAG_HOLIDAY in it.tags } })
        val allFuel = allTransactions(demo).filter { group -> group.splits.any { "Tankování" in it.description } }
        assertEquals(allFuel.count { group -> group.splits.none { DemoSeed.TAG_HOLIDAY in it.tags } }, fuel.size)

        // Non-strict: any trigger is enough.
        val supermarket = management.testRule(rules.single { it.title == "Supermarket" }.id, historyStart, today)
        assertTrue(supermarket.isNotEmpty())
        assertTrue(
            supermarket.all { group ->
                group.splits.any { it.destinationName!!.contains("Supermarket") || it.description.contains("Supermarket") }
            },
        )

        // A group test is the union of its rules.
        val shopping = management.ruleGroups().single { it.title == DemoSeed.RULE_GROUP_SHOPPING }
        val union = rules.filter { it.groupId == shopping.id }
            .flatMap { management.testRule(it.id, historyStart, today) }
            .map { it.id }
            .toSet()
        assertEquals(union, management.testRuleGroup(shopping.id, historyStart, today).map { it.id }.toSet())
        notFound { management.testRule("999", historyStart, today) }
    }

    @Test
    fun `rules run on what the demo saves`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        fun payment(description: String, journalId: String? = null) = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            splits = listOf(
                SplitDraft(
                    journalId = journalId, date = today.atTime(9, 0).atZone(zone).toOffsetDateTime(), amount = BigDecimal("320"),
                    description = description, sourceId = "1", destinationName = "Neznámý obchod",
                ),
            ),
        )
        val shop = demo.createTransaction(payment("Supermarket Albert"))
        assertEquals(DemoSeed.CAT_GROCERIES to DemoSeed.BUDGET_FOOD, shop.first.categoryName to shop.first.budgetName)
        assertEquals(shop, demo.transaction(shop.id))
        assertNull(demo.createTransaction(payment("Něco jiného")).first.categoryName, "the rule for small purchases is run by hand")
        // The seeded rules are for new transactions, not for edits.
        assertNull(demo.updateTransaction(shop.id, payment("Supermarket Billa", shop.first.journalId)).first.categoryName)
        assertEquals(7, management.rules().size)
    }

    @Test
    fun `rule create validation apply move and delete`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val shopping = management.ruleGroups().single { it.title == DemoSeed.RULE_GROUP_SHOPPING }
        val trigger = RuleTrigger(type = "description_contains", value = "Káva")
        val action = RuleAction(type = "add_tag", value = "kavárna")
        fun draft(
            triggers: List<RuleTrigger> = listOf(trigger, RuleTrigger(type = "amount_more", value = "100")),
            actions: List<RuleAction> = listOf(action),
        ) = RuleDraft(groupId = shopping.id, title = "Kavárny", triggers = triggers, actions = actions)

        assertKeys(validation { management.createRule(draft(triggers = listOf(trigger.copy(active = false)))) }, "triggers.0.active")
        assertKeys(validation { management.createRule(draft(actions = emptyList())) }, "title")
        assertKeys(validation { management.createRule(draft(triggers = emptyList())) }, "title")
        assertKeys(validation { management.createRule(draft(actions = listOf(RuleAction("set_budget", "Neexistuje")))) }, "actions.0.value")
        assertKeys(validation { management.createRule(draft(actions = listOf(RuleAction("append_description", "!")))) }, "actions.0.type")
        assertKeys(validation { management.createRule(draft(triggers = listOf(RuleTrigger("no_such_trigger", "x")))) }, "triggers.0.type")
        assertKeys(validation { management.createRule(draft(triggers = listOf(RuleTrigger("amount_more", "sto")))) }, "triggers.0.value")
        assertKeys(validation { management.createRule(draft(triggers = listOf(RuleTrigger("description_is", " ")))) }, "triggers.0.value")
        assertKeys(validation { management.createRule(draft().copy(title = "pekárna")) }, "title")
        assertKeys(validation { management.createRule(draft().copy(groupId = "999")) }, "rule_group_id")

        val rule = management.createRule(
            draft(triggers = listOf(trigger, RuleTrigger("amount_more", "100"), RuleTrigger("has_no_tag", "true"))),
        )
        assertEquals("has_no_tag", rule.triggers.last().type)
        val noTrue = draft(triggers = listOf(RuleTrigger("has_no_tag", "ano"))).copy(title = "X")
        assertKeys(validation { management.createRule(noTrue) }, "triggers.0.value")
        assertEquals(4, rule.order)
        assertEquals(shopping.title, rule.groupTitle)
        val matches = management.testRule(rule.id, historyStart, today)
        assertTrue(matches.isNotEmpty())
        assertTrue(
            matches.all { group ->
                group.splits.any { it.description.contains("káva", ignoreCase = true) && it.amount >= BigDecimal(100) }
            },
        )

        management.applyRule(rule.id, historyStart, today)
        assertTrue(demo.tags().any { it.name == "kavárna" }, "add_tag creates the tag")
        assertTrue(matches.all { group -> "kavárna" in demo.transaction(group.id).first.tags })

        // Inactive rules do nothing when applied.
        val inactive = management.updateRule(rule.id, draft().copy(active = false, actions = listOf(RuleAction("set_description", "Kafe"))))
        assertFalse(inactive.active)
        management.applyRule(rule.id, historyStart, today)
        assertTrue(matches.none { demo.transaction(it.id).first.description == "Kafe" })

        management.moveRule(rule.id, -1)
        assertEquals(listOf("Supermarket", "Pekárna", "Kavárny", "Tankování mimo dovolenou"),
            management.rules().filter { it.groupId == shopping.id }.map { it.title })
        management.moveRule(rule.id, -10)
        assertEquals("Kavárny", management.rules().first { it.groupId == shopping.id }.title)
        assertEquals(listOf(1, 2, 3, 4), management.rules().filter { it.groupId == shopping.id }.map { it.order })

        val newGroup = management.createRuleGroup(RuleGroupDraft(title = "Ostatní pravidla", description = "Pokusy"))
        assertEquals(3, newGroup.order)
        assertKeys(validation { management.createRuleGroup(RuleGroupDraft(title = "nákupy")) }, "title")
        val moved = management.updateRule(rule.id, draft().copy(groupId = newGroup.id))
        assertEquals(1, moved.order)
        assertEquals(listOf(1, 2, 3), management.rules().filter { it.groupId == shopping.id }.map { it.order })

        management.deleteRule(rule.id)
        notFound { management.rule(rule.id) }
        val defaults = management.ruleGroups().single { it.title == DemoSeed.RULE_GROUP_DEFAULT }
        management.deleteRuleGroup(defaults.id)
        assertEquals(
            listOf(DemoSeed.RULE_GROUP_SHOPPING to 1, "Ostatní pravidla" to 2),
            management.ruleGroups().map { it.title to it.order },
        )
        assertTrue(management.rules().none { it.groupId == defaults.id })
        assertTrue(management.testRuleGroup(newGroup.id, historyStart, today).isEmpty(), "no active rules")
    }

    @Test
    fun `set_amount rule leaves reconciled splits alone`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val shopping = management.ruleGroups().single { it.title == DemoSeed.RULE_GROUP_SHOPPING }
        val rule = management.createRule(
            RuleDraft(
                groupId = shopping.id,
                title = "Pevná káva",
                triggers = listOf(RuleTrigger("description_contains", "Káva")),
                actions = listOf(RuleAction("set_amount", "42")),
            ),
        )
        val matches = management.testRule(rule.id, historyStart, today)
            .filter { group -> group.splits.size == 1 && group.splits.single().foreignAmount == null }
        assertTrue(matches.size >= 2)
        val reconciled = matches.first()
        val split = reconciled.splits.single()
        demo.updateTransactions(listOf(reconciled.id), BulkChange.SetReconciled(setOf(split.journalId), reconciled = true))

        management.applyRule(rule.id, historyStart, today)
        assertEquals(split.amount, demo.transaction(reconciled.id).first.amount, "reconciled amount is kept")
        assertTrue(demo.transaction(reconciled.id).first.reconciled)
        assertEquals(0, BigDecimal(42).compareTo(demo.transaction(matches[1].id).first.amount))
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Recurrences

    @Test
    fun `seeded recurrences have next occurrences with weekend handling`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val recurrences = management.recurrences()
        assertEquals(
            listOf(
                DemoSeed.RECURRENCE_POCKET_MONEY,
                DemoSeed.RECURRENCE_PHONE,
                DemoSeed.RECURRENCE_MORTGAGE,
                DemoSeed.RECURRENCE_INSURANCE,
            ),
            recurrences.map { it.title },
            "sorted by next occurrence",
        )
        val phone = recurrences.single { it.title == DemoSeed.RECURRENCE_PHONE }
        val phoneRepetition = phone.repetitions.single()
        assertEquals(WeekendHandling.PREVIOUS_FRIDAY, phoneRepetition.weekend)
        // 12 December 2026 is a Saturday, so it moves to Friday the 11th.
        assertEquals(
            dates("2026-12-11", "2027-01-12", "2027-02-12", "2027-03-12", "2027-04-12"),
            phoneRepetition.occurrences,
        )
        assertEquals("Každý měsíc, 12. den", phoneRepetition.description)
        assertEquals("Mobilní tarif", phone.transactions.single().subscriptionName)
        assertEquals(DemoSeed.CHECKING, phone.transactions.single().sourceName)

        val insurance = recurrences.single { it.title == DemoSeed.RECURRENCE_INSURANCE }
        assertEquals(
            dates("2027-09-22", "2028-09-22", "2029-09-24", "2030-09-23", "2031-09-22"),
            insurance.repetitions.single().occurrences,
            "next Monday for weekend dates",
        )
        val pocketMoney = recurrences.first()
        assertEquals(5, pocketMoney.repetitions.single().occurrences.size)
        assertTrue(pocketMoney.repetitions.single().occurrences.all { it.dayOfWeek == DayOfWeek.FRIDAY && it.isAfter(today) })
        assertEquals("Každý týden v pátek", pocketMoney.repetitions.single().description)

        val mortgage = recurrences.single { it.title == DemoSeed.RECURRENCE_MORTGAGE }
        assertEquals(LocalDate.of(2026, 12, 15), mortgage.nextOccurrence)
        assertEquals(LocalDate.of(2026, 11, 15), mortgage.latestDate)
        val history = management.recurrenceTransactions(mortgage.id, 1)
        assertEquals(4, history.total)
        assertTrue(history.items.all { it.first.description == "Splátka hypotéky" })
        assertEquals(mortgage, management.recurrence(mortgage.id))
        assertTrue(demo.searchTransactions("Splátka hypotéky", 1).total >= 4)
        notFound { management.recurrence("999") }
    }

    @Test
    fun `recurrence occurrences honour weekend handling skip and count`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val pocket = demo.accounts(AccountListType.EXPENSE).single { it.name == "Kapesné" }
        fun draft(
            moment: String = "31",
            weekend: WeekendHandling = WeekendHandling.SKIP,
            type: RepetitionType = RepetitionType.MONTHLY,
            title: String = "Nájem garáže",
        ) = RecurrenceDraft(
            type = TransactionType.WITHDRAWAL,
            title = title,
            firstDate = LocalDate.of(2027, 1, 1),
            repetitionType = type,
            repetitionMoment = moment,
            weekend = weekend,
            amount = BigDecimal("1500"),
            transactionDescription = "Nájem garáže",
            sourceId = "1",
            destinationId = pocket.id,
        )

        val skip = management.createRecurrence(draft())
        // Jan 31 and Feb 28 2027 are Sundays and Jul 31 a Saturday: skipped.
        assertEquals(
            dates("2027-03-31", "2027-04-30", "2027-05-31", "2027-06-30", "2027-08-31"),
            skip.repetitions.single().occurrences,
        )
        assertEquals("Každý měsíc, 31. den", skip.repetitions.single().description)
        val monday = management.createRecurrence(draft(weekend = WeekendHandling.NEXT_MONDAY, title = "Pondělí"))
        assertEquals(
            dates("2027-02-01", "2027-03-01", "2027-03-31", "2027-04-30", "2027-05-31"),
            monday.repetitions.single().occurrences,
        )
        val friday = management.createRecurrence(draft(weekend = WeekendHandling.PREVIOUS_FRIDAY, title = "Pátek"))
        assertEquals(LocalDate.of(2027, 1, 29), friday.nextOccurrence)
        val counted = management.createRecurrence(draft(weekend = WeekendHandling.KEEP, title = "Třikrát").copy(nrOfRepetitions = 3))
        assertEquals(dates("2027-01-31", "2027-02-28", "2027-03-31"), counted.repetitions.single().occurrences)
        val until = management.createRecurrence(
            draft(weekend = WeekendHandling.KEEP, title = "Do dubna").copy(repeatUntil = LocalDate.of(2027, 4, 15)),
        )
        assertEquals(3, until.repetitions.single().occurrences.size)
        val ndom = management.createRecurrence(draft(type = RepetitionType.NDOM, moment = "2,3", title = "Druhá středa"))
        assertEquals(
            dates("2027-01-13", "2027-02-10", "2027-03-10", "2027-04-14", "2027-05-12"),
            ndom.repetitions.single().occurrences,
        )
        assertEquals("Každý měsíc, 2. středa", ndom.repetitions.single().description)
        val everyOtherMonday = management.createRecurrence(
            draft(type = RepetitionType.WEEKLY, moment = "1", title = "Ob týden").copy(firstDate = today, repetitionSkip = 1),
        )
        assertEquals(
            dates("2026-12-14", "2026-12-28", "2027-01-11", "2027-01-25", "2027-02-08"),
            everyOtherMonday.repetitions.single().occurrences,
        )
        assertEquals("Každý 2. týden v pondělí", everyOtherMonday.repetitions.single().description)
        val daily = management.createRecurrence(
            draft(type = RepetitionType.DAILY, moment = "", weekend = WeekendHandling.KEEP, title = "Denně").copy(firstDate = today),
        )
        assertEquals((1L..9L).map { today.plusDays(it) }, daily.repetitions.single().occurrences, "9 for daily, today excluded")
        val workdays = management.createRecurrence(
            draft(type = RepetitionType.DAILY, moment = "", title = "Pracovní dny").copy(firstDate = today),
        )
        assertEquals(
            listOf(11, 14, 15, 16, 17, 18, 21, 22, 23).map { LocalDate.of(2026, 12, it) },
            workdays.repetitions.single().occurrences,
            "weekends skipped",
        )
        val nextMonday = management.createRecurrence(
            draft(type = RepetitionType.DAILY, moment = "", weekend = WeekendHandling.NEXT_MONDAY, title = "Posun").copy(firstDate = today),
        )
        assertEquals(
            listOf(11, 14, 15, 16, 17, 18, 21, 22, 23).map { LocalDate.of(2026, 12, it) },
            nextMonday.repetitions.single().occurrences,
            "Saturday, Sunday and Monday become one Monday",
        )
        assertEquals(4 + 10, management.recurrences().size)
    }

    @Test
    fun `recurrence validation update and delete`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val supermarket = demo.accounts(AccountListType.EXPENSE).single { it.name == "Supermarket Lípa" }
        val groceries = demo.categories(monthStart, monthEnd).single { it.name == DemoSeed.CAT_GROCERIES }
        val draft = RecurrenceDraft(
            type = TransactionType.WITHDRAWAL,
            title = "Týdenní nákup",
            firstDate = today,
            repetitionType = RepetitionType.WEEKLY,
            repetitionMoment = "6",
            amount = BigDecimal("1200"),
            transactionDescription = "Nákup potravin",
            sourceId = "1",
            destinationId = supermarket.id,
            categoryId = groceries.id,
            tags = listOf("nákup", " ", "NÁKUP"),
        )
        suspend fun invalid(candidate: RecurrenceDraft, vararg keys: String) =
            assertKeys(validation { management.createRecurrence(candidate) }, *keys)
        invalid(draft.copy(repeatUntil = today.plusYears(1), nrOfRepetitions = 5), "repeat_until", "nr_of_repetitions")
        invalid(draft.copy(repetitionMoment = "8"), "repetitions.0.moment")
        invalid(draft.copy(sourceId = supermarket.id, destinationId = "1"), "transactions.0.source_id")
        invalid(draft.copy(type = TransactionType.TRANSFER, destinationId = "5"), "transactions.0.foreign_amount")
        invalid(draft.copy(title = "mobilní TARIF"), "title")
        invalid(draft.copy(amount = BigDecimal.ZERO, transactionDescription = ""), "transactions.0.amount", "transactions.0.description")
        invalid(draft.copy(categoryId = "999", nrOfRepetitions = 0), "transactions.0.category_id", "nr_of_repetitions")

        val created = management.createRecurrence(draft)
        assertEquals(TransactionType.WITHDRAWAL, created.type)
        assertEquals(listOf("nákup"), created.transactions.single().tags)
        assertEquals(DemoSeed.CAT_GROCERIES, created.transactions.single().categoryName)
        assertEquals("Každý týden v sobotu", created.repetitions.single().description)
        assertEquals(LocalDate.of(2026, 12, 12), created.nextOccurrence)
        assertEquals(0, management.recurrenceTransactions(created.id, 1).total)

        val updated = management.updateRecurrence(
            created.id,
            draft.copy(type = TransactionType.DEPOSIT, amount = BigDecimal("1350"), repetitionMoment = "5", description = "Pátek"),
        )
        assertEquals(TransactionType.WITHDRAWAL, updated.type, "the type never changes")
        assertEquals(created.transactions.single().id, updated.transactions.single().id)
        assertEquals(created.repetitions.single().id, updated.repetitions.single().id)
        assertSameAmount(BigDecimal("1350"), updated.transactions.single().amount)
        assertEquals(LocalDate.of(2026, 12, 11), updated.nextOccurrence)
        assertEquals("Pátek", updated.description)

        // Renamed categories show up in recurrences; deleted ones disappear from them.
        management.updateCategory(groceries.id, CategoryDraft(name = "Potraviny a drogerie"))
        assertEquals("Potraviny a drogerie", management.recurrence(created.id).transactions.single().categoryName)
        management.deleteCategory(groceries.id)
        assertNull(management.recurrence(created.id).transactions.single().categoryId)

        management.deleteRecurrence(created.id)
        notFound { management.recurrence(created.id) }
        notFound { management.recurrenceTransactions(created.id, 1) }
        val mortgage = management.recurrences().single { it.title == DemoSeed.RECURRENCE_MORTGAGE }
        management.deleteRecurrence(mortgage.id)
        assertTrue(allTransactions(demo).count { it.first.description == "Splátka hypotéky" } >= 4, "created transactions stay")
    }

    @Test
    fun `recurrence trigger creates an occurrence now, once, and only for a valid date`() = runTest {
        val f = fixture()
        val (demo, management) = f.demo to f.management
        val supermarket = demo.accounts(AccountListType.EXPENSE).single { it.name == "Supermarket Lípa" }
        // Monthly on the 5th since October; nothing was created yet (no latest date). 5 Dec 2026 is a Saturday.
        val recurrence = management.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL,
                title = "Časopis",
                firstDate = LocalDate.of(2026, 10, 1),
                repetitionType = RepetitionType.MONTHLY,
                repetitionMoment = "5",
                amount = BigDecimal("750"),
                transactionDescription = "Předplatné časopisu",
                sourceId = "1",
                destinationId = supermarket.id,
                tags = listOf("časopis"),
            ),
        )
        val emissions = f.managementEmissions.size
        val transactionsBefore = allTransactions(demo).size

        // Not an occurrence, before the first date: nothing is created and nothing reloads.
        assertTrue(management.triggerRecurrence(recurrence.id, LocalDate.of(2026, 12, 4)).isEmpty())
        assertTrue(management.triggerRecurrence(recurrence.id, LocalDate.of(2026, 9, 5)).isEmpty())
        assertEquals(emissions, f.managementEmissions.size)

        val group = management.triggerRecurrence(recurrence.id, LocalDate.of(2026, 12, 5)).single()
        assertEquals(today, group.first.date.toLocalDate(), "dated now, not on the occurrence")
        assertEquals(TransactionType.WITHDRAWAL, group.type)
        assertEquals("Předplatné časopisu", group.first.description)
        assertSameAmount(BigDecimal("750"), group.first.amount)
        assertEquals(supermarket.id, group.first.destinationId)
        assertEquals(listOf("časopis"), group.first.tags)
        assertNull(group.title, "a single transaction has no group title")
        assertEquals(emissions + 1, f.managementEmissions.size)
        assertEquals(transactionsBefore + 1, allTransactions(demo).size)
        assertEquals(group, demo.transaction(group.id))
        assertEquals(listOf(group.id), management.recurrenceTransactions(recurrence.id, 1).items.map { it.id })
        assertNull(management.recurrence(recurrence.id).latestDate, "the trigger leaves latest_date as it was")

        // The same occurrence is not created twice; an older missed one and an upcoming one still can be.
        assertTrue(management.triggerRecurrence(recurrence.id, LocalDate.of(2026, 12, 5)).isEmpty())
        assertEquals(1, management.triggerRecurrence(recurrence.id, LocalDate.of(2026, 11, 5)).size)
        assertEquals(1, management.triggerRecurrence(recurrence.id, LocalDate.of(2027, 1, 5)).size)
        assertEquals(3, management.recurrenceTransactions(recurrence.id, 1).total)

        // Seeded mortgage (monthly on the 15th, created up to 15 Nov): that date counts as processed, the next is open.
        val mortgage = management.recurrences().single { it.title == DemoSeed.RECURRENCE_MORTGAGE }
        assertTrue(management.triggerRecurrence(mortgage.id, LocalDate.of(2026, 11, 15)).isEmpty())
        assertTrue(management.triggerRecurrence(mortgage.id, LocalDate.of(2026, 10, 15)).isEmpty())
        assertEquals(1, management.triggerRecurrence(mortgage.id, LocalDate.of(2026, 12, 15)).size)

        // Paused, ended or limited recurrences create nothing; unknown ids and impossible dates are errors.
        management.setRecurrenceActive(recurrence.id, false)
        assertTrue(management.triggerRecurrence(recurrence.id, LocalDate.of(2027, 2, 5)).isEmpty())
        val limited = management.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL,
                title = "Jednou",
                firstDate = LocalDate.of(2026, 11, 1),
                nrOfRepetitions = 1,
                repetitionType = RepetitionType.WEEKLY,
                repetitionMoment = "1",
                amount = BigDecimal("100"),
                transactionDescription = "Jednou",
                sourceId = "1",
                destinationId = supermarket.id,
            ),
        )
        assertEquals(1, management.triggerRecurrence(limited.id, LocalDate.of(2026, 11, 2)).size)
        assertTrue(management.triggerRecurrence(limited.id, LocalDate.of(2026, 11, 9)).isEmpty(), "count reached")
        notFound { management.triggerRecurrence("999", LocalDate.of(2026, 12, 5)) }
        assertKeys(validation { management.triggerRecurrence(recurrence.id, LocalDate.of(1970, 1, 2)) }, "date")
    }

    /** Unlike the offline mode, which shares the ledger: sample data stays as it is. */
    @Test
    fun `the demo creates nothing by itself`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        val before = management.recurrences().associate { it.id to it.latestDate }
        val transactions = allTransactions(demo).map { it.id }
        now = Instant.parse("2027-04-20T09:00:00Z")
        repeat(2) {
            assertEquals(before, management.recurrences().associate { it.id to it.latestDate })
            assertEquals(transactions, allTransactions(demo).map { it.id })
            val first = management.recurrences().first()
            management.setRecurrenceActive(first.id, false)
            management.setRecurrenceActive(first.id, true)
        }
    }

    /** One schedule for all: what the ledger lists is what the editor has shown while the recurrence was entered. */
    @Test
    fun `the next occurrences are those of the preview`() {
        val moments = mapOf(
            RepetitionType.DAILY to listOf(""),
            RepetitionType.WEEKLY to listOf("1", "5", "6", "7"),
            RepetitionType.MONTHLY to listOf("1", "15", "28", "29", "30", "31"),
            RepetitionType.NDOM to listOf("1,1", "2,3", "4,6", "5,1", "5,7"),
            RepetitionType.YEARLY to listOf("2026-01-01", "2028-02-29", "2026-12-31"),
        )
        val firstDates = dates("2026-01-31", "2026-02-28", "2026-08-30", "2026-12-10", "2027-01-20", "2027-01-31", "2028-02-29")
        for ((type, values) in moments) for (moment in values) for (skip in 0..3) for (weekend in WeekendHandling.entries) {
            val repetition = DemoRepetition("1", type, moment, skip, weekend)
            val rule = checkNotNull(parseRepetitionRule(type, moment))
            for (first in firstDates) {
                val listed = DemoSchedule.nextOccurrences(repetition, first, today, repeatUntil = null, remaining = Int.MAX_VALUE)
                val shown = previewOccurrences(rule, skip, weekend, first, today, limit = if (type == RepetitionType.DAILY) 9 else 5, byCalendar = true)
                assertEquals(shown, listed, "$type $moment every ${skip + 1} $weekend from $first")
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Performance

    @Test
    fun `dashboard calls stay fast even when every round writes`() = runTest {
        val (demo, management) = fixture().let { it.demo to it.management }
        demo.accounts(AccountListType.ASSET) // seed outside the measurement
        val started = System.nanoTime()
        repeat(20) { round ->
            if (round % 2 == 1) {
                demo.createTransaction(
                    TransactionDraft(
                        type = TransactionType.WITHDRAWAL,
                        splits = listOf(
                            SplitDraft(
                                date = today.atTime(12, round).atZone(zone).toOffsetDateTime(),
                                amount = BigDecimal("99"),
                                description = "Zkouška $round",
                                sourceId = "1",
                                destinationName = "Obchod",
                            ),
                        ),
                    ),
                )
            } else {
                management.createCategory(CategoryDraft(name = "Kategorie $round"))
            }
            listOf(
                async { demo.summary(monthStart, monthEnd) },
                async { demo.accountBalanceHistory(today.minusDays(30), today, ChartPeriod.DAY) },
                async { demo.accounts(AccountListType.ASSET) },
                async { demo.incomeExpenseHistory(monthStart.minusMonths(5), today, ChartPeriod.MONTH) },
                async { demo.expensesByCategory(monthStart, monthEnd) },
                async { demo.budgets(monthStart, monthEnd) },
                async { demo.subscriptions(today, today.plusDays(30)) },
                async { demo.transactions(1, TransactionListType.ALL) },
            ).awaitAll()
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(elapsedMs < 2_000, "20 dashboard rounds with writes took $elapsedMs ms")
        assertEquals(10, demo.searchTransactions("Zkouška", 1).total)
    }
}
