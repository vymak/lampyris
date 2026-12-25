package cz.vymak.lampyris.ui.recurrences

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.CancellationException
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

@Immutable
data class RecurrencesUiState(
    val content: LoadState<RecurrencesData> = LoadState.Loading,
    val isRefreshing: Boolean = false,
)

/**
 * State holder of [RecurrencesScreen]: loads all recurrences ([ManagementRepository.recurrences]) and the primary
 * currency, builds the sorted list and the monthly estimate, and reloads after every write
 * ([FireflyRepository.changes] also carries management writes).
 */
class RecurrencesViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(RecurrencesUiState())
    val state: StateFlow<RecurrencesUiState> = _state.asStateFlow()

    private val _errors = Channel<Throwable>(Channel.BUFFERED)

    /** Failures of refreshes while content is shown (for a snackbar). */
    val errors: Flow<Throwable> = _errors.receiveAsFlow()

    private var loadJob: Job? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        changeGate = ChangeGate(viewModelScope, repository.changes, today) { load(LoadMode.SILENT) }
        load(LoadMode.INITIAL)
    }

    /** Pull-to-refresh. */
    fun refresh() = load(LoadMode.PULL)

    /** "Zkusit znovu" of the error state. */
    fun retry() = load(LoadMode.INITIAL)

    private fun load(mode: LoadMode) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update {
                when (mode) {
                    LoadMode.INITIAL -> it.copy(content = LoadState.Loading, isRefreshing = false)
                    LoadMode.PULL -> it.copy(isRefreshing = true)
                    LoadMode.SILENT -> it
                }
            }
            try {
                val data = coroutineScope {
                    val primary = async { primaryCurrencyOrNull() }
                    val recurrences = management.recurrences()
                    buildRecurrencesData(recurrences, today(), primary.await())
                }
                _state.update { it.copy(content = LoadState.Success(data), isRefreshing = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                val hasContent = _state.value.content is LoadState.Success
                _state.update {
                    if (hasContent) it.copy(isRefreshing = false) else it.copy(content = LoadState.Error(e), isRefreshing = false)
                }
                if (hasContent && mode != LoadMode.SILENT) _errors.send(e)
            }
        }
    }

    /** The primary currency is only the fallback and the order of the totals, so a failure is not fatal. */
    private suspend fun primaryCurrencyOrNull(): Currency? = try {
        repository.primaryCurrency()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private enum class LoadMode { INITIAL, PULL, SILENT }
}
