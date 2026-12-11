package cz.vymak.lampyris.ui.categories

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.groups.MAX_GROUP_TITLE_LENGTH
import cz.vymak.lampyris.ui.groups.ObjectGroupField
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/*
 * Creating and editing a category in a bottom sheet (name, notes, object group), shared by the category overview and
 * the category detail. Server rules (v6.7.15): the name is required, 1–100 characters and unique; notes keep their
 * line breaks; a new group title creates the group, "" removes the category from its group.
 */

/** Longest category name the server accepts. */
internal const val MAX_CATEGORY_NAME_LENGTH = 100

/** Longest notes the server accepts. */
internal const val MAX_CATEGORY_NOTES_LENGTH = 65535

/** Fields of the category editor (for local and server errors). */
enum class CategoryField { NAME, NOTES, GROUP }

/** Local input errors of the category editor. */
enum class CategoryInputError { NAME_EMPTY, NAME_TOO_LONG, NOTES_TOO_LONG, GROUP_TOO_LONG }

/** What the user typed into the category editor. */
@Immutable
data class CategoryInput(val name: String, val notes: String, val groupTitle: String)

/** Checks [input] before it is sent; empty map = valid. */
fun validateCategoryInput(input: CategoryInput): Map<CategoryField, CategoryInputError> = buildMap {
    val name = input.name.trim()
    when {
        name.isEmpty() -> put(CategoryField.NAME, CategoryInputError.NAME_EMPTY)
        name.length > MAX_CATEGORY_NAME_LENGTH -> put(CategoryField.NAME, CategoryInputError.NAME_TOO_LONG)
    }
    if (input.notes.trim().length > MAX_CATEGORY_NOTES_LENGTH) put(CategoryField.NOTES, CategoryInputError.NOTES_TOO_LONG)
    if (input.groupTitle.trim().length > MAX_GROUP_TITLE_LENGTH) put(CategoryField.GROUP, CategoryInputError.GROUP_TOO_LONG)
}

/**
 * The draft sent to the server for [input]; [original] is the edited category (null = new).
 *
 * - Notes: a new category sends no empty notes; an edited one always sends its notes, "" clears them.
 * - Group: a new category sends the title or nothing; an edited one sends the title only when it changed
 *   (null = unchanged, so a category whose group the app does not know is never detached by accident) and "" to
 *   remove the group.
 */
internal fun CategoryInput.toDraft(original: Category?): CategoryDraft {
    val trimmedNotes = notes.trim()
    val trimmedGroup = groupTitle.trim()
    return if (original == null) {
        CategoryDraft(
            name = name.trim(),
            notes = trimmedNotes.ifEmpty { null },
            groupTitle = trimmedGroup.ifEmpty { null },
        )
    } else {
        CategoryDraft(
            name = name.trim(),
            notes = trimmedNotes,
            groupTitle = if (trimmedGroup == original.groupTitle.orEmpty().trim()) null else trimmedGroup,
        )
    }
}

/** The editor field a server validation key belongs to, or null. */
internal fun categoryFieldForKey(key: String): CategoryField? = when (key.substringBefore('.')) {
    "name" -> CategoryField.NAME
    "notes" -> CategoryField.NOTES
    "object_group_title", "object_group_id" -> CategoryField.GROUP
    else -> null
}

/**
 * The open category editor. [category] null = a new category. [session] changes every time the editor opens, so the
 * form starts from [category]. [fieldErrors] are the server's messages per field, [failure] any other error of the
 * last save. When [completed] turns true the sheet animates away.
 */
@Immutable
data class CategoryEditorState(
    val category: Category?,
    val session: Int,
    val saving: Boolean = false,
    val fieldErrors: Map<CategoryField, String> = emptyMap(),
    val failure: Throwable? = null,
    val completed: Boolean = false,
) {
    val isNew: Boolean get() = category == null
}

/** Runs the category editor sheet of one screen; [onSaved] gets the stored category and whether it was created. */
internal class CategoryEditorController(
    private val management: ManagementRepository,
    private val scope: CoroutineScope,
    private val onSaved: (category: Category, created: Boolean) -> Unit,
) {
    private val _state = MutableStateFlow<CategoryEditorState?>(null)
    val state: StateFlow<CategoryEditorState?> = _state.asStateFlow()

    private var session = 0
    private var job: Job? = null

    fun open(category: Category?) {
        if (_state.value?.saving == true) return
        session++
        _state.value = CategoryEditorState(category = category, session = session)
    }

    /** Called by the sheet once it is hidden. Ignored while saving (the sheet cannot be closed then). */
    fun dismiss() {
        if (_state.value?.saving == true) return
        _state.value = null
    }

    fun onFieldEdited(field: CategoryField) = _state.update { state ->
        if (state == null || (field !in state.fieldErrors && state.failure == null)) state
        else state.copy(fieldErrors = state.fieldErrors - field, failure = null)
    }

    fun save(input: CategoryInput) {
        val current = _state.value ?: return
        if (current.saving || current.completed) return
        if (validateCategoryInput(input).isNotEmpty()) return
        val original = current.category
        val draft = input.toDraft(original)
        _state.value = current.copy(saving = true, fieldErrors = emptyMap(), failure = null)
        job?.cancel()
        job = scope.launch {
            try {
                val saved = if (original == null) {
                    management.createCategory(draft)
                } else {
                    management.updateCategory(original.id, draft)
                }
                _state.update { it?.copy(saving = false, completed = true) }
                onSaved(saved, original == null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.Validation) {
                val fieldErrors = buildMap {
                    e.fieldErrors.forEach { (key, messages) ->
                        val field = categoryFieldForKey(key) ?: return@forEach
                        val message = messages.firstOrNull { it.isNotBlank() } ?: return@forEach
                        putIfAbsent(field, message)
                    }
                }
                _state.update { state ->
                    state?.copy(saving = false, fieldErrors = fieldErrors, failure = if (fieldErrors.isEmpty()) e else null)
                }
            } catch (e: Exception) {
                _state.update { it?.copy(saving = false, failure = e) }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Sheet

/**
 * Bottom sheet that creates or edits a category. Unsaved changes are confirmed before the sheet closes (swipe, back,
 * scrim or Zrušit); while saving it cannot be closed. Calls [onDismiss] once hidden.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategoryEditorSheet(
    state: CategoryEditorState,
    onSave: (CategoryInput) -> Unit,
    onFieldEdited: (CategoryField) -> Unit,
    onDismiss: () -> Unit,
) {
    key(state.session) {
        val initial = remember(state.session) {
            CategoryInput(
                name = state.category?.name.orEmpty(),
                notes = state.category?.notes.orEmpty(),
                groupTitle = state.category?.groupTitle.orEmpty(),
            )
        }
        var name by rememberSaveable(state.session) { mutableStateOf(initial.name) }
        var notes by rememberSaveable(state.session) { mutableStateOf(initial.notes) }
        var group by rememberSaveable(state.session) { mutableStateOf(initial.groupTitle) }
        val input = CategoryInput(name, notes, group)
        val dirty = input != initial

        var showDiscard by rememberSaveable(state.session) { mutableStateOf(false) }
        // Read directly (not through rememberUpdatedState): it is set right before hide() in the same frame.
        val allowHide = remember(state.session) { mutableStateOf(false) }
        val dirtyState = rememberUpdatedState(dirty)
        val savingState = rememberUpdatedState(state.saving)
        val sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { target ->
                when {
                    target != SheetValue.Hidden || allowHide.value -> true
                    savingState.value -> false
                    dirtyState.value -> {
                        showDiscard = true
                        false
                    }
                    else -> true
                }
            },
        )
        val scope = rememberCoroutineScope()
        val currentOnDismiss by rememberUpdatedState(onDismiss)
        val close: () -> Unit = {
            allowHide.value = true
            scope.launch { sheetState.hide() }.invokeOnCompletion { currentOnDismiss() }
        }

        LaunchedEffect(state.completed) {
            if (state.completed) {
                allowHide.value = true
                sheetState.hide()
                currentOnDismiss()
            }
        }

        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            sheetGesturesEnabled = !state.saving,
        ) {
            CategoryEditorForm(
                state = state,
                name = name,
                notes = notes,
                groupTitle = group,
                onNameChange = {
                    name = it
                    onFieldEdited(CategoryField.NAME)
                },
                onNotesChange = {
                    notes = it
                    onFieldEdited(CategoryField.NOTES)
                },
                onGroupChange = {
                    group = it
                    onFieldEdited(CategoryField.GROUP)
                },
                onSave = { onSave(input) },
                onCancel = {
                    when {
                        state.saving -> Unit
                        dirty -> showDiscard = true
                        else -> close()
                    }
                },
                autoFocusName = state.isNew,
            )
        }

        if (showDiscard) {
            ConfirmDialog(
                title = stringResource(R.string.categories_discard_title),
                text = stringResource(R.string.categories_discard_text),
                confirmLabel = stringResource(R.string.categories_discard_confirm),
                dismissLabel = stringResource(R.string.categories_keep_editing),
                destructive = true,
                onConfirm = {
                    showDiscard = false
                    close()
                },
                onDismiss = { showDiscard = false },
            )
        }
    }
}

/** The form inside [CategoryEditorSheet], stateless. */
@Composable
internal fun CategoryEditorForm(
    state: CategoryEditorState,
    name: String,
    notes: String,
    groupTitle: String,
    onNameChange: (String) -> Unit,
    onNotesChange: (String) -> Unit,
    onGroupChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    autoFocusName: Boolean = false,
) {
    var attempted by rememberSaveable(state.session) { mutableStateOf(false) }
    val input = CategoryInput(name, notes, groupTitle)
    val localErrors = validateCategoryInput(input)
    val enabled = !state.saving && !state.completed

    val nameLocal = localErrors[CategoryField.NAME]?.takeIf { attempted || it != CategoryInputError.NAME_EMPTY }
    val nameError = state.fieldErrors[CategoryField.NAME] ?: nameLocal?.let { categoryInputErrorText(it) }
    val notesError = state.fieldErrors[CategoryField.NOTES]
        ?: localErrors[CategoryField.NOTES]?.let { categoryInputErrorText(it) }
    val groupError = state.fieldErrors[CategoryField.GROUP]
        ?: localErrors[CategoryField.GROUP]?.let { categoryInputErrorText(it) }

    val focusRequester = remember { FocusRequester() }
    if (autoFocusName) {
        LaunchedEffect(state.session) { runCatching { focusRequester.requestFocus() } }
    }
    val submit = {
        attempted = true
        if (enabled && localErrors.isEmpty()) onSave()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
            .animateContentSize(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleIcon(
                icon = Icons.Rounded.Category,
                contentDescription = null,
                size = 48.dp,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (state.isNew) R.string.categories_editor_new_title else R.string.categories_editor_edit_title,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = state.category?.name ?: stringResource(R.string.categories_editor_new_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        state.failure?.let { failure ->
            InfoBanner(text = errorMessage(failure), tone = BannerTone.Error)
            Spacer(Modifier.height(16.dp))
        }
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            enabled = enabled,
            label = { Text(stringResource(R.string.common_name)) },
            leadingIcon = { Icon(Icons.Rounded.Category, contentDescription = null) },
            isError = nameError != null,
            supportingText = nameError?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = notes,
            onValueChange = onNotesChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(stringResource(R.string.categories_field_notes)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Notes, contentDescription = null) },
            isError = notesError != null,
            supportingText = notesError?.let { { Text(it) } },
            minLines = 3,
            maxLines = 8,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        Spacer(Modifier.height(8.dp))
        ObjectGroupField(value = groupTitle, onValueChange = onGroupChange, enabled = enabled)
        if (groupError != null) {
            Text(
                text = groupError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel, enabled = enabled) {
                Text(stringResource(R.string.common_cancel))
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = submit, enabled = enabled) {
                if (state.saving || state.completed) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(if (state.isNew) R.string.common_create else R.string.common_save))
            }
        }
    }
}

@Composable
private fun categoryInputErrorText(error: CategoryInputError): String = when (error) {
    CategoryInputError.NAME_EMPTY -> stringResource(R.string.categories_error_name_empty)
    CategoryInputError.NAME_TOO_LONG -> stringResource(R.string.categories_error_name_too_long, MAX_CATEGORY_NAME_LENGTH)
    CategoryInputError.NOTES_TOO_LONG -> stringResource(R.string.categories_error_notes_too_long, MAX_CATEGORY_NOTES_LENGTH)
    CategoryInputError.GROUP_TOO_LONG -> stringResource(R.string.categories_error_group_too_long, MAX_GROUP_TITLE_LENGTH)
}

/** Confirmation of deleting the category [name]: says that its transactions stay, only without a category. */
@Composable
internal fun DeleteCategoryDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.categories_delete_title),
        text = stringResource(R.string.categories_delete_text, name),
        confirmLabel = stringResource(R.string.common_delete),
        destructive = true,
        icon = Icons.Rounded.DeleteOutline,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

@Preview(name = "Editor kategorie – nová", showBackground = true)
@Composable
private fun CategoryEditorNewPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        CategoryEditorForm(
            state = CategoryEditorState(category = null, session = 1),
            name = "",
            notes = "",
            groupTitle = "",
            onNameChange = {},
            onNotesChange = {},
            onGroupChange = {},
            onSave = {},
            onCancel = {},
        )
    }
}

@Preview(name = "Editor kategorie – úprava, tmavé", showBackground = true)
@Composable
private fun CategoryEditorEditPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        val category = Category(
            id = "1", name = "Potraviny", spent = emptyList(), earned = emptyList(),
            notes = "Nákupy v supermarketu\na na trhu", groupTitle = "Domácnost",
        )
        CategoryEditorForm(
            state = CategoryEditorState(
                category = category,
                session = 1,
                fieldErrors = mapOf(CategoryField.NAME to "This name is already in use."),
            ),
            name = category.name,
            notes = category.notes.orEmpty(),
            groupTitle = category.groupTitle.orEmpty(),
            onNameChange = {},
            onNotesChange = {},
            onGroupChange = {},
            onSave = {},
            onCancel = {},
        )
    }
}
