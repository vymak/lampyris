package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate

/**
 * What [budgets] of [period] spent in their [runningDays], by id, for what is left of them ([BudgetRow.remaining]): in a
 * year of monthly limits the spending of this month, in a month of weekly ones that of this week. Those that need nothing
 * but the whole period are left out. One request for every different part of the period, mostly none.
 */
internal suspend fun loadRunning(
    repository: FireflyRepository,
    budgets: List<Budget>,
    primary: Currency,
    period: Period,
    today: LocalDate,
): Map<String, Budget> = coroutineScope {
    budgets.mapNotNull { budget -> budget.runningDays(primary, period, today)?.let { it to budget.id } }
        .groupBy({ it.first }, { it.second })
        .map { (days, ids) -> async { repository.budgets(days.start, days.end).filter { it.id in ids } } }
        .awaitAll()
        .flatten()
        .associateBy { it.id }
}
