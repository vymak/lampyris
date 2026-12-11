package cz.vymak.lampyris.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppLanguage
import cz.vymak.lampyris.i18n.UiLanguage

/** The UI language now; [followsPhone]: none picked, the phone's ([phone]) is used. */
internal data class LanguageState(val current: UiLanguage, val followsPhone: Boolean, val phone: UiLanguage)

@Composable
internal fun rememberLanguageState(): LanguageState {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(configuration) {
        val selected = AppLanguage.selected(context)
        val phone = AppLanguage.resolve(AppLanguage.systemLocales(context))
        LanguageState(current = selected ?: phone, followsPhone = selected == null, phone = phone)
    }
}

/** Settings row "Language" with the current one; a tap opens [LanguageDialog]. */
@Composable
internal fun LanguageSettingsItem() {
    val state = rememberLanguageState()
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsItem(
        title = stringResource(R.string.settings_language),
        icon = Icons.Rounded.Language,
        supporting = if (state.followsPhone) {
            stringResource(R.string.settings_language_phone, state.phone.endonym)
        } else {
            state.current.endonym
        },
        onClick = { open = true },
    )
    if (open) LanguageDialog(state = state, onDismiss = { open = false })
}

/**
 * The language picker: the phone's language or one of [UiLanguage], each in its own name. Picking another one
 * recreates the Activity in it ([AppLanguage.set]).
 */
@Composable
internal fun LanguageDialog(state: LanguageState, onDismiss: () -> Unit) {
    val activity = LocalActivity.current

    fun choose(language: UiLanguage?) {
        onDismiss()
        val selected = if (state.followsPhone) null else state.current
        if (language != selected && activity != null) AppLanguage.set(activity, language)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Language, contentDescription = null) },
        title = { Text(stringResource(R.string.settings_language)) },
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                LanguageRow(selected = state.followsPhone, onClick = { choose(null) }) {
                    Text(
                        text = stringResource(R.string.settings_language_phone, state.phone.endonym),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                UiLanguage.entries.forEach { language ->
                    LanguageRow(
                        selected = !state.followsPhone && state.current == language,
                        onClick = { choose(language) },
                    ) {
                        Text(text = language.endonym, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** A radio option row: the whole row is the touch target (>= 56 dp) with the RadioButton role. */
@Composable
private fun LanguageRow(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        content()
    }
}

/** A small chip with the UI language for the onboarding screen; a tap opens [LanguageDialog]. */
@Composable
internal fun LanguageChip(modifier: Modifier = Modifier) {
    val state = rememberLanguageState()
    var open by rememberSaveable { mutableStateOf(false) }
    val description = stringResource(R.string.settings_language_chip, state.current.endonym)
    AssistChip(
        onClick = { open = true },
        label = { Text(state.current.endonym) },
        leadingIcon = {
            Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize))
        },
        modifier = modifier.semantics { contentDescription = description },
    )
    if (open) LanguageDialog(state = state, onDismiss = { open = false })
}
