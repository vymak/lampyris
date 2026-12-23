package cz.vymak.lampyris.ui

import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.common.LocalOwnLedger
import cz.vymak.lampyris.ui.local.DateQuestion
import cz.vymak.lampyris.ui.local.KeepScreenOnWhileWorking
import cz.vymak.lampyris.ui.local.RestoredNotice
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.lock.AppLockController
import cz.vymak.lampyris.ui.lock.AppLockGate
import cz.vymak.lampyris.ui.onboarding.OnboardingScreen
import cz.vymak.lampyris.ui.permissions.LocalNetworkPermissionGate
import cz.vymak.lampyris.ui.shell.AppShell
import cz.vymak.lampyris.ui.shell.LaunchRequest
import cz.vymak.lampyris.ui.shell.PendingLaunch
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Activity-scoped state of the app root: the settings (null until DataStore has been read; MainActivity keeps the
 * splash screen up until then) and a pending launch request from a launcher shortcut or a notification tap.
 */
class AppViewModel(settingsRepository: SettingsRepository) : ViewModel() {

    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, initialValue = null)

    private val _pendingLaunch = MutableStateFlow<PendingLaunch?>(null)

    /** Set by a shortcut or notification intent until the shell has opened its screen (or it was dropped). */
    val pendingLaunch: StateFlow<PendingLaunch?> = _pendingLaunch.asStateFlow()

    fun requestLaunch(launch: PendingLaunch) {
        val replaced = _pendingLaunch.getAndUpdate { launch }
        // Still waiting (the app stayed locked) and now replaced: nothing would open its shared file any more, and
        // repeated shares must not pile up in the cache.
        val files = replaced?.sharedFiles().orEmpty()
        if (files.isNotEmpty()) viewModelScope.launch(Dispatchers.IO) { files.forEach { runCatching { it.delete() } } }
    }

    fun onLaunchHandled() {
        _pendingLaunch.value = null
    }

    /** The Activity is gone for good with a share nobody opened. A few unlinks, so it runs here (the scope is cancelled). */
    override fun onCleared() {
        _pendingLaunch.value?.sharedFiles().orEmpty().forEach { runCatching { it.delete() } }
    }

    private fun PendingLaunch.sharedFiles(): List<File> = when (val request = request) {
        is LaunchRequest.NewTransaction -> listOfNotNull(request.shared?.file)
        is LaunchRequest.Receipts -> request.shared?.files.orEmpty().mapNotNull { it.file }
        else -> emptyList()
    }.map(::File)
}

/**
 * Root of the UI: theme and amount privacy from [settings], then
 * - onboarding while no connection is set up (it switches to the app by itself once the settings change),
 * - otherwise the main [AppShell], replaced by the lock screen while the app lock is on and locked (see AppLockGate);
 *   for a server in the local network the shell asks for the Android 17 local network permission when it is missing
 *   (see LocalNetworkPermissionGate).
 *
 * A different data source (demo vs. server, another server) and offline data replaced by a backup get a fresh shell, so no
 * screen keeps ids of the old one.
 * [pendingLaunch] is opened by the shell once the app is connected and unlocked. It is dropped during onboarding and
 * when it belongs to another data source than the one shown (ids from a notification of the server, opened in demo).
 */
@Composable
fun AppRoot(
    settings: AppSettings,
    lockController: AppLockController,
    pendingLaunch: PendingLaunch?,
    onLaunchHandled: () -> Unit,
) {
    val container = LocalAppContainer.current
    val shellStores: ShellViewModelStores = viewModel { ShellViewModelStores(container.openShells) }
    val activity = LocalActivity.current
    val settingsRepository = container.settingsRepository
    val scope = rememberCoroutineScope()
    LampyrisTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor, accentColor = settings.accentColor) {
        CompositionLocalProvider(
            LocalHideAmounts provides settings.hideAmounts,
            LocalOfflineData provides (settings.connectionMode == ConnectionMode.LOCAL),
            LocalOwnLedger provides (settings.connectionMode == ConnectionMode.LOCAL || settings.connectionMode == ConnectionMode.DEMO),
        ) {
            HideFromRecents(hidden = settings.appLock && settings.connectionMode != ConnectionMode.NONE)
            KeepScreenOnWhileWorking()
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                AnimatedContent(
                    targetState = rootGateOf(settings),
                    transitionSpec = {
                        (
                            fadeIn(tween(durationMillis = 300, delayMillis = 90, easing = LinearOutSlowInEasing)) +
                                scaleIn(
                                    animationSpec = tween(durationMillis = 300, delayMillis = 90, easing = LinearOutSlowInEasing),
                                    initialScale = 0.96f,
                                )
                            ) togetherWith fadeOut(tween(durationMillis = 90))
                    },
                    // A key that is the same in every process: the default key (the gate itself) hashes the
                    // ConnectionMode enum by identity, so after a process death every rememberSaveable below (nav
                    // back stack, camera paths, activity result launcher keys) would get a new key and restore
                    // nothing. Enum keys are hashed by ordinal only when the key itself is the enum.
                    contentKey = { it.stableKey },
                    label = "rootGate",
                ) { target ->
                    when (target) {
                        RootGate.Onboarding -> {
                            // The onboarding is not protected, so finishing it must not trigger the lock; the
                            // next cold start or a long background will.
                            LaunchedEffect(lockController) { lockController.setEnabled(false) }
                            // A shortcut or notification must not open a screen right after connecting.
                            LaunchedEffect(pendingLaunch) { if (pendingLaunch != null) onLaunchHandled() }
                            OnboardingScreen(onConnected = {})
                        }

                        is RootGate.Connected -> {
                            val launch = pendingLaunch?.takeIf { it.belongsTo(settings.dataSourceKey) }
                            LaunchedEffect(pendingLaunch, launch) {
                                if (pendingLaunch != null && launch == null) onLaunchHandled()
                            }
                            // The shell's NavHost keeps the ViewModels of every back stack entry (saved tab stacks
                            // too) in this store. It belongs to this data source only and is cleared once the shell
                            // has left composition (after its exit animation), so no ViewModel of the old source keeps
                            // reloading against the new one. It survives rotation (kept in an activity ViewModel).
                            val owner = remember(target) { shellStores.ownerFor(target) }
                            DisposableEffect(target) {
                                onDispose {
                                    if (activity?.isChangingConfigurations != true) shellStores.clear(target)
                                }
                            }
                            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                                AppLockGate(
                                    enabled = settings.appLock,
                                    controller = lockController,
                                    delayMillis = settings.appLockDelay.millis,
                                ) { unlocked ->
                                    // Android 17: a server in the local network needs ACCESS_LOCAL_NETWORK. Inside
                                    // the lock gate, so its dialog never shows above the lock screen.
                                    LocalNetworkPermissionGate(
                                        serverUrl = target.serverUrl,
                                        enabled = target.mode == ConnectionMode.SERVER,
                                        // Declined for this server ("Přesto připojit", "Později"): not on every start.
                                        declined = target.serverUrl != null &&
                                            settings.localNetworkDeclinedFor == target.serverUrl,
                                        onDecline = {
                                            val url = target.serverUrl
                                            // Best effort: without it the dialog only comes again on the next start.
                                            scope.launch { runCatching { settingsRepository.setLocalNetworkDeclinedFor(url) } }
                                        },
                                    ) {
                                        AppShell(
                                            pendingLaunch = launch?.request?.takeIf { unlocked },
                                            onLaunchHandled = onLaunchHandled,
                                        )
                                        // Never above the lock screen.
                                        if (unlocked && target.mode == ConnectionMode.LOCAL) {
                                            DateQuestion()
                                            RestoredNotice()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * With the app lock on, the Recents screen must not show a screenshot of balances and transactions. Android 13+ can
 * hide just that (screenshots by the user stay allowed). Android 8–12 only has FLAG_SECURE, so there the lock also
 * blocks screenshots and screen recording of the app; the lock engages only on return, so without it Recents would
 * always show the last unlocked frame.
 */
@Composable
private fun HideFromRecents(hidden: Boolean) {
    val activity = LocalActivity.current
    LaunchedEffect(activity, hidden) {
        val host = activity ?: return@LaunchedEffect
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> host.setRecentsScreenshotEnabled(!hidden)
            hidden -> host.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else -> host.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

/**
 * One [ViewModelStore] per connected data source ([RootGate.Connected]), kept in the activity's ViewModelStore so it
 * survives configuration changes. The NavHost of that source's shell stores every back stack entry's ViewModels in
 * it (NavHost alone never clears them when its NavController is simply dropped).
 */
internal class ShellViewModelStores(private val openShells: OpenShells) : ViewModel() {
    private val stores = HashMap<Any, ViewModelStore>()

    init {
        openShells.add(this)
    }

    fun ownerFor(key: Any): ViewModelStoreOwner {
        val store = stores.getOrPut(key) { ViewModelStore() }
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    fun clear(key: Any) {
        stores.remove(key)?.clear()
    }

    /** See [OpenShells.endOlderThan]. The stores stay for as long as their shells are composed. */
    fun endOlderThan(generation: Int) {
        stores.filterKeys { it is RootGate.Connected && it.mode == ConnectionMode.LOCAL && it.generation < generation }
            .values.forEach { it.clear() }
    }

    override fun onCleared() {
        openShells.remove(this)
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

/**
 * The shells of every activity there is (a share from another app opens a second one, in the task of that app), in
 * [cz.vymak.lampyris.di.AppContainer.openShells]. Main thread only, except [endOlderThan].
 */
internal class OpenShells {
    private val all = HashSet<ShellViewModelStores>()

    fun add(shells: ShellViewModelStores) {
        all += shells
    }

    fun remove(shells: ShellViewModelStores) {
        all -= shells
    }

    /**
     * A backup has replaced the offline data, which now has this [generation] ([RootGate.Connected]): the ViewModels opened
     * over the older data end, with everything they run, before this returns. The root replaces the shell itself, but only
     * with its next frame, and there is none while the app is in the background.
     */
    suspend fun endOlderThan(generation: Int) = withContext(Dispatchers.Main) {
        all.toList().forEach { it.endOlderThan(generation) }
    }
}

/**
 * What the root shows. [Connected] carries the data source so that switching it recreates the shell, and so does a new
 * [Connected.generation] of the offline data (see [AppSettings.localDataGeneration]; 0 in the other modes).
 * [stableKey] is built only from Strings, so its hash is the same after a process death (see the contentKey).
 */
internal sealed interface RootGate {
    val stableKey: String

    data object Onboarding : RootGate {
        override val stableKey: String get() = "onboarding"
    }

    data class Connected(val mode: ConnectionMode, val serverUrl: String?, val generation: Int = 0) : RootGate {
        override val stableKey: String
            get() = "connected:${mode.name}:${serverUrl.orEmpty()}" + if (generation == 0) "" else ":$generation"
    }
}

internal fun rootGateOf(settings: AppSettings): RootGate = when (settings.connectionMode) {
    ConnectionMode.NONE -> RootGate.Onboarding
    ConnectionMode.LOCAL -> RootGate.Connected(ConnectionMode.LOCAL, settings.serverUrl, settings.localDataGeneration)
    ConnectionMode.SERVER, ConnectionMode.DEMO -> RootGate.Connected(settings.connectionMode, settings.serverUrl)
}

/** A request without a data source (launcher shortcut) fits any; one from a notification only its own source. */
private fun PendingLaunch.belongsTo(currentSource: String?): Boolean =
    dataSourceKey == null || dataSourceKey == currentSource
