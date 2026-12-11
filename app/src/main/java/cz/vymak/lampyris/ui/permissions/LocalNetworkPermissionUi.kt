package cz.vymak.lampyris.ui.permissions

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.theme.LampyrisTheme

/**
 * Wraps the connected app (inside the app lock, so nothing of it can sit above the lock screen): while [enabled]
 * (SERVER mode) and the server at [serverUrl] needs the missing local network permission, a dialog "Povolit přístup k
 * místní síti" offers the system request and the app settings. Nothing of [content] is torn down. "Později" hides the
 * dialog and calls [onDecline] (the app remembers it); while [declined] the dialog is not shown on start, only when
 * the user asks for it from a network error ([LocalShowLocalNetworkPermission]). The state is checked again on every
 * resume, so granting the permission in the system settings hides it. [content] sees
 * [LocalMissingLocalNetworkPermission], which turns network errors into the permission hint.
 */
@Composable
fun LocalNetworkPermissionGate(
    serverUrl: String?,
    enabled: Boolean,
    declined: Boolean = false,
    onDecline: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val status = rememberLocalNetworkPermissionStatus(serverUrl, enabled)
    // Registered unconditionally (not inside the dialog) so a result after rotation or process death is delivered.
    val requester = rememberLocalNetworkPermission { status.recheck() }
    var dismissed by rememberSaveable(serverUrl) { mutableStateOf(false) }
    var askedFor by rememberSaveable(serverUrl) { mutableStateOf(false) }
    val showAgain: (() -> Unit)? = remember(status.missing) {
        if (status.missing) {
            {
                dismissed = false
                askedFor = true
            }
        } else {
            null
        }
    }

    CompositionLocalProvider(
        LocalMissingLocalNetworkPermission provides status.missing,
        LocalShowLocalNetworkPermission provides showAgain,
    ) {
        content()
    }

    if (status.missing && !dismissed && (!declined || askedFor)) {
        LocalNetworkPermissionDialog(
            host = LocalNetworkAddresses.hostOf(serverUrl),
            permanentlyDenied = requester.permanentlyDenied,
            onAllow = requester::request,
            onOpenSettings = requester::openAppSettings,
            onDismiss = {
                dismissed = true
                askedFor = false
                if (!declined) onDecline()
            },
        )
    }
}

/**
 * Non-destructive dialog asking for the local network permission for the server at [host]. When Android no longer
 * asks ([permanentlyDenied]) the main button opens the app settings instead; the settings are always reachable.
 */
@Composable
fun LocalNetworkPermissionDialog(
    host: String?,
    permanentlyDenied: Boolean,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(imageVector = Icons.Rounded.Router, contentDescription = null) },
        title = { Text(text = stringResource(R.string.perm_local_network_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = localNetworkExplanation(host))
                if (permanentlyDenied) {
                    Text(text = stringResource(R.string.perm_local_network_permanently_denied))
                }
            }
        },
        confirmButton = {
            if (permanentlyDenied) {
                TextButton(onClick = onOpenSettings) {
                    Text(text = stringResource(R.string.perm_local_network_open_settings))
                }
            } else {
                TextButton(onClick = onAllow) {
                    Text(text = stringResource(R.string.perm_local_network_allow))
                }
            }
        },
        dismissButton = {
            Row {
                if (!permanentlyDenied) {
                    TextButton(onClick = onOpenSettings) {
                        Text(text = stringResource(R.string.perm_local_network_settings))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(text = stringResource(R.string.perm_local_network_later))
                }
            }
        },
    )
}

/**
 * Inline card shown after the user denied the local network permission (onboarding): the explanation, "Povolit"
 * (or only the settings once Android no longer asks), "Otevřít nastavení" and, when [onConnectAnyway] is given,
 * "Přesto připojit" for servers reached through a VPN, which needs no permission.
 */
@Composable
fun LocalNetworkPermissionCard(
    host: String?,
    permanentlyDenied: Boolean,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onConnectAnyway: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Rounded.Router,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .size(24.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 12.dp, end = if (onDismiss == null) 12.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.perm_local_network_denied_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(text = localNetworkExplanation(host), style = MaterialTheme.typography.bodyMedium)
                    if (permanentlyDenied) {
                        Text(
                            text = stringResource(R.string.perm_local_network_permanently_denied),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (onConnectAnyway != null) {
                        Text(
                            text = stringResource(R.string.perm_local_network_vpn_hint),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (onDismiss != null) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                    }
                }
            }
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 36.dp, end = 12.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (onConnectAnyway != null) {
                    TextButton(
                        onClick = onConnectAnyway,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Text(stringResource(R.string.perm_local_network_connect_anyway))
                    }
                }
                if (permanentlyDenied) {
                    SettingsButton(onClick = onOpenSettings, primary = true)
                } else {
                    SettingsButton(onClick = onOpenSettings, primary = false)
                    Button(onClick = onAllow) {
                        Text(stringResource(R.string.perm_local_network_allow))
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsButton(onClick: () -> Unit, primary: Boolean) {
    val content: @Composable () -> Unit = {
        Icon(
            imageVector = Icons.Rounded.Settings,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.perm_local_network_open_settings))
    }
    if (primary) {
        Button(onClick = onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) { content() }
    } else {
        OutlinedButton(
            onClick = onClick,
            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
        ) { content() }
    }
}

/** "Android 17 vyžaduje povolení … k serveru na adrese 192.168.0.107 nepřipojí." */
@Composable
private fun localNetworkExplanation(host: String?): String =
    if (host != null) {
        stringResource(R.string.perm_local_network_text, host)
    } else {
        stringResource(R.string.perm_local_network_text_no_host)
    }

// ---- Previews ----

@Preview(name = "Local network dialog", showBackground = true)
@Composable
private fun LocalNetworkPermissionDialogPreview() {
    LampyrisTheme(dynamicColor = false) {
        LocalNetworkPermissionDialog(
            host = "192.168.0.107",
            permanentlyDenied = false,
            onAllow = {},
            onOpenSettings = {},
            onDismiss = {},
        )
    }
}

@Preview(name = "Local network card (dark)", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun LocalNetworkPermissionCardPreview() {
    LampyrisTheme(dynamicColor = false) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            LocalNetworkPermissionCard(
                host = "192.168.0.107",
                permanentlyDenied = false,
                onAllow = {},
                onOpenSettings = {},
                onConnectAnyway = {},
                onDismiss = {},
            )
            LocalNetworkPermissionCard(
                host = "truenas",
                permanentlyDenied = true,
                onAllow = {},
                onOpenSettings = {},
            )
        }
    }
}
