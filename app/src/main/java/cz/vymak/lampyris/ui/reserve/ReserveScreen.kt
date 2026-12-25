package cz.vymak.lampyris.ui.reserve

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.charts.BarChart
import cz.vymak.lampyris.ui.charts.BarGroup
import cz.vymak.lampyris.ui.charts.BudgetProgressBar
import cz.vymak.lampyris.ui.charts.ChartLegend
import cz.vymak.lampyris.ui.charts.LegendItem
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.format.formatMonthShort
import cz.vymak.lampyris.ui.format.formatNumber
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.history.InsightCard
import cz.vymak.lampyris.ui.history.InsightScreen
import cz.vymak.lampyris.ui.history.NoteText
import cz.vymak.lampyris.ui.history.OptionSegments
import cz.vymak.lampyris.ui.history.ValueRow
import cz.vymak.lampyris.ui.insights.label
import cz.vymak.lampyris.ui.plus.PlusOfferCard
import cz.vymak.lampyris.ui.plus.PlusOffers
import cz.vymak.lampyris.ui.plus.plusNote
import cz.vymak.lampyris.ui.plus.plusSource
import cz.vymak.lampyris.ui.plus.rememberPlusAccess
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.financeColors
import java.math.BigDecimal
import java.math.MathContext

/** "Finanční rezerva": how long the money would last without an income, and how it grows. */
@Composable
fun ReserveScreen(onBack: () -> Unit, offers: PlusOffers) {
    val source = plusSource()
    val viewModel: ReserveViewModel = viewModel {
        ReserveViewModel(source.repository, source.management, source.history, source.preferences)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val access = rememberPlusAccess()
    InsightScreen(
        title = stringResource(R.string.reserve_title),
        content = if (access == null) LoadState.Loading else state.content,
        refreshing = state.refreshing,
        reloadError = state.reloadError,
        snackbarHostState = remember { SnackbarHostState() },
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onReloadErrorShown = viewModel::onReloadErrorShown,
        header = { plusNote(access) },
    ) { view -> reserveItems(view, access?.isOpen == true, viewModel::setGoal, viewModel::setIncluded, offers) }
}

private fun LazyListScope.reserveItems(
    view: ReserveView,
    plus: Boolean,
    onGoal: (Int) -> Unit,
    onIncluded: (String, Boolean) -> Unit,
    offers: PlusOffers,
) {
    val reserve = view.reserve
    if (reserve == null) {
        item(key = "empty") {
            EmptyState(
                icon = Icons.Rounded.HealthAndSafety,
                title = stringResource(R.string.reserve_no_data_title),
                message = stringResource(R.string.reserve_no_data_message),
            )
        }
        return
    }
    val free = reserve.free()
    item(key = "hero") { Hero(view, free, regular = reserve.lastsRegular.takeIf { plus }) }
    if (plus) {
        item(key = "split") { ExpensesSplit(reserve) }
        item(key = "goal") { Goal(view, reserve, onGoal) }
        item(key = "savings") { SavingsRate(view.data, reserve) }
    } else {
        offer(free, offers)
    }
    if (view.data.accounts.isNotEmpty()) {
        item(key = "accounts") { Accounts(view.data, view.excluded, onIncluded) }
    }
    if (view.data.otherCurrencies) {
        item(key = "currencies") { NoteText(stringResource(R.string.reserve_other_currencies, view.data.currency.label())) }
    }
    if (view.data.withoutRate.isNotEmpty()) {
        item(key = "rates") { NoteText(stringResource(R.string.reserve_regular_without_rate, view.data.withoutRate.joinToString { it.label() })) }
    }
}

private fun LazyListScope.offer(free: FreeReserve, offers: PlusOffers) = item(key = "plus") {
    if (free.allGoalsReached) {
        PlusOfferCard(stringResource(R.string.plus_offer_reserve_reached_title), stringResource(R.string.plus_offer_reserve_reached), offers)
    } else {
        PlusOfferCard(stringResource(R.string.plus_offer_reserve_title), stringResource(R.string.plus_offer_reserve), offers)
    }
}

/** "6 months", "6.5 months". */
@Composable
private fun monthsText(months: BigDecimal): String {
    val whole = months.stripTrailingZeros().scale() <= 0
    return if (whole) {
        pluralStringResource(R.plurals.reserve_goal_months, months.toInt(), months.toInt())
    } else {
        stringResource(R.string.reserve_months_decimal, formatNumber(months, 1))
    }
}

/** [regular]: how long the fund lasts with regular payments only, a part of Plus. */
@Composable
private fun Hero(view: ReserveView, free: FreeReserve, regular: BigDecimal?) {
    HeroCard(modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.reserve_lasts), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(monthsText(free.lasts), style = MaterialTheme.typography.amountHero)
        when {
            view.data.accounts.none { it.id !in view.excluded } ->
                Text(stringResource(R.string.reserve_accounts_none), style = MaterialTheme.typography.bodyLarge)
            free.fund.signum() <= 0 ->
                Text(stringResource(R.string.reserve_empty_fund), style = MaterialTheme.typography.bodyLarge)
            regular != null ->
                Text(stringResource(R.string.reserve_lasts_regular, monthsText(regular)), style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(Modifier.height(16.dp))
        ValueRow(stringResource(R.string.reserve_fund)) {
            MoneyText(free.fund, free.currency, style = MaterialTheme.typography.amountListItem)
        }
        Spacer(Modifier.height(8.dp))
        // What the answer is calculated from: without it nobody can tell whether it is right.
        ValueRow(stringResource(R.string.reserve_expenses), supporting = stringResource(R.string.reserve_expenses_note)) {
            MoneyText(free.expenses, free.currency, style = MaterialTheme.typography.amountListItem)
        }
    }
}

@Composable
private fun ExpensesSplit(reserve: Reserve) {
    InsightCard(title = stringResource(R.string.reserve_expenses), note = stringResource(R.string.reserve_expenses_note)) {
        MoneyText(reserve.expenses, reserve.currency, style = MaterialTheme.typography.amountHero)
        Text(stringResource(R.string.reserve_split), style = MaterialTheme.typography.titleSmall)
        val share = reserve.regular.divide(reserve.expenses, MathContext.DECIMAL64).toFloat()
        val regularColor = MaterialTheme.colorScheme.primary
        val variableColor = MaterialTheme.colorScheme.secondary
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(MaterialTheme.shapes.small),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (share > 0f) Box(Modifier.weight(share).fillMaxHeight().background(regularColor))
            if (share < 1f) Box(Modifier.weight(1f - share).fillMaxHeight().background(variableColor))
        }
        ChartLegend(
            items = listOf(
                LegendItem(stringResource(R.string.reserve_regular), regularColor, moneyString(reserve.regular, reserve.currency), share),
                LegendItem(stringResource(R.string.reserve_variable), variableColor, moneyString(reserve.variable, reserve.currency), 1f - share),
            ),
        )
    }
}

@Composable
private fun Goal(view: ReserveView, reserve: Reserve, onGoal: (Int) -> Unit) {
    InsightCard(title = stringResource(R.string.reserve_goal)) {
        OptionSegments(
            options = RESERVE_GOALS.map { it to pluralStringResource(R.plurals.reserve_goal_months, it, it) },
            selected = view.goalMonths,
            onSelect = onGoal,
        )
        val target = reserve.expenses * BigDecimal(view.goalMonths)
        val fraction = reserve.fund.max(BigDecimal.ZERO).divide(target, MathContext.DECIMAL64).toFloat().coerceAtMost(1f)
        BudgetProgressBar(fraction = fraction, contentDescription = formatPercent(fraction * 100.0))
        when (val goal = view.goal) {
            is GoalProgress.Missing -> {
                Text(
                    stringResource(R.string.reserve_goal_missing, moneyString(goal.amount, reserve.currency)),
                    style = MaterialTheme.typography.titleMedium,
                )
                NoteText(
                    goal.months?.let { pluralStringResource(R.plurals.reserve_goal_in, it, it) }
                        ?: stringResource(R.string.reserve_goal_not_growing),
                )
            }
            else -> Text(stringResource(R.string.reserve_goal_reached), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** Below this the bar of a month with hardly any income would hide all the others. */
private const val LOWEST_RATE = -100.0

@Composable
private fun SavingsRate(data: ReserveData, reserve: Reserve) {
    InsightCard(title = stringResource(R.string.reserve_savings)) {
        val rate = reserve.rate
        if (rate == null) {
            NoteText(stringResource(R.string.reserve_savings_none))
            return@InsightCard
        }
        Text(
            stringResource(
                R.string.reserve_savings_average,
                formatPercent(rate * 100),
                pluralStringResource(R.plurals.reserve_goal_months, reserve.countedMonths, reserve.countedMonths),
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        val groups = remember(data, reserve) {
            data.months.zip(reserve.rates).takeLast(reserve.countedMonths).map { (column, value) ->
                BarGroup(formatMonthShort(column.month), listOf(value?.let { (it * 100).coerceAtLeast(LOWEST_RATE) } ?: Double.NaN))
            }
        }
        BarChart(
            groups = groups,
            seriesColors = listOf(MaterialTheme.financeColors.income),
            seriesLabels = listOf(stringResource(R.string.reserve_savings)),
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
            yLabelFormatter = { formatPercent(it) },
            tooltipFormatter = { if (it <= LOWEST_RATE) "≤ " + formatPercent(it) else formatPercent(it) },
        )
    }
}

@Composable
private fun Accounts(data: ReserveData, excluded: Set<String>, onIncluded: (String, Boolean) -> Unit) {
    InsightCard(title = stringResource(R.string.reserve_accounts)) {
        Column {
            data.accounts.forEach { account ->
                val included = account.id !in excluded
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = included, role = Role.Checkbox, onValueChange = { onIncluded(account.id, it) })
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(checked = included, onCheckedChange = null)
                    Text(
                        account.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    MoneyText(account.ownMoneyIn(data.currency) ?: BigDecimal.ZERO, data.currency, style = MaterialTheme.typography.amountListItem)
                }
            }
        }
    }
}
