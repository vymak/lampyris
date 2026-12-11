package cz.vymak.lampyris.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** OpenType feature for tabular (fixed-width) figures, so amounts line up in lists and do not jump when animating. */
const val TABULAR_NUMBERS_FEATURE: String = "tnum"

private val Base = Typography()

/**
 * Material 3 type scale (system sans) merged with the Lampyris brand type (designer's compose_theme/Type.kt):
 * - displaySmall (the hero amount, see [amountHero]) is bold 32/38 sp with tight tracking and tabular figures;
 * - headlineMedium is semibold 24/30 sp (headlineSmall steps down to 22/28 sp to keep the hierarchy), titleMedium
 *   semibold 16/22 sp, bodyMedium 14/20 sp;
 * - labelMedium keeps the SYSTEM SANS family. The brand file sets it monospace, but labelMedium is the label style of
 *   the Material navigation bar and rail and of chips, where a monospace face looks broken; it gets the brand's
 *   medium weight, 0.4 sp tracking and tabular figures instead, so numbers in chips and small labels still align.
 * All amount styles below use tabular figures ("tnum").
 */
val LampyrisTypography: Typography = Base.copy(
    displayLarge = Base.displayLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.5).sp),
    displayMedium = Base.displayMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.5).sp),
    displaySmall = Base.displaySmall.copy(
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = TABULAR_NUMBERS_FEATURE,
    ),
    headlineLarge = Base.headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
    headlineMedium = Base.headlineMedium.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.25).sp,
    ),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyMedium = Base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = Base.labelMedium.copy(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
        fontFeatureSettings = TABULAR_NUMBERS_FEATURE,
    ),
)

/** This style with tabular figures ("tnum"). */
fun TextStyle.tabularNumbers(): TextStyle = copy(fontFeatureSettings = TABULAR_NUMBERS_FEATURE)

/** Shorthand for [tabularNumbers]. */
val TextStyle.tabular: TextStyle get() = tabularNumbers()

/** Hero amount (dashboard net worth, account balance header): displaySmall with tabular figures. */
val Typography.amountHero: TextStyle get() = displaySmall.tabularNumbers()

/** Large amount (card totals, detail headers): headlineMedium with tabular figures. */
val Typography.amountLarge: TextStyle get() = headlineMedium.tabularNumbers()

/** Medium amount (KPI values, list totals): titleLarge with tabular figures. */
val Typography.amountMedium: TextStyle get() = titleLarge.tabularNumbers()

/** Amount in list rows: titleMedium with tabular figures. */
val Typography.amountListItem: TextStyle get() = titleMedium.tabularNumbers()

/** Small amount (secondary lines, chips): bodyMedium with tabular figures. */
val Typography.amountSmall: TextStyle get() = bodyMedium.tabularNumbers()
