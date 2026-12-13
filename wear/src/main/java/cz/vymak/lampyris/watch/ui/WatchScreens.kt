package cz.vymak.lampyris.watch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.LinearProgressIndicator
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import cz.vymak.lampyris.watch.R
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatTime
import cz.vymak.lampyris.watch.BudgetLevel
import cz.vymak.lampyris.watch.BudgetRow
import cz.vymak.lampyris.watch.TransactionRow
import cz.vymak.lampyris.watch.WatchView
import kotlinx.coroutines.launch

/* Lampyris Dark on the watch (docs/UI_KIT.md): Deep Base, Glow Cyan, Amber Gold, Income Mint, Expense Coral. */
internal val DeepBase = Color(0xFF081E26)
internal val CardColor = Color(0xFF0D2933)
internal val GlowCyan = Color(0xFF00D4B2)
internal val AmberGold = Color(0xFFFFD000)
internal val IncomeMint = Color(0xFF2CEAA3)
internal val ExpenseCoral = Color(0xFFFF5A5F)
private val TextDim = Color(0xFF9DB4BC)

@Composable
fun LampyrisWatchTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ColorScheme(
            primary = GlowCyan,
            onPrimary = DeepBase,
            primaryContainer = Color(0xFF0E4A44),
            onPrimaryContainer = Color(0xFFB8FFF0),
            secondary = AmberGold,
            onSecondary = DeepBase,
            background = Color.Black,
            onBackground = Color.White,
            surfaceContainer = CardColor,
            onSurface = Color.White,
            onSurfaceVariant = TextDim,
            error = ExpenseCoral,
        ),
        content = content,
    )
}

/** Shrinks a list item near the round screen's top and bottom edge, as the Wear M3 components do. */
private fun Modifier.transforming(scope: TransformingLazyColumnItemScope, spec: TransformationSpec): Modifier =
    transformedHeight(scope, spec).graphicsLayer {
        with(scope) { with(spec) { applyContainerTransformation(scrollProgress) } }
    }

/** An amount, or "•••" while the phone hides amounts. */
@Composable
private fun amountText(money: Money?, hidden: Boolean): String = when {
    money == null && hidden -> formatMaskedMoney(null)
    money == null -> "–"
    hidden -> formatMaskedMoney(money.currency)
    else -> formatMoney(money)
}

@Composable
fun HomeScreen(
    view: WatchView,
    onRefresh: suspend () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenBudgets: () -> Unit,
) {
    when (view) {
        WatchView.Waiting -> MessageScreen(
            title = stringResource(R.string.wear_waiting_title),
            text = stringResource(R.string.wear_waiting_text),
            onRefresh = onRefresh,
        )
        WatchView.NotConnected -> MessageScreen(
            title = stringResource(R.string.wear_not_connected_title),
            text = stringResource(R.string.wear_not_connected_text),
            onRefresh = onRefresh,
        )
        is WatchView.Ready -> Overview(view, onOpenTransactions, onOpenBudgets)
    }
}

@Composable
private fun Overview(view: WatchView.Ready, onOpenTransactions: () -> Unit, onOpenBudgets: () -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().transforming(this, spec),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(
                            if (view.headline == WatchView.Headline.LEFT_TO_SPEND) {
                                R.string.wear_left_to_spend
                            } else {
                                R.string.wear_spent_this_month
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val main = view.main
                    Text(
                        text = amountText(main, view.hidden),
                        style = MaterialTheme.typography.displaySmall,
                        color = if (!view.hidden && main != null && main.amount.signum() < 0) ExpenseCoral else GlowCyan,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                    if (view.demo) {
                        Text(
                            text = stringResource(R.string.wear_demo),
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberGold,
                        )
                    }
                }
            }
            item {
                FigureRow(
                    stringResource(R.string.wear_expenses),
                    amountText(view.spent, view.hidden),
                    ExpenseCoral,
                    Modifier.transforming(this, spec),
                )
            }
            item {
                FigureRow(
                    stringResource(R.string.wear_income),
                    amountText(view.earned, view.hidden),
                    IncomeMint,
                    Modifier.transforming(this, spec),
                )
            }
            item {
                Button(
                    onClick = onOpenTransactions,
                    label = { Text(stringResource(R.string.wear_transactions)) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(spec),
                )
            }
            item {
                Button(
                    onClick = onOpenBudgets,
                    label = { Text(stringResource(R.string.wear_budgets)) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(spec),
                )
            }
            item { UpdatedLabel(view, Modifier.transforming(this, spec)) }
        }
    }
}

@Composable
private fun FigureRow(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1)
    }
}

@Composable
private fun UpdatedLabel(view: WatchView.Ready, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(
            R.string.wear_updated,
            // Not today: the date too, so figures from days ago do not pass for today's.
            if (view.updatedAt.toLocalDate() == java.time.LocalDate.now()) {
                formatTime(view.updatedAt.toLocalTime())
            } else {
                formatDateShort(view.updatedAt.toLocalDate()) + " " + formatTime(view.updatedAt.toLocalTime())
            },
        ),
        style = MaterialTheme.typography.labelSmall,
        color = if (view.stale) AmberGold else MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun TransactionsScreen(view: WatchView) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            item {
                ListHeader(modifier = Modifier.transforming(this, spec)) {
                    Text(stringResource(R.string.wear_transactions))
                }
            }
            val ready = view as? WatchView.Ready
            if (ready == null || ready.transactions.isEmpty()) {
                item { EmptyText(stringResource(R.string.wear_no_transactions), Modifier.transforming(this, spec)) }
            } else {
                items(ready.transactions.size) { index ->
                    TransactionItem(ready.transactions[index], ready.hidden, Modifier.transforming(this, spec))
                }
            }
        }
    }
}

@Composable
private fun TransactionItem(row: TransactionRow, hidden: Boolean, modifier: Modifier = Modifier) {
    val (sign, color) = when (row.kind) {
        TransactionRow.Kind.EXPENSE -> "-" to ExpenseCoral
        TransactionRow.Kind.INCOME -> "+" to IncomeMint
        else -> "" to GlowCyan
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(
            text = row.description,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = row.date?.let(::formatDateShort).orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val amount = row.amount
            Text(
                text = if (hidden || amount == null) amountText(amount, hidden) else sign + formatMoney(amount),
                style = MaterialTheme.typography.labelMedium,
                color = color,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun BudgetsScreen(view: WatchView) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            item {
                ListHeader(modifier = Modifier.transforming(this, spec)) { Text(stringResource(R.string.wear_budgets)) }
            }
            val ready = view as? WatchView.Ready
            if (ready == null || ready.budgets.isEmpty()) {
                item { EmptyText(stringResource(R.string.wear_no_budgets), Modifier.transforming(this, spec)) }
            } else {
                items(ready.budgets.size) { index ->
                    BudgetItem(ready.budgets[index], ready.hidden, Modifier.transforming(this, spec))
                }
            }
        }
    }
}

@Composable
private fun BudgetItem(row: BudgetRow, hidden: Boolean, modifier: Modifier = Modifier) {
    val color = when (row.level) {
        BudgetLevel.OK -> GlowCyan
        BudgetLevel.WARNING -> AmberGold
        BudgetLevel.OVER -> ExpenseCoral
    }
    val spent = row.spent
    val limit = row.limit
    val amounts = if (hidden || spent == null || limit == null) null else stringResource(
        R.string.wear_budget_of,
        formatMoney(spent),
        formatMoney(limit),
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .semantics { contentDescription = listOfNotNull(row.name, amounts).joinToString(", ") },
    ) {
        Text(text = row.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { row.ratio.coerceIn(0.0, 1.0).toFloat() },
            modifier = Modifier.fillMaxWidth(),
            colors = ProgressIndicatorDefaults.colors(indicatorColor = color, trackColor = CardColor),
        )
        if (amounts != null) {
            Text(
                text = amounts,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EmptyText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(8.dp),
    )
}

@Composable
private fun MessageScreen(title: String, text: String, onRefresh: suspend () -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    ScreenScaffold(
        scrollState = state,
        edgeButton = {
            EdgeButton(onClick = { scope.launch { onRefresh() } }) {
                Text(stringResource(R.string.wear_refresh))
            }
        },
    ) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            item {
                ListHeader(modifier = Modifier.transforming(this, spec)) { Text(title, textAlign = TextAlign.Center) }
            }
            item { EmptyText(text, Modifier.transforming(this, spec)) }
        }
    }
}
