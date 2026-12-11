package cz.vymak.lampyris.ui.groups

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.components.errorMessage

/**
 * Dialog to rename an object group. The text starts with the current title (selected); the title is checked locally
 * with [validateGroupTitle] against [otherTitles], then [onSave] is called. The dialog stays open while
 * [GroupRenameState.saving] and shows the server's error when the rename fails; the caller closes it.
 */
@Composable
internal fun GroupRenameDialog(
    state: GroupRenameState,
    otherTitles: Collection<String>,
    onSave: (String) -> Unit,
    onInputChange: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable(state.session, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(state.group.title, selection = TextRange(0, state.group.title.length)))
    }
    var attempted by rememberSaveable(state.session) { mutableStateOf(false) }
    val localError = validateGroupTitle(text.text, otherTitles)
    val localMessage = when (if (attempted || text.text.isNotEmpty()) localError else null) {
        GroupTitleError.EMPTY -> stringResource(R.string.groups_rename_error_empty)
        GroupTitleError.TOO_LONG -> stringResource(R.string.groups_rename_error_too_long, MAX_GROUP_TITLE_LENGTH)
        GroupTitleError.DUPLICATE -> stringResource(R.string.groups_rename_error_duplicate)
        null -> null
    }
    val errorText = state.fieldError ?: localMessage
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(state.session) { runCatching { focusRequester.requestFocus() } }

    val submit = {
        attempted = true
        if (!state.saving && localError == null) onSave(text.text)
    }

    AlertDialog(
        onDismissRequest = { if (!state.saving) onDismiss() },
        icon = { Icon(imageVector = Icons.Rounded.DriveFileRenameOutline, contentDescription = null) },
        title = { Text(stringResource(R.string.groups_rename_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { value ->
                        text = value
                        onInputChange()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    enabled = !state.saving,
                    label = { Text(stringResource(R.string.common_name)) },
                    isError = errorText != null,
                    supportingText = errorText?.let { { Text(it) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                val failure = state.failure
                if (failure != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = errorMessage(failure),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = submit, enabled = !state.saving) {
                if (state.saving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.common_save))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.saving) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
