package cz.vymak.lampyris.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.editor.initialTypeOf
import cz.vymak.lampyris.ui.navigation.AccountDetailRoute
import cz.vymak.lampyris.ui.common.LocalHasPlanning
import cz.vymak.lampyris.ui.navigation.AppNavHost
import cz.vymak.lampyris.ui.navigation.BudgetDetailRoute
import cz.vymak.lampyris.ui.navigation.ChatRoute
import cz.vymak.lampyris.ui.navigation.DashboardRoute
import cz.vymak.lampyris.ui.navigation.ReceiptsRoute
import cz.vymak.lampyris.ui.navigation.SettingsRoute
import cz.vymak.lampyris.ui.navigation.SubscriptionsRoute
import cz.vymak.lampyris.ui.navigation.TransactionEditorRoute
import cz.vymak.lampyris.ui.navigation.navigateToTopLevel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Windows at least this wide get a navigation rail instead of the bottom bar (Material "medium" width class). */
private val RailMinWidth: Dp = 600.dp

/**
 * The main app shell: [AppNavHost] with a bottom navigation bar on compact windows or a navigation rail on windows
 * >= 600 dp wide. The bar/rail is shown only on the top-level destinations. The AI chat opens from the dashboard
 * while an AI key and model are set; removing them while the chat is open closes it.
 *
 * A [pendingLaunch] (launcher shortcut or notification tap) opens its screen, then the shell calls [onLaunchHandled].
 * The caller passes a request only while the app is unlocked.
 *
 * Top-level screens have their own Scaffold + TopAppBar; this Scaffold adds no window insets of its own, so the
 * screens draw edge to edge under the status bar, and only the bar/rail space (with the navigation bar inset it
 * covers) is consumed for the content.
 */
@Composable
fun AppShell(
    pendingLaunch: LaunchRequest?,
    onLaunchHandled: () -> Unit,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    // Before the graph is set the start destination (Dashboard) is about to show: keep the bar from popping in.
    val currentTopLevel: TopLevelDestination? =
        if (destination == null) TopLevelDestination.DASHBOARD else destination.topLevelDestination()
    val showNavigation = currentTopLevel != null
    val container = LocalAppContainer.current
    val aiSettingsFlow = container.ai.settings
    // Null until DataStore is read: a chat shortcut waits for it.
    val aiReady: Boolean? by remember(aiSettingsFlow) {
        aiSettingsFlow.map<AiSettings, Boolean?> { it.isReady }.catch { emit(false) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val hasPlanning = LocalHasPlanning.current
    val destinations = remember(hasPlanning) {
        TopLevelDestination.entries.filter { hasPlanning || it != TopLevelDestination.BUDGETS }
    }
    val useRail = LocalWindowInfo.current.containerDpSize.width >= RailMinWidth

    val onSelect: (TopLevelDestination) -> Unit = { target ->
        if (target != currentTopLevel) navController.navigateToTopLevel(target.route)
    }

    // The shell leaves composition while the app is locked (AppLockGate) and comes back with a NavController restored
    // from saved state. The old controller would stay registered on the activity lifecycle: detach it.
    DisposableEffect(navController) {
        onDispose { navController.setLifecycleOwner(DetachedLifecycleOwner) }
    }

    // The key or the model was removed while the chat is shown (Settings in split screen): close it.
    val chatShown = destination?.hasRoute<ChatRoute>() == true
    LaunchedEffect(aiReady, chatShown) {
        if (aiReady == false && chatShown) {
            navController.popBackStack<ChatRoute>(inclusive = true)
        }
    }

    val currentOnLaunchHandled by rememberUpdatedState(onLaunchHandled)
    LaunchedEffect(navController, pendingLaunch, aiReady) {
        val request = pendingLaunch ?: return@LaunchedEffect
        // The chat waits until the AI settings are read (this effect runs again when they are).
        if (request == LaunchRequest.Chat && aiReady == null) return@LaunchedEffect
        // Waits until the NavHost has set its graph and shows the start destination.
        val current = navController.currentBackStackEntryFlow.first()
        (request as? LaunchRequest.Receipts)?.shared?.let(container.receiptInbox::offer)
        navController.open(request, current, aiReady = aiReady == true)
        currentOnLaunchHandled()
    }

    // Once, on the Overview after connecting to an own server: the AI can be unlocked in Settings.
    AiUnlockOffer(
        active = destination != null && currentTopLevel == TopLevelDestination.DASHBOARD && pendingLaunch == null,
        onOpenSettings = { navController.navigate(SettingsRoute(atAi = true)) },
    )

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(
                visible = showNavigation && !useRail,
                enter = expandVertically(animationSpec = tween(250), expandFrom = Alignment.Top) + fadeIn(tween(250)),
                exit = shrinkVertically(animationSpec = tween(200), shrinkTowards = Alignment.Top) + fadeOut(tween(150)),
            ) {
                AppNavigationBar(destinations = destinations, selected = currentTopLevel, onSelect = onSelect)
            }
        },
    ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail) {
                AnimatedVisibility(
                    visible = showNavigation,
                    enter = expandHorizontally(animationSpec = tween(250)) + fadeIn(tween(250)),
                    exit = shrinkHorizontally(animationSpec = tween(200)) + fadeOut(tween(150)),
                ) {
                    AppNavigationRail(destinations = destinations, selected = currentTopLevel, onSelect = onSelect)
                }
            }
            val railInsets = railWindowInsets().only(WindowInsetsSides.Start)
            AppNavHost(
                navController = navController,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .then(if (useRail && showNavigation) Modifier.consumeWindowInsets(railInsets) else Modifier),
            )
        }
    }
}

/**
 * Opens the screen of [request] on top of [current], unless [current] already is that screen (a second tap on the same
 * shortcut, or a notification of the detail that is open). The chat opens only while the AI is set up ([aiReady]);
 * a stale chat shortcut shows the dashboard instead.
 */
private fun NavHostController.open(request: LaunchRequest, current: NavBackStackEntry, aiReady: Boolean) {
    when (request) {
        is LaunchRequest.NewTransaction -> if (!current.isNewTransactionEditor(request)) {
            navigate(TransactionEditorRoute.forNew(request))
        }
        LaunchRequest.Chat -> when {
            !aiReady -> navigateToTopLevel(DashboardRoute)
            !current.destination.hasRoute<ChatRoute>() -> navigate(ChatRoute)
        }
        LaunchRequest.Subscriptions -> if (!current.destination.hasRoute<SubscriptionsRoute>()) {
            navigate(SubscriptionsRoute)
        }
        is LaunchRequest.BudgetDetail -> {
            val shown = current.destination.hasRoute<BudgetDetailRoute>() &&
                current.toRoute<BudgetDetailRoute>().budgetId == request.budgetId
            if (!shown) navigate(BudgetDetailRoute(budgetId = request.budgetId))
        }
        is LaunchRequest.AccountDetail -> {
            val shown = current.destination.hasRoute<AccountDetailRoute>() &&
                current.toRoute<AccountDetailRoute>().accountId == request.accountId
            if (!shown) navigate(AccountDetailRoute(accountId = request.accountId))
        }
        // An open batch takes the shared receipts in from the inbox.
        is LaunchRequest.Receipts -> {
            val shown = current.destination.hasRoute<ReceiptsRoute>()
            // Also one below a transaction opened from it: two batches would not see each other's duplicates.
            if (!shown && !popBackStack<ReceiptsRoute>(inclusive = false)) navigate(ReceiptsRoute)
        }
    }
}

/**
 * True for an editor of a brand-new transaction (not an edit or a duplicate) of the type [request] asks for, when the
 * request starts nothing by itself; a receipt or dictation request, shared content, a payment and a template always
 * open their own editor.
 */
private fun NavBackStackEntry.isNewTransactionEditor(request: LaunchRequest.NewTransaction): Boolean {
    if (request.autoStart != null || request.shared != null || request.prefill != null || request.templateId != null) {
        return false
    }
    if (!destination.hasRoute<TransactionEditorRoute>()) return false
    val route = toRoute<TransactionEditorRoute>()
    return route.transactionId == null && route.duplicateOf == null && route.autoStart == null &&
        route.sharedInput() == null && route.prefill() == null && route.templateId == null &&
        initialTypeOf(route.type) == (request.type ?: TransactionType.WITHDRAWAL)
}

/** An already destroyed lifecycle: a NavController moved to it stops observing the activity (and gets no events). */
private object DetachedLifecycleOwner : LifecycleOwner {
    override val lifecycle: Lifecycle = LifecycleRegistry(this).apply {
        currentState = Lifecycle.State.CREATED
        currentState = Lifecycle.State.DESTROYED
    }
}
