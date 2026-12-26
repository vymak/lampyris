package cz.vymak.lampyris.ui.plan

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.data.demo.next
import cz.vymak.lampyris.data.demo.startOf
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.spentCountedIn
import cz.vymak.lampyris.ui.budgets.AmountInput
import cz.vymak.lampyris.ui.budgets.overlapDays
import cz.vymak.lampyris.ui.budgets.parseAmountInput
import cz.vymak.lampyris.ui.budgets.proratedLimit
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.format.formatAmountPlain
import cz.vymak.lampyris.ui.format.nameCollator
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

/*
 * Budget planning: budgets × months. The limits of the current and the coming months can be edited, filled from the
 * month before or from the average spending, and are compared with the expected income. Pure calculations, unit
 * tested; the same rules as in Lampyris web (src/screens/plan/planLogic.ts).
 */

/** Whole months before the current one: the base of both averages. */
internal const val FULL_MONTHS = 3

/** Months that can be planned after the current one. */
internal const val MONTHS_AHEAD = 12

/** What a budget did in a past (or the current) month, in the row's currency. */
@Immutable
data class PlanPast(val month: Period, val spent: BigDecimal, val limit: BigDecimal?)

/** What one budget has in one month. */
sealed interface PlanCell {
    /**
     * The limit with exactly the month's dates ([amount] null = none), which can be edited. [auto]: what the budget's
     * monthly auto-budget will set on the 1st when there is none (Firefly III keeps a limit that exists); null for the
     * running month, whose 1st is over.
     */
    data class Limit(val amount: BigDecimal?, val auto: BigDecimal?) : PlanCell

    /**
     * A limit with other dates (a quarter, a year) reaches into the month; [amount] is the month's share. A monthly
     * limit on top would count twice, so it is only shown. [auto]: a part of it is yet to be set by the auto-budget.
     */
    data class Covered(val amount: BigDecimal, val auto: Boolean = false) : PlanCell
}

@Immutable
data class PlanRow(
    val id: String,
    val name: String,
    val currency: Currency,
    /** The months of [pastMonths], oldest first; the last one is the current month. */
    val past: List<PlanPast>,
    /** Average spending of the whole past months since the first one with any spending; null when nothing was spent. */
    val average: BigDecimal?,
    /** The auto-budget works out a month from the one before, so a changed limit has an effect on the next month too. */
    val carriesOver: Boolean,
    /** Planned limits in another currency than [currency], which are not shown. */
    val otherCurrencies: Boolean,
    /** By the first day of the month. */
    val cells: Map<LocalDate, PlanCell>,
)

/** The budgets of one past month, with the spending and the limits of that month. */
class PastBudgets(val month: Period, val budgets: List<Budget>)

/** Texts typed over the stored limits, by [cellKey]. */
typealias PlanEdits = Map<String, String>

internal fun cellKey(budgetId: String, month: Period): String = "$budgetId|${month.start}"

private fun monthsFrom(today: LocalDate, offsets: IntRange): List<Period> =
    offsets.map { Period.month(YearMonth.from(today).plusMonths(it.toLong())) }

/** The whole months before today's month and the current one, oldest first. */
internal fun pastMonths(today: LocalDate): List<Period> = monthsFrom(today, -FULL_MONTHS..0)

/** The months that can be planned: the current one and the next twelve. */
internal fun plannableMonths(today: LocalDate): List<Period> = monthsFrom(today, 0..MONTHS_AHEAD)

private fun List<BigDecimal>.total(): BigDecimal = fold(BigDecimal.ZERO, BigDecimal::add)

internal fun BigDecimal?.sameAs(other: BigDecimal?): Boolean =
    if (this == null || other == null) this == other else compareTo(other) == 0

/** How often the limit of the budget is set by itself; null when it is not. */
private fun Budget.autoPeriod(ownLedger: Boolean): BudgetPeriod? {
    val type = AutoBudgetType.fromApi(autoBudgetType)
    if (type == AutoBudgetType.NONE || autoBudgetAmount == null) return null
    // In v6.7.23 the cron job fails for these before it stores a limit (Navigation::subtractPeriod does not know "half_year").
    val fails = !ownLedger && type != AutoBudgetType.RESET
    return BudgetPeriod.fromApi(autoBudgetPeriod)?.takeUnless { it == BudgetPeriod.HALF_YEAR && fails }
}

/** The dates of the limits reaching into [month] that the auto-budget is yet to set: each on its first day, so after [today]. */
private fun comingAutoLimits(budget: Budget, month: Period, today: LocalDate, ownLedger: Boolean): List<Period> {
    val period = budget.autoPeriod(ownLedger) ?: return emptyList()
    return generateSequence(period.startOf(month.start)) { period.next(it) }
        .takeWhile { !it.isAfter(month.end) }
        .filter { it.isAfter(today) }
        .map { Period(it, period.next(it).minusDays(1)) }
        .toList()
}

private fun planCell(budget: Budget, currency: Currency, month: Period, today: LocalDate, ownLedger: Boolean): PlanCell {
    val inCurrency = budget.limits.filter { it.currency.code == currency.code && overlapDays(it, month) > 0L }
    val exact = inCurrency.firstOrNull { it.start == month.start && it.end == month.end }
    val amount = budget.autoBudgetAmount?.takeIf { (budget.autoBudgetCurrencyCode ?: currency.code) == currency.code }
    val coming = if (amount == null) emptyList() else comingAutoLimits(budget, month, today, ownLedger)
    // Only a period that has a limit with the same dates, whatever its currency, gets none.
    val added = coming.filter { dates -> budget.limits.none { it.start == dates.start && it.end == dates.end } }
    if (inCurrency.any { it !== exact } || added.any { it != month }) {
        val limits = inCurrency + added.map { BudgetLimit("", budget.id, it.start, it.end, amount ?: BigDecimal.ZERO, currency, null, null) }
        return PlanCell.Covered(limits.map { proratedLimit(it, month) }.total(), auto = added.isNotEmpty())
    }
    return PlanCell.Limit(amount = exact?.amount, auto = amount.takeIf { month in coming })
}

/**
 * One currency per budget, so a new limit does not land in another one than the budget is kept in: that of its planned
 * limits, else of its newest past ones, else of the auto-budget, else of the spending; the primary one whenever it is
 * among them, and without any of them. [past]: the same budget in the past months, oldest first.
 */
private fun rowCurrency(budget: Budget, past: List<Budget>, primary: Currency): Currency {
    val spent = past.flatMap { it.spent }.filter { it.amount.signum() != 0 }.map { it.currency }
    val limited = past.map { month -> month.limits.map { it.currency } }
    val auto = (spent + limited.flatten() + primary).filter { it.code == budget.autoBudgetCurrencyCode }.take(1)
    val candidates = listOf(budget.limits.map { it.currency }) + limited.reversed() + listOf(auto, spent)
    val currencies = candidates.firstOrNull { it.isNotEmpty() } ?: return primary
    return currencies.firstOrNull { it.code == primary.code } ?: currencies.first()
}

/**
 * The active budgets in the user's order. [planned]: the budgets with every limit of [months]; [past]: the budgets of
 * each past month with the spending of that month, the last one being the current month. [ownLedger]: the limits of the
 * automatic budgets are made in the phone, not on a server.
 */
internal fun planRows(
    planned: List<Budget>,
    months: List<Period>,
    past: List<PastBudgets>,
    primary: Currency,
    today: LocalDate,
    ownLedger: Boolean = false,
): List<PlanRow> {
    // Months before anything was spent in any budget are from before the user started, not months without spending.
    val started = past
        .firstOrNull { entry -> entry.budgets.any { b -> b.spent.any { it.amount.signum() != 0 } } }?.month?.start
    val collator = nameCollator()
    return planned
        .filter { it.active }
        .sortedWith(compareBy<Budget> { it.order ?: Int.MAX_VALUE }.thenComparator { a, b -> collator.compare(a.name, b.name) })
        .map { budget ->
            val currency = rowCurrency(budget, past.mapNotNull { it.find(budget.id) }, primary)
            val history = past.map { entry ->
                entry.find(budget.id)?.let { planPast(it, currency, entry.month) } ?: PlanPast(entry.month, BigDecimal.ZERO, null)
            }
            val whole = history.filter { it.month.end.isBefore(today) && started != null && !it.month.start.isBefore(started) }
            val spent = whole.map { it.spent }.total()
            PlanRow(
                id = budget.id,
                name = budget.name,
                currency = currency,
                past = history,
                average = if (spent.signum() > 0) spent.divide(BigDecimal(whole.size), MathContext.DECIMAL64) else null,
                carriesOver = budget.autoPeriod(ownLedger) == BudgetPeriod.MONTHLY &&
                    AutoBudgetType.fromApi(budget.autoBudgetType) != AutoBudgetType.RESET,
                otherCurrencies = budget.limits.any { it.currency.code != currency.code },
                cells = months.associate { it.start to planCell(budget, currency, it, today, ownLedger) },
            )
        }
}

private fun PastBudgets.find(budgetId: String): Budget? = budgets.firstOrNull { it.id == budgetId }

/**
 * What the budget did in the [month] it was loaded for. The limit is the month's share, as in [PlanCell.Covered]. A month
 * without a limit in [currency] has all that is known to be spent in it.
 */
private fun planPast(budget: Budget, currency: Currency, month: Period): PlanPast {
    val limits = budget.limits.filter { it.currency.code == currency.code }
    val spent = if (limits.isEmpty()) budget.spentCountedIn(currency) else budget.spent.filter { it.currency.code == currency.code }
    return PlanPast(
        month = month,
        spent = spent.map { it.amount.abs() }.total(),
        limit = if (limits.isEmpty()) null else limits.map { proratedLimit(it, month) }.total(),
    )
}

/** The limit a cell ends up with: the typed one, else the stored one. [problem] says why a typed text is no limit. */
internal data class CellValue(val amount: BigDecimal?, val changed: Boolean = false, val problem: AmountInput? = null)

internal fun cellValue(row: PlanRow, month: Period, edits: PlanEdits): CellValue {
    val cell = when (val cell = row.cells[month.start]) {
        null -> return CellValue(null)
        is PlanCell.Covered -> return CellValue(cell.amount)
        is PlanCell.Limit -> cell
    }
    val text = edits[cellKey(row.id, month)] ?: return CellValue(cell.amount)
    return when (val input = parseAmountInput(text, row.currency.decimals)) {
        AmountInput.Blank -> CellValue(null, changed = cell.amount != null)
        is AmountInput.Valid -> CellValue(input.amount, changed = !cell.amount.sameAs(input.amount))
        else -> CellValue(cell.amount, changed = true, problem = input)
    }
}

/** The limit that will hold in the month: without one, what the auto-budget sets. */
internal fun expectedLimit(row: PlanRow, month: Period, edits: PlanEdits): BigDecimal? =
    cellValue(row, month, edits).amount ?: (row.cells[month.start] as? PlanCell.Limit)?.auto

@Immutable
data class PlanChange(
    val key: String,
    val budgetId: String,
    val budgetName: String,
    val month: Period,
    val currency: Currency,
    val from: BigDecimal?,
    /** null = the limit is removed. */
    val to: BigDecimal?,
    /** What the auto-budget sets instead of a removed limit. */
    val auto: BigDecimal?,
)

/** What saving writes, by month and then in the order of the rows; cells with a problem are left out. */
internal fun planChanges(rows: List<PlanRow>, months: List<Period>, edits: PlanEdits): List<PlanChange> =
    if (edits.isEmpty()) emptyList() else months.flatMap { month ->
        rows.mapNotNull { row ->
            val cell = row.cells[month.start] as? PlanCell.Limit ?: return@mapNotNull null
            val value = cellValue(row, month, edits)
            if (!value.changed || value.problem != null) return@mapNotNull null
            PlanChange(cellKey(row.id, month), row.id, row.name, month, row.currency, from = cell.amount, to = value.amount, auto = cell.auto)
        }
    }

/**
 * The changes whose limit is not what the plan shows any more: [fresh] are the budgets with their limits read right
 * before saving. Writing them would silently undo what was changed elsewhere.
 */
internal fun changedElsewhere(
    changes: List<PlanChange>,
    fresh: List<Budget>,
    today: LocalDate,
    ownLedger: Boolean = false,
): List<PlanChange> =
    changes.filter { change ->
        val budget = fresh.firstOrNull { it.id == change.budgetId && it.active }
        val cell = budget?.let { planCell(it, change.currency, change.month, today, ownLedger) } as? PlanCell.Limit
        cell == null || !cell.amount.sameAs(change.from)
    }

@Immutable
data class PlanProblem(val row: PlanRow, val month: Period, val input: AmountInput)

/** The first typed text that is no limit. */
internal fun planProblem(rows: List<PlanRow>, months: List<Period>, edits: PlanEdits): PlanProblem? {
    if (edits.isEmpty()) return null
    for (month in months) {
        for (row in rows) cellValue(row, month, edits).problem?.let { return PlanProblem(row, month, it) }
    }
    return null
}

/** The limits of a month in the primary currency; other currencies are never added up. */
internal fun plannedTotal(rows: List<PlanRow>, month: Period, edits: PlanEdits, primary: Currency): BigDecimal =
    rows.filter { it.currency.code == primary.code }.mapNotNull { expectedLimit(it, month, edits) }.total()

/** A round limit that covers [amount]: up to whole hundreds from a thousand, tens from a hundred, else to units. */
internal fun roundUpLimit(amount: BigDecimal): BigDecimal {
    val step = BigDecimal(if (amount >= BigDecimal(1000)) 100 else if (amount >= BigDecimal(100)) 10 else 1)
    return amount.divide(step, 0, RoundingMode.UP).multiply(step)
}

enum class FillSource { PREVIOUS, AVERAGE }

/**
 * New limits for [month], as amounts by cell key: those of the month before (also typed ones), or the rounded average
 * spending. A budget without either keeps what it has; so does one whose limit would stay the same. Copying leaves out
 * months the auto-budget will set: a limit there would stop it from adding what was left.
 */
internal fun fillMonth(
    rows: List<PlanRow>,
    months: List<Period>,
    edits: PlanEdits,
    month: Period,
    source: FillSource,
): Map<String, BigDecimal> {
    val index = months.indexOf(month)
    val result = LinkedHashMap<String, BigDecimal>()
    for (row in rows) {
        val cell = row.cells[month.start] as? PlanCell.Limit ?: continue
        val now = cellValue(row, month, edits)
        if (source == FillSource.PREVIOUS && cell.auto != null && now.amount == null) continue
        val amount = when {
            source == FillSource.AVERAGE -> row.average?.let(::roundUpLimit)
            index > 0 -> expectedLimit(row, months[index - 1], edits)
            else -> row.past.getOrNull(row.past.size - 2)?.limit
        }
        if (amount == null || amount.signum() <= 0 || (now.problem == null && now.amount.sameAs(amount))) continue
        result[cellKey(row.id, month)] = amount
    }
    return result
}

/** Without the texts that say what is stored already (after saving, or typed back). */
internal fun pruneEdits(rows: List<PlanRow>, months: List<Period>, edits: PlanEdits): PlanEdits {
    if (edits.isEmpty()) return edits
    val open = HashSet<String>()
    for (month in months) for (row in rows) if (cellValue(row, month, edits).changed) open += cellKey(row.id, month)
    return edits.filterKeys { it in open }
}

/**
 * Average monthly income of [months] from FireflyRepository.incomeExpenseHistory, in the primary currency and whole
 * units. Months before the first income do not count (a server in its first months); null without any income.
 */
internal fun averageIncome(history: List<ChartSeries>, months: List<Period>, primary: Currency): BigDecimal? {
    val series = history.firstOrNull { it.label == "earned" && it.currency.code == primary.code } ?: return null
    val counted = months
        .map { month -> series.points.filter { it.date in month }.map { it.value }.total() }
        .dropWhile { it.signum() <= 0 }
    if (counted.isEmpty()) return null
    return counted.total().divide(BigDecimal(counted.size), 0, RoundingMode.HALF_UP)
}

/**
 * A limit in its field. Without grouping, like every editable amount: in English "9,500" with its last digit deleted
 * would read as 9.50.
 */
internal fun limitText(amount: BigDecimal, currency: Currency): String = formatAmountPlain(amount, currency.decimals)

/** The plan once [change] is stored, before it is read again. */
internal fun List<PlanRow>.withStored(change: PlanChange): List<PlanRow> = map { row ->
    val cell = row.cells[change.month.start]
    if (row.id == change.budgetId && cell is PlanCell.Limit) {
        row.copy(cells = row.cells + (change.month.start to cell.copy(amount = change.to)))
    } else {
        row
    }
}
