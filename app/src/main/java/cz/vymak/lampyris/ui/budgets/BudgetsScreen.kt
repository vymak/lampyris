package cz.vymak.lampyris.ui.budgets

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.charts.BudgetProgressBar
import cz.vymak.lampyris.ui.charts.ChartLegend
import cz.vymak.lampyris.ui.charts.DonutChart
import cz.vymak.lampyris.ui.charts.DonutSlice
import cz.vymak.lampyris.ui.charts.LegendItem
import cz.vymak.lampyris.ui.charts.otherSliceLabel
import cz.vymak.lampyris.ui.charts.shareFractions
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.components.PeriodSelector
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.budgetProgressColor
import cz.vymak.lampyris.ui.theme.budgetProgressTrackColor
import cz.vymak.lampyris.ui.theme.chartOtherColor
import cz.vymak.lampyris.ui.theme.chartPalette
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabular
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Top-level "Rozpočty": the period, a summary of all limits (budgeted, spent, left, per-day allowance), an optional
 * donut of expenses by budget and the budgets with their progress. Tapping a budget opens its detail; the edit button
 * of a row (or "Nastavit limit") opens [BudgetLimitDialog] for the limit shown or the selected period
 * ([periodOfEditedLimit]); the FAB creates a new budget and the calendar in the top bar opens the planning of the coming
 * months.
 */
@Composable
fun BudgetsScreen(
    onOpenBudget: (budgetId: String) -> Unit,
    onAddBudget: () -> Unit,
    onOpenPlan: () -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: BudgetsViewModel = viewModel { BudgetsViewModel(container.repository, createSavedStateHandle()) }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var limitRequest by rememberSaveable { mutableStateOf<LimitRequest?>(null) }
    val closeLimit = {
        viewModel.onLimitClosed()
        limitRequest = null
    }

    BudgetsContent(
        state = state,
        onPeriodChange = viewModel::setPeriod,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onToggleInactive = viewModel::toggleInactive,
        onToggleChart = viewModel::toggleChart,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onOpenBudget = onOpenBudget,
        onAddBudget = onAddBudget,
        onEditLimit = { budgetId ->
            state.content.dataOrNull?.limitRequest(budgetId, state.period)?.let {
                viewModel.onEditLimit()
                limitRequest = it
            }
        },
        snackbarHostState = snackbarHostState,
        topBarActions = {
            IconButton(onClick = onOpenPlan) {
                Icon(Icons.Rounded.EditCalendar, contentDescription = stringResource(R.string.plan_title))
            }
        },
    )

    val data = state.content.dataOrNull
    val request = limitRequest
    val limitBudget = request?.let { data?.budgetIn(it) }
    if (request != null && limitBudget != null) {
        BudgetLimitDialog(
            budget = limitBudget,
            start = request.period.start,
            end = request.period.end,
            onDismiss = closeLimit,
            onSaved = {
                closeLimit()
                scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.budgets_limit_changed)) }
            },
        )
    } else if (request != null && data != null && !state.isUpdating) {
        // The budget is gone (deleted elsewhere): forget the request instead of keeping it for later.
        LaunchedEffect(request) { closeLimit() }
    }
}

/**
 * Stateless content of [BudgetsScreen]. [onAddBudget] shows the "Nový rozpočet" FAB, [onEditLimit] the edit
 * affordances of the rows (null = read only); [topBarActions] is an extra slot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetsContent(
    state: BudgetsUiState,
    onPeriodChange: (Period) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onToggleInactive: () -> Unit,
    onToggleChart: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onOpenBudget: (budgetId: String) -> Unit,
    modifier: Modifier = Modifier,
    onAddBudget: (() -> Unit)? = null,
    onEditLimit: ((budgetId: String) -> Unit)? = null,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    today: LocalDate = LocalDate.now(),
    topBarActions: @Composable RowScope.() -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()
    val fabExpanded by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    TransientErrorEffect(state.transientError, snackbarHostState, onTransientErrorShown)

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.common_budgets)) },
                actions = topBarActions,
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (onAddBudget != null) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.budgets_add)) },
                    icon = {
                        // Collapsed, the FAB has no visible text: the icon then carries the label.
                        val label = stringResource(R.string.budgets_add)
                        Icon(imageVector = Icons.Rounded.Add, contentDescription = if (fabExpanded) null else label)
                    },
                    onClick = onAddBudget,
                    expanded = fabExpanded,
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .paddingExceptBottom(innerPadding, LocalLayoutDirection.current),
        ) {
            PeriodSelector(
                period = state.period,
                onPeriodChange = onPeriodChange,
                modifier = Modifier.padding(horizontal = 8.dp),
                today = today,
            )
            UpdatingIndicator(visible = state.isUpdating)
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                AnimatedContent(
                    targetState = state.content,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                    contentKey = { it.kind },
                    label = "budgetsContent",
                ) { content ->
                    when (content) {
                        is LoadState.Loading -> BudgetsSkeleton()
                        // Inside a list so that pull to refresh works on the error too.
                        is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "error") {
                                ErrorState(
                                    error = content.error,
                                    onRetry = onRetry,
                                    modifier = Modifier.fillParentMaxSize(),
                                )
                            }
                        }
                        is LoadState.Success -> BudgetsList(
                            data = content.data,
                            listState = listState,
                            showInactive = state.showInactive,
                            chartExpanded = state.chartExpanded,
                            dimmed = state.isUpdating,
                            // Room for the FAB, so the last row can scroll above it.
                            bottomPadding = innerPadding.calculateBottomPadding() + if (onAddBudget != null) 72.dp else 0.dp,
                            onToggleInactive = onToggleInactive,
                            onToggleChart = onToggleChart,
                            onOpenBudget = onOpenBudget,
                            onAddBudget = onAddBudget,
                            // The rows show the old period while another one loads: no editing until it is there.
                            onEditLimit = if (state.isUpdating) null else onEditLimit,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BudgetsList(
    data: BudgetsData,
    listState: LazyListState,
    showInactive: Boolean,
    chartExpanded: Boolean,
    dimmed: Boolean,
    bottomPadding: Dp,
    onToggleInactive: () -> Unit,
    onToggleChart: () -> Unit,
    onOpenBudget: (String) -> Unit,
    onAddBudget: (() -> Unit)?,
    onEditLimit: ((String) -> Unit)?,
) {
    val alpha by animateFloatAsState(targetValue = if (dimmed) 0.5f else 1f, label = "budgetsDim")
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        if (data.isEmpty) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.Savings,
                    title = stringResource(R.string.budgets_empty_title),
                    message = stringResource(R.string.budgets_empty_message),
                    modifier = Modifier.fillParentMaxSize(),
                    action = onAddBudget?.let { add ->
                        {
                            FilledTonalButton(onClick = add, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(ButtonDefaults.IconSize),
                                )
                                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                Text(stringResource(R.string.budgets_add))
                            }
                        }
                    },
                )
            }
        } else {
            item(key = "summary", contentType = "summary") {
                BudgetSummaryCard(totals = data.totals, modifier = Modifier.animateItem())
            }
            if (data.slices.isNotEmpty()) {
                item(key = "chart", contentType = "chart") {
                    ExpensesByBudgetCard(
                        slices = data.slices,
                        currency = data.slicesCurrency,
                        expanded = chartExpanded,
                        onToggle = onToggleChart,
                        modifier = Modifier
                            .animateItem()
                            .padding(top = 12.dp),
                    )
                }
            }
            if (data.limited.isEmpty() && data.unlimited.isEmpty()) {
                item(key = "no-active") {
                    Text(
                        text = stringResource(R.string.budgets_no_active),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 32.dp, bottom = 8.dp)
                            .animateItem(),
                    )
                }
            }
            if (data.limited.isNotEmpty()) {
                item(key = "header-limited") {
                    BudgetSectionHeader(stringResource(R.string.budgets_section_limited), Modifier.animateItem())
                }
                itemsIndexed(
                    items = data.limited,
                    key = { _, row -> "limited-${row.id}" },
                    contentType = { _, _ -> "limited" },
                ) { index, row ->
                    LimitedBudgetRow(
                        row = row,
                        shape = groupedShape(index, data.limited.size),
                        onClick = { onOpenBudget(row.id) },
                        onEditLimit = onEditLimit?.let { edit -> { edit(row.id) } },
                        modifier = Modifier
                            .animateItem()
                            .padding(top = if (index == 0) 0.dp else GroupGap),
                    )
                }
            }
            if (data.unlimited.isNotEmpty()) {
                item(key = "header-unlimited") {
                    BudgetSectionHeader(stringResource(R.string.budgets_section_unlimited), Modifier.animateItem())
                }
                itemsIndexed(
                    items = data.unlimited,
                    key = { _, row -> "unlimited-${row.id}" },
                    contentType = { _, _ -> "simple" },
                ) { index, row ->
                    SimpleBudgetRow(
                        row = row,
                        shape = groupedShape(index, data.unlimited.size),
                        onClick = { onOpenBudget(row.id) },
                        onSetLimit = onEditLimit?.let { edit -> { edit(row.id) } },
                        modifier = Modifier
                            .animateItem()
                            .padding(top = if (index == 0) 0.dp else GroupGap),
                    )
                }
            }
            if (data.inactive.isNotEmpty()) {
                item(key = "inactive-toggle") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                            .animateItem(),
                        contentAlignment = Alignment.Center,
                    ) {
                        TextButton(
                            onClick = onToggleInactive,
                            contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                        ) {
                            Icon(
                                imageVector = if (showInactive) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(
                                if (showInactive) {
                                    stringResource(R.string.budgets_hide_inactive)
                                } else {
                                    stringResource(R.string.budgets_show_inactive, data.inactive.size)
                                },
                            )
                        }
                    }
                }
                if (showInactive) {
                    item(key = "header-inactive") {
                        BudgetSectionHeader(stringResource(R.string.common_inactive), Modifier.animateItem())
                    }
                    itemsIndexed(
                        items = data.inactive,
                        key = { _, row -> "inactive-${row.id}" },
                        contentType = { _, _ -> "simple" },
                    ) { index, row ->
                        SimpleBudgetRow(
                            row = row,
                            shape = groupedShape(index, data.inactive.size),
                            onClick = { onOpenBudget(row.id) },
                            inactive = true,
                            modifier = Modifier
                                .animateItem()
                                .padding(top = if (index == 0) 0.dp else GroupGap),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BudgetSectionHeader(title: String, modifier: Modifier = Modifier) {
    SectionHeader(
        title = title,
        modifier = modifier,
        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 4.dp),
    )
}

/** The hero summary: what is left of all limits, budgeted vs spent, the total progress and the daily allowance. */
@Composable
private fun BudgetSummaryCard(totals: BudgetTotals, modifier: Modifier = Modifier) {
    val currency = totals.currency
    val finance = MaterialTheme.financeColors
    HeroCard(modifier = modifier.fillMaxWidth()) {
        val muted = LocalContentColor.current.copy(alpha = 0.78f)
        if (totals.hasLimits) {
            Text(
                text = stringResource(if (totals.overspent) R.string.common_overspent else R.string.common_left),
                style = MaterialTheme.typography.labelLarge,
                color = muted,
            )
            Spacer(Modifier.height(4.dp))
            MoneyText(
                // Under the "Překročeno" label without a minus sign (as on the dashboard).
                amount = if (totals.overspent) totals.remaining.abs() else totals.remaining,
                currency = currency,
                style = MaterialTheme.typography.amountHero,
                color = if (totals.overspent) finance.expense else Color.Unspecified,
            )
            Spacer(Modifier.height(20.dp))
            BudgetProgressBar(
                fraction = totals.fraction,
                overspent = totals.overLimit,
                height = 12.dp,
                color = budgetProgressColor(totals.fraction),
                trackColor = budgetProgressTrackColor(),
                overColor = finance.expense,
            )
            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                SummaryFigure(
                    label = stringResource(R.string.budgets_budgeted),
                    amount = totals.budgeted,
                    currency = currency,
                    labelColor = muted,
                    modifier = Modifier.weight(1f),
                )
                SummaryFigure(
                    label = stringResource(R.string.common_spent),
                    amount = totals.spent,
                    currency = currency,
                    labelColor = muted,
                    alignEnd = true,
                    modifier = Modifier.weight(1f),
                )
            }
            if (totals.daysLeft != null || totals.perDayLeft != null) {
                Spacer(Modifier.height(16.dp))
                DaysLeftChip(daysLeft = totals.daysLeft, perDay = totals.perDayLeft, currency = currency)
            }
            LeftNote(limit = totals.budgeted, spent = totals.spent, remaining = totals.remaining, color = muted)
            if (totals.hasOtherPeriods) {
                Text(
                    text = stringResource(R.string.budgets_whole_limits_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            if (totals.spentWithoutLimit.signum() > 0) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.budgets_unlimited_note, moneyString(totals.spentWithoutLimit, currency)),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
        } else {
            Text(
                text = stringResource(R.string.common_spent),
                style = MaterialTheme.typography.labelLarge,
                color = muted,
            )
            Spacer(Modifier.height(4.dp))
            MoneyText(amount = totals.spentAll, currency = currency, style = MaterialTheme.typography.amountHero)
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.budgets_no_limits_note),
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
            )
        }
    }
}

@Composable
private fun SummaryFigure(
    label: String,
    amount: BigDecimal,
    currency: Currency,
    labelColor: Color,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = labelColor)
        Spacer(Modifier.height(2.dp))
        MoneyText(amount = amount, currency = currency, style = MaterialTheme.typography.amountMedium)
    }
}

/** Collapsible card with a small donut of expenses by budget and its legend; tap a slice to see its amount. */
@Composable
private fun ExpensesByBudgetCard(
    slices: List<BudgetSlice>,
    currency: Currency,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = chartPalette()
    val otherColor = chartOtherColor()
    val otherLabel = otherSliceLabel(slices.filterNot { it.isOther }.map { it.name })
    val colors = remember(slices, palette, otherColor) {
        assignSliceColors(slices.map { it.name }, slices.map { it.isOther }, palette, otherColor)
    }
    val donutSlices = remember(slices, colors, otherLabel) {
        slices.mapIndexed { index, slice ->
            DonutSlice(
                label = if (slice.isOther) otherLabel else slice.name,
                value = slice.amount.toDouble(),
                color = colors[index],
            )
        }
    }
    val shares = remember(slices) { shareFractions(slices.map { it.amount.toDouble() }) }
    val legend = remember(donutSlices, shares) {
        donutSlices.mapIndexed { index, slice -> LegendItem(label = slice.label, color = slice.color, share = shares[index]) }
    }
    val total = remember(slices) { slices.fold(BigDecimal.ZERO) { acc, slice -> acc.add(slice.amount) } }
    var selected by remember(slices) { mutableStateOf<Int?>(null) }
    val rotation by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "chartChevron")
    val toggleLabel = stringResource(if (expanded) R.string.common_collapse else R.string.common_expand)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = toggleLabel, role = Role.Button, onClick = onToggle)
                    .heightIn(min = 56.dp)
                    .padding(start = 20.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DonutLarge,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.budgets_chart_title),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AnimatedVisibility(visible = !expanded, enter = fadeIn(), exit = fadeOut()) {
                    MoneyText(
                        amount = total,
                        currency = currency,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.rotate(rotation),
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DonutChart(
                        slices = donutSlices,
                        modifier = Modifier.size(136.dp),
                        thickness = 18.dp,
                        selectedIndex = selected,
                        onSliceSelected = { selected = it },
                        centerContent = { index ->
                            val slice = index?.let { slices.getOrNull(it) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = compactAmountText(slice?.amount ?: total),
                                    style = MaterialTheme.typography.titleSmall.tabular,
                                    maxLines = 1,
                                )
                                Text(
                                    text = index?.let { donutSlices.getOrNull(it)?.label }
                                        ?: stringResource(R.string.common_total),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        },
                    )
                    Spacer(Modifier.width(16.dp))
                    ChartLegend(
                        items = legend,
                        modifier = Modifier.weight(1f),
                        selectedIndex = selected,
                    )
                }
            }
        }
    }
}

/**
 * A budget with a limit: name, what is left, the progress bar, "spent of limit" with the period of the limit when it is
 * another one, and the percentage. [onEditLimit] adds an edit button that changes the limit.
 */
@Composable
private fun LimitedBudgetRow(
    row: BudgetRow,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onEditLimit: (() -> Unit)? = null,
) {
    val finance = MaterialTheme.financeColors
    val limit = row.limit ?: BigDecimal.ZERO
    // Under the "Překročeno" label the overspent amount is shown without a minus sign (as on the dashboard).
    val remaining = (row.remaining ?: BigDecimal.ZERO).let { if (row.overspent) it.abs() else it }
    val overColor = finance.expense
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    MoneyText(
                        amount = remaining,
                        currency = row.currency,
                        style = MaterialTheme.typography.amountListItem,
                        color = if (row.overspent) overColor else Color.Unspecified,
                    )
                    Text(
                        text = stringResource(if (row.overspent) R.string.common_overspent else R.string.common_left),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (row.overspent) overColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onEditLimit != null) {
                    Spacer(Modifier.width(4.dp))
                    // Pulled into the row's end padding so the icon lines up with the end of the progress bar.
                    IconButton(onClick = onEditLimit, modifier = Modifier.offset(x = 8.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.budgets_edit_limit_description, row.name),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            BudgetProgressBar(
                fraction = row.fraction,
                overspent = row.overLimit,
                height = 8.dp,
                color = budgetProgressColor(row.fraction),
                trackColor = budgetProgressTrackColor(),
                overColor = overColor,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(
                        R.string.budgets_spent_of_limit,
                        moneyString(row.spent, row.currency),
                        moneyString(limit, row.currency),
                    ),
                    style = MaterialTheme.typography.bodyMedium.tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = formatPercent(row.fraction * 100.0),
                    style = MaterialTheme.typography.labelLarge.tabular,
                    color = if (row.overLimit) overColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    // The progress bar already reads the percentage out loud.
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
            row.limitPeriod?.let { LimitPeriodText(it, Modifier.padding(top = 2.dp)) }
            OtherCurrenciesText(items = row.otherSpent, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/**
 * A budget without a limit (or an inactive one): name and the amount spent in the period. [onSetLimit] adds a
 * "Nastavit limit" chip that sets a limit for the shown period.
 */
@Composable
private fun SimpleBudgetRow(
    row: BudgetRow,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    inactive: Boolean = false,
    onSetLimit: (() -> Unit)? = null,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .heightIn(min = 64.dp)
                .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = if (onSetLimit != null) 4.dp else 12.dp)
                .alpha(if (inactive) 0.6f else 1f),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (inactive) {
                        Text(
                            text = stringResource(R.string.common_inactive),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OtherCurrenciesText(items = row.otherSpent)
                }
                Spacer(Modifier.width(12.dp))
                MoneyText(amount = row.spentInPeriod, currency = row.currency, style = MaterialTheme.typography.amountListItem)
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            if (onSetLimit != null) {
                val description = stringResource(R.string.budgets_set_limit_description, row.name)
                AssistChip(
                    onClick = onSetLimit,
                    label = { Text(stringResource(R.string.budgets_set_limit)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(AssistChipDefaults.IconSize),
                        )
                    },
                    modifier = Modifier.semantics { contentDescription = description },
                )
            }
        }
    }
}

/** Shimmering placeholders shaped like the summary card and a few budget rows. */
@Composable
private fun BudgetsSkeleton() {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(GroupGap),
    ) {
        SkeletonBlock(
            modifier = Modifier.fillMaxWidth().height(216.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        Spacer(Modifier.height(12.dp))
        SkeletonBlock(
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        Spacer(Modifier.height(44.dp))
        repeat(4) { index ->
            SkeletonBlock(
                modifier = Modifier.fillMaxWidth().height(108.dp),
                shape = groupedShape(index, 4),
                progress = progress,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

@Preview(name = "Rozpočty", showBackground = true, heightDp = 1500)
@Composable
private fun BudgetsContentPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        BudgetsContent(
            state = BudgetsUiState(
                period = BudgetPreviewData.period,
                content = LoadState.Success(BudgetPreviewData.budgetsData()),
                showInactive = true,
            ),
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onToggleInactive = {},
            onToggleChart = {},
            onTransientErrorShown = {},
            onOpenBudget = {},
            onAddBudget = {},
            onEditLimit = {},
            today = BudgetPreviewData.today,
        )
    }
}

@Preview(name = "Rozpočty – tmavé", showBackground = true, heightDp = 900)
@Composable
private fun BudgetsContentDarkPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        BudgetsContent(
            state = BudgetsUiState(
                period = BudgetPreviewData.period,
                content = LoadState.Success(BudgetPreviewData.budgetsData()),
            ),
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onToggleInactive = {},
            onToggleChart = {},
            onTransientErrorShown = {},
            onOpenBudget = {},
            today = BudgetPreviewData.today,
        )
    }
}

@Preview(name = "Rozpočty – načítání", showBackground = true)
@Composable
private fun BudgetsLoadingPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        BudgetsContent(
            state = BudgetsUiState(period = BudgetPreviewData.period),
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onToggleInactive = {},
            onToggleChart = {},
            onTransientErrorShown = {},
            onOpenBudget = {},
            today = BudgetPreviewData.today,
        )
    }
}
