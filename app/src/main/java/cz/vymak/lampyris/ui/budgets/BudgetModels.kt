package cz.vymak.lampyris.ui.budgets

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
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
 * One budget as the screens show it: the limit and the spending in one currency.
 *
 * @param currency currency of the limit (the primary one when the budget has a limit in it), otherwise the currency
 *   of the spending, otherwise the primary currency.
 * @param limit sum of the budget limits in [currency] overlapping the period, prorated by days when a limit reaches
 *   outside the period; null = no limit in the period.
 * @param spent spent in [currency] in the period, positive.
 * @param otherSpent spending in other currencies, positive.
 */
@Immutable
data class BudgetRow(
    val id: String,
    val name: String,
    val active: Boolean,
    val currency: Currency,
    val limit: BigDecimal?,
    val spent: BigDecimal,
    val otherSpent: List<Money>,
    val order: Int?,
) {
    /** Limit minus spent (negative when overspent); null without a limit. */
    val remaining: BigDecimal? get() = limit?.subtract(spent)

    /** spent / limit (above 1 when overspent); 0 without a limit. */
    val fraction: Float get() = if (limit == null) 0f else fractionOf(spent, limit)

    val overspent: Boolean get() = limit != null && spent > limit
}

/** Totals of the active budgets with a limit, in the primary currency. */
@Immutable
data class BudgetTotals(
    val currency: Currency,
    /** Sum of the (prorated) limits. */
    val budgeted: BigDecimal,
    /** Spent in the budgets that have a limit. */
    val spent: BigDecimal,
    /** Spent in active budgets without a limit (shown as a note, not part of [remaining]). */
    val spentWithoutLimit: BigDecimal,
    /** Whether at least one active budget has a limit in the primary currency. */
    val hasLimits: Boolean,
    /** Days left including today when the period contains today, else null. */
    val daysLeft: Long?,
    /** [remaining] spread over [daysLeft]; null when nothing remains or the period is not the current one. */
    val perDayLeft: BigDecimal?,
) {
    val remaining: BigDecimal get() = budgeted.subtract(spent)
    val fraction: Float get() = fractionOf(spent, budgeted)
    val overspent: Boolean get() = hasLimits && spent > budgeted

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
)

/**
 * Cumulative spending per day of the period. [cumulative] has one value per date; days after today are NaN (the
 * line ends today). [complete] is false when the period had more transactions than the chart loads.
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

/** The part of [limit] that belongs to [period]: the whole amount when the limit lies inside, else prorated by days. */
internal fun proratedLimit(limit: BudgetLimit, period: Period): BigDecimal {
    val overlap = overlapDays(limit, period)
    if (overlap <= 0L) return BigDecimal.ZERO
    val limitDays = ChronoUnit.DAYS.between(limit.start, limit.end) + 1
    if (limitDays <= 0L || overlap >= limitDays) return limit.amount
    return limit.amount
        .multiply(BigDecimal.valueOf(overlap))
        .divide(BigDecimal.valueOf(limitDays), limit.currency.decimals.coerceIn(0, 8), RoundingMode.HALF_UP)
}

/** Maps a budget to the row shown on the screens (see [BudgetRow] for the currency rules). */
internal fun Budget.toRow(primary: Currency, period: Period): BudgetRow {
    val overlapping = limits.filter { overlapDays(it, period) > 0L }
    val limitCurrency = overlapping.firstOrNull { it.currency.code == primary.code }?.currency
        ?: overlapping.firstOrNull()?.currency
    val spentMoney = spent
        .filter { it.amount.signum() != 0 }
        .groupBy { it.currency.code }
        .map { (_, items) -> Money(items.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.amount.abs()) }, items.first().currency) }
    val currency = limitCurrency
        ?: spentMoney.firstOrNull { it.currency.code == primary.code }?.currency
        ?: spentMoney.firstOrNull()?.currency
        ?: primary
    val limit = limitCurrency?.let { limitCur ->
        overlapping
            .filter { it.currency.code == limitCur.code }
            .fold(BigDecimal.ZERO) { acc, l -> acc.add(proratedLimit(l, period)) }
    }
    return BudgetRow(
        id = id,
        name = name,
        active = active,
        currency = currency,
        limit = limit,
        spent = spentMoney.firstOrNull { it.currency.code == currency.code }?.amount ?: BigDecimal.ZERO,
        otherSpent = spentMoney.filter { it.currency.code != currency.code },
        order = order,
    )
}

/** Days left in [period] including [today], or null when [today] is outside the period. */
internal fun daysLeftIn(period: Period, today: LocalDate): Long? =
    if (today in period) ChronoUnit.DAYS.between(today, period.end) + 1 else null

/** [remaining] per day for [days] days, rounded down to the currency's decimals; null when nothing remains. */
internal fun perDay(remaining: BigDecimal, days: Long, currency: Currency): BigDecimal? =
    if (remaining.signum() > 0 && days > 0L) {
        remaining.divide(BigDecimal.valueOf(days), currency.decimals.coerceIn(0, 8), RoundingMode.DOWN)
    } else {
        null
    }

private fun nameComparator(): Comparator<BudgetRow> {
    val collator = nameCollator()
    return compareBy<BudgetRow> { it.order ?: Int.MAX_VALUE }.thenComparator { a, b -> collator.compare(a.name, b.name) }
}

/** Builds the overview: rows split into sections, totals in the primary currency and the donut slices. */
internal fun buildBudgetsData(
    budgets: List<Budget>,
    primary: Currency,
    expenses: List<NamedAmount>,
    period: Period,
    today: LocalDate,
): BudgetsData {
    val order = nameComparator()
    val rows = budgets.map { it.toRow(primary, period) }
    val active = rows.filter { it.active }
    val limited = active.filter { it.limit != null }.sortedWith(order)
    val unlimited = active.filter { it.limit == null }.sortedWith(order)
    val inactive = rows.filter { !it.active }.sortedWith(order)

    val limitedPrimary = limited.filter { it.currency.code == primary.code }
    val budgeted = limitedPrimary.fold(BigDecimal.ZERO) { acc, row -> acc.add(row.limit ?: BigDecimal.ZERO) }
    val spent = limitedPrimary.fold(BigDecimal.ZERO) { acc, row -> acc.add(row.spent) }
    val spentWithoutLimit = unlimited
        .filter { it.currency.code == primary.code }
        .fold(BigDecimal.ZERO) { acc, row -> acc.add(row.spent) }
    val daysLeft = daysLeftIn(period, today)
    val hasLimits = limitedPrimary.isNotEmpty()
    val totals = BudgetTotals(
        currency = primary,
        budgeted = budgeted,
        spent = spent,
        spentWithoutLimit = spentWithoutLimit,
        hasLimits = hasLimits,
        daysLeft = daysLeft,
        perDayLeft = if (hasLimits && daysLeft != null) perDay(budgeted.subtract(spent), daysLeft, primary) else null,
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
internal fun budgetStats(row: BudgetRow, period: Period, today: LocalDate, spentSoFar: BigDecimal = row.spent): BudgetStats {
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
        pace.add(row.spent.subtract(spentSoFar))
    } else {
        null
    }
    val daysLeft = daysLeftIn(period, today)
    val remaining = row.remaining
    return BudgetStats(
        elapsedDays = elapsed,
        dailyAverage = average,
        projection = projection,
        daysLeft = daysLeft,
        perDayLeft = if (remaining != null && daysLeft != null) perDay(remaining, daysLeft, row.currency) else null,
    )
}

/**
 * Cumulative withdrawals of the budget per day of [period] in [row]'s currency. Only splits of the budget count (a
 * split transaction can mix budgets); the line stops at [today].
 */
internal fun buildSpendingChart(
    groups: List<TransactionGroup>,
    budgetId: String,
    row: BudgetRow,
    period: Period,
    today: LocalDate,
    complete: Boolean,
): SpendingChart {
    val daily = HashMap<LocalDate, BigDecimal>()
    for (group in groups.distinctBy { it.id }) {
        val splits = group.splits.filter { it.budgetId == budgetId }.ifEmpty { group.splits }
        for (split in splits) {
            if (split.type != TransactionType.WITHDRAWAL || split.currency.code != row.currency.code) continue
            val day = split.date.toLocalDate()
            if (day !in period) continue
            daily[day] = (daily[day] ?: BigDecimal.ZERO).add(split.amount.abs())
        }
    }
    val lastDay = if (today.isBefore(period.end)) today else period.end
    val dates = ArrayList<LocalDate>(period.lengthInDays.toInt().coerceAtLeast(1))
    val values = ArrayList<Double>(period.lengthInDays.toInt().coerceAtLeast(1))
    var running = BigDecimal.ZERO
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
