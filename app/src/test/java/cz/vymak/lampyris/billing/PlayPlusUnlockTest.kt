package cz.vymak.lampyris.billing

import android.app.Activity
import com.android.billingclient.api.BillingClient.BillingResponseCode
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The whole way of a purchase with a pretended Google Play. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayPlusUnlockTest {

    private class FakeStore(start: Entitlement = Entitlement(unlocked = false)) : PlusUnlockStore {
        override val entitlement = MutableStateFlow(start)
        var full = false
        override suspend fun update(transform: (Entitlement) -> Entitlement) {
            if (full) throw IOException("No space left on device")
            entitlement.update(transform)
        }
    }

    private class FakeBilling : PlayBilling {
        override val updates = MutableSharedFlow<PlayAnswer<List<PlayPurchase>>>(extraBufferCapacity = 4)
        var connection = BillingResponseCode.OK
        var listed: List<PlayPurchase> = emptyList()
        var sheet = BillingResponseCode.OK
        var price: String? = "249,00 Kč"
        var acknowledgement: CompletableDeferred<Int>? = null
        var acknowledgeError: Exception? = null
        var onAcknowledge: () -> Int = { BillingResponseCode.OK }
        val acknowledged = mutableListOf<String>()
        var asked = 0
        var onPurchases: suspend () -> Unit = {}

        override suspend fun connect() = connection
        override suspend fun purchases(): PlayAnswer<List<PlayPurchase>> {
            asked++
            onPurchases()
            return PlayAnswer(BillingResponseCode.OK, listed)
        }
        override suspend fun price() = PlayAnswer(BillingResponseCode.OK, price)
        override suspend fun acknowledge(token: String): Int {
            acknowledged += token
            acknowledgeError?.let { throw it }
            return acknowledgement?.await() ?: onAcknowledge()
        }
        override suspend fun openSheet(activity: Activity) = sheet
    }

    private val bought = PlayPurchase(listOf(PLUS_PRODUCT_ID), purchased = true, pending = false, acknowledged = false, token = "new")
    private val billing = FakeBilling()
    private val store = FakeStore()
    private var now = 0L

    private fun TestScope.unlock(store: FakeStore = this@PlayPlusUnlockTest.store) =
        PlayPlusUnlock(billing, store, backgroundScope, CopySource.GOOGLE_PLAY) { now }

    private suspend fun PlayPlusUnlock.isUnlocked() = unlocked.first()
    private suspend fun <T> TestScope.collected(flow: Flow<T>): List<T> {
        val result = mutableListOf<T>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.toList(result) }
        return result
    }

    @Test
    fun `Plus opens before the purchase is acknowledged`() = runTest {
        val unlock = unlock()
        unlock.checkNow()
        assertEquals(PlusUnlockState.Locked("249,00 Kč"), unlock.state.value)

        billing.acknowledgement = CompletableDeferred()
        unlock.purchase(Activity())
        billing.updates.emit(PlayAnswer(BillingResponseCode.OK, listOf(bought)))
        runCurrent()
        assertTrue(unlock.isUnlocked())
        assertTrue(store.entitlement.value.unlocked)
        assertEquals(listOf("new"), billing.acknowledged)
    }

    @Test
    fun `a failed acknowledgement takes nothing away and is tried again by the next check`() = runTest {
        val unlock = unlock()
        billing.listed = listOf(bought)
        billing.acknowledgeError = IllegalStateException("gone")
        unlock.checkNow()
        assertEquals(PlusUnlockState.Unlocked, unlock.state.value)
        assertTrue(unlock.isUnlocked())
        billing.acknowledgeError = null
        unlock.checkNow()
        assertEquals(listOf("new", "new"), billing.acknowledged)
    }

    @Test
    fun `a failed acknowledgement is tried again without another start of the app`() = runTest {
        val unlock = unlock()
        val answers = ArrayDeque(listOf(BillingResponseCode.SERVICE_UNAVAILABLE, BillingResponseCode.NETWORK_ERROR))
        billing.onAcknowledge = { answers.removeFirstOrNull() ?: BillingResponseCode.OK }
        billing.listed = listOf(bought)
        unlock.purchase(Activity())
        billing.updates.emit(PlayAnswer(BillingResponseCode.OK, listOf(bought)))
        runCurrent()
        assertTrue(unlock.isUnlocked())
        assertEquals(1, billing.acknowledged.size)
        advanceTimeBy(2_001)
        assertEquals(2, billing.acknowledged.size)
        advanceTimeBy(10_001)
        assertEquals(3, billing.acknowledged.size)
        // Done: nothing is asked any more.
        advanceTimeBy(3_600_000)
        assertEquals(3, billing.acknowledged.size)
    }

    @Test
    fun `a full phone does not lock out somebody who has paid`() = runTest {
        store.full = true
        billing.listed = listOf(bought)
        val unlock = unlock()
        unlock.checkNow()
        assertFalse(store.entitlement.value.unlocked)
        assertTrue(unlock.isUnlocked())
    }

    @Test
    fun `an owner whose purchase is not listed keeps Plus for a few days and is told`() = runTest {
        val store = FakeStore(Entitlement(unlocked = true))
        val unlock = unlock(store)
        unlock.checkNow()
        assertTrue(unlock.isUnlocked())
        assertEquals(PlusNotice.MISSING, unlock.notice.first())
        repeat(3) {
            now += GRACE_STEP_MILLIS
            assertTrue(unlock.isUnlocked())
            unlock.checkNow()
        }
        assertFalse(unlock.isUnlocked())
        assertEquals(PlusNotice.LOST, unlock.notice.first())
        billing.listed = listOf(bought)
        unlock.checkNow()
        assertTrue(unlock.isUnlocked())
        assertNull(unlock.notice.first())
    }

    @Test
    fun `no connection keeps an owner and can be tried again`() = runTest {
        val store = FakeStore(Entitlement(unlocked = true))
        val unlock = unlock(store)
        billing.connection = BillingResponseCode.SERVICE_UNAVAILABLE
        unlock.checkNow()
        assertEquals(PlusUnlockState.Unreachable, unlock.state.value)
        assertTrue(unlock.isUnlocked())
        assertNull(store.entitlement.value.missingAt)
        billing.connection = BillingResponseCode.OK
        billing.listed = listOf(bought)
        unlock.checkNow()
        assertEquals(PlusUnlockState.Unlocked, unlock.state.value)
    }

    @Test
    fun `an already owned purchase is waited for, then said`() = runTest {
        val unlock = unlock()
        val problems = collected(unlock.problems)
        billing.sheet = BillingResponseCode.ITEM_ALREADY_OWNED
        unlock.purchase(Activity())
        assertEquals(3, billing.asked)
        assertEquals(listOf(PurchaseProblem.ALREADY_OWNED), problems)

        // The list catches up at the second question.
        val before = billing.asked
        billing.onPurchases = { if (billing.asked == before + 2) billing.listed = listOf(bought) }
        unlock.purchase(Activity())
        assertTrue(unlock.isUnlocked())
        assertEquals(before + 2, billing.asked)
        assertEquals(1, problems.size)
    }

    @Test
    fun `a pending payment opens Plus only when it is paid`() = runTest {
        val unlock = unlock()
        billing.listed = listOf(bought.copy(purchased = false, pending = true))
        unlock.checkNow()
        assertEquals(PlusUnlockState.Pending, unlock.state.value)
        assertFalse(unlock.isUnlocked())
        assertEquals(emptyList<String>(), billing.acknowledged)
        billing.listed = listOf(bought)
        unlock.checkNow()
        assertTrue(unlock.isUnlocked())
    }

    @Test
    fun `cancelling says nothing, a refused payment says why, and checking is visible`() = runTest {
        val unlock = unlock()
        val problems = collected(unlock.problems)
        val checking = collected(unlock.checking)
        billing.updates.emit(PlayAnswer(BillingResponseCode.USER_CANCELED, emptyList()))
        billing.updates.emit(PlayAnswer(BillingResponseCode.BILLING_UNAVAILABLE, emptyList()))
        runCurrent()
        assertEquals(listOf(PurchaseProblem.NOT_AVAILABLE), problems)
        // Google Play is asked after both.
        assertEquals(listOf(false, true, false, true, false), checking)
        assertEquals(2, billing.asked)
        assertEquals(PlusUnlockState.Locked("249,00 Kč"), unlock.state.value)
    }

    @Test
    fun `a payment that went through counts also when the sheet ended with an error or was closed`() = runTest {
        for (code in listOf(BillingResponseCode.ERROR, BillingResponseCode.NETWORK_ERROR, BillingResponseCode.USER_CANCELED)) {
            val unlock = unlock(FakeStore())
            val problems = collected(unlock.problems)
            billing.acknowledged.clear()
            billing.listed = emptyList()
            unlock.checkNow()
            billing.listed = listOf(bought)
            billing.updates.emit(PlayAnswer(code, emptyList()))
            runCurrent()
            assertTrue(unlock.isUnlocked(), "code $code")
            assertTrue("new" in billing.acknowledged, "code $code")
            assertEquals(emptyList<PurchaseProblem>(), problems, "code $code")
        }
    }

    @Test
    fun `a payment still waiting after an error is no failure`() = runTest {
        val unlock = unlock()
        val problems = collected(unlock.problems)
        billing.listed = listOf(bought.copy(purchased = false, pending = true))
        billing.updates.emit(PlayAnswer(BillingResponseCode.ERROR, emptyList()))
        runCurrent()
        assertEquals(PlusUnlockState.Pending, unlock.state.value)
        assertEquals(emptyList<PurchaseProblem>(), problems)
        assertFalse(unlock.isUnlocked())
    }
}
