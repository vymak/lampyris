package cz.vymak.lampyris.ui.format

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/*
 * Czech date formatting with hard-coded month and weekday names (nominative and genitive), so the output does not
 * depend on the JVM's locale data. Parts of a date are separated by a no-break space ([NBSP]): "10. 12. 2026".
 *
 * Pure Kotlin, no Android or Compose dependencies.
 */

private val MONTHS_NOMINATIVE = arrayOf(
    "leden", "únor", "březen", "duben", "květen", "červen",
    "červenec", "srpen", "září", "říjen", "listopad", "prosinec",
)

private val MONTHS_GENITIVE = arrayOf(
    "ledna", "února", "března", "dubna", "května", "června",
    "července", "srpna", "září", "října", "listopadu", "prosince",
)

private val MONTHS_SHORT = arrayOf(
    "led", "úno", "bře", "dub", "kvě", "čvn", "čvc", "srp", "zář", "říj", "lis", "pro",
)

private val WEEKDAYS = arrayOf("pondělí", "úterý", "středa", "čtvrtek", "pátek", "sobota", "neděle")

private val WEEKDAYS_SHORT = arrayOf("po", "út", "st", "čt", "pá", "so", "ne")

/** Nominative month name: "prosinec". */
fun monthName(month: Month): String = MONTHS_NOMINATIVE[month.value - 1]

/** Genitive month name, used after a day number: "prosince" (as in "9. prosince"). */
fun monthNameGenitive(month: Month): String = MONTHS_GENITIVE[month.value - 1]

/** Three-letter month abbreviation for chart axes: "led", "úno", ..., "pro". */
fun monthNameShort(month: Month): String = MONTHS_SHORT[month.value - 1]

/** Weekday name: "středa". */
fun weekdayName(day: DayOfWeek): String = WEEKDAYS[day.value - 1]

/** Two-letter weekday abbreviation: "st". */
fun weekdayNameShort(day: DayOfWeek): String = WEEKDAYS_SHORT[day.value - 1]

/** "10. 12. 2026". */
fun formatDate(date: LocalDate): String =
    "${date.dayOfMonth}.$NBSP${date.monthValue}.$NBSP${date.year}"

/** Without the year: "10. 12.". */
fun formatDateShort(date: LocalDate): String = "${date.dayOfMonth}.$NBSP${date.monthValue}."

/** With the month name: "9. prosince 2026". */
fun formatDateLong(date: LocalDate): String =
    "${date.dayOfMonth}.$NBSP${monthNameGenitive(date.month)} ${date.year}"

/**
 * Header of a day in a transaction list: "Dnes", "Včera", "Zítra", otherwise "Středa 9. prosince", with the year
 * appended when it differs from [today]'s year ("Pondělí 15. prosince 2025").
 */
fun formatDayHeader(date: LocalDate, today: LocalDate = LocalDate.now()): String =
    when (ChronoUnit.DAYS.between(today, date)) {
        0L -> "Dnes"
        -1L -> "Včera"
        1L -> "Zítra"
        else -> {
            val base = "${weekdayName(date.dayOfWeek)} ${date.dayOfMonth}.$NBSP${monthNameGenitive(date.month)}"
            val text = if (date.year != today.year) "$base ${date.year}" else base
            text.replaceFirstChar { it.uppercaseChar() }
        }
    }

/** "prosinec 2026"; with [capitalize] "Prosinec 2026". */
fun formatMonthYear(month: YearMonth, capitalize: Boolean = false): String {
    val text = "${monthName(month.month)} ${month.year}"
    return if (capitalize) text.replaceFirstChar { it.uppercaseChar() } else text
}

/** Month for chart axes: "pro", or "pro 2026" with [withYear]. */
fun formatMonthShort(month: YearMonth, withYear: Boolean = false): String =
    if (withYear) "${monthNameShort(month.month)} ${month.year}" else monthNameShort(month.month)

/**
 * Czech plural form for a whole [count]: [one] for 1, [few] for 2–4, [other] for everything else (0, 5+, negatives
 * use their absolute value).
 */
fun czechPlural(count: Long, one: String, few: String, other: String): String =
    when (kotlin.math.abs(count)) {
        1L -> one
        in 2L..4L -> few
        else -> other
    }

/** [czechPlural] for an Int count (Kotlin does not widen Int arguments to Long). */
fun czechPlural(count: Int, one: String, few: String, other: String): String =
    czechPlural(count.toLong(), one, few, other)

/**
 * Distance of [target] from [today] in days: "dnes", "zítra", "včera", "za 3 dny", "za 5 dní", "před 2 dny",
 * "před 5 dny".
 */
fun formatRelativeDays(target: LocalDate, today: LocalDate = LocalDate.now()): String {
    val days = ChronoUnit.DAYS.between(today, target)
    return when {
        days == 0L -> "dnes"
        days == 1L -> "zítra"
        days == -1L -> "včera"
        days > 0 -> "za $days ${czechPlural(days, "den", "dny", "dní")}"
        else -> "před ${-days} dny"
    }
}

/**
 * An inclusive date range, compactly: same day "10. 12. 2026"; same month "1.–31. 12. 2026"; same year
 * "1. 11. – 15. 12. 2026"; otherwise "15. 12. 2025 – 15. 1. 2026".
 */
fun formatPeriod(start: LocalDate, end: LocalDate): String = when {
    start == end -> formatDate(start)
    start.year == end.year && start.month == end.month -> "${start.dayOfMonth}.–${formatDate(end)}"
    start.year == end.year -> "${formatDateShort(start)}$NBSP– ${formatDate(end)}"
    else -> "${formatDate(start)}$NBSP– ${formatDate(end)}"
}

/** "14:05". */
fun formatTime(time: LocalTime): String =
    "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"

/**
 * Time of [dateTime] in its own offset ("14:05"), or null when it is exactly midnight (Firefly III stores dates
 * without a time as 00:00).
 */
fun formatTime(dateTime: OffsetDateTime): String? {
    val time = dateTime.toLocalTime()
    return if (time == LocalTime.MIDNIGHT) null else formatTime(time)
}

/** "10. 12. 2026 14:05", or just the date when the time is midnight. */
fun formatDateTime(dateTime: OffsetDateTime): String {
    val date = formatDate(dateTime.toLocalDate())
    return formatTime(dateTime)?.let { "$date $it" } ?: date
}
