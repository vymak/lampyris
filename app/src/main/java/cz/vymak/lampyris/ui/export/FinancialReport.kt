package cz.vymak.lampyris.ui.export

import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/*
 * The figures of the financial overview (PDF) of a period: totals compared with the period before, income and
 * expenses over time, where the money went, budgets and account balances, optionally every transaction. Amounts are in
 * the primary currency; totals in other currencies are listed beside it. Ported from Lampyris web
 * (screens/export/reportData.ts).
 */

data class ReportFigure(
    val amount: BigDecimal,
    /** Totals in other currencies. */
    val others: List<Money>,
    /** The same figure of the period before; null when the period is not over yet or the one before is not known whole. */
    val before: BigDecimal?,
)

data class RankedAmount(
    val name: String,
    val amount: BigDecimal,
    /** 0..1 of all. */
    val share: Double,
    /** The rest summed up. */
    val isOther: Boolean = false,
)

data class ReportBudget(
    val name: String,
    val spent: BigDecimal,
    /** Null = none, or limits for another stretch of time than [spent]: their ratio would say nothing. */
    val limit: BigDecimal?,
    val currency: Currency,
)

data class ReportAccount(val account: Account, val start: BigDecimal, val end: BigDecimal)

data class ReportFlow(val date: LocalDate, val income: BigDecimal, val expenses: BigDecimal)

data class FinancialReport(
    val period: Period,
    val currency: Currency,
    val income: ReportFigure,
    val expenses: ReportFigure,
    val balance: ReportFigure,
    val netWorth: ReportFigure,
    val flow: List<ReportFlow>,
    val flowPeriod: ChartPeriod,
    /** Months in one bar (the server joins months in long periods). */
    val flowMonths: Int,
    val categories: List<RankedAmount>,
    val merchants: List<RankedAmount>,
    val budgets: List<ReportBudget>,
    val accounts: List<ReportAccount>,
    /** The charts and rankings also have converted amounts of other currencies, which the totals do not. */
    val mixed: Boolean,
    /** The day the net worth and the account balances are of. */
    val balancesAt: LocalDate,
    /** Null = not asked for. */
    val transactions: List<TransactionSplit>?,
    /** The list stops before the end of the period's transactions. */
    val truncated: Boolean,
)

private fun List<Money>.amountIn(currency: Currency): BigDecimal? = firstOrNull { it.currency.code == currency.code }?.amount

private fun Iterable<BigDecimal>.total(): BigDecimal = fold(BigDecimal.ZERO) { sum, amount -> sum + amount }

internal fun reportFigure(now: List<Money>, before: List<Money>?, currency: Currency) = ReportFigure(
    amount = now.amountIn(currency) ?: BigDecimal.ZERO,
    others = now.filter { it.currency.code != currency.code && it.amount.signum() != 0 },
    before = before?.amountIn(currency),
)

/** The largest amounts in [currency], the rest as one line named [otherName]. */
internal fun ranked(items: List<NamedAmount>, currency: Currency, otherName: String): List<RankedAmount> {
    val own = items.filter { it.currency.code == currency.code && it.amount.signum() > 0 }.sortedByDescending { it.amount }
    val total = own.map { it.amount }.total()
    if (total.signum() == 0) return emptyList()
    fun share(amount: BigDecimal) = amount.divide(total, 6, RoundingMode.HALF_UP).toDouble()
    // One single line of "other" would only hide a name.
    val shown = if (own.size <= RANKED + 1) own else own.take(RANKED)
    val lines = shown.map { RankedAmount(it.name, it.amount, share(it.amount)) }
    val rest = own.drop(shown.size).map { it.amount }.total()
    return if (rest.signum() > 0) lines + RankedAmount(otherName, rest, share(rest), isOther = true) else lines
}

/**
 * What was spent from each budget in [period], one line per currency, against its limits in that currency (added up like
 * Firefly III does). The limits are given only when they lie inside the period and leave no day of it out.
 *
 * A period that is still running is told as it stands on [today], like its balances ([FinancialReport.balancesAt]), so
 * its limits have to reach today only: the months of a year that have not begun usually have no limit yet, and nothing
 * is spent in them. (Payments entered ahead count in, as they do in the expenses.)
 */
internal fun reportBudgets(budgets: List<Budget>, primary: Currency, period: Period, today: LocalDate): List<ReportBudget> {
    val until = if (today >= period.start && today < period.end) today else period.end
    return budgets.flatMap { budget ->
        val currencies = listOf(primary) + budget.limits.map { it.currency } + budget.spent.map { it.currency }
        currencies.distinctBy { it.code }.map { currency ->
            val limits = budget.limits.filter { it.currency.code == currency.code }
            val comparable = limits.all { it.start >= period.start && it.end <= period.end } && covers(limits, period.start, until)
            ReportBudget(
                name = budget.name,
                spent = (budget.spent.amountIn(currency) ?: BigDecimal.ZERO).abs(),
                limit = if (comparable) limits.map { it.amount }.total() else null,
                currency = currency,
            )
        }
    }.filter { it.limit != null || it.spent.signum() > 0 }
}

/**
 * Whether [limits] form one stretch without gaps from [start] at least to [until]. A day in two limits counts once: two
 * limits for January do not make up for February.
 */
private fun covers(limits: List<BudgetLimit>, start: LocalDate, until: LocalDate): Boolean {
    var uncovered = start
    for (limit in limits.sortedBy { it.start }) {
        if (limit.start > uncovered) return false
        uncovered = maxOf(uncovered, limit.end.plusDays(1))
    }
    return uncovered > until
}

/** The length of one bar of the income and expenses chart. */
internal fun flowPeriodOf(period: Period): ChartPeriod = when {
    period.lengthInDays <= 16 -> ChartPeriod.DAY
    period.lengthInDays <= 100 -> ChartPeriod.WEEK
    else -> ChartPeriod.MONTH
}

/** The income/expense pair in [currency], one line per bucket. */
internal fun flowOf(series: List<ChartSeries>, currency: Currency): List<ReportFlow> {
    fun points(label: String) = series.firstOrNull { it.label == label && it.currency.code == currency.code }?.points.orEmpty()
    val spent = points("spent").associate { it.date to it.value }
    return points("earned").map { ReportFlow(it.date, it.value.abs(), (spent[it.date] ?: BigDecimal.ZERO).abs()) }
}

/** Calendar months from one bar to the next. */
internal fun monthsPerBar(flow: List<ReportFlow>): Int {
    if (flow.size < 2) return 1
    // Not the first one: the period may start inside its bucket.
    val (a, b) = if (flow.size > 2) flow[1] to flow[2] else flow[0] to flow[1]
    fun months(date: LocalDate) = date.year * 12 + date.monthValue
    return (months(b.date) - months(a.date)).coerceAtLeast(1)
}

/** Whether anything was earned or spent in [currency]. */
private fun Summary.hasMoney(currency: Currency): Boolean = (earned + spent).any { it.currency.code == currency.code && it.amount.signum() != 0 }

internal suspend fun loadReport(
    repository: FireflyRepository,
    extras: ExtrasRepository,
    period: Period,
    today: LocalDate,
    withTransactions: Boolean,
    otherName: String,
): FinancialReport = coroutineScope {
    val currency = repository.primaryCurrency()
    val previous = period.shift(-1)
    val flowPeriod = flowPeriodOf(period)
    // Balances "at the end" of a running month are today's.
    val balancesAt = maxOf(minOf(period.end, today), period.start)
    val assets = async { repository.accounts(AccountListType.ASSET) }
    val liabilities = async { repository.accounts(AccountListType.LIABILITIES) }
    val accounts = (assets.await() + liabilities.await()).filter { it.active }

    val summary = async { repository.summary(period.start, period.end) }
    // Half a month against a whole one would say nothing.
    val finished = period.end <= today
    val before = async { if (finished) repository.summary(previous.start, previous.end) else null }
    val firstMonthBefore = previous.start.plusMonths(1).minusDays(1)
    val startBefore = async { if (finished && firstMonthBefore < previous.end) repository.summary(previous.start, firstMonthBefore) else null }
    // The server counts the net worth at the last day asked for, payments entered ahead included.
    val worth = async { if (balancesAt < period.end) repository.summary(period.start, balancesAt) else null }
    val series = async { repository.incomeExpenseHistory(period.start, period.end, flowPeriod) }
    val categories = async { repository.expensesByCategory(period.start, period.end) }
    val merchants = async { extras.expensesByCounterparty(period.start, period.end) }
    val budgets = async { repository.budgets(period.start, period.end) }
    val history = async {
        if (accounts.isEmpty()) {
            emptyList()
        } else {
            repository.accountBalanceHistory(period.start.minusDays(1), balancesAt, ChartPeriod.MONTH, accounts.map { it.id })
        }
    }
    val list = async { if (withTransactions) allTransactions(repository, period) else null }

    val now = summary.await()
    // Nothing in its first month: the user started later (like countedMonths), and a part of a period is no comparison.
    val then = before.await()?.takeIf { (startBefore.await() ?: it).hasMoney(currency) }
    fun spent(summary: Summary) = summary.spent.map { it.copy(amount = it.amount.abs()) }
    val expenses = reportFigure(spent(now), then?.let(::spent), currency)
    val flow = flowOf(series.await(), currency)
    val rankedCategories = ranked(categories.await(), currency, otherName)
    val rankedMerchants = ranked(merchants.await(), currency, otherName)
    val balances = history.await().associateBy { it.id }

    FinancialReport(
        period = period,
        currency = currency,
        income = reportFigure(now.earned, then?.earned, currency),
        expenses = expenses,
        balance = reportFigure(now.balance, then?.balance, currency),
        netWorth = reportFigure((worth.await() ?: now).netWorth, null, currency),
        flow = flow,
        flowPeriod = flowPeriod,
        flowMonths = monthsPerBar(flow),
        categories = rankedCategories,
        merchants = rankedMerchants,
        budgets = reportBudgets(budgets.await(), currency, period, today),
        accounts = accounts.mapNotNull { account ->
            val points = balances[account.id]?.points.orEmpty()
            if (points.isEmpty()) null else ReportAccount(account, points.first().value, points.last().value)
        },
        mixed = listOf(flow.map { it.expenses }, rankedCategories.map { it.amount }, rankedMerchants.map { it.amount })
            .any { it.total() > expenses.amount },
        balancesAt = balancesAt,
        transactions = list.await()?.first,
        truncated = list.await()?.second == true,
    )
}

/** The splits of the period and whether some are missing. */
private suspend fun allTransactions(repository: FireflyRepository, period: Period): Pair<List<TransactionSplit>, Boolean> {
    var groups = emptyList<TransactionGroup>()
    for (page in 1..MAX_PAGES) {
        val result = repository.transactions(page, start = period.start, end = period.end)
        groups = groups.mergePage(result.items)
        if (result.items.isEmpty() || !result.hasMore) return groups.flatMap { it.splits } to false
    }
    return groups.flatMap { it.splits } to true
}

/** Lines of a ranking before the rest is summed up. */
private const val RANKED = 8

/** Pages (50 splits each) of the transaction list. */
private const val MAX_PAGES = 60
