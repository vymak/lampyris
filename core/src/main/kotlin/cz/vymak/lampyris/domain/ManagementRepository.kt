package cz.vymak.lampyris.domain

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.ObjectGroup
import cz.vymak.lampyris.domain.model.ObjectGroupMembers
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TagDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Create/edit/delete of everything except transactions (phase 2). Implemented by
 * [cz.vymak.lampyris.data.repository.RemoteManagementRepository] and
 * [cz.vymak.lampyris.data.demo.DemoManagementRepository], routed by RoutingManagementRepository.
 *
 * Same rules as [FireflyRepository]: main-safe, throws [FireflyException] (Validation carries server field keys).
 * Every successful write emits on [changes]; AppContainer merges it into [FireflyRepository.changes], so all
 * screens reload. Server specifics are in docs/API_MANAGEMENT_NOTES.md.
 */
interface ManagementRepository {

    /** Emits after every successful write (MutableSharedFlow(extraBufferCapacity = 8), tryEmit). */
    val changes: kotlinx.coroutines.flow.SharedFlow<Unit>

    // ---- Accounts ----

    /** Prefilled draft of an existing account for the editor (includes fields not in [Account]). */
    suspend fun accountDraft(id: String): AccountDraft
    suspend fun createAccount(draft: AccountDraft): Account
    /** [draft].type is ignored; the server never changes the account family. */
    suspend fun updateAccount(id: String, draft: AccountDraft): Account
    /**
     * Deletes the account AND every transaction touching it (also transfers, which changes other balances) and
     * every recurrence that references it. Irreversible; the UI must warn.
     */
    suspend fun deleteAccount(id: String)

    /** Currencies the user can pick (enabled ones first). */
    suspend fun currencies(): List<Currency>

    // ---- Categories, tags, object groups ----

    suspend fun createCategory(draft: CategoryDraft): Category
    suspend fun updateCategory(id: String, draft: CategoryDraft): Category
    /** Transactions keep existing but lose the category. */
    suspend fun deleteCategory(id: String)

    suspend fun createTag(draft: TagDraft): Tag
    suspend fun updateTag(id: String, draft: TagDraft): Tag
    /** Transactions keep existing but lose the tag. */
    suspend fun deleteTag(id: String)
    /** Newest first; with both [start] and [end] only those of the (inclusive) period. Paging as in [FireflyRepository.transactions]. */
    suspend fun tagTransactions(
        tagId: String,
        page: Int,
        start: LocalDate? = null,
        end: LocalDate? = null,
    ): cz.vymak.lampyris.domain.model.Page<TransactionGroup>

    /** Groups sorted by order. Groups are created implicitly by giving an object a new group title. */
    suspend fun objectGroups(): List<ObjectGroup>
    suspend fun objectGroupMembers(id: String): ObjectGroupMembers
    suspend fun updateObjectGroup(id: String, title: String, order: Int? = null): ObjectGroup
    /** Detaches every member first (the server would leave orphans otherwise), then deletes the group. */
    suspend fun deleteObjectGroup(id: String)

    // ---- Budgets ----

    suspend fun budget(id: String): Budget
    suspend fun budgetDraft(id: String): BudgetDraft
    suspend fun createBudget(draft: BudgetDraft): Budget
    suspend fun updateBudget(id: String, draft: BudgetDraft): Budget
    /** Also deletes all its budget limits. */
    suspend fun deleteBudget(id: String)

    /**
     * Sets the budget amount for exactly [start]..[end] (e.g. the current month): creates the limit, updates the
     * existing one with the same dates, or deletes it when [amount] is null or zero. Returns the limit or null.
     */
    suspend fun setBudgetLimit(
        budgetId: String,
        start: LocalDate,
        end: LocalDate,
        amount: BigDecimal?,
        currencyCode: String? = null,
    ): BudgetLimit?

    // ---- Subscriptions (formerly bills) ----

    suspend fun subscriptionDraft(id: String): SubscriptionDraft
    suspend fun createSubscription(draft: SubscriptionDraft): Subscription
    suspend fun updateSubscription(id: String, draft: SubscriptionDraft): Subscription
    /** Linked transactions stay. */
    suspend fun deleteSubscription(id: String)

    // ---- Piggy banks ----

    suspend fun piggyBankDraft(id: String): PiggyBankDraft
    suspend fun createPiggyBank(draft: PiggyBankDraft): PiggyBank
    suspend fun updatePiggyBank(id: String, draft: PiggyBankDraft): PiggyBank
    suspend fun deletePiggyBank(id: String)

    // ---- Rules ----

    /** Groups sorted by order. */
    suspend fun ruleGroups(): List<RuleGroup>
    suspend fun createRuleGroup(draft: RuleGroupDraft): RuleGroup
    suspend fun updateRuleGroup(id: String, draft: RuleGroupDraft): RuleGroup
    /** Also deletes all rules in the group. */
    suspend fun deleteRuleGroup(id: String)

    /** All rules, sorted by group order, then rule order. */
    suspend fun rules(): List<Rule>
    suspend fun rule(id: String): Rule
    suspend fun createRule(draft: RuleDraft): Rule
    /** Sends the complete triggers and actions lists (they replace the stored ones). */
    suspend fun updateRule(id: String, draft: RuleDraft): Rule
    suspend fun deleteRule(id: String)
    /** Moves a rule one position up (-1) or down (+1) inside its group. */
    suspend fun moveRule(id: String, delta: Int)
    /** Switches only `active`; the stored triggers and actions stay as they are (also when changed elsewhere). */
    suspend fun setRuleActive(id: String, active: Boolean): Rule

    /** Transactions in [start]..[end] the rule WOULD change (read-only preview). */
    suspend fun testRule(id: String, start: LocalDate, end: LocalDate): List<TransactionGroup>
    /** Runs the rule on existing transactions in [start]..[end]. Irreversible. */
    suspend fun applyRule(id: String, start: LocalDate, end: LocalDate)
    suspend fun testRuleGroup(id: String, start: LocalDate, end: LocalDate): List<TransactionGroup>
    suspend fun applyRuleGroup(id: String, start: LocalDate, end: LocalDate)

    // ---- Recurring transactions ----

    /** All recurrences (all pages), sorted by next occurrence. */
    suspend fun recurrences(): List<Recurrence>
    suspend fun recurrence(id: String): Recurrence
    suspend fun createRecurrence(draft: RecurrenceDraft): Recurrence
    /** Only for recurrences with exactly one repetition and one transaction. */
    suspend fun updateRecurrence(id: String, draft: RecurrenceDraft): Recurrence
    /** Pauses or resumes; nothing else changes (notes keep their line breaks). Works for every recurrence. */
    suspend fun setRecurrenceActive(id: String, active: Boolean): Recurrence
    /**
     * Creates the transaction of the occurrence on [date] now (POST recurrences/{id}/trigger?date=YYYY-MM-DD, phase 4),
     * e.g. when the server cron missed it. Returns the created groups (empty when the server created nothing).
     */
    suspend fun triggerRecurrence(id: String, date: LocalDate): List<TransactionGroup>
    /** Transactions already created stay. */
    suspend fun deleteRecurrence(id: String)
    suspend fun recurrenceTransactions(id: String, page: Int): cz.vymak.lampyris.domain.model.Page<TransactionGroup>
}
