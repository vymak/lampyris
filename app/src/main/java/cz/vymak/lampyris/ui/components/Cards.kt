package cz.vymak.lampyris.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.financeColors
import kotlin.math.max
import kotlin.math.min

/**
 * Title of a screen section with an optional text action on the right ("Zobrazit vše ›"). The title is a heading for
 * screen readers. Default padding suits a full-width list; pass `PaddingValues(0.dp)` inside an already padded column.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(start = 16.dp, end = 4.dp, top = 16.dp, bottom = 4.dp),
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 12.dp)
                .semantics { heading() },
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel)
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * The Lampyris card edge: a 1 dp outlineVariant border (#1A3E4C in the brand dark theme) in a dark theme, where cards
 * (#0D2933) sit on the deep petrol background and need a crisp edge; null in a light theme, where cards are tonal.
 * Pass it as `border` to a Material `Card`/`Surface` so screen cards match the kit's [StatCard].
 */
@Composable
@ReadOnlyComposable
fun cardBorder(): BorderStroke? =
    if (MaterialTheme.financeColors.isDark) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null

/**
 * A dashboard KPI tile: icon in a tonal circle, a label and a value slot (typically a [MoneyText]; the slot gets
 * `amountMedium` as its text style). Clickable when [onClick] is set. Brand card look: surfaceContainer (#0D2933 in
 * dark), 16 dp corners (`shapes.large`) and the [cardBorder] in a dark theme.
 */
@Composable
fun StatCard(
    label: String,
    value: @Composable () -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    iconContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    iconContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    supporting: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    border: BorderStroke? = cardBorder(),
) {
    val colors = CardDefaults.cardColors(containerColor = containerColor, contentColor = contentColor)
    val shape = MaterialTheme.shapes.large
    val content: @Composable ColumnScope.() -> Unit = {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircleIcon(
                    icon = icon,
                    contentDescription = null,
                    size = 36.dp,
                    containerColor = iconContainerColor,
                    contentColor = iconContentColor,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(12.dp))
            ProvideTextStyle(MaterialTheme.typography.amountMedium) {
                value()
            }
            if (supporting != null) {
                Spacer(Modifier.height(4.dp))
                ProvideTextStyle(MaterialTheme.typography.bodySmall) {
                    supporting()
                }
            }
        }
    }
    if (onClick != null) {
        Card(onClick = onClick, modifier = modifier, shape = shape, colors = colors, border = border, content = content)
    } else {
        Card(modifier = modifier, shape = shape, colors = colors, border = border, content = content)
    }
}

/**
 * The hero container of the dashboard (net worth): extra-large rounded shape (20 dp), a diagonal gradient (by default
 * primaryContainer to tertiaryContainer: deep cyan #004F45 to deep teal #004A52 in the brand dark theme) and a soft
 * "firefly glow" of the primary colour (Glow Cyan) in the top-right corner.
 *
 * The gradient stops are adjusted for legibility before drawing (see [heroGradientStops]), because a dynamic
 * (Material You) dark scheme can have a light tertiaryContainer:
 * - in a dark theme with light content, each stop is darkened (hue and chroma kept) to at most the luminance of a
 *   dark container, so the card stays dark and the income/expense colours stay readable on it;
 * - every opaque stop is then moved toward the surface (or inverse surface) until [contentColor] reaches 4.5:1
 *   against it, also under the glow.
 * Stops that already pass are kept as they are, so the brand schemes look unchanged.
 */
@Composable
fun HeroCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    gradient: List<Color> = listOf(
        MaterialTheme.colorScheme.primaryContainer,
        MaterialTheme.colorScheme.tertiaryContainer,
    ),
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    contentPadding: PaddingValues = PaddingValues(24.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = MaterialTheme.financeColors.isDark
    val glow = scheme.primary.copy(alpha = HERO_GLOW_ALPHA)
    val stops = remember(gradient, contentColor, glow, isDark, scheme.surface, scheme.inverseSurface) {
        heroGradientStops(
            gradient = gradient,
            contentColor = contentColor,
            glow = glow,
            darkTheme = isDark,
            surface = scheme.surface,
            inverseSurface = scheme.inverseSurface,
        )
    }
    val background = remember(stops) {
        if (stops.size >= 2) Brush.linearGradient(stops) else SolidColor(stops.firstOrNull() ?: Color.Transparent)
    }
    val shape = MaterialTheme.shapes.extraLarge
    val inner: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(background)
                .drawBehind {
                    val center = Offset(size.width * 0.92f, size.height * 0.08f)
                    val radius = size.minDimension * 0.9f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(glow, Color.Transparent),
                            center = center,
                            radius = radius,
                        ),
                        radius = radius,
                        center = center,
                    )
                }
                .padding(contentPadding),
            content = content,
        )
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = shape,
            color = Color.Transparent,
            contentColor = contentColor,
            content = inner,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = Color.Transparent,
            contentColor = contentColor,
            content = inner,
        )
    }
}

/** Peak alpha of the primary-coloured glow in the top-right corner of [HeroCard] (both themes). */
private const val HERO_GLOW_ALPHA = 0.18f

/** WCAG 2.x minimum contrast ratio for normal-size text. */
private const val MIN_TEXT_CONTRAST = 4.5f

/**
 * Highest relative luminance of a hero gradient stop in a dark theme: about HCT tone 32, a "dark container". The
 * brand dark containers (#004F45, #004A52: luminance 0.06) are below it and stay untouched; light containers of a
 * dynamic dark scheme are darkened to it. Light text (tone 90) then has about 6.5:1 and the brand income mint about
 * 5.5:1 (the brand expense coral only about 3:1, so the hero shows expenses with a sign or icon as well).
 */
private const val HERO_DARK_MAX_LUMINANCE = 0.07f

private const val BISECTION_STEPS = 16

/** WCAG 2.x contrast ratio of two opaque colours (1..21). */
internal fun contrastRatio(first: Color, second: Color): Float {
    val a = first.luminance()
    val b = second.luminance()
    return (max(a, b) + 0.05f) / (min(a, b) + 0.05f)
}

/**
 * The gradient stops [HeroCard] actually draws: [gradient] made legible for [contentColor].
 *
 * 1. In a [darkTheme] with light content, an opaque stop lighter than [HERO_DARK_MAX_LUMINANCE] is darkened by
 *    lowering its Oklab lightness only (hue and chroma kept), so a light lavender becomes a deep violet, not grey.
 * 2. An opaque stop where [contentColor] has less than 4.5:1 (checked on the stop alone and under the peak of
 *    [glow]) is blended in Oklab toward whichever of [surface] / [inverseSurface] contrasts more with the content,
 *    by the smallest amount that passes.
 *
 * Translucent stops and an unspecified content colour are passed through unchanged.
 */
internal fun heroGradientStops(
    gradient: List<Color>,
    contentColor: Color,
    glow: Color,
    darkTheme: Boolean,
    surface: Color,
    inverseSurface: Color,
): List<Color> {
    if (!contentColor.isSpecified) return gradient
    val content = contentColor.copy(alpha = 1f)
    val lightContent = content.luminance() > 0.5f
    val towards = if (contrastRatio(content, surface) >= contrastRatio(content, inverseSurface)) {
        surface
    } else {
        inverseSurface
    }

    fun legible(background: Color): Boolean =
        contrastRatio(content, background) >= MIN_TEXT_CONTRAST &&
            contrastRatio(content, glow.compositeOver(background)) >= MIN_TEXT_CONTRAST

    return gradient.map { stop ->
        if (!stop.isSpecified || stop.alpha < 1f) return@map stop
        var color = stop
        if (darkTheme && lightContent && color.luminance() > HERO_DARK_MAX_LUMINANCE) {
            color = color.darkenedTo(HERO_DARK_MAX_LUMINANCE)
        }
        if (!legible(color)) {
            val start = color
            color = if (legible(lerp(start, towards, 1f))) {
                // Smallest blend toward the surface that passes (the contrast only grows along the blend).
                var low = 0f
                var high = 1f
                repeat(BISECTION_STEPS) {
                    val mid = (low + high) / 2f
                    if (legible(lerp(start, towards, mid))) high = mid else low = mid
                }
                lerp(start, towards, high)
            } else {
                towards // Best effort for an unusual content colour.
            }
        }
        color
    }
}

/**
 * This colour with its Oklab lightness lowered until its relative luminance is at most [maxLuminance]. Oklab a/b
 * (hue and chroma) are kept; an out-of-gamut result is clamped by the conversion back to sRGB.
 */
private fun Color.darkenedTo(maxLuminance: Float): Color {
    if (luminance() <= maxLuminance) return this
    val lab = convert(ColorSpaces.Oklab)
    fun withLightness(lightness: Float): Color =
        Color(lightness, lab.green, lab.blue, alpha, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
    var low = 0f
    var high = lab.red
    repeat(BISECTION_STEPS) {
        val mid = (low + high) / 2f
        if (withLightness(mid).luminance() <= maxLuminance) low = mid else high = mid
    }
    return withLightness(low)
}

/** Tone of an [InfoBanner]. */
enum class BannerTone { Info, Success, Warning, Error }

/**
 * One of a few ways to go on: an icon, what it is and what it means. [badge] marks the one that suits most. [footer] stands below a line
 * in the same card and is not a part of the tap. While [busy] the arrow is a progress.
 */
@Composable
fun ChoiceCard(
    icon: ImageVector,
    title: String,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    badge: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .alpha(if (enabled || busy) 1f else 0.5f)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(
                icon = icon,
                contentDescription = null,
                size = 48.dp,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                // Beside the title, or under it when the font is large.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    if (badge != null) ChoiceBadge(badge)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (footer != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            footer()
        }
    }
}

@Composable
private fun ChoiceBadge(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/**
 * A tonal inline message (e.g. the warning about an unencrypted http:// server). [icon] defaults to an icon matching
 * the [tone]; [action] is an optional trailing button, [actionBelow] one under a longer text.
 */
@Composable
fun InfoBanner(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: BannerTone = BannerTone.Info,
    title: String? = null,
    actionBelow: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val finance = MaterialTheme.financeColors
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        BannerTone.Info -> scheme.secondaryContainer to scheme.onSecondaryContainer
        BannerTone.Success -> finance.incomeContainer to finance.onIncomeContainer
        BannerTone.Warning -> finance.warningContainer to finance.onWarningContainer
        BannerTone.Error -> scheme.errorContainer to scheme.onErrorContainer
    }
    val resolvedIcon = icon ?: when (tone) {
        BannerTone.Info -> Icons.Rounded.Info
        BannerTone.Success -> Icons.Rounded.CheckCircle
        BannerTone.Warning -> Icons.Rounded.Warning
        BannerTone.Error -> Icons.Rounded.ErrorOutline
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(imageVector = resolvedIcon, contentDescription = null, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (title != null) {
                    Text(text = title, style = MaterialTheme.typography.titleSmall)
                }
                Text(text = text, style = MaterialTheme.typography.bodyMedium)
                if (actionBelow != null) actionBelow()
            }
            if (action != null) action()
        }
    }
}
