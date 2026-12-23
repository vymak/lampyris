package cz.vymak.lampyris.ui.regular

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.InsightCard
import cz.vymak.lampyris.ui.history.InsightScreen
import cz.vymak.lampyris.ui.history.NoteText
import cz.vymak.lampyris.ui.history.ValueRow
import cz.vymak.lampyris.ui.plus.PlusOfferCard
import cz.vymak.lampyris.ui.plus.rememberPlusAccess
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

/**
 * "Hlídač plateb": which regular payments got dearer, which did not come and which repeat without being a subscription.
 * [onAddSubscription] opens the subscription editor filled in from such a payment.
 */
@Composable
fun PaymentMonitorScreen(onBack: () -> Unit, onAddSubscription: (PaymentSeries) -> Unit, onOpenPlus: () -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: PaymentMonitorViewModel = viewModel {
        PaymentMonitorViewModel(container.repository, container.management, container.history, container.insightPreferences)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val access = rememberPlusAccess()
    PaymentMonitorContent(
        state = if (access == null) state.copy(content = LoadState.Loading) else state,
        plus = access?.isOpen == true,
        onOpenPlus = onOpenPlus,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onReloadErrorShown = viewModel::onReloadErrorShown,
        onAdd = onAddSubscription,
        onHide = { series ->
            viewModel.setHidden(series.key, hidden = true)
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.regular_hidden_done, series.party),
                    actionLabel = resources.getString(R.string.common_undo),
                )
                if (result == SnackbarResult.ActionPerformed) viewModel.setHidden(series.key, hidden = false)
            }
        },
        onRestore = { viewModel.setHidden(it.key, hidden = false) },
        onToggleHidden = viewModel::toggleHidden,
    )
}

/** Stateless content of [PaymentMonitorScreen] (previewable). Without [plus] it says how many, not which ones. */
@Composable
internal fun PaymentMonitorContent(
    state: PaymentMonitorUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onReloadErrorShown: () -> Unit,
    onAdd: (PaymentSeries) -> Unit,
    onHide: (PaymentSeries) -> Unit,
    onRestore: (PaymentSeries) -> Unit,
    onToggleHidden: () -> Unit,
    plus: Boolean = true,
    onOpenPlus: () -> Unit = {},
) {
    InsightScreen(
        title = stringResource(R.string.regular_title),
        content = state.content,
        refreshing = state.refreshing,
        reloadError = state.reloadError,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onRefresh = onRefresh,
        onRetry = onRetry,
        onReloadErrorShown = onReloadErrorShown,
    ) { data ->
        if (!data.complete) {
            item(key = "incomplete") { InfoBanner(text = stringResource(R.string.regular_incomplete), tone = BannerTone.Warning) }
        }
        if (data.perYear.signum() > 0) item(key = "total") { Total(data) }
        if (data.isQuiet) item(key = "quiet") { if (data.hasPayments) Quiet() else NoPayments() }
        if (!plus) {
            if (data.changes.isNotEmpty() || data.missing.isNotEmpty()) item(key = "summary") { Summary(data) }
            // Nothing found, nothing to offer.
            if (!data.isQuiet) {
                item(key = "plus") {
                    PlusOfferCard(stringResource(R.string.plus_offer_monitor_title), stringResource(R.string.plus_offer_monitor), onOpenPlus)
                }
            }
            return@InsightScreen
        }
        if (data.changes.isNotEmpty()) item(key = "changes") { Changes(data.changes) }
        if (data.missing.isNotEmpty()) item(key = "missing") { Missing(data.missing) }
        if (data.found.isNotEmpty()) item(key = "found") { Found(data.found, onAdd, onHide) }
        hidden(data.hidden, state.showHidden, onToggleHidden, onRestore)
    }
}

@Composable
private fun Total(data: MonitorData) {
    HeroCard(modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.regular_total), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.regular_per_year, moneyString(data.perYear, data.currency)),
            style = MaterialTheme.typography.amountHero,
        )
        Text(
            text = stringResource(R.string.regular_per_month, moneyString(data.perMonth, data.currency)),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/** How many payments changed or did not come and what it makes in a year, without their names. */
@Composable
private fun Summary(data: MonitorData) {
    InsightCard(title = stringResource(R.string.plus_monitor_found)) {
        val style = MaterialTheme.typography.titleLarge
        if (data.changes.isNotEmpty()) {
            val perYear = data.changesPerYear?.takeIf { it.signum() != 0 }
            ValueRow(
                label = stringResource(R.string.plus_monitor_changes),
                supporting = perYear?.let {
                    val text = if (it.signum() > 0) R.string.plus_monitor_dearer_year else R.string.plus_monitor_cheaper_year
                    stringResource(text, moneyString(it.abs(), data.currency))
                },
            ) { Text("${data.changes.size}", style = style) }
        }
        if (data.missing.isNotEmpty()) {
            ValueRow(label = stringResource(R.string.plus_monitor_missing), supporting = stringResource(R.string.regular_missing_note)) {
                Text("${data.missing.size}", style = style)
            }
        }
    }
}

@Composable
private fun Quiet() {
    InfoBanner(
        title = stringResource(R.string.regular_all_good_title),
        text = stringResource(R.string.regular_all_good_message),
        icon = Icons.Rounded.CheckCircle,
        tone = BannerTone.Success,
    )
}

/** Nothing repeats yet: "everything looks fine" would promise a check that did not happen. */
@Composable
private fun NoPayments() {
    EmptyState(
        icon = Icons.Rounded.Radar,
        title = stringResource(R.string.regular_none_title),
        message = stringResource(R.string.regular_none_message),
    )
}

@Composable
private fun Changes(changes: List<PriceChangeItem>) {
    InsightCard(title = stringResource(R.string.regular_changes)) {
        changes.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val dearer = item.change.difference.signum() > 0
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    text = stringResource(
                        if (dearer) R.string.regular_dearer else R.string.regular_cheaper,
                        moneyString(item.change.difference.abs(), item.currency),
                        formatDate(item.change.since),
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (dearer) MaterialTheme.financeColors.expense else MaterialTheme.financeColors.income,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NoteText(
                        text = stringResource(
                            R.string.regular_from_to,
                            moneyString(item.change.old, item.currency),
                            moneyString(item.change.new, item.currency),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    NoteText(
                        stringResource(
                            if (dearer) R.string.regular_dearer_year else R.string.regular_cheaper_year,
                            moneyString(item.change.perYear.abs(), item.currency),
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun Missing(missing: List<MissingItem>) {
    InsightCard(title = stringResource(R.string.regular_missing), note = stringResource(R.string.regular_missing_note)) {
        missing.forEach { item ->
            ValueRow(
                label = item.name,
                supporting = stringResource(R.string.regular_missing_expected, formatDate(item.expected)),
            ) { MoneyText(item.amount, item.currency, style = MaterialTheme.typography.amountListItem) }
        }
    }
}

@Composable
private fun Found(found: List<PaymentSeries>, onAdd: (PaymentSeries) -> Unit, onHide: (PaymentSeries) -> Unit) {
    InsightCard(title = stringResource(R.string.regular_found), note = stringResource(R.string.regular_found_note)) {
        found.forEachIndexed { index, series ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column {
                SeriesRow(series)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val addLabel = stringResource(R.string.regular_add_label, series.party)
                    val hideLabel = stringResource(R.string.regular_hide_label, series.party)
                    NoteText(
                        stringResource(R.string.regular_per_year, moneyString(series.yearlyCost, series.currency)),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onHide(series) }, modifier = Modifier.semantics { contentDescription = hideLabel }) {
                        Text(stringResource(R.string.regular_hide))
                    }
                    FilledTonalButton(onClick = { onAdd(series) }, modifier = Modifier.semantics { contentDescription = addLabel }) {
                        Text(stringResource(R.string.regular_add))
                    }
                }
            }
        }
    }
}

@Composable
private fun SeriesRow(series: PaymentSeries) {
    ValueRow(
        label = series.party,
        supporting = stringResource(series.frequency.labelRes) + " · " + stringResource(R.string.regular_next, formatDateShort(series.next)),
    ) { MoneyText(series.expected, series.currency, style = MaterialTheme.typography.amountListItem) }
}

private fun LazyListScope.hidden(
    hidden: List<PaymentSeries>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRestore: (PaymentSeries) -> Unit,
) {
    if (hidden.isEmpty()) return
    item(key = "hidden") {
        TextButton(onClick = onToggle) { Text(pluralStringResource(R.plurals.regular_hidden, hidden.size, hidden.size)) }
    }
    if (!expanded) return
    item(key = "hidden-list") {
        InsightCard(title = pluralStringResource(R.plurals.regular_hidden, hidden.size, hidden.size)) {
            hidden.forEach { series ->
                SeriesRow(series)
                TextButton(onClick = { onRestore(series) }) { Text(stringResource(R.string.regular_restore)) }
            }
        }
    }
}

@get:StringRes
internal val SeriesFrequency.labelRes: Int
    get() = when (this) {
        SeriesFrequency.WEEKLY -> R.string.regular_freq_weekly
        SeriesFrequency.BIWEEKLY -> R.string.regular_freq_biweekly
        SeriesFrequency.MONTHLY -> R.string.regular_freq_monthly
        SeriesFrequency.QUARTERLY -> R.string.regular_freq_quarterly
        SeriesFrequency.HALF_YEAR -> R.string.regular_freq_half_year
        SeriesFrequency.YEARLY -> R.string.regular_freq_yearly
    }

@Preview(widthDp = 400, heightDp = 1100)
@Composable
private fun PaymentMonitorPreview() {
    val currency = Currency("1", "CZK", "Kč")
    val payment = HistoryEntry(
        LocalDate.of(2026, 12, 18), TransactionType.WITHDRAWAL, BigDecimal("3450"), currency, "Energy", "1", "1",
        destinationName = "Energy",
    )
    val series = PaymentSeries(
        "k", TransactionType.WITHDRAWAL, SeriesFrequency.MONTHLY, listOf(payment), payment.amount, LocalDate.of(2027, 1, 18), 18, true, null,
    )
    LampyrisTheme {
        PaymentMonitorContent(
            state = PaymentMonitorUiState(
                content = LoadState.Success(
                    MonitorData(
                        changes = listOf(
                            PriceChangeItem(
                                "1", "Netflix", currency,
                                PriceChange(BigDecimal("199"), BigDecimal("239"), LocalDate.of(2026, 11, 5), BigDecimal("480")),
                            ),
                        ),
                        missing = listOf(MissingItem("2", "Gym", BigDecimal("890"), currency, LocalDate.of(2026, 12, 15))),
                        found = listOf(series),
                        hidden = listOf(series),
                        perYear = BigDecimal("41400"),
                        currency = currency,
                    ),
                ),
            ),
            snackbarHostState = SnackbarHostState(),
            onBack = {}, onRefresh = {}, onRetry = {}, onReloadErrorShown = {}, onAdd = {}, onHide = {}, onRestore = {}, onToggleHidden = {},
        )
    }
}
