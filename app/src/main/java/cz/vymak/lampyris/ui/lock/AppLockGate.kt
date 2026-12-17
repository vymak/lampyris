package cz.vymak.lampyris.ui.lock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

/**
 * Shows [content] and, while the app lock is [enabled] and [controller] is locked, the [LockScreen] instead.
 *
 * While locked the content is NOT composed: dialogs, bottom sheets, menus and popups open their own windows above
 * the activity window, so with the content merely covered they would stay visible and usable on top of the lock
 * (e.g. a delete confirmation), and a hardware keyboard could move focus into the hidden screens. Its saveable state
 * (navigation back stack, scroll positions, open dialogs) is kept by a [rememberSaveableStateHolder] and restored on
 * unlock; the screens' ViewModels live in the NavHost's ViewModelStore and survive, so they keep their data.
 * [content] receives `unlocked` (always true while composed) to defer actions that must wait for the user (e.g.
 * opening the editor from a launcher shortcut).
 *
 * The lock appears without an enter animation (a fade-in would show the content for the first frames after
 * returning from the background); only unlocking fades it out.
 *
 * When the device has no screen lock, the gate unlocks silently instead of showing a lock that cannot open.
 */
@Composable
fun AppLockGate(
    enabled: Boolean,
    controller: AppLockController,
    modifier: Modifier = Modifier,
    delayMillis: Long = AppLockController.DEFAULT_TIMEOUT_MILLIS,
    content: @Composable (unlocked: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val locked by controller.locked.collectAsState()

    LaunchedEffect(controller, enabled) { controller.setEnabled(enabled) }
    LaunchedEffect(controller, delayMillis) { controller.setTimeout(delayMillis) }

    val wantsLock = enabled && locked
    // Re-checked every time the app locks: the user may have added or removed the screen lock meanwhile.
    val deviceLockAvailable = remember(wantsLock) { !wantsLock || isDeviceLockAvailable(context) }
    val showLock = wantsLock && deviceLockAvailable
    if (wantsLock && !deviceLockAvailable) {
        LaunchedEffect(controller) { controller.unlock() }
    }

    val stateHolder = rememberSaveableStateHolder()
    Box(modifier = modifier.fillMaxSize()) {
        if (!showLock) {
            stateHolder.SaveableStateProvider(CONTENT_STATE_KEY) {
                content(true)
            }
        }
        AnimatedVisibility(
            visible = showLock,
            enter = EnterTransition.None,
            exit = fadeOut(tween(durationMillis = 250)) + scaleOut(targetScale = 1.04f, animationSpec = tween(250)),
        ) {
            LockScreen(onUnlocked = controller::unlock)
        }
    }
}

private const val CONTENT_STATE_KEY = "appLockGateContent"
