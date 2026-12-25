package cz.vymak.lampyris.domain

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.ServerInfo
import cz.vymak.lampyris.domain.model.SpentAndEarned
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import kotlinx.coroutines.flow.SharedFlow
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Different periods of limits a load asks about (the weeks of half a year or the days of a month); see
 * [FireflyRepository.budgets].
 */
const val MAX_LIMIT_PERIODS = 31

/**
 * Everything the UI needs from a Firefly III server. Implemented by
 * [cz.vymak.lampyris.data.repository.RemoteFireflyRepository] (REST API v1) and
 * [cz.vymak.lampyris.data.demo.DemoFireflyRepository] (offline sample data).
 *
 * All functions are main-safe (they switch to IO themselves) and throw [FireflyException] on failure.
 * Date ranges are inclusive and interpreted in the server's time zone, as the API does.
 *
 * A source that converts other currencies to the primary one (a preference of the user in Firefly III; the demo does too)
 * does so in everything that adds amounts up: summary, histories, expenses and incomes, budgets and categories; single
 * amounts keep their currency and have the converted one beside them (TransactionSplit.inPrimary). Only
 * [ExtrasRepository.expensesByTag] stays in the original currencies.
 */
interface FireflyRepository {

    /**
     * Emits after every successful write (create/update/delete transaction, piggy bank change, ...), so screens
     * can reload. ViewModels collect it and refresh their data.
     */
    val changes: SharedFlow<Unit>

    suspend fun serverInfo(): ServerInfo

    suspend fun primaryCurrency(): Currency

    // ---- Accounts ----

    /** All accounts of the type (all pages), active and inactive. */
    suspend fun accounts(type: AccountListType): List<Account>

    suspend fun account(id: String): Account

    /**
     * Id of the account Firefly III books the corrections of [account]'s reconciliations to, or null when there is
     * none yet. Only the web interface of Firefly III creates it (with the first correction); the API can neither
     * create it nor store a reconciliation without it.
     */
    suspend fun reconciliationAccountId(account: Account): String?

    /**
     * One page of the account's transactions (all types, including opening balances and reconciliations), newest
     * first. [start] and [end] are optional and independent (a missing bound means open-ended). Paging as in
     * [transactions].
     */
    suspend fun accountTransactions(
        accountId: String,
        page: Int,
        start: LocalDate? = null,
        end: LocalDate? = null,
    ): Page<TransactionGroup>

    // ---- Transactions ----

    /**
     * One page of transaction groups, newest first. Every paged transaction list ([accountTransactions],
     * [searchTransactions], [budgetTransactions], [categoryTransactions]) pages by SPLIT: a split group can come
     * back on several pages, each time with only some of its splits. Callers that append pages must MERGE them by
     * group id and journal id with [cz.vymak.lampyris.domain.model.mergePage] (keeping the first copy of a group id
     * keeps a partial group), and detail screens load the full group with [transaction].
     */
    suspend fun transactions(
        page: Int,
        type: TransactionListType = TransactionListType.ALL,
        start: LocalDate? = null,
        end: LocalDate? = null,
    ): Page<TransactionGroup>

    /** Firefly III search syntax, e.g. `"rohlik" amount_more:100`. */
    suspend fun searchTransactions(query: String, page: Int): Page<TransactionGroup>

    suspend fun transaction(id: String): TransactionGroup

    /**
     * Stores the transaction and returns it as the user's rules have left it ([TransactionDraft.applyRules]). When a rule
     * deletes it at once, a server answers with an error (500), the offline mode and the demo with
     * [FireflyException.LocalData.Reason.DELETED_BY_RULE].
     */
    suspend fun createTransaction(draft: TransactionDraft): TransactionGroup

    /**
     * [createTransaction] for input that is kept until it is stored, also over the end of the process. [onSend] gets the
     * attempt right before it is sent. When its outcome stays unknown ([writeOutcomeUnknown]) and the same input is saved
     * again, that attempt goes in as [earlier]: it is repeated as it was, and what the server has stored already is
     * returned instead of being stored twice. Input that has changed is a new transaction, without [earlier].
     *
     * The offline mode and the demo always know the outcome; they never call [onSend].
     */
    suspend fun createTransaction(
        draft: TransactionDraft,
        earlier: CreateAttempt?,
        onSend: (CreateAttempt) -> Unit,
    ): TransactionGroup = createTransaction(draft)

    /** Like [createTransaction], with the rules for edited transactions (a server answers 404 for a deleted one). */
    suspend fun updateTransaction(id: String, draft: TransactionDraft): TransactionGroup

    suspend fun deleteTransaction(id: String)

    /**
     * Applies [change] to every group of [ids] (each one is loaded in full first, so ids from a paged list are fine)
     * and returns one result per group; a failing group never stops the others. Rules are not run. [changes] emits
     * once at the end, and only when something may have changed.
     */
    suspend fun updateTransactions(
        ids: List<String>,
        change: BulkChange,
        options: BulkOptions = BulkOptions(),
    ): BulkResult

    /** Deletes the groups one by one; one that is already gone is skipped. Otherwise like [updateTransactions]. */
    suspend fun deleteTransactions(ids: List<String>, options: BulkOptions = BulkOptions()): BulkResult

    // ---- Dashboard data ----

    suspend fun summary(start: LocalDate, end: LocalDate): Summary

    /**
     * Balance history, one series per account with [ChartSeries.id] set to the account id. [accountIds] null = all
     * ACTIVE asset accounts; otherwise exactly these accounts (any type).
     *
     * Points are SAMPLES, not bucket aggregates: dates are ascending inside [start]..[end], the first point is at
     * [start] and the LAST point is always the balance at the end of [end] (equal to the account's current balance
     * when [end] is today). Points in between are one per [period]: the server (chart/account/overview) samples at
     * [start] + n * [period] (calendar arithmetic; month steps can drift at month ends), each value being the
     * balance at the end of that day, and so do the demo and the offline mode. So the first value is the balance at the
     * end of [start], and a point's date is not guaranteed to be a calendar bucket boundary.
     */
    suspend fun accountBalanceHistory(
        start: LocalDate,
        end: LocalDate,
        period: ChartPeriod,
        accountIds: List<String>? = null,
    ): List<ChartSeries>

    /**
     * Income (deposits) and expenses (withdrawals) per calendar-aligned bucket of [period] (weeks start on Monday);
     * transfers and reconciliations are NOT counted. Labels "earned" and "spent", values positive, one point per
     * bucket dated at the bucket start (the first bucket is clipped to [start]). When the range would give too many
     * buckets the period may be coarsened (the server implementation: more than 24 buckets, DAY -> WEEK -> MONTH ...).
     *
     * The first two series ("earned", then "spent") are in the main currency: the primary currency when there is
     * anything in it, else the currency with the largest totals. Amounts in other currencies are never silently
     * dropped: the server implementation and the offline mode do not convert them and return them as further
     * "earned"/"spent" pairs, one pair per currency, ordered by currency code; the demo data converts everything to the
     * primary currency and returns only the first pair. Callers that show one currency take the first "earned" and "spent" series.
     */
    suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod): List<ChartSeries>

    /** Expenses per category in the period, positive amounts, largest first. */
    suspend fun expensesByCategory(start: LocalDate, end: LocalDate): List<NamedAmount>

    /**
     * Expenses per budget (active and inactive budgets) plus the expenses without a budget, in the period, positive
     * amounts, largest first.
     */
    suspend fun expensesByBudget(start: LocalDate, end: LocalDate): List<NamedAmount>

    // ---- Budgets, categories, piggy banks, subscriptions, tags ----

    /**
     * Budgets with spent amounts and the budget limits overlapping the period; an inactive one comes without its limits.
     * [limitSpendingFrom]: the caller shows what was spent against the limits for other periods than this one (weeks, a
     * year) that end on that day or later; [start] means all of them. A server has to be asked about each of those
     * periods: without it such a limit has no expenses of its last day. With more than [MAX_LIMIT_PERIODS] of them (daily
     * limits of a year) none is asked and their spending is null.
     */
    suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate? = null): List<Budget>

    suspend fun budgetTransactions(budgetId: String, page: Int, start: LocalDate, end: LocalDate): Page<TransactionGroup>

    suspend fun categories(start: LocalDate, end: LocalDate): List<Category>

    /** Spent and earned without a category, like those of the [categories]. */
    suspend fun withoutCategory(start: LocalDate, end: LocalDate): SpentAndEarned

    suspend fun categoryTransactions(categoryId: String, page: Int, start: LocalDate, end: LocalDate): Page<TransactionGroup>

    suspend fun piggyBanks(): List<PiggyBank>

    /**
     * Adds (positive [delta]) or removes (negative) money in a piggy bank, on the given linked account.
     * Throws [FireflyException.Validation] if the result would be below zero or above the target.
     *
     * [expectedCurrent] is the account's saved amount the user started from. With it a change made elsewhere meanwhile is
     * refused with a [FireflyException.Validation] (nothing is written). [lost] are the changes sent since then whose
     * answer was lost: sending one of them again is safe, when it was stored the piggy bank is returned without a second
     * write. [onLost] says that this change is such a one now: it was sent and nobody knows whether it was stored.
     */
    suspend fun changePiggyBankAmount(
        piggyBankId: String,
        accountId: String,
        delta: BigDecimal,
        expectedCurrent: BigDecimal? = null,
        lost: List<BigDecimal> = emptyList(),
        onLost: () -> Unit = {},
    ): PiggyBank

    /**
     * Subscriptions (formerly bills) with pay dates and paid dates inside the period. [Subscription.nextExpectedMatch]
     * is the first expected date inside the period, else the first expected date on or after today (may lie after
     * the period), else null.
     */
    suspend fun subscriptions(start: LocalDate, end: LocalDate): List<Subscription>

    suspend fun tags(): List<Tag>

    // ---- Autocomplete (for the transaction editor) ----

    /** [types] are API display types: "Asset account", "Expense account", "Revenue account", "Loan", "Debt", "Mortgage". */
    suspend fun autocompleteAccounts(query: String, types: List<String>): List<AccountSuggestion>

    /** Categories whose name contains [query]. A blank query returns ALL categories (not just the first suggestions). */
    suspend fun autocompleteCategories(query: String): List<Suggestion>

    /**
     * Active budgets whose name contains [query]. A blank query returns ALL active budgets (not just the first page of
     * suggestions): the transaction editor's budget dropdown has no search field.
     */
    suspend fun autocompleteBudgets(query: String): List<Suggestion>

    suspend fun autocompleteTags(query: String): List<Suggestion>

    /** Descriptions of earlier transactions. */
    suspend fun autocompleteDescriptions(query: String): List<Suggestion>
}
