package cz.vymak.lampyris.ui.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingFlat
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.charts.Sparkline
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.StatCard
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountLarge
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.amountSmall
import cz.vymak.lampyris.ui.theme.financeColors

/**
 * The hero card: net worth of the current month (primary currency large, other currencies smaller), a sparkline of
 * the total asset balance over the last 30 days and its change. The summary error is shown inside the card; a
 * failed trend only hides the sparkline.
 */
@Composable
internal fun NetWorthHero(
    summary: LoadState<SummaryData>,
    trend: LoadState<BalanceTrend?>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HeroCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DashboardHorizontalPadding),
    ) {
        val mutedColor = LocalContentColor.current.copy(alpha = 0.78f)
        // "Čisté jmění · majetek minus závazky": the asset total on the Accounts screen is larger, say why.
        val caption = stringResource(R.string.dashboard_net_worth_caption)
        val captionSize = MaterialTheme.typography.bodySmall.fontSize
        Text(
            text = buildAnnotatedString {
                append(stringResource(R.string.common_net_worth))
                withStyle(SpanStyle(fontSize = captionSize)) { append(" · $caption") }
            },
            style = MaterialTheme.typography.labelLarge,
            color = mutedColor,
        )
        Spacer(Modifier.height(6.dp))
        SectionContent(
            state = summary,
            onRetry = onRetry,
            loading = { HeroAmountSkeleton() },
            error = { error ->
                SectionError(
                    error = error,
                    onRetry = onRetry,
                    textColor = mutedColor,
                    modifier = Modifier.padding(top = 8.dp),
                )
            },
        ) { data ->
            NetWorthAmounts(netWorth = data.netWorth)
        }

        val trendData = trend.dataOrNull?.takeIf { it.values.size >= 2 }
        AnimatedVisibility(
            visible = trend is LoadState.Loading,
            enter = fadeIn(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            SkeletonBlock(
                modifier = Modifier
                    .padding(top = 20.dp)
                    .fillMaxWidth()
                    .height(TrendHeight),
                shape = MaterialTheme.shapes.small,
            )
        }
        AnimatedVisibility(
            visible = trendData != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            if (trendData != null) {
                TrendBlock(trend = trendData, mutedColor = mutedColor)
            }
        }
    }
}

private val TrendHeight = 56.dp

@Composable
private fun NetWorthAmounts(netWorth: List<Money>) {
    val main = netWorth.firstOrNull()
    if (main == null) {
        Text(text = stringResource(R.string.dashboard_value_missing), style = MaterialTheme.typography.amountHero)
        return
    }
    // Keep long amounts on one line: the hero style fits about 13 characters on a phone.
    val heroStyle: TextStyle = if (formatMoney(main).length > HERO_MAX_CHARS) {
        MaterialTheme.typography.amountLarge
    } else {
        MaterialTheme.typography.amountHero
    }
    Column {
        MoneyText(money = main, style = heroStyle)
        val others = netWorth.drop(1)
        if (others.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                others.forEach { money ->
                    MoneyText(
                        money = money,
                        style = MaterialTheme.typography.amountSmall,
                        color = LocalContentColor.current.copy(alpha = 0.85f),
                    )
                }
            }
        }
    }
}

private const val HERO_MAX_CHARS = 13

@Composable
private fun HeroAmountSkeleton() {
    val progress = rememberShimmerProgress()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SkeletonLine(width = 220.dp, height = 36.dp, progress = progress)
    }
}

@Composable
private fun TrendBlock(trend: BalanceTrend, mutedColor: Color) {
    val finance = MaterialTheme.financeColors
    val change = trend.change
    val changeColor = when (change.signum()) {
        1 -> finance.income
        -1 -> finance.expense
        else -> LocalContentColor.current
    }
    val icon: ImageVector = when (change.signum()) {
        1 -> Icons.AutoMirrored.Rounded.TrendingUp
        -1 -> Icons.AutoMirrored.Rounded.TrendingDown
        else -> Icons.AutoMirrored.Rounded.TrendingFlat
    }
    Column {
        Spacer(Modifier.height(20.dp))
        // Decorative: the change next to it says the same in words.
        Sparkline(
            values = trend.values.map { it.toDouble() },
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .fillMaxWidth()
                .height(TrendHeight),
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                shape = CircleShape,
                color = LocalContentColor.current.copy(alpha = 0.10f),
                contentColor = changeColor,
            ) {
                Row(
                    modifier = Modifier.padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    MoneyText(
                        amount = change,
                        currency = trend.currency,
                        style = MaterialTheme.typography.labelLarge,
                        showPlusSign = true,
                        color = changeColor,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.dashboard_trend_period),
                style = MaterialTheme.typography.bodyMedium,
                color = mutedColor,
            )
        }
    }
}

/** One KPI tile of the 2x2 grid. */
private class Kpi(
    val key: String,
    val label: String,
    val value: Money?,
    val icon: ImageVector,
    val iconContainerColor: Color,
    val iconContentColor: Color,
    val valueColor: Color = Color.Unspecified,
    val onClick: (() -> Unit)? = null,
    /** A short line under the amount saying where it comes from. */
    val caption: String? = null,
    val loading: Boolean = false,
)

/**
 * KPI tiles in a two-column grid: income, expenses, left to spend (only with budget limits) and unpaid
 * subscriptions (only when non-zero). Amounts in whole units so they fit the half-width tiles. Nothing is shown when
 * the summary failed (the hero shows that error), and no left to spend when the budgets did (their card shows it).
 */
@Composable
internal fun KpiGrid(
    summary: LoadState<SummaryData>,
    budgets: LoadState<DashboardBudgets>,
    onOpenSubscriptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SectionContent(
        state = summary,
        onRetry = {},
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DashboardHorizontalPadding),
        loading = { KpiSkeleton() },
        error = { },
    ) { data ->
        val finance = MaterialTheme.financeColors
        val scheme = MaterialTheme.colorScheme
        val tiles = buildList {
            add(
                Kpi(
                    key = "earned",
                    label = stringResource(R.string.common_income),
                    value = data.earned,
                    icon = Icons.AutoMirrored.Rounded.TrendingUp,
                    iconContainerColor = finance.incomeContainer,
                    iconContentColor = finance.onIncomeContainer,
                    valueColor = finance.income,
                ),
            )
            add(
                Kpi(
                    key = "spent",
                    label = stringResource(R.string.common_expenses),
                    value = data.spent,
                    icon = Icons.AutoMirrored.Rounded.TrendingDown,
                    iconContainerColor = finance.expenseContainer,
                    iconContentColor = finance.onExpenseContainer,
                    valueColor = finance.expense,
                ),
            )
            val left = budgets.dataOrNull?.leftToSpend
            if (left != null || budgets is LoadState.Loading) {
                add(
                    Kpi(
                        key = "left",
                        label = stringResource(R.string.common_left_to_spend),
                        value = left,
                        icon = Icons.Rounded.Savings,
                        iconContainerColor = scheme.secondaryContainer,
                        iconContentColor = scheme.onSecondaryContainer,
                        valueColor = if (left != null && left.amount.signum() < 0) finance.expense else Color.Unspecified,
                        caption = stringResource(R.string.dashboard_kpi_left_to_spend_caption),
                        loading = budgets is LoadState.Loading,
                    ),
                )
            }
            data.unpaidBills?.let { unpaid ->
                add(
                    Kpi(
                        key = "unpaid",
                        label = stringResource(R.string.dashboard_kpi_unpaid_bills),
                        value = unpaid,
                        icon = Icons.Rounded.EventRepeat,
                        iconContainerColor = finance.warningContainer,
                        iconContentColor = finance.onWarningContainer,
                        onClick = onOpenSubscriptions,
                    ),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            tiles.chunked(2).forEach { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    row.forEach { tile ->
                        key(tile.key) {
                            val tileModifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                            if (tile.loading) KpiTileSkeleton(tileModifier) else KpiTile(tile = tile, modifier = tileModifier)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiTile(tile: Kpi, modifier: Modifier = Modifier) {
    StatCard(
        label = tile.label,
        value = {
            val value = tile.value
            if (value == null) {
                Text(stringResource(R.string.dashboard_value_missing))
            } else {
                val whole = value.wholeUnits()
                val style = if (formatMoney(whole).length > KPI_MAX_CHARS) {
                    MaterialTheme.typography.amountListItem
                } else {
                    MaterialTheme.typography.amountMedium
                }
                MoneyText(money = whole, style = style, color = tile.valueColor)
            }
        },
        icon = tile.icon,
        modifier = modifier,
        iconContainerColor = tile.iconContainerColor,
        iconContentColor = tile.iconContentColor,
        supporting = tile.caption?.let { caption ->
            {
                Text(
                    text = caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        onClick = tile.onClick,
    )
}

private const val KPI_MAX_CHARS = 11

@Composable
private fun KpiSkeleton() {
    val progress = rememberShimmerProgress()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(2) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(2) { KpiTileSkeleton(Modifier.weight(1f), progress) }
            }
        }
    }
}

@Composable
private fun KpiTileSkeleton(modifier: Modifier = Modifier, progress: State<Float> = rememberShimmerProgress()) {
    SkeletonBlock(modifier = modifier.height(112.dp), shape = MaterialTheme.shapes.large, progress = progress)
}
