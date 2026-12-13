package cz.vymak.lampyris.watch.data

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService
import cz.vymak.lampyris.wear.WearProtocol
import kotlinx.coroutines.runBlocking

/**
 * Receives the snapshot the phone app sends ([WearProtocol.PATH_SNAPSHOT]): stores it, follows the phone's language
 * and redraws the tile and the complications. A deleted item (the phone turned the sync off) forgets the figures.
 * The Data Layer delivers only from the phone app with this package name and signing key.
 */
class WatchListenerService : WearableListenerService() {

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        // The buffer is valid only during this call: read what is needed first. Runs on a background thread.
        var changed = false
        var json: String? = null
        for (event in dataEvents) {
            if (event.dataItem.uri.path != WearProtocol.PATH_SNAPSHOT) continue
            changed = true
            json = when (event.type) {
                DataEvent.TYPE_CHANGED -> DataMapItem.fromDataItem(event.dataItem).dataMap.getString(WearProtocol.KEY_SNAPSHOT)
                else -> null
            }
        }
        if (!changed) return
        runBlocking { WatchStore.get(this@WatchListenerService).save(json) }
        WearProtocol.decode(json)?.let { WatchLanguage.apply(this, it.language) }
        WatchSurfaces.update(this)
    }
}
