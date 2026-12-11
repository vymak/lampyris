package cz.vymak.lampyris.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.ui.components.CircleIcon

/*
 * Grouped-list building blocks shared by the Settings and About screens: a section title above a rounded card, and
 * list rows with a tonal icon.
 */

private const val DISABLED_ALPHA = 0.38f

/** A titled group of rows: the title (a heading for screen readers) above a large rounded card. */
@Composable
internal fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                .semantics { heading() },
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp), content = content)
        }
    }
}

/**
 * One row of a [SettingsSection]: tonal icon, title, optional supporting text and trailing content. Clickable when
 * [onClick] is set.
 */
@Composable
internal fun SettingsItem(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    titleColor: Color = Color.Unspecified,
    iconContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    iconContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    trailing: (@Composable () -> Unit)? = null,
) {
    val clickModifier = if (onClick != null) {
        Modifier.clickable(enabled = enabled, onClickLabel = onClickLabel, onClick = onClick)
    } else {
        Modifier
    }
    SettingsListItem(
        title = title,
        icon = icon,
        supporting = supporting,
        enabled = enabled,
        titleColor = titleColor,
        iconContainerColor = iconContainerColor,
        iconContentColor = iconContentColor,
        trailing = trailing,
        modifier = modifier.then(clickModifier),
    )
}

/** A row with a [Switch]; the whole row toggles (one accessible element with the Switch role). */
@Composable
internal fun SettingsSwitchItem(
    title: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    SettingsListItem(
        title = title,
        icon = icon,
        supporting = supporting,
        enabled = enabled,
        titleColor = Color.Unspecified,
        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        trailing = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
    )
}

@Composable
private fun SettingsListItem(
    title: String,
    icon: ImageVector,
    supporting: String?,
    enabled: Boolean,
    titleColor: Color,
    iconContainerColor: Color,
    iconContentColor: Color,
    trailing: (@Composable () -> Unit)?,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val headline = when {
        !enabled -> scheme.onSurface.copy(alpha = DISABLED_ALPHA)
        titleColor != Color.Unspecified -> titleColor
        else -> scheme.onSurface
    }
    ListItem(
        headlineContent = { Text(text = title) },
        modifier = modifier,
        supportingContent = supporting?.let { text -> { Text(text = text) } },
        leadingContent = {
            CircleIcon(
                icon = icon,
                contentDescription = null,
                size = 40.dp,
                containerColor = if (enabled) iconContainerColor else scheme.onSurface.copy(alpha = 0.08f),
                contentColor = if (enabled) iconContentColor else scheme.onSurface.copy(alpha = DISABLED_ALPHA),
            )
        },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            headlineColor = headline,
        ),
    )
}
