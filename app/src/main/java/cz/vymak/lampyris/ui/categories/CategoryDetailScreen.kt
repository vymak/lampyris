package cz.vymak.lampyris.ui.categories

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.budgets.LoadMoreEffect
import cz.vymak.lampyris.ui.budgets.OtherCurrenciesText
import cz.vymak.lampyris.ui.budgets.PagingFooter
import cz.vymak.lampyris.ui.budgets.TransientErrorEffect
import cz.vymak.lampyris.ui.budgets.UpdatingIndicator
import cz.vymak.lampyris.ui.budgets.kind
import cz.vymak.lampyris.ui.budgets.paddingExceptBottom
import cz.vymak.lampyris.ui.budgets.rememberAxisFormatter
import cz.vymak.lampyris.ui.budgets.rememberTooltipFormatter
import cz.vymak.lampyris.ui.charts.BarChart
import cz.vymak.lampyris.ui.charts.BarGroup
import cz.vymak.lampyris.ui.charts.ChartLegend
import cz.vymak.lampyris.ui.charts.LegendItem
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.DayHeader
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.PeriodSelector
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.StatCard
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatMonthShort
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/**
 * Detail of one category in a period: spent and earned, its group and notes, the last six months as bars and the
 * category's transactions (paged). The top bar edits the category (bottom sheet) or deletes it after a confirmation
 * (its transactions stay, only without a category) and then goes back.
 */
@Composable
fun CategoryDetailScreen(
    categoryId: String,
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    initialPeriod: Period? = null,
) {
    val container = LocalAppContainer.current
    val viewModel: CategoryDetailViewModel = viewModel(key = "category-detail-$categoryId") {
        CategoryDetailViewModel(container.repository, container.management, categoryId, initialPeriod = initialPeriod)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val currentOnBack by rememberUpdatedState(onBack)
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                CategoriesEvent.Deleted -> currentOnBack()
                // The detail only edits; Created cannot happen here.
                is CategoriesEvent.Created -> Unit
                is CategoriesEvent.Updated -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(resources.getString(R.string.categories_updated, event.category.name))
                }
                is CategoriesEvent.DeleteFailed -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = resources.getString(
                            R.string.categories_delete_failed,
                            errorMessage(resources, event.error),
                        ),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
            }
        }
    }

    val data = state.content.dataOrNull
    CategoryDetailContent(
        state = state,
        onBack = onBack,
        onPeriodChange = viewModel::setPeriod,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        onRetryLoadMore = viewModel::retryLoadMore,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onOpenTransaction = onOpenTransaction,
        snackbarHostState = snackbarHostState,
        topBarActions = {
            val enabled = data != null && !state.deleting
            IconButton(onClick = viewModel::edit, enabled = enabled) {
                Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.common_edit))
            }
            IconButton(onClick = { confirmDelete = true }, enabled = enabled) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.common_delete))
            }
        },
    )

    editor?.let { editorState ->
        CategoryEditorSheet(
            state = editorState,
            onSave = viewModel::saveCategory,
            onFieldEdited = viewModel::onEditorFieldEdited,
            onDismiss = viewModel::dismissEditor,
        )
    }

    if (confirmDelete && data != null) {
        DeleteCategoryDialog(
            name = data.name,
            onConfirm = {
                confirmDelete = false
                viewModel.delete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/**
 * Stateless content of [CategoryDetailScreen]. [topBarActions] holds edit and delete; [floatingActionButton] is an
 * empty slot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryDetailContent(
    state: CategoryDetailUiState,
    onBack: () -> Unit,
    onPeriodChange: (Period) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    topBarActions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    TransientErrorEffect(state.transientError, snackbarHostState, onTransientErrorShown)
    val title = state.content.dataOrNull?.name ?: stringResource(R.string.common_category)

    // Leaving during a delete would cancel it half-way (e.g. members detached, group kept).
    BackHandler(enabled = state.deleting) {}
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !state.deleting) {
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
            UpdatingIndicator(visible = state.isUpdating || state.deleting)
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
                    label = "categoryDetailContent",
                ) { content ->
                    when (content) {
                        is LoadState.Loading -> CategoryDetailSkeleton()
                        is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "error") {
                                ErrorState(
                                    error = content.error,
                                    onRetry = onRetry,
                                    modifier = Modifier.fillParentMaxSize(),
                                )
                            }
                        }
                        is LoadState.Success -> CategoryDetailList(
                            data = content.data,
                            history = state.history,
                            transactions = state.transactions,
                            dimmed = state.isUpdating || state.deleting,
                            bottomPadding = innerPadding.calculateBottomPadding(),
                            today = today,
                            onLoadMore = onLoadMore,
                            onRetryLoadMore = onRetryLoadMore,
                            onOpenTransaction = onOpenTransaction,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryDetailList(
    data: CategoryDetailData,
    history: LoadState<CategoryHistory>,
    transactions: CategoryTransactions,
    dimmed: Boolean,
    bottomPadding: Dp,
    today: LocalDate,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onOpenTransaction: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    LoadMoreEffect(listState = listState, canLoadMore = transactions.canLoadMore && !dimmed, onLoadMore = onLoadMore)
    val days = remember(transactions.items) { transactions.items.groupBy { it.date.toLocalDate() } }
    val alpha by animateFloatAsState(targetValue = if (dimmed) 0.5f else 1f, label = "categoryDetailDim")

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        item(key = "totals", contentType = "totals") {
            CategoryTotalsRow(data = data, modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (data.groupTitle != null || data.notes != null) {
            item(key = "info", contentType = "info") {
                CategoryInfoCard(
                    data = data,
                    modifier = Modifier
                        .animateItem()
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                )
            }
        }
        item(key = "history", contentType = "history") {
            HistoryCard(history = history, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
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

/** Two KPI tiles: expenses (negative, red) and income (positive, green) of the category in the period. */
@Composable
private fun CategoryTotalsRow(data: CategoryDetailData, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TotalTile(
            label = stringResource(R.string.common_expenses),
            money = data.spent,
            others = data.otherSpent,
            type = TransactionType.WITHDRAWAL,
            isExpense = true,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
        TotalTile(
            label = stringResource(R.string.common_income),
            money = data.earned,
            others = data.otherEarned,
            type = TransactionType.DEPOSIT,
            isExpense = false,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun TotalTile(
    label: String,
    money: Money,
    others: List<Money>,
    type: TransactionType,
    isExpense: Boolean,
    modifier: Modifier = Modifier,
) {
    val finance = MaterialTheme.financeColors
    StatCard(
        label = label,
        value = {
            MoneyText(
                money = money,
                // A zero amount stays neutral instead of a red or green "0".
                type = if (money.amount.signum() != 0) type else null,
            )
        },
        icon = if (isExpense) Icons.AutoMirrored.Rounded.TrendingDown else Icons.AutoMirrored.Rounded.TrendingUp,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        iconContainerColor = if (isExpense) finance.expenseContainer else finance.incomeContainer,
        iconContentColor = if (isExpense) finance.onExpenseContainer else finance.onIncomeContainer,
        supporting = if (others.isNotEmpty()) {
            { OtherCurrenciesText(items = others) }
        } else {
            null
        },
    )
}

/** The category's object group and notes (only what is set). */
@Composable
private fun CategoryInfoCard(data: CategoryDetailData, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            data.groupTitle?.let { group ->
                InfoLine(icon = Icons.Rounded.Workspaces, label = stringResource(R.string.categories_detail_group), value = group)
            }
            data.notes?.let { notes ->
                InfoLine(icon = Icons.AutoMirrored.Rounded.Notes, label = stringResource(R.string.common_notes), value = notes)
            }
        }
    }
}

@Composable
private fun InfoLine(icon: ImageVector, label: String, value: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** "Posledních 6 měsíců": monthly expenses (and income, when there was any) of the category as bars. */
@Composable
private fun HistoryCard(history: LoadState<CategoryHistory>, modifier: Modifier = Modifier) {
    val finance = MaterialTheme.financeColors
    val expensesLabel = stringResource(R.string.common_expenses)
    val incomeLabel = stringResource(R.string.common_income)
    val currency = history.dataOrNull?.currency
    val axisFormatter = rememberAxisFormatter()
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
                text = stringResource(R.string.categories_detail_history_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(16.dp))
            when (history) {
                is LoadState.Loading -> SkeletonBlock(
                    modifier = Modifier
                        .padding(horizontal = 20.dp)
                        .fillMaxWidth()
                        .height(200.dp),
                )
                is LoadState.Error -> Text(
                    text = stringResource(R.string.categories_detail_history_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                is LoadState.Success -> {
                    val data = history.data
                    val tooltipFormatter = rememberTooltipFormatter(currency ?: data.currency)
                    val groups = remember(data) {
                        data.months.mapIndexed { index, month ->
                            BarGroup(
                                label = formatMonthShort(month),
                                values = buildList {
                                    add(data.spent[index].toDouble())
                                    if (data.hasIncome) add(data.earned[index].toDouble())
                                },
                            )
                        }
                    }
                    val colors = if (data.hasIncome) listOf(finance.expense, finance.income) else listOf(finance.expense)
                    val labels = if (data.hasIncome) listOf(expensesLabel, incomeLabel) else listOf(expensesLabel)
                    BarChart(
                        groups = groups,
                        seriesColors = colors,
                        seriesLabels = labels,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .padding(horizontal = 12.dp),
                        yLabelFormatter = axisFormatter,
                        tooltipFormatter = tooltipFormatter,
                    )
                    if (data.hasIncome) {
                        Spacer(Modifier.height(8.dp))
                        ChartLegend(
                            items = labels.mapIndexed { index, label -> LegendItem(label = label, color = colors[index]) },
                            modifier = Modifier.padding(horizontal = 12.dp),
                            horizontal = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryDetailSkeleton() {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clearAndSetSemantics { contentDescription = description },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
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
        SkeletonBlock(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .fillMaxWidth()
                .height(260.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        Spacer(Modifier.height(16.dp))
        SkeletonList(rows = 4)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

private fun previewDetailState(): CategoryDetailUiState {
    val czk = CategoryPreviewData.czk
    val category = CategoryPreviewData.categories.first()
    val months = historyMonths(YearMonth.from(CategoryPreviewData.period.end))
    val spent = listOf("5120", "6480.30", "5890", "7210.90", "4999", "6230.50").map(::BigDecimal)
    return CategoryDetailUiState(
        period = CategoryPreviewData.period,
        content = LoadState.Success(
            category.toDetail(czk).copy(groupTitle = "Domácnost", notes = "Nákupy v supermarketu a na trhu"),
        ),
        history = LoadState.Success(CategoryHistory(months, spent, spent.map { BigDecimal.ZERO }, czk)),
        transactions = CategoryTransactions(endReached = true),
    )
}

@Preview(name = "Detail kategorie", showBackground = true, heightDp = 1000)
@Composable
private fun CategoryDetailPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        CategoryDetailContent(
            state = previewDetailState(),
            onBack = {},
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onTransientErrorShown = {},
            onOpenTransaction = {},
            today = CategoryPreviewData.today,
        )
    }
}

@Preview(name = "Detail kategorie – tmavé", showBackground = true, heightDp = 1000)
@Composable
private fun CategoryDetailDarkPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        CategoryDetailContent(
            state = previewDetailState(),
            onBack = {},
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onTransientErrorShown = {},
            onOpenTransaction = {},
            today = CategoryPreviewData.today,
        )
    }
}
