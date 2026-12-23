package cz.vymak.lampyris.billing

import android.app.Activity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Lampyris Plus is a one-time purchase on Google Play ([PLUS_PRODUCT_ID]): the details of the balance outlook, the
 * payment monitor, the emergency fund, the year in review, the monthly comparison and the spending calendar, and the AI
 * features. Where Google Play does not sell to this copy of the app (e.g. no Play Store), Plus stays locked and the app
 * says why ([copySource]).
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

    /** Asks Google Play again; returns when it has answered or given up ("Check again"). */
    suspend fun checkNow()

    /** Google Play is being asked right now. */
    val checking: StateFlow<Boolean>

    /** What an owner has to know when Google Play stops seeing the purchase; null when all is well. */
    val notice: Flow<PlusNotice?>

    /** Where this copy of the app comes from: decides what to advise when Google Play does not sell to it. */
    val copySource: CopySource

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
     * Google Play does not sell the purchase here: a copy from elsewhere, no Play Store or an old one, a country or an
     * account without purchases, or the product is not offered (yet).
     */
    data object NotOffered : PlusUnlockState

    /** Google Play could not be asked now (offline, Play Store busy or not signed in); worth trying again. */
    data object Unreachable : PlusUnlockState
}

/** Why a purchase the user started did not happen. Cancelling the sheet is not a problem. */
enum class PurchaseProblem {
    /** Google Play does not allow the purchase: the payment method, the account, the country or an old Play Store. */
    NOT_AVAILABLE,

    /** Google Play says the account owns it, but does not list the purchase yet. */
    ALREADY_OWNED,

    /** Google Play could not be reached. */
    NETWORK,

    /** Any other failure reported by Google Play. */
    FAILED,
}

/** What an owner has to know about a purchase Google Play does not list any more. */
enum class PlusNotice {
    /** Not listed lately, e.g. another Google account is active. Plus stays open for a few days. */
    MISSING,

    /** Not listed for too long, so Plus was closed. */
    LOST,
}

/** Where a copy of the app comes from. */
enum class CopySource {
    GOOGLE_PLAY,

    /** An APK from GitHub or from anywhere else, on a phone with the Play Store. */
    ELSEWHERE,

    /** The phone has no Play Store, so nothing can be bought on it. */
    NO_PLAY_STORE,
}
