package cz.vymak.lampyris.ui.months

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.export.ExportSaveException
import cz.vymak.lampyris.ui.export.ExportSaveTarget
import cz.vymak.lampyris.ui.export.copyExport
import cz.vymak.lampyris.ui.history.hasEarlierTransactions
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * The months that were loaded. The server has no table of this kind: every month is its own insight request, so each
 * (kind of rows, month) is kept until something is saved, and moving in time or switching back asks only for what is
 * missing. Used on the main thread only.
 */
internal class MonthlyCache {
    val items = HashMap<Pair<MonthlyRows, YearMonth>, List<NamedAmount>>()
    val history = HashMap<YearMonth, List<ChartSeries>>()
}

/** Months loaded at a time (a month is up to five requests). */
private const val LOAD_CONCURRENCY = 3

internal suspend fun loadMonths(
    repository: FireflyRepository,
    extras: ExtrasRepository,
    cache: MonthlyCache,
    rows: MonthlyRows,
    months: List<MonthColumn>,
): MonthlyData = coroutineScope {
    val primary = async { repository.primaryCurrency() }
    val semaphore = Semaphore(LOAD_CONCURRENCY)
    val loaded = months.map { column ->
        async {
            semaphore.withPermit {
                val (start, end) = column.period
                coroutineScope {
                    val items = async {
                        cache.items[rows to column.month] ?: when (rows) {
                            MonthlyRows.CATEGORIES -> repository.expensesByCategory(start, end)
                            MonthlyRows.BUDGETS -> repository.expensesByBudget(start, end)
                            MonthlyRows.MERCHANTS -> extras.expensesByCounterparty(start, end)
                            MonthlyRows.TAGS -> extras.expensesByTag(start, end)
                        }.also { cache.items[rows to column.month] = it }
                    }
                    val history = async {
                        cache.history[column.month] ?: repository.incomeExpenseHistory(start, end, ChartPeriod.MONTH)
                            .also { cache.history[column.month] = it }
                    }
                    items.await() to history.await()
                }
            }
        }
    }.awaitAll()
    MonthlyData(rows, months, primary.await(), loaded.map { it.first }, loaded.flatMap { it.second })
}

enum class MonthlyView { AMOUNTS, YEAR_ON_YEAR }

/** A tapped amount. */
data class MonthlyCell(val key: String, val month: YearMonth)

/** What happens with the CSV once it is written. */
enum class CsvAction { SAVE, SHARE }

class CsvFile(val file: File, val action: CsvAction)

/** One-shot messages for the snackbar. */
sealed interface MonthlyNotice {
    /** Pull-to-refresh failed while the table stays. */
    data class NotRefreshed(val error: Throwable) : MonthlyNotice
    data object CsvSaved : MonthlyNotice
    data class CsvFailed(val error: Throwable) : MonthlyNotice

    /** No app can take the file. */
    data class NoApp(val action: CsvAction) : MonthlyNotice
}

@Immutable
data class MonthlyUiState(
    val rows: MonthlyRows,
    val view: MonthlyView,
    val count: Int,
    /** The asked months; those of the table are in [content], which may be an older one while [updating]. */
    val months: List<MonthColumn>,
    /** [months] end with the running month, so there is nothing later. */
    val atEnd: Boolean,
    val content: LoadState<MonthlyData> = LoadState.Loading,
    val table: MonthlyTable? = null,
    val updating: Boolean = false,
    val refreshing: Boolean = false,
    /** The answers of a year ago failed; the table stays without the comparison. */
    val beforeError: Throwable? = null,
    val cell: MonthlyCell? = null,
    /** The folded rows are shown too. */
    val allRows: Boolean = false,
    val csv: CsvFile? = null,
    val notice: MonthlyNotice? = null,
    /** False: only the free table ([FREE_ROWS] of the last [FREE_COUNT] months), the choices belong to Lampyris Plus. */
    val plus: Boolean,
    /** Without Plus: there are months before the free ones. */
    val hasEarlier: Boolean = false,
)

/** The table without Lampyris Plus. */
internal val FREE_ROWS = MonthlyRows.CATEGORIES
internal const val FREE_COUNT = 3

/**
 * "Měsíční srovnání": one kind of rows over [MonthlyUiState.count] months. Last year is as many requests again, so it
 * is asked for only once it is shown (the year-on-year view or a tapped amount). The choice is kept in [savedState],
 * also while [plus] is closed and the free table is shown. Nothing is loaded before it is known which one to show.
 */
class MonthlyViewModel(
    private val repository: FireflyRepository,
    private val extras: ExtrasRepository,
    private val savedState: SavedStateHandle,
    private val csvDir: File,
    private val defaultCount: Int,
    private val plus: Flow<Boolean>,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    /** The last shown month; null = the running one. */
    private var end: YearMonth? = savedEnd()

    /** Null until it is known. */
    private var plusOpen: Boolean? = null

    private val _state = MutableStateFlow(
        MonthlyUiState(FREE_ROWS, MonthlyView.AMOUNTS, count = defaultCount, months = emptyList(), atEnd = true, plus = true).chosen(open = true),
    )
    val state: StateFlow<MonthlyUiState> = _state.asStateFlow()

    private var cache = MonthlyCache()
    private var loadJob: Job? = null
    private var beforeJob: Job? = null

    /** Last year of the shown amounts. */
    private var before: MonthlyData? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        viewModelScope.launch {
            plus.collect { open ->
                if (open == plusOpen) return@collect
                plusOpen = open
                end = if (open) savedEnd() else null
                _state.update { it.chosen(open).copy(cell = null) }
                load()
            }
        }
        changeGate = ChangeGate(viewModelScope, repository.changes) {
            cache = MonthlyCache()
            load()
        }
    }

    private fun savedEnd(): YearMonth? = savedState.get<String>(KEY_END)?.let(YearMonth::parse)

    /** What the user has chosen, or the free table. */
    private fun MonthlyUiState.chosen(open: Boolean): MonthlyUiState = if (open) {
        copy(
            plus = true,
            rows = MonthlyRows.entries.firstOrNull { it.name == savedState.get<String>(KEY_ROWS) } ?: MonthlyRows.CATEGORIES,
            view = MonthlyView.entries.firstOrNull { it.name == savedState.get<String>(KEY_VIEW) } ?: MonthlyView.AMOUNTS,
            count = savedState[KEY_COUNT] ?: defaultCount,
        )
    } else {
        copy(plus = false, rows = FREE_ROWS, view = MonthlyView.AMOUNTS, count = FREE_COUNT)
    }.withMonths()

    private fun MonthlyUiState.withMonths(): MonthlyUiState {
        val now = today()
        val running = YearMonth.from(now)
        val last = end?.takeIf { it.isBefore(running) } ?: running
        return copy(months = monthsUntil(last, count, now), atEnd = last == running)
    }

    // ---- What the user says ----

    fun setRows(rows: MonthlyRows) {
        if (plusOpen != true || rows == _state.value.rows) return
        savedState[KEY_ROWS] = rows.name
        _state.update { it.copy(rows = rows, cell = null, allRows = false) }
        load()
    }

    fun setView(view: MonthlyView) {
        if (plusOpen != true) return
        savedState[KEY_VIEW] = view.name
        _state.update { it.copy(view = view) }
        loadBefore()
    }

    fun setCount(count: Int) {
        if (plusOpen != true || count == _state.value.count) return
        savedState[KEY_COUNT] = count
        _state.update { it.copy(count = count, cell = null).withMonths() }
        load()
    }

    /** [step] whole ranges later or earlier (negative). */
    fun move(step: Int) {
        val state = _state.value
        if (plusOpen != true || (step > 0 && state.atEnd)) return
        val next = state.months.last().month.plusMonths(step.toLong() * state.count)
        end = next.takeIf { it.isBefore(YearMonth.from(today())) }
        savedState[KEY_END] = end?.toString()
        _state.update { it.copy(cell = null).withMonths() }
        load()
    }

    /** Selects an amount; the same one again (or null) closes it. */
    fun select(cell: MonthlyCell?) {
        // The old table, dimmed while another one loads, may have other months.
        if (cell != null && _state.value.updating) return
        _state.update { it.copy(cell = if (cell == it.cell) null else cell) }
        loadBefore()
    }

    fun showAllRows() = _state.update { it.copy(allRows = true) }

    fun retry() {
        _state.update { it.copy(content = LoadState.Loading, table = null) }
        load()
    }

    fun retryBefore() = loadBefore()

    fun refresh() {
        if (plusOpen == null) return
        cache = MonthlyCache()
        _state.update { it.copy(refreshing = true) }
        load()
    }

    /** The running month may have ended while the app was in the background. */
    fun onShown() {
        val shown = _state.value
        if (shown.withMonths().months != shown.months) load()
    }

    fun onNoticeShown() = _state.update { it.copy(notice = null) }

    // ---- Loading ----

    private fun load() {
        if (plusOpen == null) return
        loadJob?.cancel()
        beforeJob?.cancel()
        _state.update { state ->
            val asked = state.withMonths()
            val shown = state.content.dataOrNull
            val same = shown?.rows == asked.rows && shown.months == asked.months
            asked.copy(content = if (shown == null) LoadState.Loading else state.content, updating = shown != null && !same)
        }
        val asked = _state.value
        val cache = cache
        val free = plusOpen == false
        loadJob = viewModelScope.launch {
            if (free) launch {
                val earlier = hasEarlierTransactions(repository, asked.months.first().month.atDay(1))
                _state.update { it.copy(hasEarlier = earlier) }
            }
            try {
                val data = loadMonths(repository, extras, cache, asked.rows, asked.months)
                // A comparison started meanwhile belongs to the old amounts.
                beforeJob?.cancel()
                before = null
                _state.update {
                    it.copy(
                        content = LoadState.Success(data),
                        table = monthlyTable(data, null),
                        updating = false,
                        refreshing = false,
                        beforeError = null,
                    )
                }
                loadBefore()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    // A table of other months must not stay on screen as if it were this one.
                    val keep = it.content is LoadState.Success && !it.updating
                    if (keep) {
                        it.copy(refreshing = false, notice = if (it.refreshing) MonthlyNotice.NotRefreshed(e) else it.notice)
                    } else {
                        it.copy(content = LoadState.Error(e), table = null, updating = false, refreshing = false)
                    }
                }
                // This load stopped the one of the comparison.
                loadBefore()
            }
        }
    }

    private fun loadBefore() {
        val state = _state.value
        val data = state.content.dataOrNull ?: return
        // The comparison with last year belongs to Plus.
        if (plusOpen != true) return
        if (state.updating || before != null || (state.view == MonthlyView.AMOUNTS && state.cell == null)) return
        if (beforeJob?.isActive == true) return
        _state.update { it.copy(beforeError = null) }
        val cache = cache
        beforeJob = viewModelScope.launch {
            try {
                val loaded = loadMonths(repository, extras, cache, data.rows, yearBefore(data.months))
                before = loaded
                _state.update { it.copy(table = monthlyTable(data, loaded)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(beforeError = e) }
            }
        }
    }

    // ---- CSV ----

    fun makeCsv(action: CsvAction) {
        val state = _state.value
        val data = state.content.dataOrNull ?: return
        val table = state.table ?: return
        if (state.updating || !state.plus) return
        viewModelScope.launch {
            try {
                val text = csvOf(data, table)
                val first = data.months.first().month
                val last = data.months.last().month
                val file = File(csvDir, "lampyris-${first}_$last.csv")
                withContext(ioDispatcher) {
                    if (!csvDir.isDirectory && !csvDir.mkdirs() && !csvDir.isDirectory) throw IOException("Cannot create the export directory")
                    file.writeText(text)
                }
                _state.update { it.copy(csv = CsvFile(file, action)) }
            } catch (e: IOException) {
                _state.update { it.copy(notice = MonthlyNotice.CsvFailed(e)) }
            }
        }
    }

    /** The share sheet or the document picker took over, or there is none ([noApp]). */
    fun onCsvHandled(action: CsvAction, noApp: Boolean) =
        _state.update { it.copy(csv = null, notice = if (noApp) MonthlyNotice.NoApp(action) else it.notice) }

    fun saveCsv(source: File, target: ExportSaveTarget) {
        viewModelScope.launch {
            val error = copyExport(source, target, ioDispatcher)
            _state.update {
                it.copy(notice = if (error == null) MonthlyNotice.CsvSaved else MonthlyNotice.CsvFailed(ExportSaveException(error)))
            }
        }
    }

    private companion object {
        const val KEY_ROWS = "monthly_rows"
        const val KEY_VIEW = "monthly_view"
        const val KEY_COUNT = "monthly_count"
        const val KEY_END = "monthly_end"
    }
}

/** The amounts with their average and sum, whatever the screen shows. */
internal fun csvOf(data: MonthlyData, table: MonthlyTable): String {
    fun line(name: String, values: List<BigDecimal>) =
        CsvLine(name, values + (averageOf(values, table.counted) ?: BigDecimal.ZERO) + values.total())
    return monthlyCsv(
        header = listOf(AppTexts.string(data.rows.labelRes)) + data.months.map { it.month.toString() } +
            AppTexts.string(R.string.months_average) + AppTexts.string(R.string.common_total),
        lines = table.rows.filter { it.values.total().signum() > 0 }.map { line(rowName(it, data.rows, table.currency), it.values) } +
            line(AppTexts.string(R.string.months_expenses), table.expenses) +
            line(AppTexts.string(R.string.months_income), table.income) +
            line(AppTexts.string(R.string.months_left), table.left),
    )
}

internal val MonthlyRows.labelRes: Int
    get() = when (this) {
        MonthlyRows.CATEGORIES -> R.string.common_categories
        MonthlyRows.BUDGETS -> R.string.common_budgets
        MonthlyRows.MERCHANTS -> R.string.insights_mode_merchants
        MonthlyRows.TAGS -> R.string.common_tags
    }
