package cz.vymak.lampyris.ui.rules

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.components.cardBorder
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.formatPeriod
import cz.vymak.lampyris.ui.settings.aiErrorMessage
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Matches shown per suggestion; the rest is summarised as "Dalších: n". */
private const val MAX_SHOWN_MATCHES = 20

/**
 * "Návrhy pravidel": Gemini proposes Firefly III rules for the uncategorised withdrawals and deposits of the last
 * 30 / 90 / 180 days. Step 1 explains what is sent and asks for consent, step 2 loads the transactions and asks the
 * AI, step 3 lists the proposals (editable condition and action, confidence, matching transactions). The selected
 * ones are created in the chosen rule group; afterwards they can be applied to the period (dry run + confirmation).
 */
@Composable
fun RuleSuggestionsScreen(
    onBack: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    onOpenRule: (ruleId: String) -> Unit,
) {
    val container = LocalAppContainer.current
    val newGroupTitle = stringResource(R.string.rules_ai_group_title)
    val viewModel: RuleSuggestionsViewModel = viewModel {
        RuleSuggestionsViewModel(
            repository = container.repository,
            management = container.management,
            ai = container.ai,
            newGroupTitle = newGroupTitle,
            // The demo data has no has_no_category search operator; its list is filtered in the app instead.
            serverSearch = { container.settingsRepository.settings.first().connectionMode == ConnectionMode.SERVER },
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message = when (event) {
                is SuggestEvent.Message ->
                    if (event.arg != null) resources.getString(event.res, event.arg) else resources.getString(event.res)
                is SuggestEvent.Failure -> errorMessage(resources, event.error)
                is SuggestEvent.Created -> {
                    val created = resources.getQuantityString(R.plurals.rules_ai_created_title, event.created, event.created)
                    val failed = resources.getQuantityString(R.plurals.rules_ai_failed_count, event.failed, event.failed)
                    when {
                        event.failed == 0 -> created
                        event.created == 0 -> failed
                        else -> resources.getString(R.string.rules_ai_created_and_failed, created, failed)
                    }
                }
            }
            val long = event is SuggestEvent.Failure || (event is SuggestEvent.Created && event.failed > 0)
            scope.launch { snackbarHostState.showRulesMessage(message, long = long) }
        }
    }

    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnOpenTransaction by rememberUpdatedState(onOpenTransaction)
    val currentOnOpenRule by rememberUpdatedState(onOpenRule)
    val currentState by rememberUpdatedState(state)
    val actions = remember(viewModel) {
        object : RuleSuggestionsActions {
            override fun onBack() {
                val s = currentState
                when {
                    s.isBusy -> Unit
                    s.needsDiscardConfirm -> confirmDiscard = true
                    else -> currentOnBack()
                }
            }
            override fun onPeriodChange(period: SuggestionPeriod) = viewModel.setPeriod(period)
            override fun onStart() = viewModel.start()
            override fun onRetry() = viewModel.retry()
            override fun onBackToIntro() = viewModel.backToIntro()
            override fun onSelect(key: Int, selected: Boolean) = viewModel.setSelected(key, selected)
            override fun onToggleExpanded(key: Int) = viewModel.toggleExpanded(key)
            override fun onTriggerValueChange(key: Int, value: String) = viewModel.setTriggerValue(key, value)
            override fun onActionValueChange(key: Int, value: String) = viewModel.setActionValue(key, value)
            override fun onTargetGroupChange(groupId: String?) = viewModel.setTargetGroup(groupId)
            override fun onCreate() = viewModel.createSelected()
            override fun onApply() = viewModel.startApply()
            override fun onOpenRule(ruleId: String) = currentOnOpenRule(ruleId)
            override fun onOpenTransaction(groupId: String) = currentOnOpenTransaction(groupId)
        }
    }

    // Writes on their way are never abandoned; untouched proposals are not dropped without asking.
    BackHandler(enabled = state.isBusy || state.needsDiscardConfirm) { actions.onBack() }

    RuleSuggestionsContent(state = state, snackbarHostState = snackbarHostState, actions = actions)

    if (state.showConsent) {
        RuleSuggestionsConsentDialog(onAgree = viewModel::onConsentAgreed, onDismiss = viewModel::onConsentDismissed)
    }
    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.rules_ai_discard_title),
            text = stringResource(R.string.rules_ai_discard_text),
            confirmLabel = stringResource(R.string.rules_ai_discard_confirm),
            destructive = true,
            onConfirm = {
                confirmDiscard = false
                onBack()
            },
            onDismiss = { confirmDiscard = false },
        )
    }
    SuggestApplyDialogs(
        apply = state.apply,
        period = state.period,
        onConfirm = viewModel::confirmApply,
        onDismiss = viewModel::dismissApply,
    )
}

/** Callbacks of [RuleSuggestionsContent]. */
interface RuleSuggestionsActions {
    fun onBack()
    fun onPeriodChange(period: SuggestionPeriod)
    fun onStart()
    fun onRetry()
    fun onBackToIntro()
    fun onSelect(key: Int, selected: Boolean)
    fun onToggleExpanded(key: Int)
    fun onTriggerValueChange(key: Int, value: String)
    fun onActionValueChange(key: Int, value: String)

    /** null = the new group "Návrhy AI". */
    fun onTargetGroupChange(groupId: String?)
    fun onCreate()
    fun onApply()
    fun onOpenRule(ruleId: String)
    fun onOpenTransaction(groupId: String)
}

/** Stateless content of [RuleSuggestionsScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RuleSuggestionsContent(
    state: RuleSuggestionsUiState,
    snackbarHostState: SnackbarHostState,
    actions: RuleSuggestionsActions,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val showBottomBar = state.stage == SuggestStage.REVIEW &&
        (state.creating != null || state.items.any { !it.isCreated })
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(stringResource(R.string.rules_ai_title)) },
                navigationIcon = {
                    IconButton(onClick = actions::onBack, enabled = !state.isBusy) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            if (showBottomBar) ReviewBottomBar(state = state, actions = actions)
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val bottomPadding = innerPadding.calculateBottomPadding()
        AnimatedContent(
            targetState = state.stage,
            modifier = Modifier
                .fillMaxSize()
                .rulesPaddingExceptBottom(innerPadding, LocalLayoutDirection.current),
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
            label = "ruleSuggestionsStage",
        ) { stage ->
            when (stage) {
                SuggestStage.INTRO -> IntroContent(state = state, bottomPadding = bottomPadding, today = today, actions = actions)
                SuggestStage.LOADING_TRANSACTIONS, SuggestStage.ASKING_AI ->
                    LoadingContent(stage = stage, candidateCount = state.candidateCount, onCancel = actions::onBackToIntro)
                SuggestStage.FAILED -> FailedContent(error = state.error, actions = actions)
                SuggestStage.NOTHING_UNCATEGORISED -> CenteredMessage {
                    EmptyState(
                        icon = Icons.Rounded.TaskAlt,
                        title = stringResource(R.string.rules_ai_nothing_title),
                        message = stringResource(R.string.rules_ai_nothing_text, state.period?.label.orEmpty()),
                        action = { OtherPeriodButton(actions) },
                    )
                }
                SuggestStage.NO_SUGGESTIONS -> CenteredMessage {
                    EmptyState(
                        icon = Icons.Rounded.SearchOff,
                        title = stringResource(R.string.rules_ai_none_title),
                        message = pluralStringResource(R.plurals.rules_ai_none_text, state.candidateCount, state.candidateCount),
                        action = { OtherPeriodButton(actions) },
                    )
                }
                SuggestStage.REVIEW -> ReviewList(state = state, bottomPadding = bottomPadding, actions = actions)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Step 1: intro

@Composable
private fun IntroContent(
    state: RuleSuggestionsUiState,
    bottomPadding: Dp,
    today: LocalDate,
    actions: RuleSuggestionsActions,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + bottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "intro") {
            SuggestCard {
                CircleIcon(
                    icon = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    size = 48.dp,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = stringResource(R.string.rules_ai_intro_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.rules_ai_intro_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item(key = "period") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.rules_ai_period_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .semantics { heading() },
                )
                val choices = SuggestionPeriod.entries
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    choices.forEachIndexed { index, choice ->
                        SegmentedButton(
                            selected = choice == state.periodChoice,
                            onClick = { actions.onPeriodChange(choice) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = choices.size),
                            label = { Text(stringResource(periodLabelRes(choice)), maxLines = 1) },
                        )
                    }
                }
                val period = state.periodChoice.toPeriod(today)
                Text(
                    text = formatPeriod(period.start, period.end),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
        item(key = "sent") {
            InfoBanner(
                title = stringResource(R.string.rules_ai_sent_title),
                text = stringResource(R.string.rules_ai_sent_text),
                icon = Icons.Rounded.PrivacyTip,
            )
        }
        if (state.aiReady == false) {
            item(key = "not-ready") {
                InfoBanner(
                    text = stringResource(R.string.rules_ai_not_ready),
                    icon = Icons.Rounded.Key,
                    tone = BannerTone.Warning,
                )
            }
        }
        item(key = "start") {
            Button(
                onClick = actions::onStart,
                enabled = state.aiReady == true,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.rules_ai_start))
            }
        }
    }
}

private fun periodLabelRes(choice: SuggestionPeriod): Int = when (choice) {
    SuggestionPeriod.DAYS_30 -> R.string.rules_ai_period_30
    SuggestionPeriod.DAYS_90 -> R.string.rules_ai_period_90
    SuggestionPeriod.DAYS_180 -> R.string.rules_ai_period_180
}

// ---------------------------------------------------------------------------------------------------------------
// Step 2: loading, errors, nothing to do

@Composable
private fun LoadingContent(stage: SuggestStage, candidateCount: Int, onCancel: () -> Unit) {
    CenteredMessage {
        Column(
            modifier = Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator()
            Text(
                text = if (stage == SuggestStage.ASKING_AI) {
                    pluralStringResource(R.plurals.rules_ai_analyzing, candidateCount, candidateCount)
                } else {
                    stringResource(R.string.rules_ai_loading_transactions)
                },
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            if (stage == SuggestStage.ASKING_AI) {
                Text(
                    text = stringResource(R.string.rules_ai_loading_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
        }
    }
}

@Composable
private fun FailedContent(error: Throwable?, actions: RuleSuggestionsActions) {
    if (error == null) return
    if (error is AiException) {
        CenteredMessage {
            EmptyState(
                icon = Icons.Rounded.ErrorOutline,
                title = stringResource(R.string.rules_ai_error_title),
                message = aiErrorMessage(error),
                action = {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(onClick = actions::onRetry) { Text(stringResource(R.string.common_retry)) }
                        OtherPeriodButton(actions)
                    }
                },
            )
        }
    } else {
        ErrorState(error = error, onRetry = actions::onRetry, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun OtherPeriodButton(actions: RuleSuggestionsActions) {
    OutlinedButton(onClick = actions::onBackToIntro) { Text(stringResource(R.string.rules_ai_other_period)) }
}

/** A message state that scrolls when it does not fit (large fonts, landscape). */
@Composable
private fun CenteredMessage(content: @Composable () -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "message") {
            Column(
                modifier = Modifier.fillParentMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { content() }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Step 3: review

@Composable
private fun ReviewList(state: RuleSuggestionsUiState, bottomPadding: Dp, actions: RuleSuggestionsActions) {
    val enabled = !state.isBusy
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header", contentType = "header") {
            ReviewHeader(state = state)
        }
        if (state.createdItems.isNotEmpty()) {
            item(key = "created", contentType = "created") {
                CreatedCard(state = state, actions = actions, modifier = Modifier.animateItem())
            }
        }
        items(items = state.items, key = { "suggestion-${it.key}" }, contentType = { "suggestion" }) { item ->
            SuggestionCard(
                item = item,
                state = state,
                enabled = enabled && !item.isCreated,
                actions = actions,
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun ReviewHeader(state: RuleSuggestionsUiState) {
    SuggestCard {
        Text(
            text = pluralStringResource(R.plurals.rules_ai_suggested_count, state.items.size, state.items.size),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.rules_ai_source_summary, state.candidateCount, state.period?.label.orEmpty()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(R.string.rules_ai_review_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** What was created, links to the new rules and "Použít na existující transakce v období". */
@Composable
private fun CreatedCard(state: RuleSuggestionsUiState, actions: RuleSuggestionsActions, modifier: Modifier = Modifier) {
    val created = state.createdItems
    val periodLabel = state.period?.label.orEmpty()
    SuggestCard(modifier = modifier, contentPadding = PaddingValues(top = 20.dp, bottom = 12.dp)) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.financeColors.income,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = pluralStringResource(R.plurals.rules_ai_created_title, created.size, created.size),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
            if (state.failedCount > 0) {
                Text(
                    text = pluralStringResource(R.plurals.rules_ai_failed_count, state.failedCount, state.failedCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Column {
            created.forEach { item ->
                val status = item.status as? SuggestionStatus.Created ?: return@forEach
                ListItem(
                    headlineContent = { Text(status.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingContent = {
                        Icon(imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    modifier = Modifier.clickable(
                        onClickLabel = stringResource(R.string.rules_ai_open_rule),
                        onClick = { actions.onOpenRule(status.ruleId) },
                    ),
                )
            }
        }
        Column(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.applied) {
                InfoBanner(
                    text = stringResource(R.string.rules_ai_applied, periodLabel),
                    tone = BannerTone.Success,
                )
            } else {
                Text(
                    text = stringResource(R.string.rules_ai_created_hint, periodLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = actions::onApply,
                    enabled = !state.isBusy && state.apply == null,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoFixHigh,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.rules_ai_apply))
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SuggestionCard(
    item: SuggestionItem,
    state: RuleSuggestionsUiState,
    enabled: Boolean,
    actions: RuleSuggestionsActions,
    modifier: Modifier = Modifier,
) {
    val resources = LocalResources.current
    val sentence = remember(item.triggerType, item.triggerValue, item.actionType, item.actionValue, resources) {
        buildRuleSummary(resources, item.previewRule())
    }
    val selectDescription = stringResource(R.string.rules_ai_select, item.title)
    SuggestCard(modifier = modifier, contentPadding = PaddingValues(top = 12.dp, bottom = 8.dp)) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            val status = item.status
            if (status is SuggestionStatus.Created) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = stringResource(R.string.rules_ai_status_created),
                    tint = MaterialTheme.financeColors.income,
                    modifier = Modifier
                        .padding(12.dp)
                        .size(24.dp),
                )
            } else {
                Checkbox(
                    checked = item.selected,
                    onCheckedChange = { actions.onSelect(item.key, it) },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = selectDescription },
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = sentence,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    ConfidenceChip(confidence = item.confidence)
                    when (status) {
                        is SuggestionStatus.Created -> StatusChip(text = stringResource(R.string.rules_ai_status_created))
                        SuggestionStatus.Creating -> StatusChip(text = stringResource(R.string.rules_ai_status_creating))
                        else -> Unit
                    }
                }
            }
        }

        val status = item.status
        if (status is SuggestionStatus.Created) {
            TextButton(
                onClick = { actions.onOpenRule(status.ruleId) },
                modifier = Modifier.padding(start = 56.dp),
            ) {
                Text(stringResource(R.string.rules_ai_open_rule))
            }
        } else {
            Column(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TriggerValueField(item = item, enabled = enabled, onValueChange = { actions.onTriggerValueChange(item.key, it) })
                ActionValueField(
                    item = item,
                    reference = state.reference,
                    enabled = enabled,
                    onValueChange = { actions.onActionValueChange(item.key, it) },
                )
                if (item.needsWithdrawalQualifier) {
                    Text(
                        text = stringResource(R.string.rules_ai_withdrawals_only),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                SuggestionWarnings(item = item)
            }
        }

        MatchesSection(item = item, groupsById = state.groupsById, actions = actions)
    }
}

@Composable
private fun SuggestionWarnings(item: SuggestionItem) {
    val status = item.status
    if (status is SuggestionStatus.Failed) {
        InfoBanner(text = errorMessage(status.error), tone = BannerTone.Error)
    }
    item.duplicateOf?.let { title ->
        InfoBanner(text = stringResource(R.string.rules_ai_duplicate, title), tone = BannerTone.Warning)
    }
    if (item.conflict) {
        InfoBanner(text = stringResource(R.string.rules_ai_conflict), tone = BannerTone.Warning)
    }
    if (item.actionType == SuggestionItem.SET_DESCRIPTION) {
        InfoBanner(text = stringResource(R.string.rules_ai_set_description_warning), tone = BannerTone.Warning)
    }
    if (item.confidence < RuleSuggestionLogic.PRESELECT_CONFIDENCE) {
        InfoBanner(text = stringResource(R.string.rules_ai_low_confidence), icon = Icons.Rounded.Info)
    }
}

/** "Sedí na N načtených transakcí" with the list of them (tap opens the transaction). */
@Composable
private fun MatchesSection(
    item: SuggestionItem,
    groupsById: Map<String, TransactionGroup>,
    actions: RuleSuggestionsActions,
) {
    val count = item.matchGroupIds.size
    if (count == 0) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = null,
                tint = MaterialTheme.financeColors.warning,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.rules_ai_matches_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val toggleLabel = stringResource(if (item.expanded) R.string.rules_ai_hide_matches else R.string.rules_ai_show_matches)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = toggleLabel, onClick = { actions.onToggleExpanded(item.key) })
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = pluralStringResource(R.plurals.rules_ai_matches, count, count),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = if (item.expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
    AnimatedVisibility(
        visible = item.expanded,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        Column {
            item.matchGroupIds.take(MAX_SHOWN_MATCHES).forEach { groupId ->
                val group = groupsById[groupId] ?: return@forEach
                TransactionListItem(
                    group = group,
                    onClick = { actions.onOpenTransaction(group.id) },
                    showDate = true,
                )
            }
            if (count > MAX_SHOWN_MATCHES) {
                Text(
                    text = stringResource(R.string.rules_ai_matches_more, count - MAX_SHOWN_MATCHES),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun TriggerValueField(item: SuggestionItem, enabled: Boolean, onValueChange: (String) -> Unit) {
    val kind = RuleCatalog.trigger(item.triggerType)?.kind
    val label = triggerLabel(item.triggerType)
    val error = item.triggerError?.let { stringResource(it) }
    if (kind == RuleValueKind.TRANSACTION_TYPE) {
        val options = listOf("withdrawal", "deposit", "transfer")
        SuggestDropdownField(
            value = transactionTypeValueLabelRes(item.triggerValue)?.let { stringResource(it) } ?: item.triggerValue,
            label = label,
            error = error,
            enabled = enabled,
        ) { close ->
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(transactionTypeValueLabelRes(option)?.let { stringResource(it) } ?: option) },
                    onClick = {
                        close()
                        onValueChange(option)
                    },
                )
            }
        }
        return
    }
    OutlinedTextField(
        value = item.triggerValue,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        label = { Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        keyboardOptions = if (kind == RuleValueKind.AMOUNT) {
            KeyboardOptions(keyboardType = KeyboardType.Decimal)
        } else {
            KeyboardOptions.Default
        },
    )
}

@Composable
private fun ActionValueField(
    item: SuggestionItem,
    reference: SuggestionReference,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    val label = actionLabel(item.actionType)
    val error = item.actionError?.let { stringResource(it) }
    val names = when (item.actionType) {
        SuggestionItem.SET_CATEGORY -> reference.categories
        SuggestionItem.SET_BUDGET -> reference.budgets
        else -> null
    }
    if (names == null) {
        OutlinedTextField(
            value = item.actionValue,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            singleLine = true,
            label = { Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
        )
        return
    }
    SuggestDropdownField(value = item.actionValue, label = label, error = error, enabled = enabled) { close ->
        names.forEach { name ->
            DropdownMenuItem(
                text = { Text(text = name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                onClick = {
                    close()
                    onValueChange(name)
                },
            )
        }
    }
}

@Composable
private fun ConfidenceChip(confidence: Double) {
    val finance = MaterialTheme.financeColors
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when {
        confidence >= 0.8 -> finance.incomeContainer to finance.onIncomeContainer
        confidence >= RuleSuggestionLogic.PRESELECT_CONFIDENCE -> scheme.secondaryContainer to scheme.onSecondaryContainer
        else -> finance.warningContainer to finance.onWarningContainer
    }
    val percent = formatPercent(confidence * 100.0)
    val description = stringResource(R.string.rules_ai_confidence_description, percent)
    Surface(
        shape = CircleShape,
        color = container,
        contentColor = content,
        modifier = Modifier.clearAndSetSemantics { contentDescription = description },
    ) {
        Text(
            text = stringResource(R.string.rules_ai_confidence, percent),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun StatusChip(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Group picker and "Vytvořit vybraná pravidla", or the progress while creating. */
@Composable
private fun ReviewBottomBar(state: RuleSuggestionsUiState, actions: RuleSuggestionsActions) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val creating = state.creating
                if (creating != null) {
                    Text(
                        text = stringResource(R.string.rules_ai_creating, creating.done, creating.total),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(
                        progress = { if (creating.total == 0) 0f else creating.done / creating.total.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    GroupPicker(state = state, onChange = actions::onTargetGroupChange)
                    Button(
                        onClick = actions::onCreate,
                        enabled = state.pendingCount > 0 && state.apply == null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.rules_ai_create, state.pendingCount))
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupPicker(state: RuleSuggestionsUiState, onChange: (String?) -> Unit) {
    val selected = state.ruleGroups.firstOrNull { it.id == state.targetGroupId }
    val newGroupLabel = stringResource(R.string.rules_ai_group_new, state.newGroupTitle)
    val value = when {
        selected == null -> newGroupLabel
        selected.active -> selected.title
        else -> stringResource(R.string.rules_group_title_inactive, selected.title)
    }
    val supporting = when {
        selected == null -> stringResource(R.string.rules_ai_group_new_hint)
        !selected.active -> stringResource(R.string.rules_group_inactive_hint)
        else -> null
    }
    SuggestDropdownField(
        value = value,
        label = stringResource(R.string.rules_ai_group_label),
        supportingText = supporting,
        enabled = !state.isBusy,
    ) { close ->
        state.ruleGroups.forEach { group ->
            DropdownMenuItem(
                text = {
                    Text(
                        text = if (group.active) group.title else stringResource(R.string.rules_group_title_inactive, group.title),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                onClick = {
                    close()
                    onChange(group.id)
                },
            )
        }
        if (state.canCreateNewGroup) {
            if (state.ruleGroups.isNotEmpty()) HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = { Text(newGroupLabel) },
                leadingIcon = { Icon(imageVector = Icons.Rounded.CreateNewFolder, contentDescription = null) },
                onClick = {
                    close()
                    onChange(null)
                },
            )
        }
    }
}

/** A read-only field with a dropdown menu under it; [menuContent] gets a `close` callback. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SuggestDropdownField(
    value: String,
    label: String,
    error: String? = null,
    supportingText: String? = null,
    enabled: Boolean = true,
    menuContent: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val bottomText = error ?: supportingText
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
            enabled = enabled,
            readOnly = true,
            singleLine = true,
            label = { Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            isError = error != null,
            supportingText = bottomText?.let { { Text(text = it) } },
        )
        ExposedDropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
        ) {
            menuContent { expanded = false }
        }
    }
}

/** The Lampyris card: surfaceContainer, 28 dp corners, the dark-theme edge. */
@Composable
private fun SuggestCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = cardBorder(),
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Dialogs

/**
 * Consent before transactions are sent to Google (the rules counterpart of the receipt consent dialog in
 * ui/settings: same layout and EEA wording, but it names what this feature sends). Asked once per screen.
 */
@Composable
fun RuleSuggestionsConsentDialog(onAgree: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.CloudUpload, contentDescription = null) },
        title = { Text(stringResource(R.string.rules_ai_consent_title)) },
        text = {
            Text(
                text = stringResource(R.string.rules_ai_consent_text),
                // Long text: scrolls on small screens and with large fonts.
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(onClick = onAgree) { Text(stringResource(R.string.rules_ai_consent_agree)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
private fun SuggestApplyDialogs(
    apply: SuggestApply?,
    period: Period?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val periodLabel = period?.label.orEmpty()
    when (apply) {
        null -> Unit
        is SuggestApply.Checking -> SuggestProgressDialog(
            text = stringResource(R.string.rules_ai_apply_checking, apply.done, apply.total),
            onCancel = onDismiss,
        )
        is SuggestApply.Confirm -> {
            val resources = LocalResources.current
            val text = remember(apply, periodLabel, resources) { applyConfirmText(resources, apply, periodLabel) }
            // Like ConfirmDialog(destructive = true), but the text scrolls: it can list replaced categories.
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = { Icon(imageVector = Icons.Rounded.AutoFixHigh, contentDescription = null) },
                title = { Text(stringResource(R.string.rules_ai_apply_title)) },
                text = { Text(text = text, modifier = Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = {
                    TextButton(
                        onClick = onConfirm,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text(stringResource(R.string.rules_apply_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
                },
            )
        }
        SuggestApply.NothingToDo -> AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(imageVector = Icons.Rounded.Info, contentDescription = null) },
            title = { Text(stringResource(R.string.rules_apply_nothing_title)) },
            text = { Text(stringResource(R.string.rules_apply_nothing_text, periodLabel)) },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_ok)) } },
        )
        is SuggestApply.Running -> SuggestProgressDialog(
            text = stringResource(R.string.rules_ai_apply_running, apply.done, apply.total),
            onCancel = null,
        )
    }
}

/** Most replaced values named in the apply confirmation; the rest is counted. */
private const val MAX_SHOWN_OVERWRITES = 5

/**
 * "Akce vytvořených pravidel (2) se teď provedou… Odpovídajících transakcí: 20." plus either that no category or
 * budget already set is replaced, or how many transactions lose theirs with up to [MAX_SHOWN_OVERWRITES] examples
 * ("„ROHLIK.CZ“: kategorie Domácnost → Potraviny"), then the irreversibility note.
 */
private fun applyConfirmText(resources: Resources, apply: SuggestApply.Confirm, periodLabel: String): String =
    buildString {
        append(resources.getString(R.string.rules_ai_apply_text, apply.ruleIds.size, periodLabel, apply.count))
        append("\n\n")
        if (apply.overwrites.isEmpty()) {
            append(resources.getString(R.string.rules_ai_apply_no_overwrite))
        } else {
            val count = apply.overwriteCount
            append(resources.getQuantityString(R.plurals.rules_ai_apply_overwrites, count, count))
            apply.overwrites.take(MAX_SHOWN_OVERWRITES).forEach { overwrite ->
                val res = when (overwrite.field) {
                    OverwriteField.CATEGORY -> R.string.rules_ai_apply_overwrite_category
                    OverwriteField.BUDGET -> R.string.rules_ai_apply_overwrite_budget
                }
                val description = overwrite.description.let { if (it.length > 60) it.take(59).trimEnd() + "…" else it }
                append('\n').append(resources.getString(res, description, overwrite.currentValue, overwrite.newValue))
            }
            val more = apply.overwrites.size - MAX_SHOWN_OVERWRITES
            if (more > 0) append('\n').append(resources.getString(R.string.rules_ai_apply_overwrites_more, more))
        }
        append("\n\n").append(resources.getString(R.string.rules_apply_irreversible))
    }

/** A blocking progress dialog; [onCancel] null = it cannot be dismissed. */
@Composable
private fun SuggestProgressDialog(text: String, onCancel: (() -> Unit)?) {
    AlertDialog(
        onDismissRequest = { onCancel?.invoke() },
        properties = DialogProperties(dismissOnBackPress = onCancel != null, dismissOnClickOutside = false),
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp))
                Text(text = text, style = MaterialTheme.typography.bodyLarge)
            }
        },
        confirmButton = {
            if (onCancel != null) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
            }
        },
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Previews

private object PreviewSuggestActions : RuleSuggestionsActions {
    override fun onBack() = Unit
    override fun onPeriodChange(period: SuggestionPeriod) = Unit
    override fun onStart() = Unit
    override fun onRetry() = Unit
    override fun onBackToIntro() = Unit
    override fun onSelect(key: Int, selected: Boolean) = Unit
    override fun onToggleExpanded(key: Int) = Unit
    override fun onTriggerValueChange(key: Int, value: String) = Unit
    override fun onActionValueChange(key: Int, value: String) = Unit
    override fun onTargetGroupChange(groupId: String?) = Unit
    override fun onCreate() = Unit
    override fun onApply() = Unit
    override fun onOpenRule(ruleId: String) = Unit
    override fun onOpenTransaction(groupId: String) = Unit
}

private val PreviewCurrency = Currency(id = "1", code = "CZK", symbol = "Kč")

private fun previewGroup(id: String, day: Int, description: String, counterparty: String, amount: String) =
    TransactionGroup(
        id = id,
        title = null,
        splits = listOf(
            TransactionSplit(
                journalId = id,
                type = TransactionType.WITHDRAWAL,
                date = OffsetDateTime.of(2026, 12, day, 10, 0, 0, 0, ZoneOffset.ofHours(1)),
                amount = BigDecimal(amount),
                currency = PreviewCurrency,
                foreignAmount = null,
                foreignCurrency = null,
                description = description,
                sourceId = "1",
                sourceName = "Běžný účet",
                sourceType = "Asset account",
                destinationId = "20",
                destinationName = counterparty,
                destinationType = "Expense account",
                categoryId = null,
                categoryName = null,
                budgetId = null,
                budgetName = null,
                subscriptionId = null,
                subscriptionName = null,
                tags = emptyList(),
                notes = null,
                reconciled = false,
                hasAttachments = false,
                order = 0,
            ),
        ),
    )

private fun previewState(): RuleSuggestionsUiState {
    val groups = listOf(
        previewGroup("1", 9, "PLATBA KARTOU ROHLIK.CZ", "Rohlik.cz", "1249.90"),
        previewGroup("2", 5, "PLATBA KARTOU ROHLIK.CZ", "Rohlik.cz", "862.40"),
        previewGroup("3", 3, "SHELL 2134 PRAHA", "Shell", "1450"),
    )
    val batch = RuleSuggestionLogic.buildBatch(groups)
    val reference = SuggestionReference(categories = listOf("Potraviny", "Auto", "Domov"), budgets = listOf("Jídlo"))
    val items = RuleSuggestionLogic.buildItems(
        suggestions = listOf(
            cz.vymak.lampyris.domain.ai.RuleSuggestion(
                title = "Rohlík → Potraviny", triggerType = "description_contains", triggerValue = "ROHLIK",
                actionType = "set_category", actionValue = "Potraviny", exampleIds = listOf("1", "2"), confidence = 0.92,
            ),
            cz.vymak.lampyris.domain.ai.RuleSuggestion(
                title = "Shell → Auto", triggerType = "destination_account_is", triggerValue = "Shell",
                actionType = "set_category", actionValue = "Auto", exampleIds = listOf("3"), confidence = 0.42,
            ),
        ),
        batch = batch,
        reference = reference,
    )
    return RuleSuggestionsUiState(
        aiReady = true,
        period = Period(LocalDate.of(2026, 9, 12), LocalDate.of(2026, 12, 10)),
        stage = SuggestStage.REVIEW,
        batch = batch,
        groupsById = batch.entries.associate { it.group.id to it.group },
        items = items.map { if (it.key == 0) it.copy(expanded = true) else it },
        reference = reference,
        ruleGroups = listOf(RuleGroup(id = "1", title = "Nákupy", description = null, order = 1, active = true)),
        targetGroupId = null,
        newGroupTitle = "Návrhy AI",
    )
}

@Preview(name = "Návrhy pravidel – úvod (tmavé)", showBackground = true, heightDp = 900)
@Composable
private fun RuleSuggestionsIntroPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        RuleSuggestionsContent(
            state = RuleSuggestionsUiState(aiReady = true, newGroupTitle = "Návrhy AI"),
            snackbarHostState = remember { SnackbarHostState() },
            actions = PreviewSuggestActions,
            today = LocalDate.of(2026, 12, 10),
        )
    }
}

@Preview(name = "Návrhy pravidel – kontrola", showBackground = true, heightDp = 1400)
@Composable
private fun RuleSuggestionsReviewPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        RuleSuggestionsContent(
            state = previewState(),
            snackbarHostState = remember { SnackbarHostState() },
            actions = PreviewSuggestActions,
            today = LocalDate.of(2026, 12, 10),
        )
    }
}
