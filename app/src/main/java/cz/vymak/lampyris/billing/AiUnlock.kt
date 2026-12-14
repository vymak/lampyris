package cz.vymak.lampyris.billing

import android.app.Activity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The AI features are unlocked by a one-time purchase on Google Play ([AI_PRODUCT_ID]). A copy of the app that Google
 * Play does not sell to (installed from GitHub, no Play Store) never offers them.
 *
 * Implemented by [PlayAiUnlock] in release builds and by [DebugAiUnlock] in debug builds (their `.debug`
 * applicationId is not the app on Google Play, so Google Play would never sell to them).
 */
interface AiUnlock {

    /**
     * The stored entitlement: true from the moment Google Play confirms the purchase until a later check says it is
     * gone (refunded). Emits at once from the device, without asking Google Play, so the AI works offline and in the
     * widget. This is what [cz.vymak.lampyris.domain.ai.AiSettings.unlocked] follows.
     */
    val unlocked: Flow<Boolean>

    /** What Google Play says now, for the purchase item in Settings → Artificial intelligence. */
    val state: StateFlow<AiUnlockState>

    /** One-off problems of a purchase the user started, for a snackbar. */
    val problems: Flow<PurchaseProblem>

    /** Asks Google Play every time the app comes to the foreground. Call once, on the main thread. */
    fun start()

    /** Asks Google Play again now ("Try again"). */
    fun refresh()

    /** Opens Google Play's purchase sheet over [activity]; the outcome arrives in [state] or [problems]. */
    suspend fun purchase(activity: Activity)

    /** True only in debug builds: Settings offers to lock the AI again, to test the purchase item. */
    val canLockForTesting: Boolean get() = false

    /** Debug builds only: forgets the (simulated) purchase. */
    suspend fun lockForTesting() {}
}

/** What Google Play says about the purchase. */
sealed interface AiUnlockState {
    /** Google Play has not answered yet. */
    data object Checking : AiUnlockState

    /** The purchase is owned. */
    data object Unlocked : AiUnlockState

    /** Google Play sells the purchase; [price] is formatted by Google Play (e.g. "50,00 Kč"). */
    data class Locked(val price: String) : AiUnlockState

    /** Bought, but the payment is not complete yet (e.g. cash at a shop); unlocks once Google Play confirms it. */
    data object Pending : AiUnlockState

    /**
     * Google Play does not sell the purchase to this copy of the app: not installed from Google Play, no Play Store
     * on the device, or the product is not offered (yet).
     */
    data object NotOffered : AiUnlockState

    /** Google Play could not be asked now (offline, Play Store busy or not signed in); worth trying again. */
    data object Unreachable : AiUnlockState
}

/** Why a purchase the user started did not happen. Cancelling the sheet is not a problem. */
enum class PurchaseProblem {
    /** Google Play does not sell the purchase to this copy of the app. */
    NOT_AVAILABLE,

    /** Google Play could not be reached. */
    NETWORK,

    /** Any other failure reported by Google Play. */
    FAILED,
}
