package cz.vymak.lampyris.ui.regular

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.ui.history.HISTORY_AHEAD_DAYS
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

/**
 * The finding on the Overview ([Finding]). It needs a year of transactions, so it is looked for once a day at most
 * ([check]) and only the keys are kept. It is an extra: a failure shows nothing and the next start tries again.
 */
class FindingViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val history: TransactionHistoryStore,
    private val preferences: InsightPreferences,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    private val day = MutableStateFlow(today())
    private var checkJob: Job? = null

    val finding: StateFlow<Finding?> = combine(preferences.choices, day) { choices, day -> choices.finding(day) }
        .catch { emit(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            // The payment may have just been entered: rather say nothing until the next check than something wrong.
            history.changes.collect {
                store { choices ->
                    val found = choices.findings
                    if (found == null || found.missing.isEmpty()) choices else choices.copy(findings = found.copy(missing = emptySet()))
                }
            }
        }
    }

    /** The Overview has loaded: looks for today's findings, unless it was done already. */
    fun check() {
        day.value = today()
        start(fresh = false)
    }

    /** Pull to refresh: only a missing payment could have come meanwhile, nothing else is worth another load. */
    fun refresh() {
        if (finding.value is Finding.Missing) start(fresh = true)
    }

    /** Closes the card; what it was about never comes back. */
    fun close(finding: Finding) {
        viewModelScope.launch { store { it.copy(closedFindings = it.closedFindings + finding.keys) } }
    }

    private fun start(fresh: Boolean) {
        if (checkJob?.isActive == true) return
        checkJob = viewModelScope.launch {
            try {
                if (!fresh && preferences.choices.first().findings?.day == day.value) return@launch
                val inputs = loadRegularInputs(repository, management, history, fresh)
                val asOf = inputs.history.today
                val hidden = preferences.choices.first().hiddenPayments
                val found = withContext(computation) {
                    val regular = regularPayments(
                        entries = inputs.history.entries,
                        subscriptions = inputs.subscriptions,
                        recurrences = inputs.recurrences,
                        asOf = asOf,
                        until = asOf.plusDays(HISTORY_AHEAD_DAYS),
                    )
                    val data = paymentMonitor(regular, inputs.subscriptions, hidden, inputs.primary, inputs.history.complete)
                    dayFindings(data, inputs.history.entries, asOf)
                }
                store { it.copy(findings = found) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Nothing to show: the Overview reports its own errors.
            }
        }
    }

    private suspend fun store(change: (InsightChoices) -> InsightChoices) {
        try {
            preferences.update(change)
        } catch (_: IOException) {
            // Not stored: the card follows the stored choices.
        }
    }
}
