package cz.vymak.lampyris.ui.rules

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.DayHeader
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.PeriodSelector
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Dry run of a rule ([ruleId]) or a rule group ([groupId]): pick the period (last three months by default) and see
 * which transactions it would change. Nothing changes here unless the user taps "Použít na tyto transakce" and
 * confirms the dialog.
 */
@Composable
fun RuleTestScreen(
    ruleId: String?,
    groupId: String?,
    onBack: () -> Unit,
    onOpenTransaction: (String) -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: RuleTestViewModel = viewModel(key = "ruleTest:$ruleId:$groupId") {
        RuleTestViewModel(
            management = container.management,
            repository = container.repository,
            ruleId = ruleId,
            groupId = groupId,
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
                is RuleTestEvent.Message ->
                    if (event.arg != null) resources.getString(event.res, event.arg) else resources.getString(event.res)
                is RuleTestEvent.Failure -> errorMessage(resources, event.error)
            }
            scope.launch { snackbarHostState.showRulesMessage(message, long = event is RuleTestEvent.Failure) }
        }
    }

    RuleTestContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onPeriodChange = viewModel::setPeriod,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onTransientErrorShown = viewModel::onTransientErrorShown,
        onApply = viewModel::applyToResults,
        onOpenTransaction = onOpenTransaction,
    )

    RuleApplyDialogs(
        flow = applyFlow,
        onPeriodPicked = viewModel.apply::onPeriodPicked,
        onConfirm = viewModel.apply::confirm,
        onDismiss = viewModel.apply::dismiss,
    )
}

/** Stateless content of [RuleTestScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RuleTestContent(
    state: RuleTestUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onPeriodChange: (Period) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onTransientErrorShown: () -> Unit,
    onApply: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.transientError) {
        val error = state.transientError ?: return@LaunchedEffect
        val message = errorMessage(resources, error)
        onTransientErrorShown()
        scope.launch { snackbarHostState.showRulesMessage(message) }
    }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = {
                    Text(
                        text = stringResource(if (state.isGroup) R.string.rules_test_title_group else R.string.rules_test_title_rule),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .rulesPaddingExceptBottom(innerPadding, LocalLayoutDirection.current),
        ) {
            PeriodSelector(
                period = state.period,
                onPeriodChange = onPeriodChange,
                modifier = Modifier.padding(horizontal = 8.dp),
                today = today,
            )
            UpdatingBar(visible = state.isUpdating)
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                AnimatedContent(
                    targetState = state.result,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                    contentKey = { it.rulesKind },
                    label = "ruleTestContent",
                ) { result ->
                    when (result) {
                        is LoadState.Loading -> TestSkeleton()
                        is LoadState.Error -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            item(key = "error") {
                                ErrorState(
                                    error = result.error,
                                    onRetry = onRetry,
                                    modifier = Modifier.fillParentMaxSize(),
                                )
                            }
                        }
                        is LoadState.Success -> TestResultList(
                            result = result.data,
                            dimmed = state.isUpdating,
                            applyEnabled = !state.isUpdating && !state.isRefreshing,
                            bottomPadding = innerPadding.calculateBottomPadding(),
                            today = today,
                            onApply = onApply,
                            onOpenTransaction = onOpenTransaction,
                        )
                    }
                }
            }
        }
    }
}

/** A thin progress bar under the period selector while another period loads. */
@Composable
private fun UpdatingBar(visible: Boolean) {
    Box(modifier = Modifier.fillMaxWidth().height(4.dp)) {
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        }
    }
}

@Composable
private fun TestResultList(
    result: RuleTestResult,
    dimmed: Boolean,
    applyEnabled: Boolean,
    bottomPadding: Dp,
    today: LocalDate,
    onApply: () -> Unit,
    onOpenTransaction: (String) -> Unit,
) {
    val alpha by animateFloatAsState(targetValue = if (dimmed) 0.5f else 1f, label = "ruleTestDim")
    val days = remember(result.transactions) { result.transactions.groupBy { it.date.toLocalDate() } }
    val noActiveRules = result.target.blocked == ApplyTarget.Blocked.NO_ACTIVE_RULES
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha },
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp + bottomPadding),
    ) {
        item(key = "summary", contentType = "summary") {
            TestSummaryCard(
                result = result,
                applyEnabled = applyEnabled,
                onApply = onApply,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        when {
            noActiveRules -> item(key = "no-rules") {
                EmptyState(
                    icon = Icons.AutoMirrored.Rounded.Rule,
                    title = stringResource(R.string.rules_test_no_active_rules_title),
                    message = stringResource(R.string.rules_test_no_active_rules_message),
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            result.transactions.isEmpty() -> item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.SearchOff,
                    title = stringResource(R.string.rules_test_empty_title),
                    message = stringResource(R.string.rules_test_empty_message, result.period.label),
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            else -> days.forEach { (date, groups) ->
                item(key = "day-$date", contentType = "day") {
                    DayHeader(date = date, today = today, modifier = Modifier.animateItem())
                }
                items(items = groups, key = { "tx-${it.id}" }, contentType = { "transaction" }) { group ->
                    TransactionListItem(
                        group = group,
                        onClick = { onOpenTransaction(group.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

/** Name of the rule or group, the number of matches, "nothing was changed" and the apply button. */
@Composable
private fun TestSummaryCard(
    result: RuleTestResult,
    applyEnabled: Boolean,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = result.target
    val count = result.transactions.size
    val isGroup = target.kind == ApplyTarget.Kind.GROUP
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (target.blocked != ApplyTarget.Blocked.NO_ACTIVE_RULES) {
                    Text(
                        text = pluralStringResource(R.plurals.rules_test_count, count, count),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            InfoBanner(
                text = stringResource(if (isGroup) R.string.rules_test_info_group else R.string.rules_test_info_rule),
                icon = Icons.Rounded.Info,
            )
            if (target.blocked == ApplyTarget.Blocked.INACTIVE_RULE) {
                InfoBanner(
                    text = stringResource(R.string.rules_test_inactive_rule),
                    icon = Icons.Rounded.PauseCircle,
                    tone = BannerTone.Warning,
                )
            }
            if (target.deletesTransactions && count > 0) {
                InfoBanner(
                    text = stringResource(R.string.rules_test_delete_warning),
                    icon = Icons.Rounded.Warning,
                    tone = BannerTone.Error,
                )
            }
            if (target.blocked == null && count > 0) {
                Button(
                    onClick = onApply,
                    enabled = applyEnabled,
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
                    Text(stringResource(R.string.rules_test_apply))
                }
            }
        }
    }
}

@Composable
private fun TestSkeleton() {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SkeletonBlock(
            modifier = Modifier.fillMaxWidth().height(200.dp),
            shape = MaterialTheme.shapes.extraLarge,
            progress = progress,
        )
        repeat(6) {
            SkeletonBlock(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = MaterialTheme.shapes.medium,
                progress = progress,
            )
        }
    }
}

// ---- Previews ----

private val PreviewCzk = Currency(id = "1", code = "CZK", symbol = "Kč")

private fun previewTransaction(id: String, day: Int, description: String, amount: String): TransactionGroup =
    TransactionGroup(
        id = id,
        title = null,
        splits = listOf(
            TransactionSplit(
                journalId = id,
                type = TransactionType.WITHDRAWAL,
                date = OffsetDateTime.of(2026, 12, day, 10, 0, 0, 0, ZoneOffset.ofHours(1)),
                amount = BigDecimal(amount),
                currency = PreviewCzk,
                foreignAmount = null,
                foreignCurrency = null,
                description = description,
                sourceId = "1",
                sourceName = "Běžný účet",
                sourceType = "Asset account",
                destinationId = "20",
                destinationName = "Rohlik.cz",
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

@Preview(name = "Test pravidla", showBackground = true, heightDp = 1000)
@Composable
private fun RuleTestPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        RuleTestContent(
            state = RuleTestUiState(
                isGroup = false,
                period = RulesPreviewData.period,
                result = LoadState.Success(
                    RuleTestResult(
                        target = ApplyTarget.forRule(RulesPreviewData.rules.first()),
                        transactions = listOf(
                            previewTransaction("1", 9, "Rohlik.cz objednávka", "1249.90"),
                            previewTransaction("2", 9, "Rohlik.cz doprava", "49"),
                            previewTransaction("3", 2, "Rohlik.cz objednávka", "862.40"),
                        ),
                        period = RulesPreviewData.period,
                    ),
                ),
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onApply = {},
            onOpenTransaction = {},
            today = LocalDate.of(2026, 12, 10),
        )
    }
}

@Preview(name = "Test skupiny bez aktivních pravidel (tmavé)", showBackground = true, heightDp = 900)
@Composable
private fun RuleTestGroupPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        RuleTestContent(
            state = RuleTestUiState(
                isGroup = true,
                period = RulesPreviewData.period,
                result = LoadState.Success(
                    RuleTestResult(
                        target = ApplyTarget.forGroup(RulesPreviewData.groups[2], RulesPreviewData.rules),
                        transactions = emptyList(),
                        period = RulesPreviewData.period,
                    ),
                ),
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onPeriodChange = {},
            onRefresh = {},
            onRetry = {},
            onTransientErrorShown = {},
            onApply = {},
            onOpenTransaction = {},
            today = LocalDate.of(2026, 12, 10),
        )
    }
}
