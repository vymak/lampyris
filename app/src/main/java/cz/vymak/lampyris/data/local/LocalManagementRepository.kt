package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetLimit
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
import cz.vymak.lampyris.i18n.AppTexts
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

private fun notAvailable(): FireflyException =
    FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_AVAILABLE)

/**
 * Accounts, categories, tags and object groups of the offline mode, by the rules of [ledger] (the same as in the demo).
 * Creating what only a Firefly III server keeps (budgets, piggy banks, subscriptions, rules, recurring transactions)
 * is refused; the screens do not offer it, so their lists stay empty.
 */
internal class LocalManagementRepository(
    private val local: LocalFireflyRepository,
    private val ledger: DemoManagementRepository = DemoManagementRepository(local),
) : ManagementRepository by ledger {

    override suspend fun updateAccount(id: String, draft: AccountDraft): Account {
        // Amounts of its transactions are in the old currency and there are no rates to convert them.
        val fixed = local.readLedger {
            val account = findAccount(id)
            val code = draft.currencyCode?.trim()?.takeIf { it.isNotEmpty() }
            account != null && code != null && !code.equals(account.currency.code, ignoreCase = true) &&
                index.groupsByAccount[id].orEmpty().isNotEmpty()
        }
        if (fixed) {
            val message = AppTexts.string(R.string.local_currency_fixed)
            throw FireflyException.Validation(message, mapOf("currency_code" to listOf(message)))
        }
        return ledger.updateAccount(id, draft)
    }

    override suspend fun createBudget(draft: BudgetDraft): Budget = throw notAvailable()

    override suspend fun setBudgetLimit(
        budgetId: String,
        start: LocalDate,
        end: LocalDate,
        amount: BigDecimal?,
        currencyCode: String?,
    ): BudgetLimit? = throw notAvailable()

    override suspend fun createSubscription(draft: SubscriptionDraft): Subscription = throw notAvailable()

    override suspend fun createPiggyBank(draft: PiggyBankDraft): PiggyBank = throw notAvailable()

    override suspend fun createRuleGroup(draft: RuleGroupDraft): RuleGroup = throw notAvailable()

    override suspend fun createRule(draft: RuleDraft): Rule = throw notAvailable()

    override suspend fun createRecurrence(draft: RecurrenceDraft): Recurrence = throw notAvailable()
}

/** Statistics and the CSV export from the ledger ([ledger]); links between transactions are not kept offline. */
internal class LocalExtrasRepository(private val ledger: ExtrasRepository) : ExtrasRepository by ledger {
    override suspend fun linkTypes(): List<LinkType> = emptyList()

    override suspend fun linksOfJournal(journalId: String): List<TransactionLink> = emptyList()

    override suspend fun createLink(
        linkTypeId: String,
        inwardJournalId: String,
        outwardJournalId: String,
        notes: String?,
    ): TransactionLink = throw notAvailable()

    override suspend fun deleteLink(linkId: String) = throw notAvailable()
}

/** Attachments are not kept offline yet. */
internal class LocalAttachmentRepository : AttachmentRepository {
    override val changes: SharedFlow<Unit> = MutableSharedFlow<Unit>().asSharedFlow()

    override suspend fun isAvailable(): Boolean = false

    override suspend fun transactionAttachments(groupId: String): List<Attachment> = emptyList()

    override suspend fun upload(journalId: String, file: File, fileName: String, title: String?): Attachment =
        throw notAvailable()

    override suspend fun download(attachmentId: String, target: File) = throw notAvailable()

    override suspend fun delete(attachmentId: String) = throw notAvailable()
}
