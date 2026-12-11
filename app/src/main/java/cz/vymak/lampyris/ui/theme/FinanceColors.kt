package cz.vymak.lampyris.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import cz.vymak.lampyris.domain.model.TransactionType

/**
 * Semantic colours for money: income (mint green), expense (coral red), transfer (cyan), neutral (from the current
 * scheme) and warning (amber). Each role has a strong colour for text/icons on surfaces, an `on` colour for text on
 * the strong colour, and a container + onContainer pair for tonal chips and icon backgrounds. Never use colour alone
 * to convey meaning: show a sign or an icon too.
 */
@Immutable
data class FinanceColors(
    val income: Color,
    val onIncome: Color,
    val incomeContainer: Color,
    val onIncomeContainer: Color,
    val expense: Color,
    val onExpense: Color,
    val expenseContainer: Color,
    val onExpenseContainer: Color,
    val transfer: Color,
    val onTransfer: Color,
    val transferContainer: Color,
    val onTransferContainer: Color,
    val neutral: Color,
    val onNeutral: Color,
    val neutralContainer: Color,
    val onNeutralContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    /** True when these colours belong to a dark theme. */
    val isDark: Boolean,
) {
    /** Strong colour for amounts and icons of the given transaction type. */
    fun forType(type: TransactionType): Color = when (type) {
        TransactionType.WITHDRAWAL -> expense
        TransactionType.DEPOSIT -> income
        TransactionType.TRANSFER -> transfer
        else -> neutral
    }

    /** Tonal container colour for the given transaction type (icon backgrounds, chips). */
    fun containerForType(type: TransactionType): Color = when (type) {
        TransactionType.WITHDRAWAL -> expenseContainer
        TransactionType.DEPOSIT -> incomeContainer
        TransactionType.TRANSFER -> transferContainer
        else -> neutralContainer
    }

    /** Content colour on [containerForType]. */
    fun onContainerForType(type: TransactionType): Color = when (type) {
        TransactionType.WITHDRAWAL -> onExpenseContainer
        TransactionType.DEPOSIT -> onIncomeContainer
        TransactionType.TRANSFER -> onTransferContainer
        else -> onNeutralContainer
    }
}

/**
 * Finance colours for a light [scheme] (brand or dynamic); the neutral role follows the scheme. The strong colours are
 * the brand hues darkened for light surfaces: each is >= 4.6:1 on every light surface container (income, expense and
 * transfer >= 4.9:1), and every on/onContainer pair is >= 5.7:1.
 */
fun lightFinanceColors(scheme: ColorScheme = LampyrisLightColorScheme): FinanceColors = FinanceColors(
    income = Color(0xFF00704A),
    onIncome = Color.White,
    incomeContainer = Color(0xFFC6F2D5),
    onIncomeContainer = Color(0xFF00391F),
    expense = Color(0xFFB3261E),
    onExpense = Color.White,
    expenseContainer = Color(0xFFFFDAD6),
    onExpenseContainer = Color(0xFF8C1D18),
    transfer = Color(0xFF006D70),
    onTransfer = Color.White,
    transferContainer = Color(0xFFC2F5EC),
    onTransferContainer = Color(0xFF00504A),
    neutral = scheme.onSurfaceVariant,
    onNeutral = scheme.surface,
    neutralContainer = scheme.surfaceContainerHighest,
    onNeutralContainer = scheme.onSurface,
    warning = Color(0xFF8A5D00),
    onWarning = Color.White,
    warningContainer = Color(0xFFFFEDB0),
    onWarningContainer = Color(0xFF4A3B00),
    isDark = false,
)

/**
 * Finance colours for a dark [scheme] (brand or dynamic); the neutral role follows the scheme. Brand values: income
 * Income Mint #2CEAA3, expense Expense Coral #FF5A5F, transfer Glow Cyan #00D4B2, warning Amber Gold #FFD000.
 * Contrast on the brand dark surfaces: income >= 6.9:1, transfer >= 5.7:1, warning >= 7.3:1 on every container;
 * expense 5.6:1 on the background and 5.0:1 on cards (#0D2933) but only 4.2:1 on surfaceContainerHigh, so amounts in
 * the expense colour should sit on the background or on cards. Every on/onContainer pair is >= 6.2:1.
 */
fun darkFinanceColors(scheme: ColorScheme = LampyrisDarkColorScheme): FinanceColors = FinanceColors(
    income = IncomeMint,
    onIncome = DeepBase,
    incomeContainer = Color(0xFF0F4D2E),
    onIncomeContainer = Color(0xFFA6F7D2),
    expense = ExpenseCoral,
    onExpense = Color(0xFF2B0002),
    expenseContainer = Color(0xFF6E1A1F),
    onExpenseContainer = Color(0xFFFFDAD9),
    transfer = TransferCyan,
    onTransfer = DeepBase,
    transferContainer = Color(0xFF004F45),
    onTransferContainer = Color(0xFFC2F5EC),
    neutral = scheme.onSurfaceVariant,
    onNeutral = scheme.surface,
    neutralContainer = scheme.surfaceContainerHighest,
    onNeutralContainer = scheme.onSurface,
    warning = AmberGold,
    onWarning = DeepBase,
    warningContainer = Color(0xFF4A3B00),
    onWarningContainer = Color(0xFFFFE77A),
    isDark = true,
)

/** Provided by [LampyrisTheme]; defaults to the dark brand colours (the default theme) outside the theme (previews). */
val LocalFinanceColors = staticCompositionLocalOf { darkFinanceColors() }

/** Semantic finance colours of the current theme. */
val MaterialTheme.financeColors: FinanceColors
    @Composable
    @ReadOnlyComposable
    get() = LocalFinanceColors.current

/**
 * Eight distinguishable categorical colours for charts, tuned for the current surface (light or dark). Assign them
 * in order and never cycle: fold a 9th and further series into "Ostatní" coloured with [chartOtherColor].
 */
@Composable
@ReadOnlyComposable
fun chartPalette(): List<Color> =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) ChartPaletteDark else ChartPaletteLight

/**
 * Neutral slate for the "other" bucket of a chart: visible on the cards (>= 3:1) but clearly not one of the
 * [chartPalette] hues. (Not the scheme's outline, which is a quiet border colour in the brand dark theme.)
 */
@Composable
@ReadOnlyComposable
fun chartOtherColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) ChartOtherDark else ChartOtherLight

/** From this share of the limit on, a budget bar turns amber (the finance warning colour). */
const val BUDGET_WARNING_FRACTION: Float = 0.8f

/**
 * Fill colour of a budget progress bar or ring for [fraction] = spent / limit: primary (Glow Cyan) below 80 %, the
 * finance warning amber from 80 % up to and including 100 %, the expense colour above 100 % (overspent). NaN counts
 * as 0. The warning is [FinanceColors.warning], not the scheme's secondary: in the light theme secondary #C79A00 is
 * only about 2.2:1 on the track, the darker #8A5D00 about 4.8:1 (in dark both are Amber Gold). Use it together with
 * [budgetProgressTrackColor]; the bar must still show the overspent state with its stripes and a text, never by colour
 * alone.
 */
@Composable
@ReadOnlyComposable
fun budgetProgressColor(fraction: Float): Color = when {
    fraction > 1f -> MaterialTheme.financeColors.expense
    fraction >= BUDGET_WARNING_FRACTION -> MaterialTheme.financeColors.warning
    else -> MaterialTheme.colorScheme.primary
}

/** Track (remaining part) of a budget progress bar or ring: surfaceContainerHigh (Surface Elevated #133642 in dark). */
@Composable
@ReadOnlyComposable
fun budgetProgressTrackColor(): Color = MaterialTheme.colorScheme.surfaceContainerHigh
