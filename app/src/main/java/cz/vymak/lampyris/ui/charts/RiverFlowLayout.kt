package cz.vymak.lampyris.ui.charts

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * Pure layout of the vertical river (Sankey) chart: no Compose, pixels as Float, unit-tested on the JVM.
 *
 * Bands from the top: source labels, the merge of the sources (when there is more than one), the trunk, the split
 * into the outflows, their labels and, when an outflow is expanded, its cascade: the expanded stream bends to the
 * centre, passes a pill with its label and its children peel off one per row, alternately to the left and the right
 * (the last one flows straight on). Every stream is one or more ribbons: bands between two cubic edges with vertical
 * tangents at both ends, so the river always flows downwards.
 */

/** Key of the trunk (the merged income) in [RiverLayout]. */
internal const val RIVER_TRUNK_KEY = "\u0000trunk"

/**
 * The cascade of an expanded stream is at least this part of the trunk wide: below its pill the branch is magnified
 * (its children stay in proportion to each other), so small branches stay readable.
 */
internal const val RIVER_CASCADE_MIN_FRACTION = 0.7f

/**
 * A stream to lay out.
 *
 * @param value positive; non-positive or non-finite values get the minimum width.
 * @param labelWidth width of its two-line label (name, value), already limited by [riverLabelBudget].
 * @param pillWidth width of its one-line label pill, used when the stream is expanded.
 * @param children the streams it splits into when expanded (summing to [value]).
 */
internal class RiverNodeSpec(
    val key: String,
    val value: Double,
    val labelWidth: Float,
    val labelHeight: Float,
    val pillWidth: Float = labelWidth,
    val pillHeight: Float = labelHeight,
    val children: List<RiverNodeSpec> = emptyList(),
)

/** Sizes in pixels (see [RiverFlowChart] for the dp values). */
internal class RiverMetrics(
    val padding: Float,
    val verticalPadding: Float,
    val seam: Float,
    val minStream: Float,
    val maxTrunkFraction: Float,
    val maxTrunk: Float,
    val mergeHeight: Float,
    val trunkHeight: Float,
    val splitHeight: Float,
    val bendHeight: Float,
    val cascadeStep: Float,
    val nodeGap: Float,
    val labelGap: Float,
    val labelRowGap: Float,
    val capHeight: Float,
    val pillPaddingH: Float,
    val pillPaddingV: Float,
    val pillMargin: Float,
    val minTouch: Float,
)

/**
 * One band of a stream. Edges run from ([topLeft], [topRight]) at [yTop] to ([bottomLeft], [bottomRight]) at
 * [yBottom]; [curved] edges are cubic Béziers with vertical tangents (x follows [smoothstep]), straight ones are
 * vertical. The fill goes from the colour of [topKey] to the colour of [bottomKey] over [fade] pixels from the top
 * (0 = the whole height).
 */
internal class RiverRibbon(
    val key: String,
    val topKey: String,
    val bottomKey: String,
    val yTop: Float,
    val yBottom: Float,
    val topLeft: Float,
    val topRight: Float,
    val bottomLeft: Float,
    val bottomRight: Float,
    val curved: Boolean,
    val terminal: Boolean,
    val fade: Float = 0f,
) {
    val height: Float get() = yBottom - yTop
    val topWidth: Float get() = topRight - topLeft
    val bottomWidth: Float get() = bottomRight - bottomLeft
}

internal enum class RiverLabelKind {
    /** Name above value, under (or above) the end of a stream. */
    STACKED,

    /** One line (name, value) in a rounded pill drawn over the stream. */
    PILL,
}

/**
 * A label rectangle. [hasLeader] draws a thin line from ([leaderX], [leaderY]) (the end of the stream) to the
 * label, used for the second row of staggered labels.
 */
internal class RiverLabel(
    val key: String,
    val kind: RiverLabelKind,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val hasLeader: Boolean = false,
    val leaderX: Float = 0f,
    val leaderY: Float = 0f,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val centerX: Float get() = left + width / 2f
}

/** The laid-out river. [parents] maps a stream to the one it flows from (outflows and sources to the trunk). */
internal class RiverLayout(
    val width: Float,
    val height: Float,
    val ribbons: List<RiverRibbon>,
    val labels: List<RiverLabel>,
    val parents: Map<String, String>,
) {
    val isEmpty: Boolean get() = ribbons.isEmpty()
}

/** Maximum label widths per group, so the caller can measure (and ellipsize) the texts before the layout. */
internal class RiverLabelBudget(
    val source: Float,
    val outflow: Float,
    val sideChild: Float,
    val middleChild: Float,
    val pill: Float,
)

// ---------------------------------------------------------------------------------------------------------------
// Maths

/** 3t² − 2t³: the x progress of a ribbon edge at curve parameter [t]. */
internal fun smoothstep(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return c * c * (3f - 2f * c)
}

/** The y progress of a ribbon edge at curve parameter [t]: 1.5t − 1.5t² + t³ (strictly increasing). */
internal fun ribbonProgress(t: Float): Float = 1.5f * t - 1.5f * t * t + t * t * t

/** The curve parameter where [ribbonProgress] equals [fraction] (0..1): Newton steps, bisection as a fallback. */
internal fun ribbonParamAt(fraction: Float): Float {
    val f = fraction.coerceIn(0f, 1f)
    if (f <= 0f) return 0f
    if (f >= 1f) return 1f
    var t = f
    repeat(6) {
        val derivative = 1.5f - 3f * t + 3f * t * t
        t = (t - (ribbonProgress(t) - f) / derivative).coerceIn(0f, 1f)
    }
    if (abs(ribbonProgress(t) - f) < 1e-4f) return t
    var low = 0f
    var high = 1f
    repeat(30) {
        val mid = (low + high) / 2f
        if (ribbonProgress(mid) < f) low = mid else high = mid
    }
    return (low + high) / 2f
}

/** Left and right edge of the ribbon at [y], or null outside its height. */
internal fun RiverRibbon.edgesAt(y: Float): Pair<Float, Float>? {
    if (y < yTop || y > yBottom) return null
    if (!curved || height <= 0f) {
        val fraction = if (height <= 0f) 0f else (y - yTop) / height
        return (topLeft + (bottomLeft - topLeft) * fraction) to (topRight + (bottomRight - topRight) * fraction)
    }
    val s = smoothstep(ribbonParamAt((y - yTop) / height))
    return (topLeft + (bottomLeft - topLeft) * s) to (topRight + (bottomRight - topRight) * s)
}

/**
 * The x of a point [fraction] of the way down the ribbon (0..1 of its height) and [lateral] of the way across it
 * (0 = left edge): [edgesAt] without allocating, for the particles drawn every frame.
 */
internal fun RiverRibbon.pointX(fraction: Float, lateral: Float): Float {
    val s = if (curved && height > 0f) smoothstep(ribbonParamAt(fraction)) else fraction.coerceIn(0f, 1f)
    val left = topLeft + (bottomLeft - topLeft) * s
    val right = topRight + (bottomRight - topRight) * s
    return left + (right - left) * lateral
}

/** The ribbon's sub-band between [from] and [to] (fractions of its width, 0 = left edge). */
internal fun RiverRibbon.subBand(from: Float, to: Float): RiverRibbon {
    fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f
    return RiverRibbon(
        key = key,
        topKey = topKey,
        bottomKey = bottomKey,
        yTop = yTop,
        yBottom = yBottom,
        topLeft = lerp(topLeft, topRight, from),
        topRight = lerp(topLeft, topRight, to),
        bottomLeft = lerp(bottomLeft, bottomRight, from),
        bottomRight = lerp(bottomLeft, bottomRight, to),
        curved = curved,
        terminal = terminal,
        fade = fade,
    )
}

/**
 * Widths of streams sharing [parentWidth] in proportion to [values], none narrower than [minWidth] (when they fit):
 * the streams held at the minimum are taken out and the rest share what is left, so the widths always add up to
 * [parentWidth].
 */
internal fun streamWidths(values: List<Double>, parentWidth: Float, minWidth: Float): FloatArray {
    val n = values.size
    if (n == 0) return FloatArray(0)
    val parent = parentWidth.coerceAtLeast(0f)
    val safe = DoubleArray(n) { i -> values[i].takeIf { it.isFinite() && it > 0.0 } ?: 0.0 }
    val floor = min(minWidth, parent / n)
    val fixed = BooleanArray(n) { safe[it] <= 0.0 }
    val result = FloatArray(n)
    while (true) {
        val fixedCount = fixed.count { it }
        if (fixedCount == n) {
            for (i in 0 until n) result[i] = parent / n
            return result
        }
        val freeTotal = (0 until n).filter { !fixed[it] }.sumOf { safe[it] }
        val remaining = parent - floor * fixedCount
        var changed = false
        for (i in 0 until n) {
            if (fixed[i]) {
                result[i] = floor
            } else {
                val width = (safe[i] / freeTotal * remaining).toFloat()
                if (width < floor) {
                    fixed[i] = true
                    changed = true
                }
                result[i] = width
            }
        }
        if (!changed) return result
    }
}

/**
 * Centres for items that would like to sit at [desired] (ascending) inside [minX]..[maxX] without crowding:
 * neighbours keep at least [near] (index i = distance between i − 1 and i) and items two apart at least [far]
 * (used by staggered labels). Items keep [halves] (half extents) inside the bounds. When they cannot all fit, the
 * positions are squeezed evenly into the bounds.
 */
internal fun spreadCenters(
    desired: FloatArray,
    halves: FloatArray,
    near: FloatArray,
    far: FloatArray?,
    minX: Float,
    maxX: Float,
): FloatArray {
    val n = desired.size
    if (n == 0) return FloatArray(0)
    val x = FloatArray(n)
    fun forward(start: FloatArray) {
        for (i in 0 until n) {
            var value = max(start[i], minX + halves[i])
            if (i >= 1) value = max(value, x[i - 1] + near[i])
            if (i >= 2 && far != null) value = max(value, x[i - 2] + far[i])
            x[i] = value
        }
    }
    forward(desired)
    for (i in n - 1 downTo 0) {
        var value = min(x[i], maxX - halves[i])
        if (i <= n - 2) value = min(value, x[i + 1] - near[i + 1])
        if (i <= n - 3 && far != null) value = min(value, x[i + 2] - far[i + 2])
        x[i] = value
    }
    if (x[0] < minX + halves[0] - 0.5f) {
        // Not enough room: pack from the left, then squeeze into the bounds.
        forward(FloatArray(n) { minX + halves[it] })
        val first = minX + halves[0]
        val last = maxX - halves[n - 1]
        val span = x[n - 1] - x[0]
        if (span > 0f && x[n - 1] > last) {
            val scale = ((last - first) / span).coerceAtLeast(0f)
            val origin = x[0]
            for (i in 0 until n) x[i] = first + (x[i] - origin) * scale
        }
    }
    return x
}

/** Splits [left]..[left] + Σ[widths] into adjacent slots, inset by half a [seam] where a neighbour touches. */
private fun slots(left: Float, widths: FloatArray, seam: Float): List<Pair<Float, Float>> {
    var cursor = left
    val n = widths.size
    return widths.mapIndexed { i, width ->
        var a = cursor
        var b = cursor + width
        cursor = b
        val inset = seam / 2f
        if (b - a > seam + 1f) {
            if (i > 0) a += inset
            if (i < n - 1) b -= inset
        }
        a to b
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Layout

/** Width of the trunk for a chart [width] pixels wide. */
internal fun riverTrunkWidth(width: Float, metrics: RiverMetrics): Float =
    min((width - 2f * metrics.padding) * metrics.maxTrunkFraction, metrics.maxTrunk).coerceAtLeast(0f)

/** Label width limits for a river with these counts; [expandedShare] = expanded value / total (0 when none). */
internal fun riverLabelBudget(
    sourceCount: Int,
    outflowCount: Int,
    expandedShare: Float,
    width: Float,
    metrics: RiverMetrics,
): RiverLabelBudget {
    val usable = (width - 2f * metrics.padding).coerceAtLeast(0f)
    fun row(count: Int): Float = when {
        count <= 1 -> usable * 0.8f
        else -> min(2f * usable / count - metrics.nodeGap, usable * 0.7f)
    }
    val trunk = riverTrunkWidth(width, metrics)
    val column = if (expandedShare > 0f) max(trunk * expandedShare.coerceIn(0f, 1f), trunk * RIVER_CASCADE_MIN_FRACTION) else 0f
    return RiverLabelBudget(
        source = row(sourceCount).coerceAtLeast(0f),
        outflow = row(outflowCount).coerceAtLeast(0f),
        sideChild = ((usable - column) / 2f - metrics.nodeGap).coerceAtLeast(0f),
        middleChild = usable * 0.7f,
        pill = (usable * 0.8f - 2f * metrics.pillPaddingH).coerceAtLeast(0f),
    )
}

/** Where a row of stream ends goes: centres, label row per end (0 = next to the stream) and the number of rows. */
private class RowPlacement(val centers: FloatArray, val rows: IntArray, val rowCount: Int)

private fun placeRow(
    widths: FloatArray,
    labels: List<RiverNodeSpec>,
    desired: FloatArray,
    minX: Float,
    maxX: Float,
    gap: Float,
    labelled: (Int) -> Boolean,
): RowPlacement {
    val n = widths.size
    val labelWidths = FloatArray(n) { if (labelled(it)) labels[it].labelWidth else 0f }
    val cells = FloatArray(n) { max(widths[it], labelWidths[it]) }
    val single = cells.sum() + gap * (n - 1) <= maxX - minX
    val halves = FloatArray(n) { max(widths[it], min(labelWidths[it], maxX - minX)) / 2f }
    return if (single || n <= 1) {
        val near = FloatArray(n) { if (it == 0) 0f else (cells[it - 1] + cells[it]) / 2f + gap }
        RowPlacement(spreadCenters(desired, halves, near, null, minX, maxX), IntArray(n), 1)
    } else {
        val near = FloatArray(n) { i ->
            if (i == 0) 0f else max((widths[i - 1] + widths[i]) / 2f, max(labelWidths[i - 1], labelWidths[i]) / 2f) + gap
        }
        val far = FloatArray(n) { i -> if (i < 2) 0f else (labelWidths[i - 2] + labelWidths[i]) / 2f + gap }
        val stream = FloatArray(n) { widths[it] / 2f }
        RowPlacement(spreadCenters(desired, stream, near, far, minX, maxX), IntArray(n) { it % 2 }, 2)
    }
}

/** A label centred at [centerX], kept inside [minX]..[maxX]. */
private fun centeredLabel(
    spec: RiverNodeSpec,
    centerX: Float,
    top: Float,
    minX: Float,
    maxX: Float,
    leader: Pair<Float, Float>? = null,
): RiverLabel {
    val width = min(spec.labelWidth, maxX - minX)
    val left = (centerX - width / 2f).coerceIn(minX, (maxX - width).coerceAtLeast(minX))
    return RiverLabel(
        key = spec.key,
        kind = RiverLabelKind.STACKED,
        left = left,
        top = top,
        width = width,
        height = spec.labelHeight,
        hasLeader = leader != null,
        leaderX = leader?.first ?: 0f,
        leaderY = leader?.second ?: 0f,
    )
}

/**
 * Lays out the river. [sources] tile the top of the trunk, [outflows] its bottom; [expandedKey] names the outflow
 * whose children are shown as a cascade (ignored when it has fewer than one child). [trunkPill] is the size of the
 * trunk's label pill (drawn only when there is more than one source), or null for none.
 */
internal fun riverLayout(
    sources: List<RiverNodeSpec>,
    outflows: List<RiverNodeSpec>,
    expandedKey: String?,
    width: Float,
    metrics: RiverMetrics,
    trunkPill: Pair<Float, Float>? = null,
): RiverLayout {
    val sourceTotal = sources.sumOf { it.value.safe() }
    val outflowTotal = outflows.sumOf { it.value.safe() }
    if (sourceTotal <= 0.0 || outflowTotal <= 0.0 || width <= 2f * metrics.padding) {
        return RiverLayout(width, 0f, emptyList(), emptyList(), emptyMap())
    }
    val m = metrics
    val minX = m.padding
    val maxX = width - m.padding
    val cx = width / 2f
    val trunkWidth = riverTrunkWidth(width, m)
    val trunkLeft = cx - trunkWidth / 2f
    val ribbons = ArrayList<RiverRibbon>()
    val labels = ArrayList<RiverLabel>()
    val parents = HashMap<String, String>()

    // ---- Sources and their labels (above) ----
    val sourceWidths = streamWidths(sources.map { it.value }, trunkWidth, m.minStream)
    val sourceSlots = slots(trunkLeft, sourceWidths, m.seam)
    val multiSource = sources.size > 1
    val sourceEndWidths = FloatArray(sources.size) { sourceSlots[it].second - sourceSlots[it].first }
    val sourcePlacement = if (multiSource) {
        val desired = FloatArray(sources.size) { i -> minX + (maxX - minX) * (i + 0.5f) / sources.size }
        placeRow(sourceEndWidths, sources, desired, minX, maxX, m.nodeGap) { true }
    } else {
        RowPlacement(floatArrayOf(cx), IntArray(1), 1)
    }
    val rowHeights = FloatArray(sourcePlacement.rowCount) { row ->
        sources.indices.filter { sourcePlacement.rows[it] == row }.maxOfOrNull { sources[it].labelHeight } ?: 0f
    }
    val sourceLabelsHeight = rowHeights.sum() + m.labelRowGap * (sourcePlacement.rowCount - 1)
    val sourceTop = m.verticalPadding + sourceLabelsHeight + m.labelGap
    sources.forEachIndexed { i, spec ->
        parents[spec.key] = RIVER_TRUNK_KEY
        val row = sourcePlacement.rows[i]
        // Row 0 sits right above the streams, row 1 above it.
        val bottom = sourceTop - m.labelGap - (if (row == 1) rowHeights[0] + m.labelRowGap else 0f)
        val center = sourcePlacement.centers[i]
        labels += centeredLabel(
            spec,
            center,
            bottom - spec.labelHeight,
            minX,
            maxX,
            leader = if (row == 1) center to (sourceTop - m.capHeight) else null,
        )
    }

    // ---- Merge and trunk ----
    val mergeBottom = if (multiSource) sourceTop + m.mergeHeight else sourceTop
    if (multiSource) {
        sources.forEachIndexed { i, spec ->
            val (a, b) = sourceSlots[i]
            val half = (b - a) / 2f
            val center = sourcePlacement.centers[i]
            ribbons += RiverRibbon(
                key = spec.key, topKey = spec.key, bottomKey = RIVER_TRUNK_KEY,
                yTop = sourceTop, yBottom = mergeBottom,
                topLeft = center - half, topRight = center + half, bottomLeft = a, bottomRight = b,
                curved = true, terminal = false,
            )
        }
    }
    val pill = trunkPill?.takeIf { multiSource }
    val trunkHeight = if (pill != null) max(m.trunkHeight, pill.second + 2f * m.pillPaddingV + 2f * m.pillMargin) else m.trunkHeight
    val trunkBottom = mergeBottom + trunkHeight
    if (multiSource) {
        ribbons += RiverRibbon(
            key = RIVER_TRUNK_KEY, topKey = RIVER_TRUNK_KEY, bottomKey = RIVER_TRUNK_KEY,
            yTop = mergeBottom, yBottom = trunkBottom,
            topLeft = trunkLeft, topRight = trunkLeft + trunkWidth, bottomLeft = trunkLeft, bottomRight = trunkLeft + trunkWidth,
            curved = false, terminal = false,
        )
    } else {
        // One source: it is the trunk.
        val spec = sources.first()
        ribbons += RiverRibbon(
            key = spec.key, topKey = spec.key, bottomKey = RIVER_TRUNK_KEY,
            yTop = sourceTop, yBottom = trunkBottom,
            topLeft = trunkLeft, topRight = trunkLeft + trunkWidth, bottomLeft = trunkLeft, bottomRight = trunkLeft + trunkWidth,
            curved = false, terminal = false,
        )
    }
    if (pill != null) {
        val pillWidth = min(pill.first + 2f * m.pillPaddingH, maxX - minX)
        val pillHeight = pill.second + 2f * m.pillPaddingV
        labels += RiverLabel(
            key = RIVER_TRUNK_KEY,
            kind = RiverLabelKind.PILL,
            left = cx - pillWidth / 2f,
            top = mergeBottom + (trunkHeight - pillHeight) / 2f,
            width = pillWidth,
            height = pillHeight,
        )
    }

    // ---- Split into the outflows ----
    val expanded = outflows.firstOrNull { it.key == expandedKey && it.children.isNotEmpty() }
    val outWidths = streamWidths(outflows.map { it.value }, trunkWidth, m.minStream)
    val outSlots = slots(trunkLeft, outWidths, m.seam)
    val outEndWidths = FloatArray(outflows.size) { outSlots[it].second - outSlots[it].first }
    val outDesired = FloatArray(outflows.size) { i -> minX + (maxX - minX) * (i + 0.5f) / outflows.size }
    val outPlacement = placeRow(outEndWidths, outflows, outDesired, minX, maxX, m.nodeGap) { outflows[it] !== expanded }
    val splitBottom = trunkBottom + m.splitHeight
    val outRowHeights = FloatArray(outPlacement.rowCount) { row ->
        outflows.indices
            .filter { outPlacement.rows[it] == row && outflows[it] !== expanded }
            .maxOfOrNull { outflows[it].labelHeight } ?: 0f
    }
    val labelsTop = splitBottom + m.capHeight + m.labelGap
    val labelsBottom = labelsTop + outRowHeights.sum() + m.labelRowGap * (outPlacement.rowCount - 1)
    outflows.forEachIndexed { i, spec ->
        parents[spec.key] = RIVER_TRUNK_KEY
        val (a, b) = outSlots[i]
        val half = (b - a) / 2f
        val center = outPlacement.centers[i]
        ribbons += RiverRibbon(
            key = spec.key, topKey = RIVER_TRUNK_KEY, bottomKey = spec.key,
            yTop = trunkBottom, yBottom = splitBottom,
            topLeft = a, topRight = b, bottomLeft = center - half, bottomRight = center + half,
            curved = true, terminal = spec !== expanded,
        )
        if (spec !== expanded) {
            val row = outPlacement.rows[i]
            val top = labelsTop + if (row == 1) outRowHeights[0] + m.labelRowGap else 0f
            labels += centeredLabel(
                spec,
                center,
                top,
                minX,
                maxX,
                leader = if (row == 1) center to (splitBottom + m.capHeight) else null,
            )
        }
    }

    var bottom = labelsBottom
    if (expanded != null) {
        val index = outflows.indexOf(expanded)
        val streamHalf = outEndWidths[index] / 2f
        val endCenter = outPlacement.centers[index]
        bottom = layoutCascade(
            expanded = expanded,
            endCenter = endCenter,
            streamWidth = streamHalf * 2f,
            cascadeWidth = max(streamHalf * 2f, trunkWidth * RIVER_CASCADE_MIN_FRACTION),
            yStart = splitBottom,
            yLabelsBottom = labelsBottom,
            cx = cx,
            minX = minX,
            maxX = maxX,
            metrics = m,
            ribbons = ribbons,
            labels = labels,
            parents = parents,
        )
    }

    return RiverLayout(
        width = width,
        height = bottom + m.verticalPadding,
        ribbons = ribbons,
        labels = labels,
        parents = parents,
    )
}

/**
 * The expanded stream: pass-through, bend to the centre (widening to [cascadeWidth]), pill and the peeling children.
 * Returns the bottom.
 */
private fun layoutCascade(
    expanded: RiverNodeSpec,
    endCenter: Float,
    streamWidth: Float,
    cascadeWidth: Float,
    yStart: Float,
    yLabelsBottom: Float,
    cx: Float,
    minX: Float,
    maxX: Float,
    metrics: RiverMetrics,
    ribbons: MutableList<RiverRibbon>,
    labels: MutableList<RiverLabel>,
    parents: MutableMap<String, String>,
): Float {
    val m = metrics
    val key = expanded.key
    val half = streamWidth / 2f
    // Straight through the outflow labels, then bend to the centre.
    ribbons += RiverRibbon(
        key = key, topKey = key, bottomKey = key,
        yTop = yStart, yBottom = yLabelsBottom,
        topLeft = endCenter - half, topRight = endCenter + half, bottomLeft = endCenter - half, bottomRight = endCenter + half,
        curved = false, terminal = false,
    )
    val bendBottom = yLabelsBottom + m.bendHeight
    val wide = cascadeWidth / 2f
    ribbons += RiverRibbon(
        key = key, topKey = key, bottomKey = key,
        yTop = yLabelsBottom, yBottom = bendBottom,
        topLeft = endCenter - half, topRight = endCenter + half, bottomLeft = cx - wide, bottomRight = cx + wide,
        curved = abs(endCenter - cx) > 0.5f || abs(wide - half) > 0.5f, terminal = false,
    )
    // The pill with the expanded stream's label.
    val pillWidth = min(expanded.pillWidth + 2f * m.pillPaddingH, maxX - minX)
    val pillHeight = expanded.pillHeight + 2f * m.pillPaddingV
    val pillTop = bendBottom + m.pillMargin
    val columnTop = pillTop + pillHeight + m.pillMargin
    ribbons += RiverRibbon(
        key = key, topKey = key, bottomKey = key,
        yTop = bendBottom, yBottom = columnTop,
        topLeft = cx - wide, topRight = cx + wide, bottomLeft = cx - wide, bottomRight = cx + wide,
        curved = false, terminal = false,
    )
    labels += RiverLabel(
        key = key,
        kind = RiverLabelKind.PILL,
        left = cx - pillWidth / 2f,
        top = pillTop,
        width = pillWidth,
        height = pillHeight,
    )

    // Children: the first ones peel off alternately left and right, the last one flows straight on.
    val children = expanded.children
    val count = children.size
    children.forEach { parents[it.key] = key }
    val widths = streamWidths(children.map { it.value }, cascadeWidth, m.minStream)
    val last = count - 1
    // Slot order across the column: left peelers (outermost first), the straight one, right peelers (innermost first).
    val lefts = (0 until last).filter { it % 2 == 0 }
    val rights = (0 until last).filter { it % 2 == 1 }
    val order = lefts + listOf(last) + rights.reversed()
    val orderedSlots = slots(cx - wide, FloatArray(count) { widths[order[it]] }, m.seam)
    val slotOf = HashMap<Int, Pair<Float, Float>>()
    order.forEachIndexed { position, child -> slotOf[child] = orderedSlots[position] }

    var bottom = columnTop
    for (j in 0 until count) {
        val spec = children[j]
        val (a, b) = slotOf.getValue(j)
        val w = b - a
        val peelTop = columnTop + j * m.cascadeStep
        if (peelTop > columnTop) {
            ribbons += RiverRibbon(
                key = spec.key, topKey = key, bottomKey = spec.key,
                yTop = columnTop, yBottom = peelTop,
                topLeft = a, topRight = b, bottomLeft = a, bottomRight = b,
                curved = false, terminal = false, fade = min(m.cascadeStep * 0.6f, peelTop - columnTop),
            )
        }
        val endBottom = peelTop + m.bendHeight
        val labelTop = endBottom + m.capHeight + m.labelGap
        if (j == last) {
            ribbons += RiverRibbon(
                key = spec.key, topKey = if (peelTop > columnTop) spec.key else key, bottomKey = spec.key,
                yTop = peelTop, yBottom = endBottom,
                topLeft = a, topRight = b, bottomLeft = a, bottomRight = b,
                curved = false, terminal = true,
            )
            labels += centeredLabel(spec, (a + b) / 2f, labelTop, minX, maxX)
        } else {
            // The column's edge on this side once the earlier peelers are gone.
            val left = j % 2 == 0
            val remaining = (j until count).map { slotOf.getValue(it) }
            val columnLeft = remaining.minOf { it.first }
            val columnRight = remaining.maxOf { it.second }
            val areaMin = if (left) minX else columnRight + m.nodeGap
            val areaMax = if (left) columnLeft - m.nodeGap else maxX
            val center = ((areaMin + areaMax) / 2f).coerceIn(areaMin + w / 2f, max(areaMin + w / 2f, areaMax - w / 2f))
            ribbons += RiverRibbon(
                key = spec.key, topKey = if (peelTop > columnTop) spec.key else key, bottomKey = spec.key,
                yTop = peelTop, yBottom = endBottom,
                topLeft = a, topRight = b, bottomLeft = center - w / 2f, bottomRight = center + w / 2f,
                curved = true, terminal = true, fade = if (peelTop > columnTop) 0f else m.bendHeight * 0.6f,
            )
            labels += centeredLabel(spec, center, labelTop, areaMin, max(areaMin, areaMax))
        }
        bottom = max(bottom, labelTop + spec.labelHeight)
    }
    return bottom
}

private fun Double.safe(): Double = if (isFinite() && this > 0.0) this else 0.0

/**
 * The stream at ([x], [y]): labels first (each at least [RiverMetrics.minTouch] tall), then ribbons widened by
 * [slack]; with several ribbons hit, the narrowest wins so thin streams stay tappable. Null for empty space.
 */
internal fun RiverLayout.streamAt(x: Float, y: Float, slack: Float, minTouch: Float): String? {
    for (label in labels) {
        val extra = ((minTouch - label.height) / 2f).coerceAtLeast(0f)
        if (x >= label.left - slack && x <= label.right + slack && y >= label.top - extra && y <= label.bottom + extra) {
            return label.key
        }
    }
    var best: String? = null
    var bestWidth = Float.MAX_VALUE
    for (ribbon in ribbons) {
        val (left, right) = ribbon.edgesAt(y) ?: continue
        if (x >= left - slack && x <= right + slack) {
            val width = right - left
            if (width < bestWidth) {
                best = ribbon.key
                bestWidth = width
            }
        }
    }
    return best
}

/** [key] and the streams it flows from, nearest first (e.g. a budget, the spent stream, the trunk). */
internal fun RiverLayout.lineageOf(key: String): List<String> {
    val result = ArrayList<String>()
    var current: String? = key
    while (current != null && current !in result) {
        result += current
        current = parents[current]
    }
    return result
}
