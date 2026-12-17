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
 *   least the delay of [setTimeout] in the background, it locks again.
 * - A screen the app opened itself and waits for (the camera, a file picker, dictation: [awaitResult]) is no absence:
 *   with a short delay the app would lock in the middle of adding a receipt. After [RESULT_GRACE_MILLIS] it locks
 *   like any other absence.
 * - [setEnabled] mirrors the "app lock" setting. Disabling unlocks immediately; enabling never locks immediately
 *   (the user just turned it on and is obviously present), only the next cold start or long background does.
 *
 * The UI shows the lock screen while `enabled && locked`. One instance per process: use [get].
 */
class AppLockController(
    lifecycle: Lifecycle,
    private var timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) : DefaultLifecycleObserver {

    private val _locked = MutableStateFlow(true)

    /** True until the user authenticates; set again after a long time in the background. */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** Unknown until the settings are read; locking by default is the safe choice. */
    private var enabled = true

    /** [clock] time when the whole app went to the background, null while in the foreground. */
    private var backgroundSince: Long? = null

    /** The app started another screen and waits for its result. */
    private var awaitingResult = false

    init {
        lifecycle.addObserver(this)
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundSince = clock()
    }

    override fun onStart(owner: LifecycleOwner) {
        val since = backgroundSince ?: return
        backgroundSince = null
        val limit = if (awaitingResult) maxOf(timeoutMillis, RESULT_GRACE_MILLIS) else timeoutMillis
        awaitingResult = false
        if (enabled && clock() - since >= limit) {
            _locked.value = true
        }
    }

    /** Mirrors the "lock after" setting (milliseconds in the background; 0 = every time the app is left). */
    fun setTimeout(millis: Long) {
        timeoutMillis = millis
    }

    /** The app starts a screen it waits for (MainActivity.startActivityForResult). */
    fun awaitResult() {
        awaitingResult = true
    }

    /**
     * The result came back. Clears what [onStart] did not: a picker shown above the app never sends it to the
     * background, and the next real absence must not pass as a wait for it.
     */
    fun resultArrived() {
        awaitingResult = false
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

        /** How long a screen the app waits for may take before the app locks after all. */
        const val RESULT_GRACE_MILLIS: Long = 300_000L

        @Volatile
        private var instance: AppLockController? = null

        /** The process-wide controller. Call on the main thread (it registers a lifecycle observer). */
        @MainThread
        fun get(): AppLockController =
            instance ?: AppLockController(ProcessLifecycleOwner.get().lifecycle).also { instance = it }
    }
}
