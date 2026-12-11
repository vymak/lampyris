package cz.vymak.lampyris.ui.shell

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.navigation.AccountsRoute
import cz.vymak.lampyris.ui.navigation.BudgetsRoute
import cz.vymak.lampyris.ui.navigation.ChatRoute
import cz.vymak.lampyris.ui.navigation.DashboardRoute
import cz.vymak.lampyris.ui.navigation.MoreRoute
import cz.vymak.lampyris.ui.navigation.TransactionsRoute
import kotlin.reflect.KClass

/**
 * The destinations of the bottom navigation bar / navigation rail, in display order. [CHAT] is shown only while an AI
 * key and model are set ([visibleDestinations]).
 */
enum class TopLevelDestination(
    /** Route object to navigate to. */
    val route: Any,
    /** Route class, to match the current destination. */
    val routeClass: KClass<*>,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    @param:StringRes val labelRes: Int,
) {
    DASHBOARD(
        route = DashboardRoute,
        routeClass = DashboardRoute::class,
        selectedIcon = Icons.Rounded.Dashboard,
        unselectedIcon = Icons.Outlined.Dashboard,
        labelRes = R.string.shell_nav_dashboard,
    ),
    TRANSACTIONS(
        route = TransactionsRoute,
        routeClass = TransactionsRoute::class,
        selectedIcon = Icons.AutoMirrored.Rounded.ReceiptLong,
        unselectedIcon = Icons.AutoMirrored.Outlined.ReceiptLong,
        labelRes = R.string.common_transactions,
    ),
    ACCOUNTS(
        route = AccountsRoute,
        routeClass = AccountsRoute::class,
        selectedIcon = Icons.Rounded.AccountBalanceWallet,
        unselectedIcon = Icons.Outlined.AccountBalanceWallet,
        labelRes = R.string.common_accounts,
    ),
    BUDGETS(
        route = BudgetsRoute,
        routeClass = BudgetsRoute::class,
        selectedIcon = Icons.Rounded.PieChart,
        unselectedIcon = Icons.Outlined.PieChart,
        labelRes = R.string.common_budgets,
    ),
    CHAT(
        route = ChatRoute,
        routeClass = ChatRoute::class,
        selectedIcon = Icons.AutoMirrored.Rounded.Chat,
        unselectedIcon = Icons.AutoMirrored.Outlined.Chat,
        labelRes = R.string.shell_nav_chat,
    ),
    MORE(
        route = MoreRoute,
        routeClass = MoreRoute::class,
        selectedIcon = Icons.Rounded.MoreHoriz,
        unselectedIcon = Icons.Outlined.MoreHoriz,
        labelRes = R.string.common_more,
    ),
}

/** The destinations to show: all of them, without [TopLevelDestination.CHAT] unless [aiReady]. */
fun visibleDestinations(aiReady: Boolean): List<TopLevelDestination> =
    TopLevelDestination.entries.filter { it != TopLevelDestination.CHAT || aiReady }

/** True when this destination (or a graph containing it) is [destination]'s route. */
fun NavDestination.isTopLevel(destination: TopLevelDestination): Boolean =
    hierarchy.any { it.hasRoute(destination.routeClass) }

/** The top-level destination this one belongs to, or null for detail screens. */
fun NavDestination.topLevelDestination(): TopLevelDestination? =
    TopLevelDestination.entries.firstOrNull { isTopLevel(it) }
