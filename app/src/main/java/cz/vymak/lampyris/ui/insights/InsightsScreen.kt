package cz.vymak.lampyris.ui.insights

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.LabelOff
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Storefront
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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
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
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.ui.budgets.GroupGap
import cz.vymak.lampyris.ui.budgets.TransientErrorEffect
import cz.vymak.lampyris.ui.budgets.UpdatingIndicator
import cz.vymak.lampyris.ui.budgets.assignSliceColors
import cz.vymak.lampyris.ui.budgets.compactAmountText
import cz.vymak.lampyris.ui.budgets.formatShare
import cz.vymak.lampyris.ui.budgets.groupedShape
import cz.vymak.lampyris.ui.budgets.kind
import cz.vymak.lampyris.ui.budgets.paddingExceptBottom
import cz.vymak.lampyris.ui.charts.ChartLegend
import cz.vymak.lampyris.ui.charts.DonutChart
import cz.vymak.lampyris.ui.charts.DonutSlice
import cz.vymak.lampyris.ui.charts.LegendItem
import cz.vymak.lampyris.ui.charts.otherSliceLabel
import cz.vymak.lampyris.ui.charts.shareFractions
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.PeriodSelector
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.cardBorder
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.chartOtherColor
import cz.vymak.lampyris.ui.theme.chartPalette
import cz.vymak.lampyris.ui.theme.tabular
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/**
 * "Statistiky": where the money of a period went and came from, by merchant (expense account), by tag or by income
 * source (revenue account). Merchants and income sources are drawn as a donut (top 6 + Ostatní) with a full ranking
 * below; tapping one opens its account. Tags overlap (a transaction with several tags counts under each), so they
 * are ranked with bars only, plus the untagged rest. Only the primary currency is shown; other currencies are named.
 */
@Composable
fun InsightsScreen(onBack: () -> Unit, onOpenAccount: (accountId: String) -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: InsightsViewModel = viewModel { InsightsViewModel(container.extras, container.repository) }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()

    InsightsContent(
        state = state,
        onBack = onBack,
        onPeriodChange = viewModel::setPeriod,
        onModeChange = viewModel::setMode,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onOpenAccount = onOpenAccount,
    )
}

/** Stateless content of [InsightsScreen] (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InsightsContent(
    state: InsightsUiState,
    onBack: () -> Unit,
    onPeriodChange: (Period) -> Unit,
    onModeChange: (InsightsMode) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onOpenAccount: (accountId: String) -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    TransientErrorEffect(state.transientError, snackbarHostState, onTransientErrorShown)

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(stringResource(R.string.insights_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
                onPeriodChange = onPeriodChange,
                modifier = Modifier
                    .widthIn(max = MaxContentWidth)
                    .padding(horizontal = 8.dp),
                today = today,
            )
            ModeSelector(
                mode = state.mode,
                onModeChange = onModeChange,
                modifier = Modifier
                    .widthIn(max = MaxContentWidth)
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
            )
            UpdatingIndicator(visible = state.isUpdating)
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                AnimatedContent(
                    targetState = state.content,
                    modifier = Modifier
                        .widthIn(max = MaxContentWidth)
                        .fillMaxSize(),
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                    // A new mode cross-fades into a fresh list (scrolled to the top); a new period of the same mode
                    // updates the shown list in place.
                    contentKey = { content -> (content as? LoadState.Success)?.data?.mode ?: content.kind },
                    label = "insightsContent",
                ) { content ->
                    when (content) {
                        is LoadState.Loading -> InsightsSkeleton()
                        is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "error") {
                                ErrorState(
                                    error = content.error,
                                    onRetry = onRetry,
                                    modifier = Modifier.fillParentMaxSize(),
                                )
                            }
                        }
                        is LoadState.Success -> InsightsList(
                            breakdown = content.data,
                            dimmed = state.isUpdating,
                            bottomPadding = innerPadding.calculateBottomPadding(),
                            onOpenAccount = onOpenAccount,
                        )
                    }
                }
            }
        }
    }
}

/** The list stops growing on tablets and in landscape; it is centred. */
private val MaxContentWidth = 720.dp

/** "Obchodníci / Štítky / Zdroje příjmů" without check marks, so the three labels keep their room on phones. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeSelector(
    mode: InsightsMode,
    onModeChange: (InsightsMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf(
        InsightsMode.MERCHANTS to R.string.insights_mode_merchants,
        InsightsMode.TAGS to R.string.insights_mode_tags,
        InsightsMode.INCOME to R.string.insights_mode_income,
    )
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = mode == value,
                onClick = { onModeChange(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
                label = {
                    // One line: a wrapped label makes its segment taller than the others and breaks the row.
                    Text(
                        text = stringResource(label),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                },
            )
        }
    }
}

@Composable
private fun InsightsList(
    breakdown: InsightsBreakdown,
    dimmed: Boolean,
    bottomPadding: Dp,
    onOpenAccount: (String) -> Unit,
) {
    val alpha by animateFloatAsState(targetValue = if (dimmed) 0.5f else 1f, label = "insightsDim")
    val sliceColors = rememberSliceColors(breakdown)
    val otherColor = chartOtherColor()
    val scheme = MaterialTheme.colorScheme
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        val currency = breakdown.currency
        if (breakdown.isEmpty || currency == null) {
            item(key = "empty-${breakdown.mode}") {
                InsightsEmptyState(mode = breakdown.mode, modifier = Modifier.fillParentMaxSize())
            }
        } else if (breakdown.mode == InsightsMode.TAGS) {
            tagItems(
                breakdown = breakdown,
                currency = currency,
                tagAvatar = AvatarColors(scheme.secondaryContainer, scheme.onSecondaryContainer),
                untaggedAvatar = AvatarColors(scheme.surfaceContainerHighest, scheme.onSurfaceVariant),
                barColor = scheme.primary,
                untaggedBarColor = otherColor,
            )
        } else {
            rankingItems(breakdown, currency, sliceColors, otherColor, onOpenAccount)
        }
        if (breakdown.omittedCurrencies.isNotEmpty() && currency != null && !breakdown.isEmpty) {
            item(key = "other-currencies") {
                OtherCurrenciesNote(currencyCode = currency.code.ifBlank { currency.symbol }, modifier = Modifier.animateItem())
            }
        }
    }
}

@Composable
private fun InsightsEmptyState(mode: InsightsMode, modifier: Modifier = Modifier) {
    val (icon, title, message) = when (mode) {
        InsightsMode.MERCHANTS -> Triple(
            Icons.Rounded.Storefront,
            R.string.insights_empty_expenses_title,
            R.string.insights_empty_expenses_message,
        )
        InsightsMode.TAGS -> Triple(
            Icons.Rounded.Sell,
            R.string.insights_empty_expenses_title,
            R.string.insights_empty_expenses_message,
        )
        InsightsMode.INCOME -> Triple(
            Icons.Rounded.Payments,
            R.string.insights_empty_income_title,
            R.string.insights_empty_income_message,
        )
    }
    EmptyState(icon = icon, title = stringResource(title), message = stringResource(message), modifier = modifier)
}

/** Merchants or income sources: donut card, then every row with its share; rows of an account open it. */
private fun LazyListScope.rankingItems(
    breakdown: InsightsBreakdown,
    currency: Currency,
    sliceColors: List<Color>,
    otherColor: Color,
    onOpenAccount: (String) -> Unit,
) {
    item(key = "chart-${breakdown.mode}", contentType = "chart") {
        RankingDonutCard(
            breakdown = breakdown,
            currency = currency,
            colors = sliceColors,
            modifier = Modifier.animateItem(),
        )
    }
    item(key = "header-${breakdown.mode}", contentType = "header") {
        val count = breakdown.rows.size
        RowsHeader(
            title = stringResource(
                if (breakdown.mode == InsightsMode.INCOME) R.string.insights_list_income else R.string.insights_list_merchants,
            ),
            count = if (breakdown.mode == InsightsMode.INCOME) {
                pluralStringResource(R.plurals.insights_sources_count, count, count)
            } else {
                pluralStringResource(R.plurals.insights_merchants_count, count, count)
            },
            modifier = Modifier.animateItem(),
        )
    }
    itemsIndexed(
        items = breakdown.rows,
        key = { index, row -> "row-${breakdown.mode}-${row.id ?: "n$index"}" },
        contentType = { _, _ -> "row" },
    ) { index, row ->
        val color = row.sliceIndex?.let { sliceColors.getOrNull(it) } ?: otherColor
        InsightRankRow(
            row = row,
            currency = currency,
            avatar = { RowAvatar(row = row, colors = AvatarColors.on(color)) },
            barColor = color,
            showShare = true,
            shape = groupedShape(index, breakdown.rows.size),
            onClick = if (row.opensAccount(breakdown.mode)) ({ row.id?.let(onOpenAccount) }) else null,
            modifier = Modifier
                .animateItem()
                .padding(top = if (index == 0) 0.dp else GroupGap),
        )
    }
}

/** Tags: an overlap note, every tag with a bar relative to the largest one, then the untagged rest. */
private fun LazyListScope.tagItems(
    breakdown: InsightsBreakdown,
    currency: Currency,
    tagAvatar: AvatarColors,
    untaggedAvatar: AvatarColors,
    barColor: Color,
    untaggedBarColor: Color,
) {
    item(key = "tags-note", contentType = "note") {
        InfoBanner(
            text = stringResource(R.string.insights_tags_overlap),
            modifier = Modifier
                .animateItem()
                .padding(top = 8.dp),
        )
    }
    item(key = "header-tags", contentType = "header") {
        val count = breakdown.rows.size
        RowsHeader(
            title = stringResource(R.string.insights_list_tags),
            count = if (count > 0) pluralStringResource(R.plurals.insights_tags_count, count, count) else null,
            modifier = Modifier.animateItem(),
        )
    }
    if (breakdown.rows.isEmpty()) {
        item(key = "no-tags", contentType = "message") {
            Text(
                text = stringResource(R.string.insights_no_tags_used),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .animateItem()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
    }
    itemsIndexed(
        items = breakdown.rows,
        key = { index, row -> "tag-${row.id ?: "n$index"}" },
        contentType = { _, _ -> "row" },
    ) { index, row ->
        InsightRankRow(
            row = row,
            currency = currency,
            avatar = { RowAvatar(row = row, colors = tagAvatar, icon = Icons.Rounded.Sell) },
            barColor = barColor,
            showShare = false,
            shape = groupedShape(index, breakdown.rows.size),
            onClick = null,
            modifier = Modifier
                .animateItem()
                .padding(top = if (index == 0) 0.dp else GroupGap),
        )
    }
    val untagged = breakdown.untagged
    if (untagged != null) {
        item(key = "untagged", contentType = "row") {
            InsightRankRow(
                row = untagged,
                currency = currency,
                avatar = { RowAvatar(row = untagged, colors = untaggedAvatar, icon = Icons.AutoMirrored.Rounded.LabelOff) },
                barColor = untaggedBarColor,
                showShare = false,
                shape = groupedShape(0, 1),
                onClick = null,
                modifier = Modifier
                    .animateItem()
                    .padding(top = 16.dp),
            )
        }
    }
}

/** Slice colours: a stable palette slot per name (as on the category screens), "Ostatní" in the neutral slate. */
@Composable
private fun rememberSliceColors(breakdown: InsightsBreakdown): List<Color> {
    val palette = chartPalette()
    val otherColor = chartOtherColor()
    return remember(breakdown, palette, otherColor) {
        assignSliceColors(breakdown.slices.map { it.name }, breakdown.slices.map { it.isOther }, palette, otherColor)
    }
}

/** The name a row or slice is shown with: the cash account and the untagged rest get Czech labels. */
@Composable
private fun displayName(name: String, kind: InsightRowKind): String = when (kind) {
    InsightRowKind.CASH -> stringResource(R.string.insights_cash_account)
    InsightRowKind.UNTAGGED -> stringResource(R.string.insights_untagged)
    InsightRowKind.NORMAL -> name.ifBlank { stringResource(R.string.common_unknown) }
}

/** Donut of merchants or income sources with the total (or the selected slice) in the hole and a selectable legend. */
@Composable
private fun RankingDonutCard(
    breakdown: InsightsBreakdown,
    currency: Currency,
    colors: List<Color>,
    modifier: Modifier = Modifier,
) {
    val slices = breakdown.slices
    val realLabels = slices.filterNot { it.isOther }.map { displayName(it.name, it.kind) }
    val otherLabel = otherSliceLabel(realLabels)
    val labels = slices.map { if (it.isOther) otherLabel else displayName(it.name, it.kind) }
    val donutSlices = remember(slices, colors, labels) {
        slices.mapIndexed { index, slice ->
            DonutSlice(label = labels[index], value = slice.amount.toDouble(), color = colors.getOrElse(index) { Color.Gray })
        }
    }
    val shares = remember(slices) { shareFractions(slices.map { it.amount.toDouble() }) }
    var selected by remember(breakdown) { mutableStateOf<Int?>(null) }
    val legend = donutSlices.mapIndexed { index, slice ->
        LegendItem(
            label = slice.label,
            color = slice.color,
            valueText = moneyString(slices[index].amount, currency),
            share = shares.getOrNull(index),
        )
    }
    val totalLabel = stringResource(
        if (breakdown.mode == InsightsMode.INCOME) R.string.common_earned else R.string.common_spent,
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder(),
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 24.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DonutChart(
                slices = donutSlices,
                modifier = Modifier.size(DonutSize),
                thickness = 26.dp,
                selectedIndex = selected,
                onSliceSelected = { selected = it },
                centerContent = { index ->
                    val slice = index?.let { slices.getOrNull(it) }
                    DonutCenter(
                        label = index?.let { donutSlices.getOrNull(it)?.label } ?: totalLabel,
                        amount = slice?.amount ?: breakdown.total,
                        currency = currency,
                        share = index?.let { shares.getOrNull(it) },
                    )
                },
            )
            Spacer(Modifier.height(20.dp))
            ChartLegend(
                items = legend,
                modifier = Modifier.fillMaxWidth(),
                selectedIndex = selected,
                onItemClick = { index -> selected = if (selected == index) null else index },
            )
        }
    }
}

private val DonutSize = 200.dp

@Composable
private fun DonutCenter(label: String, amount: BigDecimal, currency: Currency, share: Float?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        if (amount.abs() >= COMPACT_FROM) {
            Text(
                text = compactAmountText(amount, currency),
                style = MaterialTheme.typography.amountListItem,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        } else {
            MoneyText(
                amount = amount,
                currency = currency,
                style = MaterialTheme.typography.amountListItem,
                textAlign = TextAlign.Center,
            )
        }
        if (share != null) {
            Text(
                text = formatShare(share),
                style = MaterialTheme.typography.labelMedium.tabular,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Amounts from this size on are shown compactly in the donut hole ("125 tis. Kč"). */
private val COMPACT_FROM = BigDecimal(100_000)

/** Title of the ranking and the number of its rows. */
@Composable
private fun RowsHeader(title: String, count: String?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 24.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        if (count != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = count,
                style = MaterialTheme.typography.labelMedium.tabular,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/**
 * A ranked row: avatar, name, amount and a bar (the share of the total for merchants and income, relative to the
 * largest tag for tags) with the share in percent when [showShare]. Clickable only with [onClick].
 */
@Composable
private fun InsightRankRow(
    row: InsightRow,
    currency: Currency,
    avatar: @Composable () -> Unit,
    barColor: Color,
    showShare: Boolean,
    shape: Shape,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val name = displayName(row.name, row.kind)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        val interaction = if (onClick != null) {
            Modifier.clickable(onClickLabel = stringResource(R.string.insights_open_account), onClick = onClick)
        } else {
            Modifier.semantics(mergeDescendants = true) {}
        }
        Row(
            modifier = interaction.padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            avatar()
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    MoneyText(amount = row.amount, currency = currency, style = MaterialTheme.typography.amountListItem)
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ShareBar(share = row.share, color = barColor, modifier = Modifier.weight(1f))
                    if (showShare) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = formatShare(row.share),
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
}

/** Fill and content colour of a row avatar. */
private class AvatarColors(val container: Color, val content: Color) {
    companion object {
        /** A chart colour with a readable initial or icon on it (black on light colours, white on dark ones). */
        fun on(color: Color): AvatarColors =
            AvatarColors(color, if (color.luminance() > 0.45f) Color.Black.copy(alpha = 0.87f) else Color.White)
    }
}

/**
 * Leading avatar of a row (decorative, hidden from screen readers): [icon] when given, a wallet for the cash
 * account, else the first letter of the name.
 */
@Composable
private fun RowAvatar(row: InsightRow, colors: AvatarColors, icon: ImageVector? = null, size: Dp = 40.dp) {
    val shownIcon = icon ?: if (row.kind == InsightRowKind.CASH) Icons.Rounded.Payments else null
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.container)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        if (shownIcon != null) {
            Icon(imageVector = shownIcon, contentDescription = null, tint = colors.content, modifier = Modifier.size(20.dp))
        } else {
            val initial = row.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            Text(text = initial, style = MaterialTheme.typography.titleMedium, color = colors.content)
        }
    }
}

/** Thin rounded bar filled to [share] (0..1) in [color]. */
@Composable
private fun ShareBar(share: Float, color: Color, modifier: Modifier = Modifier) {
    val fraction by animateFloatAsState(targetValue = share.coerceIn(0f, 1f), label = "insightShare")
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

/** "Jen v CZK; další měny vynechány": amounts in other currencies are never added to the shown ones. */
@Composable
private fun OtherCurrenciesNote(currencyCode: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.insights_other_currencies, currencyCode),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InsightsSkeleton() {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(GroupGap),
    ) {
        SkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        Spacer(Modifier.height(56.dp))
        repeat(4) { index ->
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp),
                shape = groupedShape(index, 4),
                progress = progress,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

private object InsightsPreviewData {
    val czk = Currency(id = "31", code = "CZK", symbol = "Kč", decimals = 2, name = "Česká koruna")
    val eur = Currency(id = "1", code = "EUR", symbol = "€", decimals = 2, name = "Euro")
    val today: LocalDate = LocalDate.of(2026, 12, 10)
    val period: Period = Period.month(YearMonth.of(2026, 12))

    private fun amount(id: String?, name: String, value: String, currency: Currency = czk) =
        NamedAmount(id = id, name = name, amount = BigDecimal(value), currency = currency)

    val merchants = insightsBreakdown(
        InsightsMode.MERCHANTS,
        listOf(
            amount("101", "Albert", "6230.50"),
            amount("102", "Bytové družstvo", "14500"),
            amount("103", "Cash account", "3200"),
            amount("104", "Lidl", "2890"),
            amount("105", "České dráhy", "1640"),
            amount("106", "Kino Lucerna", "990"),
            amount("107", "Lékárna", "450"),
            amount("108", "Zara", "2199"),
            amount("109", "Knihkupectví", "120"),
            amount("110", "Booking.com", "85.40", eur),
        ),
        czk,
    )

    val tags = insightsBreakdown(
        InsightsMode.TAGS,
        listOf(
            amount("1", "dovolená", "12400"),
            amount("2", "děti", "5300"),
            amount("3", "práce", "1890"),
            amount(null, "Bez štítku", "21300"),
        ),
        czk,
    )
}

@Composable
private fun PreviewInsights(state: InsightsUiState, themeMode: ThemeMode) {
    LampyrisTheme(themeMode = themeMode, dynamicColor = false) {
        InsightsContent(
            state = state,
            onBack = {},
            onPeriodChange = {},
            onModeChange = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onOpenAccount = {},
            today = InsightsPreviewData.today,
        )
    }
}

@Preview(name = "Statistiky – obchodníci", showBackground = true, heightDp = 1600)
@Composable
private fun InsightsMerchantsPreview() {
    PreviewInsights(
        InsightsUiState(period = InsightsPreviewData.period, content = LoadState.Success(InsightsPreviewData.merchants)),
        ThemeMode.LIGHT,
    )
}

@Preview(name = "Statistiky – štítky (tmavé)", showBackground = true, heightDp = 900)
@Composable
private fun InsightsTagsDarkPreview() {
    PreviewInsights(
        InsightsUiState(
            period = InsightsPreviewData.period,
            mode = InsightsMode.TAGS,
            content = LoadState.Success(InsightsPreviewData.tags),
        ),
        ThemeMode.DARK,
    )
}

@Preview(name = "Statistiky – načítání", showBackground = true)
@Composable
private fun InsightsLoadingPreview() {
    PreviewInsights(InsightsUiState(period = InsightsPreviewData.period), ThemeMode.LIGHT)
}
