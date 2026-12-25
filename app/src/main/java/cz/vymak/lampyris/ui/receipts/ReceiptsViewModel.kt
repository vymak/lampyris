package cz.vymak.lampyris.ui.receipts

import android.net.Uri
import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.domain.refusedByRestore
import cz.vymak.lampyris.domain.writeOutcomeUnknown
import cz.vymak.lampyris.files.FileTooLargeException
import cz.vymak.lampyris.files.MediaFiles
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.editor.API_TYPE_EXPENSE
import cz.vymak.lampyris.ui.editor.ScannableKind
import cz.vymak.lampyris.ui.editor.SuggestionItem
import cz.vymak.lampyris.ui.editor.attachmentPhotoName
import cz.vymak.lampyris.ui.editor.attachmentTargetJournal
import cz.vymak.lampyris.ui.editor.isAllowedSharedMime
import cz.vymak.lampyris.ui.editor.matching
import cz.vymak.lampyris.ui.editor.receiptErrorMessage
import cz.vymak.lampyris.ui.shell.SharedInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime

/**
 * State holder of [ReceiptsScreen]: takes photos and PDFs into rows (private cache copies, photos downscaled), lets
 * the AI read them [SCAN_CONCURRENCY] at a time after the receipt consent, compares them with the stored withdrawals
 * and saves the selected rows one by one: the receipt is attached to the matching transaction, or a new one is created
 * with it.
 *
 * A row remembers how far its saving got ([ReceiptRow.created], [ReceiptRow.attempt]), so saving it again never
 * creates a second transaction. The rows are not reloaded on changes (that would lose the user's work), only the
 * stored transactions they are compared with. The batch survives a rotation here and a process death in [savedState]
 * (ReceiptSnapshot.kt); closing the screen deletes its cache files. Used on the main thread only.
 */
internal class ReceiptsViewModel(
    private val repository: FireflyRepository,
    private val attachments: AttachmentRepository,
    private val ai: AiRepository,
    private val files: ReceiptFiles,
    /** The default account of the app settings. */
    private val defaultAccountId: suspend () -> String?,
    savedState: SavedStateHandle? = null,
    private val now: () -> LocalDateTime = LocalDateTime::now,
) : ViewModel() {

    private val _state = MutableStateFlow(ReceiptsUiState())
    val state: StateFlow<ReceiptsUiState> = _state.asStateFlow()

    private val _events = Channel<ReceiptsEvent>(Channel.BUFFERED)
    val events: Flow<ReceiptsEvent> = _events.receiveAsFlow()

    private var keyCounter = 0L
    private var settingsDefault: String? = null
    private var accountsJob: Job? = null

    private var storedJob: Job? = null
    private var storedTarget: List<DateRange>? = null

    private val intake = Mutex()
    private val scanQueue = ArrayDeque<Long>()
    private val scanJobs = HashMap<Long, Job>()
    private var categories: List<String>? = null

    /** Rows of the running save that are not finished yet. */
    private val unfinishedSaves = LinkedHashSet<Long>()

    /** Cache files of this batch; deleted with their row or when the screen closes. */
    private val sessionFiles = LinkedHashSet<File>()
    private var cleared = false

    init {
        val restored = decodeBatch(savedState?.get<Bundle>(SNAPSHOT_PROVIDER)?.getString(SNAPSHOT_KEY), firstKey = 1L)
        if (restored.isNotEmpty()) {
            keyCounter = restored.maxOf { it.key }
            sessionFiles += restored.map { it.file }
            setState { it.copy(rows = restored) }
        }
        savedState?.setSavedStateProvider(SNAPSHOT_PROVIDER) {
            bundleOf(SNAPSHOT_KEY to encodeBatch(_state.value.rows, unfinishedSaves))
        }
        viewModelScope.launch {
            ai.settings
                .catch { emit(AiSettings()) } // Unreadable settings: the rows are filled in by hand.
                .collect { settings -> setState { it.copy(ai = settings) } }
        }
        loadAccounts()
        loadBudgets()
    }

    /** Other writes of the app (an edited or deleted transaction) make the comparison stale. */
    val changeGate = ChangeGate(viewModelScope, repository.changes) {
        // The writes of a running save come here too; it asks for the new list once it is done.
        if (!_state.value.saving) reloadStored()
    }

    // ---- State ----

    /** Applies [transform], computes the matches again and loads the stored transactions they need. */
    private fun setState(transform: (ReceiptsUiState) -> ReceiptsUiState) {
        _state.update { old ->
            val new = transform(old)
            val same = new.rows === old.rows && new.accounts === old.accounts && new.stored === old.stored &&
                new.storedStale == old.storedStale && new.storedFailure === old.storedFailure
            if (same) new else new.derived()
        }
        loadStoredIfNeeded()
    }

    private fun updateRow(key: Long, change: (ReceiptRow) -> ReceiptRow) = setState { state ->
        state.copy(rows = state.rows.map { if (it.key == key) change(it) else it })
    }

    private fun row(key: Long): ReceiptRow? = _state.value.rows.firstOrNull { it.key == key }

    // ---- Accounts and budgets ----

    private fun loadAccounts() {
        accountsJob?.cancel()
        setState { it.copy(accounts = LoadState.Loading) }
        accountsJob = viewModelScope.launch {
            settingsDefault = try {
                defaultAccountId()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            try {
                val accounts = repository.accounts(AccountListType.ASSET).filter { it.active }
                val fallback = defaultAccount(accounts, settingsDefault)
                setState { state ->
                    state.copy(
                        accounts = LoadState.Success(accounts),
                        rows = state.rows.map { it.withAccountFrom(accounts, fallback) },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState { it.copy(accounts = LoadState.Error(e)) }
            }
        }
    }

    /** The user created an account to pay from: the rows without one get it, everything typed stays. */
    fun onAccountCreated() = loadAccounts()

    private fun loadBudgets() {
        viewModelScope.launch {
            try {
                val budgets = repository.autocompleteBudgets("").filter { it.id != null }
                setState { it.copy(budgets = budgets) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The dropdown then offers only "No budget"; it asks again when it is opened.
            }
        }
    }

    fun onBudgetMenuOpen() {
        if (_state.value.budgets.isEmpty()) loadBudgets()
    }

    // ---- Adding receipts ----

    private sealed interface Source {
        class Picked(val uri: Uri) : Source
        class Photo(val file: File) : Source
        class Shared(val input: SharedInput) : Source
    }

    /** Photos or documents from a picker, copied at once (the read grant does not outlive the process). */
    fun onPicked(uris: List<Uri>) = addAll(uris.map { Source.Picked(it) }, note = "", shared = false)

    /** A photo from the camera app ([photo] is its full-size file). */
    fun onPhotoTaken(photo: File) {
        sessionFiles += photo
        addAll(listOf(Source.Photo(photo)), note = "", shared = false)
    }

    /** Receipts shared from another app; [SharedReceipts.note] goes into their notes. */
    fun onShared(shared: SharedReceipts) {
        shared.files.forEach { input -> input.file?.let { sessionFiles += File(it) } }
        addAll(shared.files.map { Source.Shared(it) }, shared.note.orEmpty(), shared = true, rejected = shared.rejected)
    }

    /** Takes [sources] in one after another; the rows appear as they are ready. */
    private fun addAll(
        sources: List<Source>,
        note: String,
        shared: Boolean,
        rejected: List<RejectedFile> = emptyList(),
    ) {
        if (sources.isEmpty() && rejected.isEmpty()) return
        setState { it.copy(adding = it.adding + sources.size) }
        viewModelScope.launch {
            val refused = rejected.toMutableList()
            val waiting = ArrayList<Long>()
            var added = 0
            intake.withLock {
                // Nothing goes to Google just because another app shared it, unless the user left that on (Settings).
                val settings = _state.first { it.ai != null }.ai
                val read = settings?.isReady == true && (!shared || settings.autoExtractShared)
                for (source in sources) {
                    when (val result = take(source, note)) {
                        is Taken.Row -> {
                            added++
                            when {
                                !read -> Unit
                                _state.value.ai?.consentGiven == true -> startScan(listOf(result.key))
                                // Asked once for the whole batch.
                                else -> waiting += result.key
                            }
                        }
                        is Taken.Refused -> refused += result.file
                    }
                    setState { it.copy(adding = (it.adding - 1).coerceAtLeast(0)) }
                }
            }
            if (refused.isNotEmpty()) {
                _events.send(ReceiptsEvent.Rejected(refused))
            } else if (shared) {
                _events.send(ReceiptsEvent.AddedFromShare(added))
            }
            // The user may have filled some in while the others were still being copied.
            requestScan(waiting.filterNot { row(it)?.edited == true })
        }
    }

    private sealed interface Taken {
        class Row(val key: Long) : Taken
        class Refused(val file: RejectedFile) : Taken
    }

    private class Candidate(val file: File, val name: String, val mime: String?)

    private suspend fun take(source: Source, note: String): Taken {
        if (_state.value.rows.size >= MAX_RECEIPTS) {
            // Over the limit: not even copied.
            val name = when (source) {
                is Source.Picked -> files.displayName(source.uri)
                is Source.Photo -> source.file.name.also { discard(source.file) }
                is Source.Shared -> source.input.name.orEmpty().also { source.input.file?.let { discard(File(it)) } }
            }
            return Taken.Refused(RejectedFile(name.orEmpty(), RejectReason.LIMIT))
        }
        val candidate = try {
            when (source) {
                is Source.Picked -> files.copyToCache(source.uri).let { Candidate(it.file, it.displayName, it.mime) }
                is Source.Photo -> Candidate(source.file, attachmentPhotoName(now()), JPEG_MIME)
                is Source.Shared -> File(source.input.file.orEmpty()).let { Candidate(it, source.input.name ?: it.name, source.input.mime) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Also a provider that refuses with a SecurityException.
            val name = (source as? Source.Picked)?.let { files.displayName(it.uri) }.orEmpty()
            return Taken.Refused(RejectedFile(name, if (e is FileTooLargeException) RejectReason.SIZE else RejectReason.UNREADABLE))
        }
        val original = candidate.file
        sessionFiles += original
        fun refuse(reason: RejectReason): Taken {
            discard(original)
            return Taken.Refused(RejectedFile(candidate.name, reason))
        }
        val digest = try {
            files.digest(original)
        } catch (_: IOException) {
            return refuse(RejectReason.UNREADABLE)
        }
        val rows = _state.value.rows
        val reason = rejectReason(candidate.mime, original.length(), digest, rows.mapTo(HashSet()) { it.digest }, rows.size)
        if (reason != null) return refuse(reason)
        val kind = receiptKind(candidate.mime) ?: return refuse(RejectReason.TYPE)
        val jpeg = if (kind == ScannableKind.PDF) {
            null
        } else {
            try {
                files.downscaledJpeg(original)
            } catch (_: IOException) {
                // Attached as it is when the server takes the type; a HEIC this phone cannot decode has no use.
                if (!isAllowedSharedMime(candidate.mime, MediaFiles.ATTACHMENT_MIME_TYPES)) return refuse(RejectReason.UNREADABLE)
                null
            }
        }
        if (jpeg != null) {
            sessionFiles += jpeg
            discard(original)
        }
        val key = ++keyCounter
        setState { state ->
            val row = ReceiptRow(
                key = key,
                file = jpeg ?: original,
                name = candidate.name,
                kind = kind,
                mime = if (jpeg != null) JPEG_MIME else candidate.mime,
                digest = digest,
                downscaled = jpeg != null,
                date = now().toLocalDate(),
                notes = note.trim(),
            )
            val accounts = state.accountList
            state.copy(rows = state.rows + row.withAccountFrom(accounts, defaultAccount(accounts, settingsDefault)), summary = null)
        }
        return Taken.Row(key)
    }

    fun removeRow(key: Long) {
        if (_state.value.saving) return
        val row = row(key) ?: return
        scanQueue -= key
        setState { state -> state.copy(rows = state.rows.filterNot { it.key == key }) }
        scanJobs[key]?.cancel()
        discard(row.file)
    }

    fun removeSaved() {
        if (_state.value.saving) return
        _state.value.rows.filter { it.saved != null }.forEach { discard(it.file) }
        setState { state -> state.copy(rows = state.rows.filter { it.saved == null }, summary = null) }
    }

    // ---- Reading with the AI ----

    /** Reads every row the AI has not read yet. */
    fun onReadAll() = requestScan(_state.value.unreadRows.map { it.key })

    fun onRead(key: Long) = requestScan(listOf(key))

    /** Reads [keys]: right away with the receipt consent, else after the consent dialog. */
    private fun requestScan(keys: List<Long>) {
        val state = _state.value
        if (keys.isEmpty() || !state.aiReady) return
        if (state.ai?.consentGiven == true) {
            startScan(keys)
        } else {
            setState { it.copy(consentFor = (it.consentFor.orEmpty() + keys).distinct()) }
        }
    }

    fun onConsentAgreed() {
        val keys = _state.value.consentFor.orEmpty()
        // Shown at once: the settings flow follows when DataStore has written it.
        setState { it.copy(consentFor = null, ai = it.ai?.copy(consentGiven = true)) }
        viewModelScope.launch {
            try {
                ai.setConsent(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not stored: the dialog is shown again next time.
            }
        }
        startScan(keys)
    }

    fun onConsentDismissed() = setState { it.copy(consentFor = null) }

    /** Queued rows go back to waiting; the ones at the AI finish. */
    fun onStopReading() {
        val stopped = scanQueue.toSet()
        scanQueue.clear()
        setState { state ->
            state.copy(
                rows = state.rows.map {
                    if (it.key in stopped && it.scan == ScanState.QUEUED) it.copy(scan = ScanState.IDLE) else it
                },
            )
        }
    }

    private fun startScan(keys: List<Long>) {
        val wanted = _state.value.readableRows.map { it.key }.filter { it in keys }
        if (wanted.isEmpty()) return
        setState { state ->
            state.copy(
                rows = state.rows.map { if (it.key in wanted) it.copy(scan = ScanState.QUEUED, scanError = null) else it },
            )
        }
        scanQueue += wanted
        pumpScans()
    }

    private fun pumpScans() {
        while (!cleared && scanJobs.size < SCAN_CONCURRENCY) {
            val key = scanQueue.removeFirstOrNull() ?: return
            if (row(key)?.scan != ScanState.QUEUED) continue
            updateRow(key) { it.copy(scan = ScanState.READING) }
            val job = viewModelScope.launch { scan(key) }
            scanJobs[key] = job
            // Called on the main thread: the job runs and is cancelled there (at once when it has already ended).
            job.invokeOnCompletion {
                scanJobs -= key
                pumpScans()
            }
        }
    }

    private suspend fun scan(key: Long) {
        try {
            // The currency of the account decides between the amount and the foreign amount.
            _state.first { it.accounts !is LoadState.Loading }
            val row = row(key) ?: return
            // A photo that could not be decoded is not a JPEG the AI could read.
            if (row.kind == ScannableKind.IMAGE && !row.downscaled) throw IOException("Not a decodable image")
            val result = ai.scanReceipt(
                document = files.readBytes(row.file),
                categories = categoryNames(),
                preferredCurrency = row.currency?.code,
                mimeType = if (row.kind == ScannableKind.PDF) AiRepository.RECEIPT_PDF else AiRepository.RECEIPT_JPEG,
            )
            val match = expenseAccount(result.merchant)
            updateRow(key) { if (it.scan == ScanState.READING) it.withScan(result, match) else it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateRow(key) { it.copy(scan = ScanState.ERROR, scanError = receiptErrorMessage(e)) }
        }
    }

    /** Names of the user's categories (kept for the batch; empty when they cannot be loaded). */
    private suspend fun categoryNames(): List<String> = categories ?: try {
        repository.autocompleteCategories("")
            .map { it.name.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .also { categories = it }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    /** The existing expense account named [merchant] (exactly, else ignoring case), or null. */
    private suspend fun expenseAccount(merchant: String?): AccountSuggestion? {
        val name = merchant?.trim()?.ifEmpty { null } ?: return null
        return try {
            repository.autocompleteAccounts(name, listOf(API_TYPE_EXPENSE)).matching(name) { it.name.trim() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    // ---- Comparing with the stored transactions ----

    private fun reloadStored() {
        storedJob?.cancel()
        storedTarget = null
        setState { it.copy(storedStale = true, storedFailure = null) }
    }

    /** "Try again" after the accounts or the stored transactions could not be loaded. */
    fun onRetryCheck() {
        if (_state.value.accounts is LoadState.Error) loadAccounts()
        reloadStored()
    }

    private fun loadStoredIfNeeded() {
        val state = _state.value
        if (state.saving || state.check != StoredCheck.Loading || state.accounts !is LoadState.Success) return
        val needed = neededRanges(state.rows)
        if (needed == storedTarget) return
        storedJob?.cancel()
        storedTarget = needed
        storedJob = viewModelScope.launch {
            delay(STORED_DELAY_MS) // dates change quickly while the AI reads or the user edits
            val result = try {
                Result.success(needed.fold(emptyList<TransactionGroup>()) { all, range -> all.mergePage(withdrawals(range)) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            storedTarget = null
            setState { current ->
                result.fold(
                    onSuccess = { current.copy(stored = StoredTransactions(needed, it), storedStale = false, storedFailure = null) },
                    onFailure = { current.copy(storedFailure = needed to it) },
                )
            }
        }
    }

    /** All withdrawals of [range]: with a page missing, a stored payment could be created again. */
    private suspend fun withdrawals(range: DateRange): List<TransactionGroup> {
        var groups = emptyList<TransactionGroup>()
        var page = 1
        while (true) {
            val result = repository.transactions(page, TransactionListType.WITHDRAWAL, range.from, range.to)
            groups = groups.mergePage(result.items)
            if (result.items.isEmpty() || !result.hasMore) return groups
            page++
        }
    }

    // ---- The user's choices ----

    /** Ticking a row with an uncertain match also agrees to it. */
    fun setSelected(key: Long, selected: Boolean) {
        if (_state.value.saving) return
        val match = row(key)?.let(_state.value::attachTo)
        updateRow(key) {
            it.copy(selected = selected, confirmedGroup = if (selected && match != null) match.group.id else it.confirmedGroup)
        }
    }

    fun setAllSelected(selected: Boolean) {
        if (_state.value.saving) return
        setState { state ->
            // A row that is still read, may be a duplicate or needs a check is decided on its own.
            val plain = state.plainRows.mapTo(HashSet()) { it.key }
            state.copy(
                rows = state.rows.map { row ->
                    when {
                        row.saved != null -> row
                        !selected -> row.copy(selected = false)
                        row.key in plain -> row.copy(selected = true)
                        else -> row
                    }
                },
            )
        }
    }

    /** The choice between the matching transaction and a new one; choosing also selects the row. */
    fun setAsNew(key: Long, asNew: Boolean) {
        if (_state.value.saving) return
        val match = _state.value.matches[key]
        updateRow(key) { it.withChoice(asNew, match) }
    }

    fun onEdit(key: Long, edit: ReceiptEdit) {
        if (_state.value.saving) return
        val account = _state.value.accountList.firstOrNull { it.id == edit.accountId }
        // The AI started on the row while its dialog was open: what the user typed wins.
        scanQueue -= key
        scanJobs[key]?.cancel()
        updateRow(key) { row ->
            // With an unanswered creation open, the stored copy is looked up by these very values.
            if (row.isStored || row.attempt != null) return@updateRow row
            val merchant = edit.merchant.trim()
            val edited = row.copy(
                date = edit.date,
                amount = edit.amount.trim(),
                foreignAmount = edit.foreignAmount.trim(),
                foreignCurrency = edit.foreignCurrency,
                edited = true,
                scan = if (row.isReading) ScanState.IDLE else row.scan,
                merchant = merchant,
                merchantId = edit.merchantId.takeIf { merchant.isNotEmpty() },
                description = edit.description.trim(),
                category = edit.category.trim(),
                budgetId = edit.budgetId,
                notes = edit.notes,
                saveError = null,
            )
            // The dialog has already moved the amounts for the account it shows.
            if (account != null) edited.copy(accountId = account.id, currency = account.currency) else edited
        }
    }

    suspend fun suggestMerchants(query: String): List<SuggestionItem> {
        if (query.isBlank()) return emptyList()
        return suggestions {
            repository.autocompleteAccounts(query.trim(), listOf(API_TYPE_EXPENSE))
                .map { SuggestionItem(it.id, it.name, it.type, it.currency) }
        }
    }

    suspend fun suggestCategories(query: String): List<SuggestionItem> =
        suggestions { repository.autocompleteCategories(query.trim()).map { SuggestionItem(it.id, it.name) } }

    private suspend fun suggestions(load: suspend () -> List<SuggestionItem>): List<SuggestionItem> = try {
        load().take(MAX_SUGGESTIONS)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    // ---- Saving ----

    /** "Save selected" (after the confirmation): one row after another; a failed row stays selected with its reason. */
    fun save() {
        val state = _state.value
        if (!state.canSave) return
        // Where each receipt goes is settled now, as confirmed: saving changes the matches.
        val targets = state.selectedRows.map { it.key to state.attachTo(it) }
        // The transactions these receipts are attached to: none of them is a lost creation. A receipt the user left out
        // takes nothing: the transaction it looks like may be the lost one.
        val taken = targets.mapNotNullTo(HashSet()) { (_, match) -> match?.group?.id }
        val knownId = highestGroupId(state.stored?.groups.orEmpty(), state.rows.mapNotNull { it.storedGroupId })
        unfinishedSaves += targets.map { it.first }
        setState { it.copy(progress = SaveProgress(0, targets.size), stopping = false, summary = null) }
        viewModelScope.launch {
            var created = 0
            var attached = 0
            var failed = 0
            try {
                for ((index, target) in targets.withIndex()) {
                    val (key, match) = target
                    ensureActive()
                    if (_state.value.stopping) break
                    setState { it.copy(savingKey = key, progress = SaveProgress(index, targets.size)) }
                    // A started row is finished even when the screen goes away: no transaction without its receipt.
                    val ok = withContext(NonCancellable) { saveRow(key, match, knownId, taken) }
                    unfinishedSaves -= key
                    when {
                        !ok -> failed++
                        match != null -> attached++
                        else -> created++
                    }
                    // A backup is being restored: the others would be refused too. They stay selected.
                    val error = (row(key)?.saveError as? SaveError.Failure)?.error as? FireflyException
                    if (error?.refusedByRestore == true) break
                }
            } finally {
                unfinishedSaves.clear()
                if (cleared) deleteSessionFiles()
                setState {
                    it.copy(
                        progress = null,
                        savingKey = null,
                        stopping = false,
                        summary = SaveSummary(created = created, attached = attached, failed = failed),
                    )
                }
                // The rows that are left are compared with what was just stored too.
                if (!cleared) reloadStored()
            }
        }
    }

    /** Stops after the row that is being saved. */
    fun onStopSaving() = setState { it.copy(stopping = it.saving) }

    private suspend fun saveRow(key: Long, match: ReceiptMatch?, knownId: Long, taken: Set<String>): Boolean {
        updateRow(key) { it.copy(saveError = null) }
        val row = row(key) ?: return false
        if (!row.file.isFile) {
            updateRow(key) { it.copy(saveError = SaveError.FileMissing, selected = true) }
            return false
        }
        return try {
            val saved = if (match != null) attachToStored(row, match) else attachToNew(row, knownId, taken)
            updateRow(key) { it.copy(saved = saved, created = null, attempt = null, selected = false) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: PossibleCopyException) {
            updateRow(key) { it.copy(saveError = SaveError.PossibleCopy, selected = true) }
            false
        } catch (e: Exception) {
            updateRow(key) { current ->
                val unknown = match == null && current.created == null && current.attempt != null &&
                    e is FireflyException && e.writeOutcomeUnknown
                current.copy(saveError = if (unknown) SaveError.OutcomeUnknown else SaveError.Failure(e), selected = true)
            }
            false
        }
    }

    private suspend fun attachToStored(row: ReceiptRow, match: ReceiptMatch): SavedReceipt {
        attachments.upload(match.journalId, row.file, row.attachmentName())
        // The receipt is there: from now on the row is saved, whatever happens to the empty fields.
        return SavedReceipt(match.group.id, attached = true, fillFailed = !fillMissing(row, match.group.id))
    }

    /** Fills in the category and budget the stored transaction lacks; false when it failed. */
    private suspend fun fillMissing(row: ReceiptRow, groupId: String): Boolean {
        if (row.category.isBlank() && row.budgetId == null) return true
        return try {
            // Read again: the list may hold only some of its splits, and it may have changed.
            val group = repository.transaction(groupId)
            val missing = row.withKnownCategory().missingFields(group)
            if (missing.isEmpty) return true
            // Only the empty fields are sent, so nothing else of the transaction can change.
            listOfNotNull(
                missing.categoryName?.let { BulkChange.SetCategory(it) },
                missing.budgetId?.let { BulkChange.SetBudget(it) },
            ).all { change ->
                val status = repository.updateTransactions(listOf(groupId), change).items.single().status
                status == BulkStatus.DONE || status == BulkStatus.UNCHANGED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun attachToNew(row: ReceiptRow, knownId: Long, taken: Set<String>): SavedReceipt {
        val created = row.created ?: create(row, knownId, taken)
        val journalId = created.journalId
            ?: attachmentTargetJournal(repository.transaction(created.groupId), firstFormJournalId = null)
            ?: throw FireflyException.NotFound()
        attachments.upload(journalId, row.file, row.attachmentName())
        return SavedReceipt(created.groupId, attached = false)
    }

    /**
     * Creates the transaction of [row] and remembers it on the row before anything else can fail. The attempt itself is
     * remembered before it is sent, so one whose answer never came (also because the process died) is looked up first:
     * among the transactions that do not belong to another receipt ([taken]). One of another merchant is only offered.
     */
    private suspend fun create(row: ReceiptRow, knownId: Long, taken: Set<String>): CreatedTransaction {
        val earlier = row.attempt
        val used = _state.value.rows.mapNotNullTo(HashSet(taken)) { it.storedGroupId }
        if (earlier != null) {
            val around = DateRange(earlier.date.minusDays(1), earlier.date.plusDays(1))
            val copy = findStoredCopy(row, withdrawals(around), used)
            if (copy != null) {
                if (row.isSimilar(copy)) return remember(row.key, copy)
                // Asked about once: another receipt may be the one it is offered to.
                updateRow(row.key) { it.copy(attempt = earlier.copy(asked = earlier.asked + copy.id)) }
                throw PossibleCopyException()
            }
        }
        // A payee or category typed by hand that differs from an existing one only in case must not become a second one.
        val account = if (row.merchantId == null) expenseAccount(row.merchant) else null
        val known = row.withKnownCategory()
        val draft = (if (account != null) known.copy(merchantId = account.id, merchant = account.name) else known).toDraft()
        val attempt = CreateAttempt(
            newerThan = minOf(earlier?.newerThan ?: knownId, knownId),
            date = row.date,
            amount = draft.splits.single().amount,
            sourceId = row.accountId,
            asked = earlier?.asked.orEmpty(),
        )
        updateRow(row.key) { it.copy(attempt = attempt) }
        val group = try {
            // The repository takes an equal draft for a repetition of the last one without an answer and may return what that
            // one has stored: the transaction of another receipt (two equal tickets), or one the user has refused.
            repository.createTransaction(draft).takeUnless { it.id in used || it.id == row.refusedGroup }
                ?: repository.createTransaction(draft, earlier = null) {}
        } catch (e: FireflyException) {
            // A refused creation stored nothing; what an earlier one did is still open.
            if (!e.writeOutcomeUnknown) updateRow(row.key) { it.copy(attempt = earlier) }
            throw e
        }
        return remember(row.key, group)
    }

    private fun remember(key: Long, group: TransactionGroup): CreatedTransaction {
        val created = CreatedTransaction(group.id, attachmentTargetJournal(group, firstFormJournalId = null))
        updateRow(key) { it.copy(created = created, attempt = null) }
        return created
    }

    private suspend fun ReceiptRow.withKnownCategory(): ReceiptRow =
        if (category.isBlank()) this else copy(category = categoryNames().matching(category) { it } ?: category)

    // ---- Cache files ----

    private fun discard(file: File) {
        sessionFiles -= file
        file.delete()
    }

    private fun deleteSessionFiles() {
        val leftovers = sessionFiles.toList()
        sessionFiles.clear()
        leftovers.forEach { it.delete() }
    }

    override fun onCleared() {
        cleared = true
        // The row being saved still needs its file; the save deletes them when it ends.
        if (!_state.value.saving) deleteSessionFiles()
    }

    /** An unanswered creation may be a transaction of another merchant ([SaveError.PossibleCopy]). */
    private class PossibleCopyException : Exception()

    private companion object {
        const val JPEG_MIME = "image/jpeg"
        const val STORED_DELAY_MS = 300L
        const val MAX_SUGGESTIONS = 8
        const val SNAPSHOT_PROVIDER = "receiptsBatch"
        const val SNAPSHOT_KEY = "rows"
    }
}
