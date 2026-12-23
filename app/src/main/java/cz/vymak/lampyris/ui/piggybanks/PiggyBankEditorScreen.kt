package cz.vymak.lampyris.ui.piggybanks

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
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.accounts.NewAccount
import cz.vymak.lampyris.ui.accounts.NewAccountButton
import cz.vymak.lampyris.ui.accounts.NewAccountEffect
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SingleDatePickerDialog
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.editor.ClickableField
import cz.vymak.lampyris.ui.editor.EditorSection
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.groups.ObjectGroupField
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.amountSmall
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

/** Maximum width of the form on tablets and in landscape. */
private val MaxFormWidth = 640.dp

/**
 * Full-screen editor of a piggy bank ("Pokladnička"; [piggyBankId] null = new): name, linked asset accounts (one
 * currency), optional target amount and dates, notes and group. Money is added and withdrawn on the list screen;
 * here the saved amounts are only shown. Close (X) asks before discarding changes, delete is confirmed. Without any
 * account to link the form leads to a new one ([newAccount]).
 */
@Composable
fun PiggyBankEditorScreen(
    piggyBankId: String?,
    onClose: () -> Unit,
    onSaved: (piggyBankId: String) -> Unit,
    onDeleted: () -> Unit,
    newAccount: NewAccount = NewAccount(),
) {
    val container = LocalAppContainer.current
    val viewModel: PiggyBankEditorViewModel = viewModel(key = "piggyBankEditor:" + (piggyBankId ?: "new")) {
        PiggyBankEditorViewModel(
            management = container.management,
            repository = container.repository,
            piggyBankId = piggyBankId,
            savedState = createSavedStateHandle(),
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val confirmation by viewModel.confirmation.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources by rememberUpdatedState(LocalResources.current)
    val currentOnSaved by rememberUpdatedState(onSaved)
    val currentOnDeleted by rememberUpdatedState(onDeleted)
    val currentOnClose by rememberUpdatedState(onClose)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is PiggyBankEditorEvent.Saved -> currentOnSaved(event.piggyBankId)
                PiggyBankEditorEvent.Deleted -> currentOnDeleted()
                is PiggyBankEditorEvent.Failure -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = errorMessage(resources, event.error),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
                is PiggyBankEditorEvent.Message -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(resources.getString(event.res))
                }
            }
        }
    }

    NewAccountEffect(newAccount, viewModel::onAccountCreated)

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

    PiggyBankEditorContent(
        state = state,
        actions = viewModel,
        snackbarHostState = snackbarHostState,
        onCloseClick = requestClose,
        onDeleteClick = { showDeleteDialog = true },
        onNewAccount = { newAccount.open(listOf(AccountType.ASSET)) },
    )

    if (showDiscardDialog) {
        ConfirmDialog(
            title = stringResource(R.string.piggy_editor_discard_title),
            text = stringResource(R.string.piggy_editor_discard_text),
            confirmLabel = stringResource(R.string.piggy_editor_discard_confirm),
            dismissLabel = stringResource(R.string.piggy_editor_keep_editing),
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
            title = stringResource(R.string.piggy_editor_delete_title),
            text = deleteText(state),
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
    confirmation?.let { pending ->
        ConfirmDialog(
            title = stringResource(R.string.piggy_editor_confirm_title),
            text = confirmationText(pending),
            confirmLabel = stringResource(R.string.common_save),
            destructive = true,
            icon = Icons.Rounded.Warning,
            onConfirm = viewModel::confirmSave,
            onDismiss = viewModel::dismissConfirmation,
        )
    }
}

@Composable
private fun deleteText(state: PiggyBankEditorUiState): String {
    val name = state.initialForm.name.trim()
    val currency = state.storedCurrency
    val saved = state.savedTotal
    val base = stringResource(R.string.piggy_editor_delete_text, name)
    val money = if (currency != null && saved.signum() > 0) {
        " " + stringResource(R.string.piggy_editor_delete_text_saved, moneyString(saved, currency))
    } else {
        ""
    }
    return base + money + " " + stringResource(R.string.piggy_editor_delete_text_end)
}

@Composable
private fun confirmationText(confirmation: SaveConfirmation): String {
    val parts = mutableListOf<String>()
    val removedAmount = confirmation.removedAmount
    if (confirmation.removedAccounts.isNotEmpty() && removedAmount != null) {
        parts += stringResource(
            R.string.piggy_editor_confirm_removed,
            confirmation.removedAccounts.joinToString(", "),
            moneyString(removedAmount, confirmation.currency),
        )
    }
    confirmation.excessOverTarget?.let { excess ->
        parts += stringResource(R.string.piggy_editor_confirm_excess, moneyString(excess, confirmation.currency))
    }
    parts += stringResource(R.string.piggy_editor_confirm_money_stays)
    return parts.joinToString("\n\n")
}

/** Stateless editor UI (top bar and form), driven by [state] and reporting to [actions]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PiggyBankEditorContent(
    state: PiggyBankEditorUiState,
    actions: PiggyBankEditorActions,
    snackbarHostState: SnackbarHostState,
    onCloseClick: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier,
    onNewAccount: () -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(if (state.isNew) R.string.piggy_editor_title_new else R.string.piggy_editor_title_edit),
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
        Crossfade(targetState = kind, label = "piggyEditorLoad") { target ->
            when (target) {
                0 -> EditorSkeleton(padding)
                1 -> (state.load as? LoadState.Error)?.let { error ->
                    ErrorState(error = error.error, onRetry = actions::onRetryLoad, modifier = Modifier.padding(padding))
                }
                else -> PiggyBankFormContent(
                    state = state,
                    actions = actions,
                    padding = padding,
                    onDeleteClick = onDeleteClick,
                    onNewAccount = onNewAccount,
                )
            }
        }
    }
}

@Composable
private fun PiggyBankFormContent(
    state: PiggyBankEditorUiState,
    actions: PiggyBankEditorActions,
    padding: PaddingValues,
    onDeleteClick: () -> Unit,
    onNewAccount: () -> Unit,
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
            EditorSection {
                OutlinedTextField(
                    value = state.form.name,
                    onValueChange = actions::onNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    label = { Text(stringResource(R.string.common_name)) },
                    placeholder = { Text(stringResource(R.string.piggy_editor_name_placeholder)) },
                    leadingIcon = { Icon(imageVector = Icons.Rounded.Savings, contentDescription = null) },
                    isError = state.error(PiggyField.NAME) != null,
                    supportingText = state.error(PiggyField.NAME).text()?.let { { Text(it) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                )
            }
            AccountsSection(state = state, actions = actions, enabled = enabled, onNewAccount = onNewAccount)
            TargetSection(state = state, actions = actions, enabled = enabled)
            if (!state.isNew) SavedSection(state)
            OtherSection(state = state, actions = actions, enabled = enabled)
            if (!state.isNew) {
                DeleteButton(
                    text = stringResource(R.string.piggy_editor_delete),
                    deleting = state.deleting,
                    enabled = enabled,
                    onClick = onDeleteClick,
                )
            }
        }
    }
}

// ---- Accounts ----

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AccountsSection(
    state: PiggyBankEditorUiState,
    actions: PiggyBankEditorActions,
    enabled: Boolean,
    onNewAccount: () -> Unit,
) {
    val selected = state.selectedAccounts
    val mixedCurrencies = state.accounts.map { it.currency.code }.distinct().size > 1
    EditorSection(title = stringResource(R.string.common_accounts)) {
        Text(
            text = stringResource(R.string.piggy_editor_accounts_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.accounts.isEmpty()) {
            InfoBanner(
                text = stringResource(R.string.piggy_editor_no_accounts),
                tone = BannerTone.Warning,
                actionBelow = { NewAccountButton(onClick = onNewAccount, enabled = enabled) },
            )
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.accounts.forEach { option ->
                    val isSelected = option.id in state.form.accountIds
                    val compatible = isSelected || isCompatible(option, selected)
                    val label = buildString {
                        append(option.name)
                        if (mixedCurrencies) append(" · ").append(option.currency.code)
                    }
                    val inactiveLabel = stringResource(R.string.common_inactive)
                    FilterChip(
                        selected = isSelected,
                        onClick = { actions.onToggleAccount(option.id) },
                        enabled = enabled && compatible,
                        label = {
                            Text(
                                text = if (option.active) label else "$label ($inactiveLabel)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isSelected) Icons.Rounded.Check else Icons.Rounded.AccountBalance,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                    )
                }
            }
        }
        state.error(PiggyField.ACCOUNTS).text()?.let { ErrorLine(it) }
        val currency = selected.firstOrNull()?.currency
        if (currency != null && mixedCurrencies) {
            HintLine(icon = Icons.Rounded.Info, text = stringResource(R.string.piggy_editor_accounts_currency, currency.code))
        }
        // The section animates its size, so the banner needs no own animation (its text depends on the condition).
        val removed = state.removedWithMoney
        val storedCurrency = state.storedCurrency
        if (removed.isNotEmpty() && storedCurrency != null) {
            val amount = removed.fold(BigDecimal.ZERO) { acc, option -> acc + (option.saved ?: BigDecimal.ZERO) }
            InfoBanner(
                text = stringResource(
                    R.string.piggy_editor_accounts_removed_warning,
                    removed.joinToString(", ") { it.name },
                    moneyString(amount, storedCurrency),
                ),
                tone = BannerTone.Warning,
            )
        }
    }
}

// ---- Target and dates ----

@Composable
private fun TargetSection(state: PiggyBankEditorUiState, actions: PiggyBankEditorActions, enabled: Boolean) {
    val form = state.form
    val currency = state.currency
    val decimals = currency?.decimals ?: 2
    EditorSection(title = stringResource(R.string.piggy_editor_section_goal)) {
        SwitchRow(
            title = stringResource(R.string.piggy_editor_has_target),
            supporting = stringResource(if (form.hasTarget) R.string.piggy_editor_has_target_on else R.string.piggy_editor_has_target_off),
            checked = form.hasTarget,
            onCheckedChange = actions::onHasTargetChange,
            enabled = enabled,
        )
        AnimatedVisibility(visible = form.hasTarget) {
            val error = state.error(PiggyField.TARGET_AMOUNT).text()
            OutlinedTextField(
                value = form.targetAmount,
                onValueChange = { if (it.length <= MAX_AMOUNT_TEXT_LENGTH) actions.onTargetAmountChange(it) },
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                label = { Text(stringResource(R.string.piggy_editor_target_amount)) },
                placeholder = { Text("0") },
                leadingIcon = { Icon(imageVector = Icons.Rounded.Flag, contentDescription = null) },
                textStyle = MaterialTheme.typography.amountMedium,
                suffix = currency?.let { { Text(text = currencySymbol(it), style = MaterialTheme.typography.titleMedium) } },
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
            )
        }
        OptionalDateField(
            value = form.startDate,
            label = stringResource(R.string.piggy_editor_start_date),
            placeholder = stringResource(R.string.piggy_editor_start_date_none),
            icon = Icons.Rounded.CalendarMonth,
            pickerInitial = form.startDate ?: state.today,
            onChange = actions::onStartDateChange,
            enabled = enabled,
            error = state.error(PiggyField.START_DATE).text(),
            canClear = state.canClearStartDate,
        )
        OptionalDateField(
            value = form.targetDate,
            label = stringResource(R.string.piggy_editor_target_date),
            placeholder = stringResource(R.string.piggy_editor_target_date_none),
            icon = Icons.Rounded.Flag,
            pickerInitial = form.targetDate ?: maxOf(form.startDate ?: state.today, state.today).plusMonths(6),
            onChange = actions::onTargetDateChange,
            enabled = enabled,
            error = state.error(PiggyField.TARGET_DATE).text(),
        )

        val target = if (form.hasTarget) (checkTarget(form.targetAmount, decimals) as? TargetCheck.Valid)?.amount else null
        val saved = if (state.isNew) BigDecimal.ZERO else state.savedTotal
        if (currency != null) {
            monthlyToSave(target, saved, form.startDate, form.targetDate, state.today, decimals)?.let { monthly ->
                HintLine(
                    icon = Icons.AutoMirrored.Rounded.TrendingUp,
                    text = stringResource(R.string.piggy_save_monthly, moneyString(monthly, currency)),
                )
            }
        }
        val storedCurrency = state.storedCurrency
        val excess = target?.let { saved.subtract(it) }?.takeIf { it.signum() > 0 }
        if (excess != null && storedCurrency != null) {
            InfoBanner(
                text = stringResource(
                    R.string.piggy_editor_target_below_saved,
                    moneyString(saved, storedCurrency),
                    moneyString(excess, storedCurrency),
                ),
                tone = BannerTone.Warning,
            )
        }
    }
}

private const val MAX_AMOUNT_TEXT_LENGTH = 18

// ---- Saved amounts (read-only) ----

/** What the piggy bank holds on each linked account; money is moved on the list screen, not here. */
@Composable
private fun SavedSection(state: PiggyBankEditorUiState) {
    val currency = state.storedCurrency ?: return
    val linked = state.accounts.filter { it.saved != null && it.id in state.initialForm.accountIds }
    EditorSection(title = stringResource(R.string.piggy_editor_section_saved)) {
        linked.forEach { option ->
            val removed = option.id !in state.form.accountIds
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 40.dp)
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AccountBalance,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = option.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (removed) {
                        Text(
                            text = stringResource(R.string.piggy_editor_saved_removed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.financeColors.warning,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                MoneyText(
                    amount = option.saved ?: BigDecimal.ZERO,
                    currency = currency,
                    style = MaterialTheme.typography.amountSmall,
                    color = if (removed) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                )
            }
        }
        if (linked.size > 1) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
            Text(
                text = stringResource(R.string.common_total),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            MoneyText(amount = state.savedTotal, currency = currency, style = MaterialTheme.typography.amountListItem)
        }
        Text(
            text = stringResource(R.string.piggy_editor_saved_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---- Other ----

@Composable
private fun OtherSection(state: PiggyBankEditorUiState, actions: PiggyBankEditorActions, enabled: Boolean) {
    val form = state.form
    EditorSection(title = stringResource(R.string.piggy_editor_section_other)) {
        ObjectGroupField(value = form.group, onValueChange = actions::onGroupChange, enabled = enabled)
        state.error(PiggyField.GROUP).text()?.let { ErrorLine(it) }
        val notesError = state.error(PiggyField.NOTES).text()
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

// ---- Small building blocks ----

/** A date that can be empty: the field opens a date picker, the clear button (with [canClear]) removes it. */
@Composable
private fun OptionalDateField(
    value: LocalDate?,
    label: String,
    placeholder: String,
    icon: ImageVector,
    pickerInitial: LocalDate,
    onChange: (LocalDate?) -> Unit,
    enabled: Boolean,
    error: String?,
    canClear: Boolean = true,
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
                    contentDescription = stringResource(R.string.piggy_editor_clear_date, label),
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

/** A labelled switch; the whole row toggles it (one touch target, read as a switch). */
@Composable
private fun SwitchRow(
    title: String,
    supporting: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean,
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
            listOf(88.dp, 150.dp, 280.dp, 180.dp).forEach { height ->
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

private val PreviewCzk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
private val PreviewEur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)

private object PreviewPiggyBankEditorActions : PiggyBankEditorActions {
    override fun onRetryLoad() = Unit
    override fun onSave() = Unit
    override fun onNameChange(text: String) = Unit
    override fun onToggleAccount(accountId: String) = Unit
    override fun onHasTargetChange(enabled: Boolean) = Unit
    override fun onTargetAmountChange(text: String) = Unit
    override fun onStartDateChange(date: LocalDate?) = Unit
    override fun onTargetDateChange(date: LocalDate?) = Unit
    override fun onNotesChange(text: String) = Unit
    override fun onGroupChange(text: String) = Unit
}

@Composable
private fun PiggyBankEditorPreview(state: PiggyBankEditorUiState, dark: Boolean = false) {
    LampyrisTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) {
        PiggyBankEditorContent(
            state = state,
            actions = PreviewPiggyBankEditorActions,
            snackbarHostState = remember { SnackbarHostState() },
            onCloseClick = {},
            onDeleteClick = {},
        )
    }
}

@Preview(name = "Nová pokladnička", showBackground = true, heightDp = 1300)
@Composable
private fun NewPiggyBankEditorPreview() {
    val form = PiggyBankForm(
        name = "Dovolená u moře",
        accountIds = listOf("10"),
        targetAmount = "40000",
        startDate = LocalDate.of(2026, 12, 10),
        targetDate = LocalDate.of(2027, 6, 30),
    )
    PiggyBankEditorPreview(
        PiggyBankEditorUiState(
            isNew = true,
            load = LoadState.Success(Unit),
            form = form,
            initialForm = form,
            accounts = listOf(
                PiggyAccountOption("10", "Spořicí účet", PreviewCzk),
                PiggyAccountOption("11", "Běžný účet", PreviewCzk),
                PiggyAccountOption("12", "Eurový účet", PreviewEur),
            ),
            today = LocalDate.of(2026, 12, 10),
        ),
    )
}

@Preview(name = "Úprava, odebraný účet (tmavý)", showBackground = true, heightDp = 1600)
@Composable
private fun EditPiggyBankEditorPreview() {
    val initial = PiggyBankForm(
        name = "Nový notebook",
        accountIds = listOf("11", "10"),
        targetAmount = "30000",
        startDate = LocalDate.of(2026, 7, 1),
        targetDate = LocalDate.of(2027, 3, 10),
        group = "Cíle",
    )
    PiggyBankEditorPreview(
        state = PiggyBankEditorUiState(
            isNew = false,
            load = LoadState.Success(Unit),
            form = initial.copy(accountIds = listOf("10"), targetAmount = "25000"),
            initialForm = initial,
            accounts = listOf(
                PiggyAccountOption("10", "Spořicí účet", PreviewCzk, saved = BigDecimal("18000")),
                PiggyAccountOption("11", "Běžný účet", PreviewCzk, saved = BigDecimal("12000")),
            ),
            storedCurrency = PreviewCzk,
            savedTotal = BigDecimal("30000"),
            today = LocalDate.of(2026, 12, 10),
        ),
        dark = true,
    )
}
