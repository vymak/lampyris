package cz.vymak.lampyris.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The shell with its open screens is kept for as long as the gate and its key are the same. */
class RootGateTest {

    private val local = AppSettings(connectionMode = ConnectionMode.LOCAL)
    private val server = AppSettings(connectionMode = ConnectionMode.SERVER, serverUrl = "https://firefly.example.com")

    /** Its ids begin at 1 again: an open editor would overwrite another transaction. */
    @Test
    fun `offline data replaced by a backup gets a fresh shell`() {
        val before = rootGateOf(local)
        val after = rootGateOf(local.copy(localDataGeneration = 1))
        assertNotEquals(before, after)
        // The saved back stack hangs on the key: it must not come back after a process death either.
        assertNotEquals(before.stableKey, after.stableKey)
        assertNotEquals(after.stableKey, rootGateOf(local.copy(localDataGeneration = 2)).stableKey)
    }

    @Test
    fun `other changes of the settings keep the shell`() {
        val restored = local.copy(localDataGeneration = 1)
        assertEquals(rootGateOf(restored), rootGateOf(restored.copy(hideAmounts = true, defaultAccountId = "7")))
    }

    @Test
    fun `a server and the demo do not care about the offline data`() {
        for (settings in listOf(server, AppSettings(connectionMode = ConnectionMode.DEMO), AppSettings())) {
            assertEquals(rootGateOf(settings), rootGateOf(settings.copy(localDataGeneration = 3)))
        }
        assertEquals("connected:SERVER:https://firefly.example.com", rootGateOf(server).stableKey)
        assertNotEquals(rootGateOf(server).stableKey, rootGateOf(server.copy(serverUrl = "https://other.example.com")).stableKey)
    }

    private class Screen : ViewModel()

    /** No frame is drawn in the background, so the root cannot replace the shell there. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a restored backup ends every screen of the replaced data at once and no other`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val openShells = OpenShells()
            openShells.endOlderThan(1) // the app has no screen at all
            val activities = List(2) { ViewModelStore() } // a share opens a second one
            fun ViewModelStore.open(settings: AppSettings): Screen {
                val shells = get("shells") as? ShellViewModelStores ?: ShellViewModelStores(openShells).also { put("shells", it) }
                return Screen().also { shells.ownerFor(rootGateOf(settings)).viewModelStore.put("screen", it) }
            }
            val restored = local.copy(localDataGeneration = 1)
            val old = activities.map { it.open(local) }
            val others = listOf(activities[0].open(restored), activities[1].open(server))
            openShells.endOlderThan(1)
            assertFalse(old.any { it.viewModelScope.isActive })
            assertTrue(others.all { it.viewModelScope.isActive })
            // An activity that is gone is not kept.
            activities[0].clear()
            openShells.endOlderThan(2)
            assertFalse(others[0].viewModelScope.isActive)
            assertTrue(others[1].viewModelScope.isActive)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
