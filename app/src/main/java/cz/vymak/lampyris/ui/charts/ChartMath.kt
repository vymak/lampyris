package cz.vymak.lampyris.ui.charts

import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sign

/*
 * Pure chart math. No Android or Compose dependencies, so everything here is unit tested on the JVM.
 */

private val NICE_FRACTIONS = arrayOf(
    BigDecimal.ONE,
    BigDecimal("2"),
    BigDecimal("2.5"),
    BigDecimal("5"),
    BigDecimal.TEN,
)

/** Small tolerance against floating point noise when snapping values to tick multiples. */
private const val SNAP_EPSILON = 1e-9

/** Safety limit for the step search in [niceTicks]. */
private const val MAX_STEP_ITERATIONS = 64

/**
 * Smallest "nice" step (1, 2, 2.5 or 5 x 10^n) that is greater than or equal to [raw].
 * Returns 1.0 for non-positive or non-finite input.
 */
fun niceStep(raw: Double): Double = niceStepDecimal(raw).toDouble()

private fun niceStepDecimal(raw: Double): BigDecimal {
    if (!raw.isFinite() || raw <= 0.0) return BigDecimal.ONE
    val exponent = floor(log10(raw)).toInt()
    val magnitude = BigDecimal.ONE.scaleByPowerOfTen(exponent)
    val fraction = raw / magnitude.toDouble()
    val nice = NICE_FRACTIONS.firstOrNull { it.toDouble() >= fraction * (1.0 - 1e-12) } ?: BigDecimal.TEN
    return nice.multiply(magnitude)
}

/** The next larger nice step after [step]. */
private fun nextNiceStep(step: BigDecimal): BigDecimal = niceStepDecimal(step.toDouble() * (1.0 + 1e-9))

/**
 * Rounded axis ticks for the value range [min]..[max].
 *
 * The step is 1, 2, 2.5 or 5 x 10^n, the ticks are evenly spaced multiples of it, the first tick is <= [min] and the
 * last tick is >= [max], and there are between 2 and [maxTicks] ticks. A zero-height range (all values equal) is
 * widened by 10 % (or to 0..1 for zero), non-finite bounds are ignored (both non-finite gives 0..1). The result
 * never contains NaN or -0.0.
 */
fun niceTicks(min: Double, max: Double, maxTicks: Int = 5): List<Double> {
    val limit = maxTicks.coerceAtLeast(2)
    var lo = when {
        min.isFinite() -> min
        max.isFinite() -> max
        else -> 0.0
    }
    var hi = if (max.isFinite()) max else lo
    if (lo > hi) {
        val swap = lo
        lo = hi
        hi = swap
    }
    if (lo == hi) {
        if (lo == 0.0) {
            hi = 1.0
        } else {
            val pad = abs(lo) * 0.1
            lo -= pad
            hi += pad
        }
    }
    val range = hi - lo
    if (!range.isFinite() || range <= 0.0) return listOf(normalizeZero(lo), normalizeZero(lo + 1.0))

    var step = niceStepDecimal(range / (limit - 1))
    repeat(MAX_STEP_ITERATIONS) {
        val stepValue = step.toDouble()
        val firstIndex = floor(lo / stepValue + SNAP_EPSILON)
        var lastIndex = ceil(hi / stepValue - SNAP_EPSILON)
        if (lastIndex <= firstIndex) lastIndex = firstIndex + 1.0
        val count = lastIndex - firstIndex + 1.0
        if (count <= limit) {
            val ticks = ArrayList<Double>(count.toInt())
            for (k in 0 until count.toInt()) {
                val tick = BigDecimal(firstIndex + k).multiply(step).toDouble()
                ticks += normalizeZero(tick)
            }
            val distinct = ticks.distinct()
            return if (distinct.size >= 2) distinct else listOf(normalizeZero(lo), normalizeZero(hi))
        }
        step = nextNiceStep(step)
    }
    return listOf(normalizeZero(lo), normalizeZero(hi))
}

private fun normalizeZero(value: Double): Double = if (value == 0.0) 0.0 else value

/**
 * Tangents (dy/dx) of a monotone cubic Hermite interpolation through the points ([xs], [ys]) using Steffen's method:
 * between two neighbouring points the curve never leaves their y range, so it never overshoots the data.
 * [xs] must be increasing; segments with non-positive width are treated as flat.
 */
fun monotoneTangents(xs: FloatArray, ys: FloatArray): FloatArray {
    val n = min(xs.size, ys.size)
    val tangents = FloatArray(n)
    if (n < 2) return tangents
    if (n == 2) {
        val slope = slope(xs, ys, 0)
        tangents[0] = slope
        tangents[1] = slope
        return tangents
    }
    for (i in 1 until n - 1) {
        val h0 = xs[i] - xs[i - 1]
        val h1 = xs[i + 1] - xs[i]
        val s0 = slope(xs, ys, i - 1)
        val s1 = slope(xs, ys, i)
        val p = if (h0 + h1 > 0f) (s0 * h1 + s1 * h0) / (h0 + h1) else 0f
        tangents[i] = (sign(s0) + sign(s1)) * min(min(abs(s0), abs(s1)), 0.5f * abs(p))
    }
    tangents[0] = endTangent(slope(xs, ys, 0), tangents[1])
    tangents[n - 1] = endTangent(slope(xs, ys, n - 2), tangents[n - 2])
    return tangents
}

private fun slope(xs: FloatArray, ys: FloatArray, segment: Int): Float {
    val dx = xs[segment + 1] - xs[segment]
    return if (dx > 0f) (ys[segment + 1] - ys[segment]) / dx else 0f
}

/** One-sided end tangent; stays within 0.5..1.5 x the end segment slope, so the end segments stay monotone. */
private fun endTangent(segmentSlope: Float, neighbourTangent: Float): Float =
    (3f * segmentSlope - neighbourTangent) / 2f

/**
 * Cubic Bezier control points of the monotone interpolation through ([xs], [ys]) (see [monotoneTangents]).
 * For each segment `i` in `0 until n - 1` the result holds `c1x, c1y, c2x, c2y` at offset `4 * i`; the segment
 * starts at point `i` and ends at point `i + 1`. Returns an empty array for fewer than two points.
 */
fun monotoneControlPoints(xs: FloatArray, ys: FloatArray): FloatArray {
    val n = min(xs.size, ys.size)
    if (n < 2) return FloatArray(0)
    val tangents = monotoneTangents(xs, ys)
    val result = FloatArray(4 * (n - 1))
    for (i in 0 until n - 1) {
        val third = (xs[i + 1] - xs[i]) / 3f
        result[4 * i] = xs[i] + third
        result[4 * i + 1] = ys[i] + tangents[i] * third
        result[4 * i + 2] = xs[i + 1] - third
        result[4 * i + 3] = ys[i + 1] - tangents[i + 1] * third
    }
    return result
}

/**
 * Whole percentages of the positive [values] computed with the largest remainder method, so they sum to exactly
 * 100 when at least one value is positive. Non-positive and non-finite values get 0; all zero when nothing is
 * positive. The result has the same size and order as [values].
 */
fun percentageShares(values: List<Double>): List<Int> {
    val positive = DoubleArray(values.size) { val v = values[it]; if (v.isFinite() && v > 0.0) v else 0.0 }
    val maxValue = positive.maxOrNull() ?: 0.0
    if (maxValue <= 0.0) return List(values.size) { 0 }
    // Scale by the maximum first so that huge values cannot overflow the total.
    val scaled = DoubleArray(positive.size) { positive[it] / maxValue }
    val total = scaled.sum()
    val raw = DoubleArray(scaled.size) { scaled[it] / total * 100.0 }
    val result = IntArray(raw.size) { floor(raw[it]).toInt() }
    var remaining = 100 - result.sum()
    val order = raw.indices
        .filter { positive[it] > 0.0 }
        .sortedWith(
            compareByDescending<Int> { raw[it] - result[it] }
                .thenByDescending { raw[it] }
                .thenBy { it },
        )
    var k = 0
    while (remaining > 0 && order.isNotEmpty()) {
        result[order[k % order.size]]++
        remaining--
        k++
    }
    return result.toList()
}

/**
 * [percentageShares] as fractions 0..1 (e.g. for [LegendItem.share]). A positive value whose whole percentage is 0
 * gets a tiny positive fraction (below 0.005) instead of 0, so the legend shows it as "< 1 %" rather than "0 %".
 */
fun shareFractions(values: List<Double>): List<Float> {
    val percents = percentageShares(values)
    return percents.mapIndexed { i, percent ->
        val value = values[i]
        if (percent == 0 && value.isFinite() && value > 0.0) TINY_SHARE else percent / 100f
    }
}

/** Share of a positive value that rounds to 0 %: positive, but below half a percent. */
private const val TINY_SHARE = 0.001f

/**
 * Angle in degrees in [0, 360) of the vector ([dx], [dy]) in screen coordinates (y grows downwards), measured
 * clockwise from 12 o'clock.
 */
fun clockwiseAngleFromTop(dx: Float, dy: Float): Float {
    val degrees = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat()
    val normalized = if (degrees < 0f) degrees + 360f else degrees
    return if (normalized >= 360f) normalized - 360f else normalized
}

/**
 * Layout of donut slices in degrees, clockwise from 12 o'clock. Slices without a positive value have sweep 0.
 * Every drawn slice is followed by [gap] degrees of empty space (half before the slice and half after it).
 */
class DonutAngles(
    /** Start angle of each slice (index as in the input list). */
    val starts: FloatArray,
    /** Sweep of each slice; 0 for ignored (non-positive) values. */
    val sweeps: FloatArray,
    /** Gap between neighbouring slices actually used (0 for fewer than two slices). */
    val gap: Float,
)

/**
 * Splits the circle among the positive [values] proportionally, leaving [gapDegrees] between slices (the gap is
 * limited so that gaps take at most half of the circle).
 */
fun donutAngles(values: List<Double>, gapDegrees: Float = 0f): DonutAngles {
    val n = values.size
    val starts = FloatArray(n)
    val sweeps = FloatArray(n)
    val positive = values.indices.filter { values[it].isFinite() && values[it] > 0.0 }
    if (positive.isEmpty()) return DonutAngles(starts, sweeps, 0f)
    val maxValue = positive.maxOf { values[it] }
    val total = positive.sumOf { values[it] / maxValue }
    val gap = if (positive.size > 1) gapDegrees.coerceIn(0f, 180f / positive.size) else 0f
    val available = 360f - gap * positive.size
    var cursor = 0f
    for (i in positive) {
        val sweep = (values[i] / maxValue / total * available).toFloat()
        starts[i] = cursor + gap / 2f
        sweeps[i] = sweep
        cursor += sweep + gap
    }
    return DonutAngles(starts, sweeps, gap)
}

/**
 * Index of the slice at [angle] (degrees clockwise from 12 o'clock); each slice owns its sweep plus half of the
 * gaps around it. Returns -1 when no slice has a positive sweep.
 */
fun donutSliceAt(angles: DonutAngles, angle: Float): Int {
    val normalized = ((angle % 360f) + 360f) % 360f
    var lastDrawn = -1
    for (i in angles.sweeps.indices) {
        val sweep = angles.sweeps[i]
        if (sweep <= 0f) continue
        lastDrawn = i
        val binStart = angles.starts[i] - angles.gap / 2f
        val binEnd = angles.starts[i] + sweep + angles.gap / 2f
        if (normalized >= binStart && normalized < binEnd) return i
    }
    return lastDrawn
}

/**
 * How many slots one label needs: draw every n-th label so that labels of [labelWidth] plus [minGap] fit into
 * slots of [slotWidth] (the distance between neighbouring x positions). At least 1.
 */
fun labelStride(slotWidth: Float, labelWidth: Float, minGap: Float): Int {
    if (slotWidth <= 0f || !slotWidth.isFinite()) return 1
    val needed = (labelWidth + minGap).coerceAtLeast(0f)
    return ceil(needed / slotWidth).toInt().coerceAtLeast(1)
}

/** Minimum, maximum and last finite value of a series. */
data class FiniteStats(val min: Double, val max: Double, val last: Double)

/** [FiniteStats] of the finite [values], or null when there is none. */
fun finiteStats(values: List<Double>): FiniteStats? {
    var min = Double.POSITIVE_INFINITY
    var max = Double.NEGATIVE_INFINITY
    var last = Double.NaN
    for (value in values) {
        if (!value.isFinite()) continue
        if (value < min) min = value
        if (value > max) max = value
        last = value
    }
    return if (last.isNaN()) null else FiniteStats(min, max, last)
}

/**
 * Compact number formatter for chart axes: `950`, `1,5 tis.`, `12 mil.`, `3,25 mld.` (at most two decimals,
 * non-breaking space before the suffix). Not thread-safe (it holds a [DecimalFormat]); use it on one thread.
 */
class CompactNumberFormatter(
    locale: Locale,
    private val thousands: String,
    private val millions: String,
    private val billions: String,
    /** Between the number and the suffix: a no-break space in Czech ("1,5 tis."), nothing in English ("1.5k"). */
    private val separator: String = " ",
) : (Double) -> String {

    private val format = DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(locale))

    override fun invoke(value: Double): String {
        if (!value.isFinite()) return "–"
        if (abs(value) < 0.005) return format.format(0.0)
        var scaled = value
        var tier = 0
        while (tier < 3 && abs(scaled) >= 999.995) {
            scaled /= 1000.0
            tier++
        }
        val number = format.format(scaled)
        return when (tier) {
            0 -> number
            1 -> "$number$separator$thousands"
            2 -> "$number$separator$millions"
            else -> "$number$separator$billions"
        }
    }
}
