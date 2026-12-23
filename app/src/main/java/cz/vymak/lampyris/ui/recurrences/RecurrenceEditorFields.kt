package cz.vymak.lampyris.ui.recurrences

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Sell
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
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.accounts.NewAccountButton
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.AmountOperatorKeys
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.accountIcon
import cz.vymak.lampyris.ui.components.accountTypeLabel
import cz.vymak.lampyris.ui.components.calculatorDecimals
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.liabilityTypeLabel
import cz.vymak.lampyris.ui.components.rememberAmountFieldState
import cz.vymak.lampyris.ui.components.transactionTypeIcon
import cz.vymak.lampyris.ui.components.transactionTypeLabel
import cz.vymak.lampyris.ui.format.NBSP
import cz.vymak.lampyris.ui.format.amountExpressionPreview
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.launch
import java.time.DayOfWeek

/*
 * Form building blocks of the recurrence editor: section cards, the hero amount, picker and dropdown fields, chips,
 * switches, tags and the searchable picker sheet. Stateless apart from purely visual state.
 */

/** Text of a field error (local string resource or the server's message). */
@Composable
internal fun FieldError?.text(): String? = when (this) {
    null -> null
    is FieldError.Local -> stringResource(res)
    is FieldError.Server -> message
}

/** A rounded card grouping related fields. */
@Composable
internal fun EditorCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .heightIn(min = 24.dp)
                        .semantics { heading() },
                )
            }
            content()
        }
    }
}

/** A small label above a group of chips. */
@Composable
internal fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** Supporting or error text under a custom field. */
@Composable
internal fun FieldSupport(text: String?, error: String?, modifier: Modifier = Modifier) {
    val shown = error ?: text ?: return
    Text(
        text = shown,
        style = MaterialTheme.typography.bodySmall,
        color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 4.dp),
    )
}

/**
 * The big centred amount on a container tinted by the transaction type (expense red, income green, transfer blue),
 * with the type name above it and the currency symbol after the number.
 */
@Composable
internal fun AmountHero(
    value: String,
    onValueChange: (String) -> Unit,
    currency: Currency?,
    type: TransactionType,
    modifier: Modifier = Modifier,
    error: String? = null,
    enabled: Boolean = true,
) {
    val finance = MaterialTheme.financeColors
    val container by animateColorAsState(finance.containerForType(type), label = "recurAmountContainer")
    val content by animateColorAsState(finance.onContainerForType(type), label = "recurAmountContent")
    val symbol = currency?.let(::currencySymbol).orEmpty()
    val style = MaterialTheme.typography.amountHero.copy(textAlign = TextAlign.Center, color = content)
    val amountLabel = stringResource(R.string.common_amount)
    val fieldState = rememberAmountFieldState(value)
    var focused by remember { mutableStateOf(false) }
    val preview = amountExpressionPreview(value, evaluateAmount(value, calculatorDecimals(currency)), currency)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = container,
        contentColor = content,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = transactionTypeIcon(type), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(text = transactionTypeLabel(type), style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.Center) {
                BasicTextField(
                    value = fieldState.valueFor(value),
                    onValueChange = { fieldState.onEdit(it, value, onValueChange) },
                    enabled = enabled,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .onFocusChanged { focused = it.isFocused }
                        .semantics { contentDescription = amountLabel },
                    textStyle = style,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                    cursorBrush = SolidColor(content),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.Center) {
                            if (value.isEmpty()) {
                                Text(
                                    text = "0",
                                    style = style,
                                    color = content.copy(alpha = 0.38f),
                                    modifier = Modifier.clearAndSetSemantics { },
                                )
                            }
                            inner()
                        }
                    },
                )
                if (symbol.isNotEmpty()) {
                    Text(
                        text = NBSP + symbol,
                        style = MaterialTheme.typography.titleLarge,
                        color = content.copy(alpha = 0.72f),
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }
            AnimatedVisibility(visible = preview != null && error == null) {
                Text(
                    text = preview.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    color = content.copy(alpha = 0.8f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            AnimatedVisibility(visible = focused && enabled) {
                AmountOperatorKeys(
                    state = fieldState,
                    text = value,
                    onValueChange = onValueChange,
                    currency = currency,
                    contentColor = content,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            AnimatedVisibility(visible = error != null) {
                Row(modifier = Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = error.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/**
 * A read-only field that opens a picker or dialog when tapped. Looks like the other outlined fields; screen readers
 * get one button with the label and the value.
 */
@Composable
internal fun PickerField(
    value: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = Icons.Rounded.ArrowDropDown,
    placeholder: String? = null,
    supportingText: String? = null,
    error: String? = null,
    enabled: Boolean = true,
) {
    val bottomText = error ?: supportingText
    val description = listOfNotNull(label, value.ifEmpty { placeholder.orEmpty() }.ifEmpty { null }, bottomText)
        .joinToString(", ")
    val keyboard = LocalSoftwareKeyboardController.current
    val currentOnClick by rememberUpdatedState(onClick)
    Column(modifier = modifier) {
        Box {
            OutlinedTextField(
                value = value,
                onValueChange = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .focusProperties { canFocus = false }
                    .clearAndSetSemantics { },
                readOnly = true,
                enabled = enabled,
                label = { Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                placeholder = placeholder?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                leadingIcon = leadingIcon?.let { { Icon(imageVector = it, contentDescription = null) } },
                trailingIcon = trailingIcon?.let { { Icon(imageVector = it, contentDescription = null) } },
                isError = error != null,
                singleLine = true,
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(top = 8.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .then(
                        if (enabled) {
                            Modifier.clickable(onClickLabel = label, role = Role.Button) {
                                keyboard?.hide()
                                currentOnClick()
                            }
                        } else {
                            Modifier
                        },
                    )
                    .semantics { contentDescription = description },
            )
        }
        if (bottomText != null) {
            Text(
                text = bottomText,
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp)
                    .clearAndSetSemantics { },
            )
        }
    }
}

/** An account field: icon of the account type and its name; opens the account picker. */
@Composable
internal fun AccountField(
    label: String,
    account: AccountChoice?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    enabled: Boolean = true,
) {
    val icon = if (account == null) {
        Icons.Rounded.AccountBalanceWallet
    } else {
        accountIcon(account.kind.toAccountType(), null, account.liabilityType)
    }
    PickerField(
        value = account?.let { accountDisplayName(it.name) }.orEmpty(),
        label = label,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = icon,
        placeholder = stringResource(R.string.recur_pick_account),
        error = error,
        enabled = enabled,
    )
}

/** A dropdown with fixed [options]; [optionLabel] gives the text of an option. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> DropdownField(
    label: String,
    selected: T,
    options: List<T>,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    supportingText: String? = null,
    error: String? = null,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = optionLabel(selected),
            onValueChange = {},
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled)
                .focusProperties { canFocus = false },
            readOnly = true,
            enabled = enabled,
            singleLine = true,
            label = { Text(label) },
            leadingIcon = leadingIcon?.let { { Icon(imageVector = it, contentDescription = null) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            isError = error != null,
            supportingText = (error ?: supportingText)?.let { { Text(it) } },
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(text = optionLabel(option), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                    trailingIcon = if (option == selected) {
                        { Icon(imageVector = Icons.Rounded.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

/** Seven filter chips "Po" .. "Ne" for a day of the week. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeekdayChips(
    selected: DayOfWeek,
    onSelect: (DayOfWeek) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DayOfWeek.entries.forEach { day ->
            FilterChip(
                selected = day == selected,
                onClick = { onSelect(day) },
                enabled = enabled,
                label = { Text(weekdayChipLabel(day)) },
            )
        }
    }
}

/** Filter chips for small numbers (e.g. week of the month "1." .. "5."). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NumberChips(
    values: IntRange,
    selected: Int,
    label: @Composable (Int) -> String,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        values.forEach { value ->
            FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                enabled = enabled,
                label = { Text(label(value)) },
            )
        }
    }
}

/** A whole-row switch with a title and supporting text (the row is the touch target). */
@Composable
internal fun SwitchRow(
    title: String,
    supporting: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) {
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Tag input: Enter or a comma adds the typed tag, suggestions are chips, a chosen tag is removed by tapping it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagsInput(
    tags: List<String>,
    input: String,
    suggestions: List<String>,
    onInputChange: (String) -> Unit,
    onCommit: () -> Unit,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    enabled: Boolean = true,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(stringResource(R.string.common_tags)) },
            placeholder = { Text(stringResource(R.string.recur_tags_placeholder)) },
            leadingIcon = { Icon(imageVector = Icons.Rounded.Sell, contentDescription = null) },
            isError = error != null,
            supportingText = (error ?: if (input.isNotBlank()) stringResource(R.string.recur_tags_hint) else null)
                ?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onCommit() }),
        )
        if (suggestions.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                suggestions.forEach { suggestion ->
                    SuggestionChip(
                        onClick = { onPick(suggestion) },
                        enabled = enabled,
                        label = { Text(text = suggestion, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Sell,
                                contentDescription = null,
                                modifier = Modifier.size(InputChipDefaults.IconSize),
                            )
                        },
                    )
                }
            }
        }
        if (tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tags.forEach { tag ->
                    InputChip(
                        selected = false,
                        onClick = { onRemove(tag) },
                        enabled = enabled,
                        label = { Text(text = tag, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.recur_remove_tag, tag),
                                modifier = Modifier.size(InputChipDefaults.IconSize),
                            )
                        },
                    )
                }
            }
        }
    }
}

/**
 * Bottom sheet with a search field and matching existing accounts, categories or budgets. [noneLabel] adds a first
 * row that clears the value ("Bez kategorie"); [emptyTitle] and [emptyHint] explain an empty result, whose button leads
 * to a new account when [onCreateAccount] is given. The hint and the button are also below accounts of another kind than
 * the wanted one (loans without a payee). The sheet animates away before [onPick] and [onCreateAccount] are called.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecurrencePickerSheet(
    picker: PickerState,
    title: String,
    selectedId: String?,
    noneLabel: String?,
    emptyTitle: String,
    emptyHint: String?,
    onCreateAccount: ((PickerTarget) -> Unit)?,
    onQueryChange: (String) -> Unit,
    onPick: (PickerTarget, PickerOption?) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val pick: (PickerOption?) -> Unit = { option ->
        val target = picker.target
        scope.launch { sheetState.hide() }.invokeOnCompletion { onPick(target, option) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.padding(horizontal = 24.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = picker.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.common_search)) },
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
            is LoadState.Success -> {
                val showNone = noneLabel != null && picker.query.isBlank()
                if (results.data.isEmpty() && !showNone) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SearchOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = emptyTitle,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        if (emptyHint != null) {
                            Text(
                                text = emptyHint,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                        if (onCreateAccount != null) {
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
                        if (showNone) {
                            item(key = "none") {
                                PickerRow(
                                    name = noneLabel.orEmpty(),
                                    supporting = null,
                                    icon = Icons.Rounded.Block,
                                    selected = selectedId == null,
                                    onClick = { pick(null) },
                                )
                            }
                        }
                        items(results.data, key = { it.id }) { option ->
                            val account = option.account
                            PickerRow(
                                name = if (account != null) accountDisplayName(option.name) else option.name,
                                supporting = account?.let { accountSupportingText(it, option.detail) },
                                icon = account?.let { accountIcon(it.kind.toAccountType(), null, it.liabilityType) },
                                selected = option.id == selectedId,
                                onClick = { pick(option) },
                            )
                        }
                        if (onCreateAccount != null) {
                            item(key = "newAccount") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    if (emptyHint != null) {
                                        Text(
                                            text = emptyHint,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                    NewAccountButton(
                                        onClick = {
                                            val target = picker.target
                                            scope.launch { sheetState.hide() }.invokeOnCompletion { onCreateAccount(target) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** "Účet aktiv · 24 380,50 Kč" (the balance masked while amounts are hidden). */
@Composable
private fun accountSupportingText(account: AccountChoice, balance: String?): String {
    val typeLabel = if (account.kind == AccountKind.LIABILITY) {
        liabilityTypeLabel(account.liabilityType) ?: accountTypeLabel(account.kind.toAccountType())
    } else {
        accountTypeLabel(account.kind.toAccountType())
    }
    val shownBalance = balance?.let { if (LocalHideAmounts.current) formatMaskedMoney(account.currency) else it }
    return listOfNotNull(typeLabel, shownBalance).joinToString(" · ")
}

@Composable
private fun PickerRow(
    name: String,
    supporting: String?,
    icon: ImageVector?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(text = name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = supporting?.let { { Text(text = it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        leadingContent = icon?.let { { CircleIcon(icon = it, contentDescription = null) } },
        trailingContent = if (selected) {
            {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = stringResource(R.string.recur_selected),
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
 * Live description of the schedule being edited: the human text, the weekend handling and the next dates (computed
 * locally, the server computes the real ones after saving).
 */
@Composable
internal fun SchedulePreviewCard(
    scheduleText: String,
    weekendText: String?,
    nextDates: String?,
    lastDate: String?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(modifier = Modifier.padding(16.dp)) {
            Icon(imageVector = Icons.Rounded.EventRepeat, contentDescription = null)
            Spacer(Modifier.width(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.recur_preview_title),
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(text = scheduleText, style = MaterialTheme.typography.titleMedium)
                if (weekendText != null) {
                    Text(text = weekendText, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    text = nextDates ?: stringResource(R.string.recur_preview_none),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (lastDate != null) {
                    Text(text = lastDate, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    text = stringResource(R.string.recur_preview_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                )
            }
        }
    }
}
