package cz.vymak.lampyris.ui.format

import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/*
 * Date formatting in the style of the UI language (AppTexts.language), with hard-coded month and weekday names, so the
 * output does not depend on the JVM's locale data. Parts of a date are separated by a no-break space ([NBSP]).
 *
 * Czech: "10. 12. 2026", "9. prosince 2026", "Středa 9. prosince", "Dnes".
 * English (US order): "Dec 10, 2026", "December 9, 2026", "Wednesday, December 9", "Today".
 * The time is 24-hour in both ("14:05").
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

private val MONTHS_EN = arrayOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

private val MONTHS_SHORT_EN = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

private val WEEKDAYS_EN = arrayOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

private val WEEKDAYS_SHORT_EN = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

private val english: Boolean get() = AppTexts.language == UiLanguage.EN

/** Nominative month name: "prosinec" / "December". */
fun monthName(month: Month): String = (if (english) MONTHS_EN else MONTHS_NOMINATIVE)[month.value - 1]

/** Month name used after a day number: Czech genitive "prosince" (as in "9. prosince"), English "December". */
fun monthNameGenitive(month: Month): String = (if (english) MONTHS_EN else MONTHS_GENITIVE)[month.value - 1]

/** Three-letter month abbreviation for chart axes: "led", ..., "pro" / "Jan", ..., "Dec". */
fun monthNameShort(month: Month): String = (if (english) MONTHS_SHORT_EN else MONTHS_SHORT)[month.value - 1]

/** Weekday name: "středa" / "Wednesday". */
fun weekdayName(day: DayOfWeek): String = (if (english) WEEKDAYS_EN else WEEKDAYS)[day.value - 1]

/** Short weekday: "st" / "Wed". */
fun weekdayNameShort(day: DayOfWeek): String = (if (english) WEEKDAYS_SHORT_EN else WEEKDAYS_SHORT)[day.value - 1]

/** "10. 12. 2026" / "Dec 10, 2026". */
fun formatDate(date: LocalDate): String =
    if (english) {
        "${formatDateShort(date)}, ${date.year}"
    } else {
        "${date.dayOfMonth}.$NBSP${date.monthValue}.$NBSP${date.year}"
    }

/** Without the year: "10. 12." / "Dec 10". */
fun formatDateShort(date: LocalDate): String =
    if (english) {
        "${monthNameShort(date.month)}$NBSP${date.dayOfMonth}"
    } else {
        "${date.dayOfMonth}.$NBSP${date.monthValue}."
    }

/** With the month name: "9. prosince 2026" / "December 9, 2026". */
fun formatDateLong(date: LocalDate): String =
    if (english) {
        "${monthName(date.month)}$NBSP${date.dayOfMonth}, ${date.year}"
    } else {
        "${date.dayOfMonth}.$NBSP${monthNameGenitive(date.month)} ${date.year}"
    }

/** [formatDateLong] with the weekday: "Středa 9. prosince 2026" / "Wednesday, December 9, 2026". */
fun formatDateLongWithWeekday(date: LocalDate): String {
    val weekday = weekdayName(date.dayOfWeek).replaceFirstChar { it.uppercaseChar() }
    return if (english) "$weekday, ${formatDateLong(date)}" else "$weekday ${formatDateLong(date)}"
}

/**
 * Header of a day in a transaction list: "Dnes", "Včera", "Zítra", otherwise "Středa 9. prosince", with the year
 * appended when it differs from [today]'s year ("Pondělí 15. prosince 2025"). English: "Today", "Yesterday",
 * "Tomorrow", "Wednesday, December 9", "Monday, December 15, 2025".
 */
fun formatDayHeader(date: LocalDate, today: LocalDate = LocalDate.now()): String =
    when (ChronoUnit.DAYS.between(today, date)) {
        0L -> AppTexts.pick("Dnes", "Today")
        -1L -> AppTexts.pick("Včera", "Yesterday")
        1L -> AppTexts.pick("Zítra", "Tomorrow")
        else -> if (english) {
            val base = "${weekdayName(date.dayOfWeek)}, ${monthName(date.month)}$NBSP${date.dayOfMonth}"
            if (date.year != today.year) "$base, ${date.year}" else base
        } else {
            val base = "${weekdayName(date.dayOfWeek)} ${date.dayOfMonth}.$NBSP${monthNameGenitive(date.month)}"
            val text = if (date.year != today.year) "$base ${date.year}" else base
            text.replaceFirstChar { it.uppercaseChar() }
        }
    }

/** "prosinec 2026"; with [capitalize] "Prosinec 2026". English is always capitalized: "December 2026". */
fun formatMonthYear(month: YearMonth, capitalize: Boolean = false): String {
    val text = "${monthName(month.month)} ${month.year}"
    return if (capitalize) text.replaceFirstChar { it.uppercaseChar() } else text
}

/** Month for chart axes: "pro" / "Dec", or "pro 2026" / "Dec 2026" with [withYear]. */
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
 * "před 5 dny"; English "today", "tomorrow", "yesterday", "in 3 days", "2 days ago".
 */
fun formatRelativeDays(target: LocalDate, today: LocalDate = LocalDate.now()): String {
    val days = ChronoUnit.DAYS.between(today, target)
    return if (english) {
        when {
            days == 0L -> "today"
            days == 1L -> "tomorrow"
            days == -1L -> "yesterday"
            days > 0 -> "in $days days"
            else -> "${-days} days ago"
        }
    } else {
        when {
            days == 0L -> "dnes"
            days == 1L -> "zítra"
            days == -1L -> "včera"
            days > 0 -> "za $days ${czechPlural(days, "den", "dny", "dní")}"
            else -> "před ${-days} dny"
        }
    }
}

/**
 * An inclusive date range, compactly: same day "10. 12. 2026"; same month "1.–31. 12. 2026"; same year
 * "1. 11. – 15. 12. 2026"; otherwise "15. 12. 2025 – 15. 1. 2026". English: "Dec 10, 2026", "Dec 1–31, 2026",
 * "Nov 1 – Dec 15, 2026", "Dec 15, 2025 – Jan 15, 2026".
 */
fun formatPeriod(start: LocalDate, end: LocalDate): String = when {
    start == end -> formatDate(start)
    english && start.year == end.year && start.month == end.month ->
        "${formatDateShort(start)}–${end.dayOfMonth}, ${end.year}"
    english && start.year == end.year -> "${formatDateShort(start)}$NBSP– ${formatDate(end)}"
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
