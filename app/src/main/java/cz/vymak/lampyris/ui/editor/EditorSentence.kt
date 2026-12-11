package cz.vymak.lampyris.ui.editor

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.components.cardBorder

/*
 * "Zadat větou" in the transaction editor: a compact card with a text field, a microphone (the system speech
 * recognizer, no RECORD_AUDIO permission: the recognizer app records) and "Vyplnit". Stateless; the recognizer's
 * launcher and the consent dialog live at the screen root.
 */

/**
 * The intent of the system speech recognizer (free-form Czech). Start it only for a result and catch
 * ActivityNotFoundException: a phone without the Google app (or with it disabled) has no recognizer.
 */
internal fun speechRecognitionIntent(prompt: String): Intent =
    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, SPEECH_LANGUAGE_TAG)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)

/**
 * The sentence field ("Např. včera benzín 1 250 z karty") with the microphone, a line saying what is sent to the AI
 * and "Vyplnit"; while the AI reads the sentence, a progress row with "Zrušit" instead.
 */
@Composable
internal fun SentenceEntryCard(
    text: String,
    onTextChange: (String) -> Unit,
    parsing: Boolean,
    /** False while saving: nothing can be typed or started. */
    enabled: Boolean,
    /** "Vyplnit" can be tapped (text present, not too long, no other AI fill running). */
    canFill: Boolean,
    tooLong: Boolean,
    onFill: () -> Unit,
    onVoice: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val fill = {
        // The keyboard would cover the filled form.
        focusManager.clearFocus()
        onFill()
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = cardBorder(),
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp),
                enabled = enabled && !parsing,
                label = { Text(stringResource(R.string.editor_sentence_label)) },
                placeholder = { Text(stringResource(R.string.editor_sentence_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingIcon = {
                    IconButton(onClick = onVoice, enabled = enabled && !parsing) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = stringResource(R.string.editor_sentence_voice),
                        )
                    }
                },
                isError = tooLong,
                supportingText = if (tooLong) {
                    {
                        Text(
                            pluralStringResource(R.plurals.editor_sentence_too_long, MAX_SENTENCE_LENGTH, MAX_SENTENCE_LENGTH),
                        )
                    }
                } else {
                    null
                },
                minLines = 1,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { if (canFill) fill() else focusManager.clearFocus() }),
            )
            AnimatedContent(
                targetState = parsing,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "sentenceParsing",
            ) { reading ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .then(if (reading) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (reading) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.editor_sentence_parsing),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
                    } else {
                        Text(
                            text = stringResource(R.string.editor_sentence_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 4.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = fill,
                            enabled = canFill,
                            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(stringResource(R.string.editor_sentence_fill))
                        }
                    }
                }
            }
        }
    }
}
