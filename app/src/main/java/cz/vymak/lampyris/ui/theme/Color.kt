package cz.vymak.lampyris.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/*
 * Lampyris brand palette: a crystal firefly in Glow Cyan and Amber Gold on a deep petrol night. Dark first; the dark
 * scheme is the default theme, the light scheme is optional. Every text/background pair below was checked for WCAG
 * contrast (see the notes on each scheme).
 */

// Core brand tokens (designer's compose_theme/Color.kt). Fixed colours: use them only where a colour must not follow
// the theme (e.g. a logo badge); screens use MaterialTheme.colorScheme / MaterialTheme.financeColors.
val DeepBase = Color(0xFF081E26)
val SurfaceDark = Color(0xFF0D2933)
val SurfaceElevated = Color(0xFF133642)
val SurfaceHighest = Color(0xFF194250)
val GlowCyan = Color(0xFF00D4B2)
val ElectricTeal = Color(0xFF00888B)
val AmberGold = Color(0xFFFFD000)
val AmberWarm = Color(0xFFFF9F1C)
val LightIce = Color(0xFFE0F7FA)
val MutedIce = Color(0xFF8FB5BE)

// Semantic finance tokens (dark theme values).
val IncomeMint = Color(0xFF2CEAA3)
val ExpenseCoral = Color(0xFFFF5A5F)
val TransferCyan = Color(0xFF00D4B2)

/** Card border of the dark theme (the scheme's outlineVariant). */
private val CardBorderDark = Color(0xFF1A3E4C)
/**
 * Field borders and the unchecked Switch thumb/border: >= 3:1 (WCAG 1.4.11) on the background (5.1:1) and every
 * surface container up to surfaceContainerHighest (3.3:1). Card borders stay the darker outlineVariant.
 */
private val OutlineDark = Color(0xFF6A93A0)
private val CyanContainer = Color(0xFF004F45)
private val AmberContainer = Color(0xFF4A3B00)
private val AmberLight = Color(0xFFFFE77A)
private val AmberDeep = Color(0xFF231B00)
private val CoralContainer = Color(0xFF6E1A1F)
private val CoralLight = Color(0xFFFFDAD9)
private val TealContainer = Color(0xFF004A52)

/**
 * Lampyris Dark, the default scheme.
 *
 * - Neutrals: background = surface = Deep Base #081E26 (top bars blend with the screen); containers are graded
 *   around Surface Dark #0D2933 (cards, navigation bar, menus = surfaceContainer) and Surface Elevated #133642
 *   (dialogs, search fields = surfaceContainerHigh); outlineVariant #1A3E4C is the 1 dp card border.
 * - Primary Glow Cyan (CTA, active states, focus), secondary Amber Gold (add-transaction FAB, budget warning), tertiary
 *   Electric Teal. secondaryContainer is deliberately a cool petrol, not amber: the kit and Material components use it
 *   for selection and neutral tonal fills (navigation indicator, filter chips, tonal buttons, icon circles, info
 *   banners), so amber stays a rare highlight and an info banner never looks like a warning (finance warningContainer
 *   is the amber one).
 * - Contrast (WCAG 2): onSurface >= 9.7:1 and onSurfaceVariant >= 4.9:1 on every surface container; primary >= 5.7:1
 *   and secondary >= 7.3:1 on every container; every on-colour >= 7.5:1 on its container. Known exceptions from the
 *   brand spec: tertiary #00888B as text is 2.5-4.3:1 (use it for graphics and large text), onTertiary is 4.3:1,
 *   error/expense #FF5A5F is 5.0:1 on cards but 4.2:1 on surfaceContainerHigh. outline #6A93A0 (field borders, the
 *   unchecked Switch) is >= 3.25:1 on every surface; the 1 dp card border is the darker outlineVariant.
 */
val LampyrisDarkColorScheme: ColorScheme = darkColorScheme(
    primary = GlowCyan,
    onPrimary = DeepBase,
    primaryContainer = CyanContainer,
    onPrimaryContainer = LightIce,
    inversePrimary = Color(0xFF006B5D),
    secondary = AmberGold,
    onSecondary = DeepBase,
    secondaryContainer = Color(0xFF1F4A5A),
    onSecondaryContainer = Color(0xFFC3EEF5),
    tertiary = ElectricTeal,
    onTertiary = Color.White,
    tertiaryContainer = TealContainer,
    onTertiaryContainer = Color(0xFFB4ECF4),
    background = DeepBase,
    onBackground = LightIce,
    surface = DeepBase,
    onSurface = LightIce,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = MutedIce,
    surfaceTint = GlowCyan,
    inverseSurface = LightIce,
    inverseOnSurface = SurfaceElevated,
    error = ExpenseCoral,
    onError = Color(0xFF2B0002),
    errorContainer = CoralContainer,
    onErrorContainer = CoralLight,
    outline = OutlineDark,
    outlineVariant = CardBorderDark,
    scrim = Color.Black,
    surfaceBright = Color(0xFF21495A),
    surfaceContainer = SurfaceDark,
    surfaceContainerHigh = SurfaceElevated,
    surfaceContainerHighest = SurfaceHighest,
    surfaceContainerLow = Color(0xFF0A242D),
    surfaceContainerLowest = Color(0xFF05171E),
    surfaceDim = DeepBase,
    primaryFixed = Color(0xFF9FF7E6),
    primaryFixedDim = GlowCyan,
    onPrimaryFixed = Color(0xFF00201B),
    onPrimaryFixedVariant = CyanContainer,
    secondaryFixed = AmberLight,
    secondaryFixedDim = AmberGold,
    onSecondaryFixed = AmberDeep,
    onSecondaryFixedVariant = AmberContainer,
    tertiaryFixed = Color(0xFFA6EEF0),
    tertiaryFixedDim = Color(0xFF4FD2D6),
    onTertiaryFixed = Color(0xFF002021),
    onTertiaryFixedVariant = TealContainer,
)

/**
 * Lampyris Light (optional), from the designer's light scheme, completed and contrast-checked: primary darkened from
 * #00888B to #006D70 and error from #D32F2F to #BA1A1A so both stay >= 4.5:1 on every surface container, onSecondary
 * dark instead of white (white on #C79A00 is 2.6:1), surface = background so top bars blend, outline darkened to
 * #62818A (>= 3:1 as a field border). onSurface >= 13:1, onSurfaceVariant >= 5.5:1, primary/tertiary/error >= 4.9:1
 * on every container. secondary (amber #C79A00) is a fill colour only (FAB, budget warning bar), never text.
 */
val LampyrisLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF006D70),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC2F5EC),
    onPrimaryContainer = DeepBase,
    inversePrimary = GlowCyan,
    secondary = Color(0xFFC79A00),
    onSecondary = AmberDeep,
    secondaryContainer = Color(0xFFC9DFE6),
    onSecondaryContainer = Color(0xFF0E3440),
    tertiary = Color(0xFF2A6478),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFC8E2F2),
    onTertiaryContainer = Color(0xFF0A2F3D),
    background = Color(0xFFF4FAFB),
    onBackground = DeepBase,
    surface = Color(0xFFF4FAFB),
    onSurface = DeepBase,
    surfaceVariant = Color(0xFFE4F1F4),
    onSurfaceVariant = Color(0xFF3E5E67),
    surfaceTint = Color(0xFF006D70),
    inverseSurface = Color(0xFF12303A),
    inverseOnSurface = LightIce,
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF8C1D18),
    outline = Color(0xFF62818A),
    outlineVariant = Color(0xFFC2D7DD),
    scrim = Color.Black,
    surfaceBright = Color(0xFFF4FAFB),
    surfaceContainer = Color(0xFFE8F2F4),
    surfaceContainerHigh = Color(0xFFE2EDF0),
    surfaceContainerHighest = Color(0xFFDCE8EB),
    surfaceContainerLow = Color(0xFFEEF6F8),
    surfaceContainerLowest = Color.White,
    surfaceDim = Color(0xFFD3E0E3),
    primaryFixed = Color(0xFFC2F5EC),
    primaryFixedDim = Color(0xFF7FDCCB),
    onPrimaryFixed = Color(0xFF00201B),
    onPrimaryFixedVariant = Color(0xFF00504A),
    secondaryFixed = AmberLight,
    secondaryFixedDim = Color(0xFFF2C400),
    onSecondaryFixed = AmberDeep,
    onSecondaryFixedVariant = AmberContainer,
    tertiaryFixed = Color(0xFFC8E2F2),
    tertiaryFixedDim = Color(0xFFA3CBDF),
    onTertiaryFixed = Color(0xFF001F2A),
    onTertiaryFixedVariant = Color(0xFF0F4B5E),
)

/*
 * Categorical chart palette (8 slots, fixed order, same hue order in both modes: cyan, amber, magenta, orange, violet,
 * green, blue, red). Checked with the dataviz validator (OKLCH lightness band, chroma >= 0.10, Machado 2009 CVD): worst
 * adjacent protan/deutan delta E 13.5 dark / 11.3 light (target >= 8), worst adjacent normal-vision delta E 18.3 / 17.7
 * (floor 15), every slot >= 3:1 against the cards (dark #0D2933: >= 3.9:1, light #E8F2F4: >= 3.2:1). Charts still
 * show a legend or labels, so colour is never the only cue.
 */
internal val ChartPaletteDark: List<Color> = listOf(
    Color(0xFF07B89B), // cyan
    Color(0xFFC19600), // amber
    Color(0xFFDB5FA1), // magenta
    Color(0xFFE47602), // orange
    Color(0xFF936DD9), // violet
    Color(0xFF4AAB42), // green
    Color(0xFF3D8FE4), // blue
    Color(0xFFE55454), // red
)

internal val ChartPaletteLight: List<Color> = listOf(
    Color(0xFF078E7D),
    Color(0xFFAE7C02),
    Color(0xFFC34189),
    Color(0xFFD16100),
    Color(0xFF6E44BC),
    Color(0xFF218B30),
    Color(0xFF1467C2),
    Color(0xFFCC3336),
)

/** Neutral slate of the "Ostatní" (other) chart bucket: >= 3:1 on every surface container of its theme. */
internal val ChartOtherDark = Color(0xFF6E8C95)
internal val ChartOtherLight = Color(0xFF6A848C)
