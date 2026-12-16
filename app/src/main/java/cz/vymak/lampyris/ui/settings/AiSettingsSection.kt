package cz.vymak.lampyris.ui.settings

import android.app.Activity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.KeyOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.billing.AiUnlockState
import cz.vymak.lampyris.domain.ai.AiSettings

/** Google AI Studio page where the user creates an API key. */
internal const val AI_STUDIO_KEY_URL = "https://aistudio.google.com/apikey"

/** Gemini API terms (data use, age limit); docs/AI_ATTACHMENTS_NOTES.md §8. */
internal const val GEMINI_TERMS_URL = "https://aistudio.google.com/docs/terms"

/** Callbacks of the AI section and its sheet, all backed by [AiSettingsViewModel]. */
@Stable
internal class AiSettingsActions(
    val onAddKey: () -> Unit,
    val onChangeModel: () -> Unit,
    val onRemoveKey: () -> Unit,
    val onConsentChange: (Boolean) -> Unit,
    val onTextEntryConsentChange: (Boolean) -> Unit,
    val onChatConsentChange: (Boolean) -> Unit,
    val onImportConsentChange: (Boolean) -> Unit = {},
    val onMailConsentChange: (Boolean) -> Unit = {},
    val onAutoExtractSharedChange: (Boolean) -> Unit,
    val onKeyChange: (String) -> Unit,
    val onKeyPasted: (String?) -> Unit,
    val onVerifyKey: () -> Unit,
    val onBackToKey: () -> Unit,
    val onSwitchToNewKey: () -> Unit,
    val onSelectModel: (String) -> Unit,
    val onRetryModels: () -> Unit,
    val onSave: () -> Unit,
    val onCloseSheet: () -> Unit,
    val onEventShown: () -> Unit,
    val onMessageShown: () -> Unit,
    val onPurchase: (Activity) -> Unit,
    val onRetryUnlock: () -> Unit,
    val onLockForTesting: () -> Unit,
    val onPurchaseProblemShown: () -> Unit,
) {
    companion object {
        fun from(viewModel: AiSettingsViewModel) = AiSettingsActions(
            onAddKey = viewModel::openAddKey,
            onChangeModel = viewModel::openChangeModel,
            onRemoveKey = viewModel::removeKey,
            onConsentChange = viewModel::setConsent,
            onTextEntryConsentChange = viewModel::setTextEntryConsent,
            onChatConsentChange = viewModel::setChatConsent,
            onImportConsentChange = viewModel::setImportConsent,
            onMailConsentChange = viewModel::setMailConsent,
            onAutoExtractSharedChange = viewModel::setAutoExtractShared,
            onKeyChange = viewModel::onKeyChange,
            onKeyPasted = viewModel::onKeyPasted,
            onVerifyKey = viewModel::verifyKey,
            onBackToKey = viewModel::backToKey,
            onSwitchToNewKey = viewModel::switchToNewKey,
            onSelectModel = viewModel::selectModel,
            onRetryModels = viewModel::retryModels,
            onSave = viewModel::save,
            onCloseSheet = viewModel::closeSheet,
            onEventShown = viewModel::eventShown,
            onMessageShown = viewModel::messageShown,
            onPurchase = viewModel::purchase,
            onRetryUnlock = viewModel::retryUnlock,
            onLockForTesting = viewModel::lockForTesting,
            onPurchaseProblemShown = viewModel::purchaseProblemShown,
        )

        /** Does nothing; for previews. */
        val None = AiSettingsActions(
            {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {},
        )
    }
}

/**
 * "Umělá inteligence" section. Until the one-time purchase on Google Play unlocks the AI ([AiSettings.unlocked]) only
 * the purchase item by [unlock] (with the price, a pending payment, "only in the Google Play version" or "try again")
 * and, for a key saved earlier, its removal. Unlocked: without a key an invitation to add one (with a link to Google AI
 * Studio), with a key its state (never any character of the key), the model, change / remove actions and the consent
 * switches. Below the card a short note on how Google handles the data.
 *
 * [onConsentChange], [onTextEntryConsentChange] and [onChatConsentChange] get the switches' new values; the caller asks
 * with [AiConsentDialog], [AiTextEntryConsentDialog] and [AiChatConsentDialog] before turning them on.
 * [onAutoExtractSharedChange] is a plain preference (no dialog): whether a shared receipt is read at once.
 * [onRemoveKeyClick] should confirm before removing.
 */
@Composable
internal fun AiSettingsSection(
    settings: AiSettings?,
    unlock: AiUnlockState,
    purchasing: Boolean,
    canLockForTesting: Boolean,
    removing: Boolean,
    onPurchase: () -> Unit,
    onRetryUnlock: () -> Unit,
    onLockForTesting: () -> Unit,
    onAddKey: () -> Unit,
    onChangeModel: () -> Unit,
    onRemoveKeyClick: () -> Unit,
    onConsentChange: (Boolean) -> Unit,
    onTextEntryConsentChange: (Boolean) -> Unit,
    onChatConsentChange: (Boolean) -> Unit,
    onImportConsentChange: (Boolean) -> Unit,
    onMailConsentChange: (Boolean) -> Unit,
    onAutoExtractSharedChange: (Boolean) -> Unit,
    onOpenInBrowser: (url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSection(title = stringResource(R.string.ai_section)) {
            when {
                settings == null -> SettingsItem(
                    title = stringResource(R.string.ai_add_key),
                    icon = Icons.Rounded.AutoAwesome,
                    supporting = stringResource(R.string.common_loading),
                    enabled = false,
                )
                !settings.unlocked -> LockedItems(
                    unlock = unlock,
                    purchasing = purchasing,
                    hasKey = settings.hasKey,
                    removing = removing,
                    onPurchase = onPurchase,
                    onRetry = onRetryUnlock,
                    onRemoveKeyClick = onRemoveKeyClick,
                )
                !settings.hasKey -> NoKeyItems(onAddKey = onAddKey, onOpenInBrowser = onOpenInBrowser)
                else -> SavedKeyItems(
                    settings = settings,
                    removing = removing,
                    onChangeModel = onChangeModel,
                    onChangeKey = onAddKey,
                    onRemoveKeyClick = onRemoveKeyClick,
                    onConsentChange = onConsentChange,
                    onTextEntryConsentChange = onTextEntryConsentChange,
                    onChatConsentChange = onChatConsentChange,
                    onImportConsentChange = onImportConsentChange,
                    onMailConsentChange = onMailConsentChange,
                    onAutoExtractSharedChange = onAutoExtractSharedChange,
                )
            }
            if (canLockForTesting && settings?.unlocked == true) {
                SettingsItem(
                    title = stringResource(R.string.ai_unlock_debug_lock),
                    icon = Icons.Rounded.Lock,
                    supporting = stringResource(R.string.ai_unlock_debug_lock_supporting),
                    onClick = onLockForTesting,
                    enabled = !removing,
                )
            }
        }
        AiPrivacyNote(onOpenTerms = { onOpenInBrowser(GEMINI_TERMS_URL) })
    }
}

/**
 * The AI is not unlocked: one item for what Google Play says, and the removal of a key saved before (an update from a
 * version without the purchase, or a refund).
 */
@Composable
private fun LockedItems(
    unlock: AiUnlockState,
    purchasing: Boolean,
    hasKey: Boolean,
    removing: Boolean,
    onPurchase: () -> Unit,
    onRetry: () -> Unit,
    onRemoveKeyClick: () -> Unit,
) {
    val retryLabel = stringResource(R.string.ai_unlock_retry)
    when (unlock) {
        is AiUnlockState.Locked -> SettingsItem(
            title = stringResource(R.string.ai_unlock),
            icon = Icons.Rounded.LockOpen,
            supporting = stringResource(R.string.ai_unlock_supporting, unlock.price),
            onClick = onPurchase,
            onClickLabel = stringResource(R.string.ai_unlock_buy),
            enabled = !purchasing,
            titleColor = MaterialTheme.colorScheme.primary,
            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
            iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            // The price is in the supporting text: next to it a long price would squeeze the text into a narrow column.
            trailing = if (purchasing) {
                { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
            } else {
                { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null) }
            },
        )
        AiUnlockState.Pending -> SettingsItem(
            title = stringResource(R.string.ai_unlock_pending),
            icon = Icons.Rounded.HourglassTop,
            supporting = stringResource(R.string.ai_unlock_pending_supporting),
            onClick = onRetry,
            onClickLabel = retryLabel,
            trailing = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
        )
        AiUnlockState.NotOffered -> SettingsItem(
            title = stringResource(R.string.ai_unlock_not_offered),
            icon = Icons.Rounded.Lock,
            supporting = stringResource(R.string.ai_unlock_not_offered_supporting),
            onClick = onRetry,
            onClickLabel = retryLabel,
        )
        AiUnlockState.Unreachable -> SettingsItem(
            title = stringResource(R.string.ai_unlock_unreachable),
            icon = Icons.Rounded.Lock,
            supporting = stringResource(R.string.ai_unlock_unreachable_supporting),
            onClick = onRetry,
            onClickLabel = retryLabel,
            trailing = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
        )
        // Unlocked here but not stored yet: a moment until the stored flag follows.
        AiUnlockState.Checking, AiUnlockState.Unlocked -> SettingsItem(
            title = stringResource(R.string.ai_unlock),
            icon = Icons.Rounded.LockOpen,
            supporting = stringResource(R.string.ai_unlock_checking),
            enabled = false,
            trailing = { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) },
        )
    }
    if (hasKey) RemoveKeyItem(removing = removing, onRemoveKeyClick = onRemoveKeyClick)
}

@Composable
private fun NoKeyItems(onAddKey: () -> Unit, onOpenInBrowser: (url: String) -> Unit) {
    SettingsItem(
        title = stringResource(R.string.ai_add_key),
        icon = Icons.Rounded.AutoAwesome,
        supporting = stringResource(R.string.ai_add_key_supporting),
        onClick = onAddKey,
        titleColor = MaterialTheme.colorScheme.primary,
        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null) },
    )
    SettingsItem(
        title = stringResource(R.string.ai_get_key),
        icon = Icons.Rounded.Key,
        supporting = stringResource(R.string.ai_get_key_supporting),
        onClick = { onOpenInBrowser(AI_STUDIO_KEY_URL) },
        onClickLabel = stringResource(R.string.ai_open_studio),
        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        trailing = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null) },
    )
}

@Composable
private fun SavedKeyItems(
    settings: AiSettings,
    removing: Boolean,
    onChangeModel: () -> Unit,
    onChangeKey: () -> Unit,
    onRemoveKeyClick: () -> Unit,
    onConsentChange: (Boolean) -> Unit,
    onTextEntryConsentChange: (Boolean) -> Unit,
    onChatConsentChange: (Boolean) -> Unit,
    onImportConsentChange: (Boolean) -> Unit,
    onMailConsentChange: (Boolean) -> Unit,
    onAutoExtractSharedChange: (Boolean) -> Unit,
) {
    // Deliberately no part of the key: once saved it is only replaceable (never shown, not even masked).
    SettingsItem(
        title = stringResource(R.string.ai_key_saved),
        icon = Icons.Rounded.Key,
        supporting = stringResource(R.string.ai_key_saved_supporting),
        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    )
    SettingsItem(
        title = stringResource(R.string.ai_change_model),
        icon = Icons.Rounded.Tune,
        supporting = settings.modelDisplayName?.takeIf { it.isNotBlank() }
            ?: settings.modelId
            ?: stringResource(R.string.ai_model_missing),
        onClick = onChangeModel,
        enabled = !removing,
        trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null) },
    )
    SettingsItem(
        title = stringResource(R.string.ai_change_key),
        icon = Icons.Rounded.Autorenew,
        supporting = stringResource(R.string.ai_change_key_supporting),
        onClick = onChangeKey,
        enabled = !removing,
        trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null) },
    )
    SettingsSwitchItem(
        title = stringResource(R.string.ai_consent),
        icon = Icons.Rounded.CloudUpload,
        supporting = stringResource(if (settings.consentGiven) R.string.ai_consent_on else R.string.ai_consent_off),
        checked = settings.consentGiven,
        onCheckedChange = onConsentChange,
        enabled = !removing,
    )
    SettingsSwitchItem(
        title = stringResource(R.string.ai_auto_extract_shared),
        icon = Icons.Rounded.Share,
        supporting = stringResource(
            if (settings.autoExtractShared) R.string.ai_auto_extract_shared_on else R.string.ai_auto_extract_shared_off,
        ),
        checked = settings.autoExtractShared,
        onCheckedChange = onAutoExtractSharedChange,
        enabled = !removing,
    )
    SettingsSwitchItem(
        title = stringResource(R.string.ai_text_consent),
        icon = Icons.Rounded.TextFields,
        supporting = stringResource(
            if (settings.textEntryConsentGiven) R.string.ai_text_consent_on else R.string.ai_text_consent_off,
        ),
        checked = settings.textEntryConsentGiven,
        onCheckedChange = onTextEntryConsentChange,
        enabled = !removing,
    )
    SettingsSwitchItem(
        title = stringResource(R.string.ai_chat_consent),
        icon = Icons.AutoMirrored.Rounded.Chat,
        supporting = stringResource(
            if (settings.chatConsentGiven) R.string.ai_chat_consent_on else R.string.ai_chat_consent_off,
        ),
        checked = settings.chatConsentGiven,
        onCheckedChange = onChatConsentChange,
        enabled = !removing,
    )
    SettingsSwitchItem(
        title = stringResource(R.string.ai_import_consent),
        icon = Icons.Rounded.UploadFile,
        supporting = stringResource(
            if (settings.importConsentGiven) R.string.ai_import_consent_on else R.string.ai_import_consent_off,
        ),
        checked = settings.importConsentGiven,
        onCheckedChange = onImportConsentChange,
        enabled = !removing,
    )
    SettingsSwitchItem(
        title = stringResource(R.string.ai_mail_consent),
        icon = Icons.Rounded.Email,
        supporting = stringResource(
            if (settings.mailConsentGiven) R.string.ai_mail_consent_on else R.string.ai_mail_consent_off,
        ),
        checked = settings.mailConsentGiven,
        onCheckedChange = onMailConsentChange,
        enabled = !removing,
    )
    RemoveKeyItem(removing = removing, onRemoveKeyClick = onRemoveKeyClick)
}

@Composable
private fun RemoveKeyItem(removing: Boolean, onRemoveKeyClick: () -> Unit) {
    SettingsItem(
        title = stringResource(if (removing) R.string.ai_removing_key else R.string.ai_remove_key),
        icon = Icons.Rounded.KeyOff,
        onClick = onRemoveKeyClick,
        enabled = !removing,
        titleColor = MaterialTheme.colorScheme.error,
        iconContainerColor = MaterialTheme.colorScheme.errorContainer,
        iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
        trailing = if (removing) {
            { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
        } else {
            null
        },
    )
}

/** Footer under the AI card: what is sent to Google and when, and a link to the Gemini API terms. */
@Composable
private fun AiPrivacyNote(onOpenTerms: () -> Unit) {
    Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp)) {
        Text(
            text = stringResource(R.string.ai_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp),
        )
        TextButton(
            onClick = onOpenTerms,
            contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
        ) {
            Icon(
                imageVector = Icons.Rounded.PrivacyTip,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize),
            )
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.ai_terms_link))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = stringResource(R.string.ai_open_terms),
                modifier = Modifier.size(ButtonDefaults.IconSize),
            )
        }
    }
}

/**
 * Data-use notice shown before receipts may be sent to Google (docs/AI_ATTACHMENTS_NOTES.md §8): what is sent, the
 * EEA rule for the free quota, the 55-day abuse-monitoring retention and the age limit. Call
 * [cz.vymak.lampyris.domain.ai.AiRepository.setConsent] with true in [onAgree]. Like every dialog here it does not
 * hide itself: clear your `show` flag in both callbacks.
 */
@Composable
fun AiConsentDialog(onAgree: () -> Unit, onDismiss: () -> Unit) {
    ConsentDialog(
        icon = Icons.Rounded.CloudUpload,
        title = stringResource(R.string.ai_consent_title),
        text = stringResource(R.string.ai_consent_text),
        onAgree = onAgree,
        onDismiss = onDismiss,
    )
}

/**
 * Data-use notice shown before the first "Zadat větou" (typed or dictated), separate from the receipt consent
 * (docs/PHASE4_NOTES.md F4): the sentence and the names of the own accounts, categories and budgets go to Google, the
 * phone's speech recognizer may send the audio to its servers, the EEA rule, retention and the age limit. Call
 * [cz.vymak.lampyris.domain.ai.AiRepository.setTextEntryConsent] with true in [onAgree]; clear your `show` flag in
 * both callbacks.
 */
@Composable
fun AiTextEntryConsentDialog(onAgree: () -> Unit, onDismiss: () -> Unit) {
    ConsentDialog(
        icon = Icons.Rounded.TextFields,
        title = stringResource(R.string.ai_text_consent_title),
        text = stringResource(R.string.ai_text_consent_text),
        onAgree = onAgree,
        onDismiss = onDismiss,
    )
}

/**
 * Data-use notice shown before the first chat message, separate from the other consents: the questions and the data
 * the AI reads through the read-only tools (names, balances, transactions without account numbers and notes) go to
 * Google, the EEA rule, retention and the age limit. Call
 * [cz.vymak.lampyris.domain.ai.AiRepository.setChatConsent] with true in [onAgree]; clear your `show` flag in both
 * callbacks.
 */
@Composable
fun AiChatConsentDialog(onAgree: () -> Unit, onDismiss: () -> Unit) {
    ConsentDialog(
        icon = Icons.AutoMirrored.Rounded.Chat,
        title = stringResource(R.string.ai_chat_consent_title),
        text = stringResource(R.string.ai_chat_consent_text),
        onAgree = onAgree,
        onDismiss = onDismiss,
    )
}

/** Data-use notice shown before "Doplnit přes AI" in the statement import first sends anything. */
@Composable
fun AiImportConsentDialog(onAgree: () -> Unit, onDismiss: () -> Unit) {
    ConsentDialog(
        icon = Icons.Rounded.UploadFile,
        title = stringResource(R.string.ai_import_consent_title),
        text = stringResource(R.string.ai_import_consent_text),
        onAgree = onAgree,
        onDismiss = onDismiss,
    )
}

/** Data-use notice shown before the text of payment e-mails may be sent to Google on every sync. */
@Composable
fun AiMailConsentDialog(onAgree: () -> Unit, onDismiss: () -> Unit) {
    ConsentDialog(
        icon = Icons.Rounded.Email,
        title = stringResource(R.string.ai_mail_consent_title),
        text = stringResource(R.string.ai_mail_consent_text),
        onAgree = onAgree,
        onDismiss = onDismiss,
    )
}

@Composable
private fun ConsentDialog(icon: ImageVector, title: String, text: String, onAgree: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(icon, contentDescription = null) },
        title = { Text(title) },
        text = {
            Text(
                text = text,
                // Long text: scrolls on small screens and with large fonts.
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(onClick = onAgree) { Text(stringResource(R.string.ai_consent_agree)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
