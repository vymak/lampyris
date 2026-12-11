package cz.vymak.lampyris.ui.navigation

import kotlinx.serialization.Serializable

/*
 * Type-safe Navigation Compose routes. Top-level destinations (bottom bar / navigation rail) come first.
 */

@Serializable data object OnboardingRoute

@Serializable data object DashboardRoute
@Serializable data object TransactionsRoute
@Serializable data object AccountsRoute
@Serializable data object BudgetsRoute
/** AI chat; a top-level destination only while an AI key and model are set. */
@Serializable data object ChatRoute
@Serializable data object MoreRoute

@Serializable data class AccountDetailRoute(val accountId: String)
@Serializable data class TransactionDetailRoute(val transactionId: String)

/**
 * Transaction editor. [transactionId] null = new transaction. [type] is a TransactionType name for a new one
 * (WITHDRAWAL default); [accountId] preselects the asset account (source of a withdrawal or transfer, destination
 * of a deposit). [duplicateOf] copies an existing transaction into a new one. [autoStart] is an EditorAutoStart name
 * (launcher shortcuts): the editor of a new transaction starts the receipt camera or dictation once it is shown.
 */
@Serializable data class TransactionEditorRoute(
    val transactionId: String? = null,
    val type: String? = null,
    val accountId: String? = null,
    val duplicateOf: String? = null,
    val autoStart: String? = null,
)

@Serializable data class BudgetDetailRoute(val budgetId: String)
@Serializable data object CategoriesRoute
@Serializable data class CategoryDetailRoute(val categoryId: String)
@Serializable data object PiggyBanksRoute
@Serializable data object SubscriptionsRoute
@Serializable data object SettingsRoute
/** Settings → Notifications (reminder, upcoming payments, budgets, low balances). */
@Serializable data object NotificationSettingsRoute
@Serializable data object AboutRoute

// ---- Management (phase 2) ----
/** [type] = AccountType name for a new account (ASSET, EXPENSE, REVENUE, LIABILITY). */
@Serializable data class AccountEditorRoute(val accountId: String? = null, val type: String? = null)
@Serializable data object TagsRoute
@Serializable data class TagDetailRoute(val tagId: String)
@Serializable data object ObjectGroupsRoute
@Serializable data class ObjectGroupDetailRoute(val groupId: String)
@Serializable data class BudgetEditorRoute(val budgetId: String? = null)
@Serializable data class SubscriptionEditorRoute(val subscriptionId: String? = null)
@Serializable data class PiggyBankEditorRoute(val piggyBankId: String? = null)
@Serializable data object RulesRoute
@Serializable data class RuleEditorRoute(val ruleId: String? = null, val groupId: String? = null)
/** Preview of a rule ([ruleId]) or of a whole rule group ([groupId]). */
@Serializable data class RuleTestRoute(val ruleId: String? = null, val groupId: String? = null)
@Serializable data object RecurrencesRoute
@Serializable data class RecurrenceDetailRoute(val recurrenceId: String)
@Serializable data class RecurrenceEditorRoute(val recurrenceId: String? = null)

// ---- Phase 4 ----
/** Extra charts: top merchants (expense accounts), tags and income sources. */
@Serializable data object InsightsRoute
/** AI rule suggestions for uncategorised transactions. */
@Serializable data object RuleSuggestionsRoute
