package cz.vymak.lampyris.ui.accounts

import android.content.ClipData
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.ToggleOff
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.charts.LineChart
import cz.vymak.lampyris.ui.charts.LineSeries
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.AccountTypeIcon
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.DayHeader
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.components.accountRoleLabel
import cz.vymak.lampyris.ui.components.accountTypeLabel
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.liabilityTypeLabel
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.components.signedAmount
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatMoneyCompact
import cz.vymak.lampyris.ui.format.formatMonthShort
import cz.vymak.lampyris.ui.format.formatRelativeDays
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountSmall
import cz.vymak.lampyris.ui.theme.tabular
import cz.vymak.lampyris.ui.transactions.unfinishedDay
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

/**
 * Detail of one account: balance header with IBAN / account number, balance history chart, details and the
 * account's transactions (infinite scroll). Asset and liability accounts get a "Nová transakce" FAB; asset, expense,
 * revenue and liability accounts get an edit action in the top bar ([onEdit]), asset accounts also the reconciliation
 * with a statement ([onReconcile]).
 */
@Composable
fun AccountDetailScreen(
    accountId: String,
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onAddTransaction: (accountId: String) -> Unit,
    onEdit: (accountId: String) -> Unit,
    onReconcile: (accountId: String) -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: AccountDetailViewModel = viewModel(key = "account-detail-$accountId") {
        AccountDetailViewModel(accountId = accountId, repository = container.repository)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    AccountDetailContent(
        state = state,
        onBack = onBack,
        onOpenTransaction = onOpenTransaction,
        onAddTransaction = { onAddTransaction(accountId) },
        onEdit = { onEdit(accountId) },
        onReconcile = { onReconcile(accountId) },
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onSelectRange = viewModel::selectRange,
        onRetryChart = viewModel::retryChart,
        onLoadMore = viewModel::loadMore,
        onRetryLoadMore = viewModel::retryLoadMore,
        onRetryTransactions = viewModel::retryTransactions,
        onErrorShown = viewModel::errorShown,
    )
}

/** Stateless content of [AccountDetailScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountDetailContent(
    state: AccountDetailUiState,
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onAddTransaction: () -> Unit,
    onEdit: () -> Unit,
    onReconcile: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onSelectRange: (BalanceRange) -> Unit,
    onRetryChart: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onRetryTransactions: () -> Unit,
    onErrorShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val listState = rememberLazyListState()
    val account = state.account.dataOrNull
    val canAddTransaction = account != null &&
        (account.type == AccountType.ASSET || account.type == AccountType.LIABILITY)
    // Only the four families the API can store are editable (not cash, initial balance or reconciliation accounts).
    val canEdit = account != null && account.type in EDITABLE_ACCOUNT_TYPES
    val fabExpanded by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex == 0 } }

    LaunchedEffect(state.transientError) {
        val error = state.transientError ?: return@LaunchedEffect
        val message = errorMessage(resources, error)
        onErrorShown()
        // Shown in the screen scope, so clearing the error above does not cancel the snackbar.
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val copiedMessage = stringResource(R.string.common_copied)
    val onCopy: (label: String, text: String) -> Unit = { label, text ->
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
            // Android 13+ confirms the copy itself.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) snackbarHostState.showSnackbar(copiedMessage)
        }
    }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = {
                    Text(
                        text = account?.name.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    if (account?.type == AccountType.ASSET) {
                        IconButton(onClick = onReconcile) {
                            Icon(
                                imageVector = Icons.Rounded.Verified,
                                contentDescription = stringResource(R.string.reconcile_action),
                            )
                        }
                    }
                    if (canEdit) {
                        IconButton(onClick = onEdit) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.accounts_detail_edit),
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = canAddTransaction,
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut(),
            ) {
                val label = stringResource(R.string.accounts_detail_new_transaction)
                ExtendedFloatingActionButton(
                    onClick = onAddTransaction,
                    expanded = fabExpanded,
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = if (fabExpanded) null else label,
                        )
                    },
                    text = { Text(label) },
                    // Brand accent: the add-transaction FAB is Amber Gold with a deep-base icon.
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        AnimatedContent(
            targetState = state.account,
            contentKey = { it::class },
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "accountDetail",
        ) { accountState ->
            when (accountState) {
                is LoadState.Loading -> DetailSkeleton(modifier = Modifier.padding(innerPadding))
                is LoadState.Error -> ErrorState(
                    error = accountState.error,
                    onRetry = onRetry,
                    modifier = Modifier.padding(innerPadding),
                )
                is LoadState.Success -> AccountDetailList(
                    account = accountState.data,
                    state = state,
                    innerPadding = innerPadding,
                    listState = listState,
                    hasFab = canAddTransaction,
                    onOpenTransaction = onOpenTransaction,
                    onRefresh = onRefresh,
                    onSelectRange = onSelectRange,
                    onRetryChart = onRetryChart,
                    onLoadMore = onLoadMore,
                    onRetryLoadMore = onRetryLoadMore,
                    onRetryTransactions = onRetryTransactions,
                    onCopy = onCopy,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun AccountDetailList(
    account: Account,
    state: AccountDetailUiState,
    innerPadding: PaddingValues,
    listState: LazyListState,
    hasFab: Boolean,
    onOpenTransaction: (transactionId: String) -> Unit,
    onRefresh: () -> Unit,
    onSelectRange: (BalanceRange) -> Unit,
    onRetryChart: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onRetryTransactions: () -> Unit,
    onCopy: (label: String, text: String) -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
    val days = remember(state.transactions) { groupByDay(state.transactions) }
    val unfinished = remember(state.transactions, state.endReached) { unfinishedDay(state.transactions, state.endReached) }
    val firstPageError = state.transactionsError
    val loadMoreError = state.loadMoreError

    // Infinite scroll: ask for the next page while the last rows are visible.
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 6
        }
    }
    // The size key re-checks after a refresh replaced the list while the end was already visible.
    LaunchedEffect(nearEnd, state.canLoadMore, state.transactions.size) {
        if (nearEnd && state.canLoadMore) onLoadMore()
    }

    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier
            .fillMaxSize()
            .padding(
                top = innerPadding.calculateTopPadding(),
                start = innerPadding.calculateStartPadding(layoutDirection),
                end = innerPadding.calculateEndPadding(layoutDirection),
            ),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = 8.dp,
                bottom = innerPadding.calculateBottomPadding() + if (hasFab) 96.dp else 24.dp,
            ),
        ) {
            item(key = "header") {
                AccountHeaderCard(
                    account = account,
                    onCopy = onCopy,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item(key = "chart") {
                BalanceChartCard(
                    account = account,
                    range = state.range,
                    chart = state.chart,
                    onSelectRange = onSelectRange,
                    onRetry = onRetryChart,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item(key = "info") {
                AccountInfoCard(
                    account = account,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item(key = "transactions-title") {
                SectionHeader(
                    title = stringResource(R.string.common_transactions),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            when {
                !state.transactionsLoaded && firstPageError != null -> item(key = "transactions-error") {
                    InfoBanner(
                        text = errorMessage(firstPageError),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        tone = BannerTone.Error,
                        action = {
                            TextButton(onClick = onRetryTransactions) {
                                Text(stringResource(R.string.common_retry))
                            }
                        },
                    )
                }
                !state.transactionsLoaded -> item(key = "transactions-loading") {
                    SkeletonList(rows = 5)
                }
                state.transactions.isEmpty() -> item(key = "transactions-empty") {
                    EmptyState(
                        icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                        title = stringResource(R.string.common_empty_transactions),
                        message = stringResource(R.string.accounts_detail_empty_transactions_message),
                        modifier = Modifier.heightIn(min = 320.dp),
                    )
                }
                else -> {
                    days.forEach { (date, groups) ->
                        stickyHeader(key = "day:$date") {
                            DayHeaderWithTotal(date = date, groups = groups.takeIf { date != unfinished }, account = account)
                        }
                        items(groups, key = { group -> "tx:${group.id}" }) { group ->
                            TransactionListItem(
                                group = group,
                                onClick = { onOpenTransaction(group.id) },
                                perspectiveAccountId = account.id,
                            )
                        }
                    }
                    if (state.loadingMore) {
                        item(key = "loading-more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp))
                            }
                        }
                    } else if (loadMoreError != null) {
                        item(key = "load-more-error") {
                            InfoBanner(
                                text = stringResource(R.string.accounts_detail_load_more_failed),
                                modifier = Modifier.padding(16.dp),
                                tone = BannerTone.Error,
                                action = {
                                    TextButton(onClick = onRetryLoadMore) {
                                        Text(stringResource(R.string.common_retry))
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Day header with the day's net movement on this account (only when all its transactions use its currency). [groups] null: the
 * day is not loaded whole.
 */
@Composable
private fun DayHeaderWithTotal(date: LocalDate, groups: List<TransactionGroup>?, account: Account) {
    val currency = account.currency
    val total = if (groups != null && groups.all { it.first.currency.code == currency.code }) {
        groups.fold(BigDecimal.ZERO) { acc, group -> acc + group.signedAmount(account.id) }
    } else {
        null
    }
    DayHeader(
        date = date,
        trailing = if (total != null) {
            {
                MoneyText(
                    amount = total,
                    currency = currency,
                    style = MaterialTheme.typography.amountSmall,
                    showPlusSign = true,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            null
        },
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Header
// ---------------------------------------------------------------------------------------------------------------

@Composable
private fun AccountHeaderCard(
    account: Account,
    onCopy: (label: String, text: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    HeroCard(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AccountTypeIcon(account = account, size = 48.dp)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = accountKindText(account),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = currencyText(account.currency),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alpha(0.8f),
                )
            }
            if (!account.active) {
                Spacer(Modifier.width(8.dp))
                StatusPill(text = stringResource(R.string.common_inactive))
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(
                when (account.type) {
                    AccountType.EXPENSE -> R.string.accounts_detail_spent_total
                    AccountType.REVENUE -> R.string.accounts_detail_earned_total
                    else -> R.string.common_balance
                },
            ),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.alpha(0.85f),
        )
        Spacer(Modifier.height(4.dp))
        MoneyText(
            amount = if (account.type == AccountType.EXPENSE || account.type == AccountType.REVENUE) {
                account.balance.abs()
            } else {
                account.balance
            },
            currency = account.currency,
            style = MaterialTheme.typography.amountHero,
            maxLines = 2,
        )

        val iban = account.iban?.filterNot { it.isWhitespace() }?.takeIf { it.isNotEmpty() }
        val number = account.accountNumber?.trim()?.takeIf { it.isNotEmpty() && it.filterNot(Char::isWhitespace) != iban }
        if (iban != null || number != null) {
            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color = LocalContentColor.current.copy(alpha = 0.16f))
            Spacer(Modifier.height(8.dp))
            if (iban != null) {
                val label = stringResource(R.string.accounts_detail_iban)
                CopyRow(
                    label = label,
                    value = formatIban(iban),
                    copyDescription = stringResource(R.string.accounts_detail_copy_iban),
                    onCopy = { onCopy(label, iban) },
                )
            }
            if (number != null) {
                val label = stringResource(R.string.accounts_detail_account_number)
                CopyRow(
                    label = label,
                    value = number,
                    copyDescription = stringResource(R.string.accounts_detail_copy_account_number),
                    onCopy = { onCopy(label, number) },
                )
            }
        }
    }
}

@Composable
private fun StatusPill(text: String) {
    Surface(
        shape = CircleShape,
        color = LocalContentColor.current.copy(alpha = 0.12f),
        contentColor = LocalContentColor.current,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun CopyRow(label: String, value: String, copyDescription: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.alpha(0.8f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge.tabular,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onCopy) {
            Icon(imageVector = Icons.Rounded.ContentCopy, contentDescription = copyDescription)
        }
    }
}

/** "Česká koruna (CZK)", or just the code when the server gives no name. */
private fun currencyText(currency: Currency): String =
    if (currency.name.isNotBlank() && currency.name != currency.code) "${currency.name} (${currency.code})" else currency.code

// ---------------------------------------------------------------------------------------------------------------
// Balance chart
// ---------------------------------------------------------------------------------------------------------------

@Composable
private fun BalanceChartCard(
    account: Account,
    range: BalanceRange,
    chart: LoadState<BalanceHistory>,
    onSelectRange: (BalanceRange) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(vertical = 20.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.accounts_detail_balance_history),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                val history = (chart as? LoadState.Success)?.data
                val change = history?.change
                if (history != null && change != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = stringResource(R.string.accounts_detail_change),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        MoneyText(
                            amount = change,
                            currency = history.currency ?: account.currency,
                            style = MaterialTheme.typography.amountSmall,
                            showPlusSign = true,
                            colorBySign = account.type == AccountType.ASSET || account.type == AccountType.LIABILITY,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BalanceRange.entries.forEach { option ->
                    val description = stringResource(rangeDescriptionRes(option))
                    FilterChip(
                        selected = option == range,
                        onClick = { onSelectRange(option) },
                        label = { Text(stringResource(rangeLabelRes(option))) },
                        modifier = Modifier.semantics { contentDescription = description },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(208.dp)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                when (chart) {
                    is LoadState.Loading -> SkeletonBlock(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        shape = MaterialTheme.shapes.medium,
                    )
                    is LoadState.Error -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(R.string.accounts_detail_chart_error),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.common_retry))
                        }
                    }
                    is LoadState.Success -> BalanceLineChart(
                        account = account,
                        range = range,
                        history = chart.data,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun BalanceLineChart(
    account: Account,
    range: BalanceRange,
    history: BalanceHistory,
    modifier: Modifier = Modifier,
) {
    val color = MaterialTheme.colorScheme.primary
    val hidden = LocalHideAmounts.current
    val currency = history.currency ?: account.currency
    val series = remember(history, color, account.name) {
        listOf(LineSeries(label = account.name, color = color, values = history.values))
    }
    val dateLabel: (LocalDate) -> String = remember(range) {
        val yearly = range == BalanceRange.ONE_YEAR
        val format: (LocalDate) -> String = { date ->
            if (yearly) formatMonthShort(YearMonth.from(date)) else formatDateShort(date)
        }
        format
    }
    val tooltipDate: (LocalDate) -> String = remember {
        val format: (LocalDate) -> String = { date -> formatDate(date) }
        format
    }
    val yLabel: (Double) -> String = remember(hidden) {
        val format: (Double) -> String = { value -> if (hidden) "•••" else formatMoneyCompact(value) }
        format
    }
    val tooltipValue: (Double) -> String = remember(hidden, currency) {
        val format: (Double) -> String = { value ->
            when {
                hidden -> formatMaskedMoney(currency)
                value.isFinite() -> formatMoney(BigDecimal.valueOf(value), currency)
                else -> "–"
            }
        }
        format
    }
    LineChart(
        series = series,
        dates = history.dates,
        modifier = modifier,
        dateLabelFormatter = dateLabel,
        tooltipDateFormatter = tooltipDate,
        yLabelFormatter = yLabel,
        tooltipFormatter = tooltipValue,
    )
}

private fun rangeLabelRes(range: BalanceRange): Int = when (range) {
    BalanceRange.ONE_MONTH -> R.string.accounts_range_1m
    BalanceRange.THREE_MONTHS -> R.string.accounts_range_3m
    BalanceRange.SIX_MONTHS -> R.string.accounts_range_6m
    BalanceRange.ONE_YEAR -> R.string.accounts_range_1y
}

private fun rangeDescriptionRes(range: BalanceRange): Int = when (range) {
    BalanceRange.ONE_MONTH -> R.string.accounts_range_1m_description
    BalanceRange.THREE_MONTHS -> R.string.accounts_range_3m_description
    BalanceRange.SIX_MONTHS -> R.string.accounts_range_6m_description
    BalanceRange.ONE_YEAR -> R.string.accounts_range_1y_description
}

// ---------------------------------------------------------------------------------------------------------------
// Details
// ---------------------------------------------------------------------------------------------------------------

@Composable
private fun AccountInfoCard(account: Account, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(vertical = 12.dp)) {
            Text(
                text = stringResource(R.string.accounts_detail_info),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .semantics { heading() },
            )
            InfoRow(
                icon = Icons.Rounded.Category,
                label = stringResource(R.string.accounts_detail_type),
                value = accountTypeText(account),
            )
            if (account.type == AccountType.LIABILITY) {
                liabilityDirectionLabel(account.liabilityDirection, long = true)?.let { direction ->
                    InfoRow(
                        icon = Icons.Rounded.SwapVert,
                        label = stringResource(R.string.accounts_detail_direction),
                        value = direction,
                    )
                }
            }
            InfoRow(
                icon = Icons.Rounded.CurrencyExchange,
                label = stringResource(R.string.common_currency),
                value = currencyText(account.currency),
            )
            // Net worth only counts asset and liability accounts.
            if (account.type == AccountType.ASSET || account.type == AccountType.LIABILITY) {
                InfoRow(
                    icon = Icons.Rounded.PieChart,
                    label = stringResource(R.string.common_net_worth),
                    value = stringResource(
                        if (account.includeInNetWorth) {
                            R.string.accounts_detail_net_worth_included
                        } else {
                            R.string.accounts_detail_net_worth_excluded
                        },
                    ),
                )
            }
            if (!account.active) {
                InfoRow(
                    icon = Icons.Rounded.ToggleOff,
                    label = stringResource(R.string.accounts_detail_status),
                    value = stringResource(R.string.common_account_inactive),
                )
            }
            account.lastActivity?.let { lastActivity ->
                val date = lastActivity.toLocalDate()
                InfoRow(
                    icon = Icons.Rounded.History,
                    label = stringResource(R.string.accounts_detail_last_activity),
                    value = "${formatDate(date)} · ${formatRelativeDays(date)}",
                )
            }
            account.notes?.trim()?.takeIf { it.isNotEmpty() }?.let { notes ->
                InfoRow(
                    icon = Icons.AutoMirrored.Rounded.Notes,
                    label = stringResource(R.string.common_notes),
                    value = notes,
                    maxLines = Int.MAX_VALUE,
                )
            }
        }
    }
}

/** "Účet aktiv · Spořicí účet", "Závazek · Hypotéka", "Výdajový účet". */
@Composable
private fun accountTypeText(account: Account): String {
    val type = accountTypeLabel(account.type)
    val detail = when (account.type) {
        AccountType.ASSET -> accountRoleLabel(account.role)
        AccountType.LIABILITY -> liabilityTypeLabel(account.liabilityType)
        else -> null
    }
    return if (detail != null) "$type · $detail" else type
}

@Composable
private fun InfoRow(icon: ImageVector, label: String, value: String, maxLines: Int = 2) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Loading
// ---------------------------------------------------------------------------------------------------------------

@Composable
private fun DetailSkeleton(modifier: Modifier = Modifier) {
    val progress = rememberShimmerProgress()
    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp),
                shape = MaterialTheme.shapes.extraLarge,
                progress = progress,
            )
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp),
                shape = MaterialTheme.shapes.large,
                progress = progress,
            )
        }
        SkeletonList(rows = 4)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------------------------------------------

private fun previewGroup(
    id: String,
    description: String,
    amount: String,
    type: TransactionType,
    date: String,
    sourceId: String,
    sourceName: String,
    destinationId: String,
    destinationName: String,
    category: String? = null,
): TransactionGroup = TransactionGroup(
    id = id,
    title = null,
    splits = listOf(
        TransactionSplit(
            journalId = id,
            type = type,
            date = OffsetDateTime.parse(date),
            amount = BigDecimal(amount),
            currency = PreviewCzk,
            foreignAmount = null,
            foreignCurrency = null,
            description = description,
            sourceId = sourceId,
            sourceName = sourceName,
            sourceType = null,
            destinationId = destinationId,
            destinationName = destinationName,
            destinationType = null,
            categoryId = null,
            categoryName = category,
            budgetId = null,
            budgetName = null,
            subscriptionId = null,
            subscriptionName = null,
            tags = emptyList(),
            notes = null,
            reconciled = false,
            hasAttachments = false,
            order = 0,
        ),
    ),
)

@Preview(showBackground = true, heightDp = 1400)
@Composable
private fun AccountDetailPreview() {
    val account = previewAccount(
        id = "1",
        name = "Běžný účet",
        balance = "48250.32",
        iban = "CZ6508000000192000145399",
        notes = "Hlavní účet pro výplatu a běžné platby.",
    )
    val today = LocalDate.of(2026, 12, 10)
    val dates = (0..30).map { today.minusDays(30L - it) }
    val values = dates.mapIndexed { index, _ -> 42000.0 + index * 180.0 + if (index % 7 == 0) -2500.0 else 0.0 }
    val transactions = listOf(
        previewGroup("11", "Nákup potravin", "1284.50", TransactionType.WITHDRAWAL, "2026-12-10T09:30:00+01:00", "1", "Běžný účet", "50", "Supermarket Lípa", "Potraviny"),
        previewGroup("12", "Výplata", "52000", TransactionType.DEPOSIT, "2026-12-09T08:00:00+01:00", "60", "Zaměstnavatel s.r.o.", "1", "Běžný účet", "Mzda"),
        previewGroup("13", "Na spoření", "10000", TransactionType.TRANSFER, "2026-12-09T08:05:00+01:00", "1", "Běžný účet", "2", "Spořicí účet"),
    )
    LampyrisTheme(dynamicColor = false) {
        AccountDetailContent(
            state = AccountDetailUiState(
                account = LoadState.Success(account),
                range = BalanceRange.ONE_MONTH,
                chart = LoadState.Success(
                    BalanceHistory(
                        dates = dates,
                        values = values,
                        currency = PreviewCzk,
                        first = BigDecimal.valueOf(values.first()),
                        last = BigDecimal.valueOf(values.last()),
                    ),
                ),
                transactions = transactions,
                transactionsLoaded = true,
                endReached = true,
            ),
            onBack = {},
            onOpenTransaction = {},
            onAddTransaction = {},
            onEdit = {},
            onReconcile = {},
            onRefresh = {},
            onRetry = {},
            onSelectRange = {},
            onRetryChart = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onRetryTransactions = {},
            onErrorShown = {},
        )
    }
}
