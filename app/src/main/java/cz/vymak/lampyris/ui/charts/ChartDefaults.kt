package cz.vymak.lampyris.ui.charts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatDateShort
import java.time.LocalDate
import java.util.Locale

/** Defaults shared by the charts. Everything is derived from [MaterialTheme] only. */
object ChartDefaults {

    /** Locale of the default number formatting: the UI language (cs-CZ or en-US). */
    val NumberLocale: Locale
        get() = when (AppTexts.language) {
            UiLanguage.CS -> Locale.forLanguageTag("cs-CZ")
            UiLanguage.EN -> Locale.US
        }

    /** Stroke width of [LineChart] lines. */
    val LineStrokeWidth: Dp = 2.5.dp

    /** Default minimum height of [LineChart] and [BarChart] when the caller does not set one. */
    val MinChartHeight: Dp = 160.dp

    /** Text style factor for tabular (fixed width) figures. */
    const val TabularFigures: String = "tnum"

    /**
     * Compact number formatter for axis labels: `950`, `1,5 tis.`, `12 mil.` in Czech, `1.5k`, `12M` in English.
     * Remembered, so it is safe to use as a default parameter value.
     */
    @Composable
    fun compactFormatter(): (Double) -> String {
        val thousands = stringResource(R.string.charts_suffix_thousands)
        val millions = stringResource(R.string.charts_suffix_millions)
        val billions = stringResource(R.string.charts_suffix_billions)
        return remember(thousands, millions, billions) {
            CompactNumberFormatter(
                NumberLocale,
                thousands,
                millions,
                billions,
                separator = if (AppTexts.language == UiLanguage.CS) " " else "",
            )
        }
    }

    /** Short date for x axis labels, e.g. `7. 3.` / `Mar 7` ([formatDateShort]). */
    @Composable
    fun axisDateFormatter(): (LocalDate) -> String = remember {
        val format: (LocalDate) -> String = { date -> formatDateShort(date) }
        format
    }

    /** Full date for tooltips, e.g. `7. 3. 2026` / `Mar 7, 2026` ([formatDate]). */
    @Composable
    fun tooltipDateFormatter(): (LocalDate) -> String = remember {
        val format: (LocalDate) -> String = { date -> formatDate(date) }
        format
    }

    /**
     * Fallback series colours from the colour scheme (used when a caller gives fewer colours than series).
     * Callers normally pass their own palette. The last one is onSurfaceVariant, not outline (too faint for a series
     * in the brand dark theme).
     */
    @Composable
    @ReadOnlyComposable
    fun seriesColors(): List<Color> {
        val scheme = MaterialTheme.colorScheme
        return listOf(scheme.primary, scheme.tertiary, scheme.secondary, scheme.error, scheme.onSurfaceVariant)
    }

    /** Axis label style: small, muted, tabular figures. */
    @Composable
    @ReadOnlyComposable
    fun axisLabelStyle(): TextStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontFeatureSettings = TabularFigures,
    )
}

/** Colours and text styles of the tooltip bubble drawn on the chart canvas. */
@Immutable
internal class TooltipStyle(
    val container: Color,
    val content: Color,
    val titleStyle: TextStyle,
    val labelStyle: TextStyle,
    val valueStyle: TextStyle,
)

/** Tooltip in the style of a Material 3 plain tooltip (inverse surface), with tabular figures for values. */
@Composable
internal fun rememberTooltipStyle(): TooltipStyle {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    return remember(colors, typography) {
        TooltipStyle(
            container = colors.inverseSurface,
            content = colors.inverseOnSurface,
            titleStyle = typography.labelMedium.copy(
                color = colors.inverseOnSurface,
                fontWeight = FontWeight.SemiBold,
            ),
            labelStyle = typography.labelMedium.copy(color = colors.inverseOnSurface.copy(alpha = 0.8f)),
            valueStyle = typography.labelLarge.copy(
                color = colors.inverseOnSurface,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = ChartDefaults.TabularFigures,
            ),
        )
    }
}

/** Placeholder shown instead of a chart without data. */
@Composable
internal fun ChartEmptyState(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 120.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Outlined.Insights,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(32.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
