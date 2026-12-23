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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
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
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.settings.SettingsItem
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A backup older than this with changes since then is worth a warning. */
private val BACKUP_DUE_AFTER: Duration = Duration.ofDays(30)

/** A backup made this much later than now was made with a wrong clock: how old it is cannot be known. */
private val BACKUP_FROM_FUTURE: Duration = Duration.ofDays(1)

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
 * Onboarding: start without a server, or from a backup. Switching the mode replaces onboarding by itself. What runs is in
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
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledTonalButton(
            onClick = viewModel::startClicked,
            enabled = active,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
        ) {
            if (state.busy) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.local_start))
        }
        Text(
            text = stringResource(R.string.local_start_supporting),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        LocalProgress(state)
        LocalMessageBanner(state.message, onSeen = viewModel::messageSeen)
        TextButton(onClick = pickBackup, enabled = active) { Text(stringResource(R.string.local_restore)) }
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
    LocalProgress(state, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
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

/** How far a long backup or restore is. */
@Composable
private fun LocalProgress(state: LocalDataUiState, modifier: Modifier = Modifier) {
    val progress = state.progress ?: return
    val text = stringResource(R.string.local_progress, formatPercent(progress.toDouble()))
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(
            progress = { progress / 100f },
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {},
        )
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LocalMessageBanner(message: LocalMessage?, modifier: Modifier = Modifier, onSeen: (LocalMessage) -> Unit) {
    if (message == null) return
    LaunchedEffect(message) { onSeen(message) }
    val main = message.text?.let { stringResource(it) } ?: message.error?.let { errorMessage(it) } ?: return
    val missing = message.missingAttachments
    val text = if (missing == 0) main else main + " " + pluralStringResource(R.plurals.local_message_backup_missing, missing, missing)
    val good = missing == 0 &&
        (message.text == R.string.local_message_backed_up || message.text == R.string.local_message_restored)
    InfoBanner(
        text = text,
        tone = if (good) BannerTone.Success else BannerTone.Warning,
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
            text = stringResource(R.string.local_backup_password_text),
            warning = if (dialog.placeChosen) stringResource(R.string.local_backup_password_lost) else null,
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

/** [isNew]: a password for a new backup, typed twice; else the one a backup was made with. Never kept in saved state. */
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text)
                if (warning != null) InfoBanner(text = warning, tone = BannerTone.Warning)
                LocalMessageBanner(message, onSeen = onMessageSeen)
                PasswordField(
                    value = password,
                    onValueChange = { password = it },
                    label = stringResource(R.string.local_password),
                    visible = visible,
                    onToggleVisible = { visible = !visible },
                    supporting = if (isNew && !longEnough) {
                        stringResource(R.string.local_password_short, BackupFile.MIN_PASSWORD_LENGTH)
                    } else {
                        null
                    },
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
                        isError = differs,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(password) }, enabled = valid) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    supporting: String?,
    isError: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        supportingText = supporting?.let { { Text(it) } },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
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
