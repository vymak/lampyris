package cz.vymak.lampyris.ui.categories

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.budgets.GroupGap
import cz.vymak.lampyris.ui.budgets.OtherCurrenciesText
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
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.PeriodSelector
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.chartOtherColor
import cz.vymak.lampyris.ui.theme.chartPalette
import cz.vymak.lampyris.ui.theme.tabular
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/**
 * "Kategorie": expenses or income of the period by category as a donut (top 6 + Ostatní) and a full ranking with
 * shares; categories without activity can be shown at the bottom. Tapping a category opens its detail; the FAB
 * creates a new category in a bottom sheet (name, notes, group).
 */
@Composable
fun CategoriesScreen(
    onBack: () -> Unit,
    onOpenCategory: (categoryId: String) -> Unit,
    onOpenWithoutCategory: (direction: CategoryDirection, period: Period) -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: CategoriesViewModel = viewModel { CategoriesViewModel(container.repository, container.management) }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val currentOnOpenCategory by rememberUpdatedState(onOpenCategory)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                when (event) {
                    is CategoriesEvent.Created -> {
                        val result = snackbarHostState.showSnackbar(
                            message = resources.getString(R.string.categories_created, event.category.name),
                            actionLabel = resources.getString(R.string.categories_open),
                            withDismissAction = true,
                            duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) currentOnOpenCategory(event.category.id)
                    }
                    is CategoriesEvent.Updated -> snackbarHostState.showSnackbar(
                        resources.getString(R.string.categories_updated, event.category.name),
                    )
                    CategoriesEvent.Deleted -> Unit
                    is CategoriesEvent.DeleteFailed -> snackbarHostState.showSnackbar(
                        message = errorMessage(resources, event.error),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
            }
        }
    }

    CategoriesContent(
        state = state,
        onBack = onBack,
        onPeriodChange = viewModel::setPeriod,
        onDirectionChange = viewModel::setDirection,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onToggleInactive = viewModel::toggleInactive,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onOpenCategory = { id -> if (id != null) onOpenCategory(id) else onOpenWithoutCategory(state.direction, state.period) },
        snackbarHostState = snackbarHostState,
        fabPadding = 88.dp,
        floatingActionButton = {
            if (state.content is LoadState.Success) {
                ExtendedFloatingActionButton(
                    onClick = viewModel::newCategory,
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.categories_new)) },
                )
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
}

/**
 * Stateless content of [CategoriesScreen]. [floatingActionButton] holds "Nová kategorie"; [fabPadding] is extra space
 * below the list so the FAB does not cover the last row.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesContent(
    state: CategoriesUiState,
    onBack: () -> Unit,
    onPeriodChange: (Period) -> Unit,
    onDirectionChange: (CategoryDirection) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onToggleInactive: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onOpenCategory: (categoryId: String?) -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    topBarActions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    fabPadding: Dp = 0.dp,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    TransientErrorEffect(state.transientError, snackbarHostState, onTransientErrorShown)

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(stringResource(R.string.common_categories)) },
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
                    label = "categoriesContent",
                ) { content ->
                    when (content) {
                        is LoadState.Loading -> CategoriesSkeleton()
                        is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "error") {
                                ErrorState(
                                    error = content.error,
                                    onRetry = onRetry,
                                    modifier = Modifier.fillParentMaxSize(),
                                )
                            }
                        }
                        is LoadState.Success -> CategoriesList(
                            data = content.data,
                            direction = state.direction,
                            showInactive = state.showInactive,
                            dimmed = state.isUpdating,
                            bottomPadding = innerPadding.calculateBottomPadding() + fabPadding,
                            onDirectionChange = onDirectionChange,
                            onToggleInactive = onToggleInactive,
                            onOpenCategory = onOpenCategory,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoriesList(
    data: CategoriesData,
    direction: CategoryDirection,
    showInactive: Boolean,
    dimmed: Boolean,
    bottomPadding: Dp,
    onDirectionChange: (CategoryDirection) -> Unit,
    onToggleInactive: () -> Unit,
    onOpenCategory: (String?) -> Unit,
) {
    val breakdown = remember(data, direction) { categoryBreakdown(data.categories, data.primary, direction, data.without) }
    val palette = chartPalette()
    val otherColor = chartOtherColor()
    val sliceColors = remember(breakdown, palette, otherColor) {
        assignSliceColors(breakdown.slices.map { it.name }, breakdown.slices.map { it.isOther }, palette, otherColor)
    }
    var selected by remember(breakdown) { mutableStateOf<Int?>(null) }
    val alpha by animateFloatAsState(targetValue = if (dimmed) 0.5f else 1f, label = "categoriesDim")

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        if (data.isEmpty) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.Category,
                    title = stringResource(R.string.categories_empty_title),
                    message = stringResource(R.string.categories_empty_message),
                    modifier = Modifier.fillParentMaxSize(),
                )
            }
        } else {
            item(key = "direction", contentType = "direction") {
                DirectionSelector(direction = direction, onDirectionChange = onDirectionChange)
            }
            item(key = "chart", contentType = "chart") {
                if (breakdown.rows.isEmpty()) {
                    EmptyState(
                        icon = Icons.Rounded.DonutLarge,
                        title = stringResource(
                            if (direction == CategoryDirection.EXPENSES) {
                                R.string.categories_no_expenses_title
                            } else {
                                R.string.categories_no_income_title
                            },
                        ),
                        message = stringResource(R.string.categories_no_activity_message),
                        modifier = Modifier.animateItem(),
                    )
                } else {
                    CategoryDonutCard(
                        breakdown = breakdown,
                        colors = sliceColors,
                        selected = selected,
                        onSelect = { selected = it },
                        modifier = Modifier
                            .animateItem()
                            .padding(top = 16.dp),
                    )
                }
            }
            if (breakdown.rows.isNotEmpty()) {
                item(key = "header-rows") {
                    CategorySectionHeader(stringResource(R.string.categories_list_title), Modifier.animateItem())
                }
                itemsIndexed(
                    items = breakdown.rows,
                    key = { _, row -> "row-${row.id}" },
                    contentType = { _, _ -> "row" },
                ) { index, row ->
                    CategoryRankRow(
                        row = row,
                        color = row.sliceIndex?.let { sliceColors.getOrNull(it) } ?: otherColor,
                        shape = groupedShape(index, breakdown.rows.size),
                        onClick = { onOpenCategory(row.id) },
                        modifier = Modifier
                            .animateItem()
                            .padding(top = if (index == 0) 0.dp else GroupGap),
                    )
                }
            }
            if (breakdown.inactive.isNotEmpty()) {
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
                                    stringResource(R.string.categories_hide_inactive)
                                } else {
                                    stringResource(R.string.categories_show_inactive, breakdown.inactive.size)
                                },
                            )
                        }
                    }
                }
                if (showInactive) {
                    item(key = "header-inactive") {
                        CategorySectionHeader(stringResource(R.string.categories_section_inactive), Modifier.animateItem())
                    }
                    itemsIndexed(
                        items = breakdown.inactive,
                        key = { _, row -> "inactive-${row.id}" },
                        contentType = { _, _ -> "inactive" },
                    ) { index, row ->
                        InactiveCategoryRow(
                            row = row,
                            shape = groupedShape(index, breakdown.inactive.size),
                            onClick = { onOpenCategory(row.id) },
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
private fun CategorySectionHeader(title: String, modifier: Modifier = Modifier) {
    SectionHeader(
        title = title,
        modifier = modifier,
        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 4.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DirectionSelector(
    direction: CategoryDirection,
    onDirectionChange: (CategoryDirection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf(
        CategoryDirection.EXPENSES to R.string.common_expenses,
        CategoryDirection.INCOME to R.string.common_income,
    )
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = direction == value,
                onClick = { onDirectionChange(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = { Text(stringResource(label)) },
            )
        }
    }
}

/** Donut of the direction with the total (or the selected slice) in the hole and a selectable legend. */
@Composable
private fun CategoryDonutCard(
    breakdown: CategoryBreakdown,
    colors: List<Color>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val slices = breakdown.slices
    val currency = breakdown.currency
    val otherLabel = otherSliceLabel(slices.filterNot { it.isOther }.map { it.name })
    val donutSlices = remember(slices, colors, otherLabel) {
        slices.mapIndexed { index, slice ->
            DonutSlice(
                label = if (slice.isOther) otherLabel else slice.name,
                value = slice.amount.toDouble(),
                color = colors.getOrElse(index) { Color.Gray },
            )
        }
    }
    val shares = remember(slices) { shareFractions(slices.map { it.amount.toDouble() }) }
    val legend = donutSlices.mapIndexed { index, slice ->
        LegendItem(
            label = slice.label,
            color = slice.color,
            valueText = moneyString(slices[index].amount, currency),
            share = shares.getOrNull(index),
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 24.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DonutChart(
                slices = donutSlices,
                modifier = Modifier.size(200.dp),
                thickness = 26.dp,
                selectedIndex = selected,
                onSliceSelected = onSelect,
                centerContent = { index ->
                    val slice = index?.let { slices.getOrNull(it) }
                    DonutCenter(
                        label = index?.let { donutSlices.getOrNull(it)?.label } ?: stringResource(R.string.common_total),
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
                onItemClick = { index -> onSelect(if (selected == index) null else index) },
            )
        }
    }
}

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

/** A ranked category: avatar in its chart colour, name, amount, a share bar and the share in percent. */
@Composable
private fun CategoryRankRow(
    row: CategoryRow,
    color: Color,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InitialAvatar(name = row.name, color = color)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = row.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    MoneyText(amount = row.amount, currency = row.currency, style = MaterialTheme.typography.amountListItem)
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ShareBar(share = row.share, color = color, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = formatShare(row.share),
                        style = MaterialTheme.typography.labelMedium.tabular,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(min = 40.dp),
                    )
                }
                OtherCurrenciesText(items = row.otherCurrencies, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** A category without activity in the period: dimmed name and a chevron. */
@Composable
private fun InactiveCategoryRow(row: CategoryRow, shape: Shape, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 56.dp)
                .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
                .alpha(0.6f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A neutral tonal fill: the initial stays readable (white on dark, black on light) in both themes.
            InitialAvatar(name = row.name, color = MaterialTheme.colorScheme.secondaryContainer, size = 32.dp)
            Spacer(Modifier.width(16.dp))
            Text(
                text = row.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Round avatar with the first letter of [name] on [color] (decorative, hidden from screen readers). */
@Composable
private fun InitialAvatar(name: String, color: Color, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val textColor = if (color.luminance() > 0.45f) Color.Black.copy(alpha = 0.87f) else Color.White
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Text(text = initial, style = MaterialTheme.typography.titleMedium, color = textColor)
    }
}

/** Thin rounded bar filled to [share] (0..1) in [color]. */
@Composable
private fun ShareBar(share: Float, color: Color, modifier: Modifier = Modifier) {
    val fraction by animateFloatAsState(targetValue = share.coerceIn(0f, 1f), label = "categoryShare")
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
private fun CategoriesSkeleton() {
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
            modifier = Modifier.fillMaxWidth().height(40.dp),
            shape = CircleShape,
            progress = progress,
        )
        Spacer(Modifier.height(16.dp))
        SkeletonBlock(
            modifier = Modifier.fillMaxWidth().height(320.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        Spacer(Modifier.height(44.dp))
        repeat(4) { index ->
            SkeletonBlock(
                modifier = Modifier.fillMaxWidth().height(76.dp),
                shape = groupedShape(index, 4),
                progress = progress,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

internal object CategoryPreviewData {
    val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2, name = "Česká koruna")
    val today: LocalDate = LocalDate.of(2026, 12, 10)
    val period: Period = Period.month(YearMonth.of(2026, 12))

    private fun category(id: String, name: String, spent: String?, earned: String? = null) = Category(
        id = id,
        name = name,
        spent = listOfNotNull(spent?.let { Money(BigDecimal(it), czk) }),
        earned = listOfNotNull(earned?.let { Money(BigDecimal(it), czk) }),
        notes = null,
    )

    val categories: List<Category> = listOf(
        category("1", "Potraviny", "6230.50"),
        category("2", "Bydlení", "14500"),
        category("3", "Restaurace", "2890"),
        category("4", "Doprava", "1640"),
        category("5", "Zábava", "990"),
        category("6", "Zdraví", "450"),
        category("7", "Oblečení", "2199"),
        category("8", "Dárky", "120"),
        category("9", "Mzda", null, earned = "48200"),
        category("10", "Vzdělávání", null),
    )
}

@Preview(name = "Kategorie", showBackground = true, heightDp = 1500)
@Composable
private fun CategoriesContentPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        CategoriesContent(
            state = CategoriesUiState(
                period = CategoryPreviewData.period,
                content = LoadState.Success(CategoriesData(CategoryPreviewData.czk, CategoryPreviewData.categories)),
                showInactive = true,
            ),
            onBack = {},
            onPeriodChange = {},
            onDirectionChange = {},
            onRefresh = {},
            onRetry = {},
            onToggleInactive = {},
            onTransientErrorShown = {},
            onOpenCategory = {},
            today = CategoryPreviewData.today,
        )
    }
}

@Preview(name = "Kategorie – tmavé, příjmy", showBackground = true, heightDp = 900)
@Composable
private fun CategoriesIncomeDarkPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        CategoriesContent(
            state = CategoriesUiState(
                period = CategoryPreviewData.period,
                content = LoadState.Success(CategoriesData(CategoryPreviewData.czk, CategoryPreviewData.categories)),
                direction = CategoryDirection.INCOME,
            ),
            onBack = {},
            onPeriodChange = {},
            onDirectionChange = {},
            onRefresh = {},
            onRetry = {},
            onToggleInactive = {},
            onTransientErrorShown = {},
            onOpenCategory = {},
            today = CategoryPreviewData.today,
        )
    }
}

@Preview(name = "Kategorie – načítání", showBackground = true)
@Composable
private fun CategoriesLoadingPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        CategoriesContent(
            state = CategoriesUiState(period = CategoryPreviewData.period),
            onBack = {},
            onPeriodChange = {},
            onDirectionChange = {},
            onRefresh = {},
            onRetry = {},
            onToggleInactive = {},
            onTransientErrorShown = {},
            onOpenCategory = {},
            today = CategoryPreviewData.today,
        )
    }
}
