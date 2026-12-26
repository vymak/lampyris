package cz.vymak.lampyris.ui.charts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One line of a [LineChart]. All series share the x indices (index `i` of every series is drawn at the same x);
 * series may have different lengths and non-finite values (NaN) are drawn as gaps. [dashed]: drawn over the others so that a
 * line under it still shows.
 */
@Immutable
data class LineSeries(
    val label: String,
    val color: Color,
    val values: List<Double>,
    val dashed: Boolean = false,
)

/**
 * A range drawn behind the lines of a [LineChart], e.g. how much a forecast may be off. [low] and [high] share the x
 * indices of the series. [format] writes the range at an index for the tooltip.
 */
@Immutable
data class LineBand(
    val label: String,
    val color: Color,
    val low: List<Double>,
    val high: List<Double>,
    val format: (index: Int) -> String,
)

/**
 * Line chart with a monotone smooth curve (never overshoots the data), optional gradient area, rounded Y ticks,
 * an emphasised zero line when the range crosses zero, an animated draw-in and touch scrubbing.
 *
 * Tap selects the nearest point (tap it again to hide the tooltip). A long press or a horizontal drag scrubs
 * through the points, so a vertical scroll of a parent list keeps working. The selected point shows a vertical
 * indicator, dots on each series and a tooltip with the x label and each series' value.
 *
 * Give it a size with [modifier] (e.g. `Modifier.fillMaxWidth().height(200.dp)`); the minimum height is
 * [ChartDefaults.MinChartHeight].
 *
 * @param series the lines; all share x indices.
 * @param xLabels x axis label for an index (labels are skipped automatically when crowded).
 * @param yLabelFormatter Y axis tick labels.
 * @param tooltipFormatter values in the tooltip and in the accessibility summary (e.g. full money format).
 * @param tooltipXLabel title of the tooltip for an index.
 * @param showArea fill a gradient under each line.
 * @param animate animate the draw-in on first composition and when [series] changes.
 * @param onPointSelected called when the user selects a point (tap or scrub).
 * @param emptyText shown when there is no finite value.
 * @param band a range behind the lines; it belongs to the scale of the Y axis.
 */
@Composable
fun LineChart(
    series: List<LineSeries>,
    modifier: Modifier = Modifier,
    xLabels: (index: Int) -> String = { (it + 1).toString() },
    yLabelFormatter: (Double) -> String = ChartDefaults.compactFormatter(),
    tooltipFormatter: (Double) -> String = yLabelFormatter,
    tooltipXLabel: (index: Int) -> String = xLabels,
    showArea: Boolean = true,
    animate: Boolean = true,
    onPointSelected: ((index: Int) -> Unit)? = null,
    emptyText: String = stringResource(R.string.charts_empty),
    band: LineBand? = null,
) {
    val hasData = remember(series) { series.any { s -> s.values.any { it.isFinite() } } }
    if (!hasData) {
        ChartEmptyState(text = emptyText, modifier = modifier.defaultMinSize(minHeight = ChartDefaults.MinChartHeight))
    } else {
        LineChartContent(
            series = series,
            modifier = modifier,
            xLabels = xLabels,
            yLabelFormatter = yLabelFormatter,
            tooltipFormatter = tooltipFormatter,
            tooltipXLabel = tooltipXLabel,
            showArea = showArea,
            animate = animate,
            onPointSelected = onPointSelected,
            band = band,
        )
    }
}

/**
 * [LineChart] over dates: index `i` of every series belongs to `dates[i]`.
 *
 * @param dates x position dates, usually one per point of the longest series.
 * @param dateLabelFormatter x axis labels (default `7. 3.`).
 * @param tooltipDateFormatter tooltip title (default `7. 3. 2026`).
 */
@Composable
fun LineChart(
    series: List<LineSeries>,
    dates: List<LocalDate>,
    modifier: Modifier = Modifier,
    dateLabelFormatter: (LocalDate) -> String = ChartDefaults.axisDateFormatter(),
    tooltipDateFormatter: (LocalDate) -> String = ChartDefaults.tooltipDateFormatter(),
    yLabelFormatter: (Double) -> String = ChartDefaults.compactFormatter(),
    tooltipFormatter: (Double) -> String = yLabelFormatter,
    showArea: Boolean = true,
    animate: Boolean = true,
    onPointSelected: ((index: Int) -> Unit)? = null,
    emptyText: String = stringResource(R.string.charts_empty),
    band: LineBand? = null,
) {
    val axisLabel: (Int) -> String = remember(dates, dateLabelFormatter) {
        { index -> dates.getOrNull(index)?.let(dateLabelFormatter).orEmpty() }
    }
    val tooltipLabel: (Int) -> String = remember(dates, tooltipDateFormatter) {
        { index -> dates.getOrNull(index)?.let(tooltipDateFormatter).orEmpty() }
    }
    LineChart(
        series = series,
        modifier = modifier,
        xLabels = axisLabel,
        yLabelFormatter = yLabelFormatter,
        tooltipFormatter = tooltipFormatter,
        tooltipXLabel = tooltipLabel,
        showArea = showArea,
        animate = animate,
        onPointSelected = onPointSelected,
        emptyText = emptyText,
        band = band,
    )
}

/** Plot bounds shared between drawing and gesture handling (plain fields, written while drawing). */
private class LinePlotGeometry {
    var plotLeft = 0f
    var plotRight = 0f
    var count = 0

    fun indexAt(x: Float): Int {
        if (count <= 1) return 0
        val width = plotRight - plotLeft
        if (width <= 0f) return 0
        val t = ((x - plotLeft) / width).coerceIn(0f, 1f)
        return (t * (count - 1)).roundToInt()
    }
}

/** Cached paths of one series. */
private class SeriesPaths(
    val color: Color,
    val dashed: Boolean,
    val line: Path,
    val area: Path,
    val areaBrush: Brush?,
    val isolatedPoints: List<Offset>,
    val lastPoint: Offset?,
)

/** A positioned x axis label. */
private class AxisLabel(val layout: TextLayoutResult, val topLeft: Offset)

private const val MAX_HAPTIC_POINTS = 62

@Composable
private fun LineChartContent(
    series: List<LineSeries>,
    modifier: Modifier,
    xLabels: (Int) -> String,
    yLabelFormatter: (Double) -> String,
    tooltipFormatter: (Double) -> String,
    tooltipXLabel: (Int) -> String,
    showArea: Boolean,
    animate: Boolean,
    onPointSelected: ((index: Int) -> Unit)?,
    band: LineBand?,
) {
    val pointCount = remember(series) { series.maxOf { it.values.size } }
    val stats = remember(series) { series.map { finiteStats(it.values) } }
    val ticks = remember(stats, band) {
        val finite = stats.filterNotNull() + listOfNotNull(band?.let { finiteStats(it.low) }, band?.let { finiteStats(it.high) })
        niceTicks(finite.minOf { it.min }, finite.maxOf { it.max }, maxTicks = 5)
    }
    val textMeasurer = rememberTextMeasurer(32)
    val axisStyle = ChartDefaults.axisLabelStyle()
    val tooltipStyle = rememberTooltipStyle()
    val colorScheme = MaterialTheme.colorScheme
    val gridColor = colorScheme.outlineVariant
    val zeroColor = colorScheme.outline
    val indicatorColor = colorScheme.onSurfaceVariant
    val haptic = LocalHapticFeedback.current
    val geometry = remember { LinePlotGeometry() }
    val selected = remember { mutableIntStateOf(-1) }
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    val currentOnPointSelected by rememberUpdatedState(onPointSelected)

    LaunchedEffect(series, animate) {
        selected.intValue = -1
        if (animate) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 900, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(1f)
        }
    }

    val description = lineChartDescription(series, stats, pointCount, tooltipFormatter)

    Spacer(
        modifier = modifier
            .defaultMinSize(minWidth = 120.dp, minHeight = ChartDefaults.MinChartHeight)
            .semantics { contentDescription = description }
            .pointerInput(geometry, selected) {
                fun select(index: Int, tick: Boolean) {
                    if (selected.intValue == index) return
                    selected.intValue = index
                    if (tick && geometry.count <= MAX_HAPTIC_POINTS) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    currentOnPointSelected?.invoke(index)
                }
                detectTapAndScrubGestures(
                    onTap = { position ->
                        val index = geometry.indexAt(position.x)
                        if (selected.intValue == index) {
                            selected.intValue = -1
                        } else {
                            select(index, tick = false)
                        }
                    },
                    onScrubStart = { position, longPress ->
                        if (longPress) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        select(geometry.indexAt(position.x), tick = false)
                    },
                    onScrub = { position -> select(geometry.indexAt(position.x), tick = true) },
                    onScrubEnd = {},
                )
            }
            .drawWithCache {
                val dotInset = 6.dp.toPx()
                val labelGap = 8.dp.toPx()
                val gridStroke = 1.dp.toPx()
                val dotRadius = 4.dp.toPx()
                val haloRadius = 8.dp.toPx()
                val lineStroke = Stroke(
                    width = ChartDefaults.LineStrokeWidth.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                )
                // The round caps take a part of the gaps.
                val dashedStroke = Stroke(
                    width = lineStroke.width,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 8.dp.toPx()), 0f),
                )
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f)

                // Y axis labels and plot bounds.
                val yLayouts = ticks.map { textMeasurer.measure(yLabelFormatter(it), axisStyle, maxLines = 1) }
                val yLabelWidth = yLayouts.maxOf { it.size.width }.toFloat()
                val labelHeight = yLayouts.first().size.height.toFloat()
                val plotLeft = yLabelWidth + labelGap + dotInset
                val plotRight = max(size.width - dotInset, plotLeft + 1f)
                val plotTop = max(labelHeight / 2f, dotInset)
                val plotBottom = max(size.height - labelHeight - labelGap, plotTop + 1f)
                val plotHeight = plotBottom - plotTop
                val axisMin = ticks.first()
                val axisMax = ticks.last()
                val span = (axisMax - axisMin).takeIf { it > 0.0 } ?: 1.0
                geometry.plotLeft = plotLeft
                geometry.plotRight = plotRight
                geometry.count = pointCount

                fun xOf(index: Int): Float = if (pointCount <= 1) {
                    (plotLeft + plotRight) / 2f
                } else {
                    plotLeft + (plotRight - plotLeft) * index / (pointCount - 1)
                }

                fun yOf(value: Double): Float = plotBottom - ((value - axisMin) / span).toFloat() * plotHeight

                val tickYs = FloatArray(ticks.size) { yOf(ticks[it]) }
                val crossesZero = axisMin < 0.0 && axisMax > 0.0
                val baseY = yOf(0.0.coerceIn(axisMin, axisMax))

                // X axis labels, thinned out so they never overlap.
                val xLabelTop = plotBottom + labelGap
                val axisLabels = ArrayList<AxisLabel>()
                if (pointCount == 1) {
                    val layout = textMeasurer.measure(xLabels(0), axisStyle, maxLines = 1)
                    axisLabels += AxisLabel(layout, Offset(xOf(0) - layout.size.width / 2f, xLabelTop))
                } else if (pointCount > 1) {
                    val samples = min(pointCount, 12)
                    var widest = 0
                    for (k in 0 until samples) {
                        val index = if (samples == 1) 0 else k * (pointCount - 1) / (samples - 1)
                        widest = max(widest, textMeasurer.measure(xLabels(index), axisStyle, maxLines = 1).size.width)
                    }
                    val slot = (plotRight - plotLeft) / (pointCount - 1)
                    val stride = labelStride(slot, widest.toFloat(), 12.dp.toPx())
                    var previousRight = Float.NEGATIVE_INFINITY
                    for (index in 0 until pointCount step stride) {
                        val text = xLabels(index)
                        if (text.isEmpty()) continue
                        val layout = textMeasurer.measure(text, axisStyle, maxLines = 1)
                        val width = layout.size.width.toFloat()
                        val left = (xOf(index) - width / 2f).coerceIn(0f, max(0f, size.width - width))
                        if (left < previousRight + 4.dp.toPx()) continue
                        axisLabels += AxisLabel(layout, Offset(left, xLabelTop))
                        previousRight = left + width
                    }
                }

                // Series geometry.
                val areaAlpha = if (series.size > 1) 0.14f else 0.26f
                val zeroFraction = ((baseY - plotTop) / plotHeight).coerceIn(0f, 1f)
                val seriesPaths = series.map { s ->
                    val line = Path()
                    val area = Path()
                    val isolated = ArrayList<Offset>()
                    var lastPoint: Offset? = null
                    forEachFiniteRun(s.values) { start, end ->
                        val n = end - start
                        val xs = FloatArray(n) { xOf(start + it) }
                        val ys = FloatArray(n) { yOf(s.values[start + it]) }
                        if (n == 1) {
                            isolated += Offset(xs[0], ys[0])
                        } else {
                            val controls = monotoneControlPoints(xs, ys)
                            line.moveTo(xs[0], ys[0])
                            area.moveTo(xs[0], baseY)
                            area.lineTo(xs[0], ys[0])
                            for (k in 0 until n - 1) {
                                line.cubicTo(
                                    controls[4 * k], controls[4 * k + 1],
                                    controls[4 * k + 2], controls[4 * k + 3],
                                    xs[k + 1], ys[k + 1],
                                )
                                area.cubicTo(
                                    controls[4 * k], controls[4 * k + 1],
                                    controls[4 * k + 2], controls[4 * k + 3],
                                    xs[k + 1], ys[k + 1],
                                )
                            }
                            area.lineTo(xs[n - 1], baseY)
                            area.close()
                        }
                        lastPoint = Offset(xs[n - 1], ys[n - 1])
                    }
                    val brush = if (showArea) areaBrush(s.color, areaAlpha, zeroFraction, plotTop, plotBottom) else null
                    SeriesPaths(s.color, s.dashed, line, area, brush, isolated, lastPoint)
                }

                val bandPath = band?.takeIf { it.low.size == it.high.size && it.low.size > 1 }?.let { range ->
                    Path().apply {
                        moveTo(xOf(0), yOf(range.high[0]))
                        for (index in 1 until range.high.size) lineTo(xOf(index), yOf(range.high[index]))
                        for (index in range.low.indices.reversed()) lineTo(xOf(index), yOf(range.low[index]))
                        close()
                    }
                }

                onDrawBehind {
                    // Grid and Y labels.
                    for (k in ticks.indices) {
                        val y = tickYs[k]
                        if (!(crossesZero && ticks[k] == 0.0)) {
                            drawLine(
                                color = gridColor,
                                start = Offset(plotLeft - dotInset, y),
                                end = Offset(size.width, y),
                                strokeWidth = gridStroke,
                                pathEffect = dash,
                            )
                        }
                        val layout = yLayouts[k]
                        drawText(layout, topLeft = Offset(yLabelWidth - layout.size.width, y - layout.size.height / 2f))
                    }
                    if (crossesZero) {
                        drawLine(
                            color = zeroColor,
                            start = Offset(plotLeft - dotInset, baseY),
                            end = Offset(size.width, baseY),
                            strokeWidth = gridStroke * 1.5f,
                        )
                    }
                    for (label in axisLabels) drawText(label.layout, topLeft = label.topLeft)

                    // Lines, revealed from left to right.
                    val p = progress.value
                    val revealStart = plotLeft - dotInset
                    clipRect(left = 0f, top = 0f, right = revealStart + (size.width - revealStart) * p, bottom = size.height) {
                        if (bandPath != null) drawPath(bandPath, band.color, alpha = 0.2f)
                        for (paths in seriesPaths) {
                            if (paths.areaBrush != null) drawPath(paths.area, paths.areaBrush, alpha = p)
                        }
                        for (paths in seriesPaths) {
                            drawPath(paths.line, paths.color, style = if (paths.dashed) dashedStroke else lineStroke)
                            for (point in paths.isolatedPoints) drawCircle(paths.color, dotRadius, point)
                        }
                    }

                    val index = selected.intValue
                    if (index in 0 until pointCount) {
                        val x = xOf(index)
                        drawLine(
                            color = indicatorColor.copy(alpha = 0.7f),
                            start = Offset(x, plotTop),
                            end = Offset(x, plotBottom),
                            strokeWidth = gridStroke,
                        )
                        val entries = ArrayList<TooltipEntry>(series.size)
                        for (s in series) {
                            val value = s.values.getOrNull(index) ?: continue
                            if (!value.isFinite()) continue
                            val center = Offset(x, yOf(value))
                            drawCircle(s.color.copy(alpha = 0.24f), haloRadius, center)
                            drawCircle(s.color, dotRadius, center)
                            entries += TooltipEntry(s.color, s.label, tooltipFormatter(value))
                        }
                        if (band != null && index in band.low.indices) {
                            entries += TooltipEntry(band.color.copy(alpha = 0.4f), band.label, band.format(index))
                        }
                        drawChartTooltip(
                            textMeasurer = textMeasurer,
                            style = tooltipStyle,
                            title = tooltipXLabel(index),
                            entries = entries,
                            anchorX = x,
                            top = plotTop,
                        )
                    } else if (p >= 1f) {
                        for (paths in seriesPaths) {
                            val last = paths.lastPoint ?: continue
                            drawCircle(paths.color.copy(alpha = 0.2f), haloRadius * 0.8f, last)
                            drawCircle(paths.color, dotRadius * 0.9f, last)
                        }
                    }
                }
            },
    )
}

/** Vertical gradient that is strongest away from the baseline and fades to transparent at it. */
private fun areaBrush(color: Color, alpha: Float, zeroFraction: Float, top: Float, bottom: Float): Brush {
    val solid = color.copy(alpha = alpha)
    val clear = color.copy(alpha = 0f)
    return when {
        zeroFraction >= 0.999f -> Brush.verticalGradient(listOf(solid, clear), startY = top, endY = bottom)
        zeroFraction <= 0.001f -> Brush.verticalGradient(listOf(clear, solid), startY = top, endY = bottom)
        else -> Brush.verticalGradient(0f to solid, zeroFraction to clear, 1f to solid, startY = top, endY = bottom)
    }
}

/** Accessibility summary: number of points and min, max and last value of each series. */
@Composable
private fun lineChartDescription(
    series: List<LineSeries>,
    stats: List<FiniteStats?>,
    pointCount: Int,
    formatter: (Double) -> String,
): String {
    val summaries = series.mapIndexedNotNull { i, s ->
        val st = stats.getOrNull(i) ?: return@mapIndexedNotNull null
        if (s.label.isBlank()) {
            stringResource(
                R.string.charts_line_series_summary_unnamed,
                formatter(st.min),
                formatter(st.max),
                formatter(st.last),
            )
        } else {
            stringResource(
                R.string.charts_line_series_summary,
                s.label,
                formatter(st.min),
                formatter(st.max),
                formatter(st.last),
            )
        }
    }
    val points = pluralStringResource(R.plurals.charts_points, pointCount, pointCount)
    return stringResource(R.string.charts_line_content_description, points, summaries.joinToString(" "))
}
