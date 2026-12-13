package cz.vymak.lampyris.watch

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import cz.vymak.lampyris.watch.data.PhoneLink
import cz.vymak.lampyris.watch.data.WatchLanguage
import cz.vymak.lampyris.watch.data.WatchStore
import cz.vymak.lampyris.watch.ui.AccountsScreen
import cz.vymak.lampyris.watch.ui.BudgetDetailScreen
import cz.vymak.lampyris.watch.ui.BudgetsScreen
import cz.vymak.lampyris.watch.ui.HomeScreen
import cz.vymak.lampyris.watch.ui.LampyrisWatchTheme
import cz.vymak.lampyris.watch.ui.TransactionsScreen
import kotlinx.coroutines.delay

/** The watch app: this month's overview, recent transactions and budgets, as the phone app last sent them. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WatchLanguage.init(this)
        setContent { LampyrisWatchApp() }
    }
}

private object Routes {
    const val HOME = "home"
    const val TRANSACTIONS = "transactions"
    const val BUDGETS = "budgets"
    const val ACCOUNTS = "accounts"
    const val BUDGET = "budget/{index}"

    fun budget(index: Int) = "budget/$index"
}

@Composable
fun LampyrisWatchApp() {
    val context = LocalContext.current
    val store = remember(context) { WatchStore.get(context) }
    val snapshot by store.snapshots.collectAsStateWithLifecycle(initialValue = null)
    // Re-evaluated every minute, so "stale" and a new month show without new data.
    val now by produceMinuteTicks()
    val view = remember(snapshot, now) { watchView(snapshot, now) }
    // The nav graph keeps the destination lambdas of its first composition: they read the view through a State.
    val currentView by rememberUpdatedState(view)

    // Opening the app asks the phone for fresh figures (they arrive through the listener service).
    LaunchedEffect(Unit) { PhoneLink.requestRefresh(context) }
    // Figures went stale or a new month began while the app is open: ask again (once per change).
    val needsRefresh = view.needsRefresh()
    LaunchedEffect(needsRefresh) { if (needsRefresh) PhoneLink.requestRefresh(context) }
    LaunchedEffect(snapshot?.language) { snapshot?.language?.let { WatchLanguage.apply(context, it) } }

    LampyrisWatchTheme {
        AppScaffold {
            val navController = rememberSwipeDismissableNavController()
            SwipeDismissableNavHost(navController = navController, startDestination = Routes.HOME) {
                composable(Routes.HOME) {
                    HomeScreen(
                        view = currentView,
                        onRefresh = { PhoneLink.requestRefresh(context) },
                        onOpenAccounts = { navController.navigate(Routes.ACCOUNTS) },
                        onOpenTransactions = { navController.navigate(Routes.TRANSACTIONS) },
                        onOpenBudgets = { navController.navigate(Routes.BUDGETS) },
                    )
                }
                composable(Routes.TRANSACTIONS) { TransactionsScreen(view = currentView) }
                composable(Routes.ACCOUNTS) { AccountsScreen(view = currentView) }
                composable(Routes.BUDGETS) {
                    BudgetsScreen(view = currentView, onOpenBudget = { navController.navigate(Routes.budget(it)) })
                }
                composable(Routes.BUDGET) { entry ->
                    val index = entry.arguments?.getString("index")?.toIntOrNull() ?: 0
                    BudgetDetailScreen(view = currentView, index = index)
                }
            }
        }
    }
}

@Composable
private fun produceMinuteTicks() = androidx.compose.runtime.produceState(initialValue = System.currentTimeMillis()) {
    while (true) {
        delay(60_000)
        value = System.currentTimeMillis()
    }
}
