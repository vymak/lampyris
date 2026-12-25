package cz.vymak.lampyris.ui.rules

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/** Where the suggestions screen is. */
enum class SuggestStage {
    /** Explanation, period choice, start button (consent is asked when it is tapped). */
    INTRO,

    /** Reading the uncategorised transactions from Firefly III. */
    LOADING_TRANSACTIONS,

    /** Waiting for Gemini. */
    ASKING_AI,

    /** Loading or the AI failed; [RuleSuggestionsUiState.error] says why. */
    FAILED,

    /** Every withdrawal and deposit of the period has a category. */
    NOTHING_UNCATEGORISED,

    /** The AI found nothing usable. */
    NO_SUGGESTIONS,

    /** The proposals are shown. */
    REVIEW,
}

/** "Použít na existující transakce v období" for the rules created here: dry run, confirmation, run. */
sealed interface SuggestApply {
    data class Checking(val done: Int, val total: Int) : SuggestApply

    /**
     * The dry run is done: [count] transactions match [ruleIds] (the created rules that still exist); [overwrites] are
     * the matched transactions whose category or budget is already set to something else and would be replaced.
     */
    data class Confirm(
        val ruleIds: List<String>,
        val count: Int,
        val overwrites: List<ApplyOverwrite> = emptyList(),
    ) : SuggestApply {
        /** Matched transactions with at least one replaced value. */
        val overwriteCount: Int get() = overwrites.mapTo(HashSet()) { it.groupId }.size
    }

    data object NothingToDo : SuggestApply
    data class Running(val done: Int, val total: Int) : SuggestApply

    /** No answer: the rule that was running may have run or still be running. */
    data class Unknown(val error: Throwable) : SuggestApply
}

data class CreateProgress(val done: Int, val total: Int)

/**
 * State of [RuleSuggestionsScreen].
 *
 * @param aiReady null until the AI settings are known.
 * @param period the analysed period (set when the analysis starts).
 * @param targetGroupId the rule group for new rules; null = create the group [newGroupTitle] with the first rule.
 * @param appliedRuleIds created rules that already ran on the period; the rest can still be applied.
 */
@Immutable
data class RuleSuggestionsUiState(
    val aiReady: Boolean? = null,
    val periodChoice: SuggestionPeriod = SuggestionPeriod.DAYS_90,
    val period: Period? = null,
    val stage: SuggestStage = SuggestStage.INTRO,
    val error: Throwable? = null,
    val showConsent: Boolean = false,
    val batch: SuggestionBatch = SuggestionBatch.EMPTY,
    val groupsById: Map<String, TransactionGroup> = emptyMap(),
    val items: List<SuggestionItem> = emptyList(),
    val reference: SuggestionReference = SuggestionReference(),
    val ruleGroups: List<RuleGroup> = emptyList(),
    val targetGroupId: String? = null,
    val newGroupTitle: String = "",
    val creating: CreateProgress? = null,
    val apply: SuggestApply? = null,
    val appliedRuleIds: Set<String> = emptySet(),
) {
    val candidateCount: Int get() = batch.entries.size

    val createdItems: List<SuggestionItem> get() = items.filter { it.isCreated }

    /** The created rules that have not run on the period yet (e.g. those created after the first ones were applied). */
    val unappliedRuleIds: List<String>
        get() = items.mapNotNull { (it.status as? SuggestionStatus.Created)?.ruleId }.filterNot { it in appliedRuleIds }

    /** Selected and not created yet: what "Vytvořit vybraná pravidla" creates. */
    val pendingCount: Int get() = items.count { it.selected && !it.isCreated }

    val failedCount: Int get() = items.count { it.status is SuggestionStatus.Failed }

    /** Writes are on their way to the server: back is blocked, controls are disabled. */
    val isBusy: Boolean get() = creating != null || apply is SuggestApply.Running

    /** Leaving would throw away proposals the user has not acted on (a new set would cost another AI request). */
    val needsDiscardConfirm: Boolean
        get() = stage == SuggestStage.REVIEW && items.isNotEmpty() && items.none { it.isCreated }

    /** "Nová skupina „Návrhy AI“" is offered only when no group has that title yet. */
    val canCreateNewGroup: Boolean
        get() = ruleGroups.none { it.title.trim().equals(newGroupTitle.trim(), ignoreCase = true) }
}

sealed interface SuggestEvent {
    data class Message(@StringRes val res: Int, val arg: String? = null) : SuggestEvent
    data class Created(val created: Int, val failed: Int) : SuggestEvent
    data class Failure(val error: Throwable) : SuggestEvent
}

/**
 * "Navrhnout pravidla pomocí AI" (docs/PHASE4_NOTES.md F2). Reads uncategorised withdrawals and deposits of the chosen
 * period (read-only), sends a minimised and masked batch with the category and budget names to
 * [AiRepository.suggestRules] only after the user agreed, and creates the rules the user keeps (moment STORE, strict,
 * active). Applying them to existing transactions always goes through a dry run and a confirmation.
 *
 * @param newGroupTitle title of the rule group created for the rules when the user picks "new group".
 */
class RuleSuggestionsViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val ai: AiRepository,
    newGroupTitle: String,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(RuleSuggestionsUiState(newGroupTitle = newGroupTitle))
    val state: StateFlow<RuleSuggestionsUiState> = _state.asStateFlow()

    private val _events = Channel<SuggestEvent>(Channel.BUFFERED)
    val events: Flow<SuggestEvent> = _events.receiveAsFlow()

    /** The user agreed to send transactions to Google in this screen (asked again next time the screen opens). */
    private var consentGiven = false

    /** The user picked "Nová skupina „Návrhy AI“" in the group picker (kept when the groups are refreshed). */
    private var newGroupChosen = false

    private var analysisJob: Job? = null
    private var applyJob: Job? = null
    private var referenceJob: Job? = null

    /** Refreshes the reference data (groups, rules, names) silently while the review is visible; never the AI call. */
    internal val changeGate: ChangeGate = ChangeGate(viewModelScope, repository.changes) { refreshReference() }

    init {
        viewModelScope.launch {
            ai.settings
                .catch { _state.update { it.copy(aiReady = false) } }
                .collect { settings -> _state.update { it.copy(aiReady = settings.isReady) } }
        }
    }

    // ---- Intro ----

    fun setPeriod(choice: SuggestionPeriod) {
        if (_state.value.stage != SuggestStage.INTRO) return
        _state.update { it.copy(periodChoice = choice) }
    }

    /** "Navrhnout pravidla": asks for consent first (once per screen), then analyses. */
    fun start() {
        val s = _state.value
        if (s.aiReady != true || s.stage != SuggestStage.INTRO) return
        if (consentGiven) analyse() else _state.update { it.copy(showConsent = true) }
    }

    fun onConsentAgreed() {
        if (!_state.value.showConsent) return
        consentGiven = true
        _state.update { it.copy(showConsent = false) }
        analyse()
    }

    fun onConsentDismissed() = _state.update { it.copy(showConsent = false) }

    /** Retries a failed analysis with the same period (consent was already given). */
    fun retry() {
        if (_state.value.stage != SuggestStage.FAILED) return
        if (consentGiven) analyse() else backToIntro()
    }

    /** Back to the period choice; drops the proposals (only offered before anything was created). */
    fun backToIntro() {
        if (_state.value.isBusy) return
        analysisJob?.cancel()
        applyJob?.cancel()
        _state.update {
            it.copy(
                stage = SuggestStage.INTRO,
                error = null,
                batch = SuggestionBatch.EMPTY,
                groupsById = emptyMap(),
                items = emptyList(),
                apply = null,
                appliedRuleIds = emptySet(),
            )
        }
    }

    private fun analyse() {
        analysisJob?.cancel()
        val period = _state.value.periodChoice.toPeriod(today())
        _state.update {
            it.copy(
                stage = SuggestStage.LOADING_TRANSACTIONS,
                period = period,
                error = null,
                batch = SuggestionBatch.EMPTY,
                groupsById = emptyMap(),
                items = emptyList(),
                apply = null,
                appliedRuleIds = emptySet(),
            )
        }
        analysisJob = viewModelScope.launch {
            try {
                val (groups, reference) = coroutineScope {
                    val groups = async { loadUncategorised(period) }
                    val reference = async { loadReference() }
                    groups.await() to reference.await()
                }
                applyReference(reference)
                val batch = RuleSuggestionLogic.buildBatch(groups)
                if (batch.isEmpty) {
                    _state.update { it.copy(stage = SuggestStage.NOTHING_UNCATEGORISED, batch = batch) }
                    return@launch
                }
                _state.update {
                    it.copy(
                        stage = SuggestStage.ASKING_AI,
                        batch = batch,
                        groupsById = batch.entries.associate { entry -> entry.group.id to entry.group },
                    )
                }
                val suggestions = ai.suggestRules(
                    transactions = batch.candidates,
                    categories = reference.reference.categories,
                    budgets = reference.reference.budgets,
                )
                val items = RuleSuggestionLogic.buildItems(suggestions, batch, _state.value.reference)
                _state.update {
                    it.copy(
                        stage = if (items.isEmpty()) SuggestStage.NO_SUGGESTIONS else SuggestStage.REVIEW,
                        items = items,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(stage = SuggestStage.FAILED, error = e) }
            }
        }
    }

    // ---- Loading ----

    /** Withdrawals and deposits without a category in [period], newest first, at most [RuleSuggestionLogic.MAX_CANDIDATES]. */
    private suspend fun loadUncategorised(period: Period): List<TransactionGroup> = coroutineScope {
        val withdrawals = async { loadType(TransactionType.WITHDRAWAL, period) }
        val deposits = async { loadType(TransactionType.DEPOSIT, period) }
        RuleSuggestionLogic.combine(withdrawals.await(), deposits.await())
    }

    private suspend fun loadType(type: TransactionType, period: Period): List<TransactionGroup> {
        try {
            val query = RuleSuggestionLogic.searchQuery(type, period)
            return collectPages(MAX_SEARCH_PAGES) { page -> repository.searchTransactions(query, page) }
        } catch (_: FireflyException.Validation) {
            // The server could not parse the query (HTTP 500): filter its transaction list here instead.
        }
        val listType = if (type == TransactionType.WITHDRAWAL) TransactionListType.WITHDRAWAL else TransactionListType.DEPOSIT
        return collectPages(MAX_SCAN_PAGES) { page -> repository.transactions(page, listType, period.start, period.end) }
    }

    /**
     * Pages are merged by group and journal id (pages are cut by split); stops at the last page, at [maxPages] or once
     * there are enough usable groups. Keeps only groups with an uncategorised withdrawal or deposit split.
     */
    private suspend fun collectPages(
        maxPages: Int,
        load: suspend (page: Int) -> Page<TransactionGroup>,
    ): List<TransactionGroup> {
        var merged = emptyList<TransactionGroup>()
        var page = 1
        while (page <= maxPages) {
            val result = load(page)
            merged = merged.mergePage(result.items)
            val usable = merged.count { RuleSuggestionLogic.candidateSplit(it) != null }
            if (!result.hasMore || result.items.isEmpty() || usable >= RuleSuggestionLogic.MAX_CANDIDATES) break
            page++
        }
        return merged.filter { RuleSuggestionLogic.candidateSplit(it) != null }
    }

    private data class LoadedReference(val reference: SuggestionReference, val ruleGroups: List<RuleGroup>)

    private suspend fun loadReference(): LoadedReference = coroutineScope {
        // A blank query returns ALL categories / all active budgets (names only are sent to the AI).
        val categories = async { repository.autocompleteCategories("").map { it.name }.cleanNames() }
        val budgets = async { repository.autocompleteBudgets("").map { it.name }.cleanNames() }
        val rules = async { management.rules() }
        val groups = async { management.ruleGroups() }
        LoadedReference(
            reference = SuggestionReference(
                categories = categories.await(),
                budgets = budgets.await(),
                existingRules = rules.await(),
            ),
            ruleGroups = groups.await().sortedBy { it.order },
        )
    }

    private fun List<String>.cleanNames(): List<String> =
        map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun applyReference(loaded: LoadedReference) {
        _state.update { s ->
            val groups = loaded.ruleGroups
            val newGroupExists = groups.any { it.title.trim().equals(s.newGroupTitle.trim(), ignoreCase = true) }
            val target = when {
                s.targetGroupId != null && groups.any { it.id == s.targetGroupId } -> s.targetGroupId
                // The user picked "new group" and it still does not exist: keep that choice on a refresh.
                s.targetGroupId == null && newGroupChosen && !newGroupExists -> null
                else -> defaultTargetGroup(groups, s.newGroupTitle)
            }
            // Created rules deleted or renamed meanwhile (e.g. in the editor behind "Otevřít pravidlo") are followed.
            val items = s.items.map { item ->
                val known = RuleSuggestionLogic.recoverSent(item, loaded.reference.existingRules)
                val synced = RuleSuggestionLogic.syncCreated(known, loaded.reference.existingRules)
                RuleSuggestionLogic.revalidate(synced, s.batch, loaded.reference)
            }
            s.copy(
                reference = loaded.reference,
                ruleGroups = groups,
                targetGroupId = target,
                items = RuleSuggestionLogic.withConflicts(items),
            )
        }
    }

    /** An existing group with the AI group title, else the first group; null (= create one) when there are none. */
    private fun defaultTargetGroup(groups: List<RuleGroup>, newGroupTitle: String): String? =
        groups.firstOrNull { it.title.trim().equals(newGroupTitle.trim(), ignoreCase = true) }?.id
            ?: groups.firstOrNull()?.id

    /** Silent reload of groups, rules and names (after writes here or elsewhere); the proposals stay. */
    private fun refreshReference() {
        val s = _state.value
        if (s.stage != SuggestStage.REVIEW || s.isBusy) return
        referenceJob?.cancel()
        referenceJob = viewModelScope.launch {
            rulesCatching { loadReference() }.onSuccess { applyReference(it) }
        }
    }

    // ---- Review ----

    /** Changes one proposal that is not created yet (nothing changes while rules are being created). */
    private fun updateItem(key: Int, transform: (item: SuggestionItem, state: RuleSuggestionsUiState) -> SuggestionItem) {
        _state.update { s ->
            if (s.creating != null) return@update s
            val items = s.items.map { if (it.key == key && !it.isCreated) transform(it, s) else it }
            s.copy(items = RuleSuggestionLogic.withConflicts(items))
        }
    }

    fun setSelected(key: Int, selected: Boolean) = updateItem(key) { item, _ -> item.copy(selected = selected) }

    fun toggleExpanded(key: Int) = _state.update { s ->
        s.copy(items = s.items.map { if (it.key == key) it.copy(expanded = !it.expanded) else it })
    }

    fun setTriggerValue(key: Int, value: String) = updateItem(key) { item, s ->
        RuleSuggestionLogic.revalidate(item.copy(triggerValue = value, edited = true), s.batch, s.reference)
    }

    fun setActionValue(key: Int, value: String) = updateItem(key) { item, s ->
        RuleSuggestionLogic.revalidate(item.copy(actionValue = value, edited = true), s.batch, s.reference)
    }

    /** [groupId] null = the new group "Návrhy AI". */
    fun setTargetGroup(groupId: String?) {
        val s = _state.value
        if (s.isBusy || (groupId == null && !s.canCreateNewGroup)) return
        newGroupChosen = groupId == null
        _state.update { it.copy(targetGroupId = groupId) }
    }

    // ---- Creating ----

    /**
     * Creates the selected proposals one by one; a failure is shown on its card and the rest continue. Proposals that
     * failed before are looked up first: when only the answer was lost, the rule exists and is not created again.
     */
    fun createSelected() {
        val s = _state.value
        if (s.stage != SuggestStage.REVIEW || s.isBusy || s.apply != null) return
        val keys = s.items.filter { it.selected && !it.isCreated }.map { it.key }
        if (keys.isEmpty()) return
        if (s.items.any { it.key in keys && it.hasErrors }) {
            _state.update { st ->
                st.copy(items = st.items.map { if (it.key in keys && it.hasErrors) it.copy(expanded = true) else it })
            }
            _events.trySend(SuggestEvent.Message(R.string.rules_ai_fix_errors))
            return
        }
        referenceJob?.cancel()
        _state.update { it.copy(creating = CreateProgress(0, keys.size)) }
        viewModelScope.launch {
            val groupId = try {
                recoverSentRules(keys)
                ensureTargetGroup()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(creating = null) }
                _events.send(SuggestEvent.Failure(e))
                return@launch
            }
            val taken = HashSet<String>()
            _state.value.reference.existingRules.mapTo(taken) { it.title }
            _state.value.items.mapNotNullTo(taken) { (it.status as? SuggestionStatus.Created)?.title }
            var created = 0
            var failed = 0
            keys.forEachIndexed { index, key ->
                val item = _state.value.items.firstOrNull { it.key == key } ?: return@forEachIndexed
                if (item.isCreated) {
                    created++
                    _state.update { it.copy(creating = CreateProgress(index + 1, keys.size)) }
                    return@forEachIndexed
                }
                setStatus(key, SuggestionStatus.Creating)
                val title = RuleSuggestionLogic.uniqueTitle(item.title, taken)
                taken += title
                val draft = item.toDraft(groupId, title)
                rulesCatching { management.createRule(draft) }
                    .onSuccess { rule ->
                        created++
                        taken += rule.title
                        setStatus(key, SuggestionStatus.Created(rule.id, rule.title))
                    }
                    .onFailure { e ->
                        failed++
                        setStatus(key, SuggestionStatus.Failed(e, sent = draft))
                    }
                _state.update { it.copy(creating = CreateProgress(index + 1, keys.size)) }
            }
            _state.update { it.copy(creating = null) }
            _events.send(SuggestEvent.Created(created, failed))
            refreshReference()
        }
    }

    /** Reads the rules again when some of [keys] failed before, and marks the ones that are on the server as created. */
    private suspend fun recoverSentRules(keys: List<Int>) {
        if (_state.value.items.none { it.key in keys && (it.status as? SuggestionStatus.Failed)?.sent != null }) return
        val rules = management.rules()
        _state.update { s ->
            s.copy(
                reference = s.reference.copy(existingRules = rules),
                items = s.items.map { if (it.key in keys) RuleSuggestionLogic.recoverSent(it, rules) else it },
            )
        }
    }

    private fun setStatus(key: Int, status: SuggestionStatus) = _state.update { s ->
        s.copy(
            items = s.items.map { item ->
                if (item.key != key) {
                    item
                } else {
                    item.copy(
                        status = status,
                        selected = if (status is SuggestionStatus.Created) false else item.selected,
                        expanded = if (status is SuggestionStatus.Failed) true else item.expanded,
                    )
                }
            },
        )
    }

    /** The chosen group, or the new group "Návrhy AI" created now (reused when it already exists). */
    private suspend fun ensureTargetGroup(): String {
        _state.value.targetGroupId?.let { return it }
        val title = _state.value.newGroupTitle
        val group = try {
            management.createRuleGroup(RuleGroupDraft(title = title, active = true))
        } catch (e: FireflyException.Validation) {
            // Most likely the title is taken (a group created elsewhere meanwhile): use that group.
            management.ruleGroups().firstOrNull { it.title.trim().equals(title.trim(), ignoreCase = true) } ?: throw e
        }
        _state.update { s ->
            s.copy(
                targetGroupId = group.id,
                ruleGroups = if (s.ruleGroups.any { it.id == group.id }) s.ruleGroups else s.ruleGroups + group,
            )
        }
        return group.id
    }

    // ---- Apply to existing transactions ----

    /**
     * Dry run of every created rule that was not applied yet over the analysed period, then the confirmation with the number of transactions
     * and the ones whose category or budget would be replaced. Each rule is read again first: its current conditions and
     * actions decide what is reported, and a rule deleted meanwhile is skipped (its suggestion becomes a proposal again).
     */
    fun startApply() {
        val s = _state.value
        val period = s.period ?: return
        val ruleIds = s.unappliedRuleIds
        if (ruleIds.isEmpty() || s.isBusy || s.apply != null) return
        _state.update { it.copy(apply = SuggestApply.Checking(0, ruleIds.size)) }
        applyJob?.cancel()
        applyJob = viewModelScope.launch {
            try {
                val matched = LinkedHashSet<String>()
                val overwrites = ArrayList<ApplyOverwrite>()
                val existing = ArrayList<String>()
                val deleted = ArrayList<String>()
                ruleIds.forEachIndexed { index, id ->
                    try {
                        val rule = management.rule(id)
                        val groups = management.testRule(id, period.start, period.end)
                        groups.mapTo(matched) { it.id }
                        overwrites += RuleSuggestionLogic.overwrites(rule, groups)
                        existing += id
                    } catch (_: FireflyException.NotFound) {
                        deleted += id
                    }
                    _state.update { it.copy(apply = SuggestApply.Checking(index + 1, ruleIds.size)) }
                }
                if (deleted.isNotEmpty()) forgetDeletedRules(deleted)
                _state.update {
                    it.copy(
                        apply = when {
                            existing.isEmpty() -> null
                            matched.isEmpty() -> SuggestApply.NothingToDo
                            else -> SuggestApply.Confirm(
                                ruleIds = existing,
                                count = matched.size,
                                overwrites = overwrites.distinctBy { o -> o.groupId to o.field },
                            )
                        },
                    )
                }
                if (existing.isEmpty()) _events.send(SuggestEvent.Message(R.string.rules_ai_apply_rules_gone))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(apply = null) }
                _events.send(SuggestEvent.Failure(e))
            }
        }
    }

    /** Created suggestions whose rules no longer exist become unselected proposals again. */
    private fun forgetDeletedRules(ruleIds: Collection<String>) = _state.update { s ->
        val reference = s.reference.copy(existingRules = s.reference.existingRules.filter { it.id !in ruleIds })
        val items = s.items.map { item ->
            val created = item.status as? SuggestionStatus.Created
            if (created != null && created.ruleId in ruleIds) {
                RuleSuggestionLogic.revalidate(item.copy(status = SuggestionStatus.Idle, selected = false), s.batch, reference)
            } else {
                item
            }
        }
        s.copy(reference = reference, items = RuleSuggestionLogic.withConflicts(items))
    }

    /** The user confirmed: runs the created rules on the period (irreversible); a rule deleted meanwhile is skipped. */
    fun confirmApply() {
        val s = _state.value
        val confirm = s.apply as? SuggestApply.Confirm ?: return
        val period = s.period ?: return
        _state.update { it.copy(apply = SuggestApply.Running(0, confirm.ruleIds.size)) }
        applyJob = viewModelScope.launch {
            try {
                val deleted = ArrayList<String>()
                confirm.ruleIds.forEachIndexed { index, id ->
                    try {
                        management.applyRule(id, period.start, period.end)
                        _state.update { it.copy(appliedRuleIds = it.appliedRuleIds + id) }
                    } catch (_: FireflyException.NotFound) {
                        deleted += id
                    }
                    _state.update { it.copy(apply = SuggestApply.Running(index + 1, confirm.ruleIds.size)) }
                }
                if (deleted.isNotEmpty()) forgetDeletedRules(deleted)
                _state.update { it.copy(apply = null) }
                _events.send(SuggestEvent.Message(R.string.rules_apply_done, period.label))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val unknown = applyOutcomeUnknown(e)
                _state.update { it.copy(apply = if (unknown) SuggestApply.Unknown(e) else null) }
                if (!unknown) _events.send(SuggestEvent.Failure(e))
            }
        }
    }

    /** Closes the apply dialogs; a running apply cannot be stopped (it is already on the server). */
    fun dismissApply() {
        if (_state.value.apply is SuggestApply.Running) return
        applyJob?.cancel()
        _state.update { it.copy(apply = null) }
    }

    private companion object {
        /** Search pages hold 50 splits; 4 pages give the 100 groups in nearly every case. */
        const val MAX_SEARCH_PAGES = 4

        /** Without the search, the whole list of the type is filtered here: at most 10 pages (500 splits). */
        const val MAX_SCAN_PAGES = 10
    }
}
