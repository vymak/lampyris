package cz.vymak.lampyris.ui.statements

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.imap.MailImportSetup
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.files.OpenAttachmentDocument
import cz.vymak.lampyris.statements.ImportData
import cz.vymak.lampyris.statements.StatementFormat
import cz.vymak.lampyris.statements.mail.MailMessage
import cz.vymak.lampyris.ui.accounts.NewAccount
import cz.vymak.lampyris.ui.accounts.NewAccountEffect
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.format.formatDateTime
import cz.vymak.lampyris.ui.format.formatPeriod
import cz.vymak.lampyris.ui.settings.AiImportConsentDialog
import cz.vymak.lampyris.ui.settings.aiErrorMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException
import java.math.BigDecimal

/**
 * "Import výpisu": a bank statement from a file or from the mailbox, the review of its rows and the import of the
 * chosen ones. [startWithMail] starts the e-mail sync right away. A statement of a user without any account leads to a
 * new one ([newAccount]) and back to the review.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatementImportScreen(
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    onOpenAccount: (accountId: String) -> Unit,
    onOpenMailSettings: () -> Unit,
    onReconcile: (accountId: String, period: Period, closing: BigDecimal) -> Unit,
    startWithMail: Boolean = false,
    newAccount: NewAccount = NewAccount(),
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val viewModel: StatementImportViewModel = viewModel {
        StatementImportViewModel(
            repository = container.repository,
            data = ImportData(container.repository, container.management, container.ai),
            ai = container.ai,
            mailStore = container.mailImport,
            mailbox = container.mailbox,
            aiErrorText = { aiErrorMessage(container.appContext.resources, it) },
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val setup by container.mailImport.setup.collectAsStateWithLifecycle(initialValue = null)
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)

    val pickFile = rememberLauncherForActivityResult(remember { OpenAttachmentDocument() }) { uri ->
        if (uri != null) viewModel.openFile { readStatement(container.appContext.contentResolver, uri) }
    }
    val onPick: () -> Unit = {
        try {
            // GPC files have no type of their own; the content decides what the file is.
            pickFile.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            viewModel.openFile { throw IOException("no document picker") }
        }
    }
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(startWithMail) {
        if (startWithMail && !started) {
            val demo = container.settingsRepository.settings.first().connectionMode == ConnectionMode.DEMO
            // Without a mailbox the start says where to set it up.
            if (!demo && container.mailImport.setup.first().isReady) viewModel.syncMail()
        }
        started = true
    }

    /** The file an account is being created for, in the account editor above this screen. */
    var newAccountFor by rememberSaveable { mutableStateOf<String?>(null) }
    NewAccountEffect(newAccount) { id -> viewModel.onAccountCreated(newAccountFor, id) }

    /** What to confirm: the import of one file or of everything. */
    var confirming by remember { mutableStateOf<ImportRequest?>(null) }
    var skipping by rememberSaveable { mutableStateOf<String?>(null) }
    var askConsent by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    /** What throws the user's changes in the review away, until it is confirmed. */
    var discarding by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun leaveReview(hasWork: Boolean = state.hasWork, action: () -> Unit) {
        if (hasWork && !state.isBusy) discarding = action else action()
    }
    val hasReview = state.files.isNotEmpty() || state.mail != null
    BackHandler(enabled = hasReview || state.isBusy) { leaveReview(action = viewModel::close) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(if (state.mail != null) R.string.imap_sync_title else R.string.import_title))
                },
                navigationIcon = {
                    IconButton(
                        onClick = { if (hasReview) leaveReview(action = viewModel::close) else onBack() },
                        enabled = !state.isBusy,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    if (state.mail != null) {
                        IconButton(
                            onClick = { leaveReview(action = viewModel::syncMail) },
                            enabled = !state.isBusy && state.mail?.phase !is MailPhase.Scanning,
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = stringResource(R.string.imap_sync_again))
                        }
                    }
                    IconButton(onClick = onOpenMailSettings, enabled = !state.isBusy) {
                        Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.imap_section))
                    }
                },
            )
        },
        bottomBar = {
            if (state.files.any { it.isPlanned }) {
                ImportBar(
                    state = state,
                    onImport = { confirming = ImportRequest(null) },
                    onMarkProcessed = viewModel::markProcessed,
                )
            }
        },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 840.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(layoutDirection) + 16.dp,
                    end = innerPadding.calculateEndPadding(layoutDirection) + 16.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                state.accountsError?.let { error ->
                    item(key = "accounts_error") { ErrorState(error = error, onRetry = viewModel::loadAccounts) }
                }
                if (!hasReview) {
                    startItems(
                        state = state,
                        setup = setup,
                        settings = settings,
                        onPick = onPick,
                        onSync = viewModel::syncMail,
                        onOpenMailSettings = onOpenMailSettings,
                    )
                }
                state.mail?.let { mailStatusItems(it, onRetry = viewModel::syncMail) }
                if (state.comparing) {
                    item(key = "comparing") {
                        ImportCard {
                            Text(stringResource(R.string.import_loading_context), style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                state.compareError?.let { error ->
                    item(key = "compare_error") { ErrorState(error = error, onRetry = viewModel::compareAgain) }
                }
                if (state.aiReady && (state.rowsForAi > 0 || state.aiResult != null)) {
                    item(key = "ai") {
                        AiCard(
                            state = state,
                            onFill = { if (state.aiConsent) viewModel.fillWithAi() else askConsent = true },
                        )
                    }
                }
                val actions = ReviewActions(
                    onAccount = { file, accountId ->
                        val chosen = state.files.firstOrNull { it.key == file }
                        // The rows are planned anew for another account.
                        val hasWork = chosen != null && chosen.accountId != accountId && state.hasWork(chosen)
                        leaveReview(hasWork) { viewModel.setAccount(file, accountId) }
                    },
                    onNewAccount = { file ->
                        newAccountFor = file
                        newAccount.open(listOf(AccountType.ASSET))
                    },
                    onRetry = viewModel::retryPlan,
                    onFilter = viewModel::setFilter,
                    onToggle = viewModel::toggle,
                    onToggleAll = viewModel::toggleAll,
                    onEdit = { file, row -> editing = file to row },
                    onOpenTransaction = onOpenTransaction,
                    onImport = { confirming = ImportRequest(it) },
                )
                val mail = state.mail
                if (mail == null) {
                    state.files.forEach { file -> reviewItems(state, file, canImportAlone = false, actions) }
                } else {
                    // With one statement the button at the bottom says the same.
                    val alone = state.files.count { it.statement != null } > 1
                    mail.messages.forEach { message ->
                        item(key = "message:${message.trackingId}") {
                            MessageHeader(
                                message = message,
                                processed = message.trackingId in mail.acknowledged,
                                enabled = !state.isBusy,
                                onSkip = { skipping = message.trackingId },
                            )
                        }
                        state.files.filter { it.messageKey == message.trackingId }
                            .forEach { file -> reviewItems(state, file, canImportAlone = alone, actions) }
                    }
                }
                outcomeItems(state, onOpenAccount, onReconcile)
            }
        }
    }

    discarding?.let { discard ->
        ConfirmDialog(
            title = stringResource(R.string.import_discard_title),
            text = stringResource(R.string.import_discard_text),
            confirmLabel = stringResource(R.string.import_discard_confirm),
            onConfirm = {
                discarding = null
                discard()
            },
            onDismiss = { discarding = null },
            destructive = true,
        )
    }
    confirming?.takeIf { state.canImport }?.let { request ->
        ConfirmDialog(
            title = stringResource(R.string.import_confirm_title),
            text = confirmText(state, request.file),
            confirmLabel = stringResource(R.string.import_confirm),
            onConfirm = {
                confirming = null
                viewModel.import(request.file)
            },
            onDismiss = { confirming = null },
            icon = Icons.Rounded.UploadFile,
        )
    }
    skipping?.let { message ->
        ConfirmDialog(
            title = stringResource(R.string.imap_skip_title),
            text = stringResource(R.string.imap_skip_text),
            confirmLabel = stringResource(R.string.imap_skip),
            onConfirm = {
                skipping = null
                viewModel.skip(message)
            },
            onDismiss = { skipping = null },
            icon = Icons.Rounded.Email,
        )
    }
    if (askConsent) {
        AiImportConsentDialog(
            onAgree = {
                askConsent = false
                viewModel.agreeAndFillWithAi()
            },
            onDismiss = { askConsent = false },
        )
    }
    editing?.let { (fileKey, rowKey) ->
        val file = state.files.firstOrNull { it.key == fileKey }
        val row = file?.shown?.firstOrNull { it.key == rowKey }
        val account = state.account(file?.accountId)
        if (file != null && row != null && account != null) {
            RowEditSheet(
                row = row,
                account = account,
                // A transfer to an account that is closed now stays one.
                accounts = (state.accounts.orEmpty() + listOfNotNull(row.transferAccount)).distinctBy { it.id } - account,
                liabilities = file.liabilities,
                budgets = file.budgets,
                loadCategories = viewModel::categoryNames,
                loadCounterparties = viewModel::counterparties,
                onApply = { change ->
                    viewModel.edit(fileKey, rowKey, change)
                    editing = null
                },
                onDismiss = { editing = null },
            )
        }
    }
}

private class ImportRequest(val file: String?)

private const val MAX_STATEMENT_BYTES = 10 * 1024 * 1024

/** Reads a picked file whole; throws [IOException] when it is not readable or larger than any statement. */
private suspend fun readStatement(resolver: ContentResolver, uri: Uri): PickedFile = withContext(Dispatchers.IO) {
    try {
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
        val input = resolver.openInputStream(uri) ?: throw IOException("cannot open the file")
        val bytes = input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > MAX_STATEMENT_BYTES) throw IOException("the file is too large")
            }
            out.toByteArray()
        }
        PickedFile(name ?: uri.lastPathSegment.orEmpty(), bytes)
    } catch (e: SecurityException) {
        throw IOException("the read permission ended", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("the provider failed", e)
    }
}

@Composable
private fun confirmText(state: StatementImportUiState, file: String?): String {
    val count = state.selected(file).size
    val (income, expenses) = state.totals(file)
    val names = state.accountNames(file)
    return if (state.mail == null) {
        stringResource(R.string.import_confirm_text, names, count, moneySum(income), moneySum(expenses))
    } else {
        stringResource(R.string.imap_confirm_text, count, moneySum(income), moneySum(expenses), names)
    }
}

@Composable
private fun moneySum(items: List<Money>): String {
    val texts = items.map { moneyString(it.amount, it.currency) }
    return if (texts.isEmpty()) "0" else texts.joinToString(" + ")
}

// ---- The start ----

private fun LazyListScope.startItems(
    state: StatementImportUiState,
    setup: MailImportSetup?,
    settings: AppSettings?,
    onPick: () -> Unit,
    onSync: () -> Unit,
    onOpenMailSettings: () -> Unit,
) {
    item(key = "intro") {
        Text(
            text = stringResource(R.string.import_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    item(key = "file") {
        ImportCard {
            CardTitle(Icons.Rounded.UploadFile, stringResource(R.string.import_file_input))
            Text(
                text = stringResource(R.string.import_formats),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.readError?.let { InfoBanner(text = it, tone = BannerTone.Error) }
            Button(onClick = onPick, enabled = !state.reading, modifier = Modifier.align(Alignment.End)) {
                if (state.reading) ButtonProgress()
                Text(stringResource(if (state.reading) R.string.import_reading else R.string.import_pick))
            }
        }
    }
    item(key = "mail") {
        ImportCard {
            CardTitle(Icons.Rounded.Email, stringResource(R.string.imap_sync_title))
            val demo = settings?.connectionMode == ConnectionMode.DEMO
            val ready = setup?.isReady == true
            Text(
                text = stringResource(
                    when {
                        demo -> R.string.imap_demo
                        ready -> R.string.imap_setup_supporting
                        else -> R.string.imap_sync_hint_setup
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!demo && setup != null) {
                FilledTonalButton(
                    onClick = if (ready) onSync else onOpenMailSettings,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    ButtonIcon(if (ready) Icons.Rounded.Sync else Icons.Rounded.Settings)
                    Text(stringResource(if (ready) R.string.imap_sync else R.string.imap_sync_open_settings))
                }
            }
        }
    }
}

// ---- E-mails ----

private fun LazyListScope.mailStatusItems(mail: MailSync, onRetry: () -> Unit) {
    item(key = "mail_status") {
        when (val phase = mail.phase) {
            is MailPhase.Scanning -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(if (phase.readingWithAi) R.string.imap_sync_ai else R.string.imap_sync_scanning),
                    style = MaterialTheme.typography.bodyLarge,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            is MailPhase.Failed -> InfoBanner(
                text = stringResource(imapErrorText(phase.error)),
                tone = BannerTone.Error,
                action = { TextButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) } },
            )
            is MailPhase.Ready -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val scan = phase.scan
                if (scan.messages.isEmpty()) {
                    val reason = emptyScanReason(scan)
                    val found = scan.stats.otherAttachments.takeIf { it.isNotEmpty() }?.joinToString(", ")
                    InfoBanner(
                        title = stringResource(R.string.imap_sync_none),
                        text = listOfNotNull(
                            reason?.let { (id, arguments) -> stringResource(id, *arguments.toTypedArray()) },
                            found?.let { stringResource(R.string.imap_sync_none_attachments, it) },
                        ).joinToString(" "),
                    )
                } else {
                    Text(
                        text = stringResource(R.string.imap_sync_found, scan.messages.size),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                scan.folderErrors.forEach { (folder, error) ->
                    InfoBanner(
                        text = stringResource(R.string.imap_sync_folder_error, folder, stringResource(imapErrorText(error))),
                        tone = BannerTone.Warning,
                    )
                }
                if (scan.more) InfoBanner(text = stringResource(R.string.imap_sync_more))
                if (scan.truncated) {
                    InfoBanner(text = stringResource(R.string.imap_sync_truncated), tone = BannerTone.Warning)
                }
            }
        }
    }
}

@Composable
private fun MessageHeader(message: MailMessage, processed: Boolean, enabled: Boolean, onSkip: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Rounded.Email, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = message.subject.ifEmpty { "—" },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = listOfNotNull(message.from, message.date?.let(::formatDateTime)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (processed) {
            StatusBadge(stringResource(R.string.imap_status_processed), BannerTone.Success)
        } else {
            TextButton(onClick = onSkip, enabled = enabled) { Text(stringResource(R.string.imap_skip)) }
        }
    }
}

// ---- AI, outcome and the bar ----

@Composable
private fun AiCard(state: StatementImportUiState, onFill: () -> Unit) {
    ImportCard {
        if (state.rowsForAi > 0 || state.aiBusy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = if (state.aiBusy) {
                        stringResource(R.string.import_ai_running)
                    } else {
                        stringResource(R.string.import_ai_text, state.rowsForAi)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            FilledTonalButton(
                onClick = onFill,
                enabled = !state.isBusy && !state.isPlanning,
                modifier = Modifier.align(Alignment.End),
            ) {
                if (state.aiBusy) ButtonProgress()
                Text(stringResource(R.string.import_ai_button))
            }
        }
        when (val result = state.aiResult) {
            is AiFillResult.Done -> if (result.categories + result.budgets > 0) {
                InfoBanner(
                    text = stringResource(R.string.import_ai_done, result.categories, result.budgets),
                    tone = BannerTone.Success,
                )
            } else {
                InfoBanner(text = stringResource(R.string.import_ai_none))
            }
            is AiFillResult.Failed -> InfoBanner(text = aiErrorMessage(result.error), tone = BannerTone.Error)
            null -> Unit
        }
    }
}

private fun LazyListScope.outcomeItems(
    state: StatementImportUiState,
    onOpenAccount: (accountId: String) -> Unit,
    onReconcile: (accountId: String, period: Period, closing: BigDecimal) -> Unit,
) {
    state.summary?.let { summary ->
        item(key = "summary") {
            val account = state.files.singleOrNull()?.accountId
            InfoBanner(
                text = listOfNotNull(
                    stringResource(R.string.import_result_ok, summary.ok),
                    if (summary.failed > 0) stringResource(R.string.import_result_failed, summary.failed) else null,
                ).joinToString(" "),
                tone = if (summary.failed > 0) BannerTone.Error else BannerTone.Success,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                action = if (account == null) {
                    null
                } else {
                    {
                        TextButton(onClick = { onOpenAccount(account) }) {
                            Text(stringResource(R.string.import_show_account))
                        }
                    }
                },
            )
        }
    }
    state.mail?.outcome?.let { outcome ->
        item(key = "acknowledged") {
            val error = outcome.error
            InfoBanner(
                text = if (error != null) {
                    stringResource(R.string.imap_ack_failed, stringResource(imapErrorText(error)))
                } else {
                    listOfNotNull(
                        if (outcome.done > 0) stringResource(R.string.imap_ack_done, outcome.done) else null,
                        if (outcome.done > 0 && outcome.local) stringResource(R.string.imap_ack_local) else null,
                        if (outcome.kept > 0) stringResource(R.string.imap_ack_kept, outcome.kept) else null,
                    ).joinToString(" ")
                },
                tone = if (error != null) BannerTone.Error else BannerTone.Success,
            )
        }
    }
    state.balance?.let { check ->
        item(key = "balance") {
            val currency = check.account.currency
            val difference = check.balance - check.closing
            val same = difference.signum() == 0
            InfoBanner(
                text = stringResource(
                    R.string.import_balance,
                    moneyString(check.balance, currency),
                    moneyString(check.closing, currency),
                ) + " " + if (same) {
                    stringResource(R.string.import_balance_match)
                } else {
                    stringResource(R.string.import_balance_mismatch, moneyString(difference.abs(), currency))
                },
                tone = if (same) BannerTone.Success else BannerTone.Warning,
                action = {
                    TextButton(onClick = { onReconcile(check.account.id, check.period, check.closing) }) {
                        Text(stringResource(R.string.reconcile_confirm))
                    }
                },
            )
        }
    }
}

@Composable
private fun ImportBar(state: StatementImportUiState, onImport: () -> Unit, onMarkProcessed: () -> Unit) {
    val progress = state.progress
    val selected = state.selected().size
    val processed = if (progress == null && selected == 0) state.processedMessages.size else 0
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (progress != null) {
                Text(
                    text = stringResource(R.string.import_progress, progress.done, progress.total),
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(
                    progress = { progress.done.toFloat() / progress.total },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (selected == 0 && !state.isPlanning) {
                Text(
                    text = stringResource(
                        if (processed > 0) R.string.imap_nothing_left else R.string.import_nothing_selected,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (processed > 0) {
                Button(onClick = onMarkProcessed, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth()) {
                    if (state.mail?.acknowledging == true) ButtonProgress()
                    Text(stringResource(R.string.imap_mark_processed, processed))
                }
            } else {
                Button(
                    onClick = onImport,
                    enabled = selected > 0 && state.canImport,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.import_import_button, selected))
                }
            }
        }
    }
}

// ---- Small parts ----

@Composable
internal fun CardTitle(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(text = title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    }
}

@Composable
internal fun ButtonProgress() {
    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
}

@Composable
private fun ButtonIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
}

/** "vypis.gpc · GPC (ABO) · 1.–30. 11. 2026 · Windows-1250" */
@Composable
internal fun fileLine(file: ReviewFile): String {
    val statement = file.statement
    return listOfNotNull(
        statement?.let { stringResource(formatLabel(it.format)) },
        statement?.let { formatPeriod(it.start, it.end) },
        file.encoding,
        file.archive?.let { stringResource(R.string.imap_file_from_zip, it) },
    ).joinToString(" · ")
}

internal val ReviewFile.icon: ImageVector
    get() = when {
        problem != null -> Icons.Rounded.Close
        statement?.format == StatementFormat.AI_CARD_MAIL -> Icons.Rounded.AutoAwesome
        else -> Icons.Rounded.Description
    }
