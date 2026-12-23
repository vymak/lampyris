package cz.vymak.lampyris.ui.rules

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.cardBorder
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * "Pravidla": the rule groups in execution order, each with its rules (title, a short summary, an active switch that
 * saves at once, move up/down). Group menu: add a rule, edit, test, apply to existing transactions (period, dry run,
 * confirmation), delete (with all its rules). FAB = new rule; "Nová skupina" in the top bar; search by rule title.
 * When a Gemini key is set up, "Navrhnout pravidla pomocí AI" ([onSuggestRules]) is in the top bar and as a card at the
 * top of the list; otherwise a closable tip points to the AI settings.
 */
@Composable
fun RulesScreen(
    onBack: () -> Unit,
    onOpenRule: (ruleId: String) -> Unit,
    onAddRule: (groupId: String?) -> Unit,
    onTestGroup: (groupId: String) -> Unit,
    onSuggestRules: () -> Unit,
    onOpenPlus: () -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: RulesViewModel = viewModel {
        RulesViewModel(
            container.management,
            container.repository,
            aiSettings = container.ai.settings,
            aiTipDismissed = container.settingsRepository.settings.map { it.aiTipDismissed },
            persistAiTipDismissed = { container.settingsRepository.setAiTipDismissed(true) },
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val applyFlow by viewModel.apply.flow.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message = when (event) {
                is RulesEvent.Message ->
                    if (event.arg != null) resources.getString(event.res, event.arg) else resources.getString(event.res)
                is RulesEvent.Failure -> errorMessage(resources, event.error)
            }
            // In the screen scope, so the next event does not cancel the snackbar of this one.
            scope.launch { snackbarHostState.showRulesMessage(message, long = event is RulesEvent.Failure) }
        }
    }

    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnOpenRule by rememberUpdatedState(onOpenRule)
    val currentOnAddRule by rememberUpdatedState(onAddRule)
    val currentOnTestGroup by rememberUpdatedState(onTestGroup)
    val currentOnSuggestRules by rememberUpdatedState(onSuggestRules)
    val currentOnOpenPlus by rememberUpdatedState(onOpenPlus)
    val actions = remember(viewModel) {
        object : RulesActions {
            override fun onBack() = currentOnBack()
            override fun onRefresh() = viewModel.refresh()
            override fun onRetry() = viewModel.retry()
            override fun onTransientErrorShown() = viewModel.onTransientErrorShown()
            override fun onSearchActiveChange(active: Boolean) = viewModel.setSearchActive(active)
            override fun onQueryChange(query: String) = viewModel.setQuery(query)
            override fun onOpenRule(rule: Rule) = currentOnOpenRule(rule.id)
            override fun onAddRule(groupId: String?) = currentOnAddRule(groupId)
            override fun onRuleActiveChange(rule: Rule, active: Boolean) = viewModel.setRuleActive(rule, active)
            override fun onMoveRule(rule: Rule, delta: Int) = viewModel.moveRule(rule, delta)
            override fun onNewGroup() = viewModel.openNewGroup()
            override fun onEditGroup(group: RuleGroup) = viewModel.openEditGroup(group)
            override fun onTestGroup(group: RuleGroup) = currentOnTestGroup(group.id)
            override fun onApplyGroup(group: RuleGroup) = viewModel.applyGroup(group)
            override fun onDeleteGroup(group: RuleGroup) = viewModel.deleteGroup(group)
            override fun onSuggestRules() = currentOnSuggestRules()
            override fun onDismissAiTip() = viewModel.dismissAiTip()
            override fun onOpenPlus() = currentOnOpenPlus()
        }
    }

    RulesContent(state = state, snackbarHostState = snackbarHostState, actions = actions)

    state.groupDialog?.let { dialog ->
        val sections = state.content.let { (it as? LoadState.Success)?.data }.orEmpty()
        RuleGroupDialog(
            state = dialog,
            existingTitles = sections.filter { !it.orphan && it.group.id != dialog.group?.id }.map { it.group.title },
            onDismiss = viewModel::dismissGroupDialog,
            onSave = { draft: RuleGroupDraft -> viewModel.saveGroup(draft) },
        )
    }

    RuleApplyDialogs(
        flow = applyFlow,
        onPeriodPicked = viewModel.apply::onPeriodPicked,
        onConfirm = viewModel.apply::confirm,
        onDismiss = viewModel.apply::dismiss,
    )
}

/** Callbacks of [RulesContent]. */
interface RulesActions {
    fun onBack()
    fun onRefresh()
    fun onRetry()
    fun onTransientErrorShown()
    fun onSearchActiveChange(active: Boolean)
    fun onQueryChange(query: String)
    fun onOpenRule(rule: Rule)
    fun onAddRule(groupId: String?)
    fun onRuleActiveChange(rule: Rule, active: Boolean)
    fun onMoveRule(rule: Rule, delta: Int)
    fun onNewGroup()
    fun onEditGroup(group: RuleGroup)
    fun onTestGroup(group: RuleGroup)
    fun onApplyGroup(group: RuleGroup)

    /** Called after the user confirmed the deletion. */
    fun onDeleteGroup(group: RuleGroup)

    /** "Navrhnout pravidla pomocí AI" (only offered when the AI is set up). */
    fun onSuggestRules()
    fun onDismissAiTip()

    /** The tip while the AI is a locked part of Lampyris Plus. */
    fun onOpenPlus()
}

/** Stateless content of [RulesScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RulesContent(
    state: RulesUiState,
    snackbarHostState: SnackbarHostState,
    actions: RulesActions,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var deleteGroupId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(state.transientError) {
        val error = state.transientError ?: return@LaunchedEffect
        val message = errorMessage(resources, error)
        actions.onTransientErrorShown()
        scope.launch { snackbarHostState.showRulesMessage(message) }
    }

    if (state.searchActive) {
        BackHandler { actions.onSearchActiveChange(false) }
    }

    val scrolled = scrollBehavior.state.overlappedFraction > 0.01f
    val barColor by animateColorAsState(
        targetValue = if (scrolled) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        label = "rulesBarColor",
    )
    val busy = state.busyGroupIds.isNotEmpty()

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column(modifier = Modifier.background(barColor)) {
                MediumTopAppBar(
                    title = { Text(stringResource(R.string.rules_title)) },
                    navigationIcon = {
                        IconButton(onClick = actions::onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.common_back),
                            )
                        }
                    },
                    actions = {
                        if (state.aiReady == true) {
                            IconButton(onClick = actions::onSuggestRules) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = stringResource(R.string.rules_ai_suggest),
                                )
                            }
                        }
                        IconButton(onClick = { actions.onSearchActiveChange(!state.searchActive) }) {
                            Icon(
                                imageVector = if (state.searchActive) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = stringResource(
                                    if (state.searchActive) R.string.rules_search_close else R.string.rules_search_open,
                                ),
                            )
                        }
                        IconButton(onClick = actions::onNewGroup) {
                            Icon(
                                imageVector = Icons.Rounded.CreateNewFolder,
                                contentDescription = stringResource(R.string.rules_new_group),
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent,
                    ),
                    scrollBehavior = scrollBehavior,
                )
                AnimatedVisibility(
                    visible = state.searchActive,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    RulesSearchField(query = state.query, onQueryChange = actions::onQueryChange)
                }
                Box(modifier = Modifier.fillMaxWidth().height(4.dp)) {
                    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { actions.onAddRule(null) },
                icon = { Icon(imageVector = Icons.Rounded.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.rules_new_rule)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = actions::onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .rulesPaddingExceptBottom(innerPadding, LocalLayoutDirection.current),
        ) {
            AnimatedContent(
                targetState = state.content,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                contentKey = { it.rulesKind },
                label = "rulesContent",
            ) { content ->
                when (content) {
                    is LoadState.Loading -> RulesSkeleton()
                    is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item(key = "error") {
                            ErrorState(
                                error = content.error,
                                onRetry = actions::onRetry,
                                modifier = Modifier.fillParentMaxSize(),
                            )
                        }
                    }
                    is LoadState.Success -> RulesList(
                        sections = content.data,
                        query = state.query,
                        busyRuleIds = state.busyRuleIds,
                        busyGroupIds = state.busyGroupIds,
                        aiReady = state.aiReady,
                        aiUnlocked = state.aiUnlocked,
                        aiTipDismissed = state.aiTipDismissed,
                        bottomPadding = innerPadding.calculateBottomPadding(),
                        actions = actions,
                        onDeleteGroupRequest = { deleteGroupId = it.id },
                    )
                }
            }
        }
    }

    val sections = (state.content as? LoadState.Success)?.data.orEmpty()
    val groupToDelete = deleteGroupId?.let { id -> sections.firstOrNull { it.group.id == id } }
    if (deleteGroupId != null && groupToDelete == null) {
        // The group disappeared (reload); nothing left to confirm.
        LaunchedEffect(Unit) { deleteGroupId = null }
    }
    if (groupToDelete != null) {
        val count = groupToDelete.rules.size
        ConfirmDialog(
            title = stringResource(R.string.rules_group_delete_title, groupToDelete.group.title),
            text = if (count == 0) {
                stringResource(R.string.rules_group_delete_text_empty)
            } else {
                stringResource(
                    R.string.rules_group_delete_text,
                    pluralStringResource(R.plurals.rules_rules_count, count, count),
                )
            },
            confirmLabel = stringResource(R.string.rules_group_delete_confirm),
            destructive = true,
            icon = Icons.Rounded.DeleteForever,
            onConfirm = {
                deleteGroupId = null
                actions.onDeleteGroup(groupToDelete.group)
            },
            onDismiss = { deleteGroupId = null },
        )
    }
}

@Composable
private fun RulesSearchField(query: String, onQueryChange: (String) -> Unit) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
            .focusRequester(focusRequester),
        placeholder = { Text(stringResource(R.string.rules_search_placeholder)) },
        leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_clear))
                }
            }
        } else {
            null
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
    )
}

@Composable
private fun RulesList(
    sections: List<RuleGroupSection>,
    query: String,
    busyRuleIds: Set<String>,
    busyGroupIds: Set<String>,
    aiReady: Boolean?,
    aiUnlocked: Boolean,
    aiTipDismissed: Boolean,
    bottomPadding: Dp,
    actions: RulesActions,
    onDeleteGroupRequest: (RuleGroup) -> Unit,
) {
    val searching = query.isNotBlank()
    val visible = remember(sections, query) { sections.filterByRuleTitle(query) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        // Room for the extended FAB under the last rule.
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp + bottomPadding),
    ) {
        if (!searching && aiReady == true && sections.isNotEmpty()) {
            item(key = "ai-suggest", contentType = "ai") {
                AiSuggestCard(
                    onClick = actions::onSuggestRules,
                    modifier = Modifier
                        .animateItem()
                        .padding(top = 4.dp, bottom = 12.dp),
                )
            }
        } else if (!searching && aiReady == false && !aiTipDismissed) {
            item(key = "ai-tip", contentType = "ai") {
                AiRulesTip(
                    onOpenPlus = actions::onOpenPlus.takeUnless { aiUnlocked },
                    onDismiss = actions::onDismissAiTip,
                    modifier = Modifier
                        .animateItem()
                        .padding(top = 4.dp, bottom = 8.dp),
                )
            }
        }
        when {
            sections.isEmpty() -> item(key = "empty") {
                EmptyState(
                    icon = Icons.AutoMirrored.Rounded.Rule,
                    title = stringResource(R.string.rules_empty_title),
                    message = stringResource(R.string.rules_empty_message),
                    modifier = Modifier.fillParentMaxSize(),
                    action = {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { actions.onAddRule(null) },
                                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(ButtonDefaults.IconSize),
                                )
                                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                Text(stringResource(R.string.rules_new_rule))
                            }
                            if (aiReady == true) {
                                FilledTonalButton(
                                    onClick = actions::onSuggestRules,
                                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(ButtonDefaults.IconSize),
                                    )
                                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                    Text(stringResource(R.string.rules_ai_suggest_short))
                                }
                            }
                        }
                    },
                )
            }
            searching && visible.isEmpty() -> item(key = "no-match") {
                EmptyState(
                    icon = Icons.Rounded.SearchOff,
                    title = stringResource(R.string.common_empty_search),
                    message = stringResource(R.string.rules_search_empty, query.trim()),
                    modifier = Modifier.fillParentMaxSize(),
                )
            }
            else -> visible.forEachIndexed { sectionIndex, section ->
                val group = section.group
                item(key = "group-${group.id}", contentType = "group") {
                    GroupHeader(
                        section = section,
                        busy = group.id in busyGroupIds,
                        actions = actions,
                        onDeleteRequest = { onDeleteGroupRequest(group) },
                        modifier = Modifier
                            .animateItem()
                            .padding(top = if (sectionIndex == 0) 4.dp else 20.dp, bottom = 8.dp),
                    )
                }
                if (section.rules.isEmpty()) {
                    item(key = "group-empty-${group.id}", contentType = "groupEmpty") {
                        EmptyGroupCard(
                            onAddRule = { actions.onAddRule(group.id) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                } else {
                    itemsIndexed(
                        items = section.rules,
                        key = { _, rule -> "rule-${rule.id}" },
                        contentType = { _, _ -> "rule" },
                    ) { index, rule ->
                        RuleRow(
                            rule = rule,
                            shape = rulesGroupedShape(index, section.rules.size),
                            busy = rule.id in busyRuleIds,
                            // Moving needs the full group order, so it is off while the list is filtered.
                            canMoveUp = !searching && index > 0,
                            canMoveDown = !searching && index < section.rules.lastIndex,
                            actions = actions,
                            modifier = Modifier
                                .animateItem()
                                .padding(top = if (index == 0) 0.dp else RulesRowGap),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(
    section: RuleGroupSection,
    busy: Boolean,
    actions: RulesActions,
    onDeleteRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val group = section.group
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(if (group.active) 1f else 0.7f),
        ) {
            Text(
                text = group.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            val meta = buildList {
                add(pluralStringResource(R.plurals.rules_rules_count, section.rules.size, section.rules.size))
                if (!group.active) add(stringResource(R.string.rules_group_inactive))
            }.joinToString(" · ")
            Text(
                text = meta,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            group.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (!section.orphan) {
            Box {
                IconButton(onClick = { menuExpanded = true }, enabled = !busy) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.rules_group_menu, group.title),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = MaterialTheme.shapes.large,
                ) {
                    MenuItem(R.string.rules_group_add_rule, Icons.Rounded.Add) {
                        menuExpanded = false
                        actions.onAddRule(group.id)
                    }
                    MenuItem(R.string.rules_group_edit, Icons.Rounded.Edit) {
                        menuExpanded = false
                        actions.onEditGroup(group)
                    }
                    MenuItem(R.string.rules_group_test, Icons.Rounded.Science) {
                        menuExpanded = false
                        actions.onTestGroup(group)
                    }
                    MenuItem(R.string.rules_group_apply, Icons.Rounded.AutoFixHigh) {
                        menuExpanded = false
                        actions.onApplyGroup(group)
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.rules_group_delete)) },
                        onClick = {
                            menuExpanded = false
                            onDeleteRequest()
                        },
                        leadingIcon = { Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null) },
                        colors = MenuDefaults.itemColors(
                            textColor = MaterialTheme.colorScheme.error,
                            leadingIconColor = MaterialTheme.colorScheme.error,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuItem(
    labelRes: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(labelRes)) },
        onClick = onClick,
        enabled = enabled,
        leadingIcon = { Icon(imageVector = icon, contentDescription = null) },
    )
}

@Composable
private fun EmptyGroupCard(onAddRule: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.rules_group_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onAddRule) { Text(stringResource(R.string.rules_group_add_rule)) }
        }
    }
}

/** "Navrhnout pravidla pomocí AI" at the top of the list (only when a Gemini key and model are set up). */
@Composable
private fun AiSuggestCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder(),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 72.dp)
                .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(
                icon = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = stringResource(R.string.rules_ai_suggest), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = stringResource(R.string.rules_ai_card_text),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Closable hint that rules can be suggested by AI: once a key is added in Settings, or with Plus ([onOpenPlus]). */
@Composable
private fun AiRulesTip(onOpenPlus: (() -> Unit)?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    text = stringResource(if (onOpenPlus == null) R.string.rules_ai_tip else R.string.rules_ai_tip_plus),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (onOpenPlus != null) {
                    TextButton(onClick = onOpenPlus, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.plus_offer_action)) }
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.rules_ai_tip_dismiss),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** One rule: title, summary, when it runs, the active switch and the move menu. Tapping opens the editor. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RuleRow(
    rule: Rule,
    shape: Shape,
    busy: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    actions: RulesActions,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val currentRule by rememberUpdatedState(rule)
    val switchDescription = stringResource(R.string.rules_rule_active_switch, rule.title)
    Surface(
        onClick = { actions.onOpenRule(currentRule) },
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 72.dp)
                .padding(start = 20.dp, end = 4.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (rule.active) 1f else 0.6f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = rule.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = ruleSummary(rule),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    RuleMeta(
                        icon = if (rule.active) Icons.Rounded.Bolt else Icons.Rounded.PauseCircle,
                        text = if (rule.active) {
                            stringResource(momentShortLabelRes(rule.moment))
                        } else {
                            stringResource(R.string.rules_rule_inactive)
                        },
                    )
                    if (rule.stopProcessing) {
                        RuleMeta(icon = null, text = stringResource(R.string.rules_stops_processing))
                    }
                    if (rule.deletesTransactions) {
                        RuleMeta(
                            icon = Icons.Rounded.DeleteForever,
                            text = stringResource(R.string.rules_deletes_transactions),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = rule.active,
                onCheckedChange = { actions.onRuleActiveChange(currentRule, it) },
                enabled = !busy,
                modifier = Modifier.semantics { contentDescription = switchDescription },
            )
            Box {
                IconButton(onClick = { menuExpanded = true }, enabled = !busy && (canMoveUp || canMoveDown)) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.rules_rule_menu, rule.title),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = MaterialTheme.shapes.large,
                ) {
                    MenuItem(R.string.rules_move_up, Icons.Rounded.KeyboardArrowUp, enabled = canMoveUp) {
                        menuExpanded = false
                        actions.onMoveRule(currentRule, -1)
                    }
                    MenuItem(R.string.rules_move_down, Icons.Rounded.KeyboardArrowDown, enabled = canMoveDown) {
                        menuExpanded = false
                        actions.onMoveRule(currentRule, 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleMeta(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    text: String,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text = text, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@Composable
private fun RulesSkeleton() {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = description },
    ) {
        repeat(2) { group ->
            SkeletonBlock(
                modifier = Modifier
                    .padding(top = if (group == 0) 4.dp else 28.dp, bottom = 12.dp)
                    .width(160.dp)
                    .height(22.dp),
                shape = MaterialTheme.shapes.small,
                progress = progress,
            )
            repeat(3) { index ->
                SkeletonBlock(
                    modifier = Modifier
                        .padding(top = if (index == 0) 0.dp else RulesRowGap)
                        .fillMaxWidth()
                        .height(96.dp),
                    shape = rulesGroupedShape(index, 3),
                    progress = progress,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

internal object RulesPreviewData {
    val groups = listOf(
        RuleGroup(id = "1", title = "Nákupy", description = "Obchody a e-shopy", order = 1, active = true),
        RuleGroup(id = "2", title = "Bydlení", description = null, order = 2, active = false),
        RuleGroup(id = "3", title = "Nová skupina", description = null, order = 3, active = true),
    )
    val rules = listOf(
        Rule(
            id = "10", groupId = "1", groupTitle = "Nákupy", title = "Rohlík", description = null, order = 1,
            active = true, strict = true, stopProcessing = false, moment = RuleTriggerMoment.STORE,
            triggers = listOf(RuleTrigger("description_contains", "Rohlik")),
            actions = listOf(RuleAction("set_category", "Potraviny"), RuleAction("set_budget", "Jídlo")),
        ),
        Rule(
            id = "11", groupId = "1", groupTitle = "Nákupy", title = "Velké nákupy bez kategorie", description = null,
            order = 2, active = false, strict = true, stopProcessing = true, moment = RuleTriggerMoment.MANUAL,
            triggers = listOf(
                RuleTrigger("amount_more", "2000"),
                RuleTrigger("has_any_category", "true", prohibited = true),
                RuleTrigger("transaction_type", "withdrawal"),
            ),
            actions = listOf(RuleAction("add_tag", "kontrola")),
        ),
        Rule(
            id = "12", groupId = "2", groupTitle = "Bydlení", title = "Duplicitní poplatky", description = null,
            order = 1, active = true, strict = false, stopProcessing = false, moment = RuleTriggerMoment.UPDATE,
            triggers = listOf(RuleTrigger("description_starts", "Poplatek"), RuleTrigger("amount_less", "1")),
            actions = listOf(RuleAction("delete_transaction", "")),
        ),
    )

    val sections: List<RuleGroupSection> get() = buildRuleSections(groups, rules)

    val period: Period = Period(java.time.LocalDate.of(2026, 9, 10), java.time.LocalDate.of(2026, 12, 10))
}

private object PreviewRulesActions : RulesActions {
    override fun onBack() = Unit
    override fun onRefresh() = Unit
    override fun onRetry() = Unit
    override fun onTransientErrorShown() = Unit
    override fun onSearchActiveChange(active: Boolean) = Unit
    override fun onQueryChange(query: String) = Unit
    override fun onOpenRule(rule: Rule) = Unit
    override fun onAddRule(groupId: String?) = Unit
    override fun onRuleActiveChange(rule: Rule, active: Boolean) = Unit
    override fun onMoveRule(rule: Rule, delta: Int) = Unit
    override fun onNewGroup() = Unit
    override fun onEditGroup(group: RuleGroup) = Unit
    override fun onTestGroup(group: RuleGroup) = Unit
    override fun onApplyGroup(group: RuleGroup) = Unit
    override fun onDeleteGroup(group: RuleGroup) = Unit
    override fun onSuggestRules() = Unit
    override fun onDismissAiTip() = Unit
    override fun onOpenPlus() = Unit
}

@Preview(name = "Pravidla", showBackground = true, heightDp = 1100)
@Composable
private fun RulesContentPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        RulesContent(
            state = RulesUiState(content = LoadState.Success(RulesPreviewData.sections), aiReady = true),
            snackbarHostState = remember { SnackbarHostState() },
            actions = PreviewRulesActions,
        )
    }
}

@Preview(name = "Pravidla – tmavé, filtr", showBackground = true, heightDp = 800)
@Composable
private fun RulesContentSearchPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        RulesContent(
            // searchActive stays false: its BackHandler needs a back dispatcher, which previews do not have.
            state = RulesUiState(content = LoadState.Success(RulesPreviewData.sections), query = "rohlik"),
            snackbarHostState = remember { SnackbarHostState() },
            actions = PreviewRulesActions,
        )
    }
}

@Preview(name = "Pravidla – prázdné", showBackground = true)
@Composable
private fun RulesEmptyPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        RulesContent(
            state = RulesUiState(content = LoadState.Success(emptyList()), aiReady = false),
            snackbarHostState = remember { SnackbarHostState() },
            actions = PreviewRulesActions,
        )
    }
}

@Preview(name = "Pravidla – načítání", showBackground = true)
@Composable
private fun RulesLoadingPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        RulesContent(
            state = RulesUiState(),
            snackbarHostState = remember { SnackbarHostState() },
            actions = PreviewRulesActions,
        )
    }
}
