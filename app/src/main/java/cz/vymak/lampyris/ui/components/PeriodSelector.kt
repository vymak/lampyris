package cz.vymak.lampyris.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.common.Period
import java.time.LocalDate

/**
 * "‹ prosinec 2026 ›": previous/next buttons move by one period ([Period.shift]); tapping the label opens a menu of
 * presets (this month, last month, last 30 days, this year) and a custom range in a [DateRangePickerDialog]. The
 * label slides in the direction of the change.
 */
@Composable
fun PeriodSelector(
    period: Period,
    onPeriodChange: (Period) -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
) {
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    var rangePickerVisible by rememberSaveable { mutableStateOf(false) }
    val selectedDescription = stringResource(R.string.common_period_selected, period.label)

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { onPeriodChange(period.shift(-1)) }) {
            Icon(
                imageVector = Icons.Rounded.ChevronLeft,
                contentDescription = stringResource(R.string.common_period_previous),
            )
        }
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                onClick = { menuExpanded = true },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = selectedDescription },
            ) {
                Row(
                    modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedContent(
                        targetState = period,
                        transitionSpec = {
                            val forward = targetState.start.isAfter(initialState.start)
                            val direction = if (forward) 1 else -1
                            (slideInHorizontally { width -> direction * width / 3 } + fadeIn())
                                .togetherWith(slideOutHorizontally { width -> -direction * width / 3 } + fadeOut())
                                .using(SizeTransform(clip = false))
                        },
                        label = "periodLabel",
                    ) { shown ->
                        Text(
                            // A standalone label, capitalised like the dashboard's "Prosinec 2026".
                            text = shown.label.replaceFirstChar { it.uppercaseChar() },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            PeriodMenu(
                expanded = menuExpanded,
                period = period,
                today = today,
                onDismiss = { menuExpanded = false },
                onSelect = {
                    menuExpanded = false
                    onPeriodChange(it)
                },
                onCustom = {
                    menuExpanded = false
                    rangePickerVisible = true
                },
            )
        }
        IconButton(onClick = { onPeriodChange(period.shift(1)) }) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = stringResource(R.string.common_period_next),
            )
        }
    }

    if (rangePickerVisible) {
        DateRangePickerDialog(
            initial = period,
            onDismiss = { rangePickerVisible = false },
            onConfirm = {
                rangePickerVisible = false
                onPeriodChange(it)
            },
        )
    }
}

@Composable
private fun PeriodMenu(
    expanded: Boolean,
    period: Period,
    today: LocalDate,
    onDismiss: () -> Unit,
    onSelect: (Period) -> Unit,
    onCustom: () -> Unit,
) {
    val presets = listOf(
        PeriodPreset(R.string.common_period_this_month, Icons.Rounded.Today, Period.thisMonth(today)),
        PeriodPreset(R.string.common_period_last_month, Icons.Rounded.History, Period.lastMonth(today)),
        PeriodPreset(R.string.common_period_last_30_days, Icons.Rounded.DateRange, Period.last30Days(today)),
        PeriodPreset(R.string.common_period_last_12_months, Icons.Rounded.EventRepeat, Period.last12Months(today)),
        PeriodPreset(R.string.common_period_this_year, Icons.Rounded.CalendarMonth, Period.thisYear(today)),
    )
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
    ) {
        presets.forEach { preset ->
            val selected = preset.period == period
            DropdownMenuItem(
                text = { Text(stringResource(preset.labelRes)) },
                onClick = { onSelect(preset.period) },
                leadingIcon = { Icon(imageVector = preset.icon, contentDescription = null) },
                trailingIcon = if (selected) {
                    { Icon(imageVector = Icons.Rounded.Check, contentDescription = null) }
                } else {
                    null
                },
            )
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        DropdownMenuItem(
            text = { Text(stringResource(R.string.common_period_custom)) },
            onClick = onCustom,
            leadingIcon = { Icon(imageVector = Icons.Rounded.DateRange, contentDescription = null) },
        )
    }
}

private data class PeriodPreset(val labelRes: Int, val icon: ImageVector, val period: Period)
