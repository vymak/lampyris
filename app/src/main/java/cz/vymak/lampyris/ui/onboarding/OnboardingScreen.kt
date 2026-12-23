package cz.vymak.lampyris.ui.onboarding

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Key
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.HttpHeader
import cz.vymak.lampyris.ui.components.BannerTone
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
 * First start: the user connects a Firefly III server (URL + Personal Access Token, tested before saving) or tries
 * the demo. [onConnected] is called once the server connection or demo mode has been saved.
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

/** Stateless onboarding form (previewable). */
@Composable
internal fun OnboardingContent(
    state: OnboardingUiState,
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
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val helpRequester = remember { BringIntoViewRequester() }
    var helpExpanded by rememberSaveable { mutableStateOf(false) }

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

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Hero()

                ConnectionForm(
                    state = state,
                    normalizedUrl = normalizedUrl,
                    warning = warning,
                    onUrlChange = onUrlChange,
                    onTokenChange = onTokenChange,
                    onTokenPasted = onTokenPasted,
                    onConnect = connect,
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
                            localNetworkHint = localNetwork.permissionMissingForUrl &&
                                lastError is FireflyException.Network,
                            permanentlyDenied = localNetwork.permanentlyDenied,
                            onAllowLocalNetwork = connect,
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
                        onAllow = connect,
                        onOpenSettings = onOpenAppSettings,
                        onConnectAnyway = onConnectAnyway,
                        onDismiss = onDismissLocalNetwork,
                    )
                }

                ConnectButton(
                    connecting = state.connecting,
                    enabled = !state.busy && !blocked,
                    onClick = connect,
                )

                OrDivider()

                localStart()

                DemoButton(
                    loading = state.enablingDemo,
                    enabled = !state.busy && !blocked,
                    onClick = onStartDemo,
                )
                Text(
                    text = stringResource(R.string.onboarding_demo_supporting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                )
            }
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
        AppLogo(size = 96.dp)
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
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.onboarding_form_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.onboarding_form_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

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
private fun OrDivider() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(modifier = Modifier.weight(1f))
        Text(
            text = stringResource(R.string.onboarding_or),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        HorizontalDivider(modifier = Modifier.weight(1f))
    }
}

@Composable
private fun DemoButton(loading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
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

@Preview(name = "Onboarding", showBackground = true, heightDp = 1100)
@Composable
private fun OnboardingPreview() {
    LampyrisTheme(dynamicColor = false) {
        OnboardingContent(
            state = OnboardingUiState(url = "http://192.168.0.10:8080"),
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
                url = "http://firefly.example.cz",
                token = "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiJ9",
                submitted = true,
                error = FireflyException.NotFireflyApi(302),
            ),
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
                url = "http://192.168.0.107:30105",
                token = "eyJ0eXAiOiJKV1QiLCJhbGciOiJSUzI1NiJ9",
                submitted = true,
                localNetworkDenied = true,
            ),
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
