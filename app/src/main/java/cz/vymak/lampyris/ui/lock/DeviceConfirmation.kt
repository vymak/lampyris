package cz.vymak.lampyris.ui.lock

import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.util.UUID

/**
 * Verifies the user (biometrics or the device screen lock, as the app lock itself: [appLockAuthenticators]) before a
 * change that weakens the protection, e.g. turning the app lock off: an unlocked phone in someone else's hand must
 * not be enough. Call the returned function to ask; [onConfirmed] runs after a successful verification. A cancelled
 * or failed prompt changes nothing (the system prompt shows its own error).
 *
 * Without a screen lock on the device nothing can verify, so [onConfirmed] runs at once: a lock that cannot work must
 * stay removable (see [isDeviceLockAvailable]).
 *
 * A screen may hold several confirmations, but androidx.biometric keeps ONE callback per activity (in a ViewModel of
 * the activity), and the prompt created last takes it. So a prompt is created only for the confirmation that asks:
 * at the moment it asks, and again when the activity was re-created while its prompt shows (a rotation), which
 * re-attaches the callback like [LockScreen] does. Creating one prompt per confirmation while composing made every
 * confirmation of the screen run the action of the last one.
 */
@Composable
fun rememberDeviceConfirmation(title: String, subtitle: String, onConfirmed: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val activity = (LocalActivity.current as? FragmentActivity) ?: context.findFragmentActivity()
    val currentOnConfirmed by rememberUpdatedState(onConfirmed)
    // Tells this confirmation from the others of the screen; survives the re-creation of the activity.
    val id = rememberSaveable { UUID.randomUUID().toString() }

    val callback = remember(activity, id) {
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (askingId == id) askingId = null
                currentOnConfirmed()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (askingId == id) askingId = null
                // The screen lock was removed while the prompt was opening: nothing is left to verify with.
                val noCredential = errorCode == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL ||
                    errorCode == BiometricPrompt.ERROR_NO_BIOMETRICS ||
                    errorCode == BiometricPrompt.ERROR_HW_NOT_PRESENT
                if (noCredential && activity != null && !isDeviceLockAvailable(activity)) currentOnConfirmed()
            }
        }
    }

    // The activity was re-created while this confirmation's prompt shows: take the callback again.
    if (activity != null && askingId == id) {
        remember(activity) { BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback) }
    }

    return remember(activity, context, callback, title, subtitle) {
        confirm@{
            if (activity == null || !isDeviceLockAvailable(context)) {
                currentOnConfirmed()
                return@confirm
            }
            askingId = id
            BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setAllowedAuthenticators(appLockAuthenticators())
                    .setConfirmationRequired(false)
                    .build(),
            )
        }
    }
}

/**
 * The confirmation whose prompt shows (only one can), null when none does. Process-wide on purpose: it has to outlive
 * the activity, and after the process died no prompt shows any more. Main thread only.
 */
private var askingId: String? = null
