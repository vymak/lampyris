package cz.vymak.lampyris.ui.rules

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/** A rule group with its rules in execution order. [orphan] = the rules' group is not in the group list. */
@androidx.compose.runtime.Immutable
data class RuleGroupSection(
    val group: RuleGroup,
    val rules: List<Rule>,
    val orphan: Boolean = false,
)

/**
 * State of [RulesScreen].
 *
 * @param busyRuleIds rules with a switch or move request in flight (their controls are disabled).
 * @param transientError a failed refresh while data is shown; the screen shows it once in a snackbar.
 */
data class RulesUiState(
    val content: LoadState<List<RuleGroupSection>> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    val searchActive: Boolean = false,
    val query: String = "",
    val busyRuleIds: Set<String> = emptySet(),
    val busyGroupIds: Set<String> = emptySet(),
    val groupDialog: RuleGroupDialogState? = null,
    val transientError: Throwable? = null,
    /** A Gemini key and model are set up ("Navrhnout pravidla pomocí AI" is offered); null until known. */
    val aiReady: Boolean? = null,
    /** False: the AI is a locked part of Lampyris Plus. */
    val aiUnlocked: Boolean = false,
    /** The tip pointing to the AI settings was closed for good (shared with the editor's AI tip); hidden until known. */
    val aiTipDismissed: Boolean = true,
)

sealed interface RulesEvent {
    data class Message(@StringRes val res: Int, val arg: String? = null) : RulesEvent
    data class Failure(val error: Throwable) : RulesEvent
}

/** Groups sorted by order, rules by order (then id); rules of unknown groups go to extra sections at the end. */
internal fun buildRuleSections(groups: List<RuleGroup>, rules: List<Rule>): List<RuleGroupSection> {
    val ruleOrder = compareBy<Rule>({ it.order }, { it.id.toLongOrNull() ?: Long.MAX_VALUE }, { it.id })
    val byGroup = rules.groupBy { it.groupId }
    val known = groups.mapTo(HashSet()) { it.id }
    val sections = groups.distinctBy { it.id }.sortedBy { it.order }.map { group ->
        RuleGroupSection(group = group, rules = byGroup[group.id].orEmpty().sortedWith(ruleOrder))
    }
    val orphans = byGroup.filterKeys { it !in known }.map { (groupId, groupRules) ->
        RuleGroupSection(
            group = RuleGroup(
                id = groupId,
                title = groupRules.firstNotNullOfOrNull { it.groupTitle } ?: groupId,
                description = null,
                order = Int.MAX_VALUE,
                active = true,
            ),
            rules = groupRules.sortedWith(ruleOrder),
            orphan = true,
        )
    }
    return sections + orphans
}

/** The sections with rules whose title matches [query] (diacritics and case ignored); all for a blank query. */
internal fun List<RuleGroupSection>.filterByRuleTitle(query: String): List<RuleGroupSection> {
    val key = query.trim().searchKey()
    if (key.isEmpty()) return this
    return mapNotNull { section ->
        val rules = section.rules.filter { key in it.title.searchKey() }
        if (rules.isEmpty()) null else section.copy(rules = rules)
    }
}

/**
 * The rules of [groupId] in the order of [ruleIds] (rules not listed there last); only the order changes, a rule that
 * was edited or switched meanwhile stays as it is.
 */
internal fun List<RuleGroupSection>.withRuleOrder(groupId: String, ruleIds: List<String>): List<RuleGroupSection> {
    val position = ruleIds.withIndex().associate { (index, id) -> id to index }
    return map { section ->
        if (section.group.id != groupId) section
        else section.copy(rules = section.rules.sortedBy { position[it.id] ?: Int.MAX_VALUE })
    }
}

/**
 * @param aiTipDismissed the stored "Skrýt tip" of the AI tips (SettingsRepository.aiTipDismissed, the same flag as the
 *   editor's tip: both point to the AI key in Settings); [persistAiTipDismissed] stores it.
 */
class RulesViewModel(
    private val management: ManagementRepository,
    repository: FireflyRepository,
    aiSettings: Flow<AiSettings> = emptyFlow(),
    today: () -> LocalDate = { LocalDate.now() },
    aiTipDismissed: Flow<Boolean> = flowOf(false),
    private val persistAiTipDismissed: suspend () -> Unit = {},
) : ViewModel() {

    private val _state = MutableStateFlow(RulesUiState())
    val state: StateFlow<RulesUiState> = _state.asStateFlow()

    private val _events = Channel<RulesEvent>(Channel.BUFFERED)
    val events: Flow<RulesEvent> = _events.receiveAsFlow()

    /** "Použít na existující transakce" of a group. */
    val apply = RuleApplyController(management, viewModelScope, today)

    private var loadJob: Job? = null

    /** "Skrýt tip" was tapped in this screen (wins over a stored value that has not caught up yet). */
    private var aiTipClosedHere = false

    private enum class LoadMode { INITIAL, REFRESH, SILENT }

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        load(LoadMode.INITIAL)
        changeGate = ChangeGate(viewModelScope, repository.changes) { load(LoadMode.SILENT) }
        viewModelScope.launch {
            aiSettings
                .catch { _state.update { it.copy(aiReady = false) } }
                .collect { settings -> _state.update { it.copy(aiReady = settings.isReady, aiUnlocked = settings.unlocked) } }
        }
        viewModelScope.launch {
            aiTipDismissed
                .distinctUntilChanged()
                .catch { /* Unreadable settings: the tip stays hidden. */ }
                // Once closed here it stays closed even if the stored value lags behind.
                .collect { dismissed -> _state.update { it.copy(aiTipDismissed = dismissed || aiTipClosedHere) } }
        }
        viewModelScope.launch {
            apply.results.collect { result ->
                when (result) {
                    is ApplyResult.Done -> _events.send(RulesEvent.Message(R.string.rules_apply_done, result.period.label))
                    is ApplyResult.Failed -> _events.send(RulesEvent.Failure(result.error))
                }
            }
        }
    }

    fun refresh() = load(LoadMode.REFRESH)

    fun retry() = load(LoadMode.INITIAL)

    fun onTransientErrorShown() = _state.update { it.copy(transientError = null) }

    fun setSearchActive(active: Boolean) =
        _state.update { it.copy(searchActive = active, query = if (active) it.query else "") }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    /** "Skrýt tip": hidden at once and for good (stored in the app settings, shared with the editor's AI tip). */
    fun dismissAiTip() {
        aiTipClosedHere = true
        _state.update { it.copy(aiTipDismissed = true) }
        viewModelScope.launch {
            try {
                persistAiTipDismissed()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not stored: the tip comes back next time.
            }
        }
    }

    private fun load(mode: LoadMode) {
        // A silent reload must not replace an optimistic change that is still being saved.
        if (mode == LoadMode.SILENT && _state.value.busyRuleIds.isNotEmpty()) return
        loadJob?.cancel()
        _state.update { s ->
            when (mode) {
                LoadMode.INITIAL -> s.copy(content = LoadState.Loading, isRefreshing = false)
                LoadMode.REFRESH -> s.copy(isRefreshing = true)
                LoadMode.SILENT -> s
            }
        }
        loadJob = viewModelScope.launch {
            rulesCatching { fetch() }
                .onSuccess { sections ->
                    _state.update { it.copy(content = LoadState.Success(sections), isRefreshing = false) }
                }
                .onFailure { e ->
                    _state.update { s ->
                        val hasData = s.content is LoadState.Success
                        when {
                            hasData && mode == LoadMode.REFRESH -> s.copy(isRefreshing = false, transientError = e)
                            hasData && mode == LoadMode.SILENT -> s
                            else -> s.copy(content = LoadState.Error(e), isRefreshing = false)
                        }
                    }
                }
        }
    }

    private suspend fun fetch(): List<RuleGroupSection> = coroutineScope {
        val groups = async { management.ruleGroups() }
        val rules = async { management.rules() }
        buildRuleSections(groups.await(), rules.await())
    }

    private fun sections(): List<RuleGroupSection> = _state.value.content.dataOrNull.orEmpty()

    private fun updateSections(transform: (List<RuleGroupSection>) -> List<RuleGroupSection>) {
        _state.update { s ->
            val data = (s.content as? LoadState.Success)?.data ?: return@update s
            s.copy(content = LoadState.Success(transform(data)))
        }
    }

    private fun replaceRule(ruleId: String, transform: (Rule) -> Rule) = updateSections { sections ->
        sections.map { section ->
            if (section.rules.none { it.id == ruleId }) {
                section
            } else {
                section.copy(rules = section.rules.map { if (it.id == ruleId) transform(it) else it })
            }
        }
    }

    // ---- Rules ----

    /**
     * Switches a rule on or off right away with a partial update of only `active`: re-sending the cached trigger and
     * action lists would replace the stored ones and revert edits made elsewhere meanwhile.
     */
    fun setRuleActive(rule: Rule, active: Boolean) {
        if (rule.id in _state.value.busyRuleIds || rule.active == active) return
        replaceRule(rule.id) { it.copy(active = active) }
        _state.update { it.copy(busyRuleIds = it.busyRuleIds + rule.id) }
        viewModelScope.launch {
            rulesCatching { management.setRuleActive(rule.id, active) }
                .onSuccess { saved -> replaceRule(rule.id) { saved.copy(groupTitle = saved.groupTitle ?: it.groupTitle) } }
                .onFailure { e ->
                    replaceRule(rule.id) { it.copy(active = rule.active) }
                    _events.send(RulesEvent.Failure(e))
                }
            _state.update { it.copy(busyRuleIds = it.busyRuleIds - rule.id) }
        }
    }

    /** Moves a rule one place up (-1) or down (+1) inside its group; the order comes back when the request fails. */
    fun moveRule(rule: Rule, delta: Int) {
        if (rule.id in _state.value.busyRuleIds) return
        val section = sections().firstOrNull { s -> s.rules.any { it.id == rule.id } } ?: return
        val index = section.rules.indexOfFirst { it.id == rule.id }
        val target = index + delta
        if (target !in section.rules.indices) return
        updateSections { sections ->
            sections.map { s ->
                if (s.group.id != section.group.id) {
                    s
                } else {
                    val reordered = s.rules.toMutableList().apply { add(target, removeAt(index)) }
                    s.copy(rules = reordered)
                }
            }
        }
        _state.update { it.copy(busyRuleIds = it.busyRuleIds + rule.id) }
        viewModelScope.launch {
            val result = rulesCatching { management.moveRule(rule.id, delta) }
            _state.update { it.copy(busyRuleIds = it.busyRuleIds - rule.id) }
            result.onFailure { e ->
                // Not left to the reload below: without a connection it fails too.
                updateSections { it.withRuleOrder(section.group.id, section.rules.map(Rule::id)) }
                _events.send(RulesEvent.Failure(e))
            }
            // The server renumbers the neighbours; always show its order.
            load(LoadMode.SILENT)
        }
    }

    // ---- Groups ----

    fun openNewGroup() = _state.update { it.copy(groupDialog = RuleGroupDialogState(group = null)) }

    fun openEditGroup(group: RuleGroup) = _state.update { it.copy(groupDialog = RuleGroupDialogState(group = group)) }

    fun dismissGroupDialog() = _state.update { s ->
        if (s.groupDialog?.saving == true) s else s.copy(groupDialog = null)
    }

    fun saveGroup(draft: RuleGroupDraft) {
        val dialog = _state.value.groupDialog ?: return
        if (dialog.saving) return
        _state.update { it.copy(groupDialog = dialog.copy(saving = true, error = null)) }
        viewModelScope.launch {
            rulesCatching {
                val group = dialog.group
                if (group == null) management.createRuleGroup(draft) else management.updateRuleGroup(group.id, draft)
            }
                .onSuccess {
                    _state.update { it.copy(groupDialog = null) }
                    _events.send(
                        RulesEvent.Message(
                            if (dialog.group == null) R.string.rules_group_created else R.string.rules_group_saved,
                        ),
                    )
                    load(LoadMode.SILENT)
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
                    if (titleError == null) _events.send(RulesEvent.Failure(e))
                }
        }
    }

    /** Deletes the group and ALL its rules (the caller has confirmed). */
    fun deleteGroup(group: RuleGroup) {
        if (group.id in _state.value.busyGroupIds) return
        _state.update { it.copy(busyGroupIds = it.busyGroupIds + group.id) }
        viewModelScope.launch {
            rulesCatching { management.deleteRuleGroup(group.id) }
                .onSuccess {
                    updateSections { sections -> sections.filterNot { it.group.id == group.id } }
                    _events.send(RulesEvent.Message(R.string.rules_group_deleted, group.title))
                }
                .onFailure { e -> _events.send(RulesEvent.Failure(e)) }
            _state.update { it.copy(busyGroupIds = it.busyGroupIds - group.id) }
            load(LoadMode.SILENT)
        }
    }

    /** Starts "apply to existing transactions" for a group: period, dry run, confirmation. */
    fun applyGroup(group: RuleGroup) {
        val rules = sections().flatMap { it.rules }
        apply.begin(ApplyTarget.forGroup(group, rules))
    }
}
