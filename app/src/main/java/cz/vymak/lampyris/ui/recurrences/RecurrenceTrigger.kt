package cz.vymak.lampyris.ui.recurrences

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddTask
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.recurrence.scheduleDates
import cz.vymak.lampyris.ui.components.SingleDatePickerDialog
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.weekdayName
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.financeColors
import java.time.LocalDate

/*
 * "Vytvořit teď": creating the transaction of one occurrence right away (ManagementRepository.triggerRecurrence,
 * POST recurrences/{id}/trigger). Server rules (docs/PHASE4_NOTES.md topic D, API_MANAGEMENT_NOTES G8/G18):
 * - only the cron advances latest_date, and it never catches up a missed day; a trigger restores latest_date;
 * - the server creates something only for a weekend-adjusted occurrence d with first_date <= d, latest_date < d,
 *   d <= repeat_until, an active recurrence and nothing created for d yet; otherwise it answers with nothing;
 * - the created transaction is dated NOW, not d; a cron-created one is dated d (at midnight);
 * - the API exposes no "already created" flag for an occurrence, so the app guesses it from the created transactions
 *   and from the dates it triggered itself in this session. The app's own ledger knows it (Recurrence.createdOccurrences).
 */

/** Why the server will most likely create nothing for a chosen date (shown as a warning; the user may still send it). */
internal enum class TriggerDateIssue {
    /** The recurrence is paused. */
    INACTIVE,

    /** Before the first date of the schedule. */
    BEFORE_FIRST_DATE,

    /** On or before latest_date: the server treats it as processed. */
    ALREADY_PROCESSED,

    /** After repeat_until. */
    AFTER_END,

    /** No occurrence of any repetition falls on the date. */
    NOT_SCHEDULED,

    /** A created transaction is dated on it or was made for it, or it was triggered in this session already. */
    ALREADY_CREATED,
}

/**
 * Whether an occurrence of some repetition (after weekend handling, counted from the first date like the server) falls
 * on [date]; null when it cannot be computed (a moment the app does not understand, no repetition).
 */
internal fun Recurrence.isScheduledOn(date: LocalDate): Boolean? {
    var unknown = repetitions.isEmpty()
    for (repetition in repetitions) {
        val rule = repetition.rule()
        if (rule == null) {
            unknown = true
            continue
        }
        val last = scheduleDates(rule, repetition.skip, repetition.weekend, firstDate, byCalendar)
            .takeWhile { !it.isAfter(date) }
            .lastOrNull()
        if (last == date) return true
    }
    return if (unknown) null else false
}

/**
 * Occurrences the server would still create on a trigger and that are not in the future: every weekend-adjusted
 * occurrence d of each repetition with first date <= d, latest_date < d and d <= min(today, repeat_until), ascending.
 * Null when a repetition's schedule cannot be computed.
 */
internal fun Recurrence.triggerablePastOccurrences(today: LocalDate): List<LocalDate>? {
    if (repetitions.isEmpty()) return null
    val until = repeatUntil
    val end = if (until != null && until.isBefore(today)) until else today
    val latest = latestDate
    val result = sortedSetOf<LocalDate>()
    for (repetition in repetitions) {
        val rule = repetition.rule() ?: return null
        scheduleDates(rule, repetition.skip, repetition.weekend, firstDate, byCalendar)
            .takeWhile { !it.isAfter(end) }
            .filter { latest == null || it.isAfter(latest) }
            .forEach { result += it }
    }
    return result.toList()
}

/** Server-calendar days on which the recurrence's created transactions are dated (cron-made ones: the occurrence). */
internal fun createdTransactionDates(groups: List<TransactionGroup>): Set<LocalDate> =
    groups.flatMapTo(HashSet()) { group -> group.splits.map { it.date.toLocalDate() } }

/**
 * The date the "Vytvořit teď" dialog starts with:
 * 1. the most recent occurrence up to [today] the server would still create and for which no transaction is known
 *    ([createdDates]: dates of the created transactions, [triggered]: dates triggered in this session);
 * 2. when there is none, the next upcoming occurrence (creating it early, as the Firefly III web UI offers), because
 *    any other date up to today would create nothing;
 * 3. [today] when the schedule cannot be computed or nothing is left.
 */
internal fun Recurrence.defaultTriggerDate(
    today: LocalDate,
    createdDates: Set<LocalDate>,
    triggered: Set<LocalDate>,
): LocalDate {
    val past = triggerablePastOccurrences(today) ?: return today
    val created = createdDates + createdOccurrences.keys + triggered
    past.lastOrNull { it !in created }?.let { return it }
    val latest = latestDate
    return upcomingOccurrences(today).firstOrNull { (latest == null || it.isAfter(latest)) && it !in created } ?: today
}

/** The first reason why the server will most likely create nothing for [date], or null when it should create it. */
internal fun Recurrence.triggerDateIssue(
    date: LocalDate,
    createdDates: Set<LocalDate>,
    triggered: Set<LocalDate>,
): TriggerDateIssue? {
    val latest = latestDate
    val until = repeatUntil
    return when {
        !active -> TriggerDateIssue.INACTIVE
        date.isBefore(firstDate) -> TriggerDateIssue.BEFORE_FIRST_DATE
        latest != null && !date.isAfter(latest) -> TriggerDateIssue.ALREADY_PROCESSED
        until != null && date.isAfter(until) -> TriggerDateIssue.AFTER_END
        isScheduledOn(date) == false -> TriggerDateIssue.NOT_SCHEDULED
        date in triggered || date in createdDates || date in createdOccurrences -> TriggerDateIssue.ALREADY_CREATED
        else -> null
    }
}

/** Confirmation of "Vytvořit teď". A server runs the rules always (it ignores the switch), the offline data by the switch. */
@StringRes
internal fun Recurrence.triggerConfirmText(offline: Boolean): Int =
    if (offline && !applyRules) R.string.local_recur_trigger_no_rules else R.string.recur_trigger_confirm_text

// ---- UI ----

/**
 * First step of "Vytvořit teď": the occurrence date ([initialDate], changeable with a date picker) and a warning when
 * the server will most likely create nothing for it. [onContinue] leads to the confirmation.
 */
@Composable
internal fun TriggerDateDialog(
    recurrence: Recurrence,
    initialDate: LocalDate,
    today: LocalDate,
    issueOf: (LocalDate) -> TriggerDateIssue?,
    onDismiss: () -> Unit,
    onContinue: (LocalDate) -> Unit,
) {
    var epochDay by rememberSaveable { mutableStateOf(initialDate.toEpochDay()) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val date = LocalDate.ofEpochDay(epochDay)
    val issue = issueOf(date)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(imageVector = Icons.Rounded.AddTask, contentDescription = null) },
        title = { Text(stringResource(R.string.recur_trigger_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.recur_trigger_dialog_text, recurrence.title),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TriggerDateField(date = date, today = today, onClick = { showPicker = true })
                if (issue != null) TriggerIssueRow(issue = issue, latestDate = recurrence.latestDate)
            }
        },
        confirmButton = {
            TextButton(onClick = { onContinue(date) }) { Text(stringResource(R.string.recur_trigger_continue)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
    if (showPicker) {
        SingleDatePickerDialog(
            initial = date,
            onDismiss = { showPicker = false },
            onConfirm = { picked ->
                epochDay = picked.toEpochDay()
                showPicker = false
            },
        )
    }
}

/** The chosen occurrence as a tappable field: date, weekday and whether it is past, today's or upcoming. */
@Composable
private fun TriggerDateField(date: LocalDate, today: LocalDate, onClick: () -> Unit) {
    val changeLabel = stringResource(R.string.recur_trigger_change_date)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = changeLabel, role = Role.Button, onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.recur_trigger_field_date),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(
                        R.string.recur_trigger_date_value,
                        formatDate(date),
                        weekdayName(date.dayOfWeek),
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(
                        when {
                            date.isBefore(today) -> R.string.recur_trigger_kind_past
                            date == today -> R.string.recur_trigger_kind_today
                            else -> R.string.recur_trigger_kind_upcoming
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.Rounded.EditCalendar,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun TriggerIssueRow(issue: TriggerDateIssue, latestDate: LocalDate?) {
    val text = when (issue) {
        TriggerDateIssue.INACTIVE -> stringResource(R.string.recur_trigger_issue_inactive)
        TriggerDateIssue.BEFORE_FIRST_DATE -> stringResource(R.string.recur_trigger_issue_before_first)
        TriggerDateIssue.ALREADY_PROCESSED -> if (latestDate != null) {
            stringResource(R.string.recur_trigger_issue_processed, formatDate(latestDate))
        } else {
            stringResource(R.string.recur_trigger_issue_not_scheduled)
        }
        TriggerDateIssue.AFTER_END -> stringResource(R.string.recur_trigger_issue_after_end)
        TriggerDateIssue.NOT_SCHEDULED -> stringResource(R.string.recur_trigger_issue_not_scheduled)
        TriggerDateIssue.ALREADY_CREATED -> stringResource(R.string.recur_trigger_issue_created)
    }
    val finance = MaterialTheme.financeColors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = finance.warningContainer,
        contentColor = finance.onWarningContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(imageVector = Icons.Rounded.WarningAmber, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(text = text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// ---- Previews ----

@Preview(name = "Vytvořit teď – výběr termínu", showBackground = true)
@Composable
private fun TriggerDateDialogPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        TriggerDateDialog(
            recurrence = previewRecurrence(
                id = "1",
                title = "Nájem",
                type = TransactionType.WITHDRAWAL,
                amount = "14500",
                repetitionType = RepetitionType.MONTHLY,
                moment = "15",
                occurrences = listOf(LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 15)),
            ),
            initialDate = LocalDate.of(2026, 12, 14),
            today = RecurrencePreviewToday,
            issueOf = { TriggerDateIssue.NOT_SCHEDULED },
            onDismiss = {},
            onContinue = {},
        )
    }
}
