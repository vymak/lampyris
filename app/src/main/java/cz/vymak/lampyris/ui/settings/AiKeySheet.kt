package cz.vymak.lampyris.ui.settings

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.AiModel
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Bottom sheet of the AI setup: enter and verify a key, then pick a model and save it (the repository runs a smoke
 * test first), or only pick another model for the saved key. It cannot be dismissed while saving; after a successful
 * save it animates away and calls [AiSettingsActions.onCloseSheet].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiKeySheet(
    sheet: AiSheetState,
    currentModelId: String?,
    actions: AiSettingsActions,
    onOpenInBrowser: (url: String) -> Unit,
) {
    val savingState = rememberUpdatedState(sheet.saving)
    // Set right before a programmatic hide (after saving), read directly in confirmValueChange.
    val allowHide = remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        // While the save runs, the sheet stays: leaving would hide whether the key was stored.
        confirmValueChange = { target -> target != SheetValue.Hidden || allowHide.value || !savingState.value },
    )
    val scope = rememberCoroutineScope()
    val currentActions by rememberUpdatedState(actions)
    val close: () -> Unit = {
        if (!sheet.saving) {
            allowHide.value = true
            scope.launch { sheetState.hide() }.invokeOnCompletion { currentActions.onCloseSheet() }
        }
    }
    LaunchedEffect(sheet.session, sheet.completed) {
        if (sheet.completed) {
            allowHide.value = true
            sheetState.hide()
            currentActions.onCloseSheet()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { currentActions.onCloseSheet() },
        sheetState = sheetState,
        sheetGesturesEnabled = !sheet.saving,
    ) {
        AiKeySheetContent(
            sheet = sheet,
            currentModelId = currentModelId,
            actions = actions,
            onCancel = close,
            onOpenInBrowser = onOpenInBrowser,
        )
    }
}

/** Stateless content of [AiKeySheet] (previewable). */
@Composable
internal fun AiKeySheetContent(
    sheet: AiSheetState,
    currentModelId: String?,
    actions: AiSettingsActions,
    onCancel: () -> Unit,
    onOpenInBrowser: (url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
            .animateContentSize(),
    ) {
        SheetHeader(sheet)
        Spacer(Modifier.height(20.dp))
        when (sheet.step) {
            AiSheetStep.KEY -> KeyStep(
                sheet = sheet,
                actions = actions,
                onCancel = onCancel,
                onOpenInBrowser = onOpenInBrowser,
            )
            AiSheetStep.MODEL -> ModelStep(
                sheet = sheet,
                currentModelId = currentModelId,
                actions = actions,
                onCancel = onCancel,
            )
        }
    }
}

@Composable
private fun SheetHeader(sheet: AiSheetState) {
    val title = when (sheet.mode) {
        AiSheetMode.ADD_KEY -> R.string.ai_sheet_add_title
        AiSheetMode.CHANGE_KEY -> R.string.ai_sheet_change_key_title
        AiSheetMode.CHANGE_MODEL -> R.string.ai_sheet_change_model_title
    }
    val subtitle = when {
        sheet.mode == AiSheetMode.CHANGE_MODEL -> R.string.ai_sheet_model_subtitle
        sheet.step == AiSheetStep.KEY -> R.string.ai_sheet_step_key
        else -> R.string.ai_sheet_step_model
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircleIcon(
            icon = if (sheet.step == AiSheetStep.KEY) Icons.Rounded.Key else Icons.Rounded.AutoAwesome,
            contentDescription = null,
            size = 48.dp,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ColumnScope.KeyStep(
    sheet: AiSheetState,
    actions: AiSettingsActions,
    onCancel: () -> Unit,
    onOpenInBrowser: (url: String) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keyVisible by rememberSaveable(sheet.session) { mutableStateOf(false) }
    val enabled = !sheet.busy

    val pasteFromClipboard: () -> Unit = {
        scope.launch {
            val text = try {
                val clipData = clipboard.getClipEntry()?.clipData
                if (clipData != null && clipData.itemCount > 0) clipData.getItemAt(0).coerceToText(context)?.toString() else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            actions.onKeyPasted(text)
        }
    }
    val verify: () -> Unit = {
        keyboard?.hide()
        actions.onVerifyKey()
    }

    Text(
        text = stringResource(R.string.ai_key_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(
        onClick = { onOpenInBrowser(AI_STUDIO_KEY_URL) },
        contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
    ) {
        Text(stringResource(R.string.ai_open_studio_button))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
            contentDescription = stringResource(R.string.ai_open_studio),
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
    }
    Spacer(Modifier.height(8.dp))

    val keyError = (sheet.keyMessage != null && sheet.keyMessage != AiKeyFieldMessage.CLIPBOARD_EMPTY) ||
        isAiKeyProblem(sheet.error)
    OutlinedTextField(
        value = sheet.key,
        onValueChange = actions.onKeyChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(stringResource(R.string.ai_key_label)) },
        leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null) },
        trailingIcon = {
            if (sheet.key.isEmpty()) {
                TextButton(
                    onClick = pasteFromClipboard,
                    enabled = enabled,
                    modifier = Modifier.padding(end = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.ai_paste))
                }
            } else {
                Row {
                    IconButton(onClick = pasteFromClipboard, enabled = enabled) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = stringResource(R.string.ai_paste_description),
                        )
                    }
                    IconButton(onClick = { keyVisible = !keyVisible }) {
                        Icon(
                            imageVector = if (keyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = stringResource(if (keyVisible) R.string.ai_key_hide else R.string.ai_key_show),
                        )
                    }
                }
            }
        },
        supportingText = { Text(keyFieldText(sheet.keyMessage)) },
        isError = keyError,
        singleLine = true,
        visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { verify() }),
    )

    sheet.error?.let { error ->
        Spacer(Modifier.height(8.dp))
        ErrorBanner(error)
    }

    Spacer(Modifier.height(16.dp))
    SheetButtons(
        dismissLabel = stringResource(R.string.common_cancel),
        onDismiss = onCancel,
        dismissEnabled = !sheet.saving,
        confirmLabel = stringResource(if (sheet.verifying) R.string.ai_verifying else R.string.ai_verify),
        onConfirm = verify,
        confirmEnabled = enabled,
        progress = sheet.verifying,
    )
}

@Composable
private fun keyFieldText(message: AiKeyFieldMessage?): String = stringResource(
    when (message) {
        null -> R.string.ai_key_supporting
        AiKeyFieldMessage.EMPTY -> R.string.ai_key_error_empty
        AiKeyFieldMessage.INVALID_CHARACTERS -> R.string.ai_key_error_characters
        AiKeyFieldMessage.TOO_LONG -> R.string.ai_key_error_too_long
        AiKeyFieldMessage.CLIPBOARD_EMPTY -> R.string.ai_clipboard_empty
    },
)

@Composable
private fun ColumnScope.ModelStep(
    sheet: AiSheetState,
    currentModelId: String?,
    actions: AiSettingsActions,
    onCancel: () -> Unit,
) {
    val changeModel = sheet.mode == AiSheetMode.CHANGE_MODEL
    val enabled = !sheet.busy
    val error = sheet.error
    when {
        sheet.loadingModels -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.ai_models_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        sheet.models.isEmpty() -> {
            if (error != null) {
                ErrorBanner(error)
            } else {
                InfoBanner(text = stringResource(R.string.ai_models_empty), tone = BannerTone.Warning)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (changeModel && error != null) {
                    OutlinedButton(onClick = actions.onRetryModels) { Text(stringResource(R.string.common_retry)) }
                }
                if (changeModel && (error == null || isAiKeyProblem(error))) {
                    OutlinedButton(onClick = actions.onSwitchToNewKey) { Text(stringResource(R.string.ai_change_key)) }
                }
            }
            Spacer(Modifier.height(8.dp))
            SheetButtons(
                dismissLabel = stringResource(if (changeModel) R.string.common_cancel else R.string.common_back),
                onDismiss = if (changeModel) onCancel else actions.onBackToKey,
                dismissEnabled = enabled,
                confirmLabel = stringResource(R.string.common_save),
                onConfirm = {},
                confirmEnabled = false,
                progress = false,
            )
        }

        else -> {
            Text(
                text = stringResource(R.string.ai_models_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Column(modifier = Modifier.selectableGroup()) {
                sheet.models.forEach { model ->
                    ModelOption(
                        model = model,
                        selected = model.id == sheet.selectedModelId,
                        recommended = model.recommended,
                        current = changeModel && model.id == currentModelId,
                        enabled = enabled,
                        onClick = { actions.onSelectModel(model.id) },
                    )
                }
            }
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                ErrorBanner(error)
                if (changeModel && isAiKeyProblem(error)) {
                    TextButton(
                        onClick = actions.onSwitchToNewKey,
                        enabled = enabled,
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text(stringResource(R.string.ai_change_key))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            SheetButtons(
                dismissLabel = stringResource(if (changeModel) R.string.common_cancel else R.string.common_back),
                onDismiss = if (changeModel) onCancel else actions.onBackToKey,
                dismissEnabled = enabled,
                confirmLabel = stringResource(if (sheet.saving) R.string.ai_saving else R.string.common_save),
                onConfirm = actions.onSave,
                confirmEnabled = enabled && sheet.selectedModel != null,
                progress = sheet.saving || sheet.completed,
            )
        }
    }
}

/** One radio option: the whole row is the touch target, with the name, badges and a short description. */
@Composable
private fun ModelOption(
    model: AiModel,
    selected: Boolean,
    recommended: Boolean,
    current: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                if (recommended) {
                    ModelBadge(
                        text = stringResource(R.string.ai_model_recommended),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
                if (current) {
                    ModelBadge(
                        text = stringResource(R.string.ai_model_current),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
                // A free key fails on these, so say it before the smoke test does.
                if (model.paidTierOnly) {
                    ModelBadge(
                        text = stringResource(R.string.ai_model_paid_only),
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
                if (model.preview) {
                    ModelBadge(
                        text = stringResource(R.string.ai_model_preview),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
            }
            // Google's model descriptions are English: a short Czech text per model family instead (none if unknown).
            val description = modelDescriptionRes(model.id)
            if (description != null) {
                Text(
                    text = stringResource(description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ModelBadge(text: String, containerColor: Color, contentColor: Color, modifier: Modifier = Modifier) {
    Surface(shape = CircleShape, color = containerColor, contentColor = contentColor, modifier = modifier) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun ErrorBanner(error: Throwable) {
    InfoBanner(
        text = aiErrorMessage(error),
        tone = BannerTone.Error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun SheetButtons(
    dismissLabel: String,
    onDismiss: () -> Unit,
    dismissEnabled: Boolean,
    confirmLabel: String,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean,
    progress: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onDismiss, enabled = dismissEnabled) { Text(dismissLabel) }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onConfirm, enabled = confirmEnabled) {
            if (progress) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = LocalContentColor.current,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(confirmLabel)
        }
    }
}

/**
 * Short Czech description of a model family by its id: Flash-Lite, Flash, or the larger models (Pro and the named
 * Gemini 4 models); null for ids that fit none of them.
 */
@StringRes
internal fun modelDescriptionRes(modelId: String): Int? {
    val id = modelId.lowercase(Locale.ROOT)
    return when {
        "flash-lite" in id -> R.string.ai_model_desc_flash_lite
        "flash" in id -> R.string.ai_model_desc_flash
        "pro" in id.split('-', '.') || LARGE_MODEL.matches(id) -> R.string.ai_model_desc_large
        else -> null
    }
}

/** gemini-<version>-<name>[-…] without "flash", e.g. gemini-4-hydrogen, gemini-4-carbon-preview. */
private val LARGE_MODEL = Regex("^gemini-\\d+(\\.\\d+)?-[a-z]+(-.*)?$")

// ---- Previews ----

private val PreviewModels = listOf(
    AiModel(id = "gemini-3.5-flash-lite", displayName = "Gemini 3.5 Flash-Lite", recommended = true),
    AiModel(id = "gemini-4-hydrogen", displayName = "Gemini 4 Hydrogen"),
    AiModel(id = "gemini-3.8-flash", displayName = "Gemini 3.8 Flash"),
    AiModel(id = "gemini-4-neon", displayName = "Gemini 4 Neon", paidTierOnly = true),
    AiModel(id = "gemini-4.1-hydrogen-preview", displayName = "Gemini 4.1 Hydrogen Preview", preview = true),
)

@Preview(name = "AI sheet: key", showBackground = true)
@Composable
private fun AiKeySheetKeyPreview() {
    LampyrisTheme(dynamicColor = false) {
        Surface {
            AiKeySheetContent(
                sheet = AiSheetState(session = 1, mode = AiSheetMode.ADD_KEY, key = "abc", error = AiException.InvalidKey()),
                currentModelId = null,
                actions = AiSettingsActions.None,
                onCancel = {},
                onOpenInBrowser = {},
            )
        }
    }
}

@Preview(name = "AI sheet: models (dark)", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AiKeySheetModelsPreview() {
    LampyrisTheme(dynamicColor = false) {
        Surface {
            AiKeySheetContent(
                sheet = AiSheetState(
                    session = 1,
                    mode = AiSheetMode.CHANGE_MODEL,
                    models = PreviewModels,
                    selectedModelId = "gemini-4-hydrogen",
                ),
                currentModelId = "gemini-3.5-flash-lite",
                actions = AiSettingsActions.None,
                onCancel = {},
                onOpenInBrowser = {},
            )
        }
    }
}
