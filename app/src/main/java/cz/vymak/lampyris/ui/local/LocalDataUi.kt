package cz.vymak.lampyris.ui.local

import android.content.ActivityNotFoundException
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.BackupFile
import cz.vymak.lampyris.data.local.LocalBackupStatus
import cz.vymak.lampyris.data.local.LocalCurrencies
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.i18n.AppLanguage
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ChoiceCard
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.settings.SettingsItem
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A backup older than this with changes since then is worth a warning. */
private val BACKUP_DUE_AFTER: Duration = Duration.ofDays(30)

/** A backup made this much later than now was made with a wrong clock: how old it is cannot be known. */
private val BACKUP_FROM_FUTURE: Duration = Duration.ofDays(1)

/** A file that takes longer to open is told about; one in the phone is there at once. */
private const val SLOW_FILE_MILLIS = 700L

/** There are changes and no backup of the last 30 days. */
internal fun LocalBackupStatus.isDue(now: Instant = Instant.now()): Boolean {
    if (changes == 0) return false
    val age = Duration.between(lastBackup ?: return true, now)
    return age > BACKUP_DUE_AFTER || age < BACKUP_FROM_FUTURE.negated()
}

@Composable
internal fun localBackupText(status: LocalBackupStatus): String {
    val last = status.lastBackup
        ?: return stringResource(if (status.changes == 0) R.string.local_backup_none_needed else R.string.local_backup_never)
    val done = stringResource(R.string.local_backup_done, formatDate(last.atZone(ZoneId.systemDefault()).toLocalDate()))
    if (status.changes == 0) return done
    return done + " · " + pluralStringResource(R.plurals.local_backup_changes, status.changes, status.changes)
}

/**
 * Onboarding: the card to use the app only in the phone, or to start from a backup. Switching the mode replaces
 * onboarding by itself. What runs is in
 * [cz.vymak.lampyris.di.AppContainer.localDataWork]; the rest of the screen must be disabled meanwhile.
 */
@Composable
internal fun LocalStartSection(enabled: Boolean) {
    val container = LocalAppContainer.current
    val viewModel: LocalDataViewModel = viewModel(key = "local_start") {
        LocalDataViewModel(ContainerLocalDataActions(container), container.localDataWork, onFirstScreen = true)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    DisposableEffect(viewModel) {
        onDispose { if (activity?.isChangingConfigurations != true) viewModel.messageShown() }
    }
    val pickBackup = rememberBackupPicker(viewModel)
    val active = enabled && !state.busy
    ChoiceCard(
        icon = Icons.Rounded.PhoneAndroid,
        title = stringResource(R.string.local_start),
        text = stringResource(R.string.local_start_supporting),
        onClick = viewModel::startClicked,
        enabled = active,
        busy = state.busy,
        badge = stringResource(R.string.onboarding_recommended),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LocalProgress(state, onCancel = viewModel::cancel, Modifier.padding(top = 8.dp))
            LocalMessageBanner(state.message, Modifier.padding(top = 8.dp), onSeen = viewModel::messageSeen)
            TextButton(
                onClick = pickBackup,
                enabled = active,
                contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
            ) {
                Icon(
                    imageVector = Icons.Rounded.SettingsBackupRestore,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.local_restore))
            }
        }
    }
    LocalDialogs(state, status = null, viewModel)
}

/** Settings → Your data in the offline mode: where the data is, backup, restore and deletion. */
@Composable
internal fun LocalDataSection(onDeleted: () -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: LocalDataViewModel = viewModel(key = "local_data") {
        LocalDataViewModel(ContainerLocalDataActions(container), container.localDataWork)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val status by viewModel.backupStatus.collectAsStateWithLifecycle(initialValue = null)
    val pickBackup = rememberBackupPicker(viewModel)
    val saveBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupFile.MIME_TYPE),
    ) { uri -> viewModel.backupTo(uri?.toString()) }
    LaunchedEffect(viewModel) { viewModel.check() }
    LaunchedEffect(state.chooseTarget) {
        if (!state.chooseTarget) return@LaunchedEffect
        viewModel.targetRequested()
        try {
            saveBackup.launch("lampyris-${LocalDate.now()}.${BackupFile.EXTENSION}")
        } catch (_: ActivityNotFoundException) {
            viewModel.backupTo(null)
        }
    }
    val currentOnDeleted by rememberUpdatedState(onDeleted)
    LaunchedEffect(state.deleted) {
        if (state.deleted) {
            viewModel.deletedHandled()
            currentOnDeleted()
        }
    }

    SettingsItem(
        title = stringResource(if (state.unreadable) R.string.local_unreadable else R.string.local_title),
        icon = if (state.unreadable) Icons.Rounded.Warning else Icons.Rounded.PhoneAndroid,
        supporting = stringResource(if (state.unreadable) R.string.local_error_unreadable else R.string.local_info),
    )
    val due = status?.isDue() == true
    SettingsItem(
        title = stringResource(R.string.local_backup),
        icon = if (due) Icons.Rounded.Warning else Icons.Rounded.Save,
        supporting = status?.let { localBackupText(it) },
        onClick = viewModel::backupClicked,
        enabled = !state.busy && !state.unreadable,
        trailing = if (state.busy) {
            { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
        } else {
            null
        },
    )
    LocalProgress(state, onCancel = viewModel::cancel, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    SettingsItem(
        title = stringResource(R.string.local_restore),
        icon = Icons.Rounded.SettingsBackupRestore,
        supporting = stringResource(R.string.local_restore_supporting),
        onClick = pickBackup,
        enabled = !state.busy,
    )
    SettingsItem(
        title = stringResource(R.string.local_delete),
        icon = Icons.Rounded.DeleteForever,
        supporting = stringResource(R.string.local_delete_supporting),
        onClick = viewModel::deleteClicked,
        enabled = !state.busy,
        titleColor = MaterialTheme.colorScheme.error,
        iconContainerColor = MaterialTheme.colorScheme.errorContainer,
        iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
    )
    LocalMessageBanner(state.message, Modifier.padding(16.dp), onSeen = viewModel::messageSeen)
    LocalDialogs(state, status, viewModel)
}

@Composable
private fun rememberBackupPicker(viewModel: LocalDataViewModel): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.restoreFrom(uri?.toString())
    }
    return {
        try {
            // Every type: file managers do not know the backup's own extension.
            launcher.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            // No document picker on the device: nothing to choose from.
        }
    }
}

/**
 * The screen stays on while a backup, restore or deletion runs, whatever part of the app is shown: a phone that falls
 * asleep may stop the app. At the root of the app.
 */
@Composable
internal fun KeepScreenOnWhileWorking() {
    val work by LocalAppContainer.current.localDataWork.state.collectAsStateWithLifecycle()
    if (!work.running) return
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Says that a backup was restored. The screen that has started it cannot: a restore closes every open screen, because their
 * ids mean other objects now. At the root of the app, never above the lock screen.
 */
@Composable
internal fun RestoredNotice() {
    val work = LocalAppContainer.current.localDataWork
    val state by work.state.collectAsStateWithLifecycle()
    if (state.message?.text != R.string.local_message_restored) return
    AlertDialog(
        onDismissRequest = work::messageShown,
        icon = { Icon(Icons.Rounded.SettingsBackupRestore, contentDescription = null) },
        title = { Text(stringResource(R.string.local_message_restored)) },
        text = { Text(stringResource(R.string.local_restored_text)) },
        confirmButton = { TextButton(onClick = work::messageShown) { Text(stringResource(R.string.common_ok)) } },
    )
}

/** How far a long backup or restore is, and the way out of a restore that waits for a slow or dead cloud drive. */
@Composable
private fun LocalProgress(state: LocalDataUiState, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val progress = state.progress
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(state.cancellable) {
        slow = false
        if (state.cancellable) {
            delay(SLOW_FILE_MILLIS)
            slow = true
        }
    }
    // Without a progress the file is only being opened, or its app does not say how long it is.
    if (progress == null && !(state.cancellable && slow)) return
    val bar = Modifier
        .fillMaxWidth()
        .clearAndSetSemantics {}
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (progress != null) LinearProgressIndicator(progress = { progress / 100f }, modifier = bar) else LinearProgressIndicator(bar)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (progress != null) {
                    stringResource(R.string.local_progress, formatPercent(progress.toDouble()))
                } else {
                    stringResource(R.string.local_reading)
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.cancellable) TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
        }
    }
}

@Composable
private fun messageText(message: LocalMessage): String? =
    message.text?.let { stringResource(it) } ?: message.error?.let { errorMessage(it) }

@Composable
private fun LocalMessageBanner(message: LocalMessage?, modifier: Modifier = Modifier, onSeen: (LocalMessage) -> Unit) {
    if (message == null) return
    LaunchedEffect(message) { onSeen(message) }
    val main = messageText(message) ?: return
    val missing = message.missingAttachments
    val text = if (missing == 0) main else main + " " + pluralStringResource(R.plurals.local_message_backup_missing, missing, missing)
    val good = missing == 0 &&
        (message.text == R.string.local_message_backed_up || message.text == R.string.local_message_restored)
    InfoBanner(
        text = text,
        tone = when {
            good -> BannerTone.Success
            message.text == R.string.local_message_cancelled -> BannerTone.Info
            else -> BannerTone.Warning
        },
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun LocalDialogs(state: LocalDataUiState, status: LocalBackupStatus?, viewModel: LocalDataViewModel) {
    when (val dialog = state.dialog) {
        null -> Unit
        LocalDialog.Currency -> CurrencyDialog(onConfirm = viewModel::start, onDismiss = viewModel::dismissDialog)
        is LocalDialog.BackupPassword -> PasswordDialog(
            title = stringResource(R.string.local_backup_password_title),
            // Read before the place was chosen: what the password is for need not be told again.
            text = stringResource(if (dialog.placeChosen) R.string.local_backup_password_lost else R.string.local_backup_password_text),
            confirm = stringResource(if (dialog.placeChosen) R.string.local_backup else R.string.local_choose_place),
            isNew = true,
            onConfirm = viewModel::backupPasswordEntered,
            onDismiss = viewModel::dismissDialog,
        )
        is LocalDialog.RestorePassword -> PasswordDialog(
            title = stringResource(R.string.local_restore_title),
            text = stringResource(R.string.local_restore_text),
            confirm = stringResource(R.string.local_restore_confirm),
            isNew = false,
            onConfirm = viewModel::restore,
            onDismiss = viewModel::dismissDialog,
            warning = if (dialog.replaces) stringResource(R.string.local_restore_replaces) else null,
            message = state.message,
            onMessageSeen = viewModel::messageSeen,
        )
        LocalDialog.Delete -> DeleteDialog(
            notBackedUp = (status?.changes ?: 0) > 0,
            canBackUp = !state.unreadable,
            onDelete = viewModel::delete,
            onBackup = viewModel::backupClicked,
            onDismiss = viewModel::dismissDialog,
        )
    }
}

@Composable
private fun CurrencyDialog(onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val suggested = remember { LocalCurrencies.suggestedCode(AppLanguage.regionLocales(context)) }
    val currencies = remember { LocalCurrencies(suggested).all }
    var selected by rememberSaveable { mutableStateOf(suggested) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_currency_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_currency_text))
                LazyColumn(
                    state = rememberLazyListState(),
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .selectableGroup(),
                ) {
                    items(currencies, key = { it.code }) { currency ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = currency.code == selected,
                                    role = Role.RadioButton,
                                    onClick = { selected = currency.code },
                                ),
                        ) {
                            RadioButton(selected = currency.code == selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text("${currency.code} · ${currency.name}")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(selected) }) { Text(stringResource(R.string.local_currency_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/**
 * [isNew]: a password for a new backup, typed twice; else the one a backup was made with. Never kept in saved state. It is
 * kept low, because the keyboard takes half of the screen: [message], why the last password did not work, takes no box of
 * its own and goes with the first letter of the next one.
 */
@Composable
private fun PasswordDialog(
    title: String,
    text: String,
    confirm: String,
    isNew: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    warning: String? = null,
    message: LocalMessage? = null,
    onMessageSeen: (LocalMessage) -> Unit = {},
) {
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val longEnough = password.length >= BackupFile.MIN_PASSWORD_LENGTH
    val valid = if (isNew) longEnough && password == repeated else password.isNotEmpty()
    // The buttons may be under the keyboard.
    val onDone = { (valid && longEnough).also { if (it) onConfirm(password) } }
    if (message != null) LaunchedEffect(message) { onMessageSeen(message) }
    val failure = message?.let { messageText(it) }?.takeIf { password.isEmpty() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text)
                if (warning != null) InfoBanner(text = warning, tone = BannerTone.Warning)
                PasswordField(
                    value = password,
                    onValueChange = { password = it },
                    label = stringResource(R.string.local_password),
                    visible = visible,
                    onToggleVisible = { visible = !visible },
                    supporting = when {
                        failure != null -> failure
                        isNew && !longEnough -> stringResource(R.string.local_password_short, BackupFile.MIN_PASSWORD_LENGTH)
                        else -> null
                    },
                    onDone = onDone.takeIf { !isNew },
                    isError = failure != null,
                )
                if (isNew) {
                    val differs = repeated.isNotEmpty() && repeated != password
                    PasswordField(
                        value = repeated,
                        onValueChange = { repeated = it },
                        label = stringResource(R.string.local_password_again),
                        visible = visible,
                        onToggleVisible = { visible = !visible },
                        supporting = if (differs) stringResource(R.string.local_password_differs) else null,
                        onDone = onDone,
                        isError = differs,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(password) }, enabled = valid) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** [onDone]: for the keyboard's key that ends the typing, false when it only closes the keyboard; null: another field follows. */
@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    supporting: String?,
    onDone: (() -> Boolean)?,
    isError: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        supportingText = supporting?.let {
            { Text(it, modifier = if (isError) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier) }
        },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false,
            imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { if (onDone?.invoke() != true) defaultKeyboardAction(ImeAction.Done) }),
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = stringResource(if (visible) R.string.local_password_hide else R.string.local_password_show),
                )
            }
        },
    )
}

@Composable
private fun DeleteDialog(
    notBackedUp: Boolean,
    canBackUp: Boolean,
    onDelete: () -> Unit,
    onBackup: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.local_delete_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (notBackedUp) InfoBanner(text = stringResource(R.string.local_delete_not_backed_up), tone = BannerTone.Warning)
                Text(stringResource(R.string.local_delete_text))
                if (canBackUp) {
                    FilledTonalButton(onClick = onBackup, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.local_backup_first))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDelete) {
                Text(stringResource(R.string.local_delete_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
