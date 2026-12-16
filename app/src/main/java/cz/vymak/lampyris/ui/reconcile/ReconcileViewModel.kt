package cz.vymak.lampyris.ui.reconcile

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.export.ExportSaveException
import cz.vymak.lampyris.ui.export.ExportSaveTarget
import cz.vymak.lampyris.ui.export.copyExport
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.formatAmountPlain
import cz.vymak.lampyris.ui.format.formatDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/** Firefly III's side of one statement. */
@Immutable
data class StoredStatement(
    val period: Period,
    /** Balance at the end of the day before the period, without [virtualBalance]. */
    val before: BigDecimal,
    /** Balance at the end of the period, without [virtualBalance]. */
    val after: BigDecimal,
    val virtualBalance: BigDecimal,
    val groups: List<TransactionGroup>,
)

/** Firefly III did not give what the sum needs; [text] says what (a UI text). */
class StatementUnavailableException(val text: String) : Exception(text)

sealed interface ReconcileProblem {
    /** The transactions changed since the user saw them; nothing was written. */
    data object Changed : ReconcileProblem

    /** Some transactions could not be marked. */
    data class NotMarked(val count: Int, val error: Throwable?) : ReconcileProblem

    /** The user stopped; what is marked stays marked. */
    data class Stopped(val left: Int) : ReconcileProblem

    /** The transactions are marked, but the correction was not stored. */
    data class NotCorrected(val error: Throwable) : ReconcileProblem

    /** What is shown may be out of date; [written]: something was stored just before. */
    data class NotReloaded(val error: Throwable, val written: Boolean) : ReconcileProblem

    data class Failed(val error: Throwable) : ReconcileProblem
}

/** Transactions marked so far. */
data class MarkProgress(val done: Int, val total: Int)

enum class PdfAction { SHARE, SAVE }

sealed interface PdfState {
    data object Making : PdfState

    /** The file waits for the share sheet or the document picker. */
    data class Ready(val file: File, val action: PdfAction) : PdfState

    data object Saved : PdfState
    data class Failed(val error: Throwable, val action: PdfAction) : PdfState
}

@Immutable
data class ReconcileUiState(
    val period: Period,
    val account: LoadState<Account> = LoadState.Loading,
    val statement: LoadState<StoredStatement> = LoadState.Loading,
    /** Null = Firefly III's balance before the period. */
    val openingText: String? = null,
    val closingText: String = "",
    val ticks: Map<String, Boolean> = emptyMap(),
    val busy: Boolean = false,
    /** While several transactions are being marked. */
    val progress: MarkProgress? = null,
    val stopping: Boolean = false,
    val problem: ReconcileProblem? = null,
    /** The question before writing is open. */
    val confirming: Boolean = false,
    /** Firefly III's account for the corrections (null data = there is none), asked for by the question. */
    val correctionAccount: LoadState<String?> = LoadState.Loading,
    val pdf: PdfState? = null,
) {
    private val decimals: Int get() = account.dataOrNull?.currency?.decimals ?: 2

    /** The statement of another period is not this one's. */
    val stored: StoredStatement? get() = statement.dataOrNull?.takeIf { it.period == period }

    val rows: List<ReconcileRow> by lazy(LazyThreadSafetyMode.NONE) {
        val account = account.dataOrNull
        val stored = stored
        if (account == null || stored == null) emptyList() else reconcileRows(stored.groups, account, period)
    }

    /** What the field of the opening balance shows. */
    val openingShown: String
        get() = openingText ?: stored?.let { formatAmountPlain(it.before, decimals) }.orEmpty()

    val opening: BigDecimal? get() = if (openingText == null) stored?.before else evaluateAmount(openingText, decimals)
    val closing: BigDecimal? get() = evaluateAmount(closingText, decimals)

    /** Opening balance + ticked; needs no closing balance. */
    val computed: BigDecimal?
        get() = opening?.takeIf { stored != null }?.let { it + tickedTotal(rows, ticks) }

    val sums: ReconcileSums? by lazy(LazyThreadSafetyMode.NONE) {
        val opening = opening
        val closing = closing
        val stored = stored
        if (opening == null || closing == null || stored == null) null else reconcileSums(rows, ticks, opening, closing, stored.before)
    }

    val unmarked: List<ReconcileRow> by lazy(LazyThreadSafetyMode.NONE) { unmarkedRows(rows, ticks) }

    /** The first transaction that alone explains the difference. */
    val hint: ReconcileRow? by lazy(LazyThreadSafetyMode.NONE) { sums?.let { explainingRows(rows, ticks, it).firstOrNull() } }

    /** Everything on the statement is marked; a difference may be left. */
    val finished: Boolean get() = sums != null && unmarked.isEmpty() && rows.any { it.isTicked(ticks) }

    /** Something was stored that the list does not show: what it says about the difference no longer holds. */
    val stale: Boolean get() = (problem as? ReconcileProblem.NotReloaded)?.written == true

    val canSave: Boolean get() = !busy && !stale && sums?.let { unmarked.isNotEmpty() || !it.fits } == true

    fun report(): ReconcileReport? {
        val account = account.dataOrNull ?: return null
        return reconcileReport(account, period, opening ?: return null, closing ?: return null, rows, ticks, sums ?: return null)
    }
}

/**
 * Reconciliation of the account [accountId] with a bank statement: the period and the balances of the statement, the
 * account's transactions to tick off and the difference that is left. [confirm] marks the ticked ones as reconciled in
 * Firefly III and, when the user wants it, books the rest as a correction. What the user typed and ticked survives
 * process death in [savedState].
 *
 * [writePdf] draws the protocol into a file of [pdfDir].
 */
class ReconcileViewModel(
    private val accountId: String,
    private val repository: FireflyRepository,
    initialPeriod: Period?,
    private val initialClosing: BigDecimal?,
    private val pdfDir: File,
    private val writePdf: (ReconcileReport, File) -> Unit,
    private val savedState: SavedStateHandle,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(
        ReconcileUiState(
            period = restoredPeriod() ?: initialPeriod ?: today().let { Period(it.withDayOfMonth(1), it) },
            openingText = savedState[KEY_OPENING],
            closingText = savedState[KEY_CLOSING] ?: "",
            ticks = savedState.get<ArrayList<String>>(KEY_ON).orEmpty().associateWith { true } +
                savedState.get<ArrayList<String>>(KEY_OFF).orEmpty().associateWith { false },
        ),
    )
    val state: StateFlow<ReconcileUiState> = _state.asStateFlow()

    private var accountJob: Job? = null
    private var statementJob: Job? = null
    private var pdfJob: Job? = null

    @Volatile
    private var stopRequested = false

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        loadAccount()
        loadStatement()
        changeGate = ChangeGate(viewModelScope, repository.changes) {
            // A write of this screen reads the statement again itself, after its last step.
            if (!_state.value.busy) loadStatement()
        }
    }

    fun retry() {
        if (_state.value.account !is LoadState.Success) loadAccount()
        _state.update { it.copy(statement = LoadState.Loading) }
        loadStatement()
    }

    /** Reads the statement again without hiding what is shown. */
    fun reload() {
        if (!_state.value.busy) loadStatement()
    }

    private fun loadAccount() {
        accountJob?.cancel()
        accountJob = viewModelScope.launch {
            _state.update { it.copy(account = LoadState.Loading) }
            val result = attempt { repository.account(accountId) }
            _state.update { it.copy(account = result) }
            val account = result.dataOrNull ?: return@launch
            // The closing balance of an imported statement, in the format of the field.
            if (initialClosing != null && KEY_CLOSING !in savedState) {
                setClosing(formatAmountPlain(initialClosing, account.currency.decimals))
            }
        }
    }

    /** A statement already shown stays while it is read again and when that fails (then with a problem). */
    private fun loadStatement(written: Boolean = false): Job {
        statementJob?.cancel()
        val period = _state.value.period
        return viewModelScope.launch {
            val result = attempt { readStatement(period) }
            _state.update { current ->
                val shown = current.statement.dataOrNull?.period == period
                if (result is LoadState.Error && shown) {
                    val known = current.problem?.takeIf { it !is ReconcileProblem.NotReloaded }
                    current.copy(problem = known ?: ReconcileProblem.NotReloaded(result.error, written))
                } else {
                    current.copy(statement = result, problem = current.problem.takeIf { it !is ReconcileProblem.NotReloaded })
                }
            }
        }.also { statementJob = it }
    }

    private suspend fun readStatement(period: Period): StoredStatement = coroutineScope {
        val before = async { balanceAt(period.start.minusDays(1)) }
        val after = async { balanceAt(period.end) }
        val groups = async { transactions(listedRange(period)) }
        // The server counts it into every balance; the bank does not know it.
        val virtual = async { repository.account(accountId).virtualBalance }
        StoredStatement(period, before.await() - virtual.await(), after.await() - virtual.await(), virtual.await(), groups.await())
    }

    /** Firefly III's balance of the account at the end of [date]. */
    private suspend fun balanceAt(date: LocalDate): BigDecimal {
        val series = repository.accountBalanceHistory(date, date, ChartPeriod.DAY, listOf(accountId))
        val points = (series.firstOrNull { it.id == accountId } ?: series.firstOrNull())?.points.orEmpty()
        // Never a guess: a wrong opening balance would look like a difference.
        return points.lastOrNull()?.value
            ?: throw StatementUnavailableException(AppTexts.string(R.string.reconcile_no_balance, formatDate(date)))
    }

    private suspend fun transactions(range: Period): List<TransactionGroup> {
        var groups = emptyList<TransactionGroup>()
        for (page in 1..MAX_PAGES) {
            val result = repository.accountTransactions(accountId, page, range.start, range.end)
            groups = groups.mergePage(result.items)
            if (result.items.isEmpty() || !result.hasMore) return groups
        }
        // A part of the transactions would give a wrong sum.
        throw StatementUnavailableException(AppTexts.string(R.string.reconcile_too_many))
    }

    // ---- What the user says ----

    /** Ticks belong to the statement they were made for, a typed opening balance to the day it starts. */
    fun setPeriod(period: Period) {
        if (_state.value.busy || period == _state.value.period) return
        savedState[KEY_START] = period.start.toString()
        savedState[KEY_END] = period.end.toString()
        val opening = _state.value.let { old -> old.openingText.takeIf { old.period.start == period.start } }
        savedState[KEY_OPENING] = opening
        _state.update { it.copy(period = period, openingText = opening, statement = LoadState.Loading) }
        setTicks(emptyMap())
        loadStatement()
    }

    fun setOpening(text: String) {
        savedState[KEY_OPENING] = text
        edit { it.copy(openingText = text) }
    }

    fun setClosing(text: String) {
        savedState[KEY_CLOSING] = text
        edit { it.copy(closingText = text) }
    }

    fun tick(journalId: String, onStatement: Boolean) {
        if (!_state.value.busy) setTicks(_state.value.ticks + (journalId to onStatement))
    }

    /** True: exactly the rows of the period; false: none. */
    fun tickAll(onStatement: Boolean) {
        val state = _state.value
        if (!state.busy) setTicks(if (onStatement) emptyMap() else state.rows.associate { it.journalId to false })
    }

    private fun setTicks(ticks: Map<String, Boolean>) {
        savedState[KEY_ON] = ArrayList(ticks.filterValues { it }.keys)
        savedState[KEY_OFF] = ArrayList(ticks.filterValues { !it }.keys)
        edit { it.copy(ticks = ticks) }
    }

    /** What was said about the old input, and a report being drawn from it, no longer holds. */
    private fun edit(change: (ReconcileUiState) -> ReconcileUiState) {
        pdfJob?.cancel()
        _state.update { change(it).copy(problem = it.problem as? ReconcileProblem.NotReloaded, pdf = null) }
    }

    // ---- Writing ----

    fun askToSave() {
        val state = _state.value
        val account = state.account.dataOrNull ?: return
        if (!state.canSave) return
        _state.update { it.copy(confirming = true, correctionAccount = LoadState.Loading) }
        // Also when the sum fits: a reload may bring a difference while the question is open.
        viewModelScope.launch {
            val result = attempt { repository.reconciliationAccountId(account) }
            _state.update { it.copy(correctionAccount = result) }
        }
    }

    fun dismissQuestion() = _state.update { it.copy(confirming = false) }

    /** Marks the ticked transactions and, with [correct], books the difference. */
    fun confirm(correct: Boolean) {
        val shown = _state.value
        val account = shown.account.dataOrNull ?: return
        val sums = shown.sums ?: return
        if (!shown.canSave || !shown.confirming) return
        // What the question offered is what gets written.
        val correctionAccount = shown.correctionAccount
        if (correct && correctionAccount !is LoadState.Success) return
        stopRequested = false
        edit { it.copy(confirming = false, busy = true) }
        viewModelScope.launch {
            var written = false
            val problem = try {
                // Read again: a transaction changed elsewhere, or a list that could not reload after the last save,
                // would book a wrong (or a second) correction.
                val fresh = shown.copy(statement = LoadState.Success(readStatement(shown.period)))
                val sameRows = fresh.unmarked.mapTo(HashSet()) { it.journalId } == shown.unmarked.mapTo(HashSet()) { it.journalId }
                if (fresh.sums?.difference?.compareTo(sums.difference) != 0 || !sameRows) {
                    ReconcileProblem.Changed
                } else {
                    val unmarked = mark(fresh.unmarked, reconciled = true)
                    written = fresh.unmarked.isNotEmpty()
                    if (unmarked == null && correct && !sums.fits) {
                        val draft = correction(account, fresh, sums, correctionAccount.dataOrNull)
                        try {
                            repository.createTransaction(draft)
                            written = true
                            null
                        } catch (e: FireflyException) {
                            ReconcileProblem.NotCorrected(e)
                        }
                    } else {
                        unmarked
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ReconcileProblem.Failed(e)
            }
            finish(problem, written)
        }
    }

    /** Finishes the transactions being written and leaves the rest unmarked. */
    fun stop() {
        stopRequested = true
        _state.update { it.copy(stopping = it.progress != null) }
    }

    private fun correction(
        account: Account,
        state: ReconcileUiState,
        sums: ReconcileSums,
        correctionAccountId: String?,
    ) = correctionDraft(
        account = account,
        difference = sums.difference,
        end = state.period.end,
        description = AppTexts.string(
            R.string.reconcile_correction_text,
            formatDate(state.period.start),
            formatDate(state.period.end),
        ),
        reconciliationAccountId = correctionAccountId,
        party = AppTexts.string(R.string.reconcile_correction_party),
        offset = serverOffset(state.stored?.groups.orEmpty(), state.period.end),
    )

    private suspend fun mark(rows: List<ReconcileRow>, reconciled: Boolean): ReconcileProblem? {
        if (rows.isEmpty()) return null
        val change = BulkChange.SetReconciled(rows.mapTo(HashSet()) { it.journalId }, reconciled)
        val groups = rows.map { it.groupId }.distinct()
        val options = BulkOptions(
            isStopped = { stopRequested },
            stopWhenDisconnected = true,
            onProgress = { done, total -> _state.update { it.copy(progress = MarkProgress(done, total)) } },
        )
        if (groups.size > 1) _state.update { it.copy(progress = MarkProgress(0, groups.size)) }
        val open = repository.updateTransactions(groups, change, options)
            .items.filter { it.status != BulkStatus.DONE && it.status != BulkStatus.UNCHANGED }
        val error = open.firstNotNullOfOrNull { it.error }
        // Counted like everywhere on the screen: a split transaction can have several rows.
        val openIds = open.mapTo(HashSet()) { it.id }
        val left = rows.count { it.groupId in openIds }
        return when {
            open.isEmpty() -> null
            error == null && stopRequested -> ReconcileProblem.Stopped(left)
            else -> ReconcileProblem.NotMarked(left, error)
        }
    }

    /** Takes the mark off a transaction. It must not be marked again by the next save, so its tick goes too. */
    fun undo(row: ReconcileRow) {
        if (_state.value.busy) return
        stopRequested = false
        edit { it.copy(busy = true) }
        viewModelScope.launch {
            val problem = try {
                mark(listOf(row), reconciled = false).also { if (it == null) setTicks(_state.value.ticks + (row.journalId to false)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ReconcileProblem.Failed(e)
            }
            finish(problem, written = problem == null)
        }
    }

    /** Busy until the written state is read again, so nothing is decided on the old one. */
    private suspend fun finish(problem: ReconcileProblem?, written: Boolean) {
        _state.update { it.copy(problem = problem, progress = null, stopping = false) }
        loadStatement(written).join()
        _state.update {
            // The answer to the correction got lost, but it was stored.
            val corrected = it.problem is ReconcileProblem.NotCorrected && it.sums?.fits == true
            it.copy(busy = false, problem = if (corrected) null else it.problem)
        }
    }

    // ---- The protocol ----

    fun makePdf(action: PdfAction) {
        val report = _state.value.report() ?: return
        if (_state.value.pdf == PdfState.Making) return
        val previous = pdfJob
        _state.update { it.copy(pdf = PdfState.Making) }
        pdfJob = viewModelScope.launch {
            // One that was cancelled still finishes its file: never two into the same one.
            previous?.join()
            val result = try {
                val file = File(pdfDir, reconcileFileName(report))
                withContext(ioDispatcher) { writePdf(report, file) }
                PdfState.Ready(file, action)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PdfState.Failed(e, action)
            }
            _state.update { it.copy(pdf = result) }
        }
    }

    /** The share sheet or the document picker took over, or neither exists ([error]). */
    fun onPdfHandled(action: PdfAction, error: Throwable? = null) =
        _state.update { it.copy(pdf = error?.let { e -> PdfState.Failed(e, action) }) }

    fun savePdf(source: File, target: ExportSaveTarget) {
        viewModelScope.launch {
            val error = copyExport(source, target, ioDispatcher)
            _state.update { it.copy(pdf = if (error == null) PdfState.Saved else PdfState.Failed(ExportSaveException(error), PdfAction.SAVE)) }
        }
    }

    private fun restoredPeriod(): Period? {
        val start = savedState.get<String>(KEY_START) ?: return null
        val end = savedState.get<String>(KEY_END) ?: return null
        return Period(LocalDate.parse(start), LocalDate.parse(end))
    }

    private suspend fun <T> attempt(block: suspend () -> T): LoadState<T> = try {
        LoadState.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LoadState.Error(e)
    }

    private companion object {
        /** Safety stop (50 splits a page). */
        const val MAX_PAGES = 100
        const val KEY_START = "reconcile_start"
        const val KEY_END = "reconcile_end"
        const val KEY_OPENING = "reconcile_opening"
        const val KEY_CLOSING = "reconcile_closing"
        const val KEY_ON = "reconcile_ticked"
        const val KEY_OFF = "reconcile_unticked"
    }
}
