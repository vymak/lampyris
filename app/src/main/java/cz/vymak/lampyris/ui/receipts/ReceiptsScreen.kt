package cz.vymak.lampyris.ui.receipts

import android.content.ActivityNotFoundException
import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.files.MediaFiles
import cz.vymak.lampyris.files.OpenAttachmentDocuments
import cz.vymak.lampyris.ui.accounts.NewAccount
import cz.vymak.lampyris.ui.accounts.NewAccountEffect
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.editor.EditorSection
import cz.vymak.lampyris.ui.editor.ScannableKind
import cz.vymak.lampyris.ui.editor.formatFileSize
import cz.vymak.lampyris.ui.settings.AiConsentDialog
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.transactions.rememberAttachmentPickers
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The largest file the app uploads as an attachment (the limit of MediaFiles.copyToCache). */
private const val MAX_FILE_BYTES = 20L * 1024 * 1024

private val DOCUMENT_TYPES = arrayOf("image/*", "application/pdf")

/**
 * "Účtenky": many receipt photos and PDFs at once, taken with the camera, picked, or shared from another app. Each
 * becomes a row that the AI (after the receipt consent) or the user fills in. A receipt of a stored payment is attached
 * to it, others become new expenses; "Save selected" does it one by one after a confirmation. Without an account to pay
 * from the edited receipt leads to a new one ([newAccount]). See [ReceiptsViewModel].
 */
@Composable
fun ReceiptsScreen(
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onOpenPlus: () -> Unit,
    newAccount: NewAccount = NewAccount(),
) {
    val container = LocalAppContainer.current
    val viewModel: ReceiptsViewModel = viewModel {
        ReceiptsViewModel(
            repository = container.repository,
            attachments = container.attachments,
            ai = container.ai,
            files = MediaReceiptFiles(container.appContext),
            defaultAccountId = { container.settingsRepository.settings.first().defaultAccountId },
            savedState = createSavedStateHandle(),
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    NewAccountEffect(newAccount) { viewModel.onAccountCreated() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val currentResources by rememberUpdatedState(resources)

    fun showMessage(text: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = text, withDismissAction = true, duration = SnackbarDuration.Long)
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event -> showMessage(eventText(currentResources, event)) }
    }

    // Receipts shared from another app: taken over by the screen that is shown, also when it already has a batch.
    val shared by container.receiptInbox.pending.collectAsStateWithLifecycle()
    LaunchedEffect(shared) {
        if (shared.isNotEmpty()) container.receiptInbox.takeAll().forEach(viewModel::onShared)
    }

    // Registered unconditionally: a result after a process death finds its launcher again.
    val camera = rememberAttachmentPickers(
        onPhotoTaken = { file, saved -> if (saved && file.length() > 0L) viewModel.onPhotoTaken(file) else file.delete() },
        onDocumentPicked = { uri -> viewModel.onPicked(listOf(uri)) },
        onLaunchFailed = { res -> showMessage(resources.getString(res)) },
    )
    val pickPhotos = rememberLauncherForActivityResult(remember { ActivityResultContracts.PickMultipleVisualMedia() }) { uris ->
        if (uris.isNotEmpty()) viewModel.onPicked(uris)
    }
    val pickFiles = rememberLauncherForActivityResult(remember { OpenAttachmentDocuments() }) { uris ->
        if (uris.isNotEmpty()) viewModel.onPicked(uris)
    }

    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var discarding by rememberSaveable { mutableStateOf(false) }

    val unsaved = state.rows.any { it.saved == null }
    val requestBack: () -> Unit = {
        when {
            state.saving -> Unit
            unsaved -> discarding = true
            else -> onBack()
        }
    }
    // While saving, back is swallowed, as in the editors.
    BackHandler(enabled = state.saving || unsaved, onBack = requestBack)

    ReceiptsContent(
        state = state,
        snackbarHostState = snackbarHostState,
        actions = ReceiptsActions(
            onBack = requestBack,
            onTakePhoto = camera.takePhoto,
            onPickPhotos = {
                try {
                    pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } catch (_: ActivityNotFoundException) {
                    showMessage(resources.getString(R.string.receipts_no_photo_picker))
                }
            },
            onPickFiles = {
                try {
                    pickFiles.launch(DOCUMENT_TYPES)
                } catch (_: ActivityNotFoundException) {
                    showMessage(resources.getString(R.string.receipts_no_file_picker))
                }
            },
            onSelectAll = viewModel::setAllSelected,
            onReadAll = viewModel::onReadAll,
            onStopReading = viewModel::onStopReading,
            onRemoveSaved = viewModel::removeSaved,
            onRetryCheck = viewModel::onRetryCheck,
            onSave = { confirming = true },
            onStopSaving = viewModel::onStopSaving,
            onOpenPlus = onOpenPlus,
            row = ReceiptRowActions(
                onSelect = viewModel::setSelected,
                onEdit = { editing = it },
                onRead = viewModel::onRead,
                onRemove = viewModel::removeRow,
                onAsNew = viewModel::setAsNew,
                onOpenTransaction = onOpenTransaction,
            ),
        ),
    )

    val editedRow = state.rows.firstOrNull { it.key == editing && !it.isStored }
    if (editedRow != null) {
        ReceiptEditDialog(
            row = editedRow,
            accounts = state.accountList,
            budgets = state.budgets,
            onBudgetMenuOpen = viewModel::onBudgetMenuOpen,
            suggestMerchants = viewModel::suggestMerchants,
            suggestCategories = viewModel::suggestCategories,
            onOpenFile = {
                if (!MediaFiles.openWithViewer(context, editedRow.file, editedRow.mime)) {
                    showMessage(resources.getString(R.string.receipts_open_file_failed))
                }
            },
            onNewAccount = { newAccount.open(listOf(AccountType.ASSET)) }.takeIf { state.hasNoAccount },
            onApply = {
                viewModel.onEdit(editedRow.key, it)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
    if (confirming && state.canSave) {
        ConfirmSaveDialog(
            state = state,
            onConfirm = {
                confirming = false
                viewModel.save()
            },
            onDismiss = { confirming = false },
        )
    }
    if (state.consentFor != null) {
        AiConsentDialog(onAgree = viewModel::onConsentAgreed, onDismiss = viewModel::onConsentDismissed)
    }
    if (discarding) {
        ConfirmDialog(
            title = stringResource(R.string.receipts_discard_title),
            text = stringResource(R.string.receipts_discard_text),
            confirmLabel = stringResource(R.string.receipts_discard_confirm),
            dismissLabel = stringResource(R.string.receipts_keep),
            destructive = true,
            onConfirm = {
                discarding = false
                onBack()
            },
            onDismiss = { discarding = false },
        )
    }
}

private fun eventText(resources: Resources, event: ReceiptsEvent): String = when (event) {
    is ReceiptsEvent.AddedFromShare ->
        resources.getQuantityString(R.plurals.receipts_shared_added, event.count, event.count)
    is ReceiptsEvent.Rejected -> resources.getString(
        R.string.receipts_rejected,
        event.files.joinToString(", ", limit = MAX_NAMED_FILES, truncated = "…") { file ->
            val name = file.name.ifBlank { resources.getString(R.string.receipts_unnamed_file) }
            when (file.reason) {
                RejectReason.TYPE -> resources.getString(R.string.receipts_reason_type, name)
                RejectReason.SIZE -> resources.getString(R.string.receipts_reason_size, name, formatFileSize(MAX_FILE_BYTES))
                RejectReason.EMPTY -> resources.getString(R.string.receipts_reason_empty, name)
                RejectReason.DUPLICATE -> resources.getString(R.string.receipts_reason_duplicate, name)
                RejectReason.UNREADABLE -> resources.getString(R.string.receipts_reason_unreadable, name)
                RejectReason.LIMIT -> resources.getString(R.string.receipts_reason_limit, name, MAX_RECEIPTS)
            }
        },
    )
}

private const val MAX_NAMED_FILES = 4

/** Callbacks of [ReceiptsContent]; no-ops in previews. */
@Immutable
internal class ReceiptsActions(
    val onBack: () -> Unit = {},
    val onTakePhoto: () -> Unit = {},
    val onPickPhotos: () -> Unit = {},
    val onPickFiles: () -> Unit = {},
    val onSelectAll: (Boolean) -> Unit = {},
    val onReadAll: () -> Unit = {},
    val onStopReading: () -> Unit = {},
    val onRemoveSaved: () -> Unit = {},
    val onRetryCheck: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onStopSaving: () -> Unit = {},
    val onOpenPlus: () -> Unit = {},
    val row: ReceiptRowActions = ReceiptRowActions(),
)

/** Stateless content of [ReceiptsScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReceiptsContent(
    state: ReceiptsUiState,
    snackbarHostState: SnackbarHostState,
    actions: ReceiptsActions,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.receipts_title)) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack, enabled = !state.saving) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
            )
        },
        bottomBar = { if (state.rows.isNotEmpty()) SaveBar(state = state, actions = actions) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "add") { AddCard(state = state, actions = actions) }
                if (state.ai != null && !state.aiReady) {
                    item(key = "no_ai") {
                        val locked = !state.ai.unlocked
                        InfoBanner(
                            text = stringResource(if (locked) R.string.receipts_ai_plus else R.string.receipts_no_ai),
                            icon = Icons.Rounded.AutoAwesome,
                            actionBelow = if (locked) {
                                { TextButton(onClick = actions.onOpenPlus) { Text(stringResource(R.string.plus_offer_action)) } }
                            } else {
                                null
                            },
                        )
                    }
                }
                state.summary?.let { summary -> item(key = "summary") { SummaryBanner(summary) } }
                if (state.rows.isNotEmpty()) {
                    item(key = "header") { ListHeader(state = state, actions = actions) }
                    items(state.rows, key = { it.key }) { row ->
                        ReceiptRowCard(row = row, state = state, actions = actions.row, modifier = Modifier.animateItem())
                    }
                }
            }
        }
    }
}

/** What the screen does, and the camera and both pickers. */
@Composable
private fun AddCard(state: ReceiptsUiState, actions: ReceiptsActions) {
    EditorSection {
        Text(text = stringResource(R.string.receipts_intro), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton(
                onClick = actions.onTakePhoto,
                enabled = !state.saving,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) { ButtonContent(Icons.Rounded.PhotoCamera, stringResource(R.string.receipts_take_photo)) }
            OutlinedButton(
                onClick = actions.onPickPhotos,
                enabled = !state.saving,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) { ButtonContent(Icons.Rounded.PhotoLibrary, stringResource(R.string.receipts_pick_photos)) }
            OutlinedButton(
                onClick = actions.onPickFiles,
                enabled = !state.saving,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) { ButtonContent(Icons.Rounded.FolderOpen, stringResource(R.string.receipts_pick_files)) }
        }
        if (state.adding > 0) {
            BusyRow(stringResource(R.string.receipts_adding))
        } else {
            Text(
                text = stringResource(R.string.receipts_formats, formatFileSize(MAX_FILE_BYTES)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ButtonContent(icon: ImageVector, text: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(text)
}

@Composable
private fun BusyRow(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** "Select all", the number of receipts, the AI's progress and the actions for the whole list. */
@Composable
private fun ListHeader(state: ReceiptsUiState, actions: ReceiptsActions) {
    val settled = state.rows.filter(state::isSettled)
    val allSelected = settled.isNotEmpty() && settled.all(state::isSelected)
    val left = state.rows.count { it.isReading }
    val readable = state.unreadRows.size
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val label = stringResource(R.string.receipts_select_all)
            Checkbox(
                checked = allSelected,
                onCheckedChange = actions.onSelectAll,
                enabled = !state.saving && settled.isNotEmpty(),
                modifier = Modifier.semantics { contentDescription = label },
            )
            Text(
                text = stringResource(R.string.receipts_rows, state.rows.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            if (state.rows.any { it.saved != null }) {
                TextButton(onClick = actions.onRemoveSaved, enabled = !state.saving) {
                    Text(stringResource(R.string.receipts_remove_saved))
                }
            }
        }
        if (left > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BusyRow(stringResource(R.string.receipts_reading_left, left), modifier = Modifier.weight(1f))
                if (state.rows.any { it.scan == ScanState.QUEUED }) {
                    TextButton(onClick = actions.onStopReading) { Text(stringResource(R.string.receipts_stop)) }
                }
            }
        }
        if (readable > 0) {
            FilledTonalButton(
                onClick = actions.onReadAll,
                enabled = !state.saving,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) { ButtonContent(Icons.Rounded.AutoAwesome, stringResource(R.string.receipts_read_all, readable)) }
        }
    }
}

@Composable
private fun SummaryBanner(summary: SaveSummary) {
    val text = listOfNotNull(
        stringResource(R.string.receipts_result, summary.created).takeIf { summary.created > 0 || summary.attached == 0 },
        stringResource(R.string.receipts_result_attached, summary.attached).takeIf { summary.attached > 0 },
        stringResource(R.string.receipts_result_failed, summary.failed).takeIf { summary.failed > 0 },
    ).joinToString(" ")
    InfoBanner(
        text = text,
        tone = if (summary.failed > 0) BannerTone.Error else BannerTone.Success,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** "Save selected", or why it has to wait; the progress while saving. */
@Composable
private fun SaveBar(state: ReceiptsUiState, actions: ReceiptsActions) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val progress = state.progress
            val check = state.check
            if (progress != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.receipts_progress, minOf(progress.done + 1, progress.total), progress.total),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    TextButton(onClick = actions.onStopSaving, enabled = !state.stopping) {
                        Text(stringResource(if (state.stopping) R.string.receipts_stopping else R.string.receipts_stop))
                    }
                }
                LinearProgressIndicator(
                    progress = { progress.done.toFloat() / progress.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(),
                )
                return@Column
            }
            val selected = state.selectedRows.size
            when {
                check is StoredCheck.Failed -> InfoBanner(
                    text = stringResource(R.string.receipts_check_failed) + "\n" + errorMessage(check.error),
                    tone = BannerTone.Warning,
                    action = { TextButton(onClick = actions.onRetryCheck) { Text(stringResource(R.string.common_retry)) } },
                )
                check is StoredCheck.Loading -> BusyRow(stringResource(R.string.receipts_checking))
                selected == 0 -> Text(
                    text = stringResource(R.string.receipts_nothing_selected),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = actions.onSave, enabled = state.canSave, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.receipts_save_button, selected))
            }
        }
    }
}

/** What "Save selected" is about to do. */
@Composable
private fun ConfirmSaveDialog(state: ReceiptsUiState, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val selected = state.selectedRows
    val attached = selected.count { state.attachTo(it) != null }
    val finishing = selected.count { it.created != null }
    val new = selected.filter { it.created == null && state.attachTo(it) == null }
    val currency = new.map { it.currency }.distinctBy { it?.code }.singleOrNull()
    val newText = when {
        new.isEmpty() -> null
        currency != null -> stringResource(R.string.receipts_confirm_text, new.size, moneyString(totalOf(new), currency))
        else -> stringResource(R.string.receipts_confirm_text_mixed, new.size)
    }
    ConfirmDialog(
        title = stringResource(if (new.isEmpty()) R.string.receipts_confirm_title_attach else R.string.receipts_confirm_title),
        text = listOfNotNull(
            stringResource(R.string.receipts_confirm_attach, attached).takeIf { attached > 0 },
            stringResource(R.string.receipts_confirm_finish, finishing).takeIf { finishing > 0 },
            newText,
        ).joinToString("\n\n"),
        confirmLabel = stringResource(R.string.common_save),
        icon = Icons.AutoMirrored.Rounded.ReceiptLong,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

// ---- Previews ----

@Preview(name = "Receipts", showBackground = true, heightDp = 1100)
@Composable
private fun ReceiptsPreview() {
    val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    fun row(key: Long, name: String, change: (ReceiptRow) -> ReceiptRow) = change(
        ReceiptRow(
            key = key,
            file = File(name),
            name = name,
            kind = ScannableKind.PDF,
            mime = "application/pdf",
            digest = name,
            downscaled = false,
            date = LocalDate.of(2026, 12, 10),
            accountId = "1",
            currency = czk,
        ),
    )
    LampyrisTheme(dynamicColor = false) {
        ReceiptsContent(
            state = ReceiptsUiState(
                accounts = LoadState.Success(emptyList()),
                ai = AiSettings(hasKey = true, modelId = "gemini", unlocked = true),
                rows = listOf(
                    row(1, "uctenka.pdf") {
                        it.copy(scan = ScanState.DONE, amount = "1275,50", merchant = "Albert", description = "Nákup potravin", category = "Potraviny")
                    },
                    row(2, "kavarna.pdf") { it.copy(scan = ScanState.READING) },
                    row(3, "faktura.pdf") { it.copy(warnings = listOf("Součet položek nesouhlasí.")) },
                ),
            ).derived(),
            snackbarHostState = remember { SnackbarHostState() },
            actions = ReceiptsActions(),
        )
    }
}
