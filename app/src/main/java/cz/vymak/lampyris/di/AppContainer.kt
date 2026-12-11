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
import cz.vymak.lampyris.data.notifications.DataStoreNotificationSettings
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
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import cz.vymak.lampyris.notifications.AndroidNotificationSink
import cz.vymak.lampyris.notifications.NotificationCheck
import cz.vymak.lampyris.notifications.NotificationScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.time.LocalDate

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
        notificationSink.ensureChannels()
    }

    // ---- Notifications ----

    /** Work that outlives every screen (scheduling, broadcast receivers): lives as long as the process. */
    val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** What the user wants to be notified about, and per data source the thresholds and shown notifications. */
    val notifications: NotificationSettingsRepository = DataStoreNotificationSettings(appContext)

    val notificationSink: AndroidNotificationSink = AndroidNotificationSink(appContext)

    val notificationScheduler: NotificationScheduler = NotificationScheduler(appContext)

    /** The check of subscriptions, budgets and balances (periodic worker and "Zkontrolovat teď"). */
    val notificationCheck: NotificationCheck = NotificationCheck(
        repository = repository,
        settings = settingsRepository,
        notifications = notifications,
        sink = notificationSink,
    )

    /**
     * Called once per process (LampyrisApp): creates the notification channels, keeps the schedule in step with the
     * settings (also after signing out or switching to demo) and after a write in the app remembers its day (for the
     * daily reminder's "nepřipomínat po dnešním zápisu") and checks budgets and balances soon.
     */
    fun startBackgroundWork() {
        notificationSink.ensureChannels()
        backgroundScope.launch {
            combine(settingsRepository.settings, notifications.settings) { app, notif -> app to notif }
                .distinctUntilChanged { old, new ->
                    old.first.connectionMode == new.first.connectionMode &&
                        old.first.dataSourceKey == new.first.dataSourceKey &&
                        old.second.prefs == new.second.prefs &&
                        old.second.lastReminderDate == new.second.lastReminderDate
                }
                .catch { /* Unreadable settings: keep the schedule as it is. */ }
                .collect { (app, notif) -> notificationScheduler.sync(app, notif) }
        }
        backgroundScope.launch {
            // Writes only: not the reloads after a language switch or a new connection.
            merge(remoteRepository.changes, demoRepository.changes, management.changes, attachments.changes, extras.changes)
                .collect {
                    runCatching {
                        notifications.setLastEntryDate(LocalDate.now())
                        val prefs = notifications.settings.first().prefs
                        val server = settingsRepository.settings.first().connectionMode == ConnectionMode.SERVER
                        if (server && (prefs.budgets || prefs.lowBalance)) notificationScheduler.checkSoon()
                    }
                }
        }
    }

    /** Checks a URL and token before onboarding saves them. */
    val connectionTester: ConnectionTester = RemoteConnectionTester(enableHttpLogging = BuildConfig.DEBUG)
}

/** Provided by MainActivity at the root of the composition. */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("AppContainer not provided")
}
