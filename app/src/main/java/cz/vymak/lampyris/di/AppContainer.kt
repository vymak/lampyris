package cz.vymak.lampyris.di

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import cz.vymak.lampyris.BuildConfig
import cz.vymak.lampyris.data.ai.GeminiAiRepository
import cz.vymak.lampyris.data.attachments.DemoAttachmentRepository
import cz.vymak.lampyris.data.attachments.RemoteAttachmentRepository
import cz.vymak.lampyris.data.attachments.RoutingAttachmentRepository
import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.data.extras.RemoteExtrasRepository
import cz.vymak.lampyris.data.extras.RoutingExtrasRepository
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.data.repository.RemoteConnectionTester
import cz.vymak.lampyris.data.repository.RemoteFireflyRepository
import cz.vymak.lampyris.data.repository.RemoteManagementRepository
import cz.vymak.lampyris.data.repository.RoutingFireflyRepository
import cz.vymak.lampyris.data.repository.RoutingManagementRepository
import cz.vymak.lampyris.data.settings.DataStoreSettingsRepository
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.ConnectionTester
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Manual dependency container, created once in [cz.vymak.lampyris.LampyrisApp]. */
class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(appContext)

    private val remoteRepository = RemoteFireflyRepository(
        settings = settingsRepository,
        enableHttpLogging = BuildConfig.DEBUG,
    )

    private val demoRepository = DemoFireflyRepository()

    /** Fires after the user switched the UI language: every screen reloads its texts. */
    private val languageChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Create/edit/delete of accounts, classification, budgets, subscriptions, piggy banks, rules, recurrences. */
    val management: ManagementRepository = RoutingManagementRepository(
        settings = settingsRepository,
        remote = RemoteManagementRepository(settings = settingsRepository, enableHttpLogging = BuildConfig.DEBUG),
        // Shares the demo ledger, so demo edits show up in every list.
        demo = DemoManagementRepository(demoRepository),
    )

    /** Transaction attachments (server or in-memory demo). */
    val attachments: AttachmentRepository = RoutingAttachmentRepository(
        settings = settingsRepository,
        remote = RemoteAttachmentRepository(settings = settingsRepository, enableHttpLogging = BuildConfig.DEBUG),
        // The demo ledger maps a transaction group to its journal ids.
        demo = DemoAttachmentRepository(demoRepository),
    )

    /** Transaction links, extra insight charts and CSV export (phase 4). */
    val extras: ExtrasRepository = RoutingExtrasRepository(
        settings = settingsRepository,
        remote = RemoteExtrasRepository(settings = settingsRepository, enableHttpLogging = BuildConfig.DEBUG),
        demo = DemoExtrasRepository(demoRepository),
    )

    /** Gemini with the user's own Google AI Studio key; independent of the Firefly III connection. */
    val ai: AiRepository = GeminiAiRepository(context = appContext, enableHttpLogging = BuildConfig.DEBUG)

    /**
     * Routes every call to the server or to demo data, by the current [cz.vymak.lampyris.domain.ConnectionMode].
     * Its [FireflyRepository.changes] also fires after management writes, so every screen reloads.
     */
    val repository: FireflyRepository = RoutingFireflyRepository(
        settings = settingsRepository,
        remote = remoteRepository,
        demo = demoRepository,
        additionalChanges = listOf(management.changes, attachments.changes, extras.changes, languageChanges.asSharedFlow()),
    )

    /**
     * The UI language has just changed (AppTexts already has the new one): the demo data is seeded again in it and
     * then every screen reloads, so nothing keeps texts built in the old language. The reload waits for the new demo
     * data, so no screen shows the old data next to texts in the new language.
     */
    fun onLanguageChanged() {
        demoRepository.resetDemoData().invokeOnCompletion { languageChanges.tryEmit(Unit) }
    }

    /** Checks a URL and token before onboarding saves them. */
    val connectionTester: ConnectionTester = RemoteConnectionTester(enableHttpLogging = BuildConfig.DEBUG)
}

/** Provided by MainActivity at the root of the composition. */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("AppContainer not provided")
}
