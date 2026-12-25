package cz.vymak.lampyris.ui.plan

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.budgets.AmountInput
import cz.vymak.lampyris.ui.budgets.BudgetPreviewData
import cz.vymak.lampyris.ui.budgets.GroupGap
import cz.vymak.lampyris.ui.budgets.amountErrorText
import cz.vymak.lampyris.ui.budgets.groupedShape
import cz.vymak.lampyris.ui.budgets.limitErrorText
import cz.vymak.lampyris.ui.budgets.parseAmountInput
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.AmountFieldState
import cz.vymak.lampyris.ui.components.AmountOperatorKeys
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.components.cardBorder
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberAmountFieldState
import cz.vymak.lampyris.ui.format.amountExpressionPreview
import cz.vymak.lampyris.ui.format.amountInputFilter
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.formatMonthYear
import cz.vymak.lampyris.ui.format.isAmountExpression
import cz.vymak.lampyris.ui.format.monthName
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabularNumbers
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/**
 * "Plánování rozpočtů": the limits of one month at a time beside what the budgets cost before, the expected income and
 * what is left of it. The limits are typed or filled for the whole month, over as many months as the user wants; the
 * list of the changes is confirmed before anything is written. Without any budget it offers the first one
 * ([onAddBudget]).
 */
@Composable
fun BudgetPlanScreen(onBack: () -> Unit, onAddBudget: () -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: BudgetPlanViewModel = viewModel {
        BudgetPlanViewModel(
            repository = container.repository,
            management = container.management,
            settings = container.settingsRepository,
            savedState = createSavedStateHandle(),
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    LifecycleStartEffect(viewModel) {
        viewModel.onShown()
        onStopOrDispose { }
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    BudgetPlanContent(
        state = state,
        actions = PlanActions(
            onRetry = viewModel::retry,
            onReload = viewModel::reload,
            onMoveMonth = viewModel::moveMonth,
            onFill = viewModel::fill,
            onEdit = viewModel::edit,
            onCommit = viewModel::commit,
            onDiscard = viewModel::discard,
            onIncome = viewModel::setIncome,
            onCommitIncome = viewModel::commitIncome,
            onUseAverageIncome = viewModel::useAverageIncome,
            onSave = viewModel::askToSave,
            onDismissQuestion = viewModel::dismissQuestion,
            onConfirm = viewModel::confirm,
            onStop = viewModel::stop,
            onNoticeShown = viewModel::onNoticeShown,
            onAddBudget = onAddBudget,
        ),
        onBack = onBack,
    )
}

internal class PlanActions(
    val onRetry: () -> Unit = {},
    val onReload: () -> Unit = {},
    val onMoveMonth: (Int) -> Unit = {},
    val onFill: (FillSource) -> Unit = {},
    val onEdit: (PlanRow, Period, String) -> Unit = { _, _, _ -> },
    val onCommit: (PlanRow, Period) -> Unit = { _, _ -> },
    val onDiscard: () -> Unit = {},
    val onIncome: (String) -> Unit = {},
    val onCommitIncome: () -> Unit = {},
    val onUseAverageIncome: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onDismissQuestion: () -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onNoticeShown: () -> Unit = {},
    val onAddBudget: () -> Unit = {},
)

/** Stateless content of [BudgetPlanScreen] (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BudgetPlanContent(state: BudgetPlanUiState, actions: PlanActions, onBack: () -> Unit) {
    var leaving by rememberSaveable { mutableStateOf(false) }
    val leave = { if (state.dirty) leaving = true else onBack() }
    BackHandler(enabled = state.busy || state.dirty) { if (!state.busy) leaving = true }

    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(state.notice) {
        val text = when (val notice = state.notice) {
            null -> return@LaunchedEffect
            is PlanNotice.Saved -> resources.getString(R.string.plan_saved, notice.count)
            PlanNotice.NothingToFill -> resources.getString(R.string.plan_fill_nothing)
        }
        snackbarHostState.showSnackbar(text)
        actions.onNoticeShown()
    }

    val data = state.content.dataOrNull
    val month = data?.months?.get(state.monthIndex)
    val listState = rememberLazyListState()
    /** [cellKey] of the limit being typed. */
    var typing by remember { mutableStateOf<String?>(null) }
    // What went wrong is told above the budgets.
    LaunchedEffect(state.refusal, state.failures) {
        if (state.refusal != null || state.failures.isNotEmpty()) listState.animateScrollToItem(0)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.plan_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = leave, enabled = !state.busy) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
            )
        },
        bottomBar = { if (data != null && month != null && data.rows.isNotEmpty()) PlanBar(state, data, month, typing, actions) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val direction = LocalLayoutDirection.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Not a padding of the content: the list must know where it ends to keep the focused field in view.
                .padding(bottom = innerPadding.calculateBottomPadding())
                .consumeWindowInsets(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(direction) + 16.dp,
                    end = innerPadding.calculateEndPadding(direction) + 16.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = 24.dp,
                ),
            ) {
                when (val content = state.content) {
                    LoadState.Loading -> item(key = "loading") { SkeletonList(rows = 7) }
                    is LoadState.Error -> item(key = "error") {
                        ErrorState(error = content.error, onRetry = actions.onRetry, modifier = Modifier.fillParentMaxSize())
                    }
                    is LoadState.Success -> if (content.data.rows.isEmpty()) {
                        item(key = "empty") {
                            EmptyState(
                                icon = Icons.Rounded.Savings,
                                title = stringResource(R.string.budgets_empty_title),
                                message = stringResource(R.string.budgets_empty_message),
                                modifier = Modifier.fillParentMaxSize(),
                                action = {
                                    FilledTonalButton(
                                        onClick = actions.onAddBudget,
                                        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                        Text(stringResource(R.string.budgets_add))
                                    }
                                },
                            )
                        }
                    } else {
                        planItems(state, content.data, content.data.months[state.monthIndex], actions, onTyping = { typing = it })
                    }
                }
            }
        }
    }

    if (state.confirming) ConfirmChanges(state.changes, onDismiss = actions.onDismissQuestion, onConfirm = actions.onConfirm)
    if (leaving) {
        ConfirmDialog(
            title = stringResource(R.string.budgets_editor_discard_title),
            text = stringResource(R.string.plan_discard_text),
            confirmLabel = stringResource(R.string.budgets_editor_discard_confirm),
            dismissLabel = stringResource(R.string.budgets_editor_keep_editing),
            destructive = true,
            onConfirm = {
                leaving = false
                onBack()
            },
            onDismiss = { leaving = false },
        )
    }
}

private fun LazyListScope.planItems(
    state: BudgetPlanUiState,
    data: PlanData,
    month: Period,
    actions: PlanActions,
    onTyping: (cellKey: String?) -> Unit,
) {
    item(key = "messages") {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) { Messages(state, actions) }
    }
    item(key = "income") { IncomeCard(state, data, actions) }
    item(key = "month") { MonthCard(state, data, month, actions) }
    // The key has the month too: a field must not keep its caret and focus for another month.
    itemsIndexed(data.rows, key = { _, row -> cellKey(row.id, month) }) { index, row ->
        Surface(
            shape = groupedShape(index, data.rows.size),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (index == 0) 12.dp else GroupGap),
        ) { BudgetRowItem(state, data, row, month, last = index == data.rows.lastIndex, actions = actions, onTyping = onTyping) }
    }
    item(key = "notes") { PlanNotes(data, month, state.edits, Modifier.padding(top = 12.dp)) }
}

// ---- Above the budgets ----

@Composable
private fun Messages(state: BudgetPlanUiState, actions: PlanActions) {
    val refusal = state.refusal
    if (refusal != null) {
        InfoBanner(
            title = stringResource(R.string.plan_nothing_saved),
            text = when (refusal) {
                PlanRefusal.Changed -> stringResource(R.string.plan_changed)
                is PlanRefusal.Failed -> errorMessage(refusal.error)
            },
            tone = BannerTone.Error,
        )
    }
    if (state.failures.isNotEmpty()) {
        val lines = state.failures.map { (change, error) ->
            "${change.budgetName}, ${formatMonthYear(change.month.yearMonthOfStart)}: ${limitErrorText(error)}"
        }
        InfoBanner(
            title = stringResource(R.string.plan_failed, state.failures.size),
            text = lines.joinToString("\n"),
            tone = BannerTone.Error,
        )
    }
    // Without a connection the refusal says the same.
    if (state.reloadError != null && refusal !is PlanRefusal.Failed) {
        InfoBanner(
            text = stringResource(R.string.plan_not_reloaded, errorMessage(state.reloadError)),
            tone = BannerTone.Warning,
            action = {
                TextButton(onClick = actions.onReload, enabled = !state.busy) { Text(stringResource(R.string.common_retry)) }
            },
        )
    }
}

@Composable
private fun PlanCard(content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
    ) { Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } }
}

@Composable
private fun IncomeCard(state: BudgetPlanUiState, data: PlanData, actions: PlanActions) {
    val primary = data.primary
    val average = data.averageIncome
    val text = state.incomeText ?: state.income?.let { limitText(it, primary) }.orEmpty()
    val input = state.incomeText?.let { parseAmountInput(it, primary.decimals) }
    val error = input?.takeIf { it != AmountInput.Blank && !isAmountExpression(text) }?.let { amountErrorText(it) }
    val fieldState = rememberAmountFieldState(text)
    var focused by remember { mutableStateOf(false) }
    PlanCard {
        LimitField(
            fieldState = fieldState,
            text = text,
            currency = primary,
            enabled = true,
            onChange = actions.onIncome,
            onLeave = actions.onCommitIncome,
            label = stringResource(R.string.plan_income),
            isError = error != null,
            supportingText = error ?: if (average == null) {
                stringResource(R.string.plan_income_unknown)
            } else {
                stringResource(R.string.plan_income_average, averageMonths(data), moneyString(average, primary))
            },
            imeAction = ImeAction.Done,
            onFocusChange = { focused = it },
            modifier = Modifier.fillMaxWidth(),
        )
        AnimatedVisibility(visible = focused) { AmountOperatorKeys(fieldState, text, actions.onIncome, primary) }
        if (average != null && state.ownIncome != null && state.ownIncome.compareTo(average) != 0) {
            TextButton(onClick = actions.onUseAverageIncome) {
                ButtonIcon(Icons.AutoMirrored.Rounded.Undo)
                Text(stringResource(R.string.plan_income_use_average))
            }
        }
    }
}

@Composable
private fun MonthCard(state: BudgetPlanUiState, data: PlanData, month: Period, actions: PlanActions) {
    val index = state.monthIndex
    val before = data.months.getOrNull(index - 1) ?: data.past[data.past.size - 2]
    PlanCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { actions.onMoveMonth(-1) }, enabled = !state.busy && index > 0) {
                Icon(Icons.Rounded.ChevronLeft, contentDescription = stringResource(R.string.plan_earlier))
            }
            Text(
                text = formatMonthYear(month.yearMonthOfStart, capitalize = true),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            IconButton(onClick = { actions.onMoveMonth(1) }, enabled = !state.busy && index < data.months.lastIndex) {
                Icon(Icons.Rounded.ChevronRight, contentDescription = stringResource(R.string.plan_later))
            }
        }
        Text(
            text = stringResource(R.string.plan_fill),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton(onClick = { actions.onFill(FillSource.PREVIOUS) }, enabled = !state.busy) {
                ButtonIcon(Icons.Rounded.ContentCopy)
                Text(stringResource(R.string.plan_fill_previous, monthLabel(before, data.today)))
            }
            FilledTonalButton(onClick = { actions.onFill(FillSource.AVERAGE) }, enabled = !state.busy) {
                ButtonIcon(Icons.Rounded.BarChart)
                Text(stringResource(R.string.plan_fill_average))
            }
        }
        Text(
            text = stringResource(R.string.plan_fill_average_hint, averageMonths(data)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ButtonIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
}

// ---- The budgets ----

/** What the budget cost before and its limit in [month]. */
@Composable
private fun BudgetRowItem(
    state: BudgetPlanUiState,
    data: PlanData,
    row: PlanRow,
    month: Period,
    last: Boolean,
    actions: PlanActions,
    onTyping: (cellKey: String?) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val value = cellValue(row, month, state.edits)
    val text = state.edits[cellKey(row.id, month)] ?: value.amount?.let { limitText(it, row.currency) }.orEmpty()
    // Like everywhere, a calculation being typed is not an error yet; saving waits for it all the same.
    val error = value.problem?.takeIf { !focused || !isAmountExpression(text) }?.let { amountErrorText(it) }
    val preview = amountExpressionPreview(text, value.amount.takeIf { value.problem == null }, row.currency)
    val fieldState = rememberAmountFieldState(text)
    val limit: @Composable (Modifier) -> Unit = { modifier ->
        when (val cell = row.cells[month.start]) {
            null -> Unit
            is PlanCell.Covered -> Text(
                text = moneyString(cell.amount, row.currency)
                    .let { if (cell.auto) stringResource(R.string.plan_auto, it) else it } + " *",
                style = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                textAlign = TextAlign.End,
                modifier = modifier,
            )
            is PlanCell.Limit -> {
                val description = stringResource(
                    R.string.plan_limit_of,
                    row.name,
                    formatMonthYear(month.yearMonthOfStart),
                    row.currency.code,
                )
                LimitField(
                    fieldState = fieldState,
                    text = text,
                    currency = row.currency,
                    enabled = !state.busy,
                    onChange = { actions.onEdit(row, month, it) },
                    onLeave = { actions.onCommit(row, month) },
                    placeholder = cell.auto?.let { stringResource(R.string.plan_auto, hiddenLimitText(it, row.currency)) }
                        ?: stringResource(R.string.plan_no_limit),
                    isError = error != null,
                    changed = value.changed,
                    imeAction = if (last) ImeAction.Done else ImeAction.Next,
                    onFocusChange = {
                        focused = it
                        onTyping(if (it) cellKey(row.id, month) else null)
                    },
                    modifier = modifier.semantics { contentDescription = description },
                )
            }
        }
    }
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) {
        // The field comes into view by itself; the keys under it only appear now, together with the keyboard.
        if (focused) {
            delay(KEYBOARD_MS)
            bringIntoView.bringIntoView()
        }
    }
    Column(
        modifier = Modifier
            .bringIntoViewRequester(bringIntoView)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // With large texts the field beside it would leave no room for the name.
        if (LocalDensity.current.fontScale > STACKED_FONT_SCALE) {
            BudgetPast(data, row, month)
            limit(Modifier.fillMaxWidth())
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BudgetPast(data, row, month, Modifier.weight(1f))
                limit(Modifier.width(FieldWidth))
            }
        }
        val support = error ?: preview
        if (support != null) {
            Text(
                text = support,
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        AnimatedVisibility(visible = focused && !state.busy) {
            AmountOperatorKeys(fieldState, text, { actions.onEdit(row, month, it) }, row.currency)
        }
    }
}

@Composable
private fun BudgetPast(data: PlanData, row: PlanRow, month: Period, modifier: Modifier = Modifier) {
    val whole = row.past[row.past.size - 2]
    val details = buildList {
        add(
            stringResource(
                R.string.plan_month_cost,
                monthName(whole.month.yearMonthOfStart.month).replaceFirstChar { it.uppercaseChar() },
                moneyString(whole.spent, row.currency),
            ),
        )
        row.average?.let { add(stringResource(R.string.plan_average, moneyString(it, row.currency))) }
        if (data.today in month) {
            add(stringResource(R.string.plan_spent_so_far, moneyString(row.past.last().spent, row.currency)))
        }
    }
    Column(modifier = modifier) {
        Text(row.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        details.forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** An amount field; its caret is in [fieldState], so the caller can put the calculator keys where they have room. */
@Composable
private fun LimitField(
    fieldState: AmountFieldState,
    text: String,
    currency: Currency,
    enabled: Boolean,
    onChange: (String) -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    changed: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    onFocusChange: (Boolean) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = fieldState.valueFor(text),
        onValueChange = { edited ->
            val clean = amountInputFilter(edited.text)
            fieldState.onEdit(if (clean == edited.text) edited else edited.copy(text = clean), text, onChange)
        },
        label = label?.let { { Text(it) } },
        placeholder = placeholder?.let {
            {
                Text(
                    text = it,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (label == null) TextAlign.End else TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        suffix = { Text(currencySymbol(currency), modifier = Modifier.padding(start = 4.dp)) },
        supportingText = supportingText?.let { { Text(it) } },
        isError = isError,
        enabled = enabled,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.tabularNumbers().copy(
            textAlign = if (label == null) TextAlign.End else TextAlign.Start,
            fontWeight = if (changed) FontWeight.Bold else FontWeight.Normal,
        ),
        // Someone who hides amounts does not want to show them here either, until they edit one.
        visualTransformation =
            if (LocalHideAmounts.current && !focused) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = imeAction),
        modifier = modifier.onFocusChanged {
            if (focused && !it.isFocused) onLeave()
            if (focused != it.isFocused) onFocusChange(it.isFocused)
            focused = it.isFocused
        },
    )
}

/** Explains the marks that are on the screen. */
@Composable
private fun PlanNotes(data: PlanData, month: Period, edits: PlanEdits, modifier: Modifier = Modifier) {
    val cells = data.rows.map { it to it.cells[month.start] }
    val notes = buildList {
        if (cells.any { (row, cell) -> cell is PlanCell.Limit && cell.auto != null && cellValue(row, month, edits).amount == null }) {
            add(R.string.plan_note_auto)
        }
        if (cells.any { (_, cell) -> cell is PlanCell.Covered }) add(R.string.plan_note_covered)
        if (cells.any { (_, cell) -> cell is PlanCell.Covered && cell.auto }) add(R.string.plan_note_covered_auto)
        if (data.rows.any { it.carriesOver && cellValue(it, month, edits).changed }) add(R.string.plan_note_carries)
        if (data.rows.any { it.currency.code != data.primary.code || it.otherCurrencies }) add(R.string.plan_note_currencies)
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        notes.forEach {
            Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---- Where it stands ----

/** The sums of the month, which follow the typing, and the unsaved changes. Stays above the keyboard in portrait. */
@Composable
private fun PlanBar(state: BudgetPlanUiState, data: PlanData, month: Period, typing: String?, actions: PlanActions) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val total = plannedTotal(data.rows, month, state.edits, data.primary)
    val finance = MaterialTheme.financeColors
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (landscape) Modifier else Modifier.imePadding())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Flows: with large texts the figures go below each other.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BarFigure(stringResource(R.string.plan_planned), total, data.primary)
                state.income?.let { income ->
                    val left = income - total
                    BarFigure(
                        label = stringResource(R.string.plan_left),
                        amount = left,
                        currency = data.primary,
                        color = if (left.signum() < 0) finance.expense else finance.income,
                    )
                }
            }
            val progress = state.progress
            if (progress != null) {
                Text(
                    text = stringResource(R.string.tx_bulk_progress, progress.done, progress.total),
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(
                    progress = { progress.done.toFloat() / progress.total },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(onClick = actions.onStop, enabled = !state.stopping, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.tx_bulk_stop))
                }
            } else if (state.dirty) {
                // An unfinished calculation is no error while it is being typed.
                val problem = state.problem?.takeUnless {
                    val key = cellKey(it.row.id, it.month)
                    key == typing && isAmountExpression(state.edits[key].orEmpty())
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (problem == null) {
                            stringResource(R.string.plan_unsaved, state.changes.size + if (state.problem == null) 0 else 1)
                        } else {
                            // It may be in another month than the shown one.
                            "${problem.row.name}, ${formatMonthYear(problem.month.yearMonthOfStart)}: " +
                                amountErrorText(problem.input).orEmpty()
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (problem == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = actions.onDiscard) { Text(stringResource(R.string.budgets_editor_discard_confirm)) }
                        Button(onClick = actions.onSave, enabled = state.canSave) { Text(stringResource(R.string.plan_save)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarFigure(label: String, amount: BigDecimal, currency: Currency, color: Color = Color.Unspecified) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MoneyText(amount, currency, style = MaterialTheme.typography.titleMedium, color = color)
    }
}

/** Everything that will be written, by month. */
@Composable
private fun ConfirmChanges(changes: List<PlanChange>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plan_confirm_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                changes.groupBy { it.month }.forEach { (month, ofMonth) ->
                    Text(
                        text = formatMonthYear(month.yearMonthOfStart, capitalize = true),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { heading() },
                    )
                    ofMonth.forEach { change ->
                        Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                            Text(change.budgetName, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                text = stringResource(
                                    R.string.plan_change,
                                    changeText(change.from, change.currency),
                                    changeText(change.to, change.currency, change.auto),
                                ),
                                style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.plan_confirm, changes.size)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun changeText(amount: BigDecimal?, currency: Currency, auto: BigDecimal? = null): String = when {
    amount != null -> moneyString(amount, currency)
    auto != null -> stringResource(R.string.plan_auto, moneyString(auto, currency))
    else -> stringResource(R.string.plan_no_limit)
}

// ---- Texts ----

private val Period.yearMonthOfStart: YearMonth get() = YearMonth.from(start)

@Composable
private fun hiddenLimitText(amount: BigDecimal, currency: Currency): String =
    if (LocalHideAmounts.current) "•••" else limitText(amount, currency)

/** "leden", in another year than now "leden 2027". */
private fun monthLabel(month: Period, today: LocalDate): String =
    if (month.start.year == today.year) monthName(month.start.month) else formatMonthYear(month.yearMonthOfStart)

/** "září – listopad": the months both averages are made of. */
private fun averageMonths(data: PlanData): String {
    val whole = data.past.dropLast(1)
    return "${monthName(whole.first().start.month)} – ${monthName(whole.last().start.month)}"
}

private val FieldWidth = 152.dp
private const val STACKED_FONT_SCALE = 1.3f

/** The keyboard is open by then. */
private const val KEYBOARD_MS = 400L

@Preview(name = "Budget planning", showBackground = true, heightDp = 900)
@Composable
private fun BudgetPlanPreview() {
    val today = BudgetPreviewData.today
    val months = plannableMonths(today)
    val past = pastMonths(today)
    val data = PlanData(
        today = today,
        primary = BudgetPreviewData.czk,
        past = past,
        months = months,
        rows = planRows(BudgetPreviewData.budgets, months, past.map { PastBudgets(it, BudgetPreviewData.budgets) }, BudgetPreviewData.czk, today),
        averageIncome = BigDecimal("54000"),
    )
    LampyrisTheme(dynamicColor = false) {
        BudgetPlanContent(
            state = BudgetPlanUiState(
                content = LoadState.Success(data),
                edits = mapOf(cellKey(data.rows.first().id, months[1]) to "9 500"),
            ),
            actions = PlanActions(),
            onBack = {},
        )
    }
}
