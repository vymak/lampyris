package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.BulkResult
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
import cz.vymak.lampyris.domain.model.ServerInfo
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.runBulk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline [FireflyRepository] with realistic sample data (demo mode and screenshots).
 *
 * The data lives in memory and is writable: transactions can be created, edited and deleted, piggy banks changed.
 * Everything is generated on first use from a fixed seed relative to [clock]'s today (about four months of history
 * ending today), with texts in the UI language of that moment (Czech or English, see [DemoSeed]; amounts, dates and
 * ids are the same in both); restarting the app or [resetDemoData] restores the original data. Balances, budgets, charts and summaries are always
 * computed from the current transaction list, so they stay consistent after edits.
 *
 * Conventions that the remote repository may not share exactly:
 * - transaction currency = currency of the asset (or liability) side; a different `currencyCode` in a draft is ignored;
 * - charts, [expensesByCategory] and [expensesByBudget] convert other currencies to CZK at a fixed demo rate
 *   (1 EUR = 24.35 Kč); [summary], [budgets] and [categories] report per currency;
 * - [expensesByBudget] leaves out spending without a budget;
 * - [autocompleteDescriptions] returns the transaction group id as [Suggestion.id].
 *
 * Derived data (balances per day, budget spending, sorted lists) is cached in the ledger's [DemoIndex] and rebuilt only
 * after a write, so the many parallel reads of a dashboard are cheap. [DemoManagementRepository] works on the same
 * ledger through [readLedger] and [writeLedger].
 *
 * @param clock source of "today" for the generated data and for balances.
 * @param latencyMs simulated network delay per call so loading states are visible (applied before taking the lock,
 *   so parallel calls wait together); 0 in tests.
 */
class DemoFireflyRepository(
    private val clock: Clock = Clock.systemDefaultZone(),
    private val latencyMs: Long = DEFAULT_LATENCY_MS,
) : FireflyRepository {

    private val mutex = Mutex()

    /** The current data; null until first use. Guarded by [mutex]. */
    private var currentLedger: DemoLedger? = null

    /** The data, generated on first use in the UI language of that moment. Only under [mutex]. */
    private val ledger: DemoLedger
        get() = currentLedger ?: DemoSeed.create(LocalDate.now(clock), clock.zone).also { currentLedger = it }

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    private fun today(): LocalDate = LocalDate.now(clock)

    private suspend fun simulateLatency() {
        if (latencyMs > 0) delay(latencyMs)
    }

    private val warmUpScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val warmUpStarted = AtomicBoolean(false)

    /**
     * Starts generating the sample data and its derived data in the background (once), so the first screen does not
     * pay for it after its simulated latency. Called by the first read; the shell may call it when demo mode starts.
     */
    fun prewarm() {
        if (warmUpStarted.compareAndSet(false, true)) {
            // A failure here is ignored: the first read builds the data again and reports the error.
            warmUpScope.launch { runCatching { mutex.withLock { ledger.index } } }
        }
    }

    /**
     * Throws away every change of the demo and generates the sample data again, in the CURRENT UI language
     * ([cz.vymak.lampyris.i18n.AppTexts.language]); then emits on [changes] so every screen reloads. Call it after the
     * language changed.
     *
     * Everything the demo keeps in the ledger starts over: transactions, accounts, budgets, categories, tags, piggy
     * banks, subscriptions, object groups, rules, recurrences (with the occurrences created by "create now"). Ids of
     * new objects continue after the old ones ([DemoLedger.continueIdsAfter]), so the demo attachments and transaction
     * links, which live outside the ledger and are not cleared, stay with the seeded transactions they belonged to
     * (the same ids in every language) and never attach to a different object.
     *
     * Runs in the background (amounts and dates do not change, only the texts); [Job.join] waits for it. Reads that
     * come before it finishes see the old data and reload on the change.
     */
    fun resetDemoData(): Job = warmUpScope.launch {
        // A failure keeps the old data (an uncaught exception here would end the app).
        runCatching { reseed() }
        mutableChanges.tryEmit(Unit)
    }

    private suspend fun reseed() {
        mutex.withLock {
            // Never used yet (e.g. a server account): the first read seeds it in the language of that moment.
            val previous = currentLedger ?: return
            val fresh = DemoSeed.create(today(), clock.zone)
            fresh.continueIdsAfter(previous)
            fresh.index // derived data now, not on the first read after the reload
            currentLedger = fresh
        }
    }

    /** Runs [block] on the ledger off the main thread, under the lock (the simulated latency comes first). */
    private suspend fun <T> read(block: DemoLedger.() -> T): T {
        prewarm()
        simulateLatency()
        return withContext(Dispatchers.Default) {
            mutex.withLock { ledger.block() }
        }
    }

    /** Like [read], then notifies [changes] (only when [block] succeeded). Derived data is always rebuilt. */
    private suspend fun <T> write(block: DemoLedger.() -> T): T {
        val result = mutate(block)
        notifyChanged()
        return result
    }

    /** Like [write] without the notification, for bulk edits (they emit once at the end). */
    private suspend fun <T> mutate(block: DemoLedger.() -> T): T = read {
        try {
            block()
        } finally {
            invalidate()
        }
    }

    private fun notifyChanged() {
        mutableChanges.tryEmit(Unit)
    }

    /** Journal (split) ids of every demo transaction, for the demo attachments of deleted transactions or splits. */
    internal suspend fun journalIds(): Set<String> =
        read { groups.flatMapTo(HashSet()) { group -> group.splits.map { it.journalId } } }

    /** Read access for [DemoManagementRepository]: [block] gets the ledger and today's date. */
    internal suspend fun <T> readLedger(block: DemoLedger.(today: LocalDate) -> T): T = read { block(today()) }

    /**
     * Write access for [DemoManagementRepository]: like [readLedger], then emits on [changes] when [block] succeeded,
     * so every screen of the demo reloads.
     */
    internal suspend fun <T> writeLedger(block: DemoLedger.(today: LocalDate) -> T): T = write { block(today()) }

    override suspend fun serverInfo(): ServerInfo {
        simulateLatency()
        return ServerInfo(
            version = "demo",
            apiVersion = "demo",
            userEmail = "demo@lampyris.app",
            primaryCurrency = DemoCurrencies.CZK,
        )
    }

    override suspend fun primaryCurrency(): Currency = DemoCurrencies.CZK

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
        read { search(query, page) }

    override suspend fun transaction(id: String): TransactionGroup = read { transaction(id) }

    override suspend fun createTransaction(draft: TransactionDraft): TransactionGroup = write { createGroup(draft) }

    override suspend fun updateTransaction(id: String, draft: TransactionDraft): TransactionGroup =
        write { updateGroup(id, draft) }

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
    ): BulkResult = runBulk(ids, options, onMayHaveChanged = ::notifyChanged) { id -> mutate { bulkUpdate(id, change) } }

    override suspend fun deleteTransactions(ids: List<String>, options: BulkOptions): BulkResult =
        runBulk(ids, options, onMayHaveChanged = ::notifyChanged) { id -> mutate { bulkDelete(id) } }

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

    override suspend fun budgets(start: LocalDate, end: LocalDate): List<Budget> = read { budgetList(start, end) }

    override suspend fun budgetTransactions(
        budgetId: String,
        page: Int,
        start: LocalDate,
        end: LocalDate,
    ): Page<TransactionGroup> = read { budgetTransactions(budgetId, page, start, end) }

    override suspend fun categories(start: LocalDate, end: LocalDate): List<Category> = read { categoryList(start, end) }

    override suspend fun categoryTransactions(
        categoryId: String,
        page: Int,
        start: LocalDate,
        end: LocalDate,
    ): Page<TransactionGroup> = read { categoryTransactions(categoryId, page, start, end) }

    override suspend fun piggyBanks(): List<PiggyBank> = read { piggyBankList() }

    /** [expectedCurrent] is not needed: the in-memory ledger never loses an answer. */
    override suspend fun changePiggyBankAmount(
        piggyBankId: String,
        accountId: String,
        delta: BigDecimal,
        expectedCurrent: BigDecimal?,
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

    companion object {
        /** Default simulated network delay per call. */
        const val DEFAULT_LATENCY_MS: Long = 120
    }
}
