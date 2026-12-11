package cz.vymak.lampyris.ui.lock

import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide app lock state.
 *
 * - Starts locked (cold start = process start).
 * - Observes the process lifecycle ([ProcessLifecycleOwner]): when the app comes back to the foreground after at
 *   least [timeoutMillis] in the background, it locks again.
 * - [setEnabled] mirrors the "app lock" setting. Disabling unlocks immediately; enabling never locks immediately
 *   (the user just turned it on and is obviously present), only the next cold start or long background does.
 *
 * The UI shows the lock screen while `enabled && locked`. One instance per process: use [get].
 */
class AppLockController(
    lifecycle: Lifecycle,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) : DefaultLifecycleObserver {

    private val _locked = MutableStateFlow(true)

    /** True until the user authenticates; set again after a long time in the background. */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** Unknown until the settings are read; locking by default is the safe choice. */
    private var enabled = true

    /** [clock] time when the whole app went to the background, null while in the foreground. */
    private var backgroundSince: Long? = null

    init {
        lifecycle.addObserver(this)
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundSince = clock()
    }

    override fun onStart(owner: LifecycleOwner) {
        val since = backgroundSince ?: return
        backgroundSince = null
        if (enabled && clock() - since >= timeoutMillis) {
            _locked.value = true
        }
    }

    /** Mirrors the app lock setting. */
    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) _locked.value = false
    }

    /** Called after a successful authentication (or when the device has no screen lock at all). */
    fun unlock() {
        _locked.value = false
    }

    companion object {
        /** Lock again after this long in the background. */
        const val DEFAULT_TIMEOUT_MILLIS: Long = 60_000L

        @Volatile
        private var instance: AppLockController? = null

        /** The process-wide controller. Call on the main thread (it registers a lifecycle observer). */
        @MainThread
        fun get(): AppLockController =
            instance ?: AppLockController(ProcessLifecycleOwner.get().lifecycle).also { instance = it }
    }
}
