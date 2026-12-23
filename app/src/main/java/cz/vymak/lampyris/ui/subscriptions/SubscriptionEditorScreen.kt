package cz.vymak.lampyris.ui.subscriptions

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.matching.ruleAmountBounds
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.SingleDatePickerDialog
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.components.repeatFrequencyLabelRes
import cz.vymak.lampyris.ui.editor.ClickableField
import cz.vymak.lampyris.ui.editor.EditorSection
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.groups.ObjectGroupField
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.tabular
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Maximum width of the form on tablets and in landscape. */
private val MaxFormWidth = 640.dp

/**
 * Full-screen editor of a subscription ("Pravidelná platba"; [subscriptionId] null = new). Close (X) asks before
 * discarding changes; [onSaved] gets the id of the stored subscription, [onDeleted] is called after a confirmed
 * delete. A new subscription can also get a rule that links matching transactions to it automatically.
 */
@Composable
fun SubscriptionEditorScreen(
    subscriptionId: String?,
    onClose: () -> Unit,
    onSaved: (subscriptionId: String) -> Unit,
    onDeleted: () -> Unit,
    prefill: SubscriptionPrefill? = null,
) {
    val container = LocalAppContainer.current
    val resources = LocalResources.current
    val offline = LocalOfflineData.current
    val viewModel: SubscriptionEditorViewModel = viewModel(key = "subscriptionEditor:" + (subscriptionId ?: "new")) {
        SubscriptionEditorViewModel(
            management = container.management,
            repository = container.repository,
            subscriptionId = subscriptionId,
            ruleTexts = MatchingRuleTexts(
                ruleTitleFormat = resources.getString(R.string.subs_editor_rule_title_format),
                ruleDescription = resources.getString(R.string.subs_editor_rule_description),
                groupTitle = resources.getString(R.string.subs_editor_rule_group_title),
                groupDescription = resources.getString(R.string.subs_editor_rule_group_description),
            ),
            prefill = prefill,
            datesRemovable = offline,
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val currentOnSaved by rememberUpdatedState(onSaved)
    val currentOnDeleted by rememberUpdatedState(onDeleted)
    val currentOnClose by rememberUpdatedState(onClose)
    val currentResources by rememberUpdatedState(resources)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is SubscriptionEditorEvent.Saved -> currentOnSaved(event.subscriptionId)
                SubscriptionEditorEvent.Deleted -> currentOnDeleted()
                is SubscriptionEditorEvent.Failure -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = errorMessage(currentResources, event.error),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
                is SubscriptionEditorEvent.Message -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(currentResources.getString(event.res))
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
    // While a request runs, back is swallowed: leaving would cancel it halfway.
    BackHandler(enabled = state.busy || state.dirty, onBack = requestClose)

    SubscriptionEditorContent(
        state = state,
        actions = viewModel,
        snackbarHostState = snackbarHostState,
        onCloseClick = requestClose,
        onDeleteClick = { showDeleteDialog = true },
    )

    if (showDiscardDialog) {
        ConfirmDialog(
            title = stringResource(R.string.subs_editor_discard_title),
            text = stringResource(R.string.subs_editor_discard_text),
            confirmLabel = stringResource(R.string.subs_editor_discard_confirm),
            dismissLabel = stringResource(R.string.subs_editor_keep_editing),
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
            title = stringResource(R.string.subs_editor_delete_title),
            // A server may go on showing the name with its transactions, the offline ledger removes the link.
            text = stringResource(
                if (offline) R.string.local_subs_delete_text else R.string.subs_editor_delete_text,
                state.initialForm.name.trim(),
            ),
            confirmLabel = stringResource(R.string.common_delete),
            destructive = true,
            icon = Icons.Rounded.DeleteOutline,
            onConfirm = {
                showDeleteDialog = false
                viewModel.delete()
            },
            onDismiss = { showDeleteDialog = false },
        )
    }
    state.ruleFailure?.let { failure ->
        RuleFailureDialog(failure = failure, onRetry = viewModel::retryRule, onSkip = viewModel::skipRule)
    }
}

/** Stateless editor UI (top bar and form), driven by [state] and reporting to [actions]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubscriptionEditorContent(
    state: SubscriptionEditorUiState,
    actions: SubscriptionEditorActions,
    snackbarHostState: SnackbarHostState,
    onCloseClick: () -> Unit,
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
                        text = stringResource(if (state.isNew) R.string.subs_editor_title_new else R.string.subs_editor_title_edit),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCloseClick, enabled = !state.busy) {
                        Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                    }
                },
                actions = {
                    SaveButton(saving = state.saving, enabled = state.canSave, onClick = actions::onSave)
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
        Crossfade(targetState = kind, label = "subscriptionEditorLoad") { target ->
            when (target) {
                0 -> EditorSkeleton(padding)
                1 -> (state.load as? LoadState.Error)?.let { error ->
                    ErrorState(error = error.error, onRetry = actions::onRetryLoad, modifier = Modifier.padding(padding))
                }
                else -> SubscriptionFormContent(state = state, actions = actions, padding = padding, onDeleteClick = onDeleteClick)
            }
        }
    }
}

@Composable
private fun SubscriptionFormContent(
    state: SubscriptionEditorUiState,
    actions: SubscriptionEditorActions,
    padding: PaddingValues,
    onDeleteClick: () -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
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
                .widthIn(max = MaxFormWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            state.unsupportedFrequency?.let { raw ->
                InfoBanner(
                    text = stringResource(
                        R.string.subs_editor_unsupported_frequency,
                        repeatFrequencyLabelRes(raw)?.let { stringResource(it) } ?: raw,
                    ),
                    tone = BannerTone.Warning,
                )
            }

            EditorSection {
                OutlinedTextField(
                    value = state.form.name,
                    onValueChange = actions::onNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    label = { Text(stringResource(R.string.common_name)) },
                    placeholder = { Text(stringResource(R.string.subs_editor_name_placeholder)) },
                    leadingIcon = { Icon(imageVector = Icons.Rounded.EventRepeat, contentDescription = null) },
                    isError = state.error(SubscriptionField.NAME) != null,
                    supportingText = state.error(SubscriptionField.NAME).text()?.let { { Text(it) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                )
            }

            AmountSection(state = state, actions = actions, enabled = enabled)
            RepeatSection(state = state, actions = actions, enabled = enabled)
            EndSection(state = state, actions = actions, enabled = enabled)
            OtherSection(state = state, actions = actions, enabled = enabled)
            if (state.isNew) RuleSection(state = state, actions = actions, enabled = enabled)

            if (!state.isNew) {
                DeleteButton(
                    text = stringResource(R.string.subs_editor_delete),
                    deleting = state.deleting,
                    enabled = enabled,
                    onClick = onDeleteClick,
                )
            }
        }
    }
}

// ---- Amount ----

@Composable
private fun AmountSection(state: SubscriptionEditorUiState, actions: SubscriptionEditorActions, enabled: Boolean) {
    val form = state.form
    val symbol = state.currency?.let(::currencySymbol)
    EditorSection(title = stringResource(R.string.common_amount)) {
        SwitchRow(
            title = stringResource(R.string.subs_editor_fixed_amount),
            supporting = stringResource(
                if (form.fixedAmount) R.string.subs_editor_fixed_amount_on else R.string.subs_editor_fixed_amount_off,
            ),
            checked = form.fixedAmount,
            onCheckedChange = actions::onFixedAmountChange,
            enabled = enabled,
        )
        if (form.fixedAmount) {
            AmountField(
                value = form.amountMin,
                onValueChange = actions::onAmountMinChange,
                label = stringResource(R.string.common_amount),
                symbol = symbol,
                enabled = enabled,
                error = state.error(SubscriptionField.AMOUNT_MIN).text(),
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AmountField(
                    value = form.amountMin,
                    onValueChange = actions::onAmountMinChange,
                    label = stringResource(R.string.subs_editor_amount_min),
                    symbol = symbol,
                    enabled = enabled,
                    error = state.error(SubscriptionField.AMOUNT_MIN).text(),
                    modifier = Modifier.weight(1f),
                )
                AmountField(
                    value = form.amountMax,
                    onValueChange = actions::onAmountMaxChange,
                    label = stringResource(R.string.subs_editor_amount_max),
                    symbol = symbol,
                    enabled = enabled,
                    error = state.error(SubscriptionField.AMOUNT_MAX).text(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        CurrencyField(
            currencies = state.currencies,
            selectedCode = form.currencyCode,
            onSelect = actions::onCurrencyChange,
            enabled = enabled,
            error = state.error(SubscriptionField.CURRENCY).text(),
        )
    }
}

@Composable
private fun AmountField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    symbol: String?,
    enabled: Boolean,
    error: String?,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= MAX_AMOUNT_TEXT_LENGTH) onValueChange(it) },
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = { Text("0") },
        textStyle = MaterialTheme.typography.amountMedium,
        suffix = symbol?.let { { Text(text = it, style = MaterialTheme.typography.titleMedium) } },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
    )
}

private const val MAX_AMOUNT_TEXT_LENGTH = 18

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurrencyField(
    currencies: List<Currency>,
    selectedCode: String?,
    onSelect: (String) -> Unit,
    enabled: Boolean,
    error: String?,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = currencies.firstOrNull { it.code == selectedCode }
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = it },
    ) {
        OutlinedTextField(
            value = selected?.let { currencyLabel(it) } ?: selectedCode.orEmpty(),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
            label = { Text(stringResource(R.string.common_currency)) },
            leadingIcon = { Icon(imageVector = Icons.Rounded.CurrencyExchange, contentDescription = null) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            singleLine = true,
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            currencies.forEach { currency ->
                DropdownMenuItem(
                    text = { Text(text = currencyLabel(currency), maxLines = 1, overflow = TextOverflow.Ellipsis) },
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

/** "CZK · Koruna česká" (just the code when the name repeats it). */
private fun currencyLabel(currency: Currency): String =
    if (currency.name.isBlank() || currency.name == currency.code) currency.code else currency.code + " · " + currency.name

// ---- Repetition ----

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RepeatSection(state: SubscriptionEditorUiState, actions: SubscriptionEditorActions, enabled: Boolean) {
    val form = state.form
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    EditorSection(title = stringResource(R.string.subs_editor_section_repeat)) {
        ClickableField(
            value = formatDate(form.date),
            label = stringResource(R.string.subs_editor_first_date),
            onClick = { showDatePicker = true },
            leadingIcon = Icons.Rounded.CalendarMonth,
            trailingIcon = null,
            supportingText = stringResource(R.string.subs_editor_first_date_hint),
            error = state.error(SubscriptionField.DATE).text(),
            enabled = enabled,
        )

        Text(
            text = stringResource(R.string.subs_editor_frequency),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            EDITABLE_FREQUENCIES.forEach { frequency ->
                val selected = form.frequency == frequency
                FilterChip(
                    selected = selected,
                    onClick = { actions.onFrequencyChange(frequency) },
                    enabled = enabled,
                    label = { Text(frequencyChipLabel(frequency)) },
                    leadingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.EventRepeat,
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
        state.error(SubscriptionField.FREQUENCY).text()?.let { ErrorLine(it) }

        val frequency = form.frequency
        if (frequency != null) {
            IntervalStepper(
                every = form.every,
                frequency = frequency,
                onEveryChange = actions::onEveryChange,
                enabled = enabled,
                error = state.error(SubscriptionField.SKIP).text(),
            )
            NextPaymentsPreview(state)
        }
    }
    if (showDatePicker) {
        SingleDatePickerDialog(
            initial = form.date,
            onDismiss = { showDatePicker = false },
            onConfirm = {
                actions.onDateChange(it)
                showDatePicker = false
            },
        )
    }
}

@Composable
private fun frequencyChipLabel(frequency: RepeatFrequency): String =
    repeatFrequencyLabelRes(frequency.apiValue)?.let { stringResource(it) } ?: frequency.apiValue

/** "Interval · Každé 2 měsíce" with − N + buttons (N = skip + 1). */
@Composable
private fun IntervalStepper(
    every: Int,
    frequency: RepeatFrequency,
    onEveryChange: (Int) -> Unit,
    enabled: Boolean,
    error: String?,
) {
    val summary = frequencyLabel(frequency.apiValue, every - 1)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) {},
            ) {
                Text(text = stringResource(R.string.subs_editor_interval), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalIconButton(onClick = { onEveryChange(every - 1) }, enabled = enabled && every > 1) {
                Icon(imageVector = Icons.Rounded.Remove, contentDescription = stringResource(R.string.subs_editor_interval_less))
            }
            Text(
                text = every.toString(),
                style = MaterialTheme.typography.titleMedium.tabular,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .width(40.dp)
                    .clearAndSetSemantics { contentDescription = summary },
            )
            FilledTonalIconButton(onClick = { onEveryChange(every + 1) }, enabled = enabled && every < MAX_EVERY) {
                Icon(imageVector = Icons.Rounded.Add, contentDescription = stringResource(R.string.subs_editor_interval_more))
            }
        }
        error?.let { ErrorLine(it) }
    }
}

/** The next three expected payments computed from the form (same arithmetic as the list screen). */
@Composable
private fun NextPaymentsPreview(state: SubscriptionEditorUiState) {
    val currency = state.currency ?: Currency(id = "", code = "", symbol = "")
    val subscription = state.form.previewSubscription(currency) ?: return
    val from = maxOf(state.today, state.form.date)
    val dates = subscription.occurrences(from, from.plusYears(6), limit = 3) ?: return
    val text = if (dates.isEmpty()) {
        stringResource(R.string.subs_editor_next_none)
    } else {
        stringResource(R.string.subs_editor_next_payments, dates.joinToString(" · ") { formatDate(it) })
    }
    HintLine(icon = Icons.Rounded.Event, text = text)
}

// ---- End and extension ----

@Composable
private fun EndSection(state: SubscriptionEditorUiState, actions: SubscriptionEditorActions, enabled: Boolean) {
    val form = state.form
    val defaultPickerDate = maxOf(form.date, state.today).plusYears(1)
    EditorSection(title = stringResource(R.string.subs_editor_section_end)) {
        OptionalDateField(
            value = form.endDate,
            label = stringResource(R.string.subs_editor_end_date),
            placeholder = stringResource(R.string.subs_editor_end_date_none),
            icon = Icons.Rounded.EventBusy,
            pickerInitial = form.endDate ?: defaultPickerDate,
            onChange = actions::onEndDateChange,
            canClear = !state.endDateLocked,
            enabled = enabled,
            supportingText = if (state.endDateLocked) stringResource(R.string.subs_editor_date_locked) else null,
            error = state.error(SubscriptionField.END_DATE).text(),
        )
        OptionalDateField(
            value = form.extensionDate,
            label = stringResource(R.string.subs_editor_extension_date),
            placeholder = stringResource(R.string.subs_editor_extension_date_none),
            icon = Icons.Rounded.Update,
            pickerInitial = form.extensionDate ?: defaultPickerDate,
            onChange = actions::onExtensionDateChange,
            canClear = !state.extensionDateLocked,
            enabled = enabled,
            supportingText = if (state.extensionDateLocked) {
                stringResource(R.string.subs_editor_date_locked)
            } else {
                stringResource(R.string.subs_editor_extension_date_hint)
            },
            error = state.error(SubscriptionField.EXTENSION_DATE).text(),
        )
        AnimatedVisibility(visible = state.setsPermanentDate) {
            InfoBanner(text = stringResource(R.string.subs_editor_dates_permanent), tone = BannerTone.Warning)
        }
    }
}

/** A date that can be empty: the field opens a date picker, the clear button removes it (when allowed). */
@Composable
private fun OptionalDateField(
    value: LocalDate?,
    label: String,
    placeholder: String,
    icon: ImageVector,
    pickerInitial: LocalDate,
    onChange: (LocalDate?) -> Unit,
    canClear: Boolean,
    enabled: Boolean,
    supportingText: String?,
    error: String?,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.Top) {
        ClickableField(
            value = value?.let(::formatDate).orEmpty(),
            label = label,
            onClick = { showPicker = true },
            leadingIcon = icon,
            trailingIcon = null,
            placeholder = placeholder,
            supportingText = supportingText,
            error = error,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        if (value != null && canClear) {
            IconButton(
                onClick = { onChange(null) },
                enabled = enabled,
                modifier = Modifier.padding(start = 4.dp, top = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Clear,
                    contentDescription = stringResource(R.string.subs_editor_clear_date, label),
                )
            }
        }
    }
    if (showPicker) {
        SingleDatePickerDialog(
            initial = pickerInitial,
            onDismiss = { showPicker = false },
            onConfirm = {
                onChange(it)
                showPicker = false
            },
        )
    }
}

// ---- Other ----

@Composable
private fun OtherSection(state: SubscriptionEditorUiState, actions: SubscriptionEditorActions, enabled: Boolean) {
    val form = state.form
    EditorSection(title = stringResource(R.string.subs_editor_section_other)) {
        SwitchRow(
            title = stringResource(R.string.common_active),
            supporting = stringResource(R.string.subs_editor_active_hint),
            checked = form.active,
            onCheckedChange = actions::onActiveChange,
            enabled = enabled,
        )
        ObjectGroupField(value = form.group, onValueChange = actions::onGroupChange, enabled = enabled)
        state.error(SubscriptionField.GROUP).text()?.let { ErrorLine(it) }
        val notesError = state.error(SubscriptionField.NOTES).text()
        OutlinedTextField(
            value = form.notes,
            onValueChange = actions::onNotesChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(stringResource(R.string.common_notes)) },
            leadingIcon = { Icon(imageVector = Icons.AutoMirrored.Rounded.Notes, contentDescription = null) },
            isError = notesError != null,
            supportingText = notesError?.let { { Text(it) } },
            minLines = 2,
            maxLines = 8,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
    }
}

// ---- Matching rule (new subscriptions) ----

@Composable
private fun RuleSection(state: SubscriptionEditorUiState, actions: SubscriptionEditorActions, enabled: Boolean) {
    val form = state.form
    EditorSection(title = stringResource(R.string.subs_editor_section_rule)) {
        SwitchRow(
            title = stringResource(R.string.subs_editor_create_rule),
            supporting = null,
            checked = form.createRule,
            onCheckedChange = actions::onCreateRuleChange,
            enabled = enabled,
            icon = Icons.Rounded.AutoFixHigh,
        )
        AnimatedVisibility(visible = form.createRule) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val error = state.error(SubscriptionField.RULE_TEXT).text()
                OutlinedTextField(
                    value = form.ruleText,
                    onValueChange = actions::onRuleTextChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    label = { Text(stringResource(R.string.subs_editor_rule_text)) },
                    leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
                    isError = error != null,
                    supportingText = { Text(error ?: stringResource(R.string.subs_editor_rule_text_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                )
                RuleConditionsPreview(state)
            }
        }
        Text(
            text = stringResource(R.string.subs_editor_rule_footnote),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** What the rule will check and do, in plain words. */
@Composable
private fun RuleConditionsPreview(state: SubscriptionEditorUiState) {
    val form = state.form
    val currency = state.currency
    val decimals = currency?.decimals ?: 2
    val min = checkAmount(form.amountMin, decimals) as? AmountCheck.Valid
    val max = checkAmount(form.effectiveAmountMax, decimals) as? AmountCheck.Valid
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.subs_editor_rule_preview_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HintLine(
                icon = Icons.Rounded.Search,
                text = stringResource(R.string.subs_editor_rule_preview_text, form.ruleText.trim().ifEmpty { "…" }),
            )
            val amountText = if (min != null && max != null && currency != null && min.amount <= max.amount) {
                val (lower, upper) = ruleAmountBounds(min.amount, max.amount)
                stringResource(
                    R.string.subs_editor_rule_preview_amount,
                    moneyString(lower, currency),
                    moneyString(upper, currency),
                )
            } else {
                stringResource(R.string.subs_editor_rule_preview_amount_missing)
            }
            HintLine(icon = Icons.Rounded.Payments, text = amountText)
            HintLine(
                icon = Icons.Rounded.Link,
                text = stringResource(R.string.subs_editor_rule_preview_link, form.name.trim().ifEmpty { "…" }),
            )
        }
    }
}

/** Dialog after the subscription was created but its rule was not: retry, or close without the rule. */
@Composable
private fun RuleFailureDialog(failure: RuleFailure, onRetry: () -> Unit, onSkip: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        icon = { Icon(imageVector = Icons.Rounded.AutoFixHigh, contentDescription = null) },
        title = { Text(stringResource(R.string.subs_editor_rule_failed_title)) },
        text = {
            Text(
                stringResource(
                    R.string.subs_editor_rule_failed_text,
                    failure.subscriptionName,
                    errorMessage(failure.error),
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = onRetry, enabled = !failure.retrying) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.common_retry),
                        modifier = Modifier.alpha(if (failure.retrying) 0f else 1f),
                    )
                    if (failure.retrying) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onSkip, enabled = !failure.retrying) {
                Text(stringResource(R.string.subs_editor_rule_failed_skip))
            }
        },
    )
}

// ---- Small building blocks ----

/** A labelled switch; the whole row toggles it (one touch target, read as a switch). */
@Composable
private fun SwitchRow(
    title: String,
    supporting: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean,
    icon: ImageVector? = null,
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
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 16.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) {
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun HintLine(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ErrorLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(start = 16.dp),
    )
}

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
private fun DeleteButton(text: String, deleting: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val error = MaterialTheme.colorScheme.error
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = error),
        border = BorderStroke(1.dp, if (enabled) error.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant),
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .heightIn(min = 48.dp),
    ) {
        if (deleting) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = error)
        } else {
            Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        }
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text = text)
    }
}

@Composable
private fun EditorSkeleton(padding: PaddingValues) {
    val progress = rememberShimmerProgress()
    val loading = stringResource(R.string.common_loading)
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = MaxFormWidth)
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clearAndSetSemantics { contentDescription = loading },
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            listOf(88.dp, 220.dp, 260.dp, 160.dp).forEach { height ->
                SkeletonBlock(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(height),
                    shape = MaterialTheme.shapes.large,
                    progress = progress,
                )
            }
        }
    }
}

// ---- Previews ----

private val PreviewCzk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2, name = "Koruna česká")
private val PreviewEur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2, name = "Euro")

private object PreviewSubscriptionEditorActions : SubscriptionEditorActions {
    override fun onRetryLoad() = Unit
    override fun onSave() = Unit
    override fun onNameChange(text: String) = Unit
    override fun onFixedAmountChange(fixed: Boolean) = Unit
    override fun onAmountMinChange(text: String) = Unit
    override fun onAmountMaxChange(text: String) = Unit
    override fun onCurrencyChange(code: String) = Unit
    override fun onDateChange(date: LocalDate) = Unit
    override fun onFrequencyChange(frequency: RepeatFrequency) = Unit
    override fun onEveryChange(every: Int) = Unit
    override fun onEndDateChange(date: LocalDate?) = Unit
    override fun onExtensionDateChange(date: LocalDate?) = Unit
    override fun onActiveChange(active: Boolean) = Unit
    override fun onNotesChange(text: String) = Unit
    override fun onGroupChange(text: String) = Unit
    override fun onCreateRuleChange(enabled: Boolean) = Unit
    override fun onRuleTextChange(text: String) = Unit
}

@Composable
private fun SubscriptionEditorPreview(state: SubscriptionEditorUiState, dark: Boolean = false) {
    LampyrisTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) {
        SubscriptionEditorContent(
            state = state,
            actions = PreviewSubscriptionEditorActions,
            snackbarHostState = remember { SnackbarHostState() },
            onCloseClick = {},
            onDeleteClick = {},
        )
    }
}

@Preview(name = "Nová pravidelná platba", showBackground = true, heightDp = 1900)
@Composable
private fun NewSubscriptionEditorPreview() {
    val form = SubscriptionForm(
        name = "Streamovací služba",
        amountMin = "259",
        amountMax = "259",
        currencyCode = "CZK",
        date = LocalDate.of(2026, 12, 7),
        ruleText = "Streamovací služba",
        group = "Zábava",
    )
    SubscriptionEditorPreview(
        SubscriptionEditorUiState(
            isNew = true,
            load = LoadState.Success(Unit),
            form = form,
            initialForm = form,
            currencies = listOf(PreviewCzk, PreviewEur),
            today = LocalDate.of(2026, 12, 10),
        ),
    )
}

@Preview(name = "Úprava, rozmezí částky (tmavý)", showBackground = true, heightDp = 1700)
@Composable
private fun EditSubscriptionEditorPreview() {
    val form = SubscriptionForm(
        name = "Mobilní tarif",
        fixedAmount = false,
        amountMin = "449",
        amountMax = "520",
        currencyCode = "CZK",
        date = LocalDate.of(2024, 6, 12),
        every = 2,
        endDate = LocalDate.of(2027, 6, 30),
        notes = "Rodinný tarif, 3 SIM",
        createRule = false,
    )
    SubscriptionEditorPreview(
        state = SubscriptionEditorUiState(
            isNew = false,
            load = LoadState.Success(Unit),
            form = form,
            initialForm = form,
            currencies = listOf(PreviewCzk),
            storedEndDate = LocalDate.of(2027, 6, 30),
            errors = mapOf(SubscriptionField.AMOUNT_MAX to SubscriptionFieldError.Local(R.string.subs_editor_error_amount_range)),
            today = LocalDate.of(2026, 12, 10),
        ),
        dark = true,
    )
}

@Preview(name = "Načítání", showBackground = true)
@Composable
private fun LoadingSubscriptionEditorPreview() {
    SubscriptionEditorPreview(
        SubscriptionEditorUiState(isNew = false, form = SubscriptionForm(date = LocalDate.of(2026, 12, 10))),
    )
}
