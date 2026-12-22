package cz.vymak.lampyris.data.demo

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * The value of a date condition (date_on, date_before, ...) as Firefly III reads it (ParseDateString of v6.7.15): a day,
 * or a pattern like `xxxx-12-24` whose given parts are compared one by one.
 */
internal sealed interface RuleDate {

    enum class Comparison { ON, BEFORE, AFTER }

    /** Whether [day] fits; BEFORE and AFTER include the day itself. */
    fun matches(comparison: Comparison, day: LocalDate): Boolean

    data class Exact(val date: LocalDate) : RuleDate {
        override fun matches(comparison: Comparison, day: LocalDate) = fits(comparison, day.compareTo(date))
    }

    /** At least one part is given, and every given one must fit: "before xxxx-06-15" is no day after a 15th. */
    data class Partial(val year: Int?, val month: Int?, val day: Int?) : RuleDate {
        override fun matches(comparison: Comparison, day: LocalDate): Boolean =
            (year == null || fits(comparison, day.year.compareTo(year))) &&
                (month == null || fits(comparison, day.monthValue.compareTo(month))) &&
                (this.day == null || fits(comparison, day.dayOfMonth.compareTo(this.day)))
    }

    companion object {
        private val ISO = Regex("""\d{4}-\d{2}-\d{2}""")
        private val PARTIAL = Regex("""(\d{4}|xxxx)-(0[1-9]|1[0-2]|xx)-(0[1-9]|[12]\d|3[01]|xx)""")
        private val YEAR = Regex("""\d{4}""")
        private val STEP = Regex("""([+-]\d{1,6})([dwmqy])""")
        private val SPACES = Regex("""\s+""")

        /** Reads [value], relative to [today]; null when it is none of the known forms. */
        fun parse(value: String, today: LocalDate): RuleDate? {
            val text = value.trim().lowercase()
            return try {
                (keyword(text, today) ?: day(text) ?: relative(text, today))?.let(::Exact) ?: partial(text)
            } catch (_: DateTimeException) { // 30 February, or a million years ahead
                null
            }
        }

        private fun keyword(text: String, today: LocalDate): LocalDate? {
            val month = today.withDayOfMonth(1)
            val quarter = month.withMonth((today.monthValue - 1) / 3 * 3 + 1)
            return when (text) {
                "today" -> today
                "yesterday" -> today.minusDays(1)
                "tomorrow" -> today.plusDays(1)
                "start of this week" -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                "end of this week" -> today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
                "start of this month" -> month
                "end of this month" -> month.plusMonths(1).minusDays(1)
                "start of this quarter" -> quarter
                "end of this quarter" -> quarter.plusMonths(3).minusDays(1)
                "start of this year" -> LocalDate.of(today.year, 1, 1)
                "end of this year" -> LocalDate.of(today.year, 12, 31)
                else -> null
            }
        }

        /** A day, or a year alone, which means its first day. */
        private fun day(text: String): LocalDate? = when {
            ISO.matches(text) -> LocalDate.parse(text)
            YEAR.matches(text) -> text.toInt().takeIf { it in 1001..3000 }?.let { LocalDate.of(it, 1, 1) }
            else -> null
        }

        /** "-1m +3d": every step in turn. */
        private fun relative(text: String, today: LocalDate): LocalDate? {
            if (!text.startsWith('+') && !text.startsWith('-')) return null
            return text.split(SPACES).fold(today) { date, part ->
                val (number, unit) = STEP.matchEntire(part)?.destructured ?: return null
                val count = number.toLong()
                when (unit) {
                    "d" -> date.plusDays(count)
                    "w" -> date.plusWeeks(count)
                    "m" -> date.plusMonthsOver(count)
                    "q" -> date.plusMonthsOver(3 * count)
                    else -> date.plusMonthsOver(12 * count)
                }
            }
        }

        /** Like the server's Carbon: a day the month does not have goes over into the next one (31 March - 1 month = 3 March). */
        private fun LocalDate.plusMonthsOver(months: Long): LocalDate =
            withDayOfMonth(1).plusMonths(months).plusDays(dayOfMonth - 1L)

        private fun partial(text: String): RuleDate? {
            val (year, month, day) = PARTIAL.matchEntire(text)?.destructured ?: return null
            return Partial(year.toIntOrNull(), month.toIntOrNull(), day.toIntOrNull())
                .takeIf { it.year != null || it.month != null || it.day != null }
        }

        /** [order]: of the day in question to the wanted one. */
        private fun fits(comparison: Comparison, order: Int): Boolean = when (comparison) {
            Comparison.ON -> order == 0
            Comparison.BEFORE -> order <= 0
            Comparison.AFTER -> order >= 0
        }
    }
}
