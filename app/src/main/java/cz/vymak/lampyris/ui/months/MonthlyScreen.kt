package cz.vymak.lampyris.ui.months

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.billing.PlusAccess
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.export.CSV_MIME_TYPE
import cz.vymak.lampyris.ui.export.ContentUriSaveTarget
import cz.vymak.lampyris.ui.export.ExportSaveException
import cz.vymak.lampyris.ui.export.exportDirectory
import cz.vymak.lampyris.ui.export.exportErrorText
import cz.vymak.lampyris.ui.export.exportShareIntent
import cz.vymak.lampyris.ui.export.saveErrorText
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.formatMonthShort
import cz.vymak.lampyris.ui.format.formatMonthYear
import cz.vymak.lampyris.ui.format.formatNumber
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.insights.label
import cz.vymak.lampyris.ui.plus.LocalPlusExample
import cz.vymak.lampyris.ui.plus.PlusOfferCard
import cz.vymak.lampyris.ui.plus.PlusOffers
import cz.vymak.lampyris.ui.plus.plusNote
import cz.vymak.lampyris.ui.plus.plusSource
import cz.vymak.lampyris.ui.plus.rememberPlusAccess
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabularNumbers
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth

/**
 * "Měsíční srovnání": categories, budgets, merchants or tags in rows, months in columns, with the average and the sum,
 * or with the change against the same month a year ago. Months above a row's average are tinted, so a big row does not
 * hide a small one that doubled. The names stay in place while the months scroll sideways. A tapped amount shows its
 * exact value and leads to its transactions ([onOpenTransactions]).
 */
@Composable
fun MonthlyScreen(
    onBack: () -> Unit,
    onOpenTransactions: (rows: MonthlyRows, row: MonthlyRow, period: Period) -> Unit,
    offers: PlusOffers,
) {
    val container = LocalAppContainer.current
    val source = plusSource()
    val example = LocalPlusExample.current != null
    val context = LocalContext.current
    val resources = LocalResources.current
    val wide = LocalConfiguration.current.smallestScreenWidthDp >= WIDE_SCREEN_DP
    val viewModel: MonthlyViewModel = viewModel {
        MonthlyViewModel(
            repository = source.repository,
            extras = source.extras,
            savedState = createSavedStateHandle(),
            csvDir = exportDirectory(container.appContext),
            defaultCount = if (wide) COUNTS[1] else COUNTS[0],
            plus = source.open,
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    LifecycleStartEffect(viewModel) {
        viewModel.onShown()
        onStopOrDispose { }
    }
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Remembered, because the picker's result may come after process death.
    var savingPath by rememberSaveable { mutableStateOf<String?>(null) }
    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(CSV_MIME_TYPE)) { uri ->
        val path = savingPath
        savingPath = null
        if (uri != null && path != null) {
            viewModel.saveCsv(File(path), ContentUriSaveTarget(container.appContext.contentResolver, uri))
        }
    }
    LaunchedEffect(state.csv) {
        val csv = state.csv ?: return@LaunchedEffect
        val noApp = try {
            when (csv.action) {
                CsvAction.SAVE -> {
                    savingPath = csv.file.absolutePath
                    createDocument.launch(csv.file.name)
                }
                CsvAction.SHARE -> context.startActivity(
                    exportShareIntent(
                        context = context,
                        file = csv.file,
                        mimeType = CSV_MIME_TYPE,
                        subject = resources.getString(R.string.months_title),
                        chooserTitle = resources.getString(R.string.export_share_chooser),
                    ),
                )
            }
            false
        } catch (e: ActivityNotFoundException) {
            savingPath = null
            true
        }
        viewModel.onCsvHandled(csv.action, noApp)
    }

    MonthlyContent(
        state = state,
        actions = MonthlyActions(
            onRows = viewModel::setRows,
            onView = viewModel::setView,
            onCount = viewModel::setCount,
            onMove = viewModel::move,
            onSelect = viewModel::select,
            onShowAll = viewModel::showAllRows,
            onRetry = viewModel::retry,
            onRetryBefore = viewModel::retryBefore,
            onRefresh = viewModel::refresh,
            // Invented figures must not leave as somebody's own.
            onCsv = if (example) null else viewModel::makeCsv,
            onNoticeShown = viewModel::onNoticeShown,
        ),
        onBack = onBack,
        // The rows of an example are not among the user's records.
        onOpenTransactions = onOpenTransactions.takeUnless { example },
        access = rememberPlusAccess(),
        offers = offers,
    )
}

internal class MonthlyActions(
    val onRows: (MonthlyRows) -> Unit = {},
    val onView: (MonthlyView) -> Unit = {},
    val onCount: (Int) -> Unit = {},
    val onMove: (Int) -> Unit = {},
    val onSelect: (MonthlyCell?) -> Unit = {},
    val onShowAll: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRetryBefore: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    /** Null in an example. */
    val onCsv: ((CsvAction) -> Unit)? = {},
    val onNoticeShown: () -> Unit = {},
)

/** Stateless content of [MonthlyScreen] (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MonthlyContent(
    state: MonthlyUiState,
    actions: MonthlyActions,
    onBack: () -> Unit,
    onOpenTransactions: ((MonthlyRows, MonthlyRow, Period) -> Unit)?,
    access: PlusAccess?,
    offers: PlusOffers,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val notice = state.notice?.let { noticeText(it) }
    LaunchedEffect(state.notice) {
        if (notice != null) {
            snackbarHostState.showSnackbar(notice)
            actions.onNoticeShown()
        }
    }
    val data = state.content.dataOrNull
    val table = state.table
    val width = if (data != null && table != null) columnWidth(data, table, state.view) else 0.dp
    // Its row may be gone (its last transaction was deleted).
    val cell = state.cell?.takeIf { cell -> table?.rows?.any { it.key == cell.key } == true && data?.months?.any { it.month == cell.month } == true }
    BackHandler(enabled = cell != null) { actions.onSelect(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.months_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    if (state.plus && actions.onCsv != null) CsvMenu(enabled = table?.isEmpty == false && !state.updating, onCsv = actions.onCsv)
                },
            )
        },
        bottomBar = {
            if (data != null && table != null && cell != null) {
                CellBar(data, table, cell, state.plus, state.beforeError, actions, onOpenTransactions)
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val direction = LocalLayoutDirection.current
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = actions.onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
            contentAlignment = Alignment.TopCenter,
        ) {
            // Another number of months starts with the newest ones in view; three fit (nearly) whole.
            val scroll = key(data?.months?.size) {
                rememberScrollState(if ((data?.months?.size ?: 0) > COUNTS[0]) Int.MAX_VALUE else 0)
            }
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 1040.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(direction) + 16.dp,
                    end = innerPadding.calculateEndPadding(direction) + 16.dp,
                    top = 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 24.dp,
                ),
            ) {
                plusNote(access, Modifier.padding(bottom = 12.dp))
                item(key = "controls") { if (state.plus) Controls(state, actions) else FreeRange(state) }
                when (val content = state.content) {
                    LoadState.Loading -> item(key = "loading") { SkeletonList(rows = 8) }
                    is LoadState.Error -> item(key = "error") { ErrorState(error = content.error, onRetry = actions.onRetry) }
                    is LoadState.Success -> if (table == null || table.isEmpty) {
                        item(key = "empty") {
                            EmptyState(
                                icon = Icons.Rounded.BarChart,
                                title = stringResource(R.string.insights_empty_expenses_title),
                                message = stringResource(R.string.insights_empty_expenses_message),
                            )
                        }
                    } else {
                        item(key = "messages") { Messages(state, content.data, table, actions) }
                        tableItems(state, content.data, table, width, scroll, actions)
                        item(key = "legend") { Legend(state, content.data, table) }
                        if (!state.plus) {
                            item(key = "plus") {
                                PlusOfferCard(
                                    title = stringResource(
                                        if (state.hasEarlier) R.string.plus_offer_monthly_title else R.string.plus_offer_monthly_rows_title,
                                    ),
                                    text = listOfNotNull(
                                        stringResource(R.string.plus_offer_monthly_earlier).takeIf { state.hasEarlier },
                                        stringResource(R.string.plus_offer_monthly),
                                    ).joinToString(" "),
                                    offers = offers,
                                    modifier = Modifier.padding(top = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- Above the table ----

@Composable
private fun CsvMenu(enabled: Boolean, onCsv: (CsvAction) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(Icons.Rounded.FileDownload, contentDescription = stringResource(R.string.months_csv))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf(CsvAction.SAVE to R.string.export_save, CsvAction.SHARE to R.string.export_share).forEach { (action, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        expanded = false
                        onCsv(action)
                    },
                )
            }
        }
    }
}

@Composable
private fun Controls(state: MonthlyUiState, actions: MonthlyActions) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MonthlyRows.entries.forEach { rows ->
                FilterChip(
                    selected = state.rows == rows,
                    onClick = { actions.onRows(rows) },
                    label = { Text(stringResource(rows.labelRes)) },
                )
            }
        }
        Segments(
            options = listOf(
                MonthlyView.AMOUNTS to R.string.months_view_amounts,
                MonthlyView.YEAR_ON_YEAR to R.string.months_view_yoy,
            ),
            selected = state.view,
            onSelect = actions.onView,
        )
        Segments(
            options = COUNTS.zip(listOf(R.string.months_count_3, R.string.months_count_6, R.string.months_count_12)),
            selected = state.count,
            onSelect = actions.onCount,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { actions.onMove(-1) }) {
                Icon(Icons.Rounded.ChevronLeft, contentDescription = stringResource(R.string.common_period_previous))
            }
            Text(
                text = rangeText(state),
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            IconButton(onClick = { actions.onMove(1) }, enabled = !state.atEnd) {
                Icon(Icons.Rounded.ChevronRight, contentDescription = stringResource(R.string.common_period_next))
            }
        }
    }
}

private fun rangeText(state: MonthlyUiState): String =
    "${formatMonthShort(state.months.first().month, withYear = true)} – " + formatMonthShort(state.months.last().month, withYear = true)

/** Without Lampyris Plus there is nothing to choose: only which months these are. */
@Composable
private fun FreeRange(state: MonthlyUiState) {
    Text(
        text = rangeText(state),
        style = MaterialTheme.typography.titleSmall,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Segments(options: List<Pair<T, Int>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = selected == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
                label = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun Messages(state: MonthlyUiState, data: MonthlyData, table: MonthlyTable, actions: MonthlyActions) {
    val comparing = state.view == MonthlyView.YEAR_ON_YEAR
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        if (comparing && state.beforeError != null) {
            InfoBanner(
                text = errorMessage(state.beforeError),
                tone = BannerTone.Error,
                action = { TextButton(onClick = actions.onRetryBefore) { Text(stringResource(R.string.common_retry)) } },
            )
        }
        if (comparing && table.comparable?.none { it } == true) InfoBanner(text = stringResource(R.string.months_no_year_ago))
        if (data.rows == MonthlyRows.TAGS) InfoBanner(text = stringResource(R.string.insights_tags_overlap))
        Text(
            text = if (comparing) {
                stringResource(R.string.months_caption_yoy)
            } else {
                stringResource(R.string.months_caption, currencySymbol(data.primary))
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---- The table ----

/** One cell ready to draw; [cell] null = nothing to look at behind it. */
private class CellText(
    val text: String,
    val tint: Tint? = null,
    val cell: MonthlyCell? = null,
    /** The column, read out before the amount; null in the headings. */
    val column: String? = null,
)

/** A line of the table ready to draw. */
private class TableLine(
    val key: String,
    val name: String,
    val cells: List<CellText>,
    /** Income, expenses and what is left. */
    val summary: Boolean = false,
    val onClick: (() -> Unit)? = null,
)

private fun LazyListScope.tableItems(
    state: MonthlyUiState,
    data: MonthlyData,
    table: MonthlyTable,
    width: Dp,
    scroll: ScrollState,
    actions: MonthlyActions,
) {
    val amounts = state.view == MonthlyView.AMOUNTS
    // A row that only cost something a year ago belongs to the comparison.
    val rows = if (amounts) table.rows.filter { it.values.total().signum() > 0 } else table.rows
    val (shown, rest) = foldRows(rows, if (state.allRows) rows.size else MAX_ROWS)

    item(key = "header") {
        val sums = if (amounts) listOf(R.string.months_average, R.string.common_total) else listOf(R.string.common_period)
        val header = monthLabels(data).map { CellText(it) } + sums.map { CellText(stringResource(it)) }
        TableRow(
            line = TableLine("header", stringResource(data.rows.labelRes), header, summary = true),
            width = width,
            scroll = scroll,
            dimmed = state.updating,
            selected = null,
            onSelect = {},
        )
        HorizontalDivider()
    }
    items(shown, key = { "row-${it.key}" }) { row ->
        val name = rowName(row, data.rows, data.primary)
        val cells = cells(state.view, data, table, row.values, row.before, moreIsBetter = false, key = row.key)
        TableRow(TableLine(row.key, name, cells), width, scroll, state.updating, state.cell, actions.onSelect)
    }
    if (rest != null) {
        item(key = "rest") {
            val cells = cells(state.view, data, table, rest.values, rest.before, moreIsBetter = false)
            val line = TableLine("rest", pluralStringResource(R.plurals.months_rest, rest.count, rest.count), cells, onClick = actions.onShowAll)
            TableRow(line, width, scroll, state.updating, null, {})
        }
    }
    item(key = "sums") {
        Column {
            HorizontalDivider()
            val lines = buildList {
                add(Triple(R.string.months_expenses, table.expenses to table.expensesBefore, false))
                add(Triple(R.string.months_income, table.income to table.incomeBefore, true))
                if (amounts) add(Triple(R.string.months_left, table.left to null, true))
            }
            lines.forEach { (label, values, moreIsBetter) ->
                val cells = cells(state.view, data, table, values.first, values.second, moreIsBetter)
                val line = TableLine("sum-$label", stringResource(label), cells, summary = true)
                TableRow(line, width, scroll, state.updating, null, {})
            }
        }
    }
}

/**
 * The cells of a row: its amounts with the average and the sum, or the changes with the one of the whole range. [key]:
 * the row can be opened, and its months above the average are tinted.
 */
@Composable
private fun cells(
    view: MonthlyView,
    data: MonthlyData,
    table: MonthlyTable,
    values: List<BigDecimal>,
    before: List<BigDecimal>?,
    moreIsBetter: Boolean,
    key: String? = null,
): List<CellText> {
    val hidden = LocalHideAmounts.current
    fun amount(value: BigDecimal): String = if (hidden) HIDDEN else amountText(value)
    val average = averageOf(values, table.counted)
    val comparable = table.comparable
    if (view == MonthlyView.AMOUNTS) {
        return values.mapIndexed { i, value ->
            CellText(
                text = amount(value),
                tint = if (key != null && table.counted[i]) averageTint(value, average) else null,
                cell = key?.takeIf { value.signum() > 0 }?.let { MonthlyCell(it, data.months[i].month) },
                column = formatMonthYear(data.months[i].month),
            )
        } + CellText(average?.let(::amount) ?: NOTHING, column = stringResource(R.string.months_average)) +
            CellText(amount(values.total()), column = stringResource(R.string.common_total))
    }
    return values.mapIndexed { i, value ->
        val change = if (before != null && comparable?.get(i) == true) changeOf(value, before[i]) else null
        CellText(
            text = when {
                data.months[i].complete && comparable == null -> LOADING
                change != null -> changeText(change)
                else -> NOTHING
            },
            tint = change?.let { changeTint(it, moreIsBetter) },
            column = formatMonthYear(data.months[i].month),
            cell = key?.takeIf { value.signum() > 0 || before?.get(i)?.signum() == 1 }?.let { MonthlyCell(it, data.months[i].month) },
        )
    } + CellText(
        text = if (before != null && comparable != null) changeText(changeOfRange(values, before, comparable)) else LOADING,
        column = stringResource(R.string.common_period),
    )
}

@Composable
private fun TableRow(
    line: TableLine,
    width: Dp,
    scroll: ScrollState,
    dimmed: Boolean,
    selected: MonthlyCell?,
    onSelect: (MonthlyCell) -> Unit,
) {
    val weight = if (line.summary) FontWeight.Medium else FontWeight.Normal
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (dimmed) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .width(nameWidth())
                .height(rowHeight())
                .then(line.onClick?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier)
                .padding(end = 8.dp),
        ) {
            Text(
                text = line.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = weight,
                color = if (line.onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Every row shares the state, so the months stay under their headings.
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(scroll),
        ) {
            line.cells.forEach { cell -> TableCell(line.name, cell, width, weight, cell.cell != null && cell.cell == selected, onSelect) }
        }
    }
}

@Composable
private fun TableCell(
    name: String,
    cell: CellText,
    width: Dp,
    weight: FontWeight,
    isSelected: Boolean,
    onSelect: (MonthlyCell) -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val target = cell.cell
    val description = cell.column?.let { stringResource(R.string.months_cell, name, it, cell.text) }
    Box(
        contentAlignment = Alignment.CenterEnd,
        modifier = Modifier
            .width(width)
            .height(rowHeight())
            .padding(1.dp)
            .clip(shape)
            .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else cell.tint.color())
            .then(
                when {
                    description == null -> Modifier
                    target == null -> Modifier.clearAndSetSemantics { contentDescription = description }
                    else -> Modifier
                        .clickable(role = Role.Button) { onSelect(target) }
                        .semantics {
                            contentDescription = description
                            selected = isSelected
                        }
                },
            )
            .padding(horizontal = 6.dp),
    ) {
        Text(
            text = cell.text,
            style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
            fontWeight = weight,
            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Tint?.color(): Color {
    if (this == null) return Color.Transparent
    val base = when (tone) {
        TintTone.ABOVE -> MaterialTheme.financeColors.warning
        TintTone.WORSE -> MaterialTheme.financeColors.expense
        TintTone.BETTER -> MaterialTheme.financeColors.income
    }
    return base.copy(alpha = 0.08f + strength * 0.3f)
}

/** Room for two lines of a name, whatever the text size. */
@Composable
private fun rowHeight(): Dp = with(LocalDensity.current) { maxOf(48.dp, 22.sp.toDp() * 2) }

/** "říj 2026", "lis", "pro *" (still running). */
private fun monthLabels(data: MonthlyData): List<String> = data.months.mapIndexed { i, column ->
    val withYear = i == 0 || column.month.month == Month.JANUARY
    formatMonthShort(column.month, withYear) + if (column.complete) "" else " *"
}

/** Grows with the text size, but leaves room for the months. */
@Composable
private fun nameWidth(): Dp = with(LocalDensity.current) { (CHAR_WIDTH.toDp() * NAME_CHARS).coerceAtMost(MaxNameWidth) }

/** Wide enough for the longest amount and heading of the table; every column has the same width. */
@Composable
private fun columnWidth(data: MonthlyData, table: MonthlyTable, view: MonthlyView): Dp {
    val hidden = LocalHideAmounts.current
    val longest = remember(data, table, view, hidden) {
        // Hidden amounts must not show by the width either.
        if (hidden || view == MonthlyView.YEAR_ON_YEAR) return@remember MIN_CHANGE_CHARS
        val sums = (listOf(table.expenses, table.income, table.left) + table.rows.map { it.values }).map { it.total() }
        ((sums + table.left).map(::amountText) + monthLabels(data)).maxOf { it.length }
    }
    // Converted per character: big sp values grow less with the text size (Android 14).
    return with(LocalDensity.current) { CHAR_WIDTH.toDp() * longest.coerceAtLeast(MIN_COLUMN_CHARS) } + ColumnPadding
}

@Composable
private fun Legend(state: MonthlyUiState, data: MonthlyData, table: MonthlyTable) {
    val items = if (state.view == MonthlyView.AMOUNTS) {
        listOf(TintTone.ABOVE to R.string.months_legend_above)
    } else {
        listOf(TintTone.WORSE to R.string.months_legend_worse, TintTone.BETTER to R.string.months_legend_better)
    }
    Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { (tone, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .size(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Tint(tone, 0.8f).color()),
                )
                Note(stringResource(label))
            }
        }
        if (data.months.any { !it.complete }) Note(stringResource(R.string.months_legend_running))
        if (table.otherCurrencies.isNotEmpty()) Note(stringResource(R.string.insights_other_currencies, data.primary.label()))
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---- The tapped amount ----

@Composable
private fun CellBar(
    data: MonthlyData,
    table: MonthlyTable,
    cell: MonthlyCell,
    plus: Boolean,
    beforeError: Throwable?,
    actions: MonthlyActions,
    onOpenTransactions: ((MonthlyRows, MonthlyRow, Period) -> Unit)?,
) {
    val index = data.months.indexOfFirst { it.month == cell.month }
    val row = table.rows.firstOrNull { it.key == cell.key }
    if (index < 0 || row == null) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${rowName(row, data.rows, data.primary)}, ${formatMonthYear(cell.month)}",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { actions.onSelect(null) }) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                }
            }
            MoneyText(row.values[index], data.primary, style = MaterialTheme.typography.titleLarge)
            if (plus) Text(
                text = if (beforeError == null) yearAgoText(data, table, row, index) else errorMessage(beforeError),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(modifier = Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // An amount that is only from a year ago has no transactions in this month.
                if (row.values[index].signum() > 0 && onOpenTransactions != null) FilledTonalButton(
                    onClick = { onOpenTransactions(data.rows, row, data.months[index].period) },
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ReceiptLong,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(end = ButtonDefaults.IconSpacing)
                            .size(ButtonDefaults.IconSize),
                    )
                    Text(stringResource(R.string.months_transactions))
                }
                if (beforeError != null) {
                    TextButton(onClick = actions.onRetryBefore) { Text(stringResource(R.string.common_retry)) }
                }
            }
        }
    }
}

@Composable
private fun yearAgoText(data: MonthlyData, table: MonthlyTable, row: MonthlyRow, index: Int): String {
    val earlier = row.before?.get(index) ?: return LOADING
    if (table.known?.get(index) != true) return stringResource(R.string.months_no_year_ago_month)
    val amount = moneyString(earlier, data.primary)
    return when {
        !data.months[index].complete -> stringResource(R.string.months_year_ago_whole, amount)
        earlier.signum() == 0 -> stringResource(R.string.months_year_ago, amount)
        else -> stringResource(R.string.months_year_ago_change, amount, changeText(changeOf(row.values[index], earlier)))
    }
}

// ---- Texts ----

/** A table amount in whole units; the currency is in the caption. */
private fun amountText(value: BigDecimal): String = if (value.signum() == 0) NOTHING else formatNumber(value, 0)

@Composable
private fun changeText(change: Change): String = when (change) {
    Change.None -> NOTHING
    Change.New -> stringResource(R.string.months_new)
    is Change.By -> {
        val percent = formatPercent(change.ratio * 100)
        if (change.ratio > 0 && !percent.startsWith("0")) "+$percent" else percent
    }
}

@Composable
private fun noticeText(notice: MonthlyNotice): String {
    val resources = LocalResources.current
    return when (notice) {
        is MonthlyNotice.NotRefreshed -> errorMessage(notice.error)
        MonthlyNotice.CsvSaved -> stringResource(R.string.export_saved)
        is MonthlyNotice.CsvFailed -> when (val error = notice.error) {
            is ExportSaveException -> saveErrorText(resources, error.reason)
            else -> exportErrorText(resources, error)
        }
        is MonthlyNotice.NoApp -> stringResource(
            if (notice.action == CsvAction.SAVE) R.string.export_no_save_app else R.string.export_no_share_app,
        )
    }
}

private val COUNTS = listOf(3, 6, 12)
private const val WIDE_SCREEN_DP = 600
private const val NOTHING = "–"
private const val LOADING = "…"
private const val HIDDEN = "•••"

private val CHAR_WIDTH = 8.sp
private val MaxNameWidth = 152.dp
private val ColumnPadding = 14.dp
private const val NAME_CHARS = 14
private const val MIN_COLUMN_CHARS = 7

/** "+14 900 %", "říj 2026 *". */
private const val MIN_CHANGE_CHARS = 10

@Preview(name = "Monthly comparison", showBackground = true, heightDp = 800)
@Composable
private fun MonthlyPreview() {
    val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    val months = monthsUntil(YearMonth.of(2026, 12), 3, LocalDate.of(2026, 12, 17))
    fun series(label: String, vararg values: Int) =
        ChartSeries(label, czk, months.zip(values.toList()) { month, value -> ChartPoint(month.period.start, BigDecimal(value)) })
    val data = MonthlyData(
        rows = MonthlyRows.CATEGORIES,
        months = months,
        primary = czk,
        items = listOf(8200, 11400, 5200).map {
            listOf(NamedAmount("1", "Potraviny", BigDecimal(it), czk), NamedAmount("2", "Doprava", BigDecimal(it / 5), czk))
        },
        history = listOf(series("earned", 54000, 54000, 0), series("spent", 31000, 38000, 12000)),
    )
    LampyrisTheme(dynamicColor = false) {
        MonthlyContent(
            state = MonthlyUiState(
                rows = data.rows,
                view = MonthlyView.AMOUNTS,
                count = 3,
                months = months,
                atEnd = true,
                content = LoadState.Success(data),
                table = monthlyTable(data, null),
                cell = MonthlyCell("id:1", months[1].month),
                plus = true,
            ),
            actions = MonthlyActions(),
            onBack = {},
            onOpenTransactions = { _, _, _ -> },
            access = PlusAccess.OWNED,
            offers = PlusOffers.None,
        )
    }
}
