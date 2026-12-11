package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.i18n.AppTexts
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * "Vytvořit teď" of the demo (ManagementRepository.triggerRecurrence) with the server's rules of Firefly III v6.7.15
 * (docs/PHASE4_NOTES.md D.2/D.3): the transaction of the occurrence on a date is created only when the recurrence is
 * active, its repetition count is not reached, the date is not after repeat_until, not before the first date, strictly
 * after latest_date, it is a (weekend-adjusted) occurrence of a repetition and nothing was created for it yet.
 * Otherwise nothing happens (the server answers 200 with an empty list). Like the server, the transaction is dated
 * now, latest_date is left as it was, and the occurrence it was created for is remembered per group (the server keeps
 * it in journal meta), so a second trigger of the same date creates nothing.
 *
 * Demo simplifications: no rules run on the new transaction (demo transactions never run rules) and a piggy bank of
 * the recurrence is not changed.
 */

/** The server's `date` rule is `after:1970-01-02|before:2038-01-17`. */
internal val DEMO_TRIGGER_MIN_DATE: LocalDate = LocalDate.of(1970, 1, 3)
internal val DEMO_TRIGGER_MAX_DATE: LocalDate = LocalDate.of(2038, 1, 16)

/** Throws the server's 422 for a date outside the accepted range. */
internal fun DemoLedger.checkTriggerDate(date: LocalDate) {
    if (date.isBefore(DEMO_TRIGGER_MIN_DATE) || date.isAfter(DEMO_TRIGGER_MAX_DATE)) {
        throw validation("date", AppTexts.string(R.string.demo_trigger_date_range))
    }
}

/**
 * True when triggering recurrence [id] for [date] would create a transaction. [occurrenceOfGroup] maps the groups
 * created by earlier triggers to their occurrence date; a seeded (cron-like) group counts for the day it is dated.
 * Throws NotFound for an unknown recurrence.
 */
internal fun DemoLedger.canTriggerRecurrence(id: String, date: LocalDate, occurrenceOfGroup: Map<String, LocalDate>): Boolean {
    checkTriggerDate(date)
    val recurrence = requireRecurrence(id)
    if (!recurrence.active) return false
    val generated = groups.filter { recurrenceOfGroup[it.id] == id }
    val limit = recurrence.nrOfRepetitions
    if (limit != null && limit > 0 && generated.size >= limit) return false
    val until = recurrence.repeatUntil
    if (until != null && until.isBefore(date)) return false
    val latest = recurrence.latestDate
    val start = if (latest != null && !latest.isBefore(recurrence.firstDate)) latest else recurrence.firstDate
    if (start.isAfter(date) || latest == date) return false
    val isOccurrence = recurrence.repetitions.any { repetition ->
        date in DemoSchedule.occurrencesUntil(repetition, recurrence.firstDate, date)
    }
    if (!isOccurrence) return false
    return generated.none { group -> (occurrenceOfGroup[group.id] ?: group.first.date.toLocalDate()) == date }
}

/**
 * Creates the transaction of recurrence [id]'s occurrence on [date], dated [now], when [canTriggerRecurrence] allows
 * it; returns the created group, or an empty list when nothing was created. One split per recurrence transaction; the
 * group title is the recurrence title only for split recurrences (like the server).
 */
internal fun DemoLedger.triggerRecurrence(
    id: String,
    date: LocalDate,
    now: OffsetDateTime,
    occurrenceOfGroup: MutableMap<String, LocalDate>,
): List<TransactionGroup> {
    if (!canTriggerRecurrence(id, date, occurrenceOfGroup)) return emptyList()
    val recurrence = requireRecurrence(id)
    val notes = AppTexts.string(R.string.demo_recurrence_created_notes, recurrence.title, recurrence.id)
    val draft = TransactionDraft(
        type = recurrence.type,
        groupTitle = recurrence.title.takeIf { recurrence.transactions.size > 1 },
        splits = recurrence.transactions.map { transaction ->
            SplitDraft(
                date = now,
                amount = transaction.amount,
                description = transaction.description,
                sourceId = transaction.sourceId,
                destinationId = transaction.destinationId,
                categoryName = transaction.categoryId?.let { findCategory(it) }?.name,
                budgetId = transaction.budgetId,
                tags = transaction.tags,
                notes = notes,
                foreignAmount = transaction.foreignAmount,
                foreignCurrencyCode = transaction.foreignCurrency?.code,
                subscriptionId = transaction.subscriptionId,
            )
        },
    )
    val group = createGroup(draft)
    recurrenceOfGroup[group.id] = id
    occurrenceOfGroup[group.id] = date
    invalidate()
    return listOf(group)
}
