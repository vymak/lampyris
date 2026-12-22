package cz.vymak.lampyris.ui.receipts

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.automirrored.rounded.ShortText
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.ui.accounts.NewAccountButton
import cz.vymak.lampyris.ui.components.SingleDatePickerDialog
import cz.vymak.lampyris.ui.editor.AutocompleteField
import cz.vymak.lampyris.ui.editor.BudgetField
import cz.vymak.lampyris.ui.editor.ClickableField
import cz.vymak.lampyris.ui.editor.SuggestionItem
import cz.vymak.lampyris.ui.format.amountExpressionPreview
import cz.vymak.lampyris.ui.format.amountInputFilter
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.transactions.DialogSystemBarIcons
import kotlinx.coroutines.delay
import java.time.LocalDate

private const val SUGGESTION_DELAY_MS = 300L
private const val PREVIEW_EDGE = 1000

/**
 * Edits one receipt next to its picture, full screen like the app's editors. "Apply" changes the row only, nothing is
 * saved to Firefly III here. The typed values survive a rotation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReceiptEditDialog(
    row: ReceiptRow,
    accounts: List<Account>,
    budgets: List<Suggestion>,
    onBudgetMenuOpen: () -> Unit,
    suggestMerchants: suspend (String) -> List<SuggestionItem>,
    suggestCategories: suspend (String) -> List<SuggestionItem>,
    onOpenFile: () -> Unit,
    /** Creates the first account to pay from; null when there is one, or while they are being loaded. */
    onNewAccount: (() -> Unit)?,
    onApply: (ReceiptEdit) -> Unit,
    onDismiss: () -> Unit,
) = key(row.key) {
    var date by rememberSaveable { mutableStateOf(row.date.toString()) }
    var amount by rememberSaveable { mutableStateOf(row.amount) }
    var foreignAmount by rememberSaveable { mutableStateOf(row.foreignAmount) }
    var foreignCurrency by rememberSaveable { mutableStateOf(row.foreignCurrency) }
    var merchant by rememberSaveable { mutableStateOf(row.merchant) }
    var merchantId by rememberSaveable { mutableStateOf(row.merchantId) }
    var description by rememberSaveable { mutableStateOf(row.description) }
    var accountId by rememberSaveable { mutableStateOf(row.accountId) }
    var category by rememberSaveable { mutableStateOf(row.category) }
    var budgetId by rememberSaveable { mutableStateOf(row.budgetId) }
    var notes by rememberSaveable { mutableStateOf(row.notes) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val account = accounts.firstOrNull { it.id == accountId }
    val chooseAccount: (Account) -> Unit = { picked ->
        val moved = row.copy(
            accountId = accountId,
            currency = account?.currency,
            amount = amount,
            foreignAmount = foreignAmount,
            foreignCurrency = foreignCurrency,
        ).withAccount(picked)
        accountId = picked.id
        amount = moved.amount
        foreignAmount = moved.foreignAmount
        foreignCurrency = moved.foreignCurrency
    }
    // A row added before the accounts loaded, or before there was one, gets its account later.
    LaunchedEffect(row.accountId, accounts) {
        if (accountId.isEmpty()) accounts.firstOrNull { it.id == row.accountId }?.let(chooseAccount)
    }
    val day = LocalDate.parse(date)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        DialogSystemBarIcons()
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.receipts_edit_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                onApply(
                                    ReceiptEdit(
                                        date = day,
                                        amount = amount,
                                        foreignAmount = foreignAmount,
                                        foreignCurrency = foreignCurrency,
                                        merchant = merchant,
                                        merchantId = merchantId,
                                        description = description,
                                        accountId = accountId,
                                        category = category,
                                        budgetId = budgetId,
                                        notes = notes,
                                    ),
                                )
                            },
                        ) { Text(stringResource(R.string.common_apply)) }
                    },
                )
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ReceiptPreview(row = row, onOpen = onOpenFile)
                    ClickableField(
                        value = formatDate(day),
                        label = stringResource(R.string.common_date),
                        onClick = { pickingDate = true },
                        leadingIcon = Icons.Rounded.Event,
                    )
                    AmountInput(
                        value = amount,
                        onValueChange = { amount = it },
                        label = account?.let { stringResource(R.string.receipts_amount_in, it.currency.code) }
                            ?: stringResource(R.string.common_amount),
                        suffix = account?.let { currencySymbol(it.currency) },
                        preview = amountExpressionPreview(amount, evaluateAmount(amount, account?.currency?.decimals ?: 2), account?.currency),
                        error = if (amount.isNotBlank() && row.copy(amount = amount, currency = account?.currency).parsedAmount() == null) {
                            stringResource(R.string.editor_error_amount_invalid)
                        } else {
                            null
                        },
                    )
                    foreignCurrency?.let { receiptCurrency ->
                        AmountInput(
                            value = foreignAmount,
                            onValueChange = { foreignAmount = it },
                            label = stringResource(R.string.receipts_receipt_total, receiptCurrency),
                            suffix = receiptCurrency,
                            preview = null,
                            error = null,
                        )
                    }
                    SuggestingField(
                        value = merchant,
                        onValueChange = {
                            merchant = it
                            merchantId = null
                        },
                        onPick = {
                            merchant = it.name
                            merchantId = it.id
                        },
                        label = stringResource(R.string.editor_payee),
                        placeholder = stringResource(R.string.editor_payee_placeholder),
                        icon = Icons.Rounded.Storefront,
                        suggest = suggestMerchants,
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.common_description)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.ShortText, contentDescription = null) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    )
                    AccountField(accounts = accounts, selected = account, onSelect = chooseAccount)
                    if (onNewAccount != null) NewAccountButton(onClick = onNewAccount)
                    SuggestingField(
                        value = category,
                        onValueChange = { category = it },
                        onPick = { category = it.name },
                        label = stringResource(R.string.common_category),
                        placeholder = stringResource(R.string.editor_category_placeholder),
                        icon = Icons.Rounded.Category,
                        suggest = suggestCategories,
                    )
                    BudgetField(
                        budgetId = budgetId,
                        budgetName = null,
                        budgets = budgets,
                        onSelect = { budgetId = it?.id },
                        onOpen = onBudgetMenuOpen,
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.common_notes)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Notes, contentDescription = null) },
                        minLines = 3,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                    Spacer(Modifier.size(16.dp))
                }
            }
        }
        if (pickingDate) {
            SingleDatePickerDialog(
                initial = day,
                onDismiss = { pickingDate = false },
                onConfirm = {
                    date = it.toString()
                    pickingDate = false
                },
            )
        }
    }
}

/** The photo (a tap opens it in a viewer), or a button that opens the PDF. */
@Composable
private fun ReceiptPreview(row: ReceiptRow, onOpen: () -> Unit) {
    val bitmap = rememberReceiptImage(row, PREVIEW_EDGE)
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.receipts_preview, row.name),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .heightIn(max = 280.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .clickable(onClickLabel = stringResource(R.string.receipts_open_file), onClick = onOpen),
            )
        } else {
            OutlinedButton(onClick = onOpen, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                Icon(receiptIcon(row.kind), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.receipts_open_file))
            }
        }
        Text(
            text = row.name,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun AmountInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    suffix: String?,
    preview: String?,
    error: String?,
) {
    val supporting = error ?: preview
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(amountInputFilter(it)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        suffix = suffix?.let { { Text(it) } },
        isError = error != null,
        supportingText = supporting?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
    )
}

/** The editor's autocomplete field with suggestions loaded 300 ms after the last change, while it has focus. */
@Composable
private fun SuggestingField(
    value: String,
    onValueChange: (String) -> Unit,
    onPick: (SuggestionItem) -> Unit,
    label: String,
    placeholder: String,
    icon: ImageVector,
    suggest: suspend (String) -> List<SuggestionItem>,
) {
    var focused by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<String?>(null) }
    var suggestions by remember { mutableStateOf(emptyList<SuggestionItem>()) }
    LaunchedEffect(value, focused) {
        if (!focused || value == picked) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(SUGGESTION_DELAY_MS)
        suggestions = suggest(value).filterNot { it.name == value }
    }
    AutocompleteField(
        value = value,
        onValueChange = {
            picked = null
            onValueChange(it)
        },
        label = label,
        suggestions = suggestions,
        onSuggestionPick = {
            picked = it.name
            suggestions = emptyList()
            onPick(it)
        },
        onFocusChange = { focused = it },
        leadingIcon = icon,
        suggestionIcon = icon,
        placeholder = placeholder,
    )
}

/** The own account the receipt was paid from. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountField(accounts: List<Account>, selected: Account?, onSelect: (Account) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it && accounts.isNotEmpty() }) {
        OutlinedTextField(
            value = selected?.name.orEmpty(),
            onValueChange = {},
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .focusProperties { canFocus = false },
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.editor_from_account)) },
            placeholder = { Text(stringResource(R.string.common_select)) },
            leadingIcon = { Icon(Icons.Rounded.AccountBalance, contentDescription = null) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            supportingText = if (accounts.isEmpty()) {
                { Text(stringResource(R.string.receipts_no_accounts)) }
            } else {
                null
            },
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            accounts.forEach { account ->
                DropdownMenuItem(
                    text = { Text("${account.name} (${account.currency.code})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        onSelect(account)
                        expanded = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}
