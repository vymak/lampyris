package cz.vymak.lampyris.ui.year

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.export.ExportSaveException
import cz.vymak.lampyris.ui.export.ExportSaveTarget
import cz.vymak.lampyris.ui.export.copyExport
import cz.vymak.lampyris.ui.history.HISTORY_DAYS
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.history.loadHistory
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
import java.time.LocalDate

/** One-shot messages for the snackbar. */
sealed interface YearNotice {
    /** A reload failed while the older data stays. */
    data class NotReloaded(val error: Throwable) : YearNotice
    data object PictureFailed : YearNotice
    data object PictureSaved : YearNotice
    data class PictureNotSaved(val error: Throwable) : YearNotice
    data object NoApp : YearNotice
}

@Immutable
data class YearUiState(
    val year: Int,
    val thisYear: Int,
    val content: LoadState<YearReview> = LoadState.Loading,
    val refreshing: Boolean = false,
    /** The picture for sharing, shown in a sheet. */
    val picture: File? = null,
    val notice: YearNotice? = null,
) {
    val canGoNext: Boolean get() = year < thisYear
}

/**
 * Loads one year at a time; a loaded one is kept until something is saved. [drawPicture] writes the picture of a
 * [YearCard] into a file.
 */
class YearViewModel(
    private val repository: FireflyRepository,
    private val extras: ExtrasRepository,
    private val history: TransactionHistoryStore,
    private val savedState: SavedStateHandle,
    private val pictureDir: File,
    private val drawPicture: (YearCard, File) -> Unit,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(
        YearUiState(year = savedState[KEY_YEAR] ?: firstYear(today()), thisYear = today().year),
    )
    val state: StateFlow<YearUiState> = _state.asStateFlow()

    private val cache = HashMap<Int, YearReview>()

    /** Found out with an empty recent year: no other year has a transaction either. */
    private var nothingYet = false
    private var loadJob: Job? = null

    /** Reloads on changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate = ChangeGate(viewModelScope, history.changes, today, ::onNewDay) {
        forget()
        load()
    }

    /** The running year has a day more; from March on it opens instead of the last one. */
    private fun onNewDay() {
        forget()
        val first = firstYear(today())
        if (KEY_YEAR !in savedState && first != _state.value.year) _state.update { it.copy(year = first, content = LoadState.Loading, picture = null) }
        load()
    }

    init {
        load()
    }

    /** [step] years later or earlier (negative). */
    fun move(step: Int) {
        val year = _state.value.year + step
        if (year > _state.value.thisYear) return
        savedState[KEY_YEAR] = year
        _state.update { it.copy(year = year, content = LoadState.Loading, picture = null) }
        load()
    }

    fun retry() {
        _state.update { it.copy(content = LoadState.Loading) }
        load()
    }

    private fun forget() {
        cache.clear()
        nothingYet = false
    }

    fun refresh() {
        forget()
        _state.update { it.copy(refreshing = true) }
        load(fresh = true)
    }

    fun onNoticeShown() = _state.update { it.copy(notice = null) }

    private fun load(fresh: Boolean = false) {
        loadJob?.cancel()
        // The app may have been open over New Year.
        _state.update { it.copy(thisYear = today().year) }
        val year = _state.value.year
        cache[year]?.let { kept ->
            _state.update { it.copy(content = LoadState.Success(kept), refreshing = false) }
            return
        }
        loadJob = viewModelScope.launch {
            try {
                val review = loadYear(year, fresh)
                cache[year] = review
                _state.update { it.copy(content = LoadState.Success(review), refreshing = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                _state.update {
                    if (it.content is LoadState.Success) {
                        it.copy(notice = YearNotice.NotReloaded(e), refreshing = false)
                    } else {
                        it.copy(content = LoadState.Error(e), refreshing = false)
                    }
                }
            }
        }
    }

    private suspend fun loadYear(year: Int, fresh: Boolean): YearReview = coroutineScope {
        val now = today()
        val range = yearRange(year, now)
        val before = range.yearEarlier()
        val lastDayBefore = range.start.minusDays(1)
        val recent = !range.start.isBefore(now.minusDays(HISTORY_DAYS))
        val primary = async { repository.primaryCurrency() }
        val totals = async { repository.incomeExpenseHistory(range.start, range.end, ChartPeriod.MONTH) }
        val totalsBefore = async { repository.incomeExpenseHistory(before.start, before.end, ChartPeriod.MONTH) }
        val categories = async { repository.expensesByCategory(range.start, range.end) }
        val categoriesBefore = async { repository.expensesByCategory(before.start, before.end) }
        val merchants = async { extras.expensesByCounterparty(range.start, range.end) }
        val worthStart = async { repository.summary(lastDayBefore, lastDayBefore).netWorth }
        val worthEnd = async { repository.summary(range.end, range.end).netWorth }
        val transactions = async {
            // The kept history reaches over a year back; older years are loaded on their own.
            if (recent) history.get(fresh) else loadHistory(repository, range.start, range.end, now)
        }
        val sourceWithoutStart = YearSource(
            range = range,
            primary = primary.await(),
            history = totals.await(),
            historyBefore = totalsBefore.await(),
            categories = categories.await(),
            categoriesBefore = categoriesBefore.await(),
            merchants = merchants.await(),
            netWorthStart = worthStart.await(),
            netWorthEnd = worthEnd.await(),
            transactions = transactions.await(),
        )
        val source = sourceWithoutStart.copy(
            partialBefore = partialMonth(repository, before, sourceWithoutStart.historyBefore, sourceWithoutStart.currency),
        )
        val review = withContext(computation) { yearReview(source) }
        // Asked once, for the year the screen opens with; the older ones go by the answer.
        if (recent && review.isEmpty) nothingYet = !hasTransactions()
        review.copy(nothingYet = nothingYet && review.isEmpty)
    }

    /**
     * Whether another year could show something. Balances of new accounts do not count. When it cannot be found out, the
     * usual advice to choose another year stays.
     */
    private suspend fun hasTransactions(): Boolean = try {
        listOf(TransactionListType.WITHDRAWAL, TransactionListType.DEPOSIT, TransactionListType.TRANSFER)
            .any { repository.transactions(page = 1, type = it).total > 0 }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        true
    }

    // ---- The picture for sharing ----

    fun makePicture() {
        val review = _state.value.content.dataOrNull ?: return
        viewModelScope.launch {
            val file = File(pictureDir, "lampyris-${review.year}.png")
            val drawn = withContext(ioDispatcher) {
                runCatching {
                    pictureDir.mkdirs()
                    drawPicture(yearCard(review), file)
                }
            }
            _state.update { if (drawn.isSuccess) it.copy(picture = file) else it.copy(notice = YearNotice.PictureFailed) }
        }
    }

    fun closePicture() = _state.update { it.copy(picture = null) }

    /** Nothing on the device takes the picture. */
    fun onNoApp() = _state.update { it.copy(notice = YearNotice.NoApp) }

    fun savePicture(source: File, target: ExportSaveTarget) {
        viewModelScope.launch {
            val error = copyExport(source, target, ioDispatcher)
            _state.update {
                it.copy(
                    picture = null,
                    notice = if (error == null) YearNotice.PictureSaved else YearNotice.PictureNotSaved(ExportSaveException(error)),
                )
            }
        }
    }

    private companion object {
        const val KEY_YEAR = "year_year"
    }
}
