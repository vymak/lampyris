package cz.vymak.lampyris.ui.editor

import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.Stable
import androidx.core.os.bundleOf
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.TemplateRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.ParsedTransaction
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.domain.ai.TransactionParseContext
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.writeOutcomeUnknown
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.amountInputFilter
import cz.vymak.lampyris.ui.format.decimalSeparator
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.shell.TransactionPrefill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Everything the editor UI can ask for. The ViewModel implements it; previews use a no-op object. */
@Stable
interface TransactionEditorActions {
    fun onRetryLoad()
    /** A transaction template picked in the editor. */
    fun onTemplatePick(id: String) {}
    fun onSave()
    fun onTypeChange(type: TransactionType)
    fun onGroupTitleChange(text: String)
    fun onDateChange(date: LocalDate)
    fun onTimeChange(time: LocalTime?)
    fun onAmountChange(splitKey: Long, text: String)
    fun onDescriptionChange(splitKey: Long, text: String)
    fun onDescriptionPick(splitKey: Long, item: SuggestionItem)
    fun onCounterpartyChange(splitKey: Long, text: String)
    fun onCounterpartyPick(splitKey: Long, item: SuggestionItem)
    fun onCategoryChange(splitKey: Long, text: String)
    fun onCategoryPick(splitKey: Long, item: SuggestionItem)
    fun onBudgetChange(splitKey: Long, budget: Suggestion?)
    fun onBudgetMenuOpen()
    fun onTagInputChange(splitKey: Long, text: String)
    fun onTagInputCommit(splitKey: Long)
    fun onTagPick(splitKey: Long, item: SuggestionItem)
    fun onTagRemove(splitKey: Long, tag: String)
    fun onNotesChange(splitKey: Long, text: String)
    fun onForeignAmountChange(splitKey: Long, text: String)
    fun onForeignCurrencyChange(splitKey: Long, text: String)
    fun onSubscriptionUnlink(splitKey: Long)
    /** Only with [EditorUiState.linksSubscriptions]; null = none. */
    fun onSubscriptionChange(splitKey: Long, subscription: Suggestion?)
    fun onAddSplit()
    fun onRemoveSplit(splitKey: Long)
    /** A text field gained or lost focus; drives autocomplete and "touched" errors. */
    fun onFieldFocus(key: FieldKey, focused: Boolean)
    fun onFocusRequestHandled()
    fun onOpenAccountPicker(target: PickerTarget)
    fun onAccountPickerQueryChange(query: String)
    fun onAccountPickerRetry()
    fun onAccountPick(target: PickerTarget, account: AccountSuggestion)
    fun onAccountPickerDismiss()
    fun onSwapTransferAccounts()
    // ---- Receipts and attachments (the launchers live in the screen and call the ViewModel directly) ----
    fun onReceiptScanCancel()
    /** Restores the form as it was before the last scan. */
    fun onReceiptUndo()
    fun onReceiptResultDismiss()
    fun onAttachReceiptChange(attach: Boolean)
    fun onRemoveAttachment(id: Long)
    /** The user saw that some attachments failed; the editor closes. */
    fun onUploadFailureAcknowledged()
    // ---- "Zadat větou" (filling starts in the screen, after the consent check) ----
    fun onSentenceChange(text: String)
    fun onSentenceCancel()
}

/**
 * State holder of [TransactionEditorScreen]: loads the transaction to edit or duplicate (or preselects the account
 * of a new one), keeps the form, runs autocomplete (debounced 300 ms) and saves the result through
 * [FireflyRepository.createTransaction] / [FireflyRepository.updateTransaction].
 *
 * Receipts: a photo is downscaled ([EditorFiles.downscaledJpeg]), read by [AiRepository.scanReceipt] and applied to
 * the first split ([withReceipt]); the form before the scan can be restored. "Zadat větou": a typed or dictated
 * sentence is read by [AiRepository.parseTransaction] with the names of the user's accounts, categories and budgets,
 * and applied the same way ([withParsedSentence]), with the same undo. Attachments: picked files and photos
 * are kept as app-private cache copies and uploaded to the first split of the saved transaction
 * ([AttachmentRepository.upload]); the cache files of this editor are deleted afterwards or when it is closed.
 *
 * The form is not reloaded on [FireflyRepository.changes] (that would discard the user's input); only the budget
 * list is refreshed.
 */
class TransactionEditorViewModel(
    private val repository: FireflyRepository,
    private val settingsRepository: SettingsRepository,
    private val ai: AiRepository,
    private val attachments: AttachmentRepository,
    /** Cache files of photos and picked documents ([MediaEditorFiles] in the app). */
    private val files: EditorFiles,
    private val transactionId: String?,
    initialType: String?,
    private val initialAccountId: String?,
    private val duplicateOf: String?,
    /** Transaction templates of the current data source ("Šablony"). */
    private val templates: TemplateRepository? = null,
    /** Keeps the typed form and the pending files across a process death (see EditorSnapshot.kt). */
    private val savedState: SavedStateHandle? = null,
    /** The offline mode, see [EditorUiState.linksSubscriptions]. */
    private val offline: Boolean = false,
    /** See [EditorUiState.server]. */
    private val server: Boolean = false,
    /** What [snapshotToSave] gave before the process ended. */
    restored: String? = savedState?.get<Bundle>(SNAPSHOT_PROVIDER)?.getString(SNAPSHOT_KEY),
) : ViewModel(), TransactionEditorActions {

    private val mode: EditorMode = when {
        transactionId != null -> EditorMode.EDIT
        duplicateOf != null -> EditorMode.DUPLICATE
        else -> EditorMode.NEW
    }

    private val requestedType: TransactionType = initialTypeOf(initialType)
    private val typeWasRequested: Boolean = !initialType.isNullOrBlank()

    private var keyCounter = 0L
    private fun nextKey(): Long = ++keyCounter

    /** The form as loaded or initialised; the form differs from it = unsaved changes. */
    private var baseline: EditorForm? = null

    /** A new transaction that was sent and never answered. */
    private class Unanswered(val draft: TransactionDraft, val attempt: CreateAttempt)

    /**
     * Those of this editor: saved again without a change ([saysTheSameAs]), the same attempt is repeated, so that none is
     * stored twice ([FireflyRepository.createTransaction]).
     */
    private val unanswered = mutableListOf<Unanswered>()

    private fun attemptOf(draft: TransactionDraft): CreateAttempt? = unanswered.firstOrNull { it.draft.saysTheSameAs(draft) }?.attempt

    private fun keepAttempt(draft: TransactionDraft, attempt: CreateAttempt?) {
        unanswered.removeAll { it.draft.saysTheSameAs(draft) }
        if (attempt != null) unanswered += Unanswered(draft, attempt)
    }

    /**
     * The edited transaction as it is stored. Its date is sent back unchanged unless the user changes the date or time, and
     * it decides what else is a change.
     */
    private var original: TransactionGroup? = null

    private val _state = MutableStateFlow(derive(initialState()))
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private val _events = Channel<EditorEvent>(Channel.BUFFERED)
    val events: Flow<EditorEvent> = _events.receiveAsFlow()

    private data class SuggestionQuery(val target: SuggestionTarget, val text: String)

    private val suggestionQueries = MutableSharedFlow<SuggestionQuery?>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** The autocomplete field that has focus; results for other fields are dropped. */
    private var focusedTarget: SuggestionTarget? = null

    /**
     * Existing counterparties (by id), categories and tags seen in autocomplete answers. On save, a value typed
     * without picking it ("rohlik.cz") is replaced by the existing one that matches ignoring case ("Rohlik.cz"):
     * the server would otherwise create a second account, category or tag that differs only in case.
     */
    private val knownCounterparties = LinkedHashMap<String, SuggestionItem>()
    private val knownCategories = LinkedHashSet<String>()
    private val knownTags = LinkedHashSet<String>()

    private var loadJob: Job? = null
    private var pickerJob: Job? = null
    private var budgetsJob: Job? = null
    private var subscriptionsJob: Job? = null
    private var scanJob: Job? = null

    /** Identifies the running scan; a cancelled or replaced scan must not touch the state any more. */
    private var scanToken = 0L

    /** The form right before the last receipt scan or sentence was applied, for "Vrátit". */
    private var beforeScan: EditorForm? = null

    private var sentenceJob: Job? = null

    /** Identifies the running sentence fill; a cancelled or replaced one must not touch the state any more. */
    private var sentenceToken = 0L

    /** Cache files created for this editor (photos, copies); deleted after the upload or when the editor closes. */
    private val sessionFiles = LinkedHashSet<File>()

    // A prefill from a payment notification waits for these: its currency decides between the amount and the foreign
    // amount, and the own account (with its currency) is preselected only after the screen opened.
    private val accountSettled = CompletableDeferred<Unit>()
    private val primaryCurrencySettled = CompletableDeferred<Unit>()
    private var attachmentCounter = 0L

    /** Input of an editor that the system killed (e.g. while the camera was open); applied once the form is loaded. */
    private var pendingRestore: EditorSnapshot? = decodeEditorSnapshot(restored)

    init {
        pendingRestore?.let { restored ->
            // The cache copies are still on disk: list them again (and delete them with the session's files).
            val restoredFiles = restored.existingAttachments(firstId = attachmentCounter + 1)
            attachmentCounter += restoredFiles.size
            sessionFiles += restoredFiles.map { it.file }
            setState { it.copy(pendingAttachments = restoredFiles, attachReceipt = restored.attachReceipt) }
        }
        savedState?.setSavedStateProvider(SNAPSHOT_PROVIDER) { bundleOf(SNAPSHOT_KEY to snapshotToSave()) }
        // A dictated sentence arrives while the recognizer covers the app; keep it across a process death too.
        savedState?.get<String>(SENTENCE_KEY)?.takeIf { it.isNotEmpty() }?.let { text ->
            setState { it.copy(sentence = text) }
        }
        viewModelScope.launch {
            try {
                val currency = repository.primaryCurrency()
                setState { it.copy(primaryCurrency = currency) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Only a fallback for showing a currency symbol before an account is chosen.
            } finally {
                primaryCurrencySettled.complete(Unit)
            }
        }
        viewModelScope.launch {
            ai.settings
                .catch { /* Without readable AI settings the receipt card is simply not offered. */ }
                .collect { settings -> setState { it.copy(ai = settings) } }
        }
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.aiTipDismissed }
                .distinctUntilChanged()
                .catch { /* Unreadable settings: the tip stays hidden. */ }
                .collect { dismissed -> setState { it.copy(aiTipDismissed = dismissed) } }
        }
        templates?.let { repo ->
            viewModelScope.launch {
                repo.templates
                    .catch { /* Unreadable templates: the row stays hidden. */ }
                    .collect { list -> setState { it.copy(templates = list) } }
            }
        }
        loadBudgets()
        loadSubscriptions()
        observeSuggestionQueries()
        viewModelScope.launch {
            repository.changes.collect {
                loadBudgets()
                loadSubscriptions()
            }
        }
        load()
    }

    private fun initialState(): EditorUiState {
        val now = LocalTime.now().truncatedTo(ChronoUnit.MINUTES)
        val form = newEditorForm(requestedType, LocalDate.now(), now, nextKey())
        return if (mode == EditorMode.NEW) {
            baseline = form
            EditorUiState(
                mode = mode,
                load = LoadState.Success(Unit),
                form = form,
                linksSubscriptions = offline,
                server = server,
                focusRequest = form.splits.first().key,
            )
        } else {
            EditorUiState(mode = mode, load = LoadState.Loading, form = form, linksSubscriptions = offline, server = server)
        }
    }

    // ---- Loading ----

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                when (mode) {
                    // A restored form already has the user's accounts; the preselection would only fill blanked ones.
                    EditorMode.NEW -> if (pendingRestore != null) {
                        setState { state ->
                            val form = restoredFormOr(state.form)
                            state.copy(form = form, focusRequest = form.splits.first().key)
                        }
                    } else {
                        preselectAccount()
                    }
                    EditorMode.EDIT, EditorMode.DUPLICATE -> loadExisting()
                }
            } finally {
                accountSettled.complete(Unit)
            }
        }
    }

    /**
     * The form kept across a process death instead of [loaded] (once). [loaded] stays the baseline, so the restored
     * input counts as unsaved changes. When it was being saved, nobody has seen the outcome: the user is told so.
     */
    private fun restoredFormOr(loaded: EditorForm): EditorForm {
        val snapshot = pendingRestore ?: return loaded
        val kept = snapshot.form.toForm() ?: return loaded
        val restored = if (mode == EditorMode.EDIT) kept else kept.withBaselineDate(mode, loaded, filesAdded = snapshot.attachments.isNotEmpty())
        pendingRestore = null
        keyCounter = maxOf(keyCounter, restored.splits.maxOf { it.key })
        if (snapshot.attempt != null) {
            keepAttempt(draftOf(restored), snapshot.attempt.toAttempt())
            _events.trySend(EditorEvent.Message(R.string.editor_save_outcome_unknown, long = true))
        }
        if (mode != EditorMode.EDIT) sayKeptDate(restored, loaded.date)
        return restored
    }

    /**
     * The editor is on the screen (again), at [now]. On another day a new transaction left open is one of that day, unless
     * something was filled in already; the older date is then pointed out.
     */
    fun onShown(now: LocalDateTime = LocalDateTime.now()) {
        val today = now.toLocalDate()
        setState { it.copy(today = today) }
        val opened = baseline
        if (mode == EditorMode.EDIT || opened == null || opened.date == today) return
        baseline = opened.movedToDay(today, now.toLocalTime().truncatedTo(ChronoUnit.MINUTES))
        setState { it.copy(form = it.form.onCurrentDay(it.pendingAttachments)) }
        sayKeptDate(_state.value.form, today)
    }

    private fun EditorForm.onCurrentDay(files: List<PendingAttachment>): EditorForm =
        baseline?.takeIf { mode != EditorMode.EDIT }?.let { withBaselineDate(mode, it, filesAdded = files.isNotEmpty()) } ?: this

    private fun sayKeptDate(form: EditorForm, today: LocalDate) {
        if (form.dateChosen || form.date == today) return
        _events.trySend(EditorEvent.Message(R.string.editor_date_kept, long = true, args = listOf(formatDate(form.date))))
    }

    /** JSON of the input worth restoring after a process death; null when there is none. */
    internal fun snapshotToSave(): String? {
        val state = _state.value
        // Not loaded yet: keep what is still waiting to be restored. Saved: the editor closes, nothing to keep.
        if (!state.isLoaded) return pendingRestore?.encode()
        val attempt = if (unanswered.isEmpty()) null else attemptOf(draftOf(state.form))
        return state.inputToKeep(baseline, attempt)?.encode()
    }

    private suspend fun loadExisting() {
        setState { it.copy(load = LoadState.Loading) }
        try {
            val id = if (mode == EditorMode.EDIT) transactionId else duplicateOf
            val group = repository.transaction(requireNotNull(id))
            val form = if (mode == EditorMode.EDIT) {
                original = group
                group.toEditorForm(
                    keepJournalIds = true,
                    date = group.date.toFormDate(),
                    time = group.date.toFormTime(),
                    nextKey = ::nextKey,
                )
            } else {
                val hadTime = group.date.toFormTime() != null
                group.toEditorForm(
                    keepJournalIds = false,
                    date = LocalDate.now(),
                    time = if (hadTime) LocalTime.now().truncatedTo(ChronoUnit.MINUTES) else null,
                    nextKey = ::nextKey,
                ).withoutDeletedSubscriptions()
            }
            baseline = form
            val shown = restoredFormOr(form)
            setState {
                it.copy(
                    load = LoadState.Success(Unit),
                    form = shown,
                    reconciled = mode == EditorMode.EDIT && group.splits.any { split -> split.reconciled },
                    serverErrors = emptyMap(),
                    touched = emptySet(),
                )
            }
            if (mode == EditorMode.EDIT) loadExistingAttachments(group.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setState { it.copy(load = LoadState.Error(e)) }
        }
    }

    /** A copy of a payment of a subscription that was deleted on the server is a payment without one. */
    private suspend fun EditorForm.withoutDeletedSubscriptions(): EditorForm {
        if (!server || splits.all { it.subscriptionId == null }) return this
        return try {
            val today = LocalDate.now()
            withSubscriptionsOf(repository.subscriptions(today, today).mapTo(HashSet()) { it.id })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The link stays; if it is refused when saving, the error shows at it.
            this
        }
    }

    /** Number of files the edited transaction already has (shown in "Přílohy"; managed in the detail). */
    private fun loadExistingAttachments(groupId: String) {
        viewModelScope.launch {
            try {
                val count = attachments.transactionAttachments(groupId).size
                setState { it.copy(existingAttachments = count) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Only informative; the section then shows no count.
            }
        }
    }

    /**
     * New transaction: the account from navigation (or the default account from settings) becomes the own account;
     * an expense or revenue account becomes the counterparty instead, and so does a debt I owe: what is entered from its
     * detail is an instalment, paid from the default account. Applied to the baseline as well, so it does not count as
     * an unsaved change, and only to fields the user has not filled meanwhile.
     */
    private suspend fun preselectAccount() {
        val account = if (initialAccountId != null) {
            accountOrNull(initialAccountId) ?: return
        } else {
            // An inactive default account is not offered by the pickers either; an explicit one is respected.
            defaultAccount()?.takeIf { it.active } ?: return
        }
        val field = account.toAccountField()
        val owed = initialAccountId != null && !typeWasRequested && account.type == AccountType.LIABILITY &&
            LiabilityDirection.fromApi(account.liabilityDirection) == LiabilityDirection.DEBIT
        val payer = if (owed) defaultAccount()?.takeIf { it.active && it.type == AccountType.ASSET }?.toAccountField() else null
        val preset: (EditorForm) -> EditorForm = { form ->
            when (account.type) {
                AccountType.ASSET, AccountType.LIABILITY -> when {
                    owed && form.type == TransactionType.WITHDRAWAL && !form.asset.isLiability -> {
                        val instalment = form.withFirstCounterparty(field)
                        if (payer != null && form.asset.isBlank) instalment.withPickedAccount(PickerTarget.ASSET, payer) else instalment
                    }
                    // A receipt may have been read meanwhile: its total can be what this account pays.
                    form.asset.isBlank -> form.withPickedAccount(PickerTarget.ASSET, field)
                    else -> form
                }
                AccountType.EXPENSE ->
                    if (form.type == TransactionType.WITHDRAWAL) form.withFirstCounterparty(field) else form
                AccountType.REVENUE -> when {
                    form.type == TransactionType.DEPOSIT -> form.withFirstCounterparty(field)
                    form.type == TransactionType.WITHDRAWAL && !typeWasRequested ->
                        form.withType(TransactionType.DEPOSIT).withFirstCounterparty(field)
                    else -> form
                }
                else -> form
            }
        }
        baseline = baseline?.let(preset)
        setState { it.copy(form = preset(it.form)) }
    }

    private suspend fun defaultAccount(): Account? = try {
        settingsRepository.settings.first().defaultAccountId?.let { repository.account(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun accountOrNull(id: String): Account? = try {
        repository.account(id)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun EditorForm.withFirstCounterparty(field: AccountField): EditorForm {
        val first = splits.first()
        if (!first.counterparty.isBlank) return this
        return copy(splits = listOf(first.copy(counterparty = field)) + splits.drop(1))
    }

    private fun loadBudgets() {
        budgetsJob?.cancel()
        budgetsJob = viewModelScope.launch {
            try {
                val budgets = repository.autocompleteBudgets("")
                setState { it.copy(budgets = budgets) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The dropdown then offers only "Bez rozpočtu"; it retries when opened.
            }
        }
    }

    /** The subscriptions a withdrawal can be linked to; only with [EditorUiState.linksSubscriptions]. */
    private fun loadSubscriptions() {
        if (!offline) return
        subscriptionsJob?.cancel()
        subscriptionsJob = viewModelScope.launch {
            try {
                val today = LocalDate.now()
                val subscriptions = repository.subscriptions(today, today).filter { it.active }.map { Suggestion(it.id, it.name) }
                setState { it.copy(subscriptions = subscriptions) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The field then keeps a stored link, which can only be removed.
            }
        }
    }

    override fun onRetryLoad() = load()

    override fun onBudgetMenuOpen() {
        if (_state.value.budgets.isEmpty() && budgetsJob?.isActive != true) loadBudgets()
    }

    // ---- State plumbing ----

    /** Applies [transform] and recomputes the derived fields (dirty, visible errors, canSave). */
    private fun setState(transform: (EditorUiState) -> EditorUiState) {
        _state.update { old -> derive(transform(old).withResultForAccount(old)) }
    }

    /** The card of a receipt or a sentence speaks of the account there is now, not of the one it was read with. */
    private fun EditorUiState.withResultForAccount(old: EditorUiState): EditorUiState {
        val result = receiptResult?.takeIf { it === old.receiptResult } ?: return this
        if (assetCurrency?.code == old.assetCurrency?.code) return this
        return copy(receiptResult = result.forAccount(form, assetCurrency?.code))
    }

    private fun derive(state: EditorUiState): EditorUiState {
        val local = state.form.validate(state.assetCurrency, server, original)
        val visible = LinkedHashMap<FieldKey, FieldError>()
        for ((key, error) in local) {
            if (error.eager || key in state.touched) visible[key] = FieldError.Local(error.res)
        }
        for ((key, message) in state.serverErrors) visible[key] = FieldError.Server(message)
        val formDirty = state.isLoaded && baseline?.let { state.form.isDirty(state.mode, it) } == true
        // Added files would be lost by closing as well.
        val dirty = formDirty || (state.isLoaded && state.pendingAttachments.isNotEmpty())
        return state.copy(
            dirty = dirty,
            errors = visible,
            // While a receipt or a sentence is read or a file is copied, saving would race with them.
            canSave = state.isLoaded && !state.saving && local.isEmpty() &&
                !state.scanningReceipt && !state.parsingSentence && state.preparingAttachments == 0,
        )
    }

    /** Changes the form and forgets server errors of [cleared] fields (they were edited). */
    private fun updateForm(vararg cleared: FieldKey, transform: (EditorForm) -> EditorForm) {
        setState { state ->
            if (!state.isLoaded || state.saving) return@setState state
            val serverErrors = if (cleared.isEmpty()) {
                state.serverErrors
            } else {
                state.serverErrors.filterKeys { it !in cleared }
            }
            state.copy(form = transform(state.form), serverErrors = serverErrors)
        }
    }

    private fun updateSplit(splitKey: Long, vararg cleared: FieldKey, transform: (SplitForm) -> SplitForm) {
        updateForm(*cleared) { form ->
            form.copy(splits = form.splits.map { if (it.key == splitKey) transform(it) else it })
        }
    }

    private fun split(splitKey: Long): SplitForm? = _state.value.form.splits.firstOrNull { it.key == splitKey }

    // ---- Form actions ----

    override fun onTypeChange(type: TransactionType) {
        if (type == _state.value.form.type) return
        clearSuggestions()
        setState { state ->
            if (!state.isLoaded || state.saving || !state.form.isFullyEditable) return@setState state
            val form = state.form.withType(type)
            state.copy(
                form = form,
                // Account errors belonged to the old type's fields.
                serverErrors = state.serverErrors.filterKeys {
                    it.field != EditorField.ASSET && it.field != EditorField.DESTINATION &&
                        it.field != EditorField.COUNTERPARTY && it.field != EditorField.BUDGET &&
                        it.field != EditorField.SUBSCRIPTION &&
                        it.field != EditorField.FOREIGN_AMOUNT && it.field != EditorField.FOREIGN_CURRENCY
                },
                touched = state.touched.filterTo(HashSet()) {
                    it.field != EditorField.DESTINATION && it.field != EditorField.COUNTERPARTY
                },
            )
        }
    }

    override fun onGroupTitleChange(text: String) =
        updateForm(FieldKey(EditorField.GROUP_TITLE)) { it.copy(groupTitle = text) }

    override fun onDateChange(date: LocalDate) = updateForm(FieldKey(EditorField.DATE)) { it.copy(date = date, dateChosen = true) }

    override fun onTimeChange(time: LocalTime?) = updateForm(FieldKey(EditorField.DATE)) { it.copy(time = time, dateChosen = true) }

    override fun onAmountChange(splitKey: Long, text: String) {
        val clean = amountInputFilter(text)
        updateSplit(splitKey, FieldKey(EditorField.AMOUNT, splitKey)) { it.copy(amount = clean, templateAmount = null, replaced = null) }
    }

    override fun onDescriptionChange(splitKey: Long, text: String) {
        updateSplit(splitKey, FieldKey(EditorField.DESCRIPTION, splitKey)) { it.copy(description = text) }
        query(SuggestionTarget(SuggestionKind.DESCRIPTION, splitKey), text)
    }

    override fun onDescriptionPick(splitKey: Long, item: SuggestionItem) {
        clearSuggestions()
        updateSplit(splitKey, FieldKey(EditorField.DESCRIPTION, splitKey)) { it.copy(description = item.name) }
        val groupId = item.id ?: return
        viewModelScope.launch { fillFromEarlierTransaction(splitKey, item.name, groupId) }
    }

    /**
     * After an earlier description was picked, fills the still empty counterparty, category and budget (and the own
     * account) from that earlier transaction of the same type, the way Firefly III users usually repeat payments.
     */
    private suspend fun fillFromEarlierTransaction(splitKey: Long, description: String, groupId: String) {
        val group = try {
            repository.transaction(groupId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        val source = group.splits.firstOrNull { it.description == description } ?: group.first
        val current = _state.value.form
        if (source.type != current.type || !current.isFullyEditable) return
        val counterparty = when (source.type) {
            TransactionType.WITHDRAWAL -> AccountField(
                text = source.destinationName.orEmpty(),
                id = source.destinationId,
                type = source.destinationType,
            )
            TransactionType.DEPOSIT -> AccountField(
                text = source.sourceName.orEmpty(),
                id = source.sourceId,
                type = source.sourceType,
            )
            else -> null
        }?.takeUnless { it.type.equals(API_TYPE_CASH, ignoreCase = true) || it.text.isBlank() }
        val ownAccount = when (source.type) {
            TransactionType.WITHDRAWAL, TransactionType.TRANSFER -> AccountField(
                text = source.sourceName.orEmpty(),
                id = source.sourceId,
                type = source.sourceType,
                currency = source.currency,
            )
            TransactionType.DEPOSIT -> AccountField(
                text = source.destinationName.orEmpty(),
                id = source.destinationId,
                type = source.destinationType,
                currency = source.currency,
            )
            else -> null
        }?.takeIf { it.id != null }
        updateForm { form ->
            if (form.type != source.type) return@updateForm form
            val splits = form.splits.map { split ->
                if (split.key != splitKey || split.description != description) return@map split
                split.copy(
                    counterparty = if (split.counterparty.isBlank && counterparty != null) counterparty else split.counterparty,
                    category = split.category.ifBlank { source.categoryName.orEmpty() },
                    budgetId = if (form.type == TransactionType.WITHDRAWAL && split.budgetId == null) source.budgetId else split.budgetId,
                    budgetName = if (form.type == TransactionType.WITHDRAWAL && split.budgetId == null) source.budgetName else split.budgetName,
                )
            }
            val asset = if (form.asset.isBlank && ownAccount != null && !form.isSplit) ownAccount else form.asset
            form.copy(splits = splits, asset = asset)
        }
    }

    override fun onCounterpartyChange(splitKey: Long, text: String) {
        updateCounterparty(splitKey) { it.withText(text) }
        query(SuggestionTarget(SuggestionKind.COUNTERPARTY, splitKey), text)
    }

    override fun onCounterpartyPick(splitKey: Long, item: SuggestionItem) {
        clearSuggestions()
        updateCounterparty(splitKey) { item.toAccountField() }
    }

    private fun updateCounterparty(splitKey: Long, transform: (AccountField) -> AccountField) =
        updateForm(FieldKey(EditorField.COUNTERPARTY, splitKey)) { form ->
            form.copy(splits = form.splits.map { if (it.key == splitKey) it.copy(counterparty = transform(it.counterparty)) else it })
                .withoutLeftForeignAmounts(form)
        }

    override fun onCategoryChange(splitKey: Long, text: String) {
        updateSplit(splitKey, FieldKey(EditorField.CATEGORY, splitKey)) { it.copy(category = text) }
        query(SuggestionTarget(SuggestionKind.CATEGORY, splitKey), text)
    }

    override fun onCategoryPick(splitKey: Long, item: SuggestionItem) {
        clearSuggestions()
        updateSplit(splitKey, FieldKey(EditorField.CATEGORY, splitKey)) { it.copy(category = item.name) }
    }

    override fun onBudgetChange(splitKey: Long, budget: Suggestion?) =
        updateSplit(splitKey, FieldKey(EditorField.BUDGET, splitKey)) {
            it.copy(budgetId = budget?.id, budgetName = budget?.name)
        }

    override fun onTagInputChange(splitKey: Long, text: String) {
        val tagsKey = FieldKey(EditorField.TAGS, splitKey)
        if (text.contains(',')) {
            val parts = text.split(',')
            val committed = parseTagInput(parts.dropLast(1).joinToString(","))
            val rest = parts.last().trimStart()
            updateSplit(splitKey, tagsKey) { it.copy(tags = mergeTags(it.tags, committed), tagInput = rest) }
            query(SuggestionTarget(SuggestionKind.TAG, splitKey), rest)
        } else {
            updateSplit(splitKey, tagsKey) { it.copy(tagInput = text) }
            query(SuggestionTarget(SuggestionKind.TAG, splitKey), text)
        }
    }

    override fun onTagInputCommit(splitKey: Long) {
        commitTagInput(splitKey)
        query(SuggestionTarget(SuggestionKind.TAG, splitKey), "")
    }

    private fun commitTagInput(splitKey: Long) {
        if (split(splitKey)?.tagInput.isNullOrBlank()) return
        updateSplit(splitKey, FieldKey(EditorField.TAGS, splitKey)) {
            it.copy(tags = mergeTags(it.tags, parseTagInput(it.tagInput)), tagInput = "")
        }
    }

    override fun onTagPick(splitKey: Long, item: SuggestionItem) {
        updateSplit(splitKey, FieldKey(EditorField.TAGS, splitKey)) {
            it.copy(tags = mergeTags(it.tags, listOf(item.name)), tagInput = "")
        }
        query(SuggestionTarget(SuggestionKind.TAG, splitKey), "")
    }

    override fun onTagRemove(splitKey: Long, tag: String) =
        updateSplit(splitKey, FieldKey(EditorField.TAGS, splitKey)) { split ->
            split.copy(tags = split.tags.filterNot { it == tag })
        }

    override fun onNotesChange(splitKey: Long, text: String) =
        updateSplit(splitKey, FieldKey(EditorField.NOTES, splitKey)) { it.copy(notes = text) }

    override fun onForeignAmountChange(splitKey: Long, text: String) {
        val clean = amountInputFilter(text)
        updateSplit(
            splitKey,
            FieldKey(EditorField.FOREIGN_AMOUNT, splitKey),
            FieldKey(EditorField.FOREIGN_CURRENCY, splitKey),
        ) { it.copy(foreignAmount = clean, replaced = null) }
    }

    override fun onForeignCurrencyChange(splitKey: Long, text: String) {
        val clean = text.filter { it.isLetter() }.uppercase().take(MAX_CURRENCY_CODE_LENGTH)
        updateSplit(
            splitKey,
            FieldKey(EditorField.FOREIGN_AMOUNT, splitKey),
            FieldKey(EditorField.FOREIGN_CURRENCY, splitKey),
        ) { it.copy(foreignCurrencyCode = clean, replaced = null) }
    }

    override fun onSubscriptionUnlink(splitKey: Long) =
        onSubscriptionChange(splitKey, null)

    override fun onSubscriptionChange(splitKey: Long, subscription: Suggestion?) =
        updateSplit(splitKey, FieldKey(EditorField.SUBSCRIPTION, splitKey)) {
            it.copy(subscriptionId = subscription?.id, subscriptionName = subscription?.name)
        }

    override fun onAddSplit() {
        val state = _state.value
        if (!state.isLoaded || state.saving || !state.form.isFullyEditable || state.form.splits.size >= MAX_SPLITS) return
        clearSuggestions()
        val key = nextKey()
        updateForm { form ->
            val last = form.splits.last()
            val keepCounterparty = form.type != TransactionType.TRANSFER
            form.copy(
                groupTitle = form.groupTitle.ifBlank { form.splits.first().description.trim() },
                splits = form.splits + SplitForm(
                    key = key,
                    counterparty = if (keepCounterparty) last.counterparty else AccountField(),
                ),
            )
        }
        setState { it.copy(focusRequest = key) }
    }

    override fun onRemoveSplit(splitKey: Long) {
        clearSuggestions()
        setState { state ->
            if (!state.isLoaded || state.saving || state.form.splits.size <= 1) return@setState state
            state.copy(
                form = state.form.copy(splits = state.form.splits.filterNot { it.key == splitKey }),
                serverErrors = state.serverErrors.filterKeys { it.splitKey != splitKey },
                touched = state.touched.filterTo(HashSet()) { it.splitKey != splitKey },
            )
        }
    }

    override fun onFocusRequestHandled() = setState { it.copy(focusRequest = null) }

    override fun onFieldFocus(key: FieldKey, focused: Boolean) {
        val target = key.splitKey?.let { splitKey -> suggestionKindOf(key.field)?.let { SuggestionTarget(it, splitKey) } }
        if (focused) {
            if (target != null) {
                focusedTarget = target
                val split = split(target.splitKey) ?: return
                val text = when (target.kind) {
                    SuggestionKind.DESCRIPTION -> split.description
                    SuggestionKind.COUNTERPARTY -> split.counterparty.text
                    SuggestionKind.CATEGORY -> split.category
                    SuggestionKind.TAG -> split.tagInput
                }
                query(target, text)
            }
        } else {
            if (target != null && focusedTarget == target) clearSuggestions()
            // A tag typed without Enter is kept when the field is left.
            if (key.field == EditorField.TAGS && key.splitKey != null) commitTagInput(key.splitKey)
            setState { state ->
                if (!state.isLoaded || key in state.touched) state else state.copy(touched = state.touched + key)
            }
        }
    }

    private fun suggestionKindOf(field: EditorField): SuggestionKind? = when (field) {
        EditorField.DESCRIPTION -> SuggestionKind.DESCRIPTION
        EditorField.COUNTERPARTY -> SuggestionKind.COUNTERPARTY
        EditorField.CATEGORY -> SuggestionKind.CATEGORY
        EditorField.TAGS -> SuggestionKind.TAG
        else -> null
    }

    // ---- Autocomplete ----

    private fun query(target: SuggestionTarget, text: String) {
        focusedTarget = target
        // Earlier descriptions only after the first letter; the other lists are useful right away.
        if (target.kind == SuggestionKind.DESCRIPTION && text.isBlank()) {
            clearSuggestions(keepFocus = true)
            return
        }
        suggestionQueries.tryEmit(SuggestionQuery(target, text))
    }

    private fun clearSuggestions(keepFocus: Boolean = false) {
        if (!keepFocus) focusedTarget = null
        suggestionQueries.tryEmit(null)
        if (_state.value.suggestions != null) setState { it.copy(suggestions = null) }
    }

    @OptIn(FlowPreview::class)
    private fun observeSuggestionQueries() {
        viewModelScope.launch {
            suggestionQueries
                .debounce(AUTOCOMPLETE_DEBOUNCE_MS)
                .collectLatest { query ->
                    if (query == null) return@collectLatest
                    val items = try {
                        fetchSuggestions(query)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (focusedTarget != query.target) return@collectLatest
                    setState { it.copy(suggestions = Suggestions(query.target, items)) }
                }
        }
    }

    private suspend fun fetchSuggestions(query: SuggestionQuery): List<SuggestionItem> {
        val text = query.text.trim()
        val split = split(query.target.splitKey) ?: return emptyList()
        val items = when (query.target.kind) {
            SuggestionKind.DESCRIPTION ->
                repository.autocompleteDescriptions(text).map { SuggestionItem(it.id, it.name) }
            SuggestionKind.CATEGORY ->
                repository.autocompleteCategories(text).map { SuggestionItem(it.id, it.name) }
                    .also { found -> knownCategories += found.map { it.name } }
            SuggestionKind.TAG ->
                repository.autocompleteTags(text)
                    .also { found -> knownTags += found.map { it.name } }
                    .filter { suggestion -> split.tags.none { it.equals(suggestion.name, ignoreCase = true) } }
                    .map { SuggestionItem(it.id, it.name) }
            SuggestionKind.COUNTERPARTY -> {
                val form = _state.value.form
                val types = form.counterpartyTypes()
                if (types.isEmpty()) return emptyList()
                val found = repository.autocompleteCounterparties(text, types, server).map {
                    SuggestionItem(id = it.id, name = it.name, accountType = it.type, currency = it.currency)
                }
                found.forEach { item -> item.id?.let { knownCounterparties[it] = item } }
                val fitting = found.filter { form.counterpartyProblem(split.copy(counterparty = it.toAccountField()), server) == null }
                counterpartyRows(fitting, MAX_SUGGESTIONS)
            }
        }
        // Nothing to suggest when the only hit is exactly what is typed already. Case matters: the server looks
        // names up exactly (case-sensitive on PostgreSQL), so "Rohlik.cz" must stay visible for a typed "rohlik.cz".
        // So must a typed name of a loan: only the picked row says that the money goes there and not to a payee.
        val only = items.singleOrNull()
        val unpicked = only != null && isLiabilityType(only.accountType) && only.id != split.counterparty.id
        if (only?.name == text && !unpicked) return emptyList()
        return items.take(MAX_SUGGESTIONS)
    }

    // ---- Account picker ----

    override fun onOpenAccountPicker(target: PickerTarget) {
        val state = _state.value
        if (!state.isLoaded || state.saving || !state.form.isFullyEditable) return
        if (target == PickerTarget.DESTINATION && state.form.type != TransactionType.TRANSFER) return
        clearSuggestions()
        setState { it.copy(picker = AccountPickerState(target = target)) }
        searchAccounts(immediate = true)
    }

    override fun onAccountPickerQueryChange(query: String) {
        setState { state -> state.copy(picker = state.picker?.copy(query = query)) }
        searchAccounts(immediate = false)
    }

    override fun onAccountPickerRetry() = searchAccounts(immediate = true)

    private fun searchAccounts(immediate: Boolean) {
        pickerJob?.cancel()
        pickerJob = viewModelScope.launch {
            if (!immediate) delay(AUTOCOMPLETE_DEBOUNCE_MS)
            val picker = _state.value.picker ?: return@launch
            setState { state ->
                val current = state.picker ?: return@setState state
                val keepOld = current.results is LoadState.Success
                state.copy(
                    picker = current.copy(
                        results = if (keepOld) current.results else LoadState.Loading,
                        searching = keepOld,
                    ),
                )
            }
            val form = _state.value.form
            val types = form.accountTypesFor(picker.target)
            val results: LoadState<List<AccountSuggestion>> = try {
                val accounts = repository.autocompleteAccounts(picker.query, types).distinctBy { it.id }
                LoadState.Success(
                    if (picker.target == PickerTarget.DESTINATION) {
                        accounts.filter { it.id != form.asset.id }
                    } else {
                        accounts
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LoadState.Error(e)
            }
            setState { state ->
                val current = state.picker
                if (current == null || current.target != picker.target || current.query != picker.query) {
                    state
                } else {
                    state.copy(picker = current.copy(results = results, searching = false, resultsQuery = picker.query))
                }
            }
        }
    }

    override fun onAccountPick(target: PickerTarget, account: AccountSuggestion) = chooseAccount(target, account.toAccountField())

    /**
     * The account the user created from the empty picker of [target] becomes the chosen one; the rest of the form stays
     * as it was. One the picker would not offer is left out and the user is told: it exists, but not for this field.
     */
    fun onAccountCreated(target: PickerTarget, accountId: String) {
        viewModelScope.launch {
            // After a process death the form is only being restored.
            loadJob?.join()
            val field = try {
                repository.account(accountId).toAccountField()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The account exists and the picker offers it.
                _events.send(EditorEvent.Failure(e))
                return@launch
            }
            if (field.type in _state.value.form.accountTypesFor(target)) {
                chooseAccount(target, field)
            } else {
                _events.send(EditorEvent.Message(R.string.editor_new_account_not_fitting, long = true))
            }
        }
    }

    private fun chooseAccount(target: PickerTarget, field: AccountField) {
        pickerJob?.cancel()
        setState { state ->
            if (!state.isLoaded || state.saving) return@setState state.copy(picker = null)
            val cleared = if (target == PickerTarget.ASSET) EditorField.ASSET else EditorField.DESTINATION
            state.copy(
                form = state.form.withPickedAccount(target, field),
                picker = null,
                serverErrors = state.serverErrors.filterKeys {
                    it.field != cleared && it.field != EditorField.FOREIGN_AMOUNT && it.field != EditorField.FOREIGN_CURRENCY
                },
            )
        }
    }

    override fun onAccountPickerDismiss() {
        pickerJob?.cancel()
        setState { state ->
            val target = state.picker?.target ?: return@setState state
            val key = FieldKey(if (target == PickerTarget.ASSET) EditorField.ASSET else EditorField.DESTINATION)
            state.copy(picker = null, touched = state.touched + key)
        }
    }

    override fun onSwapTransferAccounts() {
        updateForm(FieldKey(EditorField.ASSET), FieldKey(EditorField.DESTINATION)) { it.withSwappedAccounts() }
    }

    // ---- Save ----

    override fun onSave() {
        val state = _state.value
        if (!state.isLoaded || state.saving || state.scanningReceipt || state.parsingSentence ||
            state.preparingAttachments > 0
        ) {
            return
        }
        clearSuggestions()
        // Commit tags still being typed so they are not lost.
        val typed = state.form.copy(
            splits = state.form.splits.map { split ->
                if (split.tagInput.isBlank()) split else split.copy(tags = mergeTags(split.tags, parseTagInput(split.tagInput)), tagInput = "")
            },
        )
        // Sent before without an answer: it stays as it was. The payee it has created may be known by now, but with its id
        // instead of the name it would be another transaction.
        val checked = if (attemptOf(draftOf(typed)) != null) typed else typed.withExistingNames(knownCounterparties.values, knownCategories, knownTags)
        val local = checked.validate(state.assetCurrency, server, original)
        if (local.isNotEmpty()) {
            setState { it.copy(form = checked, touched = it.touched + local.keys) }
            _events.trySend(EditorEvent.Message(R.string.editor_fix_errors))
            return
        }
        val form = checked.withoutReplaced()
        // The date stays from now on: a save whose outcome is unknown is found again only by the same transaction.
        setState { it.copy(form = form.copy(dateChosen = true), saving = true, serverErrors = emptyMap()) }
        viewModelScope.launch {
            val saved = try {
                val draft = draftOf(form)
                if (mode == EditorMode.EDIT) {
                    repository.updateTransaction(requireNotNull(transactionId), draft)
                } else {
                    create(draft)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.Validation) {
                val mapped = form.mapServerErrors(e.fieldErrors)
                setState { it.copy(saving = false, serverErrors = mapped.fields) }
                when {
                    mapped.unmapped.isNotEmpty() ->
                        _events.send(EditorEvent.Failure(FireflyException.Validation(e.message.orEmpty(), mapped.unmapped)))
                    mapped.fields.isNotEmpty() -> _events.send(EditorEvent.Message(R.string.editor_fix_errors))
                    else -> _events.send(EditorEvent.Failure(e))
                }
                return@launch
            } catch (e: Exception) {
                setState { it.copy(saving = false) }
                if (mode != EditorMode.EDIT && e is FireflyException && e.writeOutcomeUnknown) {
                    // What was sent is kept in [unanswered], so saving it again is safe.
                    _events.send(EditorEvent.Message(R.string.editor_save_outcome_unknown, long = true))
                } else {
                    _events.send(EditorEvent.Failure(e))
                }
                return@launch
            }
            // Stay in the saving state: the screen closes now and must not allow a second save.
            unanswered.clear()
            baseline = form
            setState { it.copy(dirty = false) }
            finishSave(saved)
        }
    }

    private fun draftOf(form: EditorForm): TransactionDraft {
        val loaded = baseline
        return form.toDraft(
            dateTime = form.dateTime(original = original?.date, originalDate = loaded?.date, originalTime = loaded?.time),
            assetCurrency = form.asset.currency ?: _state.value.primaryCurrency,
            dateOnly = form.isDateOnly(original?.date, loaded?.date, loaded?.time),
            stored = original,
        )
    }

    /**
     * Creates the transaction, or repeats the attempt of the same one nobody answered. What is sent is kept before it
     * leaves, so that also the end of the process meanwhile leaves no doubt. A refused one stored nothing, but what the
     * earlier attempt did is still open.
     */
    private suspend fun create(draft: TransactionDraft): TransactionGroup {
        val earlier = attemptOf(draft)
        try {
            return repository.createTransaction(draft, earlier) { keepAttempt(draft, it) }
        } catch (e: FireflyException) {
            if (!e.writeOutcomeUnknown) keepAttempt(draft, earlier)
            throw e
        }
    }

    /**
     * After the transaction was stored: uploads the pending files one by one to the form's FIRST split, then closes
     * the editor. Failed uploads never resend the transaction; the user is told how many files are missing first.
     */
    private suspend fun finishSave(saved: TransactionGroup) {
        val uploads = _state.value.attachmentsToUpload
        val failed = uploadAttachments(
            attachments = attachments,
            journalId = attachmentTargetJournal(saved, _state.value.form.splits.firstOrNull()?.journalId),
            files = uploads,
        ) { current, total ->
            setState { it.copy(upload = UploadProgress(current = current, total = total)) }
        }
        cleanUpSessionFiles()
        if (failed > 0) {
            setState {
                it.copy(
                    upload = null,
                    pendingAttachments = emptyList(),
                    uploadFailure = UploadFailure(transactionId = saved.id, failed = failed, total = uploads.size),
                )
            }
        } else {
            setState { it.copy(upload = null, pendingAttachments = emptyList()) }
            _events.send(EditorEvent.Saved(saved.id))
        }
    }

    override fun onUploadFailureAcknowledged() {
        val failure = _state.value.uploadFailure ?: return
        setState { it.copy(uploadFailure = null) }
        _events.trySend(EditorEvent.Saved(failure.transactionId))
    }

    // ---- Receipts ----

    /** "Skrýt tip": the AI tip is hidden at once and for good (stored in the app settings). */
    fun onAiTipDismissed() {
        setState { it.copy(aiTipDismissed = true) }
        viewModelScope.launch {
            try {
                settingsRepository.setAiTipDismissed(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not stored: the tip comes back in the next editor.
            }
        }
    }

    /** Gives the consent to send receipt photos to Google (asked before the first scan). */
    fun onAiConsentGiven() {
        // Shown at once: the settings flow follows when DataStore has written it.
        setState { state -> state.copy(ai = state.ai?.copy(consentGiven = true)) }
        viewModelScope.launch {
            try {
                ai.setConsent(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not stored: the dialog is shown again next time.
            }
        }
    }

    /**
     * Gives the separate consent to send typed or dictated sentences (with the names of accounts, categories and
     * budgets) to Google; asked before the first "Vyplnit" or dictation. The receipt consent stays as it was.
     */
    fun onTextEntryConsentGiven() {
        // Shown at once: the settings flow follows when DataStore has written it.
        setState { state -> state.copy(ai = state.ai?.copy(textEntryConsentGiven = true)) }
        viewModelScope.launch {
            try {
                ai.setTextEntryConsent(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not stored: the dialog is shown again next time.
            }
        }
    }

    /** A receipt photo from the camera ([photo] is the full-size camera file; it is deleted after downscaling). */
    fun onReceiptPhotoTaken(photo: File) {
        sessionFiles += photo
        startScan(original = photo) { files.uriFor(photo) }
    }

    /** A receipt image from the photo picker (read at once: the picker's grant does not outlive the process). */
    fun onReceiptImagePicked(uri: Uri) = startScan(original = null) { uri }

    /** Downscales the image from [source], reads it with the AI and fills the form. [original] is deleted. */
    private fun startScan(original: File?, source: () -> Uri) {
        val state = _state.value
        // One AI fill at a time: the undo keeps only the form before the last one.
        if (state.saving || state.scanningReceipt || state.parsingSentence) {
            original?.let(::discardFile)
            return
        }
        clearSuggestions()
        val token = ++scanToken
        setState { it.copy(scanningReceipt = true, receiptResult = null) }
        scanJob = viewModelScope.launch {
            var jpeg: File? = null
            var applied = false
            try {
                val image = files.downscaledJpeg(source(), maxEdge = RECEIPT_MAX_EDGE)
                jpeg = image
                sessionFiles += image
                original?.let(::discardFile)
                val bytes = withContext(Dispatchers.IO) { image.readBytes() }
                // After a process death the photo can arrive while the edited transaction is still loading.
                val loaded = _state.first { it.load !is LoadState.Loading }
                if (!loaded.isLoaded || loaded.saving) return@launch
                val scan = ai.scanReceipt(
                    document = bytes,
                    categories = categoryNames(),
                    preferredCurrency = loaded.assetCurrency?.code,
                )
                val counterpartyType = receiptCounterpartyType(_state.value.form.type)
                val suggestions = if (counterpartyType != null) {
                    accountSuggestions(scan.merchant, counterpartyType)
                } else {
                    emptyList()
                }
                val counterparty = receiptCounterparty(scan.merchant, suggestions)
                applied = applyScan(scan, counterparty, image, bytes.size.toLong())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(receiptErrorMessage(e))
            } finally {
                if (!applied) jpeg?.let(::discardFile)
                original?.let(::discardFile)
                // A cancelled scan already reset the state (and a newer one may run meanwhile).
                if (token == scanToken) setState { it.copy(scanningReceipt = false) }
            }
        }
    }

    /** Names of the user's categories the AI may choose from (empty when they cannot be loaded). */
    private suspend fun categoryNames(): List<String> = try {
        repository.autocompleteCategories("")
            .map { it.name.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .also { knownCategories += it }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    /** Existing expense/revenue accounts named like the merchant (empty on errors: the name is used as typed). */
    private suspend fun accountSuggestions(merchant: String?, type: String): List<AccountSuggestion> {
        val name = merchant?.trim()?.ifEmpty { null } ?: return emptyList()
        return try {
            repository.autocompleteAccounts(name, listOf(type)).also { found ->
                found.forEach { knownCounterparties[it.id] = SuggestionItem(it.id, it.name, it.type, it.currency) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Fills the form from [scan] (remembering the form before it for undo) and adds the receipt photo [jpeg] as a
     * pending attachment, replacing the photo of an earlier scan. False when the editor can no longer take it.
     */
    private fun applyScan(scan: ReceiptScan, counterparty: AccountField?, jpeg: File, size: Long): Boolean {
        val current = _state.value
        if (!current.isLoaded || current.saving) return false
        val before = current.form
        val replaced = current.pendingAttachments.filter { it.isReceipt }
        val photoId = ++attachmentCounter
        setState { state ->
            val currency = state.assetCurrency
            val form = state.form.withReceipt(scan, counterparty, currency?.decimals ?: 2, currency?.code)
            val cleared = receiptFilledFields(state.form.splits.first().key)
            val photo = PendingAttachment(
                id = photoId,
                file = jpeg,
                name = receiptAttachmentName(scan.date ?: form.date),
                mime = JPEG_MIME,
                size = size,
                isReceipt = true,
            )
            state.copy(
                form = form,
                serverErrors = state.serverErrors.filterKeys { it !in cleared },
                receiptResult = receiptResultOf(scan, form, currency?.code),
                pendingAttachments = state.pendingAttachments.filterNot { it.isReceipt } + photo,
                attachReceipt = true,
            )
        }
        beforeScan = before
        replaced.forEach { discardFile(it.file) }
        return true
    }

    // ---- "Vytěžit": reading an attachment with the AI ----

    /**
     * "Vytěžit" on a pending attachment (an image or a PDF; the screen asked for the receipt consent first): sends it
     * to the AI (an image downscaled to a JPEG, a PDF as it is) and fills the form like a receipt; "Vrátit" undoes it.
     * The attachment itself stays as it is.
     */
    fun onScanAttachment(id: Long) {
        val state = _state.value
        if (state.saving || state.scanningReceipt || state.parsingSentence) return
        val item = state.pendingAttachments.firstOrNull { it.id == id } ?: return
        val kind = scannableKind(item.mime) ?: return
        clearSuggestions()
        val token = ++scanToken
        setState { it.copy(scanningReceipt = true, scanningAttachmentId = id, receiptResult = null) }
        scanJob = viewModelScope.launch {
            var jpeg: File? = null
            try {
                val (bytes, mime) = when (kind) {
                    ScannableKind.IMAGE -> {
                        val image = files.downscaledJpeg(files.uriFor(item.file), maxEdge = RECEIPT_MAX_EDGE)
                        jpeg = image
                        withContext(Dispatchers.IO) { image.readBytes() } to AiRepository.RECEIPT_JPEG
                    }
                    ScannableKind.PDF -> withContext(Dispatchers.IO) { item.file.readBytes() } to AiRepository.RECEIPT_PDF
                }
                val loaded = _state.first { it.load !is LoadState.Loading }
                if (!loaded.isLoaded || loaded.saving) return@launch
                val scan = ai.scanReceipt(
                    document = bytes,
                    categories = categoryNames(),
                    preferredCurrency = loaded.assetCurrency?.code,
                    mimeType = mime,
                )
                val counterpartyType = receiptCounterpartyType(_state.value.form.type)
                val suggestions = counterpartyType?.let { accountSuggestions(scan.merchant, it) }.orEmpty()
                fillFromScan(scan, receiptCounterparty(scan.merchant, suggestions))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(receiptErrorMessage(e))
            } finally {
                jpeg?.delete()
                if (token == scanToken) setState { it.copy(scanningReceipt = false, scanningAttachmentId = null) }
            }
        }
    }

    /** Fills the form from [scan] (remembering the form before it for undo) without touching the attachments. */
    private fun fillFromScan(scan: ReceiptScan, counterparty: AccountField?) {
        val current = _state.value
        if (!current.isLoaded || current.saving) return
        val before = current.form
        setState { state ->
            val currency = state.assetCurrency
            val form = state.form.withReceipt(scan, counterparty, currency?.decimals ?: 2, currency?.code)
            val cleared = receiptFilledFields(state.form.splits.first().key)
            state.copy(
                form = form,
                serverErrors = state.serverErrors.filterKeys { it !in cleared },
                receiptResult = receiptResultOf(scan, form, currency?.code),
            )
        }
        beforeScan = before
    }

    override fun onReceiptScanCancel() {
        scanToken++
        scanJob?.cancel()
        scanJob = null
        setState { it.copy(scanningReceipt = false, scanningAttachmentId = null) }
    }

    override fun onReceiptUndo() {
        val before = beforeScan ?: return
        if (!_state.value.isLoaded || _state.value.saving) return
        beforeScan = null
        clearSuggestions()
        // The receipt photo stays (its switch decides): a misread receipt is still a valid document.
        setState { it.copy(form = before.onCurrentDay(it.pendingAttachments), receiptResult = null, serverErrors = emptyMap()) }
    }

    override fun onReceiptResultDismiss() {
        beforeScan = null
        setState { it.copy(receiptResult = null) }
    }

    override fun onAttachReceiptChange(attach: Boolean) = setState { it.copy(attachReceipt = attach) }

    // ---- "Zadat větou" ----

    override fun onSentenceChange(text: String) {
        // One sentence: a line break (Enter on keyboards that ignore "Done") would only confuse the AI.
        val clean = text.replace('\n', ' ').replace('\r', ' ')
        setState { it.copy(sentence = clean) }
        savedState?.set(SENTENCE_KEY, clean)
    }

    /** The speech recognizer's transcript replaces the text; the user checks it before tapping "Vyplnit". */
    fun onSentenceRecognized(text: String) = onSentenceChange(text.trim())

    /**
     * "Vyplnit" (the screen asked for the text-entry consent first): sends the sentence with the names of the active own
     * accounts, categories and budgets to the AI and fills the form from the answer. Nothing is saved.
     */
    fun onSentenceSubmit() {
        val state = _state.value
        val text = state.sentence.trim()
        if (!state.canFillFromSentence) return
        clearSuggestions()
        val token = ++sentenceToken
        setState { it.copy(parsingSentence = true, receiptResult = null) }
        sentenceJob = viewModelScope.launch {
            try {
                val input = loadSentenceInput()
                val parsed = ai.parseTransaction(text, input.context)
                // The counterparty is looked up among the accounts of the type the form will have.
                val type = parsedTransactionType(parsed.type) ?: _state.value.form.type
                val counterpartyType = receiptCounterpartyType(type)
                val counterparty = if (counterpartyType != null) {
                    receiptCounterparty(parsed.counterparty, accountSuggestions(parsed.counterparty, counterpartyType))
                } else {
                    null
                }
                val tags = matchSentenceTags(parsed.tags, existingTags(parsed.tags))
                if (token == sentenceToken) applySentence(parsed, input, counterparty, tags)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == sentenceToken) _events.send(sentenceErrorMessage(e))
            } finally {
                // A cancelled fill already reset the state (and a newer one may run meanwhile).
                if (token == sentenceToken) setState { it.copy(parsingSentence = false) }
            }
        }
    }

    override fun onSentenceCancel() {
        sentenceToken++
        sentenceJob?.cancel()
        sentenceJob = null
        setState { it.copy(parsingSentence = false) }
    }

    /** What a sentence is read with, and what its answer is resolved against. */
    private class SentenceInput(
        val context: TransactionParseContext,
        /** Active own accounts (asset and liability) as form fields, matched by name. */
        val ownAccounts: List<AccountField>,
        val categories: List<String>,
        val budgets: List<Suggestion>,
    )

    /**
     * Loads the names sent with the sentence. Lists that cannot be loaded are sent empty (the AI then leaves those
     * fields out) rather than failing the whole fill.
     */
    private suspend fun loadSentenceInput(): SentenceInput = coroutineScope {
        val accounts = listOf(AccountListType.ASSET, AccountListType.LIABILITIES).map { type ->
            async { accountsOrEmpty(type) }
        }
        val categories = async { categoryNames() }
        val budgets = async { budgetsOrCurrent() }
        val defaultAccountId = async {
            try {
                settingsRepository.settings.first().defaultAccountId
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val currencyCode = async { primaryCurrencyCode() }
        val own = ownSentenceAccounts(accounts.awaitAll().flatten())
        val budgetList = budgets.await()
        val categoryList = categories.await()
        val context = sentenceParseContext(
            today = LocalDate.now(),
            ownAccounts = own,
            categories = categoryList,
            budgets = budgetList,
            // The account already in the form (navigation, default, user's pick) wins over the settings default.
            preferredAccountIds = listOf(_state.value.form.asset.id, initialAccountId, defaultAccountId.await()),
            currencyCode = currencyCode.await(),
        )
        SentenceInput(
            context = context,
            ownAccounts = own.map { it.toAccountField() },
            categories = categoryList,
            budgets = budgetList,
        )
    }

    private suspend fun accountsOrEmpty(type: AccountListType): List<Account> = try {
        repository.accounts(type)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    /** Active budgets (also refreshes the dropdown); the ones already loaded when the server cannot be reached. */
    private suspend fun budgetsOrCurrent(): List<Suggestion> = try {
        repository.autocompleteBudgets("").also { budgets -> setState { it.copy(budgets = budgets) } }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        _state.value.budgets
    }

    private suspend fun primaryCurrencyCode(): String? {
        _state.value.primaryCurrency?.let { return it.code }
        return try {
            repository.primaryCurrency().also { currency -> setState { it.copy(primaryCurrency = currency) } }.code
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Existing tags whose names contain the proposed ones (empty on errors: unknown tags are then left out). */
    private suspend fun existingTags(proposed: List<String>): List<String> {
        val queries = proposed.map { it.trim() }.filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(MAX_SENTENCE_TAGS)
        if (queries.isEmpty()) return emptyList()
        return coroutineScope {
            queries.map { query ->
                async {
                    try {
                        repository.autocompleteTags(query).map { it.name }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll().flatten().distinct().also { knownTags += it }
        }
    }

    /** Fills the form from [parsed] and remembers the form before it for undo. */
    private fun applySentence(
        parsed: ParsedTransaction,
        input: SentenceInput,
        counterparty: AccountField?,
        tags: SentenceTags,
    ) {
        val current = _state.value
        if (!current.isLoaded || current.saving) return
        val before = current.form
        setState { state ->
            val form = state.form.withParsedSentence(
                parsed = parsed,
                ownAccounts = input.ownAccounts,
                counterparty = counterparty,
                categories = input.categories,
                budgets = input.budgets,
                tags = tags.kept,
                fallbackCurrency = state.primaryCurrency,
            )
            val cleared = sentenceFilledFields(state.form.splits.first().key)
            state.copy(
                form = form,
                serverErrors = state.serverErrors.filterKeys { it !in cleared },
                receiptResult = sentenceResultOf(parsed, tags.skipped, form, state.primaryCurrency),
            )
        }
        beforeScan = before
    }

    // ---- Attachments ----

    /** A document from the picker: copied into the cache at once (the grant may not outlive the process). */
    fun onAttachmentPicked(uri: Uri) = prepareAttachment {
        val cached = files.copyToCache(uri)
        sessionFiles += cached.file
        if (!isAllowedAttachmentMime(cached.mime, files.attachmentMimeTypes)) {
            discardFile(cached.file)
            _events.send(EditorEvent.Message(R.string.editor_attachment_type_not_allowed, long = true))
            return@prepareAttachment null
        }
        PendingAttachment(
            id = ++attachmentCounter,
            file = cached.file,
            name = cached.displayName,
            mime = cached.mime,
            size = cached.size,
        )
    }

    /** A photo taken as an attachment: downscaled (EXIF orientation applied, location data dropped). */
    fun onAttachmentPhotoTaken(photo: File) {
        if (_state.value.saving) {
            photo.delete()
            return
        }
        sessionFiles += photo
        prepareAttachment {
            try {
                val jpeg = files.downscaledJpeg(files.uriFor(photo), maxEdge = ATTACHMENT_PHOTO_MAX_EDGE)
                sessionFiles += jpeg
                PendingAttachment(
                    id = ++attachmentCounter,
                    file = jpeg,
                    name = attachmentPhotoName(LocalDateTime.now()),
                    mime = JPEG_MIME,
                    size = withContext(Dispatchers.IO) { jpeg.length() },
                )
            } finally {
                discardFile(photo)
            }
        }
    }

    // ---- Transaction templates ----

    /** A template picked in the editor ("Šablony"): fills the form; "Vrátit" restores it. */
    override fun onTemplatePick(id: String) {
        val template = _state.value.templates.firstOrNull { it.id == id } ?: return
        applyTemplate(template)
    }

    /**
     * A template requested from outside (a shortcut pinned to the home screen): applied once the default account has
     * been preselected; a template that no longer exists leaves an empty form with a message.
     */
    fun onTemplateRequest(id: String) {
        viewModelScope.launch {
            withTimeoutOrNull(PREFILL_WAIT_MS) {
                accountSettled.await()
                primaryCurrencySettled.await()
            }
            val template = try {
                templates?.template(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (template == null) {
                _events.send(EditorEvent.Message(R.string.templates_missing, long = true))
            } else {
                applyTemplate(template)
            }
        }
    }

    private fun applyTemplate(template: TransactionTemplate) {
        val current = _state.value
        if (!current.isLoaded || current.saving || current.applyingTemplate || current.form.isSplit) return
        if (!current.form.isFullyEditable || current.mode == EditorMode.EDIT) return
        clearSuggestions()
        setState { it.copy(applyingTemplate = true) }
        viewModelScope.launch {
            try {
                val resolved = resolveTemplate(template)
                val state = _state.value
                if (!state.isLoaded || state.saving || state.form.isSplit) return@launch
                val before = state.form
                setState {
                    val cleared = templateFilledFields(it.form.splits.first().key)
                    it.copy(
                        form = it.form.withTemplate(resolved, it.primaryCurrency),
                        serverErrors = it.serverErrors.filterKeys { key -> key !in cleared },
                        receiptResult = null,
                    )
                }
                beforeScan = before
                _events.send(EditorEvent.TemplateApplied(template.name, resolved.missing))
            } finally {
                setState { it.copy(applyingTemplate = false) }
            }
        }
    }

    /**
     * What [template]'s ids and names still point to. Saving by name makes the server create what does not exist, so
     * everything is checked: the own accounts (active asset or liability accounts), the counterparty (a gone one is
     * kept by name, which creates a new account on save, and the user is told), the category, the active budget (by
     * id: it may have been renamed) and the tags; what no longer exists is left out and [ResolvedTemplate.missing]
     * says so. When the server cannot be asked, the stored values are kept (saving then fails anyway).
     */
    private suspend fun resolveTemplate(template: TransactionTemplate): ResolvedTemplate {
        var missing = false
        val asset = template.assetAccountId?.let { id ->
            ownAccount(id, template.assetAccountName) ?: null.also { missing = true }
        }
        val other = if (template.type == TransactionType.TRANSFER) {
            template.otherAccountId?.let { id -> ownAccount(id, template.otherAccountName) ?: null.also { missing = true } }
        } else {
            counterpartyOf(template)?.also { (_, gone) -> if (gone) missing = true }?.first
        }
        val category = template.categoryName?.let { name ->
            lookup(fallback = name) {
                repository.autocompleteCategories(name).firstOrNull { it.name.equals(name, ignoreCase = true) }?.name
            } ?: null.also { missing = true }
        }
        val budget = template.budgetId?.takeIf { template.type == TransactionType.WITHDRAWAL }?.let { id ->
            lookup(fallback = Suggestion(id, template.budgetName.orEmpty())) {
                val today = LocalDate.now()
                repository.budgets(today, today).firstOrNull { it.id == id && it.active }?.let { Suggestion(it.id, it.name) }
            } ?: null.also { missing = true }
        }
        val tags = if (template.tags.isEmpty()) {
            emptyList()
        } else {
            lookup(fallback = template.tags) {
                val existing = repository.tags().map { it.name }
                template.tags.mapNotNull { tag -> existing.firstOrNull { it.equals(tag, ignoreCase = true) } }
            }.orEmpty().also { if (it.size < template.tags.size) missing = true }
        }
        return ResolvedTemplate(template, asset, other, category, budget, tags, missing)
    }

    /** [find]'s answer; [fallback] when the server cannot be asked (offline, an error). */
    private suspend fun <T> lookup(fallback: T, find: suspend () -> T?): T? = try {
        find()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        fallback
    }

    /**
     * The active asset or liability account [id]; null when it was deleted or is inactive. When the server cannot be
     * asked, the stored account ([name]) is kept.
     */
    private suspend fun ownAccount(id: String, name: String?): AccountField? = try {
        repository.account(id).takeIf { it.active && (it.type == AccountType.ASSET || it.type == AccountType.LIABILITY) }
            ?.toAccountField()
    } catch (e: CancellationException) {
        throw e
    } catch (_: FireflyException.NotFound) {
        null
    } catch (_: Exception) {
        name?.let { AccountField(text = it, id = id, type = API_TYPE_ASSET) }
    }

    /** The counterparty and whether it is gone (kept by name only: the server will create it again). */
    private suspend fun counterpartyOf(template: TransactionTemplate): Pair<AccountField, Boolean>? {
        val name = template.otherAccountName?.takeIf { it.isNotBlank() }
        val id = template.otherAccountId ?: return name?.let { AccountField(text = it) to false }
        return try {
            val account = repository.account(id).takeIf { it.active }
            account?.toAccountField()?.let { it to false } ?: name?.let { AccountField(text = it) to true }
        } catch (e: CancellationException) {
            throw e
        } catch (_: FireflyException.NotFound) {
            name?.let { AccountField(text = it) to true }
        } catch (_: Exception) {
            name?.let { AccountField(text = it, id = id) to false }
        }
    }

    // ---- A payment read from a notification ----

    /**
     * Fills a new transaction from a payment notification: the amount (in another currency than the account's, the
     * foreign amount and its currency instead), the payee and the description, the date and the time. Nothing is
     * saved; the user picks the account and category and saves.
     */
    fun onPrefill(prefill: TransactionPrefill) {
        viewModelScope.launch {
            // Its currency decides between the amount and the foreign amount: wait for the own account (the default one
            // is preselected from the server) and the primary currency, a few seconds at most.
            withTimeoutOrNull(PREFILL_WAIT_MS) {
                accountSettled.await()
                primaryCurrencySettled.await()
            }
            applyPrefill(prefill)
        }
    }

    private fun applyPrefill(prefill: TransactionPrefill) {
        val state = _state.value
        if (!state.isLoaded || state.saving) return
        val split = state.form.splits.firstOrNull() ?: return
        val amount = prefill.amount.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return
        val text = prefillAmountText(amount, decimalSeparator())
        if (isForeignPrefill(prefill.currency, state.assetCurrency?.code)) {
            onForeignAmountChange(split.key, text)
            prefill.currency?.let { onForeignCurrencyChange(split.key, it) }
        } else {
            onAmountChange(split.key, text)
        }
        prefill.payee?.takeIf { it.isNotBlank() }?.let { payee ->
            onCounterpartyChange(split.key, payee)
            onDescriptionChange(split.key, payee)
        }
        prefill.at?.let { millis ->
            val at = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
            onDateChange(at.toLocalDate())
            onTimeChange(at.toLocalTime().truncatedTo(ChronoUnit.MINUTES))
        }
        // Filled, not typed: no autocomplete list pops up over the form.
        clearSuggestions()
    }

    // ---- Content shared from another app ----

    /**
     * A shared file kept as an attachment ([file] is MainActivity's cache copy). An image of a type Firefly III does not
     * take (HEIC) becomes a JPEG; other types it does not take, and unknown ones, are refused with a message.
     *
     * With [extract] (the AI is set up) an image or a PDF is then read like "Vytěžit" on it: at once with the receipt
     * consent, otherwise the screen asks for it ([EditorEvent.AskExtractConsent]). Attached first, the file stays
     * when the reading is declined, cancelled or fails, and across a process death.
     */
    fun onSharedFileAttached(file: File, name: String, mime: String?, extract: Boolean = false) {
        if (_state.value.saving) {
            file.delete()
            return
        }
        sessionFiles += file
        val onAdded: suspend (PendingAttachment) -> Unit = { item ->
            if (extract && scannableKind(item.mime) != null) {
                if (_state.value.ai?.consentGiven == true) {
                    onScanAttachment(item.id)
                } else {
                    _events.send(EditorEvent.AskExtractConsent(item.id))
                }
            }
        }
        prepareAttachment(onAdded) {
            when {
                isAllowedSharedMime(mime, files.attachmentMimeTypes) -> PendingAttachment(
                    id = ++attachmentCounter,
                    file = file,
                    name = name,
                    mime = mime,
                    size = withContext(Dispatchers.IO) { file.length() },
                )
                mime?.startsWith("image/") == true -> try {
                    val jpeg = files.downscaledJpeg(files.uriFor(file), maxEdge = ATTACHMENT_PHOTO_MAX_EDGE)
                    sessionFiles += jpeg
                    PendingAttachment(
                        id = ++attachmentCounter,
                        file = jpeg,
                        name = jpegNameOf(name),
                        mime = JPEG_MIME,
                        size = withContext(Dispatchers.IO) { jpeg.length() },
                    )
                } finally {
                    discardFile(file)
                }
                else -> {
                    discardFile(file)
                    _events.send(EditorEvent.Message(R.string.editor_attachment_type_not_allowed, long = true))
                    null
                }
            }
        }
    }

    /** Shared text without the AI: kept in the notes of the first split (appended to what is already there). */
    fun onSharedTextToNotes(text: String) {
        val split = _state.value.form.splits.firstOrNull() ?: return
        val notes = listOf(split.notes.trim(), text.trim()).filter { it.isNotEmpty() }.joinToString("\n\n")
        onNotesChange(split.key, notes)
    }

    private fun prepareAttachment(
        onAdded: suspend (PendingAttachment) -> Unit = {},
        block: suspend () -> PendingAttachment?,
    ) {
        if (_state.value.saving) return
        setState { it.copy(preparingAttachments = it.preparingAttachments + 1) }
        viewModelScope.launch {
            try {
                val item = block()
                if (item != null) {
                    if (_state.value.saving) {
                        discardFile(item.file)
                    } else {
                        setState { it.copy(pendingAttachments = it.pendingAttachments + item) }
                        onAdded(item)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(attachmentErrorMessage(e))
            } finally {
                setState { it.copy(preparingAttachments = (it.preparingAttachments - 1).coerceAtLeast(0)) }
            }
        }
    }

    override fun onRemoveAttachment(id: Long) {
        val item = _state.value.pendingAttachments.firstOrNull { it.id == id } ?: return
        if (_state.value.saving) return
        setState { state -> state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.id == id }) }
        discardFile(item.file)
    }

    // ---- Cache files ----

    /**
     * Deletes a cache file of this editor right away. Unlinking one file is cheap, and unlike a background job it
     * also happens while the ViewModel is being cleared.
     */
    private fun discardFile(file: File) {
        sessionFiles -= file
        file.delete()
    }

    /** After the upload: deletes this editor's files and stale ones of earlier sessions (none is needed any more). */
    private suspend fun cleanUpSessionFiles() {
        val done = sessionFiles.toList()
        sessionFiles.clear()
        withContext(Dispatchers.IO) {
            done.forEach { it.delete() }
            try {
                files.cleanCache(keep = emptySet())
            } catch (_: Exception) {
                // Stale files are tried again after the next save.
            }
        }
    }

    override fun onCleared() {
        scanJob?.cancel()
        sentenceJob?.cancel()
        // Closed without saving (or during the upload): drop the copies; a few small files, so done right here.
        val leftovers = sessionFiles.toList()
        sessionFiles.clear()
        leftovers.forEach { it.delete() }
    }

    private companion object {
        const val AUTOCOMPLETE_DEBOUNCE_MS = 300L
        const val MAX_SUGGESTIONS = 8
        const val MAX_CURRENCY_CODE_LENGTH = 10
        const val MAX_SPLITS = 50

        /** How long a prefill waits for the own account and the primary currency (offline the server never answers). */
        const val PREFILL_WAIT_MS = 5_000L
        const val JPEG_MIME = "image/jpeg"

        /** SavedStateHandle key of the snapshot provider and the key of the JSON inside its bundle. */
        const val SNAPSHOT_PROVIDER = "transactionEditorInput"
        const val SNAPSHOT_KEY = "snapshot"

        /** SavedStateHandle key of the "Zadat větou" text. */
        const val SENTENCE_KEY = "transactionEditorSentence"

        /** Tags of one sentence looked up on the server (each is one autocomplete call). */
        const val MAX_SENTENCE_TAGS = 5

        /** Long edge of the photo sent to the AI (and attached as the receipt), as in the AI spec. */
        const val RECEIPT_MAX_EDGE = 1600

        /** Photos taken as attachments stay readable as documents but are not full camera size. */
        const val ATTACHMENT_PHOTO_MAX_EDGE = 2560
    }
}
