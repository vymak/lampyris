package cz.vymak.lampyris.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.budgets.AsOf
import cz.vymak.lampyris.ui.budgets.loadMonthSpending
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.spending.SpendingPaceData
import cz.vymak.lampyris.ui.spending.loadWithdrawals
import cz.vymak.lampyris.ui.spending.spendingPaceData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/**
 * Loads the dashboard: every [DashboardSection] concurrently and independently (one failing endpoint only fails its
 * own section). Reloads silently when [FireflyRepository.changes] emits (after a write or a connection change) and
 * when the app comes back on a new day. [extras] provides the "Top obchodníci" insight.
 */
class DashboardViewModel(
    private val repository: FireflyRepository,
    private val settingsRepository: SettingsRepository,
    private val extras: ExtrasRepository,
    private val clock: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val mutableState = MutableStateFlow(DashboardUiState(today = clock()))
    val state: StateFlow<DashboardUiState> = mutableState.asStateFlow()

    private var loadJob: Job? = null
    private val sectionJobs = mutableMapOf<DashboardSection, Job>()

    /**
     * The spending pace card pages through two months of withdrawals: it is loaded only once the card has been shown
     * ([onPaceShown]) and from then on with every reload.
     */
    private var paceRequested = false

    private enum class LoadMode { INITIAL, PULL, SILENT }

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.hideAmounts }
                .distinctUntilChanged()
                .collect { hide -> mutableState.update { it.copy(hideAmounts = hide) } }
        }
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.paceExcludesSubscriptions }
                .distinctUntilChanged()
                .collect { exclude -> mutableState.update { it.copy(paceExcludesSubscriptions = exclude) } }
        }
        changeGate = ChangeGate(viewModelScope, repository.changes) { load(LoadMode.SILENT) }
        load(LoadMode.INITIAL)
    }

    /** Pull-to-refresh: reloads every section and keeps the shown data while loading. */
    fun refresh() = load(LoadMode.PULL)

    /** Reloads one section that failed (shows its loading state). */
    fun retry(section: DashboardSection) {
        sectionJobs.remove(section)?.cancel()
        mutableState.update { it.withLoading(section) }
        val date = mutableState.value.today
        sectionJobs[section] = viewModelScope.launch {
            val primary = async { primaryCurrencyOrNull() }
            loadSection(section, date, primary, keepDataOnError = false)
        }
    }

    /** Called when the screen is resumed: the month and "today" move on when the date changed in the background. */
    fun onResumed() {
        if (clock() != mutableState.value.today) load(LoadMode.SILENT)
    }

    fun toggleHideAmounts() {
        val hide = !mutableState.value.hideAmounts
        mutableState.update { it.copy(hideAmounts = hide) } // optimistic; the settings flow confirms it
        viewModelScope.launch {
            try {
                settingsRepository.setHideAmounts(hide)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(hideAmounts = !hide, refreshError = e) }
            }
        }
    }

    /** The spending pace card came into view: load it once (later reloads include it). */
    fun onPaceShown() {
        if (paceRequested) return
        paceRequested = true
        retry(DashboardSection.SPENDING_PACE)
    }

    /** "Bez předplatného" on the pace card; the data has both variants, so nothing is reloaded. */
    fun setPaceExcludesSubscriptions(exclude: Boolean) {
        mutableState.update { it.copy(paceExcludesSubscriptions = exclude) } // optimistic; the settings flow confirms it
        viewModelScope.launch {
            try {
                settingsRepository.setPaceExcludesSubscriptions(exclude)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not stored: the switch still applies until the app is restarted.
            }
        }
    }

    /** The snackbar showed [DashboardUiState.refreshError]. */
    fun consumeRefreshError() {
        mutableState.update { it.copy(refreshError = null) }
    }

    private fun load(requested: LoadMode) {
        loadJob?.cancel()
        sectionJobs.values.forEach { it.cancel() }
        sectionJobs.clear()
        val date = clock()
        // The title moves on to the new month at once: a failed reload must not leave last month's figures below it.
        val mode = if (YearMonth.from(date) != YearMonth.from(mutableState.value.today)) LoadMode.INITIAL else requested
        mutableState.update { current ->
            val base = current.copy(today = date, isRefreshing = mode == LoadMode.PULL, isLoading = true)
            if (mode == LoadMode.INITIAL) base.withAllLoading() else base
        }
        loadJob = viewModelScope.launch {
            val primary = async { primaryCurrencyOrNull() }
            val sections = DashboardSection.entries.filter { it != DashboardSection.SPENDING_PACE || paceRequested }
            val hiddenErrors = sections.map { section ->
                async { loadSection(section, date, primary, keepDataOnError = mode != LoadMode.INITIAL) }
            }.awaitAll()
            val error = hiddenErrors.firstOrNull { it != null }
            mutableState.update { it.copy(isRefreshing = false, isLoading = false, refreshError = error ?: it.refreshError) }
        }
    }

    private suspend fun primaryCurrencyOrNull(): Currency? = try {
        repository.primaryCurrency()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null // every section reports its own error; entries then fall back to their first currency
    }

    /** Loads one section into the state. Returns the error of a failed refresh that kept the old data, else null. */
    private suspend fun loadSection(
        section: DashboardSection,
        date: LocalDate,
        primary: Deferred<Currency?>,
        keepDataOnError: Boolean,
    ): Throwable? {
        val month = YearMonth.from(date)
        val monthStart = month.atDay(1)
        val monthEnd = month.atEndOfMonth()
        val keep = keepDataOnError
        return when (section) {
            DashboardSection.SUMMARY ->
                runSection<SummaryData>(keep, { it.summary }, { copy(summary = it) }) {
                    loadSummary(repository, date) { primary.await() }
                }
            DashboardSection.BALANCE_TREND ->
                runSection<BalanceTrend?>(keep, { it.balanceTrend }, { copy(balanceTrend = it) }) {
                    loadTrend(repository, date) { primary.await() }
                }
            DashboardSection.ACCOUNTS ->
                runSection<List<Account>>(keep, { it.accounts }, { copy(accounts = it) }) {
                    val all = repository.accounts(AccountListType.ASSET)
                    mutableState.update { it.copy(hasAccounts = all.isNotEmpty()) }
                    dashboardAccounts(all)
                }
            DashboardSection.CASH_FLOW ->
                runSection<CashFlowData?>(keep, { it.cashFlow }, { copy(cashFlow = it) }) {
                    val first = month.minusMonths((CASH_FLOW_MONTHS - 1).toLong()).atDay(1)
                    // The whole month like the tiles above: with payments entered ahead both say the same.
                    cashFlowData(repository.incomeExpenseHistory(first, monthEnd, ChartPeriod.MONTH), month)
                }
            DashboardSection.SPENDING_PACE ->
                runSection<SpendingPaceData?>(keep, { it.spendingPace }, { copy(spendingPace = it) }) {
                    val loaded = loadWithdrawals(repository, month.minusMonths(1).atDay(1), date)
                    spendingPaceData(loaded.groups, date, primary.await(), loaded.complete).takeIf { !it.all.isEmpty }
                }
            DashboardSection.CATEGORIES ->
                runSection<CategoryBreakdown?>(keep, { it.categories }, { copy(categories = it) }) {
                    categoryBreakdown(repository.expensesByCategory(monthStart, monthEnd), primary.await())
                }
            DashboardSection.TOP_MERCHANTS ->
                runSection<TopMerchants?>(keep, { it.topMerchants }, { copy(topMerchants = it) }) {
                    topMerchants(extras.expensesByCounterparty(monthStart, monthEnd), primary.await())
                }
            DashboardSection.BUDGETS ->
                runSection<DashboardBudgets>(keep, { it.budgets }, { copy(budgets = it) }) {
                    val period = Period(monthStart, monthEnd)
                    val budgets = repository.budgets(monthStart, monthEnd)
                    dashboardBudgets(budgets, primary.await(), period, AsOf(date, loadMonthSpending(repository, budgets, period, date)))
                }
            DashboardSection.UPCOMING ->
                runSection<List<UpcomingPayment>>(keep, { it.upcoming }, { copy(upcoming = it) }) {
                    val end = date.plusDays(UPCOMING_DAYS)
                    upcomingPayments(repository.subscriptions(date, end), date, end)
                }
            DashboardSection.RECENT ->
                runSection<List<TransactionGroup>>(keep, { it.recent }, { copy(recent = it) }) {
                    recentTransactions(repository.transactions(page = 1).items)
                }
        }
    }

    private suspend fun <T> runSection(
        keepDataOnError: Boolean,
        read: (DashboardUiState) -> LoadState<T>,
        write: DashboardUiState.(LoadState<T>) -> DashboardUiState,
        fetch: suspend () -> T,
    ): Throwable? {
        val result: Result<T> = try {
            Result.success(fetch())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        var hiddenError: Throwable? = null
        mutableState.update { current ->
            hiddenError = null
            val old = read(current)
            val next: LoadState<T> = result.fold(
                onSuccess = { LoadState.Success(it) },
                onFailure = { error ->
                    if (keepDataOnError && old is LoadState.Success) {
                        hiddenError = error
                        old
                    } else {
                        LoadState.Error(error)
                    }
                },
            )
            current.write(next)
        }
        return hiddenError
    }
}

/** The newest groups of the first page; a group can repeat across pages, so dedupe by id. */
internal fun recentTransactions(items: List<TransactionGroup>): List<TransactionGroup> =
    items.distinctBy { it.id }.take(RECENT_TRANSACTIONS)

private fun DashboardUiState.withAllLoading(): DashboardUiState = copy(
    summary = LoadState.Loading,
    balanceTrend = LoadState.Loading,
    accounts = LoadState.Loading,
    cashFlow = LoadState.Loading,
    spendingPace = LoadState.Loading,
    categories = LoadState.Loading,
    topMerchants = LoadState.Loading,
    budgets = LoadState.Loading,
    upcoming = LoadState.Loading,
    recent = LoadState.Loading,
)

private fun DashboardUiState.withLoading(section: DashboardSection): DashboardUiState = when (section) {
    DashboardSection.SUMMARY -> copy(summary = LoadState.Loading)
    DashboardSection.BALANCE_TREND -> copy(balanceTrend = LoadState.Loading)
    DashboardSection.ACCOUNTS -> copy(accounts = LoadState.Loading)
    DashboardSection.CASH_FLOW -> copy(cashFlow = LoadState.Loading)
    DashboardSection.SPENDING_PACE -> copy(spendingPace = LoadState.Loading)
    DashboardSection.CATEGORIES -> copy(categories = LoadState.Loading)
    DashboardSection.TOP_MERCHANTS -> copy(topMerchants = LoadState.Loading)
    DashboardSection.BUDGETS -> copy(budgets = LoadState.Loading)
    DashboardSection.UPCOMING -> copy(upcoming = LoadState.Loading)
    DashboardSection.RECENT -> copy(recent = LoadState.Loading)
}
