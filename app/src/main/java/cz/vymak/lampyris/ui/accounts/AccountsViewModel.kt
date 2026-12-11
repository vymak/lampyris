package cz.vymak.lampyris.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The account list types shown as tabs, in tab order. */
val AccountTabs: List<AccountListType> = listOf(
    AccountListType.ASSET,
    AccountListType.EXPENSE,
    AccountListType.REVENUE,
    AccountListType.LIABILITIES,
)

/** State of one tab. */
data class AccountsTabState(
    val accounts: LoadState<List<Account>> = LoadState.Loading,
    /** A pull-to-refresh is running (the previous data stays visible). */
    val isRefreshing: Boolean = false,
    /** The user wants to see inactive accounts of this tab. */
    val showInactive: Boolean = false,
)

data class AccountsUiState(
    /** Tabs that were opened at least once; a missing tab has not been loaded yet. */
    val tabs: Map<AccountListType, AccountsTabState> = emptyMap(),
    /** Primary currency of the server (header totals list it first); null until known. */
    val primaryCurrency: Currency? = null,
    val searchActive: Boolean = false,
    val query: String = "",
    /** A refresh failed while data was already shown: show it once in a snackbar, then call [AccountsViewModel.errorShown]. */
    val transientError: Throwable? = null,
)

/**
 * Accounts of the four tabs. Each tab is loaded the first time it becomes visible ([ensureLoaded]) and then cached;
 * every loaded tab reloads silently when [FireflyRepository.changes] emits.
 */
class AccountsViewModel(
    private val repository: FireflyRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AccountsUiState())
    val state: StateFlow<AccountsUiState> = _state.asStateFlow()

    private val jobs = HashMap<AccountListType, Job>()
    private var currencyJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        loadPrimaryCurrency()
        changeGate = ChangeGate(viewModelScope, repository.changes) {
            loadPrimaryCurrency()
            _state.value.tabs.keys.forEach { type -> load(type, userRefresh = false) }
        }
    }

    /** Loads [type] unless it was loaded (or is loading) already. */
    fun ensureLoaded(type: AccountListType) {
        if (_state.value.tabs.containsKey(type)) return
        updateTab(type) { AccountsTabState() }
        load(type, userRefresh = false)
    }

    /** Pull-to-refresh. */
    fun refresh(type: AccountListType) {
        if (_state.value.primaryCurrency == null) loadPrimaryCurrency()
        load(type, userRefresh = true)
    }

    /** "Zkusit znovu" after a failed first load. */
    fun retry(type: AccountListType) {
        updateTab(type) { it.copy(accounts = LoadState.Loading) }
        load(type, userRefresh = false)
    }

    fun toggleInactive(type: AccountListType) {
        updateTab(type) { it.copy(showInactive = !it.showInactive) }
    }

    fun setSearchActive(active: Boolean) {
        _state.update { it.copy(searchActive = active, query = if (active) it.query else "") }
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun errorShown() {
        _state.update { it.copy(transientError = null) }
    }

    private fun load(type: AccountListType, userRefresh: Boolean) {
        jobs[type]?.cancel()
        if (userRefresh) updateTab(type) { it.copy(isRefreshing = true) }
        jobs[type] = viewModelScope.launch {
            try {
                val accounts = repository.accounts(type)
                updateTab(type) { it.copy(accounts = LoadState.Success(accounts), isRefreshing = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val hasData = _state.value.tabs[type]?.accounts is LoadState.Success
                if (hasData) {
                    updateTab(type) { it.copy(isRefreshing = false) }
                    _state.update { it.copy(transientError = e) }
                } else {
                    updateTab(type) { it.copy(accounts = LoadState.Error(e), isRefreshing = false) }
                }
            }
        }
    }

    private fun loadPrimaryCurrency() {
        currencyJob?.cancel()
        currencyJob = viewModelScope.launch {
            try {
                val currency = repository.primaryCurrency()
                _state.update { it.copy(primaryCurrency = currency) }
            } catch (e: CancellationException) {
                throw e
            } catch (ignored: Exception) {
                // Not essential: totals are then ordered by currency code.
            }
        }
    }

    private inline fun updateTab(type: AccountListType, transform: (AccountsTabState) -> AccountsTabState) {
        _state.update { state ->
            val current = state.tabs[type] ?: AccountsTabState()
            state.copy(tabs = state.tabs + (type to transform(current)))
        }
    }
}
