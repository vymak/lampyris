package cz.vymak.lampyris.ui.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.ui.theme.LampyrisTheme

/** State of the rule group dialog owned by a ViewModel. [group] null = new group. */
@androidx.compose.runtime.Immutable
data class RuleGroupDialogState(
    val group: RuleGroup?,
    val saving: Boolean = false,
    /** Server error on the title (e.g. not unique); cleared when the user edits the title. */
    val error: RuleFieldError? = null,
)

/**
 * Create or edit a rule group: title (unique, max 100 characters), description and the active switch. The dialog
 * validates locally against [existingTitles] (the other groups) and reports the draft with [onSave]; the caller
 * saves it and closes the dialog. While [saving] it cannot be dismissed.
 */
@Composable
fun RuleGroupDialog(
    state: RuleGroupDialogState,
    existingTitles: List<String>,
    onDismiss: () -> Unit,
    onSave: (RuleGroupDraft) -> Unit,
) {
    val group = state.group
    var title by rememberSaveable(group?.id) { mutableStateOf(group?.title.orEmpty()) }
    var description by rememberSaveable(group?.id) { mutableStateOf(group?.description.orEmpty()) }
    var active by rememberSaveable(group?.id) { mutableStateOf(group?.active ?: true) }
    var showLocalError by rememberSaveable(group?.id) { mutableStateOf(false) }
    var serverErrorVisible by rememberSaveable(state.error) { mutableStateOf(true) }

    val trimmed = title.trim()
    // Case-insensitive like the server's comparison on MariaDB; accent differences are left to the server (422).
    val takenKeys = existingTitles.map { it.trim().lowercase() }.toSet()
    val localError = when {
        trimmed.isEmpty() -> R.string.rules_error_title_required
        trimmed.length > RuleCatalog.MAX_TITLE_LENGTH -> R.string.rules_error_title_too_long
        trimmed.lowercase() in takenKeys -> R.string.rules_error_group_title_taken
        else -> null
    }
    val errorText = when {
        showLocalError && localError != null -> stringResource(localError)
        serverErrorVisible -> when (val error = state.error) {
            is RuleFieldError.Local -> stringResource(error.res)
            is RuleFieldError.Server -> error.message
            null -> null
        }
        else -> null
    }

    AlertDialog(
        onDismissRequest = { if (!state.saving) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !state.saving, dismissOnClickOutside = false),
        icon = {
            Icon(
                imageVector = if (group == null) Icons.Rounded.CreateNewFolder else Icons.Rounded.FolderOpen,
                contentDescription = null,
            )
        },
        title = {
            Text(stringResource(if (group == null) R.string.rules_group_dialog_new else R.string.rules_group_dialog_edit))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        serverErrorVisible = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.rules_group_title_label)) },
                    isError = errorText != null,
                    supportingText = errorText?.let { { Text(it) } },
                    singleLine = true,
                    enabled = !state.saving,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next,
                    ),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.rules_group_description_label)) },
                    minLines = 2,
                    maxLines = 5,
                    enabled = !state.saving,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .toggleable(
                            value = active,
                            enabled = !state.saving,
                            role = Role.Switch,
                            onValueChange = { active = it },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.rules_group_active_label),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = stringResource(R.string.rules_group_active_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = active, onCheckedChange = null, enabled = !state.saving)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !state.saving,
                onClick = {
                    showLocalError = true
                    if (localError == null) {
                        onSave(
                            RuleGroupDraft(
                                title = trimmed,
                                // Editing sends "" to clear the description; a new group simply has none.
                                description = description.trim().let { if (group == null) it.ifEmpty { null } else it },
                                active = active,
                            ),
                        )
                    }
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(if (group == null) R.string.common_create else R.string.common_save),
                        modifier = Modifier.alpha(if (state.saving) 0f else 1f),
                    )
                    if (state.saving) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.saving) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Preview(name = "Nová skupina pravidel")
@Composable
private fun RuleGroupDialogPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        RuleGroupDialog(
            state = RuleGroupDialogState(
                group = RuleGroup(id = "1", title = "Nákupy", description = "Obchody a e-shopy", order = 1, active = true),
            ),
            existingTitles = listOf("Bydlení"),
            onDismiss = {},
            onSave = {},
        )
    }
}
