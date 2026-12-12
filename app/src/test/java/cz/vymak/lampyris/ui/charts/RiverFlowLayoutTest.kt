package cz.vymak.lampyris.ui.charts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class RiverFlowLayoutTest {

    /** 1 px = 1 dp, the sizes the chart uses. */
    private val metrics = RiverMetrics(
        padding = 8f,
        verticalPadding = 8f,
        seam = 2f,
        minStream = 3f,
        maxTrunkFraction = 0.42f,
        maxTrunk = 200f,
        mergeHeight = 56f,
        trunkHeight = 20f,
        splitHeight = 88f,
        bendHeight = 44f,
        cascadeStep = 52f,
        nodeGap = 8f,
        labelGap = 6f,
        labelRowGap = 6f,
        capHeight = 4f,
        pillPaddingH = 12f,
        pillPaddingV = 6f,
        pillMargin = 10f,
        minTouch = 48f,
    )

    private fun node(key: String, value: Double, labelWidth: Float = 60f, children: List<RiverNodeSpec> = emptyList()) =
        RiverNodeSpec(key = key, value = value, labelWidth = labelWidth, labelHeight = 34f, pillWidth = 120f, pillHeight = 18f, children = children)

    private val outflows = listOf(node("saved", 28.0), node("spent", 20.0), node("planned", 1.0), node("left", 1.0))
    private val sources = listOf(node("src:1", 45.0), node("src:cash", 1.0), node("src:other", 4.0))

    private fun assertNear(expected: Float, actual: Float, tolerance: Float = 0.01f, message: String = "") =
        assertTrue(abs(expected - actual) <= tolerance, "$message: expected $expected, was $actual")

    private fun overlap(a: RiverLabel, b: RiverLabel): Boolean =
        a.left < b.right - 0.5f && b.left < a.right - 0.5f && a.top < b.bottom - 0.5f && b.top < a.bottom - 0.5f

    @Test
    fun curveMathHitsItsEndsAndIsMonotone() {
        assertEquals(0f, smoothstep(0f))
        assertEquals(1f, smoothstep(1f))
        assertNear(0.5f, smoothstep(0.5f))
        assertEquals(0f, ribbonParamAt(0f))
        assertEquals(1f, ribbonParamAt(1f))
        assertNear(0.5f, ribbonParamAt(0.5f), 1e-3f)
        var previous = -1f
        for (i in 0..100) {
            val t = ribbonParamAt(i / 100f)
            assertTrue(t >= previous, "ribbonParamAt is monotone at $i")
            assertNear(i / 100f, ribbonProgress(t), 1e-3f, "inverse at $i")
            previous = t
        }
    }

    @Test
    fun edgesFollowTheRibbon() {
        val ribbon = RiverRibbon("a", "a", "a", 0f, 100f, 10f, 30f, 110f, 130f, curved = true, terminal = true)

        val (topLeft, topRight) = ribbon.edgesAt(0f)!!
        assertNear(10f, topLeft)
        assertNear(30f, topRight)
        val (bottomLeft, bottomRight) = ribbon.edgesAt(100f)!!
        assertNear(110f, bottomLeft)
        assertNear(130f, bottomRight)
        val (midLeft, midRight) = ribbon.edgesAt(50f)!!
        assertNear(60f, midLeft, 0.1f)
        assertNear(80f, midRight, 0.1f)
        assertNull(ribbon.edgesAt(101f))
    }

    @Test
    fun pointXMatchesTheEdges() {
        val curved = RiverRibbon("a", "a", "a", 10f, 110f, 10f, 30f, 110f, 150f, curved = true, terminal = false)
        val straight = RiverRibbon("b", "b", "b", 0f, 50f, 20f, 40f, 20f, 40f, curved = false, terminal = false)
        for (ribbon in listOf(curved, straight)) {
            for (i in 0..10) {
                val f = i / 10f
                val (left, right) = ribbon.edgesAt(ribbon.yTop + ribbon.height * f)!!
                assertNear(left, ribbon.pointX(f, 0f), 0.01f, "left at $f")
                assertNear(right, ribbon.pointX(f, 1f), 0.01f, "right at $f")
                assertNear((left + right) / 2f, ribbon.pointX(f, 0.5f), 0.01f, "middle at $f")
            }
        }
    }

    @Test
    fun streamWidthsKeepTheTotalAndTheFloor() {
        val widths = streamWidths(listOf(1000.0, 1.0, 1.0), 100f, 3f)

        assertNear(100f, widths.sum())
        assertNear(3f, widths[1])
        assertNear(3f, widths[2])
        assertNear(94f, widths[0])
        // Too many for the floor: equal shares of the parent.
        val crowded = streamWidths(List(10) { 1.0 }, 20f, 3f)
        assertNear(20f, crowded.sum())
    }

    @Test
    fun trunkIsCappedByFractionAndAbsoluteWidth() {
        assertNear((360f - 16f) * 0.42f, riverTrunkWidth(360f, metrics))
        assertNear(200f, riverTrunkWidth(800f, metrics))
    }

    @Test
    fun outflowsTileTheTrunkAndStayInside() {
        val layout = riverLayout(sources, outflows, null, 360f, metrics)

        val trunk = layout.ribbons.first { it.key == RIVER_TRUNK_KEY }
        val splits = outflows.map { o -> layout.ribbons.first { it.key == o.key && it.topKey == RIVER_TRUNK_KEY } }
        assertNear(trunk.bottomLeft, splits.first().topLeft)
        assertNear(trunk.bottomRight, splits.last().topRight)
        // Neighbours share the trunk edge with a seam between them.
        splits.zipWithNext().forEach { (a, b) -> assertTrue(b.topLeft >= a.topRight - 0.01f && b.topLeft - a.topRight <= metrics.seam + 0.01f) }
        layout.ribbons.forEach { r ->
            assertTrue(minOf(r.topLeft, r.bottomLeft) >= metrics.padding - 0.5f, "${r.key} inside left")
            assertTrue(maxOf(r.topRight, r.bottomRight) <= 360f - metrics.padding + 0.5f, "${r.key} inside right")
        }
        layout.labels.forEach { l ->
            assertTrue(l.left >= metrics.padding - 0.5f && l.right <= 360f - metrics.padding + 0.5f, "${l.key} label inside")
        }
    }

    @Test
    fun labelsInARowNeverOverlap() {
        val wide = outflows.map { node(it.key, it.value, labelWidth = 110f) }
        val layout = riverLayout(sources, wide, null, 360f, metrics)

        val rowLabels = layout.labels.filter { it.kind == RiverLabelKind.STACKED }
        rowLabels.forEachIndexed { i, a ->
            rowLabels.drop(i + 1).forEach { b -> assertTrue(!overlap(a, b), "${a.key} overlaps ${b.key}") }
        }
        // 4 × 110 does not fit in 344 px: the labels are staggered and the second row has leader lines.
        assertTrue(layout.labels.any { it.hasLeader })
    }

    @Test
    fun singleRowWhenTheLabelsFit() {
        val layout = riverLayout(sources, outflows, null, 360f, metrics)

        assertTrue(layout.labels.none { it.hasLeader })
        val outflowLabels = layout.labels.filter { l -> outflows.any { it.key == l.key } }
        assertEquals(1, outflowLabels.map { it.top }.distinct().size)
    }

    @Test
    fun multipleSourcesGetATrunkPill() {
        val layout = riverLayout(sources, outflows, null, 360f, metrics, trunkPill = 140f to 18f)

        val pill = layout.labels.single { it.key == RIVER_TRUNK_KEY }
        assertEquals(RiverLabelKind.PILL, pill.kind)
        val single = riverLayout(listOf(node("income", 50.0)), outflows, null, 360f, metrics, trunkPill = 140f to 18f)
        assertTrue(single.labels.none { it.key == RIVER_TRUNK_KEY })
    }

    @Test
    fun cascadePutsEachChildOnItsOwnRowWithoutOverlaps() {
        val children = (1..7).map { node("b:$it", (8 - it).toDouble(), labelWidth = 90f) }
        val withChildren = outflows.map { if (it.key == "spent") node("spent", 28.0, children = children) else it }
        val collapsed = riverLayout(sources, withChildren, null, 360f, metrics)
        val layout = riverLayout(sources, withChildren, "spent", 360f, metrics)

        assertTrue(layout.height > collapsed.height)
        assertEquals("spent", layout.parents["b:1"])
        assertEquals(RIVER_TRUNK_KEY, layout.parents["spent"])
        assertEquals(listOf("b:1", "spent", RIVER_TRUNK_KEY), layout.lineageOf("b:1"))
        assertEquals(RiverLabelKind.PILL, layout.labels.single { it.key == "spent" }.kind)
        val childLabels = layout.labels.filter { it.key.startsWith("b:") }
        assertEquals(7, childLabels.size)
        val all = layout.labels
        all.forEachIndexed { i, a -> all.drop(i + 1).forEach { b -> assertTrue(!overlap(a, b), "${a.key} overlaps ${b.key}") } }
        // Children tile the expanded stream's width (minus seams).
        val ends = children.map { c -> layout.ribbons.filter { it.key == c.key }.first { it.terminal } }
        assertTrue(ends.all { it.bottomWidth > 0f })
        // The ends of each child stay inside the chart.
        ends.forEach { assertTrue(it.bottomLeft >= metrics.padding - 0.5f && it.bottomRight <= 360f - metrics.padding + 0.5f) }
    }

    @Test
    fun hitTestFindsStreamsLabelsAndNothing() {
        val layout = riverLayout(sources, outflows, null, 360f, metrics)

        val spent = layout.ribbons.first { it.key == "spent" && it.topKey == RIVER_TRUNK_KEY }
        val y = (spent.yTop + spent.yBottom) / 2f
        val (left, right) = spent.edgesAt(y)!!
        assertEquals("spent", layout.streamAt((left + right) / 2f, y, slack = 0f, minTouch = 48f))
        val label = layout.labels.first { it.key == "saved" }
        assertEquals("saved", layout.streamAt(label.centerX, label.top + 1f, slack = 0f, minTouch = 48f))
        assertNull(layout.streamAt(1f, 1f, slack = 0f, minTouch = 48f))
        assertNull(layout.streamAt(180f, layout.height - 1f, slack = 0f, minTouch = 48f))
    }

    @Test
    fun narrowestStreamWinsWhenSlackOverlaps() {
        val layout = riverLayout(sources, outflows, null, 360f, metrics)

        val planned = layout.ribbons.first { it.key == "planned" && it.topKey == RIVER_TRUNK_KEY }
        val y = planned.yTop + 1f
        val (left, right) = planned.edgesAt(y)!!
        assertEquals("planned", layout.streamAt((left + right) / 2f, y, slack = 6f, minTouch = 48f))
    }

    @Test
    fun emptyAndTinyInputsDoNotCrash() {
        assertTrue(riverLayout(emptyList(), outflows, null, 360f, metrics).isEmpty)
        assertTrue(riverLayout(sources, listOf(node("x", 0.0)), null, 360f, metrics).isEmpty)
        val tiny = riverLayout(sources, outflows, null, 40f, metrics)
        assertNotNull(tiny)
        assertTrue(tiny.height >= 0f)
    }

    @Test
    fun spreadCentersSqueezesWhenCrowded() {
        val desired = floatArrayOf(10f, 11f, 12f)
        val halves = floatArrayOf(5f, 5f, 5f)
        val near = floatArrayOf(0f, 40f, 40f)
        val x = spreadCenters(desired, halves, near, null, 0f, 60f)

        assertTrue(x[0] >= 5f - 0.01f)
        assertTrue(x[2] <= 55f + 0.01f)
        assertTrue(x[0] <= x[1] && x[1] <= x[2])
    }
}
