package cz.vymak.lampyris.billing

import android.app.Activity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * [AiUnlock] of debug builds, which Google Play never sells to (their applicationId ends in `.debug`). Unlocked by
 * default, so the emulator, the screenshots and the AI keep working as before; Settings can lock it again
 * ([lockForTesting]) and "buy" it back without Google Play, to try the purchase item.
 */
internal class DebugAiUnlock(
    private val store: AiUnlockStore,
    scope: CoroutineScope,
) : AiUnlock {

    override val unlocked: Flow<Boolean> = store.unlocked

    override val state: StateFlow<AiUnlockState> = store.unlocked
        .map { if (it) AiUnlockState.Unlocked else AiUnlockState.Locked(TEST_PRICE) }
        .stateIn(scope, SharingStarted.Eagerly, AiUnlockState.Checking)

    override val problems: Flow<PurchaseProblem> = emptyFlow()

    override fun start() = Unit

    override fun refresh() = Unit

    override suspend fun purchase(activity: Activity) = store.setUnlocked(true)

    override val canLockForTesting: Boolean get() = true

    override suspend fun lockForTesting() = store.setUnlocked(false)

    private companion object {
        /** Shown instead of Google Play's price; never in a release build. */
        const val TEST_PRICE = "50,00 Kč (debug)"
    }
}
