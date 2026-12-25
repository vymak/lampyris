package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RecurrenceTransaction
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.recurrence.RepetitionRule
import cz.vymak.lampyris.domain.recurrence.parseRepetitionRule
import cz.vymak.lampyris.domain.recurrence.scheduleDates
import cz.vymak.lampyris.i18n.AppTexts
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/*
 * Recurring transactions of the ledger: their next occurrences like Firefly III lists them, descriptions of repetitions
 * in the UI language and CRUD with the server's validation. What they create is in DemoRecurrenceTrigger.kt: in the
 * offline mode by itself on its day, in the demo only when the user asks for it ("Vytvořit teď"). The seeded ones are
 * linked to matching sample transactions so their history is not empty.
 */

/** Schedules of the ledger's repetitions; the dates themselves come from [scheduleDates], like in every screen. */
internal object DemoSchedule {

    /** Whether [moment] is valid for [type]: daily "", weekly 1..7, monthly 1..31, ndom "W,D", yearly a date. */
    fun isValidMoment(type: RepetitionType, moment: String): Boolean =
        if (type == RepetitionType.DAILY) moment.isBlank() else parseRepetitionRule(type, moment) != null

    /** Every occurrence of [repetition] from [firstDate] on (after weekend handling), ascending and distinct. */
    fun dates(repetition: DemoRepetition, firstDate: LocalDate): Sequence<LocalDate> {
        val rule = parseRepetitionRule(repetition.type, repetition.moment) ?: return emptySequence()
        return scheduleDates(rule, repetition.skip, repetition.weekend, firstDate, byCalendar = true)
    }

    fun isOccurrence(repetition: DemoRepetition, firstDate: LocalDate, date: LocalDate): Boolean =
        dates(repetition, firstDate).firstOrNull { !it.isBefore(date) } == date

    /**
     * Up to [remaining] future occurrences (strictly after [today]), not after [repeatUntil]; like the server at most
     * five, of a daily repetition nine. Those in [created] have their transaction already; [remaining] does not count them.
     */
    fun nextOccurrences(
        repetition: DemoRepetition,
        firstDate: LocalDate,
        today: LocalDate,
        repeatUntil: LocalDate?,
        remaining: Int,
        created: Set<LocalDate> = emptySet(),
    ): List<LocalDate> = dates(repetition, firstDate)
        .takeWhile { repeatUntil == null || !it.isAfter(repeatUntil) }
        .filter { it.isAfter(today) && it !in created }
        .take(minOf(if (repetition.type == RepetitionType.DAILY) 9 else 5, remaining).coerceAtLeast(0))
        .toList()

    private val weekdayAt = mapOf(
        DayOfWeek.MONDAY to "v pondělí", DayOfWeek.TUESDAY to "v úterý", DayOfWeek.WEDNESDAY to "ve středu",
        DayOfWeek.THURSDAY to "ve čtvrtek", DayOfWeek.FRIDAY to "v pátek", DayOfWeek.SATURDAY to "v sobotu",
        DayOfWeek.SUNDAY to "v neděli",
    )
    private val weekdayName = mapOf(
        DayOfWeek.MONDAY to "pondělí", DayOfWeek.TUESDAY to "úterý", DayOfWeek.WEDNESDAY to "středa",
        DayOfWeek.THURSDAY to "čtvrtek", DayOfWeek.FRIDAY to "pátek", DayOfWeek.SATURDAY to "sobota",
        DayOfWeek.SUNDAY to "neděle",
    )
    private val monthGenitive = listOf(
        "ledna", "února", "března", "dubna", "května", "června", "července", "srpna", "září", "října", "listopadu", "prosince",
    )

    /**
     * Description like the server's in the UI language (e.g. "Každý měsíc, 15. den", "Every month on day 15");
     * display only.
     */
    fun describe(repetition: DemoRepetition): String =
        if (AppTexts.isCzech) describeCzech(repetition) else describeEnglish(repetition)

    private fun englishDay(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH)

    private fun englishOrdinal(n: Int): String = when {
        n % 100 in 11..13 -> "${n}th"
        n % 10 == 1 -> "${n}st"
        n % 10 == 2 -> "${n}nd"
        n % 10 == 3 -> "${n}rd"
        else -> "${n}th"
    }

    private fun describeEnglish(repetition: DemoRepetition): String {
        val every = repetition.skip + 1
        val moment = repetition.moment.trim()
        val rule = parseRepetitionRule(repetition.type, moment)
        fun prefix(unit: String) = if (every == 1) "Every $unit" else "Every $every ${unit}s"
        return when (repetition.type) {
            RepetitionType.DAILY -> prefix("day")
            RepetitionType.WEEKLY -> {
                val day = DayOfWeek.of(moment.toIntOrNull()?.coerceIn(1, 7) ?: 1)
                "${prefix("week")} on ${englishDay(day)}"
            }
            RepetitionType.MONTHLY -> "${prefix("month")} on day ${moment.toIntOrNull() ?: 1}"
            RepetitionType.NDOM -> {
                val (week, day) = rule as? RepetitionRule.NthWeekday ?: return prefix("month")
                "${prefix("month")} on the ${englishOrdinal(week)} ${englishDay(day)}"
            }
            RepetitionType.YEARLY -> {
                val monthDay = (rule as? RepetitionRule.Yearly)?.monthDay ?: return prefix("year")
                "${prefix("year")} on ${monthDay.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${monthDay.dayOfMonth}"
            }
        }
    }

    private fun describeCzech(repetition: DemoRepetition): String {
        val every = repetition.skip + 1
        val moment = repetition.moment.trim()
        val rule = parseRepetitionRule(repetition.type, moment)
        return when (repetition.type) {
            RepetitionType.DAILY -> if (every == 1) "Každý den" else "Každý $every. den"
            RepetitionType.WEEKLY -> {
                val day = weekdayAt[DayOfWeek.of(moment.toIntOrNull()?.coerceIn(1, 7) ?: 1)]
                if (every == 1) "Každý týden $day" else "Každý $every. týden $day"
            }
            RepetitionType.MONTHLY -> {
                val prefix = if (every == 1) "Každý měsíc" else "Každý $every. měsíc"
                "$prefix, ${moment.toIntOrNull() ?: 1}. den"
            }
            RepetitionType.NDOM -> {
                val prefix = if (every == 1) "Každý měsíc" else "Každý $every. měsíc"
                val (week, day) = rule as? RepetitionRule.NthWeekday ?: return prefix
                "$prefix, $week. ${weekdayName[day]}"
            }
            RepetitionType.YEARLY -> {
                val prefix = if (every == 1) "Každý rok" else "Každý $every. rok"
                val monthDay = (rule as? RepetitionRule.Yearly)?.monthDay ?: return prefix
                "$prefix ${monthDay.dayOfMonth}. ${monthGenitive[monthDay.monthValue - 1]}"
            }
        }
    }
}

// =================================================================================================================
// Read model

internal fun DemoLedger.requireRecurrence(id: String): DemoRecurrence =
    recurrences.firstOrNull { it.id == id } ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_recurrence_not_found, id))

/** [created]: see [createdByRecurrence]. */
private fun DemoLedger.toDomain(
    recurrence: DemoRecurrence,
    today: LocalDate,
    generatedCount: Int,
    created: Map<LocalDate, LocalDate>,
): Recurrence {
    val remaining = recurrence.nrOfRepetitions?.let { it - generatedCount } ?: Int.MAX_VALUE
    return Recurrence(
        id = recurrence.id,
        type = recurrence.type,
        title = recurrence.title,
        description = recurrence.description,
        firstDate = recurrence.firstDate,
        latestDate = recurrence.latestDate,
        updatedOn = recurrence.updatedOn,
        repeatUntil = recurrence.repeatUntil,
        nrOfRepetitions = recurrence.nrOfRepetitions,
        applyRules = recurrence.applyRules,
        active = recurrence.active,
        notes = recurrence.notes,
        repetitions = recurrence.repetitions.map { repetition ->
            RecurrenceRepetition(
                id = repetition.id,
                type = repetition.type,
                moment = repetition.moment,
                skip = repetition.skip,
                weekend = repetition.weekend,
                description = DemoSchedule.describe(repetition),
                // Like the server: not filtered by "active"; the UI hides them for inactive recurrences.
                occurrences = DemoSchedule.nextOccurrences(
                    repetition, recurrence.firstDate, today, recurrence.repeatUntil, remaining, created.keys,
                ),
            )
        },
        transactions = recurrence.transactions.map { transaction ->
            RecurrenceTransaction(
                id = transaction.id,
                amount = transaction.amount,
                currency = transaction.currency,
                foreignAmount = transaction.foreignAmount,
                foreignCurrencyCode = transaction.foreignCurrency?.code,
                description = transaction.description,
                sourceId = transaction.sourceId,
                sourceName = findAccount(transaction.sourceId)?.name,
                destinationId = transaction.destinationId,
                destinationName = findAccount(transaction.destinationId)?.name,
                categoryId = transaction.categoryId,
                categoryName = transaction.categoryId?.let { findCategory(it) }?.name,
                budgetId = transaction.budgetId,
                budgetName = transaction.budgetId?.let { findBudget(it) }?.name,
                subscriptionId = transaction.subscriptionId,
                subscriptionName = transaction.subscriptionId?.let { findSubscription(it) }?.name,
                piggyBankId = transaction.piggyBankId,
                tags = transaction.tags,
            )
        },
        byCalendar = true,
        createdOccurrences = created,
    )
}

private fun DemoLedger.generatedCounts(): Map<String, Int> = recurrenceOfGroup.values.groupingBy { it }.eachCount()

internal fun DemoLedger.recurrence(id: String, today: LocalDate): Recurrence =
    toDomain(requireRecurrence(id), today, generatedCounts()[id] ?: 0, createdByRecurrence()[id].orEmpty())

/** All recurrences sorted by next occurrence (none last), then title. */
internal fun DemoLedger.recurrenceList(today: LocalDate): List<Recurrence> {
    val counts = generatedCounts()
    val created = createdByRecurrence()
    return recurrences.map { toDomain(it, today, counts[it.id] ?: 0, created[it.id].orEmpty()) }
        .sortedWith(
            compareBy<Recurrence, LocalDate?>(nullsLast()) { it.nextOccurrence }
                .thenComparator { a, b -> collator.compare(a.title, b.title) },
        )
}

internal fun DemoLedger.recurrenceTransactions(id: String, page: Int): Page<TransactionGroup> {
    requireRecurrence(id)
    return paginate(index.newestFirst.filter { recurrenceOfGroup[it.id] == id }, page)
}

// =================================================================================================================
// Writes

private fun allowedSource(type: TransactionType, source: AccountType): Boolean =
    AccountType.entries.any { allowedPair(type, source, it) }

/** Validates [draft] like POST /api/v1/recurrences ([type] is the stored type when updating). */
private fun DemoLedger.checkRecurrence(
    draft: RecurrenceDraft,
    type: TransactionType,
    existing: DemoRecurrence?,
): DemoRecurrence {
    val errors = DemoLedger.Errors()
    if (type != TransactionType.WITHDRAWAL && type != TransactionType.DEPOSIT && type != TransactionType.TRANSFER) {
        errors.add("type", AppTexts.string(R.string.demo_recurrence_type_unsupported))
    }
    val title = draft.title.trim()
    when {
        title.isEmpty() -> errors.add("title", AppTexts.string(R.string.demo_title_missing))
        title.length > 255 -> errors.add("title", AppTexts.string(R.string.demo_name_too_long, 255))
        recurrences.any { it.id != existing?.id && it.title.equals(title, ignoreCase = true) } -> errors.add("title", MSG_NAME_TAKEN)
    }
    // The description cannot be cleared on the server: blank keeps the stored one.
    val description = draft.description.clean() ?: existing?.description
    if (description != null && description.length > 32768) errors.add("description", AppTexts.string(R.string.demo_description_too_long, 32768))
    val repeatUntil = draft.repeatUntil
    val count = draft.nrOfRepetitions
    if (repeatUntil != null && count != null) {
        val message = AppTexts.string(R.string.demo_recurrence_end_both)
        errors.add("repeat_until", message)
        errors.add("nr_of_repetitions", message)
    }
    if (count != null && count !in 1..255) errors.add("nr_of_repetitions", AppTexts.string(R.string.demo_recurrence_count_range))
    if (repeatUntil != null && repeatUntil.isBefore(draft.firstDate)) {
        errors.add("repeat_until", AppTexts.string(R.string.demo_recurrence_until_before_first))
    }
    if (!DemoSchedule.isValidMoment(draft.repetitionType, draft.repetitionMoment)) {
        errors.add("repetitions.0.moment", AppTexts.string(R.string.demo_recurrence_moment_invalid))
    }
    if (draft.repetitionSkip !in 0..31) errors.add("repetitions.0.skip", AppTexts.string(R.string.demo_skip_range))

    val transactionDescription = draft.transactionDescription.trim()
    when {
        transactionDescription.isEmpty() -> errors.add("transactions.0.description", AppTexts.string(R.string.demo_recurrence_transaction_description_missing))
        transactionDescription.length > 255 -> errors.add("transactions.0.description", AppTexts.string(R.string.demo_description_too_long, 255))
    }
    val amount = draft.amount.money()
    if (amount.signum() <= 0) errors.add("transactions.0.amount", AppTexts.string(R.string.demo_amount_not_positive))
    val source = findAccount(draft.sourceId.trim())
    val destination = findAccount(draft.destinationId.trim())
    when {
        source == null -> errors.add("transactions.0.source_id", AppTexts.string(R.string.demo_source_missing))
        !allowedSource(type, source.type) ->
            errors.add("transactions.0.source_id", AppTexts.string(R.string.demo_account_not_source, source.name))
    }
    when {
        destination == null -> errors.add("transactions.0.destination_id", AppTexts.string(R.string.demo_destination_missing))
        source != null && source.id == destination.id ->
            errors.add("transactions.0.destination_id", AppTexts.string(R.string.demo_accounts_must_differ))
        source != null && allowedSource(type, source.type) && !allowedPair(type, source.type, destination.type) ->
            errors.add("transactions.0.destination_id", AppTexts.string(R.string.demo_account_not_destination, destination.name))
    }
    val own = if (type == TransactionType.DEPOSIT) destination else source
    val code = draft.currencyCode.clean()
    val currency = if (code == null) own?.currency ?: primary else currencies.byCode(code)
    if (currency == null) errors.add("transactions.0.currency_code", AppTexts.string(R.string.demo_currency_unknown))
    val bothOwn = listOf(source, destination).all { it != null && (it.type == AccountType.ASSET || it.type == AccountType.LIABILITY) }
    if (bothOwn && source!!.currency.code != destination!!.currency.code) {
        errors.add(
            "transactions.0.foreign_amount",
            AppTexts.string(R.string.demo_recurrence_transfer_currencies),
        )
    }
    val categoryId = draft.categoryId.clean()
    if (categoryId != null && findCategory(categoryId) == null) errors.add("transactions.0.category_id", AppTexts.string(R.string.demo_category_unknown))
    val budgetId = draft.budgetId.clean()
    if (budgetId != null && findBudget(budgetId) == null) errors.add("transactions.0.budget_id", AppTexts.string(R.string.demo_budget_unknown))
    errors.throwIfAny()

    val previousRepetition = existing?.repetitions?.singleOrNull()
    val previousTransaction = existing?.transactions?.singleOrNull()
    return DemoRecurrence(
        id = existing?.id ?: "",
        type = type,
        title = title,
        description = description,
        firstDate = draft.firstDate,
        latestDate = existing?.latestDate,
        repeatUntil = repeatUntil,
        nrOfRepetitions = count,
        applyRules = draft.applyRules,
        active = draft.active,
        notes = draft.notes.clean(),
        repetitions = listOf(
            DemoRepetition(
                id = previousRepetition?.id ?: nextId(DemoLedger.KIND_REPETITION),
                type = draft.repetitionType,
                moment = draft.repetitionMoment.trim(),
                skip = draft.repetitionSkip,
                weekend = draft.weekend,
            ),
        ),
        transactions = listOf(
            DemoRecurrenceTransaction(
                id = previousTransaction?.id ?: nextId(DemoLedger.KIND_RECURRENCE_TRANSACTION),
                amount = amount,
                currency = currency ?: primary,
                foreignAmount = previousTransaction?.foreignAmount,
                foreignCurrency = previousTransaction?.foreignCurrency,
                description = transactionDescription,
                sourceId = source!!.id,
                destinationId = destination!!.id,
                categoryId = categoryId,
                budgetId = budgetId,
                // The server silently ignores an unknown subscription.
                subscriptionId = draft.subscriptionId.clean()?.takeIf { findSubscription(it) != null },
                piggyBankId = previousTransaction?.piggyBankId,
                tags = draft.tags.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() },
            ),
        ),
    )
}

internal fun DemoLedger.createRecurrence(draft: RecurrenceDraft, today: LocalDate): Recurrence {
    requireCertainDate(today)
    settleRecurrences(today)
    val id = nextId(DemoLedger.KIND_RECURRENCE)
    recurrences += checkRecurrence(draft, draft.type, existing = null).copy(id = id, updatedOn = today)
    return changed(id, today)
}

/** Recurrence [id] after a change of today. */
private fun DemoLedger.changed(id: String, today: LocalDate): Recurrence {
    catchUpWithRuns(id, today)
    invalidate()
    return recurrence(id, today)
}

/** Only for recurrences with exactly one repetition and one transaction; the type never changes (like PUT). */
internal fun DemoLedger.updateRecurrence(id: String, draft: RecurrenceDraft, today: LocalDate): Recurrence {
    requireCertainDate(today)
    settleRecurrences(today)
    val existing = requireRecurrence(id)
    if (existing.repetitions.size != 1 || existing.transactions.size != 1) {
        throw validation(
            "repetitions",
            AppTexts.string(R.string.demo_recurrence_complex),
        )
    }
    val updated = checkRecurrence(draft, existing.type, existing).copy(updatedOn = today)
    recurrences[recurrences.indexOfFirst { it.id == id }] = updated
    return changed(id, today)
}

internal fun DemoLedger.setRecurrenceActive(id: String, active: Boolean, today: LocalDate): Recurrence {
    requireCertainDate(today)
    settleRecurrences(today)
    val updated = requireRecurrence(id).copy(active = active)
    recurrences[recurrences.indexOfFirst { it.id == id }] = updated
    return changed(id, today)
}

/** Transactions it already created stay. */
internal fun DemoLedger.deleteRecurrence(id: String, today: LocalDate) {
    requireRecurrence(id)
    requireCertainDate(today)
    settleRecurrences(today)
    recurrences.removeAll { it.id == id }
    recurrenceOfGroup.values.removeAll { it == id }
    invalidate()
}
