package cz.vymak.lampyris.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemColors
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemColors
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.ui.theme.LampyrisTheme

/**
 * Insets the navigation rail pads itself with (status/navigation bars and a display cutout on its side). The content
 * next to the rail consumes the start part of them.
 */
@Composable
internal fun railWindowInsets(): WindowInsets =
    WindowInsets.systemBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)

/** More bar items than this show a label only on the selected one. */
private const val MAX_LABELLED_ITEMS = 5

/*
 * The selected item's icon and label use the primary colour (Glow Cyan, the brand's "active" colour) on the default
 * secondaryContainer indicator. Material 3 would colour the label with `secondary`, which is Amber Gold here: amber is
 * reserved for the add-transaction FAB and budget warnings.
 */

@Composable
private fun barItemColors(): NavigationBarItemColors {
    val primary = MaterialTheme.colorScheme.primary
    return NavigationBarItemDefaults.colors(selectedIconColor = primary, selectedTextColor = primary)
}

@Composable
private fun railItemColors(): NavigationRailItemColors {
    val primary = MaterialTheme.colorScheme.primary
    return NavigationRailItemDefaults.colors(selectedIconColor = primary, selectedTextColor = primary)
}

/** Bottom navigation bar for compact windows with [destinations]. [selected] null = none highlighted. */
@Composable
fun AppNavigationBar(
    destinations: List<TopLevelDestination>,
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Six tabs (with Chat) do not fit with labels on a 360 dp phone: only the selected tab shows its label then, and
    // it may be wider than its slot (the neighbours have none). The hidden labels stay in the semantics.
    val crowded = destinations.size > MAX_LABELLED_ITEMS
    val itemColors = barItemColors()
    NavigationBar(modifier = modifier) {
        destinations.forEach { destination ->
            val isSelected = destination == selected
            NavigationBarItem(
                selected = isSelected,
                onClick = { onSelect(destination) },
                icon = {
                    Icon(
                        imageVector = if (isSelected) destination.selectedIcon else destination.unselectedIcon,
                        contentDescription = null,
                    )
                },
                label = {
                    if (crowded) {
                        Text(
                            text = stringResource(destination.labelRes),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Visible,
                            modifier = Modifier.wrapContentWidth(unbounded = true),
                        )
                    } else {
                        Text(
                            text = stringResource(destination.labelRes),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                alwaysShowLabel = !crowded,
                colors = itemColors,
            )
        }
    }
}

/** Navigation rail for medium and wider windows (>= 600 dp) with [destinations]. Items are centred vertically. */
@Composable
fun AppNavigationRail(
    destinations: List<TopLevelDestination>,
    selected: TopLevelDestination?,
    onSelect: (TopLevelDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val itemColors = railItemColors()
    NavigationRail(
        modifier = modifier,
        windowInsets = railWindowInsets(),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            destinations.forEach { destination ->
                val isSelected = destination == selected
                NavigationRailItem(
                    selected = isSelected,
                    onClick = { onSelect(destination) },
                    icon = {
                        Icon(
                            imageVector = if (isSelected) destination.selectedIcon else destination.unselectedIcon,
                            contentDescription = null,
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(destination.labelRes),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    alwaysShowLabel = true,
                    colors = itemColors,
                )
            }
        }
    }
}

@Preview(name = "Navigation bar", showBackground = true)
@Composable
private fun AppNavigationBarPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        AppNavigationBar(destinations = TopLevelDestination.entries, selected = TopLevelDestination.DASHBOARD, onSelect = {})
    }
}

@Preview(name = "Navigation bar, dark", showBackground = true)
@Composable
private fun AppNavigationBarDarkPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        AppNavigationBar(destinations = visibleDestinations(aiReady = false), selected = TopLevelDestination.BUDGETS, onSelect = {})
    }
}

@Preview(name = "Navigation rail", showBackground = true, heightDp = 480)
@Composable
private fun AppNavigationRailPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        AppNavigationRail(destinations = TopLevelDestination.entries, selected = TopLevelDestination.ACCOUNTS, onSelect = {})
    }
}
