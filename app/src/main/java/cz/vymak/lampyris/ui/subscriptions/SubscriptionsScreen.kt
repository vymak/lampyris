package cz.vymak.lampyris.ui.subscriptions

import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.PeriodSelector
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.regular.paymentFindings
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Maximum width of the list on tablets and in landscape. */
private val MaxContentWidth = 720.dp

/** Bottom padding of the list so the last card can scroll above the extended FAB. */
private val FabClearance = 96.dp

/**
 * Subscriptions ("Pravidelné platby", Firefly III subscriptions, formerly bills) for a month: what is expected, paid
 * and remaining, the normalised monthly cost, and a list sorted by the next payment. Expanding a row shows the
 * payments of the period (tapping one opens its transaction) and an "Upravit" button; the FAB creates a new one.
 */
@Composable
fun SubscriptionsScreen(
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onAddSubscription: () -> Unit,
    onEditSubscription: (subscriptionId: String) -> Unit,
    onOpenMonitor: () -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: SubscriptionsViewModel = viewModel { SubscriptionsViewModel(container.repository) }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources by rememberUpdatedState(LocalResources.current)

    LaunchedEffect(viewModel) {
        viewModel.errors.collect { error ->
            snackbarHostState.showSnackbar(errorMessage(resources, error))
        }
    }

    val choicesFlow = container.insightPreferences.choices
    val monitorFindings by remember(choicesFlow) {
        choicesFlow.map { it.paymentFindings(LocalDate.now()) }.catch { emit(0) }
    }.collectAsStateWithLifecycle(initialValue = 0)

    SubscriptionsContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onPeriodChange = viewModel::setPeriod,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onToggleExpanded = viewModel::toggleExpanded,
        onToggleInactive = viewModel::toggleInactive,
        onOpenTransaction = onOpenTransaction,
        onAddSubscription = onAddSubscription,
        onEditSubscription = onEditSubscription,
        onOpenMonitor = onOpenMonitor,
        monitorFindings = monitorFindings,
    )
}

/** Stateless screen content (previewable). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalAnimationApi::class)
@Composable
internal fun SubscriptionsContent(
    state: SubscriptionsUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onPeriodChange: (Period) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onToggleExpanded: (subscriptionId: String) -> Unit,
    onToggleInactive: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onAddSubscription: () -> Unit,
    onEditSubscription: (subscriptionId: String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenMonitor: () -> Unit = {},
    monitorFindings: Int = 0,
    /** Extra actions of the top bar. Empty by default, no dead buttons. */
    topBarActions: @Composable RowScope.() -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()
    val fabExpanded by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(stringResource(R.string.subs_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = topBarActions,
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            val label = stringResource(R.string.subs_add)
            ExtendedFloatingActionButton(
                onClick = onAddSubscription,
                expanded = fabExpanded,
                icon = {
                    // Collapsed, the FAB has no visible text: the icon then carries the label.
                    Icon(imageVector = Icons.Rounded.Add, contentDescription = if (fabExpanded) null else label)
                },
                text = { Text(label) },
            )
        },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val bottomPadding = innerPadding.calculateBottomPadding()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PeriodSelector(
                period = state.period,
                onPeriodChange = onPeriodChange,
                modifier = Modifier
                    .widthIn(max = MaxContentWidth)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            val contentTransition = updateTransition(targetState = state.content, label = "subscriptionsContent")
            contentTransition.Crossfade(
                contentKey = { it::class },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { content ->
                when (content) {
                    is LoadState.Loading -> SubscriptionsSkeleton(bottomPadding = bottomPadding)
                    is LoadState.Error -> ErrorState(
                        error = content.error,
                        onRetry = onRetry,
                        modifier = Modifier.padding(bottom = bottomPadding),
                    )
                    is LoadState.Success -> SubscriptionsList(
                        data = content.data,
                        isRefreshing = state.isRefreshing,
                        expandedIds = state.expandedIds,
                        showInactive = state.showInactive,
                        onRefresh = onRefresh,
                        onToggleExpanded = onToggleExpanded,
                        onToggleInactive = onToggleInactive,
                        onOpenTransaction = onOpenTransaction,
                        onAddSubscription = onAddSubscription,
                        onEditSubscription = onEditSubscription,
                        onOpenMonitor = onOpenMonitor,
                        monitorFindings = monitorFindings,
                        listState = listState,
                        bottomPadding = bottomPadding,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SubscriptionsList(
    data: SubscriptionsData,
    isRefreshing: Boolean,
    expandedIds: Set<String>,
    showInactive: Boolean,
    onRefresh: () -> Unit,
    onToggleExpanded: (String) -> Unit,
    onToggleInactive: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    onAddSubscription: () -> Unit,
    onEditSubscription: (String) -> Unit,
    onOpenMonitor: () -> Unit,
    monitorFindings: Int,
    listState: LazyListState,
    bottomPadding: Dp,
) {
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .widthIn(max = MaxContentWidth)
                .fillMaxSize(),
            // Room for the extended FAB below the last card.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding + FabClearance),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (data.active.isEmpty() && data.inactive.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Rounded.EventRepeat,
                        title = stringResource(R.string.subs_empty_title),
                        message = stringResource(R.string.subs_empty_message),
                        modifier = Modifier
                            .fillParentMaxWidth()
                            .fillParentMaxHeight(0.85f),
                        action = {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                FilledTonalButton(
                                    onClick = onAddSubscription,
                                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(ButtonDefaults.IconSize),
                                    )
                                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                    Text(stringResource(R.string.subs_add))
                                }
                                MonitorButton(monitorFindings, onOpenMonitor)
                            }
                        },
                    )
                }
                return@LazyColumn
            }

            if (data.summaries.isNotEmpty()) {
                item(key = "summary") {
                    SubscriptionsSummaryCard(summaries = data.summaries, modifier = Modifier.animateItem())
                }
            }
            item(key = "monitor") { MonitorButton(monitorFindings, onOpenMonitor) }

            if (data.active.isEmpty()) {
                item(key = "noActive") {
                    Text(
                        text = stringResource(R.string.subs_no_active),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 16.dp)
                            .animateItem(),
                    )
                }
            } else {
                item(key = "activeHeader") {
                    SectionHeader(
                        title = stringResource(R.string.common_active),
                        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 0.dp),
                        modifier = Modifier.animateItem(),
                    )
                }
                items(data.active, key = { "active:" + it.id }) { item ->
                    SubscriptionCard(
                        item = item,
                        expanded = item.id in expandedIds,
                        today = data.today,
                        onToggle = { onToggleExpanded(item.id) },
                        onOpenTransaction = onOpenTransaction,
                        onEdit = { onEditSubscription(item.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }

            if (data.inactive.isNotEmpty()) {
                item(key = "inactiveHeader") {
                    InactiveHeader(
                        count = data.inactive.size,
                        expanded = showInactive,
                        onToggle = onToggleInactive,
                        modifier = Modifier.animateItem(),
                    )
                }
                if (showInactive) {
                    items(data.inactive, key = { "inactive:" + it.id }) { item ->
                        SubscriptionCard(
                            item = item,
                            expanded = item.id in expandedIds,
                            today = data.today,
                            onToggle = { onToggleExpanded(item.id) },
                            onOpenTransaction = onOpenTransaction,
                            onEdit = { onEditSubscription(item.id) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }
}

/** Opens the payment monitor; [findings] is what today's check of the Overview found (0: nothing, or no check yet). */
@Composable
private fun MonitorButton(findings: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
        Icon(imageVector = Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(
            if (findings > 0) {
                pluralStringResource(R.plurals.plus_monitor_link, findings, findings)
            } else {
                stringResource(R.string.regular_open)
            },
        )
    }
}

@Composable
private fun InactiveHeader(count: Int, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val rotation by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "inactiveChevron")
    val actionLabel = stringResource(if (expanded) R.string.common_collapse else R.string.common_expand)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = actionLabel, onClick = onToggle)
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.subs_inactive_header, count),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        Icon(
            imageVector = Icons.Rounded.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.graphicsLayer { rotationZ = rotation },
        )
    }
}

@Composable
private fun SubscriptionsSkeleton(bottomPadding: Dp) {
    val progress = rememberShimmerProgress()
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = MaxContentWidth)
                .fillMaxSize()
                .verticalScroll(rememberScrollState(), enabled = false)
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding + FabClearance),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(232.dp),
                shape = MaterialTheme.shapes.large,
                progress = progress,
            )
            repeat(5) {
                SkeletonBlock(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp),
                    shape = MaterialTheme.shapes.large,
                    progress = progress,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

private val PreviewCzk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
internal val SubscriptionsPreviewToday: LocalDate = LocalDate.of(2026, 12, 10)

internal fun subscriptionsPreviewData(): List<Subscription> = listOf(
    Subscription(
        id = "1",
        name = "Streamovací služba",
        currency = PreviewCzk,
        amountMin = BigDecimal("259.00"),
        amountMax = BigDecimal("259.00"),
        date = LocalDate.of(2025, 10, 7),
        endDate = null,
        repeatFrequency = "monthly",
        skip = 0,
        active = true,
        payDates = emptyList(),
        paidDates = listOf(PaidDate("101", "201", LocalDate.of(2026, 12, 7))),
        nextExpectedMatch = LocalDate.of(2027, 1, 7),
        notes = "Rodinný tarif",
        groupTitle = null,
    ),
    Subscription(
        id = "2",
        name = "Mobilní tarif",
        currency = PreviewCzk,
        amountMin = BigDecimal("449.00"),
        amountMax = BigDecimal("520.00"),
        date = LocalDate.of(2024, 6, 12),
        endDate = null,
        repeatFrequency = "monthly",
        skip = 0,
        active = true,
        payDates = listOf(LocalDate.of(2026, 12, 12)),
        paidDates = emptyList(),
        nextExpectedMatch = LocalDate.of(2026, 12, 12),
        notes = null,
        groupTitle = null,
    ),
    Subscription(
        id = "3",
        name = "Posilovna",
        currency = PreviewCzk,
        amountMin = BigDecimal("890.00"),
        amountMax = BigDecimal("890.00"),
        date = LocalDate.of(2026, 7, 1),
        endDate = null,
        repeatFrequency = "monthly",
        skip = 0,
        active = true,
        payDates = listOf(LocalDate.of(2026, 12, 1)),
        paidDates = emptyList(),
        nextExpectedMatch = LocalDate.of(2026, 12, 1),
        notes = null,
        groupTitle = null,
    ),
    Subscription(
        id = "4",
        name = "Pojištění auta",
        currency = PreviewCzk,
        amountMin = BigDecimal("8400.00"),
        amountMax = BigDecimal("8400.00"),
        date = LocalDate.of(2025, 2, 1),
        endDate = null,
        repeatFrequency = "yearly",
        skip = 0,
        active = true,
        payDates = emptyList(),
        paidDates = emptyList(),
        nextExpectedMatch = null,
        notes = "Povinné ručení a havarijní pojištění",
        groupTitle = null,
    ),
    Subscription(
        id = "5",
        name = "Časopis",
        currency = PreviewCzk,
        amountMin = BigDecimal("390.00"),
        amountMax = BigDecimal("390.00"),
        date = LocalDate.of(2024, 3, 15),
        endDate = null,
        repeatFrequency = "monthly",
        skip = 1,
        active = false,
        payDates = emptyList(),
        paidDates = emptyList(),
        nextExpectedMatch = null,
        notes = null,
        groupTitle = null,
    ),
)

@Preview(name = "Pravidelné platby", showBackground = true, heightDp = 1200)
@Composable
private fun SubscriptionsContentPreview() {
    LampyrisTheme(dynamicColor = false) {
        val period = Period.thisMonth(SubscriptionsPreviewToday)
        SubscriptionsContent(
            state = SubscriptionsUiState(
                period = period,
                content = LoadState.Success(
                    buildSubscriptionsData(subscriptionsPreviewData(), period, SubscriptionsPreviewToday, PreviewCzk),
                ),
                expandedIds = setOf("1"),
                showInactive = true,
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onToggleExpanded = {},
            onToggleInactive = {},
            onOpenTransaction = {},
            onAddSubscription = {},
            onEditSubscription = {},
        )
    }
}

@Preview(name = "Pravidelné platby – prázdné", showBackground = true)
@Composable
private fun SubscriptionsEmptyPreview() {
    LampyrisTheme(dynamicColor = false) {
        val period = Period.thisMonth(SubscriptionsPreviewToday)
        SubscriptionsContent(
            state = SubscriptionsUiState(
                period = period,
                content = LoadState.Success(buildSubscriptionsData(emptyList(), period, SubscriptionsPreviewToday, PreviewCzk)),
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onToggleExpanded = {},
            onToggleInactive = {},
            onOpenTransaction = {},
            onAddSubscription = {},
            onEditSubscription = {},
        )
    }
}
