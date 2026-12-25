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
import cz.vymak.lampyris.ui.history.amountIn
import cz.vymak.lampyris.ui.history.effect
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.regular.Fit
import cz.vymak.lampyris.ui.regular.Kept
import cz.vymak.lampyris.ui.regular.LinkedParts
import cz.vymak.lampyris.ui.regular.RegularPayment
import cz.vymak.lampyris.ui.regular.RegularPayments
import cz.vymak.lampyris.ui.regular.RegularSource
import cz.vymak.lampyris.ui.regular.UNKNOWN_PRICE
import cz.vymak.lampyris.ui.regular.asPayments
import cz.vymak.lampyris.ui.regular.fitOf
import cz.vymak.lampyris.ui.regular.linkedTo
import cz.vymak.lampyris.ui.regular.pair
import cz.vymak.lampyris.ui.regular.priceDistance
import cz.vymak.lampyris.ui.regular.regularPayments
import cz.vymak.lampyris.ui.regular.samePrice
import cz.vymak.lampyris.ui.regular.stepDays
import cz.vymak.lampyris.ui.regular.textKey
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

/** A payment entered ahead is the regular one up to so many times more or less, also when it is called otherwise. */
private val SAME_NAME_STEP = BigDecimal(2)
private val OTHER_NAME_STEP = BigDecimal("1.35")

/** Due dates this many days behind the end are looked at too: a payment entered ahead may belong to one of them. */
private const val BEHIND_END_DAYS = 15L

private const val SAVING_ROLE = "savingAsset"
private const val CREDIT_CARD_ROLE = "ccAsset"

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
        start = chosen.fold(BigDecimal.ZERO) { sum, account -> sum + account.money },
    )
}

/** What is really there: a virtual balance is no money. */
private val Account.money: BigDecimal get() = balance - virtualBalance
private val Account.isCreditCard: Boolean get() = role.equals(CREDIT_CARD_ROLE, ignoreCase = true)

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

    /** What so many [days] take from the balance on average. */
    internal fun drainIn(days: Int): BigDecimal = (drain * BigDecimal(days)).divide(BigDecimal(DAYS_OF_WEEK), MathContext.DECIMAL64)

    /** How far so many [days] may be from the average: the weeks differ, and the average is only known from [weeks] of them. */
    internal fun varianceAfter(days: Int): Double {
        val passed = days / DAYS_OF_WEEK.toDouble()
        return deviation * deviation * (passed + passed * passed / weeks)
    }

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

/**
 * What came and went besides regular payments by week, the last one first. [behind]: the same of each account whose last days
 * have yet to be entered.
 */
internal class IrregularWeeks(val spending: List<BigDecimal>, val income: List<BigDecimal>, val behind: List<UnknownDays> = emptyList())

/**
 * So many [days] of [account] nobody has entered yet, and the weeks before them. [isElsewhere]: the shopping just goes from another
 * card now, so what was bought in these days is known from there.
 */
internal class UnknownDays(val account: String, val days: Int, val spending: List<BigDecimal>, val income: List<BigDecimal>, val isElsewhere: Boolean)

/** What came and went in so many [weeks], the last one first, and how many purchases there were. */
private class Weeks(weeks: Int) {
    val spending = MutableList(weeks) { BigDecimal.ZERO }
    val income = MutableList(weeks) { BigDecimal.ZERO }
    val purchases = MutableList(weeks) { 0 }
}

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
 * The irregular spending and income of [scope] in whole weeks going back from [asOf], of an account that is behind from its
 * last known day; null when there are not [MIN_WEEKS] of them since these accounts are really used ([activeSince], from [from] on).
 */
internal fun irregularWeeks(
    entries: List<HistoryEntry>,
    from: LocalDate,
    asOf: LocalDate,
    scope: OutlookScope,
    regular: RegularPayments,
): IrregularWeeks? {
    val knownDays = scope.accountIds.associateWith(regular.knownUntil::knownDay)
    val until = knownDays.values.max()
    val known = entries
        .filter { it.type in MOVEMENTS && !it.date.isBefore(from) && !it.date.isAfter(asOf) }
        .map { it to it.effect(scope.accountIds, scope.currency) }
        .filter { (_, effect) -> effect.signum() != 0 }
    val dates = known.map { (entry, _) -> entry.date }.filter { !it.isAfter(until) }.ifEmpty { return null }
    val first = activeSince(dates, until)
    fun wholeWeeks(until: LocalDate) = ((ChronoUnit.DAYS.between(first, until) + 1) / DAYS_OF_WEEK).toInt()
    if (wholeWeeks(until) < MIN_WEEKS) return null
    // As many as the account that is behind the most has, else its oldest ones would be empty.
    val weeks = wholeWeeks(knownDays.values.min()).coerceIn(MIN_WEEKS, MAX_WEEKS)
    val irregular = known.filter { (entry, _) -> !entry.date.isBefore(first) && !regular.covers(entry) }

    fun weeksOf(accounts: Set<String>, withTransfers: Boolean = true): Weeks {
        val result = Weeks(weeks)
        for ((entry, effect) in irregular) {
            val account = listOf(entry.sourceId, entry.destinationId).firstOrNull { it in accounts } ?: continue
            val day = knownDays.getValue(checkNotNull(account))
            val week = (ChronoUnit.DAYS.between(entry.date, day) / DAYS_OF_WEEK).toInt()
            if (entry.date.isAfter(day) || week >= weeks || (entry.type == TransactionType.TRANSFER && !withTransfers)) continue
            if (entry.type == TransactionType.DEPOSIT) result.income[week] += effect else result.spending[week] -= effect
            if (entry.type == TransactionType.WITHDRAWAL) result.purchases[week]++
        }
        return result
    }
    val all = weeksOf(scope.accountIds)
    val (behind, fresh) = knownDays.keys.partition { knownDays.getValue(it).isBefore(asOf) }
    val byFresh = if (behind.isEmpty()) emptyList() else weeksOf(fresh.toSet()).purchases
    // A card somebody got in summer had no purchases before; those weeks do not say that there are more of them now.
    val weeksUsed = byFresh.indexOfLast { it > 0 } + 1
    fun List<Int>.perWeek() = sum().toDouble() / size.coerceAtLeast(1)
    return IrregularWeeks(all.spending, all.income, behind.map { account ->
        val day = knownDays.getValue(account)
        val days = ChronoUnit.DAYS.between(day, asOf).toInt()
        // A transfer since then is known from the other account, so what is put aside or topped up has nothing missing.
        val isTransferred = irregular.any { (entry, _) -> entry.type == TransactionType.TRANSFER && entry.date.isAfter(day) && (entry.sourceId == account || entry.destinationId == account) }
        val own = weeksOf(setOf(account), withTransfers = !isTransferred)
        // The others have had at least half of its purchases a week more than before. How many there are differs less from week to
        // week than what they cost, and a television is only one of them.
        val since = (days / DAYS_OF_WEEK).coerceIn(1, weeks)
        val usual = own.purchases.perWeek()
        val before = byFresh.subList(since, if (weeksUsed - since >= MIN_WEEKS) weeksUsed else weeks)
        val more = byFresh.take(since).perWeek() - before.perWeek()
        UnknownDays(account, days, own.spending, own.income, isElsewhere = usual > 0 && more * 2 >= usual)
    })
}

/**
 * What usually comes and goes in the days nobody has entered yet, together tomorrow; null when nothing is missing. No more than
 * the money of the account, when [moneyOf] says how much it can be.
 */
private fun List<UnknownDays>.toEvent(asOf: LocalDate, decimals: Int, moneyOf: (String) -> BigDecimal?): OutlookEvent? {
    var spent = BigDecimal.ZERO
    var variance = 0.0
    for (one in this) {
        val usual = usualSpending(one.spending, one.income)
        val expected = usual.drainIn(one.days)
        if (expected.signum() > 0 && one.isElsewhere) continue
        val unknown = moneyOf(one.account)?.let { expected.min(it.max(BigDecimal.ZERO)) } ?: expected
        val part = if (expected.signum() == 0) 1.0 else unknown.toDouble() / expected.toDouble()
        spent += unknown
        variance += usual.varianceAfter(one.days) * part * part
    }
    val effect = spent.negate().setScale(decimals, RoundingMode.HALF_UP)
    if (effect.signum() == 0) return null
    return OutlookEvent(asOf.plusDays(1), "", OutlookEventKind.UNKNOWN_DAYS, effect, late = true, deviation = sqrt(variance))
}

enum class OutlookEventKind {
    SUBSCRIPTION,
    RECURRENCE,
    FOUND,
    PLANNED,

    /** The usual spending of days nobody has entered yet; it has no name. */
    UNKNOWN_DAYS,
}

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
    /** The accounts whose last days have yet to be entered, with the last day that is known. */
    val behind: Map<String, LocalDate> = emptyMap(),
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

/**
 * The events of [scope] in the [horizon] days after [asOf], and how many regular payments have no known account. [completed]:
 * see [asPayments].
 */
internal fun outlookEvents(
    entries: List<HistoryEntry>,
    asOf: LocalDate,
    horizon: Int,
    scope: OutlookScope,
    regular: List<RegularPayment>,
    completed: Set<String> = emptySet(),
): Pair<List<OutlookEvent>, Int> {
    val end = asOf.plusDays(horizon.toLong())
    // Also those behind the end: a payment due just before it may have been entered for a day after it.
    fun isRegular(entry: HistoryEntry) = regular.any { it.partyId == entry.partyId && samePrice(it.amount, entry.amount) }
    val planned = entries.asPayments(completed) { splits, together -> Kept.APART.takeIf { splits.any(::isRegular) && !isRegular(together) } }.filter { it.date.isAfter(asOf) }
    val entered = enteredAhead(regular, planned)
    val events = ArrayList<OutlookEvent>()
    var unassigned = 0
    for (payment in regular) {
        val dates = payment.dates.filterIndexed { index, due -> !due.date.isAfter(end) && (payment to index) !in entered }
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
        // How much it differs is told in its own currency.
        val rate = if (payment.amount.signum() == 0) 1.0 else effect.abs().toDouble() / payment.amount.toDouble()
        dates.mapTo(events) { OutlookEvent(it.date, payment.name, kind, effect, it.late, payment.deviation * rate) }
    }
    for (entry in planned) {
        val effect = entry.effect(scope.accountIds, scope.currency)
        if (entry.date.isAfter(end) || effect.signum() == 0) continue
        events += OutlookEvent(entry.date, entry.description.ifBlank { entry.partyName.orEmpty() }, OutlookEventKind.PLANNED, effect)
    }
    return events.sortedBy { it.date } to unassigned
}

/**
 * The due dates (by their index) of [regular] payments that one of [planned] is entered for already. Each of these stands for
 * one at most, the nearest by day and price: a bonus from the employer is not the salary.
 */
private fun enteredAhead(regular: List<RegularPayment>, planned: List<HistoryEntry>): Set<Pair<RegularPayment, Int>> {
    if (planned.isEmpty()) return emptySet()
    val subscriptions = regular.flatMapTo(HashSet()) { it.subscriptionIds }
    val fits = regular.flatMap { payment ->
        val own = planned.filter { it.canBe(payment, subscriptions) }.map { it to it.distanceFrom(payment, subscriptions) }
        if (own.isEmpty()) return@flatMap emptyList()
        val step = stepDays(payment.perYear)
        payment.dates.flatMapIndexed { index, due ->
            own.mapNotNull { (entry, difference) ->
                val distance = when {
                    // The transaction the app has made for this very date, however the user has changed its amount.
                    due.isMade && entry.date == due.date -> 0.0
                    difference == null -> null
                    else -> fitOf(difference, abs(ChronoUnit.DAYS.between(entry.date, due.date)), step)
                }
                distance?.let { Fit(payment to index, entry.journalId, it) }
            }
        }
    }
    return pair(fits).keys
}

/** Whether this payment, entered ahead, goes to the same one as [payment]; what is linked to one of [subscriptions] is known. */
private fun HistoryEntry.canBe(payment: RegularPayment, subscriptions: Set<String>): Boolean = when {
    type != payment.type -> false
    subscriptionId in subscriptions -> subscriptionId in payment.subscriptionIds
    type == TransactionType.TRANSFER -> sourceId == payment.sourceId && destinationId == payment.destinationId
    hasParty -> (partyId != null && partyId == payment.partyId) || sameParty(partyName, payment.partyName)
    // The cash account is everybody without a name.
    else -> partyId != null && partyId == payment.partyId && isCalledLike(payment)
}

private fun HistoryEntry.isCalledLike(payment: RegularPayment): Boolean =
    textKey(description).let { it.isNotEmpty() && it == textKey(payment.description.orEmpty()) }

/**
 * How far the price of this payment, entered ahead, is from [payment]; null when it is something else that goes to the same
 * one. Another name asks for a nearer price. What is linked or goes between two own accounts is known, however much it is, and
 * an income may have a bonus in it.
 */
private fun HistoryEntry.distanceFrom(payment: RegularPayment, subscriptions: Set<String>): Double? {
    val (usual, own) = payment.amountIn(currency)?.let { it to amount }
        ?: amountIn(payment.currency, amount, currency, foreignAmount, foreignCurrency)?.let { payment.amount to it } ?: return UNKNOWN_PRICE
    val difference = if (usual.signum() > 0) minOf((own - usual).abs().toDouble() / usual.toDouble(), 1.0) else 1.0
    if (subscriptionId in subscriptions || type == TransactionType.TRANSFER) return difference
    val isEnough = usual <= own * (if (isCalledLike(payment)) SAME_NAME_STEP else OTHER_NAME_STEP)
    val isNotMore = type == TransactionType.DEPOSIT || own <= usual * (if (isCalledLike(payment)) SAME_NAME_STEP else OTHER_NAME_STEP)
    if (isEnough && isNotMore) return difference
    return payment.parts.mapNotNull { priceDistance(it, own) }.minOrNull()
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
        val balance = (money - usual.drainIn(day)).setScale(decimals, RoundingMode.HALF_UP)
        // The coming weeks differ, and so do the varying payments.
        val range = BigDecimal.valueOf(RANGE_DEVIATIONS * sqrt(usual.varianceAfter(day) + variance))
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
        until = asOf.plusDays(horizon + BEHIND_END_DAYS),
        today = history.today,
        // A credit card has nothing on it after every repayment.
        empty = source.accounts.filter { it.money.signum() == 0 && !it.isCreditCard }.mapTo(HashSet()) { it.id },
    )
    val weeks = irregularWeeks(entries, history.from, asOf, scope, regular) ?: return null
    val usual = usualSpending(weeks.spending, weeks.income)
    // Only what is entered ahead needs its links here.
    val linked = if (entries.any { it.date.isAfter(asOf) }) entries.linkedTo(source.subscriptions, source.recurrences, asOf) else LinkedParts(entries, emptySet())
    val (dated, unassigned) = outlookEvents(linked.entries, asOf, horizon, scope, regular.payments, linked.completed)
    // An account has no more than its money and what it should have got since; a credit card has.
    fun moneyOf(accountId: String): BigDecimal? {
        val account = source.accounts.firstOrNull { it.id == accountId && !it.isCreditCard } ?: return null
        val late = regular.payments.flatMap { payment -> payment.dates.filter { it.late }.map { payment.effect(setOf(accountId), scope.currency) } }
        return late.fold(account.money) { sum, effect -> sum + effect.max(BigDecimal.ZERO) }
    }
    val events = listOfNotNull(weeks.behind.toEvent(asOf, scope.currency.decimals, ::moneyOf)) + dated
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
        behind = scope.accountIds.filter(regular.knownUntil::isBehind).associateWith(regular.knownUntil::knownDay),
    )
}

/** What an outlook made 30 days before [date] would have said, and what the balance really was. */
@Immutable
data class LookBack(val date: LocalDate, val expected: OutlookDay, val actual: BigDecimal) {
    val inRange: Boolean get() = actual >= expected.low && actual <= expected.high
}

/** The outlook as of earlier days, with only what was known then; the latest first. [now]: the one as of today. */
internal fun lookBack(source: OutlookSource, scope: OutlookScope, now: Outlook? = outlook(source, scope, FREE_HORIZON)): List<LookBack> {
    val today = source.history.today
    val entries = source.history.entries.filter { !it.date.isAfter(today) }
    val known = now?.behind?.values?.minOrNull() ?: today

    /** The balance at the end of [day]: today's without what came later. */
    fun balanceOn(day: LocalDate): BigDecimal = entries.filter { it.date.isAfter(day) }
        .fold(scope.start) { balance, entry -> balance - entry.effect(scope.accountIds, scope.currency) }

    return LOOK_BACK_DAYS.mapNotNull { back ->
        val asOf = today.minusDays(back)
        // Nobody knows yet what the balance was then.
        if (asOf.plusDays(LOOK_BACK_HORIZON.toLong()).isAfter(known)) return@mapNotNull null
        val past = source.copy(history = source.history.copy(entries = entries.filter { !it.date.isAfter(asOf) }))
        val expected = outlook(past, scope.copy(start = balanceOn(asOf)), LOOK_BACK_HORIZON, asOf)?.end ?: return@mapNotNull null
        LookBack(expected.date, expected, balanceOn(expected.date))
    }
}
