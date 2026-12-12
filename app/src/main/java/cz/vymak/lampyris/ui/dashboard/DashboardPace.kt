package cz.vymak.lampyris.ui.dashboard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.charts.ChartLegend
import cz.vymak.lampyris.ui.charts.LegendItem
import cz.vymak.lampyris.ui.charts.LineChart
import cz.vymak.lampyris.ui.charts.LineSeries
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatMoneyCompact
import cz.vymak.lampyris.ui.spending.SpendingPace
import cz.vymak.lampyris.ui.spending.SpendingPaceData
import cz.vymak.lampyris.ui.theme.financeColors
import java.math.BigDecimal

private val PaceChartHeight = 180.dp

/**
 * "Tempo výdajů": this month's cumulative spending against last month's by the same day, with "Bez předplatného"
 * when some payments are linked to subscriptions; "Kalendář" opens the spending calendar.
 */
@Composable
internal fun SpendingPaceSection(
    state: LoadState<SpendingPaceData?>,
    excludeSubscriptions: Boolean,
    onExcludeSubscriptionsChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenCalendar: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.spending_pace_title),
            actionLabel = onOpenCalendar?.let { stringResource(R.string.spending_pace_calendar) },
            onAction = onOpenCalendar,
        )
        DashboardCard {
            SectionContent(
                state = state,
                onRetry = onRetry,
                loading = {
                    SkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(PaceChartHeight),
                        shape = MaterialTheme.shapes.medium,
                    )
                },
            ) { data ->
                if (data == null) {
                    SectionMessage(icon = Icons.Rounded.Timeline, text = stringResource(R.string.spending_pace_empty))
                } else {
                    val exclude = excludeSubscriptions && data.hasSubscriptionPayments
                    PaceContent(
                        pace = if (exclude) data.withoutSubscriptions else data.all,
                        complete = data.complete,
                        showChip = data.hasSubscriptionPayments,
                        excludeSubscriptions = exclude,
                        onExcludeSubscriptionsChange = onExcludeSubscriptionsChange,
                    )
                }
            }
        }
    }
}

@Composable
private fun PaceContent(
    pace: SpendingPace,
    complete: Boolean,
    showChip: Boolean,
    excludeSubscriptions: Boolean,
    onExcludeSubscriptionsChange: (Boolean) -> Unit,
) {
    val finance = MaterialTheme.financeColors
    val hidden = LocalHideAmounts.current
    val currency = pace.currency
    val thisMonth = stringResource(R.string.spending_pace_this_month)
    val lastMonth = stringResource(R.string.spending_pace_last_month)
    val lastMonthColor = MaterialTheme.colorScheme.onSurfaceVariant
    val series = remember(pace, finance, lastMonthColor) {
        listOf(
            LineSeries(lastMonth, lastMonthColor.copy(alpha = 0.6f), pace.previous.map { it.toDouble() }),
            LineSeries(thisMonth, finance.expense, pace.current.map { it?.toDouble() ?: Double.NaN }),
        )
    }
    val dates = remember(pace.month) { (1..pace.month.lengthOfMonth()).map { pace.month.atDay(it) } }
    val yLabelFormatter: (Double) -> String = remember(hidden) {
        { value: Double -> if (hidden) "" else formatMoneyCompact(value) }
    }
    val tooltipFormatter: (Double) -> String = remember(hidden, currency) {
        { value: Double ->
            when {
                hidden || !value.isFinite() || currency == null -> formatMaskedMoney(currency)
                else -> formatMoney(BigDecimal.valueOf(value), currency)
            }
        }
    }
    Column {
        Text(
            text = paceSentence(pace, hidden),
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(12.dp))
        LineChart(
            series = series,
            dates = dates,
            modifier = Modifier
                .fillMaxWidth()
                .height(PaceChartHeight),
            yLabelFormatter = yLabelFormatter,
            tooltipFormatter = tooltipFormatter,
            showArea = false,
        )
        Spacer(Modifier.height(8.dp))
        ChartLegend(
            items = listOf(
                LegendItem(label = thisMonth, color = finance.expense),
                LegendItem(label = lastMonth, color = lastMonthColor.copy(alpha = 0.6f)),
            ),
            horizontal = true,
        )
        if (showChip) {
            Spacer(Modifier.height(8.dp))
            FilterChip(
                selected = excludeSubscriptions,
                onClick = { onExcludeSubscriptionsChange(!excludeSubscriptions) },
                label = { Text(stringResource(R.string.spending_pace_without_subscriptions)) },
                leadingIcon = if (excludeSubscriptions) {
                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else {
                    null
                },
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.spending_pace_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!complete) {
            Text(
                text = stringResource(R.string.spending_incomplete),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        pace.omittedCurrencies.takeIf { it.isNotEmpty() && currency != null }?.let {
            OmittedCurrenciesNote(currencyCode = requireNotNull(currency).code)
        }
    }
}

/** "O 1 234 Kč víc než ke stejnému dni minulý měsíc"; with hidden amounts the amount is masked. */
@Composable
private fun paceSentence(pace: SpendingPace, hidden: Boolean): String {
    val delta = pace.delta
    val currency = pace.currency
    if (delta.signum() == 0 || currency == null) return stringResource(R.string.spending_pace_same)
    val amount = if (hidden) formatMaskedMoney(currency) else formatMoney(delta.abs(), currency)
    return stringResource(if (delta.signum() > 0) R.string.spending_pace_more else R.string.spending_pace_less, amount)
}
