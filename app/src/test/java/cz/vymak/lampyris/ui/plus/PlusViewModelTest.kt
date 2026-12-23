package cz.vymak.lampyris.ui.plus

import android.app.Activity
import cz.vymak.lampyris.billing.CopySource
import cz.vymak.lampyris.billing.PlusNotice
import cz.vymak.lampyris.billing.PlusUnlock
import cz.vymak.lampyris.billing.PlusUnlockState
import cz.vymak.lampyris.billing.PurchaseProblem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** Google Play as the test sets it; [purchase] counts the purchase sheets opened. */
private class FakePlusUnlock(initial: PlusUnlockState = PlusUnlockState.Locked("249,00 Kč")) : PlusUnlock {
    override val unlocked = MutableStateFlow(false)
    override val state = MutableStateFlow(initial)
    override val problems = MutableSharedFlow<PurchaseProblem>(extraBufferCapacity = 1)
    var purchases = 0
    var refreshes = 0

    override fun start() = Unit

    override suspend fun checkNow() {
        refreshes++
        gate?.await()
        answer?.let { state.value = it }
    }

    var gate: CompletableDeferred<Unit>? = null
    var answer: PlusUnlockState? = null
    override val checking = MutableStateFlow(false)
    override val notice = MutableStateFlow<PlusNotice?>(null)
    override val copySource = CopySource.ELSEWHERE

    override suspend fun purchase(activity: Activity) {
        purchases++
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PlusViewModelTest {

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `only a purchase started here is confirmed`() {
        val unlock = FakePlusUnlock()
        val vm = PlusViewModel(unlock)
        assertEquals(PlusUnlockState.Locked("249,00 Kč"), vm.state.value.unlock)
        assertEquals(false, vm.state.value.owned)

        vm.purchase(Activity())
        assertEquals(1, unlock.purchases)
        assertFalse(vm.state.value.purchasing)
        assertFalse(vm.state.value.justBought)

        unlock.unlocked.value = true
        assertTrue(vm.state.value.justBought)
        assertEquals(true, vm.state.value.owned)
        vm.boughtShown()
        unlock.unlocked.value = false
        unlock.unlocked.value = true
        assertFalse(vm.state.value.justBought, "a promo code or another device is not confirmed")
    }

    @Test
    fun `no purchase sheet unless Google Play sells it and Plus is still locked`() {
        val unlock = FakePlusUnlock(PlusUnlockState.NotOffered)
        val vm = PlusViewModel(unlock)
        vm.purchase(Activity())
        unlock.state.value = PlusUnlockState.Pending
        vm.purchase(Activity())
        assertEquals(0, unlock.purchases)

        unlock.state.value = PlusUnlockState.Locked("9,99 €")
        unlock.unlocked.value = true
        vm.purchase(Activity())
        assertEquals(0, unlock.purchases)
    }

    @Test
    fun `a failed purchase is shown once and does not confirm a later unlock`() {
        val unlock = FakePlusUnlock()
        val vm = PlusViewModel(unlock)
        vm.purchase(Activity())
        unlock.problems.tryEmit(PurchaseProblem.NETWORK)
        assertEquals(PurchaseProblem.NETWORK, vm.state.value.problem)
        vm.problemShown()
        assertNull(vm.state.value.problem)

        unlock.unlocked.value = true
        assertFalse(vm.state.value.justBought)

        assertFalse(vm.state.value.canLockForTesting)
    }

    @Test
    fun `the same answer to Check again is said, another one is not`() {
        val unlock = FakePlusUnlock(PlusUnlockState.Unreachable)
        val vm = PlusViewModel(unlock)
        vm.checkAgain()
        assertTrue(vm.state.value.unchanged)
        vm.unchangedShown()
        unlock.answer = PlusUnlockState.Locked("249,00 Kč")
        vm.checkAgain()
        assertFalse(vm.state.value.unchanged)
        assertEquals(PlusUnlockState.Locked("249,00 Kč"), vm.state.value.unlock)

        // While Google Play is being asked another tap asks nothing.
        unlock.checking.value = true
        vm.checkAgain()
        assertEquals(2, unlock.refreshes)
    }

    @Test
    fun `a problem belongs to the screen that started the purchase`() {
        val unlock = FakePlusUnlock()
        val below = PlusViewModel(unlock)
        val above = PlusViewModel(unlock)
        above.purchase(Activity())
        unlock.problems.tryEmit(PurchaseProblem.NETWORK)
        assertEquals(PurchaseProblem.NETWORK, above.state.value.problem)
        assertNull(below.state.value.problem)
    }
}
