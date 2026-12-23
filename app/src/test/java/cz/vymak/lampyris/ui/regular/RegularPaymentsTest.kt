package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.EUR
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.monthly
import cz.vymak.lampyris.ui.history.recurrence
import cz.vymak.lampyris.ui.history.sorted
import cz.vymak.lampyris.ui.history.subscription
import cz.vymak.lampyris.ui.outlook.OutlookEventKind
import cz.vymak.lampyris.ui.outlook.OutlookScope
import cz.vymak.lampyris.ui.outlook.outlookEvents
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class RegularPaymentsTest {

    private fun regular(
        entries: List<HistoryEntry>,
        subscriptions: List<Subscription> = emptyList(),
        recurrences: List<Recurrence> = emptyList(),
        asOf: LocalDate = TODAY,
        until: LocalDate = TODAY.plusDays(60),
    ) = regularPayments(entries.sorted(), subscriptions, recurrences, asOf, until, today = TODAY)

    private fun RegularPayment.days() = dates.map { it.date.toString() + if (it.late) " late" else "" }

    @Test
    fun `every payment is there once, a recurring transaction first`() {
        val payments = monthly("2026-08", 12, "449", "449", "449", "449", "449", party = "Operator", subscriptionId = "s1") +
            monthly("2026-08", 5, "199", "199", "199", "239", "239", subscriptionId = "s2") +
            monthly("2026-08", 18, "3450", "3450", "3450", "3450", "3450", party = "Energy")
        val result = regular(
            entries = payments,
            subscriptions = listOf(subscription("s1", "Mobile plan", "2024-01-12"), subscription("s2", "Netflix", "2024-01-05")),
            recurrences = listOf(recurrence("r1", "Mobile plan", "449", 12, party = "Operator", subscriptionId = "s1")),
        ).payments
        assertEquals(
            listOf(RegularSource.RECURRENCE to "r1", RegularSource.SUBSCRIPTION to "s2"),
            result.take(2).map { it.source to it.id },
        )
        assertEquals(listOf("Mobile plan", "Netflix", "Energy"), result.map { it.name })
        assertEquals(listOf("2027-01-12", "2027-02-12"), result[0].days())
        assertAmount("239", result[1].amount)
        assertEquals("a", result[1].sourceId)
        assertEquals(listOf("2027-01-05", "2027-02-05"), result[1].days())
        assertEquals(listOf("2027-01-18", "2027-02-18"), result[2].days())
        assertAmount("41400", result[2].yearlyCost)
    }

    @Test
    fun `a series of a subscription known by its name is not found again`() {
        val payments = monthly("2026-08", 5, "199", "199", "199", "199", "199", party = "NETFLIX.COM Amsterdam")
        assertEquals(1, regular(payments).found.size)
        assertEquals(0, regular(payments, listOf(subscription("s", "Netflix", "2024-01-05"))).found.size)
        assertEquals(0, regular(payments, listOf(subscription("s", "Netflix", "2024-01-05", active = false))).found.size)
        // More than half of the payments are linked to another one.
        val linked = payments.mapIndexed { i, it -> if (i < 3) it.copy(subscriptionId = "x") else it }
        assertEquals(0, regular(linked).found.size)
    }

    @Test
    fun `only a running recurring transaction replaces a series, but any one is no usual spending`() {
        val payments = monthly("2026-08", 5, "8000", "8000", "8000", "8000", "8000", party = "Landlord")
        val single = entry("2026-12-20", "500", "Landlord")
        val running = regular(payments + single, recurrences = listOf(recurrence("r", "Rent", "8000", 5, party = "Landlord")))
        assertEquals(listOf(RegularSource.RECURRENCE), running.payments.map { it.source })
        assertTrue(running.covers(single))
        val paused = regular(payments, recurrences = listOf(recurrence("r", "Rent", "8000", 5, party = "Landlord", active = false)))
        assertEquals(listOf(RegularSource.FOUND), paused.payments.map { it.source })
        assertTrue(paused.covers(single))
        assertFalse(regular(emptyList()).covers(single))
    }

    @Test
    fun `a recurring transaction ends after its number of repetitions`() {
        val limited = recurrence("r", "Loan", "1000", 10, firstDate = "2026-11-10", repetitions = 3, occurrences = listOf(day("2027-01-10")))
        assertEquals(listOf("2027-01-10"), regular(emptyList(), recurrences = listOf(limited)).payments.single().days())
    }

    @Test
    fun `a paused recurring transaction still makes all its repetitions`() {
        // The six from the first date are August to January, but two were skipped by the pause: three are still to come.
        val loan = recurrence(
            "r", "Loan", "1000", 10, firstDate = "2026-08-10", repetitions = 6,
            occurrences = listOf(day("2027-01-10"), day("2027-02-10"), day("2027-03-10")),
        )
        assertEquals(listOf("2027-01-10", "2027-02-10"), regular(emptyList(), recurrences = listOf(loan)).payments.single().days())
    }

    @Test
    fun `a payment made early is not due again`() {
        val rent = recurrence("r", "Rent", "8000", 28).copy(byCalendar = true, createdOccurrences = mapOf(day("2026-12-28") to TODAY))
        assertEquals(listOf("2027-01-28"), regular(emptyList(), recurrences = listOf(rent)).payments.single().days())
        // For the look back it was still ahead the day before, on the day it was then paid.
        val before = regular(emptyList(), recurrences = listOf(rent), asOf = TODAY.minusDays(1), until = day("2027-01-31"))
        assertEquals(listOf("2026-12-22", "2027-01-28"), before.payments.single().days())
    }

    @Test
    fun `a payment made early for a later day comes once, on that day`() {
        val rent = recurrence("r", "Rent", "8000", 28, party = "Landlord").copy(byCalendar = true, createdOccurrences = mapOf(day("2027-01-28") to day("2027-01-15")))
        val entered = entry("2027-01-15", "8000", "Landlord")
        val payments = regular(listOf(entered), recurrences = listOf(rent), until = day("2027-02-28")).payments
        assertEquals(listOf("2026-12-28", "2027-01-15", "2027-02-28"), payments.single().days())
        val (events, _) = outlookEvents(listOf(entered), TODAY, 68, OutlookScope(null, setOf("a"), CZK, big("0")), payments)
        assertEquals(
            listOf("2026-12-28" to OutlookEventKind.RECURRENCE, "2027-01-15" to OutlookEventKind.PLANNED, "2027-02-28" to OutlookEventKind.RECURRENCE),
            events.map { it.date.toString() to it.kind },
        )
    }

    // ---- A limited number of repetitions with a server, which lists the next dates but not how many it has made ----

    /** On Wednesdays (or every day) from [first], [limit] times; the server has made one on [latest] and lists [next]. */
    private fun limited(first: String, limit: Int, latest: String?, vararg next: String, type: RepetitionType = RepetitionType.WEEKLY) =
        recurrence("r", "Lunch", "100", 1, firstDate = first, repetitions = limit).copy(
            latestDate = latest?.let(::day),
            repetitions = listOf(
                RecurrenceRepetition(
                    "1", type, if (type == RepetitionType.DAILY) "" else "3", 0, WeekendHandling.KEEP, null, next.map(::day),
                ),
            ),
        )

    private fun next90(recurrence: Recurrence) =
        regular(emptyList(), recurrences = listOf(recurrence), until = TODAY.plusDays(90)).payments.single().days()

    /** What a server lists on [TODAY] of a weekly repetition with at least five transactions left. */
    private val fiveWeeks = arrayOf("2026-12-23", "2026-12-30", "2027-01-06", "2027-01-13", "2027-01-20")

    @Test
    fun `with a server the number is counted from the first date`() {
        val weeks = (0..12L).map { day("2026-12-23").plusWeeks(it).toString() }
        // 25 of 30 and 25 of 32 were made; the server lists only the next five.
        assertEquals(weeks.take(5), next90(limited("2026-07-01", 30, "2026-12-16", *fiveWeeks)))
        assertEquals(weeks.take(7), next90(limited("2026-07-01", 32, "2026-12-16", *fiveWeeks)))
        assertEquals(listOf("2026-12-30", "2027-01-06"), next90(limited("2026-12-30", 2, null, "2026-12-30", "2027-01-06")))
    }

    /** A server leaves out of its list what lies before the first date, so a short list does not mean that little is left. */
    @Test
    fun `with a server a first date ahead takes no payment away`() {
        val days = (0..29L).map { day("2026-12-28").plusDays(it).toString() }
        val daily = limited("2026-12-28", 30, null, *days.take(5).toTypedArray(), type = RepetitionType.DAILY)
        assertEquals(days, next90(daily))
        val weeks = (0..11L).map { day("2026-12-30").plusWeeks(it).toString() }
        assertEquals(weeks, next90(limited("2026-12-29", 12, null, *weeks.take(4).toTypedArray())))
    }

    @Test
    fun `with a server a pause keeps at least the dates it lists`() {
        // Ten of 26 were made before the pause: by the first date only one would be left.
        assertEquals(fiveWeeks.toList(), next90(limited("2026-07-01", 26, "2026-09-02", *fiveWeeks)))
    }

    @Test
    fun `the dates of the server replace a rule the app cannot read`() {
        val odd = recurrence("r", "Loan", "1000", 10, moment = "last", occurrences = listOf(day("2026-12-31"), day("2027-01-31"), day("2027-06-30")))
        assertEquals(listOf("2026-12-31", "2027-01-31"), regular(emptyList(), recurrences = listOf(odd)).payments.single().days())
    }

    @Test
    fun `what should have come already is expected tomorrow`() {
        val subscriptions = listOf(subscription("s", "Gym", "2026-01-15"))
        val paid = monthly("2026-09", 15, "890", "890", "890", party = "Fitness", subscriptionId = "s")
        assertEquals(listOf("2026-12-23 late", "2027-01-15", "2027-02-15"), regular(paid, subscriptions).payments.single().days())
        // Paid a few days early or late: nothing is late.
        val early = paid + entry("2026-12-11", "890", "Fitness", subscriptionId = "s")
        assertEquals(listOf("2027-01-15", "2027-02-15"), regular(early, subscriptions).payments.single().days())
        // Never linked to a payment: it may be paid all the same.
        val unlinked = regular(emptyList(), subscriptions).payments.single()
        assertEquals(listOf("2027-01-15", "2027-02-15"), unlinked.days())
        assertFalse(unlinked.hasOwnAccount)
        assertAmount("199", unlinked.amount)
        // A series that is late but has not ended.
        val series = monthly("2026-08", 20, "300", "300", "300", "300", party = "School")
        assertEquals(listOf("2026-12-23 late", "2027-01-20", "2027-02-20"), regular(series).payments.single().days())
    }

    @Test
    fun `13 a payment from before the first date settles nothing`() {
        val added = subscription("s", "Cloud", "2027-01-05")
        val paid = monthly("2026-10", 5, "59", "59", "59", party = "Cloud", subscriptionId = "s")
        assertEquals(listOf("2027-01-05", "2027-02-05"), regular(paid, listOf(added)).payments.single().days())
    }

    @Test
    fun `an ended subscription is no regular payment`() {
        val ended = subscription("s", "Paper", "2024-01-05", endDate = "2026-12-01")
        assertEquals(emptyList<RegularPayment>(), regular(emptyList(), listOf(ended)).payments)
    }

    @Test
    fun `the effect on accounts`() {
        val rent = regular(monthly("2026-08", 5, "8000", "8000", "8000", "8000", "8000", party = "Landlord")).payments.single()
        assertAmount("-8000", rent.effect(setOf("a"), CZK))
        assertAmount("0", rent.effect(setOf("b"), CZK))
        assertAmount("0", rent.effect(setOf("a"), EUR))
        val salary = regular(monthly("2026-08", 5, "42000", "42000", "42000", "42000", "42000", party = "Employer")
            .map { it.copy(type = TransactionType.DEPOSIT, sourceId = "e", destinationId = "a", sourceName = "Employer", destinationName = "a") })
        assertAmount("42000", salary.payments.single().effect(setOf("a"), CZK))
    }
}
