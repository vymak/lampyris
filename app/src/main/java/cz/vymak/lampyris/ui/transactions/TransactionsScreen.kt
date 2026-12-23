package cz.vymak.lampyris.ui.transactions

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Deselect
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FilterAltOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.DayHeader
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.LoadingState
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.PeriodSelector
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.transactionListTypeLabelRes
import cz.vymak.lampyris.ui.export.ExportKind
import cz.vymak.lampyris.ui.export.TransactionExportHost
import cz.vymak.lampyris.ui.export.TransactionExportViewModel
import cz.vymak.lampyris.ui.export.exportDirectory
import cz.vymak.lampyris.ui.export.loadReport
import cz.vymak.lampyris.ui.export.writeReportPdf
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountSmall
import java.time.LocalDate
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first

/**
 * All transactions: search (Firefly III search syntax, debounced), type filter chips, an optional period, day
 * sections with the day's net sum, infinite scrolling and pull-to-refresh. The FAB opens the editor; the overflow
 * menu of the top bar has the export to CSV or PDF (ui/export). A long press selects a transaction and starts the selection
 * mode: a tap then toggles, the top bar has the bulk edits (BulkEdit.kt) and back leaves it. [initialQuery] is
 * searched from the start. [onBack] shows the back arrow where the list is not the Transactions tab.
 */
@Composable
fun TransactionsScreen(
    onOpenTransaction: (transactionId: String) -> Unit,
    onAddTransaction: () -> Unit,
    initialQuery: String? = null,
    onBack: (() -> Unit)? = null,
) {
    val container = LocalAppContainer.current
    val viewModel: TransactionsViewModel = viewModel {
        TransactionsViewModel(
            repository = container.repository,
            initialQuery = initialQuery,
            pagesBySplits = { container.settingsRepository.settings.first().connectionMode == ConnectionMode.SERVER },
        )
    }
    val exportViewModel: TransactionExportViewModel = viewModel {
        TransactionExportViewModel(
            extras = container.extras,
            exportDir = exportDirectory(container.appContext),
            writeReport = { period, withTransactions, target ->
                val today = LocalDate.now()
                val other = AppTexts.string(R.string.report_rest)
                val report = loadReport(container.repository, container.extras, period, today, withTransactions, other)
                writeReportPdf(container.appContext, report, target, today)
            },
        )
    }
    val pdfRequested by container.pdfExportRequests.collectAsStateWithLifecycle()
    LaunchedEffect(pdfRequested) {
        if (!pdfRequested) return@LaunchedEffect
        container.pdfExportRequests.value = false
        exportViewModel.open(ExportKind.PDF)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val bulkEdit by viewModel.bulkEditor.state.collectAsStateWithLifecycle()
    val exportState by exportViewModel.state.collectAsStateWithLifecycle()
    // Shared by the list's messages and the export's (one queue, never two snackbars at once).
    val snackbarHostState = remember { SnackbarHostState() }

    // Unconditionally at the root: it registers the "save to device" picker (see TransactionExportHost).
    TransactionExportHost(viewModel = exportViewModel, snackbarHostState = snackbarHostState)

    TransactionsContent(
        state = state,
        onQueryChange = viewModel::onQueryChange,
        onSearch = viewModel::onSearch,
        onClearQuery = viewModel::onClearQuery,
        onTypeChange = viewModel::onTypeChange,
        onPeriodChange = viewModel::onPeriodChange,
        onClearFilters = viewModel::onClearFilters,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        onRetryLoadMore = viewModel::retryLoadMore,
        onMessageShown = viewModel::onMessageShown,
        onOpenTransaction = onOpenTransaction,
        onAddTransaction = onAddTransaction,
        onExport = { exportViewModel.open() },
        onToggleSelection = viewModel::toggleSelection,
        onToggleSelectAll = viewModel::toggleSelectAll,
        onClearSelection = viewModel::clearSelection,
        onBulkEdit = viewModel::openBulkEdit,
        snackbarHostState = snackbarHostState,
        backgroundWork = exportState.backgroundWork,
        onBack = onBack,
    )

    bulkEdit?.let { BulkEditDialog(state = it, controller = viewModel.bulkEditor) }
}

private enum class ListMode { Loading, Error, Empty, Content }

/** Number of items before the end of the list at which the next page starts loading. */
private const val LOAD_MORE_THRESHOLD = 5

/** Stateless content of [TransactionsScreen] (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionsContent(
    state: TransactionsUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClearQuery: () -> Unit,
    onTypeChange: (TransactionListType) -> Unit,
    onPeriodChange: (Period?) -> Unit,
    onClearFilters: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onMessageShown: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    onAddTransaction: () -> Unit,
    onExport: () -> Unit,
    onToggleSelection: (String) -> Unit,
    onToggleSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onBulkEdit: (BulkKind) -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /** Work outside the list (an export in the background, saving a copy): shows the thin progress bar. */
    backgroundWork: Boolean = false,
    onBack: (() -> Unit)? = null,
    today: LocalDate = LocalDate.now(),
) {
    val listState = rememberLazyListState()
    val selecting = state.isSelecting
    val currentSelecting by rememberUpdatedState(selecting)
    BackHandler(enabled = selecting, onBack = onClearSelection)
    // The title row slides away while scrolling down; search and filters stay, and so does the bar of the selection.
    val titleCanScroll = remember { { !currentSelecting } }
    val topBarScrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(canScroll = titleCanScroll)
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val currentOnMessageShown by rememberUpdatedState(onMessageShown)

    val scrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }
    val fabExpanded by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }

    // The search text lives here, so the text field updates synchronously while typing; the ViewModel gets every
    // change and debounces it.
    var queryText by rememberSaveable { mutableStateOf(state.query) }
    val currentOnQueryChange by rememberUpdatedState(onQueryChange)
    LaunchedEffect(Unit) {
        // After process death the ViewModel starts with an empty query: hand it the restored text.
        if (queryText != state.query) currentOnQueryChange(queryText)
    }
    val updateQuery: (String) -> Unit = { text ->
        queryText = text
        onQueryChange(text)
    }
    val clearQuery: () -> Unit = {
        queryText = ""
        onClearQuery()
    }

    // One-shot errors (a refresh failed while the list is shown).
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(errorMessage(resources, message))
        currentOnMessageShown()
    }

    // New filters: back to the top (once per change, not again after a configuration change).
    var handledScrollSignal by rememberSaveable { mutableIntStateOf(state.scrollToTopSignal) }
    LaunchedEffect(state.scrollToTopSignal) {
        if (state.scrollToTopSignal != handledScrollSignal) {
            handledScrollSignal = state.scrollToTopSignal
            listState.scrollToItem(0)
            topBarScrollBehavior.state.heightOffset = 0f
        }
    }

    val mode = when {
        state.days.isNotEmpty() -> ListMode.Content
        state.loading -> ListMode.Loading
        state.error != null -> ListMode.Error
        else -> ListMode.Empty
    }
    // Error and empty states cannot be scrolled, so they must not leave the title collapsed.
    LaunchedEffect(mode) {
        if (mode != ListMode.Content) topBarScrollBehavior.state.heightOffset = 0f
    }

    // Dragging the list hides the keyboard of the search field (programmatic scrolls, e.g. back to the top after a
    // new search, must not).
    LaunchedEffect(listState) {
        listState.interactionSource.interactions
            .filterIsInstance<DragInteraction.Start>()
            .collect { focusManager.clearFocus() }
    }

    Scaffold(
        modifier = modifier.nestedScroll(topBarScrollBehavior.nestedScrollConnection),
        topBar = {
            TransactionsHeader(
                state = state,
                query = queryText,
                elevated = scrolled,
                scrollBehavior = topBarScrollBehavior,
                backgroundWork = backgroundWork,
                onBack = onBack,
                today = today,
                onQueryChange = updateQuery,
                onSearch = {
                    onSearch()
                    focusManager.clearFocus()
                },
                onClearQuery = clearQuery,
                onTypeChange = onTypeChange,
                onPeriodChange = onPeriodChange,
                onExport = onExport,
                onToggleSelectAll = onToggleSelectAll,
                onClearSelection = onClearSelection,
                onBulkEdit = onBulkEdit,
            )
        },
        floatingActionButton = {
            val addLabel = stringResource(R.string.tx_add)
            if (!selecting) ExtendedFloatingActionButton(
                text = { Text(stringResource(R.string.common_add)) },
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = if (fabExpanded) null else addLabel,
                    )
                },
                onClick = onAddTransaction,
                expanded = fabExpanded,
                // Brand accent: the add-transaction FAB is Amber Gold with a deep-base icon.
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val bottomPadding = innerPadding.calculateBottomPadding()

        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                ),
        ) {
            Crossfade(targetState = mode, label = "transactionsMode") { shown ->
                when (shown) {
                    ListMode.Loading -> LoadingState(skeleton = true, skeletonRows = 10)
                    ListMode.Error -> FullHeightMessage(bottomPadding = bottomPadding) {
                        ErrorState(
                            error = state.error ?: IllegalStateException(),
                            onRetry = onRetry,
                            modifier = Modifier.fillParentMaxSize(),
                        )
                    }
                    ListMode.Empty -> FullHeightMessage(bottomPadding = bottomPadding) {
                        TransactionsEmptyState(
                            isSearch = state.isSearch,
                            hasFilters = state.hasFilters,
                            onClearQuery = clearQuery,
                            onClearFilters = onClearFilters,
                            onAddTransaction = onAddTransaction,
                            modifier = Modifier.fillParentMaxSize(),
                        )
                    }
                    ListMode.Content -> TransactionList(
                        state = state,
                        listState = listState,
                        today = today,
                        bottomPadding = bottomPadding,
                        onLoadMore = onLoadMore,
                        onRetryLoadMore = onRetryLoadMore,
                        onOpenTransaction = onOpenTransaction,
                        onToggleSelection = onToggleSelection,
                    )
                }
            }
        }
    }
}

// ---- Header: title, search, filters ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransactionsHeader(
    state: TransactionsUiState,
    query: String,
    elevated: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    backgroundWork: Boolean,
    onBack: (() -> Unit)?,
    today: LocalDate,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClearQuery: () -> Unit,
    onTypeChange: (TransactionListType) -> Unit,
    onPeriodChange: (Period?) -> Unit,
    onExport: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onBulkEdit: (BulkKind) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (elevated) colors.surfaceContainer else colors.surface,
        label = "headerColor",
    )
    val lastPeriod = remember { LastNonNull<Period>() }.update(state.period)

    Surface(color = containerColor) {
        Column {
            if (state.isSelecting) {
                SelectionTopBar(
                    count = state.selectedGroups.size,
                    allSelected = state.allSelected,
                    onToggleSelectAll = onToggleSelectAll,
                    onClearSelection = onClearSelection,
                    onBulkEdit = onBulkEdit,
                )
            } else {
                TopAppBar(
                    title = { Text(stringResource(R.string.common_transactions)) },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                            }
                        }
                    },
                    actions = { TransactionsOverflowMenu(onExport = onExport) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent,
                    ),
                    scrollBehavior = scrollBehavior,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchField(
                    query = query,
                    onQueryChange = onQueryChange,
                    onSearch = onSearch,
                    onClear = onClearQuery,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalIconToggleButton(
                    checked = state.period != null,
                    onCheckedChange = { checked -> onPeriodChange(if (checked) Period.thisMonth(today) else null) },
                    modifier = Modifier.size(56.dp),
                    colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                        containerColor = colors.surfaceContainerHigh,
                        contentColor = colors.onSurfaceVariant,
                        checkedContainerColor = colors.secondaryContainer,
                        checkedContentColor = colors.onSecondaryContainer,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = stringResource(R.string.tx_period_filter),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            TypeFilterRow(selected = state.type, onTypeChange = onTypeChange)
            AnimatedVisibility(
                visible = state.period != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                val period = state.period ?: lastPeriod
                if (period != null) {
                    PeriodSelector(
                        period = period,
                        onPeriodChange = { onPeriodChange(it) },
                        modifier = Modifier.padding(horizontal = 4.dp),
                        today = today,
                    )
                }
            }
            // Fixed-height slot so the list does not jump when the progress bar appears.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .height(4.dp),
            ) {
                if ((state.loading && state.days.isNotEmpty()) || backgroundWork) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** Replaces the title row while transactions are selected: the count, "select all loaded" and the bulk edits. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    count: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onBulkEdit: (BulkKind) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClearSelection) {
                Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.tx_bulk_clear_selection))
            }
        },
        title = {
            Text(
                text = stringResource(R.string.tx_bulk_selected_count, count),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        actions = {
            IconButton(onClick = onToggleSelectAll) {
                Icon(
                    imageVector = if (allSelected) Icons.Rounded.Deselect else Icons.Rounded.SelectAll,
                    contentDescription = stringResource(
                        if (allSelected) R.string.tx_bulk_clear_selection else R.string.tx_bulk_select_all,
                    ),
                )
            }
            IconButton(onClick = { onBulkEdit(BulkKind.CATEGORY) }) {
                Icon(imageVector = bulkIcon(BulkKind.CATEGORY), contentDescription = bulkLabel(BulkKind.CATEGORY))
            }
            IconButton(onClick = { onBulkEdit(BulkKind.DELETE) }) {
                Icon(imageVector = bulkIcon(BulkKind.DELETE), contentDescription = bulkLabel(BulkKind.DELETE))
            }
            BulkOverflowMenu(onBulkEdit = onBulkEdit)
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = colors.secondaryContainer,
            titleContentColor = colors.onSecondaryContainer,
            navigationIconContentColor = colors.onSecondaryContainer,
            actionIconContentColor = colors.onSecondaryContainer,
        ),
    )
}

/** The bulk edits without an icon of their own in [SelectionTopBar]. */
@Composable
private fun BulkOverflowMenu(onBulkEdit: (BulkKind) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(imageVector = Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.common_more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf(BulkKind.BUDGET, BulkKind.ADD_TAGS, BulkKind.REMOVE_TAGS).forEach { kind ->
                DropdownMenuItem(
                    text = { Text(bulkLabel(kind)) },
                    leadingIcon = { Icon(imageVector = bulkIcon(kind), contentDescription = null) },
                    onClick = {
                        expanded = false
                        onBulkEdit(kind)
                    },
                )
            }
        }
    }
}

/** Overflow menu of the top bar: the export. */
@Composable
private fun TransactionsOverflowMenu(onExport: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(imageVector = Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.common_more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.export_menu_action)) },
                leadingIcon = { Icon(imageVector = Icons.Rounded.FileDownload, contentDescription = null) },
                onClick = {
                    expanded = false
                    onExport()
                },
            )
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.heightIn(min = 56.dp),
        placeholder = {
            Text(
                text = stringResource(R.string.tx_search_placeholder),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = onClear) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.tx_clear_search),
                    )
                }
            }
        } else {
            null
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh,
            unfocusedContainerColor = colors.surfaceContainerHigh,
            disabledContainerColor = colors.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
    )
}

@Composable
private fun TypeFilterRow(
    selected: TransactionListType,
    onTypeChange: (TransactionListType) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TransactionListType.entries.forEach { type ->
            val isSelected = type == selected
            FilterChip(
                selected = isSelected,
                onClick = { onTypeChange(type) },
                label = { Text(stringResource(transactionListTypeLabelRes(type))) },
                leadingIcon = if (isSelected) {
                    {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                        )
                    }
                } else {
                    null
                },
            )
        }
    }
}

/** Remembers the last non-null value, so exit animations can keep showing it. */
internal class LastNonNull<T : Any> {
    private var value: T? = null

    fun update(current: T?): T? {
        if (current != null) value = current
        return value
    }
}

// ---- List ----

private val SegmentLarge = 20.dp
private val SegmentSmall = 4.dp
private val SingleShape = RoundedCornerShape(SegmentLarge)
private val FirstShape = RoundedCornerShape(
    topStart = SegmentLarge,
    topEnd = SegmentLarge,
    bottomStart = SegmentSmall,
    bottomEnd = SegmentSmall,
)
private val MiddleShape = RoundedCornerShape(SegmentSmall)
private val LastShape = RoundedCornerShape(
    topStart = SegmentSmall,
    topEnd = SegmentSmall,
    bottomStart = SegmentLarge,
    bottomEnd = SegmentLarge,
)

/** Rows of one day form a card: rounded outer corners, small inner corners, 2 dp gaps. */
private fun segmentShape(index: Int, count: Int): Shape = when {
    count == 1 -> SingleShape
    index == 0 -> FirstShape
    index == count - 1 -> LastShape
    else -> MiddleShape
}

@Composable
private fun TransactionList(
    state: TransactionsUiState,
    listState: LazyListState,
    today: LocalDate,
    bottomPadding: Dp,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    onToggleSelection: (String) -> Unit,
) {
    val shouldLoadMore by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 1 - LOAD_MORE_THRESHOLD
        }
    }
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(shouldLoadMore, state.loading, state.refreshing, state.loadingMore, state.endReached, state.loadMoreError) {
        val canLoad = !state.loading && !state.refreshing && !state.loadingMore && !state.endReached &&
            state.loadMoreError == null
        if (shouldLoadMore && canLoad) currentOnLoadMore()
    }

    val rowColor = MaterialTheme.colorScheme.surfaceContainerLow
    val selectedRowColor = MaterialTheme.colorScheme.secondaryContainer
    val selecting = state.isSelecting
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        // Room for the extended FAB below the last row.
        contentPadding = PaddingValues(bottom = bottomPadding + 96.dp),
    ) {
        state.days.forEach { day ->
            stickyHeader(key = "day-${day.date}", contentType = "day") {
                DayHeader(
                    date = day.date,
                    today = today,
                    trailing = if (day.net.isNotEmpty()) {
                        { DayNet(net = day.net) }
                    } else {
                        null
                    },
                )
            }
            itemsIndexed(
                items = day.groups,
                key = { _, group -> "tx-${group.id}" },
                contentType = { _, _ -> "transaction" },
            ) { index, group ->
                val last = index == day.groups.lastIndex
                val selected = group.id in state.selection
                TransactionListItem(
                    group = group,
                    onClick = { if (selecting) onToggleSelection(group.id) else onOpenTransaction(group.id) },
                    modifier = Modifier
                        .animateItem()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = if (last) 12.dp else 2.dp)
                        .clip(segmentShape(index, day.groups.size))
                        .background(if (selected) selectedRowColor else rowColor),
                    selected = if (selecting) selected else null,
                    onLongClick = if (selecting) null else ({ onToggleSelection(group.id) }),
                )
            }
        }
        when {
            state.loading -> Unit
            state.loadingMore -> item(key = "footer-loading", contentType = "footer") { LoadingMoreRow() }
            state.loadMoreError != null -> item(key = "footer-error", contentType = "footer") {
                LoadMoreErrorRow(error = state.loadMoreError, onRetry = onRetryLoadMore)
            }
            state.endReached -> item(key = "footer-end", contentType = "footer") { EndOfListRow() }
        }
    }
}

/** The day's net sum ("+1 200,00 Kč"), one entry per currency. */
@Composable
private fun DayNet(net: List<Money>) {
    val description = stringResource(
        R.string.tx_day_net,
        net.map { moneyString(it.amount, it.currency, showPlusSign = true) }.joinToString(", "),
    )
    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        net.forEach { money ->
            MoneyText(
                money = money,
                style = MaterialTheme.typography.amountSmall,
                colorBySign = true,
                showPlusSign = true,
            )
        }
    }
}

@Composable
private fun LoadingMoreRow() {
    val description = stringResource(R.string.common_loading)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
    }
}

@Composable
private fun LoadMoreErrorRow(error: Throwable, onRetry: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = Icons.Rounded.ErrorOutline, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.tx_load_more_error),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = errorMessage(error),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.common_retry))
            }
        }
    }
}

@Composable
private fun EndOfListRow() {
    Text(
        text = stringResource(R.string.tx_end_of_list),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
    )
}

/** Wraps an error or empty state in a scrollable list so pull-to-refresh works on it too. */
@Composable
private fun FullHeightMessage(
    bottomPadding: Dp,
    content: @Composable LazyItemScope.() -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding),
    ) {
        item(key = "message", content = content)
    }
}

@Composable
private fun TransactionsEmptyState(
    isSearch: Boolean,
    hasFilters: Boolean,
    onClearQuery: () -> Unit,
    onClearFilters: () -> Unit,
    onAddTransaction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        isSearch -> EmptyState(
            icon = Icons.Rounded.SearchOff,
            title = stringResource(R.string.common_empty_search),
            message = stringResource(R.string.common_empty_search_message),
            modifier = modifier,
            action = {
                FilledTonalButton(onClick = onClearQuery) {
                    Text(stringResource(R.string.tx_clear_search))
                }
            },
        )
        hasFilters -> EmptyState(
            icon = Icons.Rounded.FilterAltOff,
            title = stringResource(R.string.common_empty_transactions),
            message = stringResource(R.string.tx_empty_filtered_message),
            modifier = modifier,
            action = {
                FilledTonalButton(onClick = onClearFilters) {
                    Text(stringResource(R.string.tx_clear_filters))
                }
            },
        )
        else -> EmptyState(
            icon = Icons.AutoMirrored.Rounded.ReceiptLong,
            title = stringResource(R.string.tx_empty_title),
            message = stringResource(R.string.tx_empty_message),
            modifier = modifier,
            action = {
                FilledTonalButton(
                    onClick = onAddTransaction,
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.tx_add))
                }
            },
        )
    }
}

// ---- Previews ----

@Composable
private fun TransactionsPreview(state: TransactionsUiState) {
    LampyrisTheme(dynamicColor = false) {
        TransactionsContent(
            state = state,
            onQueryChange = {},
            onSearch = {},
            onClearQuery = {},
            onTypeChange = {},
            onPeriodChange = {},
            onClearFilters = {},
            onRefresh = {},
            onRetry = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onMessageShown = {},
            onOpenTransaction = {},
            onAddTransaction = {},
            onExport = {},
            onToggleSelection = {},
            onToggleSelectAll = {},
            onClearSelection = {},
            onBulkEdit = {},
            today = PreviewToday,
        )
    }
}

@Preview(name = "List", showBackground = true)
@Preview(name = "List dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TransactionsContentPreview() {
    TransactionsPreview(
        TransactionsUiState(
            days = groupByDay(previewGroups()),
            loading = false,
            loadingMore = true,
        ),
    )
}

@Preview(name = "Selection", showBackground = true)
@Composable
private fun TransactionsSelectionPreview() {
    TransactionsPreview(
        TransactionsUiState(
            days = groupByDay(previewGroups()),
            loading = false,
            endReached = true,
            selection = setOf("40", "38"),
        ),
    )
}

@Preview(name = "Filtered, with period", showBackground = true)
@Composable
private fun TransactionsFilteredPreview() {
    TransactionsPreview(
        TransactionsUiState(
            type = TransactionListType.WITHDRAWAL,
            period = Period.thisMonth(PreviewToday),
            days = groupByDay(previewGroups().filter { it.type == TransactionType.WITHDRAWAL }),
            loading = false,
            endReached = true,
        ),
    )
}

@Preview(name = "Nothing found", showBackground = true)
@Composable
private fun TransactionsEmptySearchPreview() {
    TransactionsPreview(
        TransactionsUiState(query = "rohlík", shownQuery = "rohlík", loading = false, endReached = true),
    )
}
