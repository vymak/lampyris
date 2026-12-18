package cz.vymak.lampyris.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.AccentColor
import cz.vymak.lampyris.ui.theme.accentColorScheme

@StringRes
internal fun accentLabelRes(accent: AccentColor): Int = when (accent) {
    AccentColor.LAMPYRIS -> R.string.settings_accent_lampyris
    AccentColor.ROSE -> R.string.settings_accent_rose
    AccentColor.ORANGE -> R.string.settings_accent_orange
    AccentColor.YELLOW -> R.string.settings_accent_yellow
    AccentColor.GREEN -> R.string.settings_accent_green
    AccentColor.BLUE -> R.string.settings_accent_blue
    AccentColor.VIOLET -> R.string.settings_accent_violet
}

/**
 * "Barva" (web: AccentDialog): one card per accent, drawn in that accent's colours for the current light or dark
 * theme ([dark]). A pick applies at once, so the screen behind shows it; Hotovo closes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccentColorDialog(
    current: AccentColor,
    dark: Boolean,
    onSelect: (AccentColor) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Palette, contentDescription = null) },
        title = { Text(stringResource(R.string.settings_accent)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.settings_accent_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                // Not a lazy grid: the dialog's text slot measures its content, and seven cards need no laziness.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    maxItemsInEachRow = 3,
                    modifier = Modifier.selectableGroup(),
                ) {
                    AccentColor.entries.forEach { accent ->
                        AccentCard(
                            accent = accent,
                            dark = dark,
                            selected = accent == current,
                            onClick = { onSelect(accent) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // Fills the last row, so its cards keep the width of the others.
                    repeat((3 - AccentColor.entries.size % 3) % 3) { Spacer(Modifier.weight(1f)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_done)) }
        },
    )
}

@Composable
private fun AccentCard(accent: AccentColor, dark: Boolean, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = remember(accent, dark) { accentColorScheme(accent, dark) }
    val shape = RoundedCornerShape(12.dp)
    val label = stringResource(accentLabelRes(accent))
    Column(
        modifier = modifier
            .clip(shape)
            .background(scheme.surfaceContainerLow)
            .border(width = if (selected) 2.dp else 1.dp, color = if (selected) scheme.primary else scheme.outlineVariant, shape = shape)
            // TalkBack reads the name and the radio state ("selected") of the card.
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(8.dp),
    ) {
        // A tiny screen in this accent: two dots and two bars.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(scheme.surface)
                .border(1.dp, scheme.outlineVariant, RoundedCornerShape(8.dp))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(scheme.onSurfaceVariant.copy(alpha = 0.5f)))
                Box(Modifier.size(5.dp).clip(CircleShape).background(scheme.primary))
            }
            Box(Modifier.fillMaxWidth(0.8f).height(5.dp).clip(CircleShape).background(scheme.primary))
            Box(Modifier.fillMaxWidth(0.55f).height(5.dp).clip(CircleShape).background(scheme.primaryContainer))
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) scheme.primary else scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Spacer(Modifier.width(2.dp))
                Icon(Icons.Rounded.Check, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(16.dp))
            }
        }
    }
}
