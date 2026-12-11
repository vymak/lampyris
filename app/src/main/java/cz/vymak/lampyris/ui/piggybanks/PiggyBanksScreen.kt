package cz.vymak.lampyris.ui.piggybanks

import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.Savings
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankAccount
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import java.math.BigDecimal
import java.time.LocalDate

/** Maximum width of the list on tablets and in landscape, so cards do not stretch edge to edge. */
private val MaxContentWidth = 720.dp

/** Bottom padding of the list so the last card can scroll above the extended FAB. */
private val FabClearance = 96.dp

/**
 * Piggy banks ("Pokladničky"): a summary of the savings, the piggy banks grouped by their object group and a sheet
 * to add or withdraw money. The FAB creates a new piggy bank ([onAddPiggyBank]); the edit button of a card opens its
 * editor ([onEditPiggyBank]).
 */
@Composable
fun PiggyBanksScreen(
    onBack: () -> Unit,
    onAddPiggyBank: () -> Unit,
    onEditPiggyBank: (piggyBankId: String) -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: PiggyBanksViewModel = viewModel { PiggyBanksViewModel(container.repository) }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources by rememberUpdatedState(LocalResources.current)
    val hideAmounts by rememberUpdatedState(LocalHideAmounts.current)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message = when (event) {
                is PiggyBanksEvent.AmountChanged -> {
                    val money = if (hideAmounts) {
                        formatMaskedMoney(event.currency)
                    } else {
                        formatMoney(event.amount, event.currency)
                    }
                    val res = if (event.mode == PiggyAmountMode.ADD) R.string.piggy_added else R.string.piggy_withdrawn
                    resources.getString(res, event.piggyBankName, money)
                }
                is PiggyBanksEvent.Failed -> errorMessage(resources, event.error)
            }
            snackbarHostState.showSnackbar(message)
        }
    }

    PiggyBanksContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onAdd = { viewModel.openAmountSheet(it, PiggyAmountMode.ADD) },
        onWithdraw = { viewModel.openAmountSheet(it, PiggyAmountMode.WITHDRAW) },
        onAddPiggyBank = onAddPiggyBank,
        onEditPiggyBank = onEditPiggyBank,
    )

    val sheet = state.amountSheet
    val piggyBank = sheet?.let { open -> state.content.dataOrNull?.piggyBanks?.firstOrNull { it.id == open.piggyBankId } }
    if (sheet != null && piggyBank != null) {
        PiggyBankAmountSheet(
            piggyBank = piggyBank,
            sheet = sheet,
            onDismiss = viewModel::dismissAmountSheet,
            onSubmit = viewModel::submitAmount,
            onInputChange = viewModel::clearAmountError,
        )
    }
}

/** Stateless screen content (previewable). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalAnimationApi::class)
@Composable
internal fun PiggyBanksContent(
    state: PiggyBanksUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onAdd: (piggyBankId: String) -> Unit,
    onWithdraw: (piggyBankId: String) -> Unit,
    onAddPiggyBank: () -> Unit,
    onEditPiggyBank: (piggyBankId: String) -> Unit,
    modifier: Modifier = Modifier,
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
                title = { Text(stringResource(R.string.common_piggy_banks)) },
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
            val label = stringResource(R.string.piggy_add_new)
            ExtendedFloatingActionButton(
                onClick = onAddPiggyBank,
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
        val contentTransition = updateTransition(targetState = state.content, label = "piggyBanksContent")
        contentTransition.Crossfade(
            contentKey = { it::class },
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                ),
        ) { content ->
            when (content) {
                is LoadState.Loading -> PiggyBanksSkeleton(bottomPadding = bottomPadding)
                is LoadState.Error -> ErrorState(
                    error = content.error,
                    onRetry = onRetry,
                    modifier = Modifier.padding(bottom = bottomPadding),
                )
                is LoadState.Success -> PiggyBanksList(
                    data = content.data,
                    isRefreshing = state.isRefreshing,
                    onRefresh = onRefresh,
                    onAdd = onAdd,
                    onWithdraw = onWithdraw,
                    onAddPiggyBank = onAddPiggyBank,
                    onEditPiggyBank = onEditPiggyBank,
                    listState = listState,
                    bottomPadding = bottomPadding,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PiggyBanksList(
    data: PiggyBanksData,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onAdd: (String) -> Unit,
    onWithdraw: (String) -> Unit,
    onAddPiggyBank: () -> Unit,
    onEditPiggyBank: (String) -> Unit,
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (data.piggyBanks.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Rounded.Savings,
                        title = stringResource(R.string.piggy_empty_title),
                        message = stringResource(R.string.piggy_empty_message),
                        modifier = Modifier
                            .fillParentMaxWidth()
                            .fillParentMaxHeight(0.85f),
                        action = {
                            FilledTonalButton(
                                onClick = onAddPiggyBank,
                                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(ButtonDefaults.IconSize),
                                )
                                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                Text(stringResource(R.string.piggy_add_new))
                            }
                        },
                    )
                }
                return@LazyColumn
            }
            data.summary?.let { summary ->
                item(key = "summary") {
                    PiggyBanksSummaryCard(summary = summary, modifier = Modifier.animateItem())
                }
            }
            val showHeaders = data.sections.any { it.title != null }
            for (section in data.sections) {
                if (showHeaders) {
                    item(key = "header:" + (section.title ?: "\u0000")) {
                        SectionHeader(
                            title = section.title ?: stringResource(R.string.piggy_ungrouped),
                            contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 0.dp),
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
                items(section.items, key = { "piggy:" + it.id }) { item ->
                    PiggyBankCard(
                        item = item,
                        today = data.today,
                        onAdd = { onAdd(item.id) },
                        onWithdraw = { onWithdraw(item.id) },
                        onEdit = { onEditPiggyBank(item.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun PiggyBanksSkeleton(bottomPadding: Dp) {
    val progress = rememberShimmerProgress()
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = MaxContentWidth)
                .fillMaxSize()
                .verticalScroll(rememberScrollState(), enabled = false)
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding + FabClearance),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(184.dp),
                shape = MaterialTheme.shapes.extraLarge,
                progress = progress,
            )
            repeat(3) {
                SkeletonBlock(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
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
private val PreviewToday: LocalDate = LocalDate.of(2026, 12, 10)

private fun previewPiggyBanks(): List<PiggyBank> = listOf(
    PiggyBank(
        id = "1",
        name = "Dovolená u moře",
        currency = PreviewCzk,
        targetAmount = BigDecimal("40000.00"),
        currentAmount = BigDecimal("18500.00"),
        leftToSave = BigDecimal("21500.00"),
        percentage = 46.0,
        startDate = LocalDate.of(2026, 6, 1),
        targetDate = LocalDate.of(2027, 6, 10),
        accounts = listOf(PiggyBankAccount("10", "Spořicí účet", BigDecimal("18500.00"))),
        groupTitle = "Cíle",
        notes = "Léto u moře pro celou rodinu.",
        active = true,
        order = 1,
    ),
    PiggyBank(
        id = "2",
        name = "Nový notebook",
        currency = PreviewCzk,
        targetAmount = BigDecimal("30000.00"),
        currentAmount = BigDecimal("30000.00"),
        leftToSave = BigDecimal.ZERO,
        percentage = 100.0,
        startDate = LocalDate.of(2026, 7, 1),
        targetDate = LocalDate.of(2027, 3, 10),
        accounts = listOf(
            PiggyBankAccount("11", "Běžný účet", BigDecimal("12000.00")),
            PiggyBankAccount("10", "Spořicí účet", BigDecimal("18000.00")),
        ),
        groupTitle = "Cíle",
        notes = null,
        active = true,
        order = 2,
    ),
    PiggyBank(
        id = "3",
        name = "Rezerva",
        currency = PreviewCzk,
        targetAmount = null,
        currentAmount = BigDecimal("25000.00"),
        leftToSave = null,
        percentage = null,
        startDate = LocalDate.of(2026, 1, 1),
        targetDate = null,
        accounts = listOf(PiggyBankAccount("10", "Spořicí účet", BigDecimal("25000.00"))),
        groupTitle = null,
        notes = "Finanční polštář na nečekané výdaje.",
        active = true,
        order = 3,
    ),
)

@Preview(name = "Pokladničky", showBackground = true, heightDp = 1400)
@Composable
private fun PiggyBanksContentPreview() {
    LampyrisTheme(dynamicColor = false) {
        PiggyBanksContent(
            state = PiggyBanksUiState(
                content = LoadState.Success(buildPiggyBanksData(previewPiggyBanks(), PreviewCzk, PreviewToday)),
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onAdd = {},
            onWithdraw = {},
            onAddPiggyBank = {},
            onEditPiggyBank = {},
        )
    }
}

@Preview(name = "Pokladničky – prázdné", showBackground = true)
@Composable
private fun PiggyBanksEmptyPreview() {
    LampyrisTheme(dynamicColor = false) {
        PiggyBanksContent(
            state = PiggyBanksUiState(content = LoadState.Success(buildPiggyBanksData(emptyList(), PreviewCzk, PreviewToday))),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onAdd = {},
            onWithdraw = {},
            onAddPiggyBank = {},
            onEditPiggyBank = {},
        )
    }
}

@Preview(name = "Pokladničky – načítání", showBackground = true)
@Composable
private fun PiggyBanksLoadingPreview() {
    LampyrisTheme(dynamicColor = false) {
        PiggyBanksContent(
            state = PiggyBanksUiState(),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onAdd = {},
            onWithdraw = {},
            onAddPiggyBank = {},
            onEditPiggyBank = {},
        )
    }
}

/** Shared preview data for the other files of this package. */
internal fun piggyBankPreviewData(): List<PiggyBank> = previewPiggyBanks()

internal val PiggyPreviewToday: LocalDate get() = PreviewToday
