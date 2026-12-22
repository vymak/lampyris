package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.EUR
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.monthly
import cz.vymak.lampyris.ui.history.recurrence
import cz.vymak.lampyris.ui.history.sorted
import cz.vymak.lampyris.ui.history.subscription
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
    ) = regularPayments(entries.sorted(), subscriptions, recurrences, asOf, until)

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
