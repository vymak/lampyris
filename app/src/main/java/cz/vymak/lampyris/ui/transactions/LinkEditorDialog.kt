package cz.vymak.lampyris.ui.transactions

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.components.TransactionTypeIcon
import cz.vymak.lampyris.ui.components.cardBorder
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.financeColors

/** Callbacks of [LinkEditorContent]; [None] for previews. */
@Immutable
class LinkEditorActions(
    val onClose: () -> Unit,
    val onCreate: () -> Unit,
    val onSelectType: (typeId: String) -> Unit,
    val onRetryTypes: () -> Unit,
    val onSwap: () -> Unit,
    val onChooseOwnSplit: (journalId: String) -> Unit,
    val onQueryChange: (String) -> Unit,
    val onSearch: () -> Unit,
    val onRetrySearch: () -> Unit,
    val onPick: (TransactionGroup) -> Unit,
    val onClearTarget: () -> Unit,
    val onRetryTarget: () -> Unit,
    val onChooseTargetSplit: (journalId: String) -> Unit,
    val onNotesChange: (String) -> Unit,
) {
    companion object {
        val None = LinkEditorActions(
            onClose = {},
            onCreate = {},
            onSelectType = {},
            onRetryTypes = {},
            onSwap = {},
            onChooseOwnSplit = {},
            onQueryChange = {},
            onSearch = {},
            onRetrySearch = {},
            onPick = {},
            onClearTarget = {},
            onRetryTarget = {},
            onChooseTargetSplit = {},
            onNotesChange = {},
        )

        fun of(editor: LinkEditor, onClose: () -> Unit) = LinkEditorActions(
            onClose = onClose,
            onCreate = editor::create,
            onSelectType = editor::selectType,
            onRetryTypes = editor::retryTypes,
            onSwap = editor::swapDirection,
            onChooseOwnSplit = editor::chooseOwnSplit,
            onQueryChange = editor::onQueryChange,
            onSearch = editor::onSearch,
            onRetrySearch = editor::retrySearch,
            onPick = editor::pick,
            onClearTarget = editor::clearTarget,
            onRetryTarget = editor::retryPick,
            onChooseTargetSplit = editor::chooseTargetSplit,
            onNotesChange = editor::onNotesChange,
        )
    }
}

/**
 * "Propojit s jinou transakcí" as a full-screen dialog over the transaction detail (like the editors: Close and the
 * confirming action in the top bar). [onDismiss] closes it; it cannot be closed while the link is being created.
 */
@Composable
internal fun LinkEditorDialog(editor: LinkEditor, onDismiss: () -> Unit) {
    val state by editor.state.collectAsStateWithLifecycle()
    val actions = remember(editor, onDismiss) { LinkEditorActions.of(editor, onDismiss) }
    Dialog(
        onDismissRequest = { if (!editor.state.value.creating) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !state.creating,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        DialogSystemBarIcons()
        LinkEditorContent(state = state, actions = actions)
    }
}

/**
 * The full-screen dialog draws behind the system bars in its own window, whose bar icons would follow the system's
 * night mode; they follow the app's theme instead (like LampyrisTheme does for the activity).
 */
@Composable
internal fun DialogSystemBarIcons() {
    val view = LocalView.current
    val dark = MaterialTheme.financeColors.isDark
    DisposableEffect(view, dark) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null) {
            WindowCompat.getInsetsController(window, view).run {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        onDispose {}
    }
}

/**
 * Stateless content of the link editor (previewable): link type, the resulting sentence with "Prohodit směr", this
 * transaction's split (split transactions), the other transaction (search or the picked one with its split) and an
 * optional note.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkEditorContent(state: LinkEditorState, actions: LinkEditorActions, modifier: Modifier = Modifier) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val focusManager = LocalFocusManager.current
    val enabled = !state.creating
    val listState = rememberLazyListState()
    // A failure is shown at the top of the list, wherever the user had scrolled to.
    LaunchedEffect(state.error) {
        if (state.error != null) listState.animateScrollToItem(0)
    }
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.tx_link_editor_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = actions.onClose, enabled = enabled) {
                            Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                        }
                    },
                    actions = {
                        CreateLinkButton(
                            creating = state.creating,
                            enabled = state.canCreate,
                            onClick = {
                                focusManager.clearFocus()
                                actions.onCreate()
                            },
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    scrollBehavior = scrollBehavior,
                )
                AnimatedVisibility(visible = state.creating) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
    ) { padding ->
        val layoutDirection = LocalLayoutDirection.current
        val itemModifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = padding.calculateTopPadding(),
                    start = padding.calculateStartPadding(layoutDirection),
                    end = padding.calculateEndPadding(layoutDirection),
                )
                .consumeWindowInsets(padding)
                .imePadding(),
            contentPadding = PaddingValues(top = 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val error = state.error
            if (error != null) {
                item(key = "error") {
                    InfoBanner(
                        text = linkErrorMessage(error),
                        tone = BannerTone.Error,
                        modifier = itemModifier
                            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                            .semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
            }
            item(key = "type") {
                EditorSection(title = stringResource(R.string.tx_link_editor_type), modifier = itemModifier) {
                    LinkTypeChooser(
                        types = state.types,
                        selectedId = state.typeId,
                        enabled = enabled,
                        onSelect = actions.onSelectType,
                        onRetry = actions.onRetryTypes,
                    )
                }
            }
            val type = state.type
            if (type != null) {
                item(key = "sentence") {
                    SentencePreview(state = state, type = type, enabled = enabled, onSwap = actions.onSwap, modifier = itemModifier)
                }
            }
            if (state.ownGroup.isSplit) {
                item(key = "own") {
                    EditorSection(title = stringResource(R.string.tx_link_editor_own_split), modifier = itemModifier) {
                        SplitChooser(
                            group = state.ownGroup,
                            selectedId = state.ownJournalId,
                            excludedId = null,
                            enabled = enabled,
                            onChoose = actions.onChooseOwnSplit,
                        )
                    }
                }
            }
            val target = state.target
            if (target == null) {
                item(key = "search") {
                    SearchHeader(
                        query = state.query,
                        searching = state.searching,
                        enabled = enabled,
                        onQueryChange = actions.onQueryChange,
                        onSearch = {
                            focusManager.clearFocus()
                            actions.onSearch()
                        },
                        modifier = itemModifier,
                    )
                }
                searchResults(state = state, actions = actions, itemModifier = itemModifier)
            } else {
                item(key = "target") {
                    TargetSection(
                        state = state,
                        target = target,
                        enabled = enabled,
                        actions = actions,
                        modifier = itemModifier,
                    )
                }
                if (state.alreadyLinked && (error == null || !isAlreadyLinkedError(error))) {
                    item(key = "linked") {
                        InfoBanner(
                            text = stringResource(R.string.tx_link_error_already_linked),
                            tone = BannerTone.Warning,
                            modifier = itemModifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        )
                    }
                }
                item(key = "notes") {
                    OutlinedTextField(
                        value = state.notes,
                        onValueChange = actions.onNotesChange,
                        modifier = itemModifier.padding(horizontal = 16.dp),
                        enabled = enabled,
                        label = { Text(stringResource(R.string.tx_link_editor_notes)) },
                        placeholder = { Text(stringResource(R.string.common_optional)) },
                        minLines = 2,
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                }
            }
        }
    }
}

/** Results of the search (the most recent transactions for a blank text), or its loading, error or empty state. */
private fun LazyListScope.searchResults(
    state: LinkEditorState,
    actions: LinkEditorActions,
    itemModifier: Modifier,
) {
    when (val results = state.results) {
        LoadState.Loading -> item(key = "results-loading") {
            Box(modifier = itemModifier.height(160.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        is LoadState.Error -> item(key = "results-error") {
            Column(
                modifier = itemModifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.tx_link_editor_results_error),
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = errorMessage(results.error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                FilledTonalButton(onClick = actions.onRetrySearch) { Text(stringResource(R.string.common_retry)) }
            }
        }
        is LoadState.Success -> if (results.data.isEmpty()) {
            item(key = "results-empty") {
                Column(
                    modifier = itemModifier.padding(horizontal = 24.dp, vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SearchOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.common_empty_search),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            item(key = "results-title") {
                Text(
                    text = stringResource(
                        if (state.query.isBlank()) R.string.tx_link_editor_recent else R.string.tx_link_editor_results,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = itemModifier
                        .padding(start = 32.dp, end = 32.dp, top = 4.dp, bottom = 4.dp)
                        .semantics { heading() },
                )
            }
            items(results.data, key = { "result-${it.id}" }) { group ->
                TransactionListItem(
                    group = group,
                    onClick = { actions.onPick(group) },
                    modifier = itemModifier.padding(horizontal = 8.dp),
                    showDate = true,
                )
            }
            if (state.moreResults) {
                item(key = "results-more") {
                    Text(
                        text = stringResource(R.string.tx_link_editor_more_results),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = itemModifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateLinkButton(creating: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val savingText = stringResource(R.string.common_saving)
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .padding(end = 8.dp)
            .then(if (creating) Modifier.semantics { contentDescription = savingText } else Modifier),
    ) {
        Box(contentAlignment = Alignment.Center) {
            // The label keeps its width while the progress indicator is shown, so the button does not jump.
            Text(
                text = stringResource(R.string.tx_link_editor_create),
                modifier = Modifier.alpha(if (creating) 0f else 1f),
            )
            if (creating) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }
}

/** A tonal block with a heading, like the editors' form sections. */
@Composable
private fun EditorSection(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = cardBorder(),
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun LinkTypeChooser(
    types: LoadState<List<LinkType>>,
    selectedId: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    onRetry: () -> Unit,
) {
    when (types) {
        LoadState.Loading -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
        }
        is LoadState.Error -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.tx_link_editor_types_error) + " " + errorMessage(types.error),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) }
        }
        is LoadState.Success -> FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            types.data.forEach { type ->
                val selected = type.id == selectedId
                FilterChip(
                    selected = selected,
                    onClick = { onSelect(type.id) },
                    enabled = enabled,
                    label = { Text(linkTypeName(type)) },
                    leadingIcon = if (selected) {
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
}

/**
 * The link as it will read from this transaction: "Tato transakce je (částečně) vrácena transakcí „Vratka Alza“"
 * ("…" until a transaction is picked), and "Prohodit směr" for types whose two phrases differ.
 */
@Composable
private fun SentencePreview(
    state: LinkEditorState,
    type: LinkType,
    enabled: Boolean,
    onSwap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = state.target
    val otherName = when {
        target == null -> stringResource(R.string.tx_link_other_placeholder)
        else -> {
            val split = state.targetSplit
            val title = if (target.group.isSplit && split != null) {
                split.description.ifBlank { target.group.displayTitle }
            } else {
                target.group.displayTitle
            }
            title.ifBlank { stringResource(R.string.tx_detail_no_description) }
        }
    }
    val sentence = stringResource(
        R.string.tx_link_sentence_with_other,
        linkSentence(type, state.direction, splitNumberOf(state.ownGroup, state.ownJournalId)),
        otherName,
    )
    Surface(
        modifier = modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = Icons.Rounded.Link, contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = sentence,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (state.canSwap) {
                OutlinedButton(
                    onClick = onSwap,
                    enabled = enabled,
                    modifier = Modifier.align(Alignment.End),
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.tx_link_editor_swap))
                }
            }
        }
    }
}

@Composable
private fun SearchHeader(
    query: String,
    searching: Boolean,
    enabled: Boolean,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(horizontal = 16.dp)) {
        Text(
            text = stringResource(R.string.tx_link_editor_transaction),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(start = 16.dp, top = 4.dp, bottom = 8.dp)
                .semantics { heading() },
        )
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            placeholder = { Text(stringResource(R.string.tx_link_editor_search)) },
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
            shape = MaterialTheme.shapes.extraLarge,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Search,
            ),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .padding(horizontal = 16.dp),
        ) {
            if (searching) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** The picked transaction ("Změnit" goes back to the search), its loading or error, and its split to link. */
@Composable
private fun TargetSection(
    state: LinkEditorState,
    target: LinkTarget,
    enabled: Boolean,
    actions: LinkEditorActions,
    modifier: Modifier = Modifier,
) {
    val group = target.group
    EditorSection(
        title = stringResource(R.string.tx_link_editor_selected),
        modifier = modifier,
        trailing = {
            TextButton(onClick = actions.onClearTarget, enabled = enabled) {
                Text(stringResource(R.string.tx_link_editor_change))
            }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
            TransactionTypeIcon(type = group.type)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.displayTitle.ifBlank { stringResource(R.string.tx_detail_no_description) },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatDate(group.date.toLocalDate()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            MoneyText(
                amount = group.totalAmount,
                currency = group.first.currency,
                type = group.type,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        val error = target.error
        when {
            target.loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.tx_link_editor_target_error) + " " + errorMessage(error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = actions.onRetryTarget, enabled = enabled) {
                    Text(stringResource(R.string.common_retry))
                }
            }
            group.isSplit -> {
                Text(
                    text = stringResource(R.string.tx_link_editor_target_split),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SplitChooser(
                    group = group,
                    selectedId = target.journalId,
                    // Two splits of this transaction can be linked, a split with itself cannot.
                    excludedId = state.ownJournalId.takeIf { group.id == state.ownGroup.id },
                    enabled = enabled,
                    onChoose = actions.onChooseTargetSplit,
                )
            }
        }
    }
}

/** Radio list of the splits of [group]: number, description and amount; [excludedId] is shown disabled. */
@Composable
private fun SplitChooser(
    group: TransactionGroup,
    selectedId: String?,
    excludedId: String?,
    enabled: Boolean,
    onChoose: (journalId: String) -> Unit,
) {
    Column(modifier = Modifier.selectableGroup()) {
        group.splits.forEachIndexed { index, split ->
            val selected = split.journalId == selectedId
            val rowEnabled = enabled && split.journalId != excludedId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .selectable(
                        selected = selected,
                        enabled = rowEnabled,
                        role = Role.RadioButton,
                        onClick = { onChoose(split.journalId) },
                    )
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .alpha(if (split.journalId == excludedId) 0.5f else 1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null, enabled = rowEnabled)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.tx_detail_split_part, index + 1, group.splits.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = split.description.ifBlank { stringResource(R.string.tx_detail_no_description) },
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                MoneyText(
                    amount = split.amount,
                    currency = split.currency,
                    type = split.type,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

// ---- Previews ----

@Composable
private fun LinkEditorPreview(state: LinkEditorState) {
    LampyrisTheme(dynamicColor = false) {
        LinkEditorContent(state = state, actions = LinkEditorActions.None)
    }
}

@Preview(name = "Link editor: search", showBackground = true, heightDp = 900)
@Preview(name = "Link editor: search dark", showBackground = true, heightDp = 900, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun LinkEditorSearchPreview() {
    val own = previewGroups().first { it.id == "38" }
    val types = previewLinkTypes()
    LinkEditorPreview(
        LinkEditorState(
            ownGroup = own,
            ownJournalId = own.first.journalId,
            existingLinks = emptyList(),
            types = LoadState.Success(sortLinkTypes(types)),
            typeId = "2",
            results = LoadState.Success(previewGroups().filter { it.id != own.id }),
            searching = true,
        ),
    )
}

@Preview(name = "Link editor: picked split", showBackground = true, heightDp = 1100)
@Composable
private fun LinkEditorPickedPreview() {
    val own = previewGroups().first { it.id == "40" }
    val other = previewSplitGroup()
    LinkEditorPreview(
        LinkEditorState(
            ownGroup = own,
            ownJournalId = own.first.journalId,
            existingLinks = emptyList(),
            types = LoadState.Success(sortLinkTypes(previewLinkTypes())),
            typeId = "2",
            target = LinkTarget(group = other, journalId = other.splits[1].journalId),
            notes = "Vratka za reklamaci",
        ),
    )
}
