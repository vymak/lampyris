package cz.vymak.lampyris.di

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import cz.vymak.lampyris.BuildConfig
import cz.vymak.lampyris.billing.DataStorePlusUnlockStore
import cz.vymak.lampyris.billing.DebugPlusUnlock
import cz.vymak.lampyris.billing.GooglePlayBilling
import cz.vymak.lampyris.billing.PlayPlusUnlock
import cz.vymak.lampyris.billing.PlusAccess
import cz.vymak.lampyris.billing.PlusUnlock
import cz.vymak.lampyris.billing.copySourceOf
import cz.vymak.lampyris.billing.plusAccess
import cz.vymak.lampyris.data.ai.GeminiAiRepository
import cz.vymak.lampyris.data.attachments.DemoAttachmentRepository
import cz.vymak.lampyris.data.attachments.RemoteAttachmentRepository
import cz.vymak.lampyris.data.attachments.RoutingAttachmentRepository
import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.data.extras.RemoteExtrasRepository
import cz.vymak.lampyris.data.extras.RoutingExtrasRepository
import cz.vymak.lampyris.data.imap.DataStoreMailImportStore
import cz.vymak.lampyris.data.imap.ImapClient
import cz.vymak.lampyris.data.imap.MailImportStore
import cz.vymak.lampyris.data.imap.MailboxClient
import cz.vymak.lampyris.data.insights.DataStoreInsightPreferences
import cz.vymak.lampyris.data.local.LocalAppData
import cz.vymak.lampyris.data.local.LocalAttachmentRepository
import cz.vymak.lampyris.data.local.LocalBackup
import cz.vymak.lampyris.data.local.LocalFiles
import cz.vymak.lampyris.data.local.LocalFireflyRepository
import cz.vymak.lampyris.data.local.LocalManagementRepository
import cz.vymak.lampyris.data.local.SqliteLocalStore
import cz.vymak.lampyris.data.notifications.DataStoreNotificationSettings
import cz.vymak.lampyris.data.repository.NetWorthFlags
import cz.vymak.lampyris.data.repository.PrimaryConversion
import cz.vymak.lampyris.data.repository.RemoteConnectionTester
import cz.vymak.lampyris.data.repository.RemoteFireflyRepository
import cz.vymak.lampyris.data.repository.RemoteManagementRepository
import cz.vymak.lampyris.data.repository.RoutingFireflyRepository
import cz.vymak.lampyris.data.repository.RoutingManagementRepository
import cz.vymak.lampyris.data.search.DataStoreRecentSearchRepository
import cz.vymak.lampyris.data.settings.DataStoreSettingsRepository
import cz.vymak.lampyris.data.settings.PrivateTexts
import cz.vymak.lampyris.data.templates.DataStoreTemplateRepository
import cz.vymak.lampyris.domain.AccentColor
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.ConnectionTester
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.RecentSearchRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.TemplateRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import cz.vymak.lampyris.files.MediaFiles
import cz.vymak.lampyris.notifications.AndroidNotificationSink
import cz.vymak.lampyris.notifications.ChangeFollower
import cz.vymak.lampyris.notifications.NotificationCheck
import cz.vymak.lampyris.notifications.NotificationScheduler
import cz.vymak.lampyris.payments.PaymentCapture
import cz.vymak.lampyris.ui.OpenShells
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.local.LocalDataWork
import cz.vymak.lampyris.ui.plus.ExamplePreferences
import cz.vymak.lampyris.ui.plus.PlusSource
import cz.vymak.lampyris.ui.receipts.ReceiptInbox
import cz.vymak.lampyris.ui.regular.FindingsKeeper
import cz.vymak.lampyris.ui.search.SearchCache
import cz.vymak.lampyris.ui.shell.TemplateShortcuts
import cz.vymak.lampyris.wear.WearSync
import cz.vymak.lampyris.widget.WidgetUpdater
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * After a restored backup: longer than the root takes to replace the shell it shows, and enough for what an ended screen may
 * still finish (a receipt that was just being saved).
 */
private const val SCREENS_CLOSE_MILLIS = 1_000L

/** History of the sample data behind the examples of Lampyris Plus: this year and the whole last one. */
private const val EXAMPLE_MONTHS = 25L

/** Manual dependency container, created once in [cz.vymak.lampyris.LampyrisApp]. */
class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(appContext)

    /** One for both: a change made by [management] has to be known to the lists of accounts. */
    private val netWorthFlags = NetWorthFlags()

    /** One for both, so the server is asked once. */
    private val primaryConversion = PrimaryConversion()

    private val remoteRepository = RemoteFireflyRepository(
        settings = settingsRepository,
        enableHttpLogging = BuildConfig.DEBUG,
        netWorthFlags = netWorthFlags,
        conversion = primaryConversion,
    )

    private val demoRepository = DemoFireflyRepository()

    /** The offline mode: the user's own data, encrypted and only in this phone. */
    val localRepository: LocalFireflyRepository = LocalFireflyRepository(
        store = SqliteLocalStore(appContext),
        files = LocalFiles(File(appContext.filesDir, "local_attachments")),
    )

    /** Fires after the user switched the UI language: every screen reloads its texts. */
    private val languageChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Create/edit/delete of accounts, classification, budgets, subscriptions, piggy banks, rules, recurrences. */
    val management: ManagementRepository = RoutingManagementRepository(
        settings = settingsRepository,
        remote = RemoteManagementRepository(settings = settingsRepository, enableHttpLogging = BuildConfig.DEBUG, netWorthFlags = netWorthFlags),
        // Shares the demo ledger, so demo edits show up in every list.
        demo = DemoManagementRepository(demoRepository),
        local = LocalManagementRepository(localRepository),
    )

    /** Transaction attachments (server or in-memory demo). */
    val attachments: AttachmentRepository = RoutingAttachmentRepository(
        settings = settingsRepository,
        remote = RemoteAttachmentRepository(settings = settingsRepository, enableHttpLogging = BuildConfig.DEBUG),
        // The demo ledger maps a transaction group to its journal ids.
        demo = DemoAttachmentRepository(demoRepository),
        local = LocalAttachmentRepository(localRepository),
    )

    /** Transaction links, extra insight charts and CSV export (phase 4). */
    val extras: ExtrasRepository = RoutingExtrasRepository(
        settings = settingsRepository,
        remote = RemoteExtrasRepository(settings = settingsRepository, enableHttpLogging = BuildConfig.DEBUG, conversion = primaryConversion),
        demo = DemoExtrasRepository(demoRepository),
        local = DemoExtrasRepository(localRepository),
    )

    /** Work that outlives every screen (scheduling, receivers, Google Play checks): lives as long as the process. */
    val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * The one-time Google Play purchase of Lampyris Plus. Debug builds (applicationId `.debug`, which
     * Google Play never sells to) simulate it.
     */
    val plusUnlock: PlusUnlock = if (BuildConfig.DEBUG) {
        DebugPlusUnlock(
            store = DataStorePlusUnlockStore(appContext, DataStorePlusUnlockStore.DEBUG_KEY, default = BuildConfig.PLUS_UNLOCKED),
            scope = backgroundScope,
        )
    } else {
        PlayPlusUnlock(
            billing = GooglePlayBilling(appContext),
            store = DataStorePlusUnlockStore(appContext, DataStorePlusUnlockStore.PLAY_KEY, default = false),
            scope = backgroundScope,
            copySource = copySourceOf(appContext),
        )
    }

    /**
     * Whether the parts of the app that belong to Lampyris Plus are open now; null until it is read from the device.
     * Kept for the whole process, so a screen that comes back knows the answer at once and keeps its place in the list.
     */
    val plusAccess: StateFlow<PlusAccess?> =
        plusAccess(plusUnlock, settingsRepository).stateIn(backgroundScope, SharingStarted.Eagerly, null)


    /** Gemini with the user's own Google AI Studio key; independent of the Firefly III connection. */
    val ai: AiRepository = GeminiAiRepository(
        context = appContext,
        unlocked = plusUnlock.unlocked,
        enableHttpLogging = BuildConfig.DEBUG,
    )

    /**
     * Routes every call to the server or to demo data, by the current [cz.vymak.lampyris.domain.ConnectionMode].
     * Its [FireflyRepository.changes] also fires after management writes and when [netWorthFlags] or [primaryConversion]
     * know something else than what the screens show, so every screen reloads.
     */
    val repository: FireflyRepository = RoutingFireflyRepository(
        settings = settingsRepository,
        remote = remoteRepository,
        demo = demoRepository,
        local = localRepository,
        additionalChanges = listOf(
            management.changes, attachments.changes, extras.changes, netWorthFlags.changes, primaryConversion.changes,
            languageChanges.asSharedFlow(),
        ),
    )

    /**
     * The UI language has just changed (AppTexts already has the new one): the demo data is seeded again in it and
     * then every screen reloads, so nothing keeps texts built in the old language. The reload waits for the new demo
     * data, so no screen shows the old data next to texts in the new language.
     */
    fun onLanguageChanged() {
        val demoReset = demoRepository.resetDemoData()
        // Its change also drops the history of the example.
        if (exampleRepositoryLazy.isInitialized()) exampleRepositoryLazy.value.resetDemoData()
        backgroundScope.launch {
            demoReset.join()
            runCatching { localRepository.onLanguageChanged() }
            languageChanges.tryEmit(Unit)
        }
        notificationSink.ensureChannels()
        backgroundScope.launch { widgets.redraw() }
        wearSync.publishSoon(delaySeconds = 0)
    }

    // ---- The Lampyris watch app ----

    /** Sends this month's figures to a paired watch with the Lampyris app (Settings → Watch). */
    val wearSync: WearSync by lazy {
        WearSync(context = appContext, repository = repository, settings = settingsRepository)
    }

    /** A watch got or lost the Lampyris app: start or stop the hourly refresh and send the figures right away. */
    fun onWatchChanged() {
        backgroundScope.launch {
            runCatching { wearSync.scheduleOrCancelPeriodic() }
            wearSync.publishSoon(delaySeconds = 0)
        }
    }

    // ---- Home screen widget ----

    /** Fills and redraws the "Přehled měsíce" widget (only while one is placed). */
    val widgets: WidgetUpdater by lazy {
        WidgetUpdater(context = appContext, repository = repository, settings = settingsRepository)
    }

    // ---- Notifications ----

    /** What the user wants to be notified about, and per data source the thresholds and shown notifications. */
    val notifications: NotificationSettingsRepository = DataStoreNotificationSettings(appContext)

    /** Transaction templates ("Šablony"), per data source, on the device only. */
    val templates: TemplateRepository = DataStoreTemplateRepository(appContext, settingsRepository)

    /** What was opened from the quick search, per data source, on the device only. */
    val recentSearches: RecentSearchRepository = DataStoreRecentSearchRepository(appContext, settingsRepository)

    /** Hidden payments, the accounts of the emergency fund and its goal, per data source, on the device only. */
    val insightPreferences: InsightPreferences = DataStoreInsightPreferences(appContext, settingsRepository)

    private val historyLazy = lazy { TransactionHistoryStore(repository, backgroundScope) }

    /** The transactions of more than a year for the payment monitor, the emergency fund, the outlook and the year. */
    val history: TransactionHistoryStore by historyLazy

    /** Looks for what the Overview's card and the subscriptions say about regular payments. */
    val findings: FindingsKeeper = FindingsKeeper(
        repository = repository,
        management = management,
        history = { history },
        preferences = insightPreferences,
        settings = settingsRepository.settings,
        isMetered = {
            // Unknown counts as metered.
            appContext.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false
        },
        scope = backgroundScope,
    )

    /** What the functions of Lampyris Plus read. */
    val plusSource: PlusSource by lazy {
        PlusSource(repository, management, extras, history, insightPreferences, plusAccess, findings)
    }

    /** Longer than the demo: the example has to show also the comparison with last year. */
    private val exampleRepositoryLazy = lazy { DemoFireflyRepository(historyMonths = EXAMPLE_MONTHS) }

    /** The same functions with sample data and everything open, for a look before buying. Nothing of it is stored. */
    val plusExample: PlusSource by lazy {
        val sample = exampleRepositoryLazy.value
        PlusSource(
            repository = sample,
            management = DemoManagementRepository(sample),
            extras = DemoExtrasRepository(sample),
            history = TransactionHistoryStore(sample, backgroundScope),
            preferences = ExamplePreferences(),
            access = MutableStateFlow(PlusAccess.DEMO),
            findings = null,
        )
    }

    private val searchCacheLazy = lazy { SearchCache(repository, management, backgroundScope, templates = templates) }

    /** The records and transaction searches of the quick search, kept until the next write. */
    val searchCache: SearchCache by searchCacheLazy

    /** "Přehled financí v PDF" was picked in the quick search: the Transactions screen opens its export dialog. */
    val pdfExportRequests: MutableStateFlow<Boolean> = MutableStateFlow(false)

    /** Receipts shared from another app on their way to the receipts screen. */
    val receiptInbox: ReceiptInbox = ReceiptInbox()

    /** The mailbox of the e-mail statements with its rules and encrypted passwords, on the device only. */
    val mailImport: MailImportStore = DataStoreMailImportStore(appContext)

    /** Connects straight to the user's mail server. */
    val mailbox: MailboxClient = ImapClient()

    val notificationSink: AndroidNotificationSink = AndroidNotificationSink(appContext)

    val notificationScheduler: NotificationScheduler = NotificationScheduler(appContext)

    /** The check of subscriptions, budgets and balances (periodic worker and "Zkontrolovat teď"). */
    val notificationCheck: NotificationCheck = NotificationCheck(
        repository = repository,
        settings = settingsRepository,
        notifications = notifications,
        sink = notificationSink,
    )

    /** Payments from bank and wallet notifications, offered for saving (Settings → Platby z oznámení). */
    val payments: PaymentCapture by lazy {
        PaymentCapture(
            context = appContext,
            settingsRepository = settingsRepository,
            sink = notificationSink,
            scope = backgroundScope,
        )
    }

    /**
     * Signs out of the server (or leaves the demo) and removes what that data source left on the device: cached
     * attachments, receipt photos and CSV exports, the widget's figures, the notification thresholds and shown keys
     * stored under the source (the server URL), the mailbox of the e-mail statements with its passwords, the
     * quick search's recent items, the choices of the payment monitor and the emergency fund and the
     * notifications still in the shade. The AI setup stays (it is
     * independent of the connection), and so do the app's own preferences.
     *
     * The clean-up is best effort: once the connection is forgotten the user is signed out, whatever fails after.
     *
     * The offline mode has nothing to sign out of: its data exists only here, so it is refused and only
     * [deleteLocalData] ends that mode.
     */
    suspend fun signOut() {
        if (settingsRepository.settings.first().connectionMode == ConnectionMode.LOCAL) {
            throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_AVAILABLE)
        }
        leaveDataSource()
    }

    /** Deletes the offline mode's data for good (the user has confirmed it) and returns to onboarding. */
    suspend fun deleteLocalData() = withContext(NonCancellable) {
        // Not under the end of a restore, which switches to the mode this leaves.
        localRestoreMutex.withLock {
            // First, so that a failure is reported while the app still shows the mode it belongs to.
            localRepository.deleteAll()
            leaveDataSource()
        }
    }

    /** The open screens of every activity, for the end of a restore. */
    internal val openShells = OpenShells()

    /** Backup, restore and deletion of the offline data: one at a time, whatever screen started it. */
    internal val localDataWork: LocalDataWork = LocalDataWork(backgroundScope)

    /** Starts the offline mode with no data. */
    suspend fun startLocal(primaryCurrencyCode: String) {
        localRepository.create(primaryCurrencyCode)
        settingsRepository.enableLocal()
    }

    /** Templates, low balance limits and the like of the offline data: they go into its backup and come back with it. */
    private val localAppData = LocalAppData(
        settings = settingsRepository,
        templates = templates,
        choices = insightPreferences,
        notifications = notifications,
        recentSearches = recentSearches,
    )

    /** Writes an encrypted backup of the offline data and of what the app keeps about it ([LocalAppData]). */
    suspend fun backUpLocal(out: OutputStream, password: String, onProgress: (Float) -> Unit): LocalBackup {
        // An unfinished restore: until then the stores hold what belonged to the replaced data.
        finishLocalRestore()
        return localRepository.exportBackup(out, password, localAppData.export(), onProgress)
    }

    /**
     * Replaces the offline data with a backup and switches to the offline mode with a fresh shell. A failure changes
     * nothing, and so does a cancellation until [onReplacing] is called ([LocalFireflyRepository.restore]). [size]: of the
     * file, when it is known.
     */
    suspend fun restoreLocal(
        file: InputStream,
        password: String,
        size: Long?,
        onReplacing: () -> Unit,
    ) = localRepository.whileRestoring {
        localRepository.restore(file, password, size, onReplacing)
        withContext(NonCancellable) {
            // The data is restored whatever happens here; what fails is tried again, see startBackgroundWork.
            runCatching { finishLocalRestore() }
            settingsRepository.enableLocal() // it is already, unless that has failed
        }
    }

    private val localRestoreMutex = Mutex()

    /**
     * After a restore, once the restored ledger is stored: replaces what the app keeps about the offline data with what
     * the backup says, and drops everything else that belonged to the replaced data (its ids mean other objects now):
     * the open screens, opened attachments, notifications in the shade, the search and history caches, the widget's
     * figures. Does nothing when no restore waits for it.
     */
    private suspend fun finishLocalRestore() = withContext(NonCancellable) {
        localRestoreMutex.withLock {
            val documents = localRepository.restoredAppData.value ?: return@withLock
            localRepository.whileRestoring {
                try {
                    // The new screens must not load from them.
                    if (searchCacheLazy.isInitialized()) searchCache.drop()
                    if (historyLazy.isInitialized()) history.drop()
                    // Before anything that can fail: every screen opened over the replaced data goes (see AppRoot), or an
                    // editor would save into another object that has its id now.
                    settingsRepository.localDataReplaced()
                    // Also in the background, where the shell stays until the user returns: an import would go on in there.
                    openShells.endOlderThan(settingsRepository.settings.first().localDataGeneration)
                    notificationSink.cancelAll()
                    withContext(Dispatchers.IO) { MediaFiles.clearCache(appContext) }
                    // The statements imported since the backup are gone with the replaced data: on a mail server that keeps
                    // no marks, their e-mails are offered again.
                    runCatching { mailImport.forgetProcessed() }
                    val gone = localAppData.replace(documents)
                    TemplateShortcuts.disable(appContext, gone)
                    TemplateShortcuts.enable(appContext, templates.templates.first(), AppSettings.LOCAL_SOURCE_KEY)
                    localRepository.restoredAppDataTaken()
                    runCatching { widgets.clearSnapshot() }
                    runCatching { widgets.refresh() }
                } finally {
                    // A fixed time, so that it always ends: the root may stay in the background for hours, or there is none.
                    delay(SCREENS_CLOSE_MILLIS)
                }
            }
        }
    }

    /**
     * Forgets the present data source and what it left on the device. A server is forgotten first: with it the user is
     * signed out, whatever fails after. The offline mode is left last: its data is gone by now, and an app killed in the
     * middle repeats the clean-up at the next start ([startBackgroundWork]), or the templates and limits of the deleted
     * data would come back with the next one.
     */
    private suspend fun leaveDataSource() {
        val sourceKey = runCatching { settingsRepository.settings.first().dataSourceKey }.getOrNull()
        val offline = sourceKey == AppSettings.LOCAL_SOURCE_KEY
        if (!offline) settingsRepository.signOut()
        withContext(NonCancellable) {
            forget(sourceKey)
            if (offline) settingsRepository.signOut()
            runCatching { widgets.redraw() }
            notificationSink.cancelAll()
            // The watch says that the phone is not set up, instead of the old figures.
            runCatching { wearSync.publish() }
        }
    }

    /** Can be repeated. */
    private suspend fun forget(sourceKey: String?) {
        withContext(Dispatchers.IO) { MediaFiles.clearCache(appContext) }
        runCatching { widgets.clearSnapshot() }
        if (searchCacheLazy.isInitialized()) searchCache.drop()
        if (historyLazy.isInitialized()) history.drop()
        if (sourceKey != null) {
            runCatching { notifications.removeSource(sourceKey) }
            runCatching { recentSearches.removeSource(sourceKey) }
            runCatching { insightPreferences.removeSource(sourceKey) }
            runCatching { templates.removeSource(sourceKey) }.getOrNull()
                ?.let { ids -> TemplateShortcuts.disable(appContext, ids) }
        }
        // Last of the stores: what one of them could not forget is unreadable now. Nothing else is sealed with it.
        if (sourceKey == AppSettings.LOCAL_SOURCE_KEY) runCatching { PrivateTexts.shared.forget() }
        // The mailbox belongs to this source's data: its passwords must not stay behind.
        runCatching { mailImport.clear() }
    }

    /**
     * Called once per process (LampyrisApp): creates the notification channels, keeps the schedule in step with the
     * settings (also after signing out or switching to demo) and follows the writes ([ChangeFollower]): the daily
     * reminder, a check of budgets and balances, the widget and the watch.
     */
    fun startBackgroundWork() {
        notificationSink.ensureChannels()
        plusUnlock.start()
        findings.start()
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
            val written = arrayOf(management.changes, attachments.changes, extras.changes)
            ChangeFollower(
                settings = settingsRepository,
                notifications = notifications,
                checkSoon = notificationScheduler::checkSoon,
                refreshOutside = {
                    runCatching { if (widgets.hasWidgets()) widgets.refreshSoon() }
                    wearSync.publishSoon()
                },
            ).follow(
                entries = merge(remoteRepository.changes, demoRepository.userWrites, localRepository.userWrites, *written),
                changes = merge(remoteRepository.changes, demoRepository.changes, localRepository.changes, *written),
            )
        }
        backgroundScope.launch {
            // A restore whose end was interrupted (the app was killed): known as soon as the data is read again.
            combine(localRepository.restoredAppData, settingsRepository.settings) { waiting, app ->
                waiting != null && app.connectionMode == ConnectionMode.LOCAL
            }
                .distinctUntilChanged()
                .catch { /* Unreadable settings: the next start tries again. */ }
                .collect { waiting -> if (waiting) runCatching { finishLocalRestore() } }
        }
        backgroundScope.launch {
            runCatching {
                // The app was killed between deleting the offline data and leaving its mode (deleteLocalData). Starting it
                // and restoring store the data before they switch the mode, and damaged data counts as data.
                val mode = settingsRepository.settings.first().connectionMode
                if (mode == ConnectionMode.LOCAL && !localRepository.hasData()) leaveDataSource()
            }
        }
        startDailyRuns()
        startWidgetUpdates()
        startWearUpdates()
    }

    /**
     * The offline data makes what is due (recurring transactions, automatic limits) before the first read of a day. A
     * screen left open reads nothing by itself and would show yesterday, so this reads when the app comes back to the
     * foreground and when the day, the time or the time zone changes under it. What was made reloads the screens.
     */
    private fun startDailyRuns() {
        fun catchUp() {
            backgroundScope.launch {
                runCatching {
                    if (settingsRepository.settings.first().connectionMode == ConnectionMode.LOCAL) localRepository.catchUp()
                }
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = catchUp()
        })
        val clockChanges = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = catchUp()
        }
        ContextCompat.registerReceiver(appContext, receiver, clockChanges, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /**
     * Keeps the watch in step: the hourly refresh while a watch has the app, new figures when what the watch shows
     * changes (another data source, Hide amounts, the app lock, the sync switch) and when the app goes to the
     * background. Language changes come through [onLanguageChanged], writes through the merge above.
     */
    private fun startWearUpdates() {
        backgroundScope.launch { runCatching { wearSync.scheduleOrCancelPeriodic() } }
        backgroundScope.launch {
            settingsRepository.settings
                .map { WatchLook(it.dataSourceKey, it.watchHidesAmounts, it.wearSync) }
                .distinctUntilChanged()
                .catch { /* Unreadable settings: the watch keeps what it shows. */ }
                .collect(object : FlowCollector<WatchLook> {
                    private var previous: WatchLook? = null

                    override suspend fun emit(value: WatchLook) {
                        val before = previous
                        previous = value
                        if (before == null) return // the watch already shows this
                        if (value.sync != before.sync) runCatching { wearSync.scheduleOrCancelPeriodic() }
                        if (!value.sync) {
                            runCatching { wearSync.clear() }
                            return
                        }
                        // Hidden now: take the amounts off the watch at once, even with the server out of reach.
                        if (value.hidden && !before.hidden) runCatching { wearSync.maskPublished() }
                        wearSync.publishSoon(delaySeconds = 0)
                    }
                })
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                wearSync.publishUnlessFresh()
            }
        })
    }

    /** What the watch's snapshot depends on, besides the figures. */
    private data class WatchLook(val dataSourceKey: String?, val hidden: Boolean, val sync: Boolean)

    /**
     * Keeps the widget in step: its hourly refresh scheduled while one exists, new figures for another data source,
     * a redraw when only the look changes (Hide amounts, app lock, theme, Material You, the AI for "Účtenka"), and
     * fresh figures when the app goes to the background (what the user just saw or saved; not again within minutes).
     */
    private fun startWidgetUpdates() {
        backgroundScope.launch {
            runCatching { if (widgets.hasWidgets()) widgets.schedulePeriodic() }
        }
        backgroundScope.launch {
            val aiReady = ai.settings.map { it.isReady }.catch { emit(false) }
            combine(settingsRepository.settings, aiReady) { app, ready -> WidgetLook(app, ready) }
                .distinctUntilChanged()
                .catch { /* Unreadable settings: the widget keeps what it shows. */ }
                .collect(object : FlowCollector<WidgetLook> {
                    private var previous: WidgetLook? = null

                    override suspend fun emit(value: WidgetLook) {
                        val before = previous
                        previous = value
                        if (before == null) return // the first value is what the widget already shows
                        runCatching {
                            if (before.dataSourceKey != value.dataSourceKey) widgets.refresh() else widgets.redraw()
                        }
                    }
                })
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                backgroundScope.launch { runCatching { widgets.refreshUnlessFresh() } }
            }
        })
    }

    /** What the widget's look depends on, besides its figures. */
    private data class WidgetLook(
        val dataSourceKey: String?,
        val hideAmounts: Boolean,
        val appLock: Boolean,
        val themeMode: ThemeMode,
        val dynamicColor: Boolean,
        val accentColor: AccentColor,
        val aiReady: Boolean,
    ) {
        constructor(app: AppSettings, aiReady: Boolean) : this(
            dataSourceKey = app.dataSourceKey,
            hideAmounts = app.hideAmounts,
            appLock = app.appLock,
            themeMode = app.themeMode,
            dynamicColor = app.dynamicColor,
            accentColor = app.accentColor,
            aiReady = aiReady,
        )
    }

    /** Checks a URL and token before onboarding saves them. */
    val connectionTester: ConnectionTester = RemoteConnectionTester(enableHttpLogging = BuildConfig.DEBUG)
}

/** Provided by MainActivity at the root of the composition. */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("AppContainer not provided")
}
