package cz.vymak.lampyris.ui.tags

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Sell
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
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
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.ui.budgets.LoadMoreEffect
import cz.vymak.lampyris.ui.budgets.PagingFooter
import cz.vymak.lampyris.ui.budgets.TransientErrorEffect
import cz.vymak.lampyris.ui.budgets.UpdatingIndicator
import cz.vymak.lampyris.ui.budgets.kind
import cz.vymak.lampyris.ui.budgets.paddingExceptBottom
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.DayHeader
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.components.categoryColor
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Detail of one tag: name, description and date in a header card and all transactions with the tag (paged, newest
 * first). The top bar edits the tag (bottom sheet) or deletes it after a confirmation, then goes back.
 */
@Composable
fun TagDetailScreen(tagId: String, onBack: () -> Unit, onOpenTransaction: (String) -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: TagDetailViewModel = viewModel(key = "tag-detail-$tagId") {
        TagDetailViewModel(container.repository, container.management, tagId)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val currentOnBack by rememberUpdatedState(onBack)
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                TagDetailEvent.Deleted -> currentOnBack()
                is TagDetailEvent.Updated -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(resources.getString(R.string.tags_updated, event.tag.name))
                }
                is TagDetailEvent.DeleteFailed -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = resources.getString(R.string.tags_delete_failed_short, errorMessage(resources, event.error)),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
            }
        }
    }

    val tag = state.content.dataOrNull
    TagDetailContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        onRetryLoadMore = viewModel::retryLoadMore,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onOpenTransaction = onOpenTransaction,
        topBarActions = {
            val enabled = tag != null && !state.deleting
            IconButton(onClick = viewModel::edit, enabled = enabled) {
                Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.common_edit))
            }
            IconButton(onClick = { confirmDelete = true }, enabled = enabled) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.common_delete))
            }
        },
    )

    editor?.let { editorState ->
        TagEditorSheet(
            state = editorState,
            onSave = viewModel::saveTag,
            onFieldEdited = viewModel::onEditorFieldEdited,
            onDismiss = viewModel::dismissEditor,
        )
    }

    if (confirmDelete && tag != null) {
        DeleteTagDialog(
            tag = tag,
            onConfirm = {
                confirmDelete = false
                viewModel.delete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** Stateless content of [TagDetailScreen]; [topBarActions] holds edit and delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagDetailContent(
    state: TagDetailUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    topBarActions: @Composable RowScope.() -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    TransientErrorEffect(state.transientError, snackbarHostState, onTransientErrorShown)
    val title = state.content.dataOrNull?.name ?: stringResource(R.string.tags_detail_title)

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
                    label = "tagDetailContent",
                ) { content ->
                    when (content) {
                        is LoadState.Loading -> TagDetailSkeleton()
                        is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "error") {
                                ErrorState(
                                    error = content.error,
                                    onRetry = onRetry,
                                    modifier = Modifier.fillParentMaxSize(),
                                )
                            }
                        }
                        is LoadState.Success -> TagDetailList(
                            tag = content.data,
                            transactions = state.transactions,
                            dimmed = state.deleting,
                            bottomPadding = innerPadding.calculateBottomPadding(),
                            today = today,
                            onLoadMore = onLoadMore,
                            onRetryLoadMore = onRetryLoadMore,
                            onOpenTransaction = onOpenTransaction,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TagDetailList(
    tag: Tag,
    transactions: TagTransactions,
    dimmed: Boolean,
    bottomPadding: Dp,
    today: LocalDate,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onOpenTransaction: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    LoadMoreEffect(listState = listState, canLoadMore = transactions.canLoadMore && !dimmed, onLoadMore = onLoadMore)
    val days = remember(transactions.items) { transactions.items.groupBy { it.date.toLocalDate() } }
    val alpha by animateFloatAsState(targetValue = if (dimmed) 0.5f else 1f, label = "tagDetailDim")

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        item(key = "header", contentType = "header") {
            TagHeaderCard(tag = tag, modifier = Modifier.padding(horizontal = 16.dp))
        }
        item(key = "transactions-header") {
            SectionHeader(
                title = stringResource(R.string.common_transactions),
                contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 24.dp, bottom = 0.dp),
            )
        }
        if (transactions.items.isEmpty() && transactions.endReached) {
            item(key = "transactions-empty") {
                EmptyState(
                    icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                    title = stringResource(R.string.common_empty_transactions),
                    message = stringResource(R.string.tags_detail_empty_message),
                )
            }
        }
        days.forEach { (date, groups) ->
            item(key = "day-$date", contentType = "day") {
                DayHeader(date = date, today = today, modifier = Modifier.animateItem())
            }
            items(items = groups, key = { "tx-${it.id}" }, contentType = { "transaction" }) { group ->
                TransactionListItem(
                    group = group,
                    onClick = { onOpenTransaction(group.id) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
        if (transactions.loadingMore || transactions.error != null) {
            item(key = "transactions-footer") {
                PagingFooter(
                    loading = transactions.loadingMore,
                    error = transactions.error,
                    onRetry = onRetryLoadMore,
                )
            }
        }
    }
}

/** Name, description and date of the tag on a tonal card. */
@Composable
private fun TagHeaderCard(tag: Tag, modifier: Modifier = Modifier) {
    val color = categoryColor(tag.name)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(modifier = Modifier.padding(20.dp), verticalAlignment = Alignment.Top) {
            CircleIcon(
                icon = Icons.Rounded.Sell,
                contentDescription = null,
                size = 56.dp,
                containerColor = color.copy(alpha = 0.18f),
                contentColor = color,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = tag.name, style = MaterialTheme.typography.titleLarge)
                val description = tag.description?.takeIf { it.isNotBlank() }
                Text(
                    text = description ?: stringResource(R.string.tags_detail_no_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                tag.date?.let { TagDateLabel(it) }
            }
        }
    }
}

@Composable
private fun TagDetailSkeleton() {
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
                .height(112.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        Spacer(Modifier.height(24.dp))
        SkeletonList(rows = 6)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

@Preview(name = "Detail štítku", showBackground = true, heightDp = 700)
@Composable
private fun TagDetailPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        TagDetailContent(
            state = TagDetailUiState(
                content = LoadState.Success(TagPreviewData.tags.first { it.id == "1" }),
                transactions = TagTransactions(endReached = true),
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onTransientErrorShown = {},
            onOpenTransaction = {},
            today = LocalDate.of(2026, 12, 10),
        )
    }
}

@Preview(name = "Detail štítku – načítání, tmavé", showBackground = true, heightDp = 700)
@Composable
private fun TagDetailLoadingPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        TagDetailContent(
            state = TagDetailUiState(),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onTransientErrorShown = {},
            onOpenTransaction = {},
        )
    }
}
