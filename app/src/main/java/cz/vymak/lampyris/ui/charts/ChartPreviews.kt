package cz.vymak.lampyris.ui.charts

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/* Previews with fake data. They use plain MaterialTheme on purpose (charts do not depend on the app theme). */

private val PreviewMonths = listOf("led", "úno", "bře", "dub", "kvě", "čvn", "čvc", "srp", "zář", "říj", "lis", "pro")

@Composable
private fun ChartPreviewTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Box(Modifier.padding(16.dp)) { content() }
        }
    }
}

@Preview(name = "Line chart", widthDp = 360)
@Preview(name = "Line chart, dark", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun LineChartPreview() {
    ChartPreviewTheme {
        val colors = MaterialTheme.colorScheme
        LineChart(
            series = listOf(
                LineSeries(
                    label = "Běžný účet",
                    color = colors.primary,
                    values = listOf(42_000.0, 38_500.0, 51_200.0, 47_800.0, 45_100.0, 58_900.0, 55_300.0, 61_000.0),
                ),
                LineSeries(
                    label = "Spořicí účet",
                    color = colors.tertiary,
                    values = listOf(20_000.0, 22_000.0, 22_000.0, 26_500.0, 30_000.0, 30_000.0, 34_000.0, 36_200.0),
                ),
            ),
            xLabels = { PreviewMonths[it % PreviewMonths.size] },
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
            animate = false,
        )
    }
}

@Preview(name = "Line chart over dates, negative values", widthDp = 360)
@Composable
private fun LineChartNegativePreview() {
    ChartPreviewTheme {
        val start = LocalDate.of(2026, 11, 1)
        val values = listOf(1200.0, -300.0, -2500.0, -1800.0, 400.0, 2600.0, 3100.0, 900.0, -600.0, 1500.0, 2100.0, 2800.0)
        LineChart(
            series = listOf(LineSeries("Cash flow", MaterialTheme.colorScheme.secondary, values)),
            dates = values.indices.map { start.plusDays(it.toLong() * 3) },
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
            animate = false,
        )
    }
}

@Preview(name = "Line chart, empty", widthDp = 360)
@Composable
private fun LineChartEmptyPreview() {
    ChartPreviewTheme {
        LineChart(
            series = emptyList(),
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
        )
    }
}

@Preview(name = "Bar chart", widthDp = 360)
@Preview(name = "Bar chart, dark", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun BarChartPreview() {
    ChartPreviewTheme {
        val colors = MaterialTheme.colorScheme
        val income = listOf(52_000.0, 48_000.0, 55_500.0, 51_000.0, 61_000.0, 53_000.0)
        val expense = listOf(41_000.0, 50_500.0, 39_800.0, 47_200.0, 44_000.0, 56_100.0)
        BarChart(
            groups = income.indices.map { BarGroup(PreviewMonths[it + 6], listOf(income[it], expense[it])) },
            seriesColors = listOf(colors.primary, colors.tertiary),
            seriesLabels = listOf("Příjmy", "Výdaje"),
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
            animate = false,
        )
    }
}

@Preview(name = "Donut chart with legend", widthDp = 360)
@Preview(name = "Donut chart with legend, dark", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DonutChartPreview() {
    ChartPreviewTheme {
        val colors = MaterialTheme.colorScheme
        val slices = listOf(
            DonutSlice("Bydlení", 18_500.0, colors.primary),
            DonutSlice("Potraviny", 9_200.0, colors.tertiary),
            DonutSlice("Doprava", 3_400.0, colors.secondary),
            DonutSlice("Zábava", 2_100.0, colors.error),
            DonutSlice("Ostatní", 150.0, colors.outline),
        )
        var selected by remember { mutableStateOf<Int?>(1) }
        val shares = shareFractions(slices.map { it.value })
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            DonutChart(
                slices = slices,
                selectedIndex = selected,
                onSliceSelected = { selected = it },
                animate = false,
                modifier = Modifier
                    .size(200.dp)
                    .align(Alignment.CenterHorizontally),
            ) { index ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = index?.let { slices[it].label } ?: "Celkem",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (index != null) "${slices[index].value.toInt()} Kč" else "33 350 Kč",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            ChartLegend(
                items = slices.mapIndexed { i, slice ->
                    LegendItem(slice.label, slice.color, valueText = "${slice.value.toInt()} Kč", share = shares[i])
                },
                selectedIndex = selected,
                onItemClick = { selected = if (selected == it) null else it },
            )
        }
    }
}

@Preview(name = "Horizontal legend", widthDp = 360)
@Composable
private fun HorizontalLegendPreview() {
    ChartPreviewTheme {
        ChartLegend(
            items = listOf(
                LegendItem("Příjmy", MaterialTheme.colorScheme.primary),
                LegendItem("Výdaje", MaterialTheme.colorScheme.tertiary),
                LegendItem("Úspory", MaterialTheme.colorScheme.secondary, share = 0.12f),
            ),
            horizontal = true,
        )
    }
}

@Preview(name = "Sparklines and progress", widthDp = 360)
@Preview(name = "Sparklines and progress, dark", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SmallChartsPreview() {
    ChartPreviewTheme {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Sparkline(
                    values = listOf(3.0, 4.0, 3.5, 5.0, 6.2, 5.8, 7.4),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(width = 96.dp, height = 32.dp),
                )
                Sparkline(
                    values = listOf(9.0, 8.2, 8.6, 6.0, 5.5, 4.1, 4.4),
                    color = MaterialTheme.colorScheme.error,
                    fill = false,
                    modifier = Modifier.size(width = 96.dp, height = 32.dp),
                )
                Sparkline(values = listOf(5.0), color = Color.Gray, modifier = Modifier.size(width = 64.dp, height = 32.dp))
            }
            BudgetProgressBar(fraction = 0.42f, animate = false)
            BudgetProgressBar(fraction = 0.97f, animate = false)
            BudgetProgressBar(fraction = 1.24f, animate = false)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                ProgressRing(fraction = 0.68f, animate = false) {
                    Text("68 %", style = MaterialTheme.typography.labelMedium)
                }
                ProgressRing(fraction = 1f, size = 72.dp, stroke = 8.dp, animate = false, color = MaterialTheme.colorScheme.tertiary) {
                    Text("100 %", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
