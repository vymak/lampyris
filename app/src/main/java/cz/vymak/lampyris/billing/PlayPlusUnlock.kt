package cz.vymak.lampyris.billing

import android.app.Activity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.android.billingclient.api.BillingClient.BillingResponseCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [PlusUnlock] through Google Play ([PlayBilling]), with no server of our own: the app asks Google Play on the device
 * whether the Google account owns [PLUS_PRODUCT_ID] (every time it comes to the foreground), acknowledges a new
 * purchase (else Google Play refunds it after 3 days) and keeps the answer in [store].
 *
 * Google documents the library as "blocked for apps that aren't signed and uploaded to Google Play". The APK on GitHub
 * has the same key; whether an ordinary account can buy in it is not verified (docs/PLUS_NOTES.md, section 5), so the
 * app handles both answers: [PlusUnlockState.Locked] and [PlusUnlockState.NotOffered]. A license tester in Play Console
 * can also buy (with a test card) in a copy installed another way, as long as the applicationId is the one on Google Play.
 */
internal class PlayPlusUnlock(
    private val billing: PlayBilling,
    private val store: PlusUnlockStore,
    private val scope: CoroutineScope,
    override val copySource: CopySource,
    private val now: () -> Long = System::currentTimeMillis,
) : PlusUnlock {

    private val _state = MutableStateFlow<PlusUnlockState>(PlusUnlockState.Checking)
    override val state: StateFlow<PlusUnlockState> = _state.asStateFlow()

    /** What Google Play has just confirmed counts at once, also when it could not be stored (a full phone). */
    override val unlocked: Flow<Boolean> =
        combine(store.entitlement, _state) { stored, state -> stored.unlocked || state == PlusUnlockState.Unlocked }
            .distinctUntilChanged()

    override val notice: Flow<PlusNotice?> = store.entitlement.map { it.notice }.distinctUntilChanged()

    private val _checking = MutableStateFlow(false)
    override val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _problems = MutableSharedFlow<PurchaseProblem>(extraBufferCapacity = 1)
    override val problems: Flow<PurchaseProblem> = _problems.asSharedFlow()

    /** One question round at a time (connection, purchases, product), so a slow answer never overwrites a newer one. */
    private val mutex = Mutex()
    private var acknowledging: Job? = null

    init {
        // Undispatched: subscribed before the first sheet can open.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { billing.updates.collect { onSheetClosed(it) } }
    }

    override fun start() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            // Also catches a purchase completed or refunded outside the app (a promo code redeemed in the Play Store,
            // a pending payment paid at a shop).
            override fun onStart(owner: LifecycleOwner) {
                scope.launch { checkNow() }
            }
        })
    }

    override suspend fun checkNow() = mutex.withLock { guarded { check() } }

    override suspend fun purchase(activity: Activity) {
        try {
            val code = mutex.withLock {
                val setup = billing.connect()
                if (setup == BillingResponseCode.OK) billing.openSheet(activity) else setup
            }
            // The outcome of an opened sheet arrives in the updates.
            if (code == BillingResponseCode.ITEM_ALREADY_OWNED) findOwned() else report(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The library reports failures as response codes; anything thrown is unexpected, never a crash.
            _problems.tryEmit(PurchaseProblem.FAILED)
        }
    }

    private suspend fun onSheetClosed(answer: PlayAnswer<List<PlayPurchase>>) {
        when (answer.code) {
            BillingResponseCode.ITEM_ALREADY_OWNED -> findOwned()
            BillingResponseCode.OK -> mutex.withLock {
                guarded { if (answer.value.none { it.isPlus }) check() else settle(answer.value) }
            }
            // The payment may have gone through although the sheet ended with an error or was closed: Google Play knows.
            else -> {
                checkNow()
                if (_state.value != PlusUnlockState.Unlocked && _state.value != PlusUnlockState.Pending) report(answer.code)
            }
        }
    }

    /** Google Play says it is owned: it may take a moment until the purchase is in its list. */
    private suspend fun findOwned() {
        repeat(OWNED_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(OWNED_RETRY_MILLIS)
            checkNow()
            if (_state.value == PlusUnlockState.Unlocked || _state.value == PlusUnlockState.Pending) return
        }
        _problems.tryEmit(PurchaseProblem.ALREADY_OWNED)
    }

    /** Runs a check; anything the library throws counts as "no answer now" and keeps the stored entitlement. */
    private suspend fun guarded(block: suspend () -> Unit) {
        _checking.value = true
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = PlusUnlockState.Unreachable
        } finally {
            _checking.value = false
        }
    }

    /** Asks Google Play for the purchases and, without a paid or pending one, for the price. Call under [mutex]. */
    private suspend fun check() {
        val setup = billing.connect()
        if (setup != BillingResponseCode.OK) {
            apply(checkUnlock(playReply(setup), emptyList(), productReply = null, price = null))
            return
        }
        val owned = billing.purchases()
        val reply = playReply(owned.code)
        if (reply != PlayReply.OK) {
            apply(checkUnlock(reply, emptyList(), productReply = null, price = null))
        } else if (owned.value.any { it.isPlus && (it.purchased || it.pending) }) {
            settle(owned.value)
        } else {
            val price = billing.price()
            apply(checkUnlock(reply, owned.value, playReply(price.code), price.value))
        }
    }

    /** A paid or a pending purchase. Opens Plus first: the buyer must not wait for the acknowledgement. */
    private suspend fun settle(purchases: List<PlayPurchase>) {
        apply(checkUnlock(PlayReply.OK, purchases, productReply = null, price = null))
        if (!acknowledge(purchases)) acknowledgeLater()
    }

    /** True when Google Play waits for nothing any more. */
    private suspend fun acknowledge(purchases: List<PlayPurchase>): Boolean {
        var done = true
        for (purchase in toAcknowledge(purchases)) {
            try {
                if (billing.acknowledge(purchase.token) != BillingResponseCode.OK) done = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // It says nothing about the purchase itself.
                done = false
            }
        }
        return done
    }

    /**
     * Google Play refunds what is not acknowledged in 3 days, and the buyer, who sees Plus open, has no reason to come back
     * soon. After the last attempt the next check on a start of the app tries again.
     */
    private fun acknowledgeLater() {
        if (acknowledging?.isActive == true) return
        acknowledging = scope.launch {
            for (wait in ACKNOWLEDGE_RETRY_MILLIS) {
                delay(wait)
                val done = mutex.withLock {
                    try {
                        val owned = if (billing.connect() == BillingResponseCode.OK) billing.purchases() else null
                        owned?.code == BillingResponseCode.OK && acknowledge(owned.value)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                }
                if (done) return@launch
            }
        }
    }

    private suspend fun apply(check: UnlockCheck) {
        _state.value = check.state
        try {
            store.update { it.after(check.owned, now()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The stored entitlement stays as it was; the next check writes it again.
        }
    }

    private fun report(responseCode: Int) {
        purchaseProblem(responseCode)?.let { _problems.tryEmit(it) }
    }

    private companion object {
        const val OWNED_ATTEMPTS = 3
        const val OWNED_RETRY_MILLIS = 2_000L
        val ACKNOWLEDGE_RETRY_MILLIS = listOf(2_000L, 10_000L, 60_000L, 600_000L)
    }
}
