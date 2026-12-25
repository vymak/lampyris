package cz.vymak.lampyris.ui.accounts

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreditScore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.AccountTypeIcon
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.LoadingState
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.accountSubtitleUnlessName
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.OffsetDateTime

/**
 * Accounts, in four tabs (assets, expense accounts, revenue accounts, liabilities). Each tab loads when it is first
 * shown and keeps its data; the top bar has an inline search that filters every tab by name or account number.
 * The "Nový účet" button calls [onAddAccount] with the AccountType name of the current tab (ASSET, EXPENSE, REVENUE,
 * or LIABILITY for the liabilities tab).
 */
@Composable
fun AccountsScreen(onOpenAccount: (accountId: String) -> Unit, onAddAccount: (type: String) -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: AccountsViewModel = viewModel { AccountsViewModel(container.repository) }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    AccountsContent(
        state = state,
        onOpenAccount = onOpenAccount,
        onAddAccount = { tab -> onAddAccount(newAccountTypeFor(tab).name) },
        onTabVisible = viewModel::ensureLoaded,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onToggleInactive = viewModel::toggleInactive,
        onSearchActiveChange = viewModel::setSearchActive,
        onQueryChange = viewModel::setQuery,
        onErrorShown = viewModel::errorShown,
    )
}

/** Stateless content of [AccountsScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountsContent(
    state: AccountsUiState,
    onOpenAccount: (accountId: String) -> Unit,
    onAddAccount: (tab: AccountListType) -> Unit,
    onTabVisible: (AccountListType) -> Unit,
    onRefresh: (AccountListType) -> Unit,
    onRetry: (AccountListType) -> Unit,
    onToggleInactive: (AccountListType) -> Unit,
    onSearchActiveChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onErrorShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pagerState = rememberPagerState(pageCount = { AccountTabs.size })
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(state.transientError) {
        val error = state.transientError ?: return@LaunchedEffect
        val message = errorMessage(resources, error)
        onErrorShown()
        // Shown in the screen scope, so clearing the error above does not cancel the snackbar.
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    // Composed only while searching, so previews (no back dispatcher) work.
    if (state.searchActive) {
        BackHandler { onSearchActiveChange(false) }
    }

    // One colour for the app bar, the search field row and the tabs: tonal once content scrolls under them.
    val scrolled = scrollBehavior.state.overlappedFraction > 0.01f
    val barColor by animateColorAsState(
        targetValue = if (scrolled) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        label = "accountsBarColor",
    )
    // The FAB shrinks to its icon once the large app bar has collapsed (the list was scrolled).
    val fabExpanded by remember(scrollBehavior) {
        derivedStateOf { scrollBehavior.state.collapsedFraction < 0.5f }
    }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column(modifier = Modifier.background(barColor)) {
                LargeTopAppBar(
                    title = { Text(stringResource(R.string.common_accounts)) },
                    actions = {
                        IconButton(onClick = { onSearchActiveChange(!state.searchActive) }) {
                            if (state.searchActive) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.accounts_search_close),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = stringResource(R.string.accounts_search_open),
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent,
                    ),
                    scrollBehavior = scrollBehavior,
                )
                AnimatedVisibility(
                    visible = state.searchActive,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    AccountsSearchField(query = state.query, onQueryChange = onQueryChange)
                }
                // Scrollable: with a larger system font the four labels do not fit side by side and a fixed row
                // would cut them to "Majet…, Výdaj…". Each tab now takes the width of its whole label.
                PrimaryScrollableTabRow(
                    selectedTabIndex = pagerState.currentPage,
                    containerColor = Color.Transparent,
                    edgePadding = 16.dp,
                ) {
                    AccountTabs.forEachIndexed { index, type ->
                        Tab(
                            selected = pagerState.currentPage == index,
                            onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            text = {
                                Text(
                                    text = stringResource(tabLabelRes(type)),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            val addLabel = stringResource(R.string.accounts_add)
            ExtendedFloatingActionButton(
                onClick = { onAddAccount(AccountTabs[pagerState.currentPage]) },
                expanded = fabExpanded,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = if (fabExpanded) null else addLabel,
                    )
                },
                text = { Text(addLabel) },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                ),
            key = { page -> AccountTabs[page].name },
        ) { page ->
            val type = AccountTabs[page]
            LaunchedEffect(type) { onTabVisible(type) }
            AccountsTabPage(
                type = type,
                tab = state.tabs[type],
                query = state.query,
                primaryCurrency = state.primaryCurrency,
                bottomPadding = innerPadding.calculateBottomPadding(),
                onOpenAccount = onOpenAccount,
                onRefresh = { onRefresh(type) },
                onRetry = { onRetry(type) },
                onToggleInactive = { onToggleInactive(type) },
            )
        }
    }
}

private fun tabLabelRes(type: AccountListType): Int = when (type) {
    AccountListType.ASSET -> R.string.accounts_tab_asset
    AccountListType.EXPENSE -> R.string.accounts_tab_expense
    AccountListType.REVENUE -> R.string.accounts_tab_revenue
    AccountListType.LIABILITIES -> R.string.accounts_tab_liabilities
    AccountListType.ALL -> R.string.common_all
}

@Composable
private fun AccountsSearchField(query: String, onQueryChange: (String) -> Unit) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
            .focusRequester(focusRequester),
        placeholder = { Text(stringResource(R.string.accounts_search_placeholder)) },
        leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_clear))
                }
            }
        } else {
            null
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountsTabPage(
    type: AccountListType,
    tab: AccountsTabState?,
    query: String,
    primaryCurrency: Currency?,
    bottomPadding: Dp,
    onOpenAccount: (accountId: String) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onToggleInactive: () -> Unit,
) {
    val accounts = tab?.accounts ?: LoadState.Loading
    PullToRefreshBox(
        isRefreshing = tab?.isRefreshing == true,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        AnimatedContent(
            targetState = accounts,
            contentKey = { it::class },
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "accountsTab",
        ) { current ->
            when (current) {
                is LoadState.Loading -> LoadingState(skeleton = true, skeletonRows = 7)
                is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item(key = "error") {
                        ErrorState(error = current.error, onRetry = onRetry, modifier = Modifier.fillParentMaxSize())
                    }
                }
                is LoadState.Success -> {
                    val model = remember(type, current.data, query, primaryCurrency) {
                        buildAccountsTabModel(type, current.data, query, primaryCurrency)
                    }
                    AccountsList(
                        type = type,
                        model = model,
                        searching = query.isNotBlank(),
                        showInactive = tab?.showInactive == true,
                        primaryCurrency = primaryCurrency,
                        bottomPadding = bottomPadding,
                        onOpenAccount = onOpenAccount,
                        onToggleInactive = onToggleInactive,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountsList(
    type: AccountListType,
    model: AccountsTabModel,
    searching: Boolean,
    showInactive: Boolean,
    primaryCurrency: Currency?,
    bottomPadding: Dp,
    onOpenAccount: (accountId: String) -> Unit,
    onToggleInactive: () -> Unit,
) {
    val otherTitle = stringResource(R.string.common_other)
    val inactiveTitle = stringResource(R.string.common_inactive)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        // Room for the "Nový účet" FAB under the last row.
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding + 96.dp),
    ) {
        if (model.totals.isNotEmpty()) {
            item(key = "totals") {
                TotalsCard(
                    type = type,
                    totals = model.totals,
                    count = model.totalsCount,
                    withoutVirtual = model.totalsWithoutVirtual,
                    modifier = Modifier
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                        .animateItem(),
                )
            }
        }

        if (model.isEmpty) {
            item(key = "empty") {
                if (searching) {
                    EmptyState(
                        icon = Icons.Rounded.SearchOff,
                        title = stringResource(R.string.common_empty_search),
                        message = stringResource(R.string.common_empty_search_message),
                        modifier = Modifier.fillParentMaxSize(),
                    )
                } else {
                    TabEmptyState(type = type, modifier = Modifier.fillParentMaxSize())
                }
            }
            return@LazyColumn
        }

        model.sections.forEach { section ->
            val title = section.title ?: if (section.isOther) otherTitle else null
            if (title != null) {
                stickyHeader(key = "group:${section.title ?: "\u0000other"}") {
                    GroupHeader(title = title)
                }
            } else {
                item(key = "group-spacer") { Spacer(Modifier.height(8.dp)) }
            }
            accountRows(
                keyPrefix = "account",
                accounts = section.accounts,
                primaryCurrency = primaryCurrency,
                onOpenAccount = onOpenAccount,
            )
        }

        if (model.inactive.isNotEmpty()) {
            if (model.activeCount == 0 && !searching) {
                item(key = "all-inactive") {
                    Text(
                        text = stringResource(R.string.accounts_all_inactive),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 16.dp)
                            .animateItem(),
                    )
                }
            }
            if (!searching) {
                item(key = "inactive-toggle") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp, bottom = 8.dp)
                            .animateItem(),
                        contentAlignment = Alignment.Center,
                    ) {
                        FilterChip(
                            selected = showInactive,
                            onClick = onToggleInactive,
                            label = {
                                Text(stringResource(R.string.accounts_show_inactive, model.inactive.size))
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (showInactive) Icons.Rounded.Check else Icons.Rounded.VisibilityOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                                )
                            },
                        )
                    }
                }
            }
            if (searching || showInactive) {
                item(key = "inactive-header") {
                    GroupHeader(title = inactiveTitle, modifier = Modifier.animateItem())
                }
                accountRows(
                    keyPrefix = "account",
                    accounts = model.inactive,
                    primaryCurrency = primaryCurrency,
                    onOpenAccount = onOpenAccount,
                )
            }
        }
    }
}

/** Rows of one group as a segmented card. Keys stay stable when an account moves between groups. */
private fun LazyListScope.accountRows(
    keyPrefix: String,
    accounts: List<Account>,
    primaryCurrency: Currency?,
    onOpenAccount: (accountId: String) -> Unit,
) {
    itemsIndexed(accounts, key = { _, account -> "$keyPrefix:${account.id}" }) { index, account ->
        AccountRow(
            account = account,
            primaryCurrency = primaryCurrency,
            shape = segmentShape(index, accounts.size),
            onClick = { onOpenAccount(account.id) },
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 1.dp)
                .animateItem(),
        )
    }
}

@Composable
private fun GroupHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 28.dp, end = 24.dp, top = 16.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

@Composable
private fun TotalsCard(
    type: AccountListType,
    totals: List<Money>,
    count: Int,
    withoutVirtual: Boolean,
    modifier: Modifier = Modifier,
) {
    val isAssets = type == AccountListType.ASSET
    val scheme = MaterialTheme.colorScheme
    HeroCard(
        modifier = modifier.fillMaxWidth(),
        gradient = if (isAssets) {
            listOf(scheme.primaryContainer, scheme.tertiaryContainer)
        } else {
            listOf(scheme.surfaceContainerHigh, scheme.surfaceContainerHighest)
        },
        contentColor = if (isAssets) scheme.onPrimaryContainer else scheme.onSurface,
    ) {
        Text(
            text = stringResource(if (isAssets) R.string.accounts_total_assets else R.string.accounts_total_liabilities),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.alpha(0.85f),
        )
        Spacer(Modifier.height(8.dp))
        totals.forEachIndexed { index, money ->
            MoneyText(
                money = money,
                style = if (index == 0) MaterialTheme.typography.amountHero else MaterialTheme.typography.amountMedium,
            )
        }
        Spacer(Modifier.height(12.dp))
        val caption = stringResource(
            if (isAssets) R.string.accounts_total_assets_caption else R.string.accounts_total_liabilities_caption,
        )
        Text(
            text = caption + " · " + pluralStringResource(R.plurals.common_accounts_count, count, count),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.alpha(0.85f),
        )
        if (withoutVirtual) {
            Text(
                text = stringResource(R.string.accounts_total_without_limits),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.alpha(0.85f),
            )
        }
    }
}

@Composable
private fun AccountRow(
    account: Account,
    primaryCurrency: Currency?,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val subtitle = accountRowSubtitle(account)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 72.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .alpha(if (account.active) 1f else 0.6f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccountTypeIcon(account = account, size = 44.dp)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = account.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AccountBalanceText(account)
                val inPrimary = account.balanceInPrimary
                if (inPrimary != null && primaryCurrency != null && primaryCurrency.code != account.currency.code) {
                    Text(
                        text = stringResource(R.string.accounts_in_primary, moneyString(inPrimary, primaryCurrency)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Balance of a row: assets as they are (negative in the expense colour), liabilities signed and coloured by sign
 * (negative = debt), expense and revenue accounts as the plain cumulative amount.
 */
@Composable
private fun AccountBalanceText(account: Account) {
    val style = MaterialTheme.typography.amountListItem
    when (account.type) {
        AccountType.LIABILITY -> MoneyText(
            amount = account.balance,
            currency = account.currency,
            style = style,
            colorBySign = true,
        )
        AccountType.EXPENSE, AccountType.REVENUE -> MoneyText(
            amount = account.balance.abs(),
            currency = account.currency,
            style = style,
        )
        else -> MoneyText(
            amount = account.balance,
            currency = account.currency,
            style = style,
            color = if (account.balance.signum() < 0) MaterialTheme.financeColors.expense else Color.Unspecified,
        )
    }
}

/**
 * "Spořicí účet · CZ65 … 5399", "Hypotéka · dlužím", "…6789/0800" or "Poslední pohyb 3. 12. 2026". An asset role that
 * only repeats the account's name is left out.
 */
@Composable
private fun accountRowSubtitle(account: Account): String? {
    val parts = ArrayList<String>(3)
    when (account.type) {
        AccountType.ASSET -> accountSubtitleUnlessName(account)?.let { parts += it }
        AccountType.LIABILITY -> parts += accountKindText(account)
        else -> Unit
    }
    shortAccountNumber(account)?.let { parts += it }
    if (parts.isEmpty()) {
        account.lastActivity?.let {
            parts += stringResource(R.string.accounts_last_activity_short, formatDate(it.toLocalDate()))
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
private fun TabEmptyState(type: AccountListType, modifier: Modifier = Modifier) {
    val (icon, title, message) = when (type) {
        AccountListType.EXPENSE -> Triple(
            Icons.Rounded.Storefront,
            R.string.accounts_empty_expense_title,
            R.string.accounts_empty_expense_message,
        )
        AccountListType.REVENUE -> Triple(
            Icons.Rounded.Work,
            R.string.accounts_empty_revenue_title,
            R.string.accounts_empty_revenue_message,
        )
        AccountListType.LIABILITIES -> Triple(
            Icons.Rounded.CreditScore,
            R.string.accounts_empty_liabilities_title,
            R.string.accounts_empty_liabilities_message,
        )
        AccountListType.ASSET, AccountListType.ALL -> Triple(
            Icons.Rounded.AccountBalance,
            R.string.accounts_empty_asset_title,
            R.string.accounts_empty_asset_message,
        )
    }
    EmptyState(
        icon = icon,
        title = stringResource(title),
        message = stringResource(message),
        modifier = modifier,
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------------------------------------------

internal val PreviewCzk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2, name = "Česká koruna")
internal val PreviewEur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2, name = "Euro")

internal fun previewAccount(
    id: String,
    name: String,
    balance: String,
    type: AccountType = AccountType.ASSET,
    role: String? = "defaultAsset",
    currency: Currency = PreviewCzk,
    active: Boolean = true,
    iban: String? = null,
    accountNumber: String? = null,
    liabilityType: String? = null,
    liabilityDirection: String? = null,
    group: String? = null,
    order: Int? = null,
    notes: String? = null,
): Account = Account(
    id = id,
    name = name,
    type = type,
    role = if (type == AccountType.ASSET) role else null,
    currency = currency,
    balance = BigDecimal(balance),
    balanceInPrimary = if (currency.code == "EUR") BigDecimal(balance).multiply(BigDecimal("24.3")) else null,
    active = active,
    includeInNetWorth = true,
    accountNumber = accountNumber,
    iban = iban,
    liabilityType = liabilityType,
    liabilityDirection = liabilityDirection,
    notes = notes,
    lastActivity = OffsetDateTime.parse("2026-12-08T10:15:00+01:00"),
    order = order,
    groupTitle = group,
)

private val PreviewAssets = listOf(
    previewAccount("1", "Běžný účet", "48250.32", iban = "CZ6508000000192000145399", group = "Banka", order = 1),
    previewAccount("2", "Spořicí účet", "215000", role = "savingAsset", accountNumber = "2001234567/2010", group = "Banka", order = 2),
    previewAccount("3", "Peněženka", "1840", role = "cashWalletAsset", order = 3),
    previewAccount("4", "Kreditní karta", "-6420.50", role = "ccAsset", order = 4),
    previewAccount("5", "Účet v eurech", "1250.40", currency = PreviewEur, order = 5),
    previewAccount("6", "Starý účet", "0", active = false, order = 6),
)

private val PreviewLiabilities = listOf(
    previewAccount(
        "7", "Hypotéka", "-2350000", type = AccountType.LIABILITY,
        liabilityType = "mortgage", liabilityDirection = "debit",
    ),
    previewAccount(
        "8", "Půjčka kamarádovi", "15000", type = AccountType.LIABILITY,
        liabilityType = "debt", liabilityDirection = "credit",
    ),
)

@Preview(showBackground = true, heightDp = 860)
@Composable
private fun AccountsContentPreview() {
    LampyrisTheme(dynamicColor = false) {
        AccountsContent(
            state = AccountsUiState(
                tabs = mapOf(AccountListType.ASSET to AccountsTabState(LoadState.Success(PreviewAssets))),
                primaryCurrency = PreviewCzk,
            ),
            onOpenAccount = {},
            onAddAccount = {},
            onTabVisible = {},
            onRefresh = {},
            onRetry = {},
            onToggleInactive = {},
            onSearchActiveChange = {},
            onQueryChange = {},
            onErrorShown = {},
        )
    }
}

@Preview(showBackground = true, heightDp = 600)
@Composable
private fun AccountsLiabilitiesPreview() {
    LampyrisTheme(dynamicColor = false) {
        Surface {
            AccountsList(
                type = AccountListType.LIABILITIES,
                model = buildAccountsTabModel(AccountListType.LIABILITIES, PreviewLiabilities, "", PreviewCzk),
                searching = false,
                showInactive = false,
                primaryCurrency = PreviewCzk,
                bottomPadding = 0.dp,
                onOpenAccount = {},
                onToggleInactive = {},
            )
        }
    }
}
