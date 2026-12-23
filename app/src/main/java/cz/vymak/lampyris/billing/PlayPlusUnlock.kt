package cz.vymak.lampyris.billing

import android.app.Activity
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.acknowledgePurchase
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * [PlusUnlock] through the Google Play Billing Library, with no server of our own: the app asks Google Play on the
 * device whether the Google account owns [PLUS_PRODUCT_ID] (every time it comes to the foreground), acknowledges a new
 * purchase (else Google Play refunds it after 3 days) and keeps the answer in [store].
 *
 * Google documents the library as "blocked for apps that aren't signed and uploaded to Google Play". The APK on GitHub
 * has the same key; whether an ordinary account can buy in it is not verified (docs/PLUS_NOTES.md, section 5), so the
 * app handles both answers: [PlusUnlockState.Locked] and [PlusUnlockState.NotOffered]. A license tester in Play Console can also buy (with a test card) in a copy installed
 * another way, as long as the applicationId is the one on Google Play.
 */
internal class PlayPlusUnlock(
    context: Context,
    private val store: PlusUnlockStore,
    private val scope: CoroutineScope,
) : PlusUnlock {

    private val appContext = context.applicationContext

    private val _state = MutableStateFlow<PlusUnlockState>(PlusUnlockState.Checking)
    override val state: StateFlow<PlusUnlockState> = _state.asStateFlow()

    override val unlocked: Flow<Boolean> = store.unlocked

    private val _problems = MutableSharedFlow<PurchaseProblem>(extraBufferCapacity = 1)
    override val problems: Flow<PurchaseProblem> = _problems.asSharedFlow()

    /** One question round at a time (connection, purchases, product), so a slow answer never overwrites a newer one. */
    private val mutex = Mutex()

    private val purchasesListener = PurchasesUpdatedListener { result, purchases ->
        scope.launch { onPurchasesUpdated(result, purchases.orEmpty()) }
    }

    /** Created on first use: a start only for the widget or a background check never binds to Google Play. */
    private val client: BillingClient by lazy {
        BillingClient.newBuilder(appContext)
            .setListener(purchasesListener)
            // Required: a one-time purchase can be paid later (cash at a shop); it unlocks only once it is PURCHASED.
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            // No enableAutoServiceReconnection(): with it a failed setup is retried and its result code does not reach
            // onBillingSetupFinished reliably (an emulator without billing showed "can't check" instead of "not
            // offered"). connect() starts the connection again before every check instead.
            .build()
    }

    override fun start() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            // Also catches a purchase completed or refunded outside the app (a promo code redeemed in the Play Store,
            // a pending payment paid at a shop).
            override fun onStart(owner: LifecycleOwner) = refresh()
        })
    }

    override fun refresh() {
        scope.launch { mutex.withLock { guarded { check() } } }
    }

    override suspend fun purchase(activity: Activity) {
        try {
            startPurchase(activity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The library reports failures as response codes; anything thrown is unexpected, never a crash.
            _problems.tryEmit(PurchaseProblem.FAILED)
        }
    }

    private suspend fun startPurchase(activity: Activity) {
        val product = mutex.withLock {
            val setup = connect()
            if (setup != BillingResponseCode.OK) {
                report(setup)
                return
            }
            val result = client.queryProductDetails(productQuery())
            if (result.billingResult.responseCode != BillingResponseCode.OK) {
                report(result.billingResult.responseCode)
                return
            }
            result.productDetailsList.orEmpty().firstOrNull { it.productId == PLUS_PRODUCT_ID }
        }
        if (product == null) {
            _problems.tryEmit(PurchaseProblem.NOT_AVAILABLE)
            return
        }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(product)
            .apply { product.offer()?.offerToken?.takeIf { it.isNotBlank() }?.let { setOfferToken(it) } }
            .build()
        val flowParams = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(productParams)).build()
        val code = withContext(Dispatchers.Main) {
            if (activity.isFinishing || activity.isDestroyed) return@withContext BillingResponseCode.USER_CANCELED
            client.launchBillingFlow(activity, flowParams).responseCode
        }
        // The outcome of an opened sheet arrives in onPurchasesUpdated.
        if (code == BillingResponseCode.ITEM_ALREADY_OWNED) refresh() else report(code)
    }

    private suspend fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>) {
        val code = result.responseCode
        if (code != BillingResponseCode.OK) {
            if (code == BillingResponseCode.ITEM_ALREADY_OWNED) mutex.withLock { guarded { check() } } else report(code)
            return
        }
        mutex.withLock {
            guarded {
                val updated = purchases.map { it.toPlayPurchase() }
                if (updated.none { it.isPlus }) {
                    check()
                } else {
                    acknowledge(updated)
                    applyCheck(checkUnlock(PlayReply.OK, updated, productReply = null, price = null))
                }
            }
        }
    }

    /** Runs a check; anything the library throws counts as "no answer now" and keeps the stored entitlement. */
    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = PlusUnlockState.Unreachable
        }
    }

    /** Asks Google Play for the purchases and, without a paid or pending one, for the price. Call under [mutex]. */
    private suspend fun check() {
        val setup = connect()
        if (setup != BillingResponseCode.OK) {
            applyCheck(checkUnlock(playReply(setup), emptyList(), productReply = null, price = null))
            return
        }
        val owned = client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build())
        val purchasesReply = playReply(owned.billingResult.responseCode)
        val purchases = owned.purchasesList.orEmpty().map { it.toPlayPurchase() }
        if (purchasesReply != PlayReply.OK || purchases.any { it.isPlus && (it.purchased || it.pending) }) {
            acknowledge(purchases)
            applyCheck(checkUnlock(purchasesReply, purchases, productReply = null, price = null))
            return
        }
        val details = client.queryProductDetails(productQuery())
        val price = details.productDetailsList.orEmpty()
            .firstOrNull { it.productId == PLUS_PRODUCT_ID }
            ?.offer()
            ?.formattedPrice
        applyCheck(checkUnlock(purchasesReply, purchases, playReply(details.billingResult.responseCode), price))
    }

    private suspend fun acknowledge(purchases: List<PlayPurchase>) {
        for (purchase in toAcknowledge(purchases)) {
            val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.token).build()
            // A failure is retried by the next check (Google Play waits 3 days); the purchase unlocks meanwhile.
            client.acknowledgePurchase(params)
        }
    }

    private suspend fun applyCheck(check: UnlockCheck) {
        _state.value = check.state
        val unlocked = check.storeUnlocked ?: return
        try {
            store.setUnlocked(unlocked)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The stored flag stays as it was; the next check writes it again.
        }
    }

    private fun report(responseCode: Int) {
        purchaseProblem(responseCode)?.let { _problems.tryEmit(it) }
    }

    /** Connects when not connected (also after a disconnection); the setup's response code. */
    private suspend fun connect(): Int {
        if (client.isReady) return BillingResponseCode.OK
        // Still connecting after an earlier timeout: a second startConnection would be refused as a developer error.
        if (client.connectionState == BillingClient.ConnectionState.CONNECTING) return BillingResponseCode.SERVICE_TIMEOUT
        return withTimeoutOrNull(CONNECT_TIMEOUT_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                val answered = AtomicBoolean(false)
                client.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) {
                        if (answered.compareAndSet(false, true)) continuation.resume(result.responseCode)
                    }

                    override fun onBillingServiceDisconnected() {
                        // isReady turns false: the next check or purchase connects again.
                    }
                })
            }
        } ?: BillingResponseCode.SERVICE_TIMEOUT
    }

    private fun productQuery(): QueryProductDetailsParams = QueryProductDetailsParams.newBuilder()
        .setProductList(
            listOf(
                QueryProductDetailsParams.Product.newBuilder()
                    .setProductId(PLUS_PRODUCT_ID)
                    .setProductType(ProductType.INAPP)
                    .build(),
            ),
        )
        .build()

    /** The offer to sell: the first one Google Play lists (the base price unless a discount is running). */
    private fun ProductDetails.offer(): ProductDetails.OneTimePurchaseOfferDetails? =
        oneTimePurchaseOfferDetailsList?.firstOrNull() ?: oneTimePurchaseOfferDetails

    private fun Purchase.toPlayPurchase() = PlayPurchase(
        productIds = productsList.map { it.productId },
        purchased = purchaseState == Purchase.PurchaseState.PURCHASED,
        pending = purchaseState == Purchase.PurchaseState.PENDING,
        acknowledged = isAcknowledged,
        token = purchaseToken,
    )

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 15_000L
    }
}
