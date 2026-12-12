package cz.vymak.lampyris.ui.lock

import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Verifies the user (biometrics or the device screen lock, as the app lock itself: [appLockAuthenticators]) before a
 * change that weakens the protection, e.g. turning the app lock off: an unlocked phone in someone else's hand must
 * not be enough. Call the returned function to ask; [onConfirmed] runs after a successful verification. A cancelled
 * or failed prompt changes nothing (the system prompt shows its own error).
 *
 * Without a screen lock on the device nothing can verify, so [onConfirmed] runs at once: a lock that cannot work must
 * stay removable (see [isDeviceLockAvailable]).
 *
 * Like [LockScreen] it re-creates the prompt with the activity, which re-attaches the callback to a prompt that is
 * still showing after a rotation.
 */
@Composable
fun rememberDeviceConfirmation(title: String, subtitle: String, onConfirmed: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val activity = (LocalActivity.current as? FragmentActivity) ?: context.findFragmentActivity()
    val currentOnConfirmed by rememberUpdatedState(onConfirmed)

    val prompt = remember(activity) {
        activity?.let { host ->
            BiometricPrompt(
                host,
                ContextCompat.getMainExecutor(host),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        currentOnConfirmed()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        // The screen lock was removed while the prompt was opening: nothing is left to verify with.
                        val noCredential = errorCode == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL ||
                            errorCode == BiometricPrompt.ERROR_NO_BIOMETRICS ||
                            errorCode == BiometricPrompt.ERROR_HW_NOT_PRESENT
                        if (noCredential && !isDeviceLockAvailable(host)) currentOnConfirmed()
                    }
                },
            )
        }
    }

    return remember(prompt, context, title, subtitle) {
        confirm@{
            if (prompt == null || !isDeviceLockAvailable(context)) {
                currentOnConfirmed()
                return@confirm
            }
            prompt.authenticate(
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
