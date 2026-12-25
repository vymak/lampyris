package cz.vymak.lampyris.ui.spending

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.mergePage
import java.math.BigDecimal
import java.time.LocalDate

/*
 * Daily expenses for the spending pace card and the spending calendar: every withdrawal of a period, summed per day in
 * one currency. Pure except for [loadWithdrawals].
 */

/** At most this many pages of 50 splits are read for one period (as the budget chart does). */
internal const val MAX_SPENDING_PAGES = 20

/** The withdrawals of a period; [complete] false when [MAX_SPENDING_PAGES] were not enough. */
internal data class Withdrawals(val groups: List<TransactionGroup>, val complete: Boolean)

/** Reads every withdrawal from [start] to [end] (inclusive), merging groups split across pages. */
internal suspend fun loadWithdrawals(repository: FireflyRepository, start: LocalDate, end: LocalDate): Withdrawals {
    var groups = emptyList<TransactionGroup>()
    var page = 1
    while (true) {
        val result = repository.transactions(page = page, type = TransactionListType.WITHDRAWAL, start = start, end = end)
        groups = groups.mergePage(result.items)
        if (!result.hasMore || result.items.isEmpty()) return Withdrawals(groups, complete = true)
        if (page >= MAX_SPENDING_PAGES) return Withdrawals(groups, complete = false)
        page++
    }
}

/**
 * Expenses per day in [currency]. Other currencies are never added up: their codes are in [omittedCurrencies]. A
 * day counts by the transaction's own date (as in the transaction list), so both always show the same days.
 */
internal data class DailyExpenses(
    val currency: Currency?,
    val byDay: Map<LocalDate, BigDecimal>,
    val omittedCurrencies: List<String> = emptyList(),
) {
    fun on(day: LocalDate): BigDecimal = byDay[day] ?: BigDecimal.ZERO

    /** Sum of the days from [from] to [to] (inclusive). */
    fun total(from: LocalDate, to: LocalDate): BigDecimal =
        byDay.entries.filter { !it.key.isBefore(from) && !it.key.isAfter(to) }
            .fold(BigDecimal.ZERO) { acc, entry -> acc + entry.value }
}

/**
 * The withdrawal splits of [groups] per day, in [primary] currency when there is any expense in it, else in the
 * currency with the most spending; converted amounts where the server converts. [excludeSubscriptions] leaves out splits
 * linked to a subscription.
 */
internal fun dailyExpenses(
    groups: List<TransactionGroup>,
    primary: Currency?,
    excludeSubscriptions: Boolean = false,
): DailyExpenses {
    val splits = groups.flatMap { group -> group.splits.map { group.date.toLocalDate() to it } }
        .filter { (_, split) -> split.type == TransactionType.WITHDRAWAL }
        .filter { (_, split) -> !excludeSubscriptions || split.subscriptionId.isNullOrBlank() }
        .map { (day, split) -> day to split.counted }
    if (splits.isEmpty()) return DailyExpenses(primary, emptyMap())
    val byCurrency = splits.groupBy { (_, money) -> money.currency.code.uppercase() }
    val code = primary?.code?.uppercase()?.takeIf { it in byCurrency }
        ?: byCurrency.maxBy { (_, list) -> list.fold(BigDecimal.ZERO) { acc, (_, s) -> acc + s.amount } }.key
    val chosen = byCurrency.getValue(code)
    val currency = primary?.takeIf { it.code.equals(code, ignoreCase = true) } ?: chosen.first().second.currency
    val byDay = chosen.groupBy({ it.first }, { it.second.amount }).mapValues { (_, amounts) ->
        amounts.fold(BigDecimal.ZERO) { acc, amount -> acc + amount.abs() }
    }
    return DailyExpenses(currency, byDay, omittedCurrencies = byCurrency.keys.filter { it != code }.sorted())
}
