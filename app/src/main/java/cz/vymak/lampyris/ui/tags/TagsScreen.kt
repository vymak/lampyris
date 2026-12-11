package cz.vymak.lampyris.ui.tags

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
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
import cz.vymak.lampyris.ui.budgets.GroupGap
import cz.vymak.lampyris.ui.budgets.TransientErrorEffect
import cz.vymak.lampyris.ui.budgets.groupedShape
import cz.vymak.lampyris.ui.budgets.kind
import cz.vymak.lampyris.ui.budgets.paddingExceptBottom
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.categoryColor
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * "Štítky": all tags with a search field. The FAB creates a tag in a bottom sheet; a row opens the tag, a long press
 * or its menu edits or deletes it (deleting keeps the transactions, they only lose the tag).
 */
@Composable
fun TagsScreen(onBack: () -> Unit, onOpenTag: (tagId: String) -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: TagsViewModel = viewModel { TagsViewModel(container.repository, container.management) }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val currentOnOpenTag by rememberUpdatedState(onOpenTag)
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                when (event) {
                    is TagsEvent.Created -> {
                        val result = snackbarHostState.showSnackbar(
                            message = resources.getString(R.string.tags_created, event.tag.name),
                            actionLabel = resources.getString(R.string.tags_open),
                            withDismissAction = true,
                            duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) currentOnOpenTag(event.tag.id)
                    }
                    is TagsEvent.Updated -> snackbarHostState.showSnackbar(
                        resources.getString(R.string.tags_updated, event.tag.name),
                    )
                    is TagsEvent.Deleted -> snackbarHostState.showSnackbar(
                        resources.getString(R.string.tags_deleted, event.name),
                    )
                    is TagsEvent.DeleteFailed -> snackbarHostState.showSnackbar(
                        message = resources.getString(
                            R.string.tags_delete_failed,
                            event.name,
                            errorMessage(resources, event.error),
                        ),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
            }
        }
    }

    TagsContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onQueryChange = viewModel::setQuery,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onOpenTag = onOpenTag,
        onNewTag = viewModel::newTag,
        onEditTag = viewModel::editTag,
        onDeleteTag = { deleteId = it.id },
    )

    editor?.let { editorState ->
        TagEditorSheet(
            state = editorState,
            onSave = viewModel::saveTag,
            onFieldEdited = viewModel::onEditorFieldEdited,
            onDismiss = viewModel::dismissEditor,
        )
    }

    val tagToDelete = deleteId?.let { id -> state.content.dataOrNull?.firstOrNull { it.id == id } }
    if (tagToDelete != null) {
        DeleteTagDialog(
            tag = tagToDelete,
            onConfirm = {
                deleteId = null
                viewModel.deleteTag(tagToDelete)
            },
            onDismiss = { deleteId = null },
        )
    }
}

/** Confirmation of deleting [tag]: says that the transactions stay and only lose the tag. */
@Composable
internal fun DeleteTagDialog(tag: Tag, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.tags_delete_title),
        text = stringResource(R.string.tags_delete_text, tag.name),
        confirmLabel = stringResource(R.string.common_delete),
        destructive = true,
        icon = Icons.Rounded.DeleteOutline,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** Stateless content of [TagsScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagsContent(
    state: TagsUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onOpenTag: (tagId: String) -> Unit,
    onNewTag: () -> Unit,
    onEditTag: (Tag) -> Unit,
    onDeleteTag: (Tag) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    TransientErrorEffect(state.transientError, snackbarHostState, onTransientErrorShown)
    val listState = rememberLazyListState()
    val fabExpanded by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex == 0 } }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(stringResource(R.string.common_tags)) },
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
        floatingActionButton = {
            if (state.content is LoadState.Success) {
                val label = stringResource(R.string.tags_new)
                ExtendedFloatingActionButton(
                    onClick = onNewTag,
                    expanded = fabExpanded,
                    icon = { Icon(Icons.Rounded.Add, contentDescription = if (fabExpanded) null else label) },
                    text = { Text(label) },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .paddingExceptBottom(innerPadding, LocalLayoutDirection.current),
        ) {
            AnimatedContent(
                targetState = state.content,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                contentKey = { it.kind },
                label = "tagsContent",
            ) { content ->
                when (content) {
                    is LoadState.Loading -> TagsSkeleton()
                    is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item(key = "error") {
                            ErrorState(
                                error = content.error,
                                onRetry = onRetry,
                                modifier = Modifier.fillParentMaxSize(),
                            )
                        }
                    }
                    is LoadState.Success -> TagsList(
                        tags = content.data,
                        query = state.query,
                        deletingIds = state.deletingIds,
                        listState = listState,
                        bottomPadding = innerPadding.calculateBottomPadding(),
                        onQueryChange = onQueryChange,
                        onOpenTag = onOpenTag,
                        onNewTag = onNewTag,
                        onEditTag = onEditTag,
                        onDeleteTag = onDeleteTag,
                    )
                }
            }
        }
    }
}

@Composable
private fun TagsList(
    tags: List<Tag>,
    query: String,
    deletingIds: Set<String>,
    listState: LazyListState,
    bottomPadding: Dp,
    onQueryChange: (String) -> Unit,
    onOpenTag: (String) -> Unit,
    onNewTag: () -> Unit,
    onEditTag: (Tag) -> Unit,
    onDeleteTag: (Tag) -> Unit,
) {
    val filtered = remember(tags, query) { filterTags(tags, query) }
    Column(modifier = Modifier.fillMaxSize()) {
        if (tags.isNotEmpty()) {
            TagSearchField(
                query = query,
                onQueryChange = onQueryChange,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // Room for the FAB below the last row.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp + bottomPadding),
        ) {
            when {
                tags.isEmpty() -> item(key = "empty") {
                    EmptyState(
                        icon = Icons.Rounded.Sell,
                        title = stringResource(R.string.tags_empty_title),
                        message = stringResource(R.string.tags_empty_message),
                        modifier = Modifier.fillParentMaxSize(),
                        action = {
                            FilledTonalButton(onClick = onNewTag) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.tags_new))
                            }
                        },
                    )
                }
                filtered.isEmpty() -> item(key = "no-results") {
                    EmptyState(
                        icon = Icons.Rounded.SearchOff,
                        title = stringResource(R.string.common_empty_search),
                        message = stringResource(R.string.tags_search_empty_message, query.trim()),
                        modifier = Modifier.padding(top = 32.dp),
                    )
                }
                else -> {
                    item(key = "count", contentType = "header") {
                        Text(
                            text = pluralStringResource(R.plurals.tags_count, filtered.size, filtered.size),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .animateItem()
                                .padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
                        )
                    }
                    itemsIndexed(
                        items = filtered,
                        key = { _, tag -> "tag-${tag.id}" },
                        contentType = { _, _ -> "tag" },
                    ) { index, tag ->
                        TagRow(
                            tag = tag,
                            shape = groupedShape(index, filtered.size),
                            deleting = tag.id in deletingIds,
                            onClick = { onOpenTag(tag.id) },
                            onEdit = { onEditTag(tag) },
                            onDelete = { onDeleteTag(tag) },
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

/** Pill-shaped search field above the list. */
@Composable
private fun TagSearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val focusManager = LocalFocusManager.current
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        placeholder = { Text(stringResource(R.string.tags_search_placeholder)) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_clear))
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

/**
 * One tag: a tinted tag icon, the name, the description and the date. Tap opens it; a long press or the menu button
 * offers Upravit and Smazat. While its delete request runs the row is dimmed and shows a progress indicator.
 */
@Composable
private fun TagRow(
    tag: Tag,
    shape: Shape,
    deleting: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val alpha by animateFloatAsState(targetValue = if (deleting) 0.45f else 1f, label = "tagRowAlpha")
    val color = categoryColor(tag.name)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .combinedClickable(
                    enabled = !deleting,
                    onClickLabel = stringResource(R.string.common_open_detail),
                    onLongClickLabel = stringResource(R.string.common_more_options),
                    onLongClick = { menuOpen = true },
                    onClick = onClick,
                )
                .heightIn(min = 64.dp)
                .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
                .graphicsLayer { this.alpha = alpha },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(
                icon = Icons.Rounded.Sell,
                contentDescription = null,
                containerColor = color.copy(alpha = 0.18f),
                contentColor = color,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tag.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val description = tag.description?.takeIf { it.isNotBlank() }
                if (description != null) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                tag.date?.let { date -> TagDateLabel(date) }
            }
            Box {
                if (deleting) {
                    Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                } else {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.tags_row_menu_description, tag.name),
                        )
                    }
                }
                DropdownMenu(
                    expanded = menuOpen && !deleting,
                    onDismissRequest = { menuOpen = false },
                    shape = MaterialTheme.shapes.large,
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.common_edit)) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onEdit()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

/** Small "calendar icon + date" line of a dated tag. */
@Composable
internal fun TagDateLabel(date: LocalDate, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Rounded.Event,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = formatDate(date),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TagsSkeleton() {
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
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = CircleShape,
            progress = progress,
        )
        Spacer(Modifier.height(36.dp))
        repeat(6) { index ->
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                shape = groupedShape(index, 6),
                progress = progress,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

internal object TagPreviewData {
    val tags = sortTags(
        listOf(
            Tag(id = "1", name = "Dovolená Itálie", description = "Léto 2026, Toskánsko", date = LocalDate.of(2026, 7, 12)),
            Tag(id = "2", name = "Daňově uznatelné", description = null),
            Tag(id = "3", name = "Svatba Petra", description = "Dar a cesta", date = LocalDate.of(2026, 9, 5)),
            Tag(id = "4", name = "Rekonstrukce koupelny", description = "Materiál a řemeslníci"),
            Tag(id = "5", name = "Firemní", description = null),
        ),
    )
}

@Preview(name = "Štítky", showBackground = true, heightDp = 800)
@Composable
private fun TagsPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        TagsContent(
            state = TagsUiState(content = LoadState.Success(TagPreviewData.tags), deletingIds = setOf("5")),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onQueryChange = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onOpenTag = {},
            onNewTag = {},
            onEditTag = {},
            onDeleteTag = {},
        )
    }
}

@Preview(name = "Štítky – hledání, tmavé", showBackground = true, heightDp = 600)
@Composable
private fun TagsSearchPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        TagsContent(
            state = TagsUiState(content = LoadState.Success(TagPreviewData.tags), query = "dovolena"),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onQueryChange = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onOpenTag = {},
            onNewTag = {},
            onEditTag = {},
            onDeleteTag = {},
        )
    }
}

@Preview(name = "Štítky – prázdné", showBackground = true, heightDp = 700)
@Composable
private fun TagsEmptyPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        TagsContent(
            state = TagsUiState(content = LoadState.Success(emptyList())),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onQueryChange = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onOpenTag = {},
            onNewTag = {},
            onEditTag = {},
            onDeleteTag = {},
        )
    }
}
