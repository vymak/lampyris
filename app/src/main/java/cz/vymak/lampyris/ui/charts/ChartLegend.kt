package cz.vymak.lampyris.ui.charts

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import kotlin.math.roundToInt

/**
 * One legend entry.
 *
 * @param valueText formatted amount shown at the end of the row (e.g. `1 234 Kč`).
 * @param share fraction 0..1 shown as a percentage (e.g. `23 %`); see [shareFractions].
 */
@Immutable
data class LegendItem(
    val label: String,
    val color: Color,
    val valueText: String? = null,
    val share: Float? = null,
)

/**
 * Chart legend. By default a column of rows (swatch, label, share, value); with [horizontal] a wrapping row of
 * compact entries. With [onItemClick] the entries are selectable (48 dp touch targets) and [selectedIndex] is
 * highlighted, e.g. to link the legend with a [DonutChart] selection.
 */
@Composable
fun ChartLegend(
    items: List<LegendItem>,
    modifier: Modifier = Modifier,
    selectedIndex: Int? = null,
    onItemClick: ((Int) -> Unit)? = null,
    horizontal: Boolean = false,
) {
    if (horizontal) {
        FlowRow(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            items.forEachIndexed { index, item ->
                LegendChip(
                    item = item,
                    selected = index == selectedIndex,
                    onClick = onItemClick?.let { click -> { click(index) } },
                )
            }
        }
    } else {
        // Compact rows: a legend reads as one block next to its chart. The rows span the full width, so 36 dp is
        // still a comfortable touch target (48 dp rows left more white space than text, see user feedback).
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(0.dp)) {
            items.forEachIndexed { index, item ->
                LegendRow(
                    item = item,
                    selected = index == selectedIndex,
                    onClick = onItemClick?.let { click -> { click(index) } },
                )
            }
        }
    }
}

@Composable
private fun LegendRow(item: LegendItem, selected: Boolean, onClick: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        targetValue = if (selected) colors.secondaryContainer else Color.Transparent,
        label = "legendRowBackground",
    )
    val contentColor = if (selected) colors.onSecondaryContainer else colors.onSurface
    val mutedColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(background)
            .then(
                if (onClick != null) {
                    Modifier.selectable(selected = selected, onClick = onClick)
                } else {
                    Modifier.semantics(mergeDescendants = true) {}
                },
            )
            .heightIn(min = if (onClick != null) 36.dp else 28.dp)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(item.color),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = item.label,
            style = MaterialTheme.typography.bodyMedium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val share = item.share
        if (share != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = formatShare(share),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = ChartDefaults.TabularFigures),
                color = mutedColor,
                maxLines = 1,
            )
        }
        val valueText = item.valueText
        if (valueText != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = ChartDefaults.TabularFigures,
                ),
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LegendChip(item: LegendItem, selected: Boolean, onClick: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        targetValue = if (selected) colors.secondaryContainer else Color.Transparent,
        label = "legendChipBackground",
    )
    val contentColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(background)
            .then(
                if (onClick != null) {
                    Modifier.selectable(selected = selected, onClick = onClick)
                } else {
                    Modifier.semantics(mergeDescendants = true) {}
                },
            )
            .heightIn(min = if (onClick != null) 48.dp else 28.dp)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(item.color),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = item.label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val extra = item.valueText ?: item.share?.let { formatShare(it) }
        if (extra != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = extra,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = ChartDefaults.TabularFigures,
                ),
                color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                maxLines = 1,
            )
        }
    }
}

/** `23 %`; a positive share below half a percent is shown as `< 1 %`. */
@Composable
private fun formatShare(share: Float): String {
    val percent = if (share.isFinite()) (share * 100f).roundToInt() else 0
    return if (percent == 0 && share > 0f) {
        stringResource(R.string.charts_percent_below, 1)
    } else {
        stringResource(R.string.charts_percent, percent)
    }
}
