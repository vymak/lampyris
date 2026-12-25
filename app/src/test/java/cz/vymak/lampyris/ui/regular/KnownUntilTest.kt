package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.TransactionType.DEPOSIT
import cz.vymak.lampyris.domain.model.TransactionType.RECONCILIATION
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Until when the transactions of one of two accounts are known (docs/OUTLOOK_NOTES.md, section 1.1). Lampyris web has the same data. */
class KnownUntilTest {

    /** Something is bought every [step] days until [until]. */
    private fun shopping(until: String, account: String = "a", step: Int = 3): List<HistoryEntry> = (0 until 60).map { i ->
        entry(day(until).minusDays(step.toLong() * i).toString(), "${200 + 37 * i % 90}", if (account == "a") "Lidl" else "Albert", account = account)
    }

    private fun behind(entries: List<HistoryEntry>, day: String = DAY): List<String> = regularOf(entries, asOf = day(day)).let { regular -> listOf("a", "b").filter(regular.knownUntil::isBehind) }

    private fun assertMonitor(perYear: Int, unjudgedFrom: String?, entries: List<HistoryEntry>, day: String = DAY) {
        val monitor = monitorOf(regularOf(entries, asOf = day(day)))
        assertEquals(emptyList<MissingItem>(), monitor.missing, day)
        if (unjudgedFrom != null) assertEquals(unjudgedFrom, monitor.unjudgedFrom.toString(), day)
        assertAmount("$perYear", monitor.perYear)
    }

    private fun List<HistoryEntry>.until(day: String) = filter { !it.date.isAfter(day(day)) }

    /** These payments go from the other account since [day]. */
    private fun List<HistoryEntry>.movedOn(day: String) = map { if (it.date.isBefore(day(day))) it else if (it.type == DEPOSIT) it.copy(destinationId = "b") else it.copy(sourceId = "b") }

    @Nested
    inner class APaymentThatGoesFromAnotherAccountNow {
        // The statement of the main account ends with November, the card is entered every day.
        private val rent = paid("2026-01-05", times(12, 12000), "Pronajímatel")
        private val salary = paid("2026-01-10", times(12, 42000), "Firma", type = DEPOSIT)
        private val netflix = paid("2026-01-07", times(12, 199), "Netflix")
        private val main = (rent + salary + shopping("2026-11-30")).until("2026-11-30")
        private val card = shopping(DAY, "b", 2)

        @Test
        fun `does not say that the account is left while the rent and the salary are there`() {
            // Since the first payment, since April, and the last one only.
            for (day in listOf("2026-01-01", "2026-04-01", "2026-12-01")) {
                val list = main + card + netflix.movedOn(day)
                assertEquals(listOf("a"), behind(list), day)
                assertMonitor(12 * 12199, "2026-12-05", list)
            }
            // A new card for all the small payments at once.
            val small = listOf("Spotify", "O2", "Disney").flatMapIndexed { i, name -> paid("2026-01-${12 + i}", times(12, 300 + i), name) }
            assertEquals(listOf("a"), behind(main + card + (netflix + small).movedOn("2026-12-01")))
            // Nor when only shopping has been left there since April.
            assertEquals(listOf("a"), behind(shopping("2026-11-30") + card + netflix.movedOn("2026-04-01")))
        }

        @Test
        fun `nor when the salary has moved first, however much of the money it is`() {
            val bills = (rent + paid("2026-01-15", times(12, 2300), "ČEZ")).until("2026-11-30")
            // In the last month before the statement ends there may be two salaries from here, one or none.
            for (day in listOf("2026-10-01", "2026-11-01", "2026-12-01")) {
                val list = bills + shopping("2026-11-30") + card + salary.movedOn(day)
                assertEquals(listOf("a"), behind(list), day)
                assertMonitor(12 * 14300, null, list)
            }
            // The rent goes from there too, only the electricity has yet to follow.
            assertEquals(emptyList<String>(), behind(bills + shopping("2026-11-30") + card + (rent.takeLast(1) + salary).movedOn("2026-12-01")))
        }

        @Test
        fun `says it when most of the money has gone there since`() {
            val moved = card + (rent + salary).movedOn("2026-12-01")
            assertEquals(emptyList<String>(), behind(shopping("2026-11-30") + moved))
            // What was cancelled on the way changes nothing.
            assertEquals(emptyList<String>(), behind(shopping("2026-11-30") + paid("2026-01-02", times(12, 900), "Fitness").until("2026-11-30") + moved))
        }
    }

    @Nested
    inner class AnAccountThatPaysMostlyBillsBesideACard {
        private fun on(dayOfMonth: Int, amount: Int, party: String) = paid("2026-01-%02d".format(dayOfMonth), times(14, amount), party)

        private val bills = on(5, 12000, "Pronajímatel") + on(15, 2300, "ČEZ") + on(18, 499, "O2") + on(20, 890, "Internet s.r.o.") + on(25, 1450, "Školka")
        private val salary = paid("2026-01-10", times(14, 42000), "Firma", type = DEPOSIT)
        private val purchases = listOf("2026-09-12", "2026-10-03", "2026-10-19", "2026-11-07", "2026-11-21").mapIndexed { i, day -> entry(day, "${600 + 100 * i}", "Obchod ${"abcde"[i]}") }

        /** Known until [until], a statement a month, while the card is entered every day. */
        private fun known(until: String, day: String, list: List<HistoryEntry> = salary + bills + purchases) = list.until(until) + shopping(day, "b", 2)

        @Test
        fun `is behind when all of them stop at once`() {
            // Two days after the salary, the second one that did not come; the rent alone may be late.
            assertEquals(emptyList<String>(), behind(known("2026-11-25", "2026-12-11"), "2026-12-11"))
            for (day in listOf("2026-12-12", "2026-12-14", "2026-12-22", "2026-12-29", "2027-01-02")) {
                assertEquals(listOf("a"), behind(known("2026-11-25", day), day), day)
                assertMonitor(12 * (12000 + 2300 + 499 + 890 + 1450), "2026-12-05", known("2026-11-25", day), day)
            }
            // Also without any purchase.
            assertEquals(listOf("a"), behind(known("2026-11-25", "2026-12-22", salary + bills), "2026-12-22"))
            // A balance corrected since is right without them.
            val corrected = entry("2026-12-21", "300", "Oprava", RECONCILIATION).copy(sourceId = "x", destinationId = "a")
            assertEquals(emptyList<String>(), behind(known("2026-11-25", "2026-12-22") + corrected, "2026-12-22"))
        }

        @Test
        fun `is up to date as long as they come`() {
            for (day in listOf("2026-12-04", "2026-12-09", "2026-12-31", "2027-01-08")) assertEquals(emptyList<String>(), behind(known(day, day), day), day)
            // The electricity and the phone were cancelled: only they are missing, everything else goes on.
            val cancelled = (salary + bills + purchases).filter { !it.date.isAfter(day("2026-12-01")) || it.destinationName !in setOf("ČEZ", "O2") }
            assertEquals(emptyList<String>(), behind(known("2026-12-28", "2026-12-28", cancelled), "2026-12-28"))
        }

        @Test
        fun `is only quiet when they come at the beginning of the month`() {
            val early = listOf("Pronajímatel", "ČEZ", "O2", "Internet s.r.o.", "Školka", "Pojišťovna", "Fitness", "Spoření").flatMapIndexed { i, party -> on(1 + i, 500 + 100 * i, party) }
            assertEquals(emptyList<String>(), behind(known("2026-12-08", "2026-12-31", early), "2026-12-31"))
            // The bills of January are missing.
            assertEquals(listOf("a"), behind(known("2026-12-08", "2027-01-10", early), "2027-01-10"))
        }

        @Test
        fun `is behind also with a salary and a rent only`() {
            val both = salary + on(5, 18000, "Pronajímatel") + purchases
            for (day in listOf("2026-12-12", "2026-12-22", "2026-12-29")) {
                assertEquals(listOf("a"), behind(known("2026-11-25", day, both), day), day)
                assertMonitor(12 * 18000, null, known("2026-11-25", day, both), day)
            }
            assertEquals(emptyList<String>(), behind(known("2026-12-22", "2026-12-22", both), "2026-12-22"))
            // One of them alone may end.
            for (ended in listOf("Firma", "Pronajímatel")) {
                val left = both.filter { !it.date.isAfter(day("2026-11-25")) || it.partyName != ended }
                assertEquals(emptyList<String>(), behind(known("2026-12-22", "2026-12-22", left), "2026-12-22"), ended)
            }
        }

        @Test
        fun `is not when somebody has left the flat, whose payments end one after another`() {
            val flat = setOf("Pronajímatel", "ČEZ", "Internet s.r.o.")
            // The rent of the 5th had not come when the salary did, then the electricity and the internet; until the next salary.
            val left = salary + bills.filter { it.partyName in flat && it.date.isBefore(day("2026-12-01")) }
            for (day in listOf("2026-12-22", "2026-12-28", "2027-01-04", "2027-01-09")) assertEquals(emptyList<String>(), behind(known(day, day, left), day), day)
            assertAmount("0", monitorOf(regularOf(known("2027-01-09", "2027-01-09", left), asOf = day("2027-01-09"))).perYear)
            // A phone cancelled before the statement ended does not say so of everything else.
            val withoutPhone = (salary + bills).filter { it.partyName != "O2" || it.date.isBefore(day("2026-11-01")) }
            assertEquals(listOf("a"), behind(known("2026-11-25", "2026-12-12", withoutPhone), "2026-12-12"))
        }

        @Test
        fun `one or two contracts that stop have ended`() {
            fun weekly(until: String, amount: String, party: String) = (0..19L).map { entry(day(until).minusDays(7 * it).toString(), amount, party) }
            val lessons = weekly("2026-11-25", "400", "Lekce")
            for (list in listOf(lessons, lessons + weekly("2026-11-23", "250", "Sokol"))) assertEquals(emptyList<String>(), behind(known("2026-11-25", "2026-12-22", list), "2026-12-22"))
        }
    }

    private companion object {
        const val DAY = "2026-12-28"
    }
}
