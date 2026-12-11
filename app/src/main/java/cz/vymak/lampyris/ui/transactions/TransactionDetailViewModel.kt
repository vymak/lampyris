package cz.vymak.lampyris.ui.transactions

import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.files.FileTooLargeException
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime

data class TransactionDetailUiState(
    val content: LoadState<TransactionGroup> = LoadState.Loading,
    /** The delete request is running. */
    val deleting: Boolean = false,
    /** The transaction was deleted; the screen leaves. */
    val deleted: Boolean = false,
    /** One-shot error for a snackbar (delete failed, background reload failed). */
    val message: Throwable? = null,
    /** The "Přílohy" card. */
    val attachments: AttachmentsUiState = AttachmentsUiState(),
    /** The "Propojení" card. */
    val links: LinksUiState = LinksUiState(),
)

/** One-shot effects of the attachments card, handled by [TransactionDetailScreen] while it is started. */
sealed interface TransactionDetailEvent {
    /** Open the downloaded [file] in another app; [mime] is the server's type (null when unknown). */
    data class OpenFile(val file: File, val mime: String?) : TransactionDetailEvent

    /** A snackbar text; [arg] fills `%1$s`. */
    data class Message(@param:StringRes val res: Int, val arg: String? = null) : TransactionDetailEvent

    /** A snackbar with [cz.vymak.lampyris.ui.components.errorMessage] of [error]. */
    data class Failure(val error: Throwable) : TransactionDetailEvent
}

/**
 * Loads one transaction group (all splits) and deletes it; lists, opens, uploads and deletes its attachments; lists,
 * creates (through [LinkEditor]) and deletes its transaction links. Reloads all of them when
 * [FireflyRepository.changes] emits (attachment and link writes are merged into it).
 */
class TransactionDetailViewModel(
    private val repository: FireflyRepository,
    private val transactionId: String,
    private val attachmentRepository: AttachmentRepository,
    private val files: AttachmentFileStore,
    private val extras: ExtrasRepository,
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(TransactionDetailUiState())
    val state: StateFlow<TransactionDetailUiState> = _state.asStateFlow()

    private val _events = Channel<TransactionDetailEvent>(Channel.BUFFERED)
    val events: Flow<TransactionDetailEvent> = _events.receiveAsFlow()

    /** The open "Propojit s jinou transakcí" editor; null when closed. */
    private val _linkEditor = MutableStateFlow<LinkEditor?>(null)
    val linkEditor: StateFlow<LinkEditor?> = _linkEditor.asStateFlow()

    private var loadJob: Job? = null
    private var attachmentsJob: Job? = null
    private var linksJob: Job? = null

    /** Link types are global and change only by the site owner: loaded once per screen (again for an unknown id). */
    private var linkTypesCache: List<LinkType>? = null

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        load(showLoading = true)
        loadAttachments(showLoading = true)
        changeGate = ChangeGate(viewModelScope, repository.changes) {
            // Our own delete also emits a change; the screen is about to close then.
            val current = _state.value
            if (!current.deleting && !current.deleted) {
                load(showLoading = false)
                loadAttachments(showLoading = false)
            }
        }
    }

    fun retry() {
        load(showLoading = true)
        loadAttachments(showLoading = true)
    }

    fun onMessageShown() {
        _state.update { it.copy(message = null) }
    }

    fun delete() {
        val current = _state.value
        if (current.deleting || current.deleted || current.attachments.uploading != null) return
        loadJob?.cancel()
        attachmentsJob?.cancel()
        linksJob?.cancel()
        _state.update { it.copy(deleting = true) }
        viewModelScope.launch {
            try {
                repository.deleteTransaction(transactionId)
                _state.update { it.copy(deleting = false, deleted = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.NotFound) {
                // Already gone (deleted elsewhere): the result is the same.
                _state.update { it.copy(deleting = false, deleted = true) }
            } catch (e: Exception) {
                _state.update { it.copy(deleting = false, message = e) }
                // The list requests were cancelled for the delete; finish them now that the transaction stays.
                if (_state.value.attachments.content !is LoadState.Success) loadAttachments(showLoading = true)
                val group = currentGroup
                if (group != null && _state.value.links.content !is LoadState.Success) loadLinks(group, showLoading = true)
            }
        }
    }

    /**
     * [showLoading] replaces the content with a progress indicator; a background reload keeps the shown transaction
     * and only reports a failure in a snackbar (except "not found": the transaction was deleted elsewhere).
     */
    private fun load(showLoading: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val hasData = _state.value.content is LoadState.Success
            if (showLoading || !hasData) _state.update { it.copy(content = LoadState.Loading) }
            try {
                val group = repository.transaction(transactionId)
                _state.update { it.copy(content = LoadState.Success(group)) }
                resolvePendingUpload()
                // Links belong to the splits (journal ids), so they follow every load of the group.
                loadLinks(group, showLoading = showLoading)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    if (!showLoading && hasData && e !is FireflyException.NotFound) {
                        it.copy(message = e)
                    } else {
                        it.copy(content = LoadState.Error(e))
                    }
                }
            }
        }
    }

    // ---- Attachments ----

    private val currentGroup: TransactionGroup? get() = _state.value.content.dataOrNull

    private val currentAttachments: List<Attachment> get() = _state.value.attachments.content.dataOrNull.orEmpty()

    private inline fun updateAttachments(crossinline transform: (AttachmentsUiState) -> AttachmentsUiState) {
        _state.update { it.copy(attachments = transform(it.attachments)) }
    }

    fun retryAttachments() = loadAttachments(showLoading = true)

    /**
     * A background reload ([showLoading] false) keeps the shown list on failure; the transaction reload next to it
     * already reports connection problems.
     */
    private fun loadAttachments(showLoading: Boolean) {
        attachmentsJob?.cancel()
        attachmentsJob = viewModelScope.launch {
            val hasData = _state.value.attachments.content is LoadState.Success
            if (showLoading || !hasData) updateAttachments { it.copy(content = LoadState.Loading) }
            try {
                val list = attachmentRepository.transactionAttachments(transactionId)
                updateAttachments { it.copy(content = LoadState.Success(list)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (showLoading || !hasData) updateAttachments { it.copy(content = LoadState.Error(e)) }
            }
        }
    }

    /**
     * Opens an attachment: reuses its cached download when complete, else downloads it into
     * `cache/attachments/<id>-<safe name>` first, then asks the screen to open it in a viewer.
     */
    fun openAttachment(attachment: Attachment) {
        val current = _state.value.attachments
        if (attachment.id in current.openingIds || attachment.id in current.deletingIds) return
        updateAttachments { it.copy(openingIds = it.openingIds + attachment.id) }
        viewModelScope.launch {
            try {
                val target = files.cacheFileFor(attachment.id, attachment.filename)
                val cached = withContext(Dispatchers.IO) {
                    target.isFile && target.length() > 0L && (attachment.size <= 0L || target.length() == attachment.size)
                }
                if (!cached) {
                    withContext(Dispatchers.IO) { target.parentFile?.mkdirs() }
                    // The repositories write through a temporary file; a short file would fail the size check above.
                    attachmentRepository.download(attachment.id, target)
                }
                _events.send(TransactionDetailEvent.OpenFile(target, attachment.mime?.trim()?.takeIf { it.isNotEmpty() }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(TransactionDetailEvent.Failure(e))
            } finally {
                updateAttachments { it.copy(openingIds = it.openingIds - attachment.id) }
            }
        }
    }

    /** Deletes an attachment on the server (after the user confirmed) and its cached download. */
    fun deleteAttachment(attachmentId: String) {
        if (attachmentId in _state.value.attachments.deletingIds) return
        val fileName = currentAttachments.firstOrNull { it.id == attachmentId }?.filename
        updateAttachments { it.copy(deletingIds = it.deletingIds + attachmentId) }
        viewModelScope.launch {
            try {
                try {
                    attachmentRepository.delete(attachmentId)
                } catch (e: FireflyException.NotFound) {
                    // Already gone (deleted elsewhere): the result is the same.
                }
                updateAttachments { state ->
                    val content = state.content
                    state.copy(
                        content = if (content is LoadState.Success) {
                            LoadState.Success(content.data.filterNot { it.id == attachmentId })
                        } else {
                            content
                        },
                    )
                }
                if (fileName != null) {
                    withContext(NonCancellable + Dispatchers.IO) { files.cacheFileFor(attachmentId, fileName).delete() }
                }
                _events.send(TransactionDetailEvent.Message(R.string.tx_attachment_deleted))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(TransactionDetailEvent.Failure(e))
            } finally {
                updateAttachments { it.copy(deletingIds = it.deletingIds - attachmentId) }
            }
        }
    }

    /**
     * Result of the camera ([saved] = the camera app reported success). An empty or cancelled photo is deleted;
     * otherwise it is downscaled like in the editor (no EXIF location, at most 2560 px, so a 200 MP photo stays far
     * below the upload limit), the original is deleted and the copy goes to [offerUpload].
     */
    fun onPhotoTaken(file: File, saved: Boolean) {
        viewModelScope.launch {
            val usable = withContext(Dispatchers.IO) {
                (saved && file.isFile && file.length() > 0L).also { ok -> if (!ok) file.delete() }
            }
            if (!usable) return@launch
            updateAttachments { it.copy(preparing = true) }
            try {
                val jpeg = files.downscaledPhoto(file)
                offerUpload(PendingAttachment(file = jpeg, name = cameraFileName(now())))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _events.send(TransactionDetailEvent.Message(R.string.tx_attachment_read_failed))
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { file.delete() }
                updateAttachments { it.copy(preparing = false) }
            }
        }
    }

    /** A document picked in the system picker: copied into the cache right away (the read grant does not last). */
    fun onDocumentPicked(uri: Uri) {
        updateAttachments { it.copy(preparing = true) }
        viewModelScope.launch {
            try {
                val cached = files.importDocument(uri)
                offerUpload(PendingAttachment(file = cached.file, name = uploadFileName(cached.displayName)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(
                    if (e is FileTooLargeException) {
                        TransactionDetailEvent.Message(R.string.tx_attachment_too_large, formatFileSize(e.maxBytes))
                    } else {
                        // Unreadable: a cloud-only document, a revoked grant, a crashed provider.
                        TransactionDetailEvent.Message(R.string.tx_attachment_read_failed)
                    },
                )
            } finally {
                updateAttachments { it.copy(preparing = false) }
            }
        }
    }

    /** The camera or the picker could not be started (no app); [res] is the snackbar text. */
    fun onLaunchFailed(@StringRes res: Int) {
        _events.trySend(TransactionDetailEvent.Message(res))
    }

    /**
     * Uploads [pending] to the only split, or keeps it as [AttachmentsUiState.pendingUpload] until the user chooses a
     * split (split transaction) or the transaction has loaded.
     */
    private fun offerUpload(pending: PendingAttachment) {
        val replaced = _state.value.attachments.pendingUpload
        if (replaced != null && replaced.file != pending.file) deleteLocal(replaced.file)
        updateAttachments { it.copy(pendingUpload = pending) }
        resolvePendingUpload()
    }

    /** Starts the waiting upload once its split is clear (single split) and no other upload runs. */
    private fun resolvePendingUpload() {
        val pending = _state.value.attachments.pendingUpload ?: return
        val group = currentGroup ?: return
        if (!group.isSplit) upload(pending.copy(journalId = group.first.journalId))
    }

    /** The split chosen in the dialog for the waiting file. */
    fun chooseUploadSplit(journalId: String) {
        val pending = _state.value.attachments.pendingUpload ?: return
        upload(pending.copy(journalId = journalId))
    }

    /** The split dialog was cancelled: the waiting file is dropped. */
    fun cancelPendingUpload() {
        val pending = _state.value.attachments.pendingUpload ?: return
        updateAttachments { it.copy(pendingUpload = null) }
        deleteLocal(pending.file)
    }

    fun retryFailedUpload() {
        val failed = _state.value.attachments.failedUpload ?: return
        if (failed.journalId != null && currentGroup?.splits?.any { it.journalId == failed.journalId } == true) {
            upload(failed)
        } else {
            // The split is gone (transaction edited meanwhile): ask again.
            updateAttachments { it.copy(failedUpload = null) }
            offerUpload(failed.copy(journalId = null))
        }
    }

    fun discardFailedUpload() {
        val failed = _state.value.attachments.failedUpload ?: return
        updateAttachments { it.copy(failedUpload = null) }
        deleteLocal(failed.file)
    }

    private fun upload(pending: PendingAttachment) {
        val journalId = pending.journalId ?: return
        if (_state.value.attachments.uploading != null) {
            // One upload at a time; this one starts when the running one has finished.
            updateAttachments { it.copy(pendingUpload = pending) }
            return
        }
        val failed = _state.value.attachments.failedUpload
        if (failed != null && failed.file != pending.file) deleteLocal(failed.file)
        updateAttachments { it.copy(pendingUpload = null, failedUpload = null, uploading = pending) }
        viewModelScope.launch {
            try {
                val attachment = attachmentRepository.upload(journalId, pending.file, pending.name)
                // The uploaded bytes become the cached download of the new attachment (opening it needs no download).
                withContext(NonCancellable + Dispatchers.IO) {
                    val target = files.cacheFileFor(attachment.id, attachment.filename)
                    target.parentFile?.mkdirs()
                    if (target != pending.file) {
                        target.delete()
                        if (!pending.file.renameTo(target)) pending.file.delete()
                    }
                }
                updateAttachments { it.copy(uploading = null) }
                _events.send(TransactionDetailEvent.Message(R.string.tx_attachment_uploaded))
                loadAttachments(showLoading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateAttachments { it.copy(uploading = null, failedUpload = pending) }
                _events.send(TransactionDetailEvent.Failure(e))
            }
            // A file that arrived during the upload (e.g. a camera result after the app was restored).
            val next = _state.value.attachments.pendingUpload
            if (next?.journalId != null) upload(next) else resolvePendingUpload()
        }
    }

    /** Removes a local file nobody needs any more (a stale one would also go with MediaFiles.cleanCache). */
    private fun deleteLocal(file: File) {
        viewModelScope.launch(Dispatchers.IO) { file.delete() }
    }

    // ---- Links ----

    private val currentLinks: List<LinkRow> get() = _state.value.links.content.dataOrNull.orEmpty()

    private inline fun updateLinks(crossinline transform: (LinksUiState) -> LinksUiState) {
        _state.update { it.copy(links = transform(it.links)) }
    }

    fun retryLinks() {
        val group = currentGroup
        if (group != null) loadLinks(group, showLoading = true) else retry()
    }

    /**
     * Loads the links of every split of [group] and the other transaction of each. A background reload
     * ([showLoading] false) keeps the shown links on failure; the transaction reload already reports connection
     * problems. An open link editor gets the fresh links (to refuse a second link between the same splits).
     */
    private fun loadLinks(group: TransactionGroup, showLoading: Boolean) {
        linksJob?.cancel()
        linksJob = viewModelScope.launch {
            val hasData = _state.value.links.content is LoadState.Success
            if (showLoading || !hasData) updateLinks { it.copy(content = LoadState.Loading) }
            try {
                val links = fetchLinksOfGroup(extras, group)
                val rows = resolveLinkRows(extras, group, links, linkTypesFor(links))
                updateLinks { it.copy(content = LoadState.Success(rows)) }
                _linkEditor.value?.onDetailChanged(group, rows.map { it.link })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (showLoading || !hasData) updateLinks { it.copy(content = LoadState.Error(e)) }
            }
        }
    }

    /** All link types, from the cache unless missing. */
    private suspend fun linkTypes(): List<LinkType> =
        linkTypesCache ?: extras.linkTypes().also { linkTypesCache = it }

    /**
     * Link types for showing [links]: the cache, reloaded when a link has a type the cache does not know (made by the
     * site owner meanwhile). A failure only costs the Czech phrases: such links read "je propojena s".
     */
    private suspend fun linkTypesFor(links: List<TransactionLink>): List<LinkType> {
        val cached = linkTypesCache
        if (links.isEmpty()) return cached.orEmpty()
        if (cached != null && links.all { link -> cached.any { it.id == link.linkTypeId } }) return cached
        return try {
            extras.linkTypes().also { linkTypesCache = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            cached.orEmpty()
        }
    }

    /** "Propojit s jinou transakcí": opens the editor for the loaded transaction. */
    fun openLinkEditor() {
        val group = currentGroup ?: return
        val current = _state.value
        if (_linkEditor.value != null || current.deleting || current.deleted) return
        _linkEditor.value = LinkEditor(
            parentScope = viewModelScope,
            ownGroup = group,
            existingLinks = currentLinks.map { it.link },
            fetchLinkTypes = ::linkTypes,
            findTransactions = { query ->
                if (query.isBlank()) repository.transactions(page = 1) else repository.searchTransactions(query, page = 1)
            },
            loadTransaction = repository::transaction,
            createLink = extras::createLink,
            onCreated = ::onLinkCreated,
            onWriteOutcomeUnknown = { currentGroup?.let { loadLinks(it, showLoading = false) } },
        )
    }

    /** Closes the editor (Close, back); ignored while the link is being created. */
    fun closeLinkEditor() {
        val editor = _linkEditor.value ?: return
        if (editor.state.value.creating) return
        _linkEditor.value = null
        editor.close()
    }

    /** Shows the new link right away; the change it emits reloads the links from the server afterwards. */
    private fun onLinkCreated(row: LinkRow) {
        _linkEditor.value?.close()
        _linkEditor.value = null
        val group = currentGroup
        updateLinks { links ->
            val content = links.content
            if (content is LoadState.Success && group != null) {
                val ownIndex = group.splits.withIndex().associate { (index, split) -> split.journalId to index }
                val rows = (content.data.filterNot { it.id == row.id } + row).sortedWith(linkRowOrder(ownIndex))
                links.copy(content = LoadState.Success(rows))
            } else {
                links
            }
        }
        if (_state.value.links.content !is LoadState.Success && group != null) loadLinks(group, showLoading = false)
        _events.trySend(TransactionDetailEvent.Message(R.string.tx_link_created))
    }

    /** Removes a link (after the user confirmed it); both transactions stay. */
    fun deleteLink(linkId: String) {
        if (linkId in _state.value.links.deletingIds) return
        updateLinks { it.copy(deletingIds = it.deletingIds + linkId) }
        viewModelScope.launch {
            try {
                try {
                    extras.deleteLink(linkId)
                } catch (e: FireflyException.NotFound) {
                    // Already gone (deleted elsewhere, or with one of the transactions): the result is the same.
                }
                updateLinks { links ->
                    val content = links.content
                    links.copy(
                        content = if (content is LoadState.Success) {
                            LoadState.Success(content.data.filterNot { it.id == linkId })
                        } else {
                            content
                        },
                    )
                }
                _events.send(TransactionDetailEvent.Message(R.string.tx_link_deleted))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(TransactionDetailEvent.Failure(e))
            } finally {
                updateLinks { it.copy(deletingIds = it.deletingIds - linkId) }
            }
        }
    }

    override fun onCleared() {
        // Left without uploading (a waiting, failed or cancelled upload): its cache copy is not needed any more.
        // A few files, unlinked right here because viewModelScope is already cancelled.
        val attachments = _state.value.attachments
        listOfNotNull(attachments.pendingUpload, attachments.failedUpload, attachments.uploading)
            .map { it.file }
            .distinct()
            .forEach { it.delete() }
    }
}
