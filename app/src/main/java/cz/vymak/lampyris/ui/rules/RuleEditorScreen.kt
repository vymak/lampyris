package cz.vymak.lampyris.ui.rules

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.launch

/**
 * Full-screen editor of a rule ([ruleId]) or a new one ([ruleId] null, preselected [initialGroupId]): title, group,
 * when it runs, all/any conditions, "stop further rules", active, description, the conditions and the actions.
 * Overflow (saved rules only): test ([onTest]), apply to existing transactions (period, dry run, confirmation),
 * delete (confirmation). Unsaved changes are confirmed before [onClose].
 */
@Composable
fun RuleEditorScreen(
    ruleId: String?,
    initialGroupId: String?,
    onClose: () -> Unit,
    onSaved: (ruleId: String) -> Unit,
    onDeleted: () -> Unit,
    onTest: (ruleId: String) -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: RuleEditorViewModel = viewModel(key = "ruleEditor:$ruleId:$initialGroupId") {
        RuleEditorViewModel(
            management = container.management,
            repository = container.repository,
            ruleId = ruleId,
            initialGroupId = initialGroupId,
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val applyFlow by viewModel.apply.flow.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val currentOnSaved by rememberUpdatedState(onSaved)
    val currentOnDeleted by rememberUpdatedState(onDeleted)
    val currentOnClose by rememberUpdatedState(onClose)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is RuleEditorEvent.Saved -> currentOnSaved(event.ruleId)
                RuleEditorEvent.Deleted -> currentOnDeleted()
                is RuleEditorEvent.Failure -> {
                    val message = errorMessage(resources, event.error)
                    scope.launch { snackbarHostState.showRulesMessage(message, long = true) }
                }
                is RuleEditorEvent.Message -> {
                    val message = if (event.arg != null) {
                        resources.getString(event.res, event.arg)
                    } else {
                        resources.getString(event.res)
                    }
                    scope.launch { snackbarHostState.showRulesMessage(message) }
                }
            }
        }
    }

    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
    val requestClose: () -> Unit = {
        when {
            state.busy -> Unit
            state.dirty -> showDiscardDialog = true
            else -> currentOnClose()
        }
    }
    // While saving or deleting, back is swallowed: leaving would cancel the request halfway.
    BackHandler(enabled = state.busy || state.dirty, onBack = requestClose)

    RuleEditorContent(
        state = state,
        actions = viewModel,
        snackbarHostState = snackbarHostState,
        onCloseClick = requestClose,
        onTestClick = {
            val id = state.savedRule?.id
            if (id != null && viewModel.canTest()) onTest(id)
        },
        onApplyClick = viewModel::applyToExisting,
        onDeleteClick = { showDeleteDialog = true },
    )

    state.picker?.let { picker ->
        val currentType = picker.replaceKey?.let { key ->
            (state.form.triggers + state.form.actions).firstOrNull { it.key == key }?.type
        }
        RulePickerSheet(
            forTriggers = picker.forTriggers,
            currentType = currentType,
            onPick = viewModel::onPick,
            onDismiss = viewModel::onPickerDismiss,
        )
    }

    state.groupDialog?.let { dialog ->
        RuleGroupDialog(
            state = dialog,
            existingTitles = state.groups.map { it.title },
            onDismiss = viewModel::onGroupDialogDismiss,
            onSave = { draft: RuleGroupDraft -> viewModel.onGroupDialogSave(draft) },
        )
    }

    RuleApplyDialogs(
        flow = applyFlow,
        onPeriodPicked = viewModel.apply::onPeriodPicked,
        onConfirm = viewModel.apply::confirm,
        onDismiss = viewModel.apply::dismiss,
    )

    if (showDiscardDialog) {
        ConfirmDialog(
            title = stringResource(R.string.rules_discard_title),
            text = stringResource(R.string.rules_discard_text),
            confirmLabel = stringResource(R.string.rules_discard_confirm),
            dismissLabel = stringResource(R.string.rules_keep_editing),
            destructive = true,
            onConfirm = {
                showDiscardDialog = false
                currentOnClose()
            },
            onDismiss = { showDiscardDialog = false },
        )
    }

    val saved = state.savedRule
    if (showDeleteDialog && saved != null) {
        ConfirmDialog(
            title = stringResource(R.string.rules_delete_title, saved.title),
            text = stringResource(R.string.rules_delete_text),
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
}

/** Stateless editor UI driven by [state], reporting to [actions]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RuleEditorContent(
    state: RuleEditorUiState,
    actions: RuleEditorActions,
    snackbarHostState: SnackbarHostState,
    onCloseClick: () -> Unit,
    onTestClick: () -> Unit,
    onApplyClick: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(if (state.isNew) R.string.rules_editor_title_new else R.string.rules_editor_title_edit),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCloseClick) {
                        Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                    }
                },
                actions = {
                    SaveButton(saving = state.saving, enabled = state.canSave, onClick = actions::onSave)
                    if (state.savedRule != null) {
                        EditorOverflowMenu(
                            enabled = !state.busy,
                            onTestClick = onTestClick,
                            onApplyClick = onApplyClick,
                            onDeleteClick = onDeleteClick,
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { padding ->
        Crossfade(targetState = state.load.rulesKind, label = "ruleEditorLoad") { kind ->
            when (kind) {
                0 -> EditorSkeleton(padding)
                1 -> (state.load as? LoadState.Error)?.let { load ->
                    ErrorState(error = load.error, onRetry = actions::onRetryLoad, modifier = Modifier.padding(padding))
                }
                else -> RuleEditorForm(state = state, actions = actions, padding = padding)
            }
        }
    }
}

@Composable
private fun SaveButton(saving: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val savingText = stringResource(R.string.common_saving)
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled && !saving,
        modifier = Modifier
            .padding(end = 4.dp)
            .then(if (saving) Modifier.semantics { contentDescription = savingText } else Modifier),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text = stringResource(R.string.common_save), modifier = Modifier.alpha(if (saving) 0f else 1f))
            if (saving) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun EditorOverflowMenu(
    enabled: Boolean,
    onTestClick: () -> Unit,
    onApplyClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(imageVector = Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.common_more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, shape = MaterialTheme.shapes.large) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rules_menu_test)) },
                onClick = {
                    expanded = false
                    onTestClick()
                },
                leadingIcon = { Icon(imageVector = Icons.Rounded.Science, contentDescription = null) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rules_menu_apply)) },
                onClick = {
                    expanded = false
                    onApplyClick()
                },
                leadingIcon = { Icon(imageVector = Icons.Rounded.AutoFixHigh, contentDescription = null) },
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rules_menu_delete)) },
                onClick = {
                    expanded = false
                    onDeleteClick()
                },
                leadingIcon = { Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null) },
                colors = MenuDefaults.itemColors(
                    textColor = MaterialTheme.colorScheme.error,
                    leadingIconColor = MaterialTheme.colorScheme.error,
                ),
            )
        }
    }
}

@Composable
private fun EditorSkeleton(padding: PaddingValues) {
    val progress = rememberShimmerProgress()
    val loading = stringResource(R.string.common_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = loading },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        listOf(220.dp, 200.dp, 260.dp, 180.dp).forEach { height ->
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height),
                shape = MaterialTheme.shapes.extraLarge,
                progress = progress,
            )
        }
    }
}

@Composable
private fun RuleEditorForm(state: RuleEditorUiState, actions: RuleEditorActions, padding: PaddingValues) {
    val form = state.form
    val enabled = !state.busy
    val layoutDirection = LocalLayoutDirection.current
    val focusRequesters = remember { HashMap<Long, FocusRequester>() }
    val requesterFor: (Long) -> FocusRequester = { key -> focusRequesters.getOrPut(key) { FocusRequester() } }
    RuleFocusEffect(focusRowKey = state.focusRowKey, requesterFor = requesterFor, onHandled = actions::onFocusRequestHandled)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                top = padding.calculateTopPadding(),
                start = padding.calculateStartPadding(layoutDirection),
                end = padding.calculateEndPadding(layoutDirection),
            )
            .consumeWindowInsets(padding)
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!state.isNew && !form.active) {
                InfoBanner(text = stringResource(R.string.rules_editor_inactive_banner), tone = BannerTone.Warning)
            }

            RuleEditorSection {
                val titleError = state.error(RuleFieldKey.Title).text()
                OutlinedTextField(
                    value = form.title,
                    onValueChange = actions::onTitleChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    label = { Text(stringResource(R.string.rules_field_title)) },
                    placeholder = { Text(stringResource(R.string.rules_field_title_placeholder)) },
                    leadingIcon = { Icon(imageVector = Icons.Rounded.Title, contentDescription = null) },
                    isError = titleError != null,
                    supportingText = titleError?.let { { Text(it) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next,
                    ),
                )
                if (state.groups.isEmpty()) {
                    InfoBanner(
                        text = stringResource(R.string.rules_no_groups),
                        tone = if (state.error(RuleFieldKey.Group) != null) BannerTone.Error else BannerTone.Info,
                        action = {
                            OutlinedButton(onClick = actions::onNewGroup, enabled = enabled) {
                                Icon(
                                    imageVector = Icons.Rounded.CreateNewFolder,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.rules_group_create),
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        },
                    )
                } else {
                    RuleGroupField(
                        groups = state.groups,
                        selectedId = form.groupId,
                        onSelect = actions::onGroupChange,
                        onNewGroup = actions::onNewGroup,
                        enabled = enabled,
                        error = state.error(RuleFieldKey.Group).text(),
                    )
                }
                val descriptionError = state.error(RuleFieldKey.Description).text()
                OutlinedTextField(
                    value = form.description,
                    onValueChange = actions::onDescriptionChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    label = { Text(stringResource(R.string.rules_field_description)) },
                    leadingIcon = { Icon(imageVector = Icons.AutoMirrored.Rounded.Notes, contentDescription = null) },
                    isError = descriptionError != null,
                    supportingText = descriptionError?.let { { Text(it) } },
                    minLines = 1,
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                RuleSwitchRow(
                    label = stringResource(R.string.rules_active_label),
                    supporting = stringResource(R.string.rules_active_hint),
                    checked = form.active,
                    onCheckedChange = actions::onActiveChange,
                    enabled = enabled,
                )
            }

            RuleEditorSection(title = stringResource(R.string.rules_section_when)) {
                MomentSelector(
                    selected = form.moment,
                    onSelect = actions::onMomentChange,
                    enabled = enabled,
                    error = state.error(RuleFieldKey.Moment).text(),
                )
                RuleSwitchRow(
                    label = stringResource(R.string.rules_stop_processing_label),
                    supporting = stringResource(R.string.rules_stop_processing_hint),
                    checked = form.stopProcessing,
                    onCheckedChange = actions::onStopProcessingChange,
                    enabled = enabled,
                )
            }

            RuleEditorSection(title = stringResource(R.string.rules_section_triggers)) {
                StrictSelector(strict = form.strict, onChange = actions::onStrictChange, enabled = enabled)
                RowList(
                    rows = form.triggers,
                    isTrigger = true,
                    state = state,
                    actions = actions,
                    requesterFor = requesterFor,
                    enabled = enabled,
                )
                state.error(RuleFieldKey.Triggers).text()?.let { SectionError(it) }
                AddRowButton(
                    label = stringResource(R.string.rules_add_trigger),
                    onClick = { actions.onOpenPicker(forTriggers = true, replaceKey = null) },
                    enabled = enabled,
                )
            }

            RuleEditorSection(title = stringResource(R.string.rules_section_actions)) {
                Text(
                    text = stringResource(R.string.rules_actions_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
                RowList(
                    rows = form.actions,
                    isTrigger = false,
                    state = state,
                    actions = actions,
                    requesterFor = requesterFor,
                    enabled = enabled,
                )
                state.error(RuleFieldKey.Actions).text()?.let { SectionError(it) }
                AddRowButton(
                    label = stringResource(R.string.rules_add_action),
                    onClick = { actions.onOpenPicker(forTriggers = false, replaceKey = null) },
                    enabled = enabled,
                )
            }
        }
    }
}

@Composable
private fun RowList(
    rows: List<RuleItemRow>,
    isTrigger: Boolean,
    state: RuleEditorUiState,
    actions: RuleEditorActions,
    requesterFor: (Long) -> FocusRequester,
    enabled: Boolean,
) {
    if (rows.isEmpty()) {
        Text(
            text = stringResource(if (isTrigger) R.string.rules_triggers_empty else R.string.rules_actions_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
        return
    }
    rows.forEachIndexed { index, row ->
        key(row.key) {
            RuleItemCard(
                row = row,
                isTrigger = isTrigger,
                index = index,
                count = rows.size,
                error = state.error(RuleFieldKey.Row(row.key)).text(),
                suggestions = if (state.suggestionRowKey == row.key) state.suggestions else emptyList(),
                focusRequester = requesterFor(row.key),
                enabled = enabled,
                actions = actions,
            )
        }
    }
}

@Composable
private fun SectionError(text: String) {
    InfoBanner(text = text, tone = BannerTone.Error)
}

// ---- Previews ----

private object PreviewRuleEditorActions : RuleEditorActions {
    override fun onRetryLoad() = Unit
    override fun onSave() = Unit
    override fun onTitleChange(text: String) = Unit
    override fun onGroupChange(groupId: String) = Unit
    override fun onDescriptionChange(text: String) = Unit
    override fun onActiveChange(active: Boolean) = Unit
    override fun onStrictChange(strict: Boolean) = Unit
    override fun onStopProcessingChange(stop: Boolean) = Unit
    override fun onMomentChange(moment: RuleTriggerMoment) = Unit
    override fun onOpenPicker(forTriggers: Boolean, replaceKey: Long?) = Unit
    override fun onPick(type: String) = Unit
    override fun onPickerDismiss() = Unit
    override fun onRowValueChange(rowKey: Long, value: String) = Unit
    override fun onRowProhibitedChange(rowKey: Long, prohibited: Boolean) = Unit
    override fun onRowActiveChange(rowKey: Long, active: Boolean) = Unit
    override fun onRowMove(rowKey: Long, delta: Int) = Unit
    override fun onRowRemove(rowKey: Long) = Unit
    override fun onRowFocus(rowKey: Long, focused: Boolean) = Unit
    override fun onSuggestionPick(rowKey: Long, suggestion: RuleSuggestion) = Unit
    override fun onFocusRequestHandled() = Unit
    override fun onNewGroup() = Unit
    override fun onGroupDialogDismiss() = Unit
    override fun onGroupDialogSave(draft: RuleGroupDraft) = Unit
}

private fun previewEditorState(): RuleEditorUiState {
    val form = RuleForm(
        title = "Rohlík",
        groupId = "1",
        description = "Nákupy potravin",
        strict = true,
        moment = RuleTriggerMoment.STORE,
        triggers = listOf(
            RuleItemRow(key = 1, type = "description_contains", value = "Rohlik"),
            RuleItemRow(key = 2, type = "amount_more", value = "100.50"),
            RuleItemRow(key = 3, type = "has_any_category", value = "true", prohibited = true),
            RuleItemRow(key = 4, type = "amount_exactly", value = "42"),
        ),
        actions = listOf(
            RuleItemRow(key = 5, type = "set_category", value = "Potraviny"),
            RuleItemRow(key = 6, type = "add_tag", value = ""),
            RuleItemRow(key = 7, type = "delete_transaction", value = "", active = false),
        ),
    )
    return RuleEditorUiState(
        isNew = false,
        load = LoadState.Success(Unit),
        groups = RulesPreviewData.groups,
        form = form,
        initialForm = form,
        errors = mapOf(RuleFieldKey.Row(6) to RuleFieldError.Local(R.string.rules_error_value_required)),
        savedRule = RulesPreviewData.rules.first(),
    )
}

@Preview(name = "Editor pravidla", showBackground = true, heightDp = 2200)
@Composable
private fun RuleEditorPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        RuleEditorContent(
            state = previewEditorState(),
            actions = PreviewRuleEditorActions,
            snackbarHostState = remember { SnackbarHostState() },
            onCloseClick = {},
            onTestClick = {},
            onApplyClick = {},
            onDeleteClick = {},
        )
    }
}

@Preview(name = "Nové pravidlo bez skupin (tmavé)", showBackground = true, heightDp = 1400)
@Composable
private fun RuleEditorNewPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        val form = RuleForm(
            triggers = listOf(RuleItemRow(key = 1, type = "description_contains", value = "")),
            actions = listOf(RuleItemRow(key = 2, type = "set_category", value = "")),
        )
        RuleEditorContent(
            state = RuleEditorUiState(isNew = true, load = LoadState.Success(Unit), form = form, initialForm = form),
            actions = PreviewRuleEditorActions,
            snackbarHostState = remember { SnackbarHostState() },
            onCloseClick = {},
            onTestClick = {},
            onApplyClick = {},
            onDeleteClick = {},
        )
    }
}
