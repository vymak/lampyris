package cz.vymak.lampyris.ui.common

import cz.vymak.lampyris.ui.format.NBSP
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

class PeriodTest {

    private val today = LocalDate.of(2026, 12, 10)

    private fun date(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day)

    @Test
    fun `presets`() {
        assertEquals(Period(date(2026, 12, 1), date(2026, 12, 31)), Period.thisMonth(today))
        assertEquals(Period(date(2025, 12, 1), date(2025, 12, 31)), Period.lastMonth(date(2026, 1, 15)))
        assertEquals(Period(date(2026, 11, 11), today), Period.last30Days(today))
        assertEquals(30L, Period.last30Days(today).lengthInDays)
        assertEquals(Period(date(2026, 1, 1), date(2026, 12, 31)), Period.thisYear(today))
        assertEquals(Period(date(2026, 1, 1), date(2026, 12, 31)), Period.last12Months(today))
        assertEquals(Period(date(2026, 2, 1), date(2026, 2, 28)), Period.month(YearMonth.of(2026, 2)))
    }

    @Test
    fun `flags and labels`() {
        val december = Period.thisMonth(today)
        assertTrue(december.isWholeMonth)
        assertTrue(december.isMonthAligned)
        assertFalse(december.isWholeYear)
        assertEquals(YearMonth.of(2026, 12), december.yearMonth)
        assertEquals("prosinec 2026", december.label)

        val year = Period.thisYear(today)
        assertTrue(year.isWholeYear)
        assertFalse(year.isWholeMonth)
        assertEquals(12, year.monthCount)
        assertEquals("2026", year.label)

        assertEquals("1.–15. 12. 2026", Period(date(2026, 12, 1), date(2026, 12, 15)).label.replace(NBSP, ' '))
    }

    @Test
    fun `shifts month aligned periods by months`() {
        val february = Period.month(YearMonth.of(2026, 2))
        assertEquals(Period.month(YearMonth.of(2026, 3)), february.shiftMonths(1))
        assertEquals(Period.month(YearMonth.of(2026, 3)), february.shift(1))
        assertEquals(Period.month(YearMonth.of(2025, 12)), Period.month(YearMonth.of(2026, 1)).shift(-1))
        assertEquals(Period.thisYear(date(2027, 5, 5)), Period.thisYear(today).shift(1))
    }

    @Test
    fun `shifts other ranges by their length`() {
        val last30 = Period.last30Days(today)
        assertEquals(Period(date(2026, 12, 11), date(2027, 1, 9)), last30.shift(1))
        assertEquals(Period(date(2026, 2, 28), date(2026, 3, 10)), Period(date(2026, 1, 31), date(2026, 2, 10)).shiftMonths(1))
    }

    @Test
    fun `contains is inclusive`() {
        val december = Period.thisMonth(today)
        assertTrue(date(2026, 12, 1) in december)
        assertTrue(date(2026, 12, 31) in december)
        assertFalse(date(2027, 1, 1) in december)
    }

    @Test
    fun `rejects an end before the start`() {
        assertThrows(IllegalArgumentException::class.java) {
            Period(date(2026, 12, 2), date(2026, 12, 1))
        }
    }
}
