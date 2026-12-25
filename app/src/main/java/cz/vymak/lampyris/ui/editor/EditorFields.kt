package cz.vymak.lampyris.ui.editor

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.components.AmountOperatorKeys
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.SingleDatePickerDialog
import cz.vymak.lampyris.ui.components.accountIcon
import cz.vymak.lampyris.ui.components.accountTypeLabel
import cz.vymak.lampyris.ui.components.calculatorDecimals
import cz.vymak.lampyris.ui.components.liabilityTypeLabel
import cz.vymak.lampyris.ui.components.rememberAmountFieldState
import cz.vymak.lampyris.ui.format.NBSP
import cz.vymak.lampyris.ui.format.amountExpressionPreview
import cz.vymak.lampyris.ui.format.calculatorResult
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatTime
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.financeColors
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/*
 * Building blocks of the editor form: section cards, the hero amount, autocomplete and picker fields, tags, budget,
 * foreign amount, date and time. All are stateless apart from purely visual state (menu expanded, dialogs shown).
 */

/** Text of a field error (local string resource or the server's message). */
@Composable
internal fun FieldError?.text(): String? = when (this) {
    null -> null
    is FieldError.Local -> stringResource(res)
    is FieldError.Server -> message
}

/**
 * A modifier that reports focus changes of the text field it is applied to, without the initial "not focused"
 * callback Compose sends when the field is first attached.
 */
@Composable
internal fun rememberFocusReporter(onFocusChange: (Boolean) -> Unit): Modifier {
    val callback by rememberUpdatedState(onFocusChange)
    return remember {
        var focused = false
        Modifier.onFocusChanged { state ->
            if (state.isFocused != focused) {
                focused = state.isFocused
                callback(state.isFocused)
            }
        }
    }
}

/** A rounded card grouping related fields. */
@Composable
internal fun EditorSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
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
            if (title != null || trailing != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    trailing?.invoke()
                }
            }
            content()
        }
    }
}

// ---- Amounts ----

/** Appends the currency symbol (smaller, muted) after the typed number; cursor positions stay in the number. */
private data class CurrencySuffixTransformation(
    private val suffix: String,
    private val suffixStyle: SpanStyle,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (text.isEmpty() || suffix.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val length = text.length
        val transformed = buildAnnotatedString {
            append(text)
            withStyle(suffixStyle) { append(NBSP + suffix) }
        }
        return TransformedText(
            transformed,
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int = offset
                override fun transformedToOriginal(offset: Int): Int = offset.coerceAtMost(length)
            },
        )
    }
}

/**
 * The big centred amount of a single-split transaction, on a container tinted by the transaction type
 * (expense red, income green, transfer blue).
 */
@Composable
internal fun AmountHeroField(
    value: String,
    onValueChange: (String) -> Unit,
    currency: Currency?,
    type: TransactionType,
    onFocusChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    val finance = MaterialTheme.financeColors
    val container by animateColorAsState(finance.containerForType(type), label = "amountContainer")
    val content by animateColorAsState(finance.onContainerForType(type), label = "amountContent")
    val symbol = currency?.let(::currencySymbol).orEmpty()
    val style = MaterialTheme.typography.amountHero.copy(
        fontSize = MaterialTheme.typography.displayMedium.fontSize,
        lineHeight = MaterialTheme.typography.displayMedium.lineHeight,
        textAlign = TextAlign.Center,
        color = content,
    )
    val suffixStyle = SpanStyle(fontSize = style.fontSize * 0.5f, color = content.copy(alpha = 0.72f))
    val transformation = remember(symbol, suffixStyle) { CurrencySuffixTransformation(symbol, suffixStyle) }
    val placeholder = if (symbol.isEmpty()) "0" else "0$NBSP$symbol"
    // The empty field's cursor is centred, i.e. in the middle of the centred placeholder ("0 K|č"): the field is
    // shifted by half the placeholder's width so the cursor stands at its start.
    val textMeasurer = rememberTextMeasurer()
    val placeholderWidth = remember(placeholder, style, textMeasurer) {
        textMeasurer.measure(placeholder, style).size.width
    }
    val amountLabel = stringResource(R.string.common_amount)
    val focusReporter = rememberFocusReporter(onFocusChange)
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
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // No type label here: the type selector right above names it and the colour repeats it.
            BasicTextField(
                value = fieldState.valueFor(value),
                onValueChange = { fieldState.onEdit(it, value, onValueChange) },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .then(focusReporter)
                    .onFocusChanged { focused = it.isFocused }
                    .semantics { contentDescription = amountLabel },
                textStyle = style,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                cursorBrush = SolidColor(content),
                visualTransformation = transformation,
                decorationBox = { innerTextField ->
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = style,
                                color = content.copy(alpha = 0.38f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clearAndSetSemantics { },
                            )
                        }
                        // One call site for the inner field in both states, so it keeps its focus on the first key.
                        Box(
                            modifier = Modifier.offset {
                                IntOffset(x = if (value.isEmpty()) -placeholderWidth / 2 else 0, y = 0)
                            },
                        ) {
                            innerTextField()
                        }
                    }
                },
            )
            AnimatedVisibility(visible = preview != null && error == null) {
                Text(
                    text = preview.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    color = content.copy(alpha = 0.8f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            AnimatedVisibility(visible = focused) {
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
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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

/** Amount of one split in a split transaction (outlined field with the currency symbol as suffix). */
@Composable
internal fun SplitAmountField(
    value: String,
    onValueChange: (String) -> Unit,
    currency: Currency?,
    onFocusChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    val symbol = currency?.let(::currencySymbol)
    val fieldState = rememberAmountFieldState(value)
    var focused by remember { mutableStateOf(false) }
    val supporting = error ?: amountExpressionPreview(value, evaluateAmount(value, calculatorDecimals(currency)), currency)
    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = fieldState.valueFor(value),
            onValueChange = { fieldState.onEdit(it, value, onValueChange) },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .then(rememberFocusReporter(onFocusChange))
                .onFocusChanged { focused = it.isFocused },
            label = { Text(stringResource(R.string.common_amount)) },
            placeholder = { Text("0") },
            textStyle = MaterialTheme.typography.amountMedium,
            suffix = symbol?.let { { Text(text = it, style = MaterialTheme.typography.titleMedium) } },
            isError = error != null,
            supportingText = supporting?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        )
        AnimatedVisibility(visible = focused) {
            AmountOperatorKeys(
                state = fieldState,
                text = value,
                onValueChange = onValueChange,
                currency = currency,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

// ---- Text fields ----

/**
 * An outlined text field with an autocomplete dropdown under it. [suggestions] are already filtered for this field
 * (empty = no dropdown); the menu does not take focus, so typing continues while it is open. A loan, debt or mortgage
 * says so under its name and by its own icon instead of [suggestionIcon]: a payee may have the same name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AutocompleteField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    suggestions: List<SuggestionItem>,
    onSuggestionPick: (SuggestionItem) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    suggestionIcon: ImageVector? = null,
    placeholder: String? = null,
    error: String? = null,
    supportingText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions(
        capitalization = KeyboardCapitalization.Sentences,
        imeAction = ImeAction.Next,
    ),
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    var focused by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    val expanded = focused && !dismissed && suggestions.isNotEmpty()
    val callback by rememberUpdatedState(onFocusChange)
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { dismissed = !it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                dismissed = false
                onValueChange(it)
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                .onFocusChanged { state ->
                    if (state.isFocused != focused) {
                        focused = state.isFocused
                        dismissed = false
                        callback(state.isFocused)
                    }
                },
            label = { Text(label) },
            placeholder = placeholder?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            leadingIcon = leadingIcon?.let { { Icon(imageVector = it, contentDescription = null) } },
            isError = error != null,
            supportingText = (error ?: supportingText)?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { dismissed = true },
        ) {
            suggestions.forEach { item ->
                val liability = liabilityLabel(item.accountType)
                val icon = if (liability != null) counterpartyIcon(item.accountType) else suggestionIcon
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(text = item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (liability != null) {
                                Text(
                                    text = liability,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    onClick = {
                        dismissed = true
                        onSuggestionPick(item)
                    },
                    leadingIcon = icon?.let { { Icon(imageVector = it, contentDescription = null) } },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

/** "Loan", "Debt" or "Mortgage" for an account of such an API type, null for the others. */
@Composable
internal fun liabilityLabel(apiType: String?): String? {
    val (kind, liabilityType) = accountKindOf(apiType)
    return if (kind == AccountType.LIABILITY) liabilityTypeLabel(liabilityType) ?: accountTypeLabel(kind) else null
}

internal fun counterpartyIcon(apiType: String?): ImageVector {
    val (kind, liabilityType) = accountKindOf(apiType)
    return accountIcon(kind, null, liabilityType)
}

/**
 * A read-only field that opens a picker or dialog when tapped (accounts, date, time). It looks like the other
 * outlined fields but is skipped by the soft keyboard's "Next" (a clickable is focusable only in keyboard/D-pad
 * mode); screen readers get one button with the label and the value.
 */
@Composable
internal fun ClickableField(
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
                label = { Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                placeholder = placeholder?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                leadingIcon = leadingIcon?.let { { Icon(imageVector = it, contentDescription = null) } },
                trailingIcon = if (enabled && trailingIcon != null) {
                    { Icon(imageVector = trailingIcon, contentDescription = null) }
                } else {
                    null
                },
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
                            // The keyboard would cover the picker or dialog; the focused field keeps its focus.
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp)
                    .clearAndSetSemantics { },
            )
        }
    }
}

// ---- Tags ----

/** Tag input with autocomplete; Enter or a comma adds the typed tag, tapping a chip removes it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun TagsField(
    tags: List<String>,
    input: String,
    onInputChange: (String) -> Unit,
    onCommit: () -> Unit,
    onRemove: (String) -> Unit,
    suggestions: List<SuggestionItem>,
    onSuggestionPick: (SuggestionItem) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    val focusManager = LocalFocusManager.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AutocompleteField(
            value = input,
            onValueChange = onInputChange,
            label = stringResource(R.string.common_tags),
            suggestions = suggestions,
            onSuggestionPick = onSuggestionPick,
            onFocusChange = onFocusChange,
            leadingIcon = Icons.Rounded.Sell,
            suggestionIcon = Icons.Rounded.Sell,
            placeholder = stringResource(R.string.editor_tags_placeholder),
            error = error,
            supportingText = if (input.isNotBlank()) stringResource(R.string.editor_tags_hint) else null,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    if (input.isBlank()) focusManager.moveFocus(FocusDirection.Next) else onCommit()
                },
            ),
        )
        if (tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tags.forEach { tag ->
                    InputChip(
                        selected = false,
                        onClick = { onRemove(tag) },
                        label = { Text(text = tag, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Sell,
                                contentDescription = null,
                                modifier = Modifier.size(InputChipDefaults.IconSize),
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.editor_remove_tag, tag),
                                modifier = Modifier.size(InputChipDefaults.IconSize),
                            )
                        },
                    )
                }
            }
        }
    }
}

// ---- Budget and subscription ----

/** Dropdown of active budgets plus "Bez rozpočtu" (withdrawals only). */
@Composable
internal fun BudgetField(
    budgetId: String?,
    budgetName: String?,
    budgets: List<Suggestion>,
    onSelect: (Suggestion?) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
) = ChoiceField(
    selectedId = budgetId,
    selectedName = budgetName,
    choices = budgets,
    label = stringResource(R.string.common_budget),
    noneLabel = stringResource(R.string.common_no_budget),
    icon = Icons.Rounded.DonutLarge,
    onSelect = onSelect,
    onOpen = onOpen,
    modifier = modifier,
    error = error,
)

/** Dropdown of active subscriptions plus "none", for a withdrawal of the offline mode. */
@Composable
internal fun SubscriptionField(
    subscriptionId: String?,
    subscriptionName: String?,
    subscriptions: List<Suggestion>,
    onSelect: (Suggestion?) -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
) = ChoiceField(
    selectedId = subscriptionId,
    selectedName = subscriptionName,
    choices = subscriptions,
    label = stringResource(R.string.editor_subscription),
    noneLabel = stringResource(R.string.editor_no_subscription),
    icon = Icons.Rounded.EventRepeat,
    onSelect = onSelect,
    modifier = modifier,
    error = error,
)

/** A dropdown of the active [choices] and a first row without any. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceField(
    selectedId: String?,
    selectedName: String?,
    choices: List<Suggestion>,
    label: String,
    noneLabel: String,
    icon: ImageVector,
    onSelect: (Suggestion?) -> Unit,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit = {},
    error: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val options = remember(choices, selectedId, selectedName) {
        val active = choices.filter { it.id != null }
        // One that is no longer active stays selectable while it is the current value.
        if (selectedId != null && active.none { it.id == selectedId }) {
            listOf(Suggestion(selectedId, selectedName ?: selectedId)) + active
        } else {
            active
        }
    }
    val shownName = if (selectedId == null) noneLabel else options.firstOrNull { it.id == selectedId }?.name ?: noneLabel
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = {
            expanded = it
            if (it) onOpen()
        },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = shownName,
            onValueChange = {},
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .focusProperties { canFocus = false },
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            leadingIcon = { Icon(imageVector = icon, contentDescription = null) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            ChoiceMenuItem(
                name = noneLabel,
                selected = selectedId == null,
                onClick = {
                    onSelect(null)
                    expanded = false
                },
            )
            options.forEach { choice ->
                ChoiceMenuItem(
                    name = choice.name,
                    selected = choice.id == selectedId,
                    onClick = {
                        onSelect(choice)
                        expanded = false
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceMenuItem(name: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text = name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        onClick = onClick,
        trailingIcon = if (selected) {
            { Icon(imageVector = Icons.Rounded.Check, contentDescription = null) }
        } else {
            null
        },
        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
    )
}

// ---- Foreign currency ----

/**
 * "Cizí měna": an expandable foreign amount + currency code. Between two accounts of my own in different currencies it
 * is always open, the currency is fixed to the other account's ([lockedCurrency]) and [requiredHint] says why.
 * [decimals]: what the form reads the amount with, null until a currency is typed.
 */
@Composable
internal fun ForeignAmountSection(
    amount: String,
    currencyCode: String,
    onAmountChange: (String) -> Unit,
    onCurrencyChange: (String) -> Unit,
    onAmountFocusChange: (Boolean) -> Unit,
    required: Boolean,
    lockedCurrency: Currency?,
    decimals: Int?,
    @StringRes requiredHint: Int,
    modifier: Modifier = Modifier,
    amountError: String? = null,
    currencyError: String? = null,
) {
    var userExpanded by rememberSaveable { mutableStateOf(amount.isNotBlank()) }
    val expanded = required || userExpanded || amountError != null || currencyError != null
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!required) {
            val title = stringResource(R.string.editor_foreign_currency)
            val summary = if (!expanded && amount.isNotBlank()) "$amount ${currencyCode.ifBlank { "" }}".trim() else null
            Surface(
                onClick = { userExpanded = !expanded },
                shape = MaterialTheme.shapes.medium,
                color = Color.Transparent,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CurrencyExchange,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(
                        text = if (summary != null) "$title · $summary" else title,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = stringResource(if (expanded) R.string.common_collapse else R.string.common_expand),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (required && lockedCurrency != null) {
                    InfoBanner(
                        text = stringResource(requiredHint, lockedCurrency.code),
                        icon = Icons.Rounded.CurrencyExchange,
                    )
                }
                val fieldState = rememberAmountFieldState(amount)
                var amountFocused by remember { mutableStateOf(false) }
                val amountSupporting = amountError
                    ?: amountExpressionPreview(amount, calculatorResult(amount, decimals), lockedCurrency)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = fieldState.valueFor(amount),
                        onValueChange = { fieldState.onEdit(it, amount, onAmountChange) },
                        modifier = Modifier
                            .weight(1f)
                            .then(rememberFocusReporter(onAmountFocusChange))
                            .onFocusChanged { amountFocused = it.isFocused },
                        label = { Text(stringResource(R.string.common_foreign_amount)) },
                        textStyle = MaterialTheme.typography.amountMedium,
                        suffix = lockedCurrency?.let { currency -> { Text(currencySymbol(currency)) } },
                        isError = amountError != null,
                        supportingText = amountSupporting?.let { { Text(it) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Next,
                        ),
                    )
                    if (lockedCurrency == null) {
                        OutlinedTextField(
                            value = currencyCode,
                            onValueChange = onCurrencyChange,
                            modifier = Modifier.width(112.dp),
                            label = { Text(stringResource(R.string.common_currency)) },
                            placeholder = { Text("EUR") },
                            isError = currencyError != null,
                            supportingText = currencyError?.let { { Text(it) } },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Next,
                            ),
                        )
                    }
                }
                AnimatedVisibility(visible = amountFocused) {
                    AmountOperatorKeys(
                        state = fieldState,
                        text = amount,
                        onValueChange = onAmountChange,
                        currency = lockedCurrency,
                        decimals = decimals,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ---- Date and time ----

/** Date and optional time, each opening a picker, with quick "Dnes" / "Včera" chips. */
@Composable
internal fun DateTimeFields(
    date: LocalDate,
    time: LocalTime?,
    today: LocalDate,
    onDateChange: (LocalDate) -> Unit,
    onTimeChange: (LocalTime?) -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var showTimePicker by rememberSaveable { mutableStateOf(false) }
    val yesterday = today.minusDays(1)
    val dateText = when (ChronoUnit.DAYS.between(today, date)) {
        0L -> stringResource(R.string.common_today)
        -1L -> stringResource(R.string.common_yesterday)
        1L -> stringResource(R.string.common_tomorrow)
        else -> formatDate(date)
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ClickableField(
                value = dateText,
                label = stringResource(R.string.common_date),
                onClick = { showDatePicker = true },
                leadingIcon = Icons.Rounded.CalendarMonth,
                trailingIcon = null,
                error = error,
                modifier = Modifier.weight(1.3f),
            )
            ClickableField(
                value = time?.let(::formatTime) ?: stringResource(R.string.editor_no_time),
                label = stringResource(R.string.common_time),
                onClick = { showTimePicker = true },
                leadingIcon = Icons.Rounded.Schedule,
                trailingIcon = null,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = date == today,
                onClick = { onDateChange(today) },
                label = { Text(stringResource(R.string.common_today)) },
            )
            FilterChip(
                selected = date == yesterday,
                onClick = { onDateChange(yesterday) },
                label = { Text(stringResource(R.string.common_yesterday)) },
            )
        }
    }
    if (showDatePicker) {
        SingleDatePickerDialog(
            initial = date,
            onDismiss = { showDatePicker = false },
            onConfirm = {
                onDateChange(it)
                showDatePicker = false
            },
        )
    }
    if (showTimePicker) {
        EditorTimePickerDialog(
            initial = time ?: LocalTime.now(),
            canClear = time != null,
            onDismiss = { showTimePicker = false },
            onConfirm = {
                onTimeChange(it)
                showTimePicker = false
            },
            onClear = {
                onTimeChange(null)
                showTimePicker = false
            },
        )
    }
}

/** Material 3 time picker (24 h) in a dialog, with a dial/keyboard toggle and "Bez času" to remove the time. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorTimePickerDialog(
    initial: LocalTime,
    canClear: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime) -> Unit,
    onClear: () -> Unit,
) {
    val state = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = true)
    var keyboardInput by rememberSaveable { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 24.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.editor_pick_time),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp),
                )
                Box(modifier = Modifier.padding(end = 12.dp)) {
                    if (keyboardInput) TimeInput(state = state) else TimePicker(state = state)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { keyboardInput = !keyboardInput }) {
                        Icon(
                            imageVector = if (keyboardInput) Icons.Rounded.Schedule else Icons.Rounded.Keyboard,
                            contentDescription = stringResource(
                                if (keyboardInput) R.string.editor_time_dial_mode else R.string.editor_time_input_mode,
                            ),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (canClear) {
                        TextButton(onClick = onClear) { Text(stringResource(R.string.editor_no_time)) }
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
                    TextButton(onClick = { onConfirm(LocalTime.of(state.hour, state.minute)) }) {
                        Text(stringResource(R.string.common_ok))
                    }
                }
            }
        }
    }
}
