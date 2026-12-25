package cz.vymak.lampyris.ui.common

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class ChangeGateTest {

    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private var today = LocalDate.of(2026, 12, 30)
    private val loads = mutableListOf<String>()

    private fun loadsAfter(action: () -> Unit): String {
        loads.clear()
        action()
        return loads.joinToString()
    }

    @Test
    fun `a new day is noticed when the screen is shown and by a write`() = runTest(UnconfinedTestDispatcher()) {
        val gate = ChangeGate(backgroundScope, changes, { today }, { loads += "day" }) { loads += "change" }
        assertEquals("", loadsAfter { gate.setVisible(true) })
        assertEquals("change", loadsAfter { changes.tryEmit(Unit) })
        gate.setVisible(false)
        today = today.plusDays(1)
        // Both at once are one load, which first drops what is kept.
        assertEquals("day", loadsAfter { changes.tryEmit(Unit); gate.setVisible(true) })
        assertEquals("", loadsAfter { gate.setVisible(false); gate.setVisible(true) })
        // Still visible after midnight.
        today = today.plusDays(1)
        assertEquals("day", loadsAfter { changes.tryEmit(Unit) })
        assertEquals("change", loadsAfter { changes.tryEmit(Unit) })
    }

    @Test
    fun `a load that failed is repeated when the screen is shown again`() = runTest(UnconfinedTestDispatcher()) {
        val gate = ChangeGate(backgroundScope, changes, { today }) { loads += "load" }
        gate.setVisible(false)
        today = today.plusDays(1)
        assertEquals("load", loadsAfter { gate.setVisible(true) })
        gate.onFailed()
        assertEquals("load", loadsAfter { gate.setVisible(false); gate.setVisible(true) })
        assertEquals("", loadsAfter { gate.setVisible(false); gate.setVisible(true) })
    }

    @Test
    fun `a screen that does not count with the day only follows the changes`() = runTest(UnconfinedTestDispatcher()) {
        val gate = ChangeGate(backgroundScope, changes) { loads += "load" }
        gate.setVisible(false)
        today = today.plusDays(1)
        assertEquals("", loadsAfter { gate.setVisible(true) })
        gate.setVisible(false)
        assertEquals("load", loadsAfter { changes.tryEmit(Unit); gate.setVisible(true) })
    }
}
