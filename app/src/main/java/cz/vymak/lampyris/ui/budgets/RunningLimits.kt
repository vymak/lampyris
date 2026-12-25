package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate

/*
 * What budgets spent on the days of the limits that count into what is left of them ([notOver]): in a year of monthly limits
 * the spending of this month, in a month of weekly ones that of this week.
 */

/** One request for all budgets for every different one of [days], mostly none. */
private suspend fun loadSpending(repository: FireflyRepository, days: List<Period>): SpendingOnDays = coroutineScope {
    days.distinct().map { async { it to repository.budgets(it.start, it.end).associateBy { budget -> budget.id } } }.awaitAll().toMap()
}

/** For [toRow] of [budgets], loaded for [period]. */
internal suspend fun loadRowSpending(
    repository: FireflyRepository,
    budgets: List<Budget>,
    primary: Currency,
    period: Period,
    today: LocalDate,
): SpendingOnDays = loadSpending(repository, budgets.flatMap { it.daysOfRow(primary, period, today) })

/** For [leftToSpend] of [budgets], loaded for [month]. */
internal suspend fun loadLeftSpending(repository: FireflyRepository, budgets: List<Budget>, month: Period, today: LocalDate): SpendingOnDays =
    loadSpending(repository, budgets.flatMap { it.daysOfLeftToSpend(month, today) })

/** For [leftToSpend] and [limitUse] of [budgets], loaded for [month]. */
internal suspend fun loadMonthSpending(repository: FireflyRepository, budgets: List<Budget>, month: Period, today: LocalDate): SpendingOnDays =
    loadSpending(repository, budgets.flatMap { it.daysOfLeftToSpend(month, today) + it.daysOfLimitUse(month) })
