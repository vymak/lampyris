package cz.vymak.lampyris.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import cz.vymak.lampyris.domain.AccentColor
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/*
 * Accent colours (Settings → Barva): every accent but [AccentColor.LAMPYRIS] replaces the primary colours and tints
 * the surfaces of the brand scheme with one hue. The colours are generated in OKLCH (perceptual lightness), so every
 * hue keeps the contrast of the others: primary on the background ≥ 8:1 in dark and ≥ 5:1 in light, text ≥ 15:1
 * (AccentColorsTest). The amber secondary ("Přidat"), the error and the finance colours stay. The same values as
 * the web app's theme.css, so both look alike.
 */

/** The OKLCH hue of [this] accent in degrees; null for the brand colours. */
val AccentColor.hue: Double?
    get() = when (this) {
        AccentColor.LAMPYRIS -> null
        AccentColor.ROSE -> 12.0
        AccentColor.ORANGE -> 50.0
        AccentColor.YELLOW -> 88.0
        AccentColor.GREEN -> 150.0
        AccentColor.BLUE -> 255.0
        AccentColor.VIOLET -> 300.0
    }

/** The colour scheme of [accent] in the dark or light theme: the brand scheme itself for [AccentColor.LAMPYRIS]. */
fun accentColorScheme(accent: AccentColor, dark: Boolean): ColorScheme {
    val base = if (dark) LampyrisDarkColorScheme else LampyrisLightColorScheme
    val h = accent.hue ?: return base
    fun c(l: Double, chroma: Double) = oklch(l, chroma, h)
    return if (dark) {
        base.copy(
            primary = c(0.80, 0.14),
            onPrimary = c(0.22, 0.04),
            primaryContainer = c(0.40, 0.09),
            onPrimaryContainer = c(0.95, 0.04),
            inversePrimary = c(0.50, 0.12),
            surfaceTint = c(0.80, 0.14),
            secondaryContainer = c(0.35, 0.05),
            onSecondaryContainer = c(0.93, 0.04),
            tertiaryContainer = c(0.33, 0.05),
            onTertiaryContainer = c(0.92, 0.04),
            background = c(0.20, 0.02),
            onBackground = c(0.95, 0.015),
            surface = c(0.20, 0.02),
            onSurface = c(0.95, 0.015),
            surfaceVariant = c(0.29, 0.028),
            onSurfaceVariant = c(0.77, 0.03),
            inverseSurface = c(0.95, 0.015),
            inverseOnSurface = c(0.29, 0.028),
            outline = c(0.63, 0.04),
            outlineVariant = c(0.33, 0.03),
            surfaceDim = c(0.20, 0.02),
            surfaceBright = c(0.37, 0.034),
            surfaceContainerLowest = c(0.17, 0.016),
            surfaceContainerLow = c(0.22, 0.022),
            surfaceContainer = c(0.245, 0.025),
            surfaceContainerHigh = c(0.29, 0.028),
            surfaceContainerHighest = c(0.32, 0.03),
        )
    } else {
        base.copy(
            primary = c(0.50, 0.13),
            onPrimary = Color.White,
            primaryContainer = c(0.92, 0.05),
            onPrimaryContainer = c(0.25, 0.06),
            inversePrimary = c(0.80, 0.13),
            surfaceTint = c(0.50, 0.13),
            secondaryContainer = c(0.90, 0.03),
            onSecondaryContainer = c(0.30, 0.04),
            tertiaryContainer = c(0.91, 0.03),
            onTertiaryContainer = c(0.28, 0.04),
            background = c(0.98, 0.007),
            onBackground = c(0.22, 0.03),
            surface = c(0.98, 0.007),
            onSurface = c(0.22, 0.03),
            surfaceVariant = c(0.94, 0.014),
            onSurfaceVariant = c(0.45, 0.03),
            inverseSurface = c(0.28, 0.03),
            inverseOnSurface = c(0.95, 0.015),
            outline = c(0.60, 0.03),
            outlineVariant = c(0.87, 0.015),
            surfaceDim = c(0.91, 0.015),
            surfaceBright = c(0.98, 0.007),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = c(0.965, 0.009),
            surfaceContainer = c(0.95, 0.011),
            surfaceContainerHigh = c(0.93, 0.013),
            surfaceContainerHighest = c(0.91, 0.015),
        )
    }
}

/**
 * An OKLCH colour ([l] 0..1, [chroma], [hue] in degrees) in sRGB. Out-of-gamut channels are clipped; the chroma of
 * the accent tokens is low enough that they stay inside the gamut.
 */
internal fun oklch(l: Double, chroma: Double, hue: Double): Color {
    val rad = Math.toRadians(hue)
    val a = chroma * cos(rad)
    val b = chroma * sin(rad)
    val l1 = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
    val m1 = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
    val s1 = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
    val r = 4.0767416621 * l1 - 3.3077115913 * m1 + 0.2309699292 * s1
    val g = -1.2684380046 * l1 + 2.6097574011 * m1 - 0.3413193965 * s1
    val bl = -0.0041960863 * l1 - 0.7034186147 * m1 + 1.7076147010 * s1
    return Color(red = encode(r), green = encode(g), blue = encode(bl))
}

/** Linear light to the sRGB transfer curve, clipped to 0..1. */
private fun encode(linear: Double): Float {
    val x = linear.coerceIn(0.0, 1.0)
    val v = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055
    return v.toFloat()
}
