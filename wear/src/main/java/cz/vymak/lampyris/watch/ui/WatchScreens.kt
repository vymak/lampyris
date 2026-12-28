package cz.vymak.lampyris.watch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.itemsIndexed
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
import androidx.wear.compose.material3.ListHeaderDefaults
import androidx.wear.compose.material3.LocalTextStyle
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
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
import cz.vymak.lampyris.watch.R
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

/**
 * Shrinks a list item near the round screen's top and bottom edge, as the Wear M3 components do, and keeps the first one
 * [top] and the last one [LAST_LINE_BOTTOM] away from the edge, where the whole width of a row is visible.
 */
@Composable
internal fun Modifier.transforming(
    scope: TransformingLazyColumnItemScope,
    spec: TransformationSpec,
    top: Dp = LocalConfiguration.current.screenHeightDp.dp * FIRST_LINE_TOP,
): Modifier {
    val bottom = LocalConfiguration.current.screenHeightDp.dp * LAST_LINE_BOTTOM
    return with(scope) {
        transformedHeight(this, spec)
            .minimumVerticalContentPadding(top = top, bottom = bottom)
            .graphicsLayer { with(spec) { applyContainerTransformation(scrollProgress) } }
    }
}

/** The list around, over the whole screen, for [fadeAtRoundEdge]; null outside of a list. */
private class ListOnScreen(val state: TransformingLazyColumnState) {
    var place: LayoutCoordinates? = null
}

private val LocalRoundList = compositionLocalOf<ListOnScreen?> { null }

/** A scrolling screen: the list, the time over it and the scroll bar beside it. */
@Composable
internal fun RoundList(
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    content: TransformingLazyColumnScope.(TransformationSpec) -> Unit,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val onScreen = remember(state) { ListOnScreen(state) }
    val list = @Composable { padding: PaddingValues ->
        CompositionLocalProvider(LocalRoundList provides onScreen) {
            TransformingLazyColumn(
                state = state,
                contentPadding = padding,
                modifier = Modifier.fillMaxSize().onPlaced { onScreen.place = it },
            ) { content(spec) }
        }
    }
    if (edgeButton == null) {
        ScreenScaffold(scrollState = state) { list(it) }
    } else {
        ScreenScaffold(scrollState = state, edgeButton = edgeButton) { list(it) }
    }
}

/**
 * Fades out the [lines] of the content (its own coordinates) that the round edge would cut into, line by line, so that a
 * list never shows a part of a word at the edge, whatever the font size (WO-V1, WO-V16). The same with lines that come
 * under the time.
 */
@Composable
private fun Modifier.fadeAtRoundEdge(lines: DrawScope.() -> List<Rect>): Modifier {
    val list = LocalRoundList.current
    if (list == null || !LocalConfiguration.current.isScreenRound) return this
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val timeBottom = with(LocalDensity.current) { TimePadding.toPx() + TimeSize.toPx() }
    return onPlaced { place[0] = it }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            // Read here so that every step of scrolling draws the fade again.
            list.state.layoutInfo
            val here = place[0]?.takeIf { it.isAttached } ?: return@drawWithContent
            // Against the list, not the window: a screen being swiped away keeps its look.
            val screen = list.place?.takeIf { it.isAttached } ?: return@drawWithContent
            for (line in lines()) {
                val start = screen.localPositionOf(here, line.topLeft)
                val end = screen.localPositionOf(here, line.bottomRight)
                val alpha = edgeAlpha(screen.size.height.toFloat(), start.x, start.y, end.x, end.y) *
                    underTimeAlpha(start.y, timeBottom)
                if (alpha < 1f) {
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(0f, line.top),
                        size = Size(size.width, line.height),
                        alpha = alpha,
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
}

/** The time over a list ends this far from the top: its padding and its text. */
private val TimePadding = 4.dp
private val TimeSize = 15.sp

/** The boxes of the lines of a laid out text. */
private fun TextLayoutResult.lines(): List<Rect> =
    List(lineCount) { Rect(getLineLeft(it), getLineTop(it), getLineRight(it), getLineBottom(it)) }

/** Centred text for a round screen: in a list, a line that reaches the edge fades out instead of being cut. */
@Composable
internal fun RoundText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
) {
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    Text(
        text = text,
        modifier = modifier.fadeAtRoundEdge { layout[0]?.lines().orEmpty() },
        style = style,
        color = color,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layout[0] = it },
    )
}

/** The title of a list, under the time. */
@Composable
internal fun TransformingLazyColumnItemScope.ListTitle(text: String, spec: TransformationSpec) {
    ListHeader(
        modifier = Modifier.transforming(this, spec, top = ListHeaderDefaults.minimumTopListContentPadding),
    ) {
        RoundText(text)
    }
}

/** Space beside the text of a list row, on top of the list's own margin. */
private val RowPadding = 16.dp

/**
 * A list row. Everything in it is centred: the round screen narrows towards the top and bottom, and with a larger system
 * font it would cut off the beginning of rows aligned to the side (Wear OS quality guideline WO-V1).
 */
@Composable
private fun CenteredRow(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = RowPadding, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** The name in a list row, on two lines at most. */
@Composable
private fun RowName(text: String) {
    RoundText(text = text, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
}

/**
 * An amount on one line, never cut short: one too long for the screen in the user's font size gets smaller, down to the
 * size of 12 sp text at the default setting (WO-V14).
 */
@Composable
private fun AmountText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val smallest = with(LocalDensity.current) { 12.dp.toSp() }
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    BasicText(
        text = text,
        modifier = modifier.fadeAtRoundEdge { layout[0]?.lines().orEmpty() },
        onTextLayout = { layout[0] = it },
        style = style.copy(color = color, textAlign = TextAlign.Center),
        maxLines = 1,
        autoSize = if (style.fontSize > smallest) {
            TextAutoSize.StepBased(minFontSize = smallest, maxFontSize = style.fontSize, stepSize = 0.5.sp)
        } else {
            null
        },
    )
}

/** [first] and [second] beside each other, or under each other when they do not fit on one line. */
@Composable
private fun SideBySide(modifier: Modifier = Modifier, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        first()
        second()
    }
}

/** A budget's or a piggy bank's bar; [marker] (0–1) draws a tick, e.g. where an evenly spent budget would be today. */
@Composable
private fun ProgressBar(ratio: Double, color: Color, modifier: Modifier = Modifier, marker: Double? = null) {
    LinearProgressIndicator(
        progress = { ratio.coerceIn(0.0, 1.0).toFloat() },
        modifier = modifier
            .fadeAtRoundEdge { listOf(Rect(Offset.Zero, size)) }
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                if (marker != null) {
                    val x = size.width * marker.coerceIn(0.0, 1.0).toFloat()
                    drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                }
            },
        colors = ProgressIndicatorDefaults.colors(indicatorColor = color, trackColor = CardColor),
    )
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
    RoundList { spec ->
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .transforming(this, spec)
                    .padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                RoundText(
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
                AmountText(
                    text = amountText(main, view.hidden),
                    style = MaterialTheme.typography.displaySmall,
                    color = if (!view.hidden && main != null && main.amount.signum() < 0) ExpenseCoral else GlowCyan,
                )
                if (view.demo) {
                    RoundText(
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
        item { ChoiceButton(stringResource(R.string.wear_accounts), spec, onOpenAccounts) }
        item { ChoiceButton(stringResource(R.string.wear_transactions), spec, onOpenTransactions) }
        item { ChoiceButton(stringResource(R.string.wear_budgets), spec, onOpenBudgets) }
        item { ChoiceButton(stringResource(R.string.wear_piggy_banks), spec, onOpenPiggyBanks) }
        item { ChoiceButton(stringResource(R.string.wear_payments), spec, onOpenPayments) }
        item { UpdatedLabel(view, Modifier.transforming(this, spec)) }
    }
}

/** A button of a list, its label centred like the rows (the round edge cuts into the sides near the top and bottom). */
@Composable
internal fun TransformingLazyColumnItemScope.ChoiceButton(label: String, spec: TransformationSpec, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        label = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { RoundText(label, maxLines = 2) }
        },
        modifier = Modifier
            .fillMaxWidth()
            .transformedHeight(this, spec)
            .minimumVerticalContentPadding(ButtonDefaults.minimumVerticalListContentPadding),
        colors = ButtonDefaults.filledTonalButtonColors(),
        transformation = SurfaceTransformation(spec),
    )
}

@Composable
private fun FigureRow(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    SideBySide(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = RowPadding),
        first = {
            RoundText(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        second = { AmountText(text = value, style = MaterialTheme.typography.bodyMedium, color = color) },
    )
}

@Composable
private fun UpdatedLabel(view: WatchView.Ready, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = RowPadding), contentAlignment = Alignment.Center) {
        RoundText(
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
        )
    }
}

@Composable
fun TransactionsScreen(view: WatchView) {
    RoundList { spec ->
        item { ListTitle(stringResource(R.string.wear_transactions), spec) }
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

@Composable
private fun TransactionItem(row: TransactionRow, hidden: Boolean, modifier: Modifier = Modifier) {
    val (sign, color) = when (row.kind) {
        TransactionRow.Kind.EXPENSE -> "-" to ExpenseCoral
        TransactionRow.Kind.INCOME -> "+" to IncomeMint
        else -> "" to GlowCyan
    }
    CenteredRow(modifier) {
        RowName(row.description)
        val amount = row.amount
        SideBySide(
            first = {
                RoundText(
                    text = row.date?.let(::formatDateShort).orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            second = {
                AmountText(
                    text = if (hidden || amount == null) amountText(amount, hidden) else sign + formatMoney(amount),
                    style = MaterialTheme.typography.labelMedium,
                    color = color,
                )
            },
        )
    }
}

@Composable
fun BudgetsScreen(view: WatchView, onOpenBudget: (Int) -> Unit) {
    RoundList { spec ->
        item { ListTitle(stringResource(R.string.wear_budgets), spec) }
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
    CenteredRow(modifier.semantics { contentDescription = listOfNotNull(row.name, amounts).joinToString(", ") }) {
        RowName(row.name)
        Spacer(Modifier.height(4.dp))
        // A tick where an evenly spent budget would be today.
        ProgressBar(row.ratio, color, marker = monthProgress)
        if (amounts != null) RowAmounts(amounts)
    }
}

/** "650 Kč of 900 Kč" under a bar; wraps between the two amounts when it has to. */
@Composable
private fun RowAmounts(text: String) {
    RoundText(text = text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/** Space between the ring and the text inside it. */
private val RingGap = 3.dp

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

/** A line of a detail page: under each other inside the ring, or a list when they do not fit there. */
private class DetailLine(
    val text: String,
    val style: TextStyle,
    val color: Color,
    val maxLines: Int = Int.MAX_VALUE,
    /** Left out first when the ring has no room for everything. */
    val optional: Boolean = false,
    /** Only an amount: on a list page smaller rather than on two lines. */
    val amount: Boolean = false,
)

/** A detail page: its [lines], the share its ring or bar shows (null: neither) and the tick on it. */
private class DetailPage(val lines: List<DetailLine>, val ratio: Double?, val color: Color, val marker: Double? = null)

/** "2 z 4" under the page's content; nothing for a single page. */
@Composable
private fun pageLine(index: Int, count: Int): DetailLine? = if (count < 2) null else DetailLine(
    text = stringResource(R.string.wear_page, index + 1, count),
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    optional = true,
)

/** A line of [page] inside the ring and the width it may take there. */
private class PlacedLine(val line: DetailLine, val maxWidth: Dp)

/**
 * Where the lines of [page] go inside the ring of a round screen [screen] wide: all of them, else those that are not
 * optional, else null. An overlong name may end with "…", nothing else is ever cut.
 */
private fun placeInRing(page: DetailPage, screen: Dp, measurer: TextMeasurer, base: TextStyle, density: Density): List<PlacedLine>? {
    val diameter = with(density) { (screen - (RingInset + RingWidth + RingGap) * 2).roundToPx() }
    for (lines in listOf(page.lines, page.lines.filterNot { it.optional }).distinctBy { it.size }) {
        val widths = fitInCircle(lines.size, diameter) { index, maxWidth ->
            val line = lines[index]
            val layout = measurer.measure(
                text = line.text,
                style = base.merge(line.style),
                overflow = TextOverflow.Ellipsis,
                maxLines = line.maxLines,
                constraints = Constraints(maxWidth = maxWidth),
            )
            // Narrower than its longest word (an amount is one word): it would break in the middle.
            if (layout.multiParagraph.intrinsics.minIntrinsicWidth > maxWidth) null else LineSize(layout.size.width, layout.size.height)
        }
        if (widths != null) {
            return lines.mapIndexed { index, line -> PlacedLine(line, with(density) { widths[index].toDp() }) }
        }
    }
    return null
}

/**
 * The [pages] one by one from [initial]: swipe sideways. With a round screen large enough for the user's font size, each
 * shows its lines inside a ring along the edge, and the bezel (rotary input) turns the pages. When the lines of some page
 * do not fit inside the ring, all pages are lists that scroll by touch and by the bezel, with a bar for the ring. A swipe
 * to the right on the first page goes back, as on any other screen.
 */
@Composable
private fun DetailPager(pages: List<DetailPage>, initial: Int) {
    val state = rememberPagerState(initialPage = initial.coerceIn(0, pages.size - 1), pageCount = { pages.size })
    val measurer = rememberTextMeasurer()
    val base = LocalTextStyle.current
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = minOf(maxWidth, maxHeight)
        val placed = remember(pages, screen, density, base) {
            pages.map { placeInRing(it, screen, measurer, base, density) }
        }
        val ring = placed.none { it == null }
        HorizontalPager(
            state = state,
            modifier = Modifier.fillMaxSize(),
            rotaryScrollableBehavior = if (ring) RotaryScrollableDefaults.snapBehavior(pagerState = state) else null,
        ) { index ->
            // The number of pages can shrink with new figures from the phone.
            val page = pages.getOrNull(index) ?: return@HorizontalPager
            val lines = placed[index]
            if (ring && lines != null) RingPage(page, lines) else ListPage(page)
        }
    }
}

@Composable
private fun RingPage(page: DetailPage, lines: List<PlacedLine>) {
    ScreenScaffold {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (page.ratio != null) {
                EdgeRing(progress = page.ratio.toFloat(), color = page.color, marker = page.marker?.toFloat())
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                for (placed in lines) DetailText(placed.line, Modifier.widthIn(max = placed.maxWidth))
            }
        }
    }
}

@Composable
private fun ListPage(page: DetailPage) {
    RoundList { spec ->
        itemsIndexed(page.lines) { index, line ->
            val first = index == 0
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .transforming(this, spec)
                    .padding(horizontal = RowPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val width = LocalConfiguration.current.screenWidthDp.dp * FIRST_LINE_WIDTH
                DetailText(line, if (first) Modifier.widthIn(max = width) else Modifier)
                // Under the share, the second line, as in the list this page was opened from.
                if (index == 1 && page.ratio != null) {
                    ProgressBar(page.ratio, page.color, Modifier.padding(vertical = 4.dp), page.marker)
                }
            }
        }
    }
}

@Composable
private fun DetailText(line: DetailLine, modifier: Modifier = Modifier) {
    if (line.amount) {
        AmountText(line.text, line.style, line.color, modifier)
    } else {
        RoundText(line.text, modifier, line.style, line.color, line.maxLines)
    }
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
 * limit and what is left or over. See [DetailPager] for what a larger font changes.
 */
@Composable
fun BudgetDetailScreen(view: WatchView, index: Int) {
    val ready = view as? WatchView.Ready
    val budgets = ready?.budgets.orEmpty()
    if (ready == null || budgets.isEmpty()) {
        NothingScreen(stringResource(R.string.wear_no_budgets))
        return
    }
    DetailPager(
        pages = budgets.mapIndexed { page, row ->
            DetailPage(
                lines = budgetLines(row, ready.hidden, ready.monthProgress) + listOfNotNull(pageLine(page, budgets.size)),
                ratio = row.ratio,
                color = levelColor(row.level),
                marker = ready.monthProgress,
            )
        },
        initial = index,
    )
}

@Composable
private fun budgetLines(row: BudgetRow, hidden: Boolean, monthProgress: Double): List<DetailLine> {
    val typography = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val spent = row.spent
    val limit = row.limit
    // As the phone counts it: a limit can cover other days than the ones shown.
    val left = row.left
    return listOfNotNull(
        nameLine(row.name),
        DetailLine(formatPercent(row.ratio * 100), typography.displayMedium, levelColor(row.level)),
        if (hidden || spent == null || limit == null) null else DetailLine(
            stringResource(R.string.wear_budget_of, formatMoney(spent), formatMoney(limit)),
            typography.labelSmall,
            colors.onSurfaceVariant,
        ),
        if (hidden || left == null) null else if (left.amount.signum() >= 0) {
            DetailLine(
                stringResource(R.string.wear_budget_left, formatMoney(left)),
                typography.labelMedium,
                colors.onSurface,
            )
        } else {
            DetailLine(
                stringResource(R.string.wear_budget_over, formatMoney(left.amount.negate(), left.currency)),
                typography.labelMedium,
                ExpenseCoral,
            )
        },
        DetailLine(
            stringResource(R.string.wear_even_pace, formatPercent(monthProgress * 100)),
            typography.labelSmall,
            colors.onSurfaceVariant,
        ),
    )
}

@Composable
private fun nameLine(name: String) =
    DetailLine(name, MaterialTheme.typography.titleMedium, MaterialTheme.colorScheme.onBackground, maxLines = 3)

/** Active piggy banks with how much is saved towards each target, in the phone's order. */
@Composable
fun PiggyBanksScreen(view: WatchView, onOpenPiggyBank: (Int) -> Unit) {
    RoundList { spec ->
        item { ListTitle(stringResource(R.string.wear_piggy_banks), spec) }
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
    CenteredRow(modifier.semantics { contentDescription = listOfNotNull(row.name, amounts).joinToString(", ") }) {
        RowName(row.name)
        val ratio = row.ratio
        if (ratio != null) {
            Spacer(Modifier.height(4.dp))
            ProgressBar(ratio, piggyColor(row))
        }
        RowAmounts(
            amounts ?: if (ratio == null) stringResource(R.string.wear_piggy_no_target) else formatPercent(ratio * 100),
        )
    }
}

/**
 * The piggy banks one by one from [index]: a ring of the saved share of the target, the amounts and the goal date. See
 * [DetailPager] for what a larger font changes.
 */
@Composable
fun PiggyBankDetailScreen(view: WatchView, index: Int) {
    val ready = view as? WatchView.Ready
    val piggyBanks = ready?.piggyBanks.orEmpty()
    if (ready == null || piggyBanks.isEmpty()) {
        NothingScreen(stringResource(R.string.wear_no_piggy_banks))
        return
    }
    DetailPager(
        pages = piggyBanks.mapIndexed { page, row ->
            DetailPage(
                lines = piggyLines(row, ready.hidden) + listOfNotNull(pageLine(page, piggyBanks.size)),
                ratio = row.ratio?.coerceIn(0.0, 1.0),
                color = piggyColor(row),
            )
        },
        initial = index,
    )
}

@Composable
private fun piggyLines(row: PiggyBankRow, hidden: Boolean): List<DetailLine> {
    val typography = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val ratio = row.ratio
    val saved = row.saved
    val target = row.target
    val date = row.targetDate
    val amounts = if (hidden || saved == null || target == null) null else saved to target
    return buildList {
        add(nameLine(row.name))
        if (ratio != null) {
            add(DetailLine(formatPercent(ratio * 100), typography.displayMedium, piggyColor(row)))
            if (amounts != null) {
                val text = stringResource(R.string.wear_budget_of, formatMoney(amounts.first), formatMoney(amounts.second))
                add(DetailLine(text, typography.labelSmall, colors.onSurfaceVariant))
            }
            if (row.reached) {
                add(DetailLine(stringResource(R.string.wear_piggy_reached), typography.labelMedium, IncomeMint))
            } else if (amounts != null) {
                val left = formatMoney(amounts.second.amount - amounts.first.amount, amounts.second.currency)
                add(DetailLine(stringResource(R.string.wear_piggy_left, left), typography.labelMedium, colors.onSurface))
            }
        } else {
            add(DetailLine(stringResource(R.string.wear_piggy_saved), typography.labelMedium, colors.onSurfaceVariant))
            add(DetailLine(amountText(saved, hidden), typography.titleLarge, GlowCyan, amount = true))
            add(DetailLine(stringResource(R.string.wear_piggy_no_target), typography.labelSmall, colors.onSurfaceVariant))
        }
        if (date != null && !row.reached) {
            val text = stringResource(R.string.wear_piggy_target_date, formatDate(date))
            add(DetailLine(text, typography.labelSmall, colors.onSurfaceVariant))
        }
    }
}

/** Subscription payments expected in the next 30 days (WearProtocol.PAYMENT_DAYS) and not paid yet, soonest first. */
@Composable
fun PaymentsScreen(view: WatchView) {
    RoundList { spec ->
        item { ListTitle(stringResource(R.string.wear_payments), spec) }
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

@Composable
private fun PaymentItem(row: PaymentRow, hidden: Boolean, modifier: Modifier = Modifier) {
    val today = LocalDate.now()
    val days = ChronoUnit.DAYS.between(today, row.date)
    CenteredRow(modifier) {
        RowName(row.name)
        SideBySide(
            first = {
                RoundText(
                    // "Dnes" and "Zítra" stand out; later payments by their date.
                    text = if (days in 0L..1L) {
                        formatRelativeDays(row.date, today).replaceFirstChar { it.uppercaseChar() }
                    } else {
                        formatDateShort(row.date)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (days in 0L..1L) AmberGold else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            second = {
                AmountText(
                    text = amountText(row.amount, hidden),
                    style = MaterialTheme.typography.labelMedium,
                    color = ExpenseCoral,
                )
            },
        )
    }
}

/** Active asset accounts with their balances (••• while hidden), in the phone's order. */
@Composable
fun AccountsScreen(view: WatchView) {
    RoundList { spec ->
        item { ListTitle(stringResource(R.string.wear_accounts), spec) }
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

@Composable
private fun AccountItem(row: AccountRow, hidden: Boolean, modifier: Modifier = Modifier) {
    val balance = row.balance
    CenteredRow(modifier) {
        RowName(row.name)
        AmountText(
            text = amountText(balance, hidden),
            style = MaterialTheme.typography.titleMedium,
            color = if (!hidden && balance != null && balance.amount.signum() < 0) ExpenseCoral else GlowCyan,
        )
    }
}

@Composable
internal fun EmptyText(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        RoundText(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageScreen(title: String, text: String, onRefresh: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    RoundList(
        edgeButton = {
            EdgeButton(onClick = { scope.launch { onRefresh() } }) { Text(stringResource(R.string.wear_refresh)) }
        },
    ) { spec ->
        item { ListTitle(title, spec) }
        item { EmptyText(text, Modifier.transforming(this, spec)) }
    }
}
