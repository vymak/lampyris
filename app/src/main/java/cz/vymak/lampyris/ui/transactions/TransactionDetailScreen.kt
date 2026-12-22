package cz.vymak.lampyris.ui.transactions

import cz.vymak.lampyris.domain.model.TransactionType
import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.TemplateRepository
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.files.MediaFiles
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.TransactionTypeIcon
import cz.vymak.lampyris.ui.components.sharedElementOrSelf
import cz.vymak.lampyris.ui.components.transactionIconKey
import cz.vymak.lampyris.ui.components.accountIcon
import cz.vymak.lampyris.ui.components.accountTypeLabel
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatDateLongWithWeekday
import cz.vymak.lampyris.ui.format.formatTime
import cz.vymak.lampyris.ui.templates.TemplateNameDialog
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID
import java.io.File
import java.math.BigDecimal

/**
 * One transaction group with all its splits: amount, type, title and date in the header, then a card per split with
 * accounts (asset and liability accounts open their detail), category and budget (each opens its detail),
 * subscription, foreign amount, tags, notes and reconciliation, below them the attachments of all splits (open, add
 * by camera or file picker, delete) and the links to other transactions (open the other one, link another one, remove
 * a link). The top bar edits, duplicates and deletes it.
 */
@Composable
fun TransactionDetailScreen(
    transactionId: String,
    onBack: () -> Unit,
    onEdit: (transactionId: String) -> Unit,
    onDuplicate: (transactionId: String) -> Unit,
    onOpenAccount: (accountId: String) -> Unit,
    onOpenCategory: (categoryId: String) -> Unit,
    onOpenBudget: (budgetId: String) -> Unit,
    onDeleted: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: TransactionDetailViewModel = viewModel(key = "transaction-detail-$transactionId") {
        TransactionDetailViewModel(
            repository = container.repository,
            transactionId = transactionId,
            attachmentRepository = container.attachments,
            files = AttachmentFileStore(container.appContext),
            extras = container.extras,
            keepsUploads = { container.settingsRepository.settings.first().connectionMode != ConnectionMode.LOCAL },
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val linkEditor by viewModel.linkEditor.collectAsStateWithLifecycle()

    // Registered unconditionally here, so a photo or document still arrives after process death or the app lock.
    val pickers = rememberAttachmentPickers(
        onPhotoTaken = viewModel::onPhotoTaken,
        onDocumentPicked = viewModel::onDocumentPicked,
        onLaunchFailed = viewModel::onLaunchFailed,
    )
    val attachmentActions = remember(viewModel, pickers) {
        AttachmentActions(
            onOpen = viewModel::openAttachment,
            onDelete = viewModel::deleteAttachment,
            onTakePhoto = pickers.takePhoto,
            onPickFile = pickers.pickFile,
            onChooseSplit = viewModel::chooseUploadSplit,
            onCancelPending = viewModel::cancelPendingUpload,
            onRetryUpload = viewModel::retryFailedUpload,
            onDiscardFailed = viewModel::discardFailedUpload,
            onRetryLoad = viewModel::retryAttachments,
        )
    }
    val currentOnOpenTransaction by rememberUpdatedState(onOpenTransaction)
    val linkActions = remember(viewModel) {
        LinkActions(
            onOpen = { groupId -> currentOnOpenTransaction(groupId) },
            onDelete = viewModel::deleteLink,
            onAdd = viewModel::openLinkEditor,
            onRetry = viewModel::retryLinks,
        )
    }

    // Attachment effects only while started: a viewer must not be launched from the background.
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel, lifecycleOwner, context) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                val text = when (event) {
                    is TransactionDetailEvent.OpenFile ->
                        if (openInViewer(context, event.file, event.mime)) {
                            null
                        } else {
                            resources.getString(R.string.tx_attachment_no_viewer)
                        }
                    is TransactionDetailEvent.Message ->
                        if (event.arg != null) resources.getString(event.res, event.arg) else resources.getString(event.res)
                    is TransactionDetailEvent.Failure -> errorMessage(resources, event.error)
                }
                // Not awaited, so the next event is handled while this snackbar shows (they queue up).
                if (text != null) launch { snackbarHostState.showSnackbar(text) }
            }
        }
    }

    // Leave exactly once, also if the screen is recreated before navigation has popped it.
    val currentOnDeleted by rememberUpdatedState(onDeleted)
    var deletedHandled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.deleted) {
        if (state.deleted && !deletedHandled) {
            deletedHandled = true
            currentOnDeleted()
        }
    }

    TransactionDetailContent(
        state = state,
        onBack = onBack,
        onEdit = { onEdit(transactionId) },
        onDuplicate = { onDuplicate(transactionId) },
        onDelete = viewModel::delete,
        onRetry = viewModel::retry,
        navigation = remember(onOpenAccount, onOpenCategory, onOpenBudget) {
            DetailNavigation(onOpenAccount = onOpenAccount, onOpenCategory = onOpenCategory, onOpenBudget = onOpenBudget)
        },
        onMessageShown = viewModel::onMessageShown,
        attachmentActions = attachmentActions,
        linkActions = linkActions,
        snackbarHostState = snackbarHostState,
        onSaveTemplate = { name ->
            val template = state.content.dataOrNull?.let { group ->
                TransactionTemplate.of(group, name, UUID.randomUUID().toString())
            }
            if (template != null) {
                scope.launch {
                    val message = try {
                        when (container.templates.add(template)) {
                            TemplateRepository.AddResult.ADDED -> resources.getString(R.string.templates_saved, template.name)
                            TemplateRepository.AddResult.FULL ->
                                resources.getString(R.string.templates_limit, TransactionTemplate.MAX_PER_SOURCE)
                            TemplateRepository.AddResult.NOT_CONNECTED ->
                                resources.getString(R.string.common_error_not_configured)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errorMessage(resources, e)
                    }
                    snackbarHostState.showSnackbar(message)
                }
            }
        },
    )

    // Over the whole screen; kept in the ViewModel, so it survives a rotation.
    linkEditor?.let { editor ->
        LinkEditorDialog(editor = editor, onDismiss = viewModel::closeLinkEditor)
    }
}

/** [MediaFiles.openWithViewer], false also when the system refuses to start a viewer. */
private fun openInViewer(context: Context, file: File, mime: String?): Boolean =
    try {
        MediaFiles.openWithViewer(context, file, mime)
    } catch (e: RuntimeException) {
        false
    }

private enum class DetailMode { Loading, Error, NotFound, Content }

/** Where the rows of a split card lead: an asset or liability account, the category and the budget. */
@Immutable
internal class DetailNavigation(
    val onOpenAccount: (accountId: String) -> Unit = {},
    val onOpenCategory: (categoryId: String) -> Unit = {},
    val onOpenBudget: (budgetId: String) -> Unit = {},
)

/** Stateless content of [TransactionDetailScreen] (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransactionDetailContent(
    state: TransactionDetailUiState,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    navigation: DetailNavigation,
    onMessageShown: () -> Unit,
    modifier: Modifier = Modifier,
    attachmentActions: AttachmentActions = AttachmentActions.None,
    linkActions: LinkActions = LinkActions.None,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onSaveTemplate: ((name: String) -> Unit)? = null,
) {
    val group = state.content.dataOrNull
    // Keeps the last transaction while the content cross-fades to an error or "not found".
    val shownGroup = remember { LastNonNull<TransactionGroup>() }.update(group)
    val scrollState = rememberScrollState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val resources = LocalResources.current
    val density = LocalDensity.current
    val currentOnMessageShown by rememberUpdatedState(onMessageShown)
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var saveTemplateOpen by rememberSaveable { mutableStateOf(false) }

    // The title moves into the app bar once the header has scrolled away.
    val showTitleInBar by remember(density) {
        derivedStateOf { scrollState.value > with(density) { HeaderScrollThreshold.toPx() } }
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(errorMessage(resources, message))
        currentOnMessageShown()
    }

    // Leaving during an upload would cancel it half-way (the record created, the bytes not sent).
    val uploading = state.attachments.uploading != null
    val actionsEnabled = group != null && !state.deleting && !state.deleted && !uploading

    // Leaving during a delete would cancel it half-way (e.g. members detached, group kept).
    BackHandler(enabled = state.deleting || uploading) {}
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        AnimatedVisibility(
                            visible = group != null && showTitleInBar,
                            enter = fadeIn(),
                            exit = fadeOut(),
                        ) {
                            Text(
                                text = shownGroup?.let { titleOf(it) }.orEmpty(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack, enabled = !state.deleting && !uploading) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.common_back),
                            )
                        }
                    },
                    actions = {
                        // Phase 2 may add more actions here; they appear only for a loaded transaction.
                        if (group != null) {
                            IconButton(onClick = onEdit, enabled = actionsEnabled) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = stringResource(R.string.common_edit),
                                )
                            }
                            Box {
                                IconButton(onClick = { menuExpanded = true }, enabled = actionsEnabled) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = stringResource(R.string.common_more_options),
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false },
                                    shape = MaterialTheme.shapes.large,
                                ) {
                                    // Only these types can be created in the app, so only they can be duplicated.
                                    if (group.type == TransactionType.WITHDRAWAL || group.type == TransactionType.DEPOSIT ||
                                        group.type == TransactionType.TRANSFER
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.common_duplicate)) },
                                            onClick = {
                                                menuExpanded = false
                                                onDuplicate()
                                            },
                                            leadingIcon = {
                                                Icon(imageVector = Icons.Rounded.ContentCopy, contentDescription = null)
                                            },
                                        )
                                        if (onSaveTemplate != null && !group.isSplit) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.templates_save)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    saveTemplateOpen = true
                                                },
                                                leadingIcon = {
                                                    Icon(imageVector = Icons.Rounded.BookmarkAdd, contentDescription = null)
                                                },
                                            )
                                        }
                                    }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.common_delete)) },
                                        onClick = {
                                            menuExpanded = false
                                            confirmDelete = true
                                        },
                                        leadingIcon = {
                                            Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null)
                                        },
                                        colors = MenuDefaults.itemColors(
                                            textColor = MaterialTheme.colorScheme.error,
                                            leadingIconColor = MaterialTheme.colorScheme.error,
                                        ),
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    scrollBehavior = scrollBehavior,
                )
                AnimatedVisibility(visible = state.deleting || uploading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val bottomPadding = innerPadding.calculateBottomPadding()
        val mode = when (val content = state.content) {
            LoadState.Loading -> DetailMode.Loading
            is LoadState.Error ->
                if (content.error is FireflyException.NotFound) DetailMode.NotFound else DetailMode.Error
            is LoadState.Success -> DetailMode.Content
        }
        Crossfade(
            targetState = mode,
            label = "transactionDetailMode",
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                ),
        ) { shown ->
            when (shown) {
                DetailMode.Loading -> DetailSkeleton(modifier = Modifier.padding(bottom = bottomPadding))
                DetailMode.Error -> ErrorState(
                    error = (state.content as? LoadState.Error)?.error ?: IllegalStateException(),
                    onRetry = onRetry,
                    modifier = Modifier.padding(bottom = bottomPadding),
                )
                DetailMode.NotFound -> EmptyState(
                    icon = Icons.Rounded.SearchOff,
                    title = stringResource(R.string.tx_detail_not_found_title),
                    message = stringResource(R.string.tx_detail_not_found_message),
                    modifier = Modifier.padding(bottom = bottomPadding),
                    action = {
                        FilledTonalButton(onClick = onBack) {
                            Text(stringResource(R.string.common_back))
                        }
                    },
                )
                DetailMode.Content -> if (shownGroup != null) {
                    TransactionDetailBody(
                        group = shownGroup,
                        scrollState = scrollState,
                        bottomPadding = bottomPadding,
                        navigation = navigation,
                        attachments = state.attachments,
                        attachmentActions = attachmentActions,
                        attachmentsEnabled = !state.deleting && !state.deleted,
                        links = state.links,
                        linkActions = linkActions,
                    )
                }
            }
        }
    }

    if (confirmDelete && group != null) {
        val title = titleOf(group)
        ConfirmDialog(
            title = stringResource(R.string.tx_detail_delete_title),
            text = if (group.isSplit) {
                stringResource(R.string.tx_detail_delete_text_split, title, group.splits.size)
            } else {
                stringResource(R.string.tx_detail_delete_text, title)
            },
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                confirmDelete = false
                onDelete()
            },
            onDismiss = { confirmDelete = false },
            destructive = true,
            icon = Icons.Rounded.DeleteOutline,
        )
    }

    if (saveTemplateOpen && group != null && onSaveTemplate != null) {
        TemplateNameDialog(
            title = stringResource(R.string.templates_save_title),
            text = stringResource(R.string.templates_save_text),
            initial = group.first.description,
            onConfirm = { name ->
                saveTemplateOpen = false
                onSaveTemplate(name)
            },
            onDismiss = { saveTemplateOpen = false },
        )
    }

    // A file waits for the split it belongs to (single-split transactions upload without asking).
    val pendingUpload = state.attachments.pendingUpload
    if (pendingUpload != null && pendingUpload.journalId == null && group != null && group.isSplit &&
        !state.deleting && !state.deleted
    ) {
        ChooseAttachmentSplitDialog(
            group = group,
            fileName = pendingUpload.name,
            onChoose = attachmentActions.onChooseSplit,
            onDismiss = attachmentActions.onCancelPending,
        )
    }
}

private val HeaderScrollThreshold = 136.dp

/** [TransactionGroup.displayTitle], or "Bez popisu" when it is blank. */
@Composable
private fun titleOf(group: TransactionGroup): String =
    group.displayTitle.ifBlank { stringResource(R.string.tx_detail_no_description) }

@Composable
private fun TransactionDetailBody(
    group: TransactionGroup,
    scrollState: ScrollState,
    bottomPadding: Dp,
    navigation: DetailNavigation,
    attachments: AttachmentsUiState,
    attachmentActions: AttachmentActions,
    attachmentsEnabled: Boolean,
    links: LinksUiState,
    linkActions: LinkActions,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DetailHeader(group = group)
            group.splits.forEachIndexed { index, split ->
                SplitCard(
                    split = split,
                    index = index,
                    count = group.splits.size,
                    navigation = navigation,
                )
            }
            AttachmentsSection(
                group = group,
                state = attachments,
                actions = attachmentActions,
                enabled = attachmentsEnabled,
            )
            LinksSection(
                group = group,
                state = links,
                actions = linkActions,
                enabled = attachmentsEnabled,
            )
            SelectionContainer(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.tx_detail_id, group.id),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        }
    }
}

// ---- Header ----

@Composable
private fun DetailHeader(group: TransactionGroup) {
    val totals = remember(group) { totalsByCurrency(group) }
    val localDate = group.date.toLocalDate()
    val dateLong = formatDateLongWithWeekday(localDate)
    val time = formatTime(group.date)
    val dateText = if (time != null) stringResource(R.string.tx_detail_date_time, dateLong, time) else dateLong

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 12.dp)
            .animateContentSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The icon, the amount's colour and its sign already say the type, so there is no type pill; the icon names
        // the type for screen readers.
        TransactionTypeIcon(
            type = group.type,
            size = 72.dp,
            // The list row's icon grows into this one (shared element).
            modifier = Modifier.sharedElementOrSelf(transactionIconKey(group.id)),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = titleOf(group),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        totals.forEachIndexed { index, money ->
            MoneyText(
                money = money,
                type = group.type,
                style = if (index == 0) MaterialTheme.typography.amountHero else MaterialTheme.typography.amountMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = dateText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (group.isSplit) {
            val count = group.splits.size
            Spacer(Modifier.height(16.dp))
            Pill(
                icon = Icons.AutoMirrored.Rounded.CallSplit,
                text = stringResource(R.string.common_split_transaction) + " · " +
                    pluralStringResource(R.plurals.common_splits_count, count, count),
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        } else if (group.first.reconciled) {
            Spacer(Modifier.height(16.dp))
            ReconciledPill()
        }
    }
}

/** Sum of the splits per currency, the first split's currency first (amounts positive, as the API returns them). */
private fun totalsByCurrency(group: TransactionGroup): List<Money> {
    val sums = LinkedHashMap<String, Money>()
    for (split in group.splits) {
        val previous = sums[split.currency.code]?.amount ?: BigDecimal.ZERO
        sums[split.currency.code] = Money(previous.add(split.amount.abs()), split.currency)
    }
    return sums.values.toList()
}

// ---- Split cards ----

@Composable
private fun SplitCard(
    split: TransactionSplit,
    index: Int,
    count: Int,
    navigation: DetailNavigation,
) {
    val isSplit = count > 1
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            if (isSplit) {
                SplitCardHeader(split = split, index = index, count = count)
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
            AccountRow(
                label = stringResource(sourceLabelRes(split.type)),
                name = split.sourceName,
                id = split.sourceId,
                typeName = split.sourceType,
                onOpenAccount = navigation.onOpenAccount,
            )
            AccountRow(
                label = stringResource(destinationLabelRes(split.type)),
                name = split.destinationName,
                id = split.destinationId,
                typeName = split.destinationType,
                onOpenAccount = navigation.onOpenAccount,
            )
            split.categoryName?.takeIf { it.isNotBlank() }?.let { category ->
                DetailRow(
                    icon = Icons.Rounded.Category,
                    label = stringResource(R.string.common_category),
                    onClick = split.categoryId?.let { id -> { navigation.onOpenCategory(id) } },
                    onClickLabel = stringResource(R.string.tx_detail_open_category),
                ) {
                    Text(category)
                }
            }
            split.budgetName?.takeIf { it.isNotBlank() }?.let { budget ->
                DetailRow(
                    icon = Icons.Rounded.DonutLarge,
                    label = stringResource(R.string.common_budget),
                    onClick = split.budgetId?.let { id -> { navigation.onOpenBudget(id) } },
                    onClickLabel = stringResource(R.string.tx_detail_open_budget),
                ) {
                    Text(budget)
                }
            }
            split.subscriptionName?.takeIf { it.isNotBlank() }?.let { subscription ->
                DetailRow(icon = Icons.Rounded.EventRepeat, label = stringResource(R.string.tx_detail_subscription)) {
                    Text(subscription)
                }
            }
            val foreignAmount = split.foreignAmount
            val foreignCurrency = split.foreignCurrency
            if (foreignAmount != null && foreignCurrency != null && foreignAmount.signum() != 0) {
                DetailRow(
                    icon = Icons.Rounded.CurrencyExchange,
                    label = stringResource(R.string.common_foreign_amount),
                ) {
                    MoneyText(
                        amount = foreignAmount,
                        currency = foreignCurrency,
                        type = split.type,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            val tags = split.tags.filter { it.isNotBlank() }
            if (tags.isNotEmpty()) {
                DetailRow(
                    icon = Icons.Rounded.Sell,
                    label = stringResource(R.string.common_tags),
                    alignTop = true,
                ) {
                    FlowRow(
                        modifier = Modifier.padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        tags.forEach { tag ->
                            Pill(
                                icon = null,
                                text = tag,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            split.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                DetailRow(
                    icon = Icons.AutoMirrored.Rounded.Notes,
                    label = stringResource(R.string.common_notes),
                    alignTop = true,
                ) {
                    SelectionContainer {
                        Text(notes.trim())
                    }
                }
            }
        }
    }
}

@Composable
private fun SplitCardHeader(split: TransactionSplit, index: Int, count: Int) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.tx_detail_split_part, index + 1, count),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = split.description.ifBlank { stringResource(R.string.tx_detail_no_description) },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            MoneyText(
                amount = split.amount,
                currency = split.currency,
                type = split.type,
                style = MaterialTheme.typography.amountListItem,
            )
        }
        if (split.reconciled) {
            Spacer(Modifier.height(8.dp))
            ReconciledPill()
        }
    }
}

/**
 * Label of the source account row: a deposit comes "Od koho" (the revenue account that paid), everything else
 * leaves "Z účtu".
 */
@StringRes
private fun sourceLabelRes(type: TransactionType): Int = when (type) {
    TransactionType.DEPOSIT -> R.string.tx_detail_from_payer
    else -> R.string.tx_detail_from
}

/**
 * Label of the destination account row: a withdrawal goes "Komu" (the expense account that was paid), everything
 * else lands "Na účet".
 */
@StringRes
private fun destinationLabelRes(type: TransactionType): Int = when (type) {
    TransactionType.WITHDRAWAL -> R.string.tx_detail_to_payee
    else -> R.string.tx_detail_to
}

/** Kind of an account from the split's `source_type` / `destination_type` ("Asset account", "Mortgage", ...). */
private data class AccountKind(val type: AccountType, val liabilityType: String? = null)

private fun accountKind(typeName: String?): AccountKind = when (typeName?.trim()?.lowercase()) {
    "asset account", "default account" -> AccountKind(AccountType.ASSET)
    "loan" -> AccountKind(AccountType.LIABILITY, "loan")
    "debt" -> AccountKind(AccountType.LIABILITY, "debt")
    "mortgage" -> AccountKind(AccountType.LIABILITY, "mortgage")
    "credit card" -> AccountKind(AccountType.LIABILITY)
    "expense account", "beneficiary account" -> AccountKind(AccountType.EXPENSE)
    "revenue account" -> AccountKind(AccountType.REVENUE)
    "cash account" -> AccountKind(AccountType.CASH)
    "initial balance account" -> AccountKind(AccountType.INITIAL_BALANCE)
    "reconciliation account" -> AccountKind(AccountType.RECONCILIATION)
    else -> AccountKind(AccountType.OTHER)
}

private val OPENABLE_ACCOUNT_TYPES =
    setOf(AccountType.ASSET, AccountType.LIABILITY, AccountType.EXPENSE, AccountType.REVENUE)

@Composable
private fun AccountRow(
    label: String,
    name: String?,
    id: String?,
    typeName: String?,
    onOpenAccount: (String) -> Unit,
) {
    val kind = accountKind(typeName)
    val displayName = when {
        kind.type == AccountType.CASH -> accountTypeLabel(AccountType.CASH)
        name.isNullOrBlank() -> stringResource(R.string.common_unknown)
        else -> name
    }
    // Asset, liability, expense and revenue accounts have a detail screen (an expense account's lists the payee's
    // transactions); the cash, initial balance and reconciliation accounts are Firefly III internals.
    val openableId = id?.takeIf { kind.type in OPENABLE_ACCOUNT_TYPES }
    val isLiability = kind.type == AccountType.LIABILITY
    DetailRow(
        icon = accountIcon(kind.type, liabilityType = kind.liabilityType),
        label = label,
        onClick = openableId?.let { accountId -> { onOpenAccount(accountId) } },
        onClickLabel = stringResource(R.string.tx_detail_open_account),
        iconContainerColor = if (isLiability) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        iconContentColor = if (isLiability) {
            MaterialTheme.colorScheme.onTertiaryContainer
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        },
    ) {
        Text(text = displayName, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A row of a split card: a tonal round icon, a small label and a value. Clickable (with a chevron) when [onClick] is
 * set; otherwise its texts are read together by screen readers.
 */
@Composable
private fun DetailRow(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    alignTop: Boolean = false,
    iconContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    iconContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    value: @Composable () -> Unit,
) {
    val interaction = if (onClick != null) {
        Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
    } else {
        Modifier.semantics(mergeDescendants = true) {}
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(interaction)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = if (alignTop) Alignment.Top else Alignment.CenterVertically,
    ) {
        CircleIcon(
            icon = icon,
            contentDescription = null,
            size = 40.dp,
            containerColor = iconContainerColor,
            contentColor = iconContentColor,
        )
        Spacer(Modifier.width(16.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .then(if (alignTop) Modifier.padding(top = 2.dp) else Modifier),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
                value()
            }
        }
        if (onClick != null) {
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
    }
}

/** A small, non-interactive tonal label (type, split count, tag, reconciled). */
@Composable
private fun Pill(
    icon: ImageVector?,
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .padding(start = if (icon != null) 10.dp else 14.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReconciledPill() {
    val finance = MaterialTheme.financeColors
    Pill(
        icon = Icons.Rounded.Verified,
        text = stringResource(R.string.common_reconciled),
        containerColor = finance.incomeContainer,
        contentColor = finance.onIncomeContainer,
    )
}

/** Shimmering placeholder in the shape of the header and one split card. */
@Composable
private fun DetailSkeleton(modifier: Modifier = Modifier) {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .clearAndSetSemantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SkeletonBlock(modifier = Modifier.size(72.dp), shape = CircleShape, progress = progress)
        Spacer(Modifier.height(20.dp))
        SkeletonBlock(modifier = Modifier.fillMaxWidth(0.5f).height(22.dp), progress = progress)
        Spacer(Modifier.height(14.dp))
        SkeletonBlock(modifier = Modifier.fillMaxWidth(0.6f).height(40.dp), progress = progress)
        Spacer(Modifier.height(14.dp))
        SkeletonBlock(modifier = Modifier.fillMaxWidth(0.4f).height(16.dp), progress = progress)
        Spacer(Modifier.height(32.dp))
        SkeletonBlock(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .height(280.dp),
            shape = MaterialTheme.shapes.large,
            progress = progress,
        )
    }
}

// ---- Previews ----

@Composable
private fun DetailPreview(state: TransactionDetailUiState) {
    LampyrisTheme(dynamicColor = false) {
        TransactionDetailContent(
            state = state,
            onBack = {},
            onEdit = {},
            onDuplicate = {},
            onDelete = {},
            onRetry = {},
            navigation = DetailNavigation(),
            onMessageShown = {},
        )
    }
}

@Preview(name = "Split transaction", showBackground = true, heightDp = 1400)
@Preview(name = "Split transaction dark", showBackground = true, heightDp = 1400, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TransactionDetailSplitPreview() {
    DetailPreview(TransactionDetailUiState(content = LoadState.Success(previewSplitGroup())))
}

@Preview(name = "Split transaction with attachments", showBackground = true, heightDp = 1700)
@Composable
private fun TransactionDetailAttachmentsPreview() {
    val group = previewSplitGroup()
    DetailPreview(
        TransactionDetailUiState(
            content = LoadState.Success(group),
            attachments = AttachmentsUiState(content = LoadState.Success(previewAttachments(group))),
        ),
    )
}

@Preview(name = "Split transaction with links", showBackground = true, heightDp = 1700)
@Composable
private fun TransactionDetailLinksPreview() {
    val group = previewSplitGroup()
    DetailPreview(
        TransactionDetailUiState(
            content = LoadState.Success(group),
            attachments = AttachmentsUiState(content = LoadState.Success(emptyList())),
            links = LinksUiState(content = LoadState.Success(previewLinkRows(group))),
        ),
    )
}

@Preview(name = "Foreign currency", showBackground = true)
@Composable
private fun TransactionDetailSinglePreview() {
    val group = previewGroups().first { it.id == "37" }
    DetailPreview(TransactionDetailUiState(content = LoadState.Success(group)))
}

@Preview(name = "Not found", showBackground = true)
@Composable
private fun TransactionDetailNotFoundPreview() {
    DetailPreview(TransactionDetailUiState(content = LoadState.Error(FireflyException.NotFound())))
}

@Preview(name = "Loading", showBackground = true)
@Composable
private fun TransactionDetailLoadingPreview() {
    DetailPreview(TransactionDetailUiState(content = LoadState.Loading))
}
