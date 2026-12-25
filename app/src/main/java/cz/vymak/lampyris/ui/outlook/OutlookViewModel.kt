package cz.vymak.lampyris.ui.outlook

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.regular.loadRegularInputs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.LocalDate

/** What is on screen: [outlook] is for [accountId] and [horizon], which may still be the previous choice. */
@Immutable
data class OutlookView(
    val today: LocalDate,
    /** The accounts to choose from. */
    val accounts: List<Account>,
    val accountId: String?,
    val horizon: Int,
    /** Null: there is no account, see [hasScope], or the history is too short. */
    val outlook: Outlook?,
    val hasScope: Boolean,
    val checks: List<LookBack>,
    /** False: only the free [FREE_HORIZON] days, without the lowest point, a trial purchase and [checks]. */
    val plus: Boolean,
    /** Without Plus: the balance goes lower after the free days than in them. When and how much is not told. */
    val lowerLater: Boolean = false,
    /** Without Plus: there is enough history to say how accurate the outlook would have been. */
    val canLookBack: Boolean = false,
    /** Never from the free days alone: in one week a single rent or salary decides it. */
    val incomeKind: IncomeKind = outlook?.incomeKind ?: IncomeKind.NONE,
)

/** "What if I buy something?", only on screen. */
@Immutable
data class Purchase(val amount: String = "", val day: LocalDate? = null)

@Immutable
data class OutlookUiState(
    /** Null: the everyday accounts together. */
    val accountId: String? = null,
    val horizon: Int = OUTLOOK_HORIZONS.first(),
    val content: LoadState<OutlookView> = LoadState.Loading,
    val purchase: Purchase = Purchase(),
    val refreshing: Boolean = false,
    /** A reload failed while the older data stays. */
    val reloadError: Throwable? = null,
) {
    private val plain: Outlook? get() = content.dataOrNull?.outlook

    /** The price of the trial purchase; null while it is no amount. */
    val purchaseAmount: BigDecimal?
        get() = plain?.let { evaluateAmount(purchase.amount, it.currency.decimals) }?.takeIf { it.signum() > 0 }

    /** The day of the trial purchase: tomorrow at first, never outside the outlook. */
    val purchaseDay: LocalDate?
        get() = plain?.let { outlook -> (purchase.day ?: outlook.days.first().date).coerceIn(outlook.days.first().date, outlook.end.date) }

    /** The outlook with the trial purchase, or null without one. */
    val trial: Outlook?
        get() {
            val amount = purchaseAmount ?: return null
            val day = purchaseDay ?: return null
            return plain?.withPurchase(amount, day)
        }
}

/** Loads everything the outlook is made of once; the accounts and the length then only calculate again. */
class OutlookViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val history: TransactionHistoryStore,
    private val savedState: SavedStateHandle,
    /** Whether Lampyris Plus is open. Nothing is shown before it is known. */
    private val plus: Flow<Boolean>,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _state = MutableStateFlow(
        OutlookUiState(
            accountId = savedState[KEY_ACCOUNT],
            horizon = savedState.get<Int>(KEY_HORIZON)?.takeIf { it in OUTLOOK_HORIZONS } ?: OUTLOOK_HORIZONS.first(),
        ),
    )
    val state: StateFlow<OutlookUiState> = _state.asStateFlow()

    private var source: OutlookSource? = null
    private var plusOpen: Boolean? = null
    private var loadJob: Job? = null
    private var computeJob: Job? = null

    /** Reloads on changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate = ChangeGate(viewModelScope, history.changes, LocalDate::now) { load() }

    init {
        load()
        viewModelScope.launch {
            plus.collect { open ->
                plusOpen = open
                if (!open) setPurchase(Purchase())
                compute()
            }
        }
    }

    fun setAccount(accountId: String?) {
        savedState[KEY_ACCOUNT] = accountId
        _state.update { it.copy(accountId = accountId) }
        compute()
    }

    fun setHorizon(days: Int) {
        savedState[KEY_HORIZON] = days
        _state.update { it.copy(horizon = days) }
        compute()
    }

    fun setPurchase(purchase: Purchase) = _state.update { it.copy(purchase = purchase) }

    fun retry() {
        _state.update { it.copy(content = LoadState.Loading) }
        load()
    }

    fun refresh() {
        _state.update { it.copy(refreshing = true) }
        load(fresh = true)
    }

    fun onReloadErrorShown() = _state.update { it.copy(reloadError = null) }

    private fun load(fresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                source = coroutineScope {
                    val inputs = async { loadRegularInputs(repository, management, history, fresh) }
                    val accounts = async { repository.accounts(AccountListType.ASSET) }
                    val regular = inputs.await()
                    OutlookSource(regular.history, accounts.await(), regular.subscriptions, regular.recurrences, regular.primary)
                }
                compute()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                _state.update {
                    if (it.content is LoadState.Success) it.copy(reloadError = e, refreshing = false) else it.copy(content = LoadState.Error(e), refreshing = false)
                }
            }
        }
    }

    private fun compute() {
        val source = source ?: return
        val plus = plusOpen ?: return
        computeJob?.cancel()
        computeJob = viewModelScope.launch {
            val accounts = outlookAccounts(source.accounts)
            // The chosen account may be gone.
            val accountId = _state.value.accountId?.takeIf { id -> accounts.any { it.id == id } }
            val horizon = if (plus) _state.value.horizon else FREE_HORIZON
            val view = withContext(computation) {
                val scope = outlookScope(accounts, accountId, source.primary)
                val outlook = scope?.let { outlook(source, it, horizon) }
                OutlookView(
                    today = source.history.today,
                    accounts = accounts,
                    accountId = accountId,
                    horizon = horizon,
                    outlook = outlook,
                    hasScope = scope != null,
                    checks = scope?.takeIf { plus }?.let { lookBack(source, it, outlook) }.orEmpty(),
                    plus = plus,
                    lowerLater = !plus && outlook != null && scope.let { outlook(source, it, OUTLOOK_HORIZONS.last()) }.isLowerThan(outlook),
                    canLookBack = !plus && outlook != null && lookBack(source, scope, outlook).isNotEmpty(),
                    incomeKind = (if (plus) outlook else scope?.let { outlook(source, it, OUTLOOK_HORIZONS.first()) })?.incomeKind ?: IncomeKind.NONE,
                )
            }
            _state.update { it.copy(accountId = accountId, content = LoadState.Success(view), refreshing = false) }
        }
    }

    private companion object {
        const val KEY_ACCOUNT = "outlook_account"
        const val KEY_HORIZON = "outlook_horizon"
    }
}

/** Whether the lowest point of the longer outlook comes after the end of [free] and is really lower. */
private fun Outlook?.isLowerThan(free: Outlook): Boolean =
    this != null && lowest.date.isAfter(free.end.date) && lowest.balance < free.lowest.balance
