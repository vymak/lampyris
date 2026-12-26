package cz.vymak.lampyris.ui.dashboard

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.budgets.LimitRequest
import cz.vymak.lampyris.ui.budgets.SpendingOnDays
import cz.vymak.lampyris.ui.budgets.budgetIn
import cz.vymak.lampyris.ui.budgets.limitRequest
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.insights.InsightRow
import cz.vymak.lampyris.ui.spending.SpendingPaceData
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** Independently loaded parts of the dashboard; each can be retried on its own. */
enum class DashboardSection {
    /** summary/basic: net worth (hero) and the KPI tiles. */
    SUMMARY,

    /** Balances of the accounts the net worth is made of over the last 30 days (hero sparkline and change). */
    BALANCE_TREND,
    ACCOUNTS,
    CASH_FLOW,

    /** This month's cumulative spending against the previous month's; loaded only once the card is shown. */
    SPENDING_PACE,
    CATEGORIES,

    /** Expenses per expense account this month (insight/expense/expense through ExtrasRepository). */
    TOP_MERCHANTS,
    BUDGETS,
    UPCOMING,
    RECENT,
}

/**
 * Everything the dashboard shows. Every section has its own [LoadState], so one failing endpoint never blanks the
 * whole screen. A refresh keeps the shown data; a failed refresh of a section that already has data keeps that data
 * and reports the error once through [refreshError] (snackbar).
 */
@Immutable
data class DashboardUiState(
    val today: LocalDate,
    val hideAmounts: Boolean = false,
    /** True while a pull-to-refresh is running (not for the silent reload after a write). */
    val isRefreshing: Boolean = false,
    /** Any load is running, also a silent one. */
    val isLoading: Boolean = false,
    val summary: LoadState<SummaryData> = LoadState.Loading,
    /** Success(null) = no account history to show. */
    val balanceTrend: LoadState<BalanceTrend?> = LoadState.Loading,
    /** The active ones. */
    val accounts: LoadState<List<Account>> = LoadState.Loading,
    /** False when the user has no asset account at all, not even an inactive one. */
    val hasAccounts: Boolean = true,
    /** Success(null) = the server returned no series. */
    val cashFlow: LoadState<CashFlowData?> = LoadState.Loading,
    /** Success(null) = nothing to compare (no spending in either month). */
    val spendingPace: LoadState<SpendingPaceData?> = LoadState.Loading,
    /** The pace card leaves out subscription payments (AppSettings.paceExcludesSubscriptions). */
    val paceExcludesSubscriptions: Boolean = false,
    /** Success(null) = no expenses this month. */
    val categories: LoadState<CategoryBreakdown?> = LoadState.Loading,
    /** Success(null) = no expenses at merchants this month. */
    val topMerchants: LoadState<TopMerchants?> = LoadState.Loading,
    val budgets: LoadState<DashboardBudgets> = LoadState.Loading,
    val upcoming: LoadState<List<UpcomingPayment>> = LoadState.Loading,
    val recent: LoadState<List<TransactionGroup>> = LoadState.Loading,
    /** Error of a refresh whose section kept its previous data; shown once as a snackbar, then consumed. */
    val refreshError: Throwable? = null,
) {
    val month: YearMonth get() = YearMonth.from(today)
}

/** Values of summary/basic for the current month, already picked for the primary currency. */
@Immutable
data class SummaryData(
    /** Net worth of today per currency, the primary currency first; empty when nothing is known. */
    val netWorth: List<Money>,
    /** Earned this month (positive), or null when the server sent nothing and no currency is known. */
    val earned: Money?,
    /** Spent this month as a positive amount, or null as for [earned]. */
    val spent: Money?,
    /** Expected but unpaid subscriptions this month as a positive amount; null (or zero) hides the tile. */
    val unpaidBills: Money?,
)

/** Sum of the end-of-day balances of the accounts in the net worth, one value per day (oldest first). */
@Immutable
data class BalanceTrend(
    val values: List<BigDecimal>,
    val currency: Currency,
) {
    val latest: BigDecimal get() = values.lastOrNull() ?: BigDecimal.ZERO

    /** Last minus first value (0 with fewer than two points). */
    val change: BigDecimal
        get() = if (values.size < 2) BigDecimal.ZERO else values.last() - values.first()
}

/** Income and expense per month, oldest month first; amounts positive. */
@Immutable
data class CashFlowData(
    val months: List<YearMonth>,
    val earned: List<BigDecimal>,
    val spent: List<BigDecimal>,
    val currency: Currency,
) {
    /** Earned minus spent in the last (current) month. */
    val currentNet: BigDecimal
        get() = (earned.lastOrNull() ?: BigDecimal.ZERO) - (spent.lastOrNull() ?: BigDecimal.ZERO)
}

/** One slice of the category donut. [isOther] = the folded "Ostatní" bucket (no id). */
@Immutable
data class CategorySlice(
    val id: String?,
    val name: String,
    val amount: BigDecimal,
    val isOther: Boolean = false,
)

/**
 * Expenses of this month by category in one currency, largest first (the "other" bucket last). Amounts in different
 * currencies are never added up: [omittedCurrencies] lists the codes of the currencies left out (the screen says so).
 */
@Immutable
data class CategoryBreakdown(
    val slices: List<CategorySlice>,
    val total: BigDecimal,
    val currency: Currency,
    val omittedCurrencies: List<String> = emptyList(),
)

/**
 * "Top obchodníci": the largest expense accounts of this month in one currency (the primary one when anything is in
 * it). [InsightRow.share] is the part of all merchants' expenses in [currency]; [more] merchants are not shown and
 * [omittedCurrencies] lists the codes of the currencies left out (never added up).
 */
@Immutable
data class TopMerchants(
    val rows: List<InsightRow>,
    val currency: Currency,
    val more: Int = 0,
    val omittedCurrencies: List<String> = emptyList(),
)

/** Spending of one budget against its limit(s) reaching into this month, all of them whole, in one currency. */
@Immutable
data class BudgetProgress(
    val budgetId: String,
    val name: String,
    /** On all the days of the limits; positive. */
    val spent: BigDecimal,
    /** Positive (or zero). */
    val limit: BigDecimal,
    val currency: Currency,
    /** Left of the limits that are not over (negative when overspent), see BudgetRow. */
    val remaining: BigDecimal = limit - spent,
    /** For which days the limits are when not for exactly this month. */
    val limitPeriod: Period? = null,
) {
    /** spent / limit; infinite when spending against a zero limit. */
    val ratio: Double
        get() = when {
            limit.signum() > 0 -> spent.toDouble() / limit.toDouble()
            spent.signum() > 0 -> Double.POSITIVE_INFINITY
            else -> 0.0
        }

    /** More was spent than all the limits are, whatever is left of those that are not over. */
    val overLimit: Boolean get() = spent > limit

    val overspent: Boolean get() = remaining.signum() < 0
}

/**
 * The "Rozpočty" section: the most consumed budgets with a limit this month ([limited]), a few active budgets without
 * one ([unlimited], offered "Nastavit limit"; [moreUnlimited] more are not shown) and every loaded budget by id, which
 * the limit dialog needs.
 */
@Immutable
data class DashboardBudgets(
    val limited: List<BudgetProgress>,
    val unlimited: List<UnlimitedBudget> = emptyList(),
    val moreUnlimited: Int = 0,
    /** Of all limits (see leftToSpend), negative when overspent; null hides the tile (no budget limits). */
    val leftToSpend: Money? = null,
    val byId: Map<String, Budget> = emptyMap(),
    /** The same budgets on the days of limits for other periods. */
    internal val spending: SpendingOnDays = emptyMap(),
) {
    val isEmpty: Boolean get() = limited.isEmpty() && unlimited.isEmpty()
}

/** The limit sheet for a budget of the card. */
internal fun DashboardUiState.limitRequest(budgetId: String): LimitRequest? {
    val data = budgets.dataOrNull ?: return null
    val currency = data.limited.firstOrNull { it.budgetId == budgetId }?.currency
    return data.byId[budgetId]?.let { limitRequest(it, currency, Period.month(month)) }
}

/**
 * The budget of the [request] as loaded for its month; when the dashboard has moved on to another month meanwhile, the [last]
 * one shown in the sheet: its amount must not end up in the new month. Null: there is nothing to open the sheet with (yet).
 */
internal fun DashboardUiState.budgetIn(request: LimitRequest, last: Budget?): Budget? {
    if (request.shown != Period.month(month)) return last
    val data = budgets.dataOrNull ?: return null
    return data.byId[request.budgetId]?.let { budgetIn(request, it, data.spending) }
}

/** The sheet will not come: the budget was deleted elsewhere, or its month is over and nothing was shown of it. */
internal fun DashboardUiState.isLost(request: LimitRequest, last: Budget?): Boolean =
    budgetIn(request, last) == null && (request.shown != Period.month(month) || budgets is LoadState.Success)

/** An active budget without a limit this month and what was spent in it (null = nothing). */
@Immutable
data class UnlimitedBudget(
    val budgetId: String,
    val name: String,
    val spent: Money?,
)

/** One expected, not yet paid payment of a subscription. [amount] is the average of its min and max (positive). */
@Immutable
data class UpcomingPayment(
    val subscriptionId: String,
    val name: String,
    val date: LocalDate,
    val amount: BigDecimal,
    val currency: Currency,
)
