package cz.vymak.lampyris.ui.cashflow

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.budgets.AsOf
import cz.vymak.lampyris.ui.budgets.BudgetRow
import cz.vymak.lampyris.ui.budgets.SpendingOnDays
import cz.vymak.lampyris.ui.budgets.buildBudgetsData
import cz.vymak.lampyris.ui.budgets.spreadLeft
import cz.vymak.lampyris.ui.budgets.toRow
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.dashboard.sameAs
import cz.vymak.lampyris.ui.format.nameCollator
import cz.vymak.lampyris.ui.insights.InsightRowKind
import cz.vymak.lampyris.ui.insights.InsightsMode
import cz.vymak.lampyris.ui.insights.insightsBreakdown
import cz.vymak.lampyris.ui.subscriptions.expectedPayment
import cz.vymak.lampyris.ui.subscriptions.openDates
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/*
 * UI model of the cash flow screen ("Peněžní tok") and the pure calculation behind it (no Android, no repository).
 *
 * The river: income (merged from its sources, the tributaries) flows down and splits into what happened to it:
 * saved, spent (broken down by budget or by category), planned (subscriptions still expected in the period) and
 * left in budgets. When the outflows are larger than the income, a deficit flows in as an extra source, so the
 * sources and the outflows always add up to the same total. The river is the money of the period, so of a limit that lasts
 * longer only the part for the rest of the period is left in it; the budgets show such a limit whole.
 */

/** Where the period lies relative to today. */
enum class CashFlowPhase {
    /** Ended before today: only spent and saved (or deficit). */
    PAST,

    /** Contains today: spent, planned, left in budgets and the projected saving (or what is not covered yet). */
    CURRENT,

    /** Starts after today: nothing to show yet, nothing is loaded. */
    FUTURE,
}

/** How the spent stream is expanded. */
enum class CashFlowBreakdown { SUMMARY, BUDGETS, CATEGORIES }

/** What a stream of the river is (the screen labels and colours it by kind). */
enum class StreamKind {
    /** An income source with an account id (a revenue account), can be opened. */
    SOURCE,

    /** Firefly III's cash account among the income sources ("Hotovost"). */
    CASH_SOURCE,

    /** Folded income sources and the income no source accounts for ("Ostatní příjmy"). */
    OTHER_SOURCE,

    /** The whole income when the sources could not be loaded. */
    INCOME_TOTAL,

    /** Outflows larger than the income: PAST "Schodek", CURRENT "Zatím nepokryto". */
    DEFICIT,

    /** Income left over: PAST "Ušetřeno", CURRENT "Ušetříte". */
    SAVED,
    SPENT,
    PLANNED,
    LEFT,

    /** A budget in the spent breakdown, can be opened. */
    BUDGET,

    /** Spending without a budget (or in no budget the server listed). */
    UNBUDGETED,

    /** A category in the spent breakdown, can be opened. */
    CATEGORY,

    /** Spending without a category. */
    UNCATEGORIZED,

    /** Folded budgets or categories ("Ostatní"); [CashFlowStream.members] lists them. */
    OTHER_CHILD,
}

/**
 * One stream of the river.
 *
 * @param key stable and unique within the river: "src:<id>", "src:other", "income", "deficit", "saved", "spent",
 *   "planned", "left", "b:<id>", "b:none", "b:other", "c:<id>", "c:none", "c:other".
 * @param name the server's name; empty for built-in kinds, which the screen labels from resources.
 * @param amount positive, in [CashFlowData.currency]; zero streams are never created.
 * @param targetId budget, category or revenue-account id to open, or null.
 * @param limit BUDGET: its limit, whole also when it reaches beyond the period, or null without one.
 * @param overspent BUDGET: the part of [amount] spent above the limit (drawn hatched), or null when not overspent.
 * @param overLimit BUDGET: everything spent above the limit, also outside of the period, or null when not overspent.
 * @param limitPeriod BUDGET: for which period the limit is when it is another one (BudgetRow.limitPeriod).
 * @param members OTHER_SOURCE / OTHER_CHILD: the folded streams (listed under the chart).
 */
@Immutable
data class CashFlowStream(
    val key: String,
    val kind: StreamKind,
    val name: String,
    val amount: BigDecimal,
    val targetId: String? = null,
    val limit: BigDecimal? = null,
    val overspent: BigDecimal? = null,
    val overLimit: BigDecimal? = null,
    val limitPeriod: Period? = null,
    val members: List<CashFlowStream> = emptyList(),
)

/** A subscription still expected in the period: [dates] today or later, [amount] = average × number of dates. */
@Immutable
data class PlannedPayment(
    val subscriptionId: String,
    val name: String,
    val dates: List<LocalDate>,
    val amount: BigDecimal,
)

/** A budget with room left in the period: [remaining] is of a limit that lasts longer only the part for the rest of it. */
@Immutable
data class BudgetLeft(val budgetId: String, val name: String, val remaining: BigDecimal)

/**
 * Everything the cash flow screen shows for one period, in one currency (the primary one).
 *
 * Invariant: Σ [sources] == Σ [outflows] == [total]; Σ [byBudget] == Σ [byCategory] == [spent] (when loaded).
 *
 * @param saved income left over (PAST: saved, CURRENT: projected); zero when there is a [deficit].
 * @param deficit outflows above the income; zero when something is [saved].
 * @param sources the tributaries in order, the deficit last.
 * @param outflows saved, spent, planned, left in this order (zero ones left out).
 * @param byBudget the spent stream by budget, or null when the budgets could not be loaded.
 * @param byCategory the spent stream by category, or null when the categories could not be loaded.
 * @param leftIsShare some limit that lasts beyond the period is only partly in [left].
 * @param hasLimits whether an active budget has a limit in the currency (CURRENT only).
 * @param overspentTotal Σ of spending above the limits of the budgets (in the current period those that are not over).
 * @param omittedCurrencies codes of other currencies with amounts in the period (not part of the river).
 * @param incomplete some optional part (sources, breakdowns, budgets, subscriptions) failed to load.
 */
@Immutable
data class CashFlowData(
    val period: Period,
    val phase: CashFlowPhase,
    val currency: Currency,
    val income: BigDecimal,
    val spent: BigDecimal,
    val planned: BigDecimal,
    val left: BigDecimal,
    val saved: BigDecimal,
    val deficit: BigDecimal,
    val sources: List<CashFlowStream>,
    val outflows: List<CashFlowStream>,
    val byBudget: List<CashFlowStream>?,
    val byCategory: List<CashFlowStream>?,
    val plannedPayments: List<PlannedPayment>,
    val budgetsLeft: List<BudgetLeft>,
    val leftIsShare: Boolean,
    val hasLimits: Boolean,
    val overspentTotal: BigDecimal,
    val daysLeft: Long?,
    val perDayLeft: BigDecimal?,
    val omittedCurrencies: List<String>,
    val incomplete: Boolean,
) {
    /** Income plus deficit: the width of the river. */
    val total: BigDecimal get() = income + deficit

    val isEmpty: Boolean get() = total.signum() == 0
}

/** Named income sources before the rest is folded into "Ostatní příjmy". */
internal const val MAX_RIVER_SOURCES = 4

/** Named budgets or categories before the rest is folded into "Ostatní" (plus "Bez rozpočtu/kategorie"). */
internal const val MAX_RIVER_CHILDREN = 5

/**
 * What the repositories returned for one period. Optional parts are null when they failed to load or were not
 * requested (subscriptions are loaded only for the current period).
 */
internal class CashFlowSources(
    val period: Period,
    val primary: Currency?,
    val history: List<ChartSeries>,
    val incomeBySource: List<NamedAmount>?,
    val expensesByBudget: List<NamedAmount>?,
    val expensesByCategory: List<NamedAmount>?,
    val budgets: List<Budget>?,
    val subscriptions: List<Subscription>?,
    /** What [budgets] spent on the days of their limits (loadRowSpending). */
    val spending: SpendingOnDays = emptyMap(),
)

/** The phase of [period] as of [today]. */
internal fun cashFlowPhase(period: Period, today: LocalDate): CashFlowPhase = when {
    period.end.isBefore(today) -> CashFlowPhase.PAST
    period.start.isAfter(today) -> CashFlowPhase.FUTURE
    else -> CashFlowPhase.CURRENT
}

private val UNKNOWN_CURRENCY = Currency(id = "", code = "", symbol = "")

private fun Currency.label(): String = code.ifBlank { symbol }

private fun Iterable<BigDecimal>.sum(): BigDecimal = fold(BigDecimal.ZERO) { acc, value -> acc + value }

private fun BigDecimal.atLeastZero(): BigDecimal = if (signum() < 0) BigDecimal.ZERO else this

/** An empty river (nothing loaded or nothing happened). */
internal fun emptyCashFlow(period: Period, phase: CashFlowPhase, currency: Currency?): CashFlowData = CashFlowData(
    period = period,
    phase = phase,
    currency = currency ?: UNKNOWN_CURRENCY,
    income = BigDecimal.ZERO,
    spent = BigDecimal.ZERO,
    planned = BigDecimal.ZERO,
    left = BigDecimal.ZERO,
    saved = BigDecimal.ZERO,
    deficit = BigDecimal.ZERO,
    sources = emptyList(),
    outflows = emptyList(),
    byBudget = emptyList(),
    byCategory = emptyList(),
    plannedPayments = emptyList(),
    budgetsLeft = emptyList(),
    leftIsShare = false,
    hasLimits = false,
    overspentTotal = BigDecimal.ZERO,
    daysLeft = null,
    perDayLeft = null,
    omittedCurrencies = emptyList(),
    incomplete = false,
)

/**
 * Builds the river of one period. Rules (docs/ARCHITECTURE.md, "Cash flow"):
 *
 * - Only the primary currency counts; other currencies are listed in [CashFlowData.omittedCurrencies].
 * - Income and spent come from the income/expense history (insight totals); a breakdown whose rows add up to more
 *   wins, so the breakdowns always sum exactly to their stream (the rest becomes "Ostatní příjmy" or
 *   "Bez rozpočtu/kategorie").
 * - Planned and left in budgets exist only in the CURRENT phase.
 */
internal fun buildCashFlowRiver(sources: CashFlowSources, today: LocalDate): CashFlowData {
    val period = sources.period
    val phase = cashFlowPhase(period, today)
    val currency = sources.primary
        ?: sources.history.firstOrNull { it.label.equals("earned", ignoreCase = true) }?.currency
        ?: sources.history.firstOrNull()?.currency
    if (phase == CashFlowPhase.FUTURE || currency == null) return emptyCashFlow(period, phase, currency)
    val omitted = sortedSetOf<String>()

    // ---- Totals from the history (one pair of series per currency) ----
    fun historyTotal(label: String): BigDecimal {
        var total = BigDecimal.ZERO
        sources.history.filter { it.label.equals(label, ignoreCase = true) }.forEach { series ->
            val sum = series.points.map { it.value.abs() }.sum()
            if (series.currency.sameAs(currency)) {
                total += sum
            } else if (sum.signum() != 0) {
                omitted += series.currency.label()
            }
        }
        return total
    }
    val historyIncome = historyTotal("earned")
    val historySpent = historyTotal("spent")

    // ---- Spent and its two breakdowns ----
    fun primaryRows(rows: List<NamedAmount>?): List<NamedAmount>? = rows?.mapNotNull { row ->
        val amount = row.amount.abs()
        when {
            amount.signum() == 0 -> null
            row.currency.sameAs(currency) -> row.copy(amount = amount)
            else -> {
                omitted += row.currency.label()
                null
            }
        }
    }
    val budgetRows = primaryRows(sources.expensesByBudget)
    val categoryRows = primaryRows(sources.expensesByCategory)
    val spent = maxOf(
        historySpent,
        budgetRows?.map { it.amount }?.sum() ?: BigDecimal.ZERO,
        categoryRows?.map { it.amount }?.sum() ?: BigDecimal.ZERO,
    )

    val budgetsById = sources.budgets.orEmpty().associateBy { it.id }
    val byBudget = budgetRows?.let { rows ->
        spentBreakdown(rows, spent, prefix = "b", namedKind = StreamKind.BUDGET, noneKind = StreamKind.UNBUDGETED) { stream ->
            val budget = stream.targetId?.let { budgetsById[it] }
            val row = budget?.toRow(currency, period, AsOf(today, sources.spending))
            val limit = row?.takeIf { it.currency.sameAs(currency) }?.limit
            // The converted stream has the payments held against limits in other currencies too: this one says nothing about it.
            val isMore = budget?.spentBothWays != null && row?.spentInPeriod?.compareTo(stream.amount) != 0
            if (limit == null || isMore) {
                stream
            } else {
                val over = (row.spent - limit).takeIf { it.signum() > 0 }
                // Of a limit for the year it may have been spent in other months.
                stream.copy(limit = limit, overspent = over?.min(stream.amount), overLimit = over, limitPeriod = row.limitPeriod)
            }
        }
    }
    val byCategory = categoryRows?.let { rows ->
        spentBreakdown(rows, spent, prefix = "c", namedKind = StreamKind.CATEGORY, noneKind = StreamKind.UNCATEGORIZED)
    }

    // ---- Income and its sources ----
    val breakdown = sources.incomeBySource?.let { insightsBreakdown(InsightsMode.INCOME, it, currency) }
    breakdown?.omittedCurrencies?.let { omitted += it }
    val sourceRows = when {
        breakdown == null -> null
        breakdown.currency?.sameAs(currency) == true -> breakdown.rows
        else -> {
            breakdown.currency?.takeIf { breakdown.rows.isNotEmpty() }?.let { omitted += it.label() }
            emptyList()
        }
    }
    val rowsTotal = sourceRows?.map { it.amount }?.sum() ?: BigDecimal.ZERO
    val income = maxOf(historyIncome, rowsTotal)
    val tributaries = when {
        income.signum() == 0 -> emptyList()
        sourceRows.isNullOrEmpty() -> listOf(CashFlowStream("income", StreamKind.INCOME_TOTAL, "", income))
        else -> {
            val streams = sourceRows.map { row ->
                val kind = if (row.kind == InsightRowKind.CASH) StreamKind.CASH_SOURCE else StreamKind.SOURCE
                CashFlowStream(
                    key = row.id?.let { "src:$it" } ?: "src:name:${row.name}",
                    kind = kind,
                    name = row.name,
                    amount = row.amount,
                    targetId = row.id.takeIf { kind == StreamKind.SOURCE },
                )
            }
            val remainder = (income - rowsTotal).atLeastZero()
            fold(streams, MAX_RIVER_SOURCES, remainder) { members, amount ->
                CashFlowStream("src:other", StreamKind.OTHER_SOURCE, "", amount, members = members)
            }
        }
    }

    // ---- Planned subscriptions and room left in budgets (current period only) ----
    val plannedPayments = if (phase == CashFlowPhase.CURRENT) {
        plannedPayments(sources.subscriptions.orEmpty(), currency, period, today, omitted)
    } else {
        emptyList()
    }
    val planned = plannedPayments.map { it.amount }.sum()

    val budgetsData = sources.budgets?.let { buildBudgetsData(it, currency, emptyList(), period, today, sources.spending) }
    val limitedRows = budgetsData?.limited.orEmpty().filter { it.currency.sameAs(currency) && it.limit != null }
    val overspentTotal = limitedRows.map { (it.remaining ?: BigDecimal.ZERO).negate().atLeastZero() }.sum()
    val current = phase == CashFlowPhase.CURRENT
    // Never below zero: one overspent budget takes nothing from the others here.
    val leftRows = if (current) {
        limitedRows.map { it.copy(remaining = it.leftUntil(period.end, today), limitedUntil = it.limitedUntil?.let { until -> minOf(until, period.end) }) }
    } else {
        emptyList()
    }
    val budgetsLeft = if (current) {
        val collator = nameCollator()
        leftRows
            .map { BudgetLeft(it.id, it.name, it.remaining ?: BigDecimal.ZERO) }
            .filter { it.remaining.signum() > 0 }
            .sortedWith(compareByDescending<BudgetLeft> { it.remaining }.thenComparator { a, b -> collator.compare(a.name, b.name) })
    } else {
        emptyList()
    }
    val left = budgetsLeft.map { it.remaining }.sum()
    val leftIsShare = current && limitedRows.any { it.lastsBeyond(period.end) && (it.remaining ?: BigDecimal.ZERO).signum() > 0 }
    val hasLimits = current && budgetsData?.totals?.hasLimits == true
    // Of what the river says is left, so the days and the amount a day belong to it.
    val spread = spreadLeft(leftRows, period, today, currency)
    val daysLeft = if (hasLimits) spread.daysLeft else budgetsData?.totals?.daysLeft?.takeIf { current }

    // ---- Balance ----
    val out = spent + planned + left
    val saved = (income - out).atLeastZero()
    val deficit = (out - income).atLeastZero()
    val outflows = buildList {
        if (saved.signum() > 0) add(CashFlowStream("saved", StreamKind.SAVED, "", saved))
        if (spent.signum() > 0) add(CashFlowStream("spent", StreamKind.SPENT, "", spent))
        if (planned.signum() > 0) add(CashFlowStream("planned", StreamKind.PLANNED, "", planned))
        if (left.signum() > 0) add(CashFlowStream("left", StreamKind.LEFT, "", left))
    }
    val riverSources = if (deficit.signum() > 0) {
        tributaries + CashFlowStream("deficit", StreamKind.DEFICIT, "", deficit)
    } else {
        tributaries
    }

    val incomplete = sources.incomeBySource == null ||
        sources.expensesByBudget == null ||
        sources.expensesByCategory == null ||
        sources.budgets == null ||
        (current && sources.subscriptions == null)
    return CashFlowData(
        period = period,
        phase = phase,
        currency = currency,
        income = income,
        spent = spent,
        planned = planned,
        left = left,
        saved = saved,
        deficit = deficit,
        sources = riverSources,
        outflows = outflows,
        byBudget = byBudget,
        byCategory = byCategory,
        plannedPayments = plannedPayments,
        budgetsLeft = budgetsLeft,
        leftIsShare = leftIsShare,
        hasLimits = hasLimits,
        overspentTotal = overspentTotal,
        daysLeft = daysLeft,
        perDayLeft = spread.perDay,
        omittedCurrencies = omitted.toList(),
        incomplete = incomplete,
    )
}

private fun BudgetRow.lastsBeyond(end: LocalDate): Boolean = limitedUntil?.isAfter(end) == true

/**
 * What is left of the budget for the days from [today] to [end], never below zero: all of it, or when its limits last longer
 * the part for these days, rounded down.
 */
private fun BudgetRow.leftUntil(end: LocalDate, today: LocalDate): BigDecimal {
    val left = (remaining ?: BigDecimal.ZERO).atLeastZero()
    val until = limitedUntil?.takeIf { lastsBeyond(end) } ?: return left
    return left.multiply(BigDecimal.valueOf(Period(today, end).lengthInDays))
        .divide(BigDecimal.valueOf(Period(today, until).lengthInDays), currency.decimals.coerceIn(0, 8), RoundingMode.DOWN)
}

/**
 * The first [max] [streams] and one folded stream made by [other] from the rest plus [extra]; every stream when
 * they fit ([max] + 1 or fewer), with [extra] alone as the folded stream when it is above zero.
 */
private fun fold(
    streams: List<CashFlowStream>,
    max: Int,
    extra: BigDecimal,
    other: (members: List<CashFlowStream>, amount: BigDecimal) -> CashFlowStream,
): List<CashFlowStream> {
    val fits = streams.size <= max + 1 && extra.signum() == 0 || streams.size <= max
    val named = if (fits) streams else streams.take(max)
    val rest = if (fits) emptyList() else streams.drop(max)
    val restAmount = rest.map { it.amount }.sum() + extra
    return if (restAmount.signum() > 0) named + other(rest, restAmount) else named
}

/**
 * One breakdown of the spent stream: rows with an id are budgets (categories), merged by id, largest first and folded
 * to [MAX_RIVER_CHILDREN] + "Ostatní"; rows without an id (the server's "without budget/category" total) and the part
 * of [spent] no row accounts for become one [noneKind] stream, always last. The result adds up to [spent].
 */
private fun spentBreakdown(
    rows: List<NamedAmount>,
    spent: BigDecimal,
    prefix: String,
    namedKind: StreamKind,
    noneKind: StreamKind,
    decorate: (CashFlowStream) -> CashFlowStream = { it },
): List<CashFlowStream> {
    val collator = nameCollator()
    val named = rows
        .filter { it.id != null }
        .groupBy { it.id }
        .map { (id, group) ->
            decorate(CashFlowStream("$prefix:$id", namedKind, group.first().name, group.map { it.amount }.sum(), targetId = id))
        }
        .sortedWith(compareByDescending<CashFlowStream> { it.amount }.thenComparator { a, b -> collator.compare(a.name, b.name) })
    val namedTotal = named.map { it.amount }.sum()
    val none = (spent - namedTotal).atLeastZero()
    val folded = fold(named, MAX_RIVER_CHILDREN, BigDecimal.ZERO) { members, amount ->
        CashFlowStream("$prefix:other", StreamKind.OTHER_CHILD, "", amount, members = members)
    }
    return if (none.signum() > 0) folded + CashFlowStream("$prefix:none", noneKind, "", none) else folded
}

/**
 * Active subscriptions in [currency] with payments still expected from [today] to the end of [period] (overdue ones
 * are left out), each payment counted at its expected amount rounded to the currency, earliest first. Subscriptions
 * in other currencies with expected payments go to [omitted].
 */
private fun plannedPayments(
    subscriptions: List<Subscription>,
    currency: Currency,
    period: Period,
    today: LocalDate,
    omitted: MutableSet<String>,
): List<PlannedPayment> {
    val collator = nameCollator()
    val scale = currency.decimals.coerceIn(0, 8)
    return subscriptions
        .filter { it.active }
        .mapNotNull { subscription ->
            val due = subscription.openDates(period).filter { !it.isBefore(today) }
            when {
                due.isEmpty() -> null
                !subscription.currency.sameAs(currency) -> {
                    omitted += subscription.currency.label()
                    null
                }
                else -> {
                    val each = subscription.expectedPayment().setScale(scale, RoundingMode.HALF_UP)
                    PlannedPayment(subscription.id, subscription.name, due, each.multiply(BigDecimal(due.size)))
                }
            }
        }
        .filter { it.amount.signum() > 0 }
        .sortedWith(compareBy<PlannedPayment> { it.dates.first() }.thenComparator { a, b -> collator.compare(a.name, b.name) })
}
