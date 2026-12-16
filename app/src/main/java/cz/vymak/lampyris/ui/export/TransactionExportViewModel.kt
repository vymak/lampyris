package cz.vymak.lampyris.ui.export

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate
import java.util.UUID

/** A finished export in the app cache, ready to be shared or saved. */
@Immutable
data class ExportedFile(
    val kind: ExportKind,
    val file: File,
    val period: Period,
    /** Data rows of a CSV (one per split); null when the file could not be counted and for a PDF. */
    val rows: Int?,
    val sizeBytes: Long,
)

/** Result of the last "save to device" while the dialog is open (shown in the dialog). */
sealed interface ExportSaveStatus {
    data object Saved : ExportSaveStatus

    data class Failed(val error: Throwable) : ExportSaveStatus
}

/** One-shot messages for the snackbar of the screen (things that happen while the dialog is hidden). */
sealed interface ExportNotice {
    /** An export that ran in the background is ready (snackbar action opens the dialog). */
    data object Ready : ExportNotice

    /** An export that ran in the background failed. */
    data class Failed(val error: Throwable) : ExportNotice

    /** A copy saved after the dialog was gone (e.g. the picker result arrived after process death). */
    data object Saved : ExportNotice

    data class SaveFailed(val error: Throwable) : ExportNotice

    /** No app can receive the shared file (ActivityNotFoundException). */
    data object NoShareApp : ExportNotice

    /** No document picker for "save to device" (ActivityNotFoundException). */
    data object NoSaveApp : ExportNotice
}

/**
 * Where "Uložit do zařízení" writes: the document the user created with the system picker. Abstracted from
 * ContentResolver so the ViewModel is testable on the JVM.
 */
interface ExportSaveTarget {
    /** Opens the target for writing (truncating it). Blocking; throws IOException or SecurityException. */
    fun openOutput(): OutputStream

    /** Removes the empty or partly written document after a failed copy. Best effort, never throws. */
    fun discard()
}

data class TransactionExportUiState(
    val dialogVisible: Boolean = false,
    val kind: ExportKind = ExportKind.CSV,
    /** The PDF also lists every transaction of the period. */
    val withTransactions: Boolean = false,
    /** Day the presets are computed from (refreshed whenever the dialog opens). */
    val today: LocalDate = LocalDate.now(),
    val preset: ExportPeriodPreset = ExportPeriodPreset.THIS_MONTH,
    /** Range picked with "Vlastní rozsah…"; kept when the user switches to a preset and back. */
    val customPeriod: Period? = null,
    /** Period that is being exported right now (indeterminate: the CSV arrives only after the server built it all). */
    val exportingPeriod: Period? = null,
    /** The finished export; null while choosing the period. */
    val export: ExportedFile? = null,
    /** The last export failed (shown in the dialog above the period choice). */
    val error: Throwable? = null,
    /** A copy into a user-chosen document is being written. */
    val saving: Boolean = false,
    val saveStatus: ExportSaveStatus? = null,
    val notice: ExportNotice? = null,
) {
    /** The period the export would cover; null for a custom range that has not been picked yet. */
    val period: Period? get() = exportPeriod(preset, today, customPeriod)

    val exporting: Boolean get() = exportingPeriod != null

    val canExport: Boolean get() = !exporting && period != null

    /** Work the user should see as a thin progress bar on the screen while the dialog is hidden. */
    val backgroundWork: Boolean get() = saving || (exporting && !dialogVisible)
}

/**
 * Export of a period: the transactions as CSV (Firefly III `/data/export/transactions`, through [ExtrasRepository])
 * or the financial overview as PDF ([writeReport], drawn on the phone from the same API as the screens), into
 * [exportDir] (`cache/attachments`, a root of AppFileProvider, so the file can be shared). The dialog can be hidden
 * while the server works; the result is then announced with an [ExportNotice]. The export file is written under a
 * temporary name and renamed when complete, so a cancelled or failed export never leaves a partial file behind.
 */
class TransactionExportViewModel(
    private val extras: ExtrasRepository,
    private val exportDir: File,
    private val writeReport: suspend (period: Period, withTransactions: Boolean, target: File) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(TransactionExportUiState(today = clock()))
    val state: StateFlow<TransactionExportUiState> = _state.asStateFlow()

    private var exportJob: Job? = null
    private var generation = 0

    /**
     * Shows the dialog: the running export, the finished one (if its file still exists) or the period choice. A
     * pending "ready"/"failed" announcement is dropped, the dialog shows the same. With [kind] it opens on that format
     * (unless an export is running or finished).
     */
    fun open(kind: ExportKind? = null) {
        _state.update { current ->
            val export = current.export?.takeIf { it.file.isFile }
            current.copy(
                dialogVisible = true,
                kind = if (kind == null || current.exporting || export != null) current.kind else kind,
                today = clock(),
                export = export,
                saveStatus = if (export == null) null else current.saveStatus,
                notice = current.notice?.takeUnless { it is ExportNotice.Ready || it is ExportNotice.Failed },
            )
        }
    }

    /**
     * Back, outside tap or "Hotovo"/"Zrušit": hides the dialog. A running export goes on in the background; a
     * finished one is discarded from the dialog (the file stays in the cache for apps it was shared with). Ignored
     * while a copy is being saved.
     */
    fun close() {
        _state.update { current ->
            when {
                current.saving -> current
                current.exporting -> current.copy(dialogVisible = false)
                else -> current.copy(dialogVisible = false, export = null, error = null, saveStatus = null)
            }
        }
    }

    /** Hides the dialog but keeps the running or finished export (reopening the dialog shows it again). */
    fun hide() {
        _state.update { it.copy(dialogVisible = false) }
    }

    fun selectKind(kind: ExportKind) {
        _state.update { if (it.exporting) it else it.copy(kind = kind, error = null) }
    }

    fun setWithTransactions(enabled: Boolean) {
        _state.update { if (it.exporting) it else it.copy(withTransactions = enabled) }
    }

    fun selectPreset(preset: ExportPeriodPreset) {
        _state.update { if (it.exporting) it else it.copy(preset = preset) }
    }

    fun selectCustomPeriod(period: Period) {
        _state.update { if (it.exporting) it else it.copy(preset = ExportPeriodPreset.CUSTOM, customPeriod = period) }
    }

    /** "Jiné období": back to the period choice. */
    fun newExport() {
        _state.update {
            if (it.exporting || it.saving) it else it.copy(export = null, error = null, saveStatus = null, today = clock())
        }
    }

    /** Starts the export of the selected period. */
    fun export() {
        val current = _state.value
        if (!current.canExport || current.saving) return
        val period = current.period ?: return
        val kind = current.kind
        val gen = ++generation
        _state.update { it.copy(exportingPeriod = period, error = null, export = null, saveStatus = null) }
        exportJob = viewModelScope.launch {
            val target = File(exportDir, exportFileName(period, kind))
            // A unique temporary name: a cancelled export may still be finishing while the next one starts.
            val partial = File(exportDir, ".${target.name}-${UUID.randomUUID()}.part")
            try {
                val result = withContext(ioDispatcher) {
                    try {
                        if (!exportDir.isDirectory && !exportDir.mkdirs() && !exportDir.isDirectory) {
                            throw IOException("Cannot create the export directory")
                        }
                        when (kind) {
                            ExportKind.CSV -> extras.exportTransactionsCsv(period.start, period.end, partial)
                            ExportKind.PDF -> writeReport(period, current.withTransactions, partial)
                        }
                        ensureActive()
                        if (!partial.isFile) throw IOException("The export wrote no file")
                        if (target.exists() && !target.delete()) throw IOException("Cannot replace the previous export")
                        if (!partial.renameTo(target)) throw IOException("Cannot rename the export")
                    } catch (t: Throwable) {
                        partial.delete()
                        throw t
                    }
                    val rows = try {
                        if (kind == ExportKind.CSV) countCsvDataRows(target) else null
                    } catch (e: IOException) {
                        null
                    }
                    ExportedFile(kind = kind, file = target, period = period, rows = rows, sizeBytes = target.length())
                }
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        exportingPeriod = null,
                        export = result,
                        notice = if (it.dialogVisible) it.notice else ExportNotice.Ready,
                    )
                }
            } catch (e: CancellationException) {
                // Still active: not our cancellation but e.g. a withTimeout inside the data layer, i.e. a failure.
                if (!isActive) throw e
                onExportFailed(gen, e)
            } catch (e: Exception) {
                onExportFailed(gen, e)
            }
        }
    }

    private fun onExportFailed(gen: Int, error: Throwable) {
        if (gen != generation) return
        _state.update {
            it.copy(
                exportingPeriod = null,
                error = error,
                notice = if (it.dialogVisible) it.notice else ExportNotice.Failed(error),
            )
        }
    }

    /** "Zrušit export": stops waiting for the server and returns to the period choice. */
    fun cancelExport() {
        if (!_state.value.exporting) return
        generation++
        exportJob?.cancel()
        exportJob = null
        _state.update { it.copy(exportingPeriod = null) }
    }

    /**
     * Copies [source] (the finished export) into [target], the document the user created in the system picker.
     * The result shows in the dialog when it is open, else as a notice. A failed copy removes the half-written
     * document.
     */
    fun saveCopy(source: File, target: ExportSaveTarget) {
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, saveStatus = null) }
        viewModelScope.launch {
            val failure = copyExport(source, target, ioDispatcher)
            _state.update { current ->
                val inDialog = current.dialogVisible && current.export?.file == source
                when {
                    failure is ExportFileMissingException && inDialog ->
                        // The dialog cannot offer this file any more: back to the period choice.
                        current.copy(saving = false, export = null, error = failure, saveStatus = null)
                    failure == null && inDialog -> current.copy(saving = false, saveStatus = ExportSaveStatus.Saved)
                    failure == null -> current.copy(saving = false, notice = ExportNotice.Saved)
                    inDialog -> current.copy(saving = false, saveStatus = ExportSaveStatus.Failed(failure))
                    else -> current.copy(saving = false, notice = ExportNotice.SaveFailed(failure))
                }
            }
        }
    }

    /** The file of the finished export vanished before it could be shared or saved: back to the period choice. */
    fun onFileMissing() {
        _state.update { it.copy(export = null, error = ExportFileMissingException(), saveStatus = null) }
    }

    /**
     * Sharing or the document picker could not start ([ExportNotice.NoShareApp] / [ExportNotice.NoSaveApp]): the
     * dialog is hidden (keeping the export) so the snackbar is not covered by its scrim.
     */
    fun onLaunchFailed(notice: ExportNotice) {
        _state.update { it.copy(dialogVisible = false, notice = notice) }
    }

    fun onNoticeShown() {
        _state.update { it.copy(notice = null) }
    }
}
