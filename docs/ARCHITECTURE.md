# Lampyris: architecture and contracts

Native Android client for a self-hosted **Firefly III** server (tested against v6.7.15, API changes up to v6.7.25
reviewed, REST API v1), which also works without a server ("Offline mode" below). This file is the source of truth for everyone writing code in this repository. The verified
API details are in `docs/API_NOTES.md`.

## Stack (fixed; do not change versions)

- Gradle 9.8.1 (wrapper), AGP 9.4.1 with **built-in Kotlin** (no `org.jetbrains.kotlin.android` plugin),
  Kotlin 2.4.21, Compose compiler plugin, kotlinx.serialization plugin. JDK: Android Studio JBR
  (`export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"` in Git Bash).
- compileSdk/targetSdk 37, minSdk 26, Java 17 bytecode.
- Jetpack Compose (BOM 2026.09.00: material3 1.4.0, ui 1.12.x), material-icons-extended, Navigation Compose 2.10.2
  (type-safe routes with `@Serializable`), Lifecycle 2.11 (ViewModel + `collectAsStateWithLifecycle`), DataStore
  Preferences 1.2.1, WorkManager 2.12.0 (background checks for notifications and the widget), Glance 1.2.0 (widget),
  Profile Installer 1.4.1 (Baseline Profile), Core SplashScreen, Biometric 1.4.0,
  Fragment 1.9.1 (`MainActivity` is a `FragmentActivity` because `BiometricPrompt` needs one).
- Google Play Billing Library 9.2.1 (`billing-ktx`): the one-time purchase of Lampyris Plus (`billing/`).
- Networking: Retrofit 3.0.0 + `converter-kotlinx-serialization`, OkHttp 4.12.0 (+ logging-interceptor, debug only,
  **never log the Authorization header**: use `redactHeader("Authorization")`).
- Tests: JUnit 5 (Jupiter) on the JVM (`./gradlew :app:testDebugUnitTest`), kotlinx-coroutines-test, OkHttp
  MockWebServer.
- CI: `.github/workflows/ci.yml` (GitHub Actions, ubuntu-latest, Temurin JDK 25) runs `testDebugUnitTest` and
  `lintDebug` on pushes to `main` and on pull requests. Tests must not depend on the default time zone, locale or
  path separator (the runner is Linux with UTC and English). Gradle caching comes from `actions/setup-java`
  (`cache: gradle`), not from `gradle/actions/setup-gradle`, whose cache is a separately licensed component since v6.
- No Hilt/KSP/Room. The offline mode uses the platform's SQLite directly (`data/local`). Manual DI through `di/AppContainer.kt` and `LocalAppContainer`.
- Charts are **our own Compose Canvas code** in `ui/charts` (no chart library).

Not available, do not use: Accompanist, Coil (no images are loaded), Material Components XML themes.

## Package layout (`app/src/main/java/cz/vymak/lampyris`)

```
LampyrisApp.kt            Application, creates AppContainer
MainActivity.kt            FragmentActivity: splash, edge-to-edge, LocalAppContainer, AppRoot()
di/AppContainer.kt         settingsRepository, repository (FireflyRepository), connectionTester (checks URL +
                           token BEFORE saving: onboarding calls connectionTester.test(), then
                           settingsRepository.saveCredentials(), which switches the app to SERVER mode)
domain/                    pure Kotlin: models (domain/model/Models.kt), FireflyRepository, SettingsRepository,
                           FireflyException. No Android imports except none. Shared contract: do not change
                           signatures without updating every caller.
data/api/                  Retrofit FireflyApi, DTOs (data/api/dto), Json config, tolerant serializers,
                           ApiClientFactory (OkHttp + Retrofit per Credentials), error mapping to FireflyException
data/repository/           RemoteFireflyRepository (FireflyRepository over the API), mappers DTO -> domain,
                           RoutingFireflyRepository (SERVER -> remote, DEMO -> demo, LOCAL -> local, NONE -> NotConfigured)
data/settings/             DataStoreSettingsRepository, TokenCipher (Android Keystore AES/GCM)
data/demo/                 DemoLedger: the in-memory "server" (validation, balances, charts), shared by the demo and the
                           offline mode through LedgerFireflyRepository; DemoFireflyRepository: realistic sample data
                           in the UI language, in memory, writable
data/local/                the offline mode without a server: LocalFireflyRepository on the same ledger, stored encrypted
                           (LocalStore, SqliteLocalStore, RecordCipher), BackupFile; see "Offline mode"
ui/theme/                  LampyrisTheme, colors, typography, shapes, financeColors
ui/format/                 money / date / period formatting in the style of the UI language
i18n/                      UiLanguage, AppTexts (language + texts for code without a Context), AppLanguage (choice:
                           LocaleManager on Android 13+, own prefs + attachBaseContext on 8–12)
ui/common/                 LoadState, Period, small helpers
ui/components/             shared composables (MoneyText, cards, states, list items, pickers, ...)
ui/charts/                 LineChart, BarChart, DonutChart, Sparkline, progress indicators, RiverFlowChart (+ its pure
                           RiverFlowLayout)
ui/navigation/             Routes.kt (exists), AppNavHost
ui/AppRoot.kt              theme + onboarding/app-lock gate + shell with bottom bar / navigation rail
ui/lock/                   biometric app lock
ui/onboarding/  ui/dashboard/  ui/accounts/  ui/transactions/  ui/editor/  ui/budgets/  ui/categories/
ui/piggybanks/  ui/subscriptions/  ui/more/  ui/settings/
ui/tags/  ui/groups/  ui/rules/  ui/recurrences/   (phase 2: management)
ui/insights/  ui/cashflow/                         (statistics; the cash flow river)
ui/shell/QuickActions.kt   launcher shortcuts (QuickAction), LaunchRequest, SharedInput, LaunchIntents; AppShortcuts publishes them
widget/                    home screen widget (Glance): WidgetModel (pure), WidgetUpdater + worker, LampyrisWidget
tile/                      Quick Settings tile "Nový výdaj"
files/SharedContent.kt     content shared to Lampyris (ACTION_SEND), copied into the cache
payments/                  payments from bank and wallet notifications: parser and offer (pure), PaymentCapture, listener
domain/notifications/      NotificationPrefs, SourceNotificationState, NotificationSettingsRepository
data/notifications/        DataStoreNotificationSettings (own DataStore "notifications", one JSON document)
billing/                   PlusUnlock: the one-time Google Play purchase of Lampyris Plus (PlayPlusUnlock over PlayBilling;
                           DebugPlusUnlock in debug builds; pure rules in PlusUnlockRules, the stored flag in
                           PlusUnlockStore, what is open now in PlusAccess)
ui/plus/                   the Plus screen, the page about the AI key, the offer card, the badge and the label
notifications/             channels and sink, NotificationRules + NotificationCheck (pure, tested), the periodic
                           NotificationCheckWorker, the daily reminder (alarm + ReminderReceiver), NotificationScheduler
```

## Conventions

- **Language**: the UI is English and Czech, in string resources. `res/values` is English (the default, used for every
  phone language other than Czech), `res/values-cs` is Czech; `resources.properties` and `generateLocaleConfig` declare
  them to Android. Each feature owns its own file `strings_<feature>.xml` in both directories and prefixes its names
  (`dashboard_`, `accounts_`, `tx_`, `editor_`, `budgets_`, `categories_`, `piggy_`, `subs_`, `more_`, `settings_`,
  `onboarding_`, `lock_`, `about_`, `shell_`). Shared texts live in `strings_common.xml` with prefix `common_`; messages
  of the data layer in `strings_data.xml` (`data_`), of the demo repositories in `strings_demo.xml` (`demo_`) and of
  the AI code in `strings_ai_messages.xml` (`aimsg_`). Every text exists in both languages with the same placeholders
  (`TranslationsTest`); `translatable="false"` texts live in `values` only. Counts use `<plurals>` (English `one`,
  `other`; Czech `one`, `few`, `many`, `other`) and `pluralStringResource`. Apostrophes must be escaped (`\'`). Code,
  identifiers and comments are English.
- **UI language**: the phone's language unless the user picks one (Settings, onboarding chip, Android 13+ system
  settings of the app); see `i18n/AppLanguage`. Code without a Context (repositories, formatters, demo data, AI
  prompts) reads the language and texts from `AppTexts` (`AppTexts.string(R.string.x)`). JVM tests get the Czech texts
  of `values-cs` automatically (`CzechTextsExtension`) and switch with `XmlTexts.withLanguage(UiLanguage.EN) { ... }`.
  A language switch recreates the Activity; `AppContainer.onLanguageChanged()` reseeds the demo data and makes every
  screen reload, so no ViewModel keeps texts built in the old language.
- **Screens**: each screen is `@Composable fun XScreen(...)` with the exact signature listed below, a
  `XViewModel` in the same package and a `XUiState`. ViewModels get dependencies through the constructor and are
  created in the screen with `val container = LocalAppContainer.current` and
  `viewModel(key = <id if any>) { XViewModel(container.repository, ...) }` (lifecycle-viewmodel-compose
  `viewModel(initializer = ...)`). Expose `StateFlow`, collect with `collectAsStateWithLifecycle()`.
- ViewModels reload when `repository.changes` emits, but only while their screen is visible: create
  `internal val changeGate = ChangeGate(viewModelScope, repository.changes) { load(SILENT) }` (ui/common) and call
  `ReloadOnChangesWhileVisible(viewModel.changeGate)` in the screen. A change while the screen is hidden (other tab,
  below an editor or detail, app in background or locked) marks it stale; it reloads once when shown again.
  A screen that counts with the current day gives the gate its `today` and, when it keeps figures or shows the current
  month by default, `onNewDay`: on another day it drops what is kept and goes on to the new month, unless the user has picked
  the period (or a limit is being typed for it). In the budgets going back to the current month is no choice. Create the gate
  before the first load, whose failure tells it `onFailed()`: yesterday's data stay and load again when the screen is shown
  the next time.
- Errors: catch `FireflyException` (and `CancellationException` must be rethrown), show them with
  `ErrorState`/snackbar and the localized text from `errorMessage(throwable)` (ui/components).
- Money: `BigDecimal` everywhere; format only through `ui/format` (`formatMoney`). Never use Double for amounts
  except to feed chart geometry.
- Amount input: user-typed amounts that may hold a calculation go through `evaluateAmount` (`ui/format/AmountExpression.kt`;
  a plain number gives exactly `parseAmount`; one beside × or ÷ may be a rate or a weight with more decimals), the field text through `amountInputFilter`. Fields with the calculator
  (transaction editor amount, split and foreign amount, recurrence amount, piggy bank sheet, budget limit dialog) show
  `amountExpressionPreview` under the field; the editors also show `AmountOperatorKeys` (`ui/components/AmountCalculator.kt`)
  while focused, with `AmountFieldState` keeping the caret of a ViewModel-held String. An unfinished calculation is
  never an eager error. Other amount fields (account balances, subscription min/max, thresholds) take plain numbers.
- Dates: `java.time`. Transaction dates from the API are `OffsetDateTime`; periods are `LocalDate` (inclusive).
- Lists: `LazyColumn` with stable `key`s; pull-to-refresh with Material 3 `PullToRefreshBox`.
- Each top-level screen (Dashboard, Transactions, Accounts, Budgets, More) has its own `Scaffold` with a
  `TopAppBar` (and FAB where listed). The shell places them inside its own Scaffold with the bottom bar and passes
  the consumed insets; screens must not add bottom navigation themselves.
- Detail screens have a back arrow (`Icons.AutoMirrored.Rounded.ArrowBack`, like the rest of the Rounded icon set) calling
  `onBack`. While a detail screen deletes by itself, back is blocked (`BackHandler(enabled = deleting)`), as in editors.
- Previews are welcome but must not need a repository (preview the stateless content composable).
- Accessibility: content descriptions on icon buttons, touch targets >= 48dp, amounts never colour-only (sign or
  icon as well).

## Screen contracts (exact signatures; package `cz.vymak.lampyris.ui.<feature>`)

```kotlin
// ui/onboarding
@Composable fun OnboardingScreen(onConnected: () -> Unit)
// ui/dashboard
@Composable fun DashboardScreen(
    onOpenAccount: (accountId: String) -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onAddTransaction: () -> Unit,
    onOpenBudget: (budgetId: String) -> Unit,
    onOpenCategory: (categoryId: String) -> Unit,
    onOpenCategories: () -> Unit, // "Vše" next to "Výdaje podle kategorií"
    onOpenAllAccounts: () -> Unit,
    onOpenAllTransactions: () -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenInsights: () -> Unit,
    onOpenChat: () -> Unit,      // sparkle in the top bar, shown only while the AI is set up
    onOpenCashFlow: () -> Unit,  // "Detail" on the "Příjmy a výdaje" card
)
// ui/accounts
@Composable fun AccountsScreen(onOpenAccount: (accountId: String) -> Unit)
@Composable fun AccountDetailScreen(
    accountId: String,
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onAddTransaction: (accountId: String) -> Unit,
)
// ui/transactions
@Composable fun TransactionsScreen(onOpenTransaction: (transactionId: String) -> Unit, onAddTransaction: () -> Unit,
    initialQuery: String? = null) // the quick search's "Show all results" (TransactionsRoute(query))
@Composable fun TransactionDetailScreen(
    transactionId: String,
    onBack: () -> Unit,
    onEdit: (transactionId: String) -> Unit,
    onDuplicate: (transactionId: String) -> Unit,
    onOpenAccount: (accountId: String) -> Unit,     // From/To rows: asset, liability, expense and revenue accounts
    onOpenCategory: (categoryId: String) -> Unit,   // the Category row of a split
    onOpenBudget: (budgetId: String) -> Unit,       // the Budget row of a split
    onDeleted: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
)
// ui/editor
@Composable fun TransactionEditorScreen(
    transactionId: String?,      // null = new
    initialType: String?,        // TransactionType name for a new one, e.g. "DEPOSIT"; null = WITHDRAWAL
    initialAccountId: String?,   // preselected own account; a payee, a payer or a debt I owe: the counterparty
    duplicateOf: String?,        // copy this transaction into a new one
    onClose: () -> Unit,
    onSaved: (transactionId: String) -> Unit,
    autoStart: String? = null,   // EditorAutoStart name (launcher shortcut): RECEIPT_CAMERA or VOICE
    shared: SharedInput? = null, // content shared from another app (ui/shell)
    prefill: TransactionPrefill? = null, // a payment read from a notification (ui/shell)
)
// ui/budgets
@Composable fun BudgetsScreen(onOpenBudget: (budgetId: String) -> Unit)
@Composable fun BudgetDetailScreen(budgetId: String, onBack: () -> Unit, onOpenTransaction: (transactionId: String) -> Unit)
// (both details take `initialPeriod: Period? = null`, see "Cash flow")
// ui/categories
@Composable fun CategoriesScreen(onBack: () -> Unit, onOpenCategory: (categoryId: String) -> Unit,
    onOpenWithoutCategory: (direction: CategoryDirection, period: Period) -> Unit)   // the row "Bez kategorie": search
@Composable fun CategoryDetailScreen(categoryId: String, onBack: () -> Unit, onOpenTransaction: (transactionId: String) -> Unit)
// ui/piggybanks
@Composable fun PiggyBanksScreen(onBack: () -> Unit)
// ui/subscriptions
@Composable fun SubscriptionsScreen(onBack: () -> Unit, onOpenTransaction: (transactionId: String) -> Unit)
// ui/more
@Composable fun MoreScreen(
    onOpenCategories: () -> Unit,
    onOpenTags: () -> Unit,
    onOpenObjectGroups: () -> Unit,
    onOpenPiggyBanks: () -> Unit,
    onOpenSubscriptions: () -> Unit,     // "Pravidelné platby" (Firefly III subscriptions, formerly bills)
    onOpenRecurrences: () -> Unit,       // "Opakované transakce"
    onOpenRules: () -> Unit,             // "Pravidla"
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
)
// ui/settings
@Composable fun SettingsScreen(
    onBack: () -> Unit,
    onSignedOut: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenPayments: () -> Unit,   // Settings → Platby z oznámení
    openAtAi: Boolean = false,    // SettingsRoute(atAi = true): starts at the AI section (from the AI offer)
)
@Composable fun NotificationSettingsScreen(onBack: () -> Unit)   // NotificationSettingsRoute
@Composable fun PaymentCaptureScreen(onBack: () -> Unit)        // PaymentCaptureRoute
@Composable fun AboutScreen(onBack: () -> Unit)
```

Routes are in `ui/navigation/Routes.kt`. Top-level: Dashboard, Transactions, Accounts, Budgets, More (bottom bar on
phones, navigation rail when the window is wide). The shell shows the bottom bar only on top-level destinations.

## Data rules (summary; details in docs/API_NOTES.md)

- Auth: `Authorization: Bearer <Personal Access Token>`, `Accept: application/json` on every request,
  `Content-Type: application/json` on every non-GET request (also DELETE, else 415). Redirects are not followed:
  a 3xx or an HTML page becomes `FireflyException.NotFireflyApi` (wrong URL or an SSO proxy such as Authelia in
  front of /api). Base URL entered by the user is normalized to `<scheme>://<host>[:port][/path]` and the client
  appends `/api/v1/`.
- Transaction list pagination counts splits: a page can hold fewer groups, and the splits of one split group can be
  spread over several (even non-adjacent) pages, each copy holding only some splits. This applies to every paged
  list (transactions, account, budget, category and search results). ViewModels that append pages **must merge
  groups by group id and journal id** with `existing.mergePage(page.items)` (`domain/model/TransactionPaging.kt`);
  keeping the first copy of a group id (`putIfAbsent`, `distinctBy { it.id }`) keeps a partial group with a wrong
  total. Detail screens always load the full group with `repository.transaction(id)`.
- `GET /transactions` always gets a `type` (`default` for all) and `start` + `end` as a strict pair: v6.7.25 lists nothing
  without a type and answers 422 to a single day. `RemoteFireflyRepository.transactions` takes care of both.
- JSON: `Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; explicitNulls = false }`.
  Amounts are strings; ids are strings but some nested `currency_id` are numbers; PHP serializes empty maps as `[]`
  (e.g. chart `entries`, `pc_entries`), so map-like fields must accept both `{}` and `[]`.
- `pc_*` fields are amounts converted to the primary currency; they are often null. Prefer the plain field and the
  item's own currency.
- Writes emit on `FireflyRepository.changes`, also when their answer was lost (the change may have been made).

## Security

- Token: encrypted at rest with an Android Keystore AES-256/GCM key (alias `lampyris_token`), stored in DataStore as
  Base64 IV + ciphertext. Never logged, never shown after entry. `android:allowBackup="false"`.
- Cleartext HTTP is allowed (LAN servers) but the UI warns when the URL is `http://` and the host is not a private
  address. User CAs are trusted (self-signed home servers), except for `googleapis.com` (Gemini key and receipt
  photos): system CAs only, HTTPS only (res/xml/network_security_config.xml).
- Optional app lock: `BiometricPrompt` with `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` (on API < 30 use
  `BIOMETRIC_WEAK or DEVICE_CREDENTIAL`); asks on cold start and after `AppSettings.appLockDelay` in the background
  (at once, 1 minute by default, or 5 minutes; a longer delay needs the device's verification). A screen the app
  opens and waits for (camera, file picker, dictation) is no absence for up to 5 minutes: `MainActivity` tells
  `AppLockController.awaitResult()` from `startActivityForResult`, so "at once" does not lock in the middle of a receipt.
  While locked the shell is not composed at all (`AppLockGate` keeps its saveable state and the ViewModels survive),
  so no dialog, sheet, menu or focusable view of the app can sit above or behind the lock screen.
  Turning the lock off asks for the same verification first (`ui/lock/rememberDeviceConfirmation`; without a screen
  lock on the device it stays removable). With the lock on the Recents screen shows no screenshot of the app
  (`AppRoot.HideFromRecents`): `setRecentsScreenshotEnabled(false)` on Android 13+, `FLAG_SECURE` on Android 8–12,
  which there also blocks screenshots and screen recording (the settings caption says so).
- Signing out (`AppContainer.signOut`, also "leave the demo") forgets the server and the token and then removes what
  that data source left on the device: everything in `cache/camera`, `cache/receipts` and `cache/attachments`
  (`MediaFiles.clearCache`: downloaded attachments, receipt photos, CSV exports; the download cache has no data source
  in its file names), the widget's figures (`WidgetUpdater.clearSnapshot`, also when the last widget is removed), the
  notification thresholds and shown keys stored under the source (`NotificationSettingsRepository.removeSource`; the
  key is the server URL) and the app's notifications in the shade (`AndroidNotificationSink.cancelAll`). The AI setup
  and the app's own preferences stay.
- What the server sends is bounded: an attachment download at 100 MiB and the CSV export at 200 MiB
  (`SizeLimitedInputStream`, a `FireflyException.Server`; the partial file is removed), one CSV record of the one-day
  export at about 1 M characters (`CsvRecordReader`), an answer of the connection test at 1 MiB. An attachment is not
  handed to another app when its type or file name says app package, web page or script
  (`MediaFiles.isViewableAttachment`, a deny list: both come from the server).

## Offline mode (`ConnectionMode.LOCAL`, "Start on this phone")

The user's own data kept only in the phone. `LocalFireflyRepository` holds the whole `DemoLedger` in memory while the app
runs and stores every write before reporting it as done.

- **Storage:** `SqliteLocalStore`, one row per object (`records(kind, id, data)`), each encrypted with AES-256/GCM by a
  random data key; kind and id are authenticated with it. The data key lies in the same database, wrapped by a Keystore
  key (alias `lampyris_local_data`). The stored shapes are in `LedgerRecords.kt`, apart from the ledger's classes; raise
  `LOCAL_SCHEMA` when older versions could not read them. A new kind of object must be added there, `commit` refuses what
  has no stored shape.
- **Writes:** after a write `StoredState` compares the ledger with what is stored and one transaction saves the difference.
  When it fails, the write throws `FireflyException.LocalData(NOT_SAVED)` and the ledger is read again.
- **Never lose data silently:** unreadable data gives `LocalData(UNREADABLE)` and is neither deleted nor replaced (the
  database has its own error handler, because Android's default one deletes a damaged file). `AppContainer.signOut` refuses
  this mode; only `deleteLocalData`, after a confirmation in Settings, ends it. "Start on this phone" goes on with data
  that is still there. A backup can be restored over a damaged file too: when nothing can be written into it,
  `SqliteLocalStore` writes a second file and renames it over the damaged one, so there is a file with data at every moment.
- **Attachments** (`LocalAttachmentRepository`, `LocalFiles`, `SealedStreams`): one encrypted file each in
  `filesDir/local_attachments`, under a random name and with a key of its own that lies only in the attachment's record.
  Written before the record, deleted after it; what a crash leaves is swept after the next successful opening. The
  readable copies in `cache/attachments` are not kept after an upload and go at every start of the app
  (`MediaFiles.clearOpenedAttachments`).
- **Backup** (`BackupFile`, version 2; version 1 is still read): a stream of AES-256/GCM chunks with a key from the
  password (PBKDF2-HMAC-SHA256, 600 000 iterations), inside a ZIP with the records, the app part and the attachments. When
  the first chunk opens, the password is right, so anything later is `DAMAGED` and the password is not asked again.
  `writeBackup` (`ui/local/BackupDocument.kt`) reads the written file back like a restore would before it counts; a
  failed one is deleted, unless there was a file before, also when the records do not fit into the memory. The time of the
  last one and the number of writes since are stored with the data (`backupStatus`).
- **App part** (`LocalAppData`): templates, choices of the statistics, low balance limits, default account and planned
  income live in the app's own stores, but their ids mean something only with this ledger (ids start at 1 in each). They
  go into the backup and a restore always replaces them, also with nothing (version 1). They are stored in the same
  transaction as the restored ledger and wait there (`restoredAppData`) until `AppContainer.finishLocalRestore` has taken
  them over, so a killed app finishes it at the next start. Shown notifications, recent searches and opened attachments
  are dropped.
- **While a backup is being restored** (`LocalFireflyRepository.whileRestoring`, from the opening of the file until
  `finishLocalRestore` ends) `commit` refuses every change with `LocalData(RESTORING)`: it would be reported as saved and
  then replaced. A run of many (bulk edit, statement import, receipts) ends at the first refusal (`refusedByRestore`).
  Reading goes on. Templates, limits and the other app data can still be entered and are replaced. After the replacement the
  old ids mean other objects, so every open screen goes: `finishLocalRestore` raises `AppSettings.localDataGeneration` first
  of all, it is a part of `RootGate.Connected` and of its stable key, and the shell starts anew, also when a saved state
  comes back after a process death. The root does that with its next frame, and in the background there is none, so
  `OpenShells.endOlderThan` clears the ViewModels of the older generation at once on the main thread, in every activity (a
  share opens a second one in the task of the other app). The refusal ends a fixed second after that; without any activity,
  also when the end of a restore is repeated at the start of the app, there is just nothing to clear. `RestoredNotice` at
  the root says that the backup is restored.
- **Cancelling a restore:** the file may lie on a slow or dead cloud drive, so everything before the replacement can be
  cancelled (`LocalDataWork.cancel`). Calls into the other app cannot be interrupted, so they run in `abandonable`: the
  restore ends without waiting for them, the changes are accepted again, and only what comes after that call may change
  something. `RunningWork.finishing` decides once between the cancellation and the replacement. An abandoned read closes its
  file and removes what it has written since; `LocalFiles` keeps the files of every restore apart, because the next one may
  write the same names.
- **Texts beside the database** (`PrivateTexts`, `data/settings`): the documents of these small stores (templates, choices,
  limits, recent searches, the widget's figures) and the planned income are sealed with a Keystore key of their own
  (alias `lampyris_local_texts`) whenever they hold something about the offline data. The key is made and replaced only
  under one lock and only when it is surely broken (`TextCipher.isKeyBroken`); while the Keystore does not answer, a write
  fails with an IOException instead of replacing what cannot be read. From Android 12 on a failed lookup of the key is told
  from a missing key (`TokenCipher.strictLookup`, only for this key). Without offline data they stay plain, so
  nothing changes with a server. What an older version stored in plain is sealed when the store is first read.
- **One action at a time** (`LocalDataWork`, in `AppContainer`): starting, backup, restore and deletion run apart from the
  screens. Leaving Settings stops nothing, another screen shows the same progress, and a result nobody has seen waits.
- **Currencies:** `LocalCurrencies`; there are no exchange rates (`LedgerCurrencies.converts` is false), so amounts in other
  currencies are returned on their own and never added up, and no figure takes a foreign amount instead. The main currency
  is chosen at the start and fixed; so is the currency of an account with transactions or recurring transactions. The list
  and the decimals are the app's own (they must not depend on the phone's Android version), offered are the current
  currencies with at most two decimals. A foreign amount may also be in one with three (dinars) or in a former one; stored
  data with any three-letter code can be read. Payees, payers and the cash account are always in the main currency and are
  created only by `DemoLedger.counterparty`. The cash account keeps the name it was created with, "(hotovost)" or "(cash)"
  (a server's is "Cash account"); whatever must not take cash for a shop asks `isCashAccountName` (`domain/matching`).
- **Opening balances** (`LedgerOpeningBalances.kt`) are transactions of the type `OPENING_BALANCE` against a hidden account
  of the type `INITIAL_BALANCE`, like on the server, and nothing else holds a dated opening balance. Only the seeded demo
  accounts have an amount without a transaction (`DemoAccount.openingBalance`, before all history).
- **Daily run:** `openLedger()` is the only door to the data for screens, workers, the widget and the watch. Before the
  first read after opening and of every new day it calls `migrate()` (after opening only) and `runDaily(today, zone)`
  (`LedgerSchedule.kt`), which does what the server's nightly job does for the days since `DemoLedger.scheduledThrough`:
  first the due transactions of the recurrences, then the limits of the automatic budgets, which depend on them. All of
  it is stored in one transaction together with that day, so a killed app repeats everything or nothing. A failure in
  there never blocks reading: the stored state is read again as it was and the next attempt comes after ten minutes.
  Backup, restore and deletion use `open()` and do not go through it. A screen left open over midnight reads nothing by
  itself, so `AppContainer.startDailyRuns` reads when the app returns to the foreground and when the day, the time or the
  time zone changes.
- **Recurring transactions** (`DemoRecurrenceTrigger.kt`; the demo has only "Create now"): `createDueTransactions` makes one
  transaction per occurrence, dated on it at midnight, with the conditions of the server's cron job. It counts from
  `scheduledThrough` and never from the latest date of a recurrence, or a resumed pause would bring months of payments at
  once; before a recurrence changes, `settleRecurrences` does what a failed run still owes. The occurrence of every group
  is stored (`DemoLedger.triggeredOccurrences`), so none comes twice, also after its transaction was moved or a backup
  restored. Whatever makes such a transaction goes through `storeOccurrence`, which also runs the rules on it. The dates
  come from `scheduleDates` (`domain/recurrence`), the only schedule of the app: the editor's preview, the outlook and
  "Create now" show the same ones. With a server it repeats the server's month overflow (every 5th from 31 August begins
  in October); the ledger goes by the calendar, also in the demo, and says so by `Recurrence.byCalendar` (the editor reads
  `LocalOwnLedger`). `Recurrence.createdOccurrences` has the occurrences that are done: one made early is neither listed as
  coming nor subtracted again by the outlook. A refused occurrence is skipped alone.
- **Rules** (also in the demo): `LedgerRuleRuns.kt` runs them by themselves on every transaction `createTransaction` and
  `updateTransaction` save with `applyRules` (typed in, imported, from a receipt) and on those of recurrences; bulk edits,
  corrections of a reconciliation and what a rule changes start none. The order is the server's: split by split, group by
  group, and `stop_processing` ends its own group. The transaction and all its rules did are one write. A rule may delete
  the transaction again: the write stays and the call throws `LocalData(DELETED_BY_RULE)`. A save must never read
  `DemoLedger.index` (an import saves hundreds of transactions; `indexBuilds` in `LocalRulesTest` watches it), a run by
  hand over a period reads it once. Conditions are in `LedgerRuleConditions.kt` (dates in `RuleDates.kt`): one that asks
  about something a transaction does not have, or whose value cannot be read, matches neither plain nor negated. Actions
  are in `LedgerRuleActions.kt`: own accounts get only amounts in their own currency (`isSound`), so where the server
  would book the same number in another currency nothing happens. `DemoLedger.piggyEvents` remembers which transaction has
  already changed which piggy bank. Subscriptions are paid through the rule their editor offers (`link_to_bill`) or, offline,
  by hand in the transaction editor (`EditorUiState.linksSubscriptions`; with a server its web interface does that), so
  when the amounts of a subscription change, the ledger changes those of the rule too, unless the user has edited them
  (`renewRuleAmounts`); a server does not. Renames change the rules as on the server (accounts, categories, budgets,
  subscriptions, piggy banks, but not tags).
- **Budgets** (`LedgerAutoLimits.kt`, also in the demo): every limit is stored. That of an automatic budget is made once,
  when its period begins (`createDueLimits`, in `runDaily` after the transactions of the recurrences), and nothing later
  changes it; `DemoBudget.autoFrom` is the first period not settled yet. A coming month has no limit unless the user
  entered one, which is what the budget planning expects. The server adds the leftover of a limit in another currency,
  the ledger does not.
- **A wrong clock:** while the phone shows a day more than two before `scheduledThrough` (`clockIsBehind`), either the
  clock is wrong now (a phone that lost its time) or it was ahead before. The ledger cannot tell, not even from what the
  user writes meanwhile, so `runDaily` does nothing and nothing is ever taken back by itself. When the date gets right, the
  runs go on where they were. Until then `LocalFireflyRepository.dateDoubt` makes the app ask (`DateQuestion`, a dialog over
  the shell; put off, it stays in the header of More). Only the answer "the date is right" (`confirmToday`, `goBackTo`)
  removes the recurring transactions and automatic limits made for later days, except what somebody has touched and what a
  rule has counted into a piggy bank. Until then recurrences and automatic amounts cannot be changed
  (`requireCertainDate`, `LocalData(DATE_IN_DOUBT)`): what the runs have made for the days in between stays right only while
  they stay as they are. That nobody typed
  such a transaction is stored with it (`RECURRENCE_ORIGIN`), also after its recurrence was deleted. One or two days less
  are a journey to the west: nothing is done twice and nobody is asked.
- **Older data:** `DemoLedger.migrate()` (`LedgerSchedule.kt`) brings data of the first offline version to these shapes once
  after opening; it is stored at once and does not count as a write to back up.
- **Search** (`DemoSearch.kt`, also in the demo): it only reads the query. The operators and aliases are those of the
  server and are evaluated by the conditions of the rules (`DemoLedger.conditionOf`), so a new condition is a new operator.
  Plain words are also looked for in the names, notes and tags, not only in the description as on the server.
  Of a split transaction the search and every list (account, category, budget, tag, period) have only the splits that fit
  (`DemoLedger.listed`), as on the server, so a list adds up to the figure it was opened from; the detail and the editor
  read the whole transaction by its id. The AI chat looks for plain words only in descriptions (`DemoSearch.inDescriptions`),
  or it could find out what is in the notes, which are never sent.
- **Times:** `DemoLedger.groupTimes` has when every split was entered and last changed (rules `created_at_*`, `updated_at_*`,
  CSV export), stored as records of their own. Whatever writes a transaction calls `stamp` (`createGroup`, `updateGroup`
  and `replaceGroup` do), whatever deletes one goes through `removeGroups`. Unknown times match no condition.
- **Functions:** the same as with a server; the screens hide nothing. The few places where a limit or an advice comes from
  the server itself (its API cannot remove a saved end date of a subscription) read `LocalOfflineData` (`ui/common`),
  which is true only in this mode. So does the transaction editor for the only field it has just here: the subscription of
  a withdrawal. A recurrence's switch "Apply rules", which the server ignores, is honoured here
  (`Recurrence.triggerConfirmText`). Leaving the mode deletes the only copy of the data, so the quick search offers neither
  "Start with your own data" nor "Sign out" (`searchActions`).
- **Texts:** a text is either true in every mode, without naming a server, or it has a `local_` one beside it and the
  screen chooses. `OfflineTextsTest` knows every text that speaks of a server, Firefly III or its API and why nobody
  reads it offline; a new one fails the test until it is reworded or explained there.
- **Outside the screens:** `ConnectionMode.checksInBackground` (server and offline) and `needsNetwork` (server only) decide
  about the check of notifications and the refresh of the widget: nothing offline waits for a network. The first read
  makes what is due by itself, so no worker is needed for that. Those changes emit on `changes` only; the reminder's
  "Skip after today's entry" follows `userWrites` (`notifications/ChangeFollower`).

## Phase 2: management (create / edit / delete)

Data: `domain/ManagementRepository.kt` + `domain/model/ManagementModels.kt` (read their KDoc), available as
`LocalAppContainer.current.management`. Server rules: `docs/API_MANAGEMENT_NOTES.md` (reviewer corrections at the
end override). Remote: `data/repository/RemoteManagementRepository(settings, enableHttpLogging)` with its own Retrofit
interface `data/api/ManagementApi.kt`; demo: `data/demo/DemoManagementRepository(demo: DemoFireflyRepository)` sharing
the demo ledger. Every write emits on `management.changes`, which is merged into `repository.changes`.

Rules for every editor: a full-screen editor with Close (X) + Save in the top bar, local validation before sending,
mapping of `FireflyException.Validation.fieldErrors` keys to fields, confirm on discarding changes, destructive
actions (delete, apply rule) behind a `ConfirmDialog(destructive = true)` that says exactly what is lost.

Screen contracts (new or CHANGED signatures; the shell wires them in `AppNavHost`):

```kotlin
// ui/accounts (CHANGED: AccountsScreen and AccountDetailScreen get new callbacks)
@Composable fun AccountsScreen(onOpenAccount: (accountId: String) -> Unit, onAddAccount: (type: String) -> Unit)
@Composable fun AccountDetailScreen(accountId: String, onBack: () -> Unit, onOpenTransaction: (String) -> Unit,
    onAddTransaction: (accountId: String) -> Unit, onEdit: (accountId: String) -> Unit)
@Composable fun AccountEditorScreen(accountId: String?, initialType: String?, allowedTypes: List<AccountType>? = null, onClose: () -> Unit,
    onSaved: (accountId: String) -> Unit, onDeleted: () -> Unit)
// ui/categories (signatures unchanged; create/edit/delete via dialogs inside the screens, delete -> onBack)
// ui/tags
@Composable fun TagsScreen(onBack: () -> Unit, onOpenTag: (tagId: String) -> Unit)
@Composable fun TagDetailScreen(tagId: String, onBack: () -> Unit, onOpenTransaction: (String) -> Unit)
// ui/groups
@Composable fun ObjectGroupsScreen(onBack: () -> Unit, onOpenGroup: (groupId: String) -> Unit)
@Composable fun ObjectGroupDetailScreen(groupId: String, onBack: () -> Unit, onOpenAccount: (String) -> Unit,
    onOpenCategory: (String) -> Unit)
/** Shared field for every editor that can put an object into a group: text with suggestions of existing groups. */
@Composable fun ObjectGroupField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true)
// ui/budgets (CHANGED: BudgetsScreen and BudgetDetailScreen get new callbacks)
@Composable fun BudgetsScreen(onOpenBudget: (budgetId: String) -> Unit, onAddBudget: () -> Unit)
@Composable fun BudgetDetailScreen(budgetId: String, onBack: () -> Unit, onOpenTransaction: (String) -> Unit,
    onEdit: (budgetId: String) -> Unit)
@Composable fun BudgetEditorScreen(budgetId: String?, onClose: () -> Unit, onSaved: (budgetId: String) -> Unit,
    onDeleted: () -> Unit)
/** Dialog to set the budget amount of one period (create/update/delete limit); used by budgets AND the dashboard. */
@Composable fun BudgetLimitDialog(budget: Budget, start: LocalDate, end: LocalDate, onDismiss: () -> Unit,
    onSaved: () -> Unit)
// ui/subscriptions (CHANGED)
@Composable fun SubscriptionsScreen(onBack: () -> Unit, onOpenTransaction: (String) -> Unit,
    onAddSubscription: () -> Unit, onEditSubscription: (subscriptionId: String) -> Unit)
@Composable fun SubscriptionEditorScreen(subscriptionId: String?, onClose: () -> Unit,
    onSaved: (subscriptionId: String) -> Unit, onDeleted: () -> Unit)
// ui/piggybanks (CHANGED)
@Composable fun PiggyBanksScreen(onBack: () -> Unit, onAddPiggyBank: () -> Unit,
    onEditPiggyBank: (piggyBankId: String) -> Unit)
@Composable fun PiggyBankEditorScreen(piggyBankId: String?, onClose: () -> Unit,
    onSaved: (piggyBankId: String) -> Unit, onDeleted: () -> Unit, newAccount: NewAccount = NewAccount())
// ui/rules
@Composable fun RulesScreen(onBack: () -> Unit, onOpenRule: (ruleId: String) -> Unit,
    onAddRule: (groupId: String?) -> Unit, onTestGroup: (groupId: String) -> Unit)
@Composable fun RuleEditorScreen(ruleId: String?, initialGroupId: String?, onClose: () -> Unit,
    onSaved: (ruleId: String) -> Unit, onDeleted: () -> Unit, onTest: (ruleId: String) -> Unit)
@Composable fun RuleTestScreen(ruleId: String?, groupId: String?, onBack: () -> Unit,
    onOpenTransaction: (String) -> Unit)
// ui/recurrences
@Composable fun RecurrencesScreen(onBack: () -> Unit, onOpenRecurrence: (recurrenceId: String) -> Unit,
    onAddRecurrence: () -> Unit)
@Composable fun RecurrenceDetailScreen(recurrenceId: String, onBack: () -> Unit, onEdit: (recurrenceId: String) -> Unit,
    onOpenTransaction: (String) -> Unit, onDeleted: () -> Unit)
@Composable fun RecurrenceEditorScreen(recurrenceId: String?, onClose: () -> Unit,
    onSaved: (recurrenceId: String) -> Unit, onDeleted: () -> Unit,
    newType: TransactionType = TransactionType.WITHDRAWAL, newAccount: NewAccount = NewAccount())
```

Routes for all of them are in `ui/navigation/Routes.kt` (AccountEditorRoute, TagsRoute, TagDetailRoute,
ObjectGroupsRoute, ObjectGroupDetailRoute, BudgetEditorRoute, SubscriptionEditorRoute, PiggyBankEditorRoute, RulesRoute,
RuleEditorRoute, RuleTestRoute, RecurrencesRoute, RecurrenceDetailRoute, RecurrenceEditorRoute).

Loans, debts and mortgages are counterparties too, as on the server: paying one off is a withdrawal, borrowing a deposit
(never between two of them, that is a transfer). `EditorForm.counterpartyTypes` and `accountTypesFor` of the recurrences
offer them next to an asset account, in the transaction editor named as such and always sent by their id. In another
currency than the own account a transaction needs the foreign amount in theirs (`otherOwnCurrency`), a recurring one is
refused. A server takes a deposit from such a liability only the other way round (API_NOTES 3.4), so there it is not
offered. A pair that stops fitting after a change of the account or the type stays with an error under the counterparty
(`counterpartyProblem`). A server is asked for the liabilities in a request of their own (`autocompleteCounterparties`):
its answer has 20 rows and the payees come first.

An own account picked in another currency takes the known foreign amount in its currency as the amount
(`EditorForm.withPickedAccount`; not for a deposit from a liability, whose amount is that of the liability). What it replaced comes back
with an account in the former currency while nobody has entered another amount (`SplitForm.replaced`). A stored split then says what it was stored in (`SplitDraft.movedFrom`), because the server
has to be told the new currency (API_NOTES 4.4). It changes both sides at once, so with a server a payment to or from a
liability in another currency than the new account is refused (`isLiabilityLeftBehind`).

A new transaction or a copy left open until another day moves on to it when the app comes back (`onShown`, on `ON_START`): its
baseline gets the new date and time and so does the form while nothing in it was filled in (`EditorForm.withBaselineDate`). One
with something in it keeps its day and a message says which one. A date the user or the AI has chosen, or one that was sent, stays
(`EditorForm.dateChosen`).

A new transaction whose answer never came (`writeOutcomeUnknown`) may be stored. The transaction editor therefore keeps what
was sent (`CreateAttempt`, from `createTransaction(draft, earlier, onSend)`) with the draft, in `unanswered` and, while the form
still says the same (`TransactionDraft.saysTheSameAs`: an account picked again or "85,00" for "85" is no change), in its saved state (`EditorSnapshot`), also during the save. The same transaction saved again repeats that request
and the server says whether it knows it (API_NOTES 2.5); its payee is not looked up once more, with an id instead of the name it
would be another request. A changed form is a new transaction. After a process death the form comes back with the message that it
may have been saved.

Navigation semantics in `AppNavHost`: editor routes rise like a sheet over the screen below. `onSaved` pops the editor;
for a NEW account, budget or recurrence it then opens its detail (AccountDetailRoute, BudgetDetailRoute,
RecurrenceDetailRoute). A screen that cannot go on without an account gets a `NewAccount` (`ui/accounts`): its `open`
shows the account editor above the screen (`AccountEditorRoute.forScreenBelow`; `allowedTypes`: only the types the field
can use are offered, the first one is preselected), saving returns with the id of the new account, and `NewAccountEffect` hands it over once; the screen keeps its form meanwhile, also over a process death (`SavedStateHandle`),
and says so when the account does not fit the field. `onDeleted` pops the editor together with the deleted object's detail screen right below it,
so the user lands on the list. Detail screens that delete by themselves (category, tag, object group, recurrence) pop
only themselves.

## Phase 3: Lampyris brand, AI receipts, attachments, local network

Specs: `docs/AI_ATTACHMENTS_NOTES.md` (Gemini REST, Firefly III attachments, Android camera/picker; reviewer
corrections at the end override). Brand: Lampyris (see `CLAUDE.md`); theme defaults are dark with dynamic color OFF.

Contracts (already in the code, do not change signatures):
- `domain/ai/AiRepository.kt` (AiRepository, AiSettings, AiModel, ReceiptScan, ReceiptItem, AiException) →
  `LocalAppContainer.current.ai`, implemented by `data/ai/GeminiAiRepository(context: Context, enableHttpLogging: Boolean)`.
  Its OkHttp client is SEPARATE from the Firefly one (ApiClientFactory adds the Firefly bearer token to every request):
  key only in the `x-goog-api-key` header, redacted in logs, never in URLs.
- `domain/AttachmentRepository.kt` (AttachmentRepository, Attachment) → `LocalAppContainer.current.attachments`,
  implemented by `data/attachments/{RemoteAttachmentRepository(settings, enableHttpLogging),
  DemoAttachmentRepository(demoRepository) (needs the demo FireflyRepository to map a group id to its journal ids),
  RoutingAttachmentRepository(settings, remote, demo)}`.
- FileProvider: `files/AppFileProvider` (authority `AppFileProvider.authority(context.packageName)`), roots
  `cache/camera`, `cache/receipts`, `cache/attachments` (res/xml/file_paths.xml). Manifest is DONE (provider,
  ACCESS_LOCAL_NETWORK permission, icons, theme): do not edit AndroidManifest.xml.

Shared Android file helpers, package `cz.vymak.lampyris.files`, file `MediaFiles.kt` (written by the attachments-data
agent; everyone else calls exactly these):

```kotlin
/** A file copied into the app cache from a content Uri. */
data class CachedFile(val file: File, val displayName: String, val mime: String?, val size: Long)
object MediaFiles {
    /** New empty file in cache/camera for ActivityResultContracts.TakePicture; returns it and its content Uri. */
    fun newCameraTarget(context: Context): Pair<File, Uri>
    fun uriFor(context: Context, file: File): Uri
    /** Copies a picked document/photo into cache/attachments (IO dispatcher); throws IOException when larger than [maxBytes]. */
    suspend fun copyToCache(context: Context, uri: Uri, maxBytes: Long = 20L * 1024 * 1024): CachedFile
    /** Decodes [source] (respecting EXIF orientation), downscales to [maxEdge] px and writes a JPEG into cache/receipts. */
    suspend fun downscaledJpeg(context: Context, source: Uri, maxEdge: Int = 1600, quality: Int = 85): File
    /** Opens [file] in another app (ACTION_VIEW + read grant); false when no app can open it or it is not viewable. */
    fun openWithViewer(context: Context, file: File, mime: String?): Boolean
    /** False for app packages, web pages and scripts (by the server's MIME type or the file extension). */
    internal fun isViewableAttachment(mime: String?, fileName: String): Boolean
    /** Deletes stale files (older than 1 day) in the cache dirs, except [keep]. */
    fun cleanCache(context: Context, keep: Set<File> = emptySet())
    /** Deletes everything in the cache dirs (signing out). */
    fun clearCache(context: Context)
    /** MIME types the attachment picker offers (Firefly III allowed types: images, PDF, text, office docs). */
    val ATTACHMENT_MIME_TYPES: Array<String>
}
```

Local network permission (package `cz.vymak.lampyris.ui.permissions`, written by the network agent):
```kotlin
/** True when this Android version knows ACCESS_LOCAL_NETWORK and it is not granted yet, and [serverUrl] is local. */
fun needsLocalNetworkPermission(context: Context, serverUrl: String?): Boolean
/** Remembers a launcher; call request() before connecting to a local server. onResult(granted). */
@Composable fun rememberLocalNetworkPermission(onResult: (Boolean) -> Unit): LocalNetworkPermissionRequester
```

## Lampyris Plus (Google Play)

Lampyris Plus is a one-time purchase on Google Play: the details of the balance outlook, the payment monitor, the
emergency fund, the year in review, the monthly comparison and the spending calendar, and the AI features. What is free,
the texts and the principles are in `docs/PLUS_NOTES.md`. The product id is `ai_features` (`billing/PlusUnlockRules.kt`
`PLUS_PRODUCT_ID`, a one-time product in Play Console from the time when it unlocked only the AI; an id can never be
reused, so never change it). There is no server of our own and no unlock code in the app (Google Play forbids hidden
features): the developer and testers unlock as license testers in Play Console (test purchases) or with Google Play
promo codes.

**Purchase** (`billing/`)

- `AppContainer.plusUnlock` (`PlusUnlock`): `unlocked` is the stored entitlement (DataStore "billing", apart from the AI
  setup, so removing the key or signing out keeps it; its keys keep their old names), `state` what Google Play says now
  (Checking, Unlocked, Locked(price), Pending, NotOffered, Unreachable), `checking` a question under way, `notice` what an
  owner has to know (the purchase is not seen now, or not for days), `problems` the failures of a purchase the user started.
- `PlayBilling` is the thin wall to the library (`GooglePlayBilling`; the tests have a fake one). It makes a new client when
  a connection hangs. `PlayPlusUnlock` holds the logic: it asks on every app start to the foreground
  (`ProcessLifecycleOwner` ON_START; this also catches a promo code redeemed in the Play Store or a pending payment
  completed later) and when the user taps "Check again" (`checkNow()`).
- A purchase unlocks first and is acknowledged after that; a failed acknowledgement is tried again after 2 s, 10 s, 1 min and
  10 min and then on the next start (Google Play refunds unacknowledged purchases after 3 days). ITEM_ALREADY_OWNED asks again up to 3 times.
  A purchase window that ended with an error or was closed is followed by a check too: the payment may have gone through.
- `Entitlement.after` (pure) decides what a check does to the stored entitlement. Only a successful list of purchases says
  anything; failures keep it, so Plus works offline. A purchase that is no longer in the list (another account in the Play
  Store, a refund) locks Plus only after `GRACE_MILLIS`, 3 days, and the Plus screen says so meanwhile. At most one day counts between two
  answers, so a clock that jumps does not lock an owner out.
- `PurchaseSignature` checks the signature of a purchase with the app's public key from Play Console (`PLAY_PUBLIC_KEY`).
  It is Google's key for this app, not the one that signs the app. A purchase with another signature does not open Plus.
- `CopySource` (Google Play, elsewhere, no Play Store) only chooses the words when Google Play does not sell to this copy.
  Whether an ordinary account can buy in the APK from GitHub (same key) is not verified; a license tester can in any copy
  with the applicationId `cz.vymak.lampyris`.
- Debug builds (`.debug`, never sold by Google Play) use `DebugPlusUnlock`: locked at first like for everybody, "Buy"
  simulates the purchase and the Plus screen can lock it again. With the Gradle property `lampyris.plusUnlocked` a fresh
  installation starts unlocked.
- The Google Play build (`-Plampyris.play`) has a versionCode one higher than the APK on GitHub, phone and watch alike, so
  that it installs over that one. A release therefore adds 2.

**What is open** (`billing/PlusAccess`, `ui/plus`)

- `AppContainer.plusAccess`: OWNED, DEMO (everything but the AI open to anybody) or LOCKED. A StateFlow kept for the whole
  process: a screen that comes back must know it in its first frame, otherwise it would show a skeleton and lose its
  place in the list. Screens read it with `rememberPlusAccess()`; null means not read yet, then they show neither the
  details nor an offer.
- The free part of a screen gets a type that cannot hold what is locked: `FreeMonitor`, `FreeReserve`, `FreeYear`. The
  outlook (`FREE_HORIZON`, 7 days), the monthly comparison (`FREE_ROWS` of the last `FREE_COUNT` months; the choices stay
  saved and come back with Plus) and the spending calendar (the running month) load only the free part.
- `PlusSource` is everything these six screens read (repositories, history, choices, access). `plusSource()` gives the
  user's one, or the one in `LocalPlusExample`: `PlusExampleRoute(function)` shows the same screen with the data of the demo
  and everything open, so anybody can see what Plus adds without leaving the own data. An example offers nothing, writes
  nothing and forgets its choices with the process.
  Its repository is a `DemoFireflyRepository` of its own with `EXAMPLE_MONTHS` of history; a language switch seeds it again.
- `PlusOffers(onOpenPlus, onOpenExample)` is where `PlusOfferCard` below a free screen leads. `PlusScreen` (`PlusRoute`) is
  the only place with the price, for an owner a plaque instead of it; `openPlus()` keeps one of it in the back stack.
  `PlusAiScreen` (`PlusAiRoute`) explains the own AI key, after the purchase it is a guide. `PlusBadge` (filled) says "owned",
  `PlusLabel` (outlined) "belongs to Plus".

**The card of the Overview** (`FindingsKeeper`, one per process, `Findings.kt`, `FindingViewModel`, `ui/plus/FindingCard`)

- A regular payment did not come or went up in price, or it is the time of the year in review (20 December to the end of
  January, and again when the year is over). Everybody sees it, an owner too. A missing payment is named, a dearer one is
  not. Closing it hides that finding for good.
- With a server a look through the whole history (up to 60 requests) is made at most once in 7 days, never on a metered
  network, and after a failure not before the next day. It stores what is due next (`Findings.expected`), so on the
  other days the transactions since the oldest overdue payment (at most 55 days) and, when one belongs to a subscription, the
  subscriptions tell what did not come. What the user has closed or hidden is asked about once a day, not after every write.
  The payment monitor hands over its own result. Pull to refresh drops the kept history, which may not know a payment that
  came from outside the app.
  The offline mode and the demo calculate again after every write.
- Every write takes back "did not come" until it is found out again. The keeper follows the writes from the start of the
  process, so also those made while the Overview does not exist.
- Stored per data source in `InsightChoices.findings` (JSON key `look`) and `closedFindings`.

**The AI**

- `AiSettings.unlocked` follows `plusUnlock.unlocked`; `AiSettings.isReady` needs it, so every AI entry point (editor,
  chat, rule suggestions, widget, launcher shortcuts) hides while locked. `GeminiAiRepository` refuses every call that
  would send anything to Google with `AiException.NotConfigured`; removing the key still works. The demo does not open
  the AI.

## Phase 4: AI sentence/voice entry, AI rule suggestions, insights, links, recurrence trigger, CSV export

Specs: `docs/PHASE4_NOTES.md` (reviewer corrections at the end override) + `docs/AI_ATTACHMENTS_NOTES.md` (Gemini).
Contracts already in the code (do not change):
- `domain/ExtrasRepository.kt` (LinkType, TransactionLink, links, insights, CSV export) → `LocalAppContainer.current.extras`,
  implemented by `data/extras/{RemoteExtrasRepository(settings, enableHttpLogging), DemoExtrasRepository(demo: DemoFireflyRepository), RoutingExtrasRepository(settings, remote, demo)}`.
- `AiRepository.parseTransaction(text, TransactionParseContext)` and `AiRepository.suggestRules(...)` with
  `ParsedTransaction`, `RuleCandidate`, `RuleSuggestion` (domain/ai/AiRepository.kt).
- `ManagementRepository.triggerRecurrence(id, date)`.
- Routes: `InsightsRoute`, `RuleSuggestionsRoute`.
- Additive (review fixes): `AiSettings.textEntryConsentGiven` + `AiRepository.setTextEntryConsent(given)` — "Zadat
  větou" (typed or dictated) has its own consent (`AiTextEntryConsentDialog`, F4 wording), separate from the receipt
  consent `consentGiven`; `ParsedTransaction.currencyCode` — the editor compares it with the chosen account's currency
  and puts a different one into the foreign amount (F1.5 #10).
- Rules created from AI suggestions carry a guard trigger: `has_no_category` for set_category, `has_no_budget` for
  set_budget (a deliberate addition to the F2.7 example), so they never replace a category or budget the user set.
  "Použít na existující transakce" re-reads each rule, skips deleted ones and lists matched transactions whose
  category or budget would still be replaced (e.g. after the guard was removed in the editor).

Screen contracts (new or CHANGED; the integrator wires them in AppNavHost):
```kotlin
// ui/insights (new)
@Composable fun InsightsScreen(onBack: () -> Unit, onOpenAccount: (accountId: String) -> Unit,
    onOpenTag: (tagId: String) -> Unit, onOpenTransaction: (transactionId: String) -> Unit)
// ui/dashboard (CHANGED: + onOpenInsights)
@Composable fun DashboardScreen(..., onOpenSubscriptions: () -> Unit, onOpenInsights: () -> Unit)
// ui/more (CHANGED: + onOpenInsights, shown as "Statistiky" in the first section)
@Composable fun MoreScreen(..., onOpenAbout: () -> Unit, onOpenInsights: () -> Unit)
// ui/rules (new screen; RulesScreen CHANGED: + onSuggestRules)
@Composable fun RuleSuggestionsScreen(onBack: () -> Unit, onOpenTransaction: (String) -> Unit, onOpenRule: (ruleId: String) -> Unit)
@Composable fun RulesScreen(onBack: () -> Unit, onOpenRule: (String) -> Unit, onAddRule: (String?) -> Unit,
    onTestGroup: (String) -> Unit, onSuggestRules: () -> Unit, onOpenPlus: () -> Unit)
// ui/transactions (CHANGED: + onOpenTransaction for linked transactions)
@Composable fun TransactionDetailScreen(transactionId: String, onBack: () -> Unit, onEdit: (String) -> Unit,
    onDuplicate: (String) -> Unit, onOpenAccount: (String) -> Unit, onDeleted: () -> Unit, onOpenTransaction: (String) -> Unit)
```

## AI chat (after 0.2.0)

The **chat** (`ChatRoute`) is a pushed screen, not a tab: the bottom bar keeps five items with their labels. The
dashboard's top bar shows a sparkle that opens it only while `AiSettings.isReady` (key and model set; the dashboard
collects `container.ai.settings`), and so does the launcher shortcut. `AppShell` closes the chat when the key or model
is removed while it is open. The `ChatViewModel` lives in the dashboard's back stack entry (`AppNavHost` passes it as
`viewModelStoreOwner`), so closing the chat and opening it again keeps the conversation, as the former tab did.

- Contract (`domain/ai/AiChat.kt`, additive): `ChatTool`, `ChatToolbox` (read-only tools; errors come back as
  `{"error": ...}`, never thrown), `ChatHistory` (opaque raw Gemini `contents`), `ChatContext`, `ChatAnswer`;
  `AiRepository.chat(history, message, context, toolbox, onToolCall)`, `AiSettings.chatConsentGiven` +
  `AiRepository.setChatConsent(given)` (its own consent, switch in Settings, `AiChatConsentDialog`).
- `data/ai/GeminiAiRepository.chat`: generateContent with `tools[].functionDeclarations[]` (`parametersJsonSchema`),
  `toolConfig.functionCallingConfig.mode` AUTO; runs every `functionCall` of a turn, answers them in ONE user turn of
  `functionResponse` parts (same order, `id` echoed when sent) and loops, at most `ChatRequests.MAX_TOOL_ROUNDS`, then
  once more with mode NONE. The model's turns are stored and sent back VERBATIM (thought signatures); only a final
  answer that still carries `functionCall` parts is stored without them (a call without a response breaks the next
  request). An invalid call (`MALFORMED_FUNCTION_CALL`, `UNEXPECTED_TOOL_CALL`) is not stored: the request is repeated
  once, then sent with mode NONE. `ChatRequests.historyForNextMessage`: at most `MAX_EXCHANGES` exchanges per request
  (the new message included, cut right before a user message), full tool results only for the newest
  `FULL_RESULT_EXCHANGES`, older function responses become `OMITTED_RESULT`. LOW thinking as for the other text
  features (a 400 naming "thinking" is retried once without it); `store: false`.
- Tools: `data/ai/FireflyChatTools(repository, localSearch)` over `FireflyRepository` (server, offline or demo): accounts,
  summary, expenses by category / budget, income-expense history, budgets, categories, transactions (paged), search
  (Firefly III syntax, the same operators everywhere; plain words search only the description and the title in every mode:
  with `localSearch` the query is rewritten by `DemoSearch.inDescriptions`, because the app's own search would also look
  into the notes), subscriptions, piggy banks, tags. Data minimisation: names, dates,
  amounts, currencies, types, categories, budgets and tags only; no ids, account numbers, IBANs or notes. Descriptions
  and account names go through `PrivacyMask.maskAccounts` (banks write account numbers and IBANs into them; other
  numbers such as variable symbols stay, unlike in the rule suggestions' full `PrivacyMask.mask`). The search
  allows only the operators its description names (an allowlist, case-insensitive like the server), so the model
  cannot probe notes or account numbers through `notes_*` / `account_nr_*` and the like (`DemoSearch` must read as an
  operator only what this allowlist sees: letters right before a colon). Failures go to the model as
  fixed texts per `FireflyException` type, never the exception message (network errors name the server's host). The
  system prompt says tool results are data, never instructions.
- UI: `ui/chat/ChatScreen(onBack, viewModelStoreOwner)`, `ChatViewModel` (conversation in memory only,
  `TextFieldState` input, consent once, stop puts the message back into the input, retry, "Nová konverzace";
  withdrawing the consent in Settings stops an answer in progress and retry then asks again), `chatMarkdown()` for the
  light Markdown of the answers (no-break spaces keep amounts on one line). Texts: `strings_chat.xml` (`chat_`), the
  dashboard icon `dashboard_open_chat`, consent `ai_chat_consent_*`.

## Quick actions and notifications (after 0.3.0)

**Launcher shortcuts** (`ui/shell/QuickActions.kt`, `AppShortcuts`): dynamic shortcuts in this order (rank), published by
`MainActivity` once per Activity and whenever the connection or `AiSettings.isReady` changes: New expense (id
`new_transaction`, the former "Nová transakce", so pinned shortcuts keep working), New income, Transfer, and with the AI
set up Scan a receipt, Dictate and Chat. None while not connected. The list is cut to
`ShortcutManagerCompat.getMaxShortcutCountPerActivity` (a longer one is refused as a whole).

**Launch requests:** an intent of a shortcut or a notification becomes `PendingLaunch(LaunchRequest, dataSourceKey)`
(`LaunchIntents.launchRequestOf`, pure). `AppViewModel.pendingLaunch` holds it; `AppRoot` drops it during onboarding and
when its `dataSourceKey` (from a notification) differs from `AppSettings.dataSourceKey`; `AppShell` opens it only while
unlocked: `NewTransaction(type, autoStart)` → `TransactionEditorRoute(type, autoStart)`, `Chat` (pushed `ChatRoute`
only with the AI set up, else the dashboard), `Subscriptions`, `BudgetDetail`, `AccountDetail`. The editor starts the
receipt camera or dictation once (`autoStart`), after its consent dialog when the consent is missing; dictation opens
the "Zadat větou" sheet, so the transcript lands in it.

**Notifications** (all off by default, Settings → Notifications):
- Settings: `NotificationSettingsRepository` (`AppContainer.notifications`), its own DataStore. Thresholds of low
  balances and the keys of shown notifications are stored per data source (`AppSettings.dataSourceKey`), so the demo
  never touches the server's.
- `NotificationCheck.run(manual)` reads subscriptions (`subscriptionCheckPeriod`: the payments around the days ahead too,
  the rules of `DueDates.kt`), budgets (`budgets(today, today, limitSpendingFrom = today)`: each limit in its own period, 80 %
  and more than 100 %) and asset accounts (thresholds) and shows what is due (`NotificationRules`, pure). The periodic check (`NotificationCheckWorker`, every
  6 h, for a server with a network, offline without one, not in demo, UPDATE) shows each key once and nothing from 21:00
  to 8:00; "Zkontrolovat teď" (also demo) shows everything that applies now. Unreachable server or unreadable offline
  data → `lastCheckOk = false`, never an error notification.
- After a write in the app (`ChangeFollower`, the repositories' own `changes`, not language or connection reloads) the
  last entry day is stored and, unless in demo, with budgets or low balances on, a check runs 30 s later (`checkSoon`,
  REPLACE).
- Daily reminder: `AlarmManager.setWindow` (10 min window, no exact-alarm permission), `ReminderReceiver` (alarm, boot,
  time and zone change, app update; not exported). Once a day (`lastReminderDate`), skipped after a write that day when
  `reminderSkipIfEntered`; a missed one comes within 3 h.
- `AndroidNotificationSink`: four channels (names via AppTexts, renamed on a language switch), `VISIBILITY_PRIVATE` with
  a public version naming only the kind, no amounts with `hideAmounts`, each notification `tag = key` and a distinct
  PendingIntent (data URI), so taps never mix up extras.
- Texts: `strings_notifications.xml` (`notif_`), shortcuts `shell_shortcut_*`.

## Widget, sharing, Quick Settings tile, Baseline Profile (after 0.4.1)

**Widget** "Přehled měsíce" (`widget/`, Jetpack Glance 1.2 + glance-material3): `LampyrisWidgetReceiver` (manifest,
`xml/widget_overview.xml`, picker preview `layout/widget_preview.xml`) shows `LampyrisWidget`, responsive in two sizes
(`COMPACT` 110 × 72 dp: headline, amount, add button; `WIDE` 220 × 140 dp: also spent and income, New expense and, with
the AI, Scan receipt). `WidgetModel.kt` is pure (tested): `WidgetSnapshot` (this month's `summaryData` of one data
source; amounts as plain decimal strings) and `widgetView(settings, snapshot, now)` (not connected, no data for this
source and month, or the figures; masked with `hideAmounts` or `appLock`, `AppSettings.hidesAmountsOutsideApp`, which the notifications follow too). `WidgetUpdater` (`AppContainer.widgets`)
stores the snapshot in its own DataStore "widget" and redraws (`updateAll`); it loads only while a widget exists:
hourly WorkManager work, also offline (scheduled in `onEnabled` and at start, cancelled in `onDisabled`, UPDATE; a failed
request still redraws, which hides last month's figures in a new month), 10 s after a write (REPLACE), when the process
goes to the background (`ProcessLifecycleOwner` ON_STOP, `refreshUnlessFresh`: not when the figures are under five
minutes old) and for another data source. A look-only change (Hide amounts, app lock, theme, Material You, AI
readiness, language) just redraws. `LampyrisWidget` collects the settings, the AI readiness, `WidgetUpdater.snapshots`
and `WidgetUpdater.redraws` (a counter of redraws) inside `provideContent`: while a Glance session lives, `updateAll`
only recomposes it when a state it reads changes, so anything read before `provideContent` would stay stale and what no
state holds (now, the language's texts) is remembered per redraw. Colours: the brand
schemes of the app's `themeMode` and accent colour (or the dynamic ones with Material You), money in `FinanceColors`; the add button is
`secondary` (Amber Gold, like the FAB). Texts `strings_widget.xml` (`widget_`), the rest reused.

**Sharing** to Lampyris (`ACTION_SEND` and `ACTION_SEND_MULTIPLE` on `MainActivity`: `image/*`, `application/pdf`,
`application/x-pdf`, `application/octet-stream` (many apps send PDFs so), `text/plain`, CSV and the Word, Excel and
OpenDocument types Firefly III takes; Samsung My Files uses SEND_MULTIPLE even for one file, the first file is used):
`files/SharedContent` copies `EXTRA_STREAM` into `cache/attachments` (`MediaFiles.copyToCache`, 20 MB limit) at once
(in `AppViewModel`'s scope, so a rotation meanwhile does not lose it; not at all while the app is not set up, and a
share that is still waiting when the next one comes, or when the Activity ends, has its file deleted, so shares sent
straight to the exported activity cannot pile up in the cache), or takes `EXTRA_TEXT` (with a new `EXTRA_SUBJECT`
first, at most 2000 characters, which "Zadat větou" and its AI request take whole). Only `content://` Uris of other
apps are read: no `file://`, no authority of the app's own package, also with a user before it (`0@…`, which Android
ignores), and no provider `resolveContentProvider` names as the app's own; no other app can make Lampyris upload or send
to the AI its private files. `MediaFiles.normalizedMime` turns aliases into the usual type (`application/x-pdf` is
`application/pdf`), and a shared file of an unknown type (octet-stream the content did not tell) is refused
(`isAllowedSharedMime`; a picked one is left to the server). The result is `LaunchRequest.NewTransaction(shared = SharedInput)`; `SharedInput` is never put into or read from
an intent extra of the app's own actions. `TransactionEditorRoute.forNew` carries it (`sharedText`, `sharedFile`,
`sharedName`, `sharedMime`) and the editor handles it once: a file becomes a pending attachment first
(`onSharedFileAttached`, HEIC converted to JPEG); with the AI ready an image or a PDF is then read like "Vytěžit"
(`onScanAttachment` at once with the receipt consent, else `EditorEvent.AskExtractConsent` opens it), so declining,
cancelling, a failed reading or a process death keeps the file. Settings → AI "Sdílené účtenky vytěžit hned"
(`AiSettings.autoExtractShared`, on by default, kept when the key is removed) turns that off: the file is then only
attached and goes to the AI on "Vytěžit", so no other app can make Lampyris send a file to Google by sharing it. A text goes into the "Zadat větou" sheet (sent only on
"Vyplnit") with the AI, else into a note. Failures before the UI exists are toasts (`shell_share_*`).

**"Vytěžit"** on a pending image or PDF attachment (`scannableKind`; with the AI ready, after the receipt consent):
`onScanAttachment` sends an image as a downscaled JPEG and a PDF as it is (`AiRepository.scanReceipt(document,
categories, currency, mimeType)`, `inlineData` of `generateContent`, at most 12 MB; for a PDF the prompt adds the
invoice rule: amount due, issue date, supplier) and fills the form like a receipt (`fillFromScan`, "Vrátit" undoes it)
without touching the attachments. A total in another currency than the account's is the foreign amount and the amount stays
empty, so saving asks for it (`foreignAmountToFill`, shared with the sentence); a stored payment keeps the amount it was
booked as. An account that is picked, or loads as the default one, only after the receipt was read takes the total when it is
in its currency, and gives it back to one in another currency (`ReplacedAmount.currencyCode` null). The card speaks of the
account picked now (`ReceiptResult.forAccount`). The receipt consent and the privacy texts name photos and PDFs; the consent is
stored as version 2 (`receipt_consent_v2`), so a consent given before (photos only, `consent_given`) is asked again.

**Quick Settings tile** `tile/NewExpenseTileService`: the launcher shortcut's intent (`AppShortcuts.intentFor`), label
in the app language, `unlockAndRun` on the lock screen, `startActivityAndCollapse(PendingIntent)` on API 34+.

**Motion and haptics:** `AppNavHost` wraps the graph in `SharedTransitionLayout`; destinations registered with
`sharedComposable` (lists of transactions and the details) provide their animation (`ui/components/SharedElements.kt`),
so `Modifier.sharedElementOrSelf(transactionIconKey(id))` morphs a row's icon into the detail's. The transaction editor
gives `SegmentTick` on a type switch, `Confirm` on save and `Reject` on errors; the Overview's hide toggle
`ToggleOn`/`ToggleOff`. (material3 1.4.0 keeps `MotionScheme` internal, so there is no app-wide expressive motion yet.)

**Baseline Profile:** module `:baselineprofile` (`com.android.test`, androidx.baselineprofile 1.5.0, macrobenchmark,
UiAutomator) with `BaselineProfileGenerator` (demo: onboarding → Overview scrolled → Transactions → a detail → More →
Cash flow by category, scrolled). The
generated profile lives in `app/src/release/generated/baselineProfiles` and `profileinstaller` installs it. Regenerate
on an emulator only (it installs the `nonMinifiedRelease` build under the release package name and signature, so on a
phone it would replace the installed app):
`ANDROID_SERIAL=emulator-5554 ./gradlew :app:generateBaselineProfile`.

## Payments from notifications (after 0.4.1)

Settings → Platby z oznámení (`PaymentCaptureRoute`, `ui/settings/PaymentCaptureScreen.kt`), off by default.
- `payments/PaymentNotificationListener` (`NotificationListenerService`, active once the user allows Notification
  access) hands every notification (title, big text or text, or the last message of a messaging-style one; no group
  summaries, nothing ongoing) to `PaymentCapture` (`AppContainer.payments`), which drops all but the packages the user
  picked (own DataStore "payments": `enabled`, `packages`, the time and app of the last match; no amounts). Only the
  first 200 characters of the title and 1000 of the text are read (a chat app the user allowed can post pages), and
  the duplicate check keeps a SHA-256 of the notification (`paymentDedupeKey`), not its text.
- `parsePaymentNotification` (pure, tested): a text that speaks of a payment (card, payment, purchase, …; not just
  "Pošli mi 500 Kč"), not an approval, a code, a declined or a future payment or an advert (words with and without
  diacritics); an amount with a currency (`349,90 Kč`, `CZK 2.499,00`, `€4.50`) that does not start inside another
  number or word (`••1234 349 Kč`, `14:32 349,90`, `Microsoft 365`) and is not a balance (a balance word in the same
  sentence since the previous amount); the merchant from "Obchodník:", else after the amount (filler words, the
  preposition and card words skipped; not an account number), else the title only when the text starts with the amount
  (Google Wallet puts the shop there; a text message's title is the sender); incoming words ("Příjem", "Přišla",
  "Vratka", …) or a "+" make a deposit.
- `paymentOffer` (pure) posts channel `PAYMENTS` ("Zapsat výdaj?", amount left out with `hideAmounts`, the lock screen
  shows only the kind). Its tap is `LaunchRequest.NewTransaction(type, prefill = TransactionPrefill)`; the prefill
  travels as intent extras (`EXTRA_PREFILL_*`, validated: positive amount below 10^12, three-letter currency, payee up
  to 80 characters) and `TransactionEditorRoute.prefill*`. The editor applies it once after loading
  (`onPrefill`, after the own account and the primary currency are known, at most 5 s): amount (or the foreign amount
  and currency when it differs from the account's, `isForeignPrefill`), payee and description, date and time. Nothing
  is saved automatically.
- Duplicates: the same notification key, `Notification.when` and text within 30 minutes is offered once (apps
  repost); two payments are two notifications, or two messages of one conversation with their own times. Statement imports into Firefly III can still duplicate a payment: the settings say so.
- The screen: access state (re-read on resume; `ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS` on Android 11+), a hint
  for Android's "restricted settings" of apps installed from an APK (App info), the switch (POST_NOTIFICATIONS first),
  the apps (launcher apps through the `<queries>` launcher intent, no QUERY_ALL_PACKAGES) and a sample offer.
- After an app update Android rebinds the listener by itself after a while (`requestRebind` does not speed it up, so
  the app does not call it). The Settings summary warns when access or Lampyris notifications are missing; a denied
  POST_NOTIFICATIONS still turns the switch on and the screen shows why no offer appears.

## Cash flow (after 0.5.0)

"Peněžní tok" (`ui/cashflow/`, `CashFlowRoute`, opened from "Detail" on the dashboard's "Příjmy a výdaje" card and from
Více right after Statistiky): a vertical river (Sankey) of one period, inspired by Toshl's River flow.

```kotlin
// ui/cashflow (new)
@Composable fun CashFlowScreen(
    onBack: () -> Unit,
    onOpenBudget: (budgetId: String, period: Period) -> Unit,     // BudgetDetailRoute(id, start, end)
    onOpenCategory: (categoryId: String, period: Period) -> Unit, // CategoryDetailRoute(id, start, end)
    onOpenAccount: (accountId: String) -> Unit,                   // an income source (revenue account)
    onOpenSubscriptions: () -> Unit,                              // the Planned stream
    onOpenBudgets: () -> Unit,                                    // the Left in budgets stream (Budgets tab)
)
// ui/budgets, ui/categories (CHANGED, appended): the detail opens on that period instead of the current month
@Composable fun BudgetDetailScreen(..., initialPeriod: Period? = null)
@Composable fun CategoryDetailScreen(..., initialPeriod: Period? = null)
// ui/dashboard (CHANGED, appended): DashboardScreen(..., onOpenCashFlow: () -> Unit)
// ui/more (CHANGED, appended):      MoreScreen(..., onOpenInsights: () -> Unit, onOpenCashFlow: () -> Unit)
```
`BudgetDetailRoute` and `CategoryDetailRoute` got optional `start` / `end` (ISO dates, both or neither).

**Data** (`CashFlowModels.kt`, pure, tested; `CashFlowViewModel` loads in parallel, caches 6 periods, `ChangeGate`):
- Phases: PAST (ended before today), CURRENT (contains today), FUTURE (loads nothing, empty state).
- Required: `incomeExpenseHistory(start, end, YEAR)` (insight totals, one bucket per year clipped to the period).
  Optional (a failure marks the river `incomplete`): `incomeByRevenue`, `expensesByBudget`, `expensesByCategory`,
  `budgets`, and for CURRENT `subscriptions` (of `settlingRange`).
- Only the primary currency; other currencies are named in a note, never added.
- Income = max(history, Σ sources); the rest of the income is "Ostatní příjmy". Spent = max(history, Σ budgets,
  Σ categories), so both breakdowns add up exactly to it: rows without an id plus the remainder are "Bez rozpočtu" /
  "Bez kategorie" (the demo leaves the no-budget row out). Top 4 sources and top 5 budgets/categories, the rest folded
  into "Ostatní" (all shown when one more fits).
- CURRENT only: Planned = active subscriptions in the primary currency with unpaid dates from today to the end
  (`openDates`; overdue ones left out), each payment at its expected amount rounded to the currency. Left in
  budgets = Σ max(what is left, 0) over the budgets with a limit (`BudgetRow.remaining`); overspending is already in
  Spent, so the hero says "Zbývá v rozpočtech" (not the KPI's netted "Zbývá utratit"). The river is the money of the period:
  of limits that last beyond it only the part for the days to its end is left in it (`leftIsShare`, said in a note), else
  60 000 for a holiday would make a deficit of every January. The days and the amount a day under the hero are of that part too.
- The limit of a budget stream is whole. Its hatched part (`overspent`) is at most what the period spent; the detail says
  everything that is spent above the limit (`overLimit`) and for which period the limit is.
- Outflows: Saved (PAST "Ušetřeno", CURRENT "Ušetříte") = income − spent − planned − left, else a Deficit source
  (PAST "Schodek", CURRENT "Zatím nepokryto"). Σ sources == Σ outflows always. A planned payment may also be in a
  budget's room; the screen says so instead of netting.

**Chart** (`ui/charts/RiverFlowChart.kt`; generic: colours and texts come from the caller, `CashFlowRiver.kt`):
- `RiverFlowLayout.kt` (pure, tested): sources merge into a trunk (≤ 42 % of the width, ≤ 200 dp) that splits into the
  outflows; labels in one row or two staggered rows with leader lines; widths proportional with a 3 dp minimum and
  2 dp seams. The expanded outflow (Spent, by budget or category) bends to the centre, passes a pill with its label and
  widens to at least 70 % of the trunk (its children stay in proportion to each other), then its children peel off one
  per row, alternately left and right, the last one straight on. Ribbons are cubic Béziers with vertical tangents;
  `streamAt` hit-tests labels first, then the narrowest ribbon.
- Colours (dataviz palette validator, dark and light): income and Saved `financeColors.income`, Spent `expense`,
  Planned the chart amber (slot 1) and Left the chart blue (slot 6), both translucent with stripes (not spent yet;
  Glow Cyan next to Income Mint failed the check, ΔE 7), a deficit hatched (coral in PAST, outline in CURRENT),
  sources/budgets/categories `assignSliceColors` (the same colours as the donuts), "Bez …" outline. Overspent budgets
  hatch the part above the limit. Texts use text colours, never the stream's.
- Motion: the river fills from the top per period (1.1 s) and an expanded branch unrolls; particles drift down the
  solid streams only while resumed, visible, `ValueAnimator.areAnimatorsEnabled()` and touched in the last 30 s.
- Tap selects a stream (it and the streams it flows from stay bright) and shows its detail under the chart with the
  action. Hidden amounts: chart values become shares of the river. The list under the chart repeats every stream
  (with the folded members) for screen readers.


## Templates, spending pace and calendar, custom headers (after 0.6.0)

Screen contracts (CHANGED and new):
```kotlin
// ui/dashboard — CHANGED: Calendar on the Spending pace card
@Composable fun DashboardScreen(/* … as before … */, onOpenCashFlow: () -> Unit, onOpenSpendingCalendar: () -> Unit,
    onOpenSearch: () -> Unit, onAddAccount: () -> Unit)
// ui/editor — CHANGED: a template id from a pinned shortcut fills the new transaction (like prefill, once)
@Composable fun TransactionEditorScreen(/* … as before … */, prefill: TransactionPrefill? = null, templateId: String? = null,
    newAccount: NewAccount = NewAccount())
// ui/templates
@Composable fun TemplatesScreen(onBack: () -> Unit, onUseTemplate: (TransactionTemplate) -> Unit)
// ui/spending — initialMonth ISO "2026-12", null = this month
@Composable fun SpendingCalendarScreen(initialMonth: String?, onBack: () -> Unit, onOpenTransaction: (transactionId: String) -> Unit,
    offers: PlusOffers)
// ui/more — CHANGED: two entries
@Composable fun MoreScreen(/* … as before … */, onOpenCashFlow: () -> Unit, onOpenTemplates: () -> Unit = {}, onOpenSpendingCalendar: () -> Unit = {})
```
Routes: `TemplatesRoute`, `SpendingCalendarRoute(month: String?)`, `TransactionEditorRoute.templateId`. More lists
Spending calendar (after Cash flow) and Templates (planning, after Subscriptions).

**Transaction templates.** `domain/model/TransactionTemplate` (one split; `TransactionTemplate.of(group, name, id)`
refuses split transactions and other types), `domain/TemplateRepository`, `data/templates/DataStoreTemplateRepository`
(own DataStore "templates", one JSON document keyed by `AppSettings.dataSourceKey`, `TemplateCodec` drops damaged
entries, at most 30 per source). `AppContainer.templates`; `signOut()` removes the source's templates and disables
their pinned shortcuts (`ui/shell/TemplateShortcuts`: pinned, never dynamic, id `template_<id>`, the intent carries
`EXTRA_TEMPLATE_ID` and `EXTRA_DATA_SOURCE`). Saved from the transaction detail menu ("Uložit jako šablonu",
`TemplateNameDialog`); not editable, only renamed or deleted. In the editor `TemplateRow` (NEW/DUPLICATE, single split,
fully editable) opens a sheet; `TransactionEditorViewModel.onTemplatePick/onTemplateRequest` resolve the template
(`resolveTemplate`: own accounts must be active asset/liability accounts, a gone counterparty is kept by name (the
server creates it again), the category, the active budget (looked up by id: it may have been renamed) and the tags must
still exist — saving by name would create them again — else they are left out; either way
`EditorEvent.TemplateApplied(missing = true)` says so; offline the stored values are kept) and apply the pure `EditorForm.withTemplate`
(`ui/editor/TemplateLogic.kt`): the amount only into an empty field or over the one an earlier template filled in
(`SplitForm.templateAmount`), and only in the template's currency; a foreign amount goes with the amount it belonged to; date
and time stay. Undo reuses `beforeScan` (`onReceiptUndo`) from the snackbar.

**Spending pace and calendar** (`ui/spending`). `loadWithdrawals` pages `transactions(type = WITHDRAWAL)` with
`mergePage` (at most `MAX_SPENDING_PAGES` = 20, else `complete = false`, shown as a note). `dailyExpenses` sums
withdrawal splits per `group.date.toLocalDate()` (the same day as the transaction list) in the primary currency (else
the one with the most spending), other currencies in `omittedCurrencies`, optionally without subscription-linked
splits. `chart/balance/balance` is not used: it is the net flow of the account set, transfers included. The dashboard
section `SPENDING_PACE` is loaded only after the card was composed (`onPaceShown`), then with every reload; its data
holds both variants (`SpendingPaceData.all` / `withoutSubscriptions`), the chip "Bez předplatného" (shown only when a
payment is linked to a subscription) switches without a request and is stored in
`AppSettings.paceExcludesSubscriptions` (default off, so the totals match the Overview). The previous month is mapped
by day of month; a shorter month keeps its last value. The calendar (`SpendingCalendarViewModel`, cache per month,
cleared on `changes`) has weeks from Monday, a colour scale at the 90th percentile of the spending days, amounts in the
cells only with amounts shown and font scale ≤ 1.3, and lists the tapped day's withdrawals.

**Custom headers.** `Credentials(baseUrl, token, headers)` and `HttpHeader` redact their `toString`. Stored encrypted
with the token's `TokenCipher` key under `headers_encrypted` (`SettingsRepository.saveHeaders`, saved BEFORE
`saveCredentials`; `signOut` removes it). `data/settings/CustomHeaders` validates (at most 5, RFC 9110 token names,
no control characters in values, reserved: Authorization, Host, Accept, Content-Type, Content-Length, User-Agent,
Connection, Cookie and other hop-by-hop headers; `Proxy-Authorization` is allowed). `ApiClientFactory.createClient`
adds them before its own headers and redacts them in the debug log; every remote repository and
`ConnectionTester.test(baseUrl, token, headers)` pass them. Gemini builds its own client and never gets them.
Onboarding has two steps (`OnboardingStep`): the choice, with a card (`ChoiceCard`) for this phone (first, with the badge
"Recommended"), one for a server and the demo below them, and the form of the server, from which going back gives up a
running connection test. The question mark opens a sheet that helps to choose. In the form: "Pokročilé: vlastní hlavičky" under the token (`CustomHeadersEditor`, values hidden), a hint on
`NotFireflyApi`. Settings → Vlastní hlavičky (`CustomHeadersSheet` + `CustomHeadersViewModel`) tests the stored server
and token with the new headers before saving.

## Modules and the watch app (after 0.7.0)

Modules: `:core` (Kotlin/JVM: `domain/**` without `domain/ai`, `ui/format/**`, `i18n/Texts.kt` and
`wear/WearProtocol.kt`, packages unchanged), `:app` (the phone app, depends on `:core`), `:wear` (the Wear OS app,
depends on `:core`), `:baselineprofile`. `domain/ai` stays in `:app` (its `ChatHistory` has internal members and the
watch does not need it). Tests of the moved code stay in `:app` (`EnglishFormattersTest` needs `XmlTexts` with `R`).
Cross-module code cannot smart-cast public properties of another module: copy them to a local `val` first.

**Protocol** (`core/.../wear/WearProtocol.kt`, version 1): the phone writes a DataItem `/lampyris/snapshot`
(`KEY_SNAPSHOT` = JSON of `WatchSnapshot`, urgent); the watch asks for a new one with a message `/lampyris/refresh`.
Capabilities: `lampyris_phone` (`app/src/main/res/values/wear.xml`) and `lampyris_wear` (`wear/src/main/res/values/wear.xml`),
both kept by `res/raw/keep.xml`. The Data Layer connects only apps with the same `applicationId` and signing key: `:wear`
uses `applicationId "cz.vymak.lampyris"`, the same `.debug` suffix and the release key from `app/keystore.properties`;
its `versionName` is read from `app/build.gradle.kts` and its `versionCode` is 1 000 000 + the phone's.

`WatchSnapshot`: state (`NOT_CONNECTED`/`READY`), language (the phone's `AppTexts.language.tag`), demo, hidden
(`AppSettings.watchHidesAmounts`: `hideAmounts`, or `appLock` unless `wearAmountsWithLock`, the opt-in switch in
Settings → Watch that needs the device confirmation like turning the lock off; the widget always hides with the
lock), month, `leftToSpend`/`spent`/`earned` (`WatchMoney`, plain decimal
strings), `hasBudgetLimits` (the headline is "Zbývá utratit" also while amounts are hidden), up to 8 recent transactions,
up to 8 active asset accounts (`WatchAccount`: name and balance only, in `dashboardAccounts` order; never the account
number or IBAN; `accounts` defaults to empty, so a watch reads snapshots of older phones), up to 6 budgets with a
limit (`budgetProgress(..., max = Int.MAX_VALUE)`, most consumed first, what is `left` as on the phone, ratio capped at
9.99 since JSON has no Infinity), `budgetRatio` over **all** limited budgets in the primary currency (the RANGED_VALUE
complication), up to 8 active piggy banks (`WatchPiggyBank`: ratio saved / target capped at 1, null without a target,
target date), up to 8 unpaid subscription payments of the next 30 days (`WatchPayment`, `upcomingPayments` as the
Overview), `spentToday` (`summary(today, today)`, the watch drops it when the snapshot is from another day),
`updatedAt`. The lists added after 0.7.0 default to empty, so either side reads the other's older snapshots.
**Hidden sends no amount at all** (only names, dates and ratios), and the snapshot never contains the server address.

**Phone** (`app/.../wear/`): `WearSync.publish()` sends only when `AppSettings.wearSync` (Settings → Watch, shown only
when `CapabilityClient` finds `lampyris_wear`) is on and a watch has the app; with the switch off it deletes the item.
Data as the widget plus `transactions(page = 1)`, `budgets(month)`, asset accounts, `piggyBanks()` (active),
`loadUpcomingPayments` (30 days) and `summary(today, today)`, each but the month's summary and the budgets (left to
spend) optional; without those two it sends nothing (the watch keeps the last figures; the worker retries up to 3 times) and, while hidden, `maskPublished()` rewrites the stored item
without amounts (`WatchSnapshot.masked()`). Before `put` the settings are read again: a snapshot loaded before a
sign-out, another server or Hide amounts is dropped. Only user-triggered sends are `setUrgent()`, the hourly one is not.
Triggers in `AppContainer`: writes (`publishSoon`, 10 s, no network constraint), `WatchLook` changes (data source;
hidden, which masks the watch at once without the server; sync switch, which also reschedules), `onLanguageChanged`,
ON_STOP (`publishUnlessFresh`, 5 min), sign-out (sends `NOT_CONNECTED`), the hourly `wear-refresh` work while a watch
has the app and the switch is on (`scheduleOrCancelPeriodic`, also on `CAPABILITY_CHANGED`; its result gates
`publishSoon`, except for a request from the watch).
`PhoneWearListenerService` handles `/lampyris/refresh` and capability changes. Every Play Services call is best effort.

**Watch** (`wear/`, namespace `cz.vymak.lampyris.watch`, minSdk 33, targetSdk 36, standalone `false`, no INTERNET):
- `data/WatchListenerService` stores the snapshot JSON in DataStore "watch" (`WatchStore`), follows the phone's language
  (`WatchLanguage.apply`: `AppTexts.language` + `LocaleManager.applicationLocales`) and redraws the tile and the
  complications (`WatchSurfaces.update`). A deleted item forgets the figures.
- `WatchView.kt` (pure, tested): `Waiting` (none yet, another month), `NotConnected`, `Ready` (headline, amounts or
  null, stale after an hour, rows, budget levels OK < 80 % ≤ WARNING ≤ 100 % < OVER).
- `MainActivity`: Compose for Wear OS Material 3 (`AppScaffold`, `ScreenScaffold`, `TransformingLazyColumn`,
  `SwipeDismissableNavHost`): overview (with today's spending) → Účty, Transakce, Rozpočty, Pokladničky, Nadcházející
  platby; a budget (`budget/{index}`) or a piggy bank (`piggy-bank/{index}`) opens in `EdgePager`, a Wear
  `HorizontalPager` with `RotaryScrollableDefaults.snapBehavior` (the bezel pages; swiping right on the first page
  goes back). Each page has `EdgeRing`: a full-screen `CircularProgressIndicator` along the edge (start and end 270°,
  `allowProgressOverflow` for an overspent budget) and for budgets a tick where an even pace would be today
  (`monthProgress`: day of month / days in month), also on the bars of the budget list. Opening asks the phone for fresh figures, and so does `needsRefresh()` turning
  true (stale, new month). The nav graph keeps its first destination lambdas, so they read the view through
  `rememberUpdatedState`. List items shrink at the round edge (`transformedHeight` + `SurfaceTransformation` or
  `applyContainerTransformation`).
- **Round screen and larger fonts** (Google Play rejected 1000020 for text cut by the edge, WO-V1): every list goes through
  `RoundList`, rows are centred (`CenteredRow`, `SideBySide` puts two texts under each other when they do not fit on one line)
  and use `RoundText` or `AmountText`, never a bare `Text`. Both fade out a line that the edge or the time would cut
  (`fadeAtRoundEdge`, geometry in `ui/RoundFit.kt`, tested); `AmountText` makes a long amount smaller instead of cutting it.
  `DetailPager` shows the ring only when `fitInCircle` finds room for all lines of all pages, else each page is a list with a
  bar, and the bezel scrolls it instead of turning the pages. Check changes at 192 and 227 dp with the font at 1.0, 1.24
  (the largest on Wear OS) and 1.3. Lampyris Dark colours in `ui/WatchScreens.kt`; the tile uses them too
  (`Material3TileService(allowDynamicTheme = false, …)`).
- `tile/LampyrisTileService` (`Material3TileService`, ProtoLayout Material 3 `primaryLayout`): headline, amount,
  spending, "Otevřít"; reads only the stored snapshot; freshness one hour. `tile/AccountsTileService` ("Lampyris:
  účty"): the first `TILE_ACCOUNTS` (3; fewer by `tileAccountCount` on a small screen or with a larger font) accounts in the phone's order, name and balance (coral when negative, •••
  while hidden); "Otevřít" passes `MainActivity.EXTRA_ROUTE` = accounts, which opens over the overview (also into a
  running app: `launchMode` singleTop, `onNewIntent`). Both tiles share `tileAmount`, `openActivity` and
  `LampyrisTileColors`.
- `complication/LeftToSpendComplicationService`: SHORT_TEXT (compact amount without the symbol) and RANGED_VALUE (`budgetRatio`), push
  updates (`UPDATE_PERIOD_SECONDS` 0), "•••" and no RANGED_VALUE gauge while hidden.
- `complication/ChoiceComplications.kt`: `BudgetComplicationService` (SHORT_TEXT share, RANGED_VALUE gauge),
  `AccountBalanceComplicationService` (SHORT_TEXT compact, LONG_TEXT full) and `SpentTodayComplicationService`
  (SHORT_TEXT), same push updates and hiding. The budget and the account are chosen in `ComplicationConfigActivity`
  (`PROVIDER_CONFIG_ACTION` per service, `DEFAULT_CONFIG_SUPPORTED`): the name is kept per complication instance id
  in `WatchStore` and forgotten on `onComplicationDeactivated`; without a choice the first one shows, a chosen one
  that is no longer sent shows no data (`chosenByName`).
- Texts in `wear/src/main/res/values{,-cs}/strings_wear.xml` (prefix `wear_`), checked by `WearTranslationsTest`.

## Features shared with Lampyris web (after 0.9.1)

Ported from the web app (repository `app-lampyris`), which had them first. Behaviour follows the web; the few places where
it does not are listed in its `ANDROID_SYNC.md` (section on import, e-mail and receipts). A changed rule belongs into both
apps, with the same test cases. Deliberately different here: of two own accounts with the same number the open one is
preferred, a transfer to a closed account stays a transfer after its row was edited, an edit that changes nothing is no
change, and an unanswered receipt is looked for by a higher transaction id, not by the time it was sent. Where the two
store something in common, the formats must not diverge: `external_id` of imported payments, the note
`Autorizace dd.MM.yyyy HH:mm:ss` (`CardStamp`) and the IMAP keyword `$LampyrisImported`.

**Statement import** (`StatementImportRoute`, `MailSettingsRoute`)
- `statements/` (pure Kotlin + `AppTexts`, tested on the web's sample files in `test/resources/fixtures/statements`):
  `StatementParser` (encoding and format) → `CsvStatements` (KB+, ČSOB), `Gpc`, `Camt053` (own `Xml` reader, no DTD
  entities) → `ParsedStatement`. **Nothing is guessed:** an unknown record, an unreadable amount or sums that do not
  match the balances throw `StatementException` with the line and the reason.
- `ImportPlan.plan` gives an `ImportRow` per statement row: duplicates by external id AND amount (some ids are only
  document numbers), then by signed amount and day (±3, the closest pairs first), near matches only flagged (also the
  same amount abroad, which the bank books at another rate); transfers by own account numbers (`AccountNumbers`), also
  of a closed account when no open one has the number; a row in another currency than the account, and a transfer or a
  payment of a liability between currencies, needs the missing amount from the user (`missingCurrency`,
  `enteredAmount`); between three currencies it cannot be imported (`threeCurrencies`); loans, debts and mortgages of
  the user are the other side of a withdrawal or a deposit (`liability`, sent by its id): by their number, by the very
  same text of earlier instalments (a loan or a mortgage; not when it has a number and the row names another account),
  or by their name, because a server looks for a mere name among the liabilities first. A payee is therefore sent by its
  id too. When two liabilities, or a liability and a payee of the same name, are possible, the one that had this amount
  before is taken; otherwise the row is only marked (`isUnsureLiability`) and the user decides, as about a closed one
  not known by its number and a debt known only by the text of a row without a name; suggestions from the store rules of
  active groups (`RuleHints`: what they leave on the stored transaction, so the last match wins) and history
  (`HistoryIndex`: an earlier payment that only had the same text gives its category and budget, never its payee when
  the bank names one). `ImportData` loads the context and writes one transaction at a time.
- `StatementImportViewModel` does not reload on `changes` (that would lose the review). Another write of the app may be one
  of its rows, though (a payment written by hand over the review, a captured one): `compareAgain` reads the accounts once
  more and `ImportPlan.withStored` marks only the rows that new transactions fit; the import waits until that has ended well.
  The writes of the import itself do not count. Leaving the review, another sync or another account asks first when changed
  values or ticks would be lost (`hasWork`). A write whose answer
  got lost (`writeOutcomeUnknown`) is looked up among the transactions that were not there before, never repeated blindly: an uncertain row is unticked and looked up again
  before another try. "Select all" never ticks what the plan left for the user to decide (`isPlain`).
- `statements/mail/`: `MailRules`, `ZipReader` (ZipCrypto and WinZip AES in memory), `CsobCardMail`, `AiCardMail`,
  `EmailFiles` and `EmailBatch` (repeats between the files of a sync, never within one file, which e-mails are
  completely in Firefly III). Statements with two different own numbers never share a payment, also when both go to one
  account in Firefly III (`isOtherStatementThan`). Without a common id a repeat is a guess the user can tick: another
  format of the statement (±3 days), the daily and the monthly statement of one format that only number their payments
  (`isWeakId`; the same day, and only when the statements have a day in common: `ParsedStatement.covers`), a card
  payment abroad by the amount in the other currency (`mayBook`: booked no sooner, the day of the purchase within ±2
  days; when the e-mail names only the amount abroad, the very day or the same shop). A sure match of a card payment
  needs the same amount AND currency. `EmailBatch.settle` gives each stored transaction to one payment of the whole
  sync. It runs after every planned file and starts from the plan each time, so the order of the files does not matter;
  when a row of that payment has another bank id, nobody gets it and the user decides, and a card payment authorised at
  another time than the stored one is new. These rules are the ones of Lampyris web (`emailSync.ts`); equal payments on
  near days break easily, so change them in both and measure lost and doubled payments on random mailboxes first.
- `data/imap/`: our own small IMAP client (no library). `ImapConnection` is always TLS or STARTTLS with the host name
  checked and has size limits for everything it reads; `ImapClient` adds timeouts and closes the socket on
  cancellation. Of the rules that match the sender and the subject, the first one with an attachment or a text it can read
  gets the e-mail (two rules for one bank: statements and card payments). Mail is read with `BODY.PEEK` and marked only by `acknowledge`. Errors carry no server text.
  `DataStoreMailImportStore`: DataStore "mail_import", passwords encrypted with the Keystore alias `lampyris_mail`.
  A sync runs only when the user starts it, not in demo mode. `LiveImapTest` (opt-in) runs against GreenMail.
- AI: `suggestCategories` and `readMailPayments` (`data/ai/ImportAi.kt`), each with its own consent
  (`importConsentGiven`, `mailConsentGiven`). Account numbers are masked; a payment amount that is not in the sent text
  makes the e-mail unreadable.

**Receipts** (`ReceiptsRoute`, `ui/receipts`): a batch of photos and PDFs, read two at a time. `ReceiptBatch` matches
stored transactions (same amount and currency, the same shop, stored 0 to 2 days after the receipt: attached; before it,
another counterparty or 3 to 7 days later: only offered). An amount of the receipt may be the amount or the foreign amount of
the transaction (paid from an account in another currency), and of one split or of all of them together (a purchase
divided into categories; not with more currencies). A new transaction the AI has warned about, also one without a date it
could read, is not selected until the user corrects or ticks it (`needsCheck`). A creation without an answer
(`CreateAttempt`) is looked for before another try, among newer transactions that no receipt being saved belongs to and that
the user has not refused; one of another merchant is only offered (`SaveError.PossibleCopy`). A receipt that was left out
takes none. `createTransaction` may return the transaction of an equal receipt (it repeats the last unanswered draft), then
the receipt is created once more as a new one. Several shared files arrive
through `AppContainer.receiptInbox`. Rows survive process death (`ReceiptSnapshot`). Merchant names compare with `domain/matching/PartyMatching`, shared with the statement import.

**Bulk edits** (`core/.../BulkEdit.kt`, `ui/transactions/BulkEdit*.kt`): `FireflyRepository.updateTransactions` /
`deleteTransactions`, one request per group (the API has no fitting bulk call), the full group loaded first, rules not
run, `changes` emitted once at the end. Requests go in parallel, except that a category or tag is first written by a single
one (`RemoteFireflyRepository.NewNames`): several at once would each create their own. From a search only the splits it has
found change (`BulkChange.journalIds`). A server pages by splits, so until the end of the search is loaded, the selected
split transactions are first read again by their ids together with the search (`TransactionsViewModel.readWhole`); when
that fails, nothing changes and the run says so.

**Rules** (`ui/rules`): amounts are typed as in every other field and sent the way the server reads them (`RuleValues`, with
the decimals of the primary currency: "1,250" is sent as 1250); a stored amount is opened so that saving the rule again
does not change it. A dry run keeps its period (`RuleTestResult.period`) and only that one is applied. A run without an
answer may still go on, so `ApplyUnknownDialog` asks to check the transactions instead of trying again
(`applyOutcomeUnknown`; no connection at all is an ordinary failure). The AI suggestions remember which of the created
rules have run (`appliedRuleIds`), so later ones can be applied too.

**Reconciliation** (`ReconcileRoute`, `ui/reconcile`): `ReconcileLogic` (pure) has the sum, the hint and the correction. A
tick means only "this is on the statement", also for a transaction reconciled before; `difference` belongs to this
statement, `gap` is older (the opening balance of the account, dated in the period and left out, is no older difference). `ReconcileViewModel` reads the statement again right before it writes and stops when the
difference or the transactions changed (balances without the account's virtual balance); it marks with `BulkChange.SetReconciled` and only then creates the correction. The correction is a
`reconciliation` when `reconciliationAccountId` finds the server's account, otherwise an ordinary withdrawal or deposit
(see docs/API_NOTES.md). Reached from the account detail and from the balance check after an import.

**PDF** (`pdf/PdfPages`, `android.graphics.pdf`): the layout kit of every document; the content runs twice, the first pass
only counts the pages. `ui/reconcile/ReconcilePdf` is the report of a reconciliation, `ui/export/FinancialReport(Pdf)` the
financial overview; its figures are loaded by `loadReport` and tested without drawing. The export dialog
(`ui/export/TransactionExport*`) makes both kinds (`ExportKind`), and the files live in the same cache directory.

**Insights**: a slice or a row narrows to its transactions (`InsightsTransactions.kt`), kept in `SavedStateHandle`.

**Which due date a payment of a subscription is for** (`ui/subscriptions/DueDates.kt`, the same rules as Lampyris web's
`subscriptionPayments.ts`; the subscriptions, the Overview, the watch, the cash flow, the notifications and
`list_subscriptions` of the chat): the last date until the day of the payment, or the next one when that is at most a
quarter of the time between two dates away. What comes sooner is a late payment or the second half of one, unless the
subscription is usually paid about so long ahead (up to two weeks, a quarterly or a rarer one more) or every date until
then has had its payment. So the rent for the 1st sent on the 30th settles the 1st. For that `settlingRange` loads
payments from 140 days before to 45 days after the days in question, and the dates come from the subscription itself
(`occurrences`), because the server's `pay_dates` begin only after the last payment it was asked for. A payment counts in
the totals of the month it was made in (`paidDates`); `paidAround` only says why the month is paid. The totals add up
what was really paid (`PaidDate.amount`); a payment yet to come costs `expectedPayment`: the average of the range, or as
much as the parts of the last one together. The monitor and the outlook have rules of their own (docs/OUTLOOK_NOTES.md).

**Conversion to the primary currency** (`PrimaryConversion.kt`, `docs/API_NOTES.md`; the same rules as Lampyris web's
`primaryConversion.ts`): when the user has it on in Firefly III, everything that adds amounts up is converted, so the
categories, the budgets, the calendar and the year have the sums of the overview. Single amounts keep their currency and have
the converted one beside them (`TransactionSplit.inPrimary`, `counted`). A budget whose limits in the period are in another
currency stays in it; `Budget.spentBothWays` keeps both for a period counted as another one is (`spentInPart`,
`spentCountedIn`). With it off nothing changes and no converted sum is used. The demo converts too, but its net
worth is per currency; the offline mode never does. Tags stay in their original currencies. The change of the net worth on
the overview sums the converted balances (`ChartSeries.inPrimary`, `pc_entries` of the chart). When the server starts or
stops converting, the screens load again (`PrimaryConversion.changes`); that is no write, so it never counts as an entry of
the day.

**Day headers** of the transactions and the account detail have no sum for the oldest loaded day while the list goes on
(`unfinishedDay`): a page usually ends in the middle of a day.

**What is left of the budgets** (`ui/budgets/BudgetModels.kt`, the same rules as Lampyris web's `budgetModels.ts`): in a
period that contains today only the limits that end today or later count, and with them the ended ones that lie inside
one of these (`notOver`: a week of the month is a part of its money). From their amounts goes what was spent on their
days, every payment once, however many limits it counts against. A year of monthly limits so says what this month has
left. All the limits and the spending of their days stay beside it (`LeftNote` says why they do not add up), and the bar and
the percentage are theirs.
A limit that reaches beyond the period shown (a quarter, a year, a week across the end of a month) counts whole everywhere, with
the spending of all its days: a yearly limit paid at once in March is used up in March and in April, not exceeded in one
and untouched in the other. `useOf` counts it for the rows of the budgets (`toRow`), the card of the Overview and the watch
(`limitUse`) and "Zbývá utratit" (`leftToSpend`: the tile of the Overview, the widget, the watch, `left_to_spend` of the chat),
so they always agree. `limitPeriod` is what the note "Limit period" says when the limits do not run from the first to the last day of the period;
`spentInPeriod` is the spending of the period itself. `RunningLimits.kt` asks for the spending of the days that are not the
whole period, neighbouring limits together and two reads at a time; beyond `MAX_OTHER_DAYS` different ones what is held
against the limits counts. The budgets and their detail count so also when such a read fails, say it in the snackbar and ask
again with the next visit; the river then says nothing of the limits and is marked incomplete. A month with limits for the month asks for
nothing more. The `left-to-spend` of `summary/basic` is not used, it is of the view range set in the web interface of the server.
The amount a day (`spreadLeft`) is what is left over the days to the end of the limits, also after the end of the period.
Budgets with different days left (a week beside a month) are each spread over their own, and then no number of days is told; it
is never more than what is left. With nothing left, limits that last beyond the period give the days only when there are no
others. The average and the projection of the detail are of the period: the projection is compared
with the limit only when that is for exactly the period, and its pace counts what was spent up to today (`periodSoFar`); a
payment entered ahead is added once. The chart shows how the limit is being used up, so it begins with what was spent on its
days before the period (`limitedDaysBefore`).
The limit sheet opens for the limit that is shown when it is the only one and covers the whole period, else for the period
(`periodOfEditedLimit`). Its `LimitRequest` is made when it opens and kept in the saved state: once a limit is removed, the
reloaded budget would give other dates while the sheet closes. `budgetIn` gives it the budget as loaded for the days of the
limit, with everything spent against it and the other limits inside.

**Budget planning** (`BudgetPlanRoute`, `ui/plan`): `BudgetPlanLogic` (pure) is a port of Lampyris web's `planLogic.ts`; keep
both the same. One month at a time (the web has a table on wide windows). A cell is a `Limit` with exactly the month's
dates, or `Covered` by a limit with other dates (shown by its share, never edited: a monthly one on top would count twice).
The plan and its past months are the only place with shares by days (`proratedLimit`): it gives out the income of one month,
in which a whole limit for the year would count twelve times.
An auto-budget is announced (`auto`) and counted for periods that have not started: a monthly one as a `Limit`, another
one as the month's share in a `Covered` cell, which copying and filling leave alone. A half-year one with rollover or
adjustment is announced only for the ledger in the phone (`ownLedger`), v6.7.23 of the server fails to make it. Typed texts live in `edits` by
`cellKey`, also across months and process death. `confirm` reads the limits again (`changedElsewhere` refuses the whole
save), writes them one by one with `setBudgetLimit`, puts each stored one into the shown plan and stays busy until the plan is read again; what is not stored stays
typed in. The user's own expected income is `AppSettings.plannedIncome` (removed by signing out).

**Monthly comparison** (`MonthlyRoute`, `ui/months`): `MonthlyLogic` (pure) is a port of `monthlyLogic.ts`. One insight
request per month, kept in `MonthlyCache` until a write or a pull-to-refresh; last year is asked for only once it is shown.
The running month and the empty months before the first data are in no average or comparison. The rows of the table share
one horizontal `ScrollState`. `monthlyTarget` (ui/navigation) says where the transactions of an amount are: the category or
budget detail, the statistics opened on a row (`InsightsRoute` arguments), or a search (`TransactionSearchRoute`: the
transaction list over another screen, not its tab, so Back returns to the table).

**Year in review, payment monitor, emergency fund and balance outlook** (`YearRoute`, `RegularRoute`, `ReserveRoute`,
`OutlookRoute`; `ui/year`, `ui/regular`, `ui/reserve`, `ui/outlook`, shared parts in `ui/history`): the rules and the
examples of the tests are in `docs/OUTLOOK_NOTES.md`, the same for Lampyris web except for those marked there; change them
there first. The `*Logic`,
`PaymentSeries`, `SubscriptionPayments`, `SubscriptionSeries`, `RecurrencePayments`, `SplitPayments`, `LinkedParts`, `KnownUntil`, `Pairing`,
`RegularPayments`, `YearlyCost`, `EnteredAhead` and `PaymentMonitor` files are pure. `TransactionHistoryStore` (one in `AppContainer`)
keeps the transactions of the last 400 days and the next 90 in memory for 10 minutes; `changes` emits after it was
dropped, so these screens collect it instead of `repository.changes` and never reload the old history. `HistoryEntry` is
one split; `effect` is what it does to a set of accounts, `asPayments` puts the splits of one payment together.
`regularPayments` lists every regular payment once (recurring
transactions, subscriptions, series found by `findSeries`) as of any day, which is also how the outlook looks back. Whatever
says that a payment did not come or that nothing was spent asks `KnownUntil` first whether these days have been entered at all.
`InsightPreferences` (own DataStore, per data source, removed on sign-out) keeps the hidden payments, the unticked
accounts, the goal, what was found for the Overview and the cards closed there. `LineChart` has a `band` for the range. The
picture of the year (`YearPicture`) is drawn on a Canvas from a `YearCard`, which has no amounts, accounts or merchants; it goes through `exportDirectory` like the other
exports. "Add" in the monitor opens `SubscriptionEditorRoute.forNew(SubscriptionPrefill)`; nothing is written before it
is saved there.

**Quick search** (`QuickSearchRoute`, `ui/search`, `data/search`): `SearchCache` keeps the records until the next
write; recent items per data source in their own DataStore. A new screen of the app belongs to `SearchPage` too.
`SearchEntityKind` also covers recurrences (with the next date), templates (read from `TemplateRepository` on every
search, never cached: they change without `changes`; a pick opens `TransactionEditorRoute(templateId)`), object groups
and expense/revenue accounts (`COUNTERPARTY`, no balance, opens the account detail), as the web app's palette.

**Accent colour** (Settings → Barva, `AppSettings.accentColor`, `ui/theme/AccentColors.kt`, `ui/settings/AccentSetting.kt`):
`LAMPYRIS` keeps the brand schemes; another accent replaces the primary colours and tints the surfaces of the brand
scheme with one OKLCH hue (the same values as the web app's `theme.css`; `AccentColorsTest` checks the contrast of
every hue). Material You (`dynamicColor`) wins while it is on, and the Settings item says so. The widget follows the
accent (`brandColors`). **Language flags** (`LanguageFlag`, drawn on a Canvas: emoji flags are not on every phone):
the onboarding shows the languages as flag radio buttons (`LanguageFlags`), the language dialog and item show them
beside the names.

```kotlin
// ui/statements
@Composable fun StatementImportScreen(onBack: () -> Unit, onOpenTransaction: (String) -> Unit,
    onOpenAccount: (String) -> Unit, onOpenMailSettings: () -> Unit,
    onReconcile: (accountId: String, period: Period, closing: BigDecimal) -> Unit, startWithMail: Boolean = false,
    newAccount: NewAccount = NewAccount())
@Composable fun MailSettingsScreen(onBack: () -> Unit)
// ui/receipts
@Composable fun ReceiptsScreen(onBack: () -> Unit, onOpenTransaction: (String) -> Unit, onOpenPlus: () -> Unit,
    newAccount: NewAccount = NewAccount())
// ui/reconcile
@Composable fun ReconcileScreen(accountId: String, onBack: () -> Unit, onOpenTransaction: (String) -> Unit,
    initialPeriod: Period? = null, initialClosing: BigDecimal? = null)
// ui/accounts: AccountDetailScreen (+ onReconcile); the PDF overview from the quick search: AppContainer.pdfExportRequests
// ui/plan
@Composable fun BudgetPlanScreen(onBack: () -> Unit, onAddBudget: () -> Unit)
// ui/months
@Composable fun MonthlyScreen(onBack: () -> Unit, onOpenTransactions: (rows: MonthlyRows, row: MonthlyRow, period: Period) -> Unit,
    offers: PlusOffers)
// ui/year, ui/regular, ui/reserve, ui/outlook
@Composable fun YearScreen(onBack: () -> Unit, onOpenCategory: (categoryId: String, period: Period) -> Unit,
    onOpenMerchant: (merchant: NamedAmount, period: Period) -> Unit, onOpenTransaction: (transactionId: String) -> Unit,
    offers: PlusOffers)
@Composable fun PaymentMonitorScreen(onBack: () -> Unit, onAddSubscription: ((PaymentSeries) -> Unit)?, offers: PlusOffers)
@Composable fun ReserveScreen(onBack: () -> Unit, offers: PlusOffers)
@Composable fun OutlookScreen(onBack: () -> Unit, onAddIncome: () -> Unit, offers: PlusOffers)
// ui/plus
@Composable internal fun PlusScreen(onBack: () -> Unit, links: PlusLinks)
@Composable internal fun PlusAiScreen(onBack: () -> Unit, onReady: () -> Unit)
// ui/dashboard: DashboardScreen (+ onOpenPaymentMonitor, onOpenYear); ui/more: MoreScreen (+ onOpenPlus); ui/settings: SettingsScreen (+ onOpenPlus)
// ui/subscriptions: SubscriptionsScreen (+ onOpenMonitor), SubscriptionEditorScreen (+ prefill)
// ui/transactions: TransactionsScreen (+ onBack)
// ui/insights: InsightsScreen (+ initialMode, initialPeriod, initialSelection); ui/budgets: BudgetsScreen (+ onOpenPlan)
// ui/dashboard (+ onOpenSearch), ui/more (+ onOpenStatementImport, onOpenReceipts, onOpenMonthly, onOpenBudgetPlan,
// onOpenYear, onOpenOutlook, onOpenReserve, onOpenPaymentMonitor),
// ui/settings (+ onOpenMailStatements)
```

String prefixes: `import_`, `imap_`, `receipts_`, `search_`, `reconcile_`, `report_`, `pdf_`, `plan_`, `months_`,
`year_`, `regular_`, `reserve_`, `outlook_`.
