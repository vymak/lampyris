package cz.vymak.lampyris.billing

import android.app.Activity
import android.content.Context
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** One answer of Google Play: a BillingResponseCode and, when it is OK, the [value]. */
internal class PlayAnswer<out T>(val code: Int, val value: T)

/** What [PlayPlusUnlock] needs of Google Play: [GooglePlayBilling] in the app, a fake in tests. */
internal interface PlayBilling {

    /** The outcome of the purchase sheet, also of one that was completed later. */
    val updates: Flow<PlayAnswer<List<PlayPurchase>>>

    /** Connects when not connected. */
    suspend fun connect(): Int

    /** The purchases of the active Google account. */
    suspend fun purchases(): PlayAnswer<List<PlayPurchase>>

    /** The price as Google Play formats it; null when it does not list the product. */
    suspend fun price(): PlayAnswer<String?>

    /** Without it Google Play refunds a purchase after 3 days. */
    suspend fun acknowledge(token: String): Int

    /** Opens the purchase sheet; its outcome arrives in [updates]. */
    suspend fun openSheet(activity: Activity): Int
}

/** [PlayBilling] through the Google Play Billing Library. Used under the lock of [PlayPlusUnlock], [updates] apart. */
internal class GooglePlayBilling(context: Context) : PlayBilling {

    private val appContext = context.applicationContext
    private val updateChannel = Channel<PlayAnswer<List<PlayPurchase>>>(Channel.UNLIMITED)
    override val updates: Flow<PlayAnswer<List<PlayPurchase>>> = updateChannel.receiveAsFlow()

    private val listener = PurchasesUpdatedListener { result, purchases ->
        updateChannel.trySend(PlayAnswer(result.responseCode, purchases.orEmpty().map { it.toPlayPurchase() }))
    }

    /** Created on first use: a start only for the widget or a background check never binds to Google Play. */
    private var client: BillingClient? = null

    private fun newClient(): BillingClient = BillingClient.newBuilder(appContext)
        .setListener(listener)
        // Required: a one-time purchase can be paid later (cash at a shop); it unlocks only once it is PURCHASED.
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        // No enableAutoServiceReconnection(): with it a failed setup is retried and its result code does not reach
        // onBillingSetupFinished reliably (an emulator without billing showed "can't check" instead of "not offered").
        // connect() starts the connection again before every check instead.
        .build()

    override suspend fun connect(): Int {
        client?.takeIf { it.isReady }?.let { return BillingResponseCode.OK }
        // A connection that hangs never leaves CONNECTING, and a second start on it is refused: always a new client.
        client?.endConnection()
        val fresh = newClient().also { client = it }
        val code = withTimeoutOrNull(CONNECT_TIMEOUT_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                val answered = AtomicBoolean(false)
                fun answer(code: Int) {
                    if (answered.compareAndSet(false, true)) continuation.resume(code)
                }
                fresh.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) = answer(result.responseCode)

                    // Later isReady turns false and the next check connects again.
                    override fun onBillingServiceDisconnected() = answer(BillingResponseCode.SERVICE_DISCONNECTED)
                })
            }
        }
        return code ?: BillingResponseCode.SERVICE_UNAVAILABLE
    }

    private val ready: BillingClient get() = checkNotNull(client) { "connect() first" }

    override suspend fun purchases(): PlayAnswer<List<PlayPurchase>> {
        val params = QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build()
        val result = ready.queryPurchasesAsync(params)
        return PlayAnswer(result.billingResult.responseCode, result.purchasesList.orEmpty().map { it.toPlayPurchase() })
    }

    private suspend fun product(): PlayAnswer<ProductDetails?> {
        val product = QueryProductDetailsParams.Product.newBuilder().setProductId(PLUS_PRODUCT_ID).setProductType(ProductType.INAPP).build()
        val result = ready.queryProductDetails(QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build())
        return PlayAnswer(
            result.billingResult.responseCode,
            result.productDetailsList.orEmpty().firstOrNull { it.productId == PLUS_PRODUCT_ID },
        )
    }

    override suspend fun price(): PlayAnswer<String?> = product().let { PlayAnswer(it.code, it.value?.offer()?.formattedPrice) }

    override suspend fun acknowledge(token: String): Int =
        ready.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()).responseCode

    override suspend fun openSheet(activity: Activity): Int {
        val answer = product()
        if (answer.code != BillingResponseCode.OK) return answer.code
        val product = answer.value ?: return BillingResponseCode.ITEM_UNAVAILABLE
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(product)
            .apply { product.offer()?.offerToken?.takeIf { it.isNotBlank() }?.let { setOfferToken(it) } }
            .build()
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(productParams)).build()
        return withContext(Dispatchers.Main) {
            if (activity.isFinishing || activity.isDestroyed) return@withContext BillingResponseCode.USER_CANCELED
            ready.launchBillingFlow(activity, params).responseCode
        }
    }

    /** The offer to sell: the first one Google Play lists (the base price unless a discount is running). */
    private fun ProductDetails.offer(): ProductDetails.OneTimePurchaseOfferDetails? =
        oneTimePurchaseOfferDetailsList?.firstOrNull() ?: oneTimePurchaseOfferDetails

    private fun Purchase.toPlayPurchase() = PlayPurchase(
        productIds = productsList.map { it.productId },
        purchased = purchaseState == Purchase.PurchaseState.PURCHASED,
        pending = purchaseState == Purchase.PurchaseState.PENDING,
        acknowledged = isAcknowledged,
        token = purchaseToken,
        genuine = PurchaseSignature.isGenuine(PLAY_PUBLIC_KEY, originalJson, signature),
    )

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 15_000L
    }
}
