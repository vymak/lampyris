package cz.vymak.lampyris.ui.recurrences

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.domain.recurrence.RepetitionRule
import cz.vymak.lampyris.ui.format.NBSP
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatOrdinal
import cz.vymak.lampyris.ui.format.weekdayNameShort
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay

/*
 * Czech texts of recurrence schedules: "Každý měsíc 15.", "Každý týden v pondělí", "Každý 2. čtvrtek v měsíci",
 * "Každý rok 3. 5.", "Každé 2 měsíce 15.".
 */

/** "v pondělí", "ve středu", ... */
@StringRes
private fun weekdayInRes(day: DayOfWeek): Int = when (day) {
    DayOfWeek.MONDAY -> R.string.recur_weekday_in_1
    DayOfWeek.TUESDAY -> R.string.recur_weekday_in_2
    DayOfWeek.WEDNESDAY -> R.string.recur_weekday_in_3
    DayOfWeek.THURSDAY -> R.string.recur_weekday_in_4
    DayOfWeek.FRIDAY -> R.string.recur_weekday_in_5
    DayOfWeek.SATURDAY -> R.string.recur_weekday_in_6
    DayOfWeek.SUNDAY -> R.string.recur_weekday_in_7
}

/** "Každé %d. pondělí v měsíci", "Každou %d. středu v měsíci", ... (the grammatical gender differs per day). */
@StringRes
private fun nthWeekdayRes(day: DayOfWeek): Int = when (day) {
    DayOfWeek.MONDAY -> R.string.recur_sched_ndom_1
    DayOfWeek.TUESDAY -> R.string.recur_sched_ndom_2
    DayOfWeek.WEDNESDAY -> R.string.recur_sched_ndom_3
    DayOfWeek.THURSDAY -> R.string.recur_sched_ndom_4
    DayOfWeek.FRIDAY -> R.string.recur_sched_ndom_5
    DayOfWeek.SATURDAY -> R.string.recur_sched_ndom_6
    DayOfWeek.SUNDAY -> R.string.recur_sched_ndom_7
}

/** "3. 5." / "May 3" (day and month with a no-break space, [formatDateShort] of any year that has the day). */
internal fun formatMonthDay(monthDay: MonthDay): String = formatDateShort(monthDay.atYear(LEAP_YEAR))

/** A leap year, so 29 February is a valid [MonthDay] too. */
private const val LEAP_YEAR = 2024

/** Short capitalised weekday for chips: "Po", "Út", ... */
internal fun weekdayChipLabel(day: DayOfWeek): String = weekdayNameShort(day).replaceFirstChar { it.uppercaseChar() }

/**
 * Human schedule of [rule] with [skip]: "Každý měsíc 15.", "Každé 2 měsíce 15.", "Každý týden v pondělí", "Každý 2.
 * čtvrtek v měsíci", "Každý rok 3. 5.". Without a parsable rule the server's own [fallback] text is shown.
 */
@Composable
internal fun repetitionText(rule: RepetitionRule?, skip: Int, fallback: String? = null): String {
    val n = skip.coerceAtLeast(0) + 1
    return when (rule) {
        null -> fallback?.takeIf { it.isNotBlank() } ?: stringResource(R.string.common_unknown)
        RepetitionRule.Daily -> if (n == 1) {
            stringResource(R.string.recur_sched_daily)
        } else {
            pluralStringResource(R.plurals.recur_sched_every_days, n, n)
        }
        is RepetitionRule.Weekly -> {
            val day = stringResource(weekdayInRes(rule.dayOfWeek))
            if (n == 1) {
                stringResource(R.string.recur_sched_weekly, day)
            } else {
                pluralStringResource(R.plurals.recur_sched_every_weeks, n, n, day)
            }
        }
        is RepetitionRule.Monthly -> if (n == 1) {
            stringResource(R.string.recur_sched_monthly, rule.dayOfMonth)
        } else {
            pluralStringResource(R.plurals.recur_sched_every_months, n, n, rule.dayOfMonth)
        }
        is RepetitionRule.NthWeekday -> {
            val base = stringResource(nthWeekdayRes(rule.dayOfWeek), formatOrdinal(rule.week))
            if (n == 1) base else pluralStringResource(R.plurals.recur_sched_ndom_every_months, n, base, n)
        }
        is RepetitionRule.Yearly -> {
            val date = formatMonthDay(rule.monthDay)
            if (n == 1) {
                stringResource(R.string.recur_sched_yearly, date)
            } else {
                pluralStringResource(R.plurals.recur_sched_every_years, n, n, date)
            }
        }
    }
}

/** Schedule text of a stored repetition (the server's description when the moment cannot be parsed). */
@Composable
internal fun repetitionText(repetition: RecurrenceRepetition): String =
    repetitionText(repetition.rule(), repetition.skip, repetition.description)

@StringRes
internal fun weekendLabelRes(weekend: WeekendHandling): Int = when (weekend) {
    WeekendHandling.KEEP -> R.string.recur_weekend_keep
    WeekendHandling.SKIP -> R.string.recur_weekend_skip
    WeekendHandling.PREVIOUS_FRIDAY -> R.string.recur_weekend_friday
    WeekendHandling.NEXT_MONDAY -> R.string.recur_weekend_monday
}

@StringRes
internal fun repetitionTypeLabelRes(type: RepetitionType): Int = when (type) {
    RepetitionType.DAILY -> R.string.common_freq_daily
    RepetitionType.WEEKLY -> R.string.common_freq_weekly
    RepetitionType.MONTHLY -> R.string.common_freq_monthly
    RepetitionType.NDOM -> R.string.recur_rep_ndom
    RepetitionType.YEARLY -> R.string.common_freq_yearly
}

/** "Každý měsíc", "Každý 2. měsíc", ... for the interval (skip) selector. */
@Composable
internal fun intervalLabel(type: RepetitionType, skip: Int): String {
    val n = skip.coerceAtLeast(0) + 1
    return when (type) {
        RepetitionType.DAILY -> if (n == 1) {
            stringResource(R.string.recur_interval_day_1)
        } else {
            stringResource(R.string.recur_interval_day_n, n)
        }
        RepetitionType.WEEKLY -> if (n == 1) {
            stringResource(R.string.recur_interval_week_1)
        } else {
            stringResource(R.string.recur_interval_week_n, n)
        }
        RepetitionType.MONTHLY, RepetitionType.NDOM -> if (n == 1) {
            stringResource(R.string.recur_interval_month_1)
        } else {
            stringResource(R.string.recur_interval_month_n, n)
        }
        RepetitionType.YEARLY -> if (n == 1) {
            stringResource(R.string.recur_interval_year_1)
        } else {
            stringResource(R.string.recur_interval_year_n, n)
        }
    }
}

/** "Navždy", "Do 31. 12. 2027" or "12 opakování". */
@Composable
internal fun endConditionText(repeatUntil: LocalDate?, nrOfRepetitions: Int?): String = when {
    repeatUntil != null -> stringResource(R.string.recur_end_until_value, formatDate(repeatUntil))
    nrOfRepetitions != null && nrOfRepetitions > 0 ->
        pluralStringResource(R.plurals.recur_end_count_value, nrOfRepetitions, nrOfRepetitions)
    else -> stringResource(R.string.recur_end_forever)
}

/** Account name for display; Firefly III's cash account "(cash)" becomes "Hotovost". */
@Composable
internal fun accountDisplayName(name: String?): String = when {
    name.isNullOrBlank() -> stringResource(R.string.common_unknown)
    name.trim() == CASH_ACCOUNT_NAME -> stringResource(R.string.common_account_type_cash)
    else -> name
}

/** Name of Firefly III's built-in cash account. */
internal const val CASH_ACCOUNT_NAME = "(cash)"
