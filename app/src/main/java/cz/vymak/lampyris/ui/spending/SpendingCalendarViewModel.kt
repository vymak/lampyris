package cz.vymak.lampyris.ui.spending

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.history.hasEarlierTransactions
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the spending calendar shows: [month], its data and the tapped [selectedDay]. */
data class SpendingCalendarUiState(
    val month: YearMonth,
    val today: LocalDate,
    val data: LoadState<SpendingCalendarMonth> = LoadState.Loading,
    val selectedDay: LocalDate? = null,
    /** False: only the running month, the earlier ones belong to Lampyris Plus. */
    val plus: Boolean,
    /** Without Plus: there are earlier months to open. */
    val hasEarlier: Boolean = false,
) {
    /** Months after the current one have no expenses yet. */
    val canGoNext: Boolean get() = month < YearMonth.from(today)
}

/**
 * Loads the withdrawals of one month at a time (every page, merged) for the spending calendar. A month that was shown
 * once is kept until something is saved ([FireflyRepository.changes]) or a new day begins. Nothing is loaded before [plus] says whether
 * Lampyris Plus is open.
 */
class SpendingCalendarViewModel(
    private val repository: FireflyRepository,
    private val initialMonth: YearMonth?,
    private val plus: Flow<Boolean>,
    private val clock: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val mutableState = MutableStateFlow(
        clock().let { today -> SpendingCalendarUiState(month = firstMonth(today), today = today, plus = true) },
    )
    val state: StateFlow<SpendingCalendarUiState> = mutableState.asStateFlow()

    private val cache = HashMap<YearMonth, SpendingCalendarMonth>()
    private var loadJob: Job? = null
    private var plusOpen: Boolean? = null

    internal val changeGate: ChangeGate = ChangeGate(viewModelScope, repository.changes, clock, ::onNewDay) {
        cache.clear()
        load(showLoading = false)
    }

    /** The running month goes on. */
    private fun onNewDay() {
        cache.clear()
        val month = YearMonth.from(clock())
        val shown = mutableState.value
        if (shown.month == month || shown.month != YearMonth.from(shown.today)) return load(showLoading = false)
        mutableState.update { it.copy(month = month, selectedDay = null) }
        load(showLoading = true)
    }

    init {
        viewModelScope.launch {
            plus.collect { open ->
                val first = plusOpen == null
                if (plusOpen == open) return@collect
                plusOpen = open
                // Bought while the calendar is open: it stays where it is and can go back from now on.
                mutableState.update { it.copy(plus = open, month = if (open && first) firstMonth(it.today) else it.month) }
                load(showLoading = first)
            }
        }
    }

    private fun firstMonth(today: LocalDate): YearMonth =
        initialMonth?.takeIf { it <= YearMonth.from(today) } ?: YearMonth.from(today)

    fun previousMonth() = showMonth(mutableState.value.month.minusMonths(1))

    fun nextMonth() {
        if (mutableState.value.canGoNext) showMonth(mutableState.value.month.plusMonths(1))
    }

    /** Tapping a day selects it; tapping it again clears the selection. */
    fun selectDay(day: LocalDate) {
        mutableState.update { it.copy(selectedDay = if (it.selectedDay == day) null else day) }
    }

    fun retry() = load(showLoading = true)

    private fun showMonth(month: YearMonth) {
        if (plusOpen != true) return
        mutableState.update { it.copy(month = month, selectedDay = null) }
        load(showLoading = true)
    }

    private fun load(showLoading: Boolean) {
        val open = plusOpen ?: return
        loadJob?.cancel()
        val today = clock()
        // Without Plus always the running month, also when a new one has begun meanwhile.
        if (!open) {
            val running = YearMonth.from(today)
            mutableState.update { it.copy(month = running, selectedDay = it.selectedDay?.takeIf { day -> YearMonth.from(day) == running }) }
        }
        val month = mutableState.value.month
        cache[month]?.let { cached ->
            mutableState.update { it.copy(today = today, data = LoadState.Success(cached)) }
            return
        }
        if (showLoading) mutableState.update { it.copy(today = today, data = LoadState.Loading) }
        loadJob = viewModelScope.launch {
            if (!open) launch { hasEarlierTransactions(repository, month.atDay(1)).let { earlier -> mutableState.update { it.copy(hasEarlier = earlier) } } }
            try {
                val primary = try {
                    repository.primaryCurrency()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val end = minOf(month.atEndOfMonth(), today)
                val withdrawals = loadWithdrawals(repository, month.atDay(1), end)
                val data = spendingCalendarMonth(month, withdrawals, primary, today)
                cache[month] = data
                mutableState.update { if (it.month == month) it.copy(today = today, data = LoadState.Success(data)) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                // What was loaded for this month before is better than an error in its place.
                mutableState.update { if (it.month == month && it.data !is LoadState.Success) it.copy(data = LoadState.Error(e)) else it }
            }
        }
    }
}
