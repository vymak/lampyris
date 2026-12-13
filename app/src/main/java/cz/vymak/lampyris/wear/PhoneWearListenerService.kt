package cz.vymak.lampyris.wear

import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import cz.vymak.lampyris.LampyrisApp

/**
 * The phone side of the watch app: a request for fresh figures ([WearProtocol.PATH_REFRESH]) sends a new snapshot, and
 * a watch that gets (or loses) the Lampyris app starts (or stops) the hourly refresh. The Data Layer delivers only
 * between apps with the same package name and signing key, so no other app can send these.
 */
class PhoneWearListenerService : WearableListenerService() {

    private val container get() = (application as LampyrisApp).container

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path == WearProtocol.PATH_REFRESH) {
            container.wearSync.publishSoon(delaySeconds = 0, watchAsked = true)
        }
    }

    override fun onCapabilityChanged(capabilityInfo: CapabilityInfo) {
        if (capabilityInfo.name != WearProtocol.CAPABILITY_WATCH) return
        container.onWatchChanged()
    }
}
