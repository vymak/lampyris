package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.i18n.AppTexts
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId

/*
 * The transactions a recurrence creates, with the server's rules of Firefly III v6.7.15 (docs/PHASE4_NOTES.md D.2/D.3).
 *
 * The transaction of the occurrence on a date is created only when the recurrence is active, its repetition count is not
 * reached, the date is not after repeat_until, not before the first date, strictly after latest_date, it is a
 * (weekend-adjusted) occurrence of a repetition and nothing was created for it yet. The occurrence it was created for is
 * remembered per group ([DemoLedger.triggeredOccurrences]; the server keeps it in journal meta), so the same date never
 * creates a second one, also after the user moved the transaction to another day.
 *
 * Two ways lead here:
 * - the daily run of the offline mode ([createDueTransactions], called by [runDaily]), the server's cron job: dated on
 *   the occurrence at midnight, and latest_date moves on;
 * - "Vytvořit teď" ([triggerRecurrence]), also in the demo: dated now, and latest_date stays as it was.
 *
 * No recurrence here has a piggy bank: the app cannot set one, only the web interface of a server can. So unlike there,
 * nothing puts money into it.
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
 * True when triggering recurrence [id] for [date] would create a transaction. Throws NotFound for an unknown recurrence.
 */
internal fun DemoLedger.canTriggerRecurrence(id: String, date: LocalDate): Boolean {
    checkTriggerDate(date)
    return canCreateOccurrence(requireRecurrence(id), date)
}

private fun DemoLedger.canCreateOccurrence(recurrence: DemoRecurrence, date: LocalDate): Boolean {
    if (!recurrence.active) return false
    val created = createdOccurrences(recurrence.id)
    val limit = recurrence.nrOfRepetitions
    if (limit != null && limit > 0 && created.size >= limit) return false
    val until = recurrence.repeatUntil
    if (until != null && until.isBefore(date)) return false
    val latest = recurrence.latestDate
    val start = if (latest != null && !latest.isBefore(recurrence.firstDate)) latest else recurrence.firstDate
    if (start.isAfter(date) || latest == date || date in created) return false
    return recurrence.repetitions.any { DemoSchedule.isOccurrence(it, recurrence.firstDate, date) }
}

/**
 * The occurrences of recurrence [id] that have a transaction, one entry each. A seeded transaction has none recorded and
 * counts for the day it is dated.
 */
private fun DemoLedger.createdOccurrences(id: String): List<LocalDate> {
    val (recorded, seeded) = recurrenceOfGroup.filterValues { it == id }.keys.partition { it in triggeredOccurrences }
    val dates = recorded.map { triggeredOccurrences.getValue(it) }
    if (seeded.isEmpty()) return dates
    val ids = seeded.toHashSet()
    return dates + groups.filter { it.id in ids }.map { it.first.date.toLocalDate() }
}

/**
 * The same for the screens and for all recurrences at once: the occurrences that have a transaction, with the day it is
 * dated on now, by the id of the recurrence.
 */
internal fun DemoLedger.createdByRecurrence(): Map<String, Map<LocalDate, LocalDate>> {
    val created = HashMap<String, HashMap<LocalDate, LocalDate>>()
    if (recurrenceOfGroup.isEmpty()) return created
    for (group in groups) {
        val id = recurrenceOfGroup[group.id] ?: continue
        val dated = group.first.date.toLocalDate()
        created.getOrPut(id) { HashMap() }[triggeredOccurrences[group.id] ?: dated] = dated
    }
    return created
}

/**
 * Creates the transaction of recurrence [id]'s occurrence on [date], dated now, when [canTriggerRecurrence] allows it;
 * returns the created group, or an empty list when nothing was created (or a rule has deleted it).
 */
internal fun DemoLedger.triggerRecurrence(id: String, date: LocalDate): List<TransactionGroup> {
    if (!canTriggerRecurrence(id, date)) return emptyList()
    val groupId = storeOccurrence(requireRecurrence(id), date, clock.zone)
    val created = groups.lastOrNull { it.id == groupId } ?: return emptyList()
    // Only now, like on the server: the rules have seen the date of the occurrence, and no update rules follow.
    val now = OffsetDateTime.now(clock).withNano(0)
    val dated = created.copy(splits = created.splits.map { it.copy(date = now) })
    replaceGroup(dated)
    return listOf(dated)
}

/**
 * Creates the transactions of all recurrences due after [DemoLedger.scheduledThrough] up to [today], in the order of
 * their days, and returns how many. The caller moves [DemoLedger.scheduledThrough] on.
 *
 * It counts from there and not from the latest date of a recurrence: a recurrence that was paused, or whose first date
 * was moved back, would otherwise create the payments of all that time at once. As the ledger cannot change while the
 * app is closed, going through the missed days with the present recurrences gives what a job running every day would
 * have made.
 */
internal fun DemoLedger.createDueTransactions(today: LocalDate, zone: ZoneId): Int {
    val through = scheduledThrough ?: return 0 // a new ledger, or data of a version that created nothing by itself
    if (!through.isBefore(today)) return 0
    return recurrences.flatMap { recurrence -> dueDates(recurrence, through, today).map { it to recurrence.id } }
        .sortedWith(compareBy<Pair<LocalDate, String>> { it.first }.thenBy { it.second.toIntOrNull() ?: Int.MAX_VALUE })
        .count { (date, id) -> createDue(id, date, zone) }
}

/**
 * After a change of recurrence [id] on a day the runs are already past (a journey to the west, see [JOURNEY_DAYS]): what is
 * due by the day they have got to is made at once, no run will come back for it.
 */
internal fun DemoLedger.catchUpWithRuns(id: String, today: LocalDate) {
    val through = scheduledThrough ?: return
    if (!through.isAfter(today)) return
    dueDates(requireRecurrence(id), today, through).sorted().forEach { createDue(id, it, clock.zone) }
}

/** The occurrences of [recurrence] after [through] up to [today]; none of one whose schedule cannot be worked out. */
private fun dueDates(recurrence: DemoRecurrence, through: LocalDate, today: LocalDate): Set<LocalDate> {
    if (!recurrence.active) return emptySet()
    return try {
        recurrence.repetitions.flatMapTo(LinkedHashSet()) { repetition ->
            DemoSchedule.dates(repetition, recurrence.firstDate).dropWhile { !it.isAfter(through) }.takeWhile { !it.isAfter(today) }
        }
    } catch (_: RuntimeException) { // a date beyond what a calendar can do
        emptySet()
    }
}

/**
 * One occurrence of the daily run. One that is refused is skipped alone, like a failed job of the server: the others go
 * on, and "Vytvořit teď" still offers it.
 */
private fun DemoLedger.createDue(id: String, date: LocalDate, zone: ZoneId): Boolean = try {
    val recurrence = requireRecurrence(id)
    if (canCreateOccurrence(recurrence, date)) {
        storeOccurrence(recurrence, date, zone)
        // Also when a rule has deleted the transaction, or the same occurrence would be created again and again.
        recurrences.replaceAll { if (it.id == id) it.copy(latestDate = date) else it }
        true
    } else {
        false
    }
} catch (_: Exception) {
    false
}

/**
 * Stores the transaction of [recurrence]'s occurrence on [date], dated at the beginning of that day in [zone], and runs
 * the rules on it when the recurrence wants them. The only place where a recurrence creates one. One split per
 * recurrence transaction; the group title is the recurrence title only for split recurrences (like the server). Returns
 * the id of the group, which a rule may have deleted already.
 */
private fun DemoLedger.storeOccurrence(recurrence: DemoRecurrence, date: LocalDate, zone: ZoneId): String {
    val notes = AppTexts.string(R.string.demo_recurrence_created_notes, recurrence.title, recurrence.id)
    val draft = TransactionDraft(
        type = recurrence.type,
        groupTitle = recurrence.title.takeIf { recurrence.transactions.size > 1 },
        splits = recurrence.transactions.map { transaction ->
            SplitDraft(
                date = date.atStartOfDay(zone).toOffsetDateTime(),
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
    // Before the rules: their trigger recurrence_id asks for it.
    recurrenceOfGroup[group.id] = recurrence.id
    triggeredOccurrences[group.id] = date
    if (recurrence.applyRules) {
        try {
            // Their relative dates count from the day of the occurrence, also when the daily run catches up.
            runRules(group.id, RuleTriggerMoment.STORE, today = date)
        } catch (_: Exception) {
            // A rule that fails must not cost the payment: it stays as the recurrence has it.
            replaceGroup(group)
        }
        // What the rules did belongs to the creation, nobody has edited the transaction since (see [isUntouched]).
        groupTimes[group.id]?.let { times ->
            groupTimes[group.id] = GroupTimes(times.journals.mapValues { (_, time) -> time.copy(changed = time.created ?: time.changed) })
        }
    }
    invalidate()
    return group.id
}

/**
 * Undoes what the daily run created while the phone's clock was ahead, for days that have not come yet ([today] is
 * right): such a transaction goes unless somebody has touched it, also when its recurrence has just been deleted. It
 * comes again on its day, as the recurrence is then.
 */
internal fun DemoLedger.takeBackFutureTransactions(today: LocalDate) {
    val ahead = triggeredOccurrences.filterValues { it.isAfter(today) }.keys.toHashSet()
    if (ahead.isNotEmpty()) {
        val used = links.flatMapTo(HashSet()) { listOf(it.inwardJournalId, it.outwardJournalId) }
        attachments.mapNotNullTo(used) { it.attachment.journalId }
        // The money a rule has put into a piggy bank for it would stay there, and be put there again on its day.
        piggyEvents.mapTo(used) { it.journalId }
        removeGroups(
            groups.filter { it.id in ahead && isUntouched(it) && it.splits.none { split -> split.journalId in used } }
                .mapTo(HashSet()) { it.id },
        )
    }
    // The recurrences go on from today, not from the latest date they reached then.
    recurrences.replaceAll { recurrence ->
        if (recurrence.latestDate?.isAfter(today) != true) return@replaceAll recurrence
        recurrence.copy(latestDate = createdOccurrences(recurrence.id).filter { !it.isAfter(today) }.maxOrNull())
    }
}

/** Whether [group] is exactly as the daily run created it. One of "Vytvořit teď" is dated when the user asked for it. */
private fun DemoLedger.isUntouched(group: TransactionGroup): Boolean {
    val occurrence = triggeredOccurrences[group.id] ?: return false
    val times = groupTimes[group.id]?.journals.orEmpty()
    // Where summer time begins at midnight, that day begins later.
    val begins = setOf(LocalTime.MIDNIGHT, occurrence.atStartOfDay(clock.zone).toLocalTime())
    return group.splits.all { split ->
        split.date.toLocalDate() == occurrence && split.date.toLocalTime() in begins &&
            times[split.journalId]?.let { it.changed == it.created } == true
    }
}
