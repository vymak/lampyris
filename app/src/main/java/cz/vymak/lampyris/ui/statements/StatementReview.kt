package cz.vymak.lampyris.ui.statements

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.statements.DuplicateReason
import cz.vymak.lampyris.statements.ImportPlan
import cz.vymak.lampyris.statements.ImportRow
import cz.vymak.lampyris.statements.StatementFormat
import cz.vymak.lampyris.statements.SuggestedBy
import cz.vymak.lampyris.ui.accounts.NewAccountButton
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.accountIcon
import cz.vymak.lampyris.ui.components.accountSubtitle
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.editor.AutocompleteField
import cz.vymak.lampyris.ui.editor.BudgetField
import cz.vymak.lampyris.ui.editor.SuggestionItem
import cz.vymak.lampyris.ui.editor.apiType
import cz.vymak.lampyris.ui.format.amountInputFilter
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatPeriod
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.delay

/** What the review of a file can do; every callback names the file. */
internal class ReviewActions(
    val onAccount: (file: String, accountId: String) -> Unit,
    val onNewAccount: (file: String) -> Unit,
    val onRetry: (file: String) -> Unit,
    val onFilter: (file: String, filter: RowFilter) -> Unit,
    val onToggle: (file: String, row: String, selected: Boolean) -> Unit,
    val onToggleAll: (file: String, selected: Boolean) -> Unit,
    val onEdit: (file: String, row: String) -> Unit,
    val onOpenTransaction: (id: String) -> Unit,
    val onImport: (file: String) -> Unit,
)

/** A statement in the list: its facts with the target account, and its rows as items of their own. */
internal fun LazyListScope.reviewItems(
    state: StatementImportUiState,
    file: ReviewFile,
    /** Offers the import of this file alone (several statements of one sync). */
    canImportAlone: Boolean,
    actions: ReviewActions,
) {
    item(key = "file:${file.key}") { FileCard(state, file, actions) }
    if (!file.isPlanned) return
    val account = state.account(file.accountId) ?: return
    val rows = file.visibleRows
    if (rows.isEmpty()) {
        item(key = "empty:${file.key}") {
            Text(
                text = stringResource(R.string.import_no_rows_in_filter),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
    items(rows, key = { "row:${file.key}#${it.key}" }) { row ->
        ReviewRow(
            row = row,
            account = account,
            error = file.rowErrors[row.key],
            enabled = !state.isBusy,
            onToggle = { actions.onToggle(file.key, row.key, it) },
            onEdit = { actions.onEdit(file.key, row.key) },
            onOpenTransaction = actions.onOpenTransaction,
        )
    }
    val selected = file.selectedRows.size
    if (canImportAlone && selected > 0) {
        item(key = "import:${file.key}") {
            OutlinedButton(
                onClick = { actions.onImport(file.key) },
                enabled = !state.isBusy && !state.isPlanning,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.imap_import_file, selected))
            }
        }
    }
}

@Composable
internal fun ImportCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun FileCard(state: StatementImportUiState, file: ReviewFile, actions: ReviewActions) {
    ImportCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(file.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = fileLine(file),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        file.problem?.let { InfoBanner(text = it, tone = BannerTone.Error) }
        val statement = file.statement ?: return@ImportCard
        val named = statement.iban ?: statement.accountNumber
        Text(
            text = listOfNotNull(
                if (named != null) {
                    stringResource(R.string.import_statement_account, named)
                } else {
                    stringResource(R.string.import_statement_no_account)
                },
                stringResource(R.string.import_period, formatPeriod(statement.start, statement.end)),
                stringResource(R.string.import_rows_count, statement.rows.size),
                statement.skippedPending.takeIf { it > 0 }?.let { stringResource(R.string.import_skipped_pending, it) },
                statement.skippedStatements.takeIf { it > 0 }
                    ?.let { stringResource(R.string.import_skipped_statements, it) },
            ).joinToString("\n"),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (statement.format == StatementFormat.AI_CARD_MAIL) {
            InfoBanner(text = stringResource(R.string.imap_ai_check), tone = BannerTone.Warning)
        }
        val accounts = state.accounts
        if (accounts != null && accounts.isEmpty()) {
            InfoBanner(
                text = stringResource(R.string.import_no_accounts),
                actionBelow = { NewAccountButton(onClick = { actions.onNewAccount(file.key) }, enabled = !state.isBusy) },
            )
        } else if (accounts != null) {
            AccountField(
                accounts = accounts,
                selectedId = file.accountId,
                label = stringResource(R.string.import_target_account),
                emptyText = stringResource(R.string.import_target_placeholder),
                supporting = if (file.matched) stringResource(R.string.import_account_matched) else null,
                enabled = !state.isBusy,
                onSelect = { account -> account?.let { actions.onAccount(file.key, it.id) } },
            )
            val account = state.account(file.accountId)
            if (account == null) {
                InfoBanner(text = stringResource(R.string.import_account_not_matched), tone = BannerTone.Warning)
            } else if (statement.currency != null && statement.currency != account.currency.code) {
                InfoBanner(
                    text = stringResource(R.string.import_currency_mismatch, statement.currency, account.currency.code),
                    tone = BannerTone.Warning,
                )
            }
        }
        when {
            file.contextError != null -> ErrorState(error = file.contextError, onRetry = { actions.onRetry(file.key) })
            file.isPlanned -> ReviewSummary(file, enabled = !state.isBusy, actions)
            file.accountId != null -> {
                Text(stringResource(R.string.import_loading_context), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewSummary(file: ReviewFile, enabled: Boolean, actions: ReviewActions) {
    val fresh = file.shown.filter { it.isFresh }
    val transfers = fresh.count { it.type == TransactionType.TRANSFER }
    val check = fresh.count { it.toDecide }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusBadge(stringResource(R.string.import_count_new, fresh.size), BannerTone.Success)
        StatusBadge(stringResource(R.string.import_count_duplicates, file.shown.size - fresh.size))
        if (transfers > 0) StatusBadge(stringResource(R.string.import_count_transfers, transfers))
        if (check > 0) StatusBadge(stringResource(R.string.import_count_check, check), BannerTone.Warning)
    }
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RowFilter.entries.forEach { filter ->
            FilterChip(
                selected = file.filter == filter,
                onClick = { actions.onFilter(file.key, filter) },
                label = {
                    Text(
                        stringResource(
                            when (filter) {
                                RowFilter.ALL -> R.string.import_filter_all
                                RowFilter.FRESH -> R.string.import_filter_new
                                RowFilter.DUPLICATES -> R.string.import_filter_duplicates
                            },
                        ),
                    )
                },
            )
        }
    }
    val importable = fresh.filter { it.isPlain }
    if (importable.isNotEmpty()) {
        val allSelected = importable.all { it.selected }
        TextButton(onClick = { actions.onToggleAll(file.key, !allSelected) }, enabled = enabled) {
            Text(stringResource(if (allSelected) R.string.import_clear_all else R.string.import_select_all))
        }
    }
}

@Composable
internal fun StatusBadge(text: String, tone: BannerTone? = null) {
    val finance = MaterialTheme.financeColors
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        BannerTone.Success -> finance.incomeContainer to finance.onIncomeContainer
        BannerTone.Warning -> finance.warningContainer to finance.onWarningContainer
        BannerTone.Error -> scheme.errorContainer to scheme.onErrorContainer
        BannerTone.Info, null -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
    }
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.small) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewRow(
    row: ImportRow,
    account: Account,
    error: Throwable?,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onOpenTransaction: (String) -> Unit,
) {
    val selectLabel = stringResource(R.string.import_select_row, row.description)
    val editLabel = stringResource(R.string.import_edit_row, row.description)
    // A row that misses an amount is completed in the edit sheet.
    val editable = enabled && row.canEdit
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = editable, onClickLabel = editLabel, onClick = onEdit)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Checkbox(
                checked = row.willImport,
                onCheckedChange = onToggle,
                enabled = enabled && (row.canImport || row.canTakeOver),
                modifier = Modifier.semantics { contentDescription = selectLabel },
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 10.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = row.description,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    MoneyText(
                        amount = row.bookedAmount ?: row.row.amount,
                        currency = if (row.bookedAmount != null) account.currency else plainCurrency(row.row.currency),
                        style = MaterialTheme.typography.bodyLarge,
                        colorBySign = true,
                        showPlusSign = true,
                    )
                }
                Text(
                    text = rowDetails(row),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) { RowBadges(row) }
                val currencies = row.threeCurrencies?.takeIf { row.isFresh }
                if (currencies != null) {
                    ProblemText(stringResource(R.string.import_three_currencies, currencies.first, currencies.second, currencies.third))
                } else if (row.isFresh && row.enteredAmount == null) {
                    row.missingCurrency?.let { ProblemText(stringResource(R.string.import_missing_amount, it)) }
                }
                if (row.isUnsureLiability && row.isFresh) {
                    Text(stringResource(R.string.import_unsure_liability), style = MaterialTheme.typography.bodyMedium)
                }
                val match = row.duplicate?.takeIf { it.reason != DuplicateReason.IMPORTED }?.group
                if (match != null) {
                    MatchLink(stringResource(R.string.import_open_match, match.displayTitle), match, onOpenTransaction)
                }
                row.nearMatch?.takeIf { row.isFresh }?.let { near ->
                    val amount = moneyString(near.totalAmount, near.first.currency)
                    MatchLink(
                        stringResource(R.string.import_status_near, near.displayTitle, amount),
                        near,
                        onOpenTransaction,
                    )
                }
                if (error != null) ProblemText(stringResource(R.string.import_status_failed, errorMessage(error)))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** Why a row cannot be imported, or was not. */
@Composable
private fun ProblemText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

/** A currency known only by its code. */
private fun plainCurrency(code: String) = Currency(id = "", code = code, symbol = code)

@Composable
private fun MatchLink(text: String, group: TransactionGroup, onOpen: (String) -> Unit) {
    TextButton(
        onClick = { onOpen(group.id) },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 4.dp),
    ) { Text(text) }
}

/** Date, the other party, category and budget with where they come from. */
@Composable
private fun rowDetails(row: ImportRow): String {
    val party = if (row.type == TransactionType.TRANSFER) {
        row.transferAccount?.let {
            val out = row.row.amount.signum() < 0
            stringResource(if (out) R.string.import_status_transfer_out else R.string.import_status_transfer_in, it.name)
        }
    } else {
        row.liability?.let { "${it.name} · ${accountSubtitle(it)}" }
            ?: row.counterparty.takeIf { it != row.description && it.isNotBlank() }
    }
    val first = listOfNotNull(formatDate(row.row.date), party).joinToString(" · ")
    if (row.type == TransactionType.TRANSFER) return first
    val second = listOfNotNull(
        row.categoryName.ifBlank { stringResource(R.string.common_no_category) },
        if (row.type == TransactionType.WITHDRAWAL) {
            row.budget?.name ?: stringResource(R.string.common_no_budget)
        } else {
            null
        },
        when (row.suggestedBy) {
            SuggestedBy.RULE -> stringResource(R.string.import_suggested_rule)
            SuggestedBy.HISTORY -> stringResource(R.string.import_suggested_history)
            SuggestedBy.AI -> stringResource(R.string.import_suggested_ai)
            null -> null
        },
    ).joinToString(" · ")
    return "$first\n$second"
}

@Composable
private fun RowBadges(row: ImportRow) {
    when {
        row.duplicate?.reason == DuplicateReason.IMPORTED ->
            StatusBadge(stringResource(R.string.import_status_imported), BannerTone.Success)
        row.duplicate?.reason == DuplicateReason.EXTERNAL_ID ->
            StatusBadge(stringResource(R.string.import_status_duplicate_id))
        row.duplicate != null -> StatusBadge(stringResource(R.string.import_status_duplicate_amount))
        row.maybeRepeat -> StatusBadge(stringResource(R.string.imap_status_batch_maybe))
        row.batchDuplicate -> StatusBadge(stringResource(R.string.imap_status_batch))
        else -> StatusBadge(stringResource(R.string.import_status_new), BannerTone.Success)
    }
    if (row.type == TransactionType.TRANSFER) StatusBadge(stringResource(R.string.common_type_transfer))
}

/** A dropdown of own accounts; with [noneText] its first entry clears the choice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountField(
    accounts: List<Account>,
    selectedId: String?,
    label: String,
    emptyText: String,
    onSelect: (Account?) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    noneText: String? = null,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it && enabled },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = accounts.firstOrNull { it.id == selectedId }?.name ?: emptyText,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            enabled = enabled,
            label = { Text(label) },
            supportingText = supporting?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (noneText != null) {
                DropdownMenuItem(
                    text = { Text(noneText) },
                    onClick = {
                        onSelect(null)
                        expanded = false
                    },
                    trailingIcon = if (selectedId == null) {
                        { Icon(Icons.Rounded.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
            accounts.forEach { account ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(account.name)
                            (account.accountNumber ?: account.iban)?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    onClick = {
                        onSelect(account)
                        expanded = false
                    },
                    trailingIcon = if (account.id == selectedId) {
                        { Icon(Icons.Rounded.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

private const val SUGGESTION_DELAY_MS = 250L

/** Edits what will be written for a row; [onApply] gets the change for the stored row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RowEditSheet(
    row: ImportRow,
    /** The account of the statement. */
    account: Account,
    accounts: List<Account>,
    liabilities: List<Account>,
    budgets: List<Suggestion>,
    loadCategories: suspend () -> List<Suggestion>,
    loadCounterparties: suspend (query: String, income: Boolean) -> List<Suggestion>,
    onApply: ((ImportRow) -> ImportRow) -> Unit,
    onDismiss: () -> Unit,
) {
    val income = row.row.amount.signum() > 0
    var transferId by rememberSaveable { mutableStateOf(row.transferAccount?.id) }
    var description by rememberSaveable { mutableStateOf(row.description) }
    var counterparty by rememberSaveable { mutableStateOf(row.counterparty) }
    // The one that was picked: a payee may have the same name as a liability.
    var counterpartyId by rememberSaveable { mutableStateOf(row.liability?.id ?: row.counterpartyId) }
    var category by rememberSaveable { mutableStateOf(row.categoryName) }
    var budgetId by rememberSaveable { mutableStateOf(row.budget?.id) }
    var notes by rememberSaveable { mutableStateOf(row.notes) }
    var entered by rememberSaveable { mutableStateOf(row.enteredAmount?.toPlainString()?.replace('.', ',').orEmpty()) }
    val transferAccount = accounts.firstOrNull { it.id == transferId }
    val type = when {
        transferAccount != null -> TransactionType.TRANSFER
        income -> TransactionType.DEPOSIT
        else -> TransactionType.WITHDRAWAL
    }
    // A typed name of a liability is stored on it, so it is shown.
    val liability = when {
        type == TransactionType.TRANSFER -> null
        counterpartyId != null -> liabilities.firstOrNull { it.id == counterpartyId }
        else -> ImportPlan.liabilityNamed(counterparty.trim().ifEmpty { description }, liabilities)
    }
    val changedRow = row.copy(type = type, transferAccount = transferAccount, liability = liability)
    val threeCurrencies = changedRow.threeCurrencies
    val missing = if (threeCurrencies == null) changedRow.missingCurrencyOf(account) else null
    val missingCurrency = missing?.code
    // An amount typed for another currency (another transfer account) does not count.
    var enteredIn by rememberSaveable { mutableStateOf(row.missingCurrency) }
    val enteredText = if (enteredIn == missingCurrency) entered else ""
    val enteredAmount = missing?.let { evaluateAmount(enteredText, it.decimals) }?.takeIf { it.signum() > 0 }

    val categories by produceState(emptyList<Suggestion>()) { value = loadCategories() }
    var parties by remember { mutableStateOf(emptyList<SuggestionItem>()) }
    var partyFocused by remember { mutableStateOf(false) }
    LaunchedEffect(counterparty, partyFocused) {
        if (!partyFocused || counterparty.isBlank()) {
            parties = emptyList()
            return@LaunchedEffect
        }
        delay(SUGGESTION_DELAY_MS)
        parties = loadCounterparties(counterparty.trim(), income).map { SuggestionItem(it.id, it.name) } +
            ImportPlan.matchingLiabilities(liabilities, counterparty).map { SuggestionItem(it.id, it.name, accountType = it.apiType()) }
    }
    val focusManager = LocalFocusManager.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.import_edit_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            row.row.notes?.let {
                Text(
                    text = stringResource(R.string.import_bank_details, it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text(stringResource(R.string.common_description)) },
                modifier = Modifier.fillMaxWidth(),
            )
            AccountField(
                accounts = accounts,
                selectedId = transferAccount?.id,
                label = stringResource(R.string.import_field_transfer),
                emptyText = stringResource(R.string.import_not_transfer),
                noneText = stringResource(R.string.import_not_transfer),
                onSelect = { transferId = it?.id },
            )
            if (missingCurrency != null) {
                OutlinedTextField(
                    value = enteredText,
                    onValueChange = {
                        entered = amountInputFilter(it)
                        enteredIn = missingCurrency
                    },
                    label = { Text(stringResource(R.string.import_field_amount_in, missingCurrency)) },
                    supportingText = { Text(stringResource(R.string.import_missing_amount, missingCurrency)) },
                    isError = enteredText.isNotBlank() && enteredAmount == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (threeCurrencies != null) {
                ProblemText(
                    stringResource(R.string.import_three_currencies, threeCurrencies.first, threeCurrencies.second, threeCurrencies.third),
                )
            }
            if (transferAccount == null) {
                AutocompleteField(
                    value = counterparty,
                    onValueChange = {
                        counterparty = it
                        counterpartyId = null
                    },
                    label = stringResource(R.string.import_field_counterparty),
                    suggestions = parties.filter { it.id != counterpartyId || it.name != counterparty },
                    onSuggestionPick = {
                        counterparty = it.name
                        counterpartyId = it.id
                        focusManager.clearFocus()
                    },
                    onFocusChange = { partyFocused = it },
                    leadingIcon = liability?.let { accountIcon(it) } ?: Icons.Rounded.Store,
                    supportingText = liability?.let { accountSubtitle(it) },
                )
                val query = category.trim()
                AutocompleteField(
                    value = category,
                    onValueChange = { category = it },
                    label = stringResource(R.string.common_category),
                    suggestions = categories
                        .filter { it.name.contains(query, ignoreCase = true) && it.name != category }
                        .map { SuggestionItem(it.id, it.name) },
                    onSuggestionPick = {
                        category = it.name
                        focusManager.clearFocus()
                    },
                    onFocusChange = {},
                    leadingIcon = Icons.Rounded.Category,
                )
                if (!income) {
                    BudgetField(
                        budgetId = budgetId,
                        budgetName = row.budget?.name,
                        budgets = budgets,
                        onSelect = { budgetId = it?.id },
                        onOpen = {},
                    )
                }
            }
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text(stringResource(R.string.common_notes)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
                Button(
                    onClick = {
                        onApply { stored ->
                            val budget = budgets.firstOrNull { it.id == budgetId } ?: row.budget?.takeIf { it.id == budgetId }
                            val changed = category.trim() != stored.categoryName || budget != stored.budget
                            stored.copy(
                                type = type,
                                enteredAmount = enteredAmount.takeIf { missingCurrency != null },
                                // Completing a row is asking for its import.
                                selected = stored.selected || (stored.enteredAmount == null && enteredAmount != null),
                                transferAccount = transferAccount,
                                liability = liability,
                                // A changed category or note decides nothing about it.
                                isUnsureLiability = stored.isUnsureLiability && type != TransactionType.TRANSFER &&
                                    liability == null && counterparty.trim() == stored.counterparty.trim(),
                                counterpartyId = counterpartyId.takeIf { liability == null },
                                description = description.trim().ifEmpty { stored.row.description },
                                counterparty = counterparty.trim(),
                                categoryName = category.trim(),
                                budget = budget,
                                notes = notes,
                                // What the user decided is no longer a suggestion.
                                suggestedBy = stored.suggestedBy.takeIf { !changed },
                            )
                        }
                    },
                ) { Text(stringResource(R.string.import_apply)) }
            }
        }
    }
}
