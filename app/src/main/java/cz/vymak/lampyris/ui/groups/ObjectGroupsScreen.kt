package cz.vymak.lampyris.ui.groups

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import cz.vymak.lampyris.domain.model.ObjectGroup
import cz.vymak.lampyris.ui.budgets.GroupGap
import cz.vymak.lampyris.ui.budgets.TransientErrorEffect
import cz.vymak.lampyris.ui.budgets.groupedShape
import cz.vymak.lampyris.ui.budgets.kind
import cz.vymak.lampyris.ui.budgets.paddingExceptBottom
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.tabular
import kotlinx.coroutines.launch

/**
 * "Skupiny": the user's object groups in their order. A group is opened, renamed or moved up/down here; new groups
 * appear when an account, category, piggy bank or subscription is saved with a new group title (Firefly III has no
 * direct "create group"), which the info card explains.
 */
@Composable
fun ObjectGroupsScreen(onBack: () -> Unit, onOpenGroup: (groupId: String) -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: ObjectGroupsViewModel = viewModel {
        ObjectGroupsViewModel(container.repository, container.management)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val rename by viewModel.rename.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message = when (event) {
                is GroupsEvent.Renamed -> resources.getString(R.string.groups_renamed, event.title)
                is GroupsEvent.MoveFailed -> resources.getString(
                    R.string.groups_move_failed,
                    errorMessage(resources, event.error),
                )
                is GroupsEvent.DeleteFailed -> errorMessage(resources, event.error)
                GroupsEvent.Deleted -> resources.getString(R.string.groups_deleted)
            }
            launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Short)
            }
        }
    }

    ObjectGroupsContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onToggleReordering = viewModel::toggleReordering,
        onOpenGroup = onOpenGroup,
        onRename = viewModel::startRename,
        onMove = viewModel::move,
    )

    rename?.let { renameState ->
        GroupRenameDialog(
            state = renameState,
            otherTitles = state.content.dataOrNull.orEmpty()
                .filter { it.id != renameState.group.id }
                .map { it.title },
            onSave = viewModel::saveRename,
            onInputChange = viewModel::onRenameInputChange,
            onDismiss = viewModel::dismissRename,
        )
    }
}

/** Stateless content of [ObjectGroupsScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObjectGroupsContent(
    state: ObjectGroupsUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onToggleReordering: () -> Unit,
    onOpenGroup: (groupId: String) -> Unit,
    onRename: (ObjectGroup) -> Unit,
    onMove: (groupId: String, delta: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    TransientErrorEffect(state.transientError, snackbarHostState, onTransientErrorShown)
    val groups = state.content.dataOrNull.orEmpty()

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(stringResource(R.string.groups_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    if (groups.size > 1 || state.reordering) {
                        IconButton(onClick = onToggleReordering) {
                            Icon(
                                imageVector = if (state.reordering) Icons.Rounded.Check else Icons.Rounded.SwapVert,
                                contentDescription = stringResource(
                                    if (state.reordering) R.string.groups_reorder_done else R.string.groups_reorder,
                                ),
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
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
                label = "objectGroupsContent",
            ) { content ->
                when (content) {
                    is LoadState.Loading -> GroupsSkeleton()
                    is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item(key = "error") {
                            ErrorState(
                                error = content.error,
                                onRetry = onRetry,
                                modifier = Modifier.fillParentMaxSize(),
                            )
                        }
                    }
                    is LoadState.Success -> GroupsList(
                        groups = content.data,
                        reordering = state.reordering,
                        movingId = state.movingId,
                        bottomPadding = innerPadding.calculateBottomPadding(),
                        onOpenGroup = onOpenGroup,
                        onRename = onRename,
                        onMove = onMove,
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupsList(
    groups: List<ObjectGroup>,
    reordering: Boolean,
    movingId: String?,
    bottomPadding: Dp,
    onOpenGroup: (String) -> Unit,
    onRename: (ObjectGroup) -> Unit,
    onMove: (String, Int) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        item(key = "info", contentType = "info") {
            InfoBanner(
                title = stringResource(R.string.groups_info_title),
                text = stringResource(R.string.groups_info_text),
                icon = Icons.Rounded.Workspaces,
                modifier = Modifier.animateItem(),
            )
        }
        if (groups.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.Workspaces,
                    title = stringResource(R.string.groups_empty_title),
                    message = stringResource(R.string.groups_empty_message),
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
        } else {
            item(key = "count", contentType = "header") {
                Text(
                    text = pluralStringResource(R.plurals.groups_count, groups.size, groups.size),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .animateItem()
                        .padding(start = 4.dp, top = 24.dp, bottom = 8.dp),
                )
            }
            itemsIndexed(
                items = groups,
                key = { _, group -> "group-${group.id}" },
                contentType = { _, _ -> "group" },
            ) { index, group ->
                GroupRow(
                    group = group,
                    position = index + 1,
                    shape = groupedShape(index, groups.size),
                    reordering = reordering,
                    canMoveUp = index > 0,
                    canMoveDown = index < groups.lastIndex,
                    moveEnabled = movingId == null,
                    onClick = { onOpenGroup(group.id) },
                    onRename = { onRename(group) },
                    onMove = { delta -> onMove(group.id, delta) },
                    modifier = Modifier
                        .animateItem()
                        .padding(top = if (index == 0) 0.dp else GroupGap),
                )
            }
        }
    }
}

/**
 * One group: its position in a tonal circle and its title. Outside reorder mode the row opens the group and has a menu
 * (rename, move up, move down); in reorder mode it shows up/down buttons instead.
 */
@Composable
private fun GroupRow(
    group: ObjectGroup,
    position: Int,
    shape: Shape,
    reordering: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    moveEnabled: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = !reordering,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 64.dp)
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PositionBadge(position)
            Spacer(Modifier.width(16.dp))
            Text(
                text = group.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (reordering) {
                IconButton(onClick = { onMove(-1) }, enabled = canMoveUp && moveEnabled) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.groups_move_up_description, group.title),
                    )
                }
                IconButton(onClick = { onMove(1) }, enabled = canMoveDown && moveEnabled) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.groups_move_down_description, group.title),
                    )
                }
            } else {
                GroupRowMenu(
                    title = group.title,
                    canMoveUp = canMoveUp && moveEnabled,
                    canMoveDown = canMoveDown && moveEnabled,
                    onRename = onRename,
                    onMove = onMove,
                )
            }
        }
    }
}

@Composable
private fun GroupRowMenu(
    title: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onRename: () -> Unit,
    onMove: (Int) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.groups_row_menu_description, title),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.groups_rename)) },
                leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, contentDescription = null) },
                onClick = {
                    expanded = false
                    onRename()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.groups_move_up)) },
                leadingIcon = { Icon(Icons.Rounded.ArrowUpward, contentDescription = null) },
                enabled = canMoveUp,
                onClick = {
                    expanded = false
                    onMove(-1)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.groups_move_down)) },
                leadingIcon = { Icon(Icons.Rounded.ArrowDownward, contentDescription = null) },
                enabled = canMoveDown,
                onClick = {
                    expanded = false
                    onMove(1)
                },
            )
        }
    }
}

/** The group's position (1-based) in a tonal circle; read as "Pořadí 3". */
@Composable
private fun PositionBadge(position: Int, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.groups_position_description, position)
    Surface(
        modifier = modifier
            .size(40.dp)
            .clearAndSetSemantics { contentDescription = description },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text = position.toString(), style = MaterialTheme.typography.titleMedium.tabular)
        }
    }
}

@Composable
private fun GroupsSkeleton() {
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
                .height(96.dp),
            shape = MaterialTheme.shapes.large,
            progress = progress,
        )
        Spacer(Modifier.height(40.dp))
        repeat(5) { index ->
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
                shape = groupedShape(index, 5),
                progress = progress,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

internal object GroupPreviewData {
    val groups = listOf(
        ObjectGroup(id = "1", title = "Domácnost", order = 1),
        ObjectGroup(id = "2", title = "Dovolená 2027", order = 2),
        ObjectGroup(id = "3", title = "Podnikání", order = 3),
        ObjectGroup(id = "4", title = "Děti", order = 4),
    )
}

@Preview(name = "Skupiny", showBackground = true, heightDp = 800)
@Composable
private fun ObjectGroupsPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        ObjectGroupsContent(
            state = ObjectGroupsUiState(content = LoadState.Success(GroupPreviewData.groups)),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onToggleReordering = {},
            onOpenGroup = {},
            onRename = {},
            onMove = { _, _ -> },
        )
    }
}

@Preview(name = "Skupiny – řazení, tmavé", showBackground = true, heightDp = 800)
@Composable
private fun ObjectGroupsReorderPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        ObjectGroupsContent(
            state = ObjectGroupsUiState(content = LoadState.Success(GroupPreviewData.groups), reordering = true),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onToggleReordering = {},
            onOpenGroup = {},
            onRename = {},
            onMove = { _, _ -> },
        )
    }
}

@Preview(name = "Skupiny – prázdné", showBackground = true, heightDp = 700)
@Composable
private fun ObjectGroupsEmptyPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        ObjectGroupsContent(
            state = ObjectGroupsUiState(content = LoadState.Success(emptyList())),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onToggleReordering = {},
            onOpenGroup = {},
            onRename = {},
            onMove = { _, _ -> },
        )
    }
}
