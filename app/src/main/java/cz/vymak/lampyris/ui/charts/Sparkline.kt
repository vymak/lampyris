package cz.vymak.lampyris.ui.charts

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Tiny trend line for cards: monotone smooth curve, optional gradient fill and a dot at the last value. No axes,
 * no interaction, no animation (cheap enough for list items). Non-finite values are skipped.
 *
 * Decorative by default; pass [contentDescription] when the trend is not described by nearby text.
 *
 * @param values data points in x order.
 * @param color line colour.
 * @param fill fill a fading gradient under the line.
 * @param strokeWidth line width.
 * @param showEndDot mark the last value with a dot.
 */
@Composable
fun Sparkline(
    values: List<Double>,
    color: Color,
    modifier: Modifier = Modifier,
    fill: Boolean = true,
    strokeWidth: Dp = 2.dp,
    showEndDot: Boolean = true,
    contentDescription: String? = null,
) {
    val points = remember(values) { values.filter { it.isFinite() } }
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    Spacer(
        modifier = modifier
            .defaultMinSize(minWidth = 64.dp, minHeight = 24.dp)
            .then(semanticsModifier)
            .drawWithCache {
                val strokePx = strokeWidth.toPx()
                val dotRadius = strokePx * 1.6f
                val inset = if (showEndDot) dotRadius else strokePx / 2f
                val left = inset
                val right = (size.width - inset).coerceAtLeast(left)
                val top = inset
                val bottom = (size.height - inset).coerceAtLeast(top)
                val n = points.size
                val line = Path()
                val area = Path()
                var last: Offset? = null
                if (n == 1) {
                    val y = (top + bottom) / 2f
                    line.moveTo(left, y)
                    line.lineTo(right, y)
                    last = Offset(right, y)
                } else if (n > 1) {
                    var min = points[0]
                    var max = points[0]
                    for (v in points) {
                        if (v < min) min = v
                        if (v > max) max = v
                    }
                    val span = max - min
                    val xs = FloatArray(n) { left + (right - left) * it / (n - 1) }
                    val ys = FloatArray(n) {
                        if (span > 0.0) {
                            bottom - ((points[it] - min) / span).toFloat() * (bottom - top)
                        } else {
                            (top + bottom) / 2f
                        }
                    }
                    val controls = monotoneControlPoints(xs, ys)
                    line.moveTo(xs[0], ys[0])
                    area.moveTo(xs[0], size.height)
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
                    area.lineTo(xs[n - 1], size.height)
                    area.close()
                    last = Offset(xs[n - 1], ys[n - 1])
                }
                val brush = Brush.verticalGradient(
                    listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0f)),
                    startY = top,
                    endY = size.height,
                )
                val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val endPoint = last

                onDrawBehind {
                    if (fill && n > 1) drawPath(area, brush)
                    if (n > 0) drawPath(line, color, style = stroke)
                    if (showEndDot && endPoint != null) {
                        drawCircle(color.copy(alpha = 0.25f), dotRadius * 1.8f, endPoint)
                        drawCircle(color, dotRadius, endPoint)
                    }
                }
            },
    )
}
