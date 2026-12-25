package cz.vymak.lampyris.ui.dashboard

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate

/*
 * The two loads of the dashboard that are more than one request and a mapper: the summary with the net worth of today,
 * and the trend of the same accounts the net worth is made of. The same rules as in Lampyris web (dashboardData.ts).
 */

/**
 * The summary of [today]'s month with the net worth of [today]: it is counted at the last day asked for, so the one of
 * the whole month has the payments entered ahead in it.
 */
internal suspend fun loadSummary(
    repository: FireflyRepository,
    today: LocalDate,
    primary: suspend () -> Currency?,
): SummaryData = coroutineScope {
    val month = Period.thisMonth(today)
    val now = if (today.isBefore(month.end)) async { repository.summary(today, today) } else null
    val whole = repository.summary(month.start, month.end)
    summaryData(whole.copy(netWorth = (now?.await() ?: whole).netWorth), primary())
}

/** How the net worth has moved in the last [TREND_DAYS] days: the balances of exactly the accounts that count in it. */
internal suspend fun loadTrend(
    repository: FireflyRepository,
    today: LocalDate,
    primary: suspend () -> Currency?,
): BalanceTrend? = coroutineScope {
    val liabilities = async { repository.accounts(AccountListType.LIABILITIES) }
    val ids = netWorthAccounts(repository.accounts(AccountListType.ASSET) + liabilities.await()).map { it.id }
    val series = repository.accountBalanceHistory(today.minusDays(TREND_DAYS), today, ChartPeriod.DAY, ids)
    balanceTrend(series, primary())
}
