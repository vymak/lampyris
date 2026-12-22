package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TagDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import java.math.BigDecimal
import java.time.LocalDate

/** Sends every management call to the server, to demo data or to the offline data, like [RoutingFireflyRepository]. */
class RoutingManagementRepository(
    private val settings: SettingsRepository,
    private val remote: ManagementRepository,
    private val demo: ManagementRepository,
    private val local: ManagementRepository,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : ManagementRepository {

    override val changes: SharedFlow<Unit> = merge(remote.changes, demo.changes, local.changes).shareIn(scope, SharingStarted.Eagerly)

    private suspend fun target(): ManagementRepository = when (settings.settings.first().connectionMode) {
        ConnectionMode.SERVER -> remote
        ConnectionMode.DEMO -> demo
        ConnectionMode.LOCAL -> local
        ConnectionMode.NONE -> throw FireflyException.NotConfigured()
    }

    override suspend fun accountDraft(id: String) = target().accountDraft(id)
    override suspend fun createAccount(draft: AccountDraft) = target().createAccount(draft)
    override suspend fun updateAccount(id: String, draft: AccountDraft) = target().updateAccount(id, draft)
    override suspend fun deleteAccount(id: String) = target().deleteAccount(id)
    override suspend fun currencies() = target().currencies()

    override suspend fun createCategory(draft: CategoryDraft) = target().createCategory(draft)
    override suspend fun updateCategory(id: String, draft: CategoryDraft) = target().updateCategory(id, draft)
    override suspend fun deleteCategory(id: String) = target().deleteCategory(id)

    override suspend fun createTag(draft: TagDraft) = target().createTag(draft)
    override suspend fun updateTag(id: String, draft: TagDraft) = target().updateTag(id, draft)
    override suspend fun deleteTag(id: String) = target().deleteTag(id)
    override suspend fun tagTransactions(tagId: String, page: Int, start: LocalDate?, end: LocalDate?) =
        target().tagTransactions(tagId, page, start, end)

    override suspend fun objectGroups() = target().objectGroups()
    override suspend fun objectGroupMembers(id: String) = target().objectGroupMembers(id)
    override suspend fun updateObjectGroup(id: String, title: String, order: Int?) = target().updateObjectGroup(id, title, order)
    override suspend fun deleteObjectGroup(id: String) = target().deleteObjectGroup(id)

    override suspend fun budget(id: String) = target().budget(id)
    override suspend fun budgetDraft(id: String) = target().budgetDraft(id)
    override suspend fun createBudget(draft: BudgetDraft) = target().createBudget(draft)
    override suspend fun updateBudget(id: String, draft: BudgetDraft) = target().updateBudget(id, draft)
    override suspend fun deleteBudget(id: String) = target().deleteBudget(id)
    override suspend fun setBudgetLimit(
        budgetId: String,
        start: LocalDate,
        end: LocalDate,
        amount: BigDecimal?,
        currencyCode: String?,
    ) = target().setBudgetLimit(budgetId, start, end, amount, currencyCode)

    override suspend fun subscriptionDraft(id: String) = target().subscriptionDraft(id)
    override suspend fun createSubscription(draft: SubscriptionDraft) = target().createSubscription(draft)
    override suspend fun updateSubscription(id: String, draft: SubscriptionDraft) = target().updateSubscription(id, draft)
    override suspend fun deleteSubscription(id: String) = target().deleteSubscription(id)

    override suspend fun piggyBankDraft(id: String) = target().piggyBankDraft(id)
    override suspend fun createPiggyBank(draft: PiggyBankDraft) = target().createPiggyBank(draft)
    override suspend fun updatePiggyBank(id: String, draft: PiggyBankDraft) = target().updatePiggyBank(id, draft)
    override suspend fun deletePiggyBank(id: String) = target().deletePiggyBank(id)

    override suspend fun ruleGroups() = target().ruleGroups()
    override suspend fun createRuleGroup(draft: RuleGroupDraft) = target().createRuleGroup(draft)
    override suspend fun updateRuleGroup(id: String, draft: RuleGroupDraft) = target().updateRuleGroup(id, draft)
    override suspend fun deleteRuleGroup(id: String) = target().deleteRuleGroup(id)
    override suspend fun rules() = target().rules()
    override suspend fun rule(id: String) = target().rule(id)
    override suspend fun createRule(draft: RuleDraft) = target().createRule(draft)
    override suspend fun updateRule(id: String, draft: RuleDraft) = target().updateRule(id, draft)
    override suspend fun deleteRule(id: String) = target().deleteRule(id)
    override suspend fun moveRule(id: String, delta: Int) = target().moveRule(id, delta)
    override suspend fun setRuleActive(id: String, active: Boolean) = target().setRuleActive(id, active)
    override suspend fun testRule(id: String, start: LocalDate, end: LocalDate) = target().testRule(id, start, end)
    override suspend fun applyRule(id: String, start: LocalDate, end: LocalDate) = target().applyRule(id, start, end)
    override suspend fun testRuleGroup(id: String, start: LocalDate, end: LocalDate) = target().testRuleGroup(id, start, end)
    override suspend fun applyRuleGroup(id: String, start: LocalDate, end: LocalDate) = target().applyRuleGroup(id, start, end)

    override suspend fun recurrences() = target().recurrences()
    override suspend fun recurrence(id: String) = target().recurrence(id)
    override suspend fun createRecurrence(draft: RecurrenceDraft) = target().createRecurrence(draft)
    override suspend fun updateRecurrence(id: String, draft: RecurrenceDraft) = target().updateRecurrence(id, draft)
    override suspend fun setRecurrenceActive(id: String, active: Boolean) = target().setRecurrenceActive(id, active)
    override suspend fun triggerRecurrence(id: String, date: LocalDate) = target().triggerRecurrence(id, date)
    override suspend fun deleteRecurrence(id: String) = target().deleteRecurrence(id)
    override suspend fun recurrenceTransactions(id: String, page: Int) = target().recurrenceTransactions(id, page)
}
