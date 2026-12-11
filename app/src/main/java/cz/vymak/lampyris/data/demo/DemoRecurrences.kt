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
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.i18n.AppTexts
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/*
 * Recurring transactions of the demo: schedule maths (like Firefly III's occurrences list), descriptions of
 * repetitions in the UI language and CRUD with the server's validation. The demo creates transactions from recurrences only when the
 * user asks for it ("Vytvořit teď", triggerRecurrence), never on a schedule; the seeded ones are linked to matching
 * sample transactions so their history is not empty.
 */

/** Schedules of repetitions (docs/API_MANAGEMENT_NOTES.md, "Repetition moment formats" and "occurrences"). */
internal object DemoSchedule {

    private const val MAX_STEPS = 100_000

    /** Whether [moment] is valid for [type]: daily "", weekly 1..7, monthly 1..31, ndom "W,D", yearly a date. */
    fun isValidMoment(type: RepetitionType, moment: String): Boolean {
        val clean = moment.trim()
        return when (type) {
            RepetitionType.DAILY -> clean.isEmpty()
            RepetitionType.WEEKLY -> clean.toIntOrNull() in 1..7
            RepetitionType.MONTHLY -> clean.toIntOrNull() in 1..31
            RepetitionType.NDOM -> parseNdom(clean) != null
            RepetitionType.YEARLY -> parseYearly(clean) != null
        }
    }

    private fun parseNdom(moment: String): Pair<Int, DayOfWeek>? {
        val parts = moment.split(',').map { it.trim().toIntOrNull() }
        if (parts.size != 2) return null
        val week = parts[0] ?: return null
        val day = parts[1] ?: return null
        if (week !in 1..5 || day !in 1..7) return null
        return week to DayOfWeek.of(day)
    }

    private fun parseYearly(moment: String): MonthDay? =
        runCatching { MonthDay.from(LocalDate.parse(moment.trim())) }.getOrNull()

    /** The [week]-th [day] of [month], or null when the month has no such day (e.g. a fifth Monday). */
    private fun nthWeekday(month: YearMonth, week: Int, day: DayOfWeek): LocalDate? {
        val date = month.atDay(1).with(TemporalAdjusters.dayOfWeekInMonth(week, day))
        return date.takeIf { YearMonth.from(it) == month }
    }

    /**
     * Raw occurrences (before weekend handling), ascending, from the first one on or after [firstDate]; every
     * (skip + 1)-th period counted from that first one.
     */
    fun rawOccurrences(type: RepetitionType, moment: String, skip: Int, firstDate: LocalDate): Sequence<LocalDate> = sequence {
        val step = (skip + 1).coerceAtLeast(1).toLong()
        when (type) {
            RepetitionType.DAILY -> {
                var date = firstDate
                repeat(MAX_STEPS) { yield(date); date = date.plusDays(step) }
            }
            RepetitionType.WEEKLY -> {
                val day = DayOfWeek.of(moment.trim().toIntOrNull()?.coerceIn(1, 7) ?: 1)
                var date = firstDate.with(TemporalAdjusters.nextOrSame(day))
                repeat(MAX_STEPS) { yield(date); date = date.plusWeeks(step) }
            }
            RepetitionType.MONTHLY -> {
                val dayOfMonth = moment.trim().toIntOrNull()?.coerceIn(1, 31) ?: 1
                fun inMonth(month: YearMonth) = month.atDay(minOf(dayOfMonth, month.lengthOfMonth()))
                var month = YearMonth.from(firstDate)
                if (inMonth(month).isBefore(firstDate)) month = month.plusMonths(1)
                repeat(MAX_STEPS) { yield(inMonth(month)); month = month.plusMonths(step) }
            }
            RepetitionType.NDOM -> {
                val (week, day) = parseNdom(moment.trim()) ?: return@sequence
                var month = YearMonth.from(firstDate)
                val firstInMonth = nthWeekday(month, week, day)
                if (firstInMonth == null || firstInMonth.isBefore(firstDate)) month = month.plusMonths(1)
                repeat(MAX_STEPS) {
                    nthWeekday(month, week, day)?.let { yield(it) }
                    month = month.plusMonths(step)
                }
            }
            RepetitionType.YEARLY -> {
                val monthDay = parseYearly(moment) ?: return@sequence
                var year = firstDate.year
                if (monthDay.atYear(year).isBefore(firstDate)) year++
                repeat(MAX_STEPS / 100) { yield(monthDay.atYear(year)); year += step.toInt() }
            }
        }
    }

    /** [date] after weekend handling, or null when the occurrence is skipped. */
    fun adjustForWeekend(date: LocalDate, weekend: WeekendHandling): LocalDate? {
        val isWeekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
        if (!isWeekend) return date
        return when (weekend) {
            WeekendHandling.KEEP -> date
            WeekendHandling.SKIP -> null
            WeekendHandling.PREVIOUS_FRIDAY -> date.with(TemporalAdjusters.previous(DayOfWeek.FRIDAY))
            WeekendHandling.NEXT_MONDAY -> date.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
        }
    }

    /**
     * Up to [count] future occurrences (strictly after [today]) after weekend handling, without duplicates, not after
     * [repeatUntil] and at most [remaining] of them.
     */
    fun nextOccurrences(
        repetition: DemoRepetition,
        firstDate: LocalDate,
        today: LocalDate,
        repeatUntil: LocalDate?,
        remaining: Int,
    ): List<LocalDate> {
        val count = minOf(if (repetition.type == RepetitionType.DAILY) 9 else 5, remaining)
        if (count <= 0) return emptyList()
        val result = ArrayList<LocalDate>(count)
        for (raw in rawOccurrences(repetition.type, repetition.moment, repetition.skip, firstDate)) {
            val date = adjustForWeekend(raw, repetition.weekend) ?: continue
            if (repeatUntil != null && date.isAfter(repeatUntil)) break
            if (!date.isAfter(today) || result.lastOrNull() == date) continue
            result += date
            if (result.size >= count) break
        }
        return result
    }

    /** Occurrences (after weekend handling) in [firstDate]..[until], used to link the seeded transactions. */
    fun occurrencesUntil(repetition: DemoRepetition, firstDate: LocalDate, until: LocalDate): List<LocalDate> {
        val result = ArrayList<LocalDate>()
        for (raw in rawOccurrences(repetition.type, repetition.moment, repetition.skip, firstDate)) {
            if (raw.isAfter(until.plusDays(3))) break
            val date = adjustForWeekend(raw, repetition.weekend) ?: continue
            if (!date.isAfter(until) && result.lastOrNull() != date) result += date
        }
        return result
    }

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
        fun prefix(unit: String) = if (every == 1) "Every $unit" else "Every $every ${unit}s"
        return when (repetition.type) {
            RepetitionType.DAILY -> prefix("day")
            RepetitionType.WEEKLY -> {
                val day = DayOfWeek.of(moment.toIntOrNull()?.coerceIn(1, 7) ?: 1)
                "${prefix("week")} on ${englishDay(day)}"
            }
            RepetitionType.MONTHLY -> "${prefix("month")} on day ${moment.toIntOrNull() ?: 1}"
            RepetitionType.NDOM -> {
                val (week, day) = parseNdom(moment) ?: return prefix("month")
                "${prefix("month")} on the ${englishOrdinal(week)} ${englishDay(day)}"
            }
            RepetitionType.YEARLY -> {
                val monthDay = parseYearly(moment) ?: return prefix("year")
                "${prefix("year")} on ${monthDay.dayOfMonth} ${monthDay.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}"
            }
        }
    }

    private fun describeCzech(repetition: DemoRepetition): String {
        val every = repetition.skip + 1
        val moment = repetition.moment.trim()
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
                val (week, day) = parseNdom(moment) ?: return prefix
                "$prefix, $week. ${weekdayName[day]}"
            }
            RepetitionType.YEARLY -> {
                val prefix = if (every == 1) "Každý rok" else "Každý $every. rok"
                val monthDay = parseYearly(moment) ?: return prefix
                "$prefix ${monthDay.dayOfMonth}. ${monthGenitive[monthDay.monthValue - 1]}"
            }
        }
    }
}

// =================================================================================================================
// Read model

internal fun DemoLedger.requireRecurrence(id: String): DemoRecurrence =
    recurrences.firstOrNull { it.id == id } ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_recurrence_not_found, id))

internal fun DemoLedger.toDomain(recurrence: DemoRecurrence, today: LocalDate, generatedCount: Int): Recurrence {
    val remaining = recurrence.nrOfRepetitions?.let { it - generatedCount } ?: Int.MAX_VALUE
    return Recurrence(
        id = recurrence.id,
        type = recurrence.type,
        title = recurrence.title,
        description = recurrence.description,
        firstDate = recurrence.firstDate,
        latestDate = recurrence.latestDate,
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
                occurrences = DemoSchedule.nextOccurrences(repetition, recurrence.firstDate, today, recurrence.repeatUntil, remaining),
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
    )
}

private fun DemoLedger.generatedCounts(): Map<String, Int> = recurrenceOfGroup.values.groupingBy { it }.eachCount()

internal fun DemoLedger.recurrence(id: String, today: LocalDate): Recurrence =
    toDomain(requireRecurrence(id), today, generatedCounts()[id] ?: 0)

/** All recurrences sorted by next occurrence (none last), then title. */
internal fun DemoLedger.recurrenceList(today: LocalDate): List<Recurrence> {
    val counts = generatedCounts()
    return recurrences.map { toDomain(it, today, counts[it.id] ?: 0) }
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

/** Account types allowed as source -> destination, per transaction type (config source_dests). */
private fun allowedPair(type: TransactionType, source: AccountType, destination: AccountType): Boolean = when (type) {
    TransactionType.WITHDRAWAL -> when (source) {
        AccountType.ASSET -> destination == AccountType.EXPENSE || destination == AccountType.LIABILITY || destination == AccountType.CASH
        AccountType.LIABILITY -> destination == AccountType.EXPENSE || destination == AccountType.CASH
        else -> false
    }
    TransactionType.DEPOSIT -> when (source) {
        AccountType.REVENUE, AccountType.CASH -> destination == AccountType.ASSET || destination == AccountType.LIABILITY
        AccountType.LIABILITY -> destination == AccountType.ASSET
        else -> false
    }
    TransactionType.TRANSFER -> (source == AccountType.ASSET && destination == AccountType.ASSET) ||
        (source == AccountType.LIABILITY && destination == AccountType.LIABILITY)
    else -> false
}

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
    val currency = if (code == null) own?.currency ?: primary else DemoCurrencies.byCode(code)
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
    val recurrence = checkRecurrence(draft, draft.type, existing = null).copy(id = nextId(DemoLedger.KIND_RECURRENCE))
    recurrences += recurrence
    invalidate()
    return toDomain(recurrence, today, generatedCount = 0)
}

/** Only for recurrences with exactly one repetition and one transaction; the type never changes (like PUT). */
internal fun DemoLedger.updateRecurrence(id: String, draft: RecurrenceDraft, today: LocalDate): Recurrence {
    val existing = requireRecurrence(id)
    if (existing.repetitions.size != 1 || existing.transactions.size != 1) {
        throw validation(
            "repetitions",
            AppTexts.string(R.string.demo_recurrence_complex),
        )
    }
    val updated = checkRecurrence(draft, existing.type, existing)
    recurrences[recurrences.indexOfFirst { it.id == id }] = updated
    invalidate()
    return toDomain(updated, today, generatedCounts()[id] ?: 0)
}

internal fun DemoLedger.setRecurrenceActive(id: String, active: Boolean, today: LocalDate): Recurrence {
    val updated = requireRecurrence(id).copy(active = active)
    recurrences[recurrences.indexOfFirst { it.id == id }] = updated
    invalidate()
    return toDomain(updated, today, generatedCounts()[id] ?: 0)
}

/** Transactions it already created stay. */
internal fun DemoLedger.deleteRecurrence(id: String) {
    requireRecurrence(id)
    recurrences.removeAll { it.id == id }
    recurrenceOfGroup.values.removeAll { it == id }
    invalidate()
}
