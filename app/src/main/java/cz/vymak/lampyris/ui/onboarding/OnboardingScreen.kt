package cz.vymak.lampyris.ui.onboarding

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.HttpHeader
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ChoiceCard
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.CustomHeadersEditor
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.errorIcon
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.errorTitle
import cz.vymak.lampyris.ui.local.LocalStartSection
import cz.vymak.lampyris.ui.permissions.LocalMissingLocalNetworkPermission
import cz.vymak.lampyris.ui.permissions.LocalNetworkAddresses
import cz.vymak.lampyris.ui.permissions.LocalNetworkPermissionCard
import cz.vymak.lampyris.ui.permissions.isLocalNetworkPermissionMissing
import cz.vymak.lampyris.ui.permissions.needsLocalNetworkPermission
import cz.vymak.lampyris.ui.permissions.needsLocalNetworkPermissionResolved
import cz.vymak.lampyris.ui.permissions.rememberLocalNetworkPermission
import cz.vymak.lampyris.ui.settings.LanguageFlags
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * First start: the user chooses how to use the app. The two ways are cards of the same weight: a Firefly III server, which
 * opens the form for it (URL + Personal Access Token, tested before saving), or only this phone. The demo is below them.
 * [onConnected] is called once the server connection or demo mode has been saved.
 *
 * On Android 17+ a server in the local network (192.168.x.x, *.local, a name that resolves to a LAN address, ...)
 * needs the ACCESS_LOCAL_NETWORK permission: "Připojit" asks for it before testing the connection, and a denial is
 * explained with a way to the app settings.
 */
@Composable
fun OnboardingScreen(onConnected: () -> Unit) {
    val container = LocalAppContainer.current
    val appContext = LocalContext.current.applicationContext
    val viewModel: OnboardingViewModel = viewModel {
        OnboardingViewModel(
            connectionTester = container.connectionTester,
            settingsRepository = container.settingsRepository,
            savedState = createSavedStateHandle(),
            needsLocalNetworkPermission = { baseUrl -> needsLocalNetworkPermissionResolved(appContext, baseUrl) },
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Registered unconditionally at the screen root, so the answer is delivered after rotation too.
    val localNetwork = rememberLocalNetworkPermission(onResult = viewModel::onLocalNetworkPermissionResult)
    LaunchedEffect(state.requestLocalNetworkPermission) {
        if (state.requestLocalNetworkPermission) {
            viewModel.localNetworkPermissionRequested()
            localNetwork.request()
        }
    }
    var resumeCount by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumeCount++
        // Back from the system settings with the permission granted: the explanation is no longer needed.
        if (viewModel.state.value.localNetworkDenied && !isLocalNetworkPermissionMissing(appContext)) {
            viewModel.dismissLocalNetworkDenied()
        }
    }
    // Explains a network error (e.g. after "Přesto připojit") with the missing permission. No DNS lookup here.
    val permissionMissingForUrl = remember(state.normalizedUrl, resumeCount) {
        needsLocalNetworkPermission(appContext, state.normalizedUrl)
    }

    DisposableEffect(viewModel) {
        onDispose { viewModel.onScreenDisposed() }
    }
    val currentOnConnected by rememberUpdatedState(onConnected)
    LaunchedEffect(state.navigateNext) {
        if (state.navigateNext) {
            viewModel.navigationHandled()
            currentOnConnected()
        }
    }
    // A backup being restored switches the app to its data at the end: nothing else may be started meanwhile, not even
    // from a dialog that is still open.
    val localWork = LocalAppContainer.current.localDataWork
    val restoring by localWork.state.collectAsStateWithLifecycle()
    fun unlessRestoring(action: () -> Unit): () -> Unit = { if (!localWork.state.value.running) action() }
    OnboardingContent(
        state = state,
        blocked = restoring.running,
        onChooseServer = unlessRestoring(viewModel::chooseServer),
        onBack = viewModel::backToChoice,
        onUrlChange = viewModel::onUrlChange,
        onTokenChange = viewModel::onTokenChange,
        onTokenPasted = viewModel::onTokenPasted,
        onConnect = unlessRestoring(viewModel::connect),
        onStartDemo = unlessRestoring(viewModel::startDemo),
        onDismissError = viewModel::dismissError,
        localNetwork = OnboardingLocalNetwork(
            permissionMissingForUrl = permissionMissingForUrl,
            permanentlyDenied = localNetwork.permanentlyDenied,
        ),
        onOpenAppSettings = localNetwork::openAppSettings,
        onConnectAnyway = unlessRestoring(viewModel::connectAnyway),
        onDismissLocalNetwork = viewModel::dismissLocalNetworkDenied,
        headerActions = OnboardingHeaderActions(
            onAdd = viewModel::onAddHeader,
            onChange = viewModel::onHeaderChange,
            onRemove = viewModel::onRemoveHeader,
        ),
        localStart = { LocalStartSection(enabled = !state.busy) },
    )
}

/** Local network permission state of the onboarding form (Android 17+), kept apart for the stateless content. */
@Immutable
internal data class OnboardingLocalNetwork(
    /** The entered server is in the local network and the local network permission is missing. */
    val permissionMissingForUrl: Boolean = false,
    /** Android no longer shows the permission dialog; only the app settings can grant it. */
    val permanentlyDenied: Boolean = false,
)

/** Actions of the custom header rows (no-ops in previews). */
@Immutable
internal class OnboardingHeaderActions(
    val onAdd: () -> Unit = {},
    val onChange: (Int, HttpHeader) -> Unit = { _, _ -> },
    val onRemove: (Int) -> Unit = {},
)

/** Kind of the http:// warning under the URL field. */
private enum class CleartextWarning { Local, Public }

/** Stateless first screen (previewable): the choice, or the form of the server. */
@Composable
internal fun OnboardingContent(
    state: OnboardingUiState,
    onChooseServer: () -> Unit,
    onBack: () -> Unit,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onTokenPasted: (String) -> Unit,
    onConnect: () -> Unit,
    onStartDemo: () -> Unit,
    onDismissError: () -> Unit,
    localNetwork: OnboardingLocalNetwork,
    onOpenAppSettings: () -> Unit,
    onConnectAnyway: () -> Unit,
    onDismissLocalNetwork: () -> Unit,
    modifier: Modifier = Modifier,
    headerActions: OnboardingHeaderActions = OnboardingHeaderActions(),
    /** The offline mode is being started or restored: connecting and the demo have to wait. */
    blocked: Boolean = false,
    localStart: @Composable () -> Unit = {},
) {
    val normalizedUrl = state.normalizedUrl
    val warning = when {
        normalizedUrl == null || !ServerUrl.isCleartext(normalizedUrl) -> null
        ServerUrl.isLocalHost(normalizedUrl) -> CleartextWarning.Local
        else -> CleartextWarning.Public
    }
    // http:// outside a home network sends the token and every figure readable over the internet: the banner under
    // the field is easy to miss, so connecting asks once more. Every way to connect to a typed address goes through
    // this; only "Connect anyway" does not, it follows an attempt that has asked already.
    var confirmCleartext by rememberSaveable { mutableStateOf(false) }
    val connect = { if (warning == CleartextWarning.Public) confirmCleartext = true else onConnect() }
    if (confirmCleartext) {
        AlertDialog(
            onDismissRequest = { confirmCleartext = false },
            icon = { Icon(Icons.Rounded.Warning, contentDescription = null) },
            title = { Text(stringResource(R.string.onboarding_cleartext_confirm_title)) },
            text = { Text(stringResource(R.string.onboarding_cleartext_confirm_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmCleartext = false
                        onConnect()
                    },
                ) { Text(stringResource(R.string.perm_local_network_connect_anyway)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCleartext = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    BackHandler(enabled = state.step == OnboardingStep.SERVER, onBack = onBack)
    AnimatedContent(
        targetState = state.step,
        modifier = modifier,
        transitionSpec = {
            val direction = if (targetState == OnboardingStep.SERVER) 1 else -1
            (fadeIn() + slideInHorizontally { direction * it / 8 }) togetherWith (fadeOut() + slideOutHorizontally { -direction * it / 8 })
        },
        label = "onboardingStep",
    ) { step ->
        when (step) {
            OnboardingStep.CHOICE -> ChoiceStep(
                state = state,
                enabled = !state.busy && !blocked,
                onChooseServer = onChooseServer,
                onStartDemo = onStartDemo,
                onDismissError = onDismissError,
                localStart = localStart,
            )
            OnboardingStep.SERVER -> ServerStep(
                state = state,
                normalizedUrl = normalizedUrl,
                warning = warning,
                enabled = !state.busy && !blocked,
                onBack = onBack,
                onUrlChange = onUrlChange,
                onTokenChange = onTokenChange,
                onTokenPasted = onTokenPasted,
                onConnect = connect,
                onDismissError = onDismissError,
                localNetwork = localNetwork,
                onOpenAppSettings = onOpenAppSettings,
                onConnectAnyway = onConnectAnyway,
                onDismissLocalNetwork = onDismissLocalNetwork,
                headerActions = headerActions,
            )
        }
    }
}

/** The scrolling column of one step, as wide as is comfortable to read. */
@Composable
private fun StepColumn(innerPadding: PaddingValues, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .consumeWindowInsets(innerPadding)
            .imePadding()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
private fun ChoiceStep(
    state: OnboardingUiState,
    enabled: Boolean,
    onChooseServer: () -> Unit,
    onStartDemo: () -> Unit,
    onDismissError: () -> Unit,
    localStart: @Composable () -> Unit,
) {
    var showWays by rememberSaveable { mutableStateOf(false) }
    Scaffold { innerPadding ->
        StepColumn(innerPadding) {
            Hero()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.onboarding_choice_title),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .semantics { heading() },
                )
                IconButton(onClick = { showWays = true }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = stringResource(R.string.onboarding_ways_title),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // First: it needs nothing, so it suits anybody who does not know what a server is.
            localStart()

            ChoiceCard(
                icon = Icons.Rounded.Dns,
                title = stringResource(R.string.onboarding_server),
                text = stringResource(R.string.onboarding_server_supporting),
                onClick = onChooseServer,
                enabled = enabled,
            )

            // Only the demo can fail here; a connection fails in its form.
            val error = state.error
            if (error != null) {
                ConnectionErrorCard(
                    error = error,
                    onShowHelp = onChooseServer,
                    onDismiss = onDismissError,
                    localNetworkHint = false,
                    permanentlyDenied = false,
                    onAllowLocalNetwork = {},
                    onOpenAppSettings = {},
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                DemoButton(loading = state.enablingDemo, enabled = enabled, onClick = onStartDemo)
                Text(
                    text = stringResource(R.string.onboarding_demo_supporting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
    if (showWays) WaysSheet(onDismiss = { showWays = false })
}

/** For whom each way to use the app is, in words that need no knowledge of servers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WaysSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Ways()
    }
}

@Composable
private fun Ways() {
    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(
            text = stringResource(R.string.onboarding_ways_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Way(Icons.Rounded.PhoneAndroid, R.string.local_start, R.string.onboarding_ways_phone_who, R.string.onboarding_ways_phone)
        Way(Icons.Rounded.Dns, R.string.onboarding_server, R.string.onboarding_ways_server_who, R.string.onboarding_ways_server)
        Way(Icons.Rounded.Science, R.string.onboarding_demo, R.string.onboarding_ways_demo_who, R.string.onboarding_ways_demo)
        InfoBanner(text = stringResource(R.string.onboarding_ways_note))
    }
}

@Composable
private fun Way(icon: ImageVector, @StringRes title: Int, @StringRes who: Int, @StringRes text: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CircleIcon(
            icon = icon,
            contentDescription = null,
            size = 40.dp,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(who), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerStep(
    state: OnboardingUiState,
    normalizedUrl: String?,
    warning: CleartextWarning?,
    enabled: Boolean,
    onBack: () -> Unit,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onTokenPasted: (String) -> Unit,
    onConnect: () -> Unit,
    onDismissError: () -> Unit,
    localNetwork: OnboardingLocalNetwork,
    onOpenAppSettings: () -> Unit,
    onConnectAnyway: () -> Unit,
    onDismissLocalNetwork: () -> Unit,
    headerActions: OnboardingHeaderActions,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val helpRequester = remember { BringIntoViewRequester() }
    var helpExpanded by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.onboarding_form_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !state.finished) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        StepColumn(innerPadding) {
            ConnectionForm(
                state = state,
                normalizedUrl = normalizedUrl,
                warning = warning,
                onUrlChange = onUrlChange,
                onTokenChange = onTokenChange,
                onTokenPasted = onTokenPasted,
                onConnect = onConnect,
                snackbarHostState = snackbarHostState,
                headerActions = headerActions,
            )

            TokenHelpCard(
                expanded = helpExpanded,
                onToggle = { helpExpanded = !helpExpanded },
                tokenPageUrl = normalizedUrl?.let { "$it/profile/oauth" },
                modifier = Modifier.bringIntoViewRequester(helpRequester),
            )

            val lastError = rememberLastNonNull(state.error)
            AnimatedVisibility(
                visible = state.error != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                if (lastError != null) {
                    ConnectionErrorCard(
                        error = lastError,
                        onShowHelp = {
                            helpExpanded = true
                            scope.launch {
                                delay(HELP_EXPAND_DELAY_MS)
                                helpRequester.bringIntoView()
                            }
                        },
                        onDismiss = onDismissError,
                        localNetworkHint = localNetwork.permissionMissingForUrl && lastError is FireflyException.Network,
                        permanentlyDenied = localNetwork.permanentlyDenied,
                        onAllowLocalNetwork = onConnect,
                        onOpenAppSettings = onOpenAppSettings,
                    )
                }
            }

            AnimatedVisibility(
                visible = state.localNetworkDenied,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                // "Povolit" simply connects again: the connection asks for the permission first.
                LocalNetworkPermissionCard(
                    host = LocalNetworkAddresses.hostOf(normalizedUrl),
                    permanentlyDenied = localNetwork.permanentlyDenied,
                    onAllow = onConnect,
                    onOpenSettings = onOpenAppSettings,
                    onConnectAnyway = onConnectAnyway,
                    onDismiss = onDismissLocalNetwork,
                )
            }

            ConnectButton(connecting = state.connecting, enabled = enabled, onClick = onConnect)
        }
    }
}

private const val HELP_EXPAND_DELAY_MS = 250L

@Composable
private fun Hero() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppLogo(size = 72.dp)
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.onboarding_tagline),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        // The language can be changed before connecting (Settings are not reachable yet).
        LanguageFlags()
    }
}

@Composable
private fun ConnectionForm(
    state: OnboardingUiState,
    normalizedUrl: String?,
    warning: CleartextWarning?,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onTokenPasted: (String) -> Unit,
    onConnect: () -> Unit,
    snackbarHostState: SnackbarHostState,
    headerActions: OnboardingHeaderActions,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val emptyClipboard = stringResource(R.string.onboarding_clipboard_empty)
    var tokenVisible by rememberSaveable { mutableStateOf(false) }

    val pasteFromClipboard: () -> Unit = {
        scope.launch {
            val text = try {
                val clipData = clipboard.getClipEntry()?.clipData
                if (clipData != null && clipData.itemCount > 0) {
                    clipData.getItemAt(0).coerceToText(context)?.toString()
                } else {
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (text.isNullOrBlank()) {
                snackbarHostState.showSnackbar(emptyClipboard)
            } else {
                onTokenPasted(text)
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.onboarding_form_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val urlSupporting: String? = when {
                state.showUrlError -> stringResource(R.string.onboarding_url_invalid)
                normalizedUrl != null && normalizedUrl != state.url.trim() ->
                    stringResource(R.string.onboarding_url_normalized, normalizedUrl)
                else -> null
            }
            OutlinedTextField(
                value = state.url,
                onValueChange = onUrlChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.busy,
                label = { Text(stringResource(R.string.onboarding_url_label)) },
                placeholder = { Text(stringResource(R.string.onboarding_url_placeholder), maxLines = 1) },
                leadingIcon = { Icon(Icons.Rounded.Dns, contentDescription = null) },
                supportingText = urlSupporting?.let { text -> { Text(text) } },
                isError = state.showUrlError,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
            )

            val shownWarning = rememberLastNonNull(warning)
            AnimatedVisibility(
                visible = warning != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                when (shownWarning) {
                    CleartextWarning.Local -> InfoBanner(
                        text = stringResource(R.string.onboarding_cleartext_local_text),
                        title = stringResource(R.string.onboarding_cleartext_local_title),
                        icon = Icons.Rounded.WifiLock,
                        tone = BannerTone.Info,
                    )
                    CleartextWarning.Public -> InfoBanner(
                        text = stringResource(R.string.common_warning_cleartext),
                        title = stringResource(R.string.onboarding_cleartext_public_title),
                        tone = BannerTone.Warning,
                    )
                    null -> Unit
                }
            }

            OutlinedTextField(
                value = state.token,
                onValueChange = onTokenChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.busy,
                label = { Text(stringResource(R.string.onboarding_token_label)) },
                leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null) },
                trailingIcon = {
                    if (state.token.isEmpty()) {
                        TextButton(
                            onClick = pasteFromClipboard,
                            enabled = !state.busy,
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(stringResource(R.string.onboarding_paste))
                        }
                    } else {
                        Row {
                            IconButton(onClick = pasteFromClipboard, enabled = !state.busy) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = stringResource(R.string.onboarding_paste_description),
                                )
                            }
                            IconButton(onClick = { tokenVisible = !tokenVisible }) {
                                Icon(
                                    imageVector = if (tokenVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = stringResource(
                                        if (tokenVisible) R.string.onboarding_token_hide else R.string.onboarding_token_show,
                                    ),
                                )
                            }
                        }
                    }
                },
                supportingText = {
                    Text(
                        stringResource(
                            if (state.showTokenError) R.string.onboarding_token_required else R.string.onboarding_token_supporting,
                        ),
                    )
                },
                isError = state.showTokenError,
                singleLine = true,
                visualTransformation = if (tokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboard?.hide()
                        onConnect()
                    },
                ),
            )

            // Rarely needed: collapsed until opened (open while any header is typed, so an error is never hidden).
            var headersOpen by rememberSaveable { mutableStateOf(false) }
            val headersShown = headersOpen || state.headers.isNotEmpty()
            TextButton(
                onClick = {
                    if (headersShown && state.headers.isEmpty()) {
                        headersOpen = false
                    } else if (!headersShown) {
                        headersOpen = true
                        headerActions.onAdd()
                    }
                },
                enabled = !state.busy,
            ) {
                Icon(
                    imageVector = if (headersShown) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.onboarding_headers_title))
            }
            AnimatedVisibility(
                visible = headersShown,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                CustomHeadersEditor(
                    headers = state.headers,
                    showErrors = state.submitted,
                    enabled = !state.busy,
                    onAdd = headerActions.onAdd,
                    onChange = headerActions.onChange,
                    onRemove = headerActions.onRemove,
                )
            }
        }
    }
}

@Composable
private fun TokenHelpCard(
    expanded: Boolean,
    onToggle: () -> Unit,
    tokenPageUrl: String?,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val rotation by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "helpChevron")
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    onClickLabel = stringResource(if (expanded) R.string.common_collapse else R.string.common_expand),
                    onClick = onToggle,
                )
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(
                icon = Icons.Rounded.Key,
                contentDescription = null,
                size = 36.dp,
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.onboarding_help_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = null,
                modifier = Modifier.rotate(rotation),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val steps = listOf(
                    R.string.onboarding_help_step1,
                    R.string.onboarding_help_step2,
                    R.string.onboarding_help_step3,
                    R.string.onboarding_help_step4,
                )
                steps.forEachIndexed { index, step ->
                    HelpStep(number = index + 1, text = stringResource(step))
                }
                if (tokenPageUrl != null) {
                    FilledTonalButton(
                        onClick = { runCatching { uriHandler.openUri(tokenPageUrl) } },
                        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                        modifier = Modifier.padding(start = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(stringResource(R.string.onboarding_help_open_page))
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpStep(number: Int, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(28.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(text = number.toString(), style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.width(20.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(top = 4.dp),
        )
    }
}

/**
 * Failure of the last connection attempt. With [localNetworkHint] (a network error for a local server while the
 * Android 17 local network permission is missing) the text explains the permission and offers to allow it.
 */
@Composable
private fun ConnectionErrorCard(
    error: Throwable,
    onShowHelp: () -> Unit,
    onDismiss: () -> Unit,
    localNetworkHint: Boolean,
    permanentlyDenied: Boolean,
    onAllowLocalNetwork: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    CompositionLocalProvider(LocalMissingLocalNetworkPermission provides localNetworkHint) {
        ConnectionErrorCardContent(
            error = error,
            onShowHelp = onShowHelp,
            onDismiss = onDismiss,
            localNetworkHint = localNetworkHint,
            permanentlyDenied = permanentlyDenied,
            onAllowLocalNetwork = onAllowLocalNetwork,
            onOpenAppSettings = onOpenAppSettings,
        )
    }
}

@Composable
private fun ConnectionErrorCardContent(
    error: Throwable,
    onShowHelp: () -> Unit,
    onDismiss: () -> Unit,
    localNetworkHint: Boolean,
    permanentlyDenied: Boolean,
    onAllowLocalNetwork: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = errorIcon(error),
                    contentDescription = null,
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .size(24.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(text = errorTitle(error), style = MaterialTheme.typography.titleSmall)
                    Text(text = errorMessage(error), style = MaterialTheme.typography.bodyMedium)
                    if (error is FireflyException.NotFireflyApi) {
                        Text(
                            text = stringResource(R.string.onboarding_error_not_firefly_hint),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(R.string.onboarding_error_headers_hint),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                }
            }
            if (error is FireflyException.Unauthorized) {
                TextButton(
                    onClick = onShowHelp,
                    modifier = Modifier.align(Alignment.End),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                ) {
                    Text(stringResource(R.string.onboarding_error_show_help))
                }
            } else if (localNetworkHint) {
                TextButton(
                    onClick = if (permanentlyDenied) onOpenAppSettings else onAllowLocalNetwork,
                    modifier = Modifier.align(Alignment.End),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                ) {
                    Text(
                        stringResource(
                            if (permanentlyDenied) {
                                R.string.perm_local_network_open_settings
                            } else {
                                R.string.perm_local_network_title
                            },
                        ),
                    )
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun ConnectButton(connecting: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
    ) {
        Crossfade(targetState = connecting, label = "connectButton") { isConnecting ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isConnecting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.onboarding_connecting))
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Login,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.onboarding_connect))
                }
            }
        }
    }
}

@Composable
private fun DemoButton(loading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = LocalContentColor.current,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Explore,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize),
            )
        }
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.onboarding_demo))
    }
}

/** Keeps showing the last non-null [value] (e.g. while an AnimatedVisibility animates out after it became null). */
@Composable
private fun <T : Any> rememberLastNonNull(value: T?): T? {
    val holder = remember { LastValueHolder<T>() }
    if (value != null) holder.value = value
    return holder.value
}

private class LastValueHolder<T : Any> {
    var value: T? = null
}

// ---- Previews ----

@Preview(name = "Onboarding choice", showBackground = true, heightDp = 900)
@Composable
private fun OnboardingChoicePreview() {
    LampyrisTheme(dynamicColor = false) {
        OnboardingContent(
            state = OnboardingUiState(),
            onChooseServer = {},
            onBack = {},
            onUrlChange = {},
            onTokenChange = {},
            onTokenPasted = {},
            onConnect = {},
            onStartDemo = {},
            onDismissError = {},
            localNetwork = OnboardingLocalNetwork(),
            onOpenAppSettings = {},
            onConnectAnyway = {},
            onDismissLocalNetwork = {},
        )
    }
}

@Preview(name = "Onboarding ways", showBackground = true, heightDp = 900)
@Composable
private fun OnboardingWaysPreview() {
    LampyrisTheme(dynamicColor = false) { Ways() }
}

@Preview(name = "Onboarding", showBackground = true, heightDp = 1100)
@Composable
private fun OnboardingPreview() {
    LampyrisTheme(dynamicColor = false) {
        OnboardingContent(
            state = OnboardingUiState(step = OnboardingStep.SERVER, url = "http://192.168.0.10:8080"),
            onChooseServer = {},
            onBack = {},
            onUrlChange = {},
            onTokenChange = {},
            onTokenPasted = {},
            onConnect = {},
            onStartDemo = {},
            onDismissError = {},
            localNetwork = OnboardingLocalNetwork(),
            onOpenAppSettings = {},
            onConnectAnyway = {},
            onDismissLocalNetwork = {},
        )
    }
}

@Preview(
    name = "Onboarding error (dark)",
    showBackground = true,
    heightDp = 1100,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun OnboardingErrorPreview() {
    LampyrisTheme(dynamicColor = false) {
        OnboardingContent(
            state = OnboardingUiState(
                step = OnboardingStep.SERVER,
                url = "http://firefly.example.cz",
                token = "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiJ9",
                submitted = true,
                error = FireflyException.NotFireflyApi(302),
            ),
            onChooseServer = {},
            onBack = {},
            onUrlChange = {},
            onTokenChange = {},
            onTokenPasted = {},
            onConnect = {},
            onStartDemo = {},
            onDismissError = {},
            localNetwork = OnboardingLocalNetwork(),
            onOpenAppSettings = {},
            onConnectAnyway = {},
            onDismissLocalNetwork = {},
        )
    }
}

@Preview(name = "Onboarding local network denied", showBackground = true, heightDp = 1300)
@Composable
private fun OnboardingLocalNetworkPreview() {
    LampyrisTheme(dynamicColor = false) {
        OnboardingContent(
            state = OnboardingUiState(
                step = OnboardingStep.SERVER,
                url = "http://192.168.0.107:30105",
                token = "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiJ9",
                submitted = true,
                localNetworkDenied = true,
            ),
            onChooseServer = {},
            onBack = {},
            onUrlChange = {},
            onTokenChange = {},
            onTokenPasted = {},
            onConnect = {},
            onStartDemo = {},
            onDismissError = {},
            localNetwork = OnboardingLocalNetwork(permanentlyDenied = false),
            onOpenAppSettings = {},
            onConnectAnyway = {},
            onDismissLocalNetwork = {},
        )
    }
}
