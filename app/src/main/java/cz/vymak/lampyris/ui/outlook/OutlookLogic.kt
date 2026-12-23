package cz.vymak.lampyris.ui.outlook

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TransactionHistory
import cz.vymak.lampyris.ui.history.effect
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.regular.RegularPayment
import cz.vymak.lampyris.ui.regular.RegularPayments
import cz.vymak.lampyris.ui.regular.RegularSource
import cz.vymak.lampyris.ui.regular.regularPayments
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * "Výhled zůstatku": the balance of the coming weeks from the regular payments and the usual spending, with a range and
 * a look back at how it would have done. Pure; the rules and the examples of the tests are in docs/OUTLOOK_NOTES.md,
 * section 4.
 */

internal val OUTLOOK_HORIZONS = listOf(30, 60, 90)

/** The length without Lampyris Plus. */
internal const val FREE_HORIZON = 7

/** The outlook is checked as of this many days ago. */
private val LOOK_BACK_DAYS = listOf(30L, 60L, 90L)
private const val LOOK_BACK_HORIZON = 30

private const val DAYS_OF_WEEK = 7

/** Two months: less says nothing about what comes and goes every month. */
private const val MIN_WEEKS = 8

/** A longer silence, against the pace after it, is from before the user really started. */
private const val SILENT_DAYS = 42L

/** What moves money; an opening balance or a correction is no life on the account. */
private val MOVEMENTS = setOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)

/** A year: seasons and rare expenses belong to the average. */
private const val MAX_WEEKS = 52

/** At most this many weeks of everyday spending count of one week's one-off expenses. */
private val WEEKS_CAP = BigDecimal(4)

/** So many weeks with an income make it a frequent one. */
private const val OFTEN = 4

/** About 8 of 10 cases of a normal distribution lie within this many standard deviations. */
private const val RANGE_DEVIATIONS = 1.28

/** A payment entered ahead stands for a regular one due within this many days. */
private const val PLANNED_DAYS = 5L

private const val SAVING_ROLE = "savingAsset"

/** The accounts the outlook is for, with the money on them now. [accountId] null: the everyday accounts together. */
@Immutable
data class OutlookScope(
    val accountId: String?,
    val accountIds: Set<String>,
    val currency: Currency,
    val start: BigDecimal,
)

/** Active asset accounts, any of which can be looked at alone. */
internal fun outlookAccounts(accounts: List<Account>): List<Account> =
    accounts.filter { it.type == AccountType.ASSET && it.active }

/** The scope of one account, or of the everyday ones for null; null when there is no such account. */
internal fun outlookScope(accounts: List<Account>, accountId: String?, primary: Currency): OutlookScope? {
    val candidates = outlookAccounts(accounts)
    val chosen = if (accountId != null) {
        candidates.filter { it.id == accountId }
    } else {
        val everyday = candidates.filter { it.currency.sameAs(primary) && it.includeInNetWorth }
        everyday.filter { !it.role.equals(SAVING_ROLE, ignoreCase = true) }.ifEmpty { everyday }
    }
    if (chosen.isEmpty()) return null
    return OutlookScope(
        accountId = accountId,
        accountIds = chosen.mapTo(LinkedHashSet()) { it.id },
        currency = chosen.first().currency,
        start = chosen.fold(BigDecimal.ZERO) { sum, account -> sum + account.balance - account.virtualBalance },
    )
}

/** Everything that is not regular, as an average week. */
@Immutable
data class UsualSpending(
    /** Everyday spending: the average of the weeks, unusual ones cut to the edge of the usual range. */
    val perWeek: BigDecimal,
    /** One-off expenses, spread over the weeks they come from. */
    val oneOff: BigDecimal,
    /** Income without a rhythm (refunds, sales, invoices), spread likewise. */
    val income: BigDecimal,
    /** Sample standard deviation of the weeks, spending minus income. */
    val deviation: Double,
    /** What is so extraordinary (a car) that not even the average counts with it. */
    val leftOut: BigDecimal,
    val weeks: Int,
) {
    /** What a week takes from the balance on average. */
    val drain: BigDecimal get() = perWeek + oneOff - income
    val oneOffPerMonth: BigDecimal get() = oneOff.perMonth()
    val incomePerMonth: BigDecimal get() = income.perMonth()

    private fun BigDecimal.perMonth() = multiply(BigDecimal(365)).divide(BigDecimal(7 * 12), MathContext.DECIMAL64)
}

private fun List<BigDecimal>.average(): BigDecimal = fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(size), MathContext.DECIMAL64)

/** The edges of the usual values: 1.5 times the middle half beyond it. */
private fun List<BigDecimal>.usualRange(): Pair<BigDecimal, BigDecimal> {
    val sorted = sorted()
    val q1 = sorted.quantile(BigDecimal("0.25"))
    val q3 = sorted.quantile(BigDecimal("0.75"))
    val whisker = (q3 - q1) * BigDecimal("1.5")
    return q1 - whisker to q3 + whisker
}

/**
 * The average week from the irregular [spending] and [income] of the same weeks. A week above the usual range has a
 * one-off expense; it counts on average, up to a month of everyday spending a week, so one car does not weigh on a year.
 */
internal fun usualSpending(spending: List<BigDecimal>, income: List<BigDecimal>): UsualSpending {
    val (lower, upper) = spending.usualRange()
    val everyday = spending.map { it.max(lower).min(upper) }
    val perWeek = everyday.average()
    // Where most weeks are quiet, the weeks with an expense say what is usual.
    val spent = spending.filter { it.signum() > 0 }
    val month = when {
        perWeek.signum() > 0 -> perWeek * WEEKS_CAP
        spent.size >= OFTEN -> (spent.usualRange().second - upper.max(BigDecimal.ZERO)).max(BigDecimal.ZERO)
        else -> BigDecimal.ZERO
    }
    val extra = spending.map { (it - upper).max(BigDecimal.ZERO) }
    val oneOffs = extra.map { it.min(month) }
    // Often: what is usual among the weeks with an income. Seldom: a month of everyday spending at most.
    val earned = income.filter { it.signum() > 0 }
    val most = if (earned.size >= OFTEN) earned.usualRange().second else month
    val incomes = income.map { it.min(most) }
    val net = everyday.indices.map { everyday[it] + oneOffs[it] - incomes[it] }
    val mean = net.average()
    val squares = net.sumOf { week -> (week - mean).toDouble().let { it * it } }
    return UsualSpending(
        perWeek = perWeek,
        oneOff = oneOffs.average(),
        income = incomes.average(),
        deviation = if (net.size > 1) sqrt(squares / (net.size - 1)) else 0.0,
        leftOut = extra.zip(oneOffs, BigDecimal::subtract).fold(BigDecimal.ZERO, BigDecimal::add),
        weeks = spending.size,
    )
}

/** Linear interpolation at (n - 1) × [p] of a sorted list. */
private fun List<BigDecimal>.quantile(p: BigDecimal): BigDecimal {
    val position = BigDecimal(size - 1) * p
    val index = position.toInt()
    val low = this[index]
    val high = this[minOf(index + 1, lastIndex)]
    return low + (high - low) * (position - BigDecimal(index))
}

/** What came and went besides regular payments by week, the last one first. */
internal class IrregularWeeks(val spending: List<BigDecimal>, val income: List<BigDecimal>)

/**
 * The day the accounts are really used from: the first of [dates] (oldest first) after the last long silence. An opening
 * balance or a single payment entered for last year would otherwise spread two months of life over empty ones.
 */
internal fun activeSince(dates: List<LocalDate>, asOf: LocalDate): LocalDate {
    for (index in dates.lastIndex downTo 1) {
        val silence = ChronoUnit.DAYS.between(dates[index - 1], dates[index])
        val later = dates.size - index
        val pace = ChronoUnit.DAYS.between(dates[index], asOf).toDouble() / later
        if (silence > SILENT_DAYS && later >= 5 && silence > 4 * pace) return dates[index]
    }
    return dates.first()
}

/**
 * The irregular spending and income of [scope] in whole weeks going back from [asOf]; null when there are not [MIN_WEEKS]
 * of them since these accounts are really used ([activeSince], from [from] on).
 */
internal fun irregularWeeks(
    entries: List<HistoryEntry>,
    from: LocalDate,
    asOf: LocalDate,
    scope: OutlookScope,
    regular: RegularPayments,
): IrregularWeeks? {
    val known = entries
        .filter { it.type in MOVEMENTS && !it.date.isBefore(from) && !it.date.isAfter(asOf) }
        .map { it to it.effect(scope.accountIds, scope.currency) }
        .filter { (_, effect) -> effect.signum() != 0 }
    if (known.isEmpty()) return null
    val first = activeSince(known.map { (entry, _) -> entry.date }, asOf)
    val weeks = ((ChronoUnit.DAYS.between(first, asOf) + 1) / DAYS_OF_WEEK).toInt().coerceAtMost(MAX_WEEKS)
    if (weeks < MIN_WEEKS) return null
    val spending = MutableList(weeks) { BigDecimal.ZERO }
    val income = MutableList(weeks) { BigDecimal.ZERO }
    for ((entry, effect) in known) {
        val week = (ChronoUnit.DAYS.between(entry.date, asOf) / DAYS_OF_WEEK).toInt()
        if (week >= weeks || regular.covers(entry)) continue
        if (entry.type == TransactionType.DEPOSIT) income[week] += effect else spending[week] -= effect
    }
    return IrregularWeeks(spending, income)
}

enum class OutlookEventKind { SUBSCRIPTION, RECURRENCE, FOUND, PLANNED }

@Immutable
data class OutlookEvent(
    val date: LocalDate,
    val name: String,
    val kind: OutlookEventKind,
    /** What it does to the balance. */
    val effect: BigDecimal,
    /** It should have come already. */
    val late: Boolean = false,
    /** How much it usually differs. */
    val deviation: Double = 0.0,
)

/** The expected [balance] at the end of [date], between [low] and [high] in about 8 of 10 cases. */
@Immutable
data class OutlookDay(val date: LocalDate, val balance: BigDecimal, val low: BigDecimal, val high: BigDecimal)

/**
 * What the outlook knows about the income: a regular one; only an average, but one that matters; or hardly any, so it is a
 * guess and says so.
 */
enum class IncomeKind { REGULAR, AVERAGE, NONE }

@Immutable
data class Outlook(
    val scope: OutlookScope,
    val asOf: LocalDate,
    /** From the day after [asOf]. */
    val days: List<OutlookDay>,
    val events: List<OutlookEvent>,
    val usual: UsualSpending,
    /** Regular payments due in this time that are left out, because nobody knows which account pays them. */
    val unassigned: Int,
    /** Whether the everyday accounts have a regular income; a single account may well have none. */
    val hasRegularIncome: Boolean = true,
) {
    val currency: Currency get() = scope.currency

    /** The first day with the lowest balance. */
    val lowest: OutlookDay = days.minBy { it.balance }
    val end: OutlookDay get() = days.last()

    /** All that should come until the end, the irregular average included. */
    val income: BigDecimal get() = events.sumOf(BigDecimal.ZERO) { it.effect.max(BigDecimal.ZERO) } + usual.income.overDays()

    /** All that should go until the end, the average included; positive. */
    val spending: BigDecimal get() = events.sumOf(BigDecimal.ZERO) { it.effect.negate().max(BigDecimal.ZERO) } + (usual.perWeek + usual.oneOff).overDays()

    val incomeKind: IncomeKind
        get() = when {
            hasRegularIncome -> IncomeKind.REGULAR
            usual.income.signum() > 0 && income * BigDecimal(2) >= spending -> IncomeKind.AVERAGE
            else -> IncomeKind.NONE
        }

    private fun BigDecimal.overDays() = multiply(BigDecimal(days.size)).divide(BigDecimal(DAYS_OF_WEEK), currency.decimals, RoundingMode.HALF_UP)

    /** The first day the balance is negative. */
    val belowZero: LocalDate? = days.firstOrNull { it.balance.signum() < 0 }?.date

    /** The first day it could be, when more than usual is spent; null when it is anyway. */
    val couldDrop: LocalDate? = if (belowZero != null) null else days.firstOrNull { it.low.signum() < 0 }?.date

    /** The same with [amount] spent on [day]. */
    fun withPurchase(amount: BigDecimal, day: LocalDate): Outlook = copy(
        days = days.map {
            if (it.date.isBefore(day)) it else OutlookDay(it.date, it.balance - amount, it.low - amount, it.high - amount)
        },
    )
}

private fun <T> List<T>.sumOf(zero: BigDecimal, value: (T) -> BigDecimal): BigDecimal = fold(zero) { sum, one -> sum + value(one) }

/** The events of [scope] in the [horizon] days after [asOf], and how many regular payments have no known account. */
internal fun outlookEvents(
    entries: List<HistoryEntry>,
    asOf: LocalDate,
    horizon: Int,
    scope: OutlookScope,
    regular: List<RegularPayment>,
): Pair<List<OutlookEvent>, Int> {
    val end = asOf.plusDays(horizon.toLong())
    // Also those behind the end: a payment due just before it may have been entered for a day after it.
    val planned = entries.filter { it.date.isAfter(asOf) }
    val events = ArrayList<OutlookEvent>()
    var unassigned = 0
    for (payment in regular) {
        val dates = payment.dates.filter { due -> !due.date.isAfter(end) && planned.none { it.standsFor(payment, due.date) } }
        if (dates.isEmpty()) continue
        val effect = when {
            payment.hasOwnAccount -> payment.effect(scope.accountIds, scope.currency)
            scope.accountId == null -> payment.amountIn(scope.currency)?.negate() ?: BigDecimal.ZERO
            else -> {
                if (payment.amountIn(scope.currency) != null) unassigned++
                BigDecimal.ZERO
            }
        }
        if (effect.signum() == 0) continue
        val kind = when (payment.source) {
            RegularSource.RECURRENCE -> OutlookEventKind.RECURRENCE
            RegularSource.SUBSCRIPTION -> OutlookEventKind.SUBSCRIPTION
            RegularSource.FOUND -> OutlookEventKind.FOUND
        }
        dates.mapTo(events) { OutlookEvent(it.date, payment.name, kind, effect, it.late, payment.deviation) }
    }
    for (entry in planned) {
        val effect = entry.effect(scope.accountIds, scope.currency)
        if (entry.date.isAfter(end) || effect.signum() == 0) continue
        events += OutlookEvent(entry.date, entry.description.ifBlank { entry.partyName.orEmpty() }, OutlookEventKind.PLANNED, effect)
    }
    return events.sortedBy { it.date } to unassigned
}

/** Whether this payment, entered ahead, is the one of [payment] due on [due]. */
private fun HistoryEntry.standsFor(payment: RegularPayment, due: LocalDate): Boolean {
    if (type != payment.type || abs(ChronoUnit.DAYS.between(date, due)) > PLANNED_DAYS) return false
    if (payment.source == RegularSource.SUBSCRIPTION && subscriptionId == payment.id) return true
    if (type == TransactionType.TRANSFER) return sourceId == payment.sourceId && destinationId == payment.destinationId
    return (partyId != null && partyId == payment.partyId) || (hasParty && sameParty(partyName, payment.partyName))
}

/** Day by day from [start]: the events and an even share of what is usual. */
internal fun outlookDays(
    start: BigDecimal,
    asOf: LocalDate,
    horizon: Int,
    events: List<OutlookEvent>,
    usual: UsualSpending,
    decimals: Int,
): List<OutlookDay> {
    val byDay = events.groupBy { it.date }
    var money = start
    var variance = 0.0
    return (1..horizon).map { day ->
        val date = asOf.plusDays(day.toLong())
        for (event in byDay[date].orEmpty()) {
            money += event.effect
            variance += event.deviation * event.deviation
        }
        val spent = (usual.drain * BigDecimal(day)).divide(BigDecimal(DAYS_OF_WEEK), MathContext.DECIMAL64)
        val balance = (money - spent).setScale(decimals, RoundingMode.HALF_UP)
        // The coming weeks differ, the average itself is only known from so many of them, and so do the varying payments.
        val weeks = day / DAYS_OF_WEEK.toDouble()
        val range = BigDecimal.valueOf(RANGE_DEVIATIONS * sqrt(usual.deviation * usual.deviation * (weeks + weeks * weeks / usual.weeks) + variance))
            .setScale(decimals, RoundingMode.HALF_UP)
        OutlookDay(date, balance, balance - range, balance + range)
    }
}

/** Everything the outlook is made of; the scope and the horizon change without another load. */
@Immutable
data class OutlookSource(
    val history: TransactionHistory,
    val accounts: List<Account>,
    val subscriptions: List<Subscription>,
    val recurrences: List<Recurrence>,
    val primary: Currency,
)

/** The outlook of [scope] for [horizon] days after [asOf]; null when the history is too short. */
internal fun outlook(source: OutlookSource, scope: OutlookScope, horizon: Int, asOf: LocalDate = source.history.today): Outlook? {
    val history = source.history
    val entries = history.entries
    val regular = regularPayments(
        entries = entries,
        subscriptions = source.subscriptions,
        recurrences = source.recurrences,
        asOf = asOf,
        until = asOf.plusDays(horizon.toLong()),
        today = history.today,
    )
    val weeks = irregularWeeks(entries, history.from, asOf, scope, regular) ?: return null
    val usual = usualSpending(weeks.spending, weeks.income)
    val (events, unassigned) = outlookEvents(entries, asOf, horizon, scope, regular.payments)
    return Outlook(
        scope = scope,
        asOf = asOf,
        days = outlookDays(scope.start, asOf, horizon, events, usual, scope.currency.decimals),
        events = events,
        usual = usual,
        unassigned = unassigned,
        // A transfer from savings is no income; a deposit planned or found is one, also when it is due after the end.
        hasRegularIncome = scope.accountId != null ||
            regular.payments.any { it.type == TransactionType.DEPOSIT && it.effect(scope.accountIds, scope.currency).signum() > 0 },
    )
}

/** What an outlook made 30 days before [date] would have said, and what the balance really was. */
@Immutable
data class LookBack(val date: LocalDate, val expected: OutlookDay, val actual: BigDecimal) {
    val inRange: Boolean get() = actual >= expected.low && actual <= expected.high
}

/** The outlook as of earlier days, with only what was known then; the latest first. */
internal fun lookBack(source: OutlookSource, scope: OutlookScope): List<LookBack> {
    val today = source.history.today
    val entries = source.history.entries.filter { !it.date.isAfter(today) }

    /** The balance at the end of [day]: today's without what came later. */
    fun balanceOn(day: LocalDate): BigDecimal = entries.filter { it.date.isAfter(day) }
        .fold(scope.start) { balance, entry -> balance - entry.effect(scope.accountIds, scope.currency) }

    return LOOK_BACK_DAYS.mapNotNull { back ->
        val asOf = today.minusDays(back)
        val past = source.copy(history = source.history.copy(entries = entries.filter { !it.date.isAfter(asOf) }))
        val expected = outlook(past, scope.copy(start = balanceOn(asOf)), LOOK_BACK_HORIZON, asOf)?.end ?: return@mapNotNull null
        LookBack(expected.date, expected, balanceOn(expected.date))
    }
}
