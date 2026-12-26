package cz.vymak.lampyris.ui.budgets

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import cz.vymak.lampyris.ui.charts.ChartLegend
import cz.vymak.lampyris.ui.charts.LegendItem
import cz.vymak.lampyris.ui.charts.LineChart
import cz.vymak.lampyris.ui.charts.LineSeries
import cz.vymak.lampyris.ui.charts.ProgressRing
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.DayHeader
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.PeriodSelector
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.StatCard
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountLarge
import cz.vymak.lampyris.ui.theme.budgetProgressColor
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabular
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Detail of one budget in a period: progress against the limit, statistics, the cumulative spending chart and the
 * budget's transactions (paged). The top bar's edit action calls [onEdit]; "Změnit částku" on the limit card opens
 * [BudgetLimitDialog] for the limit shown or the selected period ([periodOfEditedLimit]).
 */
@Composable
fun BudgetDetailScreen(
    budgetId: String,
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onEdit: (budgetId: String) -> Unit,
    initialPeriod: Period? = null,
) {
    val container = LocalAppContainer.current
    val viewModel: BudgetDetailViewModel = viewModel(key = "budget-detail-$budgetId") {
        BudgetDetailViewModel(container.repository, budgetId, initialPeriod = initialPeriod, savedState = createSavedStateHandle())
    }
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

    BudgetDetailContent(
        state = state,
        onBack = onBack,
        onPeriodChange = viewModel::setPeriod,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        onRetryLoadMore = viewModel::retryLoadMore,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onOpenTransaction = onOpenTransaction,
        onEdit = { onEdit(budgetId) },
        onEditLimit = {
            state.content.dataOrNull?.let {
                viewModel.onEditLimit()
                limitRequest = it.limitRequest(state.period)
            }
        },
        snackbarHostState = snackbarHostState,
    )

    val request = limitRequest
    val budget = request?.let { state.content.dataOrNull?.budgetIn(it) }
    if (request != null && budget != null) {
        BudgetLimitDialog(
            budget = budget,
            start = request.period.start,
            end = request.period.end,
            onDismiss = closeLimit,
            onSaved = {
                closeLimit()
                scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.budgets_limit_changed)) }
            },
        )
    }
}

/**
 * Stateless content of [BudgetDetailScreen]. [onEdit] adds the edit action to the top bar, [onEditLimit] the
 * "Změnit částku" / "Nastavit limit" button of the limit card (null = read only); [topBarActions] and
 * [floatingActionButton] are extra slots.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetDetailContent(
    state: BudgetDetailUiState,
    onBack: () -> Unit,
    onPeriodChange: (Period) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
    onEditLimit: (() -> Unit)? = null,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    today: LocalDate = LocalDate.now(),
    topBarActions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    TransientErrorEffect(state.transientError, snackbarHostState, onTransientErrorShown)
    val title = state.content.dataOrNull?.row?.name ?: stringResource(R.string.common_budget)

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    topBarActions()
                    if (onEdit != null) {
                        IconButton(onClick = onEdit, enabled = state.content is LoadState.Success) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.budgets_edit_budget),
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = floatingActionButton,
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
                    label = "budgetDetailContent",
                ) { content ->
                    when (content) {
                        is LoadState.Loading -> BudgetDetailSkeleton()
                        is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "error") {
                                ErrorState(
                                    error = content.error,
                                    onRetry = onRetry,
                                    modifier = Modifier.fillParentMaxSize(),
                                )
                            }
                        }
                        is LoadState.Success -> BudgetDetailList(
                            data = content.data,
                            chart = state.chart,
                            transactions = state.transactions,
                            dimmed = state.isUpdating,
                            bottomPadding = innerPadding.calculateBottomPadding(),
                            today = today,
                            onLoadMore = onLoadMore,
                            onRetryLoadMore = onRetryLoadMore,
                            onOpenTransaction = onOpenTransaction,
                            // The card shows the old period while another one loads: no editing until it is there.
                            onEditLimit = if (state.isUpdating) null else onEditLimit,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BudgetDetailList(
    data: BudgetDetailData,
    chart: LoadState<SpendingChart>,
    transactions: BudgetTransactions,
    dimmed: Boolean,
    bottomPadding: Dp,
    today: LocalDate,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    onEditLimit: (() -> Unit)?,
) {
    val listState = rememberLazyListState()
    LoadMoreEffect(listState = listState, canLoadMore = transactions.canLoadMore && !dimmed, onLoadMore = onLoadMore)
    val days = remember(transactions.items) { transactions.items.groupBy { it.date.toLocalDate() } }
    val alpha by animateFloatAsState(targetValue = if (dimmed) 0.5f else 1f, label = "budgetDetailDim")

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        item(key = "progress", contentType = "progress") {
            BudgetProgressCard(data = data, onEditLimit = onEditLimit, modifier = Modifier.padding(horizontal = 16.dp))
        }
        item(key = "stats", contentType = "stats") {
            BudgetStatsGrid(data = data, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
        }
        if (data.stats.elapsedDays > 0L) {
            item(key = "chart", contentType = "chart") {
                SpendingChartCard(
                    chart = chart,
                    row = data.row,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                )
            }
        }
        item(key = "transactions-header") {
            SectionHeader(
                title = stringResource(R.string.common_transactions),
                contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 24.dp, bottom = 0.dp),
            )
        }
        if (transactions.items.isEmpty() && transactions.endReached) {
            item(key = "transactions-empty") {
                EmptyState(
                    icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                    title = stringResource(R.string.common_empty_transactions),
                    message = stringResource(R.string.common_empty_transactions_message),
                )
            }
        }
        days.forEach { (date, groups) ->
            item(key = "day-$date", contentType = "day") {
                DayHeader(date = date, today = today, modifier = Modifier.animateItem())
            }
            items(items = groups, key = { "tx-${it.id}" }, contentType = { "transaction" }) { group ->
                TransactionListItem(
                    group = group,
                    onClick = { onOpenTransaction(group.id) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
        if (transactions.loadingMore || transactions.error != null) {
            item(key = "transactions-footer") {
                PagingFooter(
                    loading = transactions.loadingMore,
                    error = transactions.error,
                    onRetry = onRetryLoadMore,
                )
            }
        }
    }
}

/**
 * Hero card: a ring with the used share of the limit, spent of limit and what is left (or the overspend), for which period
 * the limit is when it is another one, plus the button that changes (or sets) it.
 */
@Composable
private fun BudgetProgressCard(data: BudgetDetailData, onEditLimit: (() -> Unit)?, modifier: Modifier = Modifier) {
    val row = data.row
    val limit = row.limit
    val finance = MaterialTheme.financeColors
    HeroCard(modifier = modifier.fillMaxWidth()) {
        val muted = LocalContentColor.current.copy(alpha = 0.78f)
        if (limit != null) {
            // Under the "Překročeno" label without a minus sign (as on the dashboard).
            val remaining = (row.remaining ?: BigDecimal.ZERO).let { if (row.overspent) it.abs() else it }
            val percent = (row.fraction * 100f).roundToInt()
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProgressRing(
                    fraction = row.fraction,
                    size = 112.dp,
                    stroke = 12.dp,
                    // The same colours as the list and the dashboard (amber warning from 80 %, expense when over).
                    color = budgetProgressColor(row.fraction),
                    trackColor = LocalContentColor.current.copy(alpha = 0.14f),
                    contentDescription = stringResource(
                        if (row.overLimit) R.string.budgets_ring_overspent else R.string.budgets_ring_spent,
                        percent,
                    ),
                ) {
                    Text(
                        text = formatPercent(row.fraction * 100.0),
                        style = MaterialTheme.typography.titleLarge.tabular,
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
                Spacer(Modifier.width(20.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.common_spent),
                        style = MaterialTheme.typography.labelLarge,
                        color = muted,
                    )
                    MoneyText(amount = row.spent, currency = row.currency, style = MaterialTheme.typography.amountLarge)
                    Text(
                        text = stringResource(R.string.budgets_detail_of_limit, moneyString(limit, row.currency)),
                        style = MaterialTheme.typography.bodyMedium.tabular,
                        color = muted,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(if (row.overspent) R.string.common_overspent else R.string.common_left),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (row.overspent) finance.expense else muted,
                    )
                    MoneyText(
                        amount = remaining,
                        currency = row.currency,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (row.overspent) finance.expense else Color.Unspecified,
                    )
                }
            }
            row.limitPeriod?.let { LimitPeriodText(it, Modifier.padding(top = 16.dp), muted) }
            if (row.spentInPeriod.compareTo(row.spent) != 0) {
                Text(
                    text = stringResource(R.string.budgets_spent_in_period, moneyString(row.spentInPeriod, row.currency)),
                    style = MaterialTheme.typography.bodySmall.tabular,
                    color = muted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (data.stats.daysLeft != null) {
                Spacer(Modifier.height(16.dp))
                DaysLeftChip(daysLeft = data.stats.daysLeft, perDay = data.stats.perDayLeft, currency = row.currency)
            }
            LeftNote(limit = limit, spent = row.spent, remaining = row.remaining ?: BigDecimal.ZERO, color = muted)
        } else {
            Text(
                text = stringResource(R.string.common_spent),
                style = MaterialTheme.typography.labelLarge,
                color = muted,
            )
            Spacer(Modifier.height(4.dp))
            MoneyText(amount = row.spent, currency = row.currency, style = MaterialTheme.typography.amountHero)
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.budgets_detail_no_limit),
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
            )
        }
        OtherCurrenciesText(items = row.otherSpent, color = muted, modifier = Modifier.padding(top = 12.dp))
        if (onEditLimit != null) {
            Spacer(Modifier.height(16.dp))
            if (data.budget.active) {
                val content = LocalContentColor.current
                FilledTonalButton(
                    onClick = onEditLimit,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = content.copy(alpha = 0.12f),
                        contentColor = content,
                    ),
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                ) {
                    Icon(
                        imageVector = if (limit != null) Icons.Rounded.Edit else Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(if (limit != null) R.string.budgets_change_amount else R.string.budgets_set_limit))
                }
            } else {
                Text(
                    text = stringResource(R.string.budgets_detail_inactive_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
        }
    }
}

/** One statistic tile of the detail. */
private class StatTile(
    val label: String,
    val icon: ImageVector,
    val amount: BigDecimal,
    val amountColor: Color = Color.Unspecified,
    val supporting: String? = null,
    val supportingColor: Color = Color.Unspecified,
)

/** Limit, left, daily average and projection as KPI tiles, two per row. */
@Composable
private fun BudgetStatsGrid(data: BudgetDetailData, modifier: Modifier = Modifier) {
    val row = data.row
    val stats = data.stats
    val finance = MaterialTheme.financeColors
    val limit = row.limit
    val remaining = row.remaining?.let { if (row.overspent) it.abs() else it }
    val tiles = buildList {
        if (limit != null) {
            add(StatTile(stringResource(R.string.budgets_detail_limit), Icons.Rounded.Flag, limit))
        }
        if (remaining != null) {
            add(
                StatTile(
                    label = stringResource(if (row.overspent) R.string.common_overspent else R.string.common_left),
                    icon = Icons.Rounded.Savings,
                    amount = remaining,
                    amountColor = if (row.overspent) finance.expense else Color.Unspecified,
                ),
            )
        }
        stats.dailyAverage?.let { average ->
            add(StatTile(stringResource(R.string.budgets_detail_daily_average), Icons.Rounded.Today, average))
        }
        stats.projection?.let { projection ->
            val over = stats.projectionOver
            add(
                StatTile(
                    label = stringResource(R.string.budgets_detail_projection),
                    icon = Icons.AutoMirrored.Rounded.TrendingUp,
                    amount = projection,
                    amountColor = if (over != null && over.signum() > 0) finance.expense else Color.Unspecified,
                    supporting = when {
                        over == null -> null
                        over.signum() > 0 -> stringResource(R.string.budgets_projection_over, moneyString(over, row.currency))
                        else -> stringResource(R.string.budgets_projection_within)
                    },
                    supportingColor = if (over != null && over.signum() > 0) finance.expense else Color.Unspecified,
                ),
            )
        }
    }
    if (tiles.isEmpty()) return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                pair.forEach { tile ->
                    val supporting = tile.supporting
                    StatCard(
                        label = tile.label,
                        value = { MoneyText(amount = tile.amount, currency = row.currency, color = tile.amountColor) },
                        icon = tile.icon,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        supporting = if (supporting != null) {
                            {
                                Text(
                                    text = supporting,
                                    color = if (tile.supportingColor == Color.Unspecified) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        tile.supportingColor
                                    },
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** "Průběh čerpání": how the limit, a flat line, is being used up day by day ([SpendingChart]). */
@Composable
private fun SpendingChartCard(chart: LoadState<SpendingChart>, row: BudgetRow, modifier: Modifier = Modifier) {
    val spentLabel = stringResource(R.string.common_spent)
    val limitLabel = stringResource(R.string.budgets_detail_limit)
    val spentColor = MaterialTheme.colorScheme.primary
    val limitColor = MaterialTheme.colorScheme.error
    val axisFormatter = rememberAxisFormatter()
    val tooltipFormatter = rememberTooltipFormatter(row.currency)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .padding(top = 20.dp, bottom = 16.dp)
                .animateContentSize(),
        ) {
            Text(
                text = stringResource(R.string.budgets_detail_chart_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(16.dp))
            when (chart) {
                is LoadState.Loading -> SkeletonBlock(
                    modifier = Modifier
                        .padding(horizontal = 20.dp)
                        .fillMaxWidth()
                        .height(200.dp),
                )
                is LoadState.Error -> ChartMessage(stringResource(R.string.budgets_detail_chart_error))
                is LoadState.Success -> {
                    val data = chart.data
                    val limit = data.limit
                    if (!data.complete) {
                        ChartMessage(stringResource(R.string.budgets_detail_chart_too_many))
                    } else {
                        val series = remember(data, spentColor, limitColor, spentLabel, limitLabel) {
                            buildList {
                                add(LineSeries(label = spentLabel, color = spentColor, values = data.cumulative))
                                // Of a limit that is just used up both lines are the same.
                                if (limit != null) {
                                    add(LineSeries(limitLabel, limitColor, List(data.dates.size) { limit }, dashed = true))
                                }
                            }
                        }
                        LineChart(
                            series = series,
                            dates = data.dates,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .padding(horizontal = 12.dp),
                            yLabelFormatter = axisFormatter,
                            tooltipFormatter = tooltipFormatter,
                            showArea = limit == null,
                        )
                        if (limit != null) {
                            Spacer(Modifier.height(8.dp))
                            ChartLegend(
                                items = listOf(LegendItem(spentLabel, spentColor), LegendItem(limitLabel, limitColor)),
                                modifier = Modifier.padding(horizontal = 12.dp),
                                horizontal = true,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartMessage(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}

@Composable
private fun BudgetDetailSkeleton() {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clearAndSetSemantics { contentDescription = description },
    ) {
        SkeletonBlock(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .fillMaxWidth()
                .height(200.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            repeat(2) {
                SkeletonBlock(
                    modifier = Modifier
                        .weight(1f)
                        .height(112.dp),
                    shape = MaterialTheme.shapes.large,
                    progress = progress,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        SkeletonList(rows = 4)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

@Preview(name = "Detail rozpočtu", showBackground = true, heightDp = 1400)
@Composable
private fun BudgetDetailPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        BudgetDetailContent(
            state = BudgetPreviewData.detailState(),
            onBack = {},
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onTransientErrorShown = {},
            onOpenTransaction = {},
            onEdit = {},
            onEditLimit = {},
            today = BudgetPreviewData.today,
        )
    }
}

@Preview(name = "Detail rozpočtu – tmavé", showBackground = true, heightDp = 1000)
@Composable
private fun BudgetDetailDarkPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        BudgetDetailContent(
            state = BudgetPreviewData.detailState(),
            onBack = {},
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onTransientErrorShown = {},
            onOpenTransaction = {},
            today = BudgetPreviewData.today,
        )
    }
}
