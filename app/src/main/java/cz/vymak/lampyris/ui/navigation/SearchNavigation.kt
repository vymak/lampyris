package cz.vymak.lampyris.ui.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import cz.vymak.lampyris.ui.search.SearchEntityKind
import cz.vymak.lampyris.ui.search.SearchPage
import cz.vymak.lampyris.ui.search.SearchTarget

/**
 * Opens what the user picked in the quick search ([search] is its entry; ignored unless it is the current one).
 * Records and transactions open over the results, so Back returns to them; an action, a screen and the full
 * transaction list replace the search.
 */
internal fun NavController.openFromSearch(search: NavBackStackEntry, target: SearchTarget) {
    if (currentBackStackEntry?.id != search.id) return
    when (target) {
        is SearchTarget.Action -> target.action.newTransaction?.let { replaceSearch(TransactionEditorRoute.forNew(it)) }
        is SearchTarget.Page -> when (target.page) {
            SearchPage.OVERVIEW -> popBackStack()
            SearchPage.TRANSACTIONS -> replaceSearchWithTab(TransactionsRoute())
            // AppContainer.pdfExportRequests opens the dialog there.
            SearchPage.FINANCIAL_REPORT -> replaceSearchWithTab(TransactionsRoute())
            SearchPage.ACCOUNTS -> replaceSearchWithTab(AccountsRoute)
            SearchPage.BUDGETS -> replaceSearchWithTab(BudgetsRoute)
            SearchPage.CHAT -> replaceSearch(ChatRoute)
            SearchPage.INSIGHTS -> replaceSearch(InsightsRoute())
            SearchPage.MONTHLY -> replaceSearch(MonthlyRoute)
            SearchPage.YEAR -> replaceSearch(YearRoute)
            SearchPage.CASH_FLOW -> replaceSearch(CashFlowRoute)
            SearchPage.SPENDING_CALENDAR -> replaceSearch(SpendingCalendarRoute())
            SearchPage.CATEGORIES -> replaceSearch(CategoriesRoute)
            SearchPage.TAGS -> replaceSearch(TagsRoute)
            SearchPage.OBJECT_GROUPS -> replaceSearch(ObjectGroupsRoute)
            SearchPage.OUTLOOK -> replaceSearch(OutlookRoute)
            SearchPage.BUDGET_PLAN -> replaceSearch(BudgetPlanRoute)
            SearchPage.PIGGY_BANKS -> replaceSearch(PiggyBanksRoute)
            SearchPage.SUBSCRIPTIONS -> replaceSearch(SubscriptionsRoute)
            SearchPage.PAYMENT_MONITOR -> replaceSearch(RegularRoute)
            SearchPage.RESERVE -> replaceSearch(ReserveRoute)
            SearchPage.STATEMENT_IMPORT -> replaceSearch(StatementImportRoute())
            SearchPage.MAIL_STATEMENTS -> replaceSearch(StatementImportRoute(mail = true))
            SearchPage.RECEIPTS -> replaceSearch(ReceiptsRoute)
            SearchPage.TEMPLATES -> replaceSearch(TemplatesRoute)
            SearchPage.RECURRENCES -> replaceSearch(RecurrencesRoute)
            SearchPage.RULES -> replaceSearch(RulesRoute)
            SearchPage.PLUS -> replaceSearch(PlusRoute)
            SearchPage.SETTINGS -> replaceSearch(SettingsRoute())
            SearchPage.NOTIFICATIONS -> replaceSearch(NotificationSettingsRoute)
            SearchPage.PAYMENTS -> replaceSearch(PaymentCaptureRoute)
            SearchPage.ABOUT -> replaceSearch(AboutRoute)
        }
        is SearchTarget.Record -> navigate(
            when (target.kind) {
                SearchEntityKind.ACCOUNT -> AccountDetailRoute(accountId = target.id)
                SearchEntityKind.CATEGORY -> CategoryDetailRoute(categoryId = target.id)
                SearchEntityKind.BUDGET -> BudgetDetailRoute(budgetId = target.id)
                SearchEntityKind.TAG -> TagDetailRoute(tagId = target.id)
                SearchEntityKind.COUNTERPARTY -> AccountDetailRoute(accountId = target.id)
                SearchEntityKind.RECURRENCE -> RecurrenceDetailRoute(recurrenceId = target.id)
                SearchEntityKind.GROUP -> ObjectGroupDetailRoute(groupId = target.id)
                // The template sets the type itself, as from a home screen shortcut.
                SearchEntityKind.TEMPLATE -> TransactionEditorRoute(templateId = target.id)
                // These have no detail screen.
                SearchEntityKind.PIGGY_BANK -> PiggyBankEditorRoute(piggyBankId = target.id)
                SearchEntityKind.SUBSCRIPTION -> SubscriptionEditorRoute(subscriptionId = target.id)
                SearchEntityKind.RULE -> RuleEditorRoute(ruleId = target.id)
            },
        )
        is SearchTarget.Transaction -> navigate(TransactionDetailRoute(transactionId = target.id))
        is SearchTarget.AllTransactions -> openTransactionSearch(target.query)
    }
}

private fun NavController.replaceSearch(route: Any) {
    navigate(route) { popUpTo<QuickSearchRoute> { inclusive = true } }
}

/** Closes the search first: it would be saved with the Overview's tab and come back with it. */
private fun NavController.replaceSearchWithTab(route: Any) {
    popBackStack()
    navigateToTopLevel(route)
}

/** The Transactions tab showing [query], instead of what that tab kept (a restored tab would keep its own search). */
private fun NavController.openTransactionSearch(query: String) {
    popBackStack()
    clearBackStack<TransactionsRoute>()
    navigate(TransactionsRoute(query = query)) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
    }
}
