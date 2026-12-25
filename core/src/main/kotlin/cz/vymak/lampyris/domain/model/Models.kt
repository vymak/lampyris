package cz.vymak.lampyris.domain.model

import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * Domain model of the app. It is independent of the JSON shapes of the Firefly III API (data/api/dto) and of
 * Android. Amounts are BigDecimal (never Double); ids are the String ids of the API.
 */

data class Currency(
    val id: String,
    val code: String,
    val symbol: String,
    val decimals: Int = 2,
    val name: String = code,
)

/** A signed amount in one currency. */
data class Money(val amount: BigDecimal, val currency: Currency)

data class ServerInfo(
    val version: String,
    val apiVersion: String,
    val userEmail: String?,
    val primaryCurrency: Currency?,
)

enum class AccountType {
    ASSET, EXPENSE, REVENUE, LIABILITY, CASH, INITIAL_BALANCE, RECONCILIATION, OTHER;
}

/** Filter for the account list endpoint (`type` query parameter of GET /api/v1/accounts). */
enum class AccountListType(val apiValue: String) {
    ASSET("asset"), EXPENSE("expense"), REVENUE("revenue"), LIABILITIES("liabilities"), ALL("all")
}

data class Account(
    val id: String,
    val name: String,
    val type: AccountType,
    /** Asset role: defaultAsset, savingAsset, sharedAsset, ccAsset, cashWalletAsset; null for other types. */
    val role: String?,
    val currency: Currency,
    /** Current balance in the account's own currency. Liabilities are usually negative. */
    val balance: BigDecimal,
    /** Balance converted to the primary currency when the server provides it (pc_current_balance), else null. */
    val balanceInPrimary: BigDecimal?,
    val active: Boolean,
    val includeInNetWorth: Boolean,
    val accountNumber: String?,
    val iban: String?,
    /** loan, debt, mortgage for liabilities. */
    val liabilityType: String?,
    /** credit or debit for liabilities. */
    val liabilityDirection: String?,
    val notes: String?,
    val lastActivity: OffsetDateTime?,
    val order: Int?,
    val groupTitle: String?,
    /** Object group id (phase 2: management), null when not grouped or not loaded. */
    val groupId: String? = null,
    /**
     * Firefly III's virtual balance (e.g. a card's credit limit). The server counts it into [balance] and into every
     * balance history (not into the net worth), but no bank statement has it. So do the demo and the offline mode.
     */
    val virtualBalance: BigDecimal = BigDecimal.ZERO,
    /** What is really on the account when [balance] has no [virtualBalance] in it; null = [balance] without [virtualBalance]. */
    val ownBalance: BigDecimal? = null,
    /** What is really on the account, without [virtualBalance], in the primary currency; null when nobody converts it. */
    val ownBalanceInPrimary: BigDecimal? = null,
)

enum class TransactionType(val apiValue: String) {
    WITHDRAWAL("withdrawal"),
    DEPOSIT("deposit"),
    TRANSFER("transfer"),
    RECONCILIATION("reconciliation"),
    OPENING_BALANCE("opening balance"),
    LIABILITY_CREDIT("liability credit"),
    OTHER("");

    companion object {
        fun fromApi(value: String?): TransactionType =
            entries.firstOrNull { it.apiValue.equals(value?.trim(), ignoreCase = true) && it != OTHER } ?: OTHER
    }
}

/** Filter for transaction lists (`type` query parameter). */
enum class TransactionListType(val apiValue: String) {
    ALL("all"), WITHDRAWAL("withdrawal"), DEPOSIT("deposit"), TRANSFER("transfer")
}

/** One split (transaction journal) of a transaction group. */
data class TransactionSplit(
    val journalId: String,
    val type: TransactionType,
    val date: OffsetDateTime,
    /** Always positive, as the API returns it; the direction follows from [type]. */
    val amount: BigDecimal,
    val currency: Currency,
    val foreignAmount: BigDecimal?,
    val foreignCurrency: Currency?,
    val description: String,
    val sourceId: String?,
    val sourceName: String?,
    val sourceType: String?,
    val destinationId: String?,
    val destinationName: String?,
    val destinationType: String?,
    val categoryId: String?,
    val categoryName: String?,
    val budgetId: String?,
    val budgetName: String?,
    val subscriptionId: String?,
    val subscriptionName: String?,
    val tags: List<String>,
    val notes: String?,
    val reconciled: Boolean,
    val hasAttachments: Boolean,
    val order: Int,
    /** The bank's id of the payment (`external_id`), stored by the statement import; null when it has none. */
    val externalId: String? = null,
    /**
     * What the split counts for in the sums when the server converts them to the primary currency. Only the lists of all
     * transactions and of a budget have it; null: it counts in its own currency.
     */
    val inPrimary: Money? = null,
) {
    /** What the split counts for in the sums. */
    val counted: Money get() = inPrimary ?: Money(amount, currency)
}

/** A transaction group: what the user sees as one transaction. It has one or more splits. */
data class TransactionGroup(
    val id: String,
    val title: String?,
    val splits: List<TransactionSplit>,
) {
    val first: TransactionSplit get() = splits.first()
    val type: TransactionType get() = first.type
    val date: OffsetDateTime get() = first.date
    val isSplit: Boolean get() = splits.size > 1

    /** Group title for split transactions, else the description of the only split. */
    val displayTitle: String get() = title?.takeIf { it.isNotBlank() && isSplit } ?: first.description

    /** Sum of the split amounts (positive) in the currency of the first split. */
    val totalAmount: BigDecimal
        get() = splits.filter { it.currency.code == first.currency.code }
            .fold(BigDecimal.ZERO) { acc, s -> acc + s.amount }
}

/** User input for creating or updating a transaction group (one or more splits). */
data class TransactionDraft(
    val type: TransactionType,
    val groupTitle: String? = null,
    val splits: List<SplitDraft>,
    val applyRules: Boolean = true,
    val fireWebhooks: Boolean = true,
)

data class SplitDraft(
    /** Set when updating an existing split; null for a new split. */
    val journalId: String? = null,
    val date: OffsetDateTime,
    /** Positive amount. */
    val amount: BigDecimal,
    val description: String,
    val sourceId: String? = null,
    /** On an update null keeps the stored account and "" clears it (the cash account); so does [destinationName]. */
    val sourceName: String? = null,
    val destinationId: String? = null,
    val destinationName: String? = null,
    val categoryName: String? = null,
    val budgetId: String? = null,
    val tags: List<String> = emptyList(),
    val notes: String? = null,
    /** The currency of [amount]. On a create the own account decides it; on an update it is only written with [movedFrom]. */
    val currencyCode: String? = null,
    /**
     * Update only: the currencies the split is stored in, when it moves to an own account in another one. The server changes
     * the account but keeps the currency of the amounts unless it is told the new one ([currencyCode]).
     */
    val movedFrom: StoredCurrencies? = null,
    val foreignAmount: BigDecimal? = null,
    val foreignCurrencyCode: String? = null,
    val subscriptionId: String? = null,
    /** On an update the subscription the stored split is linked to (null = none, or not known); it may not exist any more. */
    val storedSubscriptionId: String? = null,
    /** `external_id`; on an update null keeps the stored one. */
    val externalId: String? = null,
    /** Create only: stored as already reconciled (the correction of a reconciliation). */
    val reconciled: Boolean = false,
    /**
     * Only the day of [date] counts (a statement row, a receipt, no time in the editor): stored as that day wherever
     * the server is. Sent as the phone's midnight, a server further west would store the evening before.
     */
    val dateOnly: Boolean = false,
)

/** The currencies of the amount and the foreign amount (null = none) of a stored split. */
data class StoredCurrencies(val currencyCode: String, val foreignCurrencyCode: String?)

/**
 * A new transaction on its way to a server. Who enters it keeps this until the server answers: without an answer nobody
 * knows whether it was stored, and only the very same request is recognised when it comes again.
 */
data class CreateAttempt(
    /** The server it was sent to; no other one can know it. */
    val server: String,
    /** When it was sent for the first time, by the server's clock (epoch milliseconds). */
    val sentAt: Long,
    /** The request as the repository wrote it. */
    val request: String,
    /** Transactions confirmed shortly before it was sent: an equal one among them is not this one (two equal tickets). */
    val others: Set<String> = emptySet(),
)

data class Page<T>(
    val items: List<T>,
    val currentPage: Int,
    val totalPages: Int,
    val total: Int,
) {
    val hasMore: Boolean get() = currentPage < totalPages
}

/**
 * GET /api/v1/summary/basic for a period. Each list has one entry per currency (keys like spent-in-CZK).
 * Amounts keep the sign Firefly III returns (observed on v6.7.15): [spent] negative, [earned] positive,
 * [balance] = earned + spent, [billsPaid] positive, [billsUnpaid] negative, [leftToSpend] budgeted minus budgeted
 * spending (negative when overspent) for the server's view-range period that contains the start date, [netWorth]
 * signed. [leftToSpend] is EMPTY when the server has no budget limits: Firefly III then sends the plain spent amount
 * under the same key (`no_available_budgets: true`), which is not "left to spend" and is dropped. The screens count
 * what is left to spend from the budgets instead: the view range of the server is not the month they show. Display code
 * shows spent/unpaid as absolute values with their own labels.
 */
data class Summary(
    val balance: List<Money>,
    val spent: List<Money>,
    val earned: List<Money>,
    val billsPaid: List<Money>,
    val billsUnpaid: List<Money>,
    val leftToSpend: List<Money>,
    val netWorth: List<Money>,
)

data class ChartPoint(val date: LocalDate, val value: BigDecimal)

/** One line of a time chart (an account balance, earned or spent per period, ...). */
data class ChartSeries(
    val label: String,
    val currency: Currency,
    val points: List<ChartPoint>,
    /** Account id for balance series; null for other charts. */
    val id: String? = null,
    /** The same balances in the primary currency, from a server that converts; null for other charts and servers. */
    val inPrimary: ConvertedPoints? = null,
)

data class ConvertedPoints(val currency: Currency, val points: List<ChartPoint>)

/** Chart granularity, the `period` query parameter of the chart endpoints. */
enum class ChartPeriod(val apiValue: String) {
    DAY("1D"), WEEK("1W"), MONTH("1M"), QUARTER("3M"), HALF_YEAR("6M"), YEAR("1Y")
}

/** Expense or income total of one category (or budget, or account) in a period; [amount] is positive. */
data class NamedAmount(
    val id: String?,
    val name: String,
    val amount: BigDecimal,
    val currency: Currency,
)

data class Budget(
    val id: String,
    val name: String,
    val active: Boolean,
    /** Spent in the requested period, as positive amounts, per currency (see [spentInPrimary] for a server that converts). */
    val spent: List<Money>,
    /** Budget limits overlapping the requested period; none while the budget is inactive. */
    val limits: List<BudgetLimit>,
    val autoBudgetType: String?,
    val autoBudgetAmount: BigDecimal?,
    val autoBudgetPeriod: String?,
    val notes: String?,
    val order: Int?,
    /** Currency of the auto-budget; null when there is none or the source does not say. */
    val autoBudgetCurrencyCode: String? = null,
    /** Only from a source that converts to the primary currency. */
    val spentBothWays: SpentBothWays? = null,
)

/** What was spent from a budget in the currencies it was paid in, and all of it [inPrimary]. */
data class SpentBothWays(val paid: List<Money>, val inPrimary: Money)

/**
 * The budget, loaded for [start]..[end], with everything spent in it converted to the primary currency ([spent], positive),
 * as the totals of a converting server count it. Its limit for exactly that period gets the same sum: the server holds only
 * the expenses in the limit's own currency against it. A budget kept in another currency in that period stays as it is.
 */
fun Budget.spentInPrimary(spent: Money, start: LocalDate, end: LocalDate): Budget {
    val known = copy(spentBothWays = SpentBothWays(this.spent, spent))
    if (!isKeptIn(spent.currency)) return known
    return known.copy(
        spent = listOf(spent).filter { it.amount.signum() != 0 },
        limits = limits.map { if (it.start == start && it.end == end) it.copy(spent = spent.amount) else it },
    )
}

/**
 * Whether nothing says that the budget is kept in another currency than [currency] in its period: its limits there, and
 * only without any the automatic amount (a limit in koruna may have been set for a budget with an automatic one in euros).
 */
private fun Budget.isKeptIn(currency: Currency): Boolean =
    if (limits.isNotEmpty()) limits.all { it.currency.code == currency.code } else (autoBudgetCurrencyCode ?: currency.code) == currency.code

/** What was spent from the budget counted in [currency], also when it is not kept in it in that period. */
fun Budget.spentCountedIn(currency: Currency): List<Money> {
    val both = spentBothWays
    if (both?.inPrimary?.currency?.code == currency.code) return listOf(both.inPrimary)
    return (both?.paid ?: spent).filter { it.currency.code == currency.code }
}

/**
 * What [part], this budget in another period, spent in [currency] of a limit or a row of this one, positive; converted or
 * not as in this one. On its own the part may be the other one, when a limit in another currency starts later.
 */
fun Budget.spentInPart(part: Budget, currency: Currency): BigDecimal {
    val both = part.spentBothWays ?: return part.spentIn(currency)
    return part.copy(spent = if (isKeptIn(both.inPrimary.currency)) listOf(both.inPrimary) else both.paid).spentIn(currency)
}

/** What the budget spent in [currency] in the requested period, positive. */
fun Budget.spentIn(currency: Currency): BigDecimal =
    spent.filter { it.currency.code == currency.code }.fold(BigDecimal.ZERO) { acc, money -> acc + money.amount.abs() }

data class BudgetLimit(
    val id: String,
    val budgetId: String,
    val start: LocalDate,
    val end: LocalDate,
    val amount: BigDecimal,
    val currency: Currency,
    /**
     * Spent against this limit (in the limit's own period and currency) as a positive amount; zero when nothing was
     * spent. Null when it is not known: the server did not report it (v6.7.15 always does), or there are too many limits to
     * ask about. For other periods than the one asked for see FireflyRepository.budgets.
     */
    val spent: BigDecimal?,
    val period: String?,
)

data class Category(
    val id: String,
    val name: String,
    /** Spent in the requested period, positive, per currency. */
    val spent: List<Money>,
    /** Earned in the requested period, positive, per currency. */
    val earned: List<Money>,
    val notes: String?,
    val groupId: String? = null,
    val groupTitle: String? = null,
)

data class PiggyBank(
    val id: String,
    val name: String,
    val currency: Currency,
    val targetAmount: BigDecimal?,
    val currentAmount: BigDecimal,
    val leftToSave: BigDecimal?,
    /** 0..100, or null without a target. */
    val percentage: Double?,
    val startDate: LocalDate?,
    val targetDate: LocalDate?,
    val accounts: List<PiggyBankAccount>,
    val groupTitle: String?,
    val notes: String?,
    val active: Boolean,
    val order: Int?,
    val groupId: String? = null,
)

data class PiggyBankAccount(
    val accountId: String,
    val accountName: String,
    val currentAmount: BigDecimal,
)

data class Subscription(
    val id: String,
    val name: String,
    val currency: Currency,
    val amountMin: BigDecimal,
    val amountMax: BigDecimal,
    /** Date of the first expected payment, as entered in Firefly III. */
    val date: LocalDate?,
    val endDate: LocalDate?,
    /** daily, weekly, monthly, quarterly, half-year, yearly. */
    val repeatFrequency: String,
    val skip: Int,
    val active: Boolean,
    /** Expected payment dates inside the requested period, only those after the last one of [paidDates]. */
    val payDates: List<LocalDate>,
    /** Matched (paid) transactions inside the requested period. */
    val paidDates: List<PaidDate>,
    val nextExpectedMatch: LocalDate?,
    val notes: String?,
    val groupTitle: String?,
    val groupId: String? = null,
    /** The day it was last changed, when it is known; one that was switched off has been off since then at the latest. */
    val updatedOn: LocalDate? = null,
)

/** Money out and in, positive, per currency. */
data class SpentAndEarned(val spent: List<Money>, val earned: List<Money>)

data class PaidDate(
    val transactionGroupId: String?,
    val transactionJournalId: String?,
    val date: LocalDate,
    /** What was paid, in the subscription's currency when the payment has it; null when it is not known. */
    val amount: Money? = null,
)

data class Tag(val id: String, val name: String, val description: String?, val date: LocalDate? = null)

/** Autocomplete suggestion of an account. [type] is the API's display type, e.g. "Asset account". */
data class AccountSuggestion(
    val id: String,
    val name: String,
    val nameWithBalance: String?,
    val type: String,
    val currency: Currency?,
)

data class Suggestion(val id: String?, val name: String)
