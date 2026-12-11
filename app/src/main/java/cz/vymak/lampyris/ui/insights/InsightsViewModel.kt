package cz.vymak.lampyris.ui.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/**
 * State of [InsightsScreen].
 *
 * @param content the breakdown of [mode] in [period]; while another period or mode loads ([isUpdating]) the old
 *   breakdown stays visible (dimmed). The breakdown carries its own [InsightsBreakdown.mode].
 * @param transientError a failed pull-to-refresh while data is shown; the screen shows it once in a snackbar.
 */
data class InsightsUiState(
    val period: Period,
    val mode: InsightsMode = InsightsMode.MERCHANTS,
    val content: LoadState<InsightsBreakdown> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    val isUpdating: Boolean = false,
    val transientError: Throwable? = null,
)

/** How a load presents itself (the same as on the category and budget screens). */
internal enum class InsightsLoadMode { INITIAL, REFRESH, UPDATE, SILENT }

/**
 * Loads one insight endpoint at a time: only the selected mode for the selected period (each call makes the server
 * walk every transaction of the range, PHASE4_NOTES C.5). Results are cached per (mode, period), so switching back
 * is instant; the cache is dropped on pull-to-refresh and whenever [FireflyRepository.changes] emits (a write
 * anywhere in the app), which also reloads the visible breakdown silently.
 */
class InsightsViewModel(
    private val extras: ExtrasRepository,
    private val repository: FireflyRepository,
    today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(InsightsUiState(period = Period.thisMonth(today())))
    val state: StateFlow<InsightsUiState> = _state.asStateFlow()

    private data class CacheKey(val mode: InsightsMode, val period: Period)

    /** Most recently used last; trimmed to [CACHE_SIZE]. Touched on the main thread only. */
    private val cache = LinkedHashMap<CacheKey, InsightsBreakdown>(16, 0.75f, true)

    /** Mode and period of the breakdown in [InsightsUiState.content] when it is a success. */
    private var shownKey: CacheKey? = null

    private var loadJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        load(InsightsLoadMode.INITIAL)
        changeGate = ChangeGate(viewModelScope, repository.changes) {
            cache.clear()
            load(InsightsLoadMode.SILENT)
        }
    }

    fun setPeriod(period: Period) {
        if (period == _state.value.period) return
        _state.update { it.copy(period = period) }
        showOrLoad()
    }

    fun setMode(mode: InsightsMode) {
        if (mode == _state.value.mode) return
        _state.update { it.copy(mode = mode) }
        showOrLoad()
    }

    /** Pull-to-refresh: drops the cache and reloads the visible breakdown, keeping it on screen meanwhile. */
    fun refresh() {
        cache.clear()
        load(InsightsLoadMode.REFRESH)
    }

    fun retry() = load(InsightsLoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    /** Shows the cached breakdown of the current mode and period, or loads it. */
    private fun showOrLoad() {
        val s = _state.value
        val cached = cache[CacheKey(s.mode, s.period)]
        if (cached != null) {
            loadJob?.cancel()
            shownKey = CacheKey(s.mode, s.period)
            // The cancelled job may have been a pull-to-refresh: its indicator must not stay on.
            _state.update { it.copy(content = LoadState.Success(cached), isUpdating = false, isRefreshing = false) }
        } else {
            load(InsightsLoadMode.UPDATE)
        }
    }

    private fun load(mode: InsightsLoadMode) {
        loadJob?.cancel()
        val period = _state.value.period
        val viewMode = _state.value.mode
        val key = CacheKey(viewMode, period)
        _state.update { s ->
            when (mode) {
                InsightsLoadMode.INITIAL -> s.copy(content = LoadState.Loading, isRefreshing = false, isUpdating = false)
                InsightsLoadMode.REFRESH -> s.copy(isRefreshing = true)
                InsightsLoadMode.UPDATE -> if (s.content is LoadState.Success) {
                    s.copy(isUpdating = true)
                } else {
                    s.copy(content = LoadState.Loading)
                }
                InsightsLoadMode.SILENT -> s
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val breakdown = coroutineScope {
                    val items = async { fetch(viewMode, period) }
                    val primary = async { primaryCurrencyOrNull() }
                    insightsBreakdown(viewMode, items.await(), primary.await())
                }
                cache[key] = breakdown
                while (cache.size > CACHE_SIZE) cache.remove(cache.keys.first())
                shownKey = key
                _state.update {
                    it.copy(content = LoadState.Success(breakdown), isRefreshing = false, isUpdating = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { s ->
                    // Data of another period or mode (UPDATE in flight) must not stay on screen as if it were this one.
                    val keepData = s.content is LoadState.Success && shownKey == key &&
                        (mode == InsightsLoadMode.REFRESH || mode == InsightsLoadMode.SILENT)
                    when {
                        keepData && mode == InsightsLoadMode.REFRESH ->
                            s.copy(isRefreshing = false, isUpdating = false, transientError = e)
                        keepData -> s.copy(isRefreshing = false, isUpdating = false)
                        else -> s.copy(content = LoadState.Error(e), isRefreshing = false, isUpdating = false)
                    }
                }
            }
        }
    }

    private suspend fun fetch(mode: InsightsMode, period: Period): List<NamedAmount> = when (mode) {
        InsightsMode.MERCHANTS -> extras.expensesByCounterparty(period.start, period.end)
        InsightsMode.TAGS -> extras.expensesByTag(period.start, period.end)
        InsightsMode.INCOME -> extras.incomeByRevenue(period.start, period.end)
    }

    /** The primary currency picks the shown currency; without it the largest row's currency is used. */
    private suspend fun primaryCurrencyOrNull(): Currency? = try {
        repository.primaryCurrency()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        /** Breakdowns kept for instant switching (3 modes x a few periods). */
        const val CACHE_SIZE = 12
    }
}
