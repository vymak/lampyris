package cz.vymak.lampyris.ui.recurrences

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RecurrenceTransaction
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.TransactionTypeIcon
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatRelativeDays
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabularNumbers
import java.math.BigDecimal
import java.time.LocalDate

/** Extra bottom space so the last row is not hidden behind the extended FAB. */
private val FabSpace = 88.dp

/**
 * Recurring transactions ("Opakované transakce"): a monthly estimate of the active ones, the active recurrences sorted
 * by the next occurrence and the paused ones dimmed in their own section. The extended FAB "Nová opakovaná" calls
 * [onAddRecurrence]; tapping a row opens its detail.
 */
@Composable
fun RecurrencesScreen(
    onBack: () -> Unit,
    onOpenRecurrence: (recurrenceId: String) -> Unit,
    onAddRecurrence: () -> Unit,
) {
    val container = LocalAppContainer.current
    val viewModel: RecurrencesViewModel = viewModel(key = "recurrences") {
        RecurrencesViewModel(repository = container.repository, management = container.management)
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources by rememberUpdatedState(LocalResources.current)

    LaunchedEffect(viewModel) {
        viewModel.errors.collect { error ->
            snackbarHostState.showSnackbar(errorMessage(resources, error))
        }
    }

    RecurrencesContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onOpenRecurrence = onOpenRecurrence,
        onAddRecurrence = onAddRecurrence,
    )
}

/** Stateless content of [RecurrencesScreen] (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecurrencesContent(
    state: RecurrencesUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onOpenRecurrence: (String) -> Unit,
    onAddRecurrence: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()
    val fabExpanded by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 48 }
    }
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = { Text(stringResource(R.string.recur_title)) },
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
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddRecurrence,
                expanded = fabExpanded,
                icon = { Icon(imageVector = Icons.Rounded.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.recur_add)) },
            )
        },
    ) { innerPadding ->
        val bottomPadding = innerPadding.calculateBottomPadding()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .paddingExceptBottom(innerPadding, LocalLayoutDirection.current),
            contentAlignment = Alignment.TopCenter,
        ) {
            AnimatedContent(
                targetState = state.content,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                contentKey = { it::class },
                label = "recurrencesContent",
            ) { content ->
                when (content) {
                    is LoadState.Loading -> RecurrencesSkeleton(bottomPadding = bottomPadding)
                    is LoadState.Error -> ErrorState(
                        error = content.error,
                        onRetry = onRetry,
                        modifier = Modifier.padding(bottom = bottomPadding),
                    )
                    is LoadState.Success -> RecurrencesList(
                        data = content.data,
                        listState = listState,
                        isRefreshing = state.isRefreshing,
                        onRefresh = onRefresh,
                        onOpenRecurrence = onOpenRecurrence,
                        onAddRecurrence = onAddRecurrence,
                        bottomPadding = bottomPadding,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecurrencesList(
    data: RecurrencesData,
    listState: LazyListState,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenRecurrence: (String) -> Unit,
    onAddRecurrence: () -> Unit,
    bottomPadding: Dp,
) {
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .widthIn(max = RecurrenceMaxWidth)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = bottomPadding + FabSpace,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (data.active.isEmpty() && data.inactive.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Rounded.EventRepeat,
                        title = stringResource(R.string.recur_empty_title),
                        message = stringResource(R.string.recur_empty_message),
                        modifier = Modifier
                            .fillParentMaxWidth()
                            .fillParentMaxHeight(0.85f),
                        action = {
                            FilledTonalButton(
                                onClick = onAddRecurrence,
                                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(ButtonDefaults.IconSize),
                                )
                                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                Text(stringResource(R.string.recur_add))
                            }
                        },
                    )
                }
                return@LazyColumn
            }

            item(key = "summary") {
                RecurrencesSummaryCard(
                    totals = data.totals,
                    activeCount = data.active.count { !it.finished },
                    modifier = Modifier.animateItem(),
                )
            }

            if (data.active.isEmpty()) {
                item(key = "noActive") {
                    Text(
                        text = stringResource(R.string.recur_no_active),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 16.dp)
                            .animateItem(),
                    )
                }
            } else {
                item(key = "activeHeader") {
                    SectionHeader(
                        title = stringResource(R.string.common_active),
                        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 0.dp),
                        modifier = Modifier.animateItem(),
                    )
                }
                items(data.active, key = { "active:" + it.id }) { item ->
                    RecurrenceRow(
                        item = item,
                        today = data.today,
                        onClick = { onOpenRecurrence(item.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }

            if (data.inactive.isNotEmpty()) {
                item(key = "inactiveHeader") {
                    SectionHeader(
                        title = stringResource(R.string.recur_section_inactive, data.inactive.size),
                        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 16.dp, bottom = 0.dp),
                        modifier = Modifier.animateItem(),
                    )
                }
                items(data.inactive, key = { "inactive:" + it.id }) { item ->
                    RecurrenceRow(
                        item = item,
                        today = data.today,
                        onClick = { onOpenRecurrence(item.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

// ---- Summary ----

/**
 * Monthly estimate of the active recurrences in the main (primary) currency: expenses and income normalised to one
 * month by their schedule; other currencies follow as compact lines.
 */
@Composable
private fun RecurrencesSummaryCard(
    totals: List<RecurrenceMonthlyTotals>,
    activeCount: Int,
    modifier: Modifier = Modifier,
) {
    val finance = MaterialTheme.financeColors
    val variant = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.recur_summary_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = variant,
                    )
                    Text(
                        text = pluralStringResource(R.plurals.recur_active_count, activeCount, activeCount),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.EventRepeat,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            val main = totals.firstOrNull()
            if (main != null) {
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    SummaryFigure(
                        label = stringResource(R.string.recur_summary_expenses),
                        amount = main.expenses,
                        currency = main.currency,
                        type = TransactionType.WITHDRAWAL,
                        dotColor = finance.expense,
                        modifier = Modifier.weight(1f),
                    )
                    SummaryFigure(
                        label = stringResource(R.string.recur_summary_income),
                        amount = main.income,
                        currency = main.currency,
                        type = TransactionType.DEPOSIT,
                        dotColor = finance.income,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            totals.drop(1).forEach { other ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(
                        R.string.recur_summary_other_currency,
                        other.currency.code,
                        moneyString(other.expenses, other.currency),
                        moneyString(other.income, other.currency),
                    ),
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = variant,
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Text(
                text = stringResource(R.string.recur_summary_hint),
                style = MaterialTheme.typography.bodySmall,
                color = variant,
            )
        }
    }
}

@Composable
private fun SummaryFigure(
    label: String,
    amount: BigDecimal,
    currency: Currency,
    type: TransactionType,
    dotColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(2.dp))
        MoneyText(
            amount = amount,
            currency = currency,
            style = MaterialTheme.typography.amountMedium,
            type = if (amount.signum() == 0) null else type,
        )
    }
}

// ---- Row ----

/**
 * One recurrence: type icon, title, schedule, next occurrence and the amount in the type's colour. Paused and
 * finished recurrences are dimmed and say so.
 */
@Composable
private fun RecurrenceRow(
    item: RecurrenceItem,
    today: LocalDate,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val recurrence = item.recurrence
    val dimmed = !recurrence.active || item.finished
    val schedule = recurrence.repetitions.firstOrNull()?.let { repetitionText(it) }
    val extraSchedules = (recurrence.repetitions.size - 1).coerceAtLeast(0)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .alpha(if (dimmed) 0.6f else 1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransactionTypeIcon(type = recurrence.type)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = recurrence.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (schedule != null) {
                    Text(
                        text = if (extraSchedules > 0) {
                            stringResource(R.string.recur_schedule_more, schedule, extraSchedules)
                        } else {
                            schedule
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                RowStatusLine(item = item, today = today)
            }
            Spacer(Modifier.width(12.dp))
            MoneyText(
                amount = item.amount,
                currency = item.currency,
                type = recurrence.type,
                style = MaterialTheme.typography.amountListItem,
            )
        }
    }
}

/** "Další za 5 dní · 15. 12.", "Pozastaveno", "Ukončeno" or "Žádný další termín". */
@Composable
private fun RowStatusLine(item: RecurrenceItem, today: LocalDate) {
    val recurrence = item.recurrence
    val next = item.nextDate
    val (icon, text) = when {
        !recurrence.active -> Icons.Rounded.PauseCircle to stringResource(R.string.recur_paused)
        item.finished -> Icons.Rounded.TaskAlt to stringResource(R.string.recur_finished)
        next != null -> Icons.Rounded.Schedule to stringResource(
            R.string.recur_next_occurrence,
            formatRelativeDays(next, today),
            formatDateShort(next),
        )
        else -> Icons.Rounded.Schedule to stringResource(R.string.recur_no_upcoming)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RecurrencesSkeleton(bottomPadding: Dp) {
    val progress = rememberShimmerProgress()
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = RecurrenceMaxWidth)
                .fillMaxSize()
                .verticalScroll(rememberScrollState(), enabled = false)
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(184.dp),
                shape = MaterialTheme.shapes.large,
                progress = progress,
            )
            repeat(6) {
                SkeletonBlock(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(88.dp),
                    shape = MaterialTheme.shapes.large,
                    progress = progress,
                )
            }
        }
    }
}

// ---- Previews ----

internal val RecurrencePreviewCzk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2, name = "Česká koruna")
internal val RecurrencePreviewToday: LocalDate = LocalDate.of(2026, 12, 10)

internal fun previewRecurrence(
    id: String,
    title: String,
    type: TransactionType,
    amount: String,
    repetitionType: RepetitionType,
    moment: String,
    occurrences: List<LocalDate>,
    active: Boolean = true,
    skip: Int = 0,
    weekend: WeekendHandling = WeekendHandling.KEEP,
    source: String = "Běžný účet",
    destination: String = "Pronajímatel",
    category: String? = null,
    budget: String? = null,
    tags: List<String> = emptyList(),
    repeatUntil: LocalDate? = null,
    nrOfRepetitions: Int? = null,
    notes: String? = null,
): Recurrence = Recurrence(
    id = id,
    type = type,
    title = title,
    description = "",
    firstDate = LocalDate.of(2025, 1, 1),
    latestDate = LocalDate.of(2026, 11, 15),
    repeatUntil = repeatUntil,
    nrOfRepetitions = nrOfRepetitions,
    applyRules = true,
    active = active,
    notes = notes,
    repetitions = listOf(
        RecurrenceRepetition(
            id = "r$id",
            type = repetitionType,
            moment = moment,
            skip = skip,
            weekend = weekend,
            description = null,
            occurrences = occurrences,
        ),
    ),
    transactions = listOf(
        RecurrenceTransaction(
            id = "t$id",
            amount = BigDecimal(amount),
            currency = RecurrencePreviewCzk,
            foreignAmount = null,
            foreignCurrencyCode = null,
            description = title,
            sourceId = "1",
            sourceName = source,
            destinationId = "2",
            destinationName = destination,
            categoryId = category?.let { "c$id" },
            categoryName = category,
            budgetId = budget?.let { "b$id" },
            budgetName = budget,
            subscriptionId = null,
            subscriptionName = null,
            piggyBankId = null,
            tags = tags,
        ),
    ),
)

internal fun recurrencesPreviewList(): List<Recurrence> = listOf(
    previewRecurrence(
        id = "1",
        title = "Nájem",
        type = TransactionType.WITHDRAWAL,
        amount = "14500",
        repetitionType = RepetitionType.MONTHLY,
        moment = "15",
        occurrences = listOf(LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 15), LocalDate.of(2027, 2, 15)),
        weekend = WeekendHandling.NEXT_MONDAY,
        category = "Bydlení",
        budget = "Domácnost",
        tags = listOf("byt"),
    ),
    previewRecurrence(
        id = "2",
        title = "Výplata",
        type = TransactionType.DEPOSIT,
        amount = "42000",
        repetitionType = RepetitionType.MONTHLY,
        moment = "12",
        occurrences = listOf(LocalDate.of(2026, 12, 11), LocalDate.of(2027, 1, 12)),
        weekend = WeekendHandling.PREVIOUS_FRIDAY,
        source = "Zaměstnavatel",
        destination = "Běžný účet",
    ),
    previewRecurrence(
        id = "3",
        title = "Spoření",
        type = TransactionType.TRANSFER,
        amount = "5000",
        repetitionType = RepetitionType.NDOM,
        moment = "1,4",
        occurrences = listOf(LocalDate.of(2027, 1, 7), LocalDate.of(2027, 2, 4)),
        destination = "Spořicí účet",
    ),
    previewRecurrence(
        id = "4",
        title = "Kroužek plavání",
        type = TransactionType.WITHDRAWAL,
        amount = "350",
        repetitionType = RepetitionType.WEEKLY,
        moment = "1",
        occurrences = listOf(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 28)),
        skip = 1,
    ),
    previewRecurrence(
        id = "5",
        title = "Pojištění auta",
        type = TransactionType.WITHDRAWAL,
        amount = "8400",
        repetitionType = RepetitionType.YEARLY,
        moment = "2025-05-03",
        occurrences = listOf(LocalDate.of(2027, 5, 3)),
        active = false,
    ),
)

@Composable
private fun RecurrencesPreview(state: RecurrencesUiState, dark: Boolean = false) {
    LampyrisTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) {
        RecurrencesContent(
            state = state,
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onRefresh = {},
            onRetry = {},
            onOpenRecurrence = {},
            onAddRecurrence = {},
        )
    }
}

@Preview(name = "Opakované transakce", showBackground = true, heightDp = 1200)
@Composable
private fun RecurrencesContentPreview() {
    RecurrencesPreview(
        RecurrencesUiState(
            content = LoadState.Success(
                buildRecurrencesData(recurrencesPreviewList(), RecurrencePreviewToday, RecurrencePreviewCzk),
            ),
        ),
    )
}

@Preview(name = "Opakované transakce – tmavé", showBackground = true, heightDp = 1200)
@Composable
private fun RecurrencesDarkPreview() {
    RecurrencesPreview(
        RecurrencesUiState(
            content = LoadState.Success(
                buildRecurrencesData(recurrencesPreviewList(), RecurrencePreviewToday, RecurrencePreviewCzk),
            ),
        ),
        dark = true,
    )
}

@Preview(name = "Opakované transakce – prázdné", showBackground = true)
@Composable
private fun RecurrencesEmptyPreview() {
    RecurrencesPreview(
        RecurrencesUiState(
            content = LoadState.Success(buildRecurrencesData(emptyList(), RecurrencePreviewToday, RecurrencePreviewCzk)),
        ),
    )
}
