package cz.vymak.lampyris

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.i18n.AppLanguage
import cz.vymak.lampyris.ui.AppRoot
import cz.vymak.lampyris.ui.AppViewModel
import cz.vymak.lampyris.ui.lock.AppLockController

/**
 * The only activity. A [FragmentActivity] because the app lock's BiometricPrompt needs one.
 *
 * Keeps the splash screen up until the settings are read and the first real frame is composed, draws edge to edge,
 * provides [LocalAppContainer] and shows [AppRoot]. Publishes the launcher shortcut "New transaction", whose intent
 * ([ACTION_NEW_TRANSACTION]) arrives in [onCreate] or, with launchMode singleTop, in [onNewIntent].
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

        // On a re-creation (rotation, process restore) the intent was already handled and the shortcut published; a
        // language switch publishes the shortcut again with its label in the new language.
        if (savedInstanceState == null) handleIntent(intent)
        if (savedInstanceState == null || languageChanged) publishShortcuts()

        setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val pendingNewTransaction by viewModel.pendingNewTransaction.collectAsStateWithLifecycle()
                val loaded = settings
                if (loaded != null) {
                    AppRoot(
                        settings = loaded,
                        lockController = lockController,
                        pendingNewTransaction = pendingNewTransaction,
                        onNewTransactionHandled = viewModel::onNewTransactionHandled,
                    )
                    SideEffect { contentShown = true }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        // Re-launching the task from Recents re-delivers the original intent: do not open the editor again.
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        if (intent.action == ACTION_NEW_TRANSACTION) {
            appViewModel.requestNewTransaction()
        }
    }

    /**
     * Dynamic launcher shortcut "New transaction" (long press on the app icon). Pushing it again updates the existing
     * one (label, icon after an app update) and reports its use to the launcher's ranking.
     */
    private fun publishShortcuts() {
        runCatching {
            val shortcut = ShortcutInfoCompat.Builder(this, SHORTCUT_NEW_TRANSACTION)
                .setShortLabel(getString(R.string.shell_shortcut_new_transaction))
                .setLongLabel(getString(R.string.shell_shortcut_new_transaction_long))
                .setIcon(IconCompat.createWithResource(this, R.drawable.shell_shortcut_new_transaction))
                .setIntent(Intent(ACTION_NEW_TRANSACTION).setClass(this, MainActivity::class.java))
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(this, shortcut)
        }
        // Rate limiting or a launcher without shortcut support must never break the start of the app.
    }

    companion object {
        /** Intent action of the "New transaction" shortcut: opens a new transaction in the editor. */
        const val ACTION_NEW_TRANSACTION: String = "cz.vymak.lampyris.action.NEW_TRANSACTION"

        private const val SHORTCUT_NEW_TRANSACTION = "new_transaction"
    }
}
