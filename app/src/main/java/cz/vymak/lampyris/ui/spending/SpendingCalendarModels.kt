package cz.vymak.lampyris.ui.spending

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.ceil

/*
 * "Kalendář výdajů": a month grid of daily expenses (weeks from Monday) with a colour scale. Pure.
 */

/**
 * One month of the calendar. [weeks] are rows of 7 days from Monday; days outside the month are null. [scaleMax] is the
 * daily amount that gets the full colour: the 90th percentile of the days with spending, so one big day (rent) does
 * not make every other day pale. [average] is per day up to [today] in the current month, per day of the month else.
 */
@Immutable
data class SpendingCalendarMonth(
    val month: YearMonth,
    val currency: Currency?,
    val weeks: List<List<LocalDate?>>,
    val byDay: Map<LocalDate, BigDecimal>,
    val groupsByDay: Map<LocalDate, List<TransactionGroup>>,
    val total: BigDecimal,
    val average: BigDecimal,
    val scaleMax: BigDecimal,
    val omittedCurrencies: List<String>,
    val complete: Boolean,
) {
    fun amountOn(day: LocalDate): BigDecimal = byDay[day] ?: BigDecimal.ZERO

    /** 0 for no spending, up to 1 at [scaleMax] and above. */
    fun intensity(day: LocalDate): Float = intensityOf(amountOn(day), scaleMax)
}

/** The calendar of [month] from its withdrawals; [today] limits the average of the current month. */
internal fun spendingCalendarMonth(
    month: YearMonth,
    withdrawals: Withdrawals,
    primary: Currency?,
    today: LocalDate,
): SpendingCalendarMonth {
    val inMonth = withdrawals.groups.filter { YearMonth.from(it.date.toLocalDate()) == month }
    val daily = dailyExpenses(inMonth, primary)
    val total = daily.byDay.values.fold(BigDecimal.ZERO) { acc, amount -> acc + amount }
    val days = when {
        month == YearMonth.from(today) -> today.dayOfMonth
        month.isAfter(YearMonth.from(today)) -> 0
        else -> month.lengthOfMonth()
    }
    val currencyCode = daily.currency?.code
    // A day's list shows the expenses that count in its total; one in another currency is listed too (it is the
    // user's expense), the total just leaves it out (omittedCurrencies).
    val groupsByDay = inMonth.groupBy { it.date.toLocalDate() }
    return SpendingCalendarMonth(
        month = month,
        currency = daily.currency,
        weeks = calendarWeeks(month),
        byDay = daily.byDay,
        groupsByDay = groupsByDay,
        total = total,
        average = if (days > 0) total.divide(BigDecimal(days), 2, RoundingMode.HALF_UP) else BigDecimal.ZERO,
        scaleMax = percentile90(daily.byDay.values.filter { it.signum() > 0 }),
        omittedCurrencies = daily.omittedCurrencies.takeIf { currencyCode != null }.orEmpty(),
        complete = withdrawals.complete,
    )
}

/** Rows of 7 days from Monday covering [month]; the days of the neighbouring months are null. */
internal fun calendarWeeks(month: YearMonth): List<List<LocalDate?>> {
    val first = month.atDay(1)
    val leading = first.dayOfWeek.value - DayOfWeek.MONDAY.value
    val cells = List(leading) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
    val padded = cells + List((7 - cells.size % 7) % 7) { null }
    return padded.chunked(7)
}

/** The nearest-rank 90th percentile of [values]; zero for none. */
internal fun percentile90(values: Collection<BigDecimal>): BigDecimal {
    if (values.isEmpty()) return BigDecimal.ZERO
    val sorted = values.sorted()
    val rank = ceil(0.9 * sorted.size).toInt().coerceIn(1, sorted.size)
    return sorted[rank - 1]
}

internal fun intensityOf(amount: BigDecimal, scaleMax: BigDecimal): Float = when {
    amount.signum() <= 0 -> 0f
    scaleMax.signum() <= 0 || amount >= scaleMax -> 1f
    else -> amount.divide(scaleMax, 4, RoundingMode.HALF_UP).toFloat().coerceIn(0f, 1f)
}
