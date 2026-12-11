package cz.vymak.lampyris.ui.charts

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Rounded linear progress bar for budgets with a smooth (spring) animation. When [overspent] the bar is full in
 * [overColor] with diagonal stripes, so the state is not conveyed by colour alone. Fills the available width.
 *
 * @param fraction spent / limit; values above 1 mean overspent.
 * @param overspent whether to show the overspent state (default: [fraction] > 1).
 * @param height bar height; the ends are fully rounded.
 * @param color indicator colour in the normal state.
 * @param trackColor colour of the remaining part (default surfaceContainerHigh, the brand's elevated surface).
 * @param overColor indicator colour when overspent.
 * @param overStripeColor colour of the diagonal stripes when overspent.
 * @param animate animate changes (and the initial fill from 0).
 * @param contentDescription accessibility text; default `Vyčerpáno 45 %` / `Překročeno, vyčerpáno 120 %`.
 */
@Composable
fun BudgetProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    overspent: Boolean = fraction > 1f,
    height: Dp = 10.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    overColor: Color = MaterialTheme.colorScheme.error,
    overStripeColor: Color = MaterialTheme.colorScheme.onError.copy(alpha = 0.3f),
    animate: Boolean = true,
    contentDescription: String? = null,
) {
    val safeFraction = if (fraction.isFinite()) fraction.coerceAtLeast(0f) else 0f
    val target = if (overspent) 1f else safeFraction.coerceIn(0f, 1f)
    val animated = remember { Animatable(if (animate) 0f else target) }
    LaunchedEffect(target, animate) {
        if (animate) {
            animated.animateTo(
                target,
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
            )
        } else {
            animated.snapTo(target)
        }
    }
    val barColor by animateColorAsState(
        targetValue = if (overspent) overColor else color,
        label = "budgetBarColor",
    )
    val stripes by animateFloatAsState(
        targetValue = if (overspent) 1f else 0f,
        label = "budgetBarStripes",
    )
    val percent = (safeFraction * 100f).roundToInt()
    val description = contentDescription ?: if (overspent) {
        stringResource(R.string.charts_progress_overspent, percent)
    } else {
        stringResource(R.string.charts_progress_spent, percent)
    }

    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                this.contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(current = safeFraction.coerceIn(0f, 1f), range = 0f..1f)
            }
            .drawWithCache {
                val barHeight = size.height
                val radius = CornerRadius(barHeight / 2f, barHeight / 2f)
                val stripeSpacing = 7.dp.toPx()
                val stripeWidth = 2.dp.toPx()
                val clip = Path().apply {
                    addRoundRect(RoundRect(Rect(Offset.Zero, size), radius))
                }
                onDrawBehind {
                    drawRoundRect(color = trackColor, cornerRadius = radius)
                    val filled = size.width * animated.value
                    if (filled > 0f) {
                        // Never narrower than the height, so tiny values still read as a rounded pill.
                        val width = min(size.width, max(filled, barHeight))
                        drawRoundRect(color = barColor, size = Size(width, barHeight), cornerRadius = radius)
                        if (stripes > 0f) {
                            val stripeColor = overStripeColor.copy(alpha = overStripeColor.alpha * stripes)
                            clipPath(clip) {
                                var x = -barHeight
                                while (x < width) {
                                    drawLine(
                                        color = stripeColor,
                                        start = Offset(x, barHeight),
                                        end = Offset(x + barHeight, 0f),
                                        strokeWidth = stripeWidth,
                                    )
                                    x += stripeSpacing
                                }
                            }
                        }
                    }
                }
            },
    )
}

/**
 * Circular progress (e.g. piggy bank savings) with a rounded animated arc and [content] in the middle.
 *
 * @param fraction progress 0..1 (values above 1 draw a full ring).
 * @param size diameter of the ring.
 * @param stroke ring thickness.
 * @param color progress colour.
 * @param trackColor colour of the remaining part.
 * @param animate animate changes (and the initial sweep from 0).
 * @param contentDescription accessibility text; default `Splněno 45 %`.
 * @param content centred content, e.g. the percentage.
 */
@Composable
fun ProgressRing(
    fraction: Float,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    stroke: Dp = 6.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    animate: Boolean = true,
    contentDescription: String? = null,
    content: @Composable () -> Unit = {},
) {
    val safeFraction = if (fraction.isFinite()) fraction.coerceAtLeast(0f) else 0f
    val target = safeFraction.coerceIn(0f, 1f)
    val animated = remember { Animatable(if (animate) 0f else target) }
    LaunchedEffect(target, animate) {
        if (animate) {
            animated.animateTo(
                target,
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
            )
        } else {
            animated.snapTo(target)
        }
    }
    val percent = (safeFraction * 100f).roundToInt()
    val description = contentDescription ?: stringResource(R.string.charts_ring_progress, percent)

    Box(
        modifier = modifier
            .size(size)
            .semantics {
                this.contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(current = target, range = 0f..1f)
            }
            .drawBehind {
                val strokePx = stroke.toPx()
                val canvas = this.size
                val diameter = (min(canvas.width, canvas.height) - strokePx).coerceAtLeast(1f)
                val topLeft = Offset((canvas.width - diameter) / 2f, (canvas.height - diameter) / 2f)
                val arcSize = Size(diameter, diameter)
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx),
                )
                val sweep = 360f * animated.value
                if (sweep > 0f) {
                    drawArc(
                        color = color,
                        startAngle = -90f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
