package cz.vymak.lampyris.billing

import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** What the screens of Lampyris Plus show. */
enum class PlusAccess {
    /** Bought: everything is open. */
    OWNED,

    /** The demo data: everything is open, so that anybody can try it before buying. */
    DEMO,

    /** Only the free part, with an offer of the rest. */
    LOCKED,
    ;

    val isOpen: Boolean get() = this != LOCKED
}

/** The demo comes first: an owner sees there the same as everybody. */
internal fun plusAccess(unlocked: Boolean, connectionMode: ConnectionMode): PlusAccess = when {
    connectionMode == ConnectionMode.DEMO -> PlusAccess.DEMO
    unlocked -> PlusAccess.OWNED
    else -> PlusAccess.LOCKED
}

/** [plusAccess] of [unlock] for the current data source; unreadable settings do not lock an owner out. */
internal fun plusAccess(unlock: PlusUnlock, settings: SettingsRepository): Flow<PlusAccess> = combine(
    unlock.unlocked,
    settings.settings.map { it.connectionMode }.catch { emit(ConnectionMode.NONE) },
    ::plusAccess,
).distinctUntilChanged()
