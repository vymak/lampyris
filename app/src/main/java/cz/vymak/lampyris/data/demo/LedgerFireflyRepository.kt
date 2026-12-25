package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.BulkResult
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.SpentAndEarned
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.runBulk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate

/**
 * [FireflyRepository] on a [DemoLedger], which computes balances, budgets, charts and summaries like the server would:
 * shared by the demo ([DemoFireflyRepository], sample data in memory) and by the offline mode
 * ([cz.vymak.lampyris.data.local.LocalFireflyRepository], the user's data in an encrypted database). They differ in where
 * the ledger comes from ([openLedger]) and what a write means ([commit]).
 *
 * [DemoManagementRepository] and the extras work on the same ledger through [readLedger] and [writeLedger].
 */
abstract class LedgerFireflyRepository internal constructor(protected val clock: Clock) : FireflyRepository {

    /** Guards the ledger. */
    protected val mutex = Mutex()

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    private val mutableUserWrites = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /**
     * Emits after writes somebody asked for, not after what the ledger does by itself ([runDaily]). For the daily
     * reminder: a transaction made by a recurrence is no entry of the user. Screens follow [changes].
     */
    val userWrites: SharedFlow<Unit> = mutableUserWrites.asSharedFlow()

    protected fun today(): LocalDate = LocalDate.now(clock)

    /** The data, loaded or generated on first use. Only under [mutex], off the main thread. */
    internal abstract fun openLedger(): DemoLedger

    /** Called before every call, without the lock. */
    protected open suspend fun beforeCall() {}

    /**
     * Makes a successful change of [ledger] permanent. Only under [mutex]. When it throws, nothing was stored and the
     * next [openLedger] must give the state before the change.
     */
    internal open fun commit(ledger: DemoLedger) {}

    /** A write failed ([ledger] may be half changed): the next [openLedger] must give the state before it. */
    internal open fun rollback(ledger: DemoLedger) {}

    /** Runs [block] on the ledger off the main thread, under the lock. */
    private suspend fun <T> read(block: DemoLedger.() -> T): T {
        beforeCall()
        return withContext(Dispatchers.Default) {
            mutex.withLock { openLedger().block() }
        }
    }

    /** Like [read], then notifies [changes] (only when [block] succeeded). Derived data is always rebuilt. */
    private suspend fun <T> write(byUser: Boolean = true, block: DemoLedger.() -> T): T = withContext(NonCancellable) {
        // Not cancellable: a stored change must always be announced, also when its screen is already gone.
        mutate(block).also { notifyChanged(byUser) }
    }

    /** Like [write] without the notification, for bulk edits (they emit once at the end). */
    private suspend fun <T> mutate(block: DemoLedger.() -> T): T = read {
        val result = try {
            block()
        } catch (e: Exception) {
            rollback(this)
            throw e
        } finally {
            invalidate()
        }
        commit(this)
        result
    }

    /** Announces a change; [byUser] false for what the ledger did by itself. */
    protected fun notifyChanged(byUser: Boolean = true) {
        mutableChanges.tryEmit(Unit)
        if (byUser) mutableUserWrites.tryEmit(Unit)
    }

    /** Journal (split) ids of every transaction, for attachments and links of deleted transactions or splits. */
    internal suspend fun journalIds(): Set<String> =
        read { groups.flatMapTo(HashSet()) { group -> group.splits.map { it.journalId } } }

    /** Read access for [DemoManagementRepository]: [block] gets the ledger and today's date. */
    internal suspend fun <T> readLedger(block: DemoLedger.(today: LocalDate) -> T): T = read { block(today()) }

    /**
     * Write access for [DemoManagementRepository]: like [readLedger], then emits on [changes] when [block] succeeded,
     * so every screen reloads. [byUser] false for a change that is no entry of the user ([userWrites]).
     */
    internal suspend fun <T> writeLedger(byUser: Boolean = true, block: DemoLedger.(today: LocalDate) -> T): T =
        write(byUser) { block(today()) }

    override suspend fun primaryCurrency(): Currency = read { primary }

    // ---- Accounts ----

    override suspend fun accounts(type: AccountListType): List<Account> = read { accountList(type, today()) }

    override suspend fun account(id: String): Account = read { account(id, today()) }

    override suspend fun accountTransactions(
        accountId: String,
        page: Int,
        start: LocalDate?,
        end: LocalDate?,
    ): Page<TransactionGroup> = read { accountTransactions(accountId, page, start, end) }

    // ---- Transactions ----

    override suspend fun transactions(
        page: Int,
        type: TransactionListType,
        start: LocalDate?,
        end: LocalDate?,
    ): Page<TransactionGroup> = read { transactions(page, type, start, end) }

    override suspend fun searchTransactions(query: String, page: Int): Page<TransactionGroup> =
        read { search(query, page, today()) }

    override suspend fun transaction(id: String): TransactionGroup = read { transaction(id) }

    // The transaction and everything its rules did are one write, and it stays also when a rule has deleted the transaction.

    override suspend fun createTransaction(draft: TransactionDraft): TransactionGroup =
        write { storeTransaction(draft, today()) } ?: throw deletedByRule()

    override suspend fun updateTransaction(id: String, draft: TransactionDraft): TransactionGroup =
        write { changeTransaction(id, draft, today()) } ?: throw deletedByRule()

    private fun deletedByRule() = FireflyException.LocalData(FireflyException.LocalData.Reason.DELETED_BY_RULE)

    override suspend fun deleteTransaction(id: String) {
        write { deleteGroup(id) }
    }

    /** Like a server whose web UI has reconciled before: the account is always there. */
    override suspend fun reconciliationAccountId(account: Account): String? =
        mutate { reconciliationAccount(account.id).id }

    override suspend fun updateTransactions(
        ids: List<String>,
        change: BulkChange,
        options: BulkOptions,
    ): BulkResult = runBulk(ids, options, onMayHaveChanged = { notifyChanged() }) { id -> mutate { bulkUpdate(id, change) } }

    override suspend fun deleteTransactions(ids: List<String>, options: BulkOptions): BulkResult =
        runBulk(ids, options, onMayHaveChanged = { notifyChanged() }) { id -> mutate { bulkDelete(id) } }

    // ---- Dashboard data ----

    override suspend fun summary(start: LocalDate, end: LocalDate): Summary = read { summary(start, end) }

    override suspend fun accountBalanceHistory(
        start: LocalDate,
        end: LocalDate,
        period: ChartPeriod,
        accountIds: List<String>?,
    ): List<ChartSeries> = read { balanceHistory(start, end, period, accountIds) }

    override suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod): List<ChartSeries> =
        read { incomeExpenseHistory(start, end, period) }

    override suspend fun expensesByCategory(start: LocalDate, end: LocalDate): List<NamedAmount> =
        read { expensesByCategory(start, end) }

    override suspend fun expensesByBudget(start: LocalDate, end: LocalDate): List<NamedAmount> =
        read { expensesByBudget(start, end) }

    // ---- Budgets, categories, piggy banks, subscriptions, tags ----

    /** Every limit has all that was spent against it, whatever [limitSpendingFrom] says. */
    override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> =
        read { budgetList(start, end) }

    override suspend fun budgetTransactions(
        budgetId: String,
        page: Int,
        start: LocalDate,
        end: LocalDate,
    ): Page<TransactionGroup> = read { budgetTransactions(budgetId, page, start, end) }

    override suspend fun categories(start: LocalDate, end: LocalDate): List<Category> = read { categoryList(start, end) }

    override suspend fun withoutCategory(start: LocalDate, end: LocalDate): SpentAndEarned = read { withoutCategory(start, end) }

    override suspend fun categoryTransactions(
        categoryId: String,
        page: Int,
        start: LocalDate,
        end: LocalDate,
    ): Page<TransactionGroup> = read { categoryTransactions(categoryId, page, start, end) }

    override suspend fun piggyBanks(): List<PiggyBank> = read { piggyBankList() }

    /** [expectedCurrent] and [lost] are not needed: nobody else writes to the ledger and it never loses an answer. */
    override suspend fun changePiggyBankAmount(
        piggyBankId: String,
        accountId: String,
        delta: BigDecimal,
        expectedCurrent: BigDecimal?,
        lost: List<BigDecimal>,
        onLost: () -> Unit,
    ): PiggyBank = write { changePiggyBankAmount(piggyBankId, accountId, delta, today()) }

    override suspend fun subscriptions(start: LocalDate, end: LocalDate): List<Subscription> =
        read { subscriptionList(start, end, today()) }

    override suspend fun tags(): List<Tag> = read { tagList() }

    // ---- Autocomplete ----

    override suspend fun autocompleteAccounts(query: String, types: List<String>): List<AccountSuggestion> =
        read { autocompleteAccounts(query, types, today()) }

    override suspend fun autocompleteCategories(query: String): List<Suggestion> = read { autocompleteCategories(query) }

    override suspend fun autocompleteBudgets(query: String): List<Suggestion> = read { autocompleteBudgets(query) }

    override suspend fun autocompleteTags(query: String): List<Suggestion> = read { autocompleteTags(query) }

    override suspend fun autocompleteDescriptions(query: String): List<Suggestion> =
        read { autocompleteDescriptions(query) }
}
