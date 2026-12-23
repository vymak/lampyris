package cz.vymak.lampyris.ui.reserve

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.months.MonthColumn
import cz.vymak.lampyris.ui.months.averageOf
import cz.vymak.lampyris.ui.months.countedMonths
import cz.vymak.lampyris.ui.months.historyValues
import cz.vymak.lampyris.ui.months.monthsUntil
import cz.vymak.lampyris.ui.months.total
import cz.vymak.lampyris.ui.regular.RegularPayment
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
internal val Account.ownMoney: BigDecimal get() = balance - virtualBalance

/** The accounts that can be in the fund. */
internal fun reserveAccounts(accounts: List<Account>, primary: Currency): List<Account> = accounts.filter {
    it.type == AccountType.ASSET && it.active && it.includeInNetWorth && it.currency.sameAs(primary)
}

/** What was loaded. */
@Immutable
data class ReserveData(
    val currency: Currency,
    val accounts: List<Account>,
    val months: List<MonthColumn>,
    val income: List<BigDecimal>,
    val expenses: List<BigDecimal>,
    /** The regular withdrawals in [currency] per month. */
    val regular: BigDecimal,
    /** Accounts or payments in other currencies were left out. */
    val otherCurrencies: Boolean,
)

internal fun reserveData(
    accounts: List<Account>,
    history: List<ChartSeries>,
    regular: List<RegularPayment>,
    primary: Currency,
    today: LocalDate,
): ReserveData {
    val months = reserveMonths(today)
    val (own, other) = regular.filter { it.type == TransactionType.WITHDRAWAL }.partition { it.currency.sameAs(primary) }
    return ReserveData(
        currency = primary,
        accounts = reserveAccounts(accounts, primary),
        months = months,
        income = historyValues(history, "earned", months, primary),
        expenses = historyValues(history, "spent", months, primary),
        regular = own.map { it.monthlyCost }.total(),
        otherCurrencies = other.isNotEmpty() || history.any { !it.currency.sameAs(primary) } ||
            accounts.any { it.type == AccountType.ASSET && it.active && it.includeInNetWorth && !it.currency.sameAs(primary) },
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
    val fund = data.accounts.filter { it.id !in excluded }.map { it.ownMoney }.total()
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
