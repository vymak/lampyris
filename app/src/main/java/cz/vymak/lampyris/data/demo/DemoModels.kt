package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.format.formatMoney
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/*
 * Internal records of the demo data. The repository maps them to the domain model on every read, so derived values
 * (balances, spent amounts, pay dates) are always computed from the current transaction list.
 */

internal const val DEMO_PAGE_SIZE = 50
internal const val DEMO_AUTOCOMPLETE_LIMIT = 20

/** Name of the cash account used when a withdrawal has no destination or a deposit has no source (UI language). */
internal val DEMO_CASH_ACCOUNT_NAME: String get() = AppTexts.pick("(hotovost)", "(cash)")

/** Name of the uncategorised entry of [cz.vymak.lampyris.domain.FireflyRepository.expensesByCategory] (UI language). */
internal val DEMO_NO_CATEGORY: String get() = AppTexts.pick("Bez kategorie", "No category")

private const val MAX_OCCURRENCES = 20_000

internal fun BigDecimal.money(): BigDecimal = setScale(2, RoundingMode.HALF_UP)

internal val ZERO_MONEY: BigDecimal = BigDecimal.ZERO.setScale(2)

internal val CZECH: Locale = Locale.forLanguageTag("cs-CZ")

/** Locale of the demo data in the UI language: sorting (the ledger's collator). */
internal fun demoLocale(): Locale = if (AppTexts.isCzech) CZECH else Locale.US

/** Formats a demo amount in the UI language's style (e.g. "1 234,50 Kč", "$1,234.50", "1,234.50 Kč", with NBSP). */
internal fun formatDemoMoney(amount: BigDecimal, currency: Currency): String = formatMoney(amount, currency)

/**
 * The currencies a ledger works with. [convert] gives null when there is no exchange rate: callers must then keep the
 * amount in its own currency instead of adding up different currencies.
 */
internal interface LedgerCurrencies {
    val primary: Currency
    val all: List<Currency>
    /** False = there are no exchange rates at all and every figure stays in the currency of its amounts. */
    val converts: Boolean
    fun byCode(code: String?): Currency?

    /** [byCode] for the foreign amount of a payment, which may also be in a currency no account can have. */
    fun foreignByCode(code: String?): Currency? = byCode(code)
    fun byId(id: String?): Currency?
    fun convert(amount: BigDecimal, from: Currency, to: Currency): BigDecimal?
}

internal object DemoCurrencies : LedgerCurrencies {
    override val primary: Currency get() = CZK

    override val converts: Boolean get() = true

    private fun currencies(czk: String, usd: String, gbp: String): List<Currency> = listOf(
        Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2, name = czk),
        Currency(id = "2", code = "EUR", symbol = "€", decimals = 2, name = "Euro"),
        Currency(id = "3", code = "USD", symbol = "$", decimals = 2, name = usd),
        Currency(id = "4", code = "GBP", symbol = "£", decimals = 2, name = gbp),
    )

    private val czech = currencies(czk = "Česká koruna", usd = "Americký dolar", gbp = "Britská libra")
    private val english = currencies(czk = "Czech koruna", usd = "US dollar", gbp = "British pound")

    /** Enabled currencies first (the ones the sample data uses), named in the UI language. */
    override val all: List<Currency> get() = if (AppTexts.isCzech) czech else english

    val CZK: Currency get() = all[0]
    val EUR: Currency get() = all[1]
    val USD: Currency get() = all[2]
    val GBP: Currency get() = all[3]

    /** Fixed demo exchange rates: how many CZK one unit of the currency is worth. */
    private val ratesToCzk: Map<String, BigDecimal> = mapOf(
        "CZK" to BigDecimal.ONE,
        "EUR" to BigDecimal("24.35"),
        "USD" to BigDecimal("22.85"),
        "GBP" to BigDecimal("29.40"),
    )

    override fun byCode(code: String?): Currency? {
        val clean = code?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return all.firstOrNull { it.code.equals(clean, ignoreCase = true) }
    }

    override fun byId(id: String?): Currency? {
        val clean = id?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return all.firstOrNull { it.id == clean }
    }

    override fun convert(amount: BigDecimal, from: Currency, to: Currency): BigDecimal {
        if (from.code == to.code) return amount.money()
        val fromRate = ratesToCzk[from.code] ?: BigDecimal.ONE
        val toRate = ratesToCzk[to.code] ?: BigDecimal.ONE
        return amount.multiply(fromRate).divide(toRate, 2, RoundingMode.HALF_UP)
    }
}

internal data class DemoAccount(
    val id: String,
    val name: String,
    val type: AccountType,
    val role: String?,
    val currency: Currency,
    /**
     * Signed balance before all history, only of the seeded accounts. An opening balance the user enters has a date and
     * is a transaction, see LedgerOpeningBalances.kt.
     */
    val openingBalance: BigDecimal,
    /** Only in data of the first offline version, until [migrate] turns it into a transaction. */
    val openingBalanceDate: LocalDate? = null,
    val active: Boolean,
    val includeInNetWorth: Boolean,
    val accountNumber: String?,
    val iban: String?,
    val bic: String? = null,
    val liabilityType: String?,
    val liabilityDirection: String?,
    /** Liability interest in percent. */
    val interest: BigDecimal? = null,
    val interestPeriod: String? = null,
    /** Asset accounts only, positive (a card's credit limit); counted into every balance but the net worth. */
    val virtualBalance: BigDecimal? = null,
    /** Credit card (ccAsset) payment day. */
    val monthlyPaymentDate: LocalDate? = null,
    val notes: String?,
    val order: Int?,
    /** Object group id. */
    val groupId: String? = null,
)

/** The API's display type ("Asset account", "Mortgage", ...), as in transaction splits and autocomplete. */
internal fun DemoAccount.displayType(): String = when (type) {
    AccountType.ASSET -> "Asset account"
    AccountType.EXPENSE -> "Expense account"
    AccountType.REVENUE -> "Revenue account"
    AccountType.LIABILITY -> when (liabilityType) {
        "mortgage" -> "Mortgage"
        "debt" -> "Debt"
        else -> "Loan"
    }
    AccountType.CASH -> "Cash account"
    AccountType.INITIAL_BALANCE -> "Initial balance account"
    AccountType.RECONCILIATION -> "Reconciliation account"
    AccountType.OTHER -> "Default account"
}

/**
 * The account types a transaction may go from and to (`source_dests` of the server's configuration), for transactions
 * and recurrences alike. Paying off a loan is a withdrawal, borrowing a deposit; a transfer stays within one kind.
 */
internal fun allowedPair(type: TransactionType, source: AccountType, destination: AccountType): Boolean = when (type) {
    TransactionType.WITHDRAWAL -> when (source) {
        AccountType.ASSET -> destination == AccountType.EXPENSE || destination == AccountType.LIABILITY || destination == AccountType.CASH
        AccountType.LIABILITY -> destination == AccountType.EXPENSE || destination == AccountType.CASH
        else -> false
    }
    TransactionType.DEPOSIT -> when (source) {
        AccountType.REVENUE, AccountType.CASH -> destination == AccountType.ASSET || destination == AccountType.LIABILITY
        AccountType.LIABILITY -> destination == AccountType.ASSET
        else -> false
    }
    TransactionType.TRANSFER -> (source == AccountType.ASSET && destination == AccountType.ASSET) ||
        (source == AccountType.LIABILITY && destination == AccountType.LIABILITY)
    TransactionType.RECONCILIATION -> (source == AccountType.ASSET && destination == AccountType.RECONCILIATION) ||
        (source == AccountType.RECONCILIATION && destination == AccountType.ASSET)
    else -> false
}

/** When one split was entered ([created] null: not known) and last changed. */
internal data class JournalTimes(val created: Instant?, val changed: Instant)

/** The [JournalTimes] of a transaction's splits by journal id. Immutable: a change makes a new one. */
internal data class GroupTimes(val journals: Map<String, JournalTimes>)

internal data class DemoCategory(val id: String, val name: String, val notes: String?, val groupId: String? = null)

/**
 * A budget. With an auto-budget ([autoType] not NONE) every [autoPeriod] gets its limit when it begins, see
 * LedgerAutoLimits.kt.
 */
internal data class DemoBudget(
    val id: String,
    val name: String,
    val active: Boolean = true,
    val notes: String?,
    val order: Int,
    val autoType: AutoBudgetType = AutoBudgetType.NONE,
    val autoAmount: BigDecimal? = null,
    val autoPeriod: BudgetPeriod = BudgetPeriod.MONTHLY,
    val autoCurrency: Currency,
    /** Start of the first period whose automatic limit has not been settled yet; null without an auto-budget. */
    val autoFrom: LocalDate? = null,
)

/** A budget limit. [automatic]: made by the auto-budget and not changed by the user since. */
internal data class DemoBudgetLimit(
    val id: String,
    val budgetId: String,
    val start: LocalDate,
    val end: LocalDate,
    val amount: BigDecimal,
    val currency: Currency,
    val automatic: Boolean = false,
)

internal data class DemoPiggyBank(
    val id: String,
    val name: String,
    val currency: Currency,
    val targetAmount: BigDecimal?,
    val startDate: LocalDate?,
    val targetDate: LocalDate?,
    /** Saved amount per linked account id, in link order. */
    val savedByAccount: Map<String, BigDecimal>,
    val notes: String?,
    val order: Int,
    val groupId: String? = null,
)

internal data class DemoSubscription(
    val id: String,
    val name: String,
    val currency: Currency,
    val amountMin: BigDecimal,
    val amountMax: BigDecimal,
    /** First expected payment. */
    val date: LocalDate,
    val endDate: LocalDate?,
    val extensionDate: LocalDate? = null,
    /** weekly, monthly, quarterly, half-year, yearly (daily only for old data). */
    val repeatFrequency: String,
    val skip: Int,
    val notes: String?,
    val active: Boolean,
    val order: Int = 0,
    val groupId: String? = null,
    /** The day it was last changed; null for one stored before that was kept. */
    val updatedOn: LocalDate? = null,
)

/** The [index]-th expected payment (0 = [DemoSubscription.date]). */
internal fun DemoSubscription.occurrence(index: Int): LocalDate {
    val steps = index.toLong() * (skip + 1).coerceAtLeast(1)
    return when (repeatFrequency) {
        "daily" -> date.plusDays(steps)
        "weekly" -> date.plusWeeks(steps)
        "quarterly" -> date.plusMonths(3 * steps)
        "half-year" -> date.plusMonths(6 * steps)
        "yearly" -> date.plusYears(steps)
        else -> date.plusMonths(steps)
    }
}

/** Expected payments from the first one up to [until] (inclusive), respecting the end date. */
internal fun DemoSubscription.occurrencesUntil(until: LocalDate): List<LocalDate> {
    val result = ArrayList<LocalDate>()
    val last = endDate
    var index = 0
    while (index < MAX_OCCURRENCES) {
        val occurrence = occurrence(index)
        if (occurrence.isAfter(until) || (last != null && occurrence.isAfter(last))) break
        result += occurrence
        index++
    }
    return result
}

/** Expected payments inside [start]..[end] (inclusive). */
internal fun DemoSubscription.payDates(start: LocalDate, end: LocalDate): List<LocalDate> =
    if (end.isBefore(start)) emptyList() else occurrencesUntil(end).filter { !it.isBefore(start) }

/**
 * The next payment to expect, as FireflyRepository.subscriptions promises it for a period: the first of the dates still
 * expected in it ([inPeriod]), also when it is over, else the first one from [today] on. [lastPaid] is the last payment
 * already made: what is expected until then is settled. Null for an inactive subscription and when nothing comes before
 * its end.
 */
internal fun DemoSubscription.nextExpectedMatch(inPeriod: List<LocalDate>, lastPaid: LocalDate?, today: LocalDate): LocalDate? {
    if (!active) return null
    inPeriod.firstOrNull()?.let { return it }
    val from = if (lastPaid == null || lastPaid.isBefore(today)) today else lastPaid.plusDays(1)
    val next = (0 until MAX_OCCURRENCES).asSequence().map { occurrence(it) }.firstOrNull { !it.isBefore(from) }
    return next?.takeIf { endDate?.isBefore(it) != true }
}

/** One chart bucket, inclusive dates. */
internal data class DemoBucket(val start: LocalDate, val end: LocalDate)

/**
 * Splits [start]..[end] (inclusive) into calendar buckets of [period]: days, ISO weeks (Monday to Sunday), months,
 * quarters, half-years or years. The first and the last bucket are cut to the range.
 */
internal fun demoBuckets(start: LocalDate, end: LocalDate, period: ChartPeriod): List<DemoBucket> {
    if (end.isBefore(start)) return emptyList()
    val buckets = ArrayList<DemoBucket>()
    var current = start
    while (!current.isAfter(end)) {
        val next = nextPeriodStart(current, period)
        val last = next.minusDays(1)
        buckets += DemoBucket(current, if (last.isAfter(end)) end else last)
        current = next
    }
    return buckets
}

/**
 * The days a balance chart shows, like the server's chart/account/overview: [start], then always one [period] further
 * (a month from 31 January is 28 February, and then 28 March), and [end] at last.
 */
internal fun sampleDates(start: LocalDate, end: LocalDate, period: ChartPeriod): List<LocalDate> {
    if (end.isBefore(start)) return emptyList()
    val dates = ArrayList<LocalDate>()
    var day = start
    while (!day.isAfter(end)) {
        dates += day
        day = when (period) {
            ChartPeriod.DAY -> day.plusDays(1)
            ChartPeriod.WEEK -> day.plusWeeks(1)
            ChartPeriod.MONTH -> day.plusMonths(1)
            ChartPeriod.QUARTER -> day.plusMonths(3)
            ChartPeriod.HALF_YEAR -> day.plusMonths(6)
            ChartPeriod.YEAR -> day.plusYears(1)
        }
    }
    if (dates.last() != end) dates += end
    return dates
}

internal fun nextPeriodStart(date: LocalDate, period: ChartPeriod): LocalDate = when (period) {
    ChartPeriod.DAY -> date.plusDays(1)
    ChartPeriod.WEEK -> date.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
    ChartPeriod.MONTH -> date.withDayOfMonth(1).plusMonths(1)
    ChartPeriod.QUARTER -> LocalDate.of(date.year, (date.monthValue - 1) / 3 * 3 + 1, 1).plusMonths(3)
    ChartPeriod.HALF_YEAR -> LocalDate.of(date.year, if (date.monthValue <= 6) 1 else 7, 1).plusMonths(6)
    ChartPeriod.YEAR -> LocalDate.of(date.year + 1, 1, 1)
}

/** Index of the bucket containing [date], or -1. [buckets] must be sorted and non-overlapping. */
internal fun List<DemoBucket>.indexOfDate(date: LocalDate): Int {
    val index = binarySearch { bucket ->
        when {
            bucket.end.isBefore(date) -> -1
            bucket.start.isAfter(date) -> 1
            else -> 0
        }
    }
    return if (index >= 0) index else -1
}

/** First day of the budget period containing [date] (weeks start on Monday; half-years on 1 Jan and 1 Jul). */
internal fun BudgetPeriod.startOf(date: LocalDate): LocalDate = when (this) {
    BudgetPeriod.DAILY -> date
    BudgetPeriod.WEEKLY -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    BudgetPeriod.MONTHLY -> date.withDayOfMonth(1)
    BudgetPeriod.QUARTERLY -> LocalDate.of(date.year, (date.monthValue - 1) / 3 * 3 + 1, 1)
    BudgetPeriod.HALF_YEAR -> LocalDate.of(date.year, if (date.monthValue <= 6) 1 else 7, 1)
    BudgetPeriod.YEARLY -> LocalDate.of(date.year, 1, 1)
}

/** First day of the period after the one starting at [periodStart]. */
internal fun BudgetPeriod.next(periodStart: LocalDate): LocalDate = when (this) {
    BudgetPeriod.DAILY -> periodStart.plusDays(1)
    BudgetPeriod.WEEKLY -> periodStart.plusWeeks(1)
    BudgetPeriod.MONTHLY -> periodStart.plusMonths(1)
    BudgetPeriod.QUARTERLY -> periodStart.plusMonths(3)
    BudgetPeriod.HALF_YEAR -> periodStart.plusMonths(6)
    BudgetPeriod.YEARLY -> periodStart.plusYears(1)
}

/** First day of the period before the one starting at [periodStart]. */
internal fun BudgetPeriod.previous(periodStart: LocalDate): LocalDate = when (this) {
    BudgetPeriod.DAILY -> periodStart.minusDays(1)
    BudgetPeriod.WEEKLY -> periodStart.minusWeeks(1)
    BudgetPeriod.MONTHLY -> periodStart.minusMonths(1)
    BudgetPeriod.QUARTERLY -> periodStart.minusMonths(3)
    BudgetPeriod.HALF_YEAR -> periodStart.minusMonths(6)
    BudgetPeriod.YEARLY -> periodStart.minusYears(1)
}
