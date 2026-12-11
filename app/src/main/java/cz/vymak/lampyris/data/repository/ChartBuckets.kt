package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.domain.model.ChartPeriod
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** An inclusive date range [start]..[end]. */
internal data class DateBucket(val start: LocalDate, val end: LocalDate)

/**
 * Splits a date range into calendar-aligned buckets (days, ISO weeks starting on Monday, months, quarters,
 * half-years, years), clipped to the range. Used for income/expense charts built from insight totals, because
 * chart/balance/balance includes transfers and its 3M/6M buckets are broken in Firefly III 6.7.15.
 */
internal object ChartBuckets {

    const val MAX_BUCKETS: Int = 24

    /**
     * Buckets for [start]..[end] (swapped when reversed). When [period] would give more than [maxBuckets] buckets
     * it is coarsened (DAY -> WEEK -> MONTH -> QUARTER -> HALF_YEAR -> YEAR); if even years are too many, only
     * the latest [maxBuckets] years are kept.
     */
    fun plan(start: LocalDate, end: LocalDate, period: ChartPeriod, maxBuckets: Int = MAX_BUCKETS): List<DateBucket> {
        val from = if (end.isBefore(start)) end else start
        val to = if (end.isBefore(start)) start else end
        var current = period
        while (true) {
            val candidate = buckets(from, to, current, limit = maxBuckets + 1)
            if (candidate.size <= maxBuckets) return candidate
            current = coarser(current) ?: break
        }
        return buckets(from, to, current, limit = Int.MAX_VALUE).takeLast(maxBuckets)
    }

    /** All buckets of [period] in [from]..[to] (stops after [limit] buckets). */
    fun buckets(from: LocalDate, to: LocalDate, period: ChartPeriod, limit: Int = Int.MAX_VALUE): List<DateBucket> {
        val result = ArrayList<DateBucket>()
        var cursor = alignedStart(from, period)
        while (!cursor.isAfter(to) && result.size < limit) {
            val next = nextStart(cursor, period)
            val bucketStart = if (cursor.isBefore(from)) from else cursor
            val lastDay = next.minusDays(1)
            val bucketEnd = if (lastDay.isAfter(to)) to else lastDay
            result += DateBucket(bucketStart, bucketEnd)
            cursor = next
        }
        return result
    }

    /** First day of the calendar bucket that contains [date]. */
    fun alignedStart(date: LocalDate, period: ChartPeriod): LocalDate = when (period) {
        ChartPeriod.DAY -> date
        ChartPeriod.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        ChartPeriod.MONTH -> date.withDayOfMonth(1)
        ChartPeriod.QUARTER -> LocalDate.of(date.year, (date.monthValue - 1) / 3 * 3 + 1, 1)
        ChartPeriod.HALF_YEAR -> LocalDate.of(date.year, if (date.monthValue <= 6) 1 else 7, 1)
        ChartPeriod.YEAR -> LocalDate.of(date.year, 1, 1)
    }

    private fun nextStart(alignedStart: LocalDate, period: ChartPeriod): LocalDate = when (period) {
        ChartPeriod.DAY -> alignedStart.plusDays(1)
        ChartPeriod.WEEK -> alignedStart.plusWeeks(1)
        ChartPeriod.MONTH -> alignedStart.plusMonths(1)
        ChartPeriod.QUARTER -> alignedStart.plusMonths(3)
        ChartPeriod.HALF_YEAR -> alignedStart.plusMonths(6)
        ChartPeriod.YEAR -> alignedStart.plusYears(1)
    }

    private fun coarser(period: ChartPeriod): ChartPeriod? = when (period) {
        ChartPeriod.DAY -> ChartPeriod.WEEK
        ChartPeriod.WEEK -> ChartPeriod.MONTH
        ChartPeriod.MONTH -> ChartPeriod.QUARTER
        ChartPeriod.QUARTER -> ChartPeriod.HALF_YEAR
        ChartPeriod.HALF_YEAR -> ChartPeriod.YEAR
        ChartPeriod.YEAR -> null
    }
}
