package cz.vymak.lampyris.ui.regular

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.ui.common.ChangeGate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate

/** The card of the Overview with the most urgent [Finding]; [FindingsKeeper] looks for them. */
class FindingViewModel(
    private val keeper: FindingsKeeper,
    private val preferences: InsightPreferences,
    changes: Flow<Unit>,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    private val day = MutableStateFlow(today())

    val finding: StateFlow<Finding?> = combine(preferences.choices, day) { choices, day -> choices.finding(day) }
        .catch { emit(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** After a write what is missing is found out again, once the Overview is visible. */
    internal val changeGate: ChangeGate = ChangeGate(viewModelScope, changes) {
        viewModelScope.launch {
            // The keeper learns of the write by itself, but maybe a moment later.
            keeper.onWrite()
            check()
        }
    }

    /** The Overview has loaded. */
    fun check() {
        day.value = today()
        keeper.check()
    }

    fun refresh() = keeper.refresh()

    /** The card was tapped. What it opens says it all, so only a missing payment stays until it comes. */
    fun opened(finding: Finding) {
        if (finding !is Finding.Missing) close(finding)
    }

    /** Closes the card; what it was about never comes back. */
    fun close(finding: Finding) {
        viewModelScope.launch {
            try {
                preferences.update { it.copy(closedFindings = it.closedFindings + finding.ids) }
            } catch (_: IOException) {
                // Not stored: the card follows the stored choices.
            }
        }
    }
}
