package cz.vymak.lampyris.ui.rules

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** What a dry run over [period] found: the tested rule or group and the transactions it would change (newest first). */
@androidx.compose.runtime.Immutable
data class RuleTestResult(
    val target: ApplyTarget,
    val transactions: List<TransactionGroup>,
    val period: Period,
)

/**
 * State of [RuleTestScreen].
 *
 * @param isUpdating another period is loading; the old result stays visible, dimmed.
 * @param transientError a failed refresh while a result is shown; shown once in a snackbar.
 */
data class RuleTestUiState(
    val isGroup: Boolean,
    val period: Period,
    val result: LoadState<RuleTestResult> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    val isUpdating: Boolean = false,
    val transientError: Throwable? = null,
)

sealed interface RuleTestEvent {
    data class Message(@StringRes val res: Int, val arg: String? = null) : RuleTestEvent
    data class Failure(val error: Throwable) : RuleTestEvent
}

/**
 * Dry run of a rule ([ruleId]) or of a whole rule group ([groupId]) over a period (GET rules/{id}/test,
 * rule-groups/{id}/test). Nothing is changed unless the user confirms "apply" ([apply]).
 */
class RuleTestViewModel(
    private val management: ManagementRepository,
    repository: FireflyRepository,
    private val ruleId: String?,
    private val groupId: String?,
    today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(
        RuleTestUiState(isGroup = ruleId == null && groupId != null, period = defaultRulePeriod(today())),
    )
    val state: StateFlow<RuleTestUiState> = _state.asStateFlow()

    private val _events = Channel<RuleTestEvent>(Channel.BUFFERED)
    val events: Flow<RuleTestEvent> = _events.receiveAsFlow()

    val apply = RuleApplyController(management, viewModelScope, today)

    private var loadJob: Job? = null

    private enum class LoadMode { INITIAL, REFRESH, UPDATE, SILENT }

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        load(LoadMode.INITIAL)
        changeGate = ChangeGate(viewModelScope, repository.changes) { load(LoadMode.SILENT) }
        viewModelScope.launch {
            apply.results.collect { result ->
                when (result) {
                    is ApplyResult.Done -> {
                        _events.send(RuleTestEvent.Message(R.string.rules_apply_done, result.period.label))
                        // What still matches after the change (often nothing).
                        load(LoadMode.SILENT)
                    }
                    is ApplyResult.Failed -> _events.send(RuleTestEvent.Failure(result.error))
                }
            }
        }
    }

    fun setPeriod(period: Period) {
        if (period == _state.value.period) return
        _state.update { it.copy(period = period) }
        load(LoadMode.UPDATE)
    }

    fun refresh() = load(LoadMode.REFRESH)

    fun retry() = load(LoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    /** "Použít na tyto transakce": confirmation with the count just shown and its period, then the run. */
    fun applyToResults() {
        val s = _state.value
        val result = (s.result as? LoadState.Success)?.data ?: return
        if (s.isUpdating || s.isRefreshing) return
        apply.confirmKnown(result.target, result.period, result.transactions.size)
    }

    private fun load(mode: LoadMode) {
        loadJob?.cancel()
        val period = _state.value.period
        _state.update { s ->
            when (mode) {
                LoadMode.INITIAL -> s.copy(result = LoadState.Loading, isRefreshing = false, isUpdating = false)
                LoadMode.REFRESH -> s.copy(isRefreshing = true)
                LoadMode.UPDATE ->
                    if (s.result is LoadState.Success) s.copy(isUpdating = true) else s.copy(result = LoadState.Loading)
                LoadMode.SILENT -> s
            }
        }
        loadJob = viewModelScope.launch {
            rulesCatching { fetch(period) }
                .onSuccess { result ->
                    _state.update {
                        it.copy(result = LoadState.Success(result), isRefreshing = false, isUpdating = false)
                    }
                }
                .onFailure { e ->
                    _state.update { s ->
                        // A result of another period would pass for one of the chosen period.
                        val hasData = (s.result as? LoadState.Success)?.data?.period == period
                        when {
                            hasData && mode == LoadMode.REFRESH ->
                                s.copy(isRefreshing = false, isUpdating = false, transientError = e)
                            hasData && mode == LoadMode.SILENT -> s.copy(isRefreshing = false, isUpdating = false)
                            else -> s.copy(result = LoadState.Error(e), isRefreshing = false, isUpdating = false)
                        }
                    }
                }
        }
    }

    private suspend fun fetch(period: Period): RuleTestResult {
        val target = loadTarget()
        // A group without active rules makes the server answer 500 ("No rules in this rule group."): skip the call.
        if (target.blocked == ApplyTarget.Blocked.NO_ACTIVE_RULES) return RuleTestResult(target, emptyList(), period)
        val matches = when (target.kind) {
            ApplyTarget.Kind.RULE -> management.testRule(target.id, period.start, period.end)
            ApplyTarget.Kind.GROUP -> management.testRuleGroup(target.id, period.start, period.end)
        }
        // Split groups can come back in pieces; merge them like any paged transaction list.
        val transactions = emptyList<TransactionGroup>().mergePage(matches).sortedByDescending { it.date }
        return RuleTestResult(target, transactions, period)
    }

    private suspend fun loadTarget(): ApplyTarget = when {
        ruleId != null -> ApplyTarget.forRule(management.rule(ruleId))
        groupId != null -> coroutineScope {
            val groups = async { management.ruleGroups() }
            val rules = async { management.rules() }
            val group = groups.await().firstOrNull { it.id == groupId } ?: throw FireflyException.NotFound()
            ApplyTarget.forGroup(group, rules.await())
        }
        else -> throw FireflyException.NotFound()
    }
}
