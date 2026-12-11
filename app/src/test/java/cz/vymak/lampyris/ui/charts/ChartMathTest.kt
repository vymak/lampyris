package cz.vymak.lampyris.ui.charts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

class ChartMathTest {

    // --- niceStep / niceTicks ---

    @Test
    fun niceStepPicksTheNextNiceNumber() {
        assertEquals(1.0, niceStep(0.7), 1e-12)
        assertEquals(1.0, niceStep(1.0), 1e-12)
        assertEquals(2.0, niceStep(1.2), 1e-12)
        assertEquals(2.5, niceStep(2.2), 1e-12)
        assertEquals(5.0, niceStep(3.0), 1e-12)
        assertEquals(10.0, niceStep(7.0), 1e-12)
        assertEquals(0.05, niceStep(0.03), 1e-12)
        assertEquals(2000.0, niceStep(1200.0), 1e-9)
    }

    @Test
    fun niceTicksForSimpleRanges() {
        assertEquals(listOf(0.0, 25.0, 50.0, 75.0, 100.0), niceTicks(0.0, 100.0, 5))
        assertEquals(listOf(0.0, 25.0, 50.0, 75.0, 100.0), niceTicks(3.0, 97.0, 5))
        assertEquals(listOf(0.0, 250.0, 500.0, 750.0, 1000.0), niceTicks(0.0, 1000.0, 5))
    }

    @Test
    fun niceTicksAcrossZero() {
        val ticks = niceTicks(-120.0, 340.0, 5)
        assertEquals(listOf(-200.0, 0.0, 200.0, 400.0), ticks)
        assertTrue(ticks.contains(0.0))
    }

    @Test
    fun niceTicksForNegativeOnlyValues() {
        assertEquals(listOf(-1000.0, -500.0, 0.0), niceTicks(-950.0, -10.0, 4))
    }

    @Test
    fun niceTicksForEqualValues() {
        val ticks = niceTicks(5.0, 5.0, 5)
        assertEquals(listOf(4.5, 4.75, 5.0, 5.25, 5.5), ticks)

        val zeros = niceTicks(0.0, 0.0, 5)
        assertEquals(listOf(0.0, 0.25, 0.5, 0.75, 1.0), zeros)
    }

    @Test
    fun niceTicksForHugeValues() {
        assertEquals(listOf(0.0, 1e9, 2e9, 3e9, 4e9), niceTicks(0.0, 3.2e9, 5))
    }

    @Test
    fun niceTicksSwapsReversedBounds() {
        assertEquals(niceTicks(0.0, 100.0, 5), niceTicks(100.0, 0.0, 5))
    }

    @Test
    fun niceTicksNeverReturnNaN() {
        val inputs = listOf(
            Double.NaN to Double.NaN,
            Double.NaN to 10.0,
            -3.0 to Double.NaN,
            Double.NEGATIVE_INFINITY to Double.POSITIVE_INFINITY,
        )
        for ((min, max) in inputs) {
            val ticks = niceTicks(min, max, 5)
            assertTrue(ticks.size >= 2, "too few ticks for $min..$max: $ticks")
            assertTrue(ticks.all { it.isFinite() }, "non-finite tick for $min..$max: $ticks")
        }
    }

    @Test
    fun niceTicksNeverContainNegativeZero() {
        val ticks = niceTicks(-0.0001, 0.0, 5)
        assertTrue(ticks.none { it == 0.0 && 1.0 / it < 0.0 }, "negative zero in $ticks")
    }

    @Test
    fun niceTicksPropertiesOnRandomRanges() {
        val random = Random(42)
        repeat(2000) {
            val magnitude = 10.0.pow(random.nextInt(14) - 4)
            val a = (random.nextDouble() * 2.0 - 1.0) * magnitude
            val b = a + random.nextDouble() * magnitude * (if (random.nextBoolean()) 1.0 else 0.01)
            val maxTicks = 3 + random.nextInt(5)
            val ticks = niceTicks(a, b, maxTicks)
            val lo = minOf(a, b)
            val hi = maxOf(a, b)

            assertTrue(ticks.size in 2..maxTicks, "count ${ticks.size} for $lo..$hi max $maxTicks")
            val step = ticks[1] - ticks[0]
            val tolerance = step * 1e-6
            assertTrue(step > 0.0, "step $step for $lo..$hi")
            assertTrue(ticks.first() <= lo + tolerance, "first ${ticks.first()} > $lo")
            assertTrue(ticks.last() >= hi - tolerance, "last ${ticks.last()} < $hi")
            for (i in 1 until ticks.size) {
                assertEquals(step, ticks[i] - ticks[i - 1], tolerance, "uneven ticks $ticks")
            }
            val fraction = step / 10.0.pow(floor(log10(step)))
            assertTrue(
                listOf(1.0, 2.0, 2.5, 5.0, 10.0).any { abs(it - fraction) < 1e-6 },
                "step $step is not nice ($ticks)",
            )
        }
    }

    // --- monotone cubic interpolation ---

    @Test
    fun monotoneTangentsOfLinearDataAreTheSlope() {
        val xs = floatArrayOf(0f, 1f, 2f, 3f, 4f)
        val ys = floatArrayOf(0f, 2f, 4f, 6f, 8f)
        val tangents = monotoneTangents(xs, ys)
        for (t in tangents) assertEquals(2f, t, 1e-5f)
    }

    @Test
    fun monotoneControlPointsOfTwoPointsLieOnTheLine() {
        val controls = monotoneControlPoints(floatArrayOf(0f, 3f), floatArrayOf(0f, 3f))
        assertEquals(4, controls.size)
        assertEquals(1f, controls[0], 1e-5f)
        assertEquals(1f, controls[1], 1e-5f)
        assertEquals(2f, controls[2], 1e-5f)
        assertEquals(2f, controls[3], 1e-5f)
    }

    @Test
    fun monotoneControlPointsHandleTooFewPoints() {
        assertEquals(0, monotoneControlPoints(floatArrayOf(), floatArrayOf()).size)
        assertEquals(0, monotoneControlPoints(floatArrayOf(1f), floatArrayOf(5f)).size)
        assertEquals(1, monotoneTangents(floatArrayOf(1f), floatArrayOf(5f)).size)
    }

    @Test
    fun monotoneControlPointsNeverOvershoot() {
        val xs = floatArrayOf(0f, 1f, 2f, 3f, 4f, 5f, 6f)
        val ys = floatArrayOf(0f, 0f, 10f, 10f, 2f, 8f, 8f)
        assertNoOvershoot(xs, ys)
        // A flat segment stays flat.
        val controls = monotoneControlPoints(xs, ys)
        assertEquals(0f, controls[1], 1e-5f)
        assertEquals(0f, controls[3], 1e-5f)
    }

    @Test
    fun monotoneControlPointsNeverOvershootOnRandomData() {
        val random = Random(7)
        repeat(500) {
            val n = 2 + random.nextInt(30)
            var x = 0f
            val xs = FloatArray(n) { x += 1f + random.nextFloat() * 20f; x }
            val ys = FloatArray(n) { (random.nextFloat() * 2f - 1f) * 1000f }
            assertNoOvershoot(xs, ys)
        }
    }

    @Test
    fun monotoneDataGivesMonotoneControlPoints() {
        val random = Random(11)
        repeat(200) {
            val n = 3 + random.nextInt(20)
            var y = 0f
            val xs = FloatArray(n) { it * 10f }
            val ys = FloatArray(n) { y += random.nextFloat() * 50f; y }
            val controls = monotoneControlPoints(xs, ys)
            for (i in 0 until n - 1) {
                assertTrue(controls[4 * i + 1] >= ys[i] - 1e-3f)
                assertTrue(controls[4 * i + 3] <= ys[i + 1] + 1e-3f)
                // Sample the Bezier segment: y must never decrease.
                var previous = ys[i]
                for (step in 1..50) {
                    val t = step / 50f
                    val u = 1f - t
                    val y = u * u * u * ys[i] + 3f * u * u * t * controls[4 * i + 1] +
                        3f * u * t * t * controls[4 * i + 3] + t * t * t * ys[i + 1]
                    assertTrue(y >= previous - 1e-2f, "segment $i decreases at t=$t: $previous -> $y")
                    previous = y
                }
            }
        }
    }

    private fun assertNoOvershoot(xs: FloatArray, ys: FloatArray) {
        val controls = monotoneControlPoints(xs, ys)
        assertEquals(4 * (xs.size - 1), controls.size)
        for (i in 0 until xs.size - 1) {
            val low = minOf(ys[i], ys[i + 1]) - 1e-3f
            val high = maxOf(ys[i], ys[i + 1]) + 1e-3f
            val c1y = controls[4 * i + 1]
            val c2y = controls[4 * i + 3]
            assertTrue(c1y in low..high, "segment $i: c1y $c1y outside $low..$high")
            assertTrue(c2y in low..high, "segment $i: c2y $c2y outside $low..$high")
            assertTrue(controls[4 * i] in xs[i]..xs[i + 1])
            assertTrue(controls[4 * i + 2] in xs[i]..xs[i + 1])
        }
    }

    // --- percentage shares ---

    @Test
    fun percentageSharesSumToHundred() {
        assertEquals(listOf(34, 33, 33), percentageShares(listOf(1.0, 1.0, 1.0)))
        assertEquals(listOf(67, 33), percentageShares(listOf(2.0, 1.0)))
        assertEquals(listOf(100, 0), percentageShares(listOf(1000.0, 1.0)))
    }

    @Test
    fun percentageSharesIgnoreNonPositiveValues() {
        assertEquals(listOf(0, 0, 100), percentageShares(listOf(0.0, -5.0, 10.0)))
        assertEquals(listOf(0, 50, 50), percentageShares(listOf(Double.NaN, 3.0, 3.0)))
        assertEquals(listOf(0, 0), percentageShares(listOf(0.0, -1.0)))
        assertEquals(emptyList<Int>(), percentageShares(emptyList()))
    }

    @Test
    fun percentageSharesOnRandomData() {
        val random = Random(3)
        repeat(1000) {
            val values = List(1 + random.nextInt(12)) { random.nextDouble() * 10_000.0 }
            val shares = percentageShares(values)
            assertEquals(100, shares.sum(), "shares $shares of $values")
            assertTrue(shares.all { it in 0..100 })
        }
    }

    @Test
    fun percentageSharesOfHugeValues() {
        assertEquals(listOf(50, 50), percentageShares(listOf(Double.MAX_VALUE, Double.MAX_VALUE)))
    }

    @Test
    fun shareFractionsAreHundredths() {
        val fractions = shareFractions(listOf(1.0, 3.0))
        assertEquals(0.25f, fractions[0], 1e-6f)
        assertEquals(0.75f, fractions[1], 1e-6f)
    }

    @Test
    fun shareFractionsKeepTinyPositiveSharesAboveZero() {
        val fractions = shareFractions(listOf(10_000.0, 1.0, 0.0))
        assertEquals(1f, fractions[0], 1e-6f)
        assertTrue(fractions[1] > 0f && fractions[1] < 0.005f, "tiny share ${fractions[1]}")
        assertEquals(0f, fractions[2])
    }

    // --- donut geometry ---

    @Test
    fun clockwiseAngleStartsAtTwelveOClock() {
        assertEquals(0f, clockwiseAngleFromTop(0f, -1f), 1e-4f)
        assertEquals(45f, clockwiseAngleFromTop(1f, -1f), 1e-4f)
        assertEquals(90f, clockwiseAngleFromTop(1f, 0f), 1e-4f)
        assertEquals(180f, clockwiseAngleFromTop(0f, 1f), 1e-4f)
        assertEquals(270f, clockwiseAngleFromTop(-1f, 0f), 1e-4f)
    }

    @Test
    fun donutAnglesWithoutGaps() {
        val angles = donutAngles(listOf(1.0, 1.0, 2.0))
        assertEquals(90f, angles.sweeps[0], 1e-3f)
        assertEquals(90f, angles.sweeps[1], 1e-3f)
        assertEquals(180f, angles.sweeps[2], 1e-3f)
        assertEquals(0f, angles.starts[0], 1e-3f)
        assertEquals(90f, angles.starts[1], 1e-3f)
        assertEquals(180f, angles.starts[2], 1e-3f)
        assertEquals(0, donutSliceAt(angles, 45f))
        assertEquals(1, donutSliceAt(angles, 135f))
        assertEquals(2, donutSliceAt(angles, 300f))
        assertEquals(0, donutSliceAt(angles, 360f + 10f))
        assertEquals(2, donutSliceAt(angles, -10f))
    }

    @Test
    fun donutAnglesWithGapsFillTheCircle() {
        val angles = donutAngles(listOf(1.0, 1.0, 2.0), gapDegrees = 4f)
        assertEquals(4f, angles.gap, 1e-4f)
        assertEquals(360f, angles.sweeps.sum() + 3 * angles.gap, 1e-3f)
        assertEquals(2f, angles.starts[0], 1e-3f)
        assertEquals(87f, angles.sweeps[0], 1e-3f)
        assertEquals(93f, angles.starts[1], 1e-3f)
        // The gap belongs half to each neighbour.
        assertEquals(0, donutSliceAt(angles, 1f))
        assertEquals(0, donutSliceAt(angles, 90f))
        assertEquals(1, donutSliceAt(angles, 92f))
    }

    @Test
    fun donutAnglesIgnoreNonPositiveSlices() {
        val angles = donutAngles(listOf(0.0, 5.0, -1.0, Double.NaN), gapDegrees = 4f)
        assertEquals(0f, angles.sweeps[0])
        assertEquals(360f, angles.sweeps[1], 1e-3f)
        assertEquals(0f, angles.sweeps[2])
        assertEquals(0f, angles.sweeps[3])
        assertEquals(0f, angles.gap)
        assertEquals(1, donutSliceAt(angles, 10f))
        assertEquals(1, donutSliceAt(angles, 359f))
    }

    @Test
    fun donutSliceAtWithoutSlices() {
        assertEquals(-1, donutSliceAt(donutAngles(listOf(0.0, -2.0)), 10f))
        assertEquals(-1, donutSliceAt(donutAngles(emptyList()), 10f))
    }

    // --- labels and stats ---

    @Test
    fun labelStrideSkipsLabelsWhenCrowded() {
        assertEquals(1, labelStride(slotWidth = 50f, labelWidth = 30f, minGap = 8f))
        assertEquals(2, labelStride(slotWidth = 20f, labelWidth = 30f, minGap = 8f))
        assertEquals(10, labelStride(slotWidth = 4f, labelWidth = 32f, minGap = 8f))
        assertEquals(1, labelStride(slotWidth = 0f, labelWidth = 30f, minGap = 8f))
    }

    @Test
    fun finiteStatsSkipNonFiniteValues() {
        assertEquals(FiniteStats(-3.0, 8.0, 5.0), finiteStats(listOf(Double.NaN, 2.0, -3.0, 8.0, 5.0, Double.NaN)))
        assertEquals(FiniteStats(4.0, 4.0, 4.0), finiteStats(listOf(4.0)))
        assertNull(finiteStats(listOf(Double.NaN)))
        assertNull(finiteStats(emptyList()))
    }

    // --- compact number formatting ---

    @Test
    fun compactFormatterUsesCzechSuffixes() {
        val locale = Locale.forLanguageTag("cs-CZ")
        val format = CompactNumberFormatter(locale, "tis.", "mil.", "mld.")
        val minus = DecimalFormatSymbols.getInstance(locale).minusSign
        assertEquals("0", format(0.0))
        assertEquals("0", format(-0.0))
        assertEquals("0", format(0.001))
        assertEquals("0,25", format(0.25))
        assertEquals("950", format(950.0))
        assertEquals("1,5 tis.", format(1500.0))
        assertEquals("12 tis.", format(12_000.0))
        assertEquals("1 mil.", format(999_999.0))
        assertEquals("2 mil.", format(2_000_000.0))
        assertEquals("3,25 mld.", format(3_250_000_000.0))
        assertEquals("${minus}1,5 tis.", format(-1500.0))
    }
}
