package cz.vymak.lampyris.ui.reconcile

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.AmountOperatorKeys
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.DateRangePickerDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.cardBorder
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberAmountFieldState
import cz.vymak.lampyris.ui.export.ContentUriSaveTarget
import cz.vymak.lampyris.ui.export.ExportSaveException
import cz.vymak.lampyris.ui.export.PDF_MIME_TYPE
import cz.vymak.lampyris.ui.export.exportDirectory
import cz.vymak.lampyris.ui.export.exportErrorText
import cz.vymak.lampyris.ui.export.exportShareIntent
import cz.vymak.lampyris.ui.export.saveErrorText
import cz.vymak.lampyris.ui.format.amountInputFilter
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatPeriod
import cz.vymak.lampyris.ui.theme.financeColors
import java.io.File
import java.math.BigDecimal

/**
 * "Odsouhlasení účtu": the period and the balances of a bank statement, the account's transactions to tick off and the
 * difference that is left. Saving marks the ticked ones as reconciled in Firefly III and, when the user wants it,
 * books the rest of the difference as a correction. The result can be kept as a PDF. [initialPeriod] and
 * [initialClosing] come from an imported statement.
 */
@Composable
fun ReconcileScreen(
    accountId: String,
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    initialPeriod: Period? = null,
    initialClosing: BigDecimal? = null,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val viewModel: ReconcileViewModel = viewModel(key = "reconcile-$accountId") {
        ReconcileViewModel(
            accountId = accountId,
            repository = container.repository,
            initialPeriod = initialPeriod,
            initialClosing = initialClosing,
            pdfDir = exportDirectory(container.appContext),
            writePdf = { report, file -> writeReconcilePdf(container.appContext, report, file) },
            savedState = createSavedStateHandle(),
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Remembered, because the picker's result may come after process death.
    var savingPath by rememberSaveable { mutableStateOf<String?>(null) }
    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PDF_MIME_TYPE)) { uri ->
        val path = savingPath
        savingPath = null
        if (uri != null && path != null) {
            viewModel.savePdf(File(path), ContentUriSaveTarget(container.appContext.contentResolver, uri))
        }
    }
    LaunchedEffect(state.pdf) {
        val ready = state.pdf as? PdfState.Ready ?: return@LaunchedEffect
        val error = try {
            when (ready.action) {
                PdfAction.SAVE -> {
                    savingPath = ready.file.absolutePath
                    createDocument.launch(ready.file.name)
                }
                PdfAction.SHARE -> context.startActivity(
                    exportShareIntent(
                        context = context,
                        file = ready.file,
                        mimeType = PDF_MIME_TYPE,
                        subject = resources.getString(R.string.reconcile_pdf_title),
                        chooserTitle = resources.getString(R.string.reconcile_share_chooser),
                    ),
                )
            }
            null
        } catch (e: ActivityNotFoundException) {
            savingPath = null
            e
        }
        viewModel.onPdfHandled(ready.action, error)
    }

    ReconcileContent(state = state, actions = viewModel, onBack = onBack, onOpenTransaction = onOpenTransaction)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReconcileContent(
    state: ReconcileUiState,
    actions: ReconcileViewModel,
    onBack: () -> Unit,
    onOpenTransaction: (String) -> Unit,
) {
    BackHandler(enabled = state.busy) { }
    val account = state.account.dataOrNull
    val isAsset = account?.type == AccountType.ASSET
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.reconcile_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (account != null) {
                            Text(
                                text = account.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !state.busy) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
            )
        },
        bottomBar = { if (account != null && isAsset) SumsBar(state, account.currency, onSave = actions::askToSave, onStop = actions::stop) },
    ) { innerPadding ->
        val direction = LocalLayoutDirection.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 840.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(direction) + 16.dp,
                    end = innerPadding.calculateEndPadding(direction) + 16.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (val loaded = state.account) {
                    LoadState.Loading -> item(key = "loading") { SkeletonList(rows = 6) }
                    is LoadState.Error -> item(key = "error") { ErrorState(error = loaded.error, onRetry = actions::retry) }
                    is LoadState.Success -> if (isAsset) {
                        item(key = "inputs") { StatementInputs(state, loaded.data.currency, actions) }
                        statementItems(state, loaded.data, actions, onOpenTransaction)
                    } else {
                        item(key = "not-asset") {
                            InfoBanner(stringResource(R.string.reconcile_only_asset), tone = BannerTone.Warning)
                        }
                    }
                }
            }
        }
    }
    if (state.confirming && account != null) {
        SaveQuestion(state, account, onDismiss = actions::dismissQuestion, onConfirm = actions::confirm)
    }
}

// ---- What the user copies from the statement ----

@Composable
private fun StatementInputs(state: ReconcileUiState, currency: Currency, actions: ReconcileViewModel) {
    var pickingPeriod by rememberSaveable { mutableStateOf(false) }
    val stored = state.statement.dataOrNull?.takeIf { it.period == state.period }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = cardBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                text = stringResource(R.string.reconcile_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.reconcile_period),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { pickingPeriod = true },
                    enabled = !state.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Rounded.DateRange, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(formatPeriod(state.period.start, state.period.end))
                }
            }
            BalanceField(
                label = stringResource(R.string.reconcile_opening),
                text = state.openingShown,
                valid = state.opening != null || state.openingText.isNullOrBlank(),
                stored = stored?.before?.takeIf { before -> state.opening?.let { it.compareTo(before) != 0 } ?: true },
                currency = currency,
                enabled = !state.busy && stored != null,
                onChange = actions::setOpening,
            )
            BalanceField(
                label = stringResource(R.string.reconcile_closing),
                text = state.closingText,
                valid = state.closing != null || state.closingText.isBlank(),
                stored = stored?.after,
                currency = currency,
                enabled = !state.busy,
                onChange = actions::setClosing,
            )
            if (stored != null && stored.virtualBalance.signum() != 0) {
                Text(
                    text = stringResource(R.string.reconcile_virtual, moneyString(stored.virtualBalance, currency)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (pickingPeriod) {
        DateRangePickerDialog(
            initial = state.period,
            onDismiss = { pickingPeriod = false },
            onConfirm = {
                pickingPeriod = false
                actions.setPeriod(it)
            },
        )
    }
}

/** The keys under the field have the minus that many number keyboards lack (the balance of a credit card). */
@Composable
private fun BalanceField(
    label: String,
    text: String,
    valid: Boolean,
    stored: BigDecimal?,
    currency: Currency,
    enabled: Boolean,
    onChange: (String) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val fieldState = rememberAmountFieldState(text)
    val support = when {
        !valid && !focused -> stringResource(R.string.reconcile_amount_invalid)
        stored != null -> stringResource(R.string.reconcile_stored, moneyString(stored, currency))
        else -> null
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = fieldState.valueFor(text),
            onValueChange = { edited ->
                val clean = amountInputFilter(edited.text)
                fieldState.onEdit(if (clean == edited.text) edited else edited.copy(text = clean), text, onChange)
            },
            label = { Text(label) },
            suffix = { Text(currencySymbol(currency)) },
            supportingText = support?.let { { Text(it) } },
            isError = !valid && !focused,
            enabled = enabled,
            singleLine = true,
            // Someone who hides amounts does not want to show the balance here either, until they edit it.
            visualTransformation =
                if (LocalHideAmounts.current && !focused) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            interactionSource = interaction,
            modifier = Modifier.fillMaxWidth(),
        )
        if (focused && enabled) AmountOperatorKeys(fieldState, text, onChange, currency)
    }
}

// ---- The transactions ----

private fun LazyListScope.statementItems(
    state: ReconcileUiState,
    account: Account,
    actions: ReconcileViewModel,
    onOpenTransaction: (String) -> Unit,
) {
    when (val statement = state.statement) {
        LoadState.Loading -> item(key = "statement-loading") { SkeletonList(rows = 6) }
        is LoadState.Error -> item(key = "statement-error") {
            InfoBanner(
                text = problemText(statement.error),
                tone = BannerTone.Error,
                action = { TextButton(onClick = actions::retry) { Text(stringResource(R.string.common_retry)) } },
            )
        }
        is LoadState.Success -> {
            item(key = "messages") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                ) { Messages(state, account.currency, actions) }
            }
            if (state.rows.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                        title = stringResource(R.string.common_empty_transactions),
                        message = stringResource(R.string.common_empty_transactions_message),
                    )
                }
                return
            }
            item(key = "tick-all") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { actions.tickAll(true) }, enabled = !state.busy) {
                        Text(stringResource(R.string.reconcile_tick_all))
                    }
                    TextButton(
                        onClick = { actions.tickAll(false) },
                        enabled = !state.busy && state.rows.any { it.isTicked(state.ticks) },
                    ) { Text(stringResource(R.string.reconcile_untick_all)) }
                }
            }
            val groups = listOf(
                StatementPlace.AFTER to R.string.reconcile_after,
                StatementPlace.IN to R.string.reconcile_in,
                StatementPlace.BEFORE to R.string.reconcile_before,
            )
            for ((place, title) in groups) {
                val rows = state.rows.filter { it.place == place }
                if (rows.isEmpty()) continue
                item(key = "title-$place") {
                    Text(
                        text = stringResource(title),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .semantics { heading() },
                    )
                }
                items(rows, key = { it.journalId }) { row ->
                    StatementRow(
                        row = row,
                        currency = account.currency,
                        ticked = row.isTicked(state.ticks),
                        enabled = !state.busy,
                        onTick = { actions.tick(row.journalId, it) },
                        onOpen = { onOpenTransaction(row.groupId) },
                        onUndo = { actions.undo(row) },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun StatementRow(
    row: ReconcileRow,
    currency: Currency,
    ticked: Boolean,
    enabled: Boolean,
    onTick: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onUndo: () -> Unit,
) {
    val date = formatDate(row.date)
    // With large texts the amount beside it would leave no room for the description.
    val stacked = LocalDensity.current.fontScale > STACKED_FONT_SCALE
    val amount: @Composable () -> Unit = {
        MoneyText(
            amount = row.amount,
            currency = currency,
            style = MaterialTheme.typography.bodyLarge,
            colorBySign = true,
            showPlusSign = true,
            modifier = Modifier.alpha(if (ticked || stacked) 1f else UNTICKED_ALPHA),
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .toggleable(value = ticked, enabled = enabled, role = Role.Checkbox, onValueChange = onTick)
                .heightIn(min = 56.dp)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The whole row is the checkbox (onCheckedChange = null keeps one touch target and one announcement).
            Checkbox(checked = ticked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(start = 4.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (ticked) 1f else UNTICKED_ALPHA),
            ) {
                Text(row.description, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = listOfNotNull(date, row.party?.takeIf { it != row.description }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.reconciled) {
                    Text(
                        text = stringResource(R.string.common_reconciled),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.financeColors.income,
                    )
                }
                if (stacked) amount()
            }
            if (!stacked) amount()
        }
        RowMenu(description = row.description, canUndo = row.reconciled, enabled = enabled, onOpen = onOpen, onUndo = onUndo)
    }
}

@Composable
private fun RowMenu(description: String, canUndo: Boolean, enabled: Boolean, onOpen: () -> Unit, onUndo: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.reconcile_row_options, description))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.reconcile_open)) },
                onClick = {
                    expanded = false
                    onOpen()
                },
            )
            if (canUndo) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.reconcile_undo)) },
                    onClick = {
                        expanded = false
                        onUndo()
                    },
                )
            }
        }
    }
}

// ---- Where it stands ----

@Composable
private fun ColumnScope.Messages(state: ReconcileUiState, currency: Currency, actions: ReconcileViewModel) {
    state.problem?.let { problem ->
        InfoBanner(
            text = reconcileProblemText(problem),
            tone = if (problem is ReconcileProblem.NotReloaded || problem is ReconcileProblem.Stopped) BannerTone.Warning else BannerTone.Error,
            action = if (problem !is ReconcileProblem.NotReloaded) {
                null
            } else {
                { TextButton(onClick = actions::reload, enabled = !state.busy) { Text(stringResource(R.string.common_retry)) } }
            },
        )
    }
    if (state.stale) return
    val sums = state.sums
    if (sums == null) {
        if (state.closing == null) InfoBanner(text = stringResource(R.string.reconcile_enter_closing))
        return
    }
    if (sums.hasGap) {
        InfoBanner(
            text = stringResource(R.string.reconcile_gap, moneyString(sums.gap, currency, showPlusSign = true)),
            tone = BannerTone.Warning,
        )
    }
    val end = formatDate(state.period.end)
    if (state.finished) {
        InfoBanner(
            text = when {
                !sums.fits -> stringResource(
                    R.string.reconcile_done_difference,
                    moneyString(sums.difference, currency, showPlusSign = true),
                )
                sums.hasGap -> stringResource(R.string.reconcile_done_gap, end)
                else -> stringResource(R.string.reconcile_done, end)
            },
            tone = if (sums.fits && !sums.hasGap) BannerTone.Success else BannerTone.Warning,
        )
        PdfButtons(state.pdf, enabled = !state.busy, onMake = actions::makePdf)
    } else if (sums.fits) {
        InfoBanner(
            text = stringResource(if (sums.hasGap) R.string.reconcile_fits_gap else R.string.reconcile_fits),
            tone = if (sums.hasGap) BannerTone.Info else BannerTone.Success,
        )
    }
    if (!sums.fits) DifferenceHint(state, sums, currency, actions)
}

@Composable
private fun DifferenceHint(state: ReconcileUiState, sums: ReconcileSums, currency: Currency, actions: ReconcileViewModel) {
    val hint = state.hint
    if (hint == null) {
        val amount = moneyString(sums.difference.abs(), currency)
        val text = if (sums.difference.signum() > 0) R.string.reconcile_hint_more else R.string.reconcile_hint_less
        InfoBanner(text = stringResource(text, amount), tone = BannerTone.Warning)
        return
    }
    val ticked = hint.isTicked(state.ticks)
    InfoBanner(
        text = stringResource(
            if (ticked) R.string.reconcile_hint_untick else R.string.reconcile_hint_tick,
            hint.description,
            formatDate(hint.date),
        ),
        tone = BannerTone.Warning,
        action = {
            TextButton(onClick = { actions.tick(hint.journalId, !ticked) }, enabled = !state.busy) {
                Text(stringResource(if (ticked) R.string.reconcile_untick else R.string.reconcile_tick))
            }
        },
    )
}

@Composable
private fun PdfButtons(pdf: PdfState?, enabled: Boolean, onMake: (PdfAction) -> Unit) {
    val ready = enabled && pdf != PdfState.Making
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onMake(PdfAction.SAVE) }, enabled = ready) {
            Text(stringResource(R.string.reconcile_pdf_save))
        }
        OutlinedButton(onClick = { onMake(PdfAction.SHARE) }, enabled = ready) {
            Text(stringResource(R.string.reconcile_pdf_share))
        }
    }
    when (pdf) {
        PdfState.Saved -> Text(stringResource(R.string.reconcile_pdf_saved), style = MaterialTheme.typography.bodyMedium)
        is PdfState.Failed -> InfoBanner(text = pdfErrorText(pdf), tone = BannerTone.Error)
        else -> Unit
    }
}

@Composable
private fun SumsBar(state: ReconcileUiState, currency: Currency, onSave: () -> Unit, onStop: () -> Unit) {
    val sums = state.sums
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SumLine(stringResource(R.string.reconcile_computed)) {
                state.computed?.let { MoneyText(it, currency, style = MaterialTheme.typography.bodyMedium) } ?: Text("–")
            }
            val progress = state.progress
            if (progress != null) {
                Text(
                    text = stringResource(R.string.tx_bulk_progress, progress.done, progress.total),
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(
                    progress = { progress.done.toFloat() / progress.total },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val action: @Composable () -> Unit = {
                if (progress != null) {
                    OutlinedButton(onClick = onStop, enabled = !state.stopping) { Text(stringResource(R.string.tx_bulk_stop)) }
                } else {
                    SaveButton(state, onSave)
                }
            }
            // With large texts the button would leave no room for the difference, the one figure that matters here.
            if (LocalDensity.current.fontScale > STACKED_FONT_SCALE) {
                DifferenceFigure(sums, currency)
                action()
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DifferenceFigure(sums, currency, Modifier.weight(1f))
                    action()
                }
            }
        }
    }
}

@Composable
private fun DifferenceFigure(sums: ReconcileSums?, currency: Currency, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = stringResource(R.string.reconcile_difference),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (sums == null) {
            Text("–", style = MaterialTheme.typography.titleLarge)
        } else {
            val finance = MaterialTheme.financeColors
            MoneyText(
                amount = sums.difference,
                currency = currency,
                style = MaterialTheme.typography.titleLarge,
                showPlusSign = true,
                color = if (sums.fits) finance.income else finance.expense,
            )
        }
    }
}

@Composable
private fun SaveButton(state: ReconcileUiState, onSave: () -> Unit) {
    Button(onClick = onSave, enabled = state.canSave) {
        if (state.busy) {
            CircularProgressIndicator(modifier = Modifier.size(ButtonDefaults.IconSize), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Rounded.Verified, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        }
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(
            if (state.finished && state.sums?.fits == false) {
                stringResource(R.string.reconcile_correct_action)
            } else {
                stringResource(R.string.reconcile_save, state.unmarked.size)
            },
        )
    }
}

@Composable
private fun SumLine(label: String, value: @Composable () -> Unit) {
    // Flows: with large texts the value goes below its label.
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        value()
    }
}

// ---- The question before writing ----

/** What will be written; a difference is booked only when the user asks for it. */
@Composable
private fun SaveQuestion(state: ReconcileUiState, account: Account, onDismiss: () -> Unit, onConfirm: (correct: Boolean) -> Unit) {
    val sums = state.sums ?: return
    val count = state.unmarked.size
    // With everything marked already, the correction is the only thing left to do here.
    var correct by rememberSaveable { mutableStateOf(count == 0) }
    val correction = state.correctionAccount
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Verified, contentDescription = null) },
        title = { Text(stringResource(R.string.reconcile_confirm_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (count > 0) Text(stringResource(R.string.reconcile_confirm_text, count))
                if (!sums.fits) {
                    Column(modifier = Modifier.selectableGroup()) {
                        Choice(
                            title = stringResource(R.string.reconcile_leave),
                            text = stringResource(R.string.reconcile_leave_text),
                            selected = !correct,
                            onSelect = { correct = false },
                        )
                        Choice(
                            title = stringResource(
                                R.string.reconcile_correct,
                                moneyString(sums.difference, account.currency, showPlusSign = true),
                            ),
                            text = when (correction) {
                                LoadState.Loading -> stringResource(R.string.common_loading)
                                is LoadState.Error -> errorMessage(correction.error)
                                is LoadState.Success -> stringResource(
                                    when {
                                        correction.data != null -> R.string.reconcile_correct_own
                                        sums.difference.signum() > 0 -> R.string.reconcile_correct_deposit
                                        else -> R.string.reconcile_correct_withdrawal
                                    },
                                )
                            },
                            selected = correct,
                            onSelect = { correct = true },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(correct) },
                enabled = if (correct) correction is LoadState.Success else count > 0,
            ) { Text(stringResource(R.string.reconcile_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun Choice(title: String, text: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ---- Texts ----

@Composable
private fun problemText(error: Throwable): String =
    if (error is StatementUnavailableException) error.text else errorMessage(error)

@Composable
private fun reconcileProblemText(problem: ReconcileProblem): String = when (problem) {
    ReconcileProblem.Changed -> stringResource(R.string.reconcile_changed)
    is ReconcileProblem.NotMarked ->
        stringResource(R.string.reconcile_failed, problem.count, problem.error?.let { problemText(it) }.orEmpty())
    is ReconcileProblem.Stopped -> stringResource(R.string.reconcile_stopped, problem.left)
    is ReconcileProblem.NotCorrected -> stringResource(R.string.reconcile_not_corrected, problemText(problem.error))
    is ReconcileProblem.NotReloaded -> stringResource(
        if (problem.written) R.string.reconcile_saved_not_reloaded else R.string.reconcile_not_reloaded,
        problemText(problem.error),
    )
    is ReconcileProblem.Failed -> problemText(problem.error)
}

@Composable
private fun pdfErrorText(failed: PdfState.Failed): String {
    val saving = failed.action == PdfAction.SAVE
    return when {
        failed.error is ActivityNotFoundException ->
            stringResource(if (saving) R.string.export_no_save_app else R.string.export_no_share_app)
        failed.error is ExportSaveException -> saveErrorText(LocalResources.current, failed.error.reason)
        else -> exportErrorText(LocalResources.current, failed.error)
    }
}

private const val UNTICKED_ALPHA = 0.6f
private const val STACKED_FONT_SCALE = 1.3f
