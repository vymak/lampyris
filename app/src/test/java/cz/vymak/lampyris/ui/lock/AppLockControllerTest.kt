package cz.vymak.lampyris.ui.lock

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** When the app lock asks again after the app was left: the delay, and screens the app itself waits for. */
class AppLockControllerTest {

    private object NoLifecycle : Lifecycle() {
        override fun addObserver(observer: LifecycleObserver) = Unit
        override fun removeObserver(observer: LifecycleObserver) = Unit
        override val currentState: State get() = State.RESUMED
    }

    private val owner = object : LifecycleOwner {
        override val lifecycle: Lifecycle get() = NoLifecycle
    }

    private var now = 0L
    private val controller = AppLockController(NoLifecycle, clock = { now }).apply {
        setEnabled(true)
        unlock()
    }

    /** The app is left for [millis] and comes back; whether it is locked then. */
    private fun lockedAfter(millis: Long): Boolean {
        controller.unlock()
        controller.onStop(owner)
        now += millis
        controller.onStart(owner)
        return controller.locked.value
    }

    @Test
    fun `starts locked and locks again after the default minute`() {
        assertTrue(AppLockController(NoLifecycle, clock = { now }).locked.value)
        assertFalse(lockedAfter(59_999))
        assertTrue(lockedAfter(60_000))
    }

    @Test
    fun `the delay follows the setting, immediately included`() {
        controller.setTimeout(0)
        assertTrue(lockedAfter(0))
        controller.setTimeout(300_000)
        assertFalse(lockedAfter(299_999))
        assertTrue(lockedAfter(300_000))
    }

    @Test
    fun `a screen the app waits for is no absence, within reason`() {
        controller.setTimeout(0)
        controller.awaitResult()
        assertFalse(lockedAfter(120_000))
        // Used up: the next absence locks again.
        assertTrue(lockedAfter(1))
        controller.awaitResult()
        assertTrue(lockedAfter(AppLockController.RESULT_GRACE_MILLIS))
    }

    @Test
    fun `a result that arrived without leaving the app does not excuse the next absence`() {
        controller.setTimeout(0)
        controller.awaitResult()
        controller.resultArrived()
        assertTrue(lockedAfter(1))
    }

    @Test
    fun `a lock that is off never locks`() {
        controller.setEnabled(false)
        assertFalse(lockedAfter(600_000))
    }
}
