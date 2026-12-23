package cz.vymak.lampyris.ui.recurrences

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.ShortText
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material.icons.rounded.Weekend
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.ui.accounts.NewAccount
import cz.vymak.lampyris.ui.accounts.NewAccountEffect
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.common.LocalOwnLedger
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.SingleDatePickerDialog
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.components.transactionTypeIcon
import cz.vymak.lampyris.ui.components.transactionTypeLabel
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatOrdinal
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay

/**
 * Full-screen editor of a recurring transaction: a new one ([recurrenceId] null) or an existing one with exactly one
 * schedule and one part (others are explained as web-only). Unsaved changes are confirmed before [onClose];
 * [onSaved] gets the id of the stored recurrence; [onDeleted] is called after a confirmed, successful delete. Only
 * existing accounts can be chosen, so an empty picker leads to a new one ([newAccount]).
 */
@Composable
fun RecurrenceEditorScreen(
    recurrenceId: String?,
    onClose: () -> Unit,
    onSaved: (recurrenceId: String) -> Unit,
    onDeleted: () -> Unit,
    newType: TransactionType = TransactionType.WITHDRAWAL,
    newAccount: NewAccount = NewAccount(),
) {
    val container = LocalAppContainer.current
    val offline = LocalOfflineData.current
    val ownLedger = LocalOwnLedger.current
    val viewModel: RecurrenceEditorViewModel = viewModel(key = "recurrence-editor-${recurrenceId ?: "new"}") {
        RecurrenceEditorViewModel(
            repository = container.repository,
            management = container.management,
            recurrenceId = recurrenceId,
            newType = newType,
            offline = offline,
            savedState = createSavedStateHandle(),
            server = !ownLedger,
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val currentOnSaved by rememberUpdatedState(onSaved)
    val currentOnClose by rememberUpdatedState(onClose)
    val currentOnDeleted by rememberUpdatedState(onDeleted)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is RecurrenceEditorEvent.Saved -> currentOnSaved(event.recurrenceId)
                RecurrenceEditorEvent.Deleted -> currentOnDeleted()
                is RecurrenceEditorEvent.Failure -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = errorMessage(resources, event.error),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
                is RecurrenceEditorEvent.Message -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(resources.getString(event.res))
                }
            }
        }
    }

    /** The field an account is being created for, in the account editor above this one. */
    var newAccountFor by rememberSaveable { mutableStateOf(PickerTarget.SOURCE) }
    NewAccountEffect(newAccount) { id -> viewModel.onAccountCreated(newAccountFor, id) }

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

    RecurrenceEditorContent(
        state = state,
        actions = viewModel,
        snackbarHostState = snackbarHostState,
        onCloseClick = requestClose,
        onDeleteClick = { showDeleteDialog = true },
        onCreateAccount = { target ->
            val types = state.form.newAccountTypes(target)
            if (types.isNotEmpty()) {
                newAccountFor = target
                viewModel.onPickerDismiss()
                newAccount.open(types)
            }
        },
    )

    if (showDiscardDialog) {
        ConfirmDialog(
            title = stringResource(R.string.recur_discard_title),
            text = stringResource(R.string.recur_discard_text),
            confirmLabel = stringResource(R.string.recur_discard_confirm),
            dismissLabel = stringResource(R.string.recur_keep_editing),
            destructive = true,
            onConfirm = {
                showDiscardDialog = false
                currentOnClose()
            },
            onDismiss = { showDiscardDialog = false },
        )
    }
    if (showDeleteDialog) {
        ConfirmDialog(
            title = stringResource(R.string.recur_delete_title),
            text = stringResource(R.string.recur_delete_text, state.originalTitle ?: state.form.title),
            confirmLabel = stringResource(R.string.common_delete),
            destructive = true,
            icon = Icons.Rounded.DeleteOutline,
            onConfirm = {
                showDeleteDialog = false
                viewModel.onDeleteConfirmed()
            },
            onDismiss = { showDeleteDialog = false },
        )
    }
}

/** Stateless editor UI (top bar, form, picker sheet), driven by [state] and reporting to [actions]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecurrenceEditorContent(
    state: RecurrenceEditorUiState,
    actions: RecurrenceEditorActions,
    snackbarHostState: SnackbarHostState,
    onCloseClick: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    onCreateAccount: (PickerTarget) -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(if (state.isNew) R.string.recur_editor_new else R.string.recur_editor_edit),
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
                    if (state.isLoaded) {
                        SaveButton(saving = state.saving, enabled = !state.busy, onClick = actions::onSave)
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { padding ->
        val kind = when {
            state.load is LoadState.Loading -> 0
            state.load is LoadState.Error -> 1
            state.notEditable -> 2
            else -> 3
        }
        Crossfade(targetState = kind, label = "recurrenceEditorLoad") { shown ->
            when (shown) {
                0 -> EditorSkeleton(padding)
                1 -> (state.load as? LoadState.Error)?.let { error ->
                    ErrorState(error = error.error, onRetry = actions::onRetryLoad, modifier = Modifier.padding(padding))
                }
                2 -> EmptyState(
                    icon = Icons.Rounded.Info,
                    title = stringResource(R.string.recur_web_only_title),
                    message = stringResource(R.string.recur_web_only),
                    modifier = Modifier.padding(padding),
                    action = {
                        FilledTonalButton(onClick = onCloseClick) { Text(stringResource(R.string.common_close)) }
                    },
                )
                else -> EditorForm(
                    state = state,
                    actions = actions,
                    padding = padding,
                    today = today,
                    onDeleteClick = onDeleteClick,
                )
            }
        }
    }

    val picker = state.picker
    if (picker != null) {
        val form = state.form
        val (title, selectedId) = when (picker.target) {
            PickerTarget.SOURCE -> pickerAccountTitle(form.type, PickerTarget.SOURCE) to form.source?.id
            PickerTarget.DESTINATION -> pickerAccountTitle(form.type, PickerTarget.DESTINATION) to form.destination?.id
            PickerTarget.CATEGORY -> stringResource(R.string.recur_pick_category) to form.category?.id
            PickerTarget.BUDGET -> stringResource(R.string.recur_pick_budget) to form.budget?.id
        }
        val emptyAccounts = state.emptyAccounts()
        RecurrencePickerSheet(
            picker = picker,
            title = title,
            selectedId = selectedId,
            noneLabel = when (picker.target) {
                PickerTarget.CATEGORY -> stringResource(R.string.common_no_category)
                PickerTarget.BUDGET -> stringResource(R.string.common_no_budget)
                else -> null
            },
            emptyTitle = stringResource(
                when (emptyAccounts) {
                    EmptyAccounts.NO_ACCOUNT -> R.string.editor_no_accounts_yet
                    EmptyAccounts.NO_OTHER_ACCOUNT -> R.string.editor_no_other_account
                    else -> R.string.common_empty_search
                },
            ),
            emptyHint = when {
                emptyAccounts == EmptyAccounts.NO_COUNTERPARTY -> stringResource(R.string.recur_picker_empty_counterparty)
                picker.target == PickerTarget.CATEGORY -> stringResource(R.string.recur_picker_empty_category)
                else -> null
            },
            onCreateAccount = onCreateAccount.takeIf { emptyAccounts != null && emptyAccounts != EmptyAccounts.NO_MATCH },
            onQueryChange = actions::onPickerQueryChange,
            onPick = actions::onPick,
            onRetry = actions::onPickerRetry,
            onDismiss = actions::onPickerDismiss,
        )
    }
}

/** Label of an account field: "Z účtu" / "Komu" / "Od koho" / "Na účet". */
@Composable
private fun pickerAccountTitle(type: TransactionType, target: PickerTarget): String = stringResource(
    when {
        target == PickerTarget.SOURCE && type == TransactionType.DEPOSIT -> R.string.recur_payer
        target == PickerTarget.SOURCE -> R.string.recur_from_account
        type == TransactionType.WITHDRAWAL -> R.string.recur_payee
        else -> R.string.recur_to_account
    },
)

@Composable
private fun SaveButton(saving: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val savingText = stringResource(R.string.common_saving)
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled && !saving,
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
        SkeletonBlock(Modifier.fillMaxWidth().height(40.dp), shape = MaterialTheme.shapes.extraLarge, progress = progress)
        SkeletonBlock(Modifier.fillMaxWidth().height(132.dp), shape = MaterialTheme.shapes.extraLarge, progress = progress)
        SkeletonBlock(Modifier.fillMaxWidth().height(200.dp), shape = MaterialTheme.shapes.large, progress = progress)
        SkeletonBlock(Modifier.fillMaxWidth().height(320.dp), shape = MaterialTheme.shapes.large, progress = progress)
    }
}

// ---- Form ----

@Composable
private fun EditorForm(
    state: RecurrenceEditorUiState,
    actions: RecurrenceEditorActions,
    padding: PaddingValues,
    today: LocalDate,
    onDeleteClick: () -> Unit,
) {
    val form = state.form
    val enabled = !state.busy
    val layoutDirection = LocalLayoutDirection.current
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
            TypeSelector(selected = form.type, onSelect = actions::onTypeChange, enabled = state.isNew && enabled)
            if (!state.isNew) {
                Text(
                    text = stringResource(R.string.recur_type_locked),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            AmountHero(
                value = form.amount,
                onValueChange = actions::onAmountChange,
                currency = state.amountCurrency,
                type = form.type,
                error = state.error(RecurrenceField.AMOUNT).text(),
                enabled = enabled,
            )
            val foreign = state.foreignAmountNote
            if (foreign != null) {
                InfoBanner(text = stringResource(R.string.recur_foreign_kept, foreign), icon = Icons.Rounded.CurrencyExchange)
            }
            BasicsCard(state = state, actions = actions, enabled = enabled)
            AccountsCard(state = state, actions = actions, enabled = enabled)
            ClassificationCard(state = state, actions = actions, enabled = enabled)
            ScheduleEditorCard(state = state, actions = actions, enabled = enabled, today = today)
            EndCard(state = state, actions = actions, enabled = enabled)
            OptionsCard(state = state, actions = actions, enabled = enabled)
            if (!state.isNew) {
                OutlinedButton(
                    onClick = onDeleteClick,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.recur_delete))
                }
            }
        }
    }
}

@Composable
private fun TypeSelector(selected: TransactionType, onSelect: (TransactionType) -> Unit, enabled: Boolean) {
    val finance = MaterialTheme.financeColors
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        RECURRENCE_TYPES.forEachIndexed { index, type ->
            SegmentedButton(
                selected = type == selected,
                onClick = { onSelect(type) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = RECURRENCE_TYPES.size),
                enabled = enabled,
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = finance.containerForType(type),
                    activeContentColor = finance.onContainerForType(type),
                ),
                icon = {
                    Icon(
                        imageVector = transactionTypeIcon(type),
                        contentDescription = null,
                        modifier = Modifier.size(SegmentedButtonDefaults.IconSize),
                    )
                },
                label = { Text(text = transactionTypeLabel(type), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun BasicsCard(state: RecurrenceEditorUiState, actions: RecurrenceEditorActions, enabled: Boolean) {
    val form = state.form
    EditorCard(title = stringResource(R.string.recur_section_basics)) {
        val titleError = state.error(RecurrenceField.TITLE).text()
        OutlinedTextField(
            value = form.title,
            onValueChange = actions::onTitleChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(stringResource(R.string.recur_field_title)) },
            placeholder = { Text(stringResource(R.string.recur_field_title_placeholder)) },
            leadingIcon = { Icon(imageVector = Icons.Rounded.Title, contentDescription = null) },
            isError = titleError != null,
            supportingText = titleError?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        )
        val descriptionError = state.error(RecurrenceField.TX_DESCRIPTION).text()
        OutlinedTextField(
            value = form.transactionDescription,
            onValueChange = actions::onTransactionDescriptionChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(stringResource(R.string.recur_field_tx_description)) },
            leadingIcon = { Icon(imageVector = Icons.AutoMirrored.Rounded.ShortText, contentDescription = null) },
            isError = descriptionError != null,
            supportingText = { Text(descriptionError ?: stringResource(R.string.recur_field_tx_description_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        )
    }
}

@Composable
private fun AccountsCard(state: RecurrenceEditorUiState, actions: RecurrenceEditorActions, enabled: Boolean) {
    val form = state.form
    EditorCard(title = stringResource(R.string.common_accounts)) {
        AccountField(
            label = pickerAccountTitle(form.type, PickerTarget.SOURCE),
            account = form.source,
            onClick = { actions.onOpenPicker(PickerTarget.SOURCE) },
            error = state.error(RecurrenceField.SOURCE).text(),
            enabled = enabled,
        )
        if (form.type == TransactionType.TRANSFER) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                FilledTonalIconButton(
                    onClick = actions::onSwapAccounts,
                    enabled = enabled && (form.source != null || form.destination != null),
                ) {
                    Icon(imageVector = Icons.Rounded.SwapVert, contentDescription = stringResource(R.string.recur_swap_accounts))
                }
            }
        }
        AccountField(
            label = pickerAccountTitle(form.type, PickerTarget.DESTINATION),
            account = form.destination,
            onClick = { actions.onOpenPicker(PickerTarget.DESTINATION) },
            error = state.error(RecurrenceField.DESTINATION).text(),
            enabled = enabled,
        )
    }
}

@Composable
private fun ClassificationCard(state: RecurrenceEditorUiState, actions: RecurrenceEditorActions, enabled: Boolean) {
    val form = state.form
    EditorCard(title = stringResource(R.string.recur_section_classification)) {
        PickerField(
            value = form.category?.name ?: stringResource(R.string.common_no_category),
            label = stringResource(R.string.common_category),
            onClick = { actions.onOpenPicker(PickerTarget.CATEGORY) },
            leadingIcon = Icons.Rounded.Category,
            error = state.error(RecurrenceField.CATEGORY).text(),
            enabled = enabled,
        )
        if (form.type == TransactionType.WITHDRAWAL) {
            PickerField(
                value = form.budget?.name ?: stringResource(R.string.common_no_budget),
                label = stringResource(R.string.common_budget),
                onClick = { actions.onOpenPicker(PickerTarget.BUDGET) },
                leadingIcon = Icons.Rounded.DonutLarge,
                error = state.error(RecurrenceField.BUDGET).text(),
                enabled = enabled,
            )
        }
        TagsInput(
            tags = form.tags,
            input = form.tagInput,
            suggestions = state.tagSuggestions,
            onInputChange = actions::onTagInputChange,
            onCommit = actions::onTagCommit,
            onPick = actions::onTagPick,
            onRemove = actions::onTagRemove,
            error = state.error(RecurrenceField.TAGS).text(),
            enabled = enabled,
        )
    }
}

/** First date, repetition type with its moment, interval, weekend handling and the live preview. */
@Composable
private fun ScheduleEditorCard(
    state: RecurrenceEditorUiState,
    actions: RecurrenceEditorActions,
    enabled: Boolean,
    today: LocalDate,
) {
    val form = state.form
    var showFirstDatePicker by rememberSaveable { mutableStateOf(false) }
    var showYearlyPicker by rememberSaveable { mutableStateOf(false) }
    EditorCard(title = stringResource(R.string.recur_section_schedule)) {
        PickerField(
            value = formatDate(form.firstDate),
            label = stringResource(R.string.recur_field_first_date),
            onClick = { showFirstDatePicker = true },
            leadingIcon = Icons.Rounded.Today,
            trailingIcon = null,
            supportingText = stringResource(R.string.recur_field_first_date_hint),
            error = state.error(RecurrenceField.FIRST_DATE).text(),
            enabled = enabled,
        )
        DropdownField(
            label = stringResource(R.string.recur_field_repetition),
            selected = form.repetitionType,
            options = RepetitionType.entries.toList(),
            optionLabel = { stringResource(repetitionTypeLabelRes(it)) },
            onSelect = actions::onRepetitionTypeChange,
            leadingIcon = Icons.Rounded.Repeat,
            error = state.error(RecurrenceField.REPETITION).text(),
            enabled = enabled,
        )
        val momentError = state.error(RecurrenceField.MOMENT).text()
        when (form.repetitionType) {
            RepetitionType.DAILY -> FieldSupport(text = null, error = momentError)
            RepetitionType.WEEKLY -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel(stringResource(R.string.recur_field_weekday))
                WeekdayChips(selected = form.weekday, onSelect = actions::onWeekdayChange, enabled = enabled)
                FieldSupport(text = null, error = momentError)
            }
            RepetitionType.MONTHLY -> DropdownField(
                label = stringResource(R.string.recur_field_day_of_month),
                selected = form.dayOfMonth,
                options = (1..31).toList(),
                optionLabel = { stringResource(R.string.recur_day_value, it) },
                onSelect = actions::onDayOfMonthChange,
                leadingIcon = Icons.Rounded.CalendarMonth,
                supportingText = if (form.dayOfMonth > 28) stringResource(R.string.recur_day_of_month_short_hint) else null,
                error = momentError,
                enabled = enabled,
            )
            RepetitionType.NDOM -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel(stringResource(R.string.recur_field_week_of_month))
                NumberChips(
                    values = 1..5,
                    selected = form.nthWeek,
                    label = { formatOrdinal(it) },
                    onSelect = actions::onNthWeekChange,
                    enabled = enabled,
                )
                FieldLabel(stringResource(R.string.recur_field_weekday), modifier = Modifier.padding(top = 4.dp))
                WeekdayChips(selected = form.nthWeekday, onSelect = actions::onNthWeekdayChange, enabled = enabled)
                FieldSupport(
                    text = if (form.nthWeek == 5) stringResource(R.string.recur_week_five_hint) else null,
                    error = momentError,
                )
            }
            RepetitionType.YEARLY -> PickerField(
                value = formatMonthDay(form.yearlyDate),
                label = stringResource(R.string.recur_field_yearly_date),
                onClick = { showYearlyPicker = true },
                leadingIcon = Icons.Rounded.Event,
                trailingIcon = null,
                error = momentError,
                enabled = enabled,
            )
        }
        val skipOptions = remember(form.skip) { (0..11).toList().let { if (form.skip > 11) it + form.skip else it } }
        DropdownField(
            label = stringResource(R.string.recur_field_interval),
            selected = form.skip,
            options = skipOptions,
            optionLabel = { intervalLabel(form.repetitionType, it) },
            onSelect = actions::onSkipChange,
            leadingIcon = Icons.Rounded.Repeat,
            error = state.error(RecurrenceField.SKIP).text(),
            enabled = enabled,
        )
        DropdownField(
            label = stringResource(R.string.recur_field_weekend),
            selected = form.weekend,
            options = WeekendHandling.entries.toList(),
            optionLabel = { stringResource(weekendLabelRes(it)) },
            onSelect = actions::onWeekendChange,
            leadingIcon = Icons.Rounded.Weekend,
            error = state.error(RecurrenceField.WEEKEND).text(),
            enabled = enabled,
        )
        SchedulePreview(form = form, isNew = state.isNew, today = today)
    }

    if (showFirstDatePicker) {
        SingleDatePickerDialog(
            initial = form.firstDate,
            onDismiss = { showFirstDatePicker = false },
            onConfirm = {
                showFirstDatePicker = false
                actions.onFirstDateChange(it)
            },
        )
    }
    if (showYearlyPicker) {
        var year = form.firstDate.year
        while (!form.yearlyDate.isValidYear(year)) year++
        SingleDatePickerDialog(
            initial = form.yearlyDate.atYear(year),
            onDismiss = { showYearlyPicker = false },
            onConfirm = {
                showYearlyPicker = false
                actions.onYearlyDateChange(MonthDay.from(it))
            },
        )
    }
}

@Composable
private fun SchedulePreview(form: RecurrenceForm, isNew: Boolean, today: LocalDate) {
    val rule = form.rule
    val count = if (form.endMode == RecurrenceEndMode.COUNT) form.parsedCount else null
    val until = if (form.endMode == RecurrenceEndMode.UNTIL_DATE) form.repeatUntil else null
    val byCalendar = LocalOwnLedger.current
    val dates = remember(rule, form.skip, form.weekend, form.firstDate, until, count, isNew, today, byCalendar) {
        previewOccurrences(
            rule = rule,
            skip = form.skip,
            weekend = form.weekend,
            firstDate = form.firstDate,
            today = today,
            repeatUntil = until,
            // Only a new recurrence has created nothing yet; the server counts existing transactions too (G23).
            maxRepetitions = if (isNew) count else null,
            byCalendar = byCalendar,
        )
    }
    val last = remember(rule, form.skip, form.weekend, form.firstDate, count, isNew, byCalendar) {
        if (isNew && count != null) lastOccurrence(rule, form.skip, form.weekend, form.firstDate, count, byCalendar) else null
    }
    SchedulePreviewCard(
        scheduleText = repetitionText(rule, form.skip),
        weekendText = if (form.weekend != WeekendHandling.KEEP) {
            stringResource(R.string.recur_preview_weekend, stringResource(weekendLabelRes(form.weekend)))
        } else {
            null
        },
        nextDates = dates.takeIf { it.isNotEmpty() }?.let { list ->
            stringResource(R.string.recur_preview_next, list.joinToString(" · ") { formatDate(it) })
        },
        lastDate = last?.let { stringResource(R.string.recur_preview_last, formatDate(it)) },
    )
}

@Composable
private fun EndCard(state: RecurrenceEditorUiState, actions: RecurrenceEditorActions, enabled: Boolean) {
    val form = state.form
    var showUntilPicker by rememberSaveable { mutableStateOf(false) }
    EditorCard(title = stringResource(R.string.recur_section_end)) {
        val modes = RecurrenceEndMode.entries
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            modes.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = form.endMode == mode,
                    onClick = { actions.onEndModeChange(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                    enabled = enabled,
                    label = {
                        Text(
                            text = stringResource(
                                when (mode) {
                                    RecurrenceEndMode.FOREVER -> R.string.recur_end_forever
                                    RecurrenceEndMode.UNTIL_DATE -> R.string.recur_end_until
                                    RecurrenceEndMode.COUNT -> R.string.recur_end_count_short
                                },
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
        when (form.endMode) {
            RecurrenceEndMode.FOREVER -> FieldSupport(text = stringResource(R.string.recur_end_forever_hint), error = null)
            RecurrenceEndMode.UNTIL_DATE -> PickerField(
                value = form.repeatUntil?.let(::formatDate).orEmpty(),
                label = stringResource(R.string.recur_field_until),
                onClick = { showUntilPicker = true },
                leadingIcon = Icons.Rounded.EventBusy,
                trailingIcon = null,
                error = state.error(RecurrenceField.END_DATE).text(),
                enabled = enabled,
            )
            RecurrenceEndMode.COUNT -> {
                val countError = state.error(RecurrenceField.END_COUNT).text()
                OutlinedTextField(
                    value = form.repetitionCount,
                    onValueChange = actions::onRepetitionCountChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    label = { Text(stringResource(R.string.recur_end_count)) },
                    leadingIcon = { Icon(imageVector = Icons.Rounded.Repeat, contentDescription = null) },
                    isError = countError != null,
                    supportingText = {
                        Text(
                            countError ?: stringResource(
                                if (state.isNew) R.string.recur_field_count_hint else R.string.recur_field_count_hint_edit,
                            ),
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                )
            }
        }
    }
    if (showUntilPicker) {
        SingleDatePickerDialog(
            initial = form.repeatUntil ?: form.firstDate.plusYears(1),
            onDismiss = { showUntilPicker = false },
            onConfirm = {
                showUntilPicker = false
                actions.onRepeatUntilChange(it)
            },
        )
    }
}

@Composable
private fun OptionsCard(state: RecurrenceEditorUiState, actions: RecurrenceEditorActions, enabled: Boolean) {
    val form = state.form
    EditorCard(title = stringResource(R.string.recur_section_options)) {
        SwitchRow(
            title = stringResource(R.string.recur_field_apply_rules),
            supporting = stringResource(R.string.recur_field_apply_rules_hint),
            checked = form.applyRules,
            onCheckedChange = actions::onApplyRulesChange,
            icon = Icons.Rounded.AutoFixHigh,
            enabled = enabled,
        )
        SwitchRow(
            title = stringResource(R.string.common_active),
            supporting = stringResource(R.string.recur_field_active_hint),
            checked = form.active,
            onCheckedChange = actions::onActiveChange,
            icon = Icons.Rounded.PlayCircle,
            enabled = enabled,
        )
        val notesError = state.error(RecurrenceField.NOTES).text()
        val flattenHint = if (state.notesLoseLineBreaks) {
            stringResource(R.string.recur_notes_flatten_hint)
        } else {
            null
        }
        OutlinedTextField(
            value = form.notes,
            onValueChange = actions::onNotesChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(stringResource(R.string.common_notes)) },
            leadingIcon = { Icon(imageVector = Icons.AutoMirrored.Rounded.Notes, contentDescription = null) },
            isError = notesError != null,
            supportingText = (notesError ?: flattenHint)?.let { { Text(it) } },
            minLines = 2,
            maxLines = 8,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
    }
}

// ---- Previews ----

private object PreviewEditorActions : RecurrenceEditorActions {
    override fun onRetryLoad() = Unit
    override fun onSave() = Unit
    override fun onTypeChange(type: TransactionType) = Unit
    override fun onTitleChange(text: String) = Unit
    override fun onAmountChange(text: String) = Unit
    override fun onTransactionDescriptionChange(text: String) = Unit
    override fun onOpenPicker(target: PickerTarget) = Unit
    override fun onPickerQueryChange(query: String) = Unit
    override fun onPickerRetry() = Unit
    override fun onPick(target: PickerTarget, option: PickerOption?) = Unit
    override fun onPickerDismiss() = Unit
    override fun onSwapAccounts() = Unit
    override fun onTagInputChange(text: String) = Unit
    override fun onTagCommit() = Unit
    override fun onTagPick(tag: String) = Unit
    override fun onTagRemove(tag: String) = Unit
    override fun onFirstDateChange(date: LocalDate) = Unit
    override fun onRepetitionTypeChange(type: RepetitionType) = Unit
    override fun onWeekdayChange(day: DayOfWeek) = Unit
    override fun onDayOfMonthChange(day: Int) = Unit
    override fun onNthWeekChange(week: Int) = Unit
    override fun onNthWeekdayChange(day: DayOfWeek) = Unit
    override fun onYearlyDateChange(date: MonthDay) = Unit
    override fun onSkipChange(skip: Int) = Unit
    override fun onWeekendChange(weekend: WeekendHandling) = Unit
    override fun onEndModeChange(mode: RecurrenceEndMode) = Unit
    override fun onRepeatUntilChange(date: LocalDate) = Unit
    override fun onRepetitionCountChange(text: String) = Unit
    override fun onApplyRulesChange(value: Boolean) = Unit
    override fun onActiveChange(value: Boolean) = Unit
    override fun onNotesChange(text: String) = Unit
    override fun onDeleteConfirmed() = Unit
}

@Composable
private fun EditorPreview(state: RecurrenceEditorUiState, dark: Boolean = false) {
    LampyrisTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) {
        RecurrenceEditorContent(
            state = state,
            actions = PreviewEditorActions,
            snackbarHostState = remember { SnackbarHostState() },
            onCloseClick = {},
            onDeleteClick = {},
            today = RecurrencePreviewToday,
        )
    }
}

private val PreviewChecking = AccountChoice(id = "1", name = "Běžný účet", kind = AccountKind.ASSET, currency = RecurrencePreviewCzk)

@Preview(name = "Nová opakovaná transakce", showBackground = true, heightDp = 2000)
@Composable
private fun RecurrenceEditorNewPreview() {
    EditorPreview(
        RecurrenceEditorUiState(
            isNew = true,
            load = LoadState.Success(Unit),
            primaryCurrency = RecurrencePreviewCzk,
            form = RecurrenceForm(
                type = TransactionType.WITHDRAWAL,
                title = "Nájem",
                amount = "14500",
                transactionDescription = "Nájem",
                source = PreviewChecking,
                destination = AccountChoice(id = "7", name = "Pronajímatel", kind = AccountKind.EXPENSE, currency = null),
                category = NamedChoice("3", "Bydlení"),
                budget = NamedChoice("4", "Domácnost"),
                tags = listOf("byt"),
                firstDate = LocalDate.of(2027, 1, 15),
                weekend = WeekendHandling.NEXT_MONDAY,
            ),
        ),
    )
}

@Preview(name = "Úprava – n-tý den v měsíci (tmavý)", showBackground = true, heightDp = 2000)
@Composable
private fun RecurrenceEditorEditPreview() {
    EditorPreview(
        RecurrenceEditorUiState(
            isNew = false,
            load = LoadState.Success(Unit),
            primaryCurrency = RecurrencePreviewCzk,
            originalTitle = "Spoření",
            form = RecurrenceForm(
                type = TransactionType.TRANSFER,
                title = "Spoření",
                amount = "5000",
                transactionDescription = "Měsíční spoření",
                descriptionFollowsTitle = false,
                source = PreviewChecking,
                destination = AccountChoice(id = "2", name = "Spořicí účet", kind = AccountKind.ASSET, currency = RecurrencePreviewCzk),
                firstDate = LocalDate.of(2025, 1, 2),
                repetitionType = RepetitionType.NDOM,
                nthWeek = 1,
                nthWeekday = DayOfWeek.THURSDAY,
                momentFollowsFirstDate = false,
                endMode = RecurrenceEndMode.COUNT,
                repetitionCount = "24",
                notes = "Automatické spoření",
            ),
        ),
        dark = true,
    )
}
