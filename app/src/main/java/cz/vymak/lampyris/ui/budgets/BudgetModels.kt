package cz.vymak.lampyris.ui.budgets

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.spentInPart
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.format.nameCollator
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * UI models of the budget screens and the pure calculations behind them (no Android, no repository), so they can be
 * previewed and unit-tested.
 */

/** Number of named slices in a donut; the rest is folded into "Ostatní". */
internal const val MAX_DONUT_SLICES = 6

/** Upper bound of transaction pages loaded for the cumulative chart of the budget detail. */
internal const val MAX_CHART_PAGES = 20

/**
 * One budget as the screens show it: the limit and the spending in one currency. A limit that reaches beyond the period (a
 * year, a week across the end of the month) counts whole, with everything spent on its days.
 *
 * @param currency currency of the limit (the primary one when the budget has a limit in it), otherwise the currency
 *   of the spending, otherwise the primary currency.
 * @param limit sum of the whole budget limits in [currency] overlapping the period; null = no limit in the period.
 * @param spent spent in [currency] on [limitedDays], also those outside of the period, every payment once; without a limit
 *   [spentInPeriod]. Positive.
 * @param spentInPeriod spent in [currency] in the period, positive.
 * @param otherSpent spending in other currencies in the period, positive.
 * @param remaining limit minus spent (negative when overspent); null without a limit. In the current period only the
 *   limits that are not over count (see [notOver]), with what was spent on their days: nobody can spend any more what last
 *   month has left.
 * @param limitedUntil the last day with such a limit, also after the period; null without one.
 * @param limitedDays the days with any of the limits, joined, also those outside of the period; empty without a limit.
 * @param limitPeriod from the first to the last of [limitedDays], to be told when that is not the period.
 */
@Immutable
data class BudgetRow(
    val id: String,
    val name: String,
    val active: Boolean,
    val currency: Currency,
    val limit: BigDecimal?,
    val spent: BigDecimal,
    val spentInPeriod: BigDecimal,
    val otherSpent: List<Money>,
    val remaining: BigDecimal?,
    val limitedUntil: LocalDate?,
    val limitedDays: List<Period>,
    val limitPeriod: Period?,
    val order: Int?,
) {
    /** spent / limit (above 1 when more was spent); 0 without a limit. */
    val fraction: Float get() = if (limit == null) 0f else fractionOf(spent, limit)

    /** More was spent than all the limits are, whatever is left of those that are not over. */
    val overLimit: Boolean get() = limit != null && spent > limit

    /** The limits that are not over are overspent; [overLimit] says it about all of them. */
    val overspent: Boolean get() = remaining != null && remaining.signum() < 0
}

/** Totals of the active budgets with a limit, in the primary currency. */
@Immutable
data class BudgetTotals(
    val currency: Currency,
    /** Sum of the limits (see [BudgetRow]). */
    val budgeted: BigDecimal,
    /** Spent on the days of these limits. */
    val spent: BigDecimal,
    /** Sum of what is left of the budgets (see [BudgetRow]). */
    val remaining: BigDecimal,
    /** Spent in active budgets without a limit (shown as a note, not part of [remaining]). */
    val spentWithoutLimit: BigDecimal,
    /** Whether at least one active budget has a limit in the primary currency. */
    val hasLimits: Boolean,
    /** Days left with a limit including today; null outside of the current period, and when the budgets have different ones. */
    val daysLeft: Long?,
    /** What can be spent a day (see [spreadLeft]); null when nothing is left or the period is not the current one. */
    val perDayLeft: BigDecimal?,
    /** Some of the limits are for another period than the one shown ([BudgetRow.limitPeriod]). */
    val hasOtherPeriods: Boolean,
) {
    val fraction: Float get() = fractionOf(spent, budgeted)
    val overLimit: Boolean get() = hasLimits && spent > budgeted
    val overspent: Boolean get() = hasLimits && remaining.signum() < 0

    /** Everything spent in active budgets (with and without a limit). */
    val spentAll: BigDecimal get() = spent.add(spentWithoutLimit)
}

/** A slice of the "expenses by budget" donut. [isOther] marks the folded "Ostatní" slice (its [name] is empty). */
@Immutable
data class BudgetSlice(
    val id: String?,
    val name: String,
    val amount: BigDecimal,
    val isOther: Boolean = false,
)

/** Everything the budgets overview shows for one period. */
@Immutable
data class BudgetsData(
    val primary: Currency,
    val totals: BudgetTotals,
    /** Active budgets with a limit, in the user's order. */
    val limited: List<BudgetRow>,
    /** Active budgets without a limit. */
    val unlimited: List<BudgetRow>,
    val inactive: List<BudgetRow>,
    /** Expenses by budget (top [MAX_DONUT_SLICES] + "Ostatní"), largest first; empty when there were none. */
    val slices: List<BudgetSlice>,
    val slicesCurrency: Currency,
    /** The loaded budgets by id (with their limits and spending in the period), for [BudgetLimitDialog]. */
    val budgetsById: Map<String, Budget> = emptyMap(),
    /** The same on the days of limits for other periods. */
    internal val spending: SpendingOnDays = emptyMap(),
) {
    val isEmpty: Boolean get() = limited.isEmpty() && unlimited.isEmpty() && inactive.isEmpty()
    val slicesTotal: BigDecimal get() = slices.fold(BigDecimal.ZERO) { acc, slice -> acc.add(slice.amount) }
}

/** Derived numbers of the budget detail. */
@Immutable
data class BudgetStats(
    /** Days of the period up to today (0 when the period has not started, its length when it is over). */
    val elapsedDays: Long,
    /** Spent per elapsed day, without what is entered ahead; null before the period starts. */
    val dailyAverage: BigDecimal?,
    /** The pace so far over the whole period plus what is entered ahead; only for the current period after a few days. */
    val projection: BigDecimal?,
    /**
     * The projection minus the limit; null without either, and when the limits are not for exactly the period: a month says
     * nothing about a limit for the year, and those of automatic weekly budgets are only made as their week begins.
     */
    val projectionOver: BigDecimal?,
    /** To the end of the limits, or of the period without one. */
    val daysLeft: Long?,
    val perDayLeft: BigDecimal?,
)

/** The budget detail: the budget in the selected period and its derived numbers. */
@Immutable
data class BudgetDetailData(
    val row: BudgetRow,
    val stats: BudgetStats,
    /** The budget as loaded for the period (limits, spending, auto-budget), for [BudgetLimitDialog]. */
    val budget: Budget,
    /** The same on the days of limits for other periods. */
    internal val spending: SpendingOnDays = emptyMap(),
)

/**
 * How the limit is being used up over the days of the period, from what was spent on its days before; without a limit
 * the cumulative spending. [cumulative] has one value per date; days after today are NaN (the line ends today).
 * [complete] is false when the period had more transactions than the chart loads.
 */
@Immutable
data class SpendingChart(
    val dates: List<LocalDate>,
    val cumulative: List<Double>,
    val limit: Double?,
    val complete: Boolean,
)

// ---------------------------------------------------------------------------------------------------------------
// Calculations

/** spent / limit; spending against a zero limit counts as overspent (2.0). */
internal fun fractionOf(spent: BigDecimal, limit: BigDecimal): Float = when {
    limit.signum() > 0 -> spent.divide(limit, MathContext.DECIMAL64).toFloat()
    spent.signum() > 0 -> 2f
    else -> 0f
}

/** Number of days of [limit] inside [period] (0 when they do not overlap). */
internal fun overlapDays(limit: BudgetLimit, period: Period): Long {
    val from = if (limit.start.isAfter(period.start)) limit.start else period.start
    val to = if (limit.end.isBefore(period.end)) limit.end else period.end
    return if (to.isBefore(from)) 0L else ChronoUnit.DAYS.between(from, to) + 1
}

/**
 * The part of [limit] that belongs to [period]: the whole amount when the limit lies inside, else prorated by days. Only
 * planning counts by it: it shares out the income of one month. Everywhere else a limit is whole.
 */
internal fun proratedLimit(limit: BudgetLimit, period: Period): BigDecimal {
    val overlap = overlapDays(limit, period)
    if (overlap <= 0L) return BigDecimal.ZERO
    val limitDays = ChronoUnit.DAYS.between(limit.start, limit.end) + 1
    if (limitDays <= 0L || overlap >= limitDays) return limit.amount
    return limit.amount
        .multiply(BigDecimal.valueOf(overlap))
        .divide(BigDecimal.valueOf(limitDays), limit.currency.decimals.coerceIn(0, 8), RoundingMode.HALF_UP)
}

/** The limits a row of the budget for [period] counts: in the primary currency, or in that of the first one without any. */
private fun Budget.rowLimits(primary: Currency?, period: Period): List<BudgetLimit> {
    val overlapping = limits.filter { overlapDays(it, period) > 0L }
    val currency = (overlapping.firstOrNull { it.currency.code == primary?.code } ?: overlapping.firstOrNull())?.currency
    return overlapping.filter { it.currency.code == currency?.code }
}

private infix fun Period.covers(other: Period): Boolean = !start.isAfter(other.start) && !end.isBefore(other.end)

private val BudgetLimit.days: Period get() = Period(start, end)

private fun BudgetLimit.daysIn(period: Period): Period = Period(maxOf(start, period.start), minOf(end, period.end))

/**
 * Those of the limits, of one budget in one currency and all reaching into [period], that count into what is left in it: in
 * the current one the limits that are not over, and with them the ones that are but lie (as far as the period reaches)
 * inside one that is not: a week of the month is a part of its money. In any other period all of them.
 */
internal fun List<BudgetLimit>.notOver(period: Period, today: LocalDate): List<BudgetLimit> {
    if (today !in period) return this
    val running = filter { !it.end.isBefore(today) }.map { it.daysIn(period) }
    return filter { limit -> !limit.end.isBefore(today) || running.any { it covers limit.daysIn(period) } }
}

/** The days with any of the limits, joined where they follow each other: every day once. */
private fun List<BudgetLimit>.limitedDays(): List<Period> {
    val days = mutableListOf<Period>()
    for (limit in sortedBy { it.start }) {
        val last = days.lastOrNull()
        if (last != null && !limit.start.isAfter(last.end.plusDays(1))) {
            days[days.lastIndex] = Period(last.start, maxOf(last.end, limit.end))
        } else {
            days += limit.days
        }
    }
    return days
}

/** What budgets spent on other days than those they were loaded for: by the days, then by the budget. */
internal typealias SpendingOnDays = Map<Period, Map<String, Budget>>

/** The day what is left is told for, and what it needs to know besides the budgets of the period (see [loadRowSpending]). */
internal class AsOf(val today: LocalDate, val spending: SpendingOnDays = emptyMap())

/** The limits of the budget that reach into [month], by currency; none while it is inactive. */
private fun Budget.limitsOf(month: Period): Map<Currency, List<BudgetLimit>> =
    limits.filter { active && overlapDays(it, month) > 0L }.groupBy { it.currency.code }.values.associateBy { it.first().currency }

/** The days [useOf] these limits needs the spending of: first of those that count into what is left, then of all of them. */
private fun List<BudgetLimit>.daysOfUse(period: Period, today: LocalDate): List<Period> =
    notOver(period, today).limitedDays() + limitedDays()

/** The days [toRow] needs the spending of, besides that of the whole [period]; mostly none. */
internal fun Budget.daysOfRow(primary: Currency, period: Period, today: LocalDate): List<Period> =
    rowLimits(primary, period).daysOfUse(period, today).distinct() - period

/** The days [leftToSpend] needs the spending of, besides that of the whole [month]. */
internal fun Budget.daysOfLeftToSpend(month: Period, today: LocalDate): List<Period> =
    limitsOf(month).values.flatMap { it.notOver(month, today).limitedDays() }.distinct() - month

/** The days [leftToSpend] and [limitUse] need the spending of, besides that of the whole [month]. */
internal fun Budget.daysOfLimitUse(month: Period, today: LocalDate): List<Period> =
    limitsOf(month).values.flatMap { it.daysOfUse(month, today) }.distinct() - month

/**
 * What the budget, loaded for [period], spent on [days], the days of [limits]: every payment once, however many of them it
 * counts against. Of days that were not asked for it is what is held against the limits.
 */
private fun Budget.spentOnDays(period: Period, days: List<Period>, limits: List<BudgetLimit>, currency: Currency, asOf: AsOf): BigDecimal {
    val parts = days.map { if (it == period) this else asOf.spending[it]?.get(id) }
    if (null !in parts) return parts.filterNotNull().map { spentInPart(it, currency) }.sum()
    val outer = limits.filterIndexed { i, limit ->
        limits.withIndex().none { (j, other) -> j != i && other.days covers limit.days && (j < i || !(limit.days covers other.days)) }
    }
    return outer.map { it.spent ?: BigDecimal.ZERO }.sum()
}

private fun List<BigDecimal>.sum(): BigDecimal = fold(BigDecimal.ZERO, BigDecimal::add)

/**
 * The limits of a budget in one currency that reach into a period, all of them whole.
 *
 * @param spent on [days], the days of all these limits.
 * @param left of those that count ([notOver]) after the spending of their days; [until] is their last day.
 * @param limitPeriod see [BudgetRow].
 */
internal class LimitUse(
    val currency: Currency,
    val limit: BigDecimal,
    val spent: BigDecimal,
    val left: BigDecimal,
    val until: LocalDate?,
    val days: List<Period>,
    val limitPeriod: Period?,
)

/** How the [limits] of the budget, in one currency and all reaching into [period], are used. */
private fun Budget.useOf(limits: List<BudgetLimit>, period: Period, asOf: AsOf): LimitUse {
    val currency = limits.first().currency
    val counted = limits.notOver(period, asOf.today)
    val days = limits.limitedDays()
    val countedDays = counted.limitedDays()
    return LimitUse(
        currency = currency,
        limit = limits.map { it.amount }.sum(),
        spent = spentOnDays(period, days, limits, currency, asOf),
        left = counted.map { it.amount }.sum() - spentOnDays(period, countedDays, counted, currency, asOf),
        until = countedDays.lastOrNull()?.end,
        days = days,
        limitPeriod = Period(days.first().start, days.last().end).takeIf { it != period },
    )
}

/** Maps a budget to the row shown on the screens (see [BudgetRow] for the rules). */
internal fun Budget.toRow(primary: Currency, period: Period, asOf: AsOf): BudgetRow {
    val use = rowLimits(primary, period).takeIf { it.isNotEmpty() }?.let { useOf(it, period, asOf) }
    val spentMoney = spent
        .filter { it.amount.signum() != 0 }
        .groupBy { it.currency.code }
        .map { (_, items) -> Money(items.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.amount.abs()) }, items.first().currency) }
    val currency = use?.currency
        ?: spentMoney.firstOrNull { it.currency.code == primary.code }?.currency
        ?: spentMoney.firstOrNull()?.currency
        ?: primary
    val spentInPeriod = spentMoney.firstOrNull { it.currency.code == currency.code }?.amount ?: BigDecimal.ZERO
    return BudgetRow(
        id = id,
        name = name,
        active = active,
        currency = currency,
        limit = use?.limit,
        spent = use?.spent ?: spentInPeriod,
        spentInPeriod = spentInPeriod,
        otherSpent = spentMoney.filter { it.currency.code != currency.code },
        remaining = use?.left,
        limitedUntil = use?.until,
        limitedDays = use?.days.orEmpty(),
        limitPeriod = use?.limitPeriod,
        order = order,
    )
}

/**
 * "Zbývá utratit" of a [month], per currency: the whole amounts of its limits that count ([notOver]) minus what was spent
 * on their days, also outside of the month, every payment once; empty without any limit. The server's left-to-spend has the
 * limits of the view range set in its web interface (a week, a year), whatever is asked for.
 */
internal fun leftToSpend(budgets: List<Budget>, month: Period, asOf: AsOf): List<Money> =
    budgets.flatMap { budget -> budget.limitsOf(month).values.map { limits -> budget.useOf(limits, month, asOf).let { Money(it.left, it.currency) } } }
        .groupBy { it.currency.code }
        .values
        .map { left -> Money(left.map { it.amount }.sum(), left.first().currency) }

/** In the currency of the first limit [preferred] says yes to, else of the first one; null without any in the [month]. */
internal fun Budget.limitUse(month: Period, asOf: AsOf, preferred: (Currency) -> Boolean): LimitUse? {
    val byCurrency = limitsOf(month)
    val currency = byCurrency.keys.firstOrNull(preferred) ?: byCurrency.keys.firstOrNull() ?: return null
    return useOf(byCurrency.getValue(currency), month, asOf)
}

/**
 * The dates the limit sheet of the budget opens for: those of the limit shown when it is the only one and covers the whole
 * [shown] period (the 12 000 for the year seen in March), else [shown]. [primary] decides the currency as in [toRow].
 */
internal fun periodOfEditedLimit(budget: Budget, primary: Currency?, shown: Period): Period =
    budget.rowLimits(primary, shown).singleOrNull()?.days?.takeIf { it covers shown } ?: shown

/** Days left in [period] including [today], or null when [today] is outside the period. */
internal fun daysLeftIn(period: Period, today: LocalDate): Long? =
    if (today in period) ChronoUnit.DAYS.between(today, period.end) + 1 else null

/** [remaining] per day for [days] days, rounded down to the currency's decimals; null when nothing remains. */
internal fun perDay(remaining: BigDecimal, days: BigDecimal, currency: Currency): BigDecimal? =
    if (remaining.signum() > 0 && days.signum() > 0) {
        remaining.divide(days, currency.decimals.coerceIn(0, 8), RoundingMode.DOWN)
    } else {
        null
    }

/**
 * Days left with a limit of [row] including [today], also after the end of [period] (without any limit: of the period);
 * null when there are none and when the period is not the current one.
 */
private fun limitDaysLeft(row: BudgetRow, period: Period, today: LocalDate): Long? {
    if (row.limit == null || today !in period) return daysLeftIn(period, today)
    return row.limitedUntil?.takeUnless { it.isBefore(today) }?.let { daysLeftIn(Period(today, it), today) }
}

/** What is left a day, and for how many days when they are the same for all that have something left. */
internal class LeftPerDay(val daysLeft: Long?, val perDay: BigDecimal?)

/**
 * What is left of [rows] (all with a limit, in [currency]) a day. When all that have something left have the same days left,
 * it is everything left over these days. A week and a month beside each other have different ones: then each is spread over
 * its own, what is overspent over the longest, and no days are told, because the amount is for today only. It is never
 * more than what is left. With nothing left, the days are the longest of those in the period: a used-up year beside months
 * must not say that nothing comes until its end.
 */
internal fun spreadLeft(rows: List<BudgetRow>, period: Period, today: LocalDate, currency: Currency): LeftPerDay {
    val running = rows.mapNotNull { row -> limitDaysLeft(row, period, today)?.let { (row.remaining ?: BigDecimal.ZERO) to it } }
    val longest = running.maxOfOrNull { it.second } ?: return LeftPerDay(null, null)
    val left = running.map { it.first }.sum()
    if (left.signum() <= 0) {
        val inPeriod = running.map { it.second }.filter { it <= ChronoUnit.DAYS.between(today, period.end) + 1 }
        return LeftPerDay(inPeriod.maxOrNull() ?: longest, null)
    }
    running.filter { it.first.signum() > 0 }.map { it.second }.distinct().singleOrNull()
        ?.let { return LeftPerDay(it, perDay(left, BigDecimal.valueOf(it), currency)) }
    // One fraction, so that thirds of a koruna do not lose the last haléř.
    val (amount, days) = running.fold(BigDecimal.ZERO to BigDecimal.ONE) { (amount, days), (rest, own) ->
        val over = BigDecimal.valueOf(if (rest.signum() < 0) longest else own)
        amount.multiply(over).add(rest.multiply(days)) to days.multiply(over)
    }
    return LeftPerDay(null, perDay(amount, days, currency)?.min(left))
}

private fun nameComparator(): Comparator<BudgetRow> {
    val collator = nameCollator()
    return compareBy<BudgetRow> { it.order ?: Int.MAX_VALUE }.thenComparator { a, b -> collator.compare(a.name, b.name) }
}

/**
 * Builds the overview: rows split into sections, totals in the primary currency and the donut slices. [spending]: see
 * [AsOf].
 */
internal fun buildBudgetsData(
    budgets: List<Budget>,
    primary: Currency,
    expenses: List<NamedAmount>,
    period: Period,
    today: LocalDate,
    spending: SpendingOnDays = emptyMap(),
): BudgetsData {
    val order = nameComparator()
    val asOf = AsOf(today, spending)
    val rows = budgets.map { it.toRow(primary, period, asOf) }
    val active = rows.filter { it.active }
    val limited = active.filter { it.limit != null }.sortedWith(order)
    val unlimited = active.filter { it.limit == null }.sortedWith(order)
    val inactive = rows.filter { !it.active }.sortedWith(order)

    val limitedPrimary = limited.filter { it.currency.code == primary.code }
    val budgeted = limitedPrimary.fold(BigDecimal.ZERO) { acc, row -> acc.add(row.limit ?: BigDecimal.ZERO) }
    val spent = limitedPrimary.fold(BigDecimal.ZERO) { acc, row -> acc.add(row.spent) }
    val spentWithoutLimit = unlimited
        .filter { it.currency.code == primary.code }
        .fold(BigDecimal.ZERO) { acc, row -> acc.add(row.spentInPeriod) }
    val hasLimits = limitedPrimary.isNotEmpty()
    val spread = spreadLeft(limitedPrimary, period, today, primary)
    val totals = BudgetTotals(
        currency = primary,
        budgeted = budgeted,
        spent = spent,
        remaining = limitedPrimary.map { it.remaining ?: BigDecimal.ZERO }.sum(),
        spentWithoutLimit = spentWithoutLimit,
        hasLimits = hasLimits,
        daysLeft = if (hasLimits) spread.daysLeft else daysLeftIn(period, today),
        perDayLeft = spread.perDay,
        hasOtherPeriods = limitedPrimary.any { it.limitPeriod != null },
    )

    val sliceCurrency = expenses.firstOrNull { it.currency.code == primary.code }?.currency
        ?: expenses.firstOrNull()?.currency
        ?: primary
    return BudgetsData(
        primary = primary,
        totals = totals,
        limited = limited,
        unlimited = unlimited,
        inactive = inactive,
        slices = budgetSlices(expenses, sliceCurrency),
        slicesCurrency = sliceCurrency,
        budgetsById = budgets.associateBy { it.id },
        spending = spending,
    )
}

/** Expenses in [currency], largest first: all of them when they fit, else the top [MAX_DONUT_SLICES] + "Ostatní". */
internal fun budgetSlices(expenses: List<NamedAmount>, currency: Currency): List<BudgetSlice> {
    val rows = expenses
        .filter { it.currency.code == currency.code && it.amount.signum() > 0 }
        .sortedByDescending { it.amount }
    if (rows.size <= MAX_DONUT_SLICES + 1) return rows.map { BudgetSlice(it.id, it.name, it.amount) }
    val rest = rows.drop(MAX_DONUT_SLICES).fold(BigDecimal.ZERO) { acc, row -> acc.add(row.amount) }
    return rows.take(MAX_DONUT_SLICES).map { BudgetSlice(it.id, it.name, it.amount) } +
        BudgetSlice(id = null, name = "", amount = rest, isOther = true)
}

/** The part of [period] up to [today] when something may already be entered after it, else null. */
internal fun periodSoFar(period: Period, today: LocalDate): Period? =
    if (today in period && today.isBefore(period.end)) Period(period.start, today) else null

/**
 * Average, projection and days left of one budget in [period] as of [today]. [spentSoFar] is the spending up to today
 * (see [periodSoFar]): a payment entered ahead says nothing about the pace, it is only added to the projection once.
 */
internal fun budgetStats(row: BudgetRow, period: Period, today: LocalDate, spentSoFar: BigDecimal = row.spentInPeriod): BudgetStats {
    val length = period.lengthInDays
    val elapsed = when {
        today.isBefore(period.start) -> 0L
        today.isAfter(period.end) -> length
        else -> ChronoUnit.DAYS.between(period.start, today) + 1
    }
    val scale = row.currency.decimals.coerceIn(0, 8)
    val average = if (elapsed > 0L) spentSoFar.divide(BigDecimal.valueOf(elapsed), scale, RoundingMode.HALF_UP) else null
    // Extrapolating from the first day or two is mostly noise, so the projection starts on the third day.
    val projection = if (today in period && elapsed >= minOf(3L, length) && elapsed < length) {
        val pace = spentSoFar.multiply(BigDecimal.valueOf(length)).divide(BigDecimal.valueOf(elapsed), scale, RoundingMode.HALF_UP)
        pace.add(row.spentInPeriod.subtract(spentSoFar))
    } else {
        null
    }
    val daysLeft = limitDaysLeft(row, period, today)
    val remaining = row.remaining
    return BudgetStats(
        elapsedDays = elapsed,
        dailyAverage = average,
        projection = projection,
        projectionOver = if (row.limit != null && row.limitedDays == listOf(period)) projection?.subtract(row.limit) else null,
        daysLeft = daysLeft,
        perDayLeft = if (remaining != null && daysLeft != null) {
            perDay(remaining, BigDecimal.valueOf(daysLeft), row.currency)
        } else {
            null
        },
    )
}

/** The days of the limits of [row] before [period], which the chart of it begins after; null when there are none. */
internal fun limitedDaysBefore(row: BudgetRow, period: Period): Period? =
    row.limitedDays.firstOrNull()?.takeIf { it.start.isBefore(period.start) }?.let { Period(it.start, period.start.minusDays(1)) }

/**
 * Cumulative withdrawals of the budget per day of [period] in [row]'s currency: with a limit those on its days, on top of
 * [spentBefore] on [limitedDaysBefore]. Only splits of the budget count (a split transaction can mix budgets); the line
 * stops at [today]. A converted amount counts as it does in [row], which has no spending in other currencies then.
 */
internal fun buildSpendingChart(
    groups: List<TransactionGroup>,
    budgetId: String,
    row: BudgetRow,
    period: Period,
    today: LocalDate,
    complete: Boolean,
    spentBefore: BigDecimal = BigDecimal.ZERO,
): SpendingChart {
    val daily = HashMap<LocalDate, BigDecimal>()
    for (group in groups.distinctBy { it.id }) {
        val splits = group.splits.filter { it.budgetId == budgetId }.ifEmpty { group.splits }
        for (split in splits) {
            val own = Money(split.amount, split.currency)
            val money = if (split.currency.code == row.currency.code || row.otherSpent.isNotEmpty()) own else split.counted
            if (split.type != TransactionType.WITHDRAWAL || money.currency.code != row.currency.code) continue
            val day = split.date.toLocalDate()
            if (day !in period || (row.limit != null && row.limitedDays.none { day in it })) continue
            daily[day] = (daily[day] ?: BigDecimal.ZERO).add(money.amount.abs())
        }
    }
    val lastDay = if (today.isBefore(period.end)) today else period.end
    val dates = ArrayList<LocalDate>(period.lengthInDays.toInt().coerceAtLeast(1))
    val values = ArrayList<Double>(period.lengthInDays.toInt().coerceAtLeast(1))
    var running = spentBefore
    var day = period.start
    while (!day.isAfter(period.end)) {
        dates += day
        if (day.isAfter(lastDay)) {
            values += Double.NaN
        } else {
            running = running.add(daily[day] ?: BigDecimal.ZERO)
            values += running.toDouble()
        }
        day = day.plusDays(1)
    }
    return SpendingChart(dates = dates, cumulative = values, limit = row.limit?.toDouble(), complete = complete)
}
