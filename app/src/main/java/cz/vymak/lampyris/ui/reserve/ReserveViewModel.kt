package cz.vymak.lampyris.ui.reserve

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.regular.loadRegularInputs
import cz.vymak.lampyris.ui.regular.regularPayments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

/** The fund as chosen. */
@Immutable
data class ReserveView(
    val data: ReserveData,
    val excluded: Set<String>,
    /** Null without a whole month with expenses. */
    val reserve: Reserve?,
    val goalMonths: Int,
    val goal: GoalProgress?,
)

@Immutable
data class ReserveUiState(
    val content: LoadState<ReserveView> = LoadState.Loading,
    val refreshing: Boolean = false,
    /** A reload failed while the older data stays. */
    val reloadError: Throwable? = null,
)

/** Loads what the emergency fund needs; its accounts and goal are kept on the device and change without another load. */
class ReserveViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val history: TransactionHistoryStore,
    private val preferences: InsightPreferences,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val loaded = MutableStateFlow<LoadState<ReserveData>>(LoadState.Loading)
    private val screen = MutableStateFlow(ReserveUiState())
    private var loadJob: Job? = null

    val state: StateFlow<ReserveUiState> = combine(loaded, preferences.choices, screen) { loaded, choices, screen ->
        val content = when (loaded) {
            LoadState.Loading -> LoadState.Loading
            is LoadState.Error -> loaded
            is LoadState.Success -> {
                val reserve = reserve(loaded.data, choices.excludedAccounts)
                val months = choices.goalMonths ?: DEFAULT_GOAL
                LoadState.Success(
                    ReserveView(loaded.data, choices.excludedAccounts, reserve, months, reserve?.let { goalProgress(it, months) }),
                )
            }
        }
        screen.copy(content = content)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ReserveUiState())

    /** Reloads on changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate = ChangeGate(viewModelScope, history.changes, today) { load() }

    init {
        load()
    }

    fun retry() {
        loaded.value = LoadState.Loading
        load()
    }

    fun refresh() {
        screen.update { it.copy(refreshing = true) }
        load(fresh = true)
    }

    fun onReloadErrorShown() = screen.update { it.copy(reloadError = null) }

    fun setGoal(months: Int) {
        store { it.copy(goalMonths = months) }
    }

    fun setIncluded(accountId: String, included: Boolean) {
        store { it.copy(excludedAccounts = if (included) it.excludedAccounts - accountId else it.excludedAccounts + accountId) }
    }

    /** What cannot be stored does not change on the screen either; it follows the stored choices. */
    private fun store(change: (InsightChoices) -> InsightChoices) {
        viewModelScope.launch {
            try {
                preferences.update(change)
            } catch (_: IOException) {
                // The switch stays as it was.
            }
        }
    }

    private fun load(fresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val now = today()
                val months = reserveMonths(now)
                val data = coroutineScope {
                    val inputs = async { loadRegularInputs(repository, management, history, fresh) }
                    val accounts = async { repository.accounts(AccountListType.ASSET) }
                    val totals = async {
                        repository.incomeExpenseHistory(months.first().period.start, months.last().period.end, ChartPeriod.MONTH)
                    }
                    val regular = inputs.await()
                    val (accountList, totalList) = accounts.await() to totals.await()
                    withContext(computation) {
                        val payments = regularPayments(
                            entries = regular.history.entries,
                            subscriptions = regular.subscriptions,
                            recurrences = regular.recurrences,
                            asOf = regular.history.today,
                            until = regular.history.today,
                            empty = accountList.filter { (it.balance - it.virtualBalance).signum() == 0 }.mapTo(HashSet()) { it.id },
                        ).payments
                        reserveData(accountList, totalList, payments, regular.primary, now)
                    }
                }
                loaded.value = LoadState.Success(data)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                if (loaded.value is LoadState.Success) screen.update { it.copy(reloadError = e) } else loaded.value = LoadState.Error(e)
            }
            screen.update { it.copy(refreshing = false) }
        }
    }
}
