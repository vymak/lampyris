package cz.vymak.lampyris.ui.rules

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.SingleDatePickerDialog
import java.time.LocalDate
import kotlinx.coroutines.launch

/*
 * Building blocks of the rule editor: section cards, the trigger/action row, the value input by kind, the picker
 * sheet, the group field and the selectors. All are stateless apart from purely visual state (menus, dialogs).
 */

/** Text of a field error. */
@Composable
internal fun RuleFieldError?.text(): String? = when (this) {
    null -> null
    is RuleFieldError.Local -> stringResource(res)
    is RuleFieldError.Server -> message
}

/** A rounded card grouping related fields, with an optional heading. */
@Composable
internal fun RuleEditorSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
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
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .padding(start = 4.dp, top = 4.dp)
                        .semantics { heading() },
                )
            }
            content()
        }
    }
}

/** A full-width switch row with a label and an optional explanation; the whole row toggles. */
@Composable
internal fun RuleSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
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

/** "Kdy spouštět": store, update or manual only, with an explanation of each. */
@Composable
internal fun MomentSelector(
    selected: RuleTriggerMoment,
    onSelect: (RuleTriggerMoment) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    Column(modifier = modifier.selectableGroup()) {
        RuleTriggerMoment.entries.forEach { moment ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .selectable(
                        selected = moment == selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(moment) },
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = moment == selected, onClick = null, enabled = enabled)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(momentLabelRes(moment)), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = stringResource(momentHintRes(moment)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (error != null) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            )
        }
    }
}

private fun momentHintRes(moment: RuleTriggerMoment): Int = when (moment) {
    RuleTriggerMoment.STORE -> R.string.rules_moment_store_hint
    RuleTriggerMoment.UPDATE -> R.string.rules_moment_update_hint
    RuleTriggerMoment.MANUAL -> R.string.rules_moment_manual_hint
}

/** "Musí platit": all conditions (strict) or any condition. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StrictSelector(strict: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.rules_section_match),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            listOf(true, false).forEachIndexed { index, value ->
                SegmentedButton(
                    selected = strict == value,
                    onClick = { onChange(value) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                    enabled = enabled,
                    label = {
                        Text(
                            text = stringResource(if (value) R.string.rules_strict_all else R.string.rules_strict_any),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
    }
}

/** Group dropdown with "Nová skupina…" at the end. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RuleGroupField(
    groups: List<cz.vymak.lampyris.domain.model.RuleGroup>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onNewGroup: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = groups.firstOrNull { it.id == selectedId }
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = selected?.title.orEmpty(),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
            label = { Text(stringResource(R.string.rules_field_group)) },
            placeholder = { Text(stringResource(R.string.rules_field_group_none)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            isError = error != null,
            supportingText = when {
                error != null -> { { Text(error) } }
                selected != null && !selected.active -> { { Text(stringResource(R.string.rules_group_inactive_hint)) } }
                else -> null
            },
            singleLine = true,
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            groups.forEach { group ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (group.active) {
                                group.title
                            } else {
                                stringResource(R.string.rules_group_title_inactive, group.title)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(group.id)
                    },
                    trailingIcon = if (group.id == selectedId) {
                        { Icon(imageVector = Icons.Rounded.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
            if (groups.isNotEmpty()) HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rules_group_create_item)) },
                onClick = {
                    expanded = false
                    onNewGroup()
                },
                leadingIcon = { Icon(imageVector = Icons.Rounded.Add, contentDescription = null) },
                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
            )
        }
    }
}

// ---- Trigger / action row ----

/** What the row needs to render its value input. */
private data class RowSpec(
    val known: Boolean,
    val label: String,
    val category: RuleCategory?,
    val kind: RuleValueKind?,
    val optional: Boolean,
    val destructive: Boolean,
)

@Composable
private fun rowSpec(row: RuleItemRow, isTrigger: Boolean): RowSpec {
    if (isTrigger) {
        val spec = RuleCatalog.trigger(row.type)
        return RowSpec(
            known = spec != null,
            label = triggerLabel(row.type),
            category = spec?.category,
            kind = spec?.kind,
            optional = false,
            destructive = false,
        )
    }
    val spec = RuleCatalog.action(row.type)
    return RowSpec(
        known = spec != null,
        label = actionLabel(row.type),
        category = spec?.category,
        kind = spec?.kind,
        optional = spec?.valueOptional == true,
        destructive = spec?.destructive == true,
    )
}

/**
 * One condition ([isTrigger]) or action: its type (tap to change), the value input by kind, the negation chip for
 * conditions and a menu (change type, move, switch off/on, remove). Unknown types show their raw key and value,
 * which are kept unchanged.
 */
@Composable
internal fun RuleItemCard(
    row: RuleItemRow,
    isTrigger: Boolean,
    index: Int,
    count: Int,
    error: String?,
    suggestions: List<RuleSuggestion>,
    focusRequester: FocusRequester,
    enabled: Boolean,
    actions: RuleEditorActions,
    modifier: Modifier = Modifier,
) {
    val spec = rowSpec(row, isTrigger)
    var menuExpanded by remember { mutableStateOf(false) }
    val changeTypeLabel = stringResource(R.string.rules_row_change_type)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(enabled = enabled, onClickLabel = changeTypeLabel, role = Role.Button) {
                            actions.onOpenPicker(forTriggers = isTrigger, replaceKey = row.key)
                        }
                        .padding(vertical = 4.dp)
                        .alpha(if (row.active) 1f else 0.6f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircleIcon(
                        icon = when {
                            spec.destructive -> Icons.Rounded.DeleteForever
                            spec.category != null -> spec.category.icon
                            else -> Icons.AutoMirrored.Rounded.HelpOutline
                        },
                        contentDescription = null,
                        size = 36.dp,
                        containerColor = if (spec.destructive) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = if (spec.destructive) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = spec.label,
                            style = if (spec.known) {
                                MaterialTheme.typography.titleSmall
                            } else {
                                MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace)
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!row.active) {
                            Text(
                                text = stringResource(R.string.rules_row_disabled),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }, enabled = enabled) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.rules_row_menu, spec.label),
                        )
                    }
                    RowMenu(
                        expanded = menuExpanded,
                        row = row,
                        index = index,
                        count = count,
                        onDismiss = { menuExpanded = false },
                        onChangeType = { actions.onOpenPicker(forTriggers = isTrigger, replaceKey = row.key) },
                        actions = actions,
                    )
                }
            }

            Column(
                modifier = Modifier.padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    !spec.known -> {
                        UnknownTypeInfo(row = row, isTrigger = isTrigger)
                        if (error != null) ErrorLine(error)
                    }
                    spec.kind != null && spec.kind != RuleValueKind.NONE -> RuleValueInput(
                        row = row,
                        kind = spec.kind,
                        isTrigger = isTrigger,
                        optional = spec.optional,
                        error = error,
                        suggestions = suggestions,
                        focusRequester = focusRequester,
                        enabled = enabled,
                        actions = actions,
                    )
                    error != null -> ErrorLine(error)
                }
                if (!isTrigger && spec.destructive) {
                    WarningLine(text = stringResource(R.string.rules_delete_action_warning))
                }
                if (isTrigger) {
                    FilterChip(
                        selected = row.prohibited,
                        onClick = { actions.onRowProhibitedChange(row.key, !row.prohibited) },
                        enabled = enabled,
                        label = { Text(stringResource(R.string.rules_row_prohibited)) },
                        leadingIcon = if (row.prohibited) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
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
        }
    }
}

@Composable
private fun RowMenu(
    expanded: Boolean,
    row: RuleItemRow,
    index: Int,
    count: Int,
    onDismiss: () -> Unit,
    onChangeType: () -> Unit,
    actions: RuleEditorActions,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, shape = MaterialTheme.shapes.large) {
        RowMenuItem(R.string.rules_row_change_type, Icons.Rounded.SwapHoriz) {
            onDismiss()
            onChangeType()
        }
        RowMenuItem(R.string.rules_move_up, Icons.Rounded.KeyboardArrowUp, enabled = index > 0) {
            onDismiss()
            actions.onRowMove(row.key, -1)
        }
        RowMenuItem(R.string.rules_move_down, Icons.Rounded.KeyboardArrowDown, enabled = index < count - 1) {
            onDismiss()
            actions.onRowMove(row.key, 1)
        }
        if (row.active) {
            RowMenuItem(R.string.rules_row_disable, Icons.Rounded.PauseCircle) {
                onDismiss()
                actions.onRowActiveChange(row.key, false)
            }
        } else {
            RowMenuItem(R.string.rules_row_enable, Icons.Rounded.PlayCircle) {
                onDismiss()
                actions.onRowActiveChange(row.key, true)
            }
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        DropdownMenuItem(
            text = { Text(stringResource(R.string.rules_row_remove)) },
            onClick = {
                onDismiss()
                actions.onRowRemove(row.key)
            },
            leadingIcon = { Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null) },
            colors = MenuDefaults.itemColors(
                textColor = MaterialTheme.colorScheme.error,
                leadingIconColor = MaterialTheme.colorScheme.error,
            ),
        )
    }
}

@Composable
private fun RowMenuItem(labelRes: Int, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(labelRes)) },
        onClick = onClick,
        enabled = enabled,
        leadingIcon = { Icon(imageVector = icon, contentDescription = null) },
    )
}

@Composable
private fun UnknownTypeInfo(row: RuleItemRow, isTrigger: Boolean) {
    val hasValue = row.value.isNotEmpty() && !(isTrigger && row.value == RuleCatalog.NO_VALUE_TRIGGER)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (hasValue) {
            Text(
                text = stringResource(R.string.rules_unknown_value, row.value),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            text = stringResource(R.string.rules_unknown_key),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ErrorLine(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun WarningLine(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Rounded.DeleteForever,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

// ---- Value input ----

@Composable
private fun valueLabel(kind: RuleValueKind): String = stringResource(
    when (kind) {
        RuleValueKind.AMOUNT -> R.string.common_amount
        RuleValueKind.DATE -> R.string.common_date
        RuleValueKind.ACCOUNT -> R.string.common_account
        RuleValueKind.CATEGORY -> R.string.common_category
        RuleValueKind.BUDGET -> R.string.common_budget
        RuleValueKind.CURRENCY -> R.string.common_currency
        RuleValueKind.TAG -> R.string.rules_value_label_tag
        RuleValueKind.SUBSCRIPTION -> R.string.rules_value_label_subscription
        RuleValueKind.PIGGY_BANK -> R.string.rules_value_label_piggy_bank
        RuleValueKind.ID -> R.string.rules_value_label_id
        RuleValueKind.TRANSACTION_TYPE -> R.string.rules_value_label_transaction_type
        RuleValueKind.TEXT, RuleValueKind.NONE -> R.string.rules_value_label_text
    },
)

@Composable
private fun valueHint(kind: RuleValueKind, isTrigger: Boolean, optional: Boolean, type: String): String? = when {
    optional -> stringResource(R.string.rules_value_hint_optional_account)
    kind == RuleValueKind.DATE && isTrigger -> stringResource(R.string.rules_value_hint_trigger_date)
    kind == RuleValueKind.DATE -> stringResource(R.string.rules_value_hint_date)
    kind == RuleValueKind.AMOUNT -> stringResource(R.string.rules_value_hint_amount)
    kind == RuleValueKind.ID && type in RuleCatalog.SINGLE_ID_TRIGGERS -> stringResource(R.string.rules_value_hint_id)
    kind == RuleValueKind.ID -> stringResource(R.string.rules_value_hint_id_list)
    kind == RuleValueKind.CURRENCY -> stringResource(R.string.rules_value_hint_currency)
    !isTrigger && kind in setOf(RuleValueKind.BUDGET, RuleValueKind.SUBSCRIPTION, RuleValueKind.PIGGY_BANK) ->
        stringResource(R.string.rules_value_hint_must_exist)
    !isTrigger && (kind == RuleValueKind.CATEGORY || kind == RuleValueKind.TAG) ->
        stringResource(R.string.rules_value_hint_created_if_missing)
    else -> null
}

/** The value input of a row, chosen by [kind]: text with suggestions, decimal keyboard, date picker, type menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuleValueInput(
    row: RuleItemRow,
    kind: RuleValueKind,
    isTrigger: Boolean,
    optional: Boolean,
    error: String?,
    suggestions: List<RuleSuggestion>,
    focusRequester: FocusRequester,
    enabled: Boolean,
    actions: RuleEditorActions,
) {
    if (kind == RuleValueKind.TRANSACTION_TYPE) {
        TransactionTypeInput(row = row, error = error, enabled = enabled, actions = actions)
        return
    }
    var showDatePicker by rememberSaveable(row.key) { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    val expanded = focused && !dismissed && suggestions.isNotEmpty() && enabled
    val currentRow by rememberUpdatedState(row)
    val keyboard = LocalSoftwareKeyboardController.current
    val hint = valueHint(kind, isTrigger, optional, row.type)
    val keyboardOptions = when (kind) {
        RuleValueKind.AMOUNT -> KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done)
        RuleValueKind.ID -> KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done)
        RuleValueKind.CURRENCY -> KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            imeAction = ImeAction.Done,
        )
        RuleValueKind.DATE -> KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done)
        else -> KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done)
    }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { dismissed = !it },
    ) {
        OutlinedTextField(
            value = row.value,
            onValueChange = {
                dismissed = false
                actions.onRowValueChange(row.key, it)
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable, enabled)
                .focusRequester(focusRequester)
                .onFocusChanged { state ->
                    if (state.isFocused != focused) {
                        focused = state.isFocused
                        dismissed = false
                        actions.onRowFocus(currentRow.key, state.isFocused)
                    }
                },
            enabled = enabled,
            label = { Text(if (optional) stringResource(R.string.rules_value_label_optional, valueLabel(kind)) else valueLabel(kind)) },
            trailingIcon = when {
                kind == RuleValueKind.DATE -> {
                    {
                        IconButton(
                            onClick = {
                                keyboard?.hide()
                                showDatePicker = true
                            },
                            enabled = enabled,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CalendarMonth,
                                contentDescription = stringResource(R.string.rules_pick_date),
                            )
                        }
                    }
                }
                row.value.isNotEmpty() && focused -> {
                    {
                        IconButton(onClick = { actions.onRowValueChange(row.key, "") }, enabled = enabled) {
                            Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_clear))
                        }
                    }
                }
                else -> null
            },
            isError = error != null,
            supportingText = (error ?: hint)?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = keyboardOptions,
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { dismissed = true }) {
            suggestions.forEach { suggestion ->
                DropdownMenuItem(
                    text = { Text(text = suggestion.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        dismissed = true
                        actions.onSuggestionPick(row.key, suggestion)
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
    if (showDatePicker) {
        SingleDatePickerDialog(
            initial = RuleValues.parseIsoDate(row.value) ?: LocalDate.now(),
            onDismiss = { showDatePicker = false },
            onConfirm = { date ->
                showDatePicker = false
                actions.onRowValueChange(row.key, date.toString())
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransactionTypeInput(row: RuleItemRow, error: String?, enabled: Boolean, actions: RuleEditorActions) {
    var expanded by remember { mutableStateOf(false) }
    val current = transactionTypeValueLabelRes(row.value)?.let { stringResource(it) } ?: row.value
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = it },
    ) {
        OutlinedTextField(
            value = current,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
            label = { Text(valueLabel(RuleValueKind.TRANSACTION_TYPE)) },
            placeholder = { Text(stringResource(R.string.rules_value_pick_type)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            singleLine = true,
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            RuleCatalog.TRANSACTION_TYPE_VALUES.forEach { value ->
                DropdownMenuItem(
                    text = { Text(transactionTypeValueLabelRes(value)?.let { stringResource(it) } ?: value) },
                    onClick = {
                        expanded = false
                        actions.onRowValueChange(row.key, value)
                    },
                    trailingIcon = if (value == row.value.trim().lowercase()) {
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

/** "Přidat podmínku" / "Přidat akci" under a list. */
@Composable
internal fun AddRowButton(label: String, onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth()) {
        Icon(imageVector = Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

// ---- Picker sheet ----

/** One pickable type of the sheet. */
@androidx.compose.runtime.Immutable
private data class PickerItem(
    val key: String,
    val label: String,
    val category: RuleCategory,
    val hasValue: Boolean,
    val destructive: Boolean,
)

/**
 * Bottom sheet with every condition ([forTriggers]) or action type, grouped by category, with a search field. The
 * sheet animates away before [onPick] is called.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RulePickerSheet(
    forTriggers: Boolean,
    currentType: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }

    val resources = androidx.compose.ui.platform.LocalResources.current
    val allItems = remember(forTriggers, resources) {
        if (forTriggers) {
            RuleCatalog.triggersForPicker.map {
                PickerItem(
                    key = it.key,
                    label = resources.getString(it.labelRes),
                    category = it.category,
                    hasValue = it.kind != RuleValueKind.NONE,
                    destructive = false,
                )
            }
        } else {
            RuleCatalog.actionsForPicker.map {
                PickerItem(
                    key = it.key,
                    label = resources.getString(it.labelRes),
                    category = it.category,
                    hasValue = it.kind != RuleValueKind.NONE,
                    destructive = it.destructive,
                )
            }
        }
    }
    val filtered = remember(allItems, query) {
        val key = query.trim().searchKey()
        if (key.isEmpty()) allItems else allItems.filter { key in it.label.searchKey() || key in it.key }
    }
    val grouped = remember(filtered) { filtered.groupBy { it.category }.toList() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.padding(horizontal = 24.dp)) {
            Text(
                text = stringResource(if (forTriggers) R.string.rules_picker_title_trigger else R.string.rules_picker_title_action),
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.size(16.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.rules_picker_search)) },
                leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_clear))
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { focusManager.clearFocus() }),
            )
        }
        if (grouped.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SearchOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.rules_picker_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
                grouped.forEach { (category, items) ->
                    item(key = "header-${category.name}", contentType = "header") {
                        Row(
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = category.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(category.labelRes),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                    }
                    items(items, key = { it.key }, contentType = { "item" }) { item ->
                        val selected = item.key == currentType
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = item.label,
                                    color = if (item.destructive) MaterialTheme.colorScheme.error else Color.Unspecified,
                                )
                            },
                            supportingContent = if (!item.hasValue) {
                                { Text(stringResource(R.string.rules_picker_no_value)) }
                            } else {
                                null
                            },
                            trailingContent = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = stringResource(R.string.rules_picker_current),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            } else {
                                null
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier
                                .clickable {
                                    scope.launch { sheetState.hide() }.invokeOnCompletion { onPick(item.key) }
                                }
                                .padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Requests focus for [focusRowKey] once its field is attached. */
@Composable
internal fun RuleFocusEffect(focusRowKey: Long?, requesterFor: (Long) -> FocusRequester, onHandled: () -> Unit) {
    val currentOnHandled by rememberUpdatedState(onHandled)
    LaunchedEffect(focusRowKey) {
        val key = focusRowKey ?: return@LaunchedEffect
        try {
            requesterFor(key).requestFocus()
        } catch (_: IllegalStateException) {
            // The field is not attached (yet); the user can tap it.
        }
        currentOnHandled()
    }
}
