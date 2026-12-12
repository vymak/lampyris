package cz.vymak.lampyris.ui.cashflow

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.budgets.assignSliceColors
import cz.vymak.lampyris.ui.budgets.formatShare
import cz.vymak.lampyris.ui.charts.RiverStream
import cz.vymak.lampyris.ui.charts.RiverStreamStyle
import cz.vymak.lampyris.ui.charts.otherSliceLabel
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.theme.chartOtherColor
import cz.vymak.lampyris.ui.theme.chartPalette
import cz.vymak.lampyris.ui.theme.financeColors
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/*
 * Turns a CashFlowData into what the river chart and the breakdown list draw: a name, a colour and a style for every
 * stream. Colours (checked with the dataviz palette validator, see docs/ARCHITECTURE.md): income and saved in the
 * income colour, spent in the expense colour, planned in the chart amber and left in budgets in the chart blue (both
 * translucent with stripes: not spent yet), budgets, categories and income sources in their stable chart colours.
 */

/** How one stream looks on the screen. */
@Immutable
data class StreamLook(val name: String, val color: Color, val style: RiverStreamStyle)

/** Names and colours of every stream of a river, by key, plus the trunk colour. */
@Immutable
class RiverLooks(private val looks: Map<String, StreamLook>, val trunk: Color) {
    operator fun get(key: String): StreamLook? = looks[key]
    fun nameOf(key: String): String = looks[key]?.name.orEmpty()
    fun colorOf(key: String): Color = looks[key]?.color ?: trunk
}

/** Chart palette slots used for planned payments and the room left in budgets (fixed order: cyan, amber, ... blue). */
private const val PLANNED_SLOT = 1
private const val LEFT_SLOT = 6

@Composable
internal fun riverLooks(data: CashFlowData): RiverLooks {
    val finance = MaterialTheme.financeColors
    val scheme = MaterialTheme.colorScheme
    val palette = chartPalette()
    val other = chartOtherColor()
    val past = data.phase == CashFlowPhase.PAST

    val texts = StreamTexts(
        income = stringResource(R.string.common_income),
        cash = stringResource(R.string.insights_cash_account),
        otherIncome = stringResource(R.string.cashflow_other_income),
        deficit = stringResource(if (past) R.string.cashflow_deficit else R.string.cashflow_not_covered),
        saved = stringResource(if (past) R.string.cashflow_saved else R.string.cashflow_projected),
        spent = stringResource(R.string.common_spent),
        planned = stringResource(R.string.cashflow_planned),
        left = stringResource(R.string.cashflow_left),
        noBudget = stringResource(R.string.common_no_budget),
        noCategory = stringResource(R.string.common_no_category),
        unknown = stringResource(R.string.common_unknown),
        otherBudgets = otherSliceLabel(data.byBudget.orEmpty().filter { it.kind == StreamKind.BUDGET }.map { it.name }),
        otherCategories = otherSliceLabel(data.byCategory.orEmpty().filter { it.kind == StreamKind.CATEGORY }.map { it.name }),
    )
    val looks = HashMap<String, StreamLook>()
    fun put(stream: CashFlowStream, color: Color, style: RiverStreamStyle = RiverStreamStyle.SOLID) {
        looks[stream.key] = StreamLook(texts.nameOf(stream), color, style)
        stream.members.forEach { member -> looks.putIfAbsent(member.key, StreamLook(texts.nameOf(member), color, style)) }
    }

    // Tributaries: stable chart colours by name; the deficit hatched (coral when it really happened).
    val tributaries = data.sources.filter { it.kind == StreamKind.SOURCE || it.kind == StreamKind.CASH_SOURCE }
    val sourceColors = assignSliceColors(tributaries.map { texts.nameOf(it) }, tributaries.map { false }, palette, other)
    tributaries.forEachIndexed { i, stream -> put(stream, sourceColors[i]) }
    data.sources.forEach { stream ->
        when (stream.kind) {
            StreamKind.OTHER_SOURCE -> put(stream, other)
            StreamKind.INCOME_TOTAL -> put(stream, finance.income)
            StreamKind.DEFICIT -> put(stream, if (past) finance.expense else scheme.outline, RiverStreamStyle.HATCHED)
            else -> Unit
        }
    }
    data.outflows.forEach { stream ->
        when (stream.kind) {
            StreamKind.SAVED -> put(stream, finance.income)
            StreamKind.SPENT -> put(stream, finance.expense)
            StreamKind.PLANNED -> put(stream, palette.getOrElse(PLANNED_SLOT) { finance.warning }, RiverStreamStyle.RESERVED)
            StreamKind.LEFT -> put(stream, palette.getOrElse(LEFT_SLOT) { scheme.primary }, RiverStreamStyle.RESERVED)
            else -> Unit
        }
    }
    listOfNotNull(data.byBudget, data.byCategory).forEach { children ->
        val named = children.filter { it.kind == StreamKind.BUDGET || it.kind == StreamKind.CATEGORY || it.kind == StreamKind.OTHER_CHILD }
        val colors = assignSliceColors(named.map { texts.nameOf(it) }, named.map { it.kind == StreamKind.OTHER_CHILD }, palette, other)
        named.forEachIndexed { i, stream -> put(stream, colors[i]) }
        children.filter { it.kind == StreamKind.UNBUDGETED || it.kind == StreamKind.UNCATEGORIZED }
            .forEach { put(it, scheme.outline) }
    }
    return RiverLooks(looks, finance.income)
}

/** Resource texts for the built-in stream kinds. */
private class StreamTexts(
    val income: String,
    val cash: String,
    val otherIncome: String,
    val deficit: String,
    val saved: String,
    val spent: String,
    val planned: String,
    val left: String,
    val noBudget: String,
    val noCategory: String,
    val unknown: String,
    val otherBudgets: String,
    val otherCategories: String,
) {
    fun nameOf(stream: CashFlowStream): String = when (stream.kind) {
        StreamKind.SOURCE, StreamKind.BUDGET, StreamKind.CATEGORY -> stream.name.ifBlank { unknown }
        StreamKind.CASH_SOURCE -> cash
        StreamKind.OTHER_SOURCE -> otherIncome
        StreamKind.INCOME_TOTAL -> income
        StreamKind.DEFICIT -> deficit
        StreamKind.SAVED -> saved
        StreamKind.SPENT -> spent
        StreamKind.PLANNED -> planned
        StreamKind.LEFT -> left
        StreamKind.UNBUDGETED -> noBudget
        StreamKind.UNCATEGORIZED -> noCategory
        StreamKind.OTHER_CHILD -> if (stream.key.startsWith("b:")) otherBudgets else otherCategories
    }
}

/** Share of [part] in [whole] as 0..1 (or above 1), 0 for an empty whole. */
internal fun shareOf(part: BigDecimal, whole: BigDecimal): Float =
    if (whole.signum() <= 0) 0f else part.divide(whole, MathContext.DECIMAL64).toFloat()

/**
 * The chart's streams. Values under the names are whole amounts ("28 000 Kč"), or shares of the income while amounts
 * are hidden (so the chart does not fill with "••• Kč").
 */
@Composable
internal fun riverStreams(
    data: CashFlowData,
    looks: RiverLooks,
    breakdown: CashFlowBreakdown,
): Pair<List<RiverStream>, List<RiverStream>> {
    val valueText = riverValueText(data)
    fun stream(item: CashFlowStream, children: List<RiverStream> = emptyList()): RiverStream {
        val look = looks[item.key]
        val over = item.overspent
        return RiverStream(
            key = item.key,
            value = item.amount.toDouble(),
            label = look?.name.orEmpty(),
            valueText = valueText(item.amount),
            color = look?.color ?: looks.trunk,
            style = look?.style ?: RiverStreamStyle.SOLID,
            hatchedFraction = if (over != null && item.amount.signum() > 0) shareOf(over, item.amount).coerceIn(0f, 1f) else 0f,
            children = children,
        )
    }
    val children = when (breakdown) {
        CashFlowBreakdown.SUMMARY -> null
        CashFlowBreakdown.BUDGETS -> data.byBudget
        CashFlowBreakdown.CATEGORIES -> data.byCategory
    }
    val sources = data.sources.map { stream(it) }
    val outflows = data.outflows.map { item ->
        if (item.kind == StreamKind.SPENT && children != null) stream(item, children.map { stream(it) }) else stream(item)
    }
    return sources to outflows
}

/** The value text under a stream of the chart: a whole amount, or the share of the river while amounts are hidden. */
@Composable
internal fun riverValueText(data: CashFlowData): (BigDecimal) -> String {
    val hidden = LocalHideAmounts.current
    val whole = data.currency.copy(decimals = 0)
    return { amount ->
        if (hidden) formatShare(shareOf(amount, data.total)) else formatMoney(amount.setScale(0, RoundingMode.HALF_UP), whole)
    }
}

/** The key of the expanded stream for [breakdown], or null when nothing is expanded. */
internal fun expandedKeyOf(data: CashFlowData, breakdown: CashFlowBreakdown): String? {
    val children = when (breakdown) {
        CashFlowBreakdown.SUMMARY -> null
        CashFlowBreakdown.BUDGETS -> data.byBudget
        CashFlowBreakdown.CATEGORIES -> data.byCategory
    }
    return if (children.isNullOrEmpty()) null else data.outflows.firstOrNull { it.kind == StreamKind.SPENT }?.key
}

/** The streams shown with [breakdown] by key: sources, outflows, the expanded breakdown and its folded members. */
internal fun CashFlowData.streamsByKey(breakdown: CashFlowBreakdown): Map<String, CashFlowStream> {
    val children = when (breakdown) {
        CashFlowBreakdown.SUMMARY -> emptyList()
        CashFlowBreakdown.BUDGETS -> byBudget.orEmpty()
        CashFlowBreakdown.CATEGORIES -> byCategory.orEmpty()
    }
    val all = sources + outflows + children
    return (all + all.flatMap { it.members }).associateBy { it.key }
}

/** Currency label for notes ("CZK"). */
internal fun Currency.shortLabel(): String = code.ifBlank { symbol }
