package cz.vymak.lampyris.ui.common

import androidx.annotation.MainThread
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Reloads a ViewModel on [cz.vymak.lampyris.domain.FireflyRepository.changes] only while its screen is visible
 * (STARTED). A change while the screen is hidden (another tab, below an editor or a detail, app in the background or
 * locked) only marks it stale, and it reloads once when the screen is shown again. One write then reloads the visible
 * screen instead of every screen kept on the back stack and in saved tab stacks (they all share one HTTP client
 * with 5 parallel requests per host).
 *
 * With [today] the screen counts with the current day: when it is another one than at the last load, [onNewDay] runs in the
 * place of [reload], also after a write, so it can first drop kept figures or go on to the new month. A load that failed
 * ([onFailed]) is repeated when the screen is shown again: a phone just taken out of a pocket may ask before it is online.
 *
 * Visible by default, so a ViewModel whose screen never reports (tests, previews) reloads on every change as before.
 * The screen reports with [ReloadOnChangesWhileVisible]. Used on the main thread only (viewModelScope, composition).
 */
class ChangeGate(
    scope: CoroutineScope,
    changes: Flow<Unit>,
    private val today: (() -> LocalDate)? = null,
    private val onNewDay: (() -> Unit)? = null,
    private val reload: () -> Unit,
) {
    private var visible = true
    private var stale = false
    private var day: LocalDate? = today?.invoke()

    init {
        scope.launch {
            changes.collect {
                if (visible) load() else stale = true
            }
        }
    }

    @MainThread
    fun setVisible(visible: Boolean) {
        this.visible = visible
        if (visible && (stale || today?.invoke() != day)) load()
    }

    /** The last load brought nothing. */
    @MainThread
    fun onFailed() {
        stale = true
    }

    private fun load() {
        stale = false
        val now = today?.invoke()
        val isNewDay = now != day
        day = now
        if (isNewDay && onNewDay != null) onNewDay.invoke() else reload()
    }
}

/** Tells [gate] whether the calling screen is visible (its lifecycle is at least STARTED). */
@Composable
fun ReloadOnChangesWhileVisible(gate: ChangeGate) {
    LifecycleStartEffect(gate) {
        gate.setVisible(true)
        onStopOrDispose { gate.setVisible(false) }
    }
}
