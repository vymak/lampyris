package cz.vymak.lampyris.ui.spending

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/*
 * "Tempo výdajů": this month's cumulative spending day by day against the previous month's. Pure.
 */

/**
 * The pace of [month] up to [today]. [current] has one cumulative value per day of [month], null after [today];
 * [previous] the previous month's cumulative spending on the same day of the month (a day the shorter previous month
 * does not have keeps its last value). [spentToDate] and [previousToDate] are the values on [today]'s day.
 */
@Immutable
data class SpendingPace(
    val month: YearMonth,
    val today: LocalDate,
    val currency: Currency?,
    val current: List<BigDecimal?>,
    val previous: List<BigDecimal>,
    val spentToDate: BigDecimal,
    val previousToDate: BigDecimal,
    val previousTotal: BigDecimal,
    val omittedCurrencies: List<String> = emptyList(),
) {
    /** Positive: more spent than by the same day of the previous month. */
    val delta: BigDecimal get() = spentToDate - previousToDate

    val isEmpty: Boolean get() = spentToDate.signum() == 0 && previousTotal.signum() == 0
}

/**
 * The card's data: the pace with and without subscription payments (the chip switches between them without a new
 * request). [hasSubscriptionPayments] false: no withdrawal is linked to a subscription, the chip is not offered.
 * [complete] false: there were more withdrawals than one load reads.
 */
@Immutable
data class SpendingPaceData(
    val all: SpendingPace,
    val withoutSubscriptions: SpendingPace,
    val hasSubscriptionPayments: Boolean,
    val complete: Boolean,
)

/** The pace of [today]'s month against the previous one from the withdrawals of both months. */
internal fun spendingPaceData(
    groups: List<TransactionGroup>,
    today: LocalDate,
    primary: Currency?,
    complete: Boolean,
): SpendingPaceData {
    val hasSubscriptionPayments = groups.any { group -> group.splits.any { !it.subscriptionId.isNullOrBlank() } }
    return SpendingPaceData(
        all = spendingPace(dailyExpenses(groups, primary, excludeSubscriptions = false), today),
        withoutSubscriptions = spendingPace(dailyExpenses(groups, primary, excludeSubscriptions = true), today),
        hasSubscriptionPayments = hasSubscriptionPayments,
        complete = complete,
    )
}

/** Cumulative series of [today]'s month and the month before from [daily] (which covers both). */
internal fun spendingPace(daily: DailyExpenses, today: LocalDate): SpendingPace {
    val month = YearMonth.from(today)
    val previousMonth = month.minusMonths(1)
    val days = month.lengthOfMonth()

    val previousCumulative = cumulative(daily, previousMonth, previousMonth.lengthOfMonth())
    val previous = (1..days).map { day -> previousCumulative[minOf(day, previousCumulative.size) - 1] }

    val currentCumulative = cumulative(daily, month, days)
    val current = (1..days).map { day -> if (day > today.dayOfMonth) null else currentCumulative[day - 1] }

    return SpendingPace(
        month = month,
        today = today,
        currency = daily.currency,
        current = current,
        previous = previous,
        spentToDate = currentCumulative[today.dayOfMonth - 1],
        previousToDate = previous[today.dayOfMonth - 1],
        previousTotal = previousCumulative.last(),
        omittedCurrencies = daily.omittedCurrencies,
    )
}

private fun cumulative(daily: DailyExpenses, month: YearMonth, days: Int): List<BigDecimal> {
    var sum = BigDecimal.ZERO
    return (1..days).map { day ->
        sum += daily.on(month.atDay(day))
        sum
    }
}
