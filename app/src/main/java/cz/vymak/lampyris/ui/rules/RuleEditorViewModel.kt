package cz.vymak.lampyris.ui.rules

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.ui.common.LoadState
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
import java.time.LocalDate

/** The trigger/action picker: adds to a list, or replaces the type of row [replaceKey]. */
@Immutable
data class RulePickerState(val forTriggers: Boolean, val replaceKey: Long? = null)

/** An autocomplete suggestion: [value] is inserted, [label] is shown. */
@Immutable
data class RuleSuggestion(val value: String, val label: String = value)

data class RuleEditorUiState(
    val isNew: Boolean,
    val load: LoadState<Unit> = LoadState.Loading,
    /** Rule groups sorted by order. */
    val groups: List<RuleGroup> = emptyList(),
    /** Decimals of the primary currency: how the amounts of [form] are read. */
    val decimals: Int = RuleValues.DEFAULT_DECIMALS,
    val form: RuleForm = RuleForm(),
    /** The form as loaded or last saved; [dirty] compares against it. */
    val initialForm: RuleForm = RuleForm(),
    val errors: Map<RuleFieldKey, RuleFieldError> = emptyMap(),
    val saving: Boolean = false,
    val deleting: Boolean = false,
    val picker: RulePickerState? = null,
    /** The row whose value field has focus; [suggestions] belong to it. */
    val suggestionRowKey: Long? = null,
    val suggestions: List<RuleSuggestion> = emptyList(),
    /** Row whose value field should get the focus (a row that was just added). */
    val focusRowKey: Long? = null,
    val groupDialog: RuleGroupDialogState? = null,
    /** The stored rule (null until a new rule is saved). */
    val savedRule: Rule? = null,
) {
    val isLoaded: Boolean get() = load is LoadState.Success
    val dirty: Boolean get() = isLoaded && form != initialForm
    val busy: Boolean get() = saving || deleting
    val canSave: Boolean get() = isLoaded && !busy

    fun error(key: RuleFieldKey): RuleFieldError? = errors[key]
}

sealed interface RuleEditorEvent {
    data class Saved(val ruleId: String) : RuleEditorEvent
    data object Deleted : RuleEditorEvent
    data class Failure(val error: Throwable) : RuleEditorEvent
    data class Message(@StringRes val res: Int, val arg: String? = null) : RuleEditorEvent
}

/** Everything the editor UI reports; implemented by [RuleEditorViewModel] (and a no-op object in previews). */
interface RuleEditorActions {
    fun onRetryLoad()
    fun onSave()
    fun onTitleChange(text: String)
    fun onGroupChange(groupId: String)
    fun onDescriptionChange(text: String)
    fun onActiveChange(active: Boolean)
    fun onStrictChange(strict: Boolean)
    fun onStopProcessingChange(stop: Boolean)
    fun onMomentChange(moment: RuleTriggerMoment)
    fun onOpenPicker(forTriggers: Boolean, replaceKey: Long?)
    fun onPick(type: String)
    fun onPickerDismiss()
    fun onRowValueChange(rowKey: Long, value: String)
    fun onRowProhibitedChange(rowKey: Long, prohibited: Boolean)
    fun onRowActiveChange(rowKey: Long, active: Boolean)
    fun onRowMove(rowKey: Long, delta: Int)
    fun onRowRemove(rowKey: Long)
    fun onRowFocus(rowKey: Long, focused: Boolean)
    fun onSuggestionPick(rowKey: Long, suggestion: RuleSuggestion)
    fun onFocusRequestHandled()
    fun onNewGroup()
    fun onGroupDialogDismiss()
    fun onGroupDialogSave(draft: RuleGroupDraft)
}

class RuleEditorViewModel(
    private val management: ManagementRepository,
    private val repository: FireflyRepository,
    private val ruleId: String?,
    private val initialGroupId: String?,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel(), RuleEditorActions {

    private val _state = MutableStateFlow(RuleEditorUiState(isNew = ruleId == null))
    val state: StateFlow<RuleEditorUiState> = _state.asStateFlow()

    private val _events = Channel<RuleEditorEvent>(Channel.BUFFERED)
    val events: Flow<RuleEditorEvent> = _events.receiveAsFlow()

    /** "Použít na existující transakce" of the saved rule. */
    val apply = RuleApplyController(management, viewModelScope, today)

    private var nextRowKey = 1L
    private var suggestionJob: Job? = null
    private val listCache = HashMap<RuleValueKind, List<RuleSuggestion>>()

    init {
        load()
        viewModelScope.launch {
            apply.results.collect { result ->
                when (result) {
                    is ApplyResult.Done ->
                        _events.send(RuleEditorEvent.Message(R.string.rules_apply_done, result.period.label))
                    is ApplyResult.Failed -> _events.send(RuleEditorEvent.Failure(result.error))
                }
            }
        }
    }

    private fun nextKey(): Long = nextRowKey++

    private fun load() {
        _state.update { it.copy(load = LoadState.Loading) }
        viewModelScope.launch {
            rulesCatching {
                coroutineScope {
                    val groups = async { management.ruleGroups() }
                    val rule = ruleId?.let { id -> async { management.rule(id) } }
                    val decimals = async {
                        rulesCatching { repository.primaryCurrency().decimals }.getOrDefault(RuleValues.DEFAULT_DECIMALS)
                    }
                    Triple(groups.await().sortedBy { it.order }, rule?.await(), decimals.await())
                }
            }
                .onSuccess { (groups, rule, decimals) ->
                    val form = rule?.toForm(::nextKey, decimals) ?: newForm(groups)
                    _state.update {
                        it.copy(
                            load = LoadState.Success(Unit),
                            groups = groups,
                            decimals = decimals,
                            form = form,
                            initialForm = form,
                            errors = emptyMap(),
                            savedRule = rule,
                        )
                    }
                }
                .onFailure { e -> _state.update { it.copy(load = LoadState.Error(e)) } }
        }
    }

    /** A new rule: preselected group, "description contains" -> "set category" as a starting point. */
    private fun newForm(groups: List<RuleGroup>): RuleForm {
        val groupId = initialGroupId?.takeIf { id -> groups.any { it.id == id } }
            ?: groups.firstOrNull { it.active }?.id
            ?: groups.firstOrNull()?.id
        return RuleForm(
            groupId = groupId,
            triggers = listOf(RuleItemRow(key = nextKey(), type = "description_contains", value = "")),
            actions = listOf(RuleItemRow(key = nextKey(), type = "set_category", value = "")),
        )
    }

    override fun onRetryLoad() = load()

    // ---- Simple fields ----

    private fun updateForm(clear: RuleFieldKey? = null, transform: (RuleForm) -> RuleForm) {
        _state.update { s ->
            if (!s.isLoaded || s.busy) return@update s
            s.copy(form = transform(s.form), errors = if (clear != null) s.errors - clear else s.errors)
        }
    }

    override fun onTitleChange(text: String) = updateForm(RuleFieldKey.Title) { it.copy(title = text) }

    override fun onGroupChange(groupId: String) = updateForm(RuleFieldKey.Group) { it.copy(groupId = groupId) }

    override fun onDescriptionChange(text: String) =
        updateForm(RuleFieldKey.Description) { it.copy(description = text) }

    override fun onActiveChange(active: Boolean) = updateForm { it.copy(active = active) }

    override fun onStrictChange(strict: Boolean) = updateForm { it.copy(strict = strict) }

    override fun onStopProcessingChange(stop: Boolean) = updateForm { it.copy(stopProcessing = stop) }

    override fun onMomentChange(moment: RuleTriggerMoment) = updateForm(RuleFieldKey.Moment) { it.copy(moment = moment) }

    // ---- Rows ----

    private fun isTriggerRow(form: RuleForm, rowKey: Long): Boolean = form.triggers.any { it.key == rowKey }

    private fun findRow(form: RuleForm, rowKey: Long): RuleItemRow? =
        form.triggers.firstOrNull { it.key == rowKey } ?: form.actions.firstOrNull { it.key == rowKey }

    private fun updateRow(rowKey: Long, transform: (RuleItemRow) -> RuleItemRow) {
        _state.update { s ->
            if (!s.isLoaded || s.busy) return@update s
            val form = s.form
            val newForm = if (isTriggerRow(form, rowKey)) {
                form.copy(triggers = form.triggers.map { if (it.key == rowKey) transform(it) else it })
            } else {
                form.copy(actions = form.actions.map { if (it.key == rowKey) transform(it) else it })
            }
            s.copy(form = newForm, errors = s.errors - RuleFieldKey.Row(rowKey))
        }
    }

    override fun onOpenPicker(forTriggers: Boolean, replaceKey: Long?) {
        _state.update { s -> if (!s.isLoaded || s.busy) s else s.copy(picker = RulePickerState(forTriggers, replaceKey)) }
    }

    override fun onPickerDismiss() = _state.update { it.copy(picker = null) }

    override fun onPick(type: String) {
        val picker = _state.value.picker ?: return
        _state.update { s ->
            if (!s.isLoaded || s.busy) return@update s.copy(picker = null)
            val form = s.form
            if (picker.forTriggers) {
                val spec = RuleCatalog.trigger(type)
                val initial = spec?.let(RuleCatalog::initialTriggerValue).orEmpty()
                val replaceKey = picker.replaceKey
                if (replaceKey != null) {
                    val triggers = form.triggers.map { row ->
                        if (row.key != replaceKey) {
                            row
                        } else {
                            val oldKind = RuleCatalog.trigger(row.type)?.kind
                            val keepValue = spec != null && spec.kind != RuleValueKind.NONE && oldKind == spec.kind
                            row.copy(type = type, value = if (keepValue) row.value else initial)
                        }
                    }
                    s.copy(
                        picker = null,
                        form = form.copy(triggers = triggers),
                        errors = s.errors - RuleFieldKey.Row(replaceKey) - RuleFieldKey.Triggers,
                        focusRowKey = replaceKey.takeIf { spec?.kind != RuleValueKind.NONE },
                    )
                } else {
                    val row = RuleItemRow(key = nextKey(), type = type, value = initial)
                    s.copy(
                        picker = null,
                        form = form.copy(triggers = form.triggers + row),
                        errors = s.errors - RuleFieldKey.Triggers,
                        focusRowKey = row.key.takeIf { spec?.kind != RuleValueKind.NONE },
                    )
                }
            } else {
                val spec = RuleCatalog.action(type)
                val replaceKey = picker.replaceKey
                if (replaceKey != null) {
                    val actions = form.actions.map { row ->
                        if (row.key != replaceKey) {
                            row
                        } else {
                            val oldKind = RuleCatalog.action(row.type)?.kind
                            val keepValue = spec != null && spec.kind != RuleValueKind.NONE && oldKind == spec.kind
                            row.copy(type = type, value = if (keepValue) row.value else RuleCatalog.NO_VALUE_ACTION)
                        }
                    }
                    s.copy(
                        picker = null,
                        form = form.copy(actions = actions),
                        errors = s.errors - RuleFieldKey.Row(replaceKey) - RuleFieldKey.Actions,
                        focusRowKey = replaceKey.takeIf { spec?.kind != RuleValueKind.NONE },
                    )
                } else {
                    val row = RuleItemRow(key = nextKey(), type = type, value = RuleCatalog.NO_VALUE_ACTION)
                    s.copy(
                        picker = null,
                        form = form.copy(actions = form.actions + row),
                        errors = s.errors - RuleFieldKey.Actions,
                        focusRowKey = row.key.takeIf { spec?.kind != RuleValueKind.NONE },
                    )
                }
            }
        }
    }

    override fun onRowValueChange(rowKey: Long, value: String) {
        updateRow(rowKey) { it.copy(value = value) }
        if (_state.value.suggestionRowKey == rowKey) refreshSuggestions(rowKey, debounce = true)
    }

    override fun onRowProhibitedChange(rowKey: Long, prohibited: Boolean) =
        updateRow(rowKey) { it.copy(prohibited = prohibited) }

    override fun onRowActiveChange(rowKey: Long, active: Boolean) {
        updateRow(rowKey) { it.copy(active = active) }
        _state.update { it.copy(errors = it.errors - RuleFieldKey.Triggers - RuleFieldKey.Actions) }
    }

    override fun onRowMove(rowKey: Long, delta: Int) {
        _state.update { s ->
            if (!s.isLoaded || s.busy) return@update s
            fun List<RuleItemRow>.moved(): List<RuleItemRow> {
                val index = indexOfFirst { it.key == rowKey }
                val target = index + delta
                if (index < 0 || target !in indices) return this
                return toMutableList().apply { add(target, removeAt(index)) }
            }
            val form = s.form
            s.copy(
                form = if (isTriggerRow(form, rowKey)) {
                    form.copy(triggers = form.triggers.moved())
                } else {
                    form.copy(actions = form.actions.moved())
                },
            )
        }
    }

    override fun onRowRemove(rowKey: Long) {
        _state.update { s ->
            if (!s.isLoaded || s.busy) return@update s
            val form = s.form
            s.copy(
                form = form.copy(
                    triggers = form.triggers.filterNot { it.key == rowKey },
                    actions = form.actions.filterNot { it.key == rowKey },
                ),
                errors = s.errors - RuleFieldKey.Row(rowKey),
                suggestionRowKey = s.suggestionRowKey.takeIf { it != rowKey },
                suggestions = if (s.suggestionRowKey == rowKey) emptyList() else s.suggestions,
            )
        }
    }

    override fun onFocusRequestHandled() = _state.update { it.copy(focusRowKey = null) }

    // ---- Suggestions ----

    override fun onRowFocus(rowKey: Long, focused: Boolean) {
        if (focused) {
            _state.update { it.copy(suggestionRowKey = rowKey, suggestions = emptyList()) }
            refreshSuggestions(rowKey, debounce = false)
        } else if (_state.value.suggestionRowKey == rowKey) {
            suggestionJob?.cancel()
            _state.update { it.copy(suggestionRowKey = null, suggestions = emptyList()) }
        }
    }

    override fun onSuggestionPick(rowKey: Long, suggestion: RuleSuggestion) {
        suggestionJob?.cancel()
        updateRow(rowKey) { it.copy(value = suggestion.value) }
        _state.update { it.copy(suggestions = emptyList()) }
    }

    private fun refreshSuggestions(rowKey: Long, debounce: Boolean) {
        suggestionJob?.cancel()
        val form = _state.value.form
        val row = findRow(form, rowKey) ?: return
        val isTrigger = isTriggerRow(form, rowKey)
        val kind: RuleValueKind?
        val accountTypes: List<String>
        if (isTrigger) {
            kind = RuleCatalog.trigger(row.type)?.kind
            accountTypes = RuleCatalog.ALL_ACCOUNT_TYPES
        } else {
            val spec = RuleCatalog.action(row.type)
            kind = spec?.kind
            accountTypes = spec?.accountTypes?.ifEmpty { null } ?: RuleCatalog.ALL_ACCOUNT_TYPES
        }
        if (kind == null || kind !in SUGGESTION_KINDS || (!isTrigger && RuleValues.isExpression(row.value))) {
            _state.update { if (it.suggestionRowKey == rowKey) it.copy(suggestions = emptyList()) else it }
            return
        }
        val query = row.value.trim()
        suggestionJob = viewModelScope.launch {
            if (debounce) delay(SUGGESTION_DEBOUNCE_MS)
            val items = rulesCatching { suggestionsFor(kind, query, accountTypes) }.getOrDefault(emptyList())
            val filtered = items
                .filterNot { it.value == query }
                .distinctBy { it.value }
                .take(MAX_SUGGESTIONS)
            _state.update { if (it.suggestionRowKey == rowKey) it.copy(suggestions = filtered) else it }
        }
    }

    private suspend fun suggestionsFor(kind: RuleValueKind, query: String, accountTypes: List<String>): List<RuleSuggestion> =
        when (kind) {
            RuleValueKind.ACCOUNT -> repository.autocompleteAccounts(query, accountTypes).map { RuleSuggestion(it.name) }
            RuleValueKind.CATEGORY -> repository.autocompleteCategories(query).map { RuleSuggestion(it.name) }
            RuleValueKind.BUDGET -> repository.autocompleteBudgets(query).map { RuleSuggestion(it.name) }
            RuleValueKind.TAG -> repository.autocompleteTags(query).map { RuleSuggestion(it.name) }
            RuleValueKind.SUBSCRIPTION -> cachedList(kind) {
                val day = today()
                repository.subscriptions(day, day).map { RuleSuggestion(it.name) }.sortedBy { it.label.searchKey() }
            }.filterLocally(query)
            RuleValueKind.PIGGY_BANK -> cachedList(kind) {
                repository.piggyBanks().map { RuleSuggestion(it.name) }.sortedBy { it.label.searchKey() }
            }.filterLocally(query)
            RuleValueKind.CURRENCY -> cachedList(kind) {
                management.currencies().map { RuleSuggestion(value = it.code, label = "${it.code} · ${it.name}") }
            }.filterLocally(query)
            else -> emptyList()
        }

    private suspend fun cachedList(kind: RuleValueKind, loader: suspend () -> List<RuleSuggestion>): List<RuleSuggestion> =
        listCache[kind] ?: loader().also { listCache[kind] = it }

    private fun List<RuleSuggestion>.filterLocally(query: String): List<RuleSuggestion> {
        val key = query.searchKey()
        if (key.isEmpty()) return this
        return filter { key in it.label.searchKey() || key in it.value.searchKey() }
    }

    // ---- Groups ----

    override fun onNewGroup() {
        _state.update { s -> if (s.busy) s else s.copy(groupDialog = RuleGroupDialogState(group = null)) }
    }

    override fun onGroupDialogDismiss() = _state.update { s ->
        if (s.groupDialog?.saving == true) s else s.copy(groupDialog = null)
    }

    override fun onGroupDialogSave(draft: RuleGroupDraft) {
        val dialog = _state.value.groupDialog ?: return
        if (dialog.saving) return
        _state.update { it.copy(groupDialog = dialog.copy(saving = true, error = null)) }
        viewModelScope.launch {
            rulesCatching { management.createRuleGroup(draft) }
                .onSuccess { created ->
                    // The create response may carry a stale order; the list is fetched again.
                    val groups = rulesCatching { management.ruleGroups() }.getOrNull()
                        ?: (_state.value.groups + created)
                    _state.update { s ->
                        s.copy(
                            groups = groups.distinctBy { it.id }.sortedBy { it.order },
                            groupDialog = null,
                            form = s.form.copy(groupId = created.id),
                            errors = s.errors - RuleFieldKey.Group,
                        )
                    }
                    _events.send(RuleEditorEvent.Message(R.string.rules_group_created))
                }
                .onFailure { e ->
                    val titleError = (e as? FireflyException.Validation)?.fieldErrors?.get("title")
                        ?.firstOrNull { it.isNotBlank() }
                    _state.update {
                        it.copy(
                            groupDialog = dialog.copy(
                                saving = false,
                                error = titleError?.let { message -> RuleFieldError.Server(message) },
                            ),
                        )
                    }
                    if (titleError == null) _events.send(RuleEditorEvent.Failure(e))
                }
        }
    }

    // ---- Save, delete, apply ----

    override fun onSave() {
        val s = _state.value
        if (!s.canSave) return
        val errors = validateRuleForm(s.form, s.groups, s.decimals)
        if (errors.isNotEmpty()) {
            _state.update { it.copy(errors = errors) }
            _events.trySend(RuleEditorEvent.Message(R.string.rules_error_fix_fields))
            return
        }
        val form = s.form
        val stored = s.savedRule
        val draft = form.toDraft(s.decimals)
        _state.update { it.copy(saving = true, errors = emptyMap(), picker = null) }
        viewModelScope.launch {
            rulesCatching {
                if (stored == null) management.createRule(draft) else management.updateRule(stored.id, draft)
            }
                .onSuccess { saved ->
                    _state.update { it.copy(saving = false, initialForm = form, savedRule = saved) }
                    _events.send(RuleEditorEvent.Saved(saved.id))
                }
                .onFailure { e ->
                    _state.update { it.copy(saving = false) }
                    if (e is FireflyException.Validation) {
                        val (mapped, unmapped) = mapServerErrors(e.fieldErrors, form)
                        _state.update { it.copy(errors = mapped) }
                        if (mapped.isEmpty() || unmapped.isNotEmpty()) {
                            _events.send(RuleEditorEvent.Failure(e))
                        } else {
                            _events.send(RuleEditorEvent.Message(R.string.rules_error_fix_fields))
                        }
                    } else {
                        _events.send(RuleEditorEvent.Failure(e))
                    }
                }
        }
    }

    /** Deletes the stored rule (the caller has confirmed). */
    fun delete() {
        val rule = _state.value.savedRule ?: return
        if (_state.value.busy) return
        _state.update { it.copy(deleting = true, picker = null) }
        viewModelScope.launch {
            rulesCatching { management.deleteRule(rule.id) }
                .onSuccess { _events.send(RuleEditorEvent.Deleted) }
                .onFailure { e ->
                    _state.update { it.copy(deleting = false) }
                    _events.send(RuleEditorEvent.Failure(e))
                }
        }
    }

    /**
     * "Použít na existující transakce": runs on the STORED rule, so unsaved changes must be saved first. Goes
     * through the period, the dry run and a confirmation ([apply]).
     */
    fun applyToExisting() {
        val s = _state.value
        val rule = s.savedRule ?: return
        if (s.busy) return
        if (s.dirty) {
            _events.trySend(RuleEditorEvent.Message(R.string.rules_save_first))
            return
        }
        apply.begin(ApplyTarget.forRule(rule))
    }

    /** True when the stored rule can be tested as it is; otherwise tells the user to save first. */
    fun canTest(): Boolean {
        val s = _state.value
        if (s.savedRule == null || s.busy) return false
        if (s.dirty) {
            _events.trySend(RuleEditorEvent.Message(R.string.rules_save_first))
            return false
        }
        return true
    }

    private companion object {
        const val SUGGESTION_DEBOUNCE_MS = 250L
        const val MAX_SUGGESTIONS = 8
        val SUGGESTION_KINDS = setOf(
            RuleValueKind.ACCOUNT,
            RuleValueKind.CATEGORY,
            RuleValueKind.BUDGET,
            RuleValueKind.TAG,
            RuleValueKind.SUBSCRIPTION,
            RuleValueKind.PIGGY_BANK,
            RuleValueKind.CURRENCY,
        )
    }
}
