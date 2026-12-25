package cz.vymak.lampyris.watch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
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
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.formatRelativeDays
import cz.vymak.lampyris.ui.format.formatTime
import cz.vymak.lampyris.watch.AccountRow
import cz.vymak.lampyris.watch.BudgetLevel
import cz.vymak.lampyris.watch.BudgetRow
import cz.vymak.lampyris.watch.PaymentRow
import cz.vymak.lampyris.watch.PiggyBankRow
import cz.vymak.lampyris.watch.TransactionRow
import cz.vymak.lampyris.watch.WatchView
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.launch

/* Lampyris Dark on the watch (docs/UI_KIT.md): Deep Base, Glow Cyan, Amber Gold, Income Mint, Expense Coral. */
internal val DeepBase = Color(0xFF081E26)
internal val CardColor = Color(0xFF0D2933)
internal val GlowCyan = Color(0xFF00D4B2)
internal val AmberGold = Color(0xFFFFD000)
internal val IncomeMint = Color(0xFF2CEAA3)
internal val ExpenseCoral = Color(0xFFFF5A5F)
private val TextDim = Color(0xFF9DB4BC)

/** The ring of an overspent budget under its second lap: a dark coral. */
private val OverflowTrack = Color(0xFF5C2427)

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
    onOpenAccounts: () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenPiggyBanks: () -> Unit,
    onOpenPayments: () -> Unit,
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
        is WatchView.Ready -> Overview(
            view,
            onOpenAccounts,
            onOpenTransactions,
            onOpenBudgets,
            onOpenPiggyBanks,
            onOpenPayments,
        )
    }
}

@Composable
private fun Overview(
    view: WatchView.Ready,
    onOpenAccounts: () -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenPiggyBanks: () -> Unit,
    onOpenPayments: () -> Unit,
) {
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
            if (view.spentToday != null || view.hidden) {
                item {
                    FigureRow(
                        stringResource(R.string.wear_spent_today),
                        amountText(view.spentToday, view.hidden),
                        ExpenseCoral,
                        Modifier.transforming(this, spec),
                    )
                }
            }
            item {
                Button(
                    onClick = onOpenAccounts,
                    label = { Text(stringResource(R.string.wear_accounts)) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(spec),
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
            item {
                Button(
                    onClick = onOpenPiggyBanks,
                    label = { Text(stringResource(R.string.wear_piggy_banks)) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(spec),
                )
            }
            item {
                Button(
                    onClick = onOpenPayments,
                    label = { Text(stringResource(R.string.wear_payments)) },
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
fun BudgetsScreen(view: WatchView, onOpenBudget: (Int) -> Unit) {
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
                    BudgetItem(
                        ready.budgets[index],
                        ready.hidden,
                        ready.monthProgress,
                        Modifier
                            .transforming(this, spec)
                            .clickable(role = Role.Button) { onOpenBudget(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BudgetItem(row: BudgetRow, hidden: Boolean, monthProgress: Double, modifier: Modifier = Modifier) {
    val color = levelColor(row.level)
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
            // A tick where an evenly spent budget would be today.
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    val x = size.width * monthProgress.coerceIn(0.0, 1.0).toFloat()
                    drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                },
            colors = ProgressIndicatorDefaults.colors(indicatorColor = color, trackColor = CardColor),
        )
        if (amounts != null) {
            Text(
                text = amounts,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
    }
}

/** Bar colours as in the app: cyan under 80 %, amber 80–100 %, coral over the limit. */
private fun levelColor(level: BudgetLevel): Color = when (level) {
    BudgetLevel.OK -> GlowCyan
    BudgetLevel.WARNING -> AmberGold
    BudgetLevel.OVER -> ExpenseCoral
}

/** Inset of the edge ring from the round screen's edge, and its width. */
private val RingInset = 3.dp
private val RingWidth = 12.dp

/**
 * A progress ring along the edge of the round screen, from the top clockwise; past 1.0 it goes on around over
 * [overflowTrack]. [marker] (0–1) draws a tick across the ring, e.g. where an evenly spent budget would be today.
 */
@Composable
private fun EdgeRing(progress: Float, color: Color, overflowTrack: Color = OverflowTrack, marker: Float? = null) {
    CircularProgressIndicator(
        progress = { progress },
        modifier = Modifier
            .fillMaxSize()
            .padding(RingInset),
        allowProgressOverflow = true,
        startAngle = 270f,
        endAngle = 270f,
        colors = ProgressIndicatorDefaults.colors(
            indicatorColor = color,
            trackColor = CardColor,
            overflowTrackColor = overflowTrack,
        ),
        strokeWidth = RingWidth,
    )
    if (marker != null) {
        Canvas(
            Modifier
                .fillMaxSize()
                .padding(RingInset),
        ) {
            val stroke = RingWidth.toPx()
            val radius = (size.minDimension - stroke) / 2
            val angle = Math.toRadians(270.0 + 360.0 * marker.coerceIn(0f, 1f))
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            val inner = radius - stroke / 2 - 3.dp.toPx()
            val outer = radius + stroke / 2
            val start = center + Offset(dx * inner, dy * inner)
            val end = center + Offset(dx * outer, dy * outer)
            drawLine(DeepBase, start, end, strokeWidth = 6.dp.toPx(), cap = StrokeCap.Round)
            drawLine(Color.White, start, end, strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

/**
 * Pages through [count] items starting at [initial]: swipe sideways or turn the bezel (rotary input). A swipe to the
 * right on the first page goes back, as on any other screen.
 */
@Composable
private fun EdgePager(count: Int, initial: Int, page: @Composable (Int) -> Unit) {
    val state = rememberPagerState(initialPage = initial.coerceIn(0, count - 1), pageCount = { count })
    HorizontalPager(
        state = state,
        modifier = Modifier.fillMaxSize(),
        rotaryScrollableBehavior = RotaryScrollableDefaults.snapBehavior(pagerState = state),
    ) { index ->
        ScreenScaffold { page(index) }
    }
}

/** "2 z 4" under the page's content; nothing for a single page. */
@Composable
private fun PageLabel(index: Int, count: Int) {
    if (count < 2) return
    Text(
        text = stringResource(R.string.wear_page, index + 1, count),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
}

@Composable
private fun NothingScreen(text: String) {
    ScreenScaffold {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyText(text) }
    }
}

/**
 * The budgets one by one from [index], each with its usage as a ring along the edge of the round screen (it goes on
 * around for an overspent budget) and a tick where an even pace would be today; the share in the middle, spent of
 * limit and what is left or over.
 */
@Composable
fun BudgetDetailScreen(view: WatchView, index: Int) {
    val ready = view as? WatchView.Ready
    val budgets = ready?.budgets.orEmpty()
    if (ready == null || budgets.isEmpty()) {
        NothingScreen(stringResource(R.string.wear_no_budgets))
        return
    }
    EdgePager(count = budgets.size, initial = index) { page ->
        BudgetPage(budgets[page], ready.hidden, ready.monthProgress, page, budgets.size)
    }
}

@Composable
private fun BudgetPage(row: BudgetRow, hidden: Boolean, monthProgress: Double, index: Int, count: Int) {
    val color = levelColor(row.level)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        EdgeRing(progress = row.ratio.toFloat(), color = color, marker = monthProgress.toFloat())
        Column(
            modifier = Modifier.padding(horizontal = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = row.name,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = formatPercent(row.ratio * 100),
                style = MaterialTheme.typography.displayMedium,
                color = color,
                maxLines = 1,
            )
            val spent = row.spent
            val limit = row.limit
            if (!hidden && spent != null && limit != null) {
                Text(
                    text = stringResource(R.string.wear_budget_of, formatMoney(spent), formatMoney(limit)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (!hidden && row.left != null) {
                val rest = row.left.amount
                Text(
                    text = if (rest.signum() >= 0) {
                        stringResource(R.string.wear_budget_left, formatMoney(rest, row.left.currency))
                    } else {
                        stringResource(R.string.wear_budget_over, formatMoney(rest.negate(), row.left.currency))
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (rest.signum() >= 0) MaterialTheme.colorScheme.onSurface else ExpenseCoral,
                    textAlign = TextAlign.Center,
                )
            }
            Text(
                text = stringResource(R.string.wear_even_pace, formatPercent(monthProgress * 100)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            PageLabel(index, count)
        }
    }
}

/** Active piggy banks with how much is saved towards each target, in the phone's order. */
@Composable
fun PiggyBanksScreen(view: WatchView, onOpenPiggyBank: (Int) -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            item {
                ListHeader(modifier = Modifier.transforming(this, spec)) {
                    Text(stringResource(R.string.wear_piggy_banks))
                }
            }
            val ready = view as? WatchView.Ready
            if (ready == null || ready.piggyBanks.isEmpty()) {
                item { EmptyText(stringResource(R.string.wear_no_piggy_banks), Modifier.transforming(this, spec)) }
            } else {
                items(ready.piggyBanks.size) { index ->
                    PiggyBankItem(
                        ready.piggyBanks[index],
                        ready.hidden,
                        Modifier
                            .transforming(this, spec)
                            .clickable(role = Role.Button) { onOpenPiggyBank(index) },
                    )
                }
            }
        }
    }
}

private fun piggyColor(row: PiggyBankRow): Color = if (row.reached) IncomeMint else GlowCyan

@Composable
private fun piggyAmounts(row: PiggyBankRow, hidden: Boolean): String? {
    val saved = row.saved ?: return null
    if (hidden) return null
    val target = row.target ?: return formatMoney(saved)
    return stringResource(R.string.wear_budget_of, formatMoney(saved), formatMoney(target))
}

@Composable
private fun PiggyBankItem(row: PiggyBankRow, hidden: Boolean, modifier: Modifier = Modifier) {
    val amounts = piggyAmounts(row, hidden)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .semantics { contentDescription = listOfNotNull(row.name, amounts).joinToString(", ") },
    ) {
        Text(text = row.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val ratio = row.ratio
        if (ratio != null) {
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { ratio.coerceIn(0.0, 1.0).toFloat() },
                modifier = Modifier.fillMaxWidth(),
                colors = ProgressIndicatorDefaults.colors(indicatorColor = piggyColor(row), trackColor = CardColor),
            )
        }
        Text(
            text = amounts ?: if (ratio == null) {
                stringResource(R.string.wear_piggy_no_target)
            } else {
                formatPercent(ratio * 100)
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
    }
}

/** The piggy banks one by one from [index]: a ring of the saved share of the target, the amounts and the goal date. */
@Composable
fun PiggyBankDetailScreen(view: WatchView, index: Int) {
    val ready = view as? WatchView.Ready
    val piggyBanks = ready?.piggyBanks.orEmpty()
    if (ready == null || piggyBanks.isEmpty()) {
        NothingScreen(stringResource(R.string.wear_no_piggy_banks))
        return
    }
    EdgePager(count = piggyBanks.size, initial = index) { page ->
        PiggyBankPage(piggyBanks[page], ready.hidden, page, piggyBanks.size)
    }
}

@Composable
private fun PiggyBankPage(row: PiggyBankRow, hidden: Boolean, index: Int, count: Int) {
    val color = piggyColor(row)
    val ratio = row.ratio
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (ratio != null) EdgeRing(progress = ratio.coerceIn(0.0, 1.0).toFloat(), color = color)
        Column(
            modifier = Modifier.padding(horizontal = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = row.name,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val saved = row.saved
            val target = row.target
            if (ratio != null) {
                Text(
                    text = formatPercent(ratio * 100),
                    style = MaterialTheme.typography.displayMedium,
                    color = color,
                    maxLines = 1,
                )
                if (!hidden && saved != null && target != null) {
                    Text(
                        text = stringResource(R.string.wear_budget_of, formatMoney(saved), formatMoney(target)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                val left = if (!hidden && saved != null && target != null) target.amount - saved.amount else null
                Text(
                    text = when {
                        row.reached -> stringResource(R.string.wear_piggy_reached)
                        left != null -> stringResource(R.string.wear_piggy_left, formatMoney(left, target!!.currency))
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (row.reached) IncomeMint else MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(
                    text = stringResource(R.string.wear_piggy_saved),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = amountText(saved, hidden),
                    style = MaterialTheme.typography.titleLarge,
                    color = GlowCyan,
                    maxLines = 1,
                )
                Text(
                    text = stringResource(R.string.wear_piggy_no_target),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val date = row.targetDate
            if (date != null && !row.reached) {
                Text(
                    text = stringResource(R.string.wear_piggy_target_date, formatDate(date)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            PageLabel(index, count)
        }
    }
}

/** Subscription payments expected in the next 30 days (WearProtocol.PAYMENT_DAYS) and not paid yet, soonest first. */
@Composable
fun PaymentsScreen(view: WatchView) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            item {
                ListHeader(modifier = Modifier.transforming(this, spec)) {
                    Text(stringResource(R.string.wear_payments), textAlign = TextAlign.Center)
                }
            }
            val ready = view as? WatchView.Ready
            if (ready == null || ready.payments.isEmpty()) {
                item { EmptyText(stringResource(R.string.wear_no_payments), Modifier.transforming(this, spec)) }
            } else {
                items(ready.payments.size) { index ->
                    PaymentItem(ready.payments[index], ready.hidden, Modifier.transforming(this, spec))
                }
            }
        }
    }
}

@Composable
private fun PaymentItem(row: PaymentRow, hidden: Boolean, modifier: Modifier = Modifier) {
    val today = LocalDate.now()
    val days = ChronoUnit.DAYS.between(today, row.date)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(text = row.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                // "Dnes" and "Zítra" stand out; later payments by their date.
                text = if (days in 0L..1L) {
                    formatRelativeDays(row.date, today).replaceFirstChar { it.uppercaseChar() }
                } else {
                    formatDateShort(row.date)
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (days in 0L..1L) AmberGold else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = amountText(row.amount, hidden),
                style = MaterialTheme.typography.labelMedium,
                color = ExpenseCoral,
                maxLines = 1,
            )
        }
    }
}

/** Active asset accounts with their balances (••• while hidden), in the phone's order. */
@Composable
fun AccountsScreen(view: WatchView) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            item {
                ListHeader(modifier = Modifier.transforming(this, spec)) { Text(stringResource(R.string.wear_accounts)) }
            }
            val ready = view as? WatchView.Ready
            if (ready == null || ready.accounts.isEmpty()) {
                item { EmptyText(stringResource(R.string.wear_no_accounts), Modifier.transforming(this, spec)) }
            } else {
                items(ready.accounts.size) { index ->
                    AccountItem(ready.accounts[index], ready.hidden, Modifier.transforming(this, spec))
                }
            }
        }
    }
}

@Composable
private fun AccountItem(row: AccountRow, hidden: Boolean, modifier: Modifier = Modifier) {
    val balance = row.balance
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(text = row.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            text = amountText(balance, hidden),
            style = MaterialTheme.typography.titleMedium,
            color = if (!hidden && balance != null && balance.amount.signum() < 0) ExpenseCoral else GlowCyan,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.End,
        )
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
