package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.subscriptions.SubscriptionsData
import cz.vymak.lampyris.ui.subscriptions.buildSubscriptionsData
import cz.vymak.lampyris.ui.subscriptions.occurrences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class DemoFireflyRepositoryTest {

    private val zone: ZoneId = ZoneId.of("Europe/Prague")
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-10T09:00:00Z"), zone)
    private val today: LocalDate = LocalDate.of(2026, 12, 10)
    private val monthStart: LocalDate = today.withDayOfMonth(1)
    private val monthEnd: LocalDate = today.withDayOfMonth(today.lengthOfMonth())

    private fun repository() = DemoFireflyRepository(clock = clock, latencyMs = 0)

    private fun at(date: LocalDate, hour: Int, minute: Int = 0): OffsetDateTime =
        date.atTime(hour, minute).atZone(zone).toOffsetDateTime()

    private suspend fun allTransactions(repository: DemoFireflyRepository): List<TransactionGroup> {
        val result = mutableListOf<TransactionGroup>()
        var page = 1
        while (true) {
            val current = repository.transactions(page)
            result += current.items
            if (!current.hasMore) break
            page++
        }
        return result
    }

    private fun Result<*>.validationError(): FireflyException.Validation {
        val error = exceptionOrNull()
        assertTrue(error is FireflyException.Validation, "expected a validation error, got $error")
        return error as FireflyException.Validation
    }

    private fun assertSameAmount(expected: BigDecimal, actual: BigDecimal?, message: String = "") {
        assertNotNull(actual, message)
        assertEquals(0, expected.compareTo(actual), "$message expected $expected but was $actual")
    }

    @Test
    fun `account balances equal opening balance plus transactions`() = runTest {
        val repository = repository()
        val transactions = allTransactions(repository)
        assertTrue(transactions.size > 150, "about four months of history, was ${transactions.size}")
        assertTrue(transactions.all { !it.date.toLocalDate().isAfter(today) }, "no transactions in the future")
        assertTrue(transactions.all { !it.date.toLocalDate().isBefore(LocalDate.of(2026, 8, 1)) })

        val accounts = repository.accounts(AccountListType.ASSET) + repository.accounts(AccountListType.LIABILITIES)
        assertEquals(DemoSeed.OPENING_BALANCES.keys, accounts.map { it.name }.toSet())
        for (account in accounts) {
            var expected = DemoSeed.OPENING_BALANCES.getValue(account.name)
            for (group in transactions) {
                for (split in group.splits) {
                    val amount = when {
                        split.currency.code == account.currency.code -> split.amount
                        split.foreignCurrency?.code == account.currency.code -> split.foreignAmount!!
                        else -> split.amount
                    }
                    if (split.sourceId == account.id) expected -= amount
                    if (split.destinationId == account.id) expected += amount
                }
            }
            assertSameAmount(expected, account.balance, account.name)
            assertSameAmount(expected, repository.account(account.id).balance, account.name)
        }

        val eur = accounts.single { it.name == DemoSeed.EUR_ACCOUNT }
        assertEquals("EUR", eur.currency.code)
        assertTrue(eur.balance.signum() > 0)
        assertEquals("CZK", repository.primaryCurrency().code)
        accounts.filter { it.type == AccountType.LIABILITY }.forEach {
            assertTrue(it.balance.signum() < 0, "${it.name} is a debt")
            assertEquals("debit", it.liabilityDirection)
        }
        val creditCard = accounts.single { it.name == DemoSeed.CREDIT_CARD }
        assertEquals("ccAsset", creditCard.role)
        assertTrue(creditCard.balance.signum() < 0, "unpaid card spending")
    }

    @Test
    fun `create update and delete round trip emits changes`() = runTest {
        val repository = repository()
        val emissions = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.changes.collect { emissions += it }
        }
        val checking = repository.accounts(AccountListType.ASSET).single { it.name == DemoSeed.CHECKING }
        val before = checking.balance
        val countBefore = repository.transactions(1).total

        val created = repository.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        date = at(today, 23, 59),
                        amount = BigDecimal("123.45"),
                        description = "Testovací nákup",
                        sourceId = checking.id,
                        destinationName = "Nový obchod",
                        categoryName = "Nová kategorie",
                        tags = listOf("test"),
                    ),
                ),
            ),
        )
        runCurrent()
        assertEquals(1, emissions.size)
        assertEquals("Testovací nákup", created.first.description)
        assertEquals("Nový obchod", created.first.destinationName)
        assertEquals("Expense account", created.first.destinationType)
        assertEquals("CZK", created.first.currency.code)
        assertNotNull(created.first.categoryId)
        assertEquals(listOf("test"), created.first.tags)
        assertEquals(created, repository.transaction(created.id))
        assertEquals(countBefore + 1, repository.transactions(1).total)
        assertEquals(created.id, repository.transactions(1).items.first().id, "newest first")
        assertTrue(repository.accounts(AccountListType.EXPENSE).any { it.name == "Nový obchod" })
        assertTrue(repository.tags().any { it.name == "test" })
        assertSameAmount(before - BigDecimal("123.45"), repository.account(checking.id).balance)

        val updated = repository.updateTransaction(
            created.id,
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        journalId = created.first.journalId,
                        date = created.date,
                        amount = BigDecimal("200"),
                        description = "Upravený nákup",
                        sourceId = checking.id,
                        destinationId = created.first.destinationId,
                    ),
                ),
            ),
        )
        runCurrent()
        assertEquals(2, emissions.size)
        assertEquals(created.id, updated.id)
        assertEquals(created.first.journalId, updated.first.journalId)
        assertEquals("Upravený nákup", repository.transaction(created.id).first.description)
        assertSameAmount(BigDecimal("200.00"), updated.first.amount)
        assertSameAmount(before - BigDecimal("200"), repository.account(checking.id).balance)

        repository.deleteTransaction(created.id)
        runCurrent()
        assertEquals(3, emissions.size)
        assertSameAmount(before, repository.account(checking.id).balance)
        assertEquals(countBefore, repository.transactions(1).total)
        assertTrue(runCatching { repository.transaction(created.id) }.exceptionOrNull() is FireflyException.NotFound)
        assertTrue(runCatching { repository.deleteTransaction(created.id) }.exceptionOrNull() is FireflyException.NotFound)
        assertEquals(3, emissions.size, "failed writes do not emit")
    }

    @Test
    fun `categories, budgets and listed payments are converted like the charts`() = runTest {
        val repository = repository()
        val euro = repository.accounts(AccountListType.ASSET).single { it.name == DemoSeed.EUR_ACCOUNT }
        val monthEnd = monthStart.plusMonths(1).minusDays(1)
        val budgetId = repository.budgets(monthStart, monthEnd).first { it.limits.isNotEmpty() }.id
        val split = SplitDraft(
            date = at(today, 10), amount = BigDecimal(10), description = "Mapa", sourceId = euro.id, destinationName = "Trafika", budgetId = budgetId,
        )
        repository.createTransaction(TransactionDraft(type = TransactionType.WITHDRAWAL, splits = listOf(split)))

        fun sums(items: List<NamedAmount>) = items.filter { it.id != null }.associate { it.id to "${it.amount.setScale(2)} ${it.currency.code}" }
        fun Map<String, List<Money>>.shown() = filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.joinToString { "${it.amount.setScale(2)} ${it.currency.code}" } }
        assertEquals(sums(repository.expensesByCategory(monthStart, monthEnd)), repository.categories(monthStart, monthEnd).associate { it.id to it.spent }.shown())
        val budgets = repository.budgets(monthStart, monthEnd)
        assertEquals(sums(repository.expensesByBudget(monthStart, monthEnd)), budgets.associate { it.id to it.spent }.shown())
        val own = budgets.single { it.id == budgetId }
        assertSameAmount(own.spent.single().amount, own.limits.single { it.start == monthStart && it.end == monthEnd }.spent)
        assertEquals("243.50 CZK", repository.accountTransactions(euro.id, 1).items.first().first.inPrimary!!.let { "${it.amount.setScale(2)} ${it.currency.code}" })

        // What has no category is the rest of all expenses and incomes.
        val history = repository.incomeExpenseHistory(monthStart, monthEnd, ChartPeriod.YEAR).associate { line -> line.label to line.points.sumOf { it.value } }
        val summary = repository.summary(monthStart, monthEnd)
        assertEquals(listOf("CZK", "CZK", "CZK"), (summary.spent + summary.earned + summary.balance).map { it.currency.code })
        assertSameAmount(history.getValue("spent").negate(), summary.spent.single().amount)
        assertSameAmount(history.getValue("earned"), summary.earned.single().amount)
        val categories = repository.categories(monthStart, monthEnd)
        val without = repository.withoutCategory(monthStart, monthEnd)
        assertSameAmount(history.getValue("spent"), (categories.flatMap { it.spent } + without.spent).sumOf { it.amount })
        assertSameAmount(history.getValue("earned"), (categories.flatMap { it.earned } + without.earned).sumOf { it.amount })
    }

    @Test
    fun `transfer between currencies needs a foreign amount`() = runTest {
        val repository = repository()
        val assets = repository.accounts(AccountListType.ASSET)
        val checking = assets.single { it.name == DemoSeed.CHECKING }
        val eur = assets.single { it.name == DemoSeed.EUR_ACCOUNT }

        fun draft(foreign: BigDecimal?) = TransactionDraft(
            type = TransactionType.TRANSFER,
            splits = listOf(
                SplitDraft(
                    date = at(today, 12),
                    amount = BigDecimal("2435"),
                    description = "Dobití",
                    sourceId = checking.id,
                    destinationId = eur.id,
                    foreignAmount = foreign,
                    foreignCurrencyCode = foreign?.let { "EUR" },
                ),
            ),
        )

        val error = runCatching { repository.createTransaction(draft(null)) }.validationError()
        assertTrue("transactions.0.foreign_amount" in error.fieldErrors)

        val eurBefore = eur.balance
        val checkingBefore = checking.balance
        repository.createTransaction(draft(BigDecimal("100")))
        assertSameAmount(eurBefore + BigDecimal("100"), repository.account(eur.id).balance)
        assertSameAmount(checkingBefore - BigDecimal("2435"), repository.account(checking.id).balance)
    }

    @Test
    fun `invalid drafts are rejected with field errors`() = runTest {
        val repository = repository()
        val emissions = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.changes.collect { emissions += it }
        }
        val checking = repository.accounts(AccountListType.ASSET).single { it.name == DemoSeed.CHECKING }
        val supermarket = repository.accounts(AccountListType.EXPENSE).single { it.name == "Supermarket Lípa" }
        val countBefore = repository.transactions(1).total
        val accountsBefore = repository.accounts(AccountListType.ALL).size

        fun split(
            amount: String = "100",
            description: String = "Nákup",
            sourceId: String? = checking.id,
            destinationId: String? = null,
            destinationName: String? = "Obchod, který nevznikne",
        ) = SplitDraft(
            date = at(today, 10),
            amount = BigDecimal(amount),
            description = description,
            sourceId = sourceId,
            destinationId = destinationId,
            destinationName = destinationName,
        )

        val blank = runCatching {
            repository.createTransaction(TransactionDraft(TransactionType.WITHDRAWAL, splits = listOf(split(amount = "0", description = "  "))))
        }.validationError()
        assertTrue("transactions.0.amount" in blank.fieldErrors, blank.fieldErrors.toString())
        assertTrue("transactions.0.description" in blank.fieldErrors, blank.fieldErrors.toString())
        assertTrue(blank.message!!.isNotBlank())

        val negative = runCatching {
            repository.createTransaction(TransactionDraft(TransactionType.WITHDRAWAL, splits = listOf(split(amount = "-5"))))
        }.validationError()
        assertTrue("transactions.0.amount" in negative.fieldErrors)

        val noSource = runCatching {
            repository.createTransaction(TransactionDraft(TransactionType.WITHDRAWAL, splits = listOf(split(sourceId = null))))
        }.validationError()
        assertTrue("transactions.0.source_id" in noSource.fieldErrors, noSource.fieldErrors.toString())

        val sameAccount = runCatching {
            repository.createTransaction(
                TransactionDraft(
                    TransactionType.TRANSFER,
                    splits = listOf(split(destinationId = checking.id, destinationName = null)),
                ),
            )
        }.validationError()
        assertTrue("transactions.0.destination_id" in sameAccount.fieldErrors, sameAccount.fieldErrors.toString())

        val transferToExpense = runCatching {
            repository.createTransaction(
                TransactionDraft(
                    TransactionType.TRANSFER,
                    splits = listOf(split(destinationId = supermarket.id, destinationName = null)),
                ),
            )
        }.validationError()
        assertTrue("transactions.0.destination_id" in transferToExpense.fieldErrors)

        val splitWithoutTitle = runCatching {
            repository.createTransaction(TransactionDraft(TransactionType.WITHDRAWAL, splits = listOf(split(), split())))
        }.validationError()
        assertTrue("group_title" in splitWithoutTitle.fieldErrors)

        val unknownBudget = runCatching {
            repository.createTransaction(
                TransactionDraft(TransactionType.WITHDRAWAL, splits = listOf(split().copy(budgetId = "999"))),
            )
        }.validationError()
        assertTrue("transactions.0.budget_id" in unknownBudget.fieldErrors)

        assertTrue(
            runCatching { repository.updateTransaction("999999", TransactionDraft(TransactionType.WITHDRAWAL, splits = listOf(split()))) }
                .exceptionOrNull() is FireflyException.NotFound,
        )

        runCurrent()
        assertEquals(countBefore, repository.transactions(1).total)
        assertEquals(accountsBefore, repository.accounts(AccountListType.ALL).size, "nothing auto-created on failure")
        assertTrue(emissions.isEmpty())
    }

    @Test
    fun `transactions are paged by fifty newest first`() = runTest {
        val repository = repository()
        val first = repository.transactions(1)
        assertEquals(1, first.currentPage)
        assertEquals(DEMO_PAGE_SIZE, first.items.size)
        assertEquals((first.total + DEMO_PAGE_SIZE - 1) / DEMO_PAGE_SIZE, first.totalPages)
        assertTrue(first.hasMore)

        val last = repository.transactions(first.totalPages)
        assertEquals(first.total - DEMO_PAGE_SIZE * (first.totalPages - 1), last.items.size)
        assertFalse(last.hasMore)
        assertTrue(repository.transactions(first.totalPages + 1).items.isEmpty())

        val all = allTransactions(repository)
        assertEquals(first.total, all.size)
        assertEquals(all.size, all.map { it.id }.toSet().size, "no duplicates across pages")
        all.zipWithNext().forEach { (newer, older) -> assertFalse(newer.date.isBefore(older.date)) }

        val thisMonth = repository.transactions(1, start = monthStart, end = today)
        assertTrue(thisMonth.total > 0)
        assertTrue(thisMonth.items.all { !it.date.toLocalDate().isBefore(monthStart) && !it.date.toLocalDate().isAfter(today) })
        val oneDay = repository.transactions(1, start = today.minusDays(1), end = today.minusDays(1))
        assertTrue(oneDay.items.all { it.date.toLocalDate() == today.minusDays(1) }, "inclusive single day")
        assertTrue(oneDay.items.any { it.first.description == "Vstupenky na koncert" })

        val deposits = repository.transactions(1, type = TransactionListType.DEPOSIT)
        assertTrue(deposits.items.isNotEmpty())
        assertTrue(deposits.items.all { it.type == TransactionType.DEPOSIT })

        val checking = repository.accounts(AccountListType.ASSET).single { it.name == DemoSeed.CHECKING }
        val accountPage = repository.accountTransactions(checking.id, 1)
        assertTrue(accountPage.items.all { group -> group.splits.any { it.sourceId == checking.id || it.destinationId == checking.id } })
        assertTrue(runCatching { repository.accountTransactions("999999", 1) }.exceptionOrNull() is FireflyException.NotFound)
    }

    @Test
    fun `summary is consistent with account balances`() = runTest {
        val repository = repository()
        val summary = repository.summary(monthStart, today)
        val included = (repository.accounts(AccountListType.ASSET) + repository.accounts(AccountListType.LIABILITIES))
            .filter { it.active && it.includeInNetWorth }

        assertEquals(setOf("CZK", "EUR"), summary.netWorth.map { it.currency.code }.toSet())
        for (money in summary.netWorth) {
            val expected = included.filter { it.currency.code == money.currency.code }
                .fold(BigDecimal.ZERO) { sum, account -> sum + account.balance }
            assertSameAmount(expected, money.amount, "net worth in ${money.currency.code}")
        }

        listOf(summary.balance, summary.spent, summary.earned, summary.billsPaid, summary.billsUnpaid, summary.leftToSpend)
            .forEach { assertEquals("CZK", it.first().currency.code, "CZK entry always first") }
        assertTrue(summary.spent.all { it.amount.signum() <= 0 })
        assertTrue(summary.spent.first().amount.signum() < 0)
        assertTrue(summary.earned.all { it.amount.signum() >= 0 })
        assertTrue(summary.earned.first().amount.signum() > 0, "salary was paid this month")
        assertTrue(summary.billsPaid.all { it.amount.signum() >= 0 })
        assertTrue(summary.billsUnpaid.all { it.amount.signum() <= 0 })
        for (balance in summary.balance) {
            val earned = summary.earned.firstOrNull { it.currency == balance.currency }?.amount ?: BigDecimal.ZERO
            val spent = summary.spent.firstOrNull { it.currency == balance.currency }?.amount ?: BigDecimal.ZERO
            assertSameAmount(earned + spent, balance.amount, "balance in ${balance.currency.code}")
        }

        // Left to spend = budget limits of the month minus spending in budgets.
        val budgets = repository.budgets(monthStart, today)
        val limits = budgets.flatMap { it.limits }.fold(BigDecimal.ZERO) { sum, limit -> sum + limit.amount }
        val budgeted = budgets.flatMap { it.spent }.filter { it.currency.code == "CZK" }
            .fold(BigDecimal.ZERO) { sum, money -> sum + money.amount }
        assertSameAmount(limits - budgeted, summary.leftToSpend.first().amount)
    }

    @Test
    fun `income and expense history has two positive series without transfers`() = runTest {
        val repository = repository()
        val start = LocalDate.of(2026, 8, 1)
        val series = repository.incomeExpenseHistory(start, today, ChartPeriod.MONTH)
        assertEquals(listOf("earned", "spent"), series.map { it.label })
        for (line in series) {
            assertEquals("CZK", line.currency.code)
            assertEquals(
                listOf(start, start.plusMonths(1), start.plusMonths(2), start.plusMonths(3), monthStart),
                line.points.map { it.date },
            )
            assertTrue(line.points.all { it.value.signum() > 0 }, "${line.label}: ${line.points}")
        }

        // Same total as the category breakdown (both are withdrawals only, in CZK).
        val spentTotal = series[1].points.fold(BigDecimal.ZERO) { sum, point -> sum + point.value }
        val byCategory = repository.expensesByCategory(start, today)
        assertSameAmount(byCategory.fold(BigDecimal.ZERO) { sum, item -> sum + item.amount }, spentTotal)
        assertEquals(byCategory.sortedByDescending { it.amount }, byCategory)
        assertTrue(byCategory.all { it.amount.signum() > 0 })
        assertTrue(byCategory.any { it.id == null && it.name == DEMO_NO_CATEGORY })

        // No transfer (savings, card repayment, ATM) is counted: earned in a month equals the deposits.
        val deposits = allTransactions(repository)
            .filter { it.type == TransactionType.DEPOSIT && it.date.toLocalDate().monthValue == 10 }
            .fold(BigDecimal.ZERO) { sum, group -> sum + group.totalAmount }
        assertSameAmount(deposits, series[0].points[2].value)

        val weekly = repository.incomeExpenseHistory(monthStart, today, ChartPeriod.WEEK)
        assertTrue(weekly.all { line -> line.points.all { it.value.signum() >= 0 } })
        assertEquals(monthStart, weekly[0].points.first().date)
    }

    @Test
    fun `expenses by budget add up to everything spent`() = runTest {
        val repository = repository()
        val byBudget = repository.expensesByBudget(monthStart, today)
        val byCategory = repository.expensesByCategory(monthStart, today)
        fun total(rows: List<NamedAmount>) = rows.fold(BigDecimal.ZERO) { sum, row -> sum + row.amount }
        assertSameAmount(total(byCategory), total(byBudget))
        assertEquals("Bez rozpočtu", byBudget.single { it.id == null }.name)
        assertEquals(byBudget.sortedByDescending { it.amount }, byBudget)
    }

    @Test
    fun `balance history ends at the current balance`() = runTest {
        val repository = repository()
        val assets = repository.accounts(AccountListType.ASSET)
        val history = repository.accountBalanceHistory(today.minusDays(30), today, ChartPeriod.DAY)
        assertEquals(assets.map { it.id }.toSet(), history.map { it.id }.toSet())
        for (series in history) {
            assertEquals(31, series.points.size)
            val account = assets.single { it.id == series.id }
            assertEquals(account.name, series.label)
            assertSameAmount(account.balance, series.points.last().value, account.name)
        }

        val mortgage = repository.accounts(AccountListType.LIABILITIES).single { it.name == DemoSeed.MORTGAGE }
        val single = repository.accountBalanceHistory(monthStart.minusMonths(3), today, ChartPeriod.MONTH, listOf(mortgage.id))
        assertEquals(1, single.size)
        assertEquals(mortgage.id, single[0].id)
        // Samples from the first day on, one month apart, and today at last.
        assertEquals(5, single[0].points.size)
        assertSameAmount(mortgage.balance, single[0].points.last().value)
    }

    @Test
    fun `entertainment budget is overspent this month`() = runTest {
        val repository = repository()
        val budgets = repository.budgets(monthStart, monthEnd)
        assertEquals(listOf("Jídlo", "Doprava", "Zábava", "Domácnost"), budgets.map { it.name })
        val entertainment = budgets.single { it.name == DemoSeed.BUDGET_FUN }
        val limit = entertainment.limits.single()
        assertEquals(monthStart, limit.start)
        assertEquals(monthEnd, limit.end)
        assertSameAmount(BigDecimal("2000"), limit.amount)
        val spent = entertainment.spent.single { it.currency.code == "CZK" }.amount
        assertTrue(spent > limit.amount, "spent $spent of ${limit.amount}")
        assertSameAmount(spent, limit.spent)

        val page = repository.budgetTransactions(entertainment.id, 1, monthStart, monthEnd)
        val fromTransactions = page.items.flatMap { it.splits }.filter { it.budgetId == entertainment.id }
            .fold(BigDecimal.ZERO) { sum, split -> sum + split.amount }
        assertSameAmount(spent, fromTransactions)
    }

    @Test
    fun `piggy bank amount stays between zero and target`() = runTest {
        val repository = repository()
        val piggyBanks = repository.piggyBanks()
        assertEquals(listOf("Dovolená u moře", "Nový notebook", "Rezerva"), piggyBanks.map { it.name })
        assertNull(piggyBanks.single { it.name == "Rezerva" }.targetAmount)
        val holiday = piggyBanks.first()
        val target = holiday.targetAmount!!
        val accountId = holiday.accounts.single().accountId
        val checking = repository.accounts(AccountListType.ASSET).single { it.name == DemoSeed.CHECKING }

        runCatching {
            repository.changePiggyBankAmount(holiday.id, accountId, target - holiday.currentAmount + BigDecimal.ONE)
        }.validationError()
        runCatching {
            repository.changePiggyBankAmount(holiday.id, accountId, holiday.currentAmount.negate() - BigDecimal.ONE)
        }.validationError()
        runCatching { repository.changePiggyBankAmount(holiday.id, checking.id, BigDecimal.TEN) }.validationError()
        assertTrue(
            runCatching { repository.changePiggyBankAmount("999", accountId, BigDecimal.TEN) }.exceptionOrNull()
                is FireflyException.NotFound,
        )
        assertSameAmount(holiday.currentAmount, repository.piggyBanks().first().currentAmount, "unchanged after errors")

        val added = repository.changePiggyBankAmount(holiday.id, accountId, BigDecimal("1500"))
        assertSameAmount(holiday.currentAmount + BigDecimal("1500"), added.currentAmount)
        assertSameAmount(target - added.currentAmount, added.leftToSave)

        val full = repository.changePiggyBankAmount(holiday.id, accountId, target - added.currentAmount)
        assertSameAmount(target, full.currentAmount)
        assertEquals(100.0, full.percentage!!, 0.001)

        val empty = repository.changePiggyBankAmount(holiday.id, accountId, full.currentAmount.negate())
        assertEquals(0, empty.currentAmount.signum())
        assertEquals(0.0, empty.percentage!!, 0.001)
    }

    @Test
    fun `subscriptions have pay dates and paid dates`() = runTest {
        val repository = repository()
        val subscriptions = repository.subscriptions(monthStart, monthEnd)
        assertEquals(4, subscriptions.size)

        val gym = subscriptions.single { it.name == "Posilovna" }
        assertTrue(gym.payDates.isEmpty(), "paid already, like the server")
        assertEquals(listOf(monthStart), gym.paidDates.map { it.date })
        assertEquals("890 CZK", gym.paidDates.single().amount!!.let { "${it.amount.toBigInteger()} ${it.currency.code}" })
        val paidGroup = repository.transaction(gym.paidDates.single().transactionGroupId!!)
        assertEquals(gym.id, paidGroup.first.subscriptionId)
        assertEquals(LocalDate.of(2027, 1, 1), gym.nextExpectedMatch)

        val phone = subscriptions.single { it.name == "Mobilní tarif" }
        assertEquals(listOf(LocalDate.of(2026, 12, 12)), phone.payDates)
        assertTrue(phone.paidDates.isEmpty())
        assertEquals(LocalDate.of(2026, 12, 12), phone.nextExpectedMatch)

        val insurance = subscriptions.single { it.name == "Pojištění auta" }
        assertEquals("yearly", insurance.repeatFrequency)
        assertTrue(insurance.payDates.isEmpty())
        val insuranceYear = repository.subscriptions(LocalDate.of(2026, 8, 1), today).single { it.name == "Pojištění auta" }
        assertTrue(insuranceYear.payDates.isEmpty())
        assertEquals(1, insuranceYear.paidDates.size)

        // The screens say the same as when the paid dates were listed too.
        for (period in listOf(Period(monthStart, monthEnd), Period(LocalDate.of(2026, 8, 1), monthEnd))) {
            fun data(subscriptions: List<Subscription>) = buildSubscriptionsData(subscriptions, period, today, DemoCurrencies.CZK)
            val listed = repository.subscriptions(period.start, period.end)
            val data = data(listed)
            val before = data(listed.map { it.copy(payDates = checkNotNull(it.occurrences(period.start, period.end))) })
            fun rows(data: SubscriptionsData) = data.active.map { listOf(it.id, it.status, it.unpaidDates, it.overdueCount, it.nextDate) }
            assertEquals(rows(before), rows(data))
            assertEquals(before.summaries, data.summaries)
        }

        val summary = repository.summary(monthStart, monthEnd)
        assertSameAmount(BigDecimal("-449"), summary.billsUnpaid.first().amount)
        assertSameAmount(BigDecimal("1149"), summary.billsPaid.first().amount) // gym 890 + streaming 259
    }

    @Test
    fun `search and autocomplete`() = runTest {
        val repository = repository()
        val groceries = repository.searchTransactions("category:Potraviny", 1)
        assertTrue(groceries.total > 10)
        assertTrue(groceries.items.all { group -> group.splits.any { it.categoryName == "Potraviny" } })

        val big = repository.searchTransactions("amount_more:10000", 1)
        assertTrue(big.items.isNotEmpty())
        assertTrue(big.items.all { group -> group.splits.any { it.amount > BigDecimal("10000") } })
        assertTrue(big.items.any { it.first.description == "Splátka hypotéky" })

        assertTrue(repository.searchTransactions("SUPERMARKET lípa", 1).total > 0)
        assertTrue(repository.searchTransactions("\"Velký nákup\"", 1).items.all { it.isSplit })
        val holiday = repository.searchTransactions("tag:dovolená", 1)
        assertTrue(holiday.items.any { it.first.currency.code == "EUR" })
        assertEquals(0, repository.searchTransactions("   ", 1).total)

        val assets = repository.autocompleteAccounts("", listOf("Asset account"))
        assertEquals(5, assets.size)
        assertTrue(assets.all { it.type == "Asset account" && it.nameWithBalance != null })
        val mortgage = repository.autocompleteAccounts("hypo", listOf("Asset account", "Mortgage", "Loan"))
        assertEquals(listOf(DemoSeed.MORTGAGE), mortgage.map { it.name })
        assertTrue(repository.autocompleteAccounts("", listOf("Expense account")).size <= DEMO_AUTOCOMPLETE_LIMIT)
        assertEquals(listOf("Zábava"), repository.autocompleteCategories("ZÁBAV").map { it.name })
        assertEquals(listOf("Domácnost"), repository.autocompleteBudgets("dom").map { it.name })
        assertEquals(listOf("práce"), repository.autocompleteTags("PRÁ").map { it.name })
        val descriptions = repository.autocompleteDescriptions("tank")
        assertTrue(descriptions.isNotEmpty())
        assertEquals(descriptions.size, descriptions.map { it.name.lowercase() }.toSet().size)
    }

    @Test
    fun `data is deterministic for the same day`() = runTest {
        val first = allTransactions(repository())
        val second = allTransactions(repository())
        assertEquals(first, second)
    }
}
