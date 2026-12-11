package cz.vymak.lampyris.ui.tags

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TagDraft
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.SingleDatePickerDialog
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/*
 * Creating and editing a tag in a bottom sheet, shared by the tag list and the tag detail. Server rules (v6.7.15):
 * the name ("tag") is required, at most 1024 characters and unique; line breaks in the description are removed;
 * the date must lie between 1970-01-02 and 2038-01-17.
 */

/** Longest tag name the server accepts. */
internal const val MAX_TAG_NAME_LENGTH = 1024

/** Longest description the server accepts. */
internal const val MAX_TAG_DESCRIPTION_LENGTH = 32768

/** First and last date the server accepts (its rule is after:1970-01-02, before:2038-01-17). */
internal val MIN_TAG_DATE: LocalDate = LocalDate.of(1970, 1, 3)
internal val MAX_TAG_DATE: LocalDate = LocalDate.of(2038, 1, 16)

/** Fields of the tag editor (for local and server errors). */
enum class TagField { NAME, DESCRIPTION, DATE }

/** Local input errors of the tag editor. */
enum class TagInputError { NAME_EMPTY, NAME_TOO_LONG, DESCRIPTION_TOO_LONG, DATE_OUT_OF_RANGE }

/** What the user typed into the tag editor. */
@Immutable
data class TagInput(val name: String, val description: String, val date: LocalDate?)

/** Checks [input] before it is sent; empty map = valid. */
fun validateTagInput(input: TagInput): Map<TagField, TagInputError> = buildMap {
    val name = input.name.trim()
    when {
        name.isEmpty() -> put(TagField.NAME, TagInputError.NAME_EMPTY)
        name.length > MAX_TAG_NAME_LENGTH -> put(TagField.NAME, TagInputError.NAME_TOO_LONG)
    }
    if (input.description.trim().length > MAX_TAG_DESCRIPTION_LENGTH) {
        put(TagField.DESCRIPTION, TagInputError.DESCRIPTION_TOO_LONG)
    }
    val date = input.date
    if (date != null && (date < MIN_TAG_DATE || date > MAX_TAG_DATE)) put(TagField.DATE, TagInputError.DATE_OUT_OF_RANGE)
}

/**
 * The draft sent to the server. A new tag sends no empty description; an edited one sends "" to clear it (the
 * server clears the description for "" or null, and a missing key would keep the old one).
 */
internal fun TagInput.toDraft(isNew: Boolean): TagDraft {
    val text = description.replace('\n', ' ').trim()
    return TagDraft(
        name = name.trim(),
        description = if (isNew) text.ifEmpty { null } else text,
        date = date,
    )
}

/** The editor field a server validation key belongs to, or null. */
internal fun tagFieldForKey(key: String): TagField? = when (key.substringBefore('.')) {
    "tag", "name" -> TagField.NAME
    "description" -> TagField.DESCRIPTION
    "date" -> TagField.DATE
    else -> null
}

/**
 * The open tag editor. [tag] null = a new tag. [session] changes every time the editor opens, so the form starts
 * from [tag]. [fieldErrors] are the server's messages per field (cleared when the field is edited), [failure] any
 * other error of the last save. When [completed] turns true the sheet animates away.
 */
@Immutable
data class TagEditorState(
    val tag: Tag?,
    val session: Int,
    val saving: Boolean = false,
    val fieldErrors: Map<TagField, String> = emptyMap(),
    val failure: Throwable? = null,
    val completed: Boolean = false,
) {
    val isNew: Boolean get() = tag == null
}

/** Runs the tag editor sheet of one screen; [onSaved] gets the stored tag and whether it was created. */
internal class TagEditorController(
    private val management: ManagementRepository,
    private val scope: CoroutineScope,
    private val onSaved: (tag: Tag, created: Boolean) -> Unit,
) {
    private val _state = MutableStateFlow<TagEditorState?>(null)
    val state: StateFlow<TagEditorState?> = _state.asStateFlow()

    private var session = 0
    private var job: Job? = null

    fun open(tag: Tag?) {
        if (_state.value?.saving == true) return
        session++
        _state.value = TagEditorState(tag = tag, session = session)
    }

    /** Called by the sheet once it is hidden. Ignored while saving (the sheet cannot be closed then). */
    fun dismiss() {
        if (_state.value?.saving == true) return
        _state.value = null
    }

    fun onFieldEdited(field: TagField) = _state.update { state ->
        if (state == null || (field !in state.fieldErrors && state.failure == null)) state
        else state.copy(fieldErrors = state.fieldErrors - field, failure = null)
    }

    fun save(input: TagInput) {
        val current = _state.value ?: return
        if (current.saving || current.completed) return
        if (validateTagInput(input).isNotEmpty()) return
        val draft = input.toDraft(isNew = current.isNew)
        _state.value = current.copy(saving = true, fieldErrors = emptyMap(), failure = null)
        job?.cancel()
        job = scope.launch {
            try {
                val tag = current.tag
                val saved = if (tag == null) management.createTag(draft) else management.updateTag(tag.id, draft)
                _state.update { it?.copy(saving = false, completed = true) }
                onSaved(saved, tag == null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.Validation) {
                val fieldErrors = buildMap {
                    e.fieldErrors.forEach { (key, messages) ->
                        val field = tagFieldForKey(key) ?: return@forEach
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
 * Bottom sheet that creates or edits a tag (name, description, optional date). Unsaved changes are confirmed before
 * the sheet closes (swipe, back, scrim or Zrušit); while saving it cannot be closed. Calls [onDismiss] once hidden.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TagEditorSheet(
    state: TagEditorState,
    onSave: (TagInput) -> Unit,
    onFieldEdited: (TagField) -> Unit,
    onDismiss: () -> Unit,
) {
    key(state.session) {
        val initial = remember(state.session) {
            TagInput(name = state.tag?.name.orEmpty(), description = state.tag?.description.orEmpty(), date = state.tag?.date)
        }
        var name by rememberSaveable(state.session) { mutableStateOf(initial.name) }
        var description by rememberSaveable(state.session) { mutableStateOf(initial.description) }
        var dateEpochDay by rememberSaveable(state.session) { mutableStateOf(initial.date?.toEpochDay()) }
        val input = TagInput(name, description, dateEpochDay?.let(LocalDate::ofEpochDay))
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
            TagEditorForm(
                state = state,
                name = name,
                description = description,
                date = input.date,
                onNameChange = {
                    name = it
                    onFieldEdited(TagField.NAME)
                },
                onDescriptionChange = {
                    // The server removes line breaks from descriptions; keep what the user sees equal to what is stored.
                    description = it.replace('\n', ' ')
                    onFieldEdited(TagField.DESCRIPTION)
                },
                onDateChange = {
                    dateEpochDay = it?.toEpochDay()
                    onFieldEdited(TagField.DATE)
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
                title = stringResource(R.string.tags_discard_title),
                text = stringResource(R.string.tags_discard_text),
                confirmLabel = stringResource(R.string.tags_discard_confirm),
                dismissLabel = stringResource(R.string.tags_keep_editing),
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

/** The form inside [TagEditorSheet], stateless. */
@Composable
internal fun TagEditorForm(
    state: TagEditorState,
    name: String,
    description: String,
    date: LocalDate?,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onDateChange: (LocalDate?) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    autoFocusName: Boolean = false,
) {
    var attempted by rememberSaveable(state.session) { mutableStateOf(false) }
    var showDatePicker by rememberSaveable(state.session) { mutableStateOf(false) }
    val input = TagInput(name, description, date)
    val localErrors = validateTagInput(input)
    val enabled = !state.saving && !state.completed

    fun errorFor(field: TagField): String? = state.fieldErrors[field]
    val nameLocal = localErrors[TagField.NAME]?.takeIf { attempted || it != TagInputError.NAME_EMPTY }
    val nameError = errorFor(TagField.NAME) ?: nameLocal?.let { tagInputErrorText(it) }
    val descriptionError = errorFor(TagField.DESCRIPTION) ?: localErrors[TagField.DESCRIPTION]?.let { tagInputErrorText(it) }
    val dateError = errorFor(TagField.DATE) ?: localErrors[TagField.DATE]?.let { tagInputErrorText(it) }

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
                icon = Icons.Rounded.Sell,
                contentDescription = null,
                size = 48.dp,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(if (state.isNew) R.string.tags_editor_new_title else R.string.tags_editor_edit_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = state.tag?.name ?: stringResource(R.string.tags_editor_new_subtitle),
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
            leadingIcon = { Icon(Icons.Rounded.Sell, contentDescription = null) },
            isError = nameError != null,
            supportingText = nameError?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = description,
            onValueChange = onDescriptionChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(stringResource(R.string.tags_field_description)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Notes, contentDescription = null) },
            isError = descriptionError != null,
            supportingText = descriptionError?.let { { Text(it) } },
            minLines = 2,
            maxLines = 5,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        )
        Spacer(Modifier.height(8.dp))
        TagDateField(
            date = date,
            enabled = enabled,
            error = dateError,
            onPick = { showDatePicker = true },
            onClear = { onDateChange(null) },
        )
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

    if (showDatePicker) {
        SingleDatePickerDialog(
            initial = date ?: LocalDate.now(),
            onDismiss = { showDatePicker = false },
            onConfirm = {
                showDatePicker = false
                onDateChange(it)
            },
        )
    }
}

/**
 * Read-only date field that looks like the other outlined fields: tapping it opens the date picker, the X removes the
 * date. Like the transaction editor's pickers it is one button for screen readers (label, value and hint), skipped by
 * the keyboard's "Next", with a separate "Odebrat datum" button.
 */
@Composable
private fun TagDateField(
    date: LocalDate?,
    enabled: Boolean,
    error: String?,
    onPick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.tags_field_date)
    val value = date?.let { formatDate(it) }.orEmpty()
    val bottomText = error ?: stringResource(R.string.tags_field_date_hint)
    val description = listOfNotNull(label, value.ifEmpty { null }, bottomText).joinToString(", ")
    val keyboard = LocalSoftwareKeyboardController.current
    val currentOnPick by rememberUpdatedState(onPick)
    val showClear = date != null && enabled
    Column(modifier = modifier.fillMaxWidth()) {
        Box {
            OutlinedTextField(
                value = value,
                onValueChange = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .focusProperties { canFocus = false }
                    .clearAndSetSemantics { },
                enabled = enabled,
                readOnly = true,
                label = { Text(label) },
                leadingIcon = { Icon(Icons.Rounded.Event, contentDescription = null) },
                // Keeps the room for the clear button, which sits above the field (outside its cleared semantics).
                trailingIcon = if (showClear) {
                    { Spacer(Modifier.size(48.dp)) }
                } else {
                    null
                },
                isError = error != null,
                singleLine = true,
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(top = 8.dp, end = if (showClear) 48.dp else 0.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .then(
                        if (enabled) {
                            Modifier.clickable(onClickLabel = label, role = Role.Button) {
                                keyboard?.hide()
                                currentOnPick()
                            }
                        } else {
                            Modifier
                        },
                    )
                    .semantics { contentDescription = description },
            )
            if (showClear) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(top = 8.dp, end = 4.dp),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.tags_field_date_clear))
                }
            }
        }
        Text(
            text = bottomText,
            style = MaterialTheme.typography.bodySmall,
            color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 4.dp)
                .clearAndSetSemantics { },
        )
    }
}

@Composable
private fun tagInputErrorText(error: TagInputError): String = when (error) {
    TagInputError.NAME_EMPTY -> stringResource(R.string.tags_error_name_empty)
    TagInputError.NAME_TOO_LONG -> stringResource(R.string.tags_error_name_too_long, MAX_TAG_NAME_LENGTH)
    TagInputError.DESCRIPTION_TOO_LONG ->
        stringResource(R.string.tags_error_description_too_long, MAX_TAG_DESCRIPTION_LENGTH)
    TagInputError.DATE_OUT_OF_RANGE ->
        stringResource(R.string.tags_error_date_range, formatDate(MIN_TAG_DATE), formatDate(MAX_TAG_DATE))
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

@Preview(name = "Editor štítku – nový", showBackground = true)
@Composable
private fun TagEditorNewPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        TagEditorForm(
            state = TagEditorState(tag = null, session = 1),
            name = "",
            description = "",
            date = null,
            onNameChange = {},
            onDescriptionChange = {},
            onDateChange = {},
            onSave = {},
            onCancel = {},
        )
    }
}

@Preview(name = "Editor štítku – úprava s chybou, tmavé", showBackground = true)
@Composable
private fun TagEditorEditPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        val tag = Tag(id = "3", name = "Dovolená Itálie", description = "Léto 2026", date = LocalDate.of(2026, 7, 12))
        TagEditorForm(
            state = TagEditorState(
                tag = tag,
                session = 1,
                fieldErrors = mapOf(TagField.NAME to "This name is already in use."),
            ),
            name = tag.name,
            description = tag.description.orEmpty(),
            date = tag.date,
            onNameChange = {},
            onDescriptionChange = {},
            onDateChange = {},
            onSave = {},
            onCancel = {},
        )
    }
}
