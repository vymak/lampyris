package cz.vymak.lampyris.ui.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.charts.BarChart
import cz.vymak.lampyris.ui.charts.BarGroup
import cz.vymak.lampyris.ui.charts.BudgetProgressBar
import cz.vymak.lampyris.ui.charts.ChartLegend
import cz.vymak.lampyris.ui.charts.DonutChart
import cz.vymak.lampyris.ui.charts.DonutSlice
import cz.vymak.lampyris.ui.charts.LegendItem
import cz.vymak.lampyris.ui.charts.otherSliceLabel
import cz.vymak.lampyris.ui.charts.percentageShares
import cz.vymak.lampyris.ui.charts.shareFractions
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.AccountTypeIcon
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.accounts.NewAccountButton
import cz.vymak.lampyris.ui.accounts.shortAccountNumber
import cz.vymak.lampyris.ui.components.accountSubtitleUnlessName
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatMoneyCompact
import cz.vymak.lampyris.ui.format.formatMonthShort
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.formatRelativeDays
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.budgetProgressColor
import cz.vymak.lampyris.ui.theme.budgetProgressTrackColor
import cz.vymak.lampyris.ui.theme.chartOtherColor
import cz.vymak.lampyris.ui.theme.chartPalette
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabularNumbers
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit

// ---------------------------------------------------------------------------------------------------------------
// Accounts
// ---------------------------------------------------------------------------------------------------------------

/**
 * "Účty": a horizontal row of compact cards of the active asset accounts. Without any account ([hasAccounts] false, a new
 * user) it is the place to start: the button leads to the first one.
 */
@Composable
internal fun AccountsSection(
    state: LoadState<List<Account>>,
    hasAccounts: Boolean,
    onAddAccount: () -> Unit,
    onOpenAccount: (accountId: String) -> Unit,
    onOpenAllAccounts: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.common_accounts),
            actionLabel = stringResource(R.string.common_all),
            onAction = onOpenAllAccounts,
        )
        SectionContent(
            state = state,
            onRetry = onRetry,
            loading = { AccountsSkeleton() },
            error = { error -> DashboardCard { SectionError(error = error, onRetry = onRetry) } },
        ) { accounts ->
            if (accounts.isEmpty()) {
                DashboardCard {
                    SectionMessage(
                        icon = Icons.Rounded.AccountBalanceWallet,
                        text = stringResource(
                            if (hasAccounts) R.string.dashboard_accounts_empty else R.string.dashboard_accounts_empty_start,
                        ),
                    )
                    if (!hasAccounts) {
                        NewAccountButton(
                            onClick = onAddAccount,
                            modifier = Modifier
                                .align(Alignment.End)
                                .padding(top = 8.dp),
                        )
                    }
                }
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = DashboardHorizontalPadding),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(items = accounts, key = { it.id }, contentType = { "account" }) { account ->
                        AccountCard(account = account, onClick = { onOpenAccount(account.id) })
                    }
                }
            }
        }
    }
}

private val AccountCardWidth = 172.dp

@Composable
private fun AccountCard(account: Account, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val finance = MaterialTheme.financeColors
    Card(
        onClick = onClick,
        modifier = modifier.width(AccountCardWidth),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            AccountTypeIcon(account = account, size = 40.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = account.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                // The role, unless it repeats the name; then the account number. An empty line keeps the balances of
                // neighbouring cards aligned.
                text = accountSubtitleUnlessName(account) ?: shortAccountNumber(account).orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            MoneyText(
                amount = account.balance,
                currency = account.currency,
                style = MaterialTheme.typography.amountListItem,
                color = if (account.balance.signum() < 0) finance.expense else Color.Unspecified,
            )
        }
    }
}

@Composable
private fun AccountsSkeleton() {
    val progress = rememberShimmerProgress()
    Row(
        modifier = Modifier.padding(horizontal = DashboardHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(3) {
            SkeletonBlock(
                modifier = Modifier
                    .width(AccountCardWidth)
                    .height(136.dp),
                shape = MaterialTheme.shapes.large,
                progress = progress,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Income and expenses
// ---------------------------------------------------------------------------------------------------------------

private val CashFlowChartHeight = 200.dp

/**
 * "Příjmy a výdaje": bars of up to the last six months (from the first with data) and this month's net; "Detail"
 * opens the cash flow river ([onOpenCashFlow]).
 */
@Composable
internal fun CashFlowSection(
    state: LoadState<CashFlowData?>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenCashFlow: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.dashboard_cash_flow_title),
            actionLabel = onOpenCashFlow?.let { stringResource(R.string.dashboard_cash_flow_open) },
            onAction = onOpenCashFlow,
        )
        DashboardCard {
            SectionContent(
                state = state,
                onRetry = onRetry,
                loading = {
                    SkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(CashFlowChartHeight),
                        shape = MaterialTheme.shapes.medium,
                    )
                },
            ) { data ->
                val hasData = data != null &&
                    (data.earned.any { it.signum() != 0 } || data.spent.any { it.signum() != 0 })
                if (data == null || !hasData) {
                    SectionMessage(
                        icon = Icons.Rounded.BarChart,
                        text = stringResource(R.string.dashboard_cash_flow_empty),
                    )
                } else {
                    CashFlowChart(data = data)
                }
            }
        }
    }
}

@Composable
private fun CashFlowChart(data: CashFlowData) {
    val finance = MaterialTheme.financeColors
    val hidden = LocalHideAmounts.current
    val currency = data.currency
    val incomeLabel = stringResource(R.string.common_income)
    val expenseLabel = stringResource(R.string.common_expenses)
    val groups = remember(data) {
        data.months.mapIndexed { index, month ->
            BarGroup(
                label = formatMonthShort(month),
                values = listOf(
                    data.earned.getOrElse(index) { BigDecimal.ZERO }.toDouble(),
                    data.spent.getOrElse(index) { BigDecimal.ZERO }.toDouble(),
                ),
            )
        }
    }
    // Hidden amounts: no axis values and masked tooltips.
    val yLabelFormatter: (Double) -> String = remember(hidden) {
        { value: Double -> if (hidden) "" else formatMoneyCompact(value) }
    }
    val tooltipFormatter: (Double) -> String = remember(hidden, currency) {
        { value: Double ->
            if (hidden || !value.isFinite()) {
                formatMaskedMoney(currency)
            } else {
                formatMoney(BigDecimal.valueOf(value), currency)
            }
        }
    }
    Column {
        BarChart(
            groups = groups,
            seriesColors = listOf(finance.income, finance.expense),
            seriesLabels = listOf(incomeLabel, expenseLabel),
            modifier = Modifier
                .fillMaxWidth()
                .height(CashFlowChartHeight),
            yLabelFormatter = yLabelFormatter,
            tooltipFormatter = tooltipFormatter,
        )
        Spacer(Modifier.height(8.dp))
        ChartLegend(
            items = listOf(
                LegendItem(label = incomeLabel, color = finance.income),
                LegendItem(label = expenseLabel, color = finance.expense),
            ),
            horizontal = true,
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.dashboard_cash_flow_net),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            MoneyText(
                amount = data.currentNet,
                currency = currency,
                style = MaterialTheme.typography.amountListItem,
                colorBySign = true,
                showPlusSign = true,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Expenses by category
// ---------------------------------------------------------------------------------------------------------------

/**
 * "Výdaje podle kategorií": donut of this month's expenses with a linked, selectable legend; "Vše" opens the
 * categories screen.
 */
@Composable
internal fun CategoriesSection(
    state: LoadState<CategoryBreakdown?>,
    onOpenCategory: (categoryId: String) -> Unit,
    onOpenCategories: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.dashboard_categories_title),
            actionLabel = stringResource(R.string.common_all),
            onAction = onOpenCategories,
        )
        DashboardCard {
            SectionContent(
                state = state,
                onRetry = onRetry,
                loading = { CategoriesSkeleton() },
            ) { data ->
                if (data == null) {
                    SectionMessage(
                        icon = Icons.Rounded.PieChart,
                        text = stringResource(R.string.dashboard_categories_empty),
                    )
                } else {
                    // SectionContent stacks its children (AnimatedContent is a Box): the note goes under the chart.
                    Column {
                        CategoryDonut(data = data, onOpenCategory = onOpenCategory)
                        if (data.omittedCurrencies.isNotEmpty()) {
                            OmittedCurrenciesNote(currencyCode = data.currency.code)
                        }
                    }
                }
            }
        }
    }
}

/** "Jen v CZK; další měny vynechány": the donut (or list) and its total use one currency only. */
@Composable
internal fun OmittedCurrenciesNote(currencyCode: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.dashboard_categories_other_currencies, currencyCode),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Remembers the last value that was not null (keeps a label visible while its container animates out). */
private class LastNonNull<T : Any> {
    var value: T? = null
}

@Composable
private fun CategoryDonut(data: CategoryBreakdown, onOpenCategory: (categoryId: String) -> Unit) {
    val palette = chartPalette()
    val otherColor = chartOtherColor()
    val otherLabel = otherSliceLabel(data.slices.filterNot { it.isOther }.map { it.name })
    val colors = data.slices.mapIndexed { index, slice ->
        if (slice.isOther) otherColor else palette[index % palette.size]
    }
    val labels = data.slices.map { if (it.isOther) otherLabel else it.name }
    val donutSlices = remember(data, colors, labels) {
        data.slices.mapIndexed { index, slice ->
            DonutSlice(label = labels[index], value = slice.amount.toDouble(), color = colors[index])
        }
    }
    val values = remember(data) { data.slices.map { it.amount.toDouble() } }
    val shares = remember(values) { shareFractions(values) }
    val percents = remember(values) { percentageShares(values) }
    var selected by remember(data) { mutableStateOf<Int?>(null) }
    val legendItems = data.slices.mapIndexed { index, slice ->
        LegendItem(
            label = labels[index],
            color = colors[index],
            valueText = moneyString(slice.amount, data.currency),
            share = shares.getOrNull(index),
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DonutChart(
            slices = donutSlices,
            modifier = Modifier
                .padding(vertical = 8.dp)
                .widthIn(max = DonutSize)
                .fillMaxWidth(DONUT_WIDTH_FRACTION),
            selectedIndex = selected,
            onSliceSelected = { selected = it },
            centerContent = { index ->
                DonutCenter(
                    data = data,
                    labels = labels,
                    percents = percents,
                    selected = index?.takeIf { it in data.slices.indices },
                )
            },
        )
        Spacer(Modifier.height(8.dp))
        ChartLegend(
            items = legendItems,
            modifier = Modifier.fillMaxWidth(),
            selectedIndex = selected,
            onItemClick = { index -> selected = if (selected == index) null else index },
        )

        val selectedSlice = selected?.let { data.slices.getOrNull(it) }?.takeIf { it.id != null }
        val shownSlice = remember { LastNonNull<CategorySlice>() }
        if (selectedSlice != null) shownSlice.value = selectedSlice
        AnimatedVisibility(
            visible = selectedSlice != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            val slice = selectedSlice ?: shownSlice.value
            if (slice != null) {
                FilledTonalButton(
                    onClick = { slice.id?.let(onOpenCategory) },
                    modifier = Modifier.padding(top = 12.dp),
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                ) {
                    Text(
                        text = stringResource(R.string.dashboard_categories_open, slice.name),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                }
            }
        }
    }
}

private val DonutSize = 232.dp
private const val DONUT_WIDTH_FRACTION = 0.68f

@Composable
private fun DonutCenter(
    data: CategoryBreakdown,
    labels: List<String>,
    percents: List<Int>,
    selected: Int?,
) {
    Crossfade(targetState = selected, label = "donutCenter") { target ->
        // The fading-out content keeps its old index while [data] may already be new (after a refresh).
        val index = target?.takeIf { it in data.slices.indices && it in labels.indices }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val label = if (index == null) stringResource(R.string.common_spent) else labels[index]
            val amount = if (index == null) data.total else data.slices[index].amount
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            DonutAmountText(amount = amount, currency = data.currency)
            if (index != null) {
                val percent = percents.getOrElse(index) { 0 }
                Text(
                    text = if (percent == 0) {
                        stringResource(R.string.charts_percent_below, 1)
                    } else {
                        stringResource(R.string.charts_percent, percent)
                    },
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * The amount in the donut hole, in the first form that fits its width: the full amount in titleMedium, then in
 * titleSmall, then compact ("8,6 tis. Kč"). It is never cut off with an ellipsis; screen readers get the full amount.
 */
@Composable
private fun DonutAmountText(amount: BigDecimal, currency: Currency, modifier: Modifier = Modifier) {
    val hidden = LocalHideAmounts.current
    val full = if (hidden) formatMaskedMoney(currency) else formatMoney(amount, currency)
    val compact = if (hidden) full else formatMoneyCompact(amount, currency)
    val description = if (hidden) stringResource(R.string.common_hidden_amount) else full
    val typography = MaterialTheme.typography
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val maxWidth = constraints.maxWidth
        val bounded = constraints.hasBoundedWidth
        val choice = remember(full, compact, maxWidth, bounded, typography, measurer) {
            val large = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold).tabularNumbers()
            val small = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold).tabularNumbers()
            val candidates = listOf(full to large, full to small, compact to small, compact to small.copy(fontSize = typography.labelLarge.fontSize))
            if (!bounded) {
                candidates.first()
            } else {
                candidates.firstOrNull { (text, style) ->
                    measurer.measure(text = text, style = style, maxLines = 1, softWrap = false).size.width <= maxWidth
                } ?: candidates.last()
            }
        }
        Text(
            text = choice.first,
            style = choice.second,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Visible,
            modifier = Modifier.clearAndSetSemantics { contentDescription = description },
        )
    }
}

@Composable
private fun CategoriesSkeleton() {
    val progress = rememberShimmerProgress()
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SkeletonBlock(
            modifier = Modifier
                .padding(vertical = 8.dp)
                .size(176.dp),
            shape = CircleShape,
            progress = progress,
        )
        repeat(3) {
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp),
                shape = MaterialTheme.shapes.extraSmall,
                progress = progress,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Budgets
// ---------------------------------------------------------------------------------------------------------------

/**
 * "Rozpočty": the most consumed budgets with a limit this month, each with an edit button for its amount, and a few
 * budgets without a limit with "Nastavit limit" (both through [onEditLimit], which opens the limit dialog).
 */
@Composable
internal fun BudgetsSection(
    state: LoadState<DashboardBudgets>,
    onOpenBudget: (budgetId: String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onEditLimit: ((budgetId: String) -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.common_budgets))
        DashboardCard(contentPadding = PaddingValues(vertical = 8.dp)) {
            SectionContent(
                state = state,
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth(),
                loading = { SkeletonRows(rows = 3, modifier = Modifier.padding(16.dp)) },
                error = { error -> SectionError(error = error, onRetry = onRetry, modifier = Modifier.padding(16.dp)) },
            ) { budgets ->
                Column {
                    if (budgets.limited.isEmpty()) {
                        SectionMessage(
                            icon = Icons.Rounded.DonutLarge,
                            text = stringResource(
                                if (budgets.isEmpty) R.string.dashboard_budgets_none else R.string.dashboard_budgets_empty,
                            ),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    budgets.limited.forEach { budget ->
                        key(budget.budgetId) {
                            BudgetRow(
                                budget = budget,
                                onClick = { onOpenBudget(budget.budgetId) },
                                onEditLimit = onEditLimit?.let { edit -> { edit(budget.budgetId) } },
                            )
                        }
                    }
                    if (budgets.unlimited.isNotEmpty()) {
                        if (budgets.limited.isNotEmpty()) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                        Text(
                            text = stringResource(R.string.dashboard_budgets_without_limit),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 0.dp)
                                .semantics { heading() },
                        )
                        budgets.unlimited.forEach { budget ->
                            key("unlimited-${budget.budgetId}") {
                                UnlimitedBudgetRow(
                                    budget = budget,
                                    onClick = { onOpenBudget(budget.budgetId) },
                                    onSetLimit = onEditLimit?.let { edit -> { edit(budget.budgetId) } },
                                )
                            }
                        }
                        if (budgets.moreUnlimited > 0) {
                            Text(
                                text = pluralStringResource(
                                    R.plurals.dashboard_budgets_more_unlimited,
                                    budgets.moreUnlimited,
                                    budgets.moreUnlimited,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 72.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BudgetRow(budget: BudgetProgress, onClick: () -> Unit, onEditLimit: (() -> Unit)? = null) {
    val error = MaterialTheme.colorScheme.error
    val ratio = budget.ratio
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.common_open_detail), onClick = onClick)
            .padding(
                start = 16.dp,
                end = 16.dp,
                // The edit button is 48 dp tall: less padding above it keeps the row as compact as before.
                top = if (onEditLimit != null) 4.dp else 12.dp,
                bottom = 12.dp,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = budget.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            val remainingText = if (budget.overspent) {
                val over = moneyString(budget.remaining.negate(), budget.currency)
                stringResource(R.string.dashboard_budget_overspent, over)
            } else {
                stringResource(R.string.dashboard_budget_left, moneyString(budget.remaining, budget.currency))
            }
            Text(
                text = remainingText,
                style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                color = if (budget.overspent) error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            if (onEditLimit != null) {
                // Pulled into the end padding so the pencil lines up with the end of the progress bar.
                IconButton(onClick = onEditLimit, modifier = Modifier.offset(x = 12.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = stringResource(R.string.dashboard_budget_edit_limit, budget.name),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(if (onEditLimit != null) 0.dp else 8.dp))
        val fraction = if (ratio.isFinite()) ratio.toFloat() else 1f
        BudgetProgressBar(
            fraction = fraction,
            overspent = budget.overLimit,
            color = budgetProgressColor(fraction),
            trackColor = budgetProgressTrackColor(),
            overColor = MaterialTheme.financeColors.expense,
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(
                    R.string.dashboard_budget_spent_of,
                    moneyString(budget.spent, budget.currency),
                    moneyString(budget.limit, budget.currency),
                ),
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (ratio.isFinite()) {
                Spacer(Modifier.width(12.dp))
                Text(
                    text = formatPercent(ratio * 100.0),
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    color = if (budget.overLimit) error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        if (budget.limitPeriod != null) {
            Text(
                text = stringResource(R.string.dashboard_budget_limit_period, budget.limitPeriod.label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** A budget without a limit this month: name, what was spent and a "Nastavit limit" button. */
@Composable
private fun UnlimitedBudgetRow(budget: UnlimitedBudget, onClick: () -> Unit, onSetLimit: (() -> Unit)?) {
    val spent = budget.spent
    ListItem(
        modifier = Modifier.clickable(
            onClickLabel = stringResource(R.string.common_open_detail),
            onClick = onClick,
        ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            CircleIcon(icon = Icons.Rounded.DonutLarge, contentDescription = null)
        },
        headlineContent = {
            Text(text = budget.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Text(
                text = if (spent != null && spent.amount.signum() != 0) {
                    stringResource(R.string.dashboard_budget_unlimited_spent, moneyString(spent.amount, spent.currency))
                } else {
                    stringResource(R.string.dashboard_budget_unlimited_nothing)
                },
                style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = if (onSetLimit != null) {
            {
                val description = stringResource(R.string.dashboard_budget_set_limit_description, budget.name)
                // Text only (no icon): the button stays narrow, so the budget name keeps its room on phones.
                FilledTonalButton(
                    onClick = onSetLimit,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    modifier = Modifier.semantics { contentDescription = description },
                ) {
                    Text(stringResource(R.string.dashboard_budget_set_limit), maxLines = 1)
                }
            }
        } else {
            null
        },
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Upcoming payments
// ---------------------------------------------------------------------------------------------------------------

private const val MAX_UPCOMING_SHOWN = 5

/** "Nadcházející platby": unpaid subscription payments of the next 30 days. */
@Composable
internal fun UpcomingSection(
    state: LoadState<List<UpcomingPayment>>,
    today: LocalDate,
    onOpenSubscriptions: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.dashboard_upcoming_title),
            actionLabel = stringResource(R.string.common_all),
            onAction = onOpenSubscriptions,
        )
        DashboardCard(contentPadding = PaddingValues(vertical = 8.dp)) {
            SectionContent(
                state = state,
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth(),
                loading = { SkeletonList(rows = 3) },
                error = { error -> SectionError(error = error, onRetry = onRetry, modifier = Modifier.padding(16.dp)) },
            ) { payments ->
                if (payments.isEmpty()) {
                    SectionMessage(
                        icon = Icons.Rounded.EventAvailable,
                        text = stringResource(R.string.dashboard_upcoming_empty),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                } else {
                    Column {
                        payments.take(MAX_UPCOMING_SHOWN).forEach { payment ->
                            key(payment.subscriptionId, payment.date) {
                                UpcomingRow(payment = payment, today = today, onClick = onOpenSubscriptions)
                            }
                        }
                        val more = payments.size - MAX_UPCOMING_SHOWN
                        if (more > 0) {
                            Text(
                                text = pluralStringResource(R.plurals.dashboard_upcoming_more, more, more),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 72.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpcomingRow(payment: UpcomingPayment, today: LocalDate, onClick: () -> Unit) {
    val finance = MaterialTheme.financeColors
    val days = ChronoUnit.DAYS.between(today, payment.date)
    val soon = days <= 1
    val whenText = formatRelativeDays(payment.date, today).replaceFirstChar { it.uppercaseChar() } +
        " · " + formatDateShort(payment.date)
    ListItem(
        modifier = Modifier.clickable(
            onClickLabel = stringResource(R.string.common_open_detail),
            onClick = onClick,
        ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            CircleIcon(
                icon = Icons.Rounded.EventRepeat,
                contentDescription = null,
                containerColor = if (soon) finance.warningContainer else MaterialTheme.colorScheme.secondaryContainer,
                contentColor = if (soon) finance.onWarningContainer else MaterialTheme.colorScheme.onSecondaryContainer,
            )
        },
        headlineContent = {
            Text(text = payment.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Text(
                text = whenText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (soon) finance.warning else Color.Unspecified,
            )
        },
        trailingContent = {
            MoneyText(
                amount = payment.amount,
                currency = payment.currency,
                style = MaterialTheme.typography.amountListItem,
                type = TransactionType.WITHDRAWAL,
            )
        },
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Recent transactions
// ---------------------------------------------------------------------------------------------------------------

/** "Poslední transakce": the newest transactions with the shared list item. */
@Composable
internal fun RecentTransactionsSection(
    state: LoadState<List<TransactionGroup>>,
    onOpenTransaction: (transactionId: String) -> Unit,
    onOpenAllTransactions: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.dashboard_recent_title),
            actionLabel = stringResource(R.string.common_all),
            onAction = onOpenAllTransactions,
        )
        DashboardCard(contentPadding = PaddingValues(vertical = 8.dp)) {
            SectionContent(
                state = state,
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth(),
                loading = { SkeletonList(rows = 4) },
                error = { error -> SectionError(error = error, onRetry = onRetry, modifier = Modifier.padding(16.dp)) },
            ) { groups ->
                if (groups.isEmpty()) {
                    SectionMessage(
                        icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                        text = stringResource(R.string.dashboard_recent_empty),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                } else {
                    Column {
                        groups.forEach { group ->
                            key(group.id) {
                                TransactionListItem(
                                    group = group,
                                    onClick = { onOpenTransaction(group.id) },
                                    showDate = true,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
