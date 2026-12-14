package cz.vymak.lampyris.ui.shell

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.vymak.lampyris.R
import cz.vymak.lampyris.billing.AiUnlockState
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * True when the one-time AI offer should show: connected to an own server (not the demo), Google Play sells the
 * unlock ([AiUnlockState.Locked], so never in a copy from GitHub), the AI is not unlocked yet and the offer was not
 * shown before. Null values are not read yet and never show it.
 */
internal fun shouldOfferAiUnlock(
    connectionMode: ConnectionMode?,
    unlock: AiUnlockState,
    unlocked: Boolean?,
    offerShown: Boolean?,
): Boolean = connectionMode == ConnectionMode.SERVER &&
    unlock is AiUnlockState.Locked &&
    unlocked == false &&
    offerShown == false

/**
 * The one-time offer to unlock the AI ([shouldOfferAiUnlock]), shown while [active] (the shell passes the Overview).
 * Closing it in any way, or opening Settings from it, stores that it was shown, so it never comes back.
 */
@Composable
internal fun AiUnlockOffer(active: Boolean, onOpenSettings: () -> Unit) {
    val container = LocalAppContainer.current
    val settingsFlow = container.settingsRepository.settings
    val connectionMode by remember(settingsFlow) {
        settingsFlow.map<AppSettings, ConnectionMode?> { it.connectionMode }.catch { emit(null) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val unlock by container.aiUnlock.state.collectAsStateWithLifecycle()
    val unlockedFlow = container.aiUnlock.unlocked
    val unlocked by remember(unlockedFlow) {
        unlockedFlow.map<Boolean, Boolean?> { it }.catch { emit(null) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val shownFlow = container.aiOffer.shown
    // An unreadable flag never shows the offer.
    val shown by remember(shownFlow) {
        shownFlow.map<Boolean, Boolean?> { it }.catch { emit(true) }
    }.collectAsStateWithLifecycle(initialValue = null)
    // Hides it at once, before the stored flag arrives.
    var closed by rememberSaveable { mutableStateOf(false) }

    val price = (unlock as? AiUnlockState.Locked)?.price
    if (!active || closed || price == null || !shouldOfferAiUnlock(connectionMode, unlock, unlocked, shown)) return

    val close = {
        closed = true
        // In the process scope: the write must not be cancelled by the navigation that follows.
        container.backgroundScope.launch { runCatching { container.aiOffer.markShown() } }
        Unit
    }
    AiUnlockOfferDialog(
        price = price,
        onOpenSettings = {
            close()
            onOpenSettings()
        },
        onDismiss = close,
    )
}

/** What the AI features do, the price and where to unlock them; "Open settings" or "Not now". */
@Composable
internal fun AiUnlockOfferDialog(price: String, onOpenSettings: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
        title = { Text(stringResource(R.string.shell_ai_offer_title)) },
        text = {
            Text(
                text = stringResource(R.string.shell_ai_offer_text, price),
                // Scrolls on small screens and with large fonts.
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.shell_ai_offer_open)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.shell_ai_offer_later)) }
        },
    )
}

@Preview(name = "AI unlock offer")
@Composable
private fun AiUnlockOfferDialogPreview() {
    LampyrisTheme {
        AiUnlockOfferDialog(price = "50,00 Kč", onOpenSettings = {}, onDismiss = {})
    }
}
