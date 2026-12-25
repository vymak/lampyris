package cz.vymak.lampyris.ui.reserve

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.months.MonthColumn
import cz.vymak.lampyris.ui.months.averageOf
import cz.vymak.lampyris.ui.months.countedMonths
import cz.vymak.lampyris.ui.months.historyValues
import cz.vymak.lampyris.ui.months.monthsUntil
import cz.vymak.lampyris.ui.months.total
import cz.vymak.lampyris.ui.regular.RegularPayment
import cz.vymak.lampyris.ui.regular.yearlyCost
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

/*
 * "Finanční rezerva": how long the money on the accounts would last without an income. Pure; the rules and the example
 * of the tests are in docs/OUTLOOK_NOTES.md, section 3.
 */

/** Months of the savings rate. */
internal const val RESERVE_MONTHS = 12

/** The last months whose average counts as the present spending and saving. */
private const val RECENT_MONTHS = 6

internal val RESERVE_GOALS = listOf(3, 6, 12)
internal const val DEFAULT_GOAL = 6

/** The whole months before the running one, oldest first. */
internal fun reserveMonths(today: LocalDate): List<MonthColumn> =
    monthsUntil(YearMonth.from(today).minusMonths(1), RESERVE_MONTHS, today)

/** The money really on the account: a virtual balance is no savings. */
internal val Account.ownMoney: BigDecimal get() = ownBalance ?: (balance - virtualBalance)

/** The same in [primary]; null for an account in another currency nobody converts. */
internal fun Account.ownMoneyIn(primary: Currency): BigDecimal? = if (currency.sameAs(primary)) ownMoney else ownBalanceInPrimary

internal val Account.isCreditCard: Boolean get() = role.equals(CREDIT_CARD_ROLE, ignoreCase = true)

private const val CREDIT_CARD_ROLE = "ccAsset"

/** The [accounts] without any money: nothing more is paid from them. A credit card has nothing on it after every repayment. */
internal fun emptyAccounts(accounts: List<Account>): Set<String> =
    accounts.filter { !it.isCreditCard && it.ownMoney.signum() == 0 }.mapTo(HashSet()) { it.id }

/** The accounts that can be in the fund, also those whose money does not count in the primary currency. */
private fun candidates(accounts: List<Account>): List<Account> = accounts.filter { it.type == AccountType.ASSET && it.active && it.includeInNetWorth }

/** The accounts that can be in the fund: those whose money counts in [primary], as the expenses do. */
internal fun reserveAccounts(accounts: List<Account>, primary: Currency): List<Account> = candidates(accounts).filter { it.ownMoneyIn(primary) != null }

/**
 * [history] without the spending of [entries] that only made a debt larger, like the interest a loan charges: nothing left the
 * accounts, the instalment does. The server counts every withdrawal, also one from a liability. What is in another currency
 * without a converted amount is not in the history of [primary] either.
 */
internal fun withoutLiabilityCosts(history: List<ChartSeries>, entries: List<HistoryEntry>, primary: Currency): List<ChartSeries> {
    val costs = entries.filter { it.type == TransactionType.WITHDRAWAL && it.isFromLiability }
        .mapNotNull { entry -> (entry.inPrimary ?: Money(entry.amount, entry.currency)).takeIf { it.currency.sameAs(primary) }?.let { YearMonth.from(entry.date) to it.amount } }
        .groupBy({ it.first }, { it.second })
    if (costs.isEmpty()) return history
    return history.map { series ->
        if (series.label != SPENT || !series.currency.sameAs(primary)) return@map series
        series.copy(points = series.points.map { it.copy(value = (it.value - costs[YearMonth.from(it.date)].orEmpty().total()).max(BigDecimal.ZERO)) })
    }
}

private const val SPENT = "spent"

/** What was loaded. */
@Immutable
data class ReserveData(
    val currency: Currency,
    val accounts: List<Account>,
    val months: List<MonthColumn>,
    val income: List<BigDecimal>,
    val expenses: List<BigDecimal>,
    /** The regular withdrawals per month. */
    val regular: BigDecimal,
    /** Accounts or payments in other currencies were left out, because nobody converts them. */
    val otherCurrencies: Boolean,
    /** The other currencies are converted, but there is no rate yet for regular payments in these. */
    val withoutRate: List<Currency> = emptyList(),
)

/** [entries]: the transactions of these months. */
internal fun reserveData(
    accounts: List<Account>,
    history: List<ChartSeries>,
    regular: List<RegularPayment>,
    entries: List<HistoryEntry>,
    primary: Currency,
    today: LocalDate,
): ReserveData {
    val months = reserveMonths(today)
    val spending = withoutLiabilityCosts(history, entries, primary)
    val cost = yearlyCost(regular, primary, entries, accounts)
    val isConverted = accounts.any { !it.currency.sameAs(primary) && it.ownBalanceInPrimary != null } || entries.any { it.inPrimary != null }
    return ReserveData(
        currency = primary,
        accounts = reserveAccounts(accounts, primary),
        months = months,
        income = historyValues(spending, "earned", months, primary),
        expenses = historyValues(spending, SPENT, months, primary),
        regular = cost.cost.divide(BigDecimal(12), MathContext.DECIMAL64),
        otherCurrencies = (cost.omitted.isNotEmpty() && !isConverted) || history.any { !it.currency.sameAs(primary) } ||
            candidates(accounts).any { it.ownMoneyIn(primary) == null },
        withoutRate = if (isConverted) cost.omitted else emptyList(),
    )
}

/** How far the goal is. */
sealed interface GoalProgress {
    data object Reached : GoalProgress

    /** [months] null: nothing was saved lately, so it is not growing. */
    data class Missing(val amount: BigDecimal, val months: Int?) : GoalProgress
}

@Immutable
data class Reserve(
    val currency: Currency,
    val fund: BigDecimal,
    /** Average of the last whole months. */
    val expenses: BigDecimal,
    /** The regular part of [expenses]. */
    val regular: BigDecimal,
    /** Months the fund lasts, one decimal. */
    val lasts: BigDecimal,
    /** The same when only regular payments are paid; null without any. */
    val lastsRegular: BigDecimal?,
    /** Income minus expenses, the average of the last whole months. */
    val monthlySaving: BigDecimal,
    /** Share of the income saved (0.2 = a fifth) by month, null for one without income or before the first one with data. */
    val rates: List<Double?>,
    /** The same over all counted months together. */
    val rate: Double?,
    val countedMonths: Int,
) {
    val variable: BigDecimal get() = expenses - regular
}

/** The fund on the accounts not in [excluded]; null without a whole month with expenses. */
internal fun reserve(data: ReserveData, excluded: Set<String>): Reserve? {
    val counted = countedMonths(data.months, data.expenses, data.income)
    // Every month from the first one with data on counts, so the recent ones are simply the last.
    val recent = counted.mapIndexed { i, isCounted -> isCounted && i >= counted.size - RECENT_MONTHS }
    val expenses = averageOf(data.expenses, recent)?.takeIf { it.signum() > 0 } ?: return null
    val left = data.income.zip(data.expenses, BigDecimal::subtract)
    val fund = data.accounts.filter { it.id !in excluded }.mapNotNull { it.ownMoneyIn(data.currency) }.total()
    val regular = minOf(data.regular, expenses)
    return Reserve(
        currency = data.currency,
        fund = fund,
        expenses = expenses,
        regular = regular,
        lasts = monthsOf(fund, expenses),
        lastsRegular = regular.takeIf { it.signum() > 0 }?.let { monthsOf(fund, it) },
        monthlySaving = averageOf(left, recent) ?: BigDecimal.ZERO,
        rates = data.months.indices.map { i -> if (counted[i]) savingsRate(data.income[i], data.expenses[i]) else null },
        rate = savingsRate(
            data.income.filterIndexed { i, _ -> counted[i] }.total(),
            data.expenses.filterIndexed { i, _ -> counted[i] }.total(),
        ),
        countedMonths = counted.count { it },
    )
}

private fun monthsOf(fund: BigDecimal, perMonth: BigDecimal): BigDecimal =
    if (fund.signum() <= 0) BigDecimal.ZERO else fund.divide(perMonth, 1, RoundingMode.HALF_UP)

/** The share of [income] that was not spent; null without an income. */
internal fun savingsRate(income: BigDecimal, expenses: BigDecimal): Double? =
    if (income.signum() <= 0) null else (income - expenses).divide(income, MathContext.DECIMAL64).toDouble()

internal fun goalProgress(reserve: Reserve, goalMonths: Int): GoalProgress {
    val missing = reserve.expenses * BigDecimal(goalMonths) - reserve.fund
    if (missing.signum() <= 0) return GoalProgress.Reached
    val months = reserve.monthlySaving.takeIf { it.signum() > 0 }
        ?.let { missing.divide(it, 0, RoundingMode.CEILING).min(MAX_GOAL_MONTHS).toInt() }
    return GoalProgress.Missing(missing, months)
}

/** A century says enough. */
private val MAX_GOAL_MONTHS = BigDecimal(1200)

/**
 * The emergency fund without Lampyris Plus: how long it lasts and what that is calculated from. It holds neither the split
 * of the expenses nor the saving, so the free screen cannot show them by mistake.
 */
@Immutable
data class FreeReserve(
    val currency: Currency,
    val fund: BigDecimal,
    val expenses: BigDecimal,
    val lasts: BigDecimal,
    /** Even the largest goal is reached, so there is no way to it to sell. */
    val allGoalsReached: Boolean,
)

internal fun Reserve.free() = FreeReserve(currency, fund, expenses, lasts, goalProgress(this, RESERVE_GOALS.last()) == GoalProgress.Reached)
