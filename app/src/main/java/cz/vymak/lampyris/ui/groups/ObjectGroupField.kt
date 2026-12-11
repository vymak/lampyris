package cz.vymak.lampyris.ui.groups

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.ObjectGroup
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlin.coroutines.cancellation.CancellationException

/** Longest group title the app sends (the server allows more, but its column is 255 characters wide). */
internal const val MAX_GROUP_TITLE_LENGTH = 255

/**
 * Shared field for every editor that can put an object (account, category, piggy bank, subscription) into an object
 * group ("Skupina"): free text with a dropdown of the existing groups, filtered as the user types, and a clear button.
 *
 * Firefly III has no "create group" call: saving the object with a title that matches no group creates that group.
 * The field says so in its supporting text. [value] is the group title; an empty value means "no group". The editor
 * decides what to send (usually: the trimmed value when it differs from the stored title, "" to remove the group).
 *
 * The groups are loaded once per field from `LocalAppContainer.current.management`; when that fails the field still
 * works as plain text. In previews (inspection mode) no repository is needed.
 */
@Composable
fun ObjectGroupField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val groups = if (LocalInspectionMode.current) emptyList() else rememberObjectGroups()
    ObjectGroupFieldContent(
        value = value,
        onValueChange = onValueChange,
        groups = groups,
        modifier = modifier,
        enabled = enabled,
    )
}

/** The user's object groups, or null while they load or when loading failed (then nothing is known about them). */
@Composable
private fun rememberObjectGroups(): List<ObjectGroup>? {
    val management = LocalAppContainer.current.management
    val groups by produceState<List<ObjectGroup>?>(initialValue = null, management) {
        value = try {
            management.objectGroups()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
    return groups
}

/**
 * Stateless [ObjectGroupField]. [groups] null = unknown (loading or failed): no suggestions and no "new group" hint.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ObjectGroupFieldContent(
    value: String,
    onValueChange: (String) -> Unit,
    groups: List<ObjectGroup>?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val query = value.trim()
    val suggestions = remember(groups, query) { groupSuggestions(groups.orEmpty(), query) }
    val exactMatch = groups?.any { it.title == query } == true
    val isNewGroup = groups != null && query.isNotEmpty() && !exactMatch

    var focused by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    // Nothing to offer when the only suggestion is the group that is already typed in.
    val onlyExact = suggestions.size == 1 && suggestions.first().title == query
    val expanded = enabled && focused && !dismissed && suggestions.isNotEmpty() && !onlyExact

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { open ->
            if (!enabled) return@ExposedDropdownMenuBox
            dismissed = !open
            if (open && !focused) runCatching { focusRequester.requestFocus() }
        },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = { text ->
                dismissed = false
                onValueChange(text.take(MAX_GROUP_TITLE_LENGTH))
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable, enabled)
                .focusRequester(focusRequester)
                .onFocusChanged { state ->
                    if (state.isFocused != focused) {
                        focused = state.isFocused
                        dismissed = false
                    }
                },
            enabled = enabled,
            label = { Text(stringResource(R.string.groups_field_label)) },
            leadingIcon = { Icon(imageVector = Icons.Rounded.Workspaces, contentDescription = null) },
            trailingIcon = when {
                value.isNotEmpty() && enabled -> {
                    {
                        IconButton(onClick = {
                            dismissed = false
                            onValueChange("")
                        }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.groups_field_clear),
                            )
                        }
                    }
                }
                !groups.isNullOrEmpty() -> {
                    {
                        ExposedDropdownMenuDefaults.TrailingIcon(
                            expanded = expanded,
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.SecondaryEditable, enabled),
                        )
                    }
                }
                else -> null
            },
            supportingText = if (isNewGroup) {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.AddCircleOutline,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.groups_field_new_group))
                    }
                }
            } else {
                null
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Next,
            ),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { dismissed = true },
        ) {
            suggestions.forEach { group ->
                val selected = group.title == query
                DropdownMenuItem(
                    text = {
                        Text(
                            text = group.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (selected) FontWeight.SemiBold else null,
                        )
                    },
                    onClick = {
                        dismissed = true
                        onValueChange(group.title)
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (selected) Icons.Rounded.Check else Icons.Rounded.Workspaces,
                            contentDescription = null,
                            tint = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

/**
 * Groups offered for [query]: all of them (in their order) when the query is empty, otherwise those whose title
 * contains it (case-insensitive), titles starting with it first.
 */
internal fun groupSuggestions(groups: List<ObjectGroup>, query: String): List<ObjectGroup> {
    val sorted = groups.sortedWith(compareBy<ObjectGroup> { it.order }.thenBy { it.title })
    if (query.isEmpty()) return sorted
    return sorted
        .filter { it.title.contains(query, ignoreCase = true) }
        .sortedBy { if (it.title.startsWith(query, ignoreCase = true)) 0 else 1 }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

private val previewGroups = listOf(
    ObjectGroup(id = "1", title = "Domácnost", order = 1),
    ObjectGroup(id = "2", title = "Dovolená", order = 2),
    ObjectGroup(id = "3", title = "Podnikání", order = 3),
)

@Preview(name = "Pole skupiny – nová skupina", showBackground = true)
@Composable
private fun ObjectGroupFieldNewPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        ObjectGroupFieldContent(
            value = "Auto",
            onValueChange = {},
            groups = previewGroups,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(name = "Pole skupiny – prázdné", showBackground = true)
@Composable
private fun ObjectGroupFieldEmptyPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        ObjectGroupFieldContent(
            value = "",
            onValueChange = {},
            groups = previewGroups,
            modifier = Modifier.padding(16.dp),
        )
    }
}
