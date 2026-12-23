package cz.vymak.lampyris.billing

import android.app.Activity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * [PlusUnlock] of debug builds, which Google Play never sells to (their applicationId ends in `.debug`). Locked by default
 * like any other copy; "Buy" unlocks it without Google Play and the Plus screen can lock it again ([lockForTesting]). A
 * build with the Gradle property `lampyris.plusUnlocked` starts unlocked (CONTRIBUTING.md).
 */
internal class DebugPlusUnlock(
    private val store: PlusUnlockStore,
    scope: CoroutineScope,
) : PlusUnlock {

    override val unlocked: Flow<Boolean> = store.entitlement.map { it.unlocked }

    override val state: StateFlow<PlusUnlockState> = unlocked
        .map { if (it) PlusUnlockState.Unlocked else PlusUnlockState.Locked(TEST_PRICE) }
        .stateIn(scope, SharingStarted.Eagerly, PlusUnlockState.Checking)

    override val problems: Flow<PurchaseProblem> = emptyFlow()

    override fun start() = Unit

    override suspend fun checkNow() = Unit

    override val checking: StateFlow<Boolean> = MutableStateFlow(false)

    override val notice: Flow<PlusNotice?> = flowOf(null)

    override val copySource: CopySource get() = CopySource.ELSEWHERE

    override suspend fun purchase(activity: Activity) = store.update { Entitlement(unlocked = true) }

    override val canLockForTesting: Boolean get() = true

    override suspend fun lockForTesting() = store.update { Entitlement(unlocked = false) }

    private companion object {
        /** Shown instead of Google Play's price; never in a release build. */
        const val TEST_PRICE = "249,00 Kč (debug)"
    }
}
