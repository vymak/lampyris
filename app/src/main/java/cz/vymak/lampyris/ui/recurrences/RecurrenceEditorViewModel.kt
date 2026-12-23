package cz.vymak.lampyris.ui.recurrences

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.matching.isCashAccountName
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.domain.recurrence.MAX_SKIP
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.editor.autocompleteCounterparties
import cz.vymak.lampyris.ui.format.amountInputFilter
import cz.vymak.lampyris.ui.format.formatAmountPlain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay

/** Everything the editor UI can ask for. The ViewModel implements it; previews use a no-op object. */
@Stable
interface RecurrenceEditorActions {
    fun onRetryLoad()
    fun onSave()
    fun onTypeChange(type: TransactionType)
    fun onTitleChange(text: String)
    fun onAmountChange(text: String)
    fun onTransactionDescriptionChange(text: String)
    fun onOpenPicker(target: PickerTarget)
    fun onPickerQueryChange(query: String)
    fun onPickerRetry()
    /** [option] null = "Bez kategorie" / "Bez rozpočtu". */
    fun onPick(target: PickerTarget, option: PickerOption?)
    fun onPickerDismiss()
    fun onSwapAccounts()
    fun onTagInputChange(text: String)
    fun onTagCommit()
    fun onTagPick(tag: String)
    fun onTagRemove(tag: String)
    fun onFirstDateChange(date: LocalDate)
    fun onRepetitionTypeChange(type: RepetitionType)
    fun onWeekdayChange(day: DayOfWeek)
    fun onDayOfMonthChange(day: Int)
    fun onNthWeekChange(week: Int)
    fun onNthWeekdayChange(day: DayOfWeek)
    fun onYearlyDateChange(date: MonthDay)
    fun onSkipChange(skip: Int)
    fun onWeekendChange(weekend: WeekendHandling)
    fun onEndModeChange(mode: RecurrenceEndMode)
    fun onRepeatUntilChange(date: LocalDate)
    fun onRepetitionCountChange(text: String)
    fun onApplyRulesChange(value: Boolean)
    fun onActiveChange(value: Boolean)
    fun onNotesChange(text: String)
    /** Deletes the edited recurrence; call only after the user confirmed it. */
    fun onDeleteConfirmed()
}

sealed interface RecurrenceEditorEvent {
    data class Saved(val recurrenceId: String, val created: Boolean) : RecurrenceEditorEvent
    data object Deleted : RecurrenceEditorEvent
    data class Failure(val error: Throwable) : RecurrenceEditorEvent
    data class Message(@param:StringRes val res: Int) : RecurrenceEditorEvent
}

/**
 * State holder of [RecurrenceEditorScreen]: loads the recurrence to edit (only one repetition and one transaction are
 * editable in the app), keeps the form, searches accounts/categories/budgets/tags (debounced) and saves through
 * [ManagementRepository.createRecurrence] / [ManagementRepository.updateRecurrence]. The form is never reloaded
 * behind the user's back; what was typed survives a process death (see RecurrenceFormSnapshot.kt).
 */
class RecurrenceEditorViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val recurrenceId: String?,
    private val today: () -> LocalDate = { LocalDate.now() },
    /** What a new recurrence starts as; one of [RECURRENCE_TYPES]. */
    private val newType: TransactionType = TransactionType.WITHDRAWAL,
    /** See [RecurrenceEditorUiState.offline]. */
    private val offline: Boolean = false,
    /** Keeps the typed form across a process death. */
    private val savedState: SavedStateHandle? = null,
    /** The data is on a Firefly III server, not in the app's own ledger (the offline mode and the demo). */
    private val server: Boolean = false,
) : ViewModel(), RecurrenceEditorActions {

    private val isNew = recurrenceId == null

    /** What was typed before the system stopped the app; an existing recurrence takes it over once it is loaded. */
    private var pendingRestore: RecurrenceForm? = decodeRecurrenceForm(savedState?.get<String>(FORM_KEY))

    /** The form as loaded or initialised; the current form differs from it = unsaved changes. */
    private var baseline: RecurrenceForm? = null

    /** Stored values of the edited recurrence that the update must keep. */
    private var original: RecurrenceOriginal? = null

    private val _state = MutableStateFlow(derive(initialState()))
    val state: StateFlow<RecurrenceEditorUiState> = _state.asStateFlow()

    private val _events = Channel<RecurrenceEditorEvent>(Channel.BUFFERED)
    val events: Flow<RecurrenceEditorEvent> = _events.receiveAsFlow()

    private var loadJob: Job? = null
    private var pickerJob: Job? = null
    private var tagJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val currency = repository.primaryCurrency()
                setState { it.copy(primaryCurrency = currency) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Only the fallback currency symbol of the amount.
            }
        }
        if (!isNew) load()
    }

    private fun initialState(): RecurrenceEditorUiState {
        // A new recurrence must start in the future (the web UI enforces it too); tomorrow is the earliest.
        val form = RecurrenceForm(type = newType.takeIf { it in RECURRENCE_TYPES } ?: TransactionType.WITHDRAWAL, firstDate = today().plusDays(1))
        return if (isNew) {
            baseline = form
            RecurrenceEditorUiState(isNew = true, load = LoadState.Success(Unit), form = restoredFormOr(form), offline = offline)
        } else {
            RecurrenceEditorUiState(isNew = false, load = LoadState.Loading, form = form, offline = offline)
        }
    }

    // ---- Loading ----

    /** The form kept across a process death instead of [loaded] (once); [loaded] stays the baseline. */
    private fun restoredFormOr(loaded: RecurrenceForm): RecurrenceForm = (pendingRestore ?: loaded).also { pendingRestore = null }

    private fun load() {
        val id = recurrenceId ?: return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            setState { it.copy(load = LoadState.Loading) }
            try {
                val recurrence = management.recurrence(id)
                if (!recurrence.isEditableInApp) {
                    setState { it.copy(load = LoadState.Success(Unit), notEditable = true, originalTitle = recurrence.title) }
                    return@launch
                }
                val transaction = recurrence.transactions.single()
                val (source, destination) = coroutineScope {
                    val src = async { accountChoice(transaction.sourceId, transaction.sourceName) }
                    val dst = async { accountChoice(transaction.destinationId, transaction.destinationName) }
                    src.await() to dst.await()
                }
                val form = recurrence.toForm(source, destination)
                original = RecurrenceOriginal(
                    transactionId = transaction.id,
                    description = recurrence.description,
                    subscriptionId = transaction.subscriptionId,
                    currencyCode = transaction.currency?.code,
                    sourceId = transaction.sourceId,
                    destinationId = transaction.destinationId,
                )
                baseline = form
                val shown = restoredFormOr(form)
                val foreign = transaction.foreignAmount?.takeIf { it.signum() > 0 }?.let { amount ->
                    listOfNotNull(formatAmountPlain(amount), transaction.foreignCurrencyCode).joinToString(" ")
                }
                setState {
                    it.copy(
                        load = LoadState.Success(Unit),
                        form = shown,
                        originalCurrency = transaction.currency,
                        originalTitle = recurrence.title,
                        originalNotes = form.notes,
                        foreignAmountNote = foreign,
                        serverErrors = emptyMap(),
                        submitted = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState { it.copy(load = LoadState.Error(e)) }
            }
        }
    }

    /** Loads an account by id for its kind and currency; falls back to the name only when that fails. */
    private suspend fun accountChoice(id: String?, name: String?): AccountChoice? {
        if (id == null) return null
        return try {
            repository.account(id).toChoice()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            AccountChoice(
                id = id,
                name = name ?: id,
                kind = if (isCashAccountName(name)) AccountKind.CASH else AccountKind.OTHER,
                currency = null,
            )
        }
    }

    private fun Recurrence.toForm(source: AccountChoice?, destination: AccountChoice?): RecurrenceForm {
        val repetition = repetitions.single()
        val transaction = transactions.single()
        val decimals = transaction.currency?.decimals ?: 2
        val until = repeatUntil
        val count = nrOfRepetitions?.takeIf { it > 0 }
        val base = RecurrenceForm(
            type = type,
            title = title,
            amount = formatAmountPlain(transaction.amount, decimals),
            transactionDescription = transaction.description,
            descriptionFollowsTitle = false,
            source = source,
            destination = destination,
            category = transaction.categoryId?.let { NamedChoice(it, transaction.categoryName ?: it) },
            budget = if (type == TransactionType.WITHDRAWAL) {
                transaction.budgetId?.let { NamedChoice(it, transaction.budgetName ?: it) }
            } else {
                null
            },
            tags = transaction.tags.filter { it.isNotBlank() },
            firstDate = firstDate,
            repetitionType = repetition.type,
            momentFollowsFirstDate = false,
            skip = repetition.skip.coerceIn(0, MAX_SKIP),
            weekend = repetition.weekend,
            endMode = when {
                until != null -> RecurrenceEndMode.UNTIL_DATE
                count != null -> RecurrenceEndMode.COUNT
                else -> RecurrenceEndMode.FOREVER
            },
            repeatUntil = until,
            repetitionCount = count?.toString().orEmpty(),
            applyRules = applyRules,
            active = active,
            notes = notes.orEmpty(),
        )
        return repetition.rule()?.let { base.withRule(it) } ?: base
    }

    override fun onRetryLoad() = load()

    // ---- State plumbing ----

    private fun setState(transform: (RecurrenceEditorUiState) -> RecurrenceEditorUiState) {
        _state.update { derive(transform(it)) }
        keepForm()
    }

    /**
     * Keeps the typed form for a new process, and nothing once it is stored or being stored. A form with only the type
     * changed is not dirty but kept too: the account created meanwhile must still fit. Until the recurrence is loaded,
     * what waits to be restored stays.
     */
    private fun keepForm() {
        val handle = savedState ?: return
        val state = _state.value
        if (!state.isLoaded) return
        if (state.saving || state.form == baseline) {
            handle.remove<String>(FORM_KEY)
        } else {
            handle[FORM_KEY] = state.form.encode()
        }
    }

    private fun amountDecimals(state: RecurrenceEditorUiState): Int = state.amountCurrency?.decimals ?: 2

    /**
     * Whether other accounts than the stored ones are picked. An instalment of a loan in another currency (set up in the web
     * interface) stays right with another account of the same currency.
     */
    private fun accountsChanged(form: RecurrenceForm): Boolean {
        val stored = original ?: return true
        if (form.source?.id == stored.sourceId && form.destination?.id == stored.destinationId) return false
        val before = baseline.takeIf { form.type != TransactionType.TRANSFER } ?: return true
        return form.source?.currency?.code != before.source?.currency?.code ||
            form.destination?.currency?.code != before.destination?.currency?.code
    }

    /** Recomputes visible errors and the dirty flag. */
    private fun derive(state: RecurrenceEditorUiState): RecurrenceEditorUiState {
        val local = state.form.validate(
            isNew = state.isNew,
            today = today(),
            amountDecimals = amountDecimals(state),
            accountsChanged = accountsChanged(state.form),
            offline = offline,
        )
        val visible = LinkedHashMap<RecurrenceField, FieldError>()
        for ((field, error) in local) {
            if (error.eager || state.submitted) visible[field] = FieldError.Local(error.res)
        }
        for ((field, message) in state.serverErrors) visible[field] = FieldError.Server(message)
        val base = baseline
        val dirty = state.isLoaded && base != null && when {
            // A new recurrence with only the type changed has nothing worth confirming.
            state.isNew -> state.form.normalized().copy(type = base.type) != base.normalized()
            else -> state.form.normalized() != base.normalized()
        }
        return state.copy(errors = visible, dirty = dirty)
    }

    /** Changes the form (when editable) and forgets the server errors of [cleared] fields. */
    private fun updateForm(vararg cleared: RecurrenceField, transform: (RecurrenceForm) -> RecurrenceForm) {
        setState { state ->
            if (!state.isLoaded || state.busy) return@setState state
            val serverErrors = if (cleared.isEmpty()) state.serverErrors else state.serverErrors.filterKeys { it !in cleared }
            state.copy(form = transform(state.form), serverErrors = serverErrors)
        }
    }

    // ---- Form actions ----

    override fun onTypeChange(type: TransactionType) {
        if (!isNew || type !in RECURRENCE_TYPES) return
        updateForm(RecurrenceField.SOURCE, RecurrenceField.DESTINATION, RecurrenceField.BUDGET) { it.withType(type) }
    }

    override fun onTitleChange(text: String) = updateForm(RecurrenceField.TITLE, RecurrenceField.TX_DESCRIPTION) { form ->
        if (form.descriptionFollowsTitle) {
            form.copy(title = text, transactionDescription = text.take(MAX_TEXT_LENGTH))
        } else {
            form.copy(title = text)
        }
    }

    override fun onAmountChange(text: String) {
        val clean = amountInputFilter(text)
        updateForm(RecurrenceField.AMOUNT) { it.copy(amount = clean) }
    }

    override fun onTransactionDescriptionChange(text: String) = updateForm(RecurrenceField.TX_DESCRIPTION) {
        it.copy(transactionDescription = text, descriptionFollowsTitle = false)
    }

    override fun onSwapAccounts() {
        updateForm(RecurrenceField.SOURCE, RecurrenceField.DESTINATION) { form ->
            if (form.type != TransactionType.TRANSFER) form else form.copy(source = form.destination, destination = form.source)
        }
    }

    // ---- Pickers ----

    override fun onOpenPicker(target: PickerTarget) {
        val state = _state.value
        if (!state.isLoaded || state.busy) return
        setState { it.copy(picker = PickerState(target = target)) }
        search(target, "", debounce = false)
    }

    override fun onPickerQueryChange(query: String) {
        val picker = _state.value.picker ?: return
        setState { it.copy(picker = picker.copy(query = query, searching = true)) }
        search(picker.target, query, debounce = true)
    }

    override fun onPickerRetry() {
        val picker = _state.value.picker ?: return
        setState { it.copy(picker = picker.copy(results = LoadState.Loading)) }
        search(picker.target, picker.query, debounce = false)
    }

    override fun onPickerDismiss() {
        pickerJob?.cancel()
        setState { it.copy(picker = null) }
    }

    private fun search(target: PickerTarget, query: String, debounce: Boolean) {
        pickerJob?.cancel()
        pickerJob = viewModelScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            try {
                val options = fetchOptions(target, query.trim())
                setState { state ->
                    val picker = state.picker
                    if (picker == null || picker.target != target) {
                        state
                    } else {
                        state.copy(picker = picker.copy(results = LoadState.Success(options), searching = false))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState { state ->
                    val picker = state.picker
                    if (picker == null || picker.target != target) {
                        state
                    } else {
                        state.copy(picker = picker.copy(results = LoadState.Error(e), searching = false))
                    }
                }
            }
        }
    }

    private suspend fun fetchOptions(target: PickerTarget, query: String): List<PickerOption> {
        val form = _state.value.form
        return when (target) {
            PickerTarget.SOURCE, PickerTarget.DESTINATION -> {
                val types = form.accountTypesFor(target)
                val excluded = if (target == PickerTarget.DESTINATION) form.source?.id else null
                // Many payees would leave no room for the liabilities; my own accounts stay one request.
                repository.autocompleteCounterparties(query, types, server = server && API_ASSET_ACCOUNT !in types)
                    .filter { it.id != excluded }
                    .map { PickerOption(id = it.id, name = it.name, account = it.toChoice(), detail = it.balanceLabel()) }
            }
            PickerTarget.CATEGORY -> repository.autocompleteCategories(query)
                .mapNotNull { s -> s.id?.let { PickerOption(id = it, name = s.name) } }
            PickerTarget.BUDGET -> repository.autocompleteBudgets(query)
                .mapNotNull { s -> s.id?.let { PickerOption(id = it, name = s.name) } }
        }
    }

    override fun onPick(target: PickerTarget, option: PickerOption?) {
        pickerJob?.cancel()
        setState { it.copy(picker = null) }
        when (target) {
            PickerTarget.SOURCE -> {
                val account = option?.account ?: return
                updateForm(RecurrenceField.SOURCE, RecurrenceField.DESTINATION, RecurrenceField.AMOUNT) { form ->
                    val destination = form.destination?.takeIf { it.id != account.id && form.isPossiblePair(account, it) }
                    form.copy(source = account, destination = destination)
                }
            }
            PickerTarget.DESTINATION -> {
                val account = option?.account ?: return
                updateForm(RecurrenceField.SOURCE, RecurrenceField.DESTINATION, RecurrenceField.AMOUNT) { form ->
                    // Only a deposit can lose its source here: every other destination offered goes with the source.
                    val source = form.source?.takeIf { form.type != TransactionType.DEPOSIT || form.isPossiblePair(it, account) }
                    form.copy(source = source, destination = account)
                }
            }
            PickerTarget.CATEGORY -> updateForm(RecurrenceField.CATEGORY) {
                it.copy(category = option?.let { o -> NamedChoice(o.id, o.name) })
            }
            PickerTarget.BUDGET -> updateForm(RecurrenceField.BUDGET) {
                it.copy(budget = option?.let { o -> NamedChoice(o.id, o.name) })
            }
        }
    }

    /**
     * The account the user created from the empty picker of [target] is chosen there; the rest of the form stays. One the
     * picker would not offer is left out and the user is told.
     */
    fun onAccountCreated(target: PickerTarget, accountId: String) {
        viewModelScope.launch {
            loadJob?.join()
            val account = try {
                repository.account(accountId).toChoice()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The account exists and the picker offers it.
                _events.send(RecurrenceEditorEvent.Failure(e))
                return@launch
            }
            if (account.kind.toAccountType() in _state.value.form.newAccountTypes(target)) {
                onPick(target, PickerOption(id = account.id, name = account.name, account = account))
            } else {
                _events.send(RecurrenceEditorEvent.Message(R.string.editor_new_account_not_fitting))
            }
        }
    }

    // ---- Tags ----

    override fun onTagInputChange(text: String) {
        if (text.contains(',')) {
            val parts = text.split(',')
            parts.dropLast(1).forEach { addTag(it) }
            updateForm(RecurrenceField.TAGS) { it.copy(tagInput = parts.last()) }
            suggestTags(parts.last())
            return
        }
        updateForm(RecurrenceField.TAGS) { it.copy(tagInput = text) }
        suggestTags(text)
    }

    override fun onTagCommit() {
        val input = _state.value.form.tagInput
        addTag(input)
        updateForm(RecurrenceField.TAGS) { it.copy(tagInput = "") }
        suggestTags("")
    }

    override fun onTagPick(tag: String) {
        addTag(tag)
        updateForm(RecurrenceField.TAGS) { it.copy(tagInput = "") }
        suggestTags("")
    }

    override fun onTagRemove(tag: String) = updateForm(RecurrenceField.TAGS) { it.copy(tags = it.tags - tag) }

    private fun addTag(raw: String) {
        val tag = raw.trim()
        if (tag.isEmpty()) return
        updateForm(RecurrenceField.TAGS) { form ->
            if (form.tags.any { it.equals(tag, ignoreCase = true) }) form else form.copy(tags = form.tags + tag)
        }
    }

    private fun suggestTags(query: String) {
        tagJob?.cancel()
        val text = query.trim()
        if (text.isEmpty()) {
            setState { it.copy(tagSuggestions = emptyList()) }
            return
        }
        tagJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            try {
                val chosen = _state.value.form.tags.map { it.lowercase() }.toSet()
                val names = repository.autocompleteTags(text)
                    .map { it.name }
                    .filter { it.isNotBlank() && it.lowercase() !in chosen }
                    .distinct()
                    .take(MAX_TAG_SUGGESTIONS)
                setState { it.copy(tagSuggestions = names) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                setState { it.copy(tagSuggestions = emptyList()) }
            }
        }
    }

    // ---- Schedule ----

    override fun onFirstDateChange(date: LocalDate) = updateForm(RecurrenceField.FIRST_DATE, RecurrenceField.END_DATE) { form ->
        val moved = form.copy(firstDate = date)
        if (form.momentFollowsFirstDate) moved.withMomentsFrom(date) else moved
    }

    override fun onRepetitionTypeChange(type: RepetitionType) =
        updateForm(RecurrenceField.REPETITION, RecurrenceField.MOMENT, RecurrenceField.SKIP) {
            it.copy(repetitionType = type)
        }

    override fun onWeekdayChange(day: DayOfWeek) = updateForm(RecurrenceField.MOMENT) {
        it.copy(weekday = day, momentFollowsFirstDate = false)
    }

    override fun onDayOfMonthChange(day: Int) = updateForm(RecurrenceField.MOMENT) {
        it.copy(dayOfMonth = day.coerceIn(1, 31), momentFollowsFirstDate = false)
    }

    override fun onNthWeekChange(week: Int) = updateForm(RecurrenceField.MOMENT) {
        it.copy(nthWeek = week.coerceIn(1, 5), momentFollowsFirstDate = false)
    }

    override fun onNthWeekdayChange(day: DayOfWeek) = updateForm(RecurrenceField.MOMENT) {
        it.copy(nthWeekday = day, momentFollowsFirstDate = false)
    }

    override fun onYearlyDateChange(date: MonthDay) = updateForm(RecurrenceField.MOMENT) {
        it.copy(yearlyDate = date, momentFollowsFirstDate = false)
    }

    override fun onSkipChange(skip: Int) = updateForm(RecurrenceField.SKIP) { it.copy(skip = skip.coerceIn(0, MAX_SKIP)) }

    override fun onWeekendChange(weekend: WeekendHandling) = updateForm(RecurrenceField.WEEKEND) { it.copy(weekend = weekend) }

    override fun onEndModeChange(mode: RecurrenceEndMode) =
        updateForm(RecurrenceField.END_DATE, RecurrenceField.END_COUNT) { form ->
            val until = if (mode == RecurrenceEndMode.UNTIL_DATE && form.repeatUntil == null) {
                form.firstDate.plusYears(1)
            } else {
                form.repeatUntil
            }
            form.copy(endMode = mode, repeatUntil = until)
        }

    override fun onRepeatUntilChange(date: LocalDate) = updateForm(RecurrenceField.END_DATE) { it.copy(repeatUntil = date) }

    override fun onRepetitionCountChange(text: String) = updateForm(RecurrenceField.END_COUNT) {
        it.copy(repetitionCount = text.filter(Char::isDigit).take(3))
    }

    override fun onApplyRulesChange(value: Boolean) = updateForm { it.copy(applyRules = value) }

    override fun onActiveChange(value: Boolean) = updateForm { it.copy(active = value) }

    override fun onNotesChange(text: String) = updateForm(RecurrenceField.NOTES) { it.copy(notes = text) }

    // ---- Save and delete ----

    override fun onSave() {
        val current = _state.value
        if (!current.isLoaded || current.busy) return
        if (current.form.tagInput.isNotBlank()) onTagCommit()
        setState { it.copy(submitted = true) }
        val state = _state.value
        val local = state.form.validate(
            isNew = isNew,
            today = today(),
            amountDecimals = amountDecimals(state),
            accountsChanged = accountsChanged(state.form),
        )
        val draft = if (local.isEmpty()) state.form.toDraft(original, amountDecimals(state)) else null
        if (draft == null) {
            viewModelScope.launch { _events.send(RecurrenceEditorEvent.Message(R.string.recur_fix_errors)) }
            return
        }
        val form = state.form
        setState { it.copy(saving = true, serverErrors = emptyMap(), picker = null) }
        viewModelScope.launch {
            try {
                val saved = if (recurrenceId == null) {
                    management.createRecurrence(draft)
                } else {
                    management.updateRecurrence(recurrenceId, draft)
                }
                baseline = form
                // Recomputes dirty = false but stays in the saving state: the screen closes now and must not allow a
                // second save (for a new recurrence that would create it twice).
                setState { it }
                _events.send(RecurrenceEditorEvent.Saved(saved.id, created = recurrenceId == null))
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.Validation) {
                val mapped = LinkedHashMap<RecurrenceField, String>()
                var unmapped = false
                for ((key, messages) in e.fieldErrors) {
                    val field = recurrenceFieldFor(key)
                    val message = messages.firstOrNull { it.isNotBlank() } ?: continue
                    if (field == null) unmapped = true else mapped.putIfAbsent(field, message)
                }
                setState { it.copy(saving = false, serverErrors = mapped) }
                _events.send(
                    if (mapped.isEmpty() || unmapped) {
                        RecurrenceEditorEvent.Failure(e)
                    } else {
                        RecurrenceEditorEvent.Message(R.string.recur_fix_errors)
                    },
                )
            } catch (e: Exception) {
                setState { it.copy(saving = false) }
                _events.send(RecurrenceEditorEvent.Failure(e))
            }
        }
    }

    override fun onDeleteConfirmed() {
        val id = recurrenceId ?: return
        if (_state.value.busy) return
        setState { it.copy(deleting = true, picker = null) }
        viewModelScope.launch {
            try {
                management.deleteRecurrence(id)
                _events.send(RecurrenceEditorEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState { it.copy(deleting = false) }
                _events.send(RecurrenceEditorEvent.Failure(e))
            }
        }
    }

    private companion object {
        /** SavedStateHandle key of the typed form. */
        const val FORM_KEY = "recurrenceEditorForm"
        const val SEARCH_DEBOUNCE_MS = 250L
        const val MAX_TAG_SUGGESTIONS = 6
    }
}
