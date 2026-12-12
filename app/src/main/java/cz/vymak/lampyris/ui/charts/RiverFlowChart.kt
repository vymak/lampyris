package cz.vymak.lampyris.ui.charts

import android.animation.ValueAnimator
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** How a stream of a [RiverFlowChart] is filled. */
enum class RiverStreamStyle {
    /** Money that actually flowed: solid, with moving particles. */
    SOLID,

    /** Money that is expected or reserved (planned payments, room left in budgets): translucent with stripes. */
    RESERVED,

    /** A shortfall (deficit): translucent with stripes, drawn like an overspent budget. */
    HATCHED,
}

/**
 * One stream of a [RiverFlowChart].
 *
 * @param key unique in the chart; reported by [RiverFlowChart]'s onStreamSelected.
 * @param value positive (the width is proportional to it).
 * @param label the name shown under the stream (one line, ellipsized).
 * @param valueText the value line under the name (an amount or a share).
 * @param hatchedFraction 0..1: the right part of the stream drawn with stripes (spending above a budget's limit).
 * @param children what the stream splits into when it is the expanded one (summing to [value]).
 */
@Immutable
data class RiverStream(
    val key: String,
    val value: Double,
    val label: String,
    val valueText: String,
    val color: Color,
    val style: RiverStreamStyle = RiverStreamStyle.SOLID,
    val hatchedFraction: Float = 0f,
    val children: List<RiverStream> = emptyList(),
)

/** Colours of a [RiverFlowChart]'s texts and decorations (the streams bring their own). */
@Immutable
data class RiverChartColors(
    val label: Color,
    val value: Color,
    val pill: Color,
    val pillBorder: Color,
    val leader: Color,
    val hatch: Color,
    val particle: Color,
)

/** Default [RiverChartColors] from the Material colour scheme. */
@Composable
fun riverChartColors(): RiverChartColors {
    val scheme = MaterialTheme.colorScheme
    return RiverChartColors(
        label = scheme.onSurfaceVariant,
        value = scheme.onSurface,
        pill = scheme.surfaceContainerHighest,
        pillBorder = scheme.outlineVariant,
        leader = scheme.outlineVariant,
        hatch = scheme.onSurface.copy(alpha = 0.35f),
        particle = Color.White.copy(alpha = 0.75f),
    )
}

/**
 * Animation state of a [RiverFlowChart] that outlives the chart's own composition, e.g. a `LazyColumn` item that is
 * scrolled away and back: the river fills only once per `revealKey` and an expanded branch unrolls only when it changes.
 */
@Stable
class RiverFlowState internal constructor() {
    internal val reveal = Animatable(0f)
    internal var revealedKey: Any? = NotShown
    internal val unroll = Animatable(1f)
    internal var shownExpanded: Any? = NotShown

    internal companion object {
        val NotShown = Any()
    }
}

/** A [RiverFlowState] remembered where it is called (put it outside a lazy item). */
@Composable
fun rememberRiverFlowState(): RiverFlowState = remember { RiverFlowState() }

/**
 * Vertical river (Sankey) chart: [sources] merge into a trunk that splits into [outflows]; the outflow named
 * [expandedKey] continues below as a cascade of its children. Widths are proportional to the values. Tapping a stream
 * (or its label) selects it, which highlights it and the streams it flows from; tapping it again or empty space clears
 * the selection (hoisted: [selectedKey], [onStreamSelected]).
 *
 * The river fills from the top when [revealKey] changes (e.g. a new period) and an expanded branch unrolls on its own.
 * With [flowAnimation], light particles drift down the solid streams while the chart is visible, the app is resumed
 * and system animations are on; they pause after 30 s without a touch on the chart.
 *
 * Drawing is split for smooth motion: the river itself is drawn once into an offscreen layer (the fill and the unroll
 * only move that layer's clip), and the particles are a separate light layer redrawn every frame.
 *
 * The chart sizes its own height from its width. The texts are drawn on the canvas, so give an accessible summary in
 * [contentDescription] and list the streams elsewhere for screen readers.
 */
@Composable
fun RiverFlowChart(
    sources: List<RiverStream>,
    outflows: List<RiverStream>,
    trunkColor: Color,
    contentDescription: String,
    modifier: Modifier = Modifier,
    trunkLabel: String? = null,
    trunkValueText: String? = null,
    expandedKey: String? = null,
    selectedKey: String? = null,
    onStreamSelected: (String?) -> Unit = {},
    revealKey: Any? = null,
    animate: Boolean = true,
    flowAnimation: Boolean = true,
    colors: RiverChartColors = riverChartColors(),
    state: RiverFlowState = rememberRiverFlowState(),
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val nameStyle = MaterialTheme.typography.labelMedium.copy(color = colors.label)
    val valueStyle = MaterialTheme.typography.labelLarge.copy(color = colors.value, fontFeatureSettings = ChartDefaults.TabularFigures)
    val metrics = remember(density) { riverMetrics(density) }

    // Entry fill: once per revealKey; an interrupted fill (the chart left the screen) continues where it stopped.
    LaunchedEffect(revealKey, animate) {
        if (!animate) {
            state.revealedKey = revealKey
            state.reveal.snapTo(1f)
            return@LaunchedEffect
        }
        if (state.revealedKey != revealKey) {
            state.revealedKey = revealKey
            state.reveal.snapTo(0f)
            // Let the first (heaviest) frame of the new content pass before the water starts to move.
            withFrameMillis { }
        }
        state.reveal.animateTo(1f, tween(durationMillis = 1100, easing = FastOutSlowInEasing))
    }
    // The unrolling of an expanded branch (not on the first composition: the fill covers it).
    LaunchedEffect(expandedKey, animate) {
        when {
            state.shownExpanded === RiverFlowState.NotShown -> state.shownExpanded = expandedKey
            state.shownExpanded != expandedKey -> {
                state.shownExpanded = expandedKey
                if (animate && expandedKey != null) {
                    state.unroll.snapTo(0f)
                    state.unroll.animateTo(1f, tween(durationMillis = 650, easing = FastOutSlowInEasing))
                } else {
                    state.unroll.snapTo(1f)
                }
            }
            else -> state.unroll.animateTo(1f, tween(durationMillis = 650, easing = FastOutSlowInEasing))
        }
    }

    // Selection emphasis: fades in and out; the last selected key stays highlighted while fading out.
    var lastSelected by remember { mutableStateOf(selectedKey) }
    LaunchedEffect(selectedKey) { if (selectedKey != null) lastSelected = selectedKey }
    val shownSelection = selectedKey ?: lastSelected
    val dim = animateFloatAsState(
        targetValue = if (selectedKey != null) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "riverDim",
    )

    // Particles: a frame loop that only touches the particle layer. Touches are noted without recomposing.
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    val resumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val animatorsOn = remember(resumed) { ValueAnimator.areAnimatorsEnabled() }
    val inspection = LocalInspectionMode.current
    val lastTouch = remember { mutableLongStateOf(0L) }
    var idle by remember { mutableStateOf(false) }
    val frameTime = remember { mutableLongStateOf(0L) }
    val revealDone by remember(state) { derivedStateOf { state.reveal.value >= 1f } }
    val particlesOn = flowAnimation && animatorsOn && resumed && !inspection && revealDone && !idle
    LaunchedEffect(particlesOn) {
        if (!particlesOn) return@LaunchedEffect
        var started = -1L
        while (true) {
            val now = withInfiniteAnimationFrameMillis { it }
            if (started < 0L) started = now
            frameTime.longValue = now
            if (now - max(started, lastTouch.longValue) > PARTICLE_IDLE_MILLIS) {
                idle = true
                break
            }
        }
    }

    val currentSelected by rememberUpdatedState(selectedKey)
    val currentOnSelected by rememberUpdatedState(onStreamSelected)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val width = constraints.maxWidth.toFloat()
        val expanded = outflows.firstOrNull { it.key == expandedKey && it.children.isNotEmpty() }
        val total = max(sources.sumOf { it.value.coerceAtLeast(0.0) }, outflows.sumOf { it.value.coerceAtLeast(0.0) })
        val budget = riverLabelBudget(
            sourceCount = sources.size,
            outflowCount = outflows.size,
            expandedShare = if (expanded != null && total > 0.0) (expanded.value / total).toFloat() else 0f,
            width = width,
            metrics = metrics,
        )
        val texts = remember(sources, outflows, expandedKey, width, nameStyle, valueStyle, trunkLabel, trunkValueText) {
            measureRiverTexts(
                sources = sources,
                outflows = outflows,
                expanded = expanded,
                budget = budget,
                trunkLabel = trunkLabel,
                trunkValueText = trunkValueText,
                measure = { text, style, maxWidth ->
                    textMeasurer.measure(
                        text = text,
                        style = style,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        constraints = Constraints(maxWidth = maxWidth.roundToInt().coerceAtLeast(1)),
                    )
                },
                nameStyle = nameStyle,
                valueStyle = valueStyle,
                gap = with(density) { 6.dp.toPx() },
            )
        }
        val layout = remember(texts, width, metrics) {
            riverLayout(
                sources = texts.sourceSpecs,
                outflows = texts.outflowSpecs,
                expandedKey = expanded?.key,
                width = width,
                metrics = metrics,
                trunkPill = texts.trunkPill?.let { it.width to it.height },
            )
        }
        val styles = remember(sources, outflows, trunkColor) { riverStyles(sources, outflows, trunkColor) }
        val cascadeTop = remember(layout, expanded) { expanded?.let { e -> layout.labels.firstOrNull { it.key == e.key }?.top } }
        val emphasis = remember(layout, shownSelection, dim) {
            RiverEmphasis(shownSelection, shownSelection?.let { layout.lineageOf(it).toSet() }.orEmpty(), dim)
        }
        val heightDp = with(density) { layout.height.toDp() }

        // The fill and the unroll clip both layers; reading the progress here only updates the layers' clips.
        val revealClip: GraphicsLayerScope.() -> Unit = {
            val entry = state.reveal.value * size.height
            val unrolled = cascadeTop?.let { it + state.unroll.value * (size.height - it) } ?: size.height
            val bottom = min(entry, unrolled)
            clip = bottom < size.height
            shape = if (clip) RevealShape(bottom) else RectangleShape
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .height(heightDp)
                .semantics { this.contentDescription = contentDescription }
                .pointerInput(Unit) {
                    // Any touch keeps the particles going (without consuming anything).
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        lastTouch.longValue = System.nanoTime() / 1_000_000L
                        if (idle) idle = false
                    }
                }
                .pointerInput(layout) {
                    detectTapGestures { position ->
                        val hit = layout.streamAt(position.x, position.y, slack = 6.dp.toPx(), minTouch = metrics.minTouch)
                        currentOnSelected(if (hit == null || hit == currentSelected) null else hit)
                    }
                },
        ) {
            // The river: recorded and rasterised once into an offscreen layer, redrawn only when the selection fades.
            Spacer(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        revealClip()
                    }
                    .drawWithCache {
                        // Pieces of one stream meet edge to edge; a hairline of overlap hides the anti-aliasing seam.
                        val overlap = 0.75f
                        val paths = layout.ribbons.map { ribbonPath(it, overlap) }
                        val hatchedPaths = layout.ribbons.map { ribbon ->
                            val fraction = styles.hatchedFraction[ribbon.key] ?: 0f
                            if (fraction > 0f && ribbon.key == ribbon.bottomKey) ribbonPath(ribbon.subBand(1f - fraction, 1f), overlap) else null
                        }
                        val brushes = layout.ribbons.map { ribbon ->
                            val top = styles.colorOf(ribbon.topKey)
                            val bottom = styles.colorOf(ribbon.bottomKey)
                            if (top == bottom) {
                                SolidColor(top)
                            } else {
                                val end = ribbon.yTop + if (ribbon.fade > 0f) ribbon.fade else ribbon.height
                                Brush.verticalGradient(listOf(top, bottom), startY = ribbon.yTop, endY = max(end, ribbon.yTop + 1f))
                            }
                        }
                        val stripes = stripeBrush(spacing = 7.dp.toPx(), width = 2.dp.toPx())
                        val capHeight = metrics.capHeight
                        val leaderWidth = 1.dp.toPx()
                        onDrawBehind {
                            layout.ribbons.forEachIndexed { i, ribbon ->
                                val style = styles.styleOf(ribbon.key)
                                val alpha = emphasis.alphaOf(ribbon.key)
                                val base = when (style) {
                                    RiverStreamStyle.SOLID -> 1f
                                    RiverStreamStyle.RESERVED, RiverStreamStyle.HATCHED -> 0.38f
                                }
                                drawPath(paths[i], brushes[i], alpha = base * alpha)
                                if (style != RiverStreamStyle.SOLID) {
                                    drawPath(
                                        paths[i],
                                        stripes,
                                        alpha = 0.75f * alpha,
                                        colorFilter = ColorFilter.tint(styles.colorOf(ribbon.key), BlendMode.SrcIn),
                                    )
                                }
                                hatchedPaths[i]?.let { sub ->
                                    drawPath(sub, stripes, alpha = alpha, colorFilter = ColorFilter.tint(colors.hatch, BlendMode.SrcIn))
                                }
                                if (ribbon.terminal) {
                                    val capWidth = ribbon.bottomWidth
                                    drawRoundRect(
                                        color = styles.colorOf(ribbon.bottomKey),
                                        topLeft = Offset(ribbon.bottomLeft, ribbon.yBottom - capHeight),
                                        size = Size(capWidth, capHeight * 2f),
                                        cornerRadius = CornerRadius(min(capHeight, capWidth / 2f)),
                                        alpha = alpha,
                                    )
                                }
                            }
                            layout.labels.forEach { label ->
                                val alpha = emphasis.alphaOf(label.key)
                                if (label.hasLeader) {
                                    drawLine(
                                        color = colors.leader,
                                        start = Offset(label.leaderX, label.leaderY),
                                        end = Offset(label.centerX, if (label.leaderY < label.top) label.top else label.bottom),
                                        strokeWidth = leaderWidth,
                                        alpha = alpha,
                                    )
                                }
                                val text = texts.labelOf(label.key) ?: return@forEach
                                when (label.kind) {
                                    RiverLabelKind.STACKED -> drawStacked(text, label, alpha)
                                    RiverLabelKind.PILL -> drawPill(text, label, colors, alpha)
                                }
                            }
                        }
                    },
            )
            // The particles: a light layer of its own, the only thing redrawn every frame.
            if (particlesOn) {
                Spacer(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer { revealClip() }
                        .drawWithCache {
                            val flows = particleFlows(layout, styles, this)
                            val speed = PARTICLE_SPEED_DP_PER_SECOND.dp.toPx() / 1000f
                            onDrawBehind {
                                val time = frameTime.longValue
                                for (flow in flows) {
                                    val ribbon = flow.ribbon
                                    val alpha = colors.particle.alpha * emphasis.alphaOf(ribbon.key)
                                    val step = time * speed / ribbon.height
                                    for (seed in flow.seeds) {
                                        val f = ((step + seed.phase) % 1f + 1f) % 1f
                                        drawCircle(
                                            color = colors.particle,
                                            radius = seed.radius,
                                            center = Offset(ribbon.pointX(f, seed.lateral), ribbon.yTop + ribbon.height * f),
                                            alpha = alpha * sin(PI * f).toFloat(),
                                        )
                                    }
                                }
                            }
                        },
                )
            }
        }
    }
}

/** Opacity of each stream for the current selection; [dim] (0..1) fades it in and out and is read while drawing. */
@Stable
private class RiverEmphasis(private val selection: String?, private val lineage: Set<String>, private val dim: State<Float>) {
    fun alphaOf(key: String): Float {
        if (selection == null) return 1f
        val target = when {
            key == selection -> 1f
            key in lineage -> 0.6f
            else -> 0.25f
        }
        return 1f + (target - 1f) * dim.value
    }
}

/** The clip of the fill: everything above [bottom]. */
private class RevealShape(private val bottom: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(Rect(0f, 0f, size.width, bottom.coerceIn(0f, size.height)))
}

/**
 * Diagonal stripes as a repeating white tile (45°, [spacing] apart, [width] thick): a path filled with it and tinted
 * draws the overspent / reserved pattern without clipping, which keeps it on the GPU.
 */
private fun stripeBrush(spacing: Float, width: Float): ShaderBrush {
    val size = spacing.roundToInt().coerceAtLeast(2)
    val bitmap = ImageBitmap(size, size)
    val canvas = Canvas(bitmap)
    val paint = Paint().apply {
        color = Color.White
        strokeWidth = width
        style = PaintingStyle.Stroke
        isAntiAlias = true
    }
    val s = size.toFloat()
    // The lines x + y = 0, s and 2s cross the tile, so the pattern continues seamlessly into the neighbouring tiles.
    canvas.drawLine(Offset(-s, s), Offset(s, -s), paint)
    canvas.drawLine(Offset(0f, s), Offset(s, 0f), paint)
    canvas.drawLine(Offset(0f, 2f * s), Offset(2f * s, 0f), paint)
    return ShaderBrush(ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated))
}

/** The particles of one solid ribbon. */
private class ParticleFlow(val ribbon: RiverRibbon, val seeds: List<ParticleSeed>)

private fun particleFlows(layout: RiverLayout, styles: RiverStyles, density: Density): List<ParticleFlow> =
    layout.ribbons
        .filter { styles.styleOf(it.key) == RiverStreamStyle.SOLID && it.height > 0f }
        .map { ParticleFlow(it, particleSeeds(it, density)) }

private const val PARTICLE_SPEED_DP_PER_SECOND = 36f
private const val PARTICLE_IDLE_MILLIS = 30_000L

/** The dp sizes of the river, in pixels. */
private fun riverMetrics(density: Density): RiverMetrics = with(density) {
    RiverMetrics(
        padding = 8.dp.toPx(),
        verticalPadding = 8.dp.toPx(),
        seam = 2.dp.toPx(),
        minStream = 3.dp.toPx(),
        maxTrunkFraction = 0.42f,
        maxTrunk = 200.dp.toPx(),
        mergeHeight = 56.dp.toPx(),
        trunkHeight = 20.dp.toPx(),
        splitHeight = 88.dp.toPx(),
        bendHeight = 44.dp.toPx(),
        cascadeStep = 52.dp.toPx(),
        nodeGap = 8.dp.toPx(),
        labelGap = 6.dp.toPx(),
        labelRowGap = 6.dp.toPx(),
        capHeight = 4.dp.toPx(),
        pillPaddingH = 12.dp.toPx(),
        pillPaddingV = 6.dp.toPx(),
        pillMargin = 10.dp.toPx(),
        minTouch = 48.dp.toPx(),
    )
}

/**
 * The closed outline of a ribbon (cubic edges with vertical tangents, or a trapezoid), stretched by [overlap] pixels
 * above and (unless it ends with a cap) below, so neighbouring pieces of a stream overlap instead of leaving a seam.
 */
private fun ribbonPath(r: RiverRibbon, overlap: Float): Path = Path().apply {
    val top = r.yTop - overlap
    val bottom = if (r.terminal) r.yBottom else r.yBottom + overlap
    moveTo(r.topLeft, top)
    lineTo(r.topRight, top)
    lineTo(r.topRight, r.yTop)
    if (r.curved) {
        val mid = (r.yTop + r.yBottom) / 2f
        cubicTo(r.topRight, mid, r.bottomRight, mid, r.bottomRight, r.yBottom)
        lineTo(r.bottomRight, bottom)
        lineTo(r.bottomLeft, bottom)
        lineTo(r.bottomLeft, r.yBottom)
        cubicTo(r.bottomLeft, mid, r.topLeft, mid, r.topLeft, r.yTop)
    } else {
        lineTo(r.bottomRight, bottom)
        lineTo(r.bottomLeft, bottom)
    }
    close()
}

/** A measured two-line label (name, value) or one-line pill (name and value side by side). */
private class RiverText(val name: TextLayoutResult?, val value: TextLayoutResult?, val gap: Float) {
    val stackedWidth: Float get() = max(name?.size?.width ?: 0, value?.size?.width ?: 0).toFloat()
    val stackedHeight: Float get() = ((name?.size?.height ?: 0) + (value?.size?.height ?: 0)).toFloat()
    val pillWidth: Float get() = (name?.size?.width ?: 0) + (value?.size?.width ?: 0) + if (name != null && value != null) gap else 0f
    val pillHeight: Float get() = max(name?.size?.height ?: 0, value?.size?.height ?: 0).toFloat()
}

private class RiverTexts(
    val sourceSpecs: List<RiverNodeSpec>,
    val outflowSpecs: List<RiverNodeSpec>,
    val trunkPill: RiverPillSize?,
    private val stacked: Map<String, RiverText>,
    private val pills: Map<String, RiverText>,
) {
    /** The text for a label: pills for the trunk and the expanded stream, two lines otherwise. */
    fun labelOf(key: String): Pair<RiverText, Boolean>? =
        pills[key]?.let { it to true } ?: stacked[key]?.let { it to false }
}

private class RiverPillSize(val width: Float, val height: Float)

private fun measureRiverTexts(
    sources: List<RiverStream>,
    outflows: List<RiverStream>,
    expanded: RiverStream?,
    budget: RiverLabelBudget,
    trunkLabel: String?,
    trunkValueText: String?,
    measure: (String, TextStyle, Float) -> TextLayoutResult,
    nameStyle: TextStyle,
    valueStyle: TextStyle,
    gap: Float,
): RiverTexts {
    val stacked = HashMap<String, RiverText>()
    val pills = HashMap<String, RiverText>()

    fun stackedText(stream: RiverStream, maxWidth: Float): RiverText {
        val width = maxWidth.coerceAtLeast(24f)
        return RiverText(
            name = stream.label.takeIf { it.isNotEmpty() }?.let { measure(it, nameStyle, width) },
            value = stream.valueText.takeIf { it.isNotEmpty() }?.let { measure(it, valueStyle, width) },
            gap = gap,
        ).also { stacked[stream.key] = it }
    }

    fun pillText(key: String, name: String, value: String): RiverText {
        val valueLayout = value.takeIf { it.isNotEmpty() }?.let { measure(it, valueStyle, budget.pill) }
        val nameWidth = (budget.pill - (valueLayout?.size?.width ?: 0) - gap).coerceAtLeast(24f)
        return RiverText(
            name = name.takeIf { it.isNotEmpty() }?.let { measure(it, nameStyle, nameWidth) },
            value = valueLayout,
            gap = gap,
        ).also { pills[key] = it }
    }

    fun spec(stream: RiverStream, maxWidth: Float, children: List<RiverNodeSpec> = emptyList()): RiverNodeSpec {
        val text = stackedText(stream, maxWidth)
        val pill = if (stream === expanded) pillText(stream.key, stream.label, stream.valueText) else null
        return RiverNodeSpec(
            key = stream.key,
            value = stream.value,
            labelWidth = text.stackedWidth,
            labelHeight = text.stackedHeight,
            pillWidth = pill?.pillWidth ?: text.stackedWidth,
            pillHeight = pill?.pillHeight ?: text.stackedHeight,
            children = children,
        )
    }

    val sourceSpecs = sources.map { spec(it, budget.source) }
    val outflowSpecs = outflows.map { stream ->
        val children = if (stream === expanded) {
            stream.children.mapIndexed { index, child ->
                val last = index == stream.children.lastIndex
                spec(child, if (last) budget.middleChild else budget.sideChild)
            }
        } else {
            emptyList()
        }
        spec(stream, budget.outflow, children)
    }
    val trunkPill = if (sources.size > 1 && (trunkLabel != null || trunkValueText != null)) {
        val text = pillText(RIVER_TRUNK_KEY, trunkLabel.orEmpty(), trunkValueText.orEmpty())
        RiverPillSize(text.pillWidth, text.pillHeight)
    } else {
        null
    }
    return RiverTexts(sourceSpecs, outflowSpecs, trunkPill, stacked, pills)
}

private fun DrawScope.drawStacked(text: Pair<RiverText, Boolean>, label: RiverLabel, alpha: Float) {
    val t = text.first
    var y = label.top
    t.name?.let { layout ->
        drawText(layout, topLeft = Offset(label.left + (label.width - layout.size.width) / 2f, y), alpha = alpha)
        y += layout.size.height
    }
    t.value?.let { layout ->
        drawText(layout, topLeft = Offset(label.left + (label.width - layout.size.width) / 2f, y), alpha = alpha)
    }
}

private fun DrawScope.drawPill(text: Pair<RiverText, Boolean>, label: RiverLabel, colors: RiverChartColors, alpha: Float) {
    val t = text.first
    val radius = CornerRadius(label.height / 2f)
    drawRoundRect(color = colors.pill, topLeft = Offset(label.left, label.top), size = Size(label.width, label.height), cornerRadius = radius, alpha = alpha)
    drawRoundRect(
        color = colors.pillBorder,
        topLeft = Offset(label.left, label.top),
        size = Size(label.width, label.height),
        cornerRadius = radius,
        style = Stroke(width = 1.dp.toPx()),
        alpha = alpha,
    )
    var x = label.left + (label.width - t.pillWidth) / 2f
    t.name?.let { layout ->
        drawText(layout, topLeft = Offset(x, label.top + (label.height - layout.size.height) / 2f), alpha = alpha)
        x += layout.size.width + t.gap
    }
    t.value?.let { layout ->
        drawText(layout, topLeft = Offset(x, label.top + (label.height - layout.size.height) / 2f), alpha = alpha)
    }
}

/** Colours, styles and hatched parts of the streams by key. */
private class RiverStyles(
    private val colors: Map<String, Color>,
    private val styles: Map<String, RiverStreamStyle>,
    val hatchedFraction: Map<String, Float>,
    private val trunk: Color,
) {
    fun colorOf(key: String): Color = colors[key] ?: trunk
    fun styleOf(key: String): RiverStreamStyle = styles[key] ?: RiverStreamStyle.SOLID
}

private fun riverStyles(sources: List<RiverStream>, outflows: List<RiverStream>, trunk: Color): RiverStyles {
    val all = sources + outflows + outflows.flatMap { it.children }
    return RiverStyles(
        colors = all.associate { it.key to it.color } + (RIVER_TRUNK_KEY to trunk),
        styles = all.associate { it.key to it.style },
        hatchedFraction = all.filter { it.hatchedFraction > 0f }.associate { it.key to it.hatchedFraction.coerceIn(0f, 1f) },
        trunk = trunk,
    )
}

/** A particle's fixed traits: position across the ribbon (0..1), phase along it (0..1) and radius in px. */
private class ParticleSeed(val lateral: Float, val phase: Float, val radius: Float)

/** Deterministic particles for a ribbon: about one per 14 dp of width, 1 to 6. */
private fun particleSeeds(ribbon: RiverRibbon, density: Density): List<ParticleSeed> {
    val width = (ribbon.topWidth + ribbon.bottomWidth) / 2f
    val count = (width / (14f * density.density)).toInt().coerceIn(1, 6)
    val random = java.util.Random(ribbon.key.hashCode().toLong() * 31L + ribbon.yTop.toLong())
    return List(count) {
        ParticleSeed(
            lateral = 0.15f + random.nextFloat() * 0.7f,
            phase = random.nextFloat(),
            radius = (1.5f + random.nextFloat() * 0.7f) * density.density,
        )
    }
}
