package cz.vymak.lampyris.ui.more

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.billing.PlusAccess
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.local.isDue
import cz.vymak.lampyris.ui.local.DateQuestionDialog
import cz.vymak.lampyris.ui.local.key
import cz.vymak.lampyris.ui.local.localBackupText
import cz.vymak.lampyris.ui.plus.PlusBadge
import cz.vymak.lampyris.ui.plus.PlusLabel
import cz.vymak.lampyris.ui.plus.rememberPlusAccess
import cz.vymak.lampyris.ui.theme.LampyrisTheme

/**
 * Top-level "Více" screen: a connection summary and grouped entries to the secondary sections of the app, the
 * statistics ("Statistiky", [onOpenInsights]) and the cash flow river ("Peněžní tok", [onOpenCashFlow]) first. Lives inside the shell's Scaffold (bottom bar insets are already
 * consumed there).
 */
@Composable
fun MoreScreen(
    onOpenCategories: () -> Unit,
    onOpenTags: () -> Unit,
    onOpenObjectGroups: () -> Unit,
    onOpenPiggyBanks: () -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenRecurrences: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenInsights: () -> Unit,
    onOpenCashFlow: () -> Unit,
    onOpenPlus: () -> Unit,
    onOpenTemplates: () -> Unit = {},
    onOpenReceipts: () -> Unit = {},
    onOpenStatementImport: () -> Unit = {},
    onOpenSpendingCalendar: () -> Unit = {},
    onOpenMonthly: () -> Unit = {},
    onOpenBudgetPlan: () -> Unit = {},
    onOpenYear: () -> Unit = {},
    onOpenOutlook: () -> Unit = {},
    onOpenReserve: () -> Unit = {},
    onOpenPaymentMonitor: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    val viewModel: MoreViewModel = viewModel {
        MoreViewModel(
            settingsRepository = container.settingsRepository,
            repository = container.repository,
            backupStatus = container.localRepository.backupStatus,
            dateDoubt = container.localRepository.dateDoubt,
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var openedQuestion by rememberSaveable { mutableStateOf<String?>(null) }
    state.dateDoubt?.takeIf { it.key == openedQuestion }?.let { DateQuestionDialog(it, onDismiss = { openedQuestion = null }) }
    MoreContent(
        state = state,
        onOpenCategories = onOpenCategories,
        onOpenTags = onOpenTags,
        onOpenObjectGroups = onOpenObjectGroups,
        onOpenPiggyBanks = onOpenPiggyBanks,
        onOpenSubscriptions = onOpenSubscriptions,
        onOpenRecurrences = onOpenRecurrences,
        onOpenRules = onOpenRules,
        onOpenSettings = onOpenSettings,
        onOpenAbout = onOpenAbout,
        onOpenInsights = onOpenInsights,
        onOpenCashFlow = onOpenCashFlow,
        onOpenTemplates = onOpenTemplates,
        onOpenReceipts = onOpenReceipts,
        onOpenStatementImport = onOpenStatementImport,
        onOpenSpendingCalendar = onOpenSpendingCalendar,
        onOpenMonthly = onOpenMonthly,
        onOpenBudgetPlan = onOpenBudgetPlan,
        onOpenYear = onOpenYear,
        onOpenOutlook = onOpenOutlook,
        onOpenReserve = onOpenReserve,
        onOpenPaymentMonitor = onOpenPaymentMonitor,
        plusAccess = rememberPlusAccess(),
        onOpenPlus = onOpenPlus,
        onAskAboutDate = { openedQuestion = state.dateDoubt?.key },
    )
}

/** One entry of the "Více" list. */
private class MoreEntry(
    val key: String,
    val icon: ImageVector,
    @param:StringRes val title: Int,
    @param:StringRes val description: Int?,
    val onClick: () -> Unit,
    /** Its details belong to Lampyris Plus. */
    val plus: Boolean = false,
)

/** Tonal icon colours of a group, so the three groups are easy to tell apart. */
private enum class GroupTone { Secondary, Tertiary, Neutral }

/** Stateless "Více" screen (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MoreContent(
    state: MoreUiState,
    onOpenCategories: () -> Unit,
    onOpenTags: () -> Unit,
    onOpenObjectGroups: () -> Unit,
    onOpenPiggyBanks: () -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenRecurrences: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenInsights: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenCashFlow: () -> Unit = {},
    onOpenTemplates: () -> Unit = {},
    onOpenReceipts: () -> Unit = {},
    onOpenStatementImport: () -> Unit = {},
    onOpenSpendingCalendar: () -> Unit = {},
    onOpenMonthly: () -> Unit = {},
    onOpenBudgetPlan: () -> Unit = {},
    onOpenYear: () -> Unit = {},
    onOpenOutlook: () -> Unit = {},
    onOpenReserve: () -> Unit = {},
    onOpenPaymentMonitor: () -> Unit = {},
    onAskAboutDate: () -> Unit = {},
    plusAccess: PlusAccess? = null,
    onOpenPlus: () -> Unit = {},
) {
    // An owner needs no labels; the demo keeps them to show what belongs to Plus.
    val showPlus = plusAccess == PlusAccess.LOCKED || plusAccess == PlusAccess.DEMO
    val classification = listOf(
        MoreEntry("insights", Icons.Rounded.QueryStats, R.string.more_insights, R.string.more_insights_description, onOpenInsights),
        MoreEntry("monthly", Icons.Rounded.BarChart, R.string.months_title, R.string.months_more_description, onOpenMonthly, plus = true),
        MoreEntry("year", Icons.Rounded.Celebration, R.string.year_title, R.string.year_more_description, onOpenYear, plus = true),
        MoreEntry("cash_flow", Icons.Rounded.Waves, R.string.common_cash_flow, R.string.more_cash_flow_description, onOpenCashFlow),
        MoreEntry("spending_calendar", Icons.Rounded.CalendarMonth, R.string.spending_calendar_title, R.string.spending_calendar_more_description, onOpenSpendingCalendar, plus = true),
        MoreEntry("categories", Icons.Rounded.Category, R.string.common_categories, R.string.more_categories_description, onOpenCategories),
        MoreEntry("tags", Icons.Rounded.Sell, R.string.common_tags, R.string.more_tags_description, onOpenTags),
        MoreEntry("groups", Icons.Rounded.Workspaces, R.string.more_object_groups, R.string.more_object_groups_description, onOpenObjectGroups),
    )
    val planning = listOf(
        MoreEntry("outlook", Icons.Rounded.Timeline, R.string.outlook_title, R.string.outlook_more_description, onOpenOutlook, plus = true),
        MoreEntry("budget_plan", Icons.Rounded.EditCalendar, R.string.plan_title, R.string.plan_more_description, onOpenBudgetPlan),
        MoreEntry("piggy", Icons.Rounded.Savings, R.string.common_piggy_banks, R.string.more_piggy_banks_description, onOpenPiggyBanks),
        MoreEntry("subscriptions", Icons.Rounded.EventRepeat, R.string.more_subscriptions, R.string.more_subscriptions_description, onOpenSubscriptions),
        MoreEntry("payment_monitor", Icons.Rounded.Radar, R.string.regular_title, R.string.regular_more_description, onOpenPaymentMonitor, plus = true),
        MoreEntry("reserve", Icons.Rounded.HealthAndSafety, R.string.reserve_title, R.string.reserve_more_description, onOpenReserve, plus = true),
        MoreEntry("statement_import", Icons.Rounded.UploadFile, R.string.import_title, R.string.import_more_description, onOpenStatementImport),
        MoreEntry("receipts", Icons.AutoMirrored.Rounded.ReceiptLong, R.string.receipts_title, R.string.receipts_more_description, onOpenReceipts),
        MoreEntry("templates", Icons.Rounded.Bookmarks, R.string.templates_title, R.string.templates_more_description, onOpenTemplates),
        MoreEntry("recurrences", Icons.Rounded.Autorenew, R.string.more_recurrences, R.string.more_recurrences_description, onOpenRecurrences),
        MoreEntry("rules", Icons.Rounded.AutoFixHigh, R.string.more_rules, R.string.more_rules_description, onOpenRules),
    )
    val settingsDescription =
        if (state.connectionMode == ConnectionMode.LOCAL) R.string.local_settings_description else R.string.more_settings_description
    val app = listOf(
        MoreEntry(
            key = "plus",
            icon = Icons.Rounded.WorkspacePremium,
            title = R.string.plus_title,
            // Nothing before it is known: an owner must not see the offer flash.
            description = when (plusAccess) {
                null -> null
                PlusAccess.OWNED -> R.string.plus_owned
                else -> R.string.plus_more_description
            },
            onClick = onOpenPlus,
        ),
        MoreEntry("settings", Icons.Rounded.Settings, R.string.common_settings, settingsDescription, onOpenSettings),
        MoreEntry("about", Icons.Rounded.Info, R.string.more_about, R.string.more_about_description, onOpenAbout),
    )

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val layoutDirection = LocalLayoutDirection.current
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.common_more)) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val listState = rememberLazyListState()
            // The header comes a moment after the rest, when the settings are read, and the list keeps what it shows: the
            // header would end up out of sight above it, with its warning of a missing backup.
            var headerShown by rememberSaveable { mutableStateOf(false) }
            val hasHeader = state.connectionMode != null && state.connectionMode != ConnectionMode.NONE
            LaunchedEffect(hasHeader) {
                if (hasHeader && !headerShown) {
                    headerShown = true
                    listState.scrollToItem(0)
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(layoutDirection) + 16.dp,
                    end = innerPadding.calculateEndPadding(layoutDirection) + 16.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (hasHeader) {
                    item(key = "connection") {
                        ConnectionHeader(
                            state = state,
                            plusOwned = plusAccess == PlusAccess.OWNED,
                            onClick = if (state.dateDoubt != null) onAskAboutDate else onOpenSettings,
                        )
                    }
                }
                item(key = "classification") {
                    MoreSection(R.string.more_section_classification, classification, GroupTone.Secondary, showPlus)
                }
                item(key = "planning") {
                    MoreSection(R.string.more_section_planning, planning, GroupTone.Tertiary, showPlus)
                }
                item(key = "app") {
                    MoreSection(R.string.more_section_app, app, GroupTone.Neutral)
                }
            }
        }
    }
}

/**
 * Where the app is connected: the server (address, version, user) or demo data. Opens Settings. In the offline mode also
 * what the user has to settle: a missing backup, or a date that does not fit the data (then it opens that question).
 */
@Composable
private fun ConnectionHeader(state: MoreUiState, plusOwned: Boolean, onClick: () -> Unit) {
    val title: String
    val subtitle: String?
    val icon: ImageVector
    when (state.connectionMode) {
        ConnectionMode.DEMO -> {
            title = stringResource(R.string.common_demo_mode)
            subtitle = stringResource(R.string.more_header_demo_text)
            icon = Icons.Rounded.Science
        }
        ConnectionMode.LOCAL -> if (state.dateDoubt != null) {
            title = stringResource(R.string.local_date_title)
            subtitle = stringResource(R.string.local_date_waiting)
            icon = Icons.Rounded.Warning
        } else {
            title = stringResource(R.string.local_title)
            subtitle = state.localBackup?.let { localBackupText(it) }
            icon = if (state.localBackup?.isDue() == true) Icons.Rounded.Warning else Icons.Rounded.PhoneAndroid
        }
        else -> {
            title = state.serverUrl?.substringAfter("://") ?: stringResource(R.string.common_unknown)
            subtitle = listOfNotNull(
                state.serverVersion?.let { stringResource(R.string.more_header_server_version, it) },
                state.userEmail?.takeIf { it.isNotBlank() },
            ).joinToString(" · ").ifEmpty { null }
            icon = Icons.Rounded.Dns
        }
    }
    HeroCard(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleIcon(
                icon = icon,
                contentDescription = null,
                size = 48.dp,
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                contentColor = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // A long address is shortened, the badge never is.
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (plusOwned) PlusBadge()
                }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
            )
        }
    }
}

@Composable
private fun MoreSection(
    @StringRes title: Int,
    entries: List<MoreEntry>,
    tone: GroupTone,
    showPlus: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val (iconContainer, iconContent) = when (tone) {
        GroupTone.Secondary -> scheme.secondaryContainer to scheme.onSecondaryContainer
        GroupTone.Tertiary -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        GroupTone.Neutral -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            color = scheme.primary,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                .semantics { heading() },
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainer),
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                entries.forEach { entry ->
                    MoreRow(entry, iconContainer, iconContent, plusLabel = showPlus && entry.plus)
                }
            }
        }
    }
}

@Composable
private fun MoreRow(entry: MoreEntry, iconContainer: Color, iconContent: Color, plusLabel: Boolean) {
    ListItem(
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(entry.title), modifier = Modifier.weight(1f, fill = false))
                if (plusLabel) PlusLabel()
            }
        },
        modifier = Modifier.clickable(onClick = entry.onClick),
        supportingContent = {
            Text(
                text = entry.description?.let { stringResource(it) }.orEmpty(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            CircleIcon(
                icon = entry.icon,
                contentDescription = null,
                size = 40.dp,
                containerColor = iconContainer,
                contentColor = iconContent,
            )
        },
        trailingContent = {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

// ---- Previews ----

@Preview(name = "More", showBackground = true, heightDp = 1000)
@Composable
private fun MorePreview() {
    LampyrisTheme(dynamicColor = false) {
        MoreContent(
            state = MoreUiState(
                connectionMode = ConnectionMode.SERVER,
                serverUrl = "https://firefly.example.cz",
                serverVersion = "6.7.15",
                userEmail = "jana@example.cz",
            ),
            onOpenCategories = {},
            onOpenTags = {},
            onOpenObjectGroups = {},
            onOpenPiggyBanks = {},
            onOpenSubscriptions = {},
            onOpenRecurrences = {},
            onOpenRules = {},
            onOpenSettings = {},
            onOpenAbout = {},
            onOpenInsights = {},
        )
    }
}

@Preview(name = "More demo (dark)", showBackground = true, heightDp = 1000, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MoreDemoPreview() {
    LampyrisTheme(dynamicColor = false) {
        MoreContent(
            state = MoreUiState(connectionMode = ConnectionMode.DEMO),
            onOpenCategories = {},
            onOpenTags = {},
            onOpenObjectGroups = {},
            onOpenPiggyBanks = {},
            onOpenSubscriptions = {},
            onOpenRecurrences = {},
            onOpenRules = {},
            onOpenSettings = {},
            onOpenAbout = {},
            onOpenInsights = {},
        )
    }
}
