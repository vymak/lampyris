package cz.vymak.lampyris.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.payments.PaymentCapture
import cz.vymak.lampyris.payments.PaymentCaptureSettings
import cz.vymak.lampyris.payments.PaymentNotificationListener
import cz.vymak.lampyris.ui.components.LoadingState
import cz.vymak.lampyris.ui.format.formatDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.time.Instant
import java.time.ZoneId

/** Holds [PaymentCapture]'s settings for [PaymentCaptureScreen]. */
class PaymentCaptureViewModel(private val payments: PaymentCapture) : ViewModel() {
    val settings: StateFlow<PaymentCaptureSettings?> =
        payments.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private val _sampleShown = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)

    /** Whether "Ukázat ukázkovou nabídku" could show its notification. */
    val sampleShown: SharedFlow<Boolean> = _sampleShown.asSharedFlow()

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch { payments.setEnabled(enabled) }
    }

    fun setWatched(packageName: String, watched: Boolean) {
        viewModelScope.launch { payments.setPackage(packageName, watched) }
    }

    fun showSample() {
        viewModelScope.launch { _sampleShown.tryEmit(payments.offerSample()) }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

/** An app of the launcher the user can pick. */
internal class LauncherApp(val packageName: String, val label: String, val icon: ImageBitmap?)

/**
 * Settings → Platby z oznámení: the system's notification access (with the way around Android's "restricted
 * settings" for apps installed from an APK), the switch, the apps whose notifications are read, a sample offer and
 * when a payment was last recognized. Access and the notification state are read again on every resume.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentCaptureScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val payments = container.payments
    val viewModel: PaymentCaptureViewModel = viewModel { PaymentCaptureViewModel(payments) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var hasAccess by remember { mutableStateOf(payments.hasAccess()) }
    var canOffer by remember { mutableStateOf(payments.canOffer()) }
    LifecycleResumeEffect(payments) {
        hasAccess = payments.hasAccess()
        canOffer = payments.canOffer()
        onPauseOrDispose { }
    }

    LaunchedEffect(viewModel) {
        viewModel.sampleShown.collect { shown ->
            if (!shown) snackbarHostState.showSnackbar(resources.getString(R.string.payments_sample_failed))
        }
    }

    // Turning the offers on asks for the Android 13+ notification permission first (the offers are notifications).
    // Denied (or denied for good, when Android no longer asks), the switch still turns on and the row "Oznámení jsou
    // vypnutá" below it says why no offer shows and opens the settings.
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canOffer = payments.canOffer()
        viewModel.setEnabled(true)
    }
    val onEnabledChange: (Boolean) -> Unit = { on ->
        if (on && needsPostPermission(context)) {
            requestPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.setEnabled(on)
        }
    }
    val openOrSay: (Boolean) -> Unit = { opened ->
        if (!opened) scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.notif_settings_unavailable)) }
    }

    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.payments_title)) },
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
        val current = settings
        if (current == null) {
            LoadingState(modifier = Modifier.fillMaxSize())
            return@Scaffold
        }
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
            item(key = "intro") {
                Text(
                    text = stringResource(R.string.payments_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            item(key = "access") {
                SettingsSection(title = stringResource(R.string.payments_section_access)) {
                    SettingsItem(
                        title = stringResource(R.string.payments_access_title),
                        icon = Icons.Rounded.NotificationsActive,
                        supporting = stringResource(
                            if (hasAccess) R.string.payments_access_granted else R.string.payments_access_missing,
                        ),
                        onClick = { openOrSay(openListenerSettings(context)) },
                        trailing = { Chevron() },
                    )
                    if (!hasAccess) {
                        SettingsItem(
                            title = stringResource(R.string.payments_restricted_title),
                            icon = Icons.Rounded.Info,
                            supporting = stringResource(R.string.payments_restricted_text),
                            onClick = { openOrSay(openAppInfo(context)) },
                            onClickLabel = stringResource(R.string.payments_app_info),
                            trailing = { Chevron() },
                        )
                    }
                }
            }
            item(key = "offers") {
                SettingsSection(title = stringResource(R.string.payments_section_offers)) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.payments_enabled),
                        icon = Icons.Rounded.CreditCard,
                        supporting = stringResource(R.string.payments_enabled_supporting),
                        checked = current.enabled,
                        onCheckedChange = onEnabledChange,
                    )
                    if (current.enabled && !canOffer) {
                        SettingsItem(
                            title = stringResource(R.string.notif_permission_title),
                            icon = Icons.Rounded.NotificationsOff,
                            supporting = stringResource(R.string.payments_notifications_blocked),
                            onClick = { openOrSay(openAppNotificationSettings(context)) },
                            trailing = { Chevron() },
                        )
                    }
                }
            }
            item(key = "apps") {
                SettingsSection(title = stringResource(R.string.payments_section_apps)) {
                    if (current.packages.isEmpty()) {
                        Text(
                            text = stringResource(R.string.payments_apps_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    current.packages.map { it to payments.appLabel(it) }.sortedBy { it.second.lowercase() }
                        .forEach { (packageName, label) ->
                            SettingsItem(
                                title = label,
                                icon = Icons.Rounded.Apps,
                                trailing = {
                                    IconButton(onClick = { viewModel.setWatched(packageName, false) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.payments_remove_app, label),
                                        )
                                    }
                                },
                            )
                        }
                    SettingsItem(
                        title = stringResource(R.string.payments_add_app),
                        icon = Icons.Rounded.Add,
                        onClick = { pickerOpen = true },
                    )
                }
            }
            item(key = "test") {
                SettingsSection(title = stringResource(R.string.payments_section_test)) {
                    SettingsItem(
                        title = stringResource(R.string.payments_sample),
                        icon = Icons.Rounded.Science,
                        supporting = stringResource(R.string.payments_sample_supporting),
                        onClick = viewModel::showSample,
                    )
                    Text(
                        text = lastMatchText(current, payments),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    Text(
                        text = stringResource(R.string.payments_duplicates_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }
    }

    if (pickerOpen) {
        AppPickerSheet(
            selected = settings?.packages.orEmpty(),
            onToggle = { packageName, watched -> viewModel.setWatched(packageName, watched) },
            onDismiss = { pickerOpen = false },
        )
    }
}

@Composable
private fun Chevron() {
    Icon(imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
}

@Composable
private fun lastMatchText(settings: PaymentCaptureSettings, payments: PaymentCapture): String {
    val at = settings.lastMatchAt ?: return stringResource(R.string.payments_last_none)
    val app = settings.lastMatchPackage?.let(payments::appLabel).orEmpty()
    val time = formatDateTime(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toOffsetDateTime())
    return stringResource(R.string.payments_last_match, app, time)
}

/** The launcher apps (bank, wallet) with a search; a tap adds or removes one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPickerSheet(
    selected: Set<String>,
    onToggle: (packageName: String, watched: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val apps by produceState<List<LauncherApp>?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) { launcherApps(context) }
    }
    var query by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            text = stringResource(R.string.payments_picker_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
            placeholder = { Text(stringResource(R.string.payments_picker_search)) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        val list = apps
        if (list == null) {
            Box(modifier = Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@ModalBottomSheet
        }
        val shown = list.filter { app ->
            query.isBlank() || app.label.contains(query.trim(), ignoreCase = true) ||
                app.packageName.contains(query.trim(), ignoreCase = true)
        }
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.payments_picker_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
            items(shown, key = { it.packageName }) { app ->
                val watched = app.packageName in selected
                ListItem(
                    modifier = Modifier.clickable(role = Role.Checkbox) { onToggle(app.packageName, !watched) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = {
                        val icon = app.icon
                        if (icon != null) {
                            Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(40.dp))
                        } else {
                            Icon(imageVector = Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(40.dp))
                        }
                    },
                    headlineContent = { Text(app.label) },
                    trailingContent = { Checkbox(checked = watched, onCheckedChange = null) },
                )
            }
            item(key = "bottom") { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** The launcher apps except Lampyris, by name; icons at 96 px. Blocking: call it off the main thread. */
private fun launcherApps(context: Context): List<LauncherApp> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val collator = Collator.getInstance()
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != context.packageName }
        .map { info ->
            LauncherApp(
                packageName = info.packageName,
                label = pm.getApplicationLabel(info).toString(),
                icon = runCatching { pm.getApplicationIcon(info).toBitmap(ICON_PX, ICON_PX).asImageBitmap() }.getOrNull(),
            )
        }
        .sortedWith { a, b -> collator.compare(a.label, b.label) }
}

private const val ICON_PX = 96

private fun needsPostPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED

/** The system page where Lampyris gets notification access (its own detail page on Android 11+). */
private fun openListenerSettings(context: Context): Boolean {
    val component = ComponentName(context, PaymentNotificationListener::class.java).flattenToString()
    val intents = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            add(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component),
            )
        }
        add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
    return intents.any { start(context, it) }
}

private fun openAppInfo(context: Context): Boolean =
    start(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))

private fun openAppNotificationSettings(context: Context): Boolean =
    start(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))

private fun start(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}
