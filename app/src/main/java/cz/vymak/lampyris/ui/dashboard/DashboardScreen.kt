package cz.vymak.lampyris.ui.dashboard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.ui.budgets.BudgetLimitDialog
import cz.vymak.lampyris.ui.budgets.LimitRequest
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.format.formatMonthYear
import cz.vymak.lampyris.ui.plus.FindingCard
import cz.vymak.lampyris.ui.regular.Finding
import cz.vymak.lampyris.ui.regular.FindingViewModel
import java.time.YearMonth
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The dashboard ("Přehled"): net worth with a 30-day trend, KPI tiles, accounts, income vs expenses, expenses by
 * category, the top merchants of the month (its "Vše" opens the statistics, [onOpenInsights]), budgets, upcoming
 * payments and the latest transactions. Each section loads on its own. The budget limits shown can be changed right here
 * ([BudgetLimitDialog]); after a save every section reloads through `repository.changes`.
 */
@Composable
fun DashboardScreen(
    onOpenAccount: (accountId: String) -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onAddTransaction: () -> Unit,
    onOpenBudget: (budgetId: String) -> Unit,
    onOpenCategory: (categoryId: String) -> Unit,
    onOpenCategories: () -> Unit,
    onOpenAllAccounts: () -> Unit,
    onOpenAllTransactions: () -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenInsights: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenCashFlow: () -> Unit,
    onOpenSpendingCalendar: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenPaymentMonitor: () -> Unit,
    onOpenYear: () -> Unit,
    onAddAccount: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    // The chat icon shows only while an AI key and model are set (hidden until the settings are read).
    val aiSettings = container.ai.settings
    val aiReady by remember(aiSettings) {
        aiSettings.map { it.isReady }.catch { emit(false) }
    }.collectAsStateWithLifecycle(initialValue = false)
    val viewModel: DashboardViewModel = viewModel {
        DashboardViewModel(
            repository = container.repository,
            settingsRepository = container.settingsRepository,
            extras = container.extras,
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()

    val findingViewModel: FindingViewModel = viewModel {
        FindingViewModel(container.findings, container.insightPreferences, container.repository.changes)
    }
    ReloadOnChangesWhileVisible(findingViewModel.changeGate)
    val finding by findingViewModel.finding.collectAsStateWithLifecycle()
    // After the Overview itself, also on a new day, so that what it may load does not hold up the screen.
    val overviewLoaded = !state.isLoading && state.recent is LoadState.Success && state.summary is LoadState.Success
    LaunchedEffect(overviewLoaded, state.today) { if (overviewLoaded) findingViewModel.check() }

    // A new day (or month) while the app was in the background moves the dashboard on.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResumed() }

    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    val resources = LocalResources.current
    LaunchedEffect(state.refreshError) {
        val error = state.refreshError ?: return@LaunchedEffect
        viewModel.consumeRefreshError()
        // Own scope: consuming the error restarts this effect, which must not cancel the snackbar.
        snackbarScope.launch {
            val result = snackbarHostState.showSnackbar(
                message = errorMessage(resources, error),
                actionLabel = resources.getString(R.string.common_retry),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.refresh()
        }
    }

    // The limit being edited (survives rotation and the end of the process).
    var limitRequest by rememberSaveable { mutableStateOf<LimitRequest?>(null) }
    var lastLimitBudget by remember(limitRequest) { mutableStateOf<Budget?>(null) }

    // The shell provides LocalHideAmounts from the settings too; providing the dashboard's own value here makes the
    // eye toggle take effect immediately (optimistic) and keeps it working without the shell.
    CompositionLocalProvider(LocalHideAmounts provides state.hideAmounts) {
        DashboardContent(
            state = state,
            finding = finding,
            onOpenFinding = {
                if (it is Finding.Review) onOpenYear() else onOpenPaymentMonitor()
                findingViewModel.opened(it)
            },
            onCloseFinding = findingViewModel::close,
            onRefresh = {
                viewModel.refresh()
                findingViewModel.refresh()
            },
            onRetry = viewModel::retry,
            onToggleHideAmounts = viewModel::toggleHideAmounts,
            onOpenAccount = onOpenAccount,
            onOpenTransaction = onOpenTransaction,
            onAddTransaction = onAddTransaction,
            onOpenBudget = onOpenBudget,
            onOpenCategory = onOpenCategory,
            onOpenCategories = onOpenCategories,
            onOpenAllAccounts = onOpenAllAccounts,
            onOpenAllTransactions = onOpenAllTransactions,
            onOpenSubscriptions = onOpenSubscriptions,
            onOpenInsights = onOpenInsights,
            onOpenChat = onOpenChat.takeIf { aiReady },
            onOpenCashFlow = onOpenCashFlow,
            onOpenSpendingCalendar = onOpenSpendingCalendar,
            onOpenSearch = onOpenSearch,
            onPaceShown = viewModel::onPaceShown,
            onPaceExcludeSubscriptionsChange = viewModel::setPaceExcludesSubscriptions,
            onEditBudgetLimit = { limitRequest = state.limitRequest(it) },
            onAddAccount = onAddAccount,
            snackbarHostState = snackbarHostState,
        )

        val request = limitRequest
        val limitBudget = request?.let { state.budgetIn(it, lastLimitBudget) }
        if (request != null && limitBudget != null) {
            SideEffect { lastLimitBudget = limitBudget }
            BudgetLimitDialog(
                budget = limitBudget,
                start = request.period.start,
                end = request.period.end,
                onDismiss = { limitRequest = null },
                onSaved = {
                    limitRequest = null
                    snackbarScope.launch {
                        snackbarHostState.showSnackbar(resources.getString(R.string.dashboard_budget_limit_changed))
                    }
                },
            )
        } else if (request != null && state.isLost(request, lastLimitBudget)) {
            LaunchedEffect(request) { limitRequest = null }
        }
    }
}

/** Stateless dashboard: top bar, pull-to-refresh list of sections and the "Přidat" FAB. Previewable. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardContent(
    state: DashboardUiState,
    onRefresh: () -> Unit,
    onRetry: (DashboardSection) -> Unit,
    onToggleHideAmounts: () -> Unit,
    onOpenAccount: (accountId: String) -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onAddTransaction: () -> Unit,
    onOpenBudget: (budgetId: String) -> Unit,
    onOpenCategory: (categoryId: String) -> Unit,
    onOpenCategories: () -> Unit,
    onOpenAllAccounts: () -> Unit,
    onOpenAllTransactions: () -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenInsights: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenChat: (() -> Unit)? = null,
    onOpenCashFlow: (() -> Unit)? = null,
    onOpenSpendingCalendar: (() -> Unit)? = null,
    onOpenSearch: () -> Unit = {},
    onPaceShown: () -> Unit = {},
    onPaceExcludeSubscriptionsChange: (Boolean) -> Unit = {},
    onEditBudgetLimit: ((budgetId: String) -> Unit)? = null,
    onAddAccount: () -> Unit = {},
    finding: Finding? = null,
    onOpenFinding: (Finding) -> Unit = {},
    onCloseFinding: (Finding) -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val listState = rememberLazyListState()
    val fabExpanded by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    val layoutDirection = LocalLayoutDirection.current

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            DashboardTopBar(
                month = state.month,
                hideAmounts = state.hideAmounts,
                onToggleHideAmounts = onToggleHideAmounts,
                onOpenSearch = onOpenSearch,
                onOpenChat = onOpenChat,
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text(stringResource(R.string.common_add)) },
                icon = {
                    // Collapsed, the FAB has no visible text: the icon then carries the label.
                    val label = stringResource(R.string.dashboard_add_transaction)
                    Icon(imageVector = Icons.Rounded.Add, contentDescription = if (fabExpanded) null else label)
                },
                onClick = onAddTransaction,
                expanded = fabExpanded,
                // Brand accent: the add-transaction FAB is Amber Gold with a deep-base icon.
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                ),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = MaxContentWidth)
                    .fillMaxWidth(),
                // Bottom: the Scaffold's bottom inset plus room for the FAB, so the last card can scroll above it.
                contentPadding = PaddingValues(top = 8.dp, bottom = innerPadding.calculateBottomPadding() + 96.dp),
            ) {
                item(key = "hero", contentType = "hero") {
                    NetWorthHero(
                        summary = state.summary,
                        trend = state.balanceTrend,
                        onRetry = { onRetry(DashboardSection.SUMMARY) },
                    )
                }
                item(key = "kpi", contentType = "kpi") {
                    KpiGrid(
                        summary = state.summary,
                        budgets = state.budgets,
                        onOpenSubscriptions = onOpenSubscriptions,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                if (finding != null) {
                    item(key = "finding", contentType = "finding") {
                        FindingCard(
                            finding = finding,
                            onOpen = { onOpenFinding(finding) },
                            onClose = { onCloseFinding(finding) },
                            modifier = Modifier
                                .animateItem()
                                .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                        )
                    }
                }
                item(key = "accounts", contentType = "accounts") {
                    AccountsSection(
                        state = state.accounts,
                        hasAccounts = state.hasAccounts,
                        onAddAccount = onAddAccount,
                        onOpenAccount = onOpenAccount,
                        onOpenAllAccounts = onOpenAllAccounts,
                        onRetry = { onRetry(DashboardSection.ACCOUNTS) },
                        modifier = Modifier.padding(top = SectionSpacing),
                    )
                }
                item(key = "cash_flow", contentType = "cash_flow") {
                    CashFlowSection(
                        state = state.cashFlow,
                        onRetry = { onRetry(DashboardSection.CASH_FLOW) },
                        modifier = Modifier.padding(top = SectionSpacing),
                        onOpenCashFlow = onOpenCashFlow,
                    )
                }
                item(key = "spending_pace", contentType = "spending_pace") {
                    // Loaded only once the card is composed: it pages through two months of expenses.
                    LaunchedEffect(Unit) { onPaceShown() }
                    SpendingPaceSection(
                        state = state.spendingPace,
                        excludeSubscriptions = state.paceExcludesSubscriptions,
                        onExcludeSubscriptionsChange = onPaceExcludeSubscriptionsChange,
                        onRetry = { onRetry(DashboardSection.SPENDING_PACE) },
                        modifier = Modifier.padding(top = SectionSpacing),
                        onOpenCalendar = onOpenSpendingCalendar,
                    )
                }
                item(key = "categories", contentType = "categories") {
                    CategoriesSection(
                        state = state.categories,
                        onOpenCategory = onOpenCategory,
                        onOpenCategories = onOpenCategories,
                        onRetry = { onRetry(DashboardSection.CATEGORIES) },
                        modifier = Modifier.padding(top = SectionSpacing),
                    )
                }
                item(key = "top_merchants", contentType = "top_merchants") {
                    TopMerchantsSection(
                        state = state.topMerchants,
                        onOpenAccount = onOpenAccount,
                        onOpenInsights = onOpenInsights,
                        onRetry = { onRetry(DashboardSection.TOP_MERCHANTS) },
                        modifier = Modifier.padding(top = SectionSpacing),
                    )
                }
                item(key = "budgets", contentType = "budgets") {
                    BudgetsSection(
                        state = state.budgets,
                        onOpenBudget = onOpenBudget,
                        onRetry = { onRetry(DashboardSection.BUDGETS) },
                        modifier = Modifier.padding(top = SectionSpacing),
                        onEditLimit = onEditBudgetLimit,
                    )
                }
                item(key = "upcoming", contentType = "upcoming") {
                    UpcomingSection(
                        state = state.upcoming,
                        today = state.today,
                        onOpenSubscriptions = onOpenSubscriptions,
                        onRetry = { onRetry(DashboardSection.UPCOMING) },
                        modifier = Modifier.padding(top = SectionSpacing),
                    )
                }
                item(key = "recent", contentType = "recent") {
                    RecentTransactionsSection(
                        state = state.recent,
                        onOpenTransaction = onOpenTransaction,
                        onOpenAllTransactions = onOpenAllTransactions,
                        onRetry = { onRetry(DashboardSection.RECENT) },
                        modifier = Modifier.padding(top = SectionSpacing),
                    )
                }
            }
        }
    }
}

/** Space above each section header (the header adds its own padding too). */
private val SectionSpacing = 4.dp

/** Cards stop growing on tablets and in landscape; the list is centred. */
private val MaxContentWidth = 840.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardTopBar(
    month: YearMonth,
    hideAmounts: Boolean,
    onToggleHideAmounts: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenChat: (() -> Unit)?,
    scrollBehavior: TopAppBarScrollBehavior,
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    text = stringResource(R.string.dashboard_title),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatMonthYear(month, capitalize = true),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        },
        actions = {
            IconButton(onClick = onOpenSearch) {
                Icon(imageVector = Icons.Rounded.Search, contentDescription = stringResource(R.string.search_open))
            }
            if (onOpenChat != null) {
                IconButton(onClick = onOpenChat) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = stringResource(R.string.dashboard_open_chat),
                    )
                }
            }
            val haptics = LocalHapticFeedback.current
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(
                        if (hideAmounts) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn,
                    )
                    onToggleHideAmounts()
                },
            ) {
                Icon(
                    imageVector = if (hideAmounts) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = stringResource(
                        if (hideAmounts) R.string.common_show_amounts else R.string.common_hide_amounts,
                    ),
                )
            }
        },
        scrollBehavior = scrollBehavior,
    )
}
