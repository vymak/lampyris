package cz.vymak.lampyris.ui

import android.os.Build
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
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.lock.AppLockController
import cz.vymak.lampyris.ui.lock.AppLockGate
import cz.vymak.lampyris.ui.onboarding.OnboardingScreen
import cz.vymak.lampyris.ui.permissions.LocalNetworkPermissionGate
import cz.vymak.lampyris.ui.shell.AppShell
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Activity-scoped state of the app root: the settings (null until DataStore has been read; MainActivity keeps the
 * splash screen up until then) and a pending "new transaction" request from the launcher shortcut.
 */
class AppViewModel(settingsRepository: SettingsRepository) : ViewModel() {

    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, initialValue = null)

    private val _pendingNewTransaction = MutableStateFlow(false)

    /** True after the "Nová transakce" shortcut until the shell has opened the editor. */
    val pendingNewTransaction: StateFlow<Boolean> = _pendingNewTransaction.asStateFlow()

    fun requestNewTransaction() {
        _pendingNewTransaction.value = true
    }

    fun onNewTransactionHandled() {
        _pendingNewTransaction.value = false
    }
}

/**
 * Root of the UI: theme and amount privacy from [settings], then
 * - onboarding while no connection is set up (it switches to the app by itself once the settings change),
 * - otherwise the main [AppShell], replaced by the lock screen while the app lock is on and locked (see AppLockGate);
 *   for a server in the local network the shell asks for the Android 17 local network permission when it is missing
 *   (see LocalNetworkPermissionGate).
 *
 * A different data source (demo vs. server, another server) gets a fresh shell, so no screen keeps ids of the old one.
 * [pendingNewTransaction] opens the transaction editor once the app is connected and unlocked.
 */
@Composable
fun AppRoot(
    settings: AppSettings,
    lockController: AppLockController,
    pendingNewTransaction: Boolean,
    onNewTransactionHandled: () -> Unit,
) {
    val shellStores: ShellViewModelStores = viewModel { ShellViewModelStores() }
    val activity = LocalActivity.current
    val settingsRepository = LocalAppContainer.current.settingsRepository
    val scope = rememberCoroutineScope()
    LampyrisTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
        CompositionLocalProvider(LocalHideAmounts provides settings.hideAmounts) {
            HideFromRecents(hidden = settings.appLock && settings.connectionMode != ConnectionMode.NONE)
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val gate: RootGate = when (settings.connectionMode) {
                    ConnectionMode.NONE -> RootGate.Onboarding
                    else -> RootGate.Connected(settings.connectionMode, settings.serverUrl)
                }
                AnimatedContent(
                    targetState = gate,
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
                            OnboardingScreen(onConnected = {})
                        }

                        is RootGate.Connected -> {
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
                                            pendingNewTransaction = pendingNewTransaction && unlocked,
                                            onNewTransactionHandled = onNewTransactionHandled,
                                        )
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
 * With the app lock on, the Recents screen must not show a screenshot of balances and transactions (Android 13+;
 * screenshots by the user stay allowed). Older versions show the last frame, as without the lock.
 */
@Composable
private fun HideFromRecents(hidden: Boolean) {
    val activity = LocalActivity.current
    LaunchedEffect(activity, hidden) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity?.setRecentsScreenshotEnabled(!hidden)
        }
    }
}

/**
 * One [ViewModelStore] per connected data source ([RootGate.Connected]), kept in the activity's ViewModelStore so it
 * survives configuration changes. The NavHost of that source's shell stores every back stack entry's ViewModels in
 * it (NavHost alone never clears them when its NavController is simply dropped).
 */
internal class ShellViewModelStores : ViewModel() {
    private val stores = HashMap<Any, ViewModelStore>()

    fun ownerFor(key: Any): ViewModelStoreOwner {
        val store = stores.getOrPut(key) { ViewModelStore() }
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    fun clear(key: Any) {
        stores.remove(key)?.clear()
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

/**
 * What the root shows. [Connected] carries the data source so that switching it recreates the shell.
 * [stableKey] is built only from Strings, so its hash is the same after a process death (see the contentKey).
 */
internal sealed interface RootGate {
    val stableKey: String

    data object Onboarding : RootGate {
        override val stableKey: String get() = "onboarding"
    }

    data class Connected(val mode: ConnectionMode, val serverUrl: String?) : RootGate {
        override val stableKey: String get() = "connected:${mode.name}:${serverUrl.orEmpty()}"
    }
}
