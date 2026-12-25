package cz.vymak.lampyris.ui.editor

import android.content.ActivityNotFoundException
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.ShortText
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.files.MediaFiles
import cz.vymak.lampyris.files.OpenAttachmentDocument
import cz.vymak.lampyris.ui.accounts.NewAccount
import cz.vymak.lampyris.ui.accounts.NewAccountEffect
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.common.LocalOwnLedger
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.components.transactionTypeIcon
import cz.vymak.lampyris.ui.components.transactionTypeLabel
import cz.vymak.lampyris.ui.format.formatNumber
import cz.vymak.lampyris.ui.settings.AiConsentDialog
import cz.vymak.lampyris.ui.settings.AiTextEntryConsentDialog
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.launch
import cz.vymak.lampyris.ui.shell.SharedInput
import cz.vymak.lampyris.ui.shell.TransactionPrefill
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Full-screen editor for a new transaction ([transactionId] and [duplicateOf] null), an existing one
 * ([transactionId]) or a copy of an existing one ([duplicateOf]). [initialType] is a [TransactionType] name for a
 * new transaction (withdrawal by default); [initialAccountId] preselects its own account (or, for an expense or
 * revenue account and a debt I owe, the counterparty). Unsaved changes are confirmed before [onClose]; [onSaved] gets the id of the
 * stored transaction group. [autoStart] (an [EditorAutoStart] name, from a launcher shortcut) starts the receipt
 * camera or dictation once the form is ready; without the AI set up a message says so. [shared] is content another
 * app shared with Lampyris: with the AI set up an image is read as a receipt and a text goes into "Zadat větou" (sent
 * only after "Vyplnit"); without it the file becomes an attachment and the text a note. [prefill] is a payment read
 * from a bank or wallet notification: amount (or the foreign amount in another currency), payee, description, date
 * and time are filled in, nothing is saved. A picker without any account leads to a new one ([newAccount]), which is
 * then chosen in the unchanged form.
 */
@Composable
fun TransactionEditorScreen(
    transactionId: String?,      // null = new
    initialType: String?,        // TransactionType name for a new one, e.g. "DEPOSIT"; null = WITHDRAWAL
    initialAccountId: String?,   // preselected own account; a payee, a payer or a debt I owe: the counterparty
    duplicateOf: String?,        // copy this transaction into a new one
    onClose: () -> Unit,
    onSaved: (transactionId: String) -> Unit,
    autoStart: String? = null,   // EditorAutoStart name
    shared: SharedInput? = null, // content shared from another app
    prefill: TransactionPrefill? = null, // a payment read from a bank or wallet notification
    templateId: String? = null,  // fill from this transaction template (a shortcut pinned to the home screen)
    newAccount: NewAccount = NewAccount(),
) {
    val container = LocalAppContainer.current
    val offline = LocalOfflineData.current
    val ownLedger = LocalOwnLedger.current
    val viewModel: TransactionEditorViewModel = viewModel(
        key = listOf("transactionEditor", transactionId, duplicateOf, initialType, initialAccountId).joinToString(":"),
    ) {
        TransactionEditorViewModel(
            repository = container.repository,
            settingsRepository = container.settingsRepository,
            ai = container.ai,
            attachments = container.attachments,
            files = MediaEditorFiles(container.appContext),
            transactionId = transactionId,
            initialType = initialType,
            initialAccountId = initialAccountId,
            duplicateOf = duplicateOf,
            templates = container.templates,
            savedState = createSavedStateHandle(),
            offline = offline,
            server = !ownLedger,
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnSaved by rememberUpdatedState(onSaved)
    val currentOnClose by rememberUpdatedState(onClose)

    /** The attachment "Vytěžit" was tapped for (or a shared file was attached for) while the receipt consent is open. */
    var extractConsentFor by rememberSaveable { mutableStateOf<Long?>(null) }

    val haptics = LocalHapticFeedback.current
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onShown() }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            // Saved: a confirming tick; refused by the server or by the form's checks: a rejecting one.
            when {
                event is EditorEvent.Saved -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                event is EditorEvent.Failure ||
                    (event is EditorEvent.Message && event.res == R.string.editor_fix_errors) ->
                    haptics.performHapticFeedback(HapticFeedbackType.Reject)
            }
            when (event) {
                is EditorEvent.Saved -> currentOnSaved(event.transactionId)
                is EditorEvent.Failure -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = errorMessage(resources, event.error),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                }
                is EditorEvent.Message -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = resources.getString(event.res, *event.args.toTypedArray()),
                        withDismissAction = event.long,
                        duration = if (event.long) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                }
                is EditorEvent.AskExtractConsent -> extractConsentFor = event.id
                is EditorEvent.TemplateApplied -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val text = resources.getString(
                        if (event.missing) R.string.templates_applied_missing else R.string.templates_applied,
                        event.name,
                    )
                    val result = snackbarHostState.showSnackbar(
                        message = text,
                        actionLabel = resources.getString(R.string.common_undo),
                        duration = if (event.missing) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) viewModel.onReceiptUndo()
                }
            }
        }
    }

    val showMessage: (Int) -> Unit = { res ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = resources.getString(res),
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
        }
    }

    // ---- Camera and pickers: registered unconditionally here (results after a process death find them again) ----

    /** The file the camera app writes into; the only launcher state that has to survive a process death. */
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    /** The camera result: the written photo, or null (cancelled or empty; the target file is deleted). */
    fun takeCameraResult(saved: Boolean): File? {
        val path = cameraPath ?: return null
        cameraPath = null
        val file = File(path)
        return if (saved && file.length() > 0L) {
            file
        } else {
            file.delete()
            null
        }
    }

    val takePicture = remember { ActivityResultContracts.TakePicture() }
    val takeReceiptPhoto = rememberLauncherForActivityResult(takePicture) { saved ->
        takeCameraResult(saved)?.let(viewModel::onReceiptPhotoTaken)
    }
    val takeAttachmentPhoto = rememberLauncherForActivityResult(takePicture) { saved ->
        takeCameraResult(saved)?.let(viewModel::onAttachmentPhotoTaken)
    }
    val pickVisualMedia = remember { ActivityResultContracts.PickVisualMedia() }
    val pickReceiptImage = rememberLauncherForActivityResult(pickVisualMedia) { uri ->
        if (uri != null) viewModel.onReceiptImagePicked(uri)
    }
    val openAttachmentDocument = remember { OpenAttachmentDocument() }
    val pickAttachment = rememberLauncherForActivityResult(openAttachmentDocument) { uri ->
        if (uri != null) viewModel.onAttachmentPicked(uri)
    }

    // The system speech recognizer for "Zadat větou": the transcript goes into the text field, not straight to the AI.
    val voicePrompt = stringResource(R.string.editor_sentence_voice_prompt)
    val startForResult = remember { ActivityResultContracts.StartActivityForResult() }
    val recognizeSpeech = rememberLauncherForActivityResult(startForResult) { result ->
        val texts = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
        when (val input = voiceInputOf(result.resultCode, texts)) {
            is VoiceInput.Text -> viewModel.onSentenceRecognized(input.text)
            VoiceInput.Cancelled -> Unit
            is VoiceInput.Failed -> showMessage(input.message)
        }
    }

    fun launchVoiceInput() {
        try {
            recognizeSpeech.launch(speechRecognitionIntent(voicePrompt))
        } catch (_: ActivityNotFoundException) {
            showMessage(R.string.editor_voice_unavailable)
        } catch (_: SecurityException) {
            showMessage(R.string.editor_voice_failed)
        }
    }

    fun launchCamera(launcher: ManagedActivityResultLauncher<Uri, Boolean>) {
        val (file, uri) = try {
            MediaFiles.newCameraTarget(context)
        } catch (_: Exception) {
            showMessage(R.string.editor_camera_error)
            return
        }
        cameraPath = file.absolutePath
        try {
            launcher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            cameraPath = null
            file.delete()
            showMessage(R.string.editor_no_camera_app)
        } catch (_: SecurityException) {
            cameraPath = null
            file.delete()
            showMessage(R.string.editor_camera_error)
        }
    }

    fun launchReceipt(source: ReceiptSource) {
        when (source) {
            ReceiptSource.CAMERA -> launchCamera(takeReceiptPhoto)
            ReceiptSource.GALLERY -> try {
                pickReceiptImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (_: ActivityNotFoundException) {
                showMessage(R.string.editor_no_photo_picker)
            }
        }
    }

    /** The source the user chose while the consent dialog is open (consent is asked before the first scan). */
    var consentFor by rememberSaveable { mutableStateOf<ReceiptSource?>(null) }

    val aiCanExtract = state.ai?.isReady == true && state.form.isFullyEditable
    val extractAttachment: (Long) -> Unit = { id ->
        if (state.ai?.consentGiven == true) viewModel.onScanAttachment(id) else extractConsentFor = id
    }

    /**
     * "Vyplnit" or the microphone was tapped before the text-entry consent was given (its own consent, not the
     * receipt one); the consent dialog is open for that action.
     */
    var sentenceConsentFor by rememberSaveable { mutableStateOf<SentenceAction?>(null) }
    val textEntryConsentGiven = state.ai?.textEntryConsentGiven == true

    /** The "Zadat větou" sheet; here, so a dictation comes back into it (also one a launcher shortcut starts). */
    var sentenceSheetOpen by rememberSaveable { mutableStateOf(false) }
    // A sentence that filled the form closes the sheet, so the result card and the filled fields show. Only at the end
    // of a fill: the sheet opened again over an older result (or after a rotation) stays open.
    val hasAiResult = state.receiptResult != null
    var wasParsing by remember { mutableStateOf(false) }
    LaunchedEffect(state.parsingSentence, hasAiResult) {
        if (wasParsing && !state.parsingSentence && hasAiResult) sentenceSheetOpen = false
        wasParsing = state.parsingSentence
    }

    val media = EditorMediaActions(
        onScanWithCamera = {
            if (state.ai?.consentGiven == true) launchReceipt(ReceiptSource.CAMERA) else consentFor = ReceiptSource.CAMERA
        },
        onScanFromGallery = {
            if (state.ai?.consentGiven == true) launchReceipt(ReceiptSource.GALLERY) else consentFor = ReceiptSource.GALLERY
        },
        onAddFile = {
            try {
                pickAttachment.launch(MediaFiles.ATTACHMENT_MIME_TYPES)
            } catch (_: ActivityNotFoundException) {
                showMessage(R.string.editor_no_file_picker)
            }
        },
        onTakeAttachmentPhoto = { launchCamera(takeAttachmentPhoto) },
        showAiTip = !state.aiTipDismissed,
        onDismissAiTip = viewModel::onAiTipDismissed,
        onFillFromSentence = {
            if (textEntryConsentGiven) viewModel.onSentenceSubmit() else sentenceConsentFor = SentenceAction.FILL
        },
        // The consent also covers the speech recognizer (it may send the audio to its servers), so it comes first.
        onVoiceInput = {
            sentenceSheetOpen = true
            if (textEntryConsentGiven) launchVoiceInput() else sentenceConsentFor = SentenceAction.VOICE
        },
        sentenceSheetOpen = sentenceSheetOpen,
        onSentenceSheetChange = { sentenceSheetOpen = it },
        onExtractAttachment = extractAttachment.takeIf { aiCanExtract },
    )

    // A launcher shortcut ("Načíst účtenku", "Nadiktovat") starts the camera or dictation once, as soon as the form and
    // the AI settings are ready. A missing consent opens its dialog first, as for a tap.
    var autoStartPending by rememberSaveable { mutableStateOf(autoStart != null) }
    val loadedAi = state.ai
    LaunchedEffect(autoStartPending, loadedAi != null, state.isLoaded) {
        if (!autoStartPending || loadedAi == null || !state.isLoaded) return@LaunchedEffect
        autoStartPending = false
        val start = EditorAutoStart.entries.firstOrNull { it.name == autoStart } ?: return@LaunchedEffect
        if (!loadedAi.isReady || !state.form.isFullyEditable) {
            showMessage(R.string.editor_quick_action_ai_unavailable)
            return@LaunchedEffect
        }
        when (start) {
            EditorAutoStart.RECEIPT_CAMERA -> media.onScanWithCamera()
            EditorAutoStart.VOICE -> media.onVoiceInput()
        }
    }

    // A payment from a notification fills the form once it is loaded (the default account's currency is known then).
    var prefillPending by rememberSaveable { mutableStateOf(prefill != null) }
    LaunchedEffect(prefillPending, state.isLoaded) {
        if (!prefillPending || !state.isLoaded) return@LaunchedEffect
        prefillPending = false
        prefill?.let(viewModel::onPrefill)
    }

    // A template pinned to the home screen fills the form once it is loaded (after the default account).
    var templatePending by rememberSaveable { mutableStateOf(templateId != null) }
    LaunchedEffect(templatePending, state.isLoaded) {
        if (!templatePending || !state.isLoaded) return@LaunchedEffect
        templatePending = false
        templateId?.let(viewModel::onTemplateRequest)
    }

    // Content shared from another app, handled once as soon as the form and the AI settings are ready. A file is
    // attached first; with the AI set up an image or a PDF (a receipt, an invoice from an e-shop) is then read like
    // "Vytěžit" on it, after the receipt consent when it is missing (declining keeps the attachment). The user can
    // turn the reading off (AiSettings.autoExtractShared): the file is then only attached, with "Vytěžit" on its row.
    var sharedPending by rememberSaveable { mutableStateOf(shared != null) }
    LaunchedEffect(sharedPending, loadedAi != null, state.isLoaded) {
        if (!sharedPending || loadedAi == null || !state.isLoaded) return@LaunchedEffect
        sharedPending = false
        val input = shared ?: return@LaunchedEffect
        val aiReady = loadedAi.isReady && state.form.isFullyEditable
        val file = input.file?.let(::File)
        val text = input.text?.trim()?.ifEmpty { null }
        when {
            // Gone with the cache (stored the next day, or cleared by the system).
            file != null && !file.exists() -> showMessage(R.string.editor_shared_missing)
            file != null && aiReady && loadedAi.autoExtractShared && scannableKind(input.mime) != null ->
                viewModel.onSharedFileAttached(file, input.name ?: file.name, input.mime, extract = true)
            file != null -> {
                viewModel.onSharedFileAttached(file, input.name ?: file.name, input.mime)
                showMessage(R.string.editor_shared_attached)
            }
            text != null && aiReady -> {
                viewModel.onSentenceChange(text)
                sentenceSheetOpen = true
            }
            text != null -> {
                viewModel.onSharedTextToNotes(text)
                showMessage(R.string.editor_shared_text_in_notes)
            }
        }
    }

    /** The field an account is being created for, in the account editor above this one. */
    var newAccountFor by rememberSaveable { mutableStateOf(PickerTarget.ASSET) }
    NewAccountEffect(newAccount) { id -> viewModel.onAccountCreated(newAccountFor, id) }

    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    val requestClose: () -> Unit = {
        when {
            state.saving -> Unit
            state.dirty -> showDiscardDialog = true
            else -> currentOnClose()
        }
    }
    // While saving, back is swallowed: leaving would cancel the request halfway.
    BackHandler(enabled = state.saving || state.dirty, onBack = requestClose)

    TransactionEditorContent(
        state = state,
        actions = viewModel,
        snackbarHostState = snackbarHostState,
        onCloseClick = requestClose,
        media = media,
        onCreateAccount = { target ->
            newAccountFor = target
            viewModel.onAccountPickerDismiss()
            newAccount.open(state.form.newAccountTypes(target))
        },
    )

    val consentSource = consentFor
    if (consentSource != null) {
        // The same scrollable notice as in Settings: what is sent (photo, category names, currency), retention, 18+.
        AiConsentDialog(
            onAgree = {
                consentFor = null
                viewModel.onAiConsentGiven()
                launchReceipt(consentSource)
            },
            onDismiss = { consentFor = null },
        )
    }

    val extractId = extractConsentFor
    if (extractId != null) {
        // The receipt consent covers attachments read with "Vytěžit" too (the notice names photos and PDFs).
        AiConsentDialog(
            onAgree = {
                extractConsentFor = null
                viewModel.onAiConsentGiven()
                viewModel.onScanAttachment(extractId)
            },
            onDismiss = { extractConsentFor = null },
        )
    }

    val sentenceAction = sentenceConsentFor
    if (sentenceAction != null) {
        // Its own notice (docs/PHASE4_NOTES.md F4): the sentence, the names of accounts, categories and budgets, and
        // the speech recognizer. Agreeing here never gives the receipt consent, nor the other way round.
        AiTextEntryConsentDialog(
            onAgree = {
                sentenceConsentFor = null
                viewModel.onTextEntryConsentGiven()
                when (sentenceAction) {
                    SentenceAction.FILL -> viewModel.onSentenceSubmit()
                    SentenceAction.VOICE -> launchVoiceInput()
                }
            },
            onDismiss = { sentenceConsentFor = null },
        )
    }

    val uploadFailure = state.uploadFailure
    if (uploadFailure != null) {
        UploadFailureDialog(failure = uploadFailure, onConfirm = viewModel::onUploadFailureAcknowledged)
    }

    if (showDiscardDialog) {
        ConfirmDialog(
            title = stringResource(R.string.editor_discard_title),
            text = stringResource(R.string.editor_discard_text),
            confirmLabel = stringResource(R.string.editor_discard_confirm),
            dismissLabel = stringResource(R.string.editor_keep_editing),
            destructive = true,
            onConfirm = {
                showDiscardDialog = false
                currentOnClose()
            },
            onDismiss = { showDiscardDialog = false },
        )
    }
}

/** Where a receipt photo comes from. */
internal enum class ReceiptSource { CAMERA, GALLERY }

/** What "Zadat větou" does once the text-entry consent is given: read the sentence, or start the speech recognizer. */
internal enum class SentenceAction { FILL, VOICE }

/**
 * Stateless editor UI (top bar, form, account picker), driven by [state] and reporting to [actions]; [media] holds
 * the screen's camera and picker launchers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionEditorContent(
    state: EditorUiState,
    actions: TransactionEditorActions,
    snackbarHostState: SnackbarHostState,
    onCloseClick: () -> Unit,
    modifier: Modifier = Modifier,
    media: EditorMediaActions = EditorMediaActions(),
    onCreateAccount: (PickerTarget) -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        bottomBar = {
            val upload = state.upload
            if (upload != null) UploadProgressBar(progress = upload)
        },
        topBar = {
            TopAppBar(
                title = { Text(text = editorTitle(state), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onCloseClick) {
                        Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
                    }
                },
                actions = {
                    SaveButton(saving = state.saving, enabled = state.canSave, onClick = actions::onSave)
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { padding ->
        val loadKind = when (state.load) {
            is LoadState.Loading -> LoadKind.LOADING
            is LoadState.Error -> LoadKind.ERROR
            is LoadState.Success -> LoadKind.CONTENT
        }
        Crossfade(targetState = loadKind, label = "editorLoad") { kind ->
            when (kind) {
                LoadKind.LOADING -> EditorSkeleton(padding)
                LoadKind.ERROR -> {
                    val error = (state.load as? LoadState.Error)?.error
                    if (error != null) {
                        ErrorState(
                            error = error,
                            onRetry = actions::onRetryLoad,
                            modifier = Modifier.padding(padding),
                        )
                    }
                }
                LoadKind.CONTENT -> EditorFormContent(state = state, actions = actions, media = media, padding = padding)
            }
        }
    }

    val picker = state.picker
    if (picker != null) {
        val form = state.form
        val title = when {
            picker.target == PickerTarget.DESTINATION -> stringResource(R.string.editor_to_account)
            form.type == TransactionType.DEPOSIT -> stringResource(R.string.editor_to_account)
            else -> stringResource(R.string.editor_from_account)
        }
        AccountPickerSheet(
            picker = picker,
            title = title,
            selectedId = if (picker.target == PickerTarget.DESTINATION) form.destination.id else form.asset.id,
            empty = state.emptyPicker(),
            onQueryChange = actions::onAccountPickerQueryChange,
            onPick = actions::onAccountPick,
            onCreateAccount = onCreateAccount,
            onRetry = actions::onAccountPickerRetry,
            onDismiss = actions::onAccountPickerDismiss,
        )
    }
}

private enum class LoadKind { LOADING, ERROR, CONTENT }

@Composable
private fun editorTitle(state: EditorUiState): String = when (state.mode) {
    EditorMode.EDIT -> stringResource(R.string.editor_title_edit)
    EditorMode.DUPLICATE -> stringResource(R.string.editor_title_duplicate)
    EditorMode.NEW -> when (state.form.type) {
        TransactionType.WITHDRAWAL -> stringResource(R.string.editor_title_new_withdrawal)
        TransactionType.DEPOSIT -> stringResource(R.string.editor_title_new_deposit)
        TransactionType.TRANSFER -> stringResource(R.string.editor_title_new_transfer)
        else -> stringResource(R.string.editor_title_new)
    }
}

@Composable
private fun SaveButton(saving: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val savingText = stringResource(R.string.common_saving)
    val scheme = MaterialTheme.colorScheme
    // The default disabled look (38 % text on 12 %) is hard to read in the dark top bar. Not ready yet: no fill, an
    // outline and onSurfaceVariant text (>= 4.9:1), clearly apart from the filled enabled button. Saving keeps the
    // enabled look behind the progress indicator.
    val inactive = !enabled && !saving
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled && !saving,
        modifier = Modifier
            .padding(end = 8.dp)
            .then(if (saving) Modifier.semantics { contentDescription = savingText } else Modifier),
        colors = ButtonDefaults.filledTonalButtonColors(
            disabledContainerColor = if (saving) scheme.secondaryContainer else Color.Transparent,
            disabledContentColor = if (saving) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
        ),
        border = if (inactive) BorderStroke(1.dp, scheme.outline) else null,
    ) {
        Box(contentAlignment = Alignment.Center) {
            // The label keeps its width while the progress indicator is shown, so the button does not jump.
            Text(
                text = stringResource(R.string.common_save),
                modifier = Modifier.alpha(if (saving) 0f else 1f),
            )
            if (saving) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun EditorSkeleton(padding: PaddingValues) {
    val progress = rememberShimmerProgress()
    val loading = stringResource(R.string.common_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = loading },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        SkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        SkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp),
            shape = MaterialTheme.shapes.large,
            progress = progress,
        )
        SkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
            shape = MaterialTheme.shapes.large,
            progress = progress,
        )
    }
}

// ---- Form ----

@Composable
private fun EditorFormContent(
    state: EditorUiState,
    actions: TransactionEditorActions,
    media: EditorMediaActions,
    padding: PaddingValues,
) {
    val form = state.form
    val layoutDirection = LocalLayoutDirection.current
    val focusRequesters = remember { HashMap<Long, FocusRequester>() }
    val requesterFor: (Long) -> FocusRequester = { key -> focusRequesters.getOrPut(key) { FocusRequester() } }

    LaunchedEffect(state.focusRequest) {
        val key = state.focusRequest ?: return@LaunchedEffect
        try {
            requesterFor(key).requestFocus()
        } catch (_: IllegalStateException) {
            // The field is not attached (yet); the user can tap it.
        }
        actions.onFocusRequestHandled()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                top = padding.calculateTopPadding(),
                start = padding.calculateStartPadding(layoutDirection),
                end = padding.calculateEndPadding(layoutDirection),
            )
            .consumeWindowInsets(padding)
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (state.reconciled) {
                InfoBanner(
                    text = stringResource(R.string.editor_reconciled),
                    icon = Icons.Rounded.Verified,
                    tone = BannerTone.Warning,
                )
            }
            if (form.isFullyEditable) {
                TypeSelector(selected = form.type, onSelect = actions::onTypeChange, enabled = !state.saving)
            } else {
                InfoBanner(
                    text = stringResource(R.string.editor_limited_type, transactionTypeLabel(form.type)),
                    icon = transactionTypeIcon(form.type),
                )
            }

            val first = form.splits.first()
            if (form.isSplit) {
                TotalHero(
                    total = form.total(state.assetCurrency),
                    currency = state.assetCurrency,
                    type = form.type,
                    count = form.splits.size,
                )
            } else {
                AmountHeroField(
                    value = first.amount,
                    onValueChange = { actions.onAmountChange(first.key, it) },
                    currency = state.assetCurrency,
                    type = form.type,
                    onFocusChange = { actions.onFieldFocus(FieldKey(EditorField.AMOUNT, first.key), it) },
                    focusRequester = requesterFor(first.key),
                    error = state.error(EditorField.AMOUNT, first.key).text(),
                )
            }

            TemplateRow(state = state, onPick = actions::onTemplatePick)

            AiBlock(state = state, actions = actions, media = media)

            EditorSection {
                if (form.isSplit) {
                    GroupTitleField(state = state, actions = actions)
                } else {
                    DescriptionField(split = first, state = state, actions = actions)
                }
                AccountsBlock(state = state, actions = actions, counterpartySplit = if (form.isSplit) null else first)
                DateTimeFields(
                    date = form.date,
                    time = form.time,
                    today = state.today,
                    onDateChange = actions::onDateChange,
                    onTimeChange = actions::onTimeChange,
                    error = state.error(EditorField.DATE).text(),
                )
            }

            if (form.isSplit) {
                form.splits.forEachIndexed { index, split ->
                    key(split.key) {
                        SplitCard(
                            index = index,
                            split = split,
                            state = state,
                            actions = actions,
                            focusRequester = requesterFor(split.key),
                        )
                    }
                }
            } else {
                key(first.key) {
                    EditorSection(title = stringResource(R.string.editor_details)) {
                        SplitDetails(split = first, state = state, actions = actions)
                    }
                }
            }

            if (form.isFullyEditable) {
                OutlinedButton(
                    onClick = actions::onAddSplit,
                    enabled = !state.saving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                ) {
                    Icon(
                        imageVector = if (form.isSplit) Icons.Rounded.Add else Icons.AutoMirrored.Rounded.CallSplit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (form.isSplit) R.string.editor_add_split else R.string.editor_split))
                }
            }

            AttachmentsSection(
                pending = state.pendingAttachments,
                attachReceipt = state.attachReceipt,
                existingCount = state.existingAttachments,
                preparing = state.preparingAttachments > 0,
                enabled = !state.saving,
                onAttachReceiptChange = actions::onAttachReceiptChange,
                onRemove = actions::onRemoveAttachment,
                onAddFile = media.onAddFile,
                onTakePhoto = media.onTakeAttachmentPhoto,
                onExtract = media.onExtractAttachment,
                scanningId = state.scanningAttachmentId,
                scanBusy = state.scanningReceipt || state.parsingSentence,
            )
        }
    }
}

/**
 * Under the amount: the thin AI row ("Z účtenky", "Zadat větou") with its sheets when the AI is set up (or a small tip
 * for a new transaction when it is not), and the result of the last scan or sentence with undo. Only for
 * withdrawals, deposits and transfers; the sentence only for a new (or copied) transaction without splits.
 */
@Composable
private fun AiBlock(state: EditorUiState, actions: TransactionEditorActions, media: EditorMediaActions) {
    val ai = state.ai ?: return
    var receiptSheetOpen by rememberSaveable { mutableStateOf(false) }
    if (state.form.isFullyEditable) {
        if (ai.isReady) {
            // A running fill keeps its progress (and "Zrušit") even if a split was added meanwhile.
            val sentenceOffered = state.parsingSentence || (state.mode != EditorMode.EDIT && !state.form.isSplit)
            val mode = when {
                state.scanningReceipt -> AiRowMode.READING_RECEIPT
                state.parsingSentence && !media.sentenceSheetOpen -> AiRowMode.READING_SENTENCE
                else -> AiRowMode.BUTTONS
            }
            AiQuickRow(
                mode = mode,
                enabled = !state.saving && !state.parsingSentence,
                onReceipt = { receiptSheetOpen = true },
                onSentence = if (sentenceOffered) {
                    { media.onSentenceSheetChange(true) }
                } else {
                    null
                },
                onCancel = if (mode == AiRowMode.READING_RECEIPT) actions::onReceiptScanCancel else actions::onSentenceCancel,
            )
            if (receiptSheetOpen) {
                ReceiptSourceSheet(
                    onCamera = media.onScanWithCamera,
                    onGallery = media.onScanFromGallery,
                    onDismiss = { receiptSheetOpen = false },
                )
            }
            if (media.sentenceSheetOpen && sentenceOffered) {
                SentenceSheet(
                    text = state.sentence,
                    onTextChange = actions::onSentenceChange,
                    parsing = state.parsingSentence,
                    enabled = !state.saving,
                    canFill = state.canFillFromSentence,
                    tooLong = state.sentenceTooLong,
                    onFill = media.onFillFromSentence,
                    onVoice = media.onVoiceInput,
                    onCancel = actions::onSentenceCancel,
                    onDismiss = { media.onSentenceSheetChange(false) },
                )
            }
        } else if (ai.unlocked && media.showAiTip && state.mode != EditorMode.EDIT) {
            // Never an offer of Lampyris Plus here: nothing is sold while a transaction is being entered.
            AiReceiptTip(onDismiss = media.onDismissAiTip)
        }
    }
    val result = state.receiptResult
    if (result != null) {
        ReceiptResultCard(
            result = result,
            enabled = !state.saving,
            onUndo = actions::onReceiptUndo,
            onDismiss = actions::onReceiptResultDismiss,
        )
    }
}

@Composable
private fun TypeSelector(
    selected: TransactionType,
    onSelect: (TransactionType) -> Unit,
    enabled: Boolean,
) {
    val finance = MaterialTheme.financeColors
    val haptics = LocalHapticFeedback.current
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        EDITABLE_TYPES.forEachIndexed { index, type ->
            SegmentedButton(
                selected = type == selected,
                onClick = {
                    if (type != selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onSelect(type)
                },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = EDITABLE_TYPES.size),
                enabled = enabled,
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = finance.containerForType(type),
                    activeContentColor = finance.onContainerForType(type),
                ),
                icon = {
                    Icon(
                        imageVector = transactionTypeIcon(type),
                        contentDescription = null,
                        modifier = Modifier.size(SegmentedButtonDefaults.IconSize),
                    )
                },
                label = { Text(text = transactionTypeLabel(type), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

/** Running total of a split transaction, on the same type-tinted container as the single amount. */
@Composable
private fun TotalHero(
    total: BigDecimal,
    currency: Currency?,
    type: TransactionType,
    count: Int,
) {
    val finance = MaterialTheme.financeColors
    val container by animateColorAsState(finance.containerForType(type), label = "totalContainer")
    val content by animateColorAsState(finance.onContainerForType(type), label = "totalContent")
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = container,
        contentColor = content,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = transactionTypeIcon(type), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.editor_total_of_type, transactionTypeLabel(type)),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Spacer(Modifier.height(8.dp))
            if (currency != null) {
                MoneyText(
                    amount = total,
                    currency = currency,
                    style = MaterialTheme.typography.amountHero,
                    color = content,
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(text = formatNumber(total, 2), style = MaterialTheme.typography.amountHero, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = pluralStringResource(R.plurals.common_splits_count, count, count),
                style = MaterialTheme.typography.bodyMedium,
                color = content.copy(alpha = 0.8f),
            )
        }
    }
}

@Composable
private fun GroupTitleField(state: EditorUiState, actions: TransactionEditorActions) {
    OutlinedTextField(
        value = state.form.groupTitle,
        onValueChange = actions::onGroupTitleChange,
        modifier = Modifier
            .fillMaxWidth()
            .then(rememberFocusReporter { actions.onFieldFocus(FieldKey(EditorField.GROUP_TITLE), it) }),
        label = { Text(stringResource(R.string.editor_group_title)) },
        placeholder = { Text(stringResource(R.string.editor_group_title_placeholder)) },
        leadingIcon = { Icon(imageVector = Icons.Rounded.Title, contentDescription = null) },
        isError = state.error(EditorField.GROUP_TITLE) != null,
        supportingText = state.error(EditorField.GROUP_TITLE).text()?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
    )
}

@Composable
private fun DescriptionField(split: SplitForm, state: EditorUiState, actions: TransactionEditorActions) {
    AutocompleteField(
        value = split.description,
        onValueChange = { actions.onDescriptionChange(split.key, it) },
        label = stringResource(R.string.common_description),
        suggestions = state.suggestionsFor(SuggestionKind.DESCRIPTION, split.key),
        onSuggestionPick = { actions.onDescriptionPick(split.key, it) },
        onFocusChange = { actions.onFieldFocus(FieldKey(EditorField.DESCRIPTION, split.key), it) },
        leadingIcon = Icons.AutoMirrored.Rounded.ShortText,
        suggestionIcon = Icons.Rounded.History,
        placeholder = stringResource(R.string.editor_description_placeholder),
        error = state.error(EditorField.DESCRIPTION, split.key).text(),
    )
}

/**
 * The accounts of the transaction: own account(s) through the picker, the counterparty of a single-split
 * withdrawal or deposit as free text with autocomplete (split transactions have it per split).
 */
@Composable
private fun AccountsBlock(
    state: EditorUiState,
    actions: TransactionEditorActions,
    counterpartySplit: SplitForm?,
) {
    val form = state.form
    val assetError = state.error(EditorField.ASSET).text()
    val destinationError = state.error(EditorField.DESTINATION).text()
    when {
        !form.isFullyEditable -> {
            AccountPickerField(
                label = stringResource(R.string.common_source_account),
                account = form.asset,
                onClick = {},
                error = assetError,
                enabled = false,
            )
            AccountPickerField(
                label = stringResource(R.string.common_destination_account),
                account = form.destination,
                onClick = {},
                error = destinationError,
                enabled = false,
            )
        }
        form.type == TransactionType.WITHDRAWAL -> {
            AccountPickerField(
                label = stringResource(R.string.editor_from_account),
                account = form.asset,
                onClick = { actions.onOpenAccountPicker(PickerTarget.ASSET) },
                error = assetError,
                enabled = !state.saving,
            )
            if (counterpartySplit != null) {
                SplitCounterpartyField(split = counterpartySplit, state = state, actions = actions)
            }
        }
        form.type == TransactionType.DEPOSIT -> {
            if (counterpartySplit != null) {
                SplitCounterpartyField(split = counterpartySplit, state = state, actions = actions)
            }
            AccountPickerField(
                label = stringResource(R.string.editor_to_account),
                account = form.asset,
                onClick = { actions.onOpenAccountPicker(PickerTarget.ASSET) },
                error = assetError,
                enabled = !state.saving,
            )
        }
        else -> {
            AccountPickerField(
                label = stringResource(R.string.editor_from_account),
                account = form.asset,
                onClick = { actions.onOpenAccountPicker(PickerTarget.ASSET) },
                error = assetError,
                enabled = !state.saving,
            )
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                FilledTonalIconButton(
                    onClick = actions::onSwapTransferAccounts,
                    enabled = !state.saving && !(form.asset.isBlank && form.destination.isBlank),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = stringResource(R.string.editor_swap_accounts),
                    )
                }
            }
            AccountPickerField(
                label = stringResource(R.string.editor_to_account),
                account = form.destination,
                onClick = { actions.onOpenAccountPicker(PickerTarget.DESTINATION) },
                error = destinationError,
                enabled = !state.saving,
            )
        }
    }
}

@Composable
private fun SplitCounterpartyField(split: SplitForm, state: EditorUiState, actions: TransactionEditorActions) {
    CounterpartyField(
        type = state.form.type,
        field = split.counterparty,
        onValueChange = { actions.onCounterpartyChange(split.key, it) },
        suggestions = state.suggestionsFor(SuggestionKind.COUNTERPARTY, split.key),
        onSuggestionPick = { actions.onCounterpartyPick(split.key, it) },
        onFocusChange = { actions.onFieldFocus(FieldKey(EditorField.COUNTERPARTY, split.key), it) },
        error = state.error(EditorField.COUNTERPARTY, split.key).text(),
    )
}

/** One split of a split transaction: amount, description, counterparty and the details. */
@Composable
private fun SplitCard(
    index: Int,
    split: SplitForm,
    state: EditorUiState,
    actions: TransactionEditorActions,
    focusRequester: FocusRequester,
) {
    val number = index + 1
    EditorSection(
        title = stringResource(R.string.editor_split_title, number),
        trailing = {
            IconButton(onClick = { actions.onRemoveSplit(split.key) }, enabled = !state.saving) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.editor_remove_split, number),
                )
            }
        },
    ) {
        SplitAmountField(
            value = split.amount,
            onValueChange = { actions.onAmountChange(split.key, it) },
            currency = state.assetCurrency,
            onFocusChange = { actions.onFieldFocus(FieldKey(EditorField.AMOUNT, split.key), it) },
            focusRequester = focusRequester,
            error = state.error(EditorField.AMOUNT, split.key).text(),
        )
        DescriptionField(split = split, state = state, actions = actions)
        if (state.form.type == TransactionType.WITHDRAWAL || state.form.type == TransactionType.DEPOSIT) {
            SplitCounterpartyField(split = split, state = state, actions = actions)
        }
        SplitDetails(split = split, state = state, actions = actions)
    }
}

/**
 * Category, budget (withdrawals), tags, notes, foreign amount and the subscription link of one split: next to the
 * budget where it can be chosen ([EditorUiState.linksSubscriptions]), else a chip that removes a stored one.
 */
@Composable
private fun SplitDetails(split: SplitForm, state: EditorUiState, actions: TransactionEditorActions) {
    val form = state.form
    AutocompleteField(
        value = split.category,
        onValueChange = { actions.onCategoryChange(split.key, it) },
        label = stringResource(R.string.common_category),
        suggestions = state.suggestionsFor(SuggestionKind.CATEGORY, split.key),
        onSuggestionPick = { actions.onCategoryPick(split.key, it) },
        onFocusChange = { actions.onFieldFocus(FieldKey(EditorField.CATEGORY, split.key), it) },
        leadingIcon = Icons.Rounded.Category,
        suggestionIcon = Icons.Rounded.Category,
        placeholder = stringResource(R.string.editor_category_placeholder),
        error = state.error(EditorField.CATEGORY, split.key).text(),
    )
    if (form.type == TransactionType.WITHDRAWAL) {
        BudgetField(
            budgetId = split.budgetId,
            budgetName = split.budgetName,
            budgets = state.budgets,
            onSelect = { actions.onBudgetChange(split.key, it) },
            onOpen = actions::onBudgetMenuOpen,
            error = state.error(EditorField.BUDGET, split.key).text(),
        )
        val subscriptionError = state.error(EditorField.SUBSCRIPTION, split.key).text()
        // Without a single subscription there is nothing to choose.
        if (state.linksSubscriptions && (state.subscriptions.isNotEmpty() || split.subscriptionId != null)) {
            SubscriptionField(
                subscriptionId = split.subscriptionId,
                subscriptionName = split.subscriptionName,
                subscriptions = state.subscriptions,
                onSelect = { actions.onSubscriptionChange(split.key, it) },
                error = subscriptionError,
            )
        }
    }
    TagsField(
        tags = split.tags,
        input = split.tagInput,
        onInputChange = { actions.onTagInputChange(split.key, it) },
        onCommit = { actions.onTagInputCommit(split.key) },
        onRemove = { actions.onTagRemove(split.key, it) },
        suggestions = state.suggestionsFor(SuggestionKind.TAG, split.key),
        onSuggestionPick = { actions.onTagPick(split.key, it) },
        onFocusChange = { actions.onFieldFocus(FieldKey(EditorField.TAGS, split.key), it) },
        error = state.error(EditorField.TAGS, split.key).text(),
    )
    val notesError = state.error(EditorField.NOTES, split.key).text()
    OutlinedTextField(
        value = split.notes,
        onValueChange = { actions.onNotesChange(split.key, it) },
        modifier = Modifier
            .fillMaxWidth()
            .then(rememberFocusReporter { actions.onFieldFocus(FieldKey(EditorField.NOTES, split.key), it) }),
        label = { Text(stringResource(R.string.common_notes)) },
        leadingIcon = { Icon(imageVector = Icons.AutoMirrored.Rounded.Notes, contentDescription = null) },
        isError = notesError != null,
        supportingText = notesError?.let { { Text(it) } },
        minLines = 2,
        maxLines = 8,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
    val otherCurrency = form.otherOwnCurrency(split).takeIf { form.counterpartyProblem(split, state.server) == null }
    ForeignAmountSection(
        amount = split.foreignAmount,
        currencyCode = split.foreignCurrencyCode,
        onAmountChange = { actions.onForeignAmountChange(split.key, it) },
        onCurrencyChange = { actions.onForeignCurrencyChange(split.key, it) },
        onAmountFocusChange = { actions.onFieldFocus(FieldKey(EditorField.FOREIGN_AMOUNT, split.key), it) },
        required = otherCurrency != null,
        lockedCurrency = otherCurrency,
        decimals = form.foreignCalculatorDecimalsOf(split),
        requiredHint = if (form.type == TransactionType.TRANSFER) {
            R.string.editor_foreign_transfer_hint
        } else {
            R.string.editor_foreign_liability_hint
        },
        amountError = state.error(EditorField.FOREIGN_AMOUNT, split.key).text(),
        currencyError = state.error(EditorField.FOREIGN_CURRENCY, split.key).text(),
    )
    if (form.type == TransactionType.WITHDRAWAL && split.subscriptionId != null && !state.linksSubscriptions) {
        val subscriptionError = state.error(EditorField.SUBSCRIPTION, split.key).text()
        Column {
            InputChip(
                selected = true,
                onClick = { actions.onSubscriptionUnlink(split.key) },
                label = {
                    Text(
                        text = stringResource(R.string.editor_subscription_linked, split.subscriptionName.orEmpty()),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.EventRepeat,
                        contentDescription = null,
                        modifier = Modifier.size(InputChipDefaults.IconSize),
                    )
                },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.editor_unlink_subscription),
                        modifier = Modifier.size(InputChipDefaults.IconSize),
                    )
                },
            )
            if (subscriptionError != null) {
                Text(
                    text = subscriptionError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

// ---- Previews ----

private val PreviewCzk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
private val PreviewEur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)

private object PreviewEditorActions : TransactionEditorActions {
    override fun onRetryLoad() = Unit
    override fun onSave() = Unit
    override fun onTypeChange(type: TransactionType) = Unit
    override fun onGroupTitleChange(text: String) = Unit
    override fun onDateChange(date: LocalDate) = Unit
    override fun onTimeChange(time: LocalTime?) = Unit
    override fun onAmountChange(splitKey: Long, text: String) = Unit
    override fun onDescriptionChange(splitKey: Long, text: String) = Unit
    override fun onDescriptionPick(splitKey: Long, item: SuggestionItem) = Unit
    override fun onCounterpartyChange(splitKey: Long, text: String) = Unit
    override fun onCounterpartyPick(splitKey: Long, item: SuggestionItem) = Unit
    override fun onCategoryChange(splitKey: Long, text: String) = Unit
    override fun onCategoryPick(splitKey: Long, item: SuggestionItem) = Unit
    override fun onBudgetChange(splitKey: Long, budget: Suggestion?) = Unit
    override fun onBudgetMenuOpen() = Unit
    override fun onTagInputChange(splitKey: Long, text: String) = Unit
    override fun onTagInputCommit(splitKey: Long) = Unit
    override fun onTagPick(splitKey: Long, item: SuggestionItem) = Unit
    override fun onTagRemove(splitKey: Long, tag: String) = Unit
    override fun onNotesChange(splitKey: Long, text: String) = Unit
    override fun onForeignAmountChange(splitKey: Long, text: String) = Unit
    override fun onForeignCurrencyChange(splitKey: Long, text: String) = Unit
    override fun onSubscriptionUnlink(splitKey: Long) = Unit
    override fun onSubscriptionChange(splitKey: Long, subscription: Suggestion?) = Unit
    override fun onAddSplit() = Unit
    override fun onRemoveSplit(splitKey: Long) = Unit
    override fun onFieldFocus(key: FieldKey, focused: Boolean) = Unit
    override fun onFocusRequestHandled() = Unit
    override fun onOpenAccountPicker(target: PickerTarget) = Unit
    override fun onAccountPickerQueryChange(query: String) = Unit
    override fun onAccountPickerRetry() = Unit
    override fun onAccountPick(target: PickerTarget, account: AccountSuggestion) = Unit
    override fun onAccountPickerDismiss() = Unit
    override fun onSwapTransferAccounts() = Unit
    override fun onReceiptScanCancel() = Unit
    override fun onReceiptUndo() = Unit
    override fun onReceiptResultDismiss() = Unit
    override fun onAttachReceiptChange(attach: Boolean) = Unit
    override fun onRemoveAttachment(id: Long) = Unit
    override fun onUploadFailureAcknowledged() = Unit
    override fun onSentenceChange(text: String) = Unit
    override fun onSentenceCancel() = Unit
}

private fun previewState(form: EditorForm, mode: EditorMode = EditorMode.NEW) = EditorUiState(
    mode = mode,
    load = LoadState.Success(Unit),
    form = form,
    primaryCurrency = PreviewCzk,
    budgets = listOf(Suggestion("1", "Potraviny"), Suggestion("2", "Domácnost")),
    ai = AiSettings(),
    canSave = true,
)

private val PreviewChecking = AccountField(
    text = "Běžný účet",
    id = "1",
    type = API_TYPE_ASSET,
    currency = PreviewCzk,
    balanceLabel = "24 380,50 Kč",
)

@Composable
private fun EditorPreview(state: EditorUiState, darkTheme: Boolean = false) {
    LampyrisTheme(themeMode = if (darkTheme) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) {
        TransactionEditorContent(
            state = state,
            actions = PreviewEditorActions,
            snackbarHostState = remember { SnackbarHostState() },
            onCloseClick = {},
            media = EditorMediaActions(showAiTip = true),
        )
    }
}

@Preview(name = "Z účtenky, s přílohami", showBackground = true, heightDp = 1900)
@Composable
private fun ReceiptEditorPreview() {
    EditorPreview(
        previewState(
            EditorForm(
                type = TransactionType.WITHDRAWAL,
                asset = PreviewChecking,
                date = LocalDate.of(2026, 12, 9),
                time = LocalTime.of(18, 20),
                splits = listOf(
                    SplitForm(
                        key = 1,
                        amount = "486,50",
                        description = "Nákup potravin",
                        counterparty = AccountField(text = "Albert", id = "20", type = API_TYPE_EXPENSE),
                        category = "Potraviny",
                        notes = "Rohlík 10× 3,90 Kč\nMléko 2× 24,90 Kč",
                    ),
                ),
            ),
        ).copy(
            ai = AiSettings(
                hasKey = true,
                modelId = "gemini-3.5-flash-lite",
                consentGiven = true,
                textEntryConsentGiven = true,
                unlocked = true,
            ),
            receiptResult = ReceiptResult(warnings = listOf("Součet položek nesouhlasí s celkovou částkou.")),
            pendingAttachments = listOf(
                PendingAttachment(
                    id = 1,
                    file = File("uctenka-20261209.jpg"),
                    name = "uctenka-20261209.jpg",
                    mime = "image/jpeg",
                    size = 245_760,
                    isReceipt = true,
                ),
                PendingAttachment(
                    id = 2,
                    file = File("faktura.pdf"),
                    name = "faktura-2026-12.pdf",
                    mime = "application/pdf",
                    size = 1_468_006,
                ),
            ),
        ),
    )
}

@Preview(name = "Z věty (tmavý)", showBackground = true, heightDp = 1500)
@Composable
private fun SentenceEditorPreview() {
    EditorPreview(
        state = previewState(
            EditorForm(
                type = TransactionType.WITHDRAWAL,
                asset = PreviewChecking,
                date = LocalDate.of(2026, 12, 9),
                time = LocalTime.of(18, 20),
                splits = listOf(
                    SplitForm(
                        key = 1,
                        amount = "1250",
                        description = "Tankování",
                        category = "Auto",
                    ),
                ),
            ),
        ).copy(
            ai = AiSettings(
                hasKey = true,
                modelId = "gemini-3.5-flash-lite",
                consentGiven = true,
                textEntryConsentGiven = true,
                unlocked = true,
            ),
            sentence = "včera benzín 1 250 z karty",
            receiptResult = ReceiptResult(
                warnings = listOf("Nepodařilo se určit účet."),
                source = AiFillSource.SENTENCE,
                skippedTags = listOf("benzín"),
            ),
        ),
        darkTheme = true,
    )
}

@Preview(name = "Výdaj", showBackground = true, heightDp = 1400)
@Composable
private fun WithdrawalEditorPreview() {
    EditorPreview(
        previewState(
            EditorForm(
                type = TransactionType.WITHDRAWAL,
                asset = PreviewChecking,
                date = LocalDate.of(2026, 12, 10),
                time = LocalTime.of(14, 5),
                splits = listOf(
                    SplitForm(
                        key = 1,
                        amount = "1249,90",
                        description = "Nákup potravin",
                        counterparty = AccountField(text = "Albert", id = "20", type = API_TYPE_EXPENSE),
                        category = "Potraviny",
                        budgetId = "1",
                        budgetName = "Potraviny",
                        tags = listOf("týden", "rodina"),
                    ),
                ),
            ),
        ),
    )
}

@Preview(name = "Rozdělená transakce (tmavý)", showBackground = true, heightDp = 1900)
@Composable
private fun SplitEditorPreview() {
    EditorPreview(
        state = previewState(
            EditorForm(
                type = TransactionType.WITHDRAWAL,
                groupTitle = "Nákup Albert",
                asset = PreviewChecking,
                date = LocalDate.of(2026, 12, 9),
                time = null,
                splits = listOf(
                    SplitForm(key = 1, amount = "300", description = "Jídlo", category = "Potraviny"),
                    SplitForm(key = 2, amount = "150,50", description = "Drogerie", category = "Domácnost"),
                ),
            ),
            mode = EditorMode.EDIT,
        ),
        darkTheme = true,
    )
}

@Preview(name = "Převod mezi měnami", showBackground = true, heightDp = 1500)
@Composable
private fun TransferEditorPreview() {
    EditorPreview(
        previewState(
            EditorForm(
                type = TransactionType.TRANSFER,
                asset = PreviewChecking,
                destination = AccountField(
                    text = "Eurový účet",
                    id = "5",
                    type = API_TYPE_ASSET,
                    currency = PreviewEur,
                    balanceLabel = "1 200,00 €",
                ),
                date = LocalDate.of(2026, 12, 10),
                time = LocalTime.of(9, 30),
                splits = listOf(SplitForm(key = 1, amount = "2500", description = "Spoření v eurech", foreignAmount = "100")),
            ),
        ),
    )
}
