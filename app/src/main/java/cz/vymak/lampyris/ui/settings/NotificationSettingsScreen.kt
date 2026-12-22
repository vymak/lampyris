package cz.vymak.lampyris.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.notifications.AndroidNotificationSink
import cz.vymak.lampyris.notifications.CheckResult
import cz.vymak.lampyris.notifications.NotificationChannelKind
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.LoadingState
import cz.vymak.lampyris.ui.components.accountIcon
import cz.vymak.lampyris.ui.editor.EditorTimePickerDialog
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatTime
import cz.vymak.lampyris.ui.format.parseAmount
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** What the system allows: notifications of the app at all, and which channels the user turned off there. */
internal data class SystemNotificationState(
    val allowed: Boolean,
    val blocked: Set<NotificationChannelKind>,
) {
    companion object {
        fun read(sink: AndroidNotificationSink) = SystemNotificationState(
            allowed = sink.appNotificationsAllowed(),
            blocked = NotificationChannelKind.entries.filter { sink.isChannelBlocked(it) }.toSet(),
        )
    }
}

/** Callbacks of [NotificationSettingsContent]. */
internal class NotificationSettingsActions(
    val onBack: () -> Unit,
    val onOpenSystemSettings: () -> Unit,
    val onSubscriptionsChange: (Boolean) -> Unit,
    val onLeadDaysChange: (Int) -> Unit,
    val onBudgetsChange: (Boolean) -> Unit,
    val onLowBalanceChange: (Boolean) -> Unit,
    val onThresholdChange: (accountId: String, amount: BigDecimal?) -> Unit,
    val onRetryAccounts: () -> Unit,
    val onCheckNow: () -> Unit,
    val onReminderChange: (Boolean) -> Unit,
    val onReminderTimeChange: (LocalTime) -> Unit,
    val onReminderSkipChange: (Boolean) -> Unit,
)

/**
 * Settings → Notifications. Turning a kind on asks for the Android 13+ notification permission first; when the system
 * does not allow notifications (permission refused, app or channel turned off) a banner leads to its settings. The
 * system state is read again on every resume, since it changes in the system settings.
 */
@Composable
fun NotificationSettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: NotificationSettingsViewModel = viewModel {
        NotificationSettingsViewModel(
            notifications = container.notifications,
            settingsRepository = container.settingsRepository,
            repository = container.repository,
            check = container.notificationCheck,
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val checking by viewModel.checking.collectAsStateWithLifecycle()
    val checkResult by viewModel.checkResult.collectAsStateWithLifecycle()
    val sink = container.notificationSink
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var system by remember { mutableStateOf(SystemNotificationState.read(sink)) }
    LifecycleResumeEffect(sink) {
        system = SystemNotificationState.read(sink)
        onPauseOrDispose { }
    }

    LaunchedEffect(checkResult) {
        val result = checkResult ?: return@LaunchedEffect
        system = SystemNotificationState.read(sink)
        val message = when (result) {
            is CheckResult.Done -> when {
                result.failed -> resources.getString(R.string.notif_check_result_failed)
                result.shown == 0 -> resources.getString(R.string.notif_check_result_none)
                else -> resources.getQuantityString(R.plurals.notif_check_result_shown, result.shown, result.shown)
            }
            CheckResult.NotificationsBlocked -> resources.getString(R.string.notif_permission_title)
            CheckResult.Disabled, CheckResult.NotConnected, CheckResult.QuietHours ->
                resources.getString(R.string.notif_check_result_none)
        }
        viewModel.checkResultShown()
        snackbarHostState.showSnackbar(message)
    }

    // The switch the user turned on while the permission dialog is open; applied only when it is granted.
    var pendingEnable by remember { mutableStateOf<(() -> Unit)?>(null) }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        system = SystemNotificationState.read(sink)
        val action = pendingEnable
        pendingEnable = null
        if (granted) {
            action?.invoke()
        } else {
            scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.notif_permission_denied)) }
        }
    }
    /** Turning a kind on: the permission first (Android 13+); turning it off needs nothing. */
    fun switch(on: Boolean, apply: (Boolean) -> Unit) {
        if (on && needsNotificationPermission(context)) {
            pendingEnable = { apply(true) }
            requestPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            apply(on)
        }
    }

    NotificationSettingsContent(
        state = state,
        accounts = accounts,
        checking = checking,
        system = system,
        snackbarHostState = snackbarHostState,
        actions = NotificationSettingsActions(
            onBack = onBack,
            onOpenSystemSettings = {
                if (!openNotificationSettings(context)) {
                    scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.notif_settings_unavailable)) }
                }
            },
            onSubscriptionsChange = { on -> switch(on, viewModel::setSubscriptions) },
            onLeadDaysChange = viewModel::setSubscriptionLeadDays,
            onBudgetsChange = { on -> switch(on, viewModel::setBudgets) },
            onLowBalanceChange = { on -> switch(on, viewModel::setLowBalance) },
            onThresholdChange = viewModel::setThreshold,
            onRetryAccounts = viewModel::loadAccounts,
            onCheckNow = viewModel::checkNow,
            onReminderChange = { on -> switch(on, viewModel::setReminder) },
            onReminderTimeChange = viewModel::setReminderTime,
            onReminderSkipChange = viewModel::setReminderSkipIfEntered,
        ),
    )
}

/** Android 13+ and the notification permission not granted yet. */
private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED

/** The system page of this app's notifications; false when no app can show it. */
private fun openNotificationSettings(context: Context): Boolean {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotificationSettingsContent(
    state: NotificationSettingsUiState?,
    accounts: LoadState<List<Account>>,
    checking: Boolean,
    system: SystemNotificationState,
    snackbarHostState: SnackbarHostState,
    actions: NotificationSettingsActions,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var showTimePicker by rememberSaveable { mutableStateOf(false) }
    var showLeadDays by rememberSaveable { mutableStateOf(false) }
    var thresholdFor by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.notif_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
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
        if (state == null) {
            LoadingState(modifier = Modifier.fillMaxSize())
            return@Scaffold
        }
        val prefs = state.prefs
        val layoutDirection = LocalLayoutDirection.current
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = innerPadding.calculateStartPadding(layoutDirection) + 16.dp,
                end = innerPadding.calculateEndPadding(layoutDirection) + 16.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (prefs.any && !system.allowed) {
                item(key = "blocked") {
                    InfoBanner(
                        title = stringResource(R.string.notif_permission_title),
                        text = stringResource(R.string.notif_permission_text),
                        icon = Icons.Rounded.NotificationsOff,
                        tone = BannerTone.Warning,
                        action = {
                            TextButton(onClick = actions.onOpenSystemSettings) {
                                Text(stringResource(R.string.notif_permission_open))
                            }
                        },
                    )
                }
            }

            item(key = "subscriptions") {
                SettingsSection(title = stringResource(R.string.notif_section_subscriptions)) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.notif_subscriptions_switch),
                        icon = Icons.Rounded.EventRepeat,
                        supporting = channelSupporting(
                            system,
                            NotificationChannelKind.SUBSCRIPTIONS,
                            stringResource(R.string.notif_subscriptions_supporting),
                            prefs.subscriptions,
                        ),
                        checked = prefs.subscriptions,
                        onCheckedChange = actions.onSubscriptionsChange,
                    )
                    SettingsItem(
                        title = stringResource(R.string.notif_lead_days),
                        icon = Icons.Rounded.CalendarMonth,
                        supporting = stringResource(leadDaysLabel(prefs.subscriptionLeadDays)),
                        onClick = { showLeadDays = true },
                        enabled = prefs.subscriptions,
                    )
                }
            }

            item(key = "budgets") {
                SettingsSection(title = stringResource(R.string.notif_section_budgets)) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.notif_budgets_switch),
                        icon = Icons.Rounded.PieChart,
                        supporting = channelSupporting(
                            system,
                            NotificationChannelKind.BUDGETS,
                            stringResource(R.string.notif_budgets_supporting),
                            prefs.budgets,
                        ),
                        checked = prefs.budgets,
                        onCheckedChange = actions.onBudgetsChange,
                    )
                }
            }

            item(key = "lowBalance") {
                SettingsSection(title = stringResource(R.string.notif_section_low_balance)) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.notif_low_balance_switch),
                        icon = Icons.Rounded.Savings,
                        supporting = channelSupporting(
                            system,
                            NotificationChannelKind.LOW_BALANCE,
                            stringResource(R.string.notif_low_balance_supporting),
                            prefs.lowBalance,
                        ),
                        checked = prefs.lowBalance,
                        onCheckedChange = actions.onLowBalanceChange,
                    )
                    if (prefs.lowBalance) {
                        ThresholdRows(
                            accounts = accounts,
                            thresholds = state.source.thresholds,
                            onAccountClick = { thresholdFor = it },
                            onRetry = actions.onRetryAccounts,
                        )
                    }
                }
            }

            item(key = "check") {
                SettingsSection(title = stringResource(R.string.notif_section_check)) {
                    SettingsItem(
                        title = stringResource(R.string.notif_check_last),
                        icon = if (state.source.lastCheckOk == false) Icons.Rounded.ErrorOutline else Icons.Rounded.History,
                        supporting = lastCheckText(state.source.lastCheck, state.source.lastCheckOk),
                    )
                    SettingsItem(
                        title = stringResource(R.string.notif_check_now),
                        icon = Icons.Rounded.Sync,
                        supporting = stringResource(R.string.notif_check_now_supporting),
                        onClick = actions.onCheckNow,
                        enabled = prefs.anyServerCheck && !checking,
                        trailing = if (checking) {
                            { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
                        } else {
                            null
                        },
                    )
                    SettingsItem(
                        title = stringResource(R.string.notif_section_check),
                        icon = if (state.connectionMode != ConnectionMode.SERVER) Icons.Rounded.Info else Icons.Rounded.CloudSync,
                        supporting = stringResource(
                            when (state.connectionMode) {
                                ConnectionMode.DEMO -> R.string.notif_check_info_demo
                                ConnectionMode.LOCAL -> R.string.local_notif_check_info
                                else -> R.string.notif_check_info
                            },
                        ),
                    )
                }
            }

            item(key = "reminder") {
                SettingsSection(title = stringResource(R.string.notif_section_reminder)) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.notif_reminder_switch),
                        icon = Icons.Rounded.NotificationsActive,
                        supporting = channelSupporting(
                            system,
                            NotificationChannelKind.REMINDER,
                            stringResource(R.string.notif_reminder_switch_supporting),
                            prefs.reminder,
                        ),
                        checked = prefs.reminder,
                        onCheckedChange = actions.onReminderChange,
                    )
                    SettingsItem(
                        title = stringResource(R.string.notif_reminder_time),
                        icon = Icons.Rounded.Schedule,
                        supporting = formatTime(prefs.reminderTime),
                        onClick = { showTimePicker = true },
                        enabled = prefs.reminder,
                    )
                    SettingsSwitchItem(
                        title = stringResource(R.string.notif_reminder_skip),
                        icon = Icons.Rounded.EditNote,
                        supporting = stringResource(R.string.notif_reminder_skip_supporting),
                        checked = prefs.reminderSkipIfEntered,
                        onCheckedChange = actions.onReminderSkipChange,
                        enabled = prefs.reminder,
                    )
                }
            }
        }

        if (showTimePicker) {
            EditorTimePickerDialog(
                initial = prefs.reminderTime,
                canClear = false,
                onDismiss = { showTimePicker = false },
                onConfirm = { time ->
                    showTimePicker = false
                    actions.onReminderTimeChange(time)
                },
                onClear = { showTimePicker = false },
            )
        }
        if (showLeadDays) {
            LeadDaysDialog(
                current = prefs.subscriptionLeadDays,
                onSelect = { days ->
                    showLeadDays = false
                    actions.onLeadDaysChange(days)
                },
                onDismiss = { showLeadDays = false },
            )
        }
        val account = thresholdFor?.let { id -> (accounts as? LoadState.Success)?.data?.firstOrNull { it.id == id } }
        if (account != null) {
            ThresholdDialog(
                account = account,
                current = state.source.thresholds[account.id],
                onSave = { amount ->
                    thresholdFor = null
                    actions.onThresholdChange(account.id, amount)
                },
                onDismiss = { thresholdFor = null },
            )
        }
    }
}

/** One row per active asset account with its threshold ("Upozornit pod 5 000 Kč" or "Nehlídá se"). */
@Composable
private fun ThresholdRows(
    accounts: LoadState<List<Account>>,
    thresholds: Map<String, BigDecimal>,
    onAccountClick: (accountId: String) -> Unit,
    onRetry: () -> Unit,
) {
    when (accounts) {
        LoadState.Loading -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        is LoadState.Error -> SettingsItem(
            title = stringResource(R.string.notif_accounts_error),
            icon = Icons.Rounded.ErrorOutline,
            supporting = stringResource(R.string.common_retry),
            onClick = onRetry,
        )
        is LoadState.Success -> if (accounts.data.isEmpty()) {
            SettingsItem(title = stringResource(R.string.notif_accounts_empty), icon = Icons.Rounded.Info)
        } else {
            accounts.data.forEach { account ->
                val threshold = thresholds[account.id]
                SettingsItem(
                    title = account.name,
                    icon = accountIcon(account),
                    supporting = if (threshold == null) {
                        stringResource(R.string.notif_threshold_none)
                    } else {
                        stringResource(R.string.notif_threshold_set, formatMoney(threshold, account.currency))
                    },
                    onClick = { onAccountClick(account.id) },
                )
            }
        }
    }
}

@Composable
private fun LeadDaysDialog(current: Int, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.CalendarMonth, contentDescription = null) },
        title = { Text(stringResource(R.string.notif_lead_days)) },
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                NotificationPrefs.LEAD_DAY_OPTIONS.forEach { days ->
                    RadioRow(selected = days == current, onClick = { onSelect(days) }) {
                        Text(text = stringResource(leadDaysLabel(days)), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** The amount below which [account] notifies, in its currency; negative amounts are fine (credit cards). */
@Composable
private fun ThresholdDialog(
    account: Account,
    current: BigDecimal?,
    onSave: (BigDecimal?) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable(account.id) { mutableStateOf(current?.stripTrailingZeros()?.toPlainString().orEmpty()) }
    var invalid by rememberSaveable(account.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(accountIcon(account), contentDescription = null) },
        title = { Text(stringResource(R.string.notif_threshold_dialog_title, account.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.notif_threshold_dialog_text))
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        invalid = false
                    },
                    label = { Text(stringResource(R.string.notif_threshold_field)) },
                    suffix = { Text(account.currency.symbol.ifBlank { account.currency.code }) },
                    isError = invalid,
                    supportingText = if (invalid) {
                        { Text(stringResource(R.string.notif_threshold_invalid)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val amount = parseAmount(text, maxFractionDigits = account.currency.decimals)
                if (amount == null) invalid = true else onSave(amount)
            }) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current != null) {
                    TextButton(onClick = { onSave(null) }) { Text(stringResource(R.string.notif_threshold_remove)) }
                    Spacer(Modifier.width(4.dp))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            }
        },
    )
}

private fun leadDaysLabel(days: Int): Int = when (days) {
    0 -> R.string.notif_lead_0
    3 -> R.string.notif_lead_3
    else -> R.string.notif_lead_1
}

/** "11. 12. 2026 14:05, v pořádku", "…, data se nepodařilo načíst" or "Zatím neproběhla". */
@Composable
private fun lastCheckText(lastCheck: Instant?, ok: Boolean?): String {
    if (lastCheck == null) return stringResource(R.string.notif_check_never)
    val local = lastCheck.atZone(ZoneId.systemDefault())
    val time = "${formatDate(local.toLocalDate())} ${formatTime(local.toLocalTime())}"
    return stringResource(if (ok == false) R.string.notif_check_last_failed else R.string.notif_check_last_ok, time)
}

/** The switch's own text, or that the user turned this kind off in the system settings while it is on here. */
@Composable
private fun channelSupporting(
    system: SystemNotificationState,
    channel: NotificationChannelKind,
    text: String,
    on: Boolean,
): String = if (on && channel in system.blocked) stringResource(R.string.notif_channel_blocked) else text
