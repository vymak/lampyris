package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.data.demo.RuleDate.Comparison
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The dates of the rules' conditions, as Firefly III's ParseDateString reads them. */
class RuleDatesTest {

    private fun day(text: String): LocalDate = LocalDate.parse(text)

    private fun exact(value: String, today: String): LocalDate? = (RuleDate.parse(value, day(today)) as? RuleDate.Exact)?.date

    @Test
    fun `keywords count from today`() {
        // A Sunday, the last day of its week.
        val expected = mapOf(
            "today" to "2026-12-20", "yesterday" to "2026-12-19", "tomorrow" to "2026-12-21",
            "start of this week" to "2026-12-14", "end of this week" to "2026-12-20",
            "start of this month" to "2026-12-01", "end of this month" to "2026-12-31",
            "start of this quarter" to "2026-10-01", "end of this quarter" to "2026-12-31",
            "start of this year" to "2026-01-01", "end of this year" to "2026-12-31",
        )
        for ((value, date) in expected) {
            assertEquals(day(date), exact(value, "2026-12-20"), value)
            assertEquals(day(date), exact("  ${value.uppercase()} ", "2026-12-20"), "in any case")
        }
        // A Monday, and a week that crosses the year.
        assertEquals(day("2026-12-21"), exact("start of this week", "2026-12-21"))
        assertEquals(day("2026-12-28"), exact("start of this week", "2027-01-01"))
        assertEquals(day("2027-01-03"), exact("end of this week", "2026-12-31"))
        for ((today, quarter) in mapOf("2026-03-31" to "2026-01-01", "2026-04-01" to "2026-04-01", "2026-09-30" to "2026-07-01")) {
            assertEquals(day(quarter), exact("start of this quarter", today))
        }
        assertEquals(day("2026-06-30"), exact("end of this quarter", "2026-04-01"))
        assertEquals(day("2028-02-29"), exact("end of this month", "2028-02-10"))
    }

    @Test
    fun `relative dates take several steps in turn`() {
        assertEquals(day("2026-11-20"), exact("-1m", "2026-12-20"))
        assertEquals(day("2027-01-03"), exact("+2w", "2026-12-20"))
        assertEquals(day("2025-12-23"), exact("-1y +3d", "2026-12-20"))
        assertEquals(day("2027-03-20"), exact("+1Q", "2026-12-20"))
        // Like the server's Carbon, a day the month does not have goes over into the next one.
        assertEquals(day("2026-03-03"), exact("-1m", "2026-03-31"))
        assertEquals(day("2028-03-02"), exact("-1m", "2028-03-31"))
        assertEquals(day("2029-03-01"), exact("+1y", "2028-02-29"))
    }

    @Test
    fun `a year alone is its first day`() {
        assertEquals(day("2025-01-01"), exact("2025", "2026-12-20"))
        assertEquals(day("2026-02-28"), exact("2026-02-28", "2026-12-20"))
    }

    @Test
    fun `partial dates compare every given part`() {
        fun matches(value: String, comparison: Comparison, date: String) =
            checkNotNull(RuleDate.parse(value, day("2026-12-20"))).matches(comparison, day(date))

        // value, days it is on, a day before or on and one after or on in every part, a day that is neither.
        assertTrue(matches("2026-12-xx", Comparison.ON, "2026-12-31"))
        assertFalse(matches("2026-12-xx", Comparison.ON, "2025-12-31"))
        assertTrue(matches("2026-xx-xx", Comparison.ON, "2026-01-01"))
        assertTrue(matches("xxxx-12-xx", Comparison.ON, "1999-12-01"))
        assertTrue(matches("xxxx-xx-15", Comparison.ON, "2026-07-15"))
        assertFalse(matches("xxxx-xx-15", Comparison.ON, "2026-07-16"))
        assertTrue(matches("XXXX-12-24", Comparison.ON, "2020-12-24"))
        assertTrue(matches("2026-xx-01", Comparison.ON, "2026-05-01"))
        assertFalse(matches("2026-xx-01", Comparison.ON, "2025-05-01"))

        assertTrue(matches("2026-06-xx", Comparison.BEFORE, "2026-06-30"), "the month itself counts")
        assertTrue(matches("2026-06-xx", Comparison.BEFORE, "2025-05-30"))
        assertFalse(matches("2026-06-xx", Comparison.BEFORE, "2025-07-01"), "each part on its own, like the server")
        assertTrue(matches("xxxx-xx-15", Comparison.BEFORE, "2030-12-15"))
        assertFalse(matches("xxxx-xx-15", Comparison.BEFORE, "2020-12-16"))
        assertTrue(matches("2026-xx-xx", Comparison.AFTER, "2027-01-01"))
        assertFalse(matches("2026-xx-xx", Comparison.AFTER, "2025-12-31"))
        assertTrue(matches("xxxx-06-10", Comparison.AFTER, "2020-06-10"))
        assertFalse(matches("xxxx-06-10", Comparison.AFTER, "2020-07-09"))
        assertTrue(matches("xxxx-06-xx", Comparison.AFTER, "2020-07-09"))
        assertTrue(matches("2026-xx-10", Comparison.AFTER, "2026-01-10"))
        assertFalse(matches("2026-xx-10", Comparison.AFTER, "2027-01-09"))
    }

    @Test
    fun `both limits include their own day`() {
        val date = checkNotNull(RuleDate.parse("2026-12-10", day("2026-12-20")))
        assertEquals(listOf(true, true, false), listOf("2026-12-09", "2026-12-10", "2026-12-11").map { date.matches(Comparison.BEFORE, day(it)) })
        assertEquals(listOf(false, true, true), listOf("2026-12-09", "2026-12-10", "2026-12-11").map { date.matches(Comparison.AFTER, day(it)) })
        assertEquals(listOf(false, true, false), listOf("2026-12-09", "2026-12-10", "2026-12-11").map { date.matches(Comparison.ON, day(it)) })
    }

    @Test
    fun `rubbish is no date`() {
        for (value in listOf(
            "", "abc", "xxxx-xx-xx", "2026-13-01", "2026-02-30", "2026-xx", "202x-12-01", "2026-12-32", "xxxx-13-xx", "12", "0999",
            "-1", "-m", "1m", "-1m 3d", "-1z", "- 1m", "+", "-9999999999y", "next week", "20.12.2026",
        )) {
            assertNull(RuleDate.parse(value, day("2026-12-20")), "'$value'")
        }
    }
}
