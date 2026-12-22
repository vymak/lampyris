package cz.vymak.lampyris.notifications

import androidx.work.NetworkType
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import cz.vymak.lampyris.widget.widgetRefreshRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Work about data on a server waits for a network, work about the offline data never does. */
class BackgroundRequestsTest {

    private val on = NotificationSettings(prefs = NotificationPrefs(lowBalance = true))

    @Test
    fun thePeriodicCheckRunsForRealDataOnly() {
        for (mode in listOf(ConnectionMode.SERVER, ConnectionMode.LOCAL)) assertNotNull(periodicCheckRequest(mode, on))
        for (mode in listOf(ConnectionMode.DEMO, ConnectionMode.NONE)) assertNull(periodicCheckRequest(mode, on))
        assertNull(periodicCheckRequest(ConnectionMode.LOCAL, NotificationSettings(prefs = NotificationPrefs(reminder = true))))
    }

    @Test
    fun onlyTheServerNeedsANetwork() {
        fun periodic(mode: ConnectionMode) = periodicCheckRequest(mode, on)!!.workSpec.constraints.requiredNetworkType
        assertEquals(NetworkType.CONNECTED, periodic(ConnectionMode.SERVER))
        assertEquals(NetworkType.NOT_REQUIRED, periodic(ConnectionMode.LOCAL))
        for (mode in ConnectionMode.entries) {
            val expected = if (mode == ConnectionMode.SERVER) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED
            assertEquals(expected, soonCheckRequest(mode.needsNetwork).workSpec.constraints.requiredNetworkType, "$mode")
            val widget = widgetRefreshRequest(delaySeconds = 10, needsNetwork = mode.needsNetwork)
            assertEquals(expected, widget.workSpec.constraints.requiredNetworkType, "$mode")
            assertEquals(10_000L, widget.workSpec.initialDelay)
        }
    }
}
