package cz.vymak.lampyris.ui.groups

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.Savings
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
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
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.ObjectGroup
import cz.vymak.lampyris.domain.model.ObjectGroupMembers
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.budgets.GroupGap
import cz.vymak.lampyris.ui.budgets.TransientErrorEffect
import cz.vymak.lampyris.ui.budgets.UpdatingIndicator
import cz.vymak.lampyris.ui.budgets.groupedShape
import cz.vymak.lampyris.ui.budgets.kind
import cz.vymak.lampyris.ui.budgets.paddingExceptBottom
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.AccountTypeIcon
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.accountSubtitle
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.components.repeatFrequencyLabel
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountListItem
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Detail of one object group: its members as sections Účty, Kategorie, Pokladničky and Pravidelné platby. Accounts and
 * categories open their detail. The top bar renames the group or deletes it (after a confirmation; members stay,
 * only without a group).
 */
@Composable
fun ObjectGroupDetailScreen(
    groupId: String,
    onBack: () -> Unit,
    onOpenAccount: (String) -> Unit,
    onOpenCategory: (String) -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: ObjectGroupDetailViewModel = viewModel(key = "object-group-detail-$groupId") {
        ObjectGroupDetailViewModel(container.repository, container.management, groupId)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val rename by viewModel.rename.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val currentOnBack by rememberUpdatedState(onBack)
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message = when (event) {
                GroupsEvent.Deleted -> {
                    currentOnBack()
                    null
                }
                is GroupsEvent.Renamed -> resources.getString(R.string.groups_renamed, event.title)
                is GroupsEvent.DeleteFailed -> resources.getString(
                    R.string.groups_delete_failed,
                    errorMessage(resources, event.error),
                )
                is GroupsEvent.MoveFailed -> errorMessage(resources, event.error)
            }
            if (message != null) {
                launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Long)
                }
            }
        }
    }

    val detail = state.content.dataOrNull
    ObjectGroupDetailContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onOpenAccount = onOpenAccount,
        onOpenCategory = onOpenCategory,
        topBarActions = {
            val enabled = detail != null && !state.deleting
            IconButton(onClick = viewModel::startRename, enabled = enabled) {
                Icon(
                    imageVector = Icons.Rounded.DriveFileRenameOutline,
                    contentDescription = stringResource(R.string.groups_rename),
                )
            }
            IconButton(onClick = { confirmDelete = true }, enabled = enabled) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.groups_delete),
                )
            }
        },
    )

    rename?.let { renameState ->
        GroupRenameDialog(
            state = renameState,
            otherTitles = detail?.otherTitles.orEmpty(),
            onSave = viewModel::saveRename,
            onInputChange = viewModel::onRenameInputChange,
            onDismiss = viewModel::dismissRename,
        )
    }

    if (confirmDelete && detail != null) {
        val count = detail.memberCount
        ConfirmDialog(
            title = stringResource(R.string.groups_delete_title),
            text = if (count == 0) {
                stringResource(R.string.groups_delete_text_empty, detail.group.title)
            } else {
                stringResource(R.string.groups_delete_text, detail.group.title, count)
            },
            confirmLabel = stringResource(R.string.common_delete),
            destructive = true,
            icon = Icons.Rounded.DeleteOutline,
            onConfirm = {
                confirmDelete = false
                viewModel.delete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** Stateless content of [ObjectGroupDetailScreen]; [topBarActions] holds rename and delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObjectGroupDetailContent(
    state: ObjectGroupDetailUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onOpenAccount: (String) -> Unit,
    onOpenCategory: (String) -> Unit,
    modifier: Modifier = Modifier,
    topBarActions: @Composable RowScope.() -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    TransientErrorEffect(state.transientError, snackbarHostState, onTransientErrorShown)
    val title = state.content.dataOrNull?.group?.title ?: stringResource(R.string.groups_detail_title)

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
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .paddingExceptBottom(innerPadding, LocalLayoutDirection.current),
        ) {
            UpdatingIndicator(visible = state.deleting)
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
                    label = "objectGroupDetailContent",
                ) { content ->
                    when (content) {
                        is LoadState.Loading -> GroupDetailSkeleton()
                        is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "error") {
                                ErrorState(
                                    error = content.error,
                                    onRetry = onRetry,
                                    modifier = Modifier.fillParentMaxSize(),
                                )
                            }
                        }
                        is LoadState.Success -> GroupDetailList(
                            detail = content.data,
                            dimmed = state.deleting,
                            bottomPadding = innerPadding.calculateBottomPadding(),
                            onOpenAccount = onOpenAccount,
                            onOpenCategory = onOpenCategory,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupDetailList(
    detail: ObjectGroupDetail,
    dimmed: Boolean,
    bottomPadding: Dp,
    onOpenAccount: (String) -> Unit,
    onOpenCategory: (String) -> Unit,
) {
    val members = detail.members
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .alpha(if (dimmed) 0.5f else 1f),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        item(key = "header", contentType = "header") {
            GroupHeaderCard(group = detail.group, memberCount = detail.memberCount)
        }
        if (members.isEmpty) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.Workspaces,
                    title = stringResource(R.string.groups_detail_empty_title),
                    message = stringResource(R.string.groups_detail_empty_message),
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
        memberSection(
            key = "accounts",
            titleRes = R.string.common_accounts,
            items = members.accounts,
            itemKey = { it.id },
        ) { account, shape, modifier ->
            AccountMemberRow(account = account, shape = shape, onClick = { onOpenAccount(account.id) }, modifier = modifier)
        }
        memberSection(
            key = "categories",
            titleRes = R.string.common_categories,
            items = members.categories,
            itemKey = { it.id },
        ) { category, shape, modifier ->
            CategoryMemberRow(category = category, shape = shape, onClick = { onOpenCategory(category.id) }, modifier = modifier)
        }
        memberSection(
            key = "piggy",
            titleRes = R.string.common_piggy_banks,
            items = members.piggyBanks,
            itemKey = { it.id },
        ) { piggyBank, shape, modifier ->
            PiggyBankMemberRow(piggyBank = piggyBank, shape = shape, modifier = modifier)
        }
        memberSection(
            key = "subscriptions",
            titleRes = R.string.groups_section_subscriptions,
            items = members.subscriptions,
            itemKey = { it.id },
        ) { subscription, shape, modifier ->
            SubscriptionMemberRow(subscription = subscription, shape = shape, modifier = modifier)
        }
    }
}

/** A titled section of grouped rows; nothing when [items] is empty. */
private fun <T> LazyListScope.memberSection(
    key: String,
    titleRes: Int,
    items: List<T>,
    itemKey: (T) -> String,
    row: @Composable (item: T, shape: Shape, modifier: Modifier) -> Unit,
) {
    if (items.isEmpty()) return
    item(key = "header-$key", contentType = "section") {
        SectionHeader(
            title = "${stringResource(titleRes)} (${items.size})",
            modifier = Modifier.animateItem(),
            contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 24.dp, bottom = 8.dp),
        )
    }
    itemsIndexed(items = items, key = { _, item -> "$key-${itemKey(item)}" }, contentType = { _, _ -> key }) { index, item ->
        row(
            item,
            groupedShape(index, items.size),
            Modifier
                .animateItem()
                .padding(top = if (index == 0) 0.dp else GroupGap),
        )
    }
}

@Composable
private fun GroupHeaderCard(group: ObjectGroup, memberCount: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(
                icon = Icons.Rounded.Workspaces,
                contentDescription = null,
                size = 56.dp,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = group.title, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = pluralStringResource(R.plurals.common_items_count, memberCount, memberCount) +
                        " · " + stringResource(R.string.groups_position_description, group.order),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Common row layout of a member: leading icon, title and supporting text, optional trailing content. */
@Composable
private fun MemberRow(
    shape: Shape,
    onClick: (() -> Unit)?,
    leading: @Composable () -> Unit,
    title: String,
    supporting: String?,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .heightIn(min = 64.dp)
                .padding(start = 16.dp, end = if (onClick != null) 12.dp else 20.dp, top = 12.dp, bottom = 12.dp)
                .alpha(if (dimmed) 0.6f else 1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!supporting.isNullOrBlank()) {
                    Text(
                        text = supporting,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(12.dp))
                trailing()
            }
            if (onClick != null) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            content = content,
        )
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            content = content,
        )
    }
}

@Composable
private fun AccountMemberRow(account: Account, shape: Shape, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val subtitle = accountSubtitle(account).let { base ->
        if (account.active) base else base + " · " + stringResource(R.string.common_inactive)
    }
    MemberRow(
        shape = shape,
        onClick = onClick,
        leading = { AccountTypeIcon(account = account) },
        title = account.name,
        supporting = subtitle,
        dimmed = !account.active,
        modifier = modifier,
        trailing = {
            MoneyText(
                amount = account.balance,
                currency = account.currency,
                style = MaterialTheme.typography.amountListItem,
            )
        },
    )
}

@Composable
private fun CategoryMemberRow(category: Category, shape: Shape, onClick: () -> Unit, modifier: Modifier = Modifier) {
    MemberRow(
        shape = shape,
        onClick = onClick,
        leading = { CircleIcon(icon = Icons.Rounded.Category, contentDescription = null) },
        title = category.name,
        supporting = category.notes?.lineSequence()?.firstOrNull { it.isNotBlank() },
        modifier = modifier,
    )
}

@Composable
private fun PiggyBankMemberRow(piggyBank: PiggyBank, shape: Shape, modifier: Modifier = Modifier) {
    val current = moneyString(piggyBank.currentAmount, piggyBank.currency)
    val target = piggyBank.targetAmount?.takeIf { it.signum() > 0 }
    MemberRow(
        shape = shape,
        onClick = null,
        leading = { CircleIcon(icon = Icons.Rounded.Savings, contentDescription = null) },
        title = piggyBank.name,
        supporting = if (target != null) {
            stringResource(R.string.groups_piggy_progress, current, moneyString(target, piggyBank.currency))
        } else {
            stringResource(R.string.groups_piggy_saved, current)
        },
        dimmed = !piggyBank.active,
        modifier = modifier,
    )
}

@Composable
private fun SubscriptionMemberRow(subscription: Subscription, shape: Shape, modifier: Modifier = Modifier) {
    val frequency = repeatFrequencyLabel(subscription.repeatFrequency)
    MemberRow(
        shape = shape,
        onClick = null,
        leading = { CircleIcon(icon = Icons.Rounded.EventRepeat, contentDescription = null) },
        title = subscription.name,
        supporting = if (subscription.active) frequency else frequency + " · " + stringResource(R.string.common_inactive),
        dimmed = !subscription.active,
        modifier = modifier,
        trailing = {
            if (subscription.amountMin.compareTo(subscription.amountMax) == 0) {
                MoneyText(
                    amount = subscription.amountMax,
                    currency = subscription.currency,
                    style = MaterialTheme.typography.amountListItem,
                )
            } else {
                Text(
                    text = stringResource(
                        R.string.groups_amount_range,
                        moneyString(subscription.amountMin, subscription.currency),
                        moneyString(subscription.amountMax, subscription.currency),
                    ),
                    style = MaterialTheme.typography.amountListItem,
                    maxLines = 1,
                )
            }
        },
    )
}

@Composable
private fun GroupDetailSkeleton() {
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
                .height(96.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        Spacer(Modifier.height(24.dp))
        SkeletonList(rows = 5)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

private fun previewDetail(): ObjectGroupDetail {
    val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2, name = "Česká koruna")
    val account = Account(
        id = "1", name = "Běžný účet", type = AccountType.ASSET, role = "defaultAsset", currency = czk,
        balance = BigDecimal("48210.50"), balanceInPrimary = null, active = true, includeInNetWorth = true,
        accountNumber = null, iban = null, liabilityType = null, liabilityDirection = null, notes = null,
        lastActivity = null, order = 1, groupTitle = "Domácnost", groupId = "1",
    )
    return ObjectGroupDetail(
        group = ObjectGroup(id = "1", title = "Domácnost", order = 1),
        members = ObjectGroupMembers(
            accounts = listOf(
                account,
                account.copy(id = "2", name = "Spořicí účet", role = "savingAsset", balance = BigDecimal("125000")),
            ),
            categories = listOf(
                Category(id = "5", name = "Potraviny", spent = emptyList(), earned = emptyList(), notes = "Nákupy jídla"),
                Category(id = "6", name = "Energie", spent = emptyList(), earned = emptyList(), notes = null),
            ),
            piggyBanks = listOf(
                PiggyBank(
                    id = "7", name = "Nová pračka", currency = czk, targetAmount = BigDecimal("15000"),
                    currentAmount = BigDecimal("6200"), leftToSave = BigDecimal("8800"), percentage = 41.3,
                    startDate = null, targetDate = LocalDate.of(2027, 3, 1), accounts = emptyList(),
                    groupTitle = "Domácnost", notes = null, active = true, order = 1,
                ),
            ),
            subscriptions = listOf(
                Subscription(
                    id = "8", name = "Internet", currency = czk, amountMin = BigDecimal("499"), amountMax = BigDecimal("499"),
                    date = null, endDate = null, repeatFrequency = "monthly", skip = 0, active = true, payDates = emptyList(),
                    paidDates = emptyList(), nextExpectedMatch = null, notes = null, groupTitle = "Domácnost",
                ),
            ),
        ),
        otherTitles = listOf("Dovolená"),
    )
}

@Preview(name = "Detail skupiny", showBackground = true, heightDp = 1100)
@Composable
private fun ObjectGroupDetailPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        ObjectGroupDetailContent(
            state = ObjectGroupDetailUiState(content = LoadState.Success(previewDetail())),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onOpenAccount = {},
            onOpenCategory = {},
        )
    }
}

@Preview(name = "Detail skupiny – prázdná, tmavé", showBackground = true, heightDp = 800)
@Composable
private fun ObjectGroupDetailEmptyPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        val detail = previewDetail()
        ObjectGroupDetailContent(
            state = ObjectGroupDetailUiState(
                content = LoadState.Success(
                    detail.copy(members = ObjectGroupMembers(emptyList(), emptyList(), emptyList(), emptyList())),
                ),
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onOpenAccount = {},
            onOpenCategory = {},
        )
    }
}
