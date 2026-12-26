package cz.vymak.lampyris.ui.common

import cz.vymak.lampyris.ui.format.formatMonthYear
import cz.vymak.lampyris.ui.format.formatPeriod
import java.io.Serializable
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * An inclusive range of days used to filter lists, summaries and charts. Pure Kotlin; can be kept in a saved state.
 *
 * @throws IllegalArgumentException when [end] is before [start].
 */
data class Period(val start: LocalDate, val end: LocalDate) : Serializable {

    init {
        require(!end.isBefore(start)) { "Period end $end is before start $start" }
    }

    /** Exactly one calendar month (1st to the last day). */
    val isWholeMonth: Boolean
        get() = start.dayOfMonth == 1 && end == YearMonth.from(start).atEndOfMonth()

    /** Starts on the 1st of a month and ends on the last day of a (possibly later) month. */
    val isMonthAligned: Boolean
        get() = start.dayOfMonth == 1 && end == YearMonth.from(end).atEndOfMonth()

    /** Exactly one calendar year. */
    val isWholeYear: Boolean
        get() = start.dayOfYear == 1 && end == LocalDate.of(start.year, 12, 31)

    /** The month when [isWholeMonth], else null. */
    val yearMonth: YearMonth?
        get() = if (isWholeMonth) YearMonth.from(start) else null

    /** Number of days, both ends included. */
    val lengthInDays: Long
        get() = ChronoUnit.DAYS.between(start, end) + 1

    /** Number of calendar months touched by the period (1 for a single month). */
    val monthCount: Int
        get() = (ChronoUnit.MONTHS.between(YearMonth.from(start), YearMonth.from(end)) + 1).toInt()

    /** Czech label: "prosinec 2026" for a month, "2026" for a year, otherwise a range like "1.–15. 12. 2026". */
    val label: String
        get() = when {
            isWholeMonth -> formatMonthYear(YearMonth.from(start))
            isWholeYear -> start.year.toString()
            else -> formatPeriod(start, end)
        }

    operator fun contains(date: LocalDate): Boolean = !date.isBefore(start) && !date.isAfter(end)

    /**
     * The neighbouring period [steps] periods away (negative = back): month-aligned periods move by their number of
     * months (a month by a month, a year by 12 months), other ranges by their length in days.
     */
    fun shift(steps: Int): Period =
        if (isMonthAligned) {
            shiftMonths(steps * monthCount)
        } else {
            val days = steps * lengthInDays
            Period(start.plusDays(days), end.plusDays(days))
        }

    companion object {
        private const val serialVersionUID = 1L

        /** The calendar month containing [today]. */
        fun thisMonth(today: LocalDate = LocalDate.now()): Period = month(YearMonth.from(today))

        /** The calendar month before the one containing [today]. */
        fun lastMonth(today: LocalDate = LocalDate.now()): Period = month(YearMonth.from(today).minusMonths(1))

        /** The last 30 days including [today]. */
        fun last30Days(today: LocalDate = LocalDate.now()): Period = Period(today.minusDays(29), today)

        /** The last 12 whole months including the current one (for monthly charts). */
        fun last12Months(today: LocalDate = LocalDate.now()): Period {
            val current = YearMonth.from(today)
            return Period(current.minusMonths(11).atDay(1), current.atEndOfMonth())
        }

        /** The calendar year containing [today]. */
        fun thisYear(today: LocalDate = LocalDate.now()): Period = year(today.year)

        /** One calendar month. */
        fun month(month: YearMonth): Period = Period(month.atDay(1), month.atEndOfMonth())

        /** One calendar year. */
        fun year(year: Int): Period = Period(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
    }
}

/**
 * Moves the period by [n] months. Month-aligned periods stay aligned (the end snaps to the last day of its month,
 * so February to March gives 1.–31. 3.); other ranges move both ends by [n] months.
 */
fun Period.shiftMonths(n: Int): Period =
    if (isMonthAligned) {
        Period(start.plusMonths(n.toLong()), YearMonth.from(end).plusMonths(n.toLong()).atEndOfMonth())
    } else {
        Period(start.plusMonths(n.toLong()), end.plusMonths(n.toLong()))
    }
