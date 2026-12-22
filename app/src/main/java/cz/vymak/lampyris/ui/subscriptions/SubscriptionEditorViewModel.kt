package cz.vymak.lampyris.ui.subscriptions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.formatAmountPlain
import cz.vymak.lampyris.ui.rules.findSent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Callbacks of the stateless editor UI (implemented by the ViewModel, no-op in previews). */
internal interface SubscriptionEditorActions {
    fun onRetryLoad()
    fun onSave()
    fun onNameChange(text: String)
    fun onFixedAmountChange(fixed: Boolean)
    fun onAmountMinChange(text: String)
    fun onAmountMaxChange(text: String)
    fun onCurrencyChange(code: String)
    fun onDateChange(date: LocalDate)
    fun onFrequencyChange(frequency: RepeatFrequency)
    fun onEveryChange(every: Int)
    fun onEndDateChange(date: LocalDate?)
    fun onExtensionDateChange(date: LocalDate?)
    fun onActiveChange(active: Boolean)
    fun onNotesChange(text: String)
    fun onGroupChange(text: String)
    fun onCreateRuleChange(enabled: Boolean)
    fun onRuleTextChange(text: String)
}

/**
 * Create, edit and delete one subscription ([subscriptionId] null = new). Creating can also create the matching
 * rule (Firefly III never does that by itself): first active rule group, or a new one when there is none.
 */
class SubscriptionEditorViewModel(
    private val management: ManagementRepository,
    private val repository: FireflyRepository,
    private val subscriptionId: String?,
    private val ruleTexts: MatchingRuleTexts,
    private val today: () -> LocalDate = { LocalDate.now() },
    /** New subscriptions only: the form starts filled in; leaving it as it is loses nothing. */
    private val prefill: SubscriptionPrefill? = null,
    /** True in the offline mode: a stored end or extension date can be removed, which the server's API cannot do. */
    datesRemovable: Boolean = false,
) : ViewModel(), SubscriptionEditorActions {

    private val isNew = subscriptionId == null

    private val _state = MutableStateFlow(
        SubscriptionEditorUiState(
            isNew = isNew,
            form = SubscriptionForm(date = today()),
            datesRemovable = datesRemovable,
            today = today(),
        ),
    )
    val state: StateFlow<SubscriptionEditorUiState> = _state.asStateFlow()

    private val _events = Channel<SubscriptionEditorEvent>(Channel.BUFFERED)
    val events: Flow<SubscriptionEditorEvent> = _events.receiveAsFlow()

    /** Local errors are shown for every field once a save was attempted. */
    private var showAllErrors = false
    private var serverErrors: Map<SubscriptionField, SubscriptionFieldError> = emptyMap()

    /** Captured when the subscription was created, for retrying the rule. */
    private var pendingRule: MatchingRuleRequest? = null

    /** The rule of the last attempt: when only its answer was lost, the server has it already. */
    private var sentRule: RuleDraft? = null
    private var loadJob: Job? = null

    init {
        load()
    }

    // ---- Loading ----

    override fun onRetryLoad() = load()

    private fun load() {
        loadJob?.cancel()
        _state.update { it.copy(load = LoadState.Loading) }
        loadJob = viewModelScope.launch {
            try {
                if (subscriptionId == null) loadNew() else loadExisting(subscriptionId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(load = LoadState.Error(e)) }
            }
        }
    }

    private suspend fun loadNew() = coroutineScope {
        val currencies = async { management.currencies() }
        val primary = repository.primaryCurrency()
        val list = withCurrency(currencies.await(), primary)
        val empty = SubscriptionForm(date = today(), currencyCode = primary.code)
        val form = prefill?.let { empty.filledFrom(it, list) } ?: empty
        _state.update {
            it.copy(load = LoadState.Success(Unit), form = form, initialForm = form, currencies = list).withErrors()
        }
    }

    private suspend fun loadExisting(id: String) = coroutineScope {
        val currencies = async { management.currencies() }
        val primary = async { primaryOrNull() }
        val stored = async { storedSubscriptionOrNull(id) }
        val draft = management.subscriptionDraft(id)
        val raw = stored.await()
        val currencyCode = draft.currencyCode ?: raw?.currency?.code ?: primary.await()?.code
        val list = withCurrency(currencies.await(), raw?.currency?.takeIf { it.code == currencyCode })
        val decimals = list.firstOrNull { it.code == currencyCode }?.decimals ?: 2
        // "daily" cannot be written back: the user must choose another frequency (the draft holds a placeholder).
        val unsupported = draft.unsupportedFrequency
            ?: raw?.repeatFrequency?.takeIf { RepeatFrequency.fromApi(it) == null }
        val form = draft.toForm(currencyCode, decimals, frequencyKnown = unsupported == null)
        _state.update {
            it.copy(
                load = LoadState.Success(Unit),
                form = form,
                initialForm = form,
                currencies = list,
                storedEndDate = draft.endDate,
                storedExtensionDate = draft.extensionDate,
                unsupportedFrequency = unsupported,
            ).withErrors()
        }
    }

    /** The subscription from the list endpoint (raw frequency, currency); null when it cannot be loaded. */
    private suspend fun storedSubscriptionOrNull(id: String): Subscription? = try {
        val now = today()
        val start = now.withDayOfMonth(1)
        repository.subscriptions(start, start.plusMonths(1).minusDays(1)).firstOrNull { it.id == id }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun primaryOrNull(): Currency? = try {
        repository.primaryCurrency()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** [list] with [extra] added when it is missing (e.g. a disabled currency still used by the subscription). */
    private fun withCurrency(list: List<Currency>, extra: Currency?): List<Currency> =
        if (extra == null || list.any { it.code == extra.code }) list else listOf(extra) + list

    private fun SubscriptionDraft.toForm(currencyCode: String?, decimals: Int, frequencyKnown: Boolean) = SubscriptionForm(
        name = name,
        fixedAmount = amountMin.compareTo(amountMax) == 0,
        amountMin = formatAmountPlain(amountMin, decimals),
        amountMax = formatAmountPlain(amountMax, decimals),
        currencyCode = currencyCode,
        date = date,
        frequency = if (frequencyKnown) repeatFrequency else null,
        every = (skip + 1).coerceIn(1, MAX_EVERY),
        endDate = endDate,
        extensionDate = extensionDate,
        active = active,
        notes = notes.orEmpty(),
        group = groupTitle.orEmpty(),
        createRule = false,
    )

    // ---- Form changes ----

    private fun updateForm(vararg cleared: SubscriptionField, transform: (SubscriptionForm) -> SubscriptionForm) {
        if (cleared.isNotEmpty()) serverErrors = serverErrors - cleared.toSet()
        _state.update { state ->
            if (!state.isLoaded || state.busy) state else state.copy(form = transform(state.form)).withErrors()
        }
    }

    override fun onNameChange(text: String) = updateForm(SubscriptionField.NAME, SubscriptionField.RULE_TEXT) { form ->
        // The rule text (new subscriptions only) follows the name until the user edits it.
        val follows = isNew && !form.ruleTextEdited
        form.copy(name = text, ruleText = if (follows) text.trim() else form.ruleText)
    }

    override fun onFixedAmountChange(fixed: Boolean) =
        updateForm(SubscriptionField.AMOUNT_MIN, SubscriptionField.AMOUNT_MAX) { form ->
            // Both directions start from equal amounts: fixed keeps the minimum, a range starts at min = max.
            form.copy(fixedAmount = fixed, amountMax = form.amountMin)
        }

    override fun onAmountMinChange(text: String) = updateForm(SubscriptionField.AMOUNT_MIN) { form ->
        form.copy(amountMin = text, amountMax = if (form.fixedAmount) text else form.amountMax)
    }

    override fun onAmountMaxChange(text: String) = updateForm(SubscriptionField.AMOUNT_MAX) { it.copy(amountMax = text) }

    override fun onCurrencyChange(code: String) =
        updateForm(SubscriptionField.CURRENCY, SubscriptionField.AMOUNT_MIN, SubscriptionField.AMOUNT_MAX) {
            it.copy(currencyCode = code)
        }

    override fun onDateChange(date: LocalDate) =
        updateForm(SubscriptionField.DATE, SubscriptionField.END_DATE, SubscriptionField.EXTENSION_DATE) {
            it.copy(date = date)
        }

    override fun onFrequencyChange(frequency: RepeatFrequency) =
        updateForm(SubscriptionField.FREQUENCY) { it.copy(frequency = frequency) }

    override fun onEveryChange(every: Int) =
        updateForm(SubscriptionField.SKIP) { it.copy(every = every.coerceIn(1, MAX_EVERY)) }

    override fun onEndDateChange(date: LocalDate?) {
        if (date == null && _state.value.endDateLocked) return // the API cannot remove a stored end date
        updateForm(SubscriptionField.END_DATE) { it.copy(endDate = date) }
    }

    override fun onExtensionDateChange(date: LocalDate?) {
        if (date == null && _state.value.extensionDateLocked) return
        updateForm(SubscriptionField.EXTENSION_DATE) { it.copy(extensionDate = date) }
    }

    override fun onActiveChange(active: Boolean) = updateForm { it.copy(active = active) }

    override fun onNotesChange(text: String) = updateForm(SubscriptionField.NOTES) { it.copy(notes = text) }

    override fun onGroupChange(text: String) = updateForm(SubscriptionField.GROUP) { it.copy(group = text) }

    override fun onCreateRuleChange(enabled: Boolean) = updateForm(SubscriptionField.RULE_TEXT) { form ->
        form.copy(
            createRule = enabled,
            // Switching it back on with an empty text starts from the name again.
            ruleText = if (enabled && form.ruleText.isBlank()) form.name.trim() else form.ruleText,
            ruleTextEdited = if (enabled && form.ruleText.isBlank()) false else form.ruleTextEdited,
        )
    }

    override fun onRuleTextChange(text: String) =
        updateForm(SubscriptionField.RULE_TEXT) { it.copy(ruleText = text, ruleTextEdited = true) }

    private fun SubscriptionEditorUiState.withErrors(): SubscriptionEditorUiState {
        val problems = validateSubscription(form, currency?.decimals ?: 2, isNew)
        return copy(errors = visibleErrors(problems, serverErrors, showAllErrors))
    }

    // ---- Save ----

    override fun onSave() {
        val current = _state.value
        if (!current.canSave) return
        val decimals = current.currency?.decimals ?: 2
        val problems = validateSubscription(current.form, decimals, isNew)
        if (problems.isNotEmpty()) {
            showAllErrors = true
            _state.update { it.withErrors() }
            viewModelScope.launch { _events.send(SubscriptionEditorEvent.Message(R.string.subs_editor_fix_errors)) }
            return
        }
        val form = current.form
        val draft = form.toDraft(decimals, initial = if (isNew) null else current.initialForm)
        serverErrors = emptyMap()
        _state.update { it.copy(saving = true).withErrors() }
        viewModelScope.launch {
            try {
                if (subscriptionId == null) {
                    val created = management.createSubscription(draft)
                    if (form.createRule) {
                        val request = MatchingRuleRequest(
                            subscriptionName = created.name.ifBlank { draft.name },
                            descriptionText = form.ruleText.trim(),
                            amountMin = draft.amountMin,
                            amountMax = draft.amountMax,
                        )
                        pendingRule = request
                        if (!tryCreateRule(created.id, request)) return@launch
                    }
                    _events.send(SubscriptionEditorEvent.Saved(created.id))
                } else {
                    val updated = management.updateSubscription(subscriptionId, draft)
                    _events.send(SubscriptionEditorEvent.Saved(updated.id))
                }
                // "saving" stays true: the screen closes and must not accept a second tap meanwhile.
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.Validation) {
                handleValidation(e, form.fixedAmount)
            } catch (e: Exception) {
                _state.update { it.copy(saving = false) }
                _events.send(SubscriptionEditorEvent.Failure(e))
            }
        }
    }

    private suspend fun handleValidation(e: FireflyException.Validation, fixedAmount: Boolean) {
        val mapped = LinkedHashMap<SubscriptionField, SubscriptionFieldError>()
        val unmapped = LinkedHashMap<String, List<String>>()
        e.fieldErrors.forEach { (key, messages) ->
            val field = subscriptionFieldForServerKey(key, fixedAmount)
            val message = messages.firstOrNull { it.isNotBlank() }
            if (field != null && message != null) {
                mapped.putIfAbsent(field, SubscriptionFieldError.Server(message))
            } else {
                unmapped[key] = messages
            }
        }
        serverErrors = mapped
        showAllErrors = true
        _state.update { it.copy(saving = false).withErrors() }
        when {
            unmapped.isNotEmpty() -> _events.send(
                SubscriptionEditorEvent.Failure(FireflyException.Validation(e.message.orEmpty(), unmapped)),
            )
            mapped.isNotEmpty() -> _events.send(SubscriptionEditorEvent.Message(R.string.subs_editor_fix_errors))
            else -> _events.send(SubscriptionEditorEvent.Failure(e))
        }
    }

    /**
     * Creates the matching rule. On failure the subscription already exists, so the editor switches to the rule
     * failure dialog (retry / continue without the rule) instead of letting the user create a duplicate.
     */
    private suspend fun tryCreateRule(subscriptionId: String, request: MatchingRuleRequest): Boolean = try {
        createMatchingRule(request)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _state.update {
            it.copy(saving = false, ruleFailure = RuleFailure(subscriptionId, request.subscriptionName, e))
        }
        false
    }

    private suspend fun createMatchingRule(request: MatchingRuleRequest) {
        val existingRules = management.rules()
        if (sentRule?.let(existingRules::findSent) != null) return
        val groups = management.ruleGroups()
        // Rules in an inactive group never run automatically, so only an active group will do.
        val group = groups.firstOrNull { it.active } ?: management.createRuleGroup(
            RuleGroupDraft(
                title = uniqueTitle(ruleTexts.groupTitle, groups.map { it.title }, MAX_RULE_GROUP_TITLE_LENGTH),
                description = ruleTexts.groupDescription,
                active = true,
            ),
        )
        // Rule titles are unique across all rules (a deleted subscription leaves its rule behind).
        val title = uniqueTitle(
            base = String.format(ruleTexts.ruleTitleFormat, request.subscriptionName),
            existing = existingRules.map { it.title },
            maxLength = MAX_RULE_TITLE_LENGTH,
        )
        val rule = buildMatchingRule(request, group.id, title, ruleTexts.ruleDescription)
        sentRule = rule
        management.createRule(rule)
    }

    /** "Zkusit znovu" in the rule failure dialog. */
    fun retryRule() {
        val failure = _state.value.ruleFailure ?: return
        val request = pendingRule ?: return
        if (failure.retrying) return
        _state.update { it.copy(ruleFailure = failure.copy(retrying = true)) }
        viewModelScope.launch {
            try {
                createMatchingRule(request)
                _state.update { it.copy(ruleFailure = null, saving = true) }
                _events.send(SubscriptionEditorEvent.Saved(failure.subscriptionId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(ruleFailure = failure.copy(error = e, retrying = false)) }
            }
        }
    }

    /** "Pokračovat bez pravidla": the subscription is saved, close the editor. */
    fun skipRule() {
        val failure = _state.value.ruleFailure ?: return
        if (failure.retrying) return
        _state.update { it.copy(ruleFailure = null, saving = true) }
        viewModelScope.launch { _events.send(SubscriptionEditorEvent.Saved(failure.subscriptionId)) }
    }

    // ---- Delete ----

    /** Deletes the subscription (after the screen's confirmation dialog). Linked transactions stay. */
    fun delete() {
        val id = subscriptionId ?: return
        val current = _state.value
        if (!current.isLoaded || current.busy) return
        _state.update { it.copy(deleting = true) }
        viewModelScope.launch {
            try {
                management.deleteSubscription(id)
                _events.send(SubscriptionEditorEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(deleting = false) }
                _events.send(SubscriptionEditorEvent.Failure(e))
            }
        }
    }
}
