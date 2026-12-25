package cz.vymak.lampyris.ui.dashboard

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.spentIn
import cz.vymak.lampyris.ui.budgets.notOver
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.format.nameCollator
import cz.vymak.lampyris.ui.insights.InsightsMode
import cz.vymak.lampyris.ui.insights.insightsBreakdown
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import java.util.TreeMap

/*
 * Pure functions that turn repository data into the dashboard's section models. No Android, no coroutines, so they
 * can be unit tested on the JVM.
 */

/** Number of months in the income/expense bar chart (the current month included). */
internal const val CASH_FLOW_MONTHS = 6

/** Named category slices before the rest is folded into "Ostatní". */
internal const val MAX_CATEGORY_SLICES = 5

/** Merchants shown in "Top obchodníci". */
internal const val MAX_TOP_MERCHANTS = 5

/** Budgets shown on the dashboard. */
internal const val MAX_BUDGETS = 5

/** Budgets without a limit offered "Nastavit limit" on the dashboard. */
internal const val MAX_UNLIMITED_BUDGETS = 3

/** Days ahead for "Nadcházející platby" and back for the balance sparkline. */
internal const val UPCOMING_DAYS = 30L
internal const val TREND_DAYS = 30L

/** Recent transactions shown on the dashboard. */
internal const val RECENT_TRANSACTIONS = 6

internal fun Currency.sameAs(other: Currency?): Boolean =
    other != null && (code.equals(other.code, ignoreCase = true) || (code.isBlank() && id == other.id))

/** The entry in [primary] currency, else the first entry (or null for an empty list). */
internal fun List<Money>.pickPrimary(primary: Currency?): Money? =
    firstOrNull { it.currency.sameAs(primary) } ?: firstOrNull()

/** The primary currency, or the currency of the first entry of the first non-empty list. */
private fun resolveCurrency(primary: Currency?, vararg lists: List<Money>): Currency? =
    primary ?: lists.firstNotNullOfOrNull { it.firstOrNull()?.currency }

/**
 * Summary of the current month for the hero and KPI tiles.
 *
 * Firefly III sends "left to spend" even without budget limits: it then falls back to the (negative) spent amount
 * (`no_available_budgets`, not exposed in the domain model). That case is recognised by `leftToSpend == spent <= 0`
 * and hidden, because "Zbývá utratit −5 000 Kč" would be misleading.
 */
internal fun summaryData(summary: Summary, primary: Currency?): SummaryData {
    val currency = resolveCurrency(primary, summary.netWorth, summary.earned, summary.spent)
    fun zero(): Money? = currency?.let { Money(BigDecimal.ZERO, it) }

    val netWorthPrimary = summary.netWorth.firstOrNull { it.currency.sameAs(currency) }
    val netWorthOthers = summary.netWorth
        .filter { it !== netWorthPrimary }
        .sortedBy { it.currency.code }
    val netWorth = listOfNotNull(netWorthPrimary ?: zero()) + netWorthOthers

    val spentRaw = summary.spent.pickPrimary(currency)
    val left = summary.leftToSpend.pickPrimary(currency)?.takeUnless { l ->
        val spentAmount = spentRaw?.takeIf { it.currency.sameAs(l.currency) }?.amount ?: BigDecimal.ZERO
        l.amount.signum() <= 0 && l.amount.compareTo(spentAmount) == 0
    }
    val unpaid = summary.billsUnpaid.pickPrimary(currency)
        ?.let { Money(it.amount.abs(), it.currency) }
        ?.takeIf { it.amount.signum() != 0 }

    return SummaryData(
        netWorth = netWorth,
        earned = summary.earned.pickPrimary(currency)?.let { Money(it.amount.abs(), it.currency) } ?: zero(),
        spent = spentRaw?.let { Money(it.amount.abs(), it.currency) } ?: zero(),
        leftToSpend = left,
        unpaidBills = unpaid,
    )
}

/**
 * Sums the per-account balance series (chart/account/overview, one series per account) per date. Only series in the
 * primary currency are summed (other currencies cannot be added up); without a primary-currency series the currency
 * of the first series is used. Null when there is nothing to show.
 */
internal fun balanceTrend(series: List<ChartSeries>, primary: Currency?): BalanceTrend? {
    val currency = series.firstOrNull { it.currency.sameAs(primary) }?.currency
        ?: series.firstOrNull()?.currency
        ?: return null
    val totals = TreeMap<LocalDate, BigDecimal>()
    for (s in series) {
        if (!s.currency.sameAs(currency)) continue
        for (point in s.points) {
            totals[point.date] = (totals[point.date] ?: BigDecimal.ZERO) + point.value
        }
    }
    if (totals.isEmpty()) return null
    return BalanceTrend(values = totals.values.toList(), currency = currency)
}

/** Active accounts ordered like Firefly III does: by the user's order, then by name (UI language's collation). */
internal fun dashboardAccounts(accounts: List<Account>): List<Account> {
    val collator = nameCollator()
    return accounts
        .filter { it.active }
        .sortedWith(
            compareBy<Account> { it.order ?: Int.MAX_VALUE }
                .thenComparator { a, b -> collator.compare(a.name, b.name) },
        )
}

/**
 * Income and expense of the last [CASH_FLOW_MONTHS] months ending with [currentMonth], from
 * `incomeExpenseHistory` (labels "earned" and "spent", positive values; missing months count as zero). Leading months
 * without any income or expense are left out (a ledger started in August shows no empty July bar); gaps after the
 * first month with data stay, and [currentMonth] is always kept.
 */
internal fun cashFlowData(series: List<ChartSeries>, currentMonth: YearMonth): CashFlowData? {
    val earnedSeries = series.firstOrNull { it.label.equals("earned", ignoreCase = true) } ?: series.getOrNull(0)
    val spentSeries = series.firstOrNull { it.label.equals("spent", ignoreCase = true) }
        ?: series.getOrNull(1)?.takeIf { it !== earnedSeries }
    val currency = earnedSeries?.currency ?: spentSeries?.currency ?: return null
    val window = (CASH_FLOW_MONTHS - 1 downTo 0).map { currentMonth.minusMonths(it.toLong()) }

    fun perMonth(s: ChartSeries?): List<BigDecimal> {
        val sums = HashMap<YearMonth, BigDecimal>()
        s?.points?.forEach { point ->
            val month = YearMonth.from(point.date)
            sums[month] = (sums[month] ?: BigDecimal.ZERO) + point.value.abs()
        }
        return window.map { sums[it] ?: BigDecimal.ZERO }
    }

    val earned = perMonth(earnedSeries)
    val spent = perMonth(spentSeries)
    val first = window.indices.firstOrNull { earned[it].signum() != 0 || spent[it].signum() != 0 } ?: window.lastIndex
    return CashFlowData(
        months = window.drop(first),
        earned = earned.drop(first),
        spent = spent.drop(first),
        currency = currency,
    )
}

/**
 * Category expenses in ONE currency: the primary one; only when nothing was spent in it (or it is unknown), the
 * currency of the largest entry. Amounts in other currencies are left out, never added up, and listed in
 * [CategoryBreakdown.omittedCurrencies]. Shows the [MAX_CATEGORY_SLICES] largest plus an "other" bucket for the rest;
 * a single leftover category is shown as itself instead of a one-item bucket.
 */
internal fun categoryBreakdown(items: List<NamedAmount>, primary: Currency?): CategoryBreakdown? {
    val positive = items.filter { it.amount.signum() > 0 }
    val currency = positive.firstOrNull { it.currency.sameAs(primary) }?.currency
        ?: positive.maxByOrNull { it.amount }?.currency
        ?: return null
    val inCurrency = positive
        .filter { it.currency.sameAs(currency) }
        .sortedByDescending { it.amount }
    if (inCurrency.isEmpty()) return null
    val omitted = positive
        .filterNot { it.currency.sameAs(currency) }
        .map { it.currency.code.ifBlank { it.currency.symbol } }
        .distinct()
        .sorted()
    val total = inCurrency.fold(BigDecimal.ZERO) { acc, item -> acc + item.amount }
    fun slice(item: NamedAmount) = CategorySlice(id = item.id, name = item.name, amount = item.amount)
    val slices = if (inCurrency.size <= MAX_CATEGORY_SLICES + 1) {
        inCurrency.map(::slice)
    } else {
        val top = inCurrency.take(MAX_CATEGORY_SLICES).map(::slice)
        val rest = inCurrency.drop(MAX_CATEGORY_SLICES).fold(BigDecimal.ZERO) { acc, item -> acc + item.amount }
        top + CategorySlice(id = null, name = "", amount = rest, isOther = true)
    }
    return CategoryBreakdown(slices = slices, total = total, currency = currency, omittedCurrencies = omitted)
}

/**
 * The [MAX_TOP_MERCHANTS] largest expense accounts of this month from `ExtrasRepository.expensesByCounterparty`, ranked
 * like the statistics screen does ([insightsBreakdown]): one currency (primary when anything is in it), the cash
 * account marked, shares of all merchants in that currency. Null when nothing was spent.
 */
internal fun topMerchants(items: List<NamedAmount>, primary: Currency?): TopMerchants? {
    val breakdown = insightsBreakdown(InsightsMode.MERCHANTS, items, primary)
    val currency = breakdown.currency
    if (currency == null || breakdown.rows.isEmpty()) return null
    return TopMerchants(
        rows = breakdown.rows.take(MAX_TOP_MERCHANTS),
        currency = currency,
        more = (breakdown.rows.size - MAX_TOP_MERCHANTS).coerceAtLeast(0),
        omittedCurrencies = breakdown.omittedCurrencies,
    )
}

/**
 * Active budgets with a limit this month, the most consumed first, at most [max] (the dashboard shows [MAX_BUDGETS]).
 * Per budget one currency (primary if it has a limit in it, else the first limit's); several overlapping limits are
 * added up. Spent is the limits' own spent amount when the server reported it for all of them, else the budget's spent
 * in the period. What is left is of the limits that are not over, as on the budget screens. [budgets] are loaded with
 * the spending of their limits.
 */
internal fun budgetProgress(
    budgets: List<Budget>,
    primary: Currency?,
    month: Period,
    today: LocalDate,
    max: Int = MAX_BUDGETS,
): List<BudgetProgress> = budgets
    .filter { it.active && it.limits.isNotEmpty() }
    .map { budget ->
        val currency = budget.limits.firstOrNull { it.currency.sameAs(primary) }?.currency
            ?: budget.limits.first().currency
        val limits = budget.limits.filter { it.currency.sameAs(currency) }
        fun List<BudgetLimit>.amount() = fold(BigDecimal.ZERO) { acc, l -> acc + l.amount }
        fun List<BudgetLimit>.spent() = fold(BigDecimal.ZERO) { acc, l -> acc + (l.spent ?: BigDecimal.ZERO).abs() }
        val reported = limits.all { it.spent != null }
        val spent = if (reported) limits.spent() else budget.spentIn(currency)
        val running = limits.notOver(month, today)
        BudgetProgress(
            budgetId = budget.id,
            name = budget.name,
            spent = spent,
            limit = limits.amount(),
            currency = currency,
            remaining = if (reported) running.amount() - running.spent() else limits.amount() - spent,
        )
    }
    .sortedWith(compareByDescending<BudgetProgress> { it.ratio }.thenBy { it.name })
    .take(max)

/**
 * The dashboard's budget section: [budgetProgress] for the budgets with a limit, plus up to [MAX_UNLIMITED_BUDGETS]
 * active budgets without a limit this month (the most spent first, then by name), so the user can set one there.
 */
internal fun dashboardBudgets(budgets: List<Budget>, primary: Currency?, month: Period, today: LocalDate): DashboardBudgets {
    val collator = nameCollator()
    val unlimited = budgets
        .filter { it.active && it.limits.isEmpty() }
        .map { budget ->
            val spent = budget.spent.filter { it.amount.signum() != 0 }
            val currency = spent.firstOrNull { it.currency.sameAs(primary) }?.currency ?: spent.firstOrNull()?.currency
            UnlimitedBudget(
                budgetId = budget.id,
                name = budget.name,
                spent = currency?.let { c ->
                    Money(spent.filter { it.currency.sameAs(c) }.fold(BigDecimal.ZERO) { acc, m -> acc + m.amount.abs() }, c)
                },
            )
        }
        .sortedWith(
            compareByDescending<UnlimitedBudget> { it.spent?.amount ?: BigDecimal.ZERO }
                .thenComparator { a, b -> collator.compare(a.name, b.name) },
        )
    return DashboardBudgets(
        limited = budgetProgress(budgets, primary, month, today),
        unlimited = unlimited.take(MAX_UNLIMITED_BUDGETS),
        moreUnlimited = (unlimited.size - MAX_UNLIMITED_BUDGETS).coerceAtLeast(0),
        byId = budgets.associateBy { it.id },
    )
}

/**
 * Start of the period after the one that begins on [date] for a subscription repeating every [skip] + 1
 * [frequency] units (daily, weekly, monthly, quarterly, half-year, yearly; unknown = monthly).
 */
internal fun nextPeriodStart(date: LocalDate, frequency: String, skip: Int): LocalDate {
    val step = (skip.coerceAtLeast(0) + 1).toLong()
    return when (frequency.trim().lowercase(Locale.ROOT)) {
        "daily" -> date.plusDays(step)
        "weekly" -> date.plusWeeks(step)
        "quarterly" -> date.plusMonths(3 * step)
        "half-year", "half_year", "halfyear" -> date.plusMonths(6 * step)
        "yearly" -> date.plusYears(step)
        else -> date.plusMonths(step)
    }
}

/**
 * Expected payments in [start]..[end] that are not paid yet, soonest first. A pay date counts as paid when a paid
 * date falls into its period (from the pay date up to the next expected date), as Firefly III matches them. Those up
 * to the last paid date of the period the list was loaded for are not in it at all ([Subscription.payDates]).
 */
internal fun upcomingPayments(
    subscriptions: List<Subscription>,
    start: LocalDate,
    end: LocalDate,
): List<UpcomingPayment> = subscriptions
    .filter { it.active }
    .flatMap { subscription ->
        val average = (subscription.amountMin + subscription.amountMax)
            .divide(BigDecimal(2))
            .setScale(subscription.currency.decimals.coerceIn(0, 8), RoundingMode.HALF_UP)
        subscription.payDates
            .distinct()
            .filter { !it.isBefore(start) && !it.isAfter(end) }
            .filter { payDate ->
                val periodEnd = nextPeriodStart(payDate, subscription.repeatFrequency, subscription.skip)
                subscription.paidDates.none { paid -> !paid.date.isBefore(payDate) && paid.date.isBefore(periodEnd) }
            }
            .map { payDate ->
                UpcomingPayment(
                    subscriptionId = subscription.id,
                    name = subscription.name,
                    date = payDate,
                    amount = average.abs(),
                    currency = subscription.currency,
                )
            }
    }
    .sortedWith(compareBy<UpcomingPayment> { it.date }.thenBy { it.name })
