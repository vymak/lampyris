package cz.vymak.lampyris.ui.navigation

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.accounts.AccountDetailScreen
import cz.vymak.lampyris.ui.accounts.AccountEditorScreen
import cz.vymak.lampyris.ui.accounts.AccountsScreen
import cz.vymak.lampyris.ui.accounts.NewAccount
import cz.vymak.lampyris.ui.budgets.BudgetDetailScreen
import cz.vymak.lampyris.ui.budgets.BudgetEditorScreen
import cz.vymak.lampyris.ui.budgets.BudgetsScreen
import cz.vymak.lampyris.ui.cashflow.CashFlowScreen
import cz.vymak.lampyris.ui.categories.CategoriesScreen
import cz.vymak.lampyris.ui.categories.CategoryDetailScreen
import cz.vymak.lampyris.ui.categories.CategoryDirection
import cz.vymak.lampyris.ui.chat.ChatScreen
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.components.LocalSharedTransitionScope
import cz.vymak.lampyris.ui.components.ProvideNavAnimatedScope
import cz.vymak.lampyris.ui.dashboard.DashboardScreen
import cz.vymak.lampyris.ui.editor.TransactionEditorScreen
import cz.vymak.lampyris.ui.groups.ObjectGroupDetailScreen
import cz.vymak.lampyris.ui.groups.ObjectGroupsScreen
import cz.vymak.lampyris.ui.insights.InsightsMode
import cz.vymak.lampyris.ui.insights.InsightsScreen
import cz.vymak.lampyris.ui.months.MonthlyScreen
import cz.vymak.lampyris.ui.more.MoreScreen
import cz.vymak.lampyris.ui.onboarding.OnboardingScreen
import cz.vymak.lampyris.ui.outlook.OutlookScreen
import cz.vymak.lampyris.ui.piggybanks.PiggyBankEditorScreen
import cz.vymak.lampyris.ui.piggybanks.PiggyBanksScreen
import cz.vymak.lampyris.ui.plan.BudgetPlanScreen
import cz.vymak.lampyris.ui.plus.LocalPlusExample
import cz.vymak.lampyris.ui.plus.PlusAiScreen
import cz.vymak.lampyris.ui.plus.PlusExample
import cz.vymak.lampyris.ui.plus.PlusFunction
import cz.vymak.lampyris.ui.plus.PlusLinks
import cz.vymak.lampyris.ui.plus.PlusOffers
import cz.vymak.lampyris.ui.plus.PlusScreen
import cz.vymak.lampyris.ui.receipts.ReceiptsScreen
import cz.vymak.lampyris.ui.reconcile.ReconcileScreen
import cz.vymak.lampyris.ui.recurrences.RecurrenceDetailScreen
import cz.vymak.lampyris.ui.recurrences.RecurrenceEditorScreen
import cz.vymak.lampyris.ui.recurrences.RecurrencesScreen
import cz.vymak.lampyris.ui.regular.PaymentMonitorScreen
import cz.vymak.lampyris.ui.regular.toPrefill
import cz.vymak.lampyris.ui.reserve.ReserveScreen
import cz.vymak.lampyris.ui.rules.RuleEditorScreen
import cz.vymak.lampyris.ui.rules.RuleSuggestionsScreen
import cz.vymak.lampyris.ui.rules.RuleTestScreen
import cz.vymak.lampyris.ui.rules.RulesScreen
import cz.vymak.lampyris.ui.search.SearchPage
import cz.vymak.lampyris.ui.search.SearchScreen
import cz.vymak.lampyris.ui.search.SearchTarget
import cz.vymak.lampyris.ui.settings.AboutScreen
import cz.vymak.lampyris.ui.settings.NotificationSettingsScreen
import cz.vymak.lampyris.ui.settings.PaymentCaptureScreen
import cz.vymak.lampyris.ui.settings.SettingsScreen
import cz.vymak.lampyris.ui.shell.topLevelDestination
import cz.vymak.lampyris.ui.spending.SpendingCalendarScreen
import cz.vymak.lampyris.ui.statements.MailSettingsScreen
import cz.vymak.lampyris.ui.statements.StatementImportScreen
import cz.vymak.lampyris.ui.subscriptions.SubscriptionEditorScreen
import cz.vymak.lampyris.ui.subscriptions.SubscriptionsScreen
import cz.vymak.lampyris.ui.tags.TagDetailScreen
import cz.vymak.lampyris.ui.tags.TagsScreen
import cz.vymak.lampyris.ui.templates.TemplatesScreen
import cz.vymak.lampyris.ui.transactions.TransactionDetailScreen
import cz.vymak.lampyris.ui.transactions.TransactionsScreen
import cz.vymak.lampyris.ui.year.YearScreen
import java.time.LocalDate

/**
 * The app's navigation graph: every route of Routes.kt wired to its screen. Start destination: [DashboardRoute].
 *
 * Every callback goes through [navigateFrom] / [popFrom] (and the editor helpers [closeEditorAfterSave] /
 * [closeEditorAfterDelete]), which act only while the calling screen is the current back stack entry. That makes
 * double taps harmless (no two detail screens, no double pop that would empty the graph) and ignores taps on a screen
 * that is already animating away.
 *
 * Editors (routes in [isEditorDestination]) rise like a sheet over the screen they were opened from. After saving,
 * the editor closes; a NEW object that has a detail screen (account, budget, recurring transaction) then opens it,
 * except an account created for the screen below ([newAccountFor]), which gets it.
 * After deleting, the editor closes together with the deleted object's detail screen right below it, so the user
 * lands on the list instead of a detail that no longer exists.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AppNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
) {
    // Shared elements (a transaction row's icon growing into the detail) morph within this layout.
    SharedTransitionLayout(modifier = modifier) {
        CompositionLocalProvider(LocalSharedTransitionScope provides this) {
            AppNavGraph(navController = navController)
        }
    }
}

@Composable
private fun AppNavGraph(navController: NavHostController) {
    val container = LocalAppContainer.current
    NavHost(
        navController = navController,
        startDestination = DashboardRoute,
        modifier = Modifier.fillMaxSize(),
        enterTransition = { forwardEnter() },
        exitTransition = { forwardExit() },
        popEnterTransition = { backwardEnter() },
        popExitTransition = { backwardExit() },
    ) {
        // ---- Top-level destinations (bottom bar / navigation rail) ----

        sharedComposable<DashboardRoute> { entry ->
            DashboardScreen(
                onOpenAccount = { id -> navController.navigateFrom(entry, AccountDetailRoute(accountId = id)) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                onAddTransaction = { navController.navigateFrom(entry, TransactionEditorRoute()) },
                onOpenBudget = { id -> navController.navigateFrom(entry, BudgetDetailRoute(budgetId = id)) },
                onOpenCategory = { id -> navController.navigateFrom(entry, CategoryDetailRoute(categoryId = id)) },
                onOpenCategories = { navController.navigateFrom(entry, CategoriesRoute) },
                onOpenAllAccounts = {
                    if (navController.isCurrent(entry)) navController.navigateToTopLevel(AccountsRoute)
                },
                onOpenAllTransactions = {
                    if (navController.isCurrent(entry)) navController.navigateToTopLevel(TransactionsRoute())
                },
                onOpenSubscriptions = { navController.navigateFrom(entry, SubscriptionsRoute) },
                onOpenInsights = { navController.navigateFrom(entry, InsightsRoute()) },
                onOpenChat = { navController.navigateFrom(entry, ChatRoute) },
                onOpenCashFlow = { navController.navigateFrom(entry, CashFlowRoute) },
                onOpenSpendingCalendar = { navController.navigateFrom(entry, SpendingCalendarRoute()) },
                onOpenSearch = { navController.navigateFrom(entry, QuickSearchRoute) },
                onOpenPaymentMonitor = { navController.navigateFrom(entry, RegularRoute) },
                onOpenYear = { navController.navigateFrom(entry, YearRoute) },
                // Back to the Overview, which then shows the account.
                onAddAccount = {
                    navController.navigateFrom(entry, AccountEditorRoute(type = AccountType.ASSET.name, forScreenBelow = true))
                },
            )
        }

        sharedComposable<TransactionsRoute> { entry ->
            TransactionsScreen(
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                onAddTransaction = { navController.navigateFrom(entry, TransactionEditorRoute()) },
                initialQuery = entry.toRoute<TransactionsRoute>().query,
            )
        }

        composable<AccountsRoute> { entry ->
            AccountsScreen(
                onOpenAccount = { id -> navController.navigateFrom(entry, AccountDetailRoute(accountId = id)) },
                onAddAccount = { type -> navController.navigateFrom(entry, AccountEditorRoute(type = type)) },
            )
        }

        composable<BudgetsRoute> { entry ->
            BudgetsScreen(
                onOpenBudget = { id -> navController.navigateFrom(entry, BudgetDetailRoute(budgetId = id)) },
                onAddBudget = { navController.navigateFrom(entry, BudgetEditorRoute()) },
                onOpenPlan = { navController.navigateFrom(entry, BudgetPlanRoute) },
            )
        }

        composable<MoreRoute> { entry ->
            MoreScreen(
                onOpenCategories = { navController.navigateFrom(entry, CategoriesRoute) },
                onOpenTags = { navController.navigateFrom(entry, TagsRoute) },
                onOpenObjectGroups = { navController.navigateFrom(entry, ObjectGroupsRoute) },
                onOpenPiggyBanks = { navController.navigateFrom(entry, PiggyBanksRoute) },
                onOpenSubscriptions = { navController.navigateFrom(entry, SubscriptionsRoute) },
                onOpenRecurrences = { navController.navigateFrom(entry, RecurrencesRoute) },
                onOpenRules = { navController.navigateFrom(entry, RulesRoute) },
                onOpenSettings = { navController.navigateFrom(entry, SettingsRoute()) },
                onOpenAbout = { navController.navigateFrom(entry, AboutRoute) },
                onOpenInsights = { navController.navigateFrom(entry, InsightsRoute()) },
                onOpenCashFlow = { navController.navigateFrom(entry, CashFlowRoute) },
                onOpenTemplates = { navController.navigateFrom(entry, TemplatesRoute) },
                onOpenReceipts = { navController.navigateFrom(entry, ReceiptsRoute) },
                onOpenStatementImport = { navController.navigateFrom(entry, StatementImportRoute()) },
                onOpenSpendingCalendar = { navController.navigateFrom(entry, SpendingCalendarRoute()) },
                onOpenMonthly = { navController.navigateFrom(entry, MonthlyRoute) },
                onOpenBudgetPlan = { navController.navigateFrom(entry, BudgetPlanRoute) },
                onOpenYear = { navController.navigateFrom(entry, YearRoute) },
                onOpenOutlook = { navController.navigateFrom(entry, OutlookRoute) },
                onOpenReserve = { navController.navigateFrom(entry, ReserveRoute) },
                onOpenPaymentMonitor = { navController.navigateFrom(entry, RegularRoute) },
                onOpenPlus = { navController.openPlus(entry) },
            )
        }

        // ---- Accounts ----

        sharedComposable<AccountDetailRoute> { entry ->
            val route = entry.toRoute<AccountDetailRoute>()
            AccountDetailScreen(
                accountId = route.accountId,
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                onAddTransaction = { accountId ->
                    navController.navigateFrom(entry, TransactionEditorRoute(accountId = accountId))
                },
                onEdit = { id -> navController.navigateFrom(entry, AccountEditorRoute(accountId = id)) },
                onReconcile = { id -> navController.navigateFrom(entry, ReconcileRoute(accountId = id)) },
            )
        }

        composable<ReconcileRoute> { entry ->
            val route = entry.toRoute<ReconcileRoute>()
            ReconcileScreen(
                accountId = route.accountId,
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                initialPeriod = route.period(),
                initialClosing = route.closing?.toBigDecimalOrNull(),
            )
        }

        editorComposable<AccountEditorRoute> { entry ->
            val route = entry.toRoute<AccountEditorRoute>()
            AccountEditorScreen(
                accountId = route.accountId,
                initialType = route.type,
                allowedTypes = route.allowedTypes?.split(',')?.map(AccountType::valueOf),
                onClose = { navController.popFrom(entry) },
                onSaved = { savedId ->
                    if (route.forScreenBelow) {
                        navController.returnNewAccount(entry, savedId)
                    } else {
                        navController.closeEditorAfterSave(
                            editor = entry,
                            detailOfNew = AccountDetailRoute(accountId = savedId).takeIf { route.accountId == null },
                        )
                    }
                },
                onDeleted = {
                    navController.closeEditorAfterDelete(entry) { below ->
                        below.destination.hasRoute<AccountDetailRoute>() &&
                            below.toRoute<AccountDetailRoute>().accountId == route.accountId
                    }
                },
            )
        }

        composable<QuickSearchRoute> { entry ->
            SearchScreen(
                onBack = { navController.popFrom(entry) },
                onOpen = { target ->
                    if (target == SearchTarget.Page(SearchPage.FINANCIAL_REPORT)) container.pdfExportRequests.value = true
                    navController.openFromSearch(entry, target)
                },
            )
        }

        // ---- AI chat (from the dashboard's top bar or a launcher shortcut) ----

        composable<ChatRoute> { entry ->
            // The conversation lives with the dashboard, which stays at the bottom of the back stack: closing the
            // chat and opening it again keeps it. Without a dashboard entry it lives with the chat itself.
            val owner = remember(entry) {
                runCatching { navController.getBackStackEntry<DashboardRoute>() }.getOrDefault(entry)
            }
            ChatScreen(onBack = { navController.popFrom(entry) }, viewModelStoreOwner = owner)
        }

        // ---- Transactions ----

        sharedComposable<TransactionDetailRoute> { entry ->
            val route = entry.toRoute<TransactionDetailRoute>()
            TransactionDetailScreen(
                transactionId = route.transactionId,
                onBack = { navController.popFrom(entry) },
                onEdit = { id -> navController.navigateFrom(entry, TransactionEditorRoute(transactionId = id)) },
                onDuplicate = { id -> navController.navigateFrom(entry, TransactionEditorRoute(duplicateOf = id)) },
                onOpenAccount = { id -> navController.navigateFrom(entry, AccountDetailRoute(accountId = id)) },
                onOpenCategory = { id -> navController.navigateFrom(entry, CategoryDetailRoute(categoryId = id)) },
                onOpenBudget = { id -> navController.navigateFrom(entry, BudgetDetailRoute(budgetId = id)) },
                onDeleted = { navController.popFrom(entry) },
                // A linked transaction opens its own detail on top of this one.
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
            )
        }

        editorComposable<TransactionEditorRoute> { entry ->
            val route = entry.toRoute<TransactionEditorRoute>()
            val isNew = route.transactionId == null
            TransactionEditorScreen(
                transactionId = route.transactionId,
                initialType = route.type,
                initialAccountId = route.accountId,
                duplicateOf = route.duplicateOf,
                autoStart = route.autoStart,
                shared = route.sharedInput(),
                prefill = route.prefill(),
                templateId = route.templateId,
                newAccount = navController.newAccountFor(entry),
                onClose = { navController.popFrom(entry) },
                // A new (or duplicated) transaction opens its detail; an edit returns to the detail, which reloads
                // through FireflyRepository.changes.
                onSaved = { savedId ->
                    navController.closeEditorAfterSave(
                        editor = entry,
                        detailOfNew = TransactionDetailRoute(transactionId = savedId).takeIf { isNew },
                    )
                },
            )
        }

        // ---- Budgets, categories, piggy banks, subscriptions ----

        sharedComposable<BudgetDetailRoute> { entry ->
            val route = entry.toRoute<BudgetDetailRoute>()
            BudgetDetailScreen(
                budgetId = route.budgetId,
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                onEdit = { id -> navController.navigateFrom(entry, BudgetEditorRoute(budgetId = id)) },
                initialPeriod = routePeriod(route.start, route.end),
            )
        }

        editorComposable<BudgetEditorRoute> { entry ->
            val route = entry.toRoute<BudgetEditorRoute>()
            BudgetEditorScreen(
                budgetId = route.budgetId,
                onClose = { navController.popFrom(entry) },
                onSaved = { savedId ->
                    navController.closeEditorAfterSave(
                        editor = entry,
                        detailOfNew = BudgetDetailRoute(budgetId = savedId).takeIf { route.budgetId == null },
                    )
                },
                onDeleted = {
                    navController.closeEditorAfterDelete(entry) { below ->
                        below.destination.hasRoute<BudgetDetailRoute>() &&
                            below.toRoute<BudgetDetailRoute>().budgetId == route.budgetId
                    }
                },
            )
        }

        composable<CategoriesRoute> { entry ->
            CategoriesScreen(
                onBack = { navController.popFrom(entry) },
                onOpenCategory = { id -> navController.navigateFrom(entry, CategoryDetailRoute(categoryId = id)) },
                onOpenWithoutCategory = { direction, period ->
                    val type = if (direction == CategoryDirection.EXPENSES) TransactionListType.WITHDRAWAL else TransactionListType.DEPOSIT
                    navController.navigateFrom(entry, transactionsWithout("category", type, period))
                },
            )
        }

        sharedComposable<CategoryDetailRoute> { entry ->
            val route = entry.toRoute<CategoryDetailRoute>()
            CategoryDetailScreen(
                categoryId = route.categoryId,
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                initialPeriod = routePeriod(route.start, route.end),
            )
        }

        composable<PiggyBanksRoute> { entry ->
            PiggyBanksScreen(
                onBack = { navController.popFrom(entry) },
                onAddPiggyBank = { navController.navigateFrom(entry, PiggyBankEditorRoute()) },
                onEditPiggyBank = { id -> navController.navigateFrom(entry, PiggyBankEditorRoute(piggyBankId = id)) },
            )
        }

        // Piggy banks have no detail screen: the editor returns to the list after save and delete alike.
        editorComposable<PiggyBankEditorRoute> { entry ->
            val route = entry.toRoute<PiggyBankEditorRoute>()
            PiggyBankEditorScreen(
                piggyBankId = route.piggyBankId,
                onClose = { navController.popFrom(entry) },
                onSaved = { navController.closeEditorAfterSave(editor = entry, detailOfNew = null) },
                onDeleted = { navController.closeEditorAfterDelete(entry) { false } },
                newAccount = navController.newAccountFor(entry),
            )
        }

        composable<SubscriptionsRoute> { entry ->
            SubscriptionsScreen(
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                onAddSubscription = { navController.navigateFrom(entry, SubscriptionEditorRoute()) },
                onEditSubscription = { id ->
                    navController.navigateFrom(entry, SubscriptionEditorRoute(subscriptionId = id))
                },
                onOpenMonitor = { navController.navigateFrom(entry, RegularRoute) },
            )
        }

        // Subscriptions have no detail screen: the editor returns to the list after save and delete alike.
        editorComposable<SubscriptionEditorRoute> { entry ->
            val route = entry.toRoute<SubscriptionEditorRoute>()
            SubscriptionEditorScreen(
                subscriptionId = route.subscriptionId,
                prefill = route.prefill(),
                onClose = { navController.popFrom(entry) },
                onSaved = { navController.closeEditorAfterSave(editor = entry, detailOfNew = null) },
                onDeleted = { navController.closeEditorAfterDelete(entry) { false } },
            )
        }

        composable<RegularRoute> { entry ->
            PaymentMonitorScreen(
                onBack = { navController.popFrom(entry) },
                onAddSubscription = { navController.navigateFrom(entry, SubscriptionEditorRoute.forNew(it.toPrefill())) },
                offers = navController.plusOffers(entry, PlusFunction.PAYMENT_MONITOR),
            )
        }

        composable<ReserveRoute> { entry ->
            ReserveScreen(
                onBack = { navController.popFrom(entry) },
                offers = navController.plusOffers(entry, PlusFunction.RESERVE),
            )
        }

        composable<OutlookRoute> { entry ->
            OutlookScreen(
                onBack = { navController.popFrom(entry) },
                onAddIncome = { navController.navigateFrom(entry, RecurrenceEditorRoute(type = TransactionType.DEPOSIT.name)) },
                offers = navController.plusOffers(entry, PlusFunction.OUTLOOK),
            )
        }

        // ---- Lampyris Plus ----

        composable<PlusRoute> { entry ->
            PlusScreen(
                onBack = { navController.popFrom(entry) },
                links = PlusLinks(
                    onOpenOutlook = { navController.navigateFrom(entry, OutlookRoute) },
                    onOpenPaymentMonitor = { navController.navigateFrom(entry, RegularRoute) },
                    onOpenReserve = { navController.navigateFrom(entry, ReserveRoute) },
                    onOpenYear = { navController.navigateFrom(entry, YearRoute) },
                    onOpenMonthly = { navController.navigateFrom(entry, MonthlyRoute) },
                    onOpenCalendar = { navController.navigateFrom(entry, SpendingCalendarRoute()) },
                    onOpenAi = { navController.navigateFrom(entry, PlusAiRoute) },
                    onOpenAiSettings = { navController.navigateFrom(entry, SettingsRoute(atAi = true)) },
                    onOpenExample = { function -> navController.navigateFrom(entry, PlusExampleRoute(function)) },
                ),
            )
        }

        composable<PlusExampleRoute> { entry ->
            val container = LocalAppContainer.current
            CompositionLocalProvider(LocalPlusExample provides container.plusExample) {
                PlusExample(entry.toRoute<PlusExampleRoute>().function, onBack = { navController.popFrom(entry) })
            }
        }

        composable<PlusAiRoute> { entry ->
            PlusAiScreen(
                onBack = { navController.popFrom(entry) },
                // Back from the settings then leads to the Plus screen, not to the finished guide.
                onReady = {
                    if (navController.isCurrent(entry)) {
                        navController.navigate(SettingsRoute(atAi = true)) { popUpTo<PlusAiRoute> { inclusive = true } }
                    }
                },
            )
        }

        composable<YearRoute> { entry ->
            YearScreen(
                onBack = { navController.popFrom(entry) },
                onOpenCategory = { id, period ->
                    navController.navigateFrom(entry, CategoryDetailRoute(id, period.start.toString(), period.end.toString()))
                },
                onOpenMerchant = { merchant, period ->
                    navController.navigateFrom(
                        entry,
                        InsightsRoute(InsightsMode.MERCHANTS.name, period.start.toString(), period.end.toString(), "id:${merchant.id}"),
                    )
                },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                offers = navController.plusOffers(entry, PlusFunction.YEAR),
            )
        }

        // ---- Insights (statistics) ----

        composable<InsightsRoute> { entry ->
            val route = entry.toRoute<InsightsRoute>()
            InsightsScreen(
                onBack = { navController.popFrom(entry) },
                onOpenAccount = { id -> navController.navigateFrom(entry, AccountDetailRoute(accountId = id)) },
                onOpenTag = { id -> navController.navigateFrom(entry, TagDetailRoute(tagId = id)) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                initialMode = InsightsMode.entries.firstOrNull { it.name == route.mode },
                initialPeriod = routePeriod(route.start, route.end),
                initialSelection = route.selected,
            )
        }

        composable<MonthlyRoute> { entry ->
            MonthlyScreen(
                onBack = { navController.popFrom(entry) },
                onOpenTransactions = { rows, row, period ->
                    navController.navigateFrom(entry, monthlyTarget(rows, row, period))
                },
                offers = navController.plusOffers(entry, PlusFunction.MONTHLY),
            )
        }

        sharedComposable<TransactionSearchRoute> { entry ->
            TransactionsScreen(
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                onAddTransaction = { navController.navigateFrom(entry, TransactionEditorRoute()) },
                initialQuery = entry.toRoute<TransactionSearchRoute>().query,
                onBack = { navController.popFrom(entry) },
            )
        }

        composable<BudgetPlanRoute> { entry ->
            BudgetPlanScreen(
                onBack = { navController.popFrom(entry) },
                onAddBudget = { navController.navigateFrom(entry, BudgetEditorRoute()) },
            )
        }

        composable<SpendingCalendarRoute> { entry ->
            val route = entry.toRoute<SpendingCalendarRoute>()
            SpendingCalendarScreen(
                initialMonth = route.month,
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                offers = navController.plusOffers(entry, PlusFunction.CALENDAR),
            )
        }

        composable<TemplatesRoute> { entry ->
            TemplatesScreen(
                onBack = { navController.popFrom(entry) },
                onUseTemplate = { template ->
                    navController.navigateFrom(
                        entry,
                        TransactionEditorRoute(type = template.type.name, templateId = template.id),
                    )
                },
            )
        }

        composable<ReceiptsRoute> { entry ->
            ReceiptsScreen(
                onBack = { navController.popFrom(entry) },
                onOpenPlus = { navController.openPlus(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                newAccount = navController.newAccountFor(entry),
            )
        }

        composable<CashFlowRoute> { entry ->
            CashFlowScreen(
                onBack = { navController.popFrom(entry) },
                onOpenBudget = { id, period ->
                    navController.navigateFrom(
                        entry,
                        BudgetDetailRoute(budgetId = id, start = period.start.toString(), end = period.end.toString()),
                    )
                },
                onOpenCategory = { id, period ->
                    navController.navigateFrom(
                        entry,
                        CategoryDetailRoute(categoryId = id, start = period.start.toString(), end = period.end.toString()),
                    )
                },
                onOpenAccount = { id -> navController.navigateFrom(entry, AccountDetailRoute(accountId = id)) },
                onOpenSubscriptions = { navController.navigateFrom(entry, SubscriptionsRoute) },
                onOpenBudgets = { if (navController.isCurrent(entry)) navController.navigateToTopLevel(BudgetsRoute) },
            )
        }

        // ---- Tags and object groups ----

        composable<TagsRoute> { entry ->
            TagsScreen(
                onBack = { navController.popFrom(entry) },
                onOpenTag = { id -> navController.navigateFrom(entry, TagDetailRoute(tagId = id)) },
            )
        }

        sharedComposable<TagDetailRoute> { entry ->
            val route = entry.toRoute<TagDetailRoute>()
            // Editing and deleting happen in a sheet inside the screen; after a delete it calls onBack itself.
            TagDetailScreen(
                tagId = route.tagId,
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
            )
        }

        composable<ObjectGroupsRoute> { entry ->
            ObjectGroupsScreen(
                onBack = { navController.popFrom(entry) },
                onOpenGroup = { id -> navController.navigateFrom(entry, ObjectGroupDetailRoute(groupId = id)) },
            )
        }

        composable<ObjectGroupDetailRoute> { entry ->
            val route = entry.toRoute<ObjectGroupDetailRoute>()
            ObjectGroupDetailScreen(
                groupId = route.groupId,
                onBack = { navController.popFrom(entry) },
                onOpenAccount = { id -> navController.navigateFrom(entry, AccountDetailRoute(accountId = id)) },
                onOpenCategory = { id -> navController.navigateFrom(entry, CategoryDetailRoute(categoryId = id)) },
            )
        }

        // ---- Rules ----

        composable<RulesRoute> { entry ->
            RulesScreen(
                onBack = { navController.popFrom(entry) },
                onOpenPlus = { navController.openPlus(entry) },
                onOpenRule = { id -> navController.navigateFrom(entry, RuleEditorRoute(ruleId = id)) },
                onAddRule = { groupId -> navController.navigateFrom(entry, RuleEditorRoute(groupId = groupId)) },
                onTestGroup = { groupId -> navController.navigateFrom(entry, RuleTestRoute(groupId = groupId)) },
                onSuggestRules = { navController.navigateFrom(entry, RuleSuggestionsRoute) },
            )
        }

        composable<RuleSuggestionsRoute> { entry ->
            RuleSuggestionsScreen(
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                onOpenRule = { id -> navController.navigateFrom(entry, RuleEditorRoute(ruleId = id)) },
            )
        }

        // Rules have no detail screen (the list opens the editor directly), so save and delete both return to the list.
        editorComposable<RuleEditorRoute> { entry ->
            val route = entry.toRoute<RuleEditorRoute>()
            RuleEditorScreen(
                ruleId = route.ruleId,
                initialGroupId = route.groupId,
                onClose = { navController.popFrom(entry) },
                onSaved = { navController.closeEditorAfterSave(editor = entry, detailOfNew = null) },
                onDeleted = { navController.closeEditorAfterDelete(entry) { false } },
                onTest = { id -> navController.navigateFrom(entry, RuleTestRoute(ruleId = id)) },
            )
        }

        composable<RuleTestRoute> { entry ->
            val route = entry.toRoute<RuleTestRoute>()
            RuleTestScreen(
                ruleId = route.ruleId,
                groupId = route.groupId,
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
            )
        }

        // ---- Recurring transactions ----

        composable<RecurrencesRoute> { entry ->
            RecurrencesScreen(
                onBack = { navController.popFrom(entry) },
                onOpenRecurrence = { id -> navController.navigateFrom(entry, RecurrenceDetailRoute(recurrenceId = id)) },
                onAddRecurrence = { navController.navigateFrom(entry, RecurrenceEditorRoute()) },
            )
        }

        sharedComposable<RecurrenceDetailRoute> { entry ->
            val route = entry.toRoute<RecurrenceDetailRoute>()
            RecurrenceDetailScreen(
                recurrenceId = route.recurrenceId,
                onBack = { navController.popFrom(entry) },
                onEdit = { id -> navController.navigateFrom(entry, RecurrenceEditorRoute(recurrenceId = id)) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(transactionId = id)) },
                onDeleted = { navController.popFrom(entry) },
            )
        }

        editorComposable<RecurrenceEditorRoute> { entry ->
            val route = entry.toRoute<RecurrenceEditorRoute>()
            RecurrenceEditorScreen(
                recurrenceId = route.recurrenceId,
                newType = TransactionType.entries.firstOrNull { it.name == route.type } ?: TransactionType.WITHDRAWAL,
                newAccount = navController.newAccountFor(entry),
                onClose = { navController.popFrom(entry) },
                onSaved = { savedId ->
                    navController.closeEditorAfterSave(
                        editor = entry,
                        detailOfNew = RecurrenceDetailRoute(recurrenceId = savedId).takeIf { route.recurrenceId == null },
                    )
                },
                onDeleted = {
                    navController.closeEditorAfterDelete(entry) { below ->
                        below.destination.hasRoute<RecurrenceDetailRoute>() &&
                            below.toRoute<RecurrenceDetailRoute>().recurrenceId == route.recurrenceId
                    }
                },
            )
        }

        // ---- Settings ----

        composable<SettingsRoute> { entry ->
            SettingsScreen(
                onBack = { navController.popFrom(entry) },
                // Signing out switches AppSettings.connectionMode to NONE and AppRoot shows onboarding by itself.
                onSignedOut = {},
                onOpenNotifications = { navController.navigateFrom(entry, NotificationSettingsRoute) },
                onOpenPayments = { navController.navigateFrom(entry, PaymentCaptureRoute) },
                onOpenMailStatements = { navController.navigateFrom(entry, MailSettingsRoute) },
                onOpenPlus = { navController.openPlus(entry) },
                openAtAi = entry.toRoute<SettingsRoute>().atAi,
            )
        }

        composable<NotificationSettingsRoute> { entry ->
            NotificationSettingsScreen(onBack = { navController.popFrom(entry) })
        }

        composable<StatementImportRoute> { entry ->
            StatementImportScreen(
                onBack = { navController.popFrom(entry) },
                onOpenTransaction = { id -> navController.navigateFrom(entry, TransactionDetailRoute(id)) },
                onOpenAccount = { id -> navController.navigateFrom(entry, AccountDetailRoute(id)) },
                onOpenMailSettings = { navController.navigateFrom(entry, MailSettingsRoute) },
                onReconcile = { accountId, period, closing ->
                    navController.navigateFrom(
                        entry,
                        ReconcileRoute(accountId, "${period.start}", "${period.end}", closing.toPlainString()),
                    )
                },
                startWithMail = entry.toRoute<StatementImportRoute>().mail,
                newAccount = navController.newAccountFor(entry),
            )
        }
        composable<MailSettingsRoute> { entry ->
            MailSettingsScreen(onBack = { navController.popFrom(entry) })
        }
        composable<PaymentCaptureRoute> { entry ->
            PaymentCaptureScreen(onBack = { navController.popFrom(entry) })
        }

        composable<AboutRoute> { entry ->
            AboutScreen(onBack = { navController.popFrom(entry) })
        }

        // Onboarding is normally shown by AppRoot outside this graph (connection mode NONE). The route is wired
        // anyway so that every route of Routes.kt resolves; after connecting it continues to the dashboard.
        composable<OnboardingRoute> { entry ->
            OnboardingScreen(
                onConnected = {
                    if (navController.isCurrent(entry)) {
                        navController.navigate(DashboardRoute) {
                            popUpTo<OnboardingRoute> { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                },
            )
        }
    }
}

/**
 * Switches to a top-level destination (bottom bar / rail tab). Each tab keeps its own back stack: the current one
 * is saved when leaving and restored when coming back.
 */
fun NavController.navigateToTopLevel(route: Any) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun NavController.isCurrent(entry: NavBackStackEntry): Boolean = currentBackStackEntry?.id == entry.id

/** The period of a detail route's optional ISO [start] and [end], or null when absent or invalid. */
private fun routePeriod(start: String?, end: String?): Period? {
    if (start == null || end == null) return null
    return runCatching { Period(LocalDate.parse(start), LocalDate.parse(end)) }.getOrNull()
}

/** Navigates only while [from] is the current entry (ignores double taps and taps during an exit animation). */
private fun NavController.navigateFrom(from: NavBackStackEntry, route: Any) {
    if (isCurrent(from)) navigate(route)
}

private fun NavController.plusOffers(entry: NavBackStackEntry, function: PlusFunction) = PlusOffers(
    onOpenPlus = { openPlus(entry) },
    onOpenExample = { navigateFrom(entry, PlusExampleRoute(function)) },
)

/** The Plus screen, the one already open below (its rows lead to the functions, whose offers lead back) or a new one. */
private fun NavController.openPlus(from: NavBackStackEntry) {
    if (isCurrent(from) && !popBackStack<PlusRoute>(inclusive = false)) navigate(PlusRoute)
}

/** Pops [entry] only while it is the current one, so a double tap on Back never pops two screens. */
private fun NavController.popFrom(entry: NavBackStackEntry) {
    if (isCurrent(entry)) popBackStack()
}

/**
 * Closes [editor] after a successful save. [detailOfNew] (the detail route of a newly created object, null for an
 * edit or an object without a detail screen) is opened in its place; an edited object's detail below the editor
 * reloads by itself through `repository.changes`.
 */
private fun NavController.closeEditorAfterSave(editor: NavBackStackEntry, detailOfNew: Any?) {
    if (!isCurrent(editor)) return
    popBackStack()
    if (detailOfNew != null) navigate(detailOfNew)
}

/** Where [returnNewAccount] leaves the id of the new account for the screen that asked for it. */
private const val NEW_ACCOUNT_KEY = "newAccountId"

/** The way from the screen of [entry] to a new account and back with its id. */
@Composable
private fun NavController.newAccountFor(entry: NavBackStackEntry): NewAccount {
    val createdId by remember(entry) { entry.savedStateHandle.getStateFlow<String?>(NEW_ACCOUNT_KEY, null) }
        .collectAsStateWithLifecycle()
    return NewAccount(
        createdId = createdId,
        open = { types ->
            navigateFrom(
                entry,
                AccountEditorRoute(type = types.first().name, forScreenBelow = true, allowedTypes = types.joinToString(",") { it.name }),
            )
        },
        onTaken = { entry.savedStateHandle[NEW_ACCOUNT_KEY] = null },
    )
}

/** Closes the account [editor] and hands the id of the new account to the screen right below ([newAccountFor]). */
private fun NavController.returnNewAccount(editor: NavBackStackEntry, accountId: String) {
    if (!isCurrent(editor)) return
    previousBackStackEntry?.savedStateHandle?.set(NEW_ACCOUNT_KEY, accountId)
    popBackStack()
}

/**
 * Closes [editor] after its object was deleted. When the screen right below is that object's detail
 * ([isDeletedDetail]), it is popped in the same step (one transition straight to the list): it would otherwise reload
 * through `repository.changes` and show a "not found" error.
 */
private fun NavController.closeEditorAfterDelete(
    editor: NavBackStackEntry,
    isDeletedDetail: (below: NavBackStackEntry) -> Boolean,
) {
    if (!isCurrent(editor)) return
    val below = previousBackStackEntry
    if (below != null && isDeletedDetail(below)) {
        popBackStack(below.destination.id, inclusive = true)
    } else {
        popBackStack()
    }
}

/**
 * A destination that lists transactions or shows one: its content gets the destination's animation, so a transaction
 * row's icon grows into the detail's ([sharedElementOrSelf]).
 */
private inline fun <reified T : Any> NavGraphBuilder.sharedComposable(
    noinline content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    composable<T> { entry -> ProvideNavAnimatedScope(this) { content(entry) } }
}

/** An editor destination: rises like a sheet over the screen it was opened from, which stays in place underneath. */
private inline fun <reified T : Any> NavGraphBuilder.editorComposable(
    noinline content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    composable<T>(
        enterTransition = { sheetEnter() },
        exitTransition = { fadeOut(tween(durationMillis = 150)) },
        popEnterTransition = { fadeIn(tween(durationMillis = 200)) },
        popExitTransition = { sheetExit() },
        content = content,
    )
}

/** Full-screen editors registered with [editorComposable]. */
private fun NavDestination.isEditorDestination(): Boolean =
    hasRoute<TransactionEditorRoute>() ||
        hasRoute<AccountEditorRoute>() ||
        hasRoute<BudgetEditorRoute>() ||
        hasRoute<SubscriptionEditorRoute>() ||
        hasRoute<PiggyBankEditorRoute>() ||
        hasRoute<RuleEditorRoute>() ||
        hasRoute<RecurrenceEditorRoute>()

// ---- Transitions ----

private const val SlideDurationMillis = 300
private const val FadeInDurationMillis = 210
private const val FadeInDelayMillis = 90
private const val FadeOutDurationMillis = 90

private fun NavBackStackEntry.isTopLevel(): Boolean = destination.topLevelDestination() != null

private fun NavBackStackEntry.isEditor(): Boolean = destination.isEditorDestination()

/** Switching between bottom bar tabs: a quiet fade-through, no sideways motion. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch(): Boolean =
    initialState.isTopLevel() && targetState.isTopLevel()

private fun fadeThroughIn(): EnterTransition =
    fadeIn(tween(FadeInDurationMillis, delayMillis = FadeInDelayMillis, easing = LinearOutSlowInEasing)) +
        scaleIn(tween(FadeInDurationMillis, delayMillis = FadeInDelayMillis, easing = LinearOutSlowInEasing), initialScale = 0.98f)

private fun fadeThroughOut(): ExitTransition =
    fadeOut(tween(FadeOutDurationMillis, easing = FastOutLinearInEasing))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.forwardEnter(): EnterTransition =
    if (isTabSwitch()) {
        fadeThroughIn()
    } else {
        slideIntoContainer(
            towards = SlideDirection.Start,
            animationSpec = tween(SlideDurationMillis, easing = FastOutSlowInEasing),
            initialOffset = { fullWidth -> fullWidth / 10 },
        ) + fadeIn(tween(FadeInDurationMillis, delayMillis = FadeInDelayMillis, easing = LinearOutSlowInEasing))
    }

private fun AnimatedContentTransitionScope<NavBackStackEntry>.forwardExit(): ExitTransition = when {
    isTabSwitch() -> fadeThroughOut()
    // The editor slides up over the current screen, which stays in place underneath.
    targetState.isEditor() -> ExitTransition.KeepUntilTransitionsFinished
    else -> slideOutOfContainer(
        towards = SlideDirection.Start,
        animationSpec = tween(SlideDurationMillis, easing = FastOutSlowInEasing),
        targetOffset = { fullWidth -> fullWidth / 10 },
    ) + fadeOut(tween(FadeOutDurationMillis, easing = FastOutLinearInEasing))
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.backwardEnter(): EnterTransition = when {
    isTabSwitch() -> fadeThroughIn()
    // Closing the editor uncovers the screen below, which never moved.
    initialState.isEditor() -> EnterTransition.None
    else -> slideIntoContainer(
        towards = SlideDirection.End,
        animationSpec = tween(SlideDurationMillis, easing = FastOutSlowInEasing),
        initialOffset = { fullWidth -> fullWidth / 10 },
    ) + fadeIn(tween(FadeInDurationMillis, delayMillis = FadeInDelayMillis, easing = LinearOutSlowInEasing))
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.backwardExit(): ExitTransition =
    if (isTabSwitch()) {
        fadeThroughOut()
    } else {
        slideOutOfContainer(
            towards = SlideDirection.End,
            animationSpec = tween(SlideDurationMillis, easing = FastOutSlowInEasing),
            targetOffset = { fullWidth -> fullWidth / 10 },
        ) + fadeOut(tween(FadeOutDurationMillis, easing = FastOutLinearInEasing))
    }

private fun AnimatedContentTransitionScope<NavBackStackEntry>.sheetEnter(): EnterTransition =
    slideIntoContainer(
        towards = SlideDirection.Up,
        animationSpec = tween(350, easing = FastOutSlowInEasing),
        initialOffset = { fullHeight -> fullHeight / 6 },
    ) + fadeIn(tween(250, easing = LinearOutSlowInEasing))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.sheetExit(): ExitTransition =
    slideOutOfContainer(
        towards = SlideDirection.Down,
        animationSpec = tween(250, easing = FastOutLinearInEasing),
        targetOffset = { fullHeight -> fullHeight / 6 },
    ) + fadeOut(tween(200, easing = FastOutLinearInEasing))
