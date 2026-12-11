package cz.vymak.lampyris.ui.permissions

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import cz.vymak.lampyris.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress

/*
 * Android 17 local network protection (verified 2026-12-10 on developer.android.com/privacy-and-security/
 * local-network-permission and .../local-network-definition, Manifest.permission reference):
 * - Apps that TARGET API 37 (Android 17) or higher running on Android 17+ are blocked from the local network by
 *   default: outgoing TCP (also through OkHttp), incoming TCP and UDP. Exceptions: the DNS server on port 53, VPN
 *   and cellular traffic (not "local network"). Apps targeting 36 or lower keep an implicit grant through INTERNET
 *   and must not request the permission.
 * - Permission android.permission.ACCESS_LOCAL_NETWORK (added in API 37, protection level dangerous, permission group
 *   NEARBY_DEVICES): declared in the manifest and requested at runtime (ActivityResultContracts.RequestPermission).
 *   If another NEARBY_DEVICES permission is already granted, the system grants it without asking.
 * - Without it a TCP connection typically ends with a TIMEOUT (UDP and other denials with EPERM), so the app sees a
 *   FireflyException.Network caused by a SocketTimeoutException rather than a clear permission error.
 */

/** `android.permission.ACCESS_LOCAL_NETWORK` (Manifest.permission.ACCESS_LOCAL_NETWORK, API 37). */
const val LOCAL_NETWORK_PERMISSION: String = "android.permission.ACCESS_LOCAL_NETWORK"

/** First Android version (and target SDK) that enforces [LOCAL_NETWORK_PERMISSION]: 37, Android 17. */
private const val ENFORCING_SDK: Int = Build.VERSION_CODES.CINNAMON_BUN

/** How long the split-DNS check of [needsLocalNetworkPermissionResolved] waits for the resolver. */
private const val DNS_LOOKUP_TIMEOUT_MS = 3_000L

/**
 * True when the local network permission applies to this app and is not granted: Android 17+ (API 37), the app
 * targets 37+, the platform knows [LOCAL_NETWORK_PERMISSION] (PackageManager.getPermissionInfo does not throw) and
 * it is denied. Independent of the server address; see [needsLocalNetworkPermission].
 */
fun isLocalNetworkPermissionMissing(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < ENFORCING_SDK) return false
    if (context.applicationInfo.targetSdkVersion < ENFORCING_SDK) return false
    if (!platformKnowsPermission(context)) return false
    return context.checkSelfPermission(LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED
}

/**
 * True when this Android version knows ACCESS_LOCAL_NETWORK and it is not granted yet, and [serverUrl] is local
 * ([LocalNetworkAddresses.isLocalNetworkUrl]: private IPv4 ranges incl. bare IP literals, link-local, CGNAT, IPv6
 * ULA/link-local, `*.local`, `*.lan`, `*.home.arpa`, dot-less names; not loopback). No DNS lookup, cheap enough for
 * composition (the platform check is cached).
 */
fun needsLocalNetworkPermission(context: Context, serverUrl: String?): Boolean =
    LocalNetworkAddresses.isLocalNetworkUrl(serverUrl) && isLocalNetworkPermissionMissing(context)

/**
 * Like [needsLocalNetworkPermission], but a public-looking host name is also resolved (on Dispatchers.IO, at most
 * 3 s) and counts as local when any of its addresses is in a local range: the common self-hosting setup where
 * `firefly.example.cz` resolves to 192.168.x.x at home (split DNS, Pi-hole/AdGuard rewrites). Does no lookup when the
 * permission is granted or not enforced. Never throws (a failed lookup means "not local").
 */
suspend fun needsLocalNetworkPermissionResolved(context: Context, serverUrl: String?): Boolean {
    if (!isLocalNetworkPermissionMissing(context)) return false
    if (LocalNetworkAddresses.isLocalNetworkUrl(serverUrl)) return true
    val host = LocalNetworkAddresses.hostOf(serverUrl) ?: return false
    if (LocalNetworkAddresses.isIpLiteral(host) || LocalNetworkAddresses.isLoopbackHost(host)) return false
    // A blocking resolver call ignores coroutine cancellation, so it runs detached and is only awaited with a timeout.
    val lookup = lookupScope.async { InetAddress.getAllByName(host) }
    return try {
        val addresses = withTimeoutOrNull(DNS_LOOKUP_TIMEOUT_MS) { lookup.await() }
        if (addresses == null) lookup.cancel()
        addresses?.any(LocalNetworkAddresses::isLocalNetworkAddress) == true
    } catch (e: CancellationException) {
        lookup.cancel()
        throw e
    } catch (e: Exception) {
        false
    }
}

private val lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@Volatile
private var permissionKnownToPlatform: Boolean? = null

private fun platformKnowsPermission(context: Context): Boolean {
    permissionKnownToPlatform?.let { return it }
    return try {
        context.packageManager.getPermissionInfo(LOCAL_NETWORK_PERMISSION, 0)
        true.also { permissionKnownToPlatform = it }
    } catch (e: PackageManager.NameNotFoundException) {
        false.also { permissionKnownToPlatform = it }
    } catch (e: RuntimeException) {
        false // e.g. a dead package manager binder: not cached, asked again next time
    }
}

/**
 * Opens the system "App info" page of this app (Settings.ACTION_APPLICATION_DETAILS_SETTINGS), where the user can
 * allow a permission that Android no longer asks for. Falls back to the main settings; false when neither opens.
 */
fun openAppDetailsSettings(context: Context): Boolean {
    val details = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )
    val fallback = Intent(Settings.ACTION_SETTINGS)
    for (intent in listOf(details, fallback)) {
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
            return true
        } catch (e: ActivityNotFoundException) {
            // try the next one
        } catch (e: SecurityException) {
            // try the next one
        }
    }
    return false
}

/**
 * True below [LocalNetworkPermissionGate] while the app is connected to a server that needs the local network
 * permission and it is missing. [cz.vymak.lampyris.ui.components.errorMessage] then explains a network error with
 * the missing permission instead of the generic "no connection" text.
 */
val LocalMissingLocalNetworkPermission: ProvidableCompositionLocal<Boolean> = compositionLocalOf { false }

/**
 * Shows the dialog of [LocalNetworkPermissionGate] again (after "Později", or when it is not shown on start for a
 * server the user connected to without the permission). Null outside the gate and while nothing is missing. Error
 * screens offer it next to "Zkusit znovu" when a network error may be the missing permission.
 */
val LocalShowLocalNetworkPermission: ProvidableCompositionLocal<(() -> Unit)?> = compositionLocalOf { null }

/** An answer faster than this came without a dialog: Android did not ask at all. */
internal const val NO_DIALOG_MAX_MS = 500L

/**
 * Whether a denial means Android will not ask again. "No rationale" after a denial alone is ambiguous: a dialog
 * dismissed without an answer (Back, a tap outside) also leaves it false on Android 11+. So the denial counts as
 * permanent only when the rationale was shown before this request ([rationaleBefore]: a second denial) or the answer
 * came back at once ([elapsedMs] below [NO_DIALOG_MAX_MS]), i.e. without a dialog.
 */
internal fun isPermanentDenial(
    granted: Boolean,
    rationaleBefore: Boolean?,
    rationaleAfter: Boolean,
    elapsedMs: Long?,
): Boolean {
    if (granted || rationaleAfter) return false
    if (rationaleBefore == true) return true
    return elapsedMs != null && elapsedMs in 0 until NO_DIALOG_MAX_MS
}

/**
 * Asks for [LOCAL_NETWORK_PERMISSION]; created by [rememberLocalNetworkPermission].
 */
@Stable
class LocalNetworkPermissionRequester internal constructor(
    private val context: Context,
    private val launcher: ManagedActivityResultLauncher<String, Boolean>,
    private val deliver: (Boolean) -> Unit,
    private val permanentlyDeniedState: MutableState<Boolean>,
    /** Records what [isPermanentDenial] needs from right before the request. */
    private val beforeLaunch: () -> Unit,
) {
    /**
     * True after a denial when Android will not show the dialog again (denied twice, or answered without a dialog):
     * the UI then offers [openAppSettings] instead of [request]. A dialog dismissed without an answer does not count
     * ([isPermanentDenial]). Survives configuration changes; unknown (false) until the first answer.
     */
    val permanentlyDenied: Boolean get() = permanentlyDeniedState.value

    /**
     * Shows the system permission dialog. When there is nothing to ask (older Android, already granted) onResult(true)
     * is delivered at once. Call from a click handler or an effect, never during composition.
     */
    fun request() {
        if (!isLocalNetworkPermissionMissing(context)) {
            permanentlyDeniedState.value = false
            deliver(true)
            return
        }
        try {
            beforeLaunch()
            launcher.launch(LOCAL_NETWORK_PERMISSION)
        } catch (e: ActivityNotFoundException) {
            deliver(false)
        }
    }

    /** Opens the app's system settings page (see [openAppDetailsSettings]); shows a toast when that fails. */
    fun openAppSettings() {
        if (!openAppDetailsSettings(context)) {
            Toast.makeText(context, R.string.perm_local_network_settings_failed, Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Remembers a launcher for [LOCAL_NETWORK_PERMISSION]; call [LocalNetworkPermissionRequester.request] before
 * connecting to a local server. [onResult] gets `granted`.
 *
 * Call it unconditionally at the root of a screen (not inside a dialog or another conditional branch): the result
 * after a configuration change or process death is delivered only to a launcher registered under the same saved key.
 */
@Composable
fun rememberLocalNetworkPermission(onResult: (Boolean) -> Unit): LocalNetworkPermissionRequester {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val currentOnResult by rememberUpdatedState(onResult)
    val permanentlyDenied = rememberSaveable { mutableStateOf(false) }
    // Saved too: after a process death the answer arrives in a new process (elapsedRealtime counts since boot).
    val rationaleBefore = rememberSaveable { mutableStateOf<Boolean?>(null) }
    val launchedAt = rememberSaveable { mutableLongStateOf(0L) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val elapsed = launchedAt.longValue.takeIf { it > 0L }?.let { SystemClock.elapsedRealtime() - it }
        permanentlyDenied.value = activity != null && isPermanentDenial(
            granted = granted,
            rationaleBefore = rationaleBefore.value,
            rationaleAfter = activity.shouldShowRequestPermissionRationale(LOCAL_NETWORK_PERMISSION),
            elapsedMs = elapsed,
        )
        rationaleBefore.value = null
        launchedAt.longValue = 0L
        currentOnResult(granted)
    }
    return remember(context, activity, launcher, permanentlyDenied) {
        LocalNetworkPermissionRequester(
            context = activity ?: context,
            launcher = launcher,
            deliver = { granted -> currentOnResult(granted) },
            permanentlyDeniedState = permanentlyDenied,
            beforeLaunch = {
                rationaleBefore.value = activity?.shouldShowRequestPermissionRationale(LOCAL_NETWORK_PERMISSION)
                launchedAt.longValue = SystemClock.elapsedRealtime()
            },
        )
    }
}

/**
 * Live answer to "does the server at [serverUrl] need the local network permission that is missing?": checked at
 * once without DNS ([needsLocalNetworkPermission]), refined with [needsLocalNetworkPermissionResolved], and checked
 * again on every ON_RESUME (back from the system settings or the permission dialog) and on [recheck].
 */
@Stable
class LocalNetworkPermissionStatus internal constructor(initialMissing: Boolean) {
    /** True while the permission is needed for the server and not granted. */
    var missing: Boolean by mutableStateOf(initialMissing)
        internal set

    internal var checks: Int by mutableIntStateOf(0)
        private set

    /** Checks the permission again (e.g. after a permission result). */
    fun recheck() {
        checks++
    }
}

/** Remembers a [LocalNetworkPermissionStatus] for [serverUrl]; always "not missing" while [enabled] is false. */
@Composable
fun rememberLocalNetworkPermissionStatus(serverUrl: String?, enabled: Boolean = true): LocalNetworkPermissionStatus {
    val appContext = LocalContext.current.applicationContext
    val status = remember(serverUrl, enabled) {
        LocalNetworkPermissionStatus(initialMissing = enabled && needsLocalNetworkPermission(appContext, serverUrl))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { status.recheck() }
    val checks = status.checks
    LaunchedEffect(status, checks) {
        status.missing = enabled && (
            needsLocalNetworkPermission(appContext, serverUrl) ||
                needsLocalNetworkPermissionResolved(appContext, serverUrl)
            )
    }
    return status
}
