package cz.vymak.lampyris.ui.navigation

import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.plus.PlusFunction
import cz.vymak.lampyris.ui.shell.LaunchRequest
import cz.vymak.lampyris.ui.shell.SharedInput
import cz.vymak.lampyris.ui.shell.TransactionPrefill
import cz.vymak.lampyris.ui.subscriptions.SubscriptionPrefill
import java.time.LocalDate
import kotlinx.serialization.Serializable

/*
 * Type-safe Navigation Compose routes. Top-level destinations (bottom bar / navigation rail) come first.
 */

@Serializable data object OnboardingRoute

@Serializable data object DashboardRoute
/** [query] opens the list with this search ("Show all results" of the quick search). */
@Serializable data class TransactionsRoute(val query: String? = null)
@Serializable data object AccountsRoute
@Serializable data object BudgetsRoute
/** AI chat; a top-level destination only while an AI key and model are set. */
@Serializable data object ChatRoute
@Serializable data object MoreRoute

@Serializable data class AccountDetailRoute(val accountId: String)
/** Reconciliation with a statement; from an import with its period (ISO dates) and closing balance (plain number). */
@Serializable data class ReconcileRoute(
    val accountId: String,
    val start: String? = null,
    val end: String? = null,
    val closing: String? = null,
) {
    fun period(): Period? = if (start != null && end != null) Period(LocalDate.parse(start), LocalDate.parse(end)) else null
}
@Serializable data class TransactionDetailRoute(val transactionId: String)

/**
 * Transaction editor. [transactionId] null = new transaction. [type] is a TransactionType name for a new one
 * (WITHDRAWAL default); [accountId] preselects the asset account (source of a withdrawal or transfer, destination
 * of a deposit). [duplicateOf] copies an existing transaction into a new one. [autoStart] is an EditorAutoStart name
 * (launcher shortcuts): the editor of a new transaction starts the receipt camera or dictation once it is shown.
 * [sharedText] or [sharedFile] (with [sharedName] and [sharedMime]) is content another app shared with Lampyris
 * (SharedInput; the file is already a copy in the app cache).
 */
@Serializable data class TransactionEditorRoute(
    val transactionId: String? = null,
    val type: String? = null,
    val accountId: String? = null,
    val duplicateOf: String? = null,
    val autoStart: String? = null,
    val sharedText: String? = null,
    val sharedFile: String? = null,
    val sharedName: String? = null,
    val sharedMime: String? = null,
    val prefillAmount: String? = null,
    val prefillCurrency: String? = null,
    val prefillPayee: String? = null,
    /** Epoch millis as a string (a nullable Long is no route argument type). */
    val prefillAt: String? = null,
    /** A transaction template to fill the new transaction from (a shortcut pinned to the home screen). */
    val templateId: String? = null,
) {
    /** The shared content of this editor, or null. */
    fun sharedInput(): SharedInput? =
        if (sharedText == null && sharedFile == null) {
            null
        } else {
            SharedInput(text = sharedText, file = sharedFile, name = sharedName, mime = sharedMime)
        }

    /** What a payment notification filled in, or null. */
    fun prefill(): TransactionPrefill? = prefillAmount?.let { amount ->
        TransactionPrefill(
            amount = amount,
            currency = prefillCurrency,
            payee = prefillPayee,
            at = prefillAt?.toLongOrNull(),
        )
    }

    companion object {
        /** The editor of a new transaction for [request]. */
        fun forNew(request: LaunchRequest.NewTransaction): TransactionEditorRoute = TransactionEditorRoute(
            type = request.type?.name,
            autoStart = request.autoStart?.name,
            sharedText = request.shared?.text,
            sharedFile = request.shared?.file,
            sharedName = request.shared?.name,
            sharedMime = request.shared?.mime,
            prefillAmount = request.prefill?.amount,
            prefillCurrency = request.prefill?.currency,
            prefillPayee = request.prefill?.payee,
            prefillAt = request.prefill?.at?.toString(),
            templateId = request.templateId,
        )
    }
}

/** "Import výpisu"; [mail]: start the e-mail sync right away. */
@Serializable data class StatementImportRoute(val mail: Boolean = false)
/** Settings → E-mailové výpisy: the mailbox and the rules per bank. */
@Serializable data object MailSettingsRoute

/** Settings → Platby z oznámení: which bank and wallet apps' payment notifications offer a new transaction. */
@Serializable data object PaymentCaptureRoute

/** [start] and [end] (ISO dates, both or neither) open the detail on that period instead of the current month. */
@Serializable data class BudgetDetailRoute(val budgetId: String, val start: String? = null, val end: String? = null)
@Serializable data object CategoriesRoute
/** [start] and [end] (ISO dates, both or neither) open the detail on that period instead of the current month. */
@Serializable data class CategoryDetailRoute(val categoryId: String, val start: String? = null, val end: String? = null)
@Serializable data object PiggyBanksRoute
@Serializable data object SubscriptionsRoute
/** [atAi]: open scrolled to the "Umělá inteligence" section (from the Plus screen). */
@Serializable data class SettingsRoute(val atAi: Boolean = false)
/** Settings → Notifications (reminder, upcoming payments, budgets, low balances). */
@Serializable data object NotificationSettingsRoute
@Serializable data object AboutRoute

// ---- Management (phase 2) ----
/**
 * [type] = AccountType name for a new account (ASSET, EXPENSE, REVENUE, LIABILITY). [forScreenBelow]: the screen below
 * needs the new account, so saving returns there with its id instead of opening the account's detail. [allowedTypes]:
 * names of the only types it can use, separated by commas; null = any.
 */
@Serializable data class AccountEditorRoute(
    val accountId: String? = null,
    val type: String? = null,
    val forScreenBelow: Boolean = false,
    val allowedTypes: String? = null,
)
@Serializable data object TagsRoute
@Serializable data class TagDetailRoute(val tagId: String)
@Serializable data object ObjectGroupsRoute
@Serializable data class ObjectGroupDetailRoute(val groupId: String)
@Serializable data class BudgetEditorRoute(val budgetId: String? = null)
/**
 * The subscription editor; null = a new one, which the payment monitor fills in ([name] with the rest: a plain decimal
 * [amount], the first payment as an ISO [date], a RepeatFrequency name and how many of its periods lie between payments).
 */
@Serializable data class SubscriptionEditorRoute(
    val subscriptionId: String? = null,
    val name: String? = null,
    val amount: String? = null,
    val currency: String? = null,
    val date: String? = null,
    val frequency: String? = null,
    val every: Int = 1,
) {
    fun prefill(): SubscriptionPrefill? {
        if (name == null || amount == null || date == null) return null
        return SubscriptionPrefill(
            name = name,
            amount = amount.toBigDecimalOrNull() ?: return null,
            currencyCode = currency,
            date = LocalDate.parse(date),
            frequency = RepeatFrequency.entries.firstOrNull { it.name == frequency } ?: RepeatFrequency.MONTHLY,
            every = every,
        )
    }

    companion object {
        fun forNew(prefill: SubscriptionPrefill): SubscriptionEditorRoute = SubscriptionEditorRoute(
            name = prefill.name,
            amount = prefill.amount.toPlainString(),
            currency = prefill.currencyCode,
            date = prefill.date.toString(),
            frequency = prefill.frequency.name,
            every = prefill.every,
        )
    }
}
@Serializable data class PiggyBankEditorRoute(val piggyBankId: String? = null)
@Serializable data object RulesRoute
@Serializable data class RuleEditorRoute(val ruleId: String? = null, val groupId: String? = null)
/** Preview of a rule ([ruleId]) or of a whole rule group ([groupId]). */
@Serializable data class RuleTestRoute(val ruleId: String? = null, val groupId: String? = null)
@Serializable data object RecurrencesRoute
@Serializable data class RecurrenceDetailRoute(val recurrenceId: String)
/** [type] (a TransactionType name) preselects what a new recurring transaction is; a withdrawal without it. */
@Serializable data class RecurrenceEditorRoute(val recurrenceId: String? = null, val type: String? = null)

// ---- Phase 4 ----
/**
 * Extra charts: top merchants (expense accounts), tags and income sources. [mode] (an InsightsMode name), [start] and
 * [end] (ISO dates, both or neither) and [selected] (InsightRow.key) open it on the transactions of one row.
 */
@Serializable data class InsightsRoute(
    val mode: String? = null,
    val start: String? = null,
    val end: String? = null,
    val selected: String? = null,
)
/** "Lampyris Plus": what it adds and its purchase. */
@Serializable data object PlusRoute
/** [function] with sample data and everything open; the user stays with the own data. */
@Serializable data class PlusExampleRoute(val function: PlusFunction)
/** The user's own AI key: why it is needed, and for an owner of Plus how to add it. */
@Serializable data object PlusAiRoute
/** "Rok v číslech": a year in figures with a picture to share. */
@Serializable data object YearRoute
/** "Hlídač plateb": price changes, missing payments and payments that repeat without a subscription. */
@Serializable data object RegularRoute
/** "Finanční rezerva": how long the money lasts without an income. */
@Serializable data object ReserveRoute
/** "Výhled zůstatku": the balance of the coming weeks. */
@Serializable data object OutlookRoute
/** "Měsíční srovnání": categories, budgets, merchants or tags by month. */
@Serializable data object MonthlyRoute
/** The transaction list with this search over another screen (Back returns there), not the Transactions tab. */
@Serializable data class TransactionSearchRoute(val query: String)
/** "Plánování rozpočtů": the limits of the coming months. */
@Serializable data object BudgetPlanRoute
/** AI rule suggestions for uncategorised transactions. */
@Serializable data object RuleSuggestionsRoute
/** "Peněžní tok": the river of income, savings and spending. */
@Serializable data object CashFlowRoute
/** Quick search over actions, screens, records and transactions (the magnifier of the Overview). */
@Serializable data object QuickSearchRoute
/** Transaction templates: list, rename, delete, pin to the home screen. */
@Serializable data object TemplatesRoute
/** "Receipts": many receipt photos and PDFs at once (shared ones come through AppContainer.receiptInbox). */
@Serializable data object ReceiptsRoute
/** "Kalendář výdajů"; [month] is an ISO year-month ("2026-12"), null = this month. */
@Serializable data class SpendingCalendarRoute(val month: String? = null)
