package cz.vymak.lampyris.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.accounts.NewAccountButton
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.accountIcon
import cz.vymak.lampyris.ui.components.accountTypeLabel
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.liabilityTypeLabel
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import kotlinx.coroutines.launch

/*
 * Own-account selection (a field opening a searchable bottom sheet) and the free-text counterparty field.
 */

/**
 * Field showing the chosen own account (icon, name, balance); tapping it opens [AccountPickerSheet]. With
 * [enabled] false it only displays the account (types the editor cannot change).
 */
@Composable
internal fun AccountPickerField(
    label: String,
    account: AccountField,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    enabled: Boolean = true,
) {
    val (kind, liabilityType) = accountKindOf(account.type)
    val icon = if (account.isBlank) Icons.Rounded.AccountBalanceWallet else accountIcon(kind, null, liabilityType)
    val hidden = LocalHideAmounts.current
    val balance = when {
        account.balance != null && account.currency != null -> moneyString(account.balance, account.currency)
        account.balanceLabel != null -> if (hidden) formatMaskedMoney(account.currency) else account.balanceLabel
        else -> null
    }
    ClickableField(
        value = account.text,
        label = label,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = icon,
        placeholder = stringResource(R.string.editor_pick_account),
        supportingText = balance?.let { stringResource(R.string.editor_account_balance, it) },
        error = error,
        enabled = enabled,
    )
}

/**
 * Bottom sheet with a search field and the matching own accounts (asset accounts and liabilities, as the server's
 * autocomplete returns them). [empty] says why there are none; without any account [onCreateAccount] leads to a new
 * one. The sheet animates away before [onPick] and [onCreateAccount] are called.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountPickerSheet(
    picker: AccountPickerState,
    title: String,
    selectedId: String?,
    empty: EmptyPicker?,
    onQueryChange: (String) -> Unit,
    onPick: (PickerTarget, AccountSuggestion) -> Unit,
    onCreateAccount: (PickerTarget) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.padding(horizontal = 24.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = picker.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.editor_search_account)) },
                leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (picker.query.isNotEmpty()) {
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
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .padding(horizontal = 16.dp),
            ) {
                if (picker.searching) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        when (val results = picker.results) {
            LoadState.Loading -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            is LoadState.Error -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = errorMessage(results.error),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
                FilledTonalButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) }
            }
            is LoadState.Success -> if (results.data.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val none = empty == EmptyPicker.NO_ACCOUNT || empty == EmptyPicker.NO_OTHER_ACCOUNT
                    Icon(
                        imageVector = if (none) Icons.Rounded.AccountBalanceWallet else Icons.Rounded.SearchOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(
                            when (empty) {
                                EmptyPicker.NO_ACCOUNT -> R.string.editor_no_accounts_yet
                                EmptyPicker.NO_OTHER_ACCOUNT -> R.string.editor_no_other_account
                                EmptyPicker.NO_MATCH, null -> R.string.editor_no_accounts
                            },
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    if (none) {
                        NewAccountButton(
                            onClick = {
                                val target = picker.target
                                scope.launch { sheetState.hide() }.invokeOnCompletion { onCreateAccount(target) }
                            },
                        )
                    }
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
                    items(results.data, key = { it.id }) { account ->
                        AccountSuggestionRow(
                            account = account,
                            selected = account.id == selectedId,
                            onClick = {
                                val target = picker.target
                                scope.launch { sheetState.hide() }.invokeOnCompletion { onPick(target, account) }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountSuggestionRow(
    account: AccountSuggestion,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val (kind, liabilityType) = accountKindOf(account.type)
    val typeLabel = if (kind == AccountType.LIABILITY) {
        liabilityTypeLabel(liabilityType) ?: accountTypeLabel(kind)
    } else {
        accountTypeLabel(kind)
    }
    val balance = account.balanceLabel()?.let { if (LocalHideAmounts.current) formatMaskedMoney(account.currency) else it }
    val isLiability = kind == AccountType.LIABILITY
    ListItem(
        headlineContent = { Text(text = account.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                text = listOfNotNull(typeLabel, balance).joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            CircleIcon(
                icon = accountIcon(kind, null, liabilityType),
                contentDescription = null,
                containerColor = if (isLiability) {
                    MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                contentColor = if (isLiability) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
            )
        },
        trailingContent = if (selected) {
            {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = stringResource(R.string.editor_selected),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        } else {
            null
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
    )
}

/**
 * "Komu" (withdrawal: expense account) or "Od koho" (deposit: revenue account) with autocomplete. Free text is
 * allowed: the server uses an existing account of that exact name or creates a new one. A picked loan, debt or mortgage
 * (an instalment, or money borrowed) says so under its name.
 */
@Composable
internal fun CounterpartyField(
    type: TransactionType,
    field: AccountField,
    onValueChange: (String) -> Unit,
    suggestions: List<SuggestionItem>,
    onSuggestionPick: (SuggestionItem) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    val deposit = type == TransactionType.DEPOSIT
    val icon = if (deposit) Icons.Rounded.Work else Icons.Rounded.Storefront
    val liability = liabilityLabel(field.type)
    AutocompleteField(
        value = field.text,
        onValueChange = onValueChange,
        label = stringResource(if (deposit) R.string.editor_payer else R.string.editor_payee),
        suggestions = suggestions,
        onSuggestionPick = onSuggestionPick,
        onFocusChange = onFocusChange,
        modifier = modifier,
        leadingIcon = if (liability != null) counterpartyIcon(field.type) else icon,
        suggestionIcon = icon,
        placeholder = stringResource(if (deposit) R.string.editor_payer_placeholder else R.string.editor_payee_placeholder),
        error = error,
        supportingText = if (field.id == null && field.text.isNotBlank()) {
            stringResource(R.string.editor_counterparty_new)
        } else {
            liability
        },
    )
}
