package cz.vymak.lampyris.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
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
        trailing = { LanguageFlag(language = state.current) },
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
                        LanguageFlag(language = language)
                        Spacer(Modifier.width(12.dp))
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

/**
 * The UI languages as small flags for the onboarding screen (web: the sign-in page), each named in its own language
 * for TalkBack; a tap switches to it ([AppLanguage.set]). Following the phone's language stays in Settings.
 */
@Composable
internal fun LanguageFlags(modifier: Modifier = Modifier) {
    val state = rememberLanguageState()
    val activity = LocalActivity.current
    val groupLabel = stringResource(R.string.settings_language)
    Row(
        modifier = modifier.selectableGroup().semantics { contentDescription = groupLabel },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        UiLanguage.entries.forEach { language ->
            val selected = state.current == language
            Box(
                modifier = Modifier
                    .size(width = 52.dp, height = 48.dp)
                    .clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { if (!selected && activity != null) AppLanguage.set(activity, language) },
                    )
                    .semantics { contentDescription = language.endonym },
                contentAlignment = Alignment.Center,
            ) {
                LanguageFlag(language = language, width = 30.dp, modifier = Modifier.alpha(if (selected) 1f else 0.6f))
            }
        }
    }
}

/**
 * A small flag of [language], drawn: emoji flags do not show on every phone (and look different on each). Decorative
 * next to the language's name; alone, the caller names it.
 */
@Composable
internal fun LanguageFlag(language: UiLanguage, modifier: Modifier = Modifier, width: Dp = 24.dp) {
    val outline = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    Canvas(
        modifier = modifier
            .size(width = width, height = width * 2 / 3)
            .clip(RoundedCornerShape(3.dp))
            .border(1.dp, outline, RoundedCornerShape(3.dp)),
    ) {
        val w = size.width
        val h = size.height
        when (language) {
            UiLanguage.CS -> {
                drawRect(Color.White, size = Size(w, h / 2))
                drawRect(Color(0xFFD7141A), topLeft = Offset(0f, h / 2), size = Size(w, h / 2))
                drawPath(Path().apply { moveTo(0f, 0f); lineTo(w / 2, h / 2); lineTo(0f, h); close() }, Color(0xFF11457E))
            }
            UiLanguage.EN -> {
                // The Union Flag, simplified.
                drawRect(Color(0xFF012169))
                val unit = h / 40f
                drawLine(Color.White, Offset(0f, 0f), Offset(w, h), strokeWidth = 8 * unit)
                drawLine(Color.White, Offset(w, 0f), Offset(0f, h), strokeWidth = 8 * unit)
                drawLine(Color(0xFFC8102E), Offset(0f, 0f), Offset(w, h), strokeWidth = 3 * unit)
                drawLine(Color(0xFFC8102E), Offset(w, 0f), Offset(0f, h), strokeWidth = 3 * unit)
                drawLine(Color.White, Offset(w / 2, 0f), Offset(w / 2, h), strokeWidth = 12 * unit)
                drawLine(Color.White, Offset(0f, h / 2), Offset(w, h / 2), strokeWidth = 12 * unit)
                drawLine(Color(0xFFC8102E), Offset(w / 2, 0f), Offset(w / 2, h), strokeWidth = 7 * unit)
                drawLine(Color(0xFFC8102E), Offset(0f, h / 2), Offset(w, h / 2), strokeWidth = 7 * unit)
            }
        }
    }
}
