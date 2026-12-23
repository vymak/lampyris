package cz.vymak.lampyris.billing

import android.app.Activity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Lampyris Plus is a one-time purchase on Google Play ([PLUS_PRODUCT_ID]): the details of the balance outlook, the
 * payment monitor, the emergency fund, the year in review, the monthly comparison and the spending calendar, and the AI
 * features. Where Google Play does not sell to this copy of the app (e.g. no Play Store), Plus stays locked and the app links to the store page.
 *
 * Implemented by [PlayPlusUnlock] in release builds and by [DebugPlusUnlock] in debug builds (their `.debug`
 * applicationId is not the app on Google Play, so Google Play would never sell to them).
 */
interface PlusUnlock {

    /**
     * The stored entitlement: true from the moment Google Play confirms the purchase until a later check says it is
     * gone (refunded). Emits at once from the device, without asking Google Play, so Plus works offline. The AI follows
     * it ([cz.vymak.lampyris.domain.ai.AiSettings.unlocked]); the screens ask for [PlusAccess].
     */
    val unlocked: Flow<Boolean>

    /** What Google Play says now, for the Lampyris Plus screen. */
    val state: StateFlow<PlusUnlockState>

    /** One-off problems of a purchase the user started, for a snackbar. */
    val problems: Flow<PurchaseProblem>

    /** Asks Google Play every time the app comes to the foreground. Call once, on the main thread. */
    fun start()

    /** Asks Google Play again now ("Try again"). */
    fun refresh()

    /** Opens Google Play's purchase sheet over [activity]; the outcome arrives in [state] or [problems]. */
    suspend fun purchase(activity: Activity)

    /** True only in debug builds: the Plus screen offers to lock Plus again, to test the purchase. */
    val canLockForTesting: Boolean get() = false

    /** Debug builds only: forgets the (simulated) purchase. */
    suspend fun lockForTesting() {}
}

/** What Google Play says about the purchase. */
sealed interface PlusUnlockState {
    /** Google Play has not answered yet. */
    data object Checking : PlusUnlockState

    /** The purchase is owned. */
    data object Unlocked : PlusUnlockState

    /** Google Play sells the purchase; [price] is formatted by Google Play (e.g. "50,00 Kč"). */
    data class Locked(val price: String) : PlusUnlockState

    /** Bought, but the payment is not complete yet (e.g. cash at a shop); unlocks once Google Play confirms it. */
    data object Pending : PlusUnlockState

    /**
     * Google Play does not sell the purchase to this copy of the app: e.g. not installed from Google Play, no Play Store
     * on the device, or the product is not offered (yet).
     */
    data object NotOffered : PlusUnlockState

    /** Google Play could not be asked now (offline, Play Store busy or not signed in); worth trying again. */
    data object Unreachable : PlusUnlockState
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
