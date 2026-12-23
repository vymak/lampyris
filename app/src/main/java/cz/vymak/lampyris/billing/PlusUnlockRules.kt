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
    /** False when Google Play's signature does not fit: something else pretends to be Google Play. */
    val genuine: Boolean = true,
) {
    val isPlus: Boolean get() = genuine && PLUS_PRODUCT_ID in productIds

    override fun toString(): String =
        "PlayPurchase(productIds=$productIds, purchased=$purchased, pending=$pending, acknowledged=$acknowledged)"
}

/** The new state and whether the account owns the purchase (null: Google Play did not say). */
internal data class UnlockCheck(val state: PlusUnlockState, val owned: Boolean?)

/**
 * Decides the state from one round of questions to Google Play: [purchasesReply] and [purchases] from
 * queryPurchasesAsync (or the connection setup when it failed), [productReply] and [price] from queryProductDetails
 * (null when it was not asked).
 *
 * Only a successful list of purchases says anything about the ownership; what it does to the stored entitlement is
 * [Entitlement.after]. A failure keeps what is stored, so Plus keeps working offline or while the Play Store updates
 * itself.
 */
internal fun checkUnlock(
    purchasesReply: PlayReply,
    purchases: List<PlayPurchase>,
    productReply: PlayReply?,
    price: String?,
): UnlockCheck = when (purchasesReply) {
    PlayReply.NOT_OFFERED -> UnlockCheck(PlusUnlockState.NotOffered, owned = null)
    PlayReply.TRANSIENT -> UnlockCheck(PlusUnlockState.Unreachable, owned = null)
    PlayReply.OK -> {
        val ai = purchases.filter { it.isPlus }
        when {
            ai.any { it.purchased } -> UnlockCheck(PlusUnlockState.Unlocked, owned = true)
            ai.any { it.pending } -> UnlockCheck(PlusUnlockState.Pending, owned = false)
            else -> UnlockCheck(
                state = when (productReply) {
                    PlayReply.OK -> if (price.isNullOrBlank()) PlusUnlockState.NotOffered else PlusUnlockState.Locked(price)
                    PlayReply.NOT_OFFERED -> PlusUnlockState.NotOffered
                    PlayReply.TRANSIENT, null -> PlusUnlockState.Unreachable
                },
                owned = false,
            )
        }
    }
}

/**
 * What is stored on the device. [missingAt] (epoch milliseconds): the last time Google Play did not list the purchase of an
 * owner; [missingFor]: how long it has not listed it by now; [lost]: Plus was closed because of that.
 */
internal data class Entitlement(
    val unlocked: Boolean,
    val missingAt: Long? = null,
    val missingFor: Long = 0,
    val lost: Boolean = false,
) {
    val notice: PlusNotice?
        get() = when {
            unlocked -> PlusNotice.MISSING.takeIf { missingAt != null }
            lost -> PlusNotice.LOST
            else -> null
        }
}

/** An owner keeps Plus so long after Google Play has stopped listing the purchase. */
internal const val GRACE_MILLIS = 3 * 24 * 60 * 60 * 1000L

/** Between two answers at most this much counts: a phone that finds out the right date jumps by months. */
internal const val GRACE_STEP_MILLIS = 24 * 60 * 60 * 1000L

/**
 * The entitlement after an answer of Google Play ([owned], null: none). Another active Google account or an emptied
 * cache of the Play Store give an empty list too, so a single one does not take Plus away; a refund does after
 * [GRACE_MILLIS]. A clock that was moved back adds nothing.
 */
internal fun Entitlement.after(owned: Boolean?, now: Long): Entitlement {
    if (owned == null || (!owned && !unlocked)) return this
    if (owned) return Entitlement(unlocked = true)
    val missing = missingFor + if (missingAt == null) 0 else (now - missingAt).coerceIn(0, GRACE_STEP_MILLIS)
    return if (missing < GRACE_MILLIS) copy(missingAt = now, missingFor = missing) else Entitlement(unlocked = false, lost = true)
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
