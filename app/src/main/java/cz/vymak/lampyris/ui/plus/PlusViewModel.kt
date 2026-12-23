package cz.vymak.lampyris.ui.plus

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.billing.CopySource
import cz.vymak.lampyris.billing.PlusNotice
import cz.vymak.lampyris.billing.PlusUnlock
import cz.vymak.lampyris.billing.PlusUnlockState
import cz.vymak.lampyris.billing.PurchaseProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlusUiState(
    /** The stored entitlement, which is what counts; null until it is read. */
    val owned: Boolean? = null,
    /** What Google Play says about the purchase. */
    val unlock: PlusUnlockState = PlusUnlockState.Checking,
    /** Google Play is being asked right now. */
    val checking: Boolean = false,
    /** "Check again" has brought the same answer; shown once, then [PlusViewModel.unchangedShown]. */
    val unchanged: Boolean = false,
    /** Google Play does not list the owner's purchase any more. */
    val notice: PlusNotice? = null,
    val copySource: CopySource = CopySource.ELSEWHERE,
    /** The purchase sheet is being prepared (product details); the outcome arrives later in [unlock]. */
    val purchasing: Boolean = false,
    /** A purchase started here has just unlocked Plus; shown once, then [PlusViewModel.boughtShown]. */
    val justBought: Boolean = false,
    /** A purchase that did not happen, shown once in a snackbar, then [PlusViewModel.problemShown]. */
    val problem: PurchaseProblem? = null,
    /** Debug builds: offers to lock Plus again. */
    val canLockForTesting: Boolean = false,
)

/** The purchase on the Lampyris Plus screen. */
class PlusViewModel(private val unlock: PlusUnlock) : ViewModel() {

    private val _state = MutableStateFlow(
        PlusUiState(copySource = unlock.copySource, canLockForTesting = unlock.canLockForTesting),
    )
    val state: StateFlow<PlusUiState> = _state.asStateFlow()

    /** The user started a purchase here: only that one is confirmed with [PlusUiState.justBought]. */
    private var awaitingPurchase = false

    init {
        viewModelScope.launch {
            unlock.unlocked.catch { emit(false) }.collect { owned ->
                val bought = owned && awaitingPurchase
                if (owned) awaitingPurchase = false
                _state.update { it.copy(owned = owned, justBought = it.justBought || bought) }
            }
        }
        viewModelScope.launch {
            unlock.state.collect { answer -> _state.update { it.copy(unlock = answer) } }
        }
        viewModelScope.launch {
            unlock.checking.collect { checking -> _state.update { it.copy(checking = checking) } }
        }
        viewModelScope.launch {
            unlock.notice.catch { emit(null) }.collect { notice -> _state.update { it.copy(notice = notice) } }
        }
        viewModelScope.launch {
            unlock.problems.collect { problem ->
                // Another Plus screen in the back stack has its own: only the one that started the purchase tells it.
                if (!awaitingPurchase) return@collect
                awaitingPurchase = false
                _state.update { it.copy(problem = problem) }
            }
        }
    }

    /** Asks Google Play again (no answer, a pending payment, a promo code redeemed in the Play Store). */
    fun checkAgain() {
        if (_state.value.checking) return
        viewModelScope.launch {
            val before = unlock.state.value
            unlock.checkNow()
            if (unlock.state.value == before && _state.value.owned != true) _state.update { it.copy(unchanged = true) }
        }
    }

    fun unchangedShown() = _state.update { it.copy(unchanged = false) }

    /** Opens Google Play's purchase sheet over [activity] (only while it sells the purchase). */
    fun purchase(activity: Activity) {
        val current = _state.value
        if (current.purchasing || current.unlock !is PlusUnlockState.Locked || current.owned != false) return
        awaitingPurchase = true
        _state.update { it.copy(purchasing = true) }
        viewModelScope.launch {
            try {
                unlock.purchase(activity)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                awaitingPurchase = false
                _state.update { it.copy(problem = PurchaseProblem.FAILED) }
            } finally {
                _state.update { it.copy(purchasing = false) }
            }
        }
    }

    fun boughtShown() = _state.update { it.copy(justBought = false) }

    fun problemShown() = _state.update { it.copy(problem = null) }

    /** Debug builds only: forgets the simulated purchase. */
    fun lockForTesting() {
        if (!unlock.canLockForTesting) return
        viewModelScope.launch { runCatching { unlock.lockForTesting() }.onFailure { if (it is CancellationException) throw it } }
    }
}
