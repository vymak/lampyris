package cz.vymak.lampyris.ui.recurrences

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AddTask
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.SportsScore
import androidx.compose.material.icons.rounded.Weekend
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceTransaction
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.components.transactionTypeIcon
import cz.vymak.lampyris.ui.components.transactionTypeLabel
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatRelativeDays
import cz.vymak.lampyris.ui.format.weekdayName
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Detail of one recurring transaction: amount, accounts and classification, the schedule with its next occurrences,
 * the end condition and the transactions it already created (paged). Pausing/resuming, "Vytvořit teď" (the transaction
 * of one occurrence right away, after choosing the date and confirming) and deleting happen here; [onEdit] opens the
 * editor (only for recurrences with one schedule and one part, otherwise the app explains that they can be edited
 * only in the Firefly III web UI). [onOpenTransaction] also opens a transaction just created by "Vytvořit teď" (from
 * the snackbar). [onDeleted] is called after a confirmed, successful delete.
 */
@Composable
fun RecurrenceDetailScreen(
    recurrenceId: String,
    onBack: () -> Unit,
    onEdit: (recurrenceId: String) -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onDeleted: () -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: RecurrenceDetailViewModel = viewModel(key = "recurrence-detail-$recurrenceId") {
        RecurrenceDetailViewModel(
            repository = container.repository,
            management = container.management,
            recurrenceId = recurrenceId,
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val currentOnDeleted by rememberUpdatedState(onDeleted)
    val currentOnOpenTransaction by rememberUpdatedState(onOpenTransaction)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                RecurrenceDetailEvent.Deleted -> currentOnDeleted()
                is RecurrenceDetailEvent.ActiveChanged -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        resources.getString(if (event.active) R.string.recur_activated else R.string.recur_deactivated),
                    )
                }
                is RecurrenceDetailEvent.Triggered -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = snackbarHostState.showSnackbar(
                        message = resources.getString(R.string.recur_trigger_done),
                        actionLabel = resources.getString(R.string.recur_trigger_open),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) currentOnOpenTransaction(event.transactionId)
                }
                is RecurrenceDetailEvent.NothingCreated -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = resources.getString(R.string.recur_trigger_nothing),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
                is RecurrenceDetailEvent.Failure -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(errorMessage(resources, event.error), withDismissAction = true)
                }
            }
        }
    }

    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
    var showWebOnlyDialog by rememberSaveable { mutableStateOf(false) }
    // "Vytvořit teď": epoch day the date dialog starts with, then the chosen date waiting for confirmation (null = closed).
    var triggerStartDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var triggerConfirmDay by rememberSaveable { mutableStateOf<Long?>(null) }
    // Requested new "active" value waiting for the user to accept flattened notes (null = no dialog).
    val recurrence = (state.content as? LoadState.Success)?.data

    RecurrenceDetailContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onEdit = {
            val current = recurrence ?: return@RecurrenceDetailContent
            if (current.isEditableInApp) onEdit(current.id) else showWebOnlyDialog = true
        },
        onDelete = { showDeleteDialog = true },
        onTrigger = {
            val current = recurrence ?: return@RecurrenceDetailContent
            val created = createdTransactionDates(state.transactions.items)
            triggerStartDay = current.defaultTriggerDate(state.today, created, state.triggeredDates).toEpochDay()
        },
        onActiveChange = viewModel::setActive,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        onRetryLoadMore = viewModel::retryLoadMore,
        onOpenTransaction = onOpenTransaction,
    )

    if (showDeleteDialog && recurrence != null) {
        ConfirmDialog(
            title = stringResource(R.string.recur_delete_title),
            text = stringResource(R.string.recur_delete_text, recurrence.title),
            confirmLabel = stringResource(R.string.common_delete),
            destructive = true,
            icon = Icons.Rounded.DeleteForever,
            onConfirm = {
                showDeleteDialog = false
                viewModel.delete()
            },
            onDismiss = { showDeleteDialog = false },
        )
    }
    val startDay = triggerStartDay
    if (startDay != null && recurrence != null) {
        val createdDates = remember(state.transactions.items) { createdTransactionDates(state.transactions.items) }
        TriggerDateDialog(
            recurrence = recurrence,
            initialDate = LocalDate.ofEpochDay(startDay),
            today = state.today,
            issueOf = { date -> recurrence.triggerDateIssue(date, createdDates, state.triggeredDates) },
            onDismiss = { triggerStartDay = null },
            onContinue = { date ->
                triggerStartDay = null
                triggerConfirmDay = date.toEpochDay()
            },
        )
    }
    val confirmDay = triggerConfirmDay
    if (confirmDay != null && recurrence != null) {
        val date = LocalDate.ofEpochDay(confirmDay)
        val amount = recurrence.amount()
        val description = recurrence.transactions.singleOrNull()?.description?.takeIf { it.isNotBlank() } ?: recurrence.title
        ConfirmDialog(
            title = stringResource(R.string.recur_trigger_confirm_title),
            text = stringResource(
                recurrence.triggerConfirmText(offline = LocalOfflineData.current),
                description,
                amount.currency?.let { moneyString(amount.amount, it) } ?: amount.amount.toPlainString(),
                formatDate(date),
            ),
            confirmLabel = stringResource(R.string.recur_trigger_confirm),
            icon = Icons.Rounded.AddTask,
            onConfirm = {
                triggerConfirmDay = null
                viewModel.trigger(date)
            },
            onDismiss = { triggerConfirmDay = null },
        )
    }
    if (showWebOnlyDialog) {
        AlertDialog(
            onDismissRequest = { showWebOnlyDialog = false },
            icon = { Icon(imageVector = Icons.Rounded.Info, contentDescription = null) },
            title = { Text(stringResource(R.string.recur_web_only_title)) },
            text = { Text(stringResource(R.string.recur_web_only)) },
            confirmButton = {
                TextButton(onClick = { showWebOnlyDialog = false }) { Text(stringResource(R.string.common_ok)) }
            },
        )
    }
}

/** Stateless content of [RecurrenceDetailScreen] (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecurrenceDetailContent(
    state: RecurrenceDetailUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTrigger: () -> Unit,
    onActiveChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val recurrence = (state.content as? LoadState.Success)?.data
    // Leaving during a delete would cancel it half-way (e.g. members detached, group kept); leaving during "Vytvořit
    // teď" would cancel the request with an unknown outcome.
    val blockLeaving = state.deleting || state.triggering
    BackHandler(enabled = blockLeaving) {}
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = {
                    Text(
                        text = recurrence?.title ?: stringResource(R.string.recur_detail_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !blockLeaving) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    if (recurrence != null) {
                        IconButton(onClick = onEdit, enabled = !state.busy) {
                            Icon(imageVector = Icons.Rounded.Edit, contentDescription = stringResource(R.string.common_edit))
                        }
                        OverflowMenu(enabled = !state.busy, onDelete = onDelete)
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
        ) {
            BusyIndicator(visible = state.busy)
            AnimatedContent(
                targetState = state.content,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                contentKey = { it::class },
                label = "recurrenceDetailContent",
            ) { content ->
                when (content) {
                    is LoadState.Loading -> DetailSkeleton(bottomPadding = innerPadding.calculateBottomPadding())
                    is LoadState.Error -> ErrorState(
                        error = content.error,
                        onRetry = onRetry,
                        modifier = Modifier.padding(bottom = innerPadding.calculateBottomPadding()),
                    )
                    is LoadState.Success -> DetailList(
                        recurrence = content.data,
                        state = state,
                        bottomPadding = innerPadding.calculateBottomPadding(),
                        onActiveChange = onActiveChange,
                        onTrigger = onTrigger,
                        onRefresh = onRefresh,
                        onLoadMore = onLoadMore,
                        onRetryLoadMore = onRetryLoadMore,
                        onOpenTransaction = onOpenTransaction,
                    )
                }
            }
        }
    }
}

/** A thin progress bar under the top bar while pausing/resuming, "Vytvořit teď" or deleting is running. */
@Composable
private fun BusyIndicator(visible: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp),
    ) {
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun OverflowMenu(enabled: Boolean, onDelete: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(imageVector = Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.common_more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.recur_delete), color = MaterialTheme.colorScheme.error) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                onClick = {
                    expanded = false
                    onDelete()
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailList(
    recurrence: Recurrence,
    state: RecurrenceDetailUiState,
    bottomPadding: Dp,
    onActiveChange: (Boolean) -> Unit,
    onTrigger: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onOpenTransaction: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val transactions = state.transactions
    RecurrenceLoadMoreEffect(listState = listState, canLoadMore = transactions.canLoadMore, onLoadMore = onLoadMore)
    val editable = recurrence.isEditableInApp
    val upcoming = remember(recurrence, state.today) { recurrence.upcomingOccurrences(state.today) }
    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .widthIn(max = RecurrenceMaxWidth)
                .fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding + 24.dp),
        ) {
            item(key = "header") {
                HeaderCard(recurrence = recurrence, modifier = Modifier.padding(horizontal = 16.dp))
            }
            item(key = "active") {
                ActiveCard(
                    active = recurrence.active,
                    editable = editable,
                    enabled = editable && !state.busy,
                    onActiveChange = onActiveChange,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                )
            }
            if (!editable) {
                item(key = "webOnly") {
                    InfoBanner(
                        text = stringResource(R.string.recur_web_only),
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                    )
                }
            }
            if (recurrence.transactions.size > 1) {
                item(key = "parts") {
                    PartsCard(recurrence = recurrence, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
                }
            }
            item(key = "schedule") {
                ScheduleCard(
                    recurrence = recurrence,
                    upcoming = upcoming,
                    today = state.today,
                    triggerEnabled = !state.busy,
                    onTrigger = onTrigger,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                )
            }
            val notes = recurrence.notes
            if (!notes.isNullOrBlank()) {
                item(key = "notes") {
                    DetailCard(
                        title = stringResource(R.string.common_notes),
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                    ) {
                        Text(text = notes, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            item(key = "createdHeader") {
                SectionHeader(
                    title = stringResource(R.string.recur_created_transactions),
                    contentPadding = PaddingValues(start = 20.dp, end = 4.dp, top = 20.dp, bottom = 0.dp),
                )
            }
            if (transactions.items.isEmpty() && transactions.endReached) {
                item(key = "createdEmpty") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ReceiptLong,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = stringResource(R.string.recur_created_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(transactions.items, key = { "tx-" + it.id }, contentType = { "transaction" }) { group ->
                TransactionListItem(
                    group = group,
                    onClick = { onOpenTransaction(group.id) },
                    showDate = true,
                    modifier = Modifier.animateItem(),
                )
            }
            if (transactions.loadingMore || transactions.error != null) {
                item(key = "createdFooter") {
                    RecurrencePagingFooter(
                        loading = transactions.loadingMore,
                        error = transactions.error,
                        onRetry = onRetryLoadMore,
                    )
                }
            }
        }
    }
}

// ---- Cards ----

/** A rounded card on surfaceContainerLow with a small heading. */
@Composable
private fun DetailCard(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(bottom = 4.dp)
                        .semantics { heading() },
                )
            }
            content()
        }
    }
}

/** Type, amount, own description, accounts and classification on a container tinted by the transaction type. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeaderCard(recurrence: Recurrence, modifier: Modifier = Modifier) {
    val finance = MaterialTheme.financeColors
    val type = recurrence.type
    val container = finance.containerForType(type)
    val content = finance.onContainerForType(type)
    val amount = recurrence.amount()
    val transaction = recurrence.transactions.firstOrNull()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = container,
        contentColor = content,
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = transactionTypeIcon(type), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = transactionTypeLabel(type),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                if (!recurrence.active) {
                    StatusPill(text = stringResource(R.string.recur_paused), icon = Icons.Rounded.PauseCircle)
                }
            }
            if (amount.currency != null) {
                MoneyText(
                    amount = amount.amount,
                    currency = amount.currency,
                    type = type,
                    color = content,
                    style = MaterialTheme.typography.amountHero,
                )
            }
            val description = recurrence.description
            if (!description.isNullOrBlank()) {
                Text(text = description, style = MaterialTheme.typography.bodyMedium)
            }
            if (transaction != null) {
                AccountsLine(transaction = transaction)
                if (transaction.description != recurrence.title) {
                    Text(
                        text = stringResource(R.string.recur_tx_description_value, transaction.description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = content.copy(alpha = 0.85f),
                    )
                }
                val chips = classificationChips(transaction)
                if (chips.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        chips.forEach { (icon, text) ->
                            StatusPill(
                                text = text,
                                icon = icon,
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountsLine(transaction: RecurrenceTransaction) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = accountDisplayName(transaction.sourceName),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = stringResource(R.string.recur_to),
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .size(18.dp),
        )
        Text(
            text = accountDisplayName(transaction.destinationName),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
private fun classificationChips(transaction: RecurrenceTransaction): List<Pair<ImageVector, String>> {
    val chips = ArrayList<Pair<ImageVector, String>>()
    transaction.categoryName?.takeIf { it.isNotBlank() }?.let { chips += Icons.Rounded.Category to it }
    transaction.budgetName?.takeIf { it.isNotBlank() }?.let { chips += Icons.Rounded.DonutLarge to it }
    transaction.subscriptionName?.takeIf { it.isNotBlank() }?.let { chips += Icons.Rounded.EventRepeat to it }
    transaction.tags.filter { it.isNotBlank() }.forEach { chips += Icons.Rounded.Sell to it }
    return chips
}

/** "Aktivní" with a switch (pause / resume); read-only for recurrences the app cannot edit. */
@Composable
private fun ActiveCard(
    active: Boolean,
    editable: Boolean,
    enabled: Boolean,
    onActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 72.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (active) Icons.Rounded.PlayCircle else Icons.Rounded.PauseCircle,
                contentDescription = null,
                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = stringResource(R.string.common_active), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = stringResource(if (active) R.string.recur_active_on else R.string.recur_active_off),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            if (editable) {
                Switch(checked = active, onCheckedChange = onActiveChange, enabled = enabled)
            }
        }
    }
}

/** The parts (transactions) of a split recurrence, read-only. */
@Composable
private fun PartsCard(recurrence: Recurrence, modifier: Modifier = Modifier) {
    DetailCard(title = stringResource(R.string.recur_parts), modifier = modifier) {
        recurrence.transactions.forEachIndexed { index, transaction ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = transaction.description,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.recur_from_to,
                            accountDisplayName(transaction.sourceName),
                            accountDisplayName(transaction.destinationName),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val currency = transaction.currency
                if (currency != null) {
                    Spacer(Modifier.width(12.dp))
                    MoneyText(
                        amount = transaction.amount,
                        currency = currency,
                        type = recurrence.type,
                        style = MaterialTheme.typography.amountListItem,
                    )
                }
            }
        }
    }
}

/**
 * Repetitions, weekend handling, first date, end condition, rules flag, the next occurrences and, for an active
 * recurrence, "Vytvořit teď".
 */
@Composable
private fun ScheduleCard(
    recurrence: Recurrence,
    upcoming: List<LocalDate>,
    today: LocalDate,
    triggerEnabled: Boolean,
    onTrigger: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DetailCard(title = stringResource(R.string.recur_section_schedule), modifier = modifier) {
        recurrence.repetitions.forEach { repetition ->
            LabeledValue(
                label = stringResource(R.string.recur_field_repetition),
                value = repetitionText(repetition),
                icon = Icons.Rounded.EventRepeat,
            )
            LabeledValue(
                label = stringResource(R.string.recur_field_weekend),
                value = stringResource(weekendLabelRes(repetition.weekend)),
                icon = Icons.Rounded.Weekend,
            )
        }
        LabeledValue(
            label = stringResource(R.string.recur_field_first_date),
            value = formatDate(recurrence.firstDate),
            icon = Icons.Rounded.Event,
        )
        LabeledValue(
            label = stringResource(R.string.recur_section_end),
            value = endConditionText(recurrence.repeatUntil, recurrence.nrOfRepetitions),
            icon = Icons.Rounded.SportsScore,
        )
        recurrence.latestDate?.let { latest ->
            LabeledValue(
                label = stringResource(R.string.recur_latest_date),
                value = formatDate(latest),
                icon = Icons.Rounded.History,
            )
        }
        LabeledValue(
            label = stringResource(R.string.recur_field_apply_rules),
            value = stringResource(if (recurrence.applyRules) R.string.common_yes else R.string.common_no),
            icon = Icons.Rounded.AutoFixHigh,
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Text(
            text = stringResource(R.string.recur_next_occurrences),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        when {
            !recurrence.active -> OccurrenceHint(stringResource(R.string.recur_no_occurrences_inactive))
            upcoming.isEmpty() -> OccurrenceHint(stringResource(R.string.recur_no_occurrences))
            else -> upcoming.forEach { date -> OccurrenceRow(date = date, today = today) }
        }
        // Not for a paused recurrence: the server would create nothing.
        if (recurrence.active) {
            FilledTonalButton(
                onClick = onTrigger,
                enabled = triggerEnabled,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddTask,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.recur_trigger_action))
            }
            Text(
                text = stringResource(R.string.recur_trigger_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OccurrenceHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

@Composable
private fun OccurrenceRow(date: LocalDate, today: LocalDate) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.EventAvailable,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = formatDate(date), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = weekdayName(date.dayOfWeek).replaceFirstChar { it.uppercaseChar() },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        StatusPill(
            text = formatRelativeDays(date, today),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun DetailSkeleton(bottomPadding: Dp) {
    val progress = rememberShimmerProgress()
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = RecurrenceMaxWidth)
                .fillMaxSize()
                .verticalScroll(rememberScrollState(), enabled = false)
                .padding(top = 8.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SkeletonBlock(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .height(188.dp),
                shape = MaterialTheme.shapes.extraLarge,
                progress = progress,
            )
            SkeletonBlock(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .height(72.dp),
                shape = MaterialTheme.shapes.large,
                progress = progress,
            )
            SkeletonBlock(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .height(320.dp),
                shape = MaterialTheme.shapes.large,
                progress = progress,
            )
            SkeletonList(rows = 3)
        }
    }
}

// ---- Previews ----

@Composable
private fun DetailPreview(recurrence: Recurrence, dark: Boolean = false) {
    LampyrisTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) {
        RecurrenceDetailContent(
            state = RecurrenceDetailUiState(
                today = RecurrencePreviewToday,
                content = LoadState.Success(recurrence),
                transactions = CreatedTransactions(endReached = true),
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onEdit = {},
            onDelete = {},
            onTrigger = {},
            onActiveChange = {},
            onRefresh = {},
            onRetry = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onOpenTransaction = {},
        )
    }
}

@Preview(name = "Detail opakované transakce", showBackground = true, heightDp = 1500)
@Composable
private fun RecurrenceDetailPreview() {
    DetailPreview(
        previewRecurrence(
            id = "1",
            title = "Nájem",
            type = TransactionType.WITHDRAWAL,
            amount = "14500",
            repetitionType = RepetitionType.MONTHLY,
            moment = "15",
            occurrences = listOf(LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 15), LocalDate.of(2027, 2, 15)),
            weekend = WeekendHandling.NEXT_MONDAY,
            category = "Bydlení",
            budget = "Domácnost",
            tags = listOf("byt"),
            repeatUntil = LocalDate.of(2027, 12, 31),
            notes = "Platba podle nájemní smlouvy",
        ),
    )
}

@Preview(name = "Detail – pozastavená (tmavý)", showBackground = true, heightDp = 1300)
@Composable
private fun RecurrenceDetailPausedPreview() {
    DetailPreview(
        previewRecurrence(
            id = "2",
            title = "Výplata",
            type = TransactionType.DEPOSIT,
            amount = "42000",
            repetitionType = RepetitionType.NDOM,
            moment = "2,4",
            occurrences = listOf(LocalDate.of(2026, 12, 10)),
            active = false,
            source = "Zaměstnavatel",
            destination = "Běžný účet",
            nrOfRepetitions = 12,
        ),
        dark = true,
    )
}
