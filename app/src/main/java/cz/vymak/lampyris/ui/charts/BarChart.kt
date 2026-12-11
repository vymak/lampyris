package cz.vymak.lampyris.ui.charts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** One group of a [BarChart] (e.g. a month) with one value per series (e.g. income and expense). */
@Immutable
data class BarGroup(
    val label: String,
    val values: List<Double>,
)

/**
 * Grouped vertical bar chart: bars grow from zero (negative values grow downwards) with rounded outer corners and
 * an animated, slightly staggered growth. Tapping a group highlights it, dims the others and shows a tooltip
 * with the group label and every series value; tapping it again (or outside the bars) clears the selection.
 *
 * Give it a size with [modifier]; the minimum height is [ChartDefaults.MinChartHeight].
 *
 * @param groups x axis groups; group `i` value `s` belongs to series `s`.
 * @param seriesColors colour of each series (falls back to [ChartDefaults.seriesColors]).
 * @param seriesLabels name of each series, shown in the tooltip and accessibility summary.
 * @param yLabelFormatter Y axis tick labels.
 * @param tooltipFormatter values in the tooltip and accessibility summary.
 * @param animate animate the growth on first composition and when [groups] change.
 * @param onGroupSelected called with the selected group index, or null when the selection is cleared.
 * @param emptyText shown when there is no group with a finite value.
 */
@Composable
fun BarChart(
    groups: List<BarGroup>,
    seriesColors: List<Color>,
    seriesLabels: List<String>,
    modifier: Modifier = Modifier,
    yLabelFormatter: (Double) -> String = ChartDefaults.compactFormatter(),
    tooltipFormatter: (Double) -> String = yLabelFormatter,
    animate: Boolean = true,
    onGroupSelected: ((index: Int?) -> Unit)? = null,
    emptyText: String = stringResource(R.string.charts_empty),
) {
    val hasData = remember(groups) { groups.any { g -> g.values.any { it.isFinite() } } }
    if (!hasData) {
        ChartEmptyState(text = emptyText, modifier = modifier.defaultMinSize(minHeight = ChartDefaults.MinChartHeight))
    } else {
        BarChartContent(
            groups = groups,
            seriesColors = seriesColors,
            seriesLabels = seriesLabels,
            modifier = modifier,
            yLabelFormatter = yLabelFormatter,
            tooltipFormatter = tooltipFormatter,
            animate = animate,
            onGroupSelected = onGroupSelected,
        )
    }
}

/** Plot bounds shared between drawing and tap handling (plain fields, written while drawing). */
private class BarPlotGeometry {
    var plotLeft = 0f
    var slotWidth = 0f
    var count = 0

    fun groupAt(x: Float): Int {
        if (count == 0 || slotWidth <= 0f) return -1
        val index = floor((x - plotLeft) / slotWidth).toInt()
        return if (index in 0 until count) index else -1
    }
}

/** Fraction of the total animation by which the last group starts later than the first one. */
private const val BAR_STAGGER = 0.35f

@Composable
private fun BarChartContent(
    groups: List<BarGroup>,
    seriesColors: List<Color>,
    seriesLabels: List<String>,
    modifier: Modifier,
    yLabelFormatter: (Double) -> String,
    tooltipFormatter: (Double) -> String,
    animate: Boolean,
    onGroupSelected: ((index: Int?) -> Unit)?,
) {
    val seriesCount = remember(groups) { groups.maxOf { it.values.size }.coerceAtLeast(1) }
    val ticks = remember(groups) {
        var lo = 0.0
        var hi = 0.0
        for (group in groups) {
            for (value in group.values) {
                if (!value.isFinite()) continue
                lo = min(lo, value)
                hi = max(hi, value)
            }
        }
        niceTicks(lo, hi, maxTicks = 5)
    }
    val fallbackColors = ChartDefaults.seriesColors()
    val colors = remember(seriesColors, fallbackColors, seriesCount) {
        List(seriesCount) { s -> seriesColors.getOrNull(s) ?: fallbackColors[s % fallbackColors.size] }
    }
    val textMeasurer = rememberTextMeasurer(32)
    val axisStyle = ChartDefaults.axisLabelStyle()
    val tooltipStyle = rememberTooltipStyle()
    val colorScheme = MaterialTheme.colorScheme
    val gridColor = colorScheme.outlineVariant
    val baselineColor = colorScheme.outline
    val highlightColor = colorScheme.onSurface.copy(alpha = 0.06f)
    val geometry = remember { BarPlotGeometry() }
    val selected = remember { mutableIntStateOf(-1) }
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    val currentOnGroupSelected by rememberUpdatedState(onGroupSelected)
    val dim by animateFloatAsState(
        targetValue = if (selected.intValue >= 0) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "barDim",
    )

    LaunchedEffect(groups, animate) {
        selected.intValue = -1
        if (animate) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 850, easing = LinearEasing))
        } else {
            progress.snapTo(1f)
        }
    }

    val description = barChartDescription(groups, seriesLabels, tooltipFormatter)

    Spacer(
        modifier = modifier
            .defaultMinSize(minWidth = 120.dp, minHeight = ChartDefaults.MinChartHeight)
            .semantics { contentDescription = description }
            .pointerInput(geometry, selected) {
                detectTapGestures(
                    onTap = { position ->
                        val index = geometry.groupAt(position.x)
                        val newSelection = if (index < 0 || index == selected.intValue) -1 else index
                        if (newSelection != selected.intValue) {
                            selected.intValue = newSelection
                            currentOnGroupSelected?.invoke(newSelection.takeIf { it >= 0 })
                        }
                    },
                )
            }
            .drawWithCache {
                val labelGap = 8.dp.toPx()
                val gridStroke = 1.dp.toPx()
                val barGap = 3.dp.toPx()
                val maxBarWidth = 28.dp.toPx()
                val cornerPx = 6.dp.toPx()
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f)
                val barPath = Path()

                val yLayouts = ticks.map { textMeasurer.measure(yLabelFormatter(it), axisStyle, maxLines = 1) }
                val yLabelWidth = yLayouts.maxOf { it.size.width }.toFloat()
                val labelHeight = yLayouts.first().size.height.toFloat()
                val plotLeft = yLabelWidth + labelGap
                val plotRight = max(size.width, plotLeft + 1f)
                val plotTop = labelHeight / 2f
                val plotBottom = max(size.height - labelHeight - labelGap, plotTop + 1f)
                val plotHeight = plotBottom - plotTop
                val axisMin = ticks.first()
                val axisMax = ticks.last()
                val span = (axisMax - axisMin).takeIf { it > 0.0 } ?: 1.0
                val n = groups.size
                val slot = (plotRight - plotLeft) / n
                geometry.plotLeft = plotLeft
                geometry.slotWidth = slot
                geometry.count = n

                fun yOf(value: Double): Float = plotBottom - ((value - axisMin) / span).toFloat() * plotHeight

                val zeroY = yOf(0.0)
                val tickYs = FloatArray(ticks.size) { yOf(ticks[it]) }
                val groupSpace = slot * 0.72f
                val barWidth = min(maxBarWidth, max(1f, (groupSpace - barGap * (seriesCount - 1)) / seriesCount))
                val groupWidth = barWidth * seriesCount + barGap * (seriesCount - 1)
                fun groupLeft(index: Int): Float = plotLeft + slot * index + (slot - groupWidth) / 2f

                // X labels with automatic thinning.
                val sampleStep = max(1, n / 24)
                var widest = 0
                for (i in 0 until n step sampleStep) {
                    widest = max(widest, textMeasurer.measure(groups[i].label, axisStyle, maxLines = 1).size.width)
                }
                val stride = labelStride(slot, widest.toFloat(), 8.dp.toPx())
                val labelTop = plotBottom + labelGap
                val xLabels = ArrayList<Pair<Offset, TextLayoutResult>>()
                var previousRight = Float.NEGATIVE_INFINITY
                for (i in 0 until n step stride) {
                    if (groups[i].label.isEmpty()) continue
                    val layout = textMeasurer.measure(groups[i].label, axisStyle, maxLines = 1)
                    val width = layout.size.width.toFloat()
                    val left = (plotLeft + slot * (i + 0.5f) - width / 2f).coerceIn(0f, max(0f, size.width - width))
                    if (left < previousRight + 4.dp.toPx()) continue
                    xLabels += Offset(left, labelTop) to layout
                    previousRight = left + width
                }

                onDrawBehind {
                    for (k in ticks.indices) {
                        val y = tickYs[k]
                        if (ticks[k] != 0.0) {
                            drawLine(
                                color = gridColor,
                                start = Offset(plotLeft, y),
                                end = Offset(size.width, y),
                                strokeWidth = gridStroke,
                                pathEffect = dash,
                            )
                        }
                        val layout = yLayouts[k]
                        drawText(layout, topLeft = Offset(yLabelWidth - layout.size.width, y - layout.size.height / 2f))
                    }

                    val selectedIndex = selected.intValue.takeIf { it in 0 until n } ?: -1
                    if (selectedIndex >= 0) {
                        val inset = max(0f, (slot - groupWidth) / 4f)
                        drawRoundRect(
                            color = highlightColor,
                            topLeft = Offset(plotLeft + slot * selectedIndex + inset, plotTop),
                            size = Size(slot - 2 * inset, plotBottom - plotTop),
                            cornerRadius = CornerRadius(cornerPx * 2, cornerPx * 2),
                        )
                    }

                    val p = progress.value
                    for (i in 0 until n) {
                        val delay = if (n > 1) BAR_STAGGER * i / (n - 1) else 0f
                        val local = ((p * (1f + BAR_STAGGER) - delay)).coerceIn(0f, 1f)
                        val growth = FastOutSlowInEasing.transform(local)
                        if (growth <= 0f) continue
                        val alpha = if (selectedIndex >= 0 && selectedIndex != i) 1f - 0.6f * dim else 1f
                        val values = groups[i].values
                        val left0 = groupLeft(i)
                        for (s in values.indices) {
                            val value = values[s]
                            if (!value.isFinite() || value == 0.0) continue
                            val height = (zeroY - yOf(value)) * growth
                            if (abs(height) < 0.5f) continue
                            val left = left0 + s * (barWidth + barGap)
                            val radius = CornerRadius(min(cornerPx, min(barWidth / 2f, abs(height))))
                            val roundRect = if (height > 0f) {
                                RoundRect(
                                    Rect(left, zeroY - height, left + barWidth, zeroY),
                                    radius, radius, CornerRadius.Zero, CornerRadius.Zero,
                                )
                            } else {
                                RoundRect(
                                    Rect(left, zeroY, left + barWidth, zeroY - height),
                                    CornerRadius.Zero, CornerRadius.Zero, radius, radius,
                                )
                            }
                            barPath.rewind()
                            barPath.addRoundRect(roundRect)
                            drawPath(barPath, colors[s], alpha = alpha)
                        }
                    }

                    drawLine(
                        color = baselineColor,
                        start = Offset(plotLeft, zeroY),
                        end = Offset(size.width, zeroY),
                        strokeWidth = gridStroke,
                    )
                    for ((topLeft, layout) in xLabels) drawText(layout, topLeft = topLeft)

                    if (selectedIndex >= 0) {
                        val group = groups[selectedIndex]
                        val entries = ArrayList<TooltipEntry>(group.values.size)
                        for (s in group.values.indices) {
                            val value = group.values[s]
                            if (!value.isFinite()) continue
                            entries += TooltipEntry(colors[s], seriesLabels.getOrNull(s).orEmpty(), tooltipFormatter(value))
                        }
                        drawChartTooltip(
                            textMeasurer = textMeasurer,
                            style = tooltipStyle,
                            title = group.label,
                            entries = entries,
                            anchorX = plotLeft + slot * (selectedIndex + 0.5f),
                            top = plotTop,
                            anchorGap = groupWidth / 2f + 8.dp.toPx(),
                        )
                    }
                }
            },
    )
}

/** Accessibility summary: every group with its series values. */
@Composable
private fun barChartDescription(
    groups: List<BarGroup>,
    seriesLabels: List<String>,
    formatter: (Double) -> String,
): String {
    val groupSummaries = groups.map { group ->
        val parts = group.values.mapIndexedNotNull { s, value ->
            if (!value.isFinite()) return@mapIndexedNotNull null
            val label = seriesLabels.getOrNull(s).orEmpty()
            if (label.isBlank()) formatter(value) else "$label ${formatter(value)}"
        }
        stringResource(R.string.charts_bar_group_summary, group.label, parts.joinToString(", "))
    }
    val count = pluralStringResource(R.plurals.charts_groups, groups.size, groups.size)
    return stringResource(R.string.charts_bar_content_description, count, groupSummaries.joinToString("; "))
}
