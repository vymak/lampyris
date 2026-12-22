package cz.vymak.lampyris.ui.budgets

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.tabular
import kotlinx.coroutines.launch

/**
 * Full-screen editor of a budget ([budgetId] null = new): name, active, notes and the auto-budget (type, amount,
 * period, currency). Unsaved changes are confirmed before [onClose]; deleting (existing budgets only) is confirmed
 * with a destructive dialog that says the budget's limits go too. [onSaved] gets the id of the stored budget,
 * [onDeleted] is called after a successful delete.
 */
@Composable
fun BudgetEditorScreen(
    budgetId: String?,
    onClose: () -> Unit,
    onSaved: (budgetId: String) -> Unit,
    onDeleted: () -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: BudgetEditorViewModel = viewModel(key = "budget-editor:${budgetId ?: "new"}") {
        BudgetEditorViewModel(container.repository, container.management, budgetId)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val currentOnSaved by rememberUpdatedState(onSaved)
    val currentOnDeleted by rememberUpdatedState(onDeleted)
    val currentOnClose by rememberUpdatedState(onClose)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is BudgetEditorEvent.Saved -> currentOnSaved(event.budgetId)
                BudgetEditorEvent.Deleted -> currentOnDeleted()
                is BudgetEditorEvent.Failure -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = errorMessage(resources, event.error),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
                is BudgetEditorEvent.Message -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(resources.getString(event.res))
                }
            }
        }
    }

    var showDiscard by rememberSaveable { mutableStateOf(false) }
    var showDelete by rememberSaveable { mutableStateOf(false) }
    val requestClose: () -> Unit = {
        when {
            state.busy -> Unit
            state.dirty -> showDiscard = true
            else -> currentOnClose()
        }
    }
    // While saving or deleting, back is swallowed: leaving would hide whether the change was stored.
    BackHandler(enabled = state.busy || state.dirty, onBack = requestClose)

    BudgetEditorContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onClose = requestClose,
        onSave = viewModel::save,
        onRetry = viewModel::retry,
        onNameChange = viewModel::onNameChange,
        onActiveChange = viewModel::onActiveChange,
        onNotesChange = viewModel::onNotesChange,
        onAutoTypeChange = viewModel::onAutoTypeChange,
        onAutoAmountChange = viewModel::onAutoAmountChange,
        onAutoPeriodChange = viewModel::onAutoPeriodChange,
        onAutoCurrencyChange = viewModel::onAutoCurrencyChange,
        onDelete = { if (!state.busy) showDelete = true },
    )

    if (showDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.budgets_editor_discard_title),
            text = stringResource(R.string.budgets_editor_discard_text),
            confirmLabel = stringResource(R.string.budgets_editor_discard_confirm),
            dismissLabel = stringResource(R.string.budgets_editor_keep_editing),
            destructive = true,
            onConfirm = {
                showDiscard = false
                currentOnClose()
            },
            onDismiss = { showDiscard = false },
        )
    }
    if (showDelete) {
        val name = state.original.name.ifBlank { state.form.name }.trim()
        ConfirmDialog(
            title = stringResource(R.string.budgets_editor_delete_title),
            text = stringResource(R.string.budgets_editor_delete_text, name),
            confirmLabel = stringResource(R.string.common_delete),
            destructive = true,
            icon = Icons.Rounded.DeleteOutline,
            onConfirm = {
                showDelete = false
                viewModel.delete()
            },
            onDismiss = { showDelete = false },
        )
    }
}

/** Stateless editor UI (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BudgetEditorContent(
    state: BudgetEditorUiState,
    snackbarHostState: SnackbarHostState,
    onClose: () -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onNameChange: (String) -> Unit,
    onActiveChange: (Boolean) -> Unit,
    onNotesChange: (String) -> Unit,
    onAutoTypeChange: (AutoBudgetType) -> Unit,
    onAutoAmountChange: (String) -> Unit,
    onAutoPeriodChange: (BudgetPeriod) -> Unit,
    onAutoCurrencyChange: (String) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(
                            if (state.isNew) R.string.budgets_editor_title_new else R.string.budgets_editor_title_edit,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                    }
                },
                actions = {
                    EditorSaveButton(saving = state.saving, enabled = state.isLoaded && !state.busy, onClick = onSave)
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { padding ->
        val kind = when (state.load) {
            is LoadState.Loading -> 0
            is LoadState.Error -> 1
            is LoadState.Success -> 2
        }
        Crossfade(targetState = kind, label = "budgetEditorLoad") { target ->
            when (target) {
                0 -> BudgetEditorSkeleton(padding)
                1 -> (state.load as? LoadState.Error)?.let { load ->
                    ErrorState(error = load.error, onRetry = onRetry, modifier = Modifier.padding(padding))
                }
                else -> BudgetEditorForm(
                    state = state,
                    padding = padding,
                    onNameChange = onNameChange,
                    onActiveChange = onActiveChange,
                    onNotesChange = onNotesChange,
                    onAutoTypeChange = onAutoTypeChange,
                    onAutoAmountChange = onAutoAmountChange,
                    onAutoPeriodChange = onAutoPeriodChange,
                    onAutoCurrencyChange = onAutoCurrencyChange,
                    onDelete = onDelete,
                )
            }
        }
    }
}

@Composable
private fun EditorSaveButton(saving: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val savingText = stringResource(R.string.common_saving)
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .padding(end = 8.dp)
            .then(if (saving) Modifier.semantics { contentDescription = savingText } else Modifier),
    ) {
        Box(contentAlignment = Alignment.Center) {
            // The label keeps its width while the progress indicator is shown, so the button does not jump.
            Text(text = stringResource(R.string.common_save), modifier = Modifier.alpha(if (saving) 0f else 1f))
            if (saving) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun BudgetEditorForm(
    state: BudgetEditorUiState,
    padding: PaddingValues,
    onNameChange: (String) -> Unit,
    onActiveChange: (Boolean) -> Unit,
    onNotesChange: (String) -> Unit,
    onAutoTypeChange: (AutoBudgetType) -> Unit,
    onAutoAmountChange: (String) -> Unit,
    onAutoPeriodChange: (BudgetPeriod) -> Unit,
    onAutoCurrencyChange: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val form = state.form
    val layoutDirection = LocalLayoutDirection.current
    val currency = state.autoCurrency
    val local = validateBudgetForm(form, currency?.decimals ?: 2, state.attempted)
    val enabled = !state.busy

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
            FormSection(title = stringResource(R.string.budgets_editor_section_basic)) {
                val nameError = state.serverErrors[BudgetField.NAME] ?: local[BudgetField.NAME]?.let { fieldErrorText(it) }
                val nameSupport = nameError
                    ?: if (form.name.length > MAX_BUDGET_NAME - 20) "${form.name.trim().length} / $MAX_BUDGET_NAME" else null
                OutlinedTextField(
                    value = form.name,
                    onValueChange = onNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    label = { Text(stringResource(R.string.common_name)) },
                    singleLine = true,
                    isError = nameError != null,
                    supportingText = nameSupport?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next,
                    ),
                )
                SwitchRow(
                    title = stringResource(R.string.common_active),
                    description = stringResource(R.string.budgets_editor_active_description),
                    checked = form.active,
                    enabled = enabled,
                    onCheckedChange = onActiveChange,
                )
                val notesError = state.serverErrors[BudgetField.NOTES]
                OutlinedTextField(
                    value = form.notes,
                    onValueChange = onNotesChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    label = { Text(stringResource(R.string.common_notes)) },
                    placeholder = { Text(stringResource(R.string.common_optional)) },
                    minLines = 2,
                    maxLines = 5,
                    isError = notesError != null,
                    supportingText = { Text(notesError ?: stringResource(R.string.budgets_editor_notes_description)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            }

            FormSection(title = stringResource(R.string.budgets_editor_section_auto)) {
                Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AutoBudgetType.entries.forEach { type ->
                        AutoTypeOption(
                            type = type,
                            selected = form.autoType == type,
                            enabled = enabled,
                            onSelect = { onAutoTypeChange(type) },
                        )
                    }
                }
                AnimatedVisibility(
                    visible = form.autoType != AutoBudgetType.NONE,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
                        val amountError = state.serverErrors[BudgetField.AUTO_AMOUNT]
                            ?: local[BudgetField.AUTO_AMOUNT]?.let { fieldErrorText(it) }
                        OutlinedTextField(
                            value = form.autoAmount,
                            onValueChange = onAutoAmountChange,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = enabled,
                            label = { Text(stringResource(R.string.budgets_editor_auto_amount)) },
                            placeholder = { Text("0") },
                            suffix = currency?.let { { Text(currencySymbol(it)) } },
                            singleLine = true,
                            isError = amountError != null,
                            supportingText = amountError?.let { { Text(it) } },
                            textStyle = MaterialTheme.typography.titleLarge.tabular,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        )
                        PeriodChips(
                            selected = form.autoPeriod,
                            enabled = enabled,
                            error = state.serverErrors[BudgetField.AUTO_PERIOD],
                            onSelect = onAutoPeriodChange,
                        )
                        CurrencyDropdown(
                            options = state.currencyOptions,
                            selected = currency,
                            primary = state.primary,
                            enabled = enabled,
                            error = state.serverErrors[BudgetField.AUTO_CURRENCY],
                            onSelect = onAutoCurrencyChange,
                        )
                        Text(
                            // Without a server there is no cron: the app itself creates the limits.
                            text = stringResource(
                                if (LocalOfflineData.current) R.string.local_budgets_auto_note else R.string.budgets_editor_auto_cron_note,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                val hint = state.autoHint
                // Keeps the last hint while the banner animates out.
                val lastHint = remember { HintHolder() }
                if (hint != null) lastHint.value = hint
                AnimatedVisibility(visible = hint != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    val res = when (hint ?: lastHint.value) {
                        AutoBudgetHint.NEW -> R.string.budgets_editor_auto_info_new
                        AutoBudgetHint.ENABLE -> R.string.budgets_editor_auto_info_enable
                        AutoBudgetHint.CHANGE -> R.string.budgets_editor_auto_info_change
                        AutoBudgetHint.DISABLE -> R.string.budgets_editor_auto_info_disable
                        null -> null
                    }
                    if (res != null) InfoBanner(text = stringResource(res), icon = Icons.Rounded.Info)
                }
            }

            if (!state.isNew) {
                val error = MaterialTheme.colorScheme.error
                OutlinedButton(
                    onClick = onDelete,
                    enabled = enabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .padding(top = 8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = error),
                    border = BorderStroke(1.dp, if (enabled) error.copy(alpha = 0.5f) else error.copy(alpha = 0.12f)),
                ) {
                    if (state.deleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                    }
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(if (state.deleting) R.string.common_deleting else R.string.budgets_editor_delete))
                }
            }
        }
    }
}

/** Plain holder of the last shown hint (not state: it only matters while the banner animates out). */
private class HintHolder {
    var value: AutoBudgetHint? = null
}

@Composable
private fun fieldErrorText(error: BudgetFieldError): String? = when (error) {
    is BudgetFieldError.Local -> stringResource(error.res)
    is BudgetFieldError.Amount -> amountErrorText(error.input)
    is BudgetFieldError.Server -> error.message
}

/** A rounded card grouping related fields, with a heading. */
@Composable
private fun FormSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 56.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun AutoTypeOption(type: AutoBudgetType, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val description = when (type) {
        AutoBudgetType.NONE -> R.string.budgets_auto_none_description
        AutoBudgetType.RESET -> R.string.budgets_auto_reset_description
        AutoBudgetType.ROLLOVER -> R.string.budgets_auto_rollover_description
        AutoBudgetType.ADJUSTED -> R.string.budgets_auto_adjusted_description
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .clip(MaterialTheme.shapes.medium)
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .heightIn(min = 56.dp)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = stringResource(autoBudgetTypeLabelRes(type)), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(description),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) LocalContentColor.current.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PeriodChips(
    selected: BudgetPeriod,
    enabled: Boolean,
    error: String?,
    onSelect: (BudgetPeriod) -> Unit,
) {
    Column {
        Text(
            text = stringResource(R.string.common_period),
            style = MaterialTheme.typography.labelLarge,
            color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BudgetPeriod.entries.forEach { period ->
                FilterChip(
                    selected = period == selected,
                    onClick = { onSelect(period) },
                    enabled = enabled,
                    label = { Text(stringResource(budgetPeriodLabelRes(period))) },
                )
            }
        }
        if (error != null) {
            Text(text = error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurrencyDropdown(
    options: List<Currency>,
    selected: Currency?,
    primary: Currency?,
    enabled: Boolean,
    error: String?,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedText = selected?.let { currencyOptionText(it, primary) }.orEmpty()
    ExposedDropdownMenuBox(
        expanded = expanded && enabled && options.isNotEmpty(),
        onExpandedChange = { if (enabled) expanded = it },
    ) {
        OutlinedTextField(
            value = selectedText,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            singleLine = true,
            label = { Text(stringResource(R.string.common_currency)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
        )
        ExposedDropdownMenu(
            expanded = expanded && enabled && options.isNotEmpty(),
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { currency ->
                DropdownMenuItem(
                    text = { Text(currencyOptionText(currency, primary), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        expanded = false
                        onSelect(currency.code)
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

@Composable
private fun currencyOptionText(currency: Currency, primary: Currency?): String {
    val base = if (currency.name.isNotBlank() && currency.name != currency.code) "${currency.code} – ${currency.name}" else currency.code
    return if (primary != null && primary.code == currency.code) {
        stringResource(R.string.budgets_editor_auto_currency_primary, base)
    } else {
        base
    }
}

@Composable
private fun BudgetEditorSkeleton(padding: PaddingValues) {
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
        SkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp),
            shape = MaterialTheme.shapes.large,
            progress = progress,
        )
        SkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp),
            shape = MaterialTheme.shapes.large,
            progress = progress,
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

@Composable
private fun EditorPreview(state: BudgetEditorUiState, themeMode: ThemeMode) {
    LampyrisTheme(themeMode = themeMode, dynamicColor = false) {
        BudgetEditorContent(
            state = state,
            snackbarHostState = remember { SnackbarHostState() },
            onClose = {},
            onSave = {},
            onRetry = {},
            onNameChange = {},
            onActiveChange = {},
            onNotesChange = {},
            onAutoTypeChange = {},
            onAutoAmountChange = {},
            onAutoPeriodChange = {},
            onAutoCurrencyChange = {},
            onDelete = {},
        )
    }
}

@Preview(name = "Úprava rozpočtu", showBackground = true, heightDp = 1300)
@Composable
private fun BudgetEditorPreview() {
    val form = BudgetForm(
        name = "Potraviny",
        notes = "Nákupy jídla a drogerie",
        autoType = AutoBudgetType.ROLLOVER,
        autoAmount = "9000",
    )
    EditorPreview(
        state = BudgetEditorUiState(
            isNew = false,
            load = LoadState.Success(Unit),
            form = form.copy(autoAmount = "9500"),
            original = form,
            primary = BudgetPreviewData.czk,
            currencies = listOf(BudgetPreviewData.czk),
        ),
        themeMode = ThemeMode.LIGHT,
    )
}

@Preview(name = "Nový rozpočet – tmavé", showBackground = true, heightDp = 900)
@Composable
private fun BudgetEditorNewPreview() {
    EditorPreview(
        state = BudgetEditorUiState(
            isNew = true,
            load = LoadState.Success(Unit),
            attempted = true,
            primary = BudgetPreviewData.czk,
        ),
        themeMode = ThemeMode.DARK,
    )
}
