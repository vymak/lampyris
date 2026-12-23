package cz.vymak.lampyris.ui.settings

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyOff
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.BuildConfig
import cz.vymak.lampyris.R
import cz.vymak.lampyris.billing.AiUnlockState
import cz.vymak.lampyris.billing.PurchaseProblem
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.AccentColor
import cz.vymak.lampyris.domain.AppLockDelay
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.ServerInfo
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.payments.PaymentCapture
import cz.vymak.lampyris.payments.PaymentCaptureSettings
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.AccountTypeIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.LoadingState
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.errorTitle
import cz.vymak.lampyris.ui.format.formatTime
import cz.vymak.lampyris.ui.local.LocalDataSection
import cz.vymak.lampyris.ui.lock.isDeviceLockAvailable
import cz.vymak.lampyris.ui.lock.rememberDeviceConfirmation
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountSmall
import java.math.BigDecimal
import kotlinx.coroutines.launch

/**
 * App settings: appearance, privacy, default account, AI (Google AI Studio key for reading receipts), connection
 * (sign out / leave demo) and app version.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onSignedOut: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenPayments: () -> Unit,
    onOpenMailStatements: () -> Unit,
    openAtAi: Boolean = false,
) {
    val container = LocalAppContainer.current
    val viewModel: SettingsViewModel = viewModel {
        SettingsViewModel(container.settingsRepository, container.repository, container::signOut)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val notificationSettings by container.notifications.settings.collectAsStateWithLifecycle(initialValue = null)
    val paymentSettings by container.payments.settings.collectAsStateWithLifecycle(initialValue = null)
    val aiViewModel: AiSettingsViewModel = viewModel { AiSettingsViewModel(container.ai, container.aiUnlock) }
    val aiState by aiViewModel.state.collectAsStateWithLifecycle()
    val aiActions = remember(aiViewModel) { AiSettingsActions.from(aiViewModel) }

    // Screen lock can be set up in system settings while the app is in background: re-check on every resume.
    val context = LocalContext.current
    var appLockAvailable by remember { mutableStateOf(isAppLockAvailable(context)) }
    // Notification access and Lampyris notifications can be changed there too.
    var paymentsBlocked by remember { mutableStateOf(isPaymentCaptureBlocked(container.payments)) }
    LifecycleResumeEffect(context) {
        appLockAvailable = isAppLockAvailable(context)
        paymentsBlocked = isPaymentCaptureBlocked(container.payments)
        onPauseOrDispose { }
    }

    // Turning the lock off needs the same verification as unlocking: an unlocked phone in another hand is not enough.
    val confirmAppLockOff = rememberDeviceConfirmation(
        title = stringResource(R.string.settings_app_lock_off_prompt),
        subtitle = stringResource(R.string.lock_prompt_subtitle),
        onConfirmed = { viewModel.setAppLock(false) },
    )
    // A longer delay weakens the lock too: the same verification. A shorter one is set at once.
    var pendingLockDelay by remember { mutableStateOf<AppLockDelay?>(null) }
    val confirmLongerLockDelay = rememberDeviceConfirmation(
        title = stringResource(R.string.settings_app_lock_delay_prompt),
        subtitle = stringResource(R.string.lock_prompt_subtitle),
        onConfirmed = {
            pendingLockDelay?.let(viewModel::setAppLockDelay)
            pendingLockDelay = null
        },
    )
    val watchScope = rememberCoroutineScope()
    // Amounts on the watch despite the lock: the same verification, the watch has no lock of its own.
    val confirmWatchAmounts = rememberDeviceConfirmation(
        title = stringResource(R.string.settings_watch_amounts_with_lock_prompt),
        subtitle = stringResource(R.string.lock_prompt_subtitle),
        onConfirmed = {
            watchScope.launch { runCatching { container.settingsRepository.setWearAmountsWithLock(true) } }
        },
    )

    val currentOnSignedOut by rememberUpdatedState(onSignedOut)
    LaunchedEffect(state.signedOut) {
        if (state.signedOut) {
            viewModel.signOutHandled()
            currentOnSignedOut()
        }
    }

    var headersOpen by rememberSaveable { mutableStateOf(false) }
    // The sheet can show the stored values (service tokens of a gateway): an unlocked phone in another hand is not
    // enough to read them.
    val confirmOpenHeaders = rememberDeviceConfirmation(
        title = stringResource(R.string.settings_headers_title),
        subtitle = stringResource(R.string.lock_prompt_subtitle),
        onConfirmed = { headersOpen = true },
    )
    // The Watch section shows only while a paired watch has the Lampyris app.
    val watchAvailable by produceState(initialValue = false, container) { value = container.wearSync.hasWatch() }
    SettingsContent(
        state = state,
        aiState = aiState,
        aiActions = aiActions,
        appVersion = BuildConfig.VERSION_NAME,
        dynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
        appLockAvailable = appLockAvailable,
        onBack = onBack,
        onThemeModeChange = viewModel::setThemeMode,
        onDynamicColorChange = viewModel::setDynamicColor,
        onAccentColorChange = viewModel::setAccentColor,
        onAppLockChange = { enabled -> if (enabled) viewModel.setAppLock(true) else confirmAppLockOff() },
        onAppLockDelayChange = { delay ->
            if (delay.millis > (state.settings?.appLockDelay ?: AppLockDelay.ONE_MINUTE).millis) {
                pendingLockDelay = delay
                confirmLongerLockDelay()
            } else {
                viewModel.setAppLockDelay(delay)
            }
        },
        onHideAmountsChange = viewModel::setHideAmounts,
        onDefaultAccountChange = viewModel::setDefaultAccount,
        onRetryAccounts = viewModel::loadAccounts,
        onRetryServerInfo = viewModel::loadServerInfo,
        onSignOut = viewModel::signOut,
        onMessageShown = viewModel::messageShown,
        notificationPrefs = notificationSettings?.prefs,
        onOpenNotifications = onOpenNotifications,
        paymentSettings = paymentSettings,
        paymentsBlocked = paymentsBlocked,
        onOpenPayments = onOpenPayments,
        onOpenMailStatements = onOpenMailStatements,
        onOpenCustomHeaders = confirmOpenHeaders,
        watchAvailable = watchAvailable,
        onWearSyncChange = { enabled -> watchScope.launch { runCatching { container.settingsRepository.setWearSync(enabled) } } },
        onWearAmountsWithLockChange = { enabled ->
            if (enabled) {
                confirmWatchAmounts()
            } else {
                watchScope.launch { runCatching { container.settingsRepository.setWearAmountsWithLock(false) } }
            }
        },
        openAtAi = openAtAi,
        localDataSection = { LocalDataSection(onDeleted = onSignedOut) },
    )
    if (headersOpen) {
        CustomHeadersSheet(onDismiss = { headersOpen = false })
    }
}

/** Payments from notifications cannot work: no notification access or Lampyris notifications off. */
private fun isPaymentCaptureBlocked(payments: PaymentCapture): Boolean = !payments.hasAccess() || !payments.canOffer()

/**
 * Biometrics or a device credential (PIN, pattern, password) that the app lock can use. Same rule as the lock
 * itself ([isDeviceLockAvailable] with [cz.vymak.lampyris.ui.lock.appLockAuthenticators]).
 */
private fun isAppLockAvailable(context: Context): Boolean = isDeviceLockAvailable(context)

/** Stateless settings screen (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsContent(
    state: SettingsUiState,
    aiState: AiSettingsUiState,
    aiActions: AiSettingsActions,
    appVersion: String,
    dynamicColorSupported: Boolean,
    appLockAvailable: Boolean,
    onBack: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onAppLockChange: (Boolean) -> Unit,
    onHideAmountsChange: (Boolean) -> Unit,
    onDefaultAccountChange: (String?) -> Unit,
    onRetryAccounts: () -> Unit,
    onRetryServerInfo: () -> Unit,
    onSignOut: () -> Unit,
    onMessageShown: () -> Unit,
    modifier: Modifier = Modifier,
    onAccentColorChange: (AccentColor) -> Unit = {},
    notificationPrefs: NotificationPrefs? = null,
    onOpenNotifications: () -> Unit = {},
    paymentSettings: PaymentCaptureSettings? = null,
    paymentsBlocked: Boolean = false,
    onOpenPayments: () -> Unit = {},
    onOpenMailStatements: () -> Unit = {},
    onOpenCustomHeaders: () -> Unit = {},
    watchAvailable: Boolean = false,
    onWearSyncChange: (Boolean) -> Unit = {},
    onWearAmountsWithLockChange: (Boolean) -> Unit = {},
    openAtAi: Boolean = false,
    onAppLockDelayChange: (AppLockDelay) -> Unit = {},
    localDataSection: @Composable () -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val openInBrowser: (String) -> Unit = { url ->
        // Throws when no app can open the URL (no browser installed or all disabled).
        runCatching { uriHandler.openUri(url) }.onFailure {
            scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.settings_browser_unavailable)) }
        }
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(errorMessage(resources, message))
        onMessageShown()
    }
    LaunchedEffect(aiState.message) {
        val message = aiState.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(aiErrorMessage(resources, message))
        aiActions.onMessageShown()
    }
    LaunchedEffect(aiState.event) {
        val event = aiState.event ?: return@LaunchedEffect
        val text = when (event) {
            AiSettingsEvent.KeySaved -> resources.getString(R.string.ai_snackbar_key_saved)
            is AiSettingsEvent.ModelChanged -> resources.getString(R.string.ai_snackbar_model_changed, event.displayName)
            AiSettingsEvent.KeyRemoved -> resources.getString(R.string.ai_snackbar_key_removed)
            AiSettingsEvent.Unlocked -> resources.getString(R.string.ai_snackbar_unlocked)
        }
        snackbarHostState.showSnackbar(text)
        aiActions.onEventShown()
    }
    LaunchedEffect(aiState.purchaseProblem) {
        val problem = aiState.purchaseProblem ?: return@LaunchedEffect
        val text = when (problem) {
            PurchaseProblem.NOT_AVAILABLE -> resources.getString(R.string.ai_unlock_problem_not_available)
            PurchaseProblem.NETWORK -> resources.getString(R.string.ai_unlock_problem_network)
            PurchaseProblem.FAILED -> resources.getString(R.string.ai_unlock_problem_failed)
        }
        snackbarHostState.showSnackbar(text)
        aiActions.onPurchaseProblemShown()
    }

    var showThemeDialog by rememberSaveable { mutableStateOf(false) }
    var showAccentDialog by rememberSaveable { mutableStateOf(false) }
    var showLockDelayDialog by rememberSaveable { mutableStateOf(false) }
    var showAccountDialog by rememberSaveable { mutableStateOf(false) }
    var showSignOutDialog by rememberSaveable { mutableStateOf(false) }
    var showRemoveAiKeyDialog by rememberSaveable { mutableStateOf(false) }
    var showAiConsentDialog by rememberSaveable { mutableStateOf(false) }
    var showTextEntryConsentDialog by rememberSaveable { mutableStateOf(false) }
    var showChatConsentDialog by rememberSaveable { mutableStateOf(false) }
    var showImportConsentDialog by rememberSaveable { mutableStateOf(false) }
    var showMailConsentDialog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.common_settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Crossfade(
            targetState = state.settings != null,
            label = "settingsContent",
        ) { ready ->
            val settings = state.settings
            if (!ready || settings == null) {
                LoadingState(modifier = Modifier.padding(innerPadding))
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    SettingsList(
                        settings = settings,
                        state = state,
                        contentPadding = innerPadding,
                        openAtAi = openAtAi,
                        appVersion = appVersion,
                        dynamicColorSupported = dynamicColorSupported,
                        appLockAvailable = appLockAvailable,
                        onThemeClick = { showThemeDialog = true },
                        onAccentClick = { showAccentDialog = true },
                        onDynamicColorChange = onDynamicColorChange,
                        onAppLockChange = onAppLockChange,
                        onAppLockDelayClick = { showLockDelayDialog = true },
                        onHideAmountsChange = onHideAmountsChange,
                        onDefaultAccountClick = {
                            if (state.accounts is LoadState.Error) onRetryAccounts()
                            showAccountDialog = true
                        },
                        onRetryServerInfo = onRetryServerInfo,
                        onOpenInBrowser = openInBrowser,
                        onSignOutClick = { showSignOutDialog = true },
                        onLeaveDemo = onSignOut,
                        notificationPrefs = notificationPrefs,
                        onOpenNotifications = onOpenNotifications,
                        paymentSettings = paymentSettings,
                        paymentsBlocked = paymentsBlocked,
                        onOpenPayments = onOpenPayments,
        onOpenMailStatements = onOpenMailStatements,
                        onOpenCustomHeaders = onOpenCustomHeaders,
                        watchAvailable = watchAvailable,
                        onWearSyncChange = onWearSyncChange,
                        onWearAmountsWithLockChange = onWearAmountsWithLockChange,
                        localDataSection = localDataSection,
            aiSection = {
                            AiSettingsSection(
                                settings = aiState.settings,
                                unlock = aiState.unlock,
                                purchasing = aiState.purchasing,
                                canLockForTesting = aiState.canLockForTesting,
                                removing = aiState.removing,
                                onPurchase = { activity?.let(aiActions.onPurchase) },
                                onRetryUnlock = aiActions.onRetryUnlock,
                                onLockForTesting = aiActions.onLockForTesting,
                                onAddKey = aiActions.onAddKey,
                                onChangeModel = aiActions.onChangeModel,
                                onRemoveKeyClick = { showRemoveAiKeyDialog = true },
                                onConsentChange = { given ->
                                    // Turning it on shows the data-use notice first; off takes effect at once.
                                    if (given) showAiConsentDialog = true else aiActions.onConsentChange(false)
                                },
                                onTextEntryConsentChange = { given ->
                                    if (given) showTextEntryConsentDialog = true else aiActions.onTextEntryConsentChange(false)
                                },
                                onChatConsentChange = { given ->
                                    if (given) showChatConsentDialog = true else aiActions.onChatConsentChange(false)
                                },
                                onImportConsentChange = { given ->
                                    if (given) showImportConsentDialog = true else aiActions.onImportConsentChange(false)
                                },
                                onMailConsentChange = { given ->
                                    if (given) showMailConsentDialog = true else aiActions.onMailConsentChange(false)
                                },
                                onAutoExtractSharedChange = aiActions.onAutoExtractSharedChange,
                                onOpenInBrowser = openInBrowser,
                            )
                        },
                        modifier = Modifier.widthIn(max = 720.dp),
                    )
                }
            }
        }
    }

    val settings = state.settings
    if (showThemeDialog && settings != null) {
        ThemeModeDialog(
            current = settings.themeMode,
            onSelect = { mode ->
                showThemeDialog = false
                onThemeModeChange(mode)
            },
            onDismiss = { showThemeDialog = false },
        )
    }
    if (showAccentDialog && settings != null) {
        AccentColorDialog(
            current = settings.accentColor,
            dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
            onSelect = onAccentColorChange,
            onDismiss = { showAccentDialog = false },
        )
    }
    if (showLockDelayDialog && settings != null) {
        AppLockDelayDialog(
            current = settings.appLockDelay,
            onSelect = { delay ->
                showLockDelayDialog = false
                if (delay != settings.appLockDelay) onAppLockDelayChange(delay)
            },
            onDismiss = { showLockDelayDialog = false },
        )
    }
    if (showAccountDialog && settings != null) {
        DefaultAccountDialog(
            selectedId = settings.defaultAccountId,
            accounts = state.accounts,
            onSelect = { id ->
                showAccountDialog = false
                onDefaultAccountChange(id)
            },
            onRetry = onRetryAccounts,
            onDismiss = { showAccountDialog = false },
        )
    }
    aiState.sheet?.let { sheet ->
        AiKeySheet(
            sheet = sheet,
            currentModelId = aiState.settings?.modelId,
            actions = aiActions,
            onOpenInBrowser = openInBrowser,
        )
    }
    if (showRemoveAiKeyDialog) {
        ConfirmDialog(
            title = stringResource(R.string.ai_remove_title),
            text = stringResource(R.string.ai_remove_text),
            confirmLabel = stringResource(R.string.ai_remove_confirm),
            onConfirm = {
                showRemoveAiKeyDialog = false
                aiActions.onRemoveKey()
            },
            onDismiss = { showRemoveAiKeyDialog = false },
            destructive = true,
            icon = Icons.Rounded.KeyOff,
        )
    }
    if (showAiConsentDialog) {
        AiConsentDialog(
            onAgree = {
                showAiConsentDialog = false
                aiActions.onConsentChange(true)
            },
            onDismiss = { showAiConsentDialog = false },
        )
    }
    if (showTextEntryConsentDialog) {
        AiTextEntryConsentDialog(
            onAgree = {
                showTextEntryConsentDialog = false
                aiActions.onTextEntryConsentChange(true)
            },
            onDismiss = { showTextEntryConsentDialog = false },
        )
    }
    if (showChatConsentDialog) {
        AiChatConsentDialog(
            onAgree = {
                showChatConsentDialog = false
                aiActions.onChatConsentChange(true)
            },
            onDismiss = { showChatConsentDialog = false },
        )
    }
    if (showImportConsentDialog) {
        AiImportConsentDialog(
            onAgree = {
                showImportConsentDialog = false
                aiActions.onImportConsentChange(true)
            },
            onDismiss = { showImportConsentDialog = false },
        )
    }
    if (showMailConsentDialog) {
        AiMailConsentDialog(
            onAgree = {
                showMailConsentDialog = false
                aiActions.onMailConsentChange(true)
            },
            onDismiss = { showMailConsentDialog = false },
        )
    }
    if (showSignOutDialog) {
        ConfirmDialog(
            title = stringResource(R.string.settings_sign_out_title),
            text = stringResource(R.string.settings_sign_out_text),
            confirmLabel = stringResource(R.string.settings_sign_out),
            onConfirm = {
                showSignOutDialog = false
                onSignOut()
            },
            onDismiss = { showSignOutDialog = false },
            destructive = true,
            icon = Icons.AutoMirrored.Rounded.Logout,
        )
    }
}

@Composable
private fun SettingsList(
    settings: AppSettings,
    state: SettingsUiState,
    contentPadding: PaddingValues,
    openAtAi: Boolean,
    appVersion: String,
    dynamicColorSupported: Boolean,
    appLockAvailable: Boolean,
    onThemeClick: () -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onAppLockChange: (Boolean) -> Unit,
    onAppLockDelayClick: () -> Unit,
    onHideAmountsChange: (Boolean) -> Unit,
    onDefaultAccountClick: () -> Unit,
    onRetryServerInfo: () -> Unit,
    onOpenInBrowser: (url: String) -> Unit,
    onSignOutClick: () -> Unit,
    onLeaveDemo: () -> Unit,
    notificationPrefs: NotificationPrefs?,
    onOpenNotifications: () -> Unit,
    paymentSettings: PaymentCaptureSettings?,
    paymentsBlocked: Boolean,
    onOpenPayments: () -> Unit,
    onOpenMailStatements: () -> Unit,
    aiSection: @Composable () -> Unit,
    localDataSection: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onAccentClick: () -> Unit = {},
    onOpenCustomHeaders: () -> Unit = {},
    watchAvailable: Boolean = false,
    onWearSyncChange: (Boolean) -> Unit = {},
    onWearAmountsWithLockChange: (Boolean) -> Unit = {},
) {
    val layoutDirection = LocalLayoutDirection.current
    val listState = rememberLazyListState()
    // Opened from the AI offer: start at the AI section, once (not again after rotation or coming back).
    var scrolledToAi by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openAtAi) {
        if (!openAtAi || scrolledToAi) return@LaunchedEffect
        scrolledToAi = true
        // The items before "ai" below: the offline data (only in that mode), appearance, privacy and, with a data source,
        // transactions, notifications and the watch. Later inserts above it keep "ai" in place (the list follows the
        // first visible key).
        val connected = settings.connectionMode != ConnectionMode.NONE
        val offline = settings.connectionMode == ConnectionMode.LOCAL
        val aiIndex = 2 + (if (offline) 1 else 0) + (if (connected) 2 else 0) + (if (connected && watchAvailable) 1 else 0)
        listState.scrollToItem(aiIndex)
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        // Insets from the Scaffold (top bar, navigation bar) plus our own margins; the list scrolls edge-to-edge.
        contentPadding = PaddingValues(
            start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
            end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 32.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        // First: More warns here about a missing backup, and nothing else in Settings can cost the user the data.
        if (settings.connectionMode == ConnectionMode.LOCAL) item(key = "local_data") {
            SettingsSection(title = stringResource(R.string.local_section)) { localDataSection() }
        }

        item(key = "appearance") {
            SettingsSection(title = stringResource(R.string.settings_section_appearance)) {
                LanguageSettingsItem()
                SettingsItem(
                    title = stringResource(R.string.settings_theme),
                    icon = themeIcon(settings.themeMode),
                    supporting = stringResource(themeLabelRes(settings.themeMode)),
                    onClick = onThemeClick,
                )
                // The wallpaper's colours (Material You) win over the accent while they are on.
                val wallpaper = dynamicColorSupported && settings.dynamicColor
                SettingsItem(
                    title = stringResource(R.string.settings_accent),
                    icon = Icons.Rounded.Palette,
                    supporting = stringResource(
                        if (wallpaper) R.string.settings_accent_dynamic_on else accentLabelRes(settings.accentColor),
                    ),
                    enabled = !wallpaper,
                    onClick = onAccentClick,
                )
                if (dynamicColorSupported) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_dynamic_color),
                        icon = Icons.Rounded.Wallpaper,
                        supporting = stringResource(R.string.settings_dynamic_color_supporting),
                        checked = settings.dynamicColor,
                        onCheckedChange = onDynamicColorChange,
                    )
                }
            }
        }

        item(key = "privacy") {
            SettingsSection(title = stringResource(R.string.settings_section_privacy)) {
                // Stays switchable while on, so a lock without a screen lock can still be turned off.
                val lockEnabled = appLockAvailable || settings.appLock
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_app_lock),
                    icon = Icons.Rounded.Fingerprint,
                    supporting = stringResource(
                        when {
                            !appLockAvailable -> R.string.settings_app_lock_unavailable
                            // Android 8–12 can hide the app from Recents only with FLAG_SECURE (see HideFromRecents).
                            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> R.string.settings_app_lock_supporting_secure
                            else -> R.string.settings_app_lock_supporting
                        },
                    ),
                    checked = settings.appLock,
                    onCheckedChange = onAppLockChange,
                    enabled = lockEnabled,
                )
                if (settings.appLock) {
                    SettingsItem(
                        title = stringResource(R.string.settings_app_lock_delay),
                        icon = Icons.Rounded.Timer,
                        supporting = stringResource(appLockDelayLabelRes(settings.appLockDelay)),
                        onClick = onAppLockDelayClick,
                    )
                }
                SettingsSwitchItem(
                    title = stringResource(R.string.common_hide_amounts),
                    icon = Icons.Rounded.VisibilityOff,
                    supporting = stringResource(R.string.settings_hide_amounts_supporting),
                    checked = settings.hideAmounts,
                    onCheckedChange = onHideAmountsChange,
                )
            }
        }

        if (settings.connectionMode != ConnectionMode.NONE) {
            item(key = "transactions") {
                SettingsSection(title = stringResource(R.string.common_transactions)) {
                    SettingsItem(
                        title = stringResource(R.string.settings_default_account),
                        icon = Icons.Rounded.AccountBalanceWallet,
                        supporting = defaultAccountLabel(settings.defaultAccountId, state.accounts),
                        onClick = onDefaultAccountClick,
                    )
                    SettingsItem(
                        title = stringResource(R.string.imap_section),
                        icon = Icons.Rounded.Email,
                        supporting = stringResource(R.string.imap_setup_supporting),
                        onClick = onOpenMailStatements,
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                            )
                        },
                    )
                }
            }
            item(key = "notifications") {
                SettingsSection(title = stringResource(R.string.notif_settings_title)) {
                    SettingsItem(
                        title = stringResource(R.string.notif_settings_entry),
                        icon = Icons.Rounded.Notifications,
                        supporting = notificationSummary(notificationPrefs),
                        onClick = onOpenNotifications,
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                            )
                        },
                    )
                    SettingsItem(
                        title = stringResource(R.string.payments_title),
                        icon = Icons.Rounded.CreditCard,
                        supporting = paymentSummary(paymentSettings, paymentsBlocked),
                        onClick = onOpenPayments,
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                            )
                        },
                    )
                }
            }
            // Only while a paired watch has the Lampyris app (wear/).
            if (watchAvailable) {
                item(key = "watch") {
                    SettingsSection(title = stringResource(R.string.settings_section_watch)) {
                        SettingsSwitchItem(
                            title = stringResource(R.string.settings_watch_sync),
                            icon = Icons.Rounded.Watch,
                            supporting = stringResource(R.string.settings_watch_sync_supporting),
                            checked = settings.wearSync,
                            onCheckedChange = onWearSyncChange,
                        )
                        // Only with the app lock on: without it the amounts go to the watch anyway.
                        if (settings.appLock) {
                            SettingsSwitchItem(
                                title = stringResource(R.string.settings_watch_amounts_with_lock),
                                icon = Icons.Rounded.LockOpen,
                                supporting = stringResource(R.string.settings_watch_amounts_with_lock_supporting),
                                checked = settings.wearAmountsWithLock,
                                onCheckedChange = onWearAmountsWithLockChange,
                                enabled = settings.wearSync,
                            )
                        }
                    }
                }
            }
        }

        // Independent of the Firefly III connection: works with a server and in demo mode.
        item(key = "ai") { aiSection() }

        if (settings.connectionMode != ConnectionMode.LOCAL) item(key = "connection") {
            SettingsSection(title = stringResource(R.string.settings_section_connection)) {
                when (settings.connectionMode) {
                    ConnectionMode.SERVER -> ServerConnectionItems(
                        serverUrl = settings.serverUrl,
                        serverInfo = state.serverInfo,
                        signingOut = state.signingOut,
                        onRetryServerInfo = onRetryServerInfo,
                        onOpenInBrowser = onOpenInBrowser,
                        onSignOutClick = onSignOutClick,
                        onOpenCustomHeaders = onOpenCustomHeaders,
                    )
                    ConnectionMode.DEMO -> {
                        SettingsItem(
                            title = stringResource(R.string.settings_demo_title),
                            icon = Icons.Rounded.Science,
                            supporting = stringResource(R.string.settings_demo_text),
                            iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            iconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        ConnectServerItem(signingOut = state.signingOut, onClick = onLeaveDemo)
                    }
                    ConnectionMode.LOCAL -> Unit // above, as the first section
                    ConnectionMode.NONE -> {
                        SettingsItem(
                            title = stringResource(R.string.common_error_title_not_configured),
                            icon = Icons.Rounded.LinkOff,
                            supporting = stringResource(R.string.common_error_not_configured),
                        )
                        ConnectServerItem(signingOut = state.signingOut, onClick = onLeaveDemo)
                    }
                }
            }
        }

        item(key = "about") {
            SettingsSection(title = stringResource(R.string.settings_section_about)) {
                SettingsItem(
                    title = stringResource(R.string.settings_app_version),
                    icon = Icons.Rounded.Info,
                    supporting = "${stringResource(R.string.app_name)} $appVersion",
                )
            }
        }
    }
}

@Composable
private fun ServerConnectionItems(
    serverUrl: String?,
    serverInfo: LoadState<ServerInfo>,
    signingOut: Boolean,
    onRetryServerInfo: () -> Unit,
    onOpenInBrowser: (url: String) -> Unit,
    onSignOutClick: () -> Unit,
    onOpenCustomHeaders: () -> Unit,
) {
    if (serverUrl != null) {
        SettingsItem(
            title = stringResource(R.string.settings_server_url),
            icon = Icons.Rounded.Dns,
            supporting = serverUrl,
        )
    }
    when (serverInfo) {
        LoadState.Loading -> SettingsItem(
            title = stringResource(R.string.settings_server_version),
            icon = Icons.Rounded.NewReleases,
            supporting = stringResource(R.string.common_loading),
        )
        is LoadState.Error -> SettingsItem(
            title = stringResource(R.string.settings_server_version),
            icon = Icons.Rounded.NewReleases,
            supporting = stringResource(R.string.settings_server_info_error),
            trailing = {
                IconButton(onClick = onRetryServerInfo) {
                    Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.common_retry))
                }
            },
        )
        is LoadState.Success -> {
            SettingsItem(
                title = stringResource(R.string.settings_server_version),
                icon = Icons.Rounded.NewReleases,
                supporting = stringResource(
                    R.string.settings_server_version_value,
                    serverInfo.data.version,
                    serverInfo.data.apiVersion,
                ),
            )
            val email = serverInfo.data.userEmail
            if (!email.isNullOrBlank()) {
                SettingsItem(
                    title = stringResource(R.string.settings_user),
                    icon = Icons.Rounded.Person,
                    supporting = email,
                )
            }
        }
    }
    SettingsItem(
        title = stringResource(R.string.settings_headers_title),
        icon = Icons.Rounded.VpnKey,
        supporting = stringResource(R.string.settings_headers_supporting),
        onClick = onOpenCustomHeaders,
        enabled = !signingOut,
    )
    if (serverUrl != null) {
        // Informational: tokens are created and revoked in the web UI; the app only stores one. Replacing it means
        // signing out below and pasting the new token in onboarding.
        SettingsItem(
            title = stringResource(R.string.settings_manage_token),
            icon = Icons.Rounded.Key,
            supporting = stringResource(R.string.settings_manage_token_supporting),
            onClick = { onOpenInBrowser(tokenPageUrl(serverUrl)) },
            onClickLabel = stringResource(R.string.settings_manage_token_open),
            enabled = !signingOut,
            iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
            iconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            trailing = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null) },
        )
    }
    SettingsItem(
        title = stringResource(if (signingOut) R.string.settings_signing_out else R.string.settings_sign_out),
        icon = Icons.AutoMirrored.Rounded.Logout,
        onClick = onSignOutClick,
        enabled = !signingOut,
        titleColor = MaterialTheme.colorScheme.error,
        iconContainerColor = MaterialTheme.colorScheme.errorContainer,
        iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
        trailing = if (signingOut) {
            { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
        } else {
            null
        },
    )
}

/**
 * The server's "Remote access and tokens" page (Firefly III 6.7: Options > Profile, route `GET /profile/oauth`), where
 * Personal Access Tokens are created and revoked. [serverUrl] is the normalized base URL from the settings.
 */
internal fun tokenPageUrl(serverUrl: String): String = serverUrl.trimEnd('/') + "/profile/oauth"

@Composable
private fun ConnectServerItem(signingOut: Boolean, onClick: () -> Unit) {
    SettingsItem(
        title = stringResource(R.string.settings_connect_own_server),
        icon = Icons.Rounded.AddLink,
        supporting = stringResource(R.string.settings_own_data_supporting),
        onClick = onClick,
        enabled = !signingOut,
        titleColor = MaterialTheme.colorScheme.primary,
        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        trailing = {
            if (signingOut) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
            }
        },
    )
}

@Composable
private fun defaultAccountLabel(selectedId: String?, accounts: LoadState<List<Account>>): String {
    if (selectedId == null) return stringResource(R.string.settings_default_account_none)
    return when (accounts) {
        LoadState.Loading -> stringResource(R.string.common_loading)
        is LoadState.Error -> errorTitle(accounts.error)
        is LoadState.Success -> accounts.data.firstOrNull { it.id == selectedId }?.name
            ?: stringResource(R.string.settings_default_account_missing)
    }
}

/** Options of the theme dialog: dark (the default) first. */
private val ThemeDialogOrder = listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.SYSTEM)

private fun themeLabelRes(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.settings_theme_system
    ThemeMode.LIGHT -> R.string.settings_theme_light
    ThemeMode.DARK -> R.string.settings_theme_dark
}

private fun themeIcon(mode: ThemeMode): ImageVector = when (mode) {
    ThemeMode.SYSTEM -> Icons.Rounded.BrightnessAuto
    ThemeMode.LIGHT -> Icons.Rounded.LightMode
    ThemeMode.DARK -> Icons.Rounded.DarkMode
}

@Composable
private fun ThemeModeDialog(
    current: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Palette, contentDescription = null) },
        title = { Text(stringResource(R.string.settings_theme)) },
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                ThemeDialogOrder.forEach { mode ->
                    RadioRow(
                        selected = mode == current,
                        onClick = { onSelect(mode) },
                    ) {
                        Icon(
                            imageVector = themeIcon(mode),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = stringResource(
                                if (mode == ThemeMode.DARK) R.string.settings_theme_dark_default else themeLabelRes(mode),
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

private fun appLockDelayLabelRes(delay: AppLockDelay): Int = when (delay) {
    AppLockDelay.IMMEDIATELY -> R.string.settings_app_lock_delay_immediately
    AppLockDelay.ONE_MINUTE -> R.string.settings_app_lock_delay_one_minute
    AppLockDelay.FIVE_MINUTES -> R.string.settings_app_lock_delay_five_minutes
}

@Composable
private fun AppLockDelayDialog(
    current: AppLockDelay,
    onSelect: (AppLockDelay) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Timer, contentDescription = null) },
        title = { Text(stringResource(R.string.settings_app_lock_delay)) },
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                AppLockDelay.entries.forEach { delay ->
                    RadioRow(
                        selected = delay == current,
                        onClick = { onSelect(delay) },
                    ) {
                        Text(
                            text = stringResource(appLockDelayLabelRes(delay)),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
private fun DefaultAccountDialog(
    selectedId: String?,
    accounts: LoadState<List<Account>>,
    onSelect: (String?) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.AccountBalanceWallet, contentDescription = null) },
        title = { Text(stringResource(R.string.settings_default_account)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.settings_default_account_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                when (accounts) {
                    LoadState.Loading -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                    is LoadState.Error -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = errorMessage(accounts.error),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) }
                    }
                    is LoadState.Success -> Column(
                        modifier = Modifier
                            .selectableGroup()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        RadioRow(selected = selectedId == null, onClick = { onSelect(null) }) {
                            Text(
                                text = stringResource(R.string.settings_default_account_none),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                        accounts.data.forEach { account ->
                            RadioRow(selected = account.id == selectedId, onClick = { onSelect(account.id) }) {
                                AccountTypeIcon(account = account, size = 36.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = account.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    MoneyText(
                                        amount = account.balance,
                                        currency = account.currency,
                                        style = MaterialTheme.typography.amountSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (accounts.data.isEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_default_account_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** A radio option row: the whole row is the touch target (>= 56 dp) with the RadioButton role. */
@Composable
internal fun RadioRow(
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        content()
    }
}

// ---- Previews ----

private val PreviewCzk = Currency(id = "1", code = "CZK", symbol = "Kč")

private fun previewAccount(id: String, name: String, balance: String, role: String) = Account(
    id = id,
    name = name,
    type = AccountType.ASSET,
    role = role,
    currency = PreviewCzk,
    balance = BigDecimal(balance),
    balanceInPrimary = null,
    active = true,
    includeInNetWorth = true,
    accountNumber = null,
    iban = null,
    liabilityType = null,
    liabilityDirection = null,
    notes = null,
    lastActivity = null,
    order = null,
    groupTitle = null,
)

private val PreviewState = SettingsUiState(
    settings = AppSettings(
        connectionMode = ConnectionMode.SERVER,
        serverUrl = "https://firefly.example.cz",
        appLock = true,
        defaultAccountId = "1",
    ),
    accounts = LoadState.Success(
        listOf(
            previewAccount("1", "Běžný účet", "24580.50", "defaultAsset"),
            previewAccount("2", "Spořicí účet", "152000", "savingAsset"),
        ),
    ),
    serverInfo = LoadState.Success(
        ServerInfo(version = "6.7.15", apiVersion = "6.7.15", userEmail = "jana@example.cz", primaryCurrency = PreviewCzk),
    ),
)

private val PreviewAiState = AiSettingsUiState(
    settings = AiSettings(
        hasKey = true,
        modelId = "gemini-3.5-flash-lite",
        modelDisplayName = "Gemini 3.5 Flash-Lite",
        consentGiven = true,
        textEntryConsentGiven = true,
        chatConsentGiven = true,
        unlocked = true,
    ),
    unlock = AiUnlockState.Unlocked,
)

@Preview(name = "Settings", showBackground = true, heightDp = 1200)
@Composable
private fun SettingsPreview() {
    LampyrisTheme(dynamicColor = false) {
        SettingsContent(
            state = PreviewState,
            aiState = PreviewAiState,
            aiActions = AiSettingsActions.None,
            appVersion = "0.1.0",
            dynamicColorSupported = true,
            appLockAvailable = true,
            onBack = {},
            onThemeModeChange = {},
            onDynamicColorChange = {},
            onAppLockChange = {},
            onHideAmountsChange = {},
            onDefaultAccountChange = {},
            onRetryAccounts = {},
            onRetryServerInfo = {},
            onSignOut = {},
            onMessageShown = {},
        )
    }
}

@Preview(name = "Settings demo (dark)", showBackground = true, heightDp = 1200, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SettingsDemoPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        SettingsContent(
            state = PreviewState.copy(
                settings = AppSettings(connectionMode = ConnectionMode.DEMO, themeMode = ThemeMode.DARK),
            ),
            aiState = AiSettingsUiState(settings = AiSettings(), unlock = AiUnlockState.Locked("50,00 Kč")),
            aiActions = AiSettingsActions.None,
            appVersion = "0.1.0",
            dynamicColorSupported = false,
            appLockAvailable = false,
            onBack = {},
            onThemeModeChange = {},
            onDynamicColorChange = {},
            onAppLockChange = {},
            onHideAmountsChange = {},
            onDefaultAccountChange = {},
            onRetryAccounts = {},
            onRetryServerInfo = {},
            onSignOut = {},
            onMessageShown = {},
        )
    }
}

/** "Zapnuto · 2 aplikace", "Vypnuto" or a warning when it cannot work; null until the settings are read. */
@Composable
private fun paymentSummary(settings: PaymentCaptureSettings?, blocked: Boolean): String? = when {
    settings == null -> null
    !settings.enabled -> stringResource(R.string.payments_summary_off)
    blocked -> stringResource(R.string.payments_summary_blocked)
    else -> pluralStringResource(R.plurals.payments_summary_on, settings.packages.size, settings.packages.size)
}

/** "Platby, připomínka 20:00" for the kinds turned on, "Vypnuto" for none; null until the settings are read. */
@Composable
private fun notificationSummary(prefs: NotificationPrefs?): String? {
    if (prefs == null) return null
    val kinds = buildList {
        if (prefs.subscriptions) add(stringResource(R.string.notif_kind_subscriptions))
        if (prefs.budgets) add(stringResource(R.string.notif_kind_budgets))
        if (prefs.lowBalance) add(stringResource(R.string.notif_kind_low_balance))
        if (prefs.reminder) add(stringResource(R.string.notif_kind_reminder, formatTime(prefs.reminderTime)))
    }
    if (kinds.isEmpty()) return stringResource(R.string.notif_summary_off)
    return kinds.joinToString(", ").replaceFirstChar { it.titlecase() }
}
