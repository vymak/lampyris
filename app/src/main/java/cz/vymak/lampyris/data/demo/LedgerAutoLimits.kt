package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetPeriod
import java.math.BigDecimal
import java.time.LocalDate

/*
 * The limits of automatic budgets, made as a Firefly III server makes them (its job CreateAutoBudgetLimits): one is
 * stored when its period begins and is never touched again, whatever changes in the budget or in the transactions
 * afterwards. A period that has not begun has none, unless the user entered it, and one the user removed does not come
 * back. [DemoBudget.autoFrom] is the first period that has not been settled this way.
 *
 * The server works in the first night of the period. Here the periods that have begun since the app was last used are
 * settled one after the other before the first read of a day ([runDaily]), with the same result.
 */

/** First day of the period after the one [date] is in. */
internal fun BudgetPeriod.nextAfter(date: LocalDate): LocalDate = next(startOf(date))

/**
 * Stores the limits of all periods that have begun by [today] and are not settled yet. The transactions of these days
 * must be there already, rollover and adjusted limits count the spending of the period before. Returns how many there
 * are.
 */
internal fun DemoLedger.createDueLimits(today: LocalDate): Int {
    val created = budgets.toList().sumOf { createDueLimits(it, today) }
    suppressedAutoLimits.clear()
    return created
}

/**
 * Undoes what [createDueLimits] made while the phone's clock was ahead, for periods after [today]: such limits come from
 * half a period's spending and would stand for years. What the user typed (also over an automatic limit) stays.
 */
internal fun DemoLedger.takeBackFutureLimits(today: LocalDate) {
    val lost = budgetLimits.filter { it.automatic && it.start.isAfter(today) }.mapTo(HashSet()) { it.budgetId }
    budgetLimits.removeAll { it.automatic && it.start.isAfter(today) }
    budgets.replaceAll { budget ->
        val settled = budget.autoFrom ?: return@replaceAll budget
        // Entered while the clock was ahead: it has only just begun, and like any new one it has a limit at once.
        val isNew = budget.id in lost && budgetLimits.none { it.budgetId == budget.id && !it.start.isAfter(today) }
        val next = if (isNew) budget.autoPeriod.startOf(today) else budget.autoPeriod.nextAfter(today)
        if (settled.isAfter(next)) budget.copy(autoFrom = next) else budget
    }
}

/** [createDueLimits] of one budget. */
internal fun DemoLedger.createDueLimits(budget: DemoBudget, today: LocalDate): Int {
    val amount = budget.autoAmount
    val unsettled = budget.autoFrom
    if (!budget.active || budget.autoType == AutoBudgetType.NONE || amount == null || unsettled == null) return 0
    if (unsettled.isAfter(today)) return 0
    val period = budget.autoPeriod
    var start: LocalDate = unsettled

    val byDates = budgetLimits.filter { it.budgetId == budget.id }.groupByTo(HashMap()) { it.start to it.end }
    var created = 0
    while (!start.isAfter(today)) {
        val end = period.next(start).minusDays(1)
        val taken = (start to end) in byDates // in any currency
        if (!taken && suppressedLimitKey(budget.id, start, end) !in suppressedAutoLimits) {
            val limit = automaticLimit(budget, start, dueAmount(budget, amount, start, byDates))
            byDates[start to end] = mutableListOf(limit)
            created++
        }
        start = period.next(start)
    }
    budgets.replaceAll { if (it.id == budget.id) it.copy(autoFrom = start) else it }
    if (created > 0) invalidate()
    return created
}

/** The limit a new automatic [budget] gets at once, always with the plain amount. */
internal fun DemoLedger.createFirstLimit(budget: DemoBudget, today: LocalDate) {
    automaticLimit(budget, budget.autoPeriod.startOf(today), budget.autoAmount ?: return)
    invalidate()
}

private fun DemoLedger.automaticLimit(budget: DemoBudget, start: LocalDate, amount: BigDecimal): DemoBudgetLimit =
    DemoBudgetLimit(
        id = nextId(DemoLedger.KIND_BUDGET_LIMIT),
        budgetId = budget.id,
        start = start,
        end = budget.autoPeriod.next(start).minusDays(1),
        amount = amount.money(),
        currency = budget.autoCurrency,
        automatic = true,
    ).also { budgetLimits += it }

/**
 * "reset": the plain [amount]. "rollover": plus what was left of the limit of the period before. "adjusted": plus what
 * was left or minus what was overspent, but 1 instead of a negative limit. Without a limit in the period before, all give
 * the plain amount.
 */
private fun DemoLedger.dueAmount(
    budget: DemoBudget,
    amount: BigDecimal,
    start: LocalDate,
    byDates: Map<Pair<LocalDate, LocalDate>, List<DemoBudgetLimit>>,
): BigDecimal {
    if (budget.autoType == AutoBudgetType.RESET) return amount
    val previous = budget.autoPeriod.previous(start) to start.minusDays(1)
    // The server takes the first limit with these dates in whatever currency; here different ones are never added up.
    val limit = byDates[previous]?.firstOrNull { it.currency.code == budget.autoCurrency.code } ?: return amount
    val left = limit.amount - index.budgetSpent(budget.id, budget.autoCurrency, previous.first, previous.second)
    if (budget.autoType == AutoBudgetType.ROLLOVER) return amount + left.max(BigDecimal.ZERO)
    val adjusted = amount + left
    return if (adjusted.signum() < 0) BigDecimal.ONE else adjusted
}

/** A period in [DemoLedger.suppressedAutoLimits]. */
internal fun suppressedLimitKey(budgetId: String, start: LocalDate, end: LocalDate): String = "$budgetId|$start|$end"
