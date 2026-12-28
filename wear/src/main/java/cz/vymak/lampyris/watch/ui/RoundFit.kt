package cz.vymak.lampyris.watch.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/* The geometry of text on a round screen. Pure: no Android or Compose types. */

/** The size of a line of text once wrapped, in pixels. */
internal data class LineSize(val width: Int, val height: Int)

/**
 * The widths that [count] lines of text, stacked and centred in a circle of [diameter], may take so that none of them
 * reaches out of the circle; null when they do not all fit. [measure] gives the size of a line wrapped to a width, or
 * null when it cannot be that narrow (a word or an amount would break).
 *
 * A line far from the middle has less room, may wrap into more lines there and push the others further out, so the
 * widths only ever get narrower until everything holds.
 */
internal fun fitInCircle(count: Int, diameter: Int, measure: (index: Int, maxWidth: Int) -> LineSize?): List<Int>? {
    val widths = IntArray(count) { diameter }
    repeat(MAX_ROUNDS) {
        val sizes = widths.mapIndexed { index, width -> measure(index, width) ?: return null }
        val total = sizes.sumOf { it.height }
        if (total > diameter) return null
        var top = (diameter - total) / 2f
        var fits = true
        sizes.forEachIndexed { index, size ->
            val room = chord(diameter, top, top + size.height)
            if (size.width > room) {
                fits = false
                widths[index] = minOf(widths[index] - 1, room)
            }
            top += size.height
        }
        if (fits) return widths.toList()
        if (widths.any { it <= 0 }) return null
    }
    return null
}

/** Width of the widest box between [top] and [bottom] that stays inside a circle of [diameter]. */
internal fun chord(diameter: Int, top: Float, bottom: Float): Int {
    val radius = diameter / 2f
    val far = max(abs(top - radius), abs(bottom - radius))
    return if (far >= radius) 0 else (2 * sqrt(radius * radius - far * far)).toInt()
}

private const val MAX_ROUNDS = 12

/**
 * How visible a line of text in the box [left], [top], [right], [bottom] is on a round screen of [diameter]: 1 while all
 * of it is inside, less as a corner comes to the edge, 0 before the edge would cut into it.
 */
internal fun edgeAlpha(diameter: Float, left: Float, top: Float, right: Float, bottom: Float): Float {
    val radius = diameter / 2
    if (radius <= 0) return 1f
    val x = max(abs(left - radius), abs(right - radius))
    val y = max(abs(top - radius), abs(bottom - radius))
    return ((FADE_END - sqrt(x * x + y * y) / radius) / (FADE_END - FADE_START)).coerceIn(0f, 1f)
}

/** Where a line starts to fade and where it is gone, as a share of the radius its farthest corner has reached. */
private const val FADE_START = 0.96f
private const val FADE_END = 1.02f

/** How visible a line of text starting at [top] is under the time, which ends at [timeBottom]: 0 before they overlap. */
internal fun underTimeAlpha(top: Float, timeBottom: Float): Float =
    if (timeBottom <= 0) 1f else (1 + (top - timeBottom) / (timeBottom * TIME_FADE)).coerceIn(0f, 1f)

/** The line fades over this share of the height of the time, which has some room under its digits. */
private const val TIME_FADE = 0.2f

/**
 * The first line of a list without a title, as shares of the screen: this far from the top and at most this wide, it is
 * under the time and wholly visible, see [edgeAlpha].
 */
internal const val FIRST_LINE_TOP = 0.155f
internal const val FIRST_LINE_WIDTH = 0.66f

/** Space under the last line of a list, as a share of the screen: even the widest row is wholly visible above it. */
internal const val LAST_LINE_BOTTOM = 0.19f
