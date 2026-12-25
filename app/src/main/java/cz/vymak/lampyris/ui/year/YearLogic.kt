package cz.vymak.lampyris.ui.year

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.matching.simplifyParty
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TransactionHistory
import cz.vymak.lampyris.ui.insights.label
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.months.Change
import cz.vymak.lampyris.ui.months.MonthColumn
import cz.vymak.lampyris.ui.months.changeOfRange
import cz.vymak.lampyris.ui.months.countedMonths
import cz.vymak.lampyris.ui.months.historyValues
import cz.vymak.lampyris.ui.months.otherCurrencies
import cz.vymak.lampyris.ui.months.tableCurrency
import cz.vymak.lampyris.ui.months.total
import cz.vymak.lampyris.ui.reserve.savingsRate
import java.math.BigDecimal
import java.math.MathContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException

/*
 * "Rok v číslech": a year put together from the server's totals and from its transactions. Pure; the rules are in
 * docs/OUTLOOK_NOTES.md, section 5.
 */

/** Rows of the top categories and merchants. */
private const val TOP_ROWS = 5

/** Fewer visits make no favourite. */
private const val MIN_VISITS = 3

/** Whole months needed to call one the dearest. */
private const val MIN_MONTHS = 3

/** The year shown first: in January and February the last one. */
internal fun firstYear(today: LocalDate): Int = if (today.monthValue <= 2) today.year - 1 else today.year

/** The days of [year] up to [today]. */
internal fun yearRange(year: Int, today: LocalDate): Period {
    val whole = Period.year(year)
    return if (whole.end.isAfter(today)) Period(whole.start, today) else whole
}

/** The same days a year earlier (29 February becomes the 28th). */
internal fun Period.yearEarlier(): Period = Period(start.minusYears(1), end.minusYears(1))

/** What the server and the history said about one year. */
@Immutable
data class YearSource(
    val range: Period,
    val primary: Currency,
    val history: List<ChartSeries>,
    val historyBefore: List<ChartSeries>,
    val categories: List<NamedAmount>,
    val categoriesBefore: List<NamedAmount>,
    val merchants: List<NamedAmount>,
    val netWorthStart: List<Money>,
    val netWorthEnd: List<Money>,
    val transactions: TransactionHistory,
    /** The month of the year before the user started in, when it was in the middle of it ([partialMonth]). */
    val partialBefore: YearMonth? = null,
) {
    /** Of every amount of the year: the primary one, or with nothing in it the one most was spent in. */
    val currency: Currency = tableCurrency(listOf(categories), history, primary)
}

@Immutable
data class YearMonthRow(val month: YearMonth, val income: BigDecimal, val expenses: BigDecimal)

@Immutable
data class LargestPayment(val groupId: String, val title: String, val amount: BigDecimal, val date: LocalDate)

@Immutable
data class DearestDay(val date: LocalDate, val amount: BigDecimal)

@Immutable
data class Favourite(val name: String, val visits: Int)

/** What only single payments tell. */
@Immutable
data class YearMoments(
    val transactions: Int,
    val largest: LargestPayment?,
    val dearestDay: DearestDay?,
    val favourite: Favourite?,
    val busiestWeekday: DayOfWeek?,
    val freeDays: Int,
    val longestFreeRun: Int,
    val perDay: BigDecimal,
    val subscriptions: BigDecimal,
    /** Codes of the currencies of payments left out of the amounts here. */
    val omitted: List<String> = emptyList(),
)

/** A category that costs more or less than a year ago. */
@Immutable
data class YearMover(val name: String, val difference: BigDecimal)

@Immutable
data class YearReview(
    val year: Int,
    val range: Period,
    val currency: Currency,
    val income: BigDecimal,
    val expenses: BigDecimal,
    /** Of the months known in both years; null: nothing is known about the year before. */
    val incomeChange: Change?,
    val expensesChange: Change?,
    /** The first month compared when the year before does not have them all, else null. */
    val comparedFrom: YearMonth?,
    val savingsRate: Double?,
    val months: List<YearMonthRow>,
    val dearestMonth: YearMonthRow?,
    val cheapestMonth: YearMonthRow?,
    val categories: List<NamedAmount>,
    val merchants: List<NamedAmount>,
    val more: YearMover?,
    val less: YearMover?,
    /** Null when there are too many transactions to load, or none. */
    val moments: YearMoments?,
    /** False when there are too many transactions to load. */
    val complete: Boolean,
    val netWorthStart: BigDecimal?,
    val netWorthEnd: BigDecimal?,
    val otherCurrencies: List<String>,
    /** The user has no transaction in any year yet (known only for an empty year). */
    val nothingYet: Boolean = false,
) {
    val saved: BigDecimal get() = income - expenses
    val isWholeYear: Boolean get() = range.isWholeYear
    val isEmpty: Boolean get() = income.signum() == 0 && expenses.signum() == 0

    /** The part of all expenses [amount] is, 0..1. */
    fun shareOf(amount: BigDecimal): Double =
        if (expenses.signum() <= 0) 0.0 else amount.divide(expenses, MathContext.DECIMAL64).toDouble()
}

/** The months of [range]; the last one of a running year is not over. */
private fun monthsOf(range: Period): List<MonthColumn> = generateSequence(YearMonth.from(range.start)) { it.plusMonths(1) }
    .takeWhile { !it.atDay(1).isAfter(range.end) }
    .map { MonthColumn(it, complete = !it.atEndOfMonth().isAfter(range.end)) }
    .toList()

/**
 * The first month with money in the year [before], when nothing before it says that the user started in it and nothing was
 * paid in its first week: compared with a whole month it would only tell how late they did.
 */
internal suspend fun partialMonth(repository: FireflyRepository, before: Period, history: List<ChartSeries>, currency: Currency): YearMonth? {
    val months = monthsOf(before)
    val spent = historyValues(history, SPENT, months, currency)
    val earned = historyValues(history, EARNED, months, currency)
    val first = months.indices.firstOrNull { spent[it].signum() > 0 || earned[it].signum() > 0 } ?: return null
    if (first == 0) return null
    val month = months[first].month
    val week = try {
        repository.transactions(page = 1, type = TransactionListType.WITHDRAWAL, start = month.atDay(1), end = month.atDay(7))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return null
    }
    return month.takeIf { week.total == 0 }
}

internal fun yearReview(source: YearSource): YearReview {
    val range = source.range
    val currency = source.currency
    val columns = monthsOf(range)
    val income = historyValues(source.history, EARNED, columns, currency)
    val expenses = historyValues(source.history, SPENT, columns, currency)
    val rows = columns.indices.map { YearMonthRow(columns[it].month, income[it], expenses[it]) }
    val counted = countedMonths(columns, expenses, income)
    val whole = rows.filterIndexed { i, _ -> counted[i] }.takeIf { it.size >= MIN_MONTHS }

    // Months of the year before that are from before the user started say nothing, nor does the one they started in the
    // middle of. Its last one always counts: it is cut on the same day as the running month.
    val columnsBefore = monthsOf(range.yearEarlier()).map { it.copy(complete = it.month != source.partialBefore) }
    val incomeBefore = historyValues(source.historyBefore, EARNED, columnsBefore, currency)
    val expensesBefore = historyValues(source.historyBefore, SPENT, columnsBefore, currency)
    val compared = countedMonths(columnsBefore, expensesBefore, incomeBefore)
    val known = true in compared
    // Categories are known for the whole range only.
    val movers = if (compared.first()) movers(source.categories, source.categoriesBefore, currency) else emptyList()
    val complete = source.transactions.covers(range)

    fun top(items: List<NamedAmount>) = items.filter { it.currency.sameAs(currency) && it.amount.signum() != 0 }
        .map { it.copy(amount = it.amount.abs()) }
        .sortedByDescending { it.amount }
        .take(TOP_ROWS)

    val moments = if (complete) yearMoments(source.transactions.entries, range, currency, expenses.total()) else null

    return YearReview(
        year = range.start.year,
        range = range,
        currency = currency,
        income = income.total(),
        expenses = expenses.total(),
        incomeChange = if (known) changeOfRange(income, incomeBefore, compared) else null,
        expensesChange = if (known) changeOfRange(expenses, expensesBefore, compared) else null,
        comparedFrom = if (known && !compared.first()) columns[compared.indexOf(true)].month else null,
        savingsRate = savingsRate(income.total(), expenses.total()),
        months = rows,
        dearestMonth = whole?.maxBy { it.expenses },
        cheapestMonth = whole?.minBy { it.expenses },
        categories = top(source.categories),
        merchants = top(source.merchants),
        more = movers.maxByOrNull { it.difference }?.takeIf { it.difference.signum() > 0 },
        less = movers.minByOrNull { it.difference }?.takeIf { it.difference.signum() < 0 },
        moments = moments,
        complete = complete,
        netWorthStart = source.netWorthStart.firstOrNull { it.currency.sameAs(currency) }?.amount,
        netWorthEnd = source.netWorthEnd.firstOrNull { it.currency.sameAs(currency) }?.amount,
        otherCurrencies = (otherCurrencies(listOf(source.categories, source.merchants), currency, source.history) + moments?.omitted.orEmpty())
            .distinct().sorted(),
    )
}

/** Whether every transaction of [range] was loaded. */
internal fun TransactionHistory.covers(range: Period): Boolean = !from.isAfter(range.start) && !until.isBefore(range.end)

/** How much more or less each category cost; expenses without a category belong to none. */
private fun movers(now: List<NamedAmount>, before: List<NamedAmount>, primary: Currency): List<YearMover> {
    fun sums(items: List<NamedAmount>) = items.filter { it.id != null && it.currency.sameAs(primary) }
        .groupBy { it.id }
        .mapValues { (_, list) -> list.first().name to list.map { it.amount.abs() }.total() }
    val current = sums(now)
    val earlier = sums(before)
    return (current.keys + earlier.keys).map { id ->
        val name = (current[id] ?: earlier.getValue(id)).first
        YearMover(name, (current[id]?.second ?: BigDecimal.ZERO) - (earlier[id]?.second ?: BigDecimal.ZERO))
    }
}

private val COUNTED_TYPES = setOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)

/**
 * The statistics of single payments in [range], in the amounts the totals of the year count; null without any. [expenses] is
 * the server's total.
 */
internal fun yearMoments(entries: List<HistoryEntry>, range: Period, primary: Currency, expenses: BigDecimal): YearMoments? {
    val all = entries.filter { it.date in range && it.type in COUNTED_TYPES }
    val first = all.minOfOrNull { it.date } ?: return null
    val withdrawals = all.filter { it.type == TransactionType.WITHDRAWAL }
        .map { entry -> entry.inPrimary?.let { entry.copy(amount = it.amount, currency = it.currency) } ?: entry }
    val own = withdrawals.filter { it.currency.sameAs(primary) }

    val largest = own.groupBy { it.groupId }
        .map { (id, splits) ->
            val split = splits.first()
            LargestPayment(id, split.partyName.orEmpty().takeIf { split.hasParty } ?: split.description, splits.map { it.amount }.total(), split.date)
        }
        .maxWithOrNull(compareBy<LargestPayment> { it.amount }.thenByDescending { it.date })
    val dearestDay = own.groupBy { it.date }
        .map { (day, list) -> DearestDay(day, list.map { it.amount }.total()) }
        .maxWithOrNull(compareBy<DearestDay> { it.amount }.thenByDescending { it.date })
    val favourite = withdrawals.filter { it.hasParty }
        .groupBy { it.partyId ?: simplifyParty(it.partyName) }
        .map { (_, list) -> Favourite(list.last().partyName.orEmpty(), list.distinctBy { it.groupId }.size) to list.map { it.amount }.total() }
        .filter { (merchant, _) -> merchant.visits >= MIN_VISITS }
        .maxWithOrNull(compareBy({ it.first.visits }, { it.second }))
        ?.first
    val busiest = withdrawals.distinctBy { it.groupId }
        .groupBy { it.date.dayOfWeek }
        .maxWithOrNull(compareBy({ it.value.size }, { -it.key.value }))
        ?.key

    val spentOn = withdrawals.mapTo(HashSet()) { it.date }
    var free = 0
    var run = 0
    var longest = 0
    var day = first
    while (!day.isAfter(range.end)) {
        run = if (day in spentOn) 0 else run + 1
        if (run > 0) free++
        longest = maxOf(longest, run)
        day = day.plusDays(1)
    }
    return YearMoments(
        transactions = all.distinctBy { it.groupId }.size,
        largest = largest,
        dearestDay = dearestDay,
        favourite = favourite,
        busiestWeekday = busiest,
        freeDays = free,
        longestFreeRun = longest,
        perDay = expenses.divide(BigDecimal(ChronoUnit.DAYS.between(first, range.end) + 1), MathContext.DECIMAL64),
        subscriptions = own.filter { it.subscriptionId != null }.map { it.amount }.total(),
        omitted = withdrawals.filterNot { it.currency.sameAs(primary) }.map { it.currency.label() }.distinct(),
    )
}

private const val EARNED = "earned"
private const val SPENT = "spent"

/** What the picture for sharing says: never an amount, an account or a merchant. */
@Immutable
data class YearCard(
    val year: Int,
    /** Percent of the income saved; null when nothing was. */
    val savedPercent: Double?,
    val transactions: Int?,
    val freeDays: Int?,
    val topCategory: String?,
    val topCategoryPercent: Double?,
    val busiestWeekday: DayOfWeek?,
) {
    val hasFigures: Boolean get() = topCategory != null || transactions != null
}

internal fun yearCard(review: YearReview): YearCard {
    // The rest without a category is none.
    val top = review.categories.firstOrNull { it.id != null }
    return YearCard(
        year = review.year,
        savedPercent = review.savingsRate?.takeIf { it > 0 }?.times(100),
        transactions = review.moments?.transactions,
        freeDays = review.moments?.freeDays,
        topCategory = top?.name,
        topCategoryPercent = top?.let { review.shareOf(it.amount) * 100 },
        busiestWeekday = review.moments?.busiestWeekday,
    )
}

/**
 * The year without Lampyris Plus: the summary and what is in the picture to share. It holds no month, category, merchant or
 * payment, so the free screen cannot show them by mistake.
 */
@Immutable
data class FreeYear(
    val year: Int,
    val range: Period,
    val currency: Currency,
    val income: BigDecimal,
    val expenses: BigDecimal,
    val incomeChange: Change?,
    val expensesChange: Change?,
    /** The first and the last month compared, when the year before does not have them all. */
    val comparedMonths: Pair<YearMonth, YearMonth>?,
    val savingsRate: Double?,
    val complete: Boolean,
    val otherCurrencies: List<String>,
    /** There are data from the year before to compare the categories with. */
    val canCompare: Boolean,
    /** Single payments of the whole year are known, so there is a largest one. */
    val hasMoments: Boolean,
    val hasNetWorth: Boolean,
    val card: YearCard,
) {
    val saved: BigDecimal get() = income - expenses
    val isWholeYear: Boolean get() = range.isWholeYear
}

internal fun YearReview.free() = FreeYear(
    year = year,
    range = range,
    currency = currency,
    income = income,
    expenses = expenses,
    incomeChange = incomeChange,
    expensesChange = expensesChange,
    comparedMonths = comparedFrom?.let { it to YearMonth.from(range.end) },
    savingsRate = savingsRate,
    complete = complete,
    otherCurrencies = otherCurrencies,
    canCompare = more != null || less != null,
    hasMoments = moments?.largest != null && moments.dearestDay != null,
    hasNetWorth = netWorthStart != null && netWorthEnd != null,
    card = yearCard(this),
)
