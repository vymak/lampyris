package cz.vymak.lampyris.ui.charts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One slice of a [DonutChart]. Slices with a non-positive or non-finite [value] are not drawn. */
@Immutable
data class DonutSlice(
    val label: String,
    val value: Double,
    val color: Color,
)

/**
 * Donut (ring) chart with small gaps between slices and an animated sweep. Tapping a slice selects it (the
 * selected slice is drawn thicker, the others are slightly dimmed); tapping it again, or the hole, clears the
 * selection. The selection is hoisted: pass [selectedIndex] and update it in [onSliceSelected].
 *
 * The chart is square (`aspectRatio(1f)`); give it a width or size with [modifier].
 *
 * @param slices the slices; indices in [selectedIndex] and [onSliceSelected] refer to this list.
 * @param thickness ring thickness; the selected slice is 30 % thicker.
 * @param selectedIndex currently selected slice or null.
 * @param onSliceSelected called with the tapped slice index, or null to clear the selection.
 * @param animate animate the sweep on first composition and when the values change.
 * @param roundedCaps draw slices with rounded ends.
 * @param gap visual gap between neighbouring slices.
 * @param trackColor ring colour shown when no slice has a positive value.
 * @param centerContent content in the hole, e.g. the total or the selected slice's amount.
 */
@Composable
fun DonutChart(
    slices: List<DonutSlice>,
    modifier: Modifier = Modifier,
    thickness: Dp = 28.dp,
    selectedIndex: Int? = null,
    onSliceSelected: (Int?) -> Unit = {},
    animate: Boolean = true,
    roundedCaps: Boolean = false,
    gap: Dp = 2.dp,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    centerContent: @Composable (selected: Int?) -> Unit = {},
) {
    val values = remember(slices) { slices.map { it.value } }
    val shares = remember(values) { percentageShares(values) }
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(values, animate) {
        if (animate) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 900, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(1f)
        }
    }
    val emphasis = slices.indices.map { i ->
        animateFloatAsState(
            targetValue = if (i == selectedIndex) 1f else 0f,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "donutSliceEmphasis",
        )
    }
    val anySelected = animateFloatAsState(
        targetValue = if (selectedIndex != null && selectedIndex in slices.indices) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "donutDim",
    )
    val geometry = remember { DonutGeometry() }
    val currentSelected by rememberUpdatedState(selectedIndex)
    val currentOnSliceSelected by rememberUpdatedState(onSliceSelected)
    val description = donutDescription(slices, shares, selectedIndex)

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .semantics { contentDescription = description }
            .pointerInput(geometry) {
                detectTapGestures(
                    onTap = { position ->
                        val angles = geometry.angles
                        val dx = position.x - geometry.center.x
                        val dy = position.y - geometry.center.y
                        val distance = sqrt(dx * dx + dy * dy)
                        val slack = 12.dp.toPx()
                        val inRing = distance >= geometry.radius - geometry.stroke / 2f - slack &&
                            distance <= geometry.radius + geometry.stroke / 2f + slack
                        val hit = if (angles != null && inRing) donutSliceAt(angles, clockwiseAngleFromTop(dx, dy)) else -1
                        currentOnSliceSelected(if (hit < 0 || hit == currentSelected) null else hit)
                    },
                )
            }
            .drawWithCache {
                val baseStroke = thickness.toPx()
                val selectedStroke = baseStroke * 1.3f
                val radius = ((min(size.width, size.height) - selectedStroke) / 2f).coerceAtLeast(1f)
                val center = Offset(size.width / 2f, size.height / 2f)
                val gapDegrees = Math.toDegrees((gap.toPx() / radius).toDouble()).toFloat()
                val capDegrees = if (roundedCaps) Math.toDegrees((baseStroke / 2f / radius).toDouble()).toFloat() else 0f
                val angles = donutAngles(values, gapDegrees + 2f * capDegrees)
                geometry.center = center
                geometry.radius = radius
                geometry.stroke = baseStroke
                geometry.angles = angles
                val arcTopLeft = Offset(center.x - radius, center.y - radius)
                val arcSize = Size(radius * 2f, radius * 2f)
                val hasSlices = angles.sweeps.any { it > 0f }
                val trackStroke = Stroke(width = baseStroke)

                onDrawBehind {
                    if (!hasSlices) {
                        drawCircle(color = trackColor, radius = radius, center = center, style = trackStroke)
                    } else {
                        val limit = 360f * progress.value
                        val dim = anySelected.value
                        for (i in values.indices) {
                            val sweep = angles.sweeps[i]
                            val start = angles.starts[i]
                            if (sweep <= 0f || start >= limit) continue
                            val visible = min(sweep, limit - start)
                            val e = emphasis.getOrNull(i)?.value ?: 0f
                            val strokeWidth = baseStroke + (selectedStroke - baseStroke) * e
                            val alpha = 1f - 0.4f * dim * (1f - e)
                            val color = slices[i].color
                            if (roundedCaps) {
                                val cap = Math.toDegrees((strokeWidth / 2f / radius).toDouble()).toFloat()
                                val drawSweep = visible - 2f * cap
                                if (drawSweep > 0f) {
                                    drawArc(
                                        color = color,
                                        startAngle = -90f + start + cap,
                                        sweepAngle = drawSweep,
                                        useCenter = false,
                                        topLeft = arcTopLeft,
                                        size = arcSize,
                                        alpha = alpha,
                                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                                    )
                                } else {
                                    // Too small for rounded ends: draw a dot in the middle of the slice.
                                    val mid = Math.toRadians((start + visible / 2f).toDouble())
                                    val point = Offset(
                                        center.x + radius * sin(mid).toFloat(),
                                        center.y - radius * cos(mid).toFloat(),
                                    )
                                    drawCircle(color = color, radius = strokeWidth / 2f, center = point, alpha = alpha)
                                }
                            } else {
                                drawArc(
                                    color = color,
                                    startAngle = -90f + start,
                                    sweepAngle = visible,
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    alpha = alpha,
                                    style = Stroke(width = strokeWidth),
                                )
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.padding(thickness + 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            centerContent(selectedIndex)
        }
    }
}

/** Ring geometry shared between drawing and tap handling (plain fields, written while drawing). */
private class DonutGeometry {
    var center = Offset.Zero
    var radius = 0f
    var stroke = 0f
    var angles: DonutAngles? = null
}

/** Accessibility summary: each drawn slice with its share, plus the selected slice. */
@Composable
private fun donutDescription(slices: List<DonutSlice>, shares: List<Int>, selectedIndex: Int?): String {
    val parts = slices.mapIndexedNotNull { i, slice ->
        if (slice.value.isFinite() && slice.value > 0.0) {
            val share = shares.getOrElse(i) { 0 }
            val shareText = if (share == 0) {
                stringResource(R.string.charts_percent_below, 1)
            } else {
                stringResource(R.string.charts_percent, share)
            }
            "${slice.label} $shareText"
        } else {
            null
        }
    }
    val base = stringResource(R.string.charts_donut_content_description, parts.joinToString(", "))
    val selected = selectedIndex?.let { slices.getOrNull(it) }
    return if (selected != null) {
        base + " " + stringResource(R.string.charts_donut_selected, selected.label)
    } else {
        base
    }
}
