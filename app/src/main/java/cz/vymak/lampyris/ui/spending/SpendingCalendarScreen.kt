package cz.vymak.lampyris.ui.spending

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.billing.PlusAccess
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.ErrorState
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.TransactionListItem
import cz.vymak.lampyris.ui.format.formatDateLongWithWeekday
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatMoneyCompact
import cz.vymak.lampyris.ui.format.formatMonthYear
import cz.vymak.lampyris.ui.format.weekdayNameShort
import cz.vymak.lampyris.ui.plus.LocalPlusExample
import cz.vymak.lampyris.ui.plus.PlusOfferCard
import cz.vymak.lampyris.ui.plus.PlusOffers
import cz.vymak.lampyris.ui.plus.plusNote
import cz.vymak.lampyris.ui.plus.plusSource
import cz.vymak.lampyris.ui.plus.rememberPlusAccess
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.financeColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/** Above this font scale the day cells show only the day number and the colour (no room for an amount). */
private const val MAX_FONT_SCALE_WITH_AMOUNTS = 1.3f

/**
 * "Kalendář výdajů": the expenses of a month day by day, coloured by how much was spent; a tap on a day lists its
 * expenses ([onOpenTransaction] opens one). [initialMonth] (ISO "2026-12", null = this month) is the month shown first.
 */
@Composable
fun SpendingCalendarScreen(
    initialMonth: String?,
    onBack: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    offers: PlusOffers,
) {
    val source = plusSource()
    val example = LocalPlusExample.current != null
    val viewModel: SpendingCalendarViewModel = viewModel(key = "spending-calendar-$initialMonth") {
        SpendingCalendarViewModel(
            repository = source.repository,
            initialMonth = initialMonth?.let { runCatching { YearMonth.parse(it) }.getOrNull() },
            plus = source.open,
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    SpendingCalendarContent(
        state = state,
        onBack = onBack,
        onPrevious = viewModel::previousMonth,
        onNext = viewModel::nextMonth,
        onSelectDay = viewModel::selectDay,
        onRetry = viewModel::retry,
        // The payments of an example are not among the user's.
        onOpenTransaction = { if (!example) onOpenTransaction(it) },
        access = rememberPlusAccess(),
        offers = offers,
    )
}

/** Stateless content of [SpendingCalendarScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpendingCalendarContent(
    state: SpendingCalendarUiState,
    onBack: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelectDay: (LocalDate) -> Unit,
    onRetry: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    access: PlusAccess?,
    offers: PlusOffers,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.spending_calendar_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding()),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp),
            ) {
                plusNote(access, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                item(key = "month") {
                    MonthSwitcher(
                        month = state.month,
                        // The other months belong to Plus: no arrows that would lead nowhere.
                        canMove = state.plus,
                        canGoNext = state.canGoNext,
                        onPrevious = onPrevious,
                        onNext = onNext,
                    )
                }
                when (val data = state.data) {
                    LoadState.Loading -> item(key = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(48.dp),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator() }
                    }
                    is LoadState.Error -> item(key = "error") {
                        ErrorState(error = data.error, onRetry = onRetry, modifier = Modifier.padding(16.dp))
                    }
                    is LoadState.Success -> {
                        val month = data.data
                        item(key = "summary") { MonthSummary(month) }
                        item(key = "grid") {
                            CalendarGrid(
                                month = month,
                                today = state.today,
                                selectedDay = state.selectedDay,
                                onSelectDay = onSelectDay,
                            )
                        }
                        notes(month)
                        val day = state.selectedDay
                        if (day == null) {
                            item(key = "hint") {
                                Text(
                                    text = stringResource(R.string.spending_calendar_pick_day),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                                )
                            }
                        } else {
                            dayTransactions(day, month, onOpenTransaction)
                        }
                        if (!state.plus && state.hasEarlier) {
                            item(key = "plus") {
                                PlusOfferCard(
                                    title = stringResource(R.string.plus_offer_calendar_title),
                                    text = stringResource(R.string.plus_offer_calendar),
                                    offers = offers,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthSwitcher(month: YearMonth, canMove: Boolean, canGoNext: Boolean, onPrevious: () -> Unit, onNext: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canMove) IconButton(onClick = onPrevious) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.common_period_previous),
            )
        }
        Text(
            text = formatMonthYear(month, capitalize = true),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = if (canMove) 0.dp else 12.dp)
                .semantics { heading() },
        )
        if (canMove) IconButton(onClick = onNext, enabled = canGoNext) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.common_period_next),
            )
        }
    }
}

@Composable
private fun MonthSummary(month: SpendingCalendarMonth) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SummaryValue(label = stringResource(R.string.common_spent), month = month, value = month.total, modifier = Modifier.weight(1f))
        SummaryValue(
            label = stringResource(R.string.spending_calendar_average),
            month = month,
            value = month.average,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SummaryValue(label: String, month: SpendingCalendarMonth, value: java.math.BigDecimal, modifier: Modifier) {
    Column(modifier = modifier) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val currency = month.currency
        if (currency != null) {
            MoneyText(amount = value, currency = currency, style = MaterialTheme.typography.amountListItem)
        } else {
            Text(text = "–", style = MaterialTheme.typography.amountListItem)
        }
    }
}

@Composable
private fun CalendarGrid(
    month: SpendingCalendarMonth,
    today: LocalDate,
    selectedDay: LocalDate?,
    onSelectDay: (LocalDate) -> Unit,
) {
    val hidden = LocalHideAmounts.current
    val showAmounts = !hidden && LocalDensity.current.fontScale <= MAX_FONT_SCALE_WITH_AMOUNTS
    Column(
        modifier = Modifier.padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (day in DayOfWeek.entries) {
                Text(
                    text = weekdayNameShort(day),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clearAndSetSemantics { },
                )
            }
        }
        for (week in month.weeks) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (day in week) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (day != null) {
                            DayCell(
                                day = day,
                                month = month,
                                isToday = day == today,
                                selected = day == selectedDay,
                                showAmount = showAmounts,
                                hidden = hidden,
                                onClick = { onSelectDay(day) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: LocalDate,
    month: SpendingCalendarMonth,
    isToday: Boolean,
    selected: Boolean,
    showAmount: Boolean,
    hidden: Boolean,
    onClick: () -> Unit,
) {
    val amount = month.amountOn(day)
    val intensity = month.intensity(day)
    val expense = MaterialTheme.financeColors.expense
    val container = if (intensity > 0f) {
        expense.copy(alpha = 0.15f + 0.65f * intensity)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = if (intensity > 0.6f) Color.White else MaterialTheme.colorScheme.onSurface
    val currency = month.currency
    val description = when {
        amount.signum() == 0 || currency == null -> formatDateLongWithWeekday(day)
        hidden -> stringResource(R.string.spending_calendar_day_description, formatDateLongWithWeekday(day), formatMaskedMoney(currency))
        else -> stringResource(R.string.spending_calendar_day_description, formatDateLongWithWeekday(day), formatMoney(amount, currency))
    }
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = container,
        contentColor = content,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.85f)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                this.selected = selected
            },
    ) {
        Column(
            modifier = Modifier.padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = day.dayOfMonth.toString(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.clearAndSetSemantics { },
            )
            if (showAmount && amount.signum() > 0) {
                Text(
                    text = formatMoneyCompact(amount),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.notes(month: SpendingCalendarMonth) {
    if (!month.complete) {
        item(key = "incomplete") { NoteText(stringResource(R.string.spending_incomplete)) }
    }
    val currency = month.currency
    if (month.omittedCurrencies.isNotEmpty() && currency != null) {
        item(key = "currencies") {
            NoteText(stringResource(R.string.dashboard_categories_other_currencies, currency.code))
        }
    }
}

@Composable
private fun NoteText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

private fun androidx.compose.foundation.lazy.LazyListScope.dayTransactions(
    day: LocalDate,
    month: SpendingCalendarMonth,
    onOpenTransaction: (String) -> Unit,
) {
    val groups: List<TransactionGroup> = month.groupsByDay[day].orEmpty()
    item(key = "day-header") {
        Text(
            text = formatDateLongWithWeekday(day),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                .semantics { heading() },
        )
    }
    if (groups.isEmpty()) {
        item(key = "day-empty") { NoteText(stringResource(R.string.spending_calendar_day_empty)) }
    } else {
        items(groups, key = { "tx-" + it.id }) { group ->
            TransactionListItem(group = group, onClick = { onOpenTransaction(group.id) })
        }
    }
    item(key = "day-end") { Spacer(Modifier.height(8.dp)) }
}
