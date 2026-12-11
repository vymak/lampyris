package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.ManagementRepository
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
import cz.vymak.lampyris.domain.model.Page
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Offline [ManagementRepository] on the SAME in-memory ledger as [demo], so a created account, category or rule shows
 * up at once in every demo list, and deleting an account removes its transactions from the demo transaction lists.
 *
 * Validation follows Firefly III v6.7.15 (docs/API_MANAGEMENT_NOTES.md): [cz.vymak.lampyris.domain.FireflyException.Validation]
 * with the API's field keys (e.g. "name", "account_role", "triggers.0.active") and Czech messages; unknown ids give
 * [cz.vymak.lampyris.domain.FireflyException.NotFound].
 *
 * Every successful write emits on [changes] AND on [DemoFireflyRepository.changes] (AppContainer merges both into the
 * routed repository's changes, so screens may reload twice after a demo write). Failed writes change nothing.
 *
 * Demo simplifications (the remote server behaves as documented in the notes):
 * - recurrences create transactions only through [triggerRecurrence] (there is no cron; no rules run on them and a
 *   piggy bank is not changed); the seeded ones are linked to matching sample transactions;
 * - rule actions convert_withdrawal, convert_deposit, convert_transfer and update_piggy are accepted but do nothing;
 * - deleting a budget or subscription also clears it from recurrences (the server leaves dangling ids);
 * - [testRuleGroup] of a group without active rules returns an empty list (the server answers HTTP 500);
 * - [budget], [objectGroupMembers] report spending and pay dates of the current month.
 */
class DemoManagementRepository(private val demo: DemoFireflyRepository) : ManagementRepository {

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    private suspend fun <T> read(block: DemoLedger.(today: LocalDate) -> T): T = demo.readLedger(block)

    /** Runs [block] as a write of the demo ledger and notifies both change flows when it succeeded. */
    private suspend fun <T> write(block: DemoLedger.(today: LocalDate) -> T): T {
        val result = demo.writeLedger(block)
        mutableChanges.tryEmit(Unit)
        return result
    }

    // ---- Accounts ----

    override suspend fun accountDraft(id: String): AccountDraft = read { this.accountDraft(id) }

    override suspend fun createAccount(draft: AccountDraft): Account = write { today -> this.createAccount(draft, today) }

    override suspend fun updateAccount(id: String, draft: AccountDraft): Account =
        write { today -> this.updateAccount(id, draft, today) }

    override suspend fun deleteAccount(id: String) {
        write { this.deleteAccount(id) }
    }

    override suspend fun currencies(): List<Currency> = read { this.currencyList() }

    // ---- Categories, tags, object groups ----

    override suspend fun createCategory(draft: CategoryDraft): Category = write { this.createCategory(draft) }

    override suspend fun updateCategory(id: String, draft: CategoryDraft): Category = write { this.updateCategory(id, draft) }

    override suspend fun deleteCategory(id: String) {
        write { this.deleteCategory(id) }
    }

    override suspend fun createTag(draft: TagDraft): Tag = write { this.createTag(draft) }

    override suspend fun updateTag(id: String, draft: TagDraft): Tag = write { this.updateTag(id, draft) }

    override suspend fun deleteTag(id: String) {
        write { this.deleteTag(id) }
    }

    override suspend fun tagTransactions(tagId: String, page: Int): Page<TransactionGroup> =
        read { this.tagTransactions(tagId, page) }

    override suspend fun objectGroups(): List<ObjectGroup> = read { this.objectGroupList() }

    override suspend fun objectGroupMembers(id: String): ObjectGroupMembers = read { today -> this.objectGroupMembers(id, today) }

    override suspend fun updateObjectGroup(id: String, title: String, order: Int?): ObjectGroup =
        write { this.updateObjectGroup(id, title, order) }

    override suspend fun deleteObjectGroup(id: String) {
        write { this.deleteObjectGroup(id) }
    }

    // ---- Budgets ----

    override suspend fun budget(id: String): Budget = read { today -> this.budget(id, today) }

    override suspend fun budgetDraft(id: String): BudgetDraft = read { this.budgetDraft(id) }

    override suspend fun createBudget(draft: BudgetDraft): Budget = write { today -> this.createBudget(draft, today) }

    override suspend fun updateBudget(id: String, draft: BudgetDraft): Budget =
        write { today -> this.updateBudget(id, draft, today) }

    override suspend fun deleteBudget(id: String) {
        write { this.deleteBudget(id) }
    }

    override suspend fun setBudgetLimit(
        budgetId: String,
        start: LocalDate,
        end: LocalDate,
        amount: BigDecimal?,
        currencyCode: String?,
    ): BudgetLimit? = write { this.setBudgetLimit(budgetId, start, end, amount, currencyCode) }

    // ---- Subscriptions ----

    override suspend fun subscriptionDraft(id: String): SubscriptionDraft = read { this.subscriptionDraft(id) }

    override suspend fun createSubscription(draft: SubscriptionDraft): Subscription =
        write { today -> this.createSubscription(draft, today) }

    override suspend fun updateSubscription(id: String, draft: SubscriptionDraft): Subscription =
        write { today -> this.updateSubscription(id, draft, today) }

    override suspend fun deleteSubscription(id: String) {
        write { this.deleteSubscription(id) }
    }

    // ---- Piggy banks ----

    override suspend fun piggyBankDraft(id: String): PiggyBankDraft = read { this.piggyBankDraft(id) }

    override suspend fun createPiggyBank(draft: PiggyBankDraft): PiggyBank = write { today -> this.createPiggyBank(draft, today) }

    override suspend fun updatePiggyBank(id: String, draft: PiggyBankDraft): PiggyBank =
        write { today -> this.updatePiggyBank(id, draft, today) }

    override suspend fun deletePiggyBank(id: String) {
        write { this.deletePiggyBank(id) }
    }

    // ---- Rules ----

    override suspend fun ruleGroups(): List<RuleGroup> = read { this.ruleGroupList() }

    override suspend fun createRuleGroup(draft: RuleGroupDraft): RuleGroup = write { this.createRuleGroup(draft) }

    override suspend fun updateRuleGroup(id: String, draft: RuleGroupDraft): RuleGroup = write { this.updateRuleGroup(id, draft) }

    override suspend fun deleteRuleGroup(id: String) {
        write { this.deleteRuleGroup(id) }
    }

    override suspend fun rules(): List<Rule> = read { this.ruleList() }

    override suspend fun rule(id: String): Rule = read { this.toDomain(this.requireRule(id)) }

    override suspend fun createRule(draft: RuleDraft): Rule = write { today -> this.createRule(draft, today) }

    override suspend fun updateRule(id: String, draft: RuleDraft): Rule = write { today -> this.updateRule(id, draft, today) }

    override suspend fun deleteRule(id: String) {
        write { this.deleteRule(id) }
    }

    override suspend fun moveRule(id: String, delta: Int) {
        write { this.moveRule(id, delta) }
    }

    override suspend fun setRuleActive(id: String, active: Boolean): Rule = write { this.setRuleActive(id, active) }

    override suspend fun testRule(id: String, start: LocalDate, end: LocalDate): List<TransactionGroup> =
        read { today -> this.testRule(id, start, end, today) }

    override suspend fun applyRule(id: String, start: LocalDate, end: LocalDate) {
        write { today -> this.applyRule(id, start, end, today) }
    }

    override suspend fun testRuleGroup(id: String, start: LocalDate, end: LocalDate): List<TransactionGroup> =
        read { today -> this.testRuleGroup(id, start, end, today) }

    override suspend fun applyRuleGroup(id: String, start: LocalDate, end: LocalDate) {
        write { today -> this.applyRuleGroup(id, start, end, today) }
    }

    // ---- Recurring transactions ----

    override suspend fun recurrences(): List<Recurrence> = read { today -> this.recurrenceList(today) }

    override suspend fun recurrence(id: String): Recurrence = read { today -> this.recurrence(id, today) }

    override suspend fun createRecurrence(draft: RecurrenceDraft): Recurrence =
        write { today -> this.createRecurrence(draft, today) }

    override suspend fun updateRecurrence(id: String, draft: RecurrenceDraft): Recurrence =
        write { today -> this.updateRecurrence(id, draft, today) }

    override suspend fun setRecurrenceActive(id: String, active: Boolean): Recurrence =
        write { today -> this.setRecurrenceActive(id, active, today) }

    override suspend fun deleteRecurrence(id: String) {
        write { this.deleteRecurrence(id) }
    }

    override suspend fun recurrenceTransactions(id: String, page: Int): Page<TransactionGroup> =
        read { this.recurrenceTransactions(id, page) }

    /**
     * Occurrence date of every group created by [triggerRecurrence] (the server keeps it in journal meta). Only used
     * inside [read]/[write] blocks, i.e. under the demo ledger's lock.
     */
    private val triggeredOccurrences = HashMap<String, LocalDate>()

    /**
     * Creates the occurrence's transaction dated now, with the server's rules (see DemoRecurrenceTrigger.kt). Checked
     * first without writing, so a trigger that creates nothing does not make every screen reload.
     */
    override suspend fun triggerRecurrence(id: String, date: LocalDate): List<TransactionGroup> {
        if (!read { this.canTriggerRecurrence(id, date, triggeredOccurrences) }) return emptyList()
        return write { today ->
            val now = today.atTime(LocalTime.now().withNano(0)).atZone(ZoneId.systemDefault()).toOffsetDateTime()
            this.triggerRecurrence(id, date, now, triggeredOccurrences)
        }
    }
}
