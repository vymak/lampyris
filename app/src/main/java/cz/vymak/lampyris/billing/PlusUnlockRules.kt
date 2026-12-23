package cz.vymak.lampyris.billing

import com.android.billingclient.api.BillingClient.BillingResponseCode

/**
 * Product id of the one-time purchase of Lampyris Plus: a one-time product in Play Console
 * (Monetize with Play → Products → One-time products). Google Play never lets an id be reused, so never change it:
 * the id comes from the time when the purchase unlocked only the AI features. Whoever bought them owns Plus.
 */
const val PLUS_PRODUCT_ID = "ai_features"

/** One answer of Google Play, reduced to what decides the state. */
internal enum class PlayReply {
    OK,

    /** Google Play does not sell to this copy of the app (not from Google Play, no Play Store, product missing). */
    NOT_OFFERED,

    /** Worth asking again later (offline, service busy or disconnected, timeout, unknown error). */
    TRANSIENT,
}

internal fun playReply(responseCode: Int): PlayReply = when (responseCode) {
    BillingResponseCode.OK -> PlayReply.OK
    BillingResponseCode.BILLING_UNAVAILABLE,
    BillingResponseCode.FEATURE_NOT_SUPPORTED,
    BillingResponseCode.DEVELOPER_ERROR,
    BillingResponseCode.ITEM_UNAVAILABLE,
    -> PlayReply.NOT_OFFERED
    else -> PlayReply.TRANSIENT
}

/** A purchase as Google Play reports it: only what the rules need (the library's Purchase needs Android to parse). */
internal data class PlayPurchase(
    val productIds: List<String>,
    /** Paid ([com.android.billingclient.api.Purchase.PurchaseState.PURCHASED]). */
    val purchased: Boolean,
    /** Waiting for the payment ([com.android.billingclient.api.Purchase.PurchaseState.PENDING]). */
    val pending: Boolean,
    val acknowledged: Boolean,
    val token: String,
) {
    val isPlus: Boolean get() = PLUS_PRODUCT_ID in productIds

    override fun toString(): String =
        "PlayPurchase(productIds=$productIds, purchased=$purchased, pending=$pending, acknowledged=$acknowledged)"
}

/** The new state and, when Google Play's answer settles it, the entitlement to store (null: keep the stored one). */
internal data class UnlockCheck(val state: PlusUnlockState, val storeUnlocked: Boolean?)

/**
 * Decides the state from one round of questions to Google Play: [purchasesReply] and [purchases] from
 * queryPurchasesAsync (or the connection setup when it failed), [productReply] and [price] from queryProductDetails
 * (null when it was not asked).
 *
 * Only a successful list of purchases changes the stored entitlement: a paid purchase stores true, a list without it
 * stores false (refunded or revoked). A failure keeps what is stored, so Plus keeps working offline or while the
 * Play Store updates itself.
 */
internal fun checkUnlock(
    purchasesReply: PlayReply,
    purchases: List<PlayPurchase>,
    productReply: PlayReply?,
    price: String?,
): UnlockCheck = when (purchasesReply) {
    PlayReply.NOT_OFFERED -> UnlockCheck(PlusUnlockState.NotOffered, storeUnlocked = null)
    PlayReply.TRANSIENT -> UnlockCheck(PlusUnlockState.Unreachable, storeUnlocked = null)
    PlayReply.OK -> {
        val ai = purchases.filter { it.isPlus }
        when {
            ai.any { it.purchased } -> UnlockCheck(PlusUnlockState.Unlocked, storeUnlocked = true)
            ai.any { it.pending } -> UnlockCheck(PlusUnlockState.Pending, storeUnlocked = false)
            else -> UnlockCheck(
                state = when (productReply) {
                    PlayReply.OK -> if (price.isNullOrBlank()) PlusUnlockState.NotOffered else PlusUnlockState.Locked(price)
                    PlayReply.NOT_OFFERED -> PlusUnlockState.NotOffered
                    PlayReply.TRANSIENT, null -> PlusUnlockState.Unreachable
                },
                storeUnlocked = false,
            )
        }
    }
}

/** The purchases Google Play still waits for an acknowledgement of (it refunds them after 3 days). */
internal fun toAcknowledge(purchases: List<PlayPurchase>): List<PlayPurchase> =
    purchases.filter { it.isPlus && it.purchased && !it.acknowledged }

/**
 * The problem to show for a failed purchase ([responseCode] of launchBillingFlow or of the purchase update), or null
 * when there is none to show: done, cancelled by the user, or already owned (a check then unlocks).
 */
internal fun purchaseProblem(responseCode: Int): PurchaseProblem? = when (responseCode) {
    BillingResponseCode.OK,
    BillingResponseCode.USER_CANCELED,
    BillingResponseCode.ITEM_ALREADY_OWNED,
    -> null
    BillingResponseCode.NETWORK_ERROR,
    BillingResponseCode.SERVICE_UNAVAILABLE,
    BillingResponseCode.SERVICE_DISCONNECTED,
    BillingResponseCode.SERVICE_TIMEOUT,
    -> PurchaseProblem.NETWORK
    else -> when (playReply(responseCode)) {
        PlayReply.NOT_OFFERED -> PurchaseProblem.NOT_AVAILABLE
        else -> PurchaseProblem.FAILED
    }
}
