package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.MAX_LIMIT_PERIODS
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.LocalDate

/*
 * What budgets spent on the days of their limits when these are not the period shown: in a month those of a year or of weeks
 * across its end, in a year of monthly limits this month, the only one that counts into what is left ([notOver]).
 */

/** Reads of other days at a time; each is two requests. */
private const val LOAD_CONCURRENCY = 2

/**
 * Different days asked about: in a month automatic limits of every length take seven, a year of limits that begin, end and
 * pause in different months some more. Budgets with dates of their own could need any number; of the days beyond counts what
 * is held against the limits ([toRow], [leftToSpend]).
 */
internal const val MAX_OTHER_DAYS = MAX_LIMIT_PERIODS

/** One read of all budgets for every different one of [days], mostly none. */
private suspend fun loadSpending(repository: FireflyRepository, days: List<Period>): SpendingOnDays = coroutineScope {
    val semaphore = Semaphore(LOAD_CONCURRENCY)
    days.distinct().take(MAX_OTHER_DAYS)
        .map { async { semaphore.withPermit { it to repository.budgets(it.start, it.end).associateBy { budget -> budget.id } } } }
        .awaitAll()
        .toMap()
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
    loadSpending(repository, budgets.flatMap { it.daysOfLimitUse(month, today) })
