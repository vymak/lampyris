package cz.vymak.lampyris.ui.spending

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/** What the spending calendar shows: [month], its data and the tapped [selectedDay]. */
data class SpendingCalendarUiState(
    val month: YearMonth,
    val today: LocalDate,
    val data: LoadState<SpendingCalendarMonth> = LoadState.Loading,
    val selectedDay: LocalDate? = null,
) {
    /** Months after the current one have no expenses yet. */
    val canGoNext: Boolean get() = month < YearMonth.from(today)
}

/**
 * Loads the withdrawals of one month at a time (every page, merged) for the spending calendar. A month that was shown
 * once is kept until something is saved ([FireflyRepository.changes]).
 */
class SpendingCalendarViewModel(
    private val repository: FireflyRepository,
    initialMonth: YearMonth?,
    private val clock: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val mutableState = MutableStateFlow(
        clock().let { today ->
            SpendingCalendarUiState(
                month = initialMonth?.takeIf { it <= YearMonth.from(today) } ?: YearMonth.from(today),
                today = today,
            )
        },
    )
    val state: StateFlow<SpendingCalendarUiState> = mutableState.asStateFlow()

    private val cache = HashMap<YearMonth, SpendingCalendarMonth>()
    private var loadJob: Job? = null

    internal val changeGate: ChangeGate = ChangeGate(viewModelScope, repository.changes) {
        cache.clear()
        load(showLoading = false)
    }

    init {
        load(showLoading = true)
    }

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
        mutableState.update { it.copy(month = month, selectedDay = null) }
        load(showLoading = true)
    }

    private fun load(showLoading: Boolean) {
        loadJob?.cancel()
        val today = clock()
        val month = mutableState.value.month
        cache[month]?.let { cached ->
            mutableState.update { it.copy(today = today, data = LoadState.Success(cached)) }
            return
        }
        if (showLoading) mutableState.update { it.copy(today = today, data = LoadState.Loading) }
        loadJob = viewModelScope.launch {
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
                mutableState.update { if (it.month == month) it.copy(data = LoadState.Error(e)) else it }
            }
        }
    }
}
