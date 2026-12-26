package cz.vymak.lampyris.ui.cashflow

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.ui.budgets.DaysLeftChip
import cz.vymak.lampyris.ui.budgets.GroupGap
import cz.vymak.lampyris.ui.budgets.TransientErrorEffect
import cz.vymak.lampyris.ui.budgets.UpdatingIndicator
import cz.vymak.lampyris.ui.budgets.formatShare
import cz.vymak.lampyris.ui.budgets.groupedShape
import cz.vymak.lampyris.ui.budgets.kind
import cz.vymak.lampyris.ui.budgets.paddingExceptBottom
import cz.vymak.lampyris.ui.charts.RiverFlowChart
import cz.vymak.lampyris.ui.charts.RiverFlowState
import cz.vymak.lampyris.ui.charts.rememberRiverFlowState
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.PeriodSelector
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.cardBorder
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabular
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/**
 * "Peněžní tok": the river of one period. Income (merged from its sources) flows down and splits into what was saved,
 * spent (expandable by budget or by category), is still planned (subscriptions) and is left in budgets; a deficit
 * flows in when the outflows are larger. Tapping a stream shows its detail; budgets, categories and income sources
 * open their own screens (budgets and categories in the same period). Only the primary currency is shown.
 */
@Composable
fun CashFlowScreen(
    onBack: () -> Unit,
    onOpenBudget: (budgetId: String, period: Period) -> Unit,
    onOpenCategory: (categoryId: String, period: Period) -> Unit,
    onOpenAccount: (accountId: String) -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenBudgets: () -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: CashFlowViewModel = viewModel { CashFlowViewModel(container.repository, container.extras) }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()

    CashFlowContent(
        state = state,
        actions = CashFlowActions(
            onBack = onBack,
            onPeriodChange = viewModel::setPeriod,
            onBreakdownChange = viewModel::setBreakdown,
            onRefresh = viewModel::refresh,
            onRetry = viewModel::retry,
            onTransientErrorShown = viewModel::onTransientErrorShown,
            onOpenBudget = onOpenBudget,
            onOpenCategory = onOpenCategory,
            onOpenAccount = onOpenAccount,
            onOpenSubscriptions = onOpenSubscriptions,
            onOpenBudgets = onOpenBudgets,
        ),
    )
}

/** Callbacks of [CashFlowContent]. */
internal class CashFlowActions(
    val onBack: () -> Unit = {},
    val onPeriodChange: (Period) -> Unit = {},
    val onBreakdownChange: (CashFlowBreakdown) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onTransientErrorShown: () -> Unit = {},
    val onOpenBudget: (String, Period) -> Unit = { _, _ -> },
    val onOpenCategory: (String, Period) -> Unit = { _, _ -> },
    val onOpenAccount: (String) -> Unit = {},
    val onOpenSubscriptions: () -> Unit = {},
    val onOpenBudgets: () -> Unit = {},
)

/** Stateless content of [CashFlowScreen] (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CashFlowContent(
    state: CashFlowUiState,
    actions: CashFlowActions,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    TransientErrorEffect(state.transientError, snackbarHostState, actions.onTransientErrorShown)

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(stringResource(R.string.common_cash_flow)) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .paddingExceptBottom(innerPadding, LocalLayoutDirection.current),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PeriodSelector(
                period = state.period,
                onPeriodChange = actions.onPeriodChange,
                modifier = Modifier
                    .widthIn(max = MaxContentWidth)
                    .padding(horizontal = 8.dp),
                today = today,
            )
            UpdatingIndicator(visible = state.isUpdating)
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = actions.onRefresh,
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                AnimatedContent(
                    targetState = state.content,
                    modifier = Modifier
                        .widthIn(max = MaxContentWidth)
                        .fillMaxSize(),
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                    contentKey = { it.kind },
                    label = "cashFlowContent",
                ) { content ->
                    when (content) {
                        is LoadState.Loading -> CashFlowSkeleton()
                        is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "error") {
                                ErrorState(error = content.error, onRetry = actions.onRetry, modifier = Modifier.fillParentMaxSize())
                            }
                        }
                        is LoadState.Success -> CashFlowList(
                            data = content.data,
                            breakdown = state.breakdown,
                            dimmed = state.isUpdating,
                            bottomPadding = innerPadding.calculateBottomPadding(),
                            actions = actions,
                        )
                    }
                }
            }
        }
    }
}

/** The list stops growing on tablets and in landscape; it is centred. */
private val MaxContentWidth = 720.dp

@Composable
private fun CashFlowList(
    data: CashFlowData,
    breakdown: CashFlowBreakdown,
    dimmed: Boolean,
    bottomPadding: Dp,
    actions: CashFlowActions,
) {
    val alpha by animateFloatAsState(targetValue = if (dimmed) 0.5f else 1f, label = "cashFlowDim")
    val looks = riverLooks(data)
    // Outside the lazy item: scrolling the chart away and back must not fill the river again.
    val riverState = rememberRiverFlowState()
    val streams = remember(data, breakdown) { data.streamsByKey(breakdown) }
    var selected by rememberSaveable(data.period) { mutableStateOf<String?>(null) }
    // A selection that is no longer shown (new data, other breakdown) is dropped.
    LaunchedEffect(streams) {
        val key = selected
        if (key != null && key !in streams) selected = null
    }
    val open = OpenTarget(data, actions)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        when {
            data.phase == CashFlowPhase.FUTURE -> item(key = "future") {
                EmptyState(
                    icon = Icons.Rounded.Waves,
                    title = stringResource(R.string.cashflow_future_title),
                    message = stringResource(R.string.cashflow_future_message),
                    modifier = Modifier.fillParentMaxSize(),
                )
            }
            data.isEmpty -> item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.Waves,
                    title = stringResource(R.string.cashflow_empty_title),
                    message = stringResource(R.string.cashflow_empty_message),
                    modifier = Modifier.fillParentMaxSize(),
                )
            }
            else -> {
                item(key = "hero", contentType = "hero") { CashFlowHero(data = data, modifier = Modifier.animateItem()) }
                item(key = "breakdown", contentType = "selector") {
                    BreakdownSelector(
                        data = data,
                        breakdown = breakdown,
                        onBreakdownChange = actions.onBreakdownChange,
                        modifier = Modifier
                            .animateItem()
                            .padding(top = 16.dp, bottom = 8.dp),
                    )
                }
                item(key = "chart", contentType = "chart") {
                    RiverCard(
                        data = data,
                        looks = looks,
                        breakdown = breakdown,
                        selected = selected,
                        onSelected = { selected = it },
                        stream = selected?.let { streams[it] },
                        open = open,
                        riverState = riverState,
                        modifier = Modifier.animateItem(),
                    )
                }
                notes(data)
                breakdownSections(data, looks, breakdown, open) { key -> selected = key }
            }
        }
    }
}

/** What tapping a stream (or a row) can open. */
private class OpenTarget(val data: CashFlowData, val actions: CashFlowActions) {
    /** The action for [stream], or null when it opens nothing. */
    fun actionFor(stream: CashFlowStream): (() -> Unit)? {
        val id = stream.targetId
        return when (stream.kind) {
            StreamKind.BUDGET -> id?.let { { actions.onOpenBudget(it, data.period) } }
            StreamKind.CATEGORY -> id?.let { { actions.onOpenCategory(it, data.period) } }
            StreamKind.SOURCE -> id?.let { { actions.onOpenAccount(it) } }
            StreamKind.PLANNED -> actions.onOpenSubscriptions
            StreamKind.LEFT -> actions.onOpenBudgets
            else -> null
        }
    }
}

/** The headline: what is left in budgets (current period with limits), or what was saved / is missing. */
@Composable
private fun CashFlowHero(data: CashFlowData, modifier: Modifier = Modifier) {
    val finance = MaterialTheme.financeColors
    val current = data.phase == CashFlowPhase.CURRENT
    val (label, amount, color, plus) = when {
        current && data.hasLimits -> HeroValue(R.string.cashflow_left, data.left, MaterialTheme.colorScheme.onSurface, false)
        data.deficit.signum() > 0 -> HeroValue(
            if (current) R.string.cashflow_not_covered else R.string.cashflow_deficit,
            data.deficit.negate(),
            if (current) MaterialTheme.colorScheme.onSurface else finance.expense,
            false,
        )
        else -> HeroValue(if (current) R.string.cashflow_projected else R.string.cashflow_saved, data.saved, finance.income, true)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MoneyText(
            amount = amount,
            currency = data.currency,
            style = MaterialTheme.typography.amountHero,
            color = color,
            showPlusSign = plus,
            textAlign = TextAlign.Center,
        )
        if (current && data.hasLimits && data.leftIsShare) {
            Text(
                text = stringResource(R.string.cashflow_left_share_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(
                R.string.cashflow_hero_summary,
                moneyString(data.income, data.currency),
                moneyString(data.spent, data.currency),
            ),
            style = MaterialTheme.typography.bodyMedium.tabular,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (current && data.hasLimits) {
            Spacer(Modifier.height(8.dp))
            DaysLeftChip(daysLeft = data.daysLeft, perDay = data.perDayLeft, currency = data.currency)
        }
        if (data.overspentTotal.signum() > 0) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.cashflow_overspent_note, moneyString(data.overspentTotal, data.currency)),
                style = MaterialTheme.typography.bodySmall.tabular,
                color = finance.expense,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private data class HeroValue(val label: Int, val amount: BigDecimal, val color: Color, val plus: Boolean)

/** "Souhrn / Rozpočty / Kategorie": how the spent stream is expanded. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BreakdownSelector(
    data: CashFlowData,
    breakdown: CashFlowBreakdown,
    onBreakdownChange: (CashFlowBreakdown) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spent = data.spent.signum() > 0
    val options = listOf(
        Triple(CashFlowBreakdown.SUMMARY, R.string.cashflow_breakdown_summary, true),
        Triple(CashFlowBreakdown.BUDGETS, R.string.common_budgets, spent && data.byBudget != null),
        Triple(CashFlowBreakdown.CATEGORIES, R.string.common_categories, spent && data.byCategory != null),
    )
    val label = stringResource(R.string.cashflow_breakdown_label)
    SingleChoiceSegmentedButtonRow(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = label },
    ) {
        options.forEachIndexed { index, (value, text, enabled) ->
            SegmentedButton(
                selected = breakdown == value,
                onClick = { onBreakdownChange(value) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
                label = {
                    Text(text = stringResource(text), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                },
            )
        }
    }
}

/** The chart in a card, with the detail of the selected stream (or a hint) under it. */
@Composable
private fun RiverCard(
    data: CashFlowData,
    looks: RiverLooks,
    breakdown: CashFlowBreakdown,
    selected: String?,
    onSelected: (String?) -> Unit,
    stream: CashFlowStream?,
    open: OpenTarget,
    riverState: RiverFlowState,
    modifier: Modifier = Modifier,
) {
    val (sources, outflows) = riverStreams(data, looks, breakdown)
    val expandedKey = expandedKeyOf(data, breakdown)
    val description = riverDescription(data, looks, breakdown)
    val unavailable = when (breakdown) {
        CashFlowBreakdown.SUMMARY -> false
        CashFlowBreakdown.BUDGETS -> data.byBudget == null
        CashFlowBreakdown.CATEGORIES -> data.byCategory == null
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder(),
    ) {
        Column(modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 12.dp)) {
            RiverFlowChart(
                sources = sources,
                outflows = outflows,
                trunkColor = looks.trunk,
                contentDescription = description,
                trunkLabel = stringResource(R.string.common_income),
                trunkValueText = riverValueText(data)(data.income),
                expandedKey = expandedKey,
                selectedKey = selected,
                onStreamSelected = onSelected,
                revealKey = data.period,
                state = riverState,
            )
            if (unavailable) {
                Text(
                    text = stringResource(R.string.cashflow_breakdown_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            // The last stream stays in the panel while it closes.
            var lastStream by remember { mutableStateOf(stream) }
            LaunchedEffect(stream) { if (stream != null) lastStream = stream }
            val shown = stream ?: lastStream
            AnimatedVisibility(
                visible = stream != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                shown?.let { StreamDetail(stream = it, data = data, looks = looks, action = open.actionFor(it)) }
            }
            if (stream == null) {
                Text(
                    text = stringResource(R.string.cashflow_tap_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            }
        }
    }
}

/** Accessible summary of the chart: every drawn stream with its amount. */
@Composable
private fun riverDescription(data: CashFlowData, looks: RiverLooks, breakdown: CashFlowBreakdown): String {
    val children = when (breakdown) {
        CashFlowBreakdown.SUMMARY -> emptyList()
        CashFlowBreakdown.BUDGETS -> data.byBudget.orEmpty()
        CashFlowBreakdown.CATEGORIES -> data.byCategory.orEmpty()
    }
    val parts = (data.sources + data.outflows + children).map { stream ->
        stringResource(R.string.cashflow_a11y_stream, looks.nameOf(stream.key), moneyString(stream.amount, data.currency))
    }
    return stringResource(R.string.charts_river_content_description, parts.joinToString(", "))
}

/** The selected stream: colour, name, amount, share of the income, a supporting line and its action. */
@Composable
private fun StreamDetail(stream: CashFlowStream, data: CashFlowData, looks: RiverLooks, action: (() -> Unit)?) {
    val past = data.phase == CashFlowPhase.PAST
    val supporting: String? = when (stream.kind) {
        StreamKind.BUDGET -> listOfNotNull(
            stream.limit?.let { stringResource(R.string.cashflow_limit_of, moneyString(it, data.currency)) },
            stream.overLimit?.let { stringResource(R.string.cashflow_overspent_by, moneyString(it, data.currency)) },
            stream.limitPeriod?.let { stringResource(R.string.budgets_limit_period, it.label) },
        ).joinToString(" · ").ifEmpty { null }
        StreamKind.PLANNED -> {
            val count = data.plannedPayments.sumOf { it.dates.size }
            pluralStringResource(R.plurals.cashflow_planned_count, count, count, formatDateShort(data.period.end)) +
                " · " + stringResource(R.string.cashflow_planned_explanation)
        }
        StreamKind.LEFT -> {
            val count = data.budgetsLeft.size
            pluralStringResource(R.plurals.common_budgets_count, count, count) + " · " + stringResource(R.string.cashflow_left_explanation) +
                if (data.leftIsShare) " " + stringResource(R.string.cashflow_left_share_note) else ""
        }
        StreamKind.SAVED -> stringResource(if (past) R.string.cashflow_saved_explanation else R.string.cashflow_projected_explanation)
        StreamKind.DEFICIT -> stringResource(if (past) R.string.cashflow_deficit_explanation else R.string.cashflow_not_covered_explanation)
        StreamKind.OTHER_SOURCE, StreamKind.OTHER_CHILD -> stream.members.take(4).joinToString(", ") { looks.nameOf(it.key) }.ifEmpty { null }
        else -> null
    }
    val actionLabel = when (stream.kind) {
        StreamKind.BUDGET, StreamKind.CATEGORY -> R.string.cashflow_show_transactions
        StreamKind.SOURCE -> R.string.cashflow_open_account
        StreamKind.PLANNED -> R.string.cashflow_open_subscriptions
        StreamKind.LEFT -> R.string.cashflow_open_budgets
        else -> null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ColorDot(color = looks.colorOf(stream.key))
            Spacer(Modifier.width(10.dp))
            Text(
                text = looks.nameOf(stream.key),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            MoneyText(amount = stream.amount, currency = data.currency, style = MaterialTheme.typography.amountListItem)
        }
        if (data.income.signum() > 0) {
            Text(
                text = stringResource(R.string.cashflow_share_of_income, formatShare(shareOf(stream.amount, data.income))),
                style = MaterialTheme.typography.bodySmall.tabular,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 22.dp, top = 2.dp),
            )
        }
        if (supporting != null) {
            Text(
                text = supporting,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 22.dp, top = 2.dp),
            )
        }
        if (action != null && actionLabel != null) {
            TextButton(onClick = action, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(actionLabel))
                Spacer(Modifier.width(6.dp))
                Icon(imageVector = Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun ColorDot(color: Color, size: Dp = 12.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
            .clearAndSetSemantics { },
    )
}

/** Incomplete data, other currencies and the planned/budget overlap. */
private fun LazyListScope.notes(data: CashFlowData) {
    if (data.incomplete) {
        item(key = "incomplete", contentType = "note") {
            InfoBanner(
                text = stringResource(R.string.cashflow_incomplete),
                tone = BannerTone.Warning,
                modifier = Modifier
                    .animateItem()
                    .padding(top = 12.dp),
            )
        }
    }
    if (data.planned.signum() > 0 && data.left.signum() > 0) {
        item(key = "overlap", contentType = "note") {
            NoteLine(text = stringResource(R.string.cashflow_planned_overlap_note), modifier = Modifier.animateItem())
        }
    }
    if (data.omittedCurrencies.isNotEmpty()) {
        item(key = "currencies", contentType = "note") {
            NoteLine(
                text = stringResource(R.string.insights_other_currencies, data.currency.shortLabel()),
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun NoteLine(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, start = 4.dp, end = 4.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The breakdown under the chart (also what screen readers use): sources, outflows, spent by budget/category, planned. */
private fun LazyListScope.breakdownSections(
    data: CashFlowData,
    looks: RiverLooks,
    breakdown: CashFlowBreakdown,
    open: OpenTarget,
    onSelect: (String) -> Unit,
) {
    section("sources", R.string.cashflow_section_sources, data.sources, data, looks, open, onSelect)
    section("outflows", R.string.cashflow_section_outflows, data.outflows, data, looks, open, onSelect)
    when (breakdown) {
        CashFlowBreakdown.SUMMARY -> Unit
        CashFlowBreakdown.BUDGETS -> data.byBudget?.let {
            section("budgets", R.string.cashflow_section_by_budget, it, data, looks, open, onSelect)
        }
        CashFlowBreakdown.CATEGORIES -> data.byCategory?.let {
            section("categories", R.string.cashflow_section_by_category, it, data, looks, open, onSelect)
        }
    }
    if (data.plannedPayments.isNotEmpty()) {
        item(key = "planned-header", contentType = "header") {
            SectionTitle(text = stringResource(R.string.cashflow_section_planned), modifier = Modifier.animateItem())
        }
        data.plannedPayments.forEachIndexed { index, payment ->
            item(key = "planned-${payment.subscriptionId}", contentType = "planned") {
                PlannedRow(
                    payment = payment,
                    currency = data.currency,
                    shape = groupedShape(index, data.plannedPayments.size),
                    onClick = open.actions.onOpenSubscriptions,
                    modifier = Modifier
                        .animateItem()
                        .padding(top = if (index == 0) 0.dp else GroupGap),
                )
            }
        }
    }
}

private fun LazyListScope.section(
    id: String,
    title: Int,
    streams: List<CashFlowStream>,
    data: CashFlowData,
    looks: RiverLooks,
    open: OpenTarget,
    onSelect: (String) -> Unit,
) {
    if (streams.isEmpty()) return
    item(key = "$id-header", contentType = "header") {
        SectionTitle(text = stringResource(title), modifier = Modifier.animateItem())
    }
    // Folded rows are listed right after their "Ostatní" row, indented.
    val rows = streams.flatMap { stream -> listOf(stream to false) + stream.members.map { it to true } }
    rows.forEachIndexed { index, (stream, member) ->
        item(key = "$id-${stream.key}", contentType = "row") {
            StreamRow(
                stream = stream,
                data = data,
                looks = looks,
                indented = member,
                shape = groupedShape(index, rows.size),
                onClick = open.actionFor(stream) ?: { onSelect(stream.key) },
                modifier = Modifier
                    .animateItem()
                    .padding(top = if (index == 0) 0.dp else GroupGap),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 24.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

/** One stream: colour dot, name, amount and its share of the income as a bar. */
@Composable
private fun StreamRow(
    stream: CashFlowStream,
    data: CashFlowData,
    looks: RiverLooks,
    indented: Boolean,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val share = shareOf(stream.amount, data.total)
    Surface(modifier = modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(start = if (indented) 40.dp else 16.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ColorDot(color = looks.colorOf(stream.key), size = if (indented) 8.dp else 12.dp)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = looks.nameOf(stream.key),
                        style = if (indented) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    MoneyText(amount = stream.amount, currency = data.currency, style = MaterialTheme.typography.amountListItem)
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ShareBar(share = share, color = looks.colorOf(stream.key), modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = formatShare(share),
                        style = MaterialTheme.typography.labelMedium.tabular,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(min = 40.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlannedRow(
    payment: PlannedPayment,
    currency: Currency,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = payment.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = payment.dates.joinToString(", ") { formatDateShort(it) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            MoneyText(amount = payment.amount, currency = currency, style = MaterialTheme.typography.amountListItem)
        }
    }
}

/** Thin rounded bar filled to [share] (0..1) in [color]. */
@Composable
private fun ShareBar(share: Float, color: Color, modifier: Modifier = Modifier) {
    val fraction by animateFloatAsState(targetValue = share.coerceIn(0f, 1f), label = "cashFlowShare")
    Box(
        modifier = modifier
            .height(6.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction)
                .clip(CircleShape)
                .background(color),
        )
    }
}

@Composable
private fun CashFlowSkeleton() {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .clearAndSetSemantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SkeletonBlock(modifier = Modifier.width(140.dp).height(16.dp), progress = progress)
        SkeletonBlock(modifier = Modifier.width(220.dp).height(40.dp), progress = progress)
        Spacer(Modifier.height(8.dp))
        SkeletonBlock(modifier = Modifier.fillMaxWidth().height(40.dp), shape = CircleShape, progress = progress)
        SkeletonBlock(
            modifier = Modifier.fillMaxWidth().height(460.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

private object CashFlowPreviewData {
    val czk = Currency(id = "31", code = "CZK", symbol = "Kč", decimals = 2, name = "Česká koruna")
    val today: LocalDate = LocalDate.of(2026, 12, 12)
    val period: Period = Period.month(YearMonth.of(2026, 12))

    private fun amount(id: String?, name: String, value: String) = NamedAmount(id, name, BigDecimal(value), czk)

    val data = buildCashFlowRiver(
        CashFlowSources(
            period = period,
            primary = czk,
            history = listOf(
                ChartSeries("earned", czk, listOf(ChartPoint(period.start, BigDecimal("54320")))),
                ChartSeries("spent", czk, listOf(ChartPoint(period.start, BigDecimal("31480")))),
            ),
            incomeBySource = listOf(amount("1", "Zaměstnavatel s.r.o.", "51820"), amount("2", "Prodej na Vinted", "2500")),
            expensesByBudget = listOf(
                amount("10", "Jídlo", "7340"),
                amount("11", "Doprava", "2210"),
                amount("12", "Zábava", "2650"),
                amount("13", "Domácnost", "1890"),
                amount(null, "Bez rozpočtu", "17390"),
            ),
            expensesByCategory = listOf(
                amount("20", "Bydlení", "14850"),
                amount("21", "Potraviny", "7340"),
                amount("22", "Doprava", "2210"),
                amount("23", "Restaurace", "2650"),
            ),
            budgets = null,
            subscriptions = emptyList(),
        ),
        today,
    )
}

@Composable
private fun PreviewCashFlow(state: CashFlowUiState, themeMode: ThemeMode) {
    LampyrisTheme(themeMode = themeMode, dynamicColor = false) {
        CashFlowContent(state = state, actions = CashFlowActions(), today = CashFlowPreviewData.today)
    }
}

@Preview(name = "Peněžní tok (tmavé)", showBackground = true, heightDp = 1800)
@Composable
private fun CashFlowDarkPreview() {
    PreviewCashFlow(
        CashFlowUiState(period = CashFlowPreviewData.period, content = LoadState.Success(CashFlowPreviewData.data)),
        ThemeMode.DARK,
    )
}

@Preview(name = "Peněžní tok – souhrn", showBackground = true, heightDp = 1400)
@Composable
private fun CashFlowSummaryPreview() {
    PreviewCashFlow(
        CashFlowUiState(
            period = CashFlowPreviewData.period,
            breakdown = CashFlowBreakdown.SUMMARY,
            content = LoadState.Success(CashFlowPreviewData.data),
        ),
        ThemeMode.LIGHT,
    )
}

@Preview(name = "Peněžní tok – načítání", showBackground = true)
@Composable
private fun CashFlowLoadingPreview() {
    PreviewCashFlow(CashFlowUiState(period = CashFlowPreviewData.period), ThemeMode.LIGHT)
}
