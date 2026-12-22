package cz.vymak.lampyris.ui.export

import android.content.ActivityNotFoundException
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.DateRangePickerDialog
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.cardBorder
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.transactions.formatFileSize
import kotlinx.coroutines.TimeoutCancellationException
import java.io.File
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import javax.net.ssl.SSLException

/**
 * The export of a period (transactions as CSV, financial overview as PDF) for a screen: the export dialog (while
 * [TransactionExportViewModel] says it is visible), the "save to device" document picker, sharing, and the export's snackbar messages in
 * [snackbarHostState]. Call it unconditionally at the screen root: the picker launcher must be registered even while
 * the dialog is closed, so a result that arrives after process death (or while the app lock hides the screen) is
 * still delivered; the file it saves is remembered in saved state for the same reason.
 */
@Composable
fun TransactionExportHost(
    viewModel: TransactionExportViewModel,
    snackbarHostState: SnackbarHostState,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val state by viewModel.state.collectAsStateWithLifecycle()

    var pendingSavePath by rememberSaveable { mutableStateOf<String?>(null) }
    val onDocument: (Uri?) -> Unit = { uri ->
        val path = pendingSavePath
        pendingSavePath = null
        if (uri != null && path != null) {
            viewModel.saveCopy(File(path), ContentUriSaveTarget(context.applicationContext.contentResolver, uri))
        }
    }
    val createCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(CSV_MIME_TYPE), onDocument)
    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PDF_MIME_TYPE), onDocument)

    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        val opensDialog = notice is ExportNotice.Ready || notice is ExportNotice.Failed
        val result = snackbarHostState.showSnackbar(
            message = noticeText(resources, notice),
            actionLabel = if (opensDialog) resources.getString(R.string.export_show) else null,
            duration = if (notice is ExportNotice.Saved) SnackbarDuration.Short else SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed && opensDialog) viewModel.open()
        viewModel.onNoticeShown()
    }

    if (state.dialogVisible) {
        val shareSubject = state.export?.let {
            stringResource(
                if (it.kind == ExportKind.PDF) R.string.report_share_subject else R.string.export_share_subject,
                it.period.label,
            )
        }.orEmpty()
        val chooserTitle = stringResource(R.string.export_share_chooser)
        TransactionExportDialog(
            state = state,
            onSelectKind = viewModel::selectKind,
            onWithTransactions = viewModel::setWithTransactions,
            onSelectPreset = viewModel::selectPreset,
            onSelectCustomPeriod = viewModel::selectCustomPeriod,
            onExport = viewModel::export,
            onCancelExport = viewModel::cancelExport,
            onHide = viewModel::hide,
            onClose = viewModel::close,
            onNewExport = viewModel::newExport,
            onShare = share@{ export ->
                if (!export.file.isFile) {
                    viewModel.onFileMissing()
                    return@share
                }
                val intent = try {
                    exportShareIntent(context, export.file, export.kind.mimeType, shareSubject, chooserTitle)
                } catch (e: IllegalArgumentException) {
                    // Not in a FileProvider root (cannot happen for exportDirectory()); treat as gone.
                    viewModel.onFileMissing()
                    return@share
                }
                try {
                    context.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    viewModel.onLaunchFailed(ExportNotice.NoShareApp)
                }
            },
            onSave = { export ->
                if (!export.file.isFile) {
                    viewModel.onFileMissing()
                } else {
                    pendingSavePath = export.file.absolutePath
                    try {
                        (if (export.kind == ExportKind.PDF) createPdf else createCsv).launch(export.file.name)
                    } catch (e: ActivityNotFoundException) {
                        pendingSavePath = null
                        viewModel.onLaunchFailed(ExportNotice.NoSaveApp)
                    }
                }
            },
        )
    }
}

private enum class ExportPhase { Choice, Running, Ready }

/**
 * Stateless export dialog (previewable). One dialog window for all three phases, so it does not blink when the
 * phase changes: the period choice, the running export (can be hidden or cancelled) and the finished file with
 * "Sdílet" and "Uložit do zařízení".
 */
@Composable
fun TransactionExportDialog(
    state: TransactionExportUiState,
    onSelectKind: (ExportKind) -> Unit,
    onWithTransactions: (Boolean) -> Unit,
    onSelectPreset: (ExportPeriodPreset) -> Unit,
    onSelectCustomPeriod: (Period) -> Unit,
    onExport: () -> Unit,
    onCancelExport: () -> Unit,
    onHide: () -> Unit,
    onClose: () -> Unit,
    onNewExport: () -> Unit,
    onShare: (ExportedFile) -> Unit,
    onSave: (ExportedFile) -> Unit,
) {
    val export = state.export
    val phase = when {
        state.exporting -> ExportPhase.Running
        export != null -> ExportPhase.Ready
        else -> ExportPhase.Choice
    }
    var pickingCustomRange by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = {
            when (phase) {
                // Back or an outside tap only hides the dialog; the export goes on.
                ExportPhase.Running -> onHide()
                ExportPhase.Ready -> if (!state.saving) onClose()
                ExportPhase.Choice -> onClose()
            }
        },
        icon = {
            if (phase == ExportPhase.Ready) {
                Icon(imageVector = Icons.Rounded.CheckCircle, contentDescription = null)
            } else {
                Icon(imageVector = Icons.Rounded.FileDownload, contentDescription = null)
            }
        },
        title = {
            Text(
                text = stringResource(
                    when (phase) {
                        ExportPhase.Choice -> R.string.export_title
                        ExportPhase.Running -> R.string.export_running_title
                        ExportPhase.Ready -> R.string.export_ready_title
                    },
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .animateContentSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                when (phase) {
                    ExportPhase.Choice -> ChoiceContent(
                        state = state,
                        onSelectKind = onSelectKind,
                        onWithTransactions = onWithTransactions,
                        onSelectPreset = onSelectPreset,
                        onPickCustomRange = { pickingCustomRange = true },
                    )
                    ExportPhase.Running -> RunningContent(period = state.exportingPeriod)
                    ExportPhase.Ready -> if (export != null) {
                        ReadyContent(
                            export = export,
                            saving = state.saving,
                            saveStatus = state.saveStatus,
                            onShare = { onShare(export) },
                            onSave = { onSave(export) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (phase) {
                ExportPhase.Choice -> TextButton(onClick = onExport, enabled = state.canExport) {
                    Text(stringResource(if (state.kind == ExportKind.PDF) R.string.report_start else R.string.export_start))
                }
                ExportPhase.Running -> TextButton(onClick = onHide) {
                    Text(stringResource(R.string.export_hide))
                }
                ExportPhase.Ready -> TextButton(onClick = onClose, enabled = !state.saving) {
                    Text(stringResource(R.string.common_done))
                }
            }
        },
        dismissButton = {
            when (phase) {
                ExportPhase.Choice -> TextButton(onClick = onClose) {
                    Text(stringResource(R.string.common_cancel))
                }
                ExportPhase.Running -> TextButton(onClick = onCancelExport) {
                    Text(stringResource(R.string.export_cancel))
                }
                ExportPhase.Ready -> TextButton(onClick = onNewExport, enabled = !state.saving) {
                    Text(stringResource(R.string.export_other_period))
                }
            }
        },
    )

    if (pickingCustomRange && phase == ExportPhase.Choice) {
        DateRangePickerDialog(
            initial = state.customPeriod ?: state.period,
            onDismiss = { pickingCustomRange = false },
            onConfirm = { period ->
                pickingCustomRange = false
                onSelectCustomPeriod(period)
            },
        )
    }
}

// ---- Phase content ----

@Composable
private fun ChoiceContent(
    state: TransactionExportUiState,
    onSelectKind: (ExportKind) -> Unit,
    onWithTransactions: (Boolean) -> Unit,
    onSelectPreset: (ExportPeriodPreset) -> Unit,
    onPickCustomRange: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val error = state.error
        if (error != null) {
            InfoBanner(
                text = exportErrorText(error),
                tone = BannerTone.Error,
                title = stringResource(R.string.export_failed_title),
            )
        }
        KindSelector(selected = state.kind, onSelect = onSelectKind)
        Text(
            text = stringResource(R.string.export_period),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Column(modifier = Modifier.selectableGroup()) {
            ExportPeriodPreset.entries.forEach { preset ->
                val period = exportPeriod(preset, state.today, state.customPeriod)
                PresetRow(
                    label = stringResource(presetLabelRes(preset)),
                    supporting = period?.label ?: stringResource(R.string.export_period_custom_none),
                    selected = state.preset == preset,
                    // "Vlastní rozsah…" always opens the picker, also to change a range picked before.
                    onClick = if (preset == ExportPeriodPreset.CUSTOM) onPickCustomRange else { { onSelectPreset(preset) } },
                )
            }
        }
        if (state.kind == ExportKind.PDF) WithTransactionsRow(state.withTransactions, onWithTransactions)
        Text(
            text = stringResource(
                when {
                    state.kind == ExportKind.PDF -> R.string.report_hint
                    LocalOfflineData.current -> R.string.local_export_hint
                    else -> R.string.export_hint
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KindSelector(selected: ExportKind, onSelect: (ExportKind) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        ExportKind.entries.forEachIndexed { index, kind ->
            SegmentedButton(
                selected = kind == selected,
                onClick = { onSelect(kind) },
                shape = SegmentedButtonDefaults.itemShape(index, ExportKind.entries.size),
                // The labels need the room.
                icon = {},
            ) {
                Text(
                    text = stringResource(if (kind == ExportKind.PDF) R.string.report_format_pdf else R.string.report_format_csv),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun WithTransactionsRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.report_with_transactions),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(stringResource(R.string.report_with_transactions_text), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun presetLabelRes(preset: ExportPeriodPreset): Int = when (preset) {
    ExportPeriodPreset.THIS_MONTH -> R.string.common_period_this_month
    ExportPeriodPreset.LAST_MONTH -> R.string.common_period_last_month
    ExportPeriodPreset.THIS_YEAR -> R.string.export_period_this_year
    ExportPeriodPreset.CUSTOM -> R.string.common_period_custom
}

@Composable
private fun PresetRow(
    label: String,
    supporting: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The whole row is the radio button (onClick = null keeps one touch target and one announcement).
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = supporting,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RunningContent(period: Period?) {
    val progressDescription = stringResource(R.string.export_running_progress)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (period != null) {
            Text(
                text = stringResource(R.string.export_running_period, period.label),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        // Indeterminate: the server builds the whole CSV before the first byte arrives.
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = progressDescription },
        )
        Text(
            text = stringResource(R.string.export_running_hint),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun ReadyContent(
    export: ExportedFile,
    saving: Boolean,
    saveStatus: ExportSaveStatus?,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ExportFileCard(export)
        if (export.rows == 0) {
            InfoBanner(text = stringResource(R.string.export_empty))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(
                icon = { Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize)) },
                label = stringResource(R.string.export_share),
                enabled = !saving,
                onClick = onShare,
            )
            ActionButton(
                icon = { Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize)) },
                label = stringResource(R.string.export_save),
                enabled = !saving,
                onClick = onSave,
            )
        }
        SaveStatusLine(saving = saving, status = saveStatus)
    }
}

@Composable
private fun ExportFileCard(export: ExportedFile) {
    val details = if (export.rows != null) {
        stringResource(
            R.string.export_file_details,
            export.period.label,
            pluralStringResource(R.plurals.export_rows, export.rows, export.rows),
            formatFileSize(export.sizeBytes),
        )
    } else {
        stringResource(R.string.export_file_details_no_rows, export.period.label, formatFileSize(export.sizeBytes))
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = cardBorder(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(icon = Icons.Rounded.Description, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = export.file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ActionButton(
    icon: @Composable () -> Unit,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
    ) {
        icon()
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(label)
    }
}

/** "Ukládání…", "Soubor je uložený v zařízení." or the save error; announced by screen readers when it changes. */
@Composable
private fun SaveStatusLine(saving: Boolean, status: ExportSaveStatus?) {
    if (!saving && status == null) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            saving -> {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(text = stringResource(R.string.export_saving), style = MaterialTheme.typography.bodyMedium)
            }
            status is ExportSaveStatus.Saved -> {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.financeColors.income,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.export_saved),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            status is ExportSaveStatus.Failed -> Text(
                text = saveErrorText(LocalResources.current, status.error),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

// ---- Texts ----

/** Czech text for a failed export; server errors through [errorMessage] (with the local network hint). */
@Composable
@ReadOnlyComposable
private fun exportErrorText(error: Throwable): String =
    if (error is FireflyException) errorMessage(error) else exportErrorText(LocalResources.current, error)

/**
 * Czech text for a failed export: server errors through [errorMessage]; network failures the data layer did not
 * wrap (e.g. while the CSV streams in) as a network error; other local IO as "could not write the file".
 */
internal fun exportErrorText(resources: Resources, error: Throwable): String = when {
    error is FireflyException -> errorMessage(resources, error)
    error is ExportFileMissingException -> resources.getString(R.string.export_error_file_missing)
    error is TimeoutCancellationException -> errorMessage(resources, FireflyException.Network(SocketTimeoutException()))
    error.isNetworkFailure() -> errorMessage(resources, FireflyException.Network(error))
    error is IOException || error is SecurityException -> resources.getString(R.string.export_error_file)
    else -> errorMessage(resources, error)
}

/** Czech text for a failed copy into the document picked with "Uložit do zařízení". */
internal fun saveErrorText(resources: Resources, error: Throwable): String = when (error) {
    is ExportFileMissingException -> resources.getString(R.string.export_error_file_missing)
    else -> resources.getString(R.string.export_error_save)
}

private fun Throwable.isNetworkFailure(): Boolean =
    this is SocketException || this is SocketTimeoutException || this is UnknownHostException ||
        this is SSLException || this is ProtocolException

private fun noticeText(resources: Resources, notice: ExportNotice): String = when (notice) {
    ExportNotice.Ready -> resources.getString(R.string.export_ready_snackbar)
    is ExportNotice.Failed -> resources.getString(R.string.export_failed_snackbar, exportErrorText(resources, notice.error))
    ExportNotice.Saved -> resources.getString(R.string.export_saved_snackbar)
    is ExportNotice.SaveFailed -> resources.getString(R.string.export_save_failed_snackbar, saveErrorText(resources, notice.error))
    ExportNotice.NoShareApp -> resources.getString(R.string.export_no_share_app)
    ExportNotice.NoSaveApp -> resources.getString(R.string.export_no_save_app)
}

// ---- Previews ----

private val PreviewDay: LocalDate = LocalDate.of(2026, 12, 10)

@Composable
private fun ExportDialogPreview(state: TransactionExportUiState) {
    LampyrisTheme(dynamicColor = false) {
        TransactionExportDialog(
            state = state,
            onSelectKind = {},
            onWithTransactions = {},
            onSelectPreset = {},
            onSelectCustomPeriod = {},
            onExport = {},
            onCancelExport = {},
            onHide = {},
            onClose = {},
            onNewExport = {},
            onShare = {},
            onSave = {},
        )
    }
}

@Preview(name = "Choice", showBackground = true)
@Preview(name = "Choice dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ExportChoicePreview() {
    ExportDialogPreview(TransactionExportUiState(dialogVisible = true, today = PreviewDay))
}

@Preview(name = "Choice PDF", showBackground = true)
@Composable
private fun ExportPdfChoicePreview() {
    ExportDialogPreview(TransactionExportUiState(dialogVisible = true, kind = ExportKind.PDF, today = PreviewDay))
}

@Preview(name = "Choice after an error", showBackground = true)
@Composable
private fun ExportErrorPreview() {
    ExportDialogPreview(
        TransactionExportUiState(
            dialogVisible = true,
            today = PreviewDay,
            preset = ExportPeriodPreset.CUSTOM,
            customPeriod = Period(LocalDate.of(2024, 1, 1), PreviewDay),
            error = FireflyException.Server(504, "Gateway Timeout"),
        ),
    )
}

@Preview(name = "Running", showBackground = true)
@Composable
private fun ExportRunningPreview() {
    ExportDialogPreview(
        TransactionExportUiState(dialogVisible = true, today = PreviewDay, exportingPeriod = Period.thisMonth(PreviewDay)),
    )
}

@Preview(name = "Ready", showBackground = true)
@Preview(name = "Ready dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ExportReadyPreview() {
    val period = Period.thisMonth(PreviewDay)
    ExportDialogPreview(
        TransactionExportUiState(
            dialogVisible = true,
            today = PreviewDay,
            export = ExportedFile(ExportKind.CSV, File(exportFileName(period)), period, rows = 42, sizeBytes = 18_431),
            saveStatus = ExportSaveStatus.Saved,
        ),
    )
}
