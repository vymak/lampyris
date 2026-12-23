package cz.vymak.lampyris.domain.recurrence

import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/*
 * When a recurring transaction is due. The only schedule in the app: the preview in the editor, the outlook and the
 * choice of "Create now" show the dates of [scheduleDates], and the ledger of the offline mode and of the demo makes its
 * transactions on them, so nobody sees one date and gets the payment on another.
 *
 * It mirrors Firefly III's CalculateRangeOccurrences and FiltersWeekends (v6.7.15) with their peculiarities, because with
 * a server these make the transactions. Only the server's end after ten yearly occurrences is left out. Carbon
 * adds months and years with overflow, so there a schedule on every 5th from 31 August begins in October and one on 29
 * February stays on 1 March for good. The app's own ledger has nobody to agree with and goes by the calendar.
 */

/** The server accepts skip 0..31. */
internal const val MAX_SKIP = 31

/** Upper bound of the generated raw dates, for a schedule that never fires (daily since 1970 is about 20 000). */
private const val MAX_STEPS = 25_000

/** Repetition type with its parsed moment (see [RepetitionType] for the API formats). */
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

/** Carbon's addMonth() with overflow: 31 January + 1 month = 3 March (2027). */
private fun LocalDate.carbonPlusMonth(): LocalDate = withDayOfMonth(1).plusMonths(1).plusDays(dayOfMonth - 1L)

/** Carbon's year setter / addYear() with overflow: 29 February in a common year becomes 1 March. */
private fun carbonDate(year: Int, month: Int, day: Int): LocalDate = LocalDate.of(year, month, 1).plusDays(day - 1L)

private fun nthWeekdayOf(month: YearMonth, week: Int, dayOfWeek: DayOfWeek): LocalDate =
    month.atDay(1).with(TemporalAdjusters.nextOrSame(dayOfWeek)).plusWeeks(week - 1L)

/** Raw dates of the rule from [start], every [skipMod]-th period counted from the first, before weekend handling. */
private fun rawOccurrences(
    rule: RepetitionRule,
    skipMod: Int,
    start: LocalDate,
    byCalendar: Boolean,
): Sequence<LocalDate> = when (rule) {
    RepetitionRule.Daily -> generateSequence(start) { it.plusDays(skipMod.toLong()) }
    is RepetitionRule.Weekly -> {
        var first = start
        if (first.dayOfWeek.value > rule.dayOfWeek.value) first = first.plusWeeks(1)
        first = first.plusDays((rule.dayOfWeek.value - first.dayOfWeek.value).toLong())
        generateSequence(first) { it.plusWeeks(skipMod.toLong()) }
    }
    is RepetitionRule.Monthly -> sequence {
        var cursor = when {
            start.dayOfMonth <= rule.dayOfMonth -> start
            byCalendar -> start.withDayOfMonth(1).plusMonths(1)
            else -> start.carbonPlusMonth()
        }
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
        // The server goes on from the date before, so 29 February stays 1 March after the first common year.
        fun yearAfter(date: LocalDate) =
            if (byCalendar) carbonDate(date.year + 1, month, day) else carbonDate(date.year + 1, date.monthValue, date.dayOfMonth)
        var date = carbonDate(start.year, month, day)
        if (start.isAfter(date)) date = yearAfter(date)
        var attempts = 0
        while (true) {
            if (attempts % skipMod == 0) yield(date)
            attempts++
            date = yearAfter(date)
        }
    }
}

/** Weekend handling of one date; null when the occurrence is skipped. */
private fun applyWeekend(date: LocalDate, weekend: WeekendHandling): LocalDate? {
    val dow = date.dayOfWeek.value
    if (dow < 6) return date
    return when (weekend) {
        WeekendHandling.KEEP -> date
        WeekendHandling.SKIP -> null
        WeekendHandling.PREVIOUS_FRIDAY -> date.plusDays((5 - dow).toLong())
        WeekendHandling.NEXT_MONDAY -> date.plusDays((8 - dow).toLong())
    }
}

/**
 * Every occurrence of the schedule from [firstDate] on, after weekend handling, ascending and distinct. [byCalendar]: as
 * the app's own ledger makes them, else as a server does (see [cz.vymak.lampyris.domain.model.Recurrence.byCalendar]).
 */
internal fun scheduleDates(
    rule: RepetitionRule,
    skip: Int,
    weekend: WeekendHandling,
    firstDate: LocalDate,
    byCalendar: Boolean,
): Sequence<LocalDate> = sequence {
    val skipMod = skip.coerceIn(0, MAX_SKIP) + 1
    var last: LocalDate? = null
    for (raw in rawOccurrences(rule, skipMod, firstDate, byCalendar).take(MAX_STEPS)) {
        val date = applyWeekend(raw, weekend) ?: continue
        if (date.isBefore(firstDate) || (last != null && !date.isAfter(last))) continue
        last = date
        yield(date)
    }
}
