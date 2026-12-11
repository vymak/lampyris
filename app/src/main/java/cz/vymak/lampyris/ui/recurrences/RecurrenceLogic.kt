package cz.vymak.lampyris.ui.recurrences

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Collator
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/*
 * Pure logic of the recurring transaction screens (no Android, unit-testable).
 *
 * Server semantics (docs/API_MANAGEMENT_NOTES.md, "Recurring transactions", sections 7 and 8, gotchas G17 and G23):
 * - `occurrences` of a repetition are up to 5 (daily 9) dates strictly after today, computed by the server; they are
 *   NOT filtered by `active` and are computed from `latest_date` when set, so the client hides them for inactive
 *   recurrences and drops dates before `first_date`.
 * - `first_date` only starts the schedule; it is not necessarily an occurrence itself.
 * - skip n = every (n + 1)-th period, counted from the first date.
 */

/** Transaction types the app creates and edits as recurrences, in the order of the type selector. */
internal val RECURRENCE_TYPES = listOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)

/** The server accepts skip 0..31. */
internal const val MAX_SKIP = 31

/** The server accepts 1..255 repetitions. */
internal const val MAX_REPETITIONS = 255

/** Title and transaction description: 1..255 characters. */
internal const val MAX_TEXT_LENGTH = 255

/** Upper bound of generated raw dates when computing a preview (daily since 1970 is about 20 000). */
private const val MAX_PREVIEW_STEPS = 25_000

private const val RATE_SCALE = 10

/** Repetition type with its parsed moment (see [RepetitionType] for the API formats). */
@Immutable
sealed interface RepetitionRule {
    val type: RepetitionType

    data object Daily : RepetitionRule {
        override val type: RepetitionType get() = RepetitionType.DAILY
    }

    data class Weekly(val dayOfWeek: DayOfWeek) : RepetitionRule {
        override val type: RepetitionType get() = RepetitionType.WEEKLY
    }

    /** [dayOfMonth] 1..31; shorter months use their last day. */
    data class Monthly(val dayOfMonth: Int) : RepetitionRule {
        override val type: RepetitionType get() = RepetitionType.MONTHLY
    }

    /** The [week]-th (1..5) [dayOfWeek] of the month ("ndom"). */
    data class NthWeekday(val week: Int, val dayOfWeek: DayOfWeek) : RepetitionRule {
        override val type: RepetitionType get() = RepetitionType.NDOM
    }

    data class Yearly(val monthDay: MonthDay) : RepetitionRule {
        override val type: RepetitionType get() = RepetitionType.YEARLY
    }
}

/** Parses a server moment; null when it does not match the type (the UI then shows the server's description). */
internal fun parseRepetitionRule(type: RepetitionType, moment: String): RepetitionRule? {
    val value = moment.trim()
    return when (type) {
        RepetitionType.DAILY -> RepetitionRule.Daily
        RepetitionType.WEEKLY -> value.toIntOrNull()?.takeIf { it in 1..7 }?.let { RepetitionRule.Weekly(DayOfWeek.of(it)) }
        RepetitionType.MONTHLY -> value.toIntOrNull()?.takeIf { it in 1..31 }?.let { RepetitionRule.Monthly(it) }
        RepetitionType.NDOM -> {
            val parts = value.split(',')
            val week = parts.getOrNull(0)?.trim()?.toIntOrNull()
            val day = parts.getOrNull(1)?.trim()?.toIntOrNull()
            if (parts.size == 2 && week != null && day != null && week in 1..5 && day in 1..7) {
                RepetitionRule.NthWeekday(week, DayOfWeek.of(day))
            } else {
                null
            }
        }
        RepetitionType.YEARLY -> try {
            RepetitionRule.Yearly(MonthDay.from(LocalDate.parse(value.take(10))))
        } catch (_: RuntimeException) {
            null
        }
    }
}

internal fun RecurrenceRepetition.rule(): RepetitionRule? = parseRepetitionRule(type, moment)

/**
 * The moment string the API expects (always a JSON string): "" daily, "1".."7" weekly, "1".."31" monthly, "W,D" for
 * ndom and "YYYY-MM-DD" yearly (only month and day are used; [referenceYear] or the next leap year for 29 February,
 * so the server can parse the date).
 */
internal fun RepetitionRule.apiMoment(referenceYear: Int): String = when (this) {
    RepetitionRule.Daily -> ""
    is RepetitionRule.Weekly -> dayOfWeek.value.toString()
    is RepetitionRule.Monthly -> dayOfMonth.toString()
    is RepetitionRule.NthWeekday -> "$week,${dayOfWeek.value}"
    is RepetitionRule.Yearly -> {
        var year = referenceYear
        while (!monthDay.isValidYear(year)) year++
        monthDay.atYear(year).toString()
    }
}

/** The rule of [type] that matches [date] (e.g. monthly on its day), used as the default moment. */
internal fun ruleFromDate(type: RepetitionType, date: LocalDate): RepetitionRule = when (type) {
    RepetitionType.DAILY -> RepetitionRule.Daily
    RepetitionType.WEEKLY -> RepetitionRule.Weekly(date.dayOfWeek)
    RepetitionType.MONTHLY -> RepetitionRule.Monthly(date.dayOfMonth)
    RepetitionType.NDOM -> RepetitionRule.NthWeekday((date.dayOfMonth - 1) / 7 + 1, date.dayOfWeek)
    RepetitionType.YEARLY -> RepetitionRule.Yearly(MonthDay.from(date))
}

private val DayOfWeek.isWeekend: Boolean get() = this == DayOfWeek.SATURDAY || this == DayOfWeek.SUNDAY

/**
 * Average number of occurrences per month: daily 365 / 12, weekly 52 / 12, monthly and n-th weekday 1, yearly 1 / 12,
 * each divided by (skip + 1). Weekend handling: a daily rule without skip that skips or moves weekend days creates
 * about 5 of 7 days; a weekly or n-th weekday rule on a weekend day with "skip" creates nothing.
 */
internal fun RepetitionRule.occurrencesPerMonth(skip: Int, weekend: WeekendHandling): BigDecimal {
    val every = BigDecimal(skip.coerceIn(0, MAX_SKIP) + 1)
    val base = when (this) {
        RepetitionRule.Daily -> {
            val days = BigDecimal(365).divide(BigDecimal(12), RATE_SCALE, RoundingMode.HALF_UP)
            if (weekend != WeekendHandling.KEEP && skip <= 0) {
                days.multiply(BigDecimal(5)).divide(BigDecimal(7), RATE_SCALE, RoundingMode.HALF_UP)
            } else {
                days
            }
        }
        is RepetitionRule.Weekly -> if (weekend == WeekendHandling.SKIP && dayOfWeek.isWeekend) {
            BigDecimal.ZERO
        } else {
            BigDecimal(52).divide(BigDecimal(12), RATE_SCALE, RoundingMode.HALF_UP)
        }
        is RepetitionRule.NthWeekday ->
            if (weekend == WeekendHandling.SKIP && dayOfWeek.isWeekend) BigDecimal.ZERO else BigDecimal.ONE
        is RepetitionRule.Monthly -> BigDecimal.ONE
        is RepetitionRule.Yearly -> BigDecimal.ONE.divide(BigDecimal(12), RATE_SCALE, RoundingMode.HALF_UP)
    }
    return base.divide(every, RATE_SCALE, RoundingMode.HALF_UP)
}

// ---- Recurrence helpers ----

/** Amount of a recurrence: the sum of its transactions in the currency of the first one. */
@Immutable
data class RecurrenceAmount(val amount: BigDecimal, val currency: Currency?)

internal fun Recurrence.amount(): RecurrenceAmount {
    val first = transactions.firstOrNull() ?: return RecurrenceAmount(BigDecimal.ZERO, null)
    val code = first.currency?.code
    val total = transactions.filter { it.currency?.code == code }.fold(BigDecimal.ZERO) { acc, tx -> acc + tx.amount }
    return RecurrenceAmount(total, first.currency)
}

/**
 * Future occurrences to display (G17): none for an inactive recurrence; dates before the first date or after the end
 * date are dropped; sorted and distinct over all repetitions.
 */
internal fun Recurrence.upcomingOccurrences(today: LocalDate): List<LocalDate> {
    if (!active) return emptyList()
    val until = repeatUntil
    return repetitions.asSequence()
        .flatMap { it.occurrences.asSequence() }
        .filter { !it.isBefore(firstDate) && it.isAfter(today) && (until == null || !it.isAfter(until)) }
        .distinct()
        .sorted()
        .toList()
}

/**
 * True when the recurrence will not create anything any more: its end date has passed, or it is limited (by date or
 * count) and the server lists no further occurrence.
 */
internal fun Recurrence.isFinished(today: LocalDate): Boolean {
    val until = repeatUntil
    if (until != null && until.isBefore(today)) return true
    val limited = until != null || (nrOfRepetitions ?: 0) > 0
    return limited && repetitions.all { it.occurrences.isEmpty() }
}

/**
 * The app edits recurrences with exactly one repetition and one transaction of a supported type whose accounts are
 * known by id (ManagementRepository.updateRecurrence); everything else is read-only here (edit in the web UI).
 */
internal val Recurrence.isEditableInApp: Boolean
    get() = repetitions.size == 1 && transactions.size == 1 && type in RECURRENCE_TYPES &&
        transactions[0].sourceId != null && transactions[0].destinationId != null

/**
 * The complete draft of an editable recurrence (everything as stored, [active] replaced), e.g. for pausing it.
 * Null when the recurrence is not [isEditableInApp]. The recurrence's own description is sent only when it is not
 * blank (the server rejects an empty one, G5).
 */
internal fun Recurrence.toDraft(active: Boolean = this.active): RecurrenceDraft? {
    if (!isEditableInApp) return null
    val repetition = repetitions.single()
    val transaction = transactions.single()
    val until = repeatUntil
    return RecurrenceDraft(
        type = type,
        title = title,
        description = description?.takeIf { it.isNotBlank() },
        firstDate = firstDate,
        repeatUntil = until,
        nrOfRepetitions = if (until == null) nrOfRepetitions?.takeIf { it > 0 } else null,
        applyRules = applyRules,
        active = active,
        notes = notes,
        repetitionType = repetition.type,
        repetitionMoment = repetition.moment,
        repetitionSkip = repetition.skip,
        weekend = repetition.weekend,
        transactionId = transaction.id,
        amount = transaction.amount,
        currencyCode = transaction.currency?.code,
        transactionDescription = transaction.description,
        sourceId = transaction.sourceId ?: return null,
        destinationId = transaction.destinationId ?: return null,
        categoryId = transaction.categoryId,
        budgetId = if (type == TransactionType.WITHDRAWAL) transaction.budgetId else null,
        subscriptionId = transaction.subscriptionId,
        tags = transaction.tags,
    )
}

/** True when PUT would flatten the notes (the server removes line breaks on update, G6). */
internal fun String?.hasLineBreaks(): Boolean = this != null && (contains('\n') || contains('\r'))

// ---- List model ----

/** One row of the recurrences list. */
@Immutable
data class RecurrenceItem(
    val recurrence: Recurrence,
    val amount: BigDecimal,
    /** Currency of the amount (the primary currency when the server sent none). */
    val currency: Currency,
    /** Next occurrence (see [upcomingOccurrences]); null when paused, finished or unknown. */
    val nextDate: LocalDate?,
    val finished: Boolean,
    /** Amount normalised to one month; null for inactive or finished recurrences or an unknown schedule. */
    val monthlyAmount: BigDecimal?,
) {
    val id: String get() = recurrence.id
}

/** Monthly estimate of the active recurrences in one currency (withdrawals and deposits; transfers are neutral). */
@Immutable
data class RecurrenceMonthlyTotals(
    val currency: Currency,
    val expenses: BigDecimal,
    val income: BigDecimal,
)

@Immutable
data class RecurrencesData(
    val today: LocalDate,
    /** Active recurrences sorted by the next occurrence (finished ones last), then by title. */
    val active: List<RecurrenceItem>,
    /** Paused recurrences sorted by title. */
    val inactive: List<RecurrenceItem>,
    /** Per-currency monthly estimate; the primary currency first. */
    val totals: List<RecurrenceMonthlyTotals>,
)

/** Last-resort currency when neither the recurrence nor the server's primary currency is known. */
private val UnknownCurrency = Currency(id = "", code = "", symbol = "")

internal fun Recurrence.monthlyAmount(): BigDecimal? {
    var perMonth = BigDecimal.ZERO
    for (repetition in repetitions) {
        val rule = repetition.rule() ?: return null
        perMonth += rule.occurrencesPerMonth(repetition.skip, repetition.weekend)
    }
    return amount().amount.multiply(perMonth).setScale(8, RoundingMode.HALF_UP)
}

internal fun buildRecurrenceItem(recurrence: Recurrence, today: LocalDate, primaryCurrency: Currency?): RecurrenceItem {
    val amount = recurrence.amount()
    val finished = recurrence.isFinished(today)
    return RecurrenceItem(
        recurrence = recurrence,
        amount = amount.amount,
        currency = amount.currency ?: primaryCurrency ?: UnknownCurrency,
        nextDate = recurrence.upcomingOccurrences(today).firstOrNull(),
        finished = finished,
        monthlyAmount = if (recurrence.active && !finished) recurrence.monthlyAmount() else null,
    )
}

internal fun buildRecurrencesData(
    recurrences: List<Recurrence>,
    today: LocalDate,
    primaryCurrency: Currency?,
): RecurrencesData {
    val collator = Collator.getInstance(Locale.forLanguageTag("cs")).apply { strength = Collator.SECONDARY }
    val byTitle = Comparator<RecurrenceItem> { a, b -> collator.compare(a.recurrence.title, b.recurrence.title) }
    val items = recurrences.map { buildRecurrenceItem(it, today, primaryCurrency) }
    val active = items
        .filter { it.recurrence.active }
        .sortedWith(compareBy<RecurrenceItem>({ it.finished }, { it.nextDate ?: LocalDate.MAX }).then(byTitle))
    val inactive = items.filterNot { it.recurrence.active }.sortedWith(byTitle)
    return RecurrencesData(
        today = today,
        active = active,
        inactive = inactive,
        totals = buildMonthlyTotals(active, primaryCurrency),
    )
}

private fun buildMonthlyTotals(active: List<RecurrenceItem>, primaryCurrency: Currency?): List<RecurrenceMonthlyTotals> {
    val byCode = LinkedHashMap<String, RecurrenceMonthlyTotals>()
    for (item in active) {
        val monthly = item.monthlyAmount ?: continue
        val type = item.recurrence.type
        if (type != TransactionType.WITHDRAWAL && type != TransactionType.DEPOSIT) continue
        val current = byCode[item.currency.code] ?: RecurrenceMonthlyTotals(item.currency, BigDecimal.ZERO, BigDecimal.ZERO)
        byCode[item.currency.code] = if (type == TransactionType.WITHDRAWAL) {
            current.copy(expenses = current.expenses + monthly)
        } else {
            current.copy(income = current.income + monthly)
        }
    }
    if (byCode.isEmpty() && primaryCurrency != null) {
        return listOf(RecurrenceMonthlyTotals(primaryCurrency, BigDecimal.ZERO, BigDecimal.ZERO))
    }
    return byCode.values.sortedWith(
        compareByDescending<RecurrenceMonthlyTotals> { it.currency.code == primaryCurrency?.code }
            .thenBy { it.currency.code },
    )
}

// ---- Schedule preview (mirrors Firefly III's CalculateRangeOccurrences + FiltersWeekends, v6.7.15) ----

/** Carbon's addMonth() with overflow: 31 January + 1 month = 3 March (2027). */
private fun LocalDate.carbonPlusMonth(): LocalDate = withDayOfMonth(1).plusMonths(1).plusDays(dayOfMonth - 1L)

/** Carbon's year setter / addYear() with overflow: 29 February in a common year becomes 1 March. */
private fun carbonDate(year: Int, month: Int, day: Int): LocalDate = LocalDate.of(year, month, 1).plusDays(day - 1L)

private fun nthWeekdayOf(month: YearMonth, week: Int, dayOfWeek: DayOfWeek): LocalDate =
    month.atDay(1).with(TemporalAdjusters.nextOrSame(dayOfWeek)).plusWeeks(week - 1L)

/** Raw dates of the rule from [start], every [skipMod]-th period counted from the first, before weekend handling. */
private fun rawOccurrences(rule: RepetitionRule, skipMod: Int, start: LocalDate): Sequence<LocalDate> = when (rule) {
    RepetitionRule.Daily -> generateSequence(start) { it.plusDays(skipMod.toLong()) }
    is RepetitionRule.Weekly -> {
        var first = start
        if (first.dayOfWeek.value > rule.dayOfWeek.value) first = first.plusWeeks(1)
        first = first.plusDays((rule.dayOfWeek.value - first.dayOfWeek.value).toLong())
        generateSequence(first) { it.plusWeeks(skipMod.toLong()) }
    }
    is RepetitionRule.Monthly -> sequence {
        var cursor = if (start.dayOfMonth > rule.dayOfMonth) start.carbonPlusMonth() else start
        var attempts = 0
        while (true) {
            cursor = cursor.withDayOfMonth(minOf(rule.dayOfMonth, cursor.lengthOfMonth()))
            if (attempts % skipMod == 0) yield(cursor)
            attempts++
            cursor = cursor.withDayOfMonth(cursor.lengthOfMonth()).plusDays(1)
        }
    }
    is RepetitionRule.NthWeekday -> sequence {
        var month = YearMonth.from(start)
        var attempts = 0
        while (true) {
            if (attempts % skipMod == 0) yield(nthWeekdayOf(month, rule.week, rule.dayOfWeek))
            attempts++
            month = month.plusMonths(1)
        }
    }
    is RepetitionRule.Yearly -> sequence {
        val month = rule.monthDay.monthValue
        val day = rule.monthDay.dayOfMonth
        var date = carbonDate(start.year, month, day)
        if (start.isAfter(date)) date = carbonDate(date.year + 1, date.monthValue, date.dayOfMonth)
        var attempts = 0
        while (true) {
            if (attempts % skipMod == 0) yield(date)
            attempts++
            date = carbonDate(date.year + 1, date.monthValue, date.dayOfMonth)
        }
    }
}

/** Weekend handling of one date; null when the occurrence is skipped. */
internal fun applyWeekend(date: LocalDate, weekend: WeekendHandling): LocalDate? {
    val dow = date.dayOfWeek.value
    if (dow < 6) return date
    return when (weekend) {
        WeekendHandling.KEEP -> date
        WeekendHandling.SKIP -> null
        WeekendHandling.PREVIOUS_FRIDAY -> date.plusDays((5 - dow).toLong())
        WeekendHandling.NEXT_MONDAY -> date.plusDays((8 - dow).toLong())
    }
}

/** Every occurrence of the schedule from [firstDate] on, after weekend handling, ascending and distinct. */
internal fun scheduleDates(
    rule: RepetitionRule,
    skip: Int,
    weekend: WeekendHandling,
    firstDate: LocalDate,
): Sequence<LocalDate> = sequence {
    val skipMod = skip.coerceIn(0, MAX_SKIP) + 1
    var last: LocalDate? = null
    for (raw in rawOccurrences(rule, skipMod, firstDate).take(MAX_PREVIEW_STEPS)) {
        val date = applyWeekend(raw, weekend) ?: continue
        if (date.isBefore(firstDate) || (last != null && !date.isAfter(last))) continue
        last = date
        yield(date)
    }
}

/**
 * The next [limit] occurrences after [today] of a schedule being edited, respecting the end date and (for a new
 * recurrence, where nothing was created yet) the number of repetitions. An approximation: the server computes the
 * real dates after saving.
 */
internal fun previewOccurrences(
    rule: RepetitionRule,
    skip: Int,
    weekend: WeekendHandling,
    firstDate: LocalDate,
    today: LocalDate,
    repeatUntil: LocalDate? = null,
    maxRepetitions: Int? = null,
    limit: Int = 3,
): List<LocalDate> {
    var dates = scheduleDates(rule, skip, weekend, firstDate)
    if (repeatUntil != null) dates = dates.takeWhile { !it.isAfter(repeatUntil) }
    if (maxRepetitions != null) dates = dates.take(maxRepetitions.coerceAtLeast(0))
    return dates.filter { it.isAfter(today) }.take(limit).toList()
}

/** Date of the last of [count] occurrences from the first date, or null when the schedule never fires. */
internal fun lastOccurrence(
    rule: RepetitionRule,
    skip: Int,
    weekend: WeekendHandling,
    firstDate: LocalDate,
    count: Int,
): LocalDate? = scheduleDates(rule, skip, weekend, firstDate).take(count.coerceAtLeast(0)).lastOrNull()

// ---- Server field errors ----

/** Fields of the recurrence editor that can show an error. */
enum class RecurrenceField {
    TITLE, AMOUNT, TX_DESCRIPTION, SOURCE, DESTINATION, CATEGORY, BUDGET, TAGS,
    FIRST_DATE, REPETITION, MOMENT, SKIP, WEEKEND, END_DATE, END_COUNT, NOTES,
}

/** Maps a 422 field key of /api/v1/recurrences (e.g. "transactions.0.source_id") to an editor field. */
internal fun recurrenceFieldFor(key: String): RecurrenceField? {
    val k = key.trim()
    return when {
        k == "title" -> RecurrenceField.TITLE
        k == "first_date" -> RecurrenceField.FIRST_DATE
        k == "repeat_until" -> RecurrenceField.END_DATE
        k == "nr_of_repetitions" -> RecurrenceField.END_COUNT
        k == "notes" -> RecurrenceField.NOTES
        k == "repetitions" -> RecurrenceField.REPETITION
        k.startsWith("repetitions.") -> when (k.substringAfterLast('.')) {
            "moment" -> RecurrenceField.MOMENT
            "skip" -> RecurrenceField.SKIP
            "weekend" -> RecurrenceField.WEEKEND
            else -> RecurrenceField.REPETITION
        }
        k.startsWith("transactions.") -> {
            val field = k.removePrefix("transactions.").substringAfter('.', "")
            when {
                field == "amount" || field.startsWith("foreign") || field.startsWith("currency") -> RecurrenceField.AMOUNT
                field == "description" -> RecurrenceField.TX_DESCRIPTION
                field.startsWith("source") -> RecurrenceField.SOURCE
                field.startsWith("destination") -> RecurrenceField.DESTINATION
                field.startsWith("category") -> RecurrenceField.CATEGORY
                field.startsWith("budget") -> RecurrenceField.BUDGET
                field.startsWith("tags") -> RecurrenceField.TAGS
                else -> null
            }
        }
        else -> null
    }
}
