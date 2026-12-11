package cz.vymak.lampyris.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import kotlinx.coroutines.launch

/*
 * The AI entry of the transaction editor as one thin row under the amount ("Z účtenky", "Zadat větou"), so the type,
 * the amount, the accounts and the category fit on the first screen. Each button opens a bottom sheet: the receipt one
 * with "Vyfotit" / "Z galerie", the sentence one with the text field, the microphone and the note on what Google
 * Gemini processes. While a receipt or a sentence is read, the row shows the progress with "Zrušit" instead.
 */

/** What the AI row shows: the two buttons, or the progress of a running scan or fill. */
internal enum class AiRowMode { BUTTONS, READING_RECEIPT, READING_SENTENCE }

/**
 * The thin row: [onReceipt] opens the receipt sheet, [onSentence] (null = not offered, e.g. when editing) the sentence
 * sheet. While reading, a progress row with [onCancel].
 */
@Composable
internal fun AiQuickRow(
    mode: AiRowMode,
    enabled: Boolean,
    onReceipt: () -> Unit,
    onSentence: (() -> Unit)?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = mode,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        modifier = modifier.fillMaxWidth(),
        label = "aiQuickRow",
    ) { shown ->
        when (shown) {
            AiRowMode.BUTTONS -> Row(
                // Labels wrap at a large font scale; both buttons stay as tall as the taller one.
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AiRowButton(
                    icon = { Icon(Icons.AutoMirrored.Rounded.ReceiptLong, null, Modifier.size(ButtonDefaults.IconSize)) },
                    label = stringResource(R.string.editor_ai_receipt_button),
                    enabled = enabled,
                    onClick = onReceipt,
                    modifier = Modifier.weight(1f),
                )
                if (onSentence != null) {
                    AiRowButton(
                        icon = { Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(ButtonDefaults.IconSize)) },
                        label = stringResource(R.string.editor_ai_sentence_button),
                        enabled = enabled,
                        onClick = onSentence,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            AiRowMode.READING_RECEIPT -> ReadingSurface { ReceiptReadingRow(onCancel = onCancel) }
            AiRowMode.READING_SENTENCE -> ReadingSurface { SentenceReadingRow(onCancel = onCancel) }
        }
    }
}

@Composable
private fun AiRowButton(
    icon: @Composable () -> Unit,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        modifier = modifier.fillMaxHeight(),
    ) {
        icon()
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text = label, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ReadingSurface(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        content()
    }
}

/** "Zpracovávám…" of a sentence whose sheet was closed while the AI reads it. */
@Composable
private fun SentenceReadingRow(onCancel: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(16.dp))
        Text(
            text = stringResource(R.string.editor_sentence_parsing),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
    }
}

/**
 * "Načíst z účtenky": what the AI fills in, and "Vyfotit" / "Z galerie". The sheet animates away before the camera or
 * the picker starts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReceiptSourceSheet(
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val closeThen: (() -> Unit) -> Unit = { action ->
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            onDismiss()
            action()
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text(
                    text = stringResource(R.string.editor_receipt_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.editor_receipt_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.height(IntrinsicSize.Min),
            ) {
                Button(
                    onClick = { closeThen(onCamera) },
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(text = stringResource(R.string.editor_receipt_camera), textAlign = TextAlign.Center)
                }
                OutlinedButton(
                    onClick = { closeThen(onGallery) },
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(text = stringResource(R.string.editor_receipt_gallery), textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/**
 * "Zadat větou": the sentence field with the microphone, the note on what Google Gemini processes and "Vyplnit"
 * ([SentenceEntryCard]). The screen closes it once the form is filled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SentenceSheet(
    text: String,
    onTextChange: (String) -> Unit,
    parsing: Boolean,
    enabled: Boolean,
    canFill: Boolean,
    tooLong: Boolean,
    onFill: () -> Unit,
    onVoice: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        SentenceEntryCard(
            text = text,
            onTextChange = onTextChange,
            parsing = parsing,
            enabled = enabled,
            canFill = canFill,
            tooLong = tooLong,
            onFill = onFill,
            onVoice = onVoice,
            onCancel = onCancel,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        )
    }
}
