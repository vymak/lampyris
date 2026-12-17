package cz.vymak.lampyris

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cz.vymak.lampyris.di.AppContainer
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.files.FileTooLargeException
import cz.vymak.lampyris.files.SharedContent
import cz.vymak.lampyris.i18n.AppLanguage
import cz.vymak.lampyris.ui.AppRoot
import cz.vymak.lampyris.ui.AppViewModel
import cz.vymak.lampyris.ui.editor.formatFileSize
import cz.vymak.lampyris.ui.lock.AppLockController
import cz.vymak.lampyris.ui.shell.AppShortcuts
import cz.vymak.lampyris.ui.shell.LaunchRequest
import cz.vymak.lampyris.ui.shell.PendingLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The only activity. A [FragmentActivity] because the app lock's BiometricPrompt needs one.
 *
 * Keeps the splash screen up until the settings are read and the first real frame is composed, draws edge to edge,
 * provides [LocalAppContainer] and shows [AppRoot]. Publishes the launcher shortcuts ([AppShortcuts]); their intents
 * and those of notification taps arrive in [onCreate] or, with launchMode singleTop, in [onNewIntent] and become a
 * pending launch request that the shell opens once the app is connected and unlocked.
 */
class MainActivity : FragmentActivity() {

    private val appViewModel: AppViewModel by viewModels {
        viewModelFactory {
            initializer { AppViewModel((application as LampyrisApp).container.settingsRepository) }
        }
    }

    /** Set once AppRoot has been composed with the loaded settings; read by the splash screen on the main thread. */
    private var contentShown = false

    /** The chosen UI language on Android 8–12; Android 13+ applies it itself ([AppLanguage]). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        splashScreen.setKeepOnScreenCondition { !contentShown }
        enableEdgeToEdge()

        val container = (application as LampyrisApp).container
        // A language switch recreates the Activity: publish the new language to code without a Context and let every
        // screen reload, so texts that ViewModels built in the old language are replaced.
        val languageChanged = AppLanguage.install(this)
        if (languageChanged) container.onLanguageChanged()
        val lockController = AppLockController.get()
        // Create the ViewModel now so that DataStore starts reading the settings while the splash screen is shown.
        val viewModel = appViewModel

        // On a re-creation (rotation, process restore) the intent was already handled.
        if (savedInstanceState == null) handleIntent(intent)
        publishShortcuts(container)

        setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val pendingLaunch by viewModel.pendingLaunch.collectAsStateWithLifecycle()
                val loaded = settings
                if (loaded != null) {
                    AppRoot(
                        settings = loaded,
                        lockController = lockController,
                        pendingLaunch = pendingLaunch,
                        onLaunchHandled = viewModel::onLaunchHandled,
                    )
                    SideEffect { contentShown = true }
                }
            }
        }
    }

    /**
     * A screen the app opens and waits for (the camera, a file picker, dictation) is told to the app lock, so that a
     * short "lock after" does not lock the app in the middle of adding a receipt. Request code -1 is a plain
     * startActivity (a browser, a viewer, the share sheet): leaving through it is an absence like any other.
     */
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (requestCode >= 0) AppLockController.get().awaitResult()
        super.startActivityForResult(intent, requestCode, options)
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        AppLockController.get().resultArrived()
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        // Re-launching the task from Recents re-delivers the original intent: do not open the screen again.
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        if (SharedContent.isShare(intent)) {
            receiveShare(intent)
            return
        }
        val launch = AppShortcuts.parse(intent) ?: return
        appViewModel.requestLaunch(launch)
        AppShortcuts.reportUsed(this, launch.request)
    }

    /**
     * Content shared from another app: copied into the cache now (the read grant may not last), then a new expense
     * (for several images and PDFs the receipts batch) opens with it once the app is connected and unlocked. Failures
     * are a toast: no screen of the app is shown yet.
     * The copy runs in the ViewModel's scope, so a rotation meanwhile (which skips [handleIntent]) does not lose it.
     * Nothing is copied while the app is not set up: the onboarding drops the request, so the file would only fill the
     * cache (any app can send a share straight to this exported activity).
     */
    private fun receiveShare(intent: Intent) {
        val context = applicationContext
        val res = resources // in the chosen language (attachBaseContext), unlike the application's on Android 8–12
        val viewModel = appViewModel
        val settingsRepository = (application as LampyrisApp).container.settingsRepository
        viewModel.viewModelScope.launch {
            val connected = try {
                settingsRepository.settings.first().connectionMode != ConnectionMode.NONE
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!connected) {
                toast(context, res.getString(R.string.shell_share_not_connected))
                return@launch
            }
            val shared = try {
                // Several receipts at once open the receipts batch; everything else a new expense.
                SharedContent.readReceipts(context, intent)?.let { receipts ->
                    viewModel.requestLaunch(PendingLaunch(LaunchRequest.Receipts(receipts)))
                    return@launch
                }
                SharedContent.read(context, intent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FileTooLargeException) {
                toast(context, res.getString(R.string.editor_attachment_too_large, formatFileSize(e.maxBytes)))
                return@launch
            } catch (_: Exception) {
                toast(context, res.getString(R.string.shell_share_failed))
                return@launch
            }
            if (shared == null) {
                toast(context, res.getString(R.string.shell_share_unsupported))
                return@launch
            }
            val request = LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL, shared = shared)
            viewModel.requestLaunch(PendingLaunch(request))
        }
    }

    private fun toast(context: Context, text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    /**
     * Launcher shortcuts for the current state: none while not connected, the AI ones only while the AI is set up.
     * Published once per Activity (labels in its language, so again after a language switch) and on every change.
     */
    private fun publishShortcuts(container: AppContainer) {
        val connected = container.settingsRepository.settings.map { it.connectionMode != ConnectionMode.NONE }
        val aiReady = container.ai.settings.map { it.isReady }.catch { emit(false) }
        lifecycleScope.launch {
            combine(connected, aiReady) { isConnected, isAiReady -> isConnected to isAiReady }
                .distinctUntilChanged()
                .catch { /* Settings that cannot be read leave the shortcuts as they are. */ }
                .collect { (isConnected, isAiReady) ->
                    AppShortcuts.publish(this@MainActivity, connected = isConnected, aiReady = isAiReady)
                }
        }
    }
}
