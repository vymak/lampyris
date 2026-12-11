package cz.vymak.lampyris.ui.charts

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max

/** One row of a chart tooltip: colour swatch, optional series label and the formatted value. */
internal class TooltipEntry(val color: Color, val label: String, val value: String)

/**
 * Draws a tooltip bubble next to [anchorX]: to the right of it when it fits, otherwise to the left, always kept
 * inside [minX]..[maxX]. [anchorGap] is the horizontal distance between the anchor and the bubble.
 */
internal fun DrawScope.drawChartTooltip(
    textMeasurer: TextMeasurer,
    style: TooltipStyle,
    title: String,
    entries: List<TooltipEntry>,
    anchorX: Float,
    top: Float,
    minX: Float = 0f,
    maxX: Float = size.width,
    anchorGap: Float = 12.dp.toPx(),
) {
    if (title.isEmpty() && entries.isEmpty()) return
    val padH = 12.dp.toPx()
    val padV = 8.dp.toPx()
    val rowGap = 4.dp.toPx()
    val dotRadius = 4.dp.toPx()
    val dotGap = 8.dp.toPx()
    val columnGap = 16.dp.toPx()
    val corner = 12.dp.toPx()
    val maxLabelWidth = (size.width * 0.4f).toInt().coerceAtLeast(1)

    val titleLayout = if (title.isNotEmpty()) {
        textMeasurer.measure(title, style.titleStyle, maxLines = 1)
    } else {
        null
    }
    val labelLayouts = ArrayList<TextLayoutResult?>(entries.size)
    val valueLayouts = ArrayList<TextLayoutResult>(entries.size)
    var labelsWidth = 0
    var valuesWidth = 0
    for (entry in entries) {
        val label = if (entry.label.isNotBlank()) {
            textMeasurer.measure(
                entry.label,
                style.labelStyle,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                constraints = Constraints(maxWidth = maxLabelWidth),
            )
        } else {
            null
        }
        val value = textMeasurer.measure(entry.value, style.valueStyle, maxLines = 1)
        labelLayouts += label
        valueLayouts += value
        labelsWidth = max(labelsWidth, label?.size?.width ?: 0)
        valuesWidth = max(valuesWidth, value.size.width)
    }
    val rowsWidth = if (entries.isEmpty()) {
        0f
    } else {
        2 * dotRadius + dotGap + labelsWidth + (if (labelsWidth > 0) columnGap else 0f) + valuesWidth
    }
    val contentWidth = max((titleLayout?.size?.width ?: 0).toFloat(), rowsWidth)
    val width = contentWidth + 2 * padH
    var height = 2 * padV
    if (titleLayout != null) height += titleLayout.size.height
    if (titleLayout != null && entries.isNotEmpty()) height += rowGap
    for (i in entries.indices) {
        height += rowHeight(labelLayouts[i], valueLayouts[i])
        if (i > 0) height += rowGap
    }

    var left = anchorX + anchorGap
    if (left + width > maxX) left = anchorX - anchorGap - width
    left = left.coerceIn(minX, max(minX, maxX - width))

    drawRoundRect(
        color = style.container,
        topLeft = Offset(left, top),
        size = Size(width, height),
        cornerRadius = CornerRadius(corner, corner),
    )
    var y = top + padV
    if (titleLayout != null) {
        drawText(titleLayout, topLeft = Offset(left + padH, y))
        y += titleLayout.size.height + rowGap
    }
    for (i in entries.indices) {
        val label = labelLayouts[i]
        val value = valueLayouts[i]
        val rowHeight = rowHeight(label, value)
        val centerY = y + rowHeight / 2f
        val dotCenter = Offset(left + padH + dotRadius, centerY)
        // A ring in the content colour keeps the swatch visible on the inverse surface for any series colour.
        drawCircle(color = style.content, radius = dotRadius + 1.dp.toPx(), center = dotCenter)
        drawCircle(color = entries[i].color, radius = dotRadius, center = dotCenter)
        if (label != null) {
            drawText(
                label,
                topLeft = Offset(left + padH + 2 * dotRadius + dotGap, centerY - label.size.height / 2f),
            )
        }
        drawText(
            value,
            topLeft = Offset(left + width - padH - value.size.width, centerY - value.size.height / 2f),
        )
        y += rowHeight + rowGap
    }
}

private fun rowHeight(label: TextLayoutResult?, value: TextLayoutResult): Float =
    max(label?.size?.height ?: 0, value.size.height).toFloat()

private enum class GestureStart { Tap, Drag, LongPress, Cancel }

/**
 * Tap and scrub gestures that cooperate with a vertically scrolling parent: scrubbing starts only after a long
 * press or a mostly horizontal drag beyond the touch slop; a vertical drag is left to the parent.
 *
 * [onScrubStart] gets the position and whether the scrub started with a long press; [onScrub] gets every later
 * position until the pointer is released, then [onScrubEnd] is called.
 */
internal suspend fun PointerInputScope.detectTapAndScrubGestures(
    onTap: (Offset) -> Unit,
    onScrubStart: (position: Offset, longPress: Boolean) -> Unit,
    onScrub: (Offset) -> Unit,
    onScrubEnd: () -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var lastPosition = down.position
        val start = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            awaitGestureStart(down.id, viewConfiguration.touchSlop) { lastPosition = it }
        } ?: GestureStart.LongPress
        when (start) {
            GestureStart.Tap -> onTap(down.position)
            GestureStart.Cancel -> Unit
            GestureStart.Drag, GestureStart.LongPress -> {
                onScrubStart(lastPosition, start == GestureStart.LongPress)
                trackScrub(down.id, onScrub)
                onScrubEnd()
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitGestureStart(
    pointerId: PointerId,
    touchSlop: Float,
    onMove: (Offset) -> Unit,
): GestureStart {
    var dx = 0f
    var dy = 0f
    var result: GestureStart? = null
    while (result == null) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == pointerId }
        if (change == null) {
            result = GestureStart.Cancel
        } else if (change.changedToUpIgnoreConsumed()) {
            result = if (change.isConsumed) {
                GestureStart.Cancel
            } else {
                change.consume()
                GestureStart.Tap
            }
        } else if (change.isConsumed) {
            result = GestureStart.Cancel
        } else {
            val delta = change.positionChange()
            dx += delta.x
            dy += delta.y
            onMove(change.position)
            if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                change.consume()
                result = GestureStart.Drag
            } else if (abs(dy) > touchSlop) {
                result = GestureStart.Cancel
            } else {
                // Give a parent (for example a vertically scrolling list) the chance to claim the gesture first.
                val finalEvent = awaitPointerEvent(PointerEventPass.Final)
                if (finalEvent.changes.any { it.id == pointerId && it.isConsumed }) {
                    result = GestureStart.Cancel
                }
            }
        }
    }
    return result
}

private suspend fun AwaitPointerEventScope.trackScrub(pointerId: PointerId, onScrub: (Offset) -> Unit) {
    var tracking = true
    while (tracking) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == pointerId }
        if (change == null || !change.pressed) {
            change?.consume()
            tracking = false
        } else {
            if (change.positionChange() != Offset.Zero) onScrub(change.position)
            change.consume()
        }
    }
}

/** Calls [block] with `start` (inclusive) and `end` (exclusive) of every run of finite values. */
internal inline fun forEachFiniteRun(values: List<Double>, block: (start: Int, end: Int) -> Unit) {
    val n = values.size
    var i = 0
    while (i < n) {
        while (i < n && !values[i].isFinite()) i++
        val start = i
        while (i < n && values[i].isFinite()) i++
        if (i > start) block(start, i)
    }
}
