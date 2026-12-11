package cz.vymak.lampyris.ui.lock

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL

/**
 * Authenticators of the app lock: strong biometrics or the device screen lock (PIN, pattern, password).
 * `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` is not supported below API 30, so older devices use weak biometrics.
 * Because DEVICE_CREDENTIAL is allowed, the prompt must not have a negative button.
 */
fun appLockAuthenticators(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        BIOMETRIC_STRONG or DEVICE_CREDENTIAL
    } else {
        BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    }

/**
 * True when the device can verify the user with [appLockAuthenticators], i.e. a screen lock is set. Without one the
 * app lock cannot work, so the app simply stays unlocked. `BIOMETRIC_STATUS_UNKNOWN` (older Android versions) counts
 * as available: the prompt itself then decides, and an error about a missing credential unlocks.
 */
fun isDeviceLockAvailable(context: Context): Boolean {
    val status = runCatching {
        BiometricManager.from(context).canAuthenticate(appLockAuthenticators())
    }.getOrDefault(BiometricManager.BIOMETRIC_STATUS_UNKNOWN)
    return status == BiometricManager.BIOMETRIC_SUCCESS || status == BiometricManager.BIOMETRIC_STATUS_UNKNOWN
}
