package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.DayFindings
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.monthly
import cz.vymak.lampyris.ui.history.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class FindingsTest {

    private val today = day("2026-12-22")

    private fun monitor(entries: List<HistoryEntry>, asOf: LocalDate) =
        paymentMonitor(regularPayments(entries, emptyList(), emptyList(), asOf, asOf.plusDays(90)), emptyList(), emptySet(), CZK)

    private val entries = (monthly("2026-08", 5, "199", "199", "199", "239", "239", party = "Netflix") +
        monthly("2026-08", 7, "500", "500", "500", "500", "400", party = "Operator")).sorted()

    @Test
    fun `only a dearer payment is a finding, the free summary adds up both`() {
        val data = monitor(entries, today)
        val found = dayFindings(data, entries, today)
        assertEquals(1, found.dearer.size)
        assertTrue(found.dearer.single().endsWith("2026-11-05"), "${found.dearer}")
        assertEquals(emptySet<String>(), found.missing)
        // 480 more and 1200 less.
        assertAmount("-720", data.changesPerYear)
        assertNull(monitor(emptyList(), today).changesPerYear)
    }

    @Test
    fun `the review is offered around the turn of the year, with enough months`() {
        assertNull(reviewYear(day("2026-12-19")))
        assertEquals(2026, reviewYear(day("2026-12-20")))
        assertEquals(2026, reviewYear(day("2027-01-31")))
        assertNull(reviewYear(day("2027-02-01")))
        val data = monitor(entries, today)
        assertEquals(2026, dayFindings(data, entries, today).reviewYear)
        assertNull(dayFindings(data, entries.filter { it.date.monthValue > 10 }, today).reviewYear)
        assertNull(dayFindings(data, entries, day("2026-11-30")).reviewYear)
    }

    @Test
    fun `one card, the most important first, never from an older day`() {
        val found = DayFindings(today, dearer = setOf("d1", "d2"), missing = setOf("m"), reviewYear = 2026)
        fun card(vararg closed: String) = InsightChoices(findings = found, closedFindings = closed.toSet()).finding(today)
        assertEquals(Finding.Dearer(setOf("d1", "d2")), card())
        // A closed one stays closed, another one still counts.
        assertEquals(Finding.Dearer(setOf("d2")), card("d1"))
        assertEquals(Finding.Missing(setOf("m")), card("d1", "d2"))
        assertEquals(Finding.Review(2026), card("d1", "d2", "m"))
        assertNull(card("d1", "d2", "m", "review:2026"))
        assertNull(InsightChoices(findings = found).finding(today.plusDays(1)))
        assertNull(InsightChoices().finding(today))
        assertEquals(3, InsightChoices(findings = found).paymentFindings(today))
        assertEquals(0, InsightChoices(findings = found).paymentFindings(today.plusDays(1)))
    }
}
