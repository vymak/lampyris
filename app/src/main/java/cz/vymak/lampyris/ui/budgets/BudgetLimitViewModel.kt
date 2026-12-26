package cz.vymak.lampyris.ui.budgets

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.formatAmountPlain
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/*
 * State and pure logic of [BudgetLimitDialog]: which limit the sheet edits, in which currency, and how the typed
 * amount is checked before it is sent with ManagementRepository.setBudgetLimit.
 */

/**
 * An open limit sheet: whose limit it is and for which days ([periodOfEditedLimit]). They are fixed when it opens and
 * survive the process: once a limit is removed in it, the budget loaded again would give other days while the sheet closes.
 *
 * @param shown the period on the screen at that time.
 */
@Immutable
data class LimitRequest(val budgetId: String, val shown: Period, val period: Period) : Serializable {
    private companion object {
        const val serialVersionUID = 1L
    }
}

/** The sheet for the limit the row of the budget shows in the [shown] period; [currency] is that of the row. */
internal fun limitRequest(budget: Budget, currency: Currency?, shown: Period) =
    LimitRequest(budget.id, shown, periodOfEditedLimit(budget, currency, shown))

internal fun BudgetsData.limitRequest(budgetId: String, shown: Period): LimitRequest? =
    budgetsById[budgetId]?.let { limitRequest(it, primary, shown) }

internal fun BudgetDetailData.limitRequest(shown: Period): LimitRequest = limitRequest(budget, row.currency, shown)

/**
 * [budget], loaded for the period on the screen, as [spending] knows it on the days of the sheet: with everything spent on
 * them and all the limits beside the edited one.
 */
internal fun budgetIn(request: LimitRequest, budget: Budget, spending: SpendingOnDays): Budget =
    spending[request.period]?.get(budget.id) ?: budget

internal fun BudgetsData.budgetIn(request: LimitRequest): Budget? =
    budgetsById[request.budgetId]?.let { budgetIn(request, it, spending) }

internal fun BudgetDetailData.budgetIn(request: LimitRequest): Budget = budgetIn(request, budget, spending)

/** Largest amount Firefly III accepts (IsValidPositiveAmount: below 10019092020). */
internal val MAX_BUDGET_AMOUNT = BigDecimal("10019092020")

/**
 * What the limit sheet shows and edits for one budget in exactly [start]..[end].
 *
 * @param exact the limit with exactly these dates (the one the sheet updates or removes), preferring the primary
 *   currency; null = the sheet creates a new one.
 * @param others limits in [currency] that overlap the period with OTHER dates. Firefly III adds them up with a new
 *   limit for exactly this period, so the sheet warns about them.
 * @param currency currency of the edited limit: the exact limit's, else an overlapping limit's (primary preferred),
 *   else the auto-budget's, else the primary currency, else the currency of the spending; null = unknown (the server then
 *   uses the primary).
 * @param spent spent in the period in [currency], positive.
 * @param autoCurrency of [autoAmount]; [currency] when the source does not say.
 */
@Immutable
data class BudgetLimitInfo(
    val exact: BudgetLimit?,
    val others: List<BudgetLimit>,
    val currency: Currency?,
    val spent: BigDecimal,
    val autoBudget: AutoBudgetType,
    val autoAmount: BigDecimal?,
    val autoCurrency: Currency?,
    val autoPeriod: BudgetPeriod?,
) {
    val hasAutoBudget: Boolean get() = autoBudget != AutoBudgetType.NONE

    /** Rollover and adjusted auto-budgets compute the next period from this one, so a manual change carries over. */
    val autoCarriesOver: Boolean get() = autoBudget == AutoBudgetType.ROLLOVER || autoBudget == AutoBudgetType.ADJUSTED
}

/**
 * The currency of the budget's automatic amount; null without one. The budget only says its code: symbol and decimals
 * come from [known], and until they are known the code stands for the symbol.
 */
internal fun autoBudgetCurrency(budget: Budget, known: List<Currency>): Currency? {
    val hasAmount = budget.autoBudgetAmount != null && AutoBudgetType.fromApi(budget.autoBudgetType) != AutoBudgetType.NONE
    return budget.autoBudgetCurrencyCode?.takeIf { hasAmount }?.let { currencyWithCode(it, known) }
}

private fun currencyWithCode(code: String, known: List<Currency>): Currency =
    known.firstOrNull { it.code == code } ?: Currency(id = "", code = code, symbol = code)

/**
 * @param typed the currency the user already typed an amount in. It is the only one then, also when its limit is gone
 *   meanwhile.
 */
internal fun budgetLimitInfo(
    budget: Budget,
    start: LocalDate,
    end: LocalDate,
    primary: Currency?,
    autoCurrency: Currency? = null,
    typed: Currency? = null,
): BudgetLimitInfo {
    val overlapping = budget.limits.filter {
        !it.end.isBefore(start) && !it.start.isAfter(end) && (typed == null || it.currency.code == typed.code)
    }
    val exactAll = overlapping.filter { it.start == start && it.end == end }
    val exact = exactAll.firstOrNull { it.currency.code == primary?.code } ?: exactAll.firstOrNull()
    val currency = typed
        ?: exact?.currency
        ?: overlapping.firstOrNull { it.currency.code == primary?.code }?.currency
        ?: overlapping.firstOrNull()?.currency
        // A limit in another currency than the auto-budget's would take the place of the automatic one.
        ?: autoCurrency
        ?: primary
        ?: budget.spent.firstOrNull { it.amount.signum() != 0 }?.currency
    val others = overlapping.filter { limit ->
        limit !== exact && (limit.start != start || limit.end != end) && limit.currency.code == currency?.code
    }
    val spent = exact?.spent?.abs()
        ?: budget.spent
            .filter { currency == null || it.currency.code == currency.code }
            .fold(BigDecimal.ZERO) { acc, money -> acc.add(money.amount.abs()) }
    return BudgetLimitInfo(
        exact = exact,
        others = others,
        currency = currency,
        spent = spent,
        autoBudget = AutoBudgetType.fromApi(budget.autoBudgetType),
        autoAmount = budget.autoBudgetAmount,
        autoCurrency = autoCurrency ?: currency,
        autoPeriod = BudgetPeriod.fromApi(budget.autoBudgetPeriod),
    )
}

/**
 * What the user did in the limit sheet so far. [text] is the amount they typed or picked, null = untouched (the stored
 * limit is shown). [currencyCode] is the currency the sheet showed at that moment: the primary currency is loaded
 * after the sheet opens and may lead to another limit, but an amount meant in euros must not end up in the limit in
 * korunas.
 */
@Immutable
data class LimitEntry(val text: String? = null, val currencyCode: String? = null) {
    /** The entry after an action of the user in the currency [shown]; the first one decides. */
    fun touched(shown: Currency?, text: String? = this.text): LimitEntry =
        LimitEntry(text = text, currencyCode = currencyCode ?: shown?.code)
}

/** The currencies known without asking for all of them. */
private fun knownCurrencies(budget: Budget, primary: Currency?): List<Currency> =
    listOfNotNull(primary) + budget.limits.map { it.currency } + budget.spent.map { it.currency }

/** What the limit sheet shows: the limit it edits and the amount in the field, always in [BudgetLimitInfo.currency]. */
@Immutable
data class LimitSheetContent(val info: BudgetLimitInfo, val text: String)

internal fun limitSheetContent(
    budget: Budget,
    start: LocalDate,
    end: LocalDate,
    primary: Currency?,
    entry: LimitEntry,
    currencies: List<Currency> = emptyList(),
): LimitSheetContent {
    val known = knownCurrencies(budget, primary) + currencies
    val typed = entry.currencyCode?.let { currencyWithCode(it, known) }
    val info = budgetLimitInfo(budget, start, end, primary, autoBudgetCurrency(budget, known), typed)
    val text = entry.text ?: info.exact?.let { formatAmountPlain(it.amount, it.currency.decimals) }.orEmpty()
    return LimitSheetContent(info, text)
}

/** Result of checking a typed amount (of a limit or an auto-budget). */
sealed interface AmountInput {
    data object Blank : AmountInput
    data object Invalid : AmountInput
    data object Negative : AmountInput
    data object Zero : AmountInput
    data object TooLarge : AmountInput
    data class TooManyDecimals(val maxDecimals: Int) : AmountInput
    data class Valid(val amount: BigDecimal) : AmountInput
}

/** Checks [text] as a positive amount with at most [decimals] decimals (Czech or international separators). */
internal fun parseAmountInput(text: String, decimals: Int): AmountInput {
    if (text.isBlank()) return AmountInput.Blank
    val maxDecimals = decimals.coerceIn(0, 12)
    val amount = evaluateAmount(text, maxFractionDigits = maxDecimals) ?: return AmountInput.Invalid
    return when {
        amount.signum() < 0 -> AmountInput.Negative
        amount.signum() == 0 -> AmountInput.Zero
        amount.stripTrailingZeros().scale() > maxDecimals -> AmountInput.TooManyDecimals(maxDecimals)
        amount >= MAX_BUDGET_AMOUNT -> AmountInput.TooLarge
        else -> AmountInput.Valid(amount)
    }
}

/** The period just before [start]..[end] with the same shape (the previous month for a month); null if invalid. */
internal fun previousPeriod(start: LocalDate, end: LocalDate): Period? =
    if (end.isBefore(start)) null else Period(start, end).shift(-1)

/** A save started by one opening of the sheet ([session]); stale results of earlier openings are ignored. */
@Immutable
data class LimitSaveState(
    val session: String,
    val saving: Boolean = false,
    val done: Boolean = false,
    val error: Throwable? = null,
)

/**
 * @param primary the primary currency once loaded.
 * @param currencies all currencies, loaded only when the automatic amount is in one that nothing else tells about.
 * @param currenciesLoaded both are there, or could not be loaded: the sheet then falls back to what it knows.
 * @param previousLimits limits of the budget with exactly the dates of the previous period (one per currency);
 *   null while loading or when they could not be loaded (the "like last month" chip is then hidden).
 */
data class BudgetLimitUiState(
    val primary: Currency? = null,
    val currencies: List<Currency> = emptyList(),
    val currenciesLoaded: Boolean = false,
    val previousLimits: List<BudgetLimit>? = null,
    val save: LimitSaveState? = null,
)

/**
 * Backs [BudgetLimitDialog] for one budget and period. It survives configuration changes, so a running save is not
 * cancelled by a rotation; one instance serves every opening of the sheet for the same budget and period, each
 * opening identified by its own session id.
 */
class BudgetLimitViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val budget: Budget,
    private val start: LocalDate,
    private val end: LocalDate,
) : ViewModel() {

    private val _state = MutableStateFlow(BudgetLimitUiState())
    val state: StateFlow<BudgetLimitUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val primary = try {
                repository.primaryCurrency()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // the limit's own currency or the server's primary currency is used instead
            }
            val auto = autoBudgetCurrency(budget, emptyList())
            val currencies = if (auto == null || knownCurrencies(budget, primary).any { it.code == auto.code }) {
                emptyList()
            } else {
                try {
                    management.currencies()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList() // the code stands for the symbol
                }
            }
            _state.update { it.copy(primary = primary, currencies = currencies, currenciesLoaded = true) }
        }
        viewModelScope.launch {
            val previous = previousPeriod(start, end) ?: return@launch
            val limits = try {
                repository.budgets(previous.start, previous.end)
                    .firstOrNull { it.id == budget.id }
                    ?.limits
                    ?.filter { it.start == previous.start && it.end == previous.end && it.amount.signum() > 0 }
                    .orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // optional suggestion only
            }
            _state.update { it.copy(previousLimits = limits) }
        }
    }

    /**
     * Sets ([amount] > 0) or removes ([amount] null) the limit of exactly the period in [currencyCode] (null = the
     * server's primary currency). Ignored while another save runs.
     */
    fun save(session: String, amount: BigDecimal?, currencyCode: String?) {
        if (_state.value.save?.saving == true) return
        _state.update { it.copy(save = LimitSaveState(session = session, saving = true)) }
        viewModelScope.launch {
            try {
                management.setBudgetLimit(budget.id, start, end, amount, currencyCode)
                _state.update { it.copy(save = LimitSaveState(session = session, done = true)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(save = LimitSaveState(session = session, error = e)) }
            }
        }
    }

    /** The user edited the amount after an error: hide the error of [session]. */
    fun clearError(session: String) {
        _state.update { s ->
            val save = s.save
            if (save != null && save.session == session && save.error != null) s.copy(save = null) else s
        }
    }
}
