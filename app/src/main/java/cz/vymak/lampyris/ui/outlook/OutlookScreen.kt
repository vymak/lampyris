package cz.vymak.lampyris.ui.outlook

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.ui.charts.ChartLegend
import cz.vymak.lampyris.ui.charts.LegendItem
import cz.vymak.lampyris.ui.charts.LineBand
import cz.vymak.lampyris.ui.charts.LineChart
import cz.vymak.lampyris.ui.charts.LineSeries
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SingleDatePickerDialog
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.format.amountInputFilter
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatMoneyCompact
import cz.vymak.lampyris.ui.history.InsightCard
import cz.vymak.lampyris.ui.history.InsightScreen
import cz.vymak.lampyris.ui.history.NoteText
import cz.vymak.lampyris.ui.history.OptionSegments
import cz.vymak.lampyris.ui.history.ValueRow
import cz.vymak.lampyris.ui.plus.PlusOfferCard
import cz.vymak.lampyris.ui.plus.PlusOffers
import cz.vymak.lampyris.ui.plus.plusNote
import cz.vymak.lampyris.ui.plus.plusSource
import cz.vymak.lampyris.ui.plus.rememberPlusAccess
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountListItem
import java.math.BigDecimal
import java.time.LocalDate

/** "Výhled zůstatku": the balance of the coming weeks with its range, lowest point and what it is made of. */
@Composable
fun OutlookScreen(onBack: () -> Unit, onAddIncome: () -> Unit, offers: PlusOffers) {
    val source = plusSource()
    val access = rememberPlusAccess()
    val viewModel: OutlookViewModel = viewModel {
        OutlookViewModel(
            repository = source.repository,
            management = source.management,
            history = source.history,
            savedState = createSavedStateHandle(),
            plus = source.open,
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val accounts = state.content.dataOrNull?.accounts.orEmpty()
    InsightScreen(
        title = stringResource(R.string.outlook_title),
        content = state.content,
        refreshing = state.refreshing,
        reloadError = state.reloadError,
        snackbarHostState = remember { SnackbarHostState() },
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onReloadErrorShown = viewModel::onReloadErrorShown,
        header = {
            plusNote(access)
            item(key = "choice") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (accounts.isNotEmpty()) AccountChips(accounts, state.accountId, viewModel::setAccount)
                    if (state.content.dataOrNull?.plus == true) {
                        val label = stringResource(R.string.outlook_horizon)
                        OptionSegments(
                            options = OUTLOOK_HORIZONS.map { it to pluralStringResource(R.plurals.outlook_days, it, it) },
                            selected = state.horizon,
                            onSelect = viewModel::setHorizon,
                            modifier = Modifier.semantics { contentDescription = label },
                        )
                    }
                }
            }
        },
    ) { view -> outlookItems(view, state, onPurchase = viewModel::setPurchase, onAddIncome = onAddIncome, offers = offers) }
}

private fun LazyListScope.outlookItems(
    view: OutlookView,
    state: OutlookUiState,
    onPurchase: (Purchase) -> Unit,
    onAddIncome: () -> Unit,
    offers: PlusOffers,
) {
    val plain = view.outlook
    if (plain == null) {
        item(key = "empty") {
            EmptyState(
                icon = Icons.Rounded.Timeline,
                title = stringResource(R.string.outlook_no_history_title),
                message = stringResource(if (view.hasScope) R.string.outlook_no_history_message else R.string.outlook_no_accounts),
            )
        }
        return
    }
    val trial = state.trial
    val shown = trial ?: plain
    if (plain.behind.isNotEmpty()) item(key = "unknownDays") { UnknownDaysNote(plain.behind, view.accounts) }
    when (view.incomeKind) {
        IncomeKind.REGULAR -> Unit
        IncomeKind.AVERAGE -> item(key = "averageIncome") {
            InfoBanner(text = stringResource(R.string.outlook_income_average, moneyString(plain.usual.incomePerMonth, plain.currency)))
        }
        IncomeKind.NONE -> item(key = "noIncome") {
            InfoBanner(
                text = stringResource(R.string.outlook_no_income),
                tone = BannerTone.Warning,
                actionBelow = {
                    TextButton(onClick = onAddIncome) { Text(stringResource(R.string.outlook_no_income_action)) }
                },
            )
        }
    }
    item(key = "hero") { if (view.plus) Hero(shown) else FreeHero(shown) }
    val belowZero = shown.belowZero
    val couldDrop = shown.couldDrop
    if (belowZero != null || couldDrop != null) {
        item(key = "warning") {
            if (belowZero != null) {
                InfoBanner(text = stringResource(R.string.outlook_below_zero, formatDate(belowZero)), tone = BannerTone.Warning)
            } else if (couldDrop != null) {
                InfoBanner(text = stringResource(R.string.outlook_could_drop, formatDate(couldDrop)))
            }
        }
    }
    item(key = "chart") { OutlookChart(plain, trial) }
    if (view.plus) {
        item(key = "whatIf") { WhatIf(plain, state, onPurchase) }
    } else {
        item(key = "plus") {
            // Only what is true for this data, and the lowest point without its date and amount.
            val text = listOfNotNull(
                stringResource(R.string.plus_offer_outlook_later).takeIf { view.lowerLater },
                stringResource(R.string.plus_offer_outlook),
                stringResource(R.string.plus_offer_outlook_checks).takeIf { view.canLookBack },
            ).joinToString(" ")
            PlusOfferCard(stringResource(R.string.plus_offer_outlook_title), text, offers)
        }
    }
    item(key = "events") { Events(plain, view.plus) }
    if (view.checks.isNotEmpty()) item(key = "checks") { Checks(view.checks, plain) }
}

/** The outlook of a stale balance: which accounts end before today and what it does about it. */
@Composable
private fun UnknownDaysNote(behind: Map<String, LocalDate>, accounts: List<Account>) {
    val until = accounts.mapNotNull { account -> behind[account.id]?.let { stringResource(R.string.outlook_unknown_account, account.name, formatDate(it)) } }
    InfoBanner(text = stringResource(R.string.outlook_unknown_days, until.joinToString()))
}

@Composable
private fun AccountChips(accounts: List<Account>, selected: String?, onSelect: (String?) -> Unit) {
    val label = stringResource(R.string.outlook_scope)
    Row(
        modifier = Modifier
            .horizontalScroll(rememberScrollState())
            .semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(stringResource(R.string.outlook_everyday)) })
        accounts.forEach { account ->
            FilterChip(selected = selected == account.id, onClick = { onSelect(account.id) }, label = { Text(account.name, maxLines = 1) })
        }
    }
}

@Composable
private fun Hero(outlook: Outlook) {
    val lowest = outlook.lowest
    val end = outlook.end
    HeroCard(modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.outlook_lowest), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        MoneyText(lowest.balance, outlook.currency, style = MaterialTheme.typography.amountHero)
        Text(formatDate(lowest.date), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(16.dp))
        ValueRow(label = stringResource(R.string.outlook_end, formatDate(end.date))) {
            MoneyText(end.balance, outlook.currency, style = MaterialTheme.typography.amountListItem)
        }
        RangeAndFlows(outlook)
    }
}

/** Without Lampyris Plus: the end of the free days is a true answer, the lowest point belongs to Plus. */
@Composable
private fun FreeHero(outlook: Outlook) {
    val end = outlook.end
    HeroCard(modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.outlook_expected), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        MoneyText(end.balance, outlook.currency, style = MaterialTheme.typography.amountHero)
        Text(stringResource(R.string.outlook_end, formatDate(end.date)), style = MaterialTheme.typography.bodyLarge)
        RangeAndFlows(outlook)
    }
}

/** The likely range at the end and what comes and goes until then. */
@Composable
private fun RangeAndFlows(outlook: Outlook) {
    val end = outlook.end
    Text(
        text = stringResource(R.string.outlook_likely) + ": " +
            stringResource(R.string.outlook_range, moneyString(end.low, outlook.currency), moneyString(end.high, outlook.currency)),
        style = MaterialTheme.typography.bodySmall,
    )
    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        HeroFigure(R.string.outlook_income, Modifier.weight(1f)) {
            MoneyText(outlook.income, outlook.currency, style = MaterialTheme.typography.amountListItem, showPlusSign = true)
        }
        HeroFigure(R.string.outlook_spending, Modifier.weight(1f)) {
            MoneyText(outlook.spending.negate(), outlook.currency, style = MaterialTheme.typography.amountListItem)
        }
    }
}

/** A small label above its amount, for two of them side by side. */
@Composable
private fun HeroFigure(@StringRes label: Int, modifier: Modifier, amount: @Composable () -> Unit) {
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall)
        amount()
    }
}

@Composable
private fun OutlookChart(plain: Outlook, trial: Outlook?) {
    val hidden = LocalHideAmounts.current
    val resources = LocalResources.current
    val currency = plain.currency
    val shown = trial ?: plain
    val expectedLabel = stringResource(R.string.outlook_expected)
    val likelyLabel = stringResource(R.string.outlook_likely)
    val lineColor = MaterialTheme.colorScheme.primary
    val plainColor = MaterialTheme.colorScheme.outline
    fun money(value: Double): String =
        if (hidden) formatMaskedMoney(currency) else formatMoney(BigDecimal.valueOf(value), currency)

    // Today with the real balance, then the days of the outlook.
    val dates = remember(plain) { listOf(plain.asOf) + plain.days.map { it.date } }
    fun line(outlook: Outlook, value: (OutlookDay) -> BigDecimal) =
        listOf(outlook.scope.start.toDouble()) + outlook.days.map { value(it).toDouble() }

    val series = remember(plain, trial, lineColor, plainColor) {
        val line = LineSeries(expectedLabel, lineColor, line(shown) { it.balance })
        if (trial == null) listOf(line) else listOf(LineSeries("", plainColor, line(plain) { it.balance }), line)
    }
    val band = remember(shown, lineColor, hidden) {
        val low = line(shown) { it.low }
        val high = line(shown) { it.high }
        LineBand(likelyLabel, lineColor, low, high) { index ->
            resources.getString(R.string.outlook_range, if (hidden) "•••" else formatMoneyCompact(low[index]), if (hidden) "•••" else formatMoneyCompact(high[index]))
        }
    }
    InsightCard(title = expectedLabel, note = stringResource(R.string.outlook_estimate)) {
        LineChart(
            series = series,
            dates = dates,
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp),
            yLabelFormatter = { if (hidden) "" else formatMoneyCompact(it) },
            tooltipFormatter = ::money,
            showArea = false,
            band = band,
        )
        ChartLegend(
            items = listOf(LegendItem(expectedLabel, lineColor), LegendItem(likelyLabel, lineColor.copy(alpha = 0.3f))),
            horizontal = true,
        )
    }
}

@Composable
private fun WhatIf(plain: Outlook, state: OutlookUiState, onPurchase: (Purchase) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val day = state.purchaseDay ?: plain.days.first().date
    InsightCard(title = stringResource(R.string.outlook_what_if), note = stringResource(R.string.outlook_what_if_note)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.purchase.amount,
                onValueChange = { onPurchase(state.purchase.copy(amount = amountInputFilter(it))) },
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.outlook_what_if_amount)) },
                suffix = { Text(currencySymbol(plain.currency)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            )
            val dayLabel = stringResource(R.string.outlook_what_if_day) + ": " + formatDate(day)
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.semantics { contentDescription = dayLabel }) {
                Icon(Icons.Rounded.CalendarToday, contentDescription = null)
                Text(" " + formatDateShort(day))
            }
        }
        val trial = state.trial
        if (trial != null) {
            Text(
                text = stringResource(
                    R.string.outlook_what_if_result,
                    moneyString(trial.lowest.balance, trial.currency),
                    formatDate(trial.lowest.date),
                ),
                style = MaterialTheme.typography.titleMedium,
                color = if (trial.belowZero != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (state.purchase.amount.isNotEmpty()) {
            TextButton(onClick = { onPurchase(Purchase()) }) { Text(stringResource(R.string.outlook_what_if_clear)) }
        }
    }
    if (picking) {
        SingleDatePickerDialog(
            initial = day,
            onDismiss = { picking = false },
            onConfirm = { picked: LocalDate ->
                picking = false
                onPurchase(state.purchase.copy(day = picked))
            },
        )
    }
}

/** What counts only on average, with how much it is. */
@Composable
private fun AverageRow(@StringRes label: Int, value: String) {
    ValueRow(label = stringResource(label)) { Text(value, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun Events(outlook: Outlook, plus: Boolean) {
    InsightCard(title = stringResource(R.string.outlook_events)) {
        if (outlook.events.isEmpty()) NoteText(stringResource(R.string.outlook_events_empty))
        outlook.events.forEach { event ->
            val kind = stringResource(
                when (event.kind) {
                    OutlookEventKind.SUBSCRIPTION -> R.string.outlook_kind_subscription
                    OutlookEventKind.RECURRENCE -> R.string.outlook_kind_recurrence
                    OutlookEventKind.FOUND -> R.string.outlook_kind_found
                    OutlookEventKind.PLANNED -> R.string.outlook_kind_planned
                    OutlookEventKind.UNKNOWN_DAYS -> R.string.outlook_kind_unknown_days
                },
            )
            val isEstimate = event.kind == OutlookEventKind.UNKNOWN_DAYS
            val date = if (event.late) stringResource(R.string.outlook_late) else formatDate(event.date)
            // Which payments are missing among the subscriptions is what the payment monitor finds with Plus.
            val supporting = when {
                isEstimate -> kind
                event.kind == OutlookEventKind.FOUND && !plus -> date
                else -> "$date · $kind"
            }
            ValueRow(label = if (isEstimate) stringResource(R.string.outlook_unknown_usual) else event.name, supporting = supporting) {
                MoneyText(
                    event.effect, outlook.currency,
                    style = MaterialTheme.typography.amountListItem, colorBySign = true, showPlusSign = true,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val usual = outlook.usual
        AverageRow(R.string.outlook_usual, stringResource(R.string.outlook_usual_per_week, moneyString(usual.perWeek, outlook.currency)))
        if (usual.oneOff.signum() > 0) {
            AverageRow(R.string.outlook_one_off, stringResource(R.string.outlook_per_month, moneyString(usual.oneOffPerMonth, outlook.currency)))
        }
        if (usual.income.signum() > 0) {
            AverageRow(R.string.outlook_other_income, stringResource(R.string.outlook_per_month, moneyString(usual.incomePerMonth, outlook.currency)))
        }
        if (outlook.usual.leftOut.signum() > 0) {
            NoteText(stringResource(R.string.outlook_left_out, moneyString(outlook.usual.leftOut, outlook.currency)))
        }
        if (outlook.unassigned > 0) {
            NoteText(pluralStringResource(R.plurals.outlook_unassigned, outlook.unassigned, outlook.unassigned))
        }
    }
}

@Composable
private fun Checks(checks: List<LookBack>, outlook: Outlook) {
    InsightCard(title = stringResource(R.string.outlook_check), note = stringResource(R.string.outlook_check_note)) {
        checks.forEach { check ->
            ValueRow(
                label = stringResource(R.string.outlook_check_day, formatDate(check.date)),
                supporting = stringResource(R.string.outlook_check_predicted, moneyString(check.expected.balance, outlook.currency)) + "\n" +
                    stringResource(R.string.outlook_check_actual, moneyString(check.actual, outlook.currency)),
            ) {
                Text(
                    stringResource(if (check.inRange) R.string.outlook_check_in else R.string.outlook_check_out),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (check.inRange) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
