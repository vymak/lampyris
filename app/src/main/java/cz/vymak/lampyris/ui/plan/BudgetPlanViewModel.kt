package cz.vymak.lampyris.ui.plan

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.budgets.AmountInput
import cz.vymak.lampyris.ui.budgets.parseAmountInput
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

@Immutable
data class PlanData(
    val today: LocalDate,
    val primary: Currency,
    /** [pastMonths] of [today]. */
    val past: List<Period>,
    /** [plannableMonths] of [today]. */
    val months: List<Period>,
    val rows: List<PlanRow>,
    /** null: no income in the past months, or it could not be loaded (the plan works without it). */
    val averageIncome: BigDecimal?,
    /** The limits of the automatic budgets are made in the phone, not on a server. */
    val ownLedger: Boolean = false,
)

/** Budget reads at a time; each is two requests. */
private const val LOAD_CONCURRENCY = 2

/**
 * Every limit of the plannable months with one range, the spending of the past months month by month (the server adds
 * a budget's spending up over the asked range), and the income for the average.
 */
internal suspend fun loadPlan(repository: FireflyRepository, today: LocalDate, ownLedger: Boolean): PlanData = coroutineScope {
    val past = pastMonths(today)
    val months = plannableMonths(today)
    val whole = past.dropLast(1)
    val semaphore = Semaphore(LOAD_CONCURRENCY)
    val primary = async { repository.primaryCurrency() }
    val income = async {
        try {
            repository.incomeExpenseHistory(whole.first().start, whole.last().end, ChartPeriod.MONTH)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }
    val budgets = (listOf(Period(months.first().start, months.last().end)) + past)
        .map { range -> async { semaphore.withPermit { repository.budgets(range.start, range.end) } } }
        .awaitAll()
    PlanData(
        today = today,
        primary = primary.await(),
        past = past,
        months = months,
        rows = planRows(budgets.first(), months, past.zip(budgets.drop(1), ::PastBudgets), primary.await(), today, ownLedger),
        averageIncome = averageIncome(income.await(), whole, primary.await()),
        ownLedger = ownLedger,
    )
}

/** Limits written so far. */
data class PlanProgress(val done: Int, val total: Int)

/** A limit the server refused (or did not answer about); it stays typed in. */
data class PlanFailure(val change: PlanChange, val error: Throwable)

/** Why nothing was written at all. */
sealed interface PlanRefusal {
    /** A limit was changed elsewhere since the plan was loaded. */
    data object Changed : PlanRefusal

    data class Failed(val error: Throwable) : PlanRefusal
}

/** One-shot messages for the snackbar. */
sealed interface PlanNotice {
    data class Saved(val count: Int) : PlanNotice
    data object NothingToFill : PlanNotice
}

@Immutable
data class BudgetPlanUiState(
    val content: LoadState<PlanData> = LoadState.Loading,
    val edits: PlanEdits = emptyMap(),
    /** First day of the shown month; one that cannot be planned (any more) means the next month. */
    val monthStart: LocalDate? = null,
    /** The user's own number for the expected income. */
    val ownIncome: BigDecimal? = null,
    /** Only while the income is being typed; otherwise its field shows [income]. */
    val incomeText: String? = null,
    /** The question that lists the changes is open. */
    val confirming: Boolean = false,
    /** While the limits are being written and read again. */
    val progress: PlanProgress? = null,
    val stopping: Boolean = false,
    val failures: List<PlanFailure> = emptyList(),
    val refusal: PlanRefusal? = null,
    /** What is shown may be out of date. */
    val reloadError: Throwable? = null,
    val notice: PlanNotice? = null,
) {
    private val data: PlanData? get() = content.dataOrNull

    /** Index of the shown month in [PlanData.months]; 0 is the current one. */
    val monthIndex: Int
        get() = data?.months?.indexOfFirst { it.start == monthStart }?.takeIf { it >= 0 } ?: 1

    val busy: Boolean get() = progress != null

    val changes: List<PlanChange> by lazy(LazyThreadSafetyMode.NONE) {
        data?.let { planChanges(it.rows, it.months, edits) }.orEmpty()
    }

    val problem: PlanProblem? by lazy(LazyThreadSafetyMode.NONE) {
        data?.let { planProblem(it.rows, it.months, edits) }
    }

    /** Something typed is not stored. Restored texts count already before the plan is loaded. */
    val dirty: Boolean get() = if (data == null) edits.isNotEmpty() else changes.isNotEmpty() || problem != null

    val canSave: Boolean get() = changes.isNotEmpty() && problem == null && !busy

    /** What the plan counts with: the user's own number, else the average; null without both. */
    val income: BigDecimal? get() = ownIncome ?: data?.averageIncome
}

/**
 * "Plánování rozpočtů": the limits of the coming months, typed or filled for a whole month. Nothing is written before
 * the user confirms the list of changes ([confirm]); then limit by limit, as Firefly III has no call for more of them.
 * What was typed survives process death in [savedState].
 */
class BudgetPlanViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val settings: SettingsRepository,
    private val savedState: SavedStateHandle,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(
        BudgetPlanUiState(
            edits = savedState.get<ArrayList<String>>(KEY_EDITS).orEmpty().chunked(2).associate { (key, text) -> key to text },
            monthStart = savedState.get<String>(KEY_MONTH)?.let(LocalDate::parse),
        ),
    )
    val state: StateFlow<BudgetPlanUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var stopRequested = false

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        viewModelScope.launch {
            settings.settings.map { it.plannedIncome }.distinctUntilChanged()
                .collect { income -> _state.update { it.copy(ownIncome = income) } }
        }
        load()
        changeGate = ChangeGate(viewModelScope, repository.changes) {
            // Every stored limit says so; while a plan is being saved, it is read again after the last one.
            if (!_state.value.busy) load()
        }
    }

    fun retry() {
        _state.update { it.copy(content = LoadState.Loading) }
        load()
    }

    /** Reads the limits again without hiding what is shown. */
    fun reload() {
        if (!_state.value.busy) load()
    }

    /** A plan already shown stays while it is read again and when that fails. */
    private fun load(): Job {
        loadJob?.cancel()
        return viewModelScope.launch {
            try {
                val ownLedger = settings.settings.first().connectionMode != ConnectionMode.SERVER
                val data = loadPlan(repository, today(), ownLedger)
                _state.update {
                    it.copy(
                        content = LoadState.Success(data),
                        // Kept from now on: the next month is another one once the running month is over.
                        monthStart = it.monthStart ?: data.months[1].start,
                        reloadError = null,
                    )
                }
                // What has been stored is no change any more.
                setEdits(pruneEdits(data.rows, data.months, _state.value.edits))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    if (it.content is LoadState.Success) it.copy(reloadError = e) else it.copy(content = LoadState.Error(e))
                }
            }
        }.also { loadJob = it }
    }

    /** The running month may have ended while the app was in the background. */
    fun onShown() {
        val shown = _state.value.content.dataOrNull ?: return
        if (YearMonth.from(shown.today) != YearMonth.from(today())) reload()
    }

    // ---- What the user says ----

    fun moveMonth(step: Int) {
        val state = _state.value
        val data = state.content.dataOrNull ?: return
        val month = data.months.getOrNull(state.monthIndex + step) ?: return
        if (state.busy) return
        savedState[KEY_MONTH] = month.start.toString()
        _state.update { it.copy(monthStart = month.start) }
    }

    fun edit(row: PlanRow, month: Period, text: String) {
        if (_state.value.busy) return
        clearResult()
        setEdits(_state.value.edits + (cellKey(row.id, month) to text))
    }

    /** Leaving a field: the number in its usual form ("120+85" becomes its sum). */
    fun commit(row: PlanRow, month: Period) {
        val state = _state.value
        val data = state.content.dataOrNull ?: return
        val key = cellKey(row.id, month)
        if (state.busy || key !in state.edits) return
        val value = cellValue(row, month, state.edits)
        if (value.problem != null) return
        val edits = state.edits + (key to value.amount?.let { limitText(it, row.currency) }.orEmpty())
        // More decimals than the usual form has: what was typed stays.
        if (!cellValue(row, month, edits).amount.sameAs(value.amount)) return
        setEdits(pruneEdits(data.rows, data.months, edits))
    }

    fun discard() {
        if (_state.value.busy) return
        clearResult()
        setEdits(emptyMap())
    }

    /** New limits for the whole shown month. */
    fun fill(source: FillSource) {
        val state = _state.value
        val data = state.content.dataOrNull ?: return
        if (state.busy) return
        val month = data.months[state.monthIndex]
        val filled = fillMonth(data.rows, data.months, state.edits, month, source)
        if (filled.isEmpty()) {
            _state.update { it.copy(notice = PlanNotice.NothingToFill) }
            return
        }
        clearResult()
        val texts = data.rows.mapNotNull { row ->
            val key = cellKey(row.id, month)
            filled[key]?.let { key to limitText(it, row.currency) }
        }
        setEdits(pruneEdits(data.rows, data.months, state.edits + texts))
    }

    /** Typing the expected income: a valid number is kept in the settings, an emptied field means the average. */
    fun setIncome(text: String) {
        val primary = _state.value.content.dataOrNull?.primary ?: return
        _state.update { it.copy(incomeText = text) }
        when (val input = parseAmountInput(text, primary.decimals)) {
            is AmountInput.Valid -> storeIncome(input.amount)
            AmountInput.Blank -> storeIncome(null)
            else -> Unit
        }
    }

    fun commitIncome() = _state.update { it.copy(incomeText = null) }

    fun useAverageIncome() {
        commitIncome()
        storeIncome(null)
    }

    private fun storeIncome(amount: BigDecimal?) {
        val previous = _state.value.ownIncome
        _state.update { it.copy(ownIncome = amount) } // optimistic; the settings flow confirms it
        viewModelScope.launch {
            try {
                settings.setPlannedIncome(amount)
            } catch (_: IOException) {
                _state.update { if (it.ownIncome == amount) it.copy(ownIncome = previous) else it }
            }
        }
    }

    private fun clearResult() = _state.update { it.copy(failures = emptyList(), refusal = null) }

    private fun setEdits(edits: PlanEdits) {
        savedState[KEY_EDITS] = ArrayList(edits.flatMap { (key, text) -> listOf(key, text) })
        _state.update { it.copy(edits = edits) }
    }

    fun onNoticeShown() = _state.update { it.copy(notice = null) }

    // ---- Writing ----

    fun askToSave() = _state.update { if (it.canSave) it.copy(confirming = true) else it }

    fun dismissQuestion() = _state.update { it.copy(confirming = false) }

    /** Writes the listed changes. */
    fun confirm() {
        val shown = _state.value
        val data = shown.content.dataOrNull ?: return
        if (!shown.confirming || !shown.canSave) return
        val changes = shown.changes
        stopRequested = false
        loadJob?.cancel()
        clearResult()
        _state.update { it.copy(confirming = false, progress = PlanProgress(0, changes.size)) }
        viewModelScope.launch {
            val refusal = checkUnchanged(data, changes)
            var saved = 0
            val failures = ArrayList<PlanFailure>()
            if (refusal == null) {
                for ((index, change) in changes.withIndex()) {
                    if (stopRequested) break
                    try {
                        management.setBudgetLimit(
                            budgetId = change.budgetId,
                            start = change.month.start,
                            end = change.month.end,
                            amount = change.to,
                            currencyCode = change.currency.code,
                        )
                        saved++
                        // Also when the plan cannot be read again, what is stored is no open change.
                        onStored(change)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Without a connection the rest would fail the same way: it was not saved either.
                        val disconnected = e is FireflyException.Network || e is FireflyException.Unauthorized
                        val lost = if (disconnected) changes.drop(index) else listOf(change)
                        failures += lost.map { PlanFailure(it, e) }
                        if (disconnected) break
                    }
                    _state.update { it.copy(progress = PlanProgress(saved + failures.size, changes.size)) }
                }
            }
            // Busy until the written state is read again, so nothing is decided on the old one.
            load().join()
            _state.update {
                // Only the answer to a limit got lost when the plan now has it.
                val open = failures.filter { failure -> it.reloadError != null || failure.change.key in it.edits }
                val stored = saved + failures.size - open.size
                it.copy(
                    progress = null,
                    stopping = false,
                    refusal = refusal,
                    failures = open,
                    notice = if (stored == changes.size) PlanNotice.Saved(stored) else it.notice,
                )
            }
        }
    }

    private fun onStored(change: PlanChange) {
        val data = _state.value.content.dataOrNull ?: return
        val stored = data.copy(rows = data.rows.withStored(change))
        _state.update { it.copy(content = LoadState.Success(stored)) }
        setEdits(_state.value.edits - change.key)
    }

    /** The plan may have been open for long: what was changed elsewhere meanwhile is not overwritten unseen. */
    private suspend fun checkUnchanged(data: PlanData, changes: List<PlanChange>): PlanRefusal? = try {
        val fresh = repository.budgets(data.months.first().start, data.months.last().end)
        if (changedElsewhere(changes, fresh, data.today, data.ownLedger).isEmpty()) null else PlanRefusal.Changed
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        PlanRefusal.Failed(e)
    }

    /** Finishes the limit being written and leaves the rest typed in. */
    fun stop() {
        stopRequested = true
        _state.update { it.copy(stopping = it.busy) }
    }

    private companion object {
        const val KEY_EDITS = "plan_edits"
        const val KEY_MONTH = "plan_month"
    }
}
