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
import cz.vymak.lampyris.ui.navigation.AppNavHost
import cz.vymak.lampyris.ui.navigation.DashboardRoute
import cz.vymak.lampyris.ui.navigation.TransactionEditorRoute
import cz.vymak.lampyris.ui.navigation.navigateToTopLevel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Windows at least this wide get a navigation rail instead of the bottom bar (Material "medium" width class). */
private val RailMinWidth: Dp = 600.dp

/**
 * The main app shell: [AppNavHost] with a bottom navigation bar on compact windows or a navigation rail on windows
 * >= 600 dp wide. The bar/rail is shown only on the top-level destinations; the Chat tab only while an AI key and
 * model are set (removing them while the chat is open goes back to the dashboard).
 *
 * When [pendingNewTransaction] is true (launcher shortcut "Nová transakce"), the shell opens a new transaction editor
 * and calls [onNewTransactionHandled]. The caller passes true only while the app is unlocked.
 *
 * Top-level screens have their own Scaffold + TopAppBar; this Scaffold adds no window insets of its own, so the
 * screens draw edge to edge under the status bar, and only the bar/rail space (with the navigation bar inset it
 * covers) is consumed for the content.
 */
@Composable
fun AppShell(
    pendingNewTransaction: Boolean,
    onNewTransactionHandled: () -> Unit,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    // Before the graph is set the start destination (Dashboard) is about to show: keep the bar from popping in.
    val currentTopLevel: TopLevelDestination? =
        if (destination == null) TopLevelDestination.DASHBOARD else destination.topLevelDestination()
    val showNavigation = currentTopLevel != null
    val aiSettingsFlow = LocalAppContainer.current.ai.settings
    // Null until DataStore is read: the Chat tab appears then (no flash of a tab that is not there).
    val aiReady: Boolean? by remember(aiSettingsFlow) {
        aiSettingsFlow.map<AiSettings, Boolean?> { it.isReady }.catch { emit(false) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val destinations = visibleDestinations(aiReady = aiReady == true)
    val useRail = LocalWindowInfo.current.containerDpSize.width >= RailMinWidth

    val onSelect: (TopLevelDestination) -> Unit = { target ->
        if (target != currentTopLevel) navController.navigateToTopLevel(target.route)
    }

    // The shell leaves composition while the app is locked (AppLockGate) and comes back with a NavController restored
    // from saved state. The old controller would stay registered on the activity lifecycle: detach it.
    DisposableEffect(navController) {
        onDispose { navController.setLifecycleOwner(DetachedLifecycleOwner) }
    }

    // The key or the model was removed while the chat is shown: its tab is gone, so leave it.
    LaunchedEffect(aiReady, currentTopLevel) {
        if (aiReady == false && currentTopLevel == TopLevelDestination.CHAT) {
            navController.navigateToTopLevel(DashboardRoute)
        }
    }

    val currentOnNewTransactionHandled by rememberUpdatedState(onNewTransactionHandled)
    LaunchedEffect(navController, pendingNewTransaction) {
        if (!pendingNewTransaction) return@LaunchedEffect
        // Waits until the NavHost has set its graph and shows the start destination.
        val current = navController.currentBackStackEntryFlow.first()
        if (!current.isNewTransactionEditor()) {
            navController.navigate(TransactionEditorRoute())
        }
        currentOnNewTransactionHandled()
    }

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

/** True for an editor that creates a brand-new transaction (not an edit or a duplicate). */
private fun NavBackStackEntry.isNewTransactionEditor(): Boolean {
    if (!destination.hasRoute<TransactionEditorRoute>()) return false
    val route = toRoute<TransactionEditorRoute>()
    return route.transactionId == null && route.duplicateOf == null
}

/** An already destroyed lifecycle: a NavController moved to it stops observing the activity (and gets no events). */
private object DetachedLifecycleOwner : LifecycleOwner {
    override val lifecycle: Lifecycle = LifecycleRegistry(this).apply {
        currentState = Lifecycle.State.CREATED
        currentState = Lifecycle.State.DESTROYED
    }
}
