package cz.vymak.lampyris.di

import androidx.work.Constraints
import androidx.work.NetworkType

/**
 * Constraints of background work that reads the data: a network only when the data is on a server
 * ([cz.vymak.lampyris.domain.ConnectionMode.needsNetwork]), so that nothing in the offline mode waits for the internet.
 */
internal fun networkConstraints(needsNetwork: Boolean): Constraints =
    if (needsNetwork) Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build() else Constraints.NONE
