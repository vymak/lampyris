package cz.vymak.lampyris.ui.accounts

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.Percent
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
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
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.InterestPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.accountIcon
import cz.vymak.lampyris.ui.components.accountTypeLabel
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.parseAmount
import cz.vymak.lampyris.ui.groups.ObjectGroupField
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.tabular
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Full-screen editor of an account: a new one ([accountId] null, family from [initialType], an AccountType name:
 * ASSET, EXPENSE, REVENUE or LIABILITY; null = ASSET) or an existing one (its family cannot change). The fields depend
 * on the family. [allowedTypes]: the only families a new account may have, for a screen that needs it for itself; null =
 * any. Unsaved changes are confirmed before [onClose]; [onSaved] gets the id of the stored account. When
 * editing, the account can be deleted after a destructive confirmation; then [onDeleted] is called (the caller should
 * also leave the account's detail, which no longer exists).
 */
@Composable
fun AccountEditorScreen(
    accountId: String?,
    initialType: String?,
    allowedTypes: List<AccountType>? = null,
    onClose: () -> Unit,
    onSaved: (accountId: String) -> Unit,
    onDeleted: () -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: AccountEditorViewModel = viewModel(key = "accountEditor:$accountId:$initialType") {
        AccountEditorViewModel(
            management = container.management,
            repository = container.repository,
            accountId = accountId,
            initialType = initialType,
            allowedTypes = allowedTypes ?: EDITABLE_ACCOUNT_TYPES,
        )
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
                is AccountEditorEvent.Saved -> currentOnSaved(event.accountId)
                AccountEditorEvent.Deleted -> currentOnDeleted()
                is AccountEditorEvent.Failure -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = errorMessage(resources, event.error),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
                is AccountEditorEvent.Message -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(resources.getString(event.res))
                }
            }
        }
    }

    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    val requestClose: () -> Unit = {
        when {
            state.busy -> Unit
            state.dirty -> showDiscardDialog = true
            else -> currentOnClose()
        }
    }
    // While saving or deleting, back is swallowed: leaving would cancel the request halfway.
    BackHandler(enabled = state.busy || state.dirty, onBack = requestClose)

    AccountEditorContent(
        state = state,
        actions = viewModel,
        snackbarHostState = snackbarHostState,
        onCloseClick = requestClose,
    )

    if (showDiscardDialog) {
        ConfirmDialog(
            title = stringResource(R.string.accounts_editor_discard_title),
            text = stringResource(R.string.accounts_editor_discard_text),
            confirmLabel = stringResource(R.string.accounts_editor_discard_confirm),
            dismissLabel = stringResource(R.string.accounts_editor_keep_editing),
            destructive = true,
            onConfirm = {
                showDiscardDialog = false
                currentOnClose()
            },
            onDismiss = { showDiscardDialog = false },
        )
    }

    if (state.showDeleteDialog) {
        DeleteAccountDialog(
            name = state.storedName ?: state.form.name,
            type = state.form.type,
            impact = state.deleteImpact,
            onConfirm = viewModel::onDeleteConfirm,
            onDismiss = viewModel::onDeleteDismiss,
        )
    }
}

/**
 * The destructive confirmation: what exactly is lost (all transactions incl. transfers, recurrences, piggy bank
 * shares), with the transaction count and linked piggy banks once they are known.
 */
@Composable
private fun DeleteAccountDialog(
    name: String,
    type: AccountType,
    impact: AccountDeleteImpact?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val base = stringResource(R.string.accounts_editor_delete_text)
    val count = impact?.transactionCount?.let { pluralStringResource(R.plurals.accounts_editor_delete_count, it, it) }
    val transfers = if (type == AccountType.ASSET || type == AccountType.LIABILITY) {
        stringResource(R.string.accounts_editor_delete_transfers)
    } else {
        null
    }
    val piggyBanks = impact?.piggyBanks?.takeIf { it.isNotEmpty() }?.let {
        stringResource(R.string.accounts_editor_delete_piggy, it.joinToString(", "))
    }
    val hint = stringResource(R.string.accounts_editor_delete_hint)
    val text = listOfNotNull(
        base,
        listOfNotNull(count, transfers).joinToString(" ").ifEmpty { null },
        piggyBanks,
        hint,
    ).joinToString("\n\n")
    ConfirmDialog(
        title = stringResource(R.string.accounts_editor_delete_title, name),
        text = text,
        confirmLabel = stringResource(R.string.accounts_editor_delete),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = true,
        icon = Icons.Rounded.DeleteForever,
    )
}

/** Stateless editor UI (top bar and form), driven by [state] and reporting to [actions]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountEditorContent(
    state: AccountEditorUiState,
    actions: AccountEditorActions,
    snackbarHostState: SnackbarHostState,
    onCloseClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(text = editorTitle(state), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onCloseClick) {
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
        val loadKind = when (state.load) {
            is LoadState.Loading -> LoadKind.LOADING
            is LoadState.Error -> LoadKind.ERROR
            is LoadState.Success -> LoadKind.CONTENT
        }
        Crossfade(targetState = loadKind, label = "accountEditorLoad") { kind ->
            when (kind) {
                LoadKind.LOADING -> EditorSkeleton(padding)
                LoadKind.ERROR -> {
                    val error = (state.load as? LoadState.Error)?.error
                    if (error != null) {
                        ErrorState(error = error, onRetry = actions::onRetryLoad, modifier = Modifier.padding(padding))
                    }
                }
                LoadKind.CONTENT -> AccountEditorForm(state = state, actions = actions, padding = padding)
            }
        }
    }
}

private enum class LoadKind { LOADING, ERROR, CONTENT }

@Composable
private fun editorTitle(state: AccountEditorUiState): String = when (state.mode) {
    AccountEditorMode.EDIT -> stringResource(R.string.accounts_editor_title_edit)
    AccountEditorMode.NEW -> stringResource(
        when (state.form.type) {
            AccountType.EXPENSE -> R.string.accounts_editor_title_new_expense
            AccountType.REVENUE -> R.string.accounts_editor_title_new_revenue
            AccountType.LIABILITY -> R.string.accounts_editor_title_new_liability
            else -> R.string.accounts_editor_title_new_asset
        },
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
            if (saving) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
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
        listOf(160.dp, 220.dp, 180.dp, 240.dp).forEach { height ->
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

// ---- Form ----

@Composable
private fun AccountEditorForm(
    state: AccountEditorUiState,
    actions: AccountEditorActions,
    padding: PaddingValues,
) {
    val form = state.form
    val enabled = !state.busy
    val layoutDirection = LocalLayoutDirection.current
    val nameFocus = remember { FocusRequester() }

    // A new account starts in the name field (once; not again after rotation or process restore).
    var initialFocusDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (state.mode == AccountEditorMode.NEW && !initialFocusDone) {
            initialFocusDone = true
            try {
                nameFocus.requestFocus()
            } catch (_: IllegalStateException) {
                // The field is not attached (yet); the user can tap it.
            }
        }
    }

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
            FormCard {
                if (state.mode == AccountEditorMode.NEW) {
                    TypeSelector(types = state.allowedTypes, selected = form.type, onSelect = actions::onTypeChange, enabled = enabled)
                } else {
                    TypeHeader(form = form)
                }
                FormTextField(
                    value = form.name,
                    onValueChange = actions::onNameChange,
                    label = stringResource(R.string.common_name),
                    placeholder = stringResource(namePlaceholderRes(form.type)),
                    leadingIcon = Icons.Rounded.Title,
                    error = state.error(AccountFormField.NAME).text(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next,
                    ),
                    enabled = enabled,
                    focusRequester = nameFocus,
                    onBlur = { actions.onFieldBlur(AccountFormField.NAME) },
                )
            }

            when {
                form.isAsset -> AssetCard(state = state, actions = actions, enabled = enabled)
                form.isLiability -> LiabilityCard(state = state, actions = actions, enabled = enabled)
            }

            if (form.hasOpeningBalance) {
                BalanceCard(state = state, actions = actions, enabled = enabled)
            }

            BankCard(state = state, actions = actions, enabled = enabled)

            OtherCard(state = state, actions = actions, enabled = enabled)

            if (state.mode == AccountEditorMode.EDIT) {
                DeleteButton(deleting = state.deleting, enabled = enabled, onClick = actions::onDeleteRequest)
            }
        }
    }
}

private fun namePlaceholderRes(type: AccountType): Int = when (type) {
    AccountType.EXPENSE -> R.string.accounts_editor_name_placeholder_expense
    AccountType.REVENUE -> R.string.accounts_editor_name_placeholder_revenue
    AccountType.LIABILITY -> R.string.accounts_editor_name_placeholder_liability
    else -> R.string.accounts_editor_name_placeholder_asset
}

private fun typeHintRes(type: AccountType): Int = when (type) {
    AccountType.EXPENSE -> R.string.accounts_editor_type_hint_expense
    AccountType.REVENUE -> R.string.accounts_editor_type_hint_revenue
    AccountType.LIABILITY -> R.string.accounts_editor_type_hint_liability
    else -> R.string.accounts_editor_type_hint_asset
}

/** Family of a new account: one chip per family with a short explanation of the selected one. */
@Composable
private fun TypeSelector(types: List<AccountType>, selected: AccountType, onSelect: (AccountType) -> Unit, enabled: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.accounts_editor_type),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            types.forEach { type ->
                val isSelected = type == selected
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelect(type) },
                    enabled = enabled,
                    label = { Text(accountTypeLabel(type)) },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isSelected) Icons.Rounded.Check else accountIcon(type),
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                        )
                    },
                )
            }
        }
        Text(
            text = stringResource(typeHintRes(selected)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** Read-only family of an existing account. */
@Composable
private fun TypeHeader(form: AccountForm) {
    val liability = form.isLiability
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIcon(
            icon = accountIcon(form.type, form.role.apiValue.takeIf { form.isAsset }, form.liabilityType?.apiValue),
            contentDescription = null,
            size = 48.dp,
            containerColor = if (liability) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
            contentColor = if (liability) {
                MaterialTheme.colorScheme.onTertiaryContainer
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            },
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = accountTypeLabel(form.type), style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(R.string.accounts_editor_type_locked),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

// ---- Asset ----

@Composable
private fun AssetCard(state: AccountEditorUiState, actions: AccountEditorActions, enabled: Boolean) {
    val form = state.form
    FormCard(title = stringResource(R.string.accounts_editor_section_account)) {
        RoleField(
            role = form.role,
            onSelect = actions::onRoleChange,
            error = state.error(AccountFormField.ROLE).text(),
            enabled = enabled,
        )
        AnimatedVisibility(visible = form.isCreditCard) {
            FormDateField(
                date = form.monthlyPaymentDate,
                onDateChange = actions::onMonthlyPaymentDateChange,
                label = stringResource(R.string.accounts_editor_monthly_payment_date),
                supportingText = stringResource(R.string.accounts_editor_monthly_payment_date_hint),
                error = state.error(AccountFormField.MONTHLY_PAYMENT_DATE).text(),
                enabled = enabled,
                fallbackDate = form.openingBalanceDate,
            )
        }
        CurrencyField(state = state, actions = actions, enabled = enabled)
    }
}

@Composable
private fun roleLabel(role: AccountRole): String = stringResource(
    when (role) {
        AccountRole.DEFAULT -> R.string.accounts_role_default
        AccountRole.SHARED -> R.string.accounts_role_shared
        AccountRole.SAVING -> R.string.accounts_role_saving
        AccountRole.CREDIT_CARD -> R.string.accounts_role_credit_card
        AccountRole.CASH_WALLET -> R.string.accounts_role_cash_wallet
    },
)

@Composable
private fun roleDescription(role: AccountRole): String = stringResource(
    when (role) {
        AccountRole.DEFAULT -> R.string.accounts_role_default_description
        AccountRole.SHARED -> R.string.accounts_role_shared_description
        AccountRole.SAVING -> R.string.accounts_role_saving_description
        AccountRole.CREDIT_CARD -> R.string.accounts_role_credit_card_description
        AccountRole.CASH_WALLET -> R.string.accounts_role_cash_wallet_description
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoleField(role: AccountRole, onSelect: (AccountRole) -> Unit, error: String?, enabled: Boolean) {
    FormDropdownField(
        value = roleLabel(role),
        label = stringResource(R.string.accounts_editor_role),
        leadingIcon = accountIcon(AccountType.ASSET, role.apiValue),
        error = error,
        enabled = enabled,
    ) { close ->
        ACCOUNT_ROLES.forEach { option ->
            DropdownMenuItem(
                text = {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text(text = roleLabel(option), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = roleDescription(option),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                onClick = {
                    close()
                    onSelect(option)
                },
                leadingIcon = { Icon(imageVector = accountIcon(AccountType.ASSET, option.apiValue), contentDescription = null) },
                trailingIcon = if (option == role) {
                    { Icon(imageVector = Icons.Rounded.Check, contentDescription = null) }
                } else {
                    null
                },
                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
            )
        }
    }
}

/** "CZK · Česká koruna", or the code alone when the name is not known. */
private fun currencyOptionText(currency: Currency): String =
    if (currency.name.isNotBlank() && currency.name != currency.code) "${currency.code} · ${currency.name}" else currency.code

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurrencyField(state: AccountEditorUiState, actions: AccountEditorActions, enabled: Boolean) {
    val form = state.form
    val selected = state.selectedCurrency
    val selectedCode = form.currencyCode ?: state.primaryCurrency?.code
    val value = when {
        // Just the code: with the name, the single-line field cut "(hlavní měna)" off.
        form.currencyCode == null && selected != null ->
            stringResource(R.string.accounts_editor_currency_default, selected.code)
        form.currencyCode == null -> stringResource(R.string.accounts_editor_currency_primary)
        selected != null -> currencyOptionText(selected)
        else -> form.currencyCode
    }
    val changed = state.mode == AccountEditorMode.EDIT &&
        state.storedCurrencyCode != null && form.currencyCode != state.storedCurrencyCode
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FormDropdownField(
            value = value,
            label = stringResource(R.string.common_currency),
            leadingIcon = Icons.Rounded.CurrencyExchange,
            error = state.error(AccountFormField.CURRENCY).text(),
            enabled = enabled,
        ) { close ->
            when (val currencies = state.currencies) {
                is LoadState.Loading -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.common_loading)) },
                    onClick = {},
                    enabled = false,
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
                is LoadState.Error -> DropdownMenuItem(
                    text = {
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Text(text = stringResource(R.string.accounts_editor_currencies_error))
                            Text(
                                text = stringResource(R.string.common_retry),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    onClick = actions::onRetryCurrencies,
                    leadingIcon = { Icon(imageVector = Icons.Rounded.Refresh, contentDescription = null) },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
                is LoadState.Success -> currencies.data.forEach { currency ->
                    DropdownMenuItem(
                        text = { Text(text = currencyOptionText(currency), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            close()
                            actions.onCurrencyChange(currency.code)
                        },
                        leadingIcon = {
                            Text(
                                text = currencySymbol(currency),
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                modifier = Modifier.widthIn(min = 24.dp),
                            )
                        },
                        trailingIcon = if (currency.code == selectedCode) {
                            { Icon(imageVector = Icons.Rounded.Check, contentDescription = null) }
                        } else {
                            null
                        },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                    )
                }
            }
        }
        AnimatedVisibility(visible = changed) {
            InfoBanner(text = stringResource(R.string.accounts_editor_currency_changed), tone = BannerTone.Warning)
        }
    }
}

// ---- Liability ----

@Composable
private fun LiabilityCard(state: AccountEditorUiState, actions: AccountEditorActions, enabled: Boolean) {
    val form = state.form
    FormCard(title = stringResource(R.string.accounts_editor_section_liability)) {
        FormSegmentedChoice(
            options = LiabilityType.entries,
            selected = form.liabilityType,
            onSelect = actions::onLiabilityTypeChange,
            optionLabel = { liabilityTypeText(it) },
            title = stringResource(R.string.accounts_editor_liability_type),
            error = state.error(AccountFormField.LIABILITY_TYPE).text(),
            enabled = enabled,
        )
        FormSegmentedChoice(
            options = listOf(LiabilityDirection.DEBIT, LiabilityDirection.CREDIT),
            selected = form.liabilityDirection,
            onSelect = actions::onLiabilityDirectionChange,
            optionLabel = { directionText(it) },
            title = stringResource(R.string.accounts_detail_direction),
            supportingText = when (form.liabilityDirection) {
                LiabilityDirection.DEBIT -> stringResource(R.string.accounts_editor_direction_debit_hint)
                LiabilityDirection.CREDIT -> stringResource(R.string.accounts_editor_direction_credit_hint)
                null -> null
            },
            error = state.error(AccountFormField.LIABILITY_DIRECTION).text(),
            enabled = enabled,
        )
        CurrencyField(state = state, actions = actions, enabled = enabled)
        FormTextField(
            value = form.interest,
            onValueChange = actions::onInterestChange,
            label = stringResource(R.string.accounts_editor_interest),
            placeholder = "0",
            leadingIcon = Icons.Rounded.Percent,
            suffix = "%",
            textStyle = MaterialTheme.typography.bodyLarge.tabular,
            error = state.error(AccountFormField.INTEREST).text(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
            enabled = enabled,
            onBlur = { actions.onFieldBlur(AccountFormField.INTEREST) },
        )
        FormSegmentedChoice(
            options = InterestPeriod.entries,
            selected = form.interestPeriod,
            onSelect = actions::onInterestPeriodChange,
            optionLabel = { interestPeriodText(it) },
            title = stringResource(R.string.accounts_editor_interest_period),
            error = state.error(AccountFormField.INTEREST_PERIOD).text(),
            enabled = enabled,
        )
    }
}

@Composable
private fun liabilityTypeText(type: LiabilityType): String = stringResource(
    when (type) {
        LiabilityType.LOAN -> R.string.common_liability_loan
        LiabilityType.DEBT -> R.string.common_liability_debt
        LiabilityType.MORTGAGE -> R.string.common_liability_mortgage
    },
)

@Composable
private fun directionText(direction: LiabilityDirection): String = stringResource(
    when (direction) {
        LiabilityDirection.DEBIT -> R.string.accounts_direction_debit_long
        LiabilityDirection.CREDIT -> R.string.accounts_editor_direction_credit
    },
)

@Composable
private fun interestPeriodText(period: InterestPeriod): String = stringResource(
    when (period) {
        InterestPeriod.DAILY -> R.string.common_freq_daily
        InterestPeriod.MONTHLY -> R.string.common_freq_monthly
        InterestPeriod.YEARLY -> R.string.common_freq_yearly
    },
)

// ---- Balance ----

@Composable
private fun BalanceCard(state: AccountEditorUiState, actions: AccountEditorActions, enabled: Boolean) {
    val form = state.form
    val symbol = state.selectedCurrency?.let(::currencySymbol) ?: form.currencyCode
    val amountError = state.error(AccountFormField.OPENING_BALANCE).text()
    val removesStored = state.mode == AccountEditorMode.EDIT && state.storedHasOpeningBalance &&
        amountError == null && parseAmount(form.openingBalance, state.fractionDigits)?.signum().let { it == null || it == 0 }
    FormCard(
        title = stringResource(
            if (form.isLiability) R.string.accounts_editor_section_liability_amount else R.string.accounts_editor_section_balance,
        ),
    ) {
        FormTextField(
            value = form.openingBalance,
            onValueChange = actions::onOpeningBalanceChange,
            label = stringResource(
                if (form.isLiability) R.string.accounts_editor_liability_amount else R.string.accounts_editor_opening_balance,
            ),
            placeholder = "0",
            leadingIcon = Icons.Rounded.AccountBalance,
            suffix = symbol,
            textStyle = MaterialTheme.typography.bodyLarge.tabular,
            error = amountError,
            supportingText = stringResource(
                if (form.isLiability) {
                    R.string.accounts_editor_liability_amount_hint
                } else {
                    R.string.accounts_editor_opening_balance_hint
                },
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
            enabled = enabled,
            onBlur = { actions.onFieldBlur(AccountFormField.OPENING_BALANCE) },
        )
        AnimatedVisibility(visible = removesStored) {
            InfoBanner(text = stringResource(R.string.accounts_editor_opening_balance_removed), tone = BannerTone.Warning)
        }
        FormDateField(
            date = form.openingBalanceDate,
            onDateChange = actions::onOpeningBalanceDateChange,
            label = stringResource(
                if (form.isLiability) R.string.accounts_editor_liability_date else R.string.accounts_editor_opening_balance_date,
            ),
            error = state.error(AccountFormField.OPENING_BALANCE_DATE).text(),
            enabled = enabled,
        )
        if (form.isAsset) {
            FormTextField(
                value = form.virtualBalance,
                onValueChange = actions::onVirtualBalanceChange,
                label = stringResource(R.string.accounts_editor_virtual_balance),
                leadingIcon = Icons.Rounded.AccountBalance,
                suffix = symbol,
                textStyle = MaterialTheme.typography.bodyLarge.tabular,
                error = state.error(AccountFormField.VIRTUAL_BALANCE).text(),
                supportingText = stringResource(R.string.accounts_editor_virtual_balance_hint),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                enabled = enabled,
                onBlur = { actions.onFieldBlur(AccountFormField.VIRTUAL_BALANCE) },
            )
        }
    }
}

// ---- Bank details ----

@Composable
private fun BankCard(state: AccountEditorUiState, actions: AccountEditorActions, enabled: Boolean) {
    val form = state.form
    val codeKeyboard = KeyboardOptions(
        capitalization = KeyboardCapitalization.Characters,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Ascii,
        imeAction = ImeAction.Next,
    )
    FormCard(title = stringResource(R.string.accounts_editor_section_bank)) {
        FormTextField(
            value = form.accountNumber,
            onValueChange = actions::onAccountNumberChange,
            label = stringResource(R.string.accounts_detail_account_number),
            placeholder = stringResource(R.string.accounts_editor_account_number_placeholder),
            leadingIcon = Icons.Rounded.Numbers,
            textStyle = MaterialTheme.typography.bodyLarge.tabular,
            error = state.error(AccountFormField.ACCOUNT_NUMBER).text(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
            enabled = enabled,
            onBlur = { actions.onFieldBlur(AccountFormField.ACCOUNT_NUMBER) },
        )
        FormTextField(
            value = form.iban,
            onValueChange = actions::onIbanChange,
            label = stringResource(R.string.accounts_detail_iban),
            placeholder = stringResource(R.string.accounts_editor_iban_placeholder),
            leadingIcon = Icons.Rounded.AccountBalance,
            textStyle = MaterialTheme.typography.bodyLarge.tabular,
            error = state.error(AccountFormField.IBAN).text(),
            keyboardOptions = codeKeyboard,
            enabled = enabled,
            onBlur = { actions.onFieldBlur(AccountFormField.IBAN) },
        )
        FormTextField(
            value = form.bic,
            onValueChange = actions::onBicChange,
            label = stringResource(R.string.accounts_editor_bic),
            placeholder = stringResource(R.string.accounts_editor_bic_placeholder),
            leadingIcon = Icons.Rounded.AccountBalance,
            error = state.error(AccountFormField.BIC).text(),
            keyboardOptions = codeKeyboard,
            enabled = enabled,
            onBlur = { actions.onFieldBlur(AccountFormField.BIC) },
        )
    }
}

// ---- Other ----

@Composable
private fun OtherCard(state: AccountEditorUiState, actions: AccountEditorActions, enabled: Boolean) {
    val form = state.form
    FormCard(title = stringResource(R.string.accounts_editor_section_other)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Loads its own suggestions; works in previews too.
            ObjectGroupField(value = form.groupTitle, onValueChange = actions::onGroupChange, enabled = enabled)
            state.error(AccountFormField.GROUP).text()?.let { FormHelperText(text = it, isError = true) }
        }
        FormTextField(
            value = form.notes,
            onValueChange = actions::onNotesChange,
            label = stringResource(R.string.common_notes),
            leadingIcon = Icons.AutoMirrored.Rounded.Notes,
            error = state.error(AccountFormField.NOTES).text(),
            singleLine = false,
            minLines = 2,
            maxLines = 8,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            enabled = enabled,
        )
        if (form.hasNetWorth) {
            FormSwitchRow(
                title = stringResource(R.string.accounts_editor_net_worth),
                checked = form.includeInNetWorth,
                onCheckedChange = actions::onIncludeInNetWorthChange,
                supportingText = stringResource(R.string.accounts_editor_net_worth_hint),
                icon = Icons.Rounded.PieChart,
                error = state.error(AccountFormField.INCLUDE_NET_WORTH).text(),
                enabled = enabled,
            )
        }
        FormSwitchRow(
            title = stringResource(R.string.common_active),
            checked = form.active,
            onCheckedChange = actions::onActiveChange,
            supportingText = stringResource(R.string.accounts_editor_active_hint),
            icon = Icons.Rounded.Visibility,
            error = state.error(AccountFormField.ACTIVE).text(),
            enabled = enabled,
        )
    }
}

@Composable
private fun DeleteButton(deleting: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val error = MaterialTheme.colorScheme.error
    val deletingText = stringResource(R.string.common_deleting)
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(top = 8.dp)
            .then(if (deleting) Modifier.semantics { contentDescription = deletingText } else Modifier),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = error),
        border = BorderStroke(1.dp, error.copy(alpha = if (enabled) 0.6f else 0.2f)),
    ) {
        if (deleting) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = error)
        } else {
            Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text(text = stringResource(R.string.accounts_editor_delete))
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------------------------------------------

private object PreviewAccountEditorActions : AccountEditorActions {
    override fun onRetryLoad() = Unit
    override fun onSave() = Unit
    override fun onTypeChange(type: AccountType) = Unit
    override fun onNameChange(text: String) = Unit
    override fun onRoleChange(role: AccountRole) = Unit
    override fun onMonthlyPaymentDateChange(date: LocalDate) = Unit
    override fun onCurrencyChange(code: String) = Unit
    override fun onRetryCurrencies() = Unit
    override fun onOpeningBalanceChange(text: String) = Unit
    override fun onOpeningBalanceDateChange(date: LocalDate) = Unit
    override fun onVirtualBalanceChange(text: String) = Unit
    override fun onAccountNumberChange(text: String) = Unit
    override fun onIbanChange(text: String) = Unit
    override fun onBicChange(text: String) = Unit
    override fun onLiabilityTypeChange(type: LiabilityType) = Unit
    override fun onLiabilityDirectionChange(direction: LiabilityDirection) = Unit
    override fun onInterestChange(text: String) = Unit
    override fun onInterestPeriodChange(period: InterestPeriod) = Unit
    override fun onIncludeInNetWorthChange(value: Boolean) = Unit
    override fun onActiveChange(value: Boolean) = Unit
    override fun onNotesChange(text: String) = Unit
    override fun onGroupChange(text: String) = Unit
    override fun onFieldBlur(field: AccountFormField) = Unit
    override fun onDeleteRequest() = Unit
    override fun onDeleteDismiss() = Unit
    override fun onDeleteConfirm() = Unit
}

private fun previewEditorState(
    form: AccountForm,
    mode: AccountEditorMode = AccountEditorMode.NEW,
    errors: Map<AccountFormField, AccountFieldError> = emptyMap(),
) = AccountEditorUiState(
    mode = mode,
    load = LoadState.Success(Unit),
    form = form,
    storedName = form.name,
    storedCurrencyCode = form.currencyCode,
    storedHasOpeningBalance = form.openingBalance.isNotBlank(),
    primaryCurrency = PreviewCzk,
    currencies = LoadState.Success(listOf(PreviewCzk, PreviewEur)),
    errors = errors,
    canSave = true,
)

@Composable
private fun AccountEditorPreview(state: AccountEditorUiState, darkTheme: Boolean = false) {
    LampyrisTheme(themeMode = if (darkTheme) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) {
        AccountEditorContent(
            state = state,
            actions = PreviewAccountEditorActions,
            snackbarHostState = remember { SnackbarHostState() },
            onCloseClick = {},
        )
    }
}

@Preview(name = "Nový účet aktiv", showBackground = true, heightDp = 1500)
@Composable
private fun NewAssetAccountPreview() {
    AccountEditorPreview(
        previewEditorState(
            AccountForm(
                type = AccountType.ASSET,
                name = "Kreditní karta",
                role = AccountRole.CREDIT_CARD,
                monthlyPaymentDate = LocalDate.of(2026, 12, 25),
                openingBalance = "-1250,50",
                openingBalanceDate = LocalDate.of(2026, 12, 1),
                virtualBalance = "50000",
                iban = "CZ65 0800 0000 1920 0014 5399",
            ),
            errors = mapOf(
                AccountFormField.BIC to AccountFieldError.Local(R.string.accounts_error_bic_invalid),
            ),
        ),
    )
}

@Preview(name = "Úprava závazku (tmavý)", showBackground = true, heightDp = 1700)
@Composable
private fun EditLiabilityPreview() {
    AccountEditorPreview(
        previewEditorState(
            AccountForm(
                type = AccountType.LIABILITY,
                name = "Hypotéka",
                currencyCode = "CZK",
                liabilityType = LiabilityType.MORTGAGE,
                liabilityDirection = LiabilityDirection.DEBIT,
                openingBalance = "2500000",
                openingBalanceDate = LocalDate.of(2021, 6, 1),
                interest = "4,29",
                interestPeriod = InterestPeriod.YEARLY,
                accountNumber = "123456789/0800",
                groupTitle = "Bydlení",
                notes = "Fixace do roku 2027.",
            ),
            mode = AccountEditorMode.EDIT,
        ),
        darkTheme = true,
    )
}

@Preview(name = "Nový výdajový účet", showBackground = true, heightDp = 1000)
@Composable
private fun NewExpenseAccountPreview() {
    AccountEditorPreview(
        previewEditorState(
            AccountForm(type = AccountType.EXPENSE, name = "", openingBalanceDate = LocalDate.of(2026, 12, 10)),
        ),
    )
}
