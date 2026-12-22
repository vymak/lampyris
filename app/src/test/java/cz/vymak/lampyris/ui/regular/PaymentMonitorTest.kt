package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.history.CZK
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

class PaymentMonitorTest {

    private fun monitor(
        entries: List<HistoryEntry>,
        subscriptions: List<Subscription> = emptyList(),
        recurrences: List<Recurrence> = emptyList(),
        hidden: Set<String> = emptySet(),
        asOf: LocalDate = TODAY,
    ): MonitorData = paymentMonitor(
        regularPayments(entries.sorted(), subscriptions, recurrences, asOf, asOf.plusDays(90)), subscriptions, hidden, CZK,
    )

    @Test
    fun `dearer payments come first, then the largest difference`() {
        val data = monitor(
            monthly("2026-08", 5, "199", "199", "199", "239", "239", party = "Netflix", subscriptionId = "n") +
                monthly("2026-08", 7, "500", "500", "500", "500", "400", party = "Operator") +
                monthly("2026-08", 9, "100", "100", "100", "150", "150", party = "Cloud"),
            subscriptions = listOf(subscription("n", "Netflix family", "2024-01-05")),
        )
        assertEquals(listOf("Cloud", "Netflix family", "Operator"), data.changes.map { it.name })
        assertAmount("-1200", data.changes.last().change.perYear)
        assertEquals(listOf("Operator", "Cloud"), data.found.map { it.party })
        // 239, 400 and 150 a month.
        assertAmount("9468", data.perYear)
        assertAmount("789", data.perMonth)
    }

    @Test
    fun `8 a payment that did not come`() {
        val payments = monthly("2026-09", 1, "300", "300", "300", "300", party = "School")
        assertEquals(emptyList<MissingItem>(), monitor(payments, asOf = day("2027-01-04")).missing)
        val missing = monitor(payments, asOf = day("2027-01-05")).missing.single()
        assertEquals(day("2027-01-01"), missing.expected)
        assertAmount("300", missing.amount)
        assertEquals(emptyList<MissingItem>(), monitor(payments, asOf = day("2027-01-14")).missing)
    }

    @Test
    fun `a subscription is missing only after its last payment`() {
        val gym = listOf(subscription("g", "Gym", "2026-01-15"))
        val paid = monthly("2026-09", 15, "890", "890", "890", party = "Fitness", subscriptionId = "g")
        assertEquals(listOf(day("2026-12-15")), monitor(paid, gym).missing.map { it.expected })
        // Not linked to any payment: the subscriptions screen says so already.
        assertEquals(emptyList<MissingItem>(), monitor(emptyList(), gym).missing)
        // The November one never came, but December is paid: that is history.
        val later = monthly("2026-09", 15, "890", "890", party = "Fitness", subscriptionId = "g") +
            entry("2026-12-15", "890", "Fitness", subscriptionId = "g")
        assertEquals(emptyList<MissingItem>(), monitor(later, gym, asOf = day("2026-12-19")).missing)
    }

    @Test
    fun `without a regular payment nothing is said to be fine`() {
        val nothing = monitor(emptyList())
        assertTrue(nothing.isQuiet)
        assertFalse(nothing.hasPayments)
        // One payment repeats nothing yet.
        assertFalse(monitor(monthly("2026-10", 5, "199", party = "Netflix")).hasPayments)
        // A quiet series, also a hidden one, is worth the good news.
        val payments = monthly("2026-08", 9, "100", "100", "100", "100", "100", party = "Cloud")
        assertTrue(monitor(payments).hasPayments)
        assertTrue(monitor(payments, hidden = setOf(monitor(payments).found.single().key)).hasPayments)
    }

    @Test
    fun `hiding takes a payment out of the lists, not out of the total`() {
        val payments = monthly("2026-08", 9, "100", "100", "100", "150", "150", party = "Cloud")
        val key = monitor(payments).found.single().key
        val data = monitor(payments, hidden = setOf(key, "gone"))
        assertTrue(data.isQuiet)
        assertEquals(listOf("Cloud"), data.hidden.map { it.party })
        assertAmount("1800", data.perYear)
    }

    @Test
    fun `only withdrawals are watched`() {
        val savings = monthly("2026-08", 6, "5000", "5000", "5000", "5000", "5000", party = "Savings")
            .map { it.copy(type = cz.vymak.lampyris.domain.model.TransactionType.TRANSFER) }
        val data = monitor(savings, recurrences = listOf(recurrence("r", "Rent", "8000", 5)))
        assertTrue(data.isQuiet)
        assertAmount("96000", data.perYear)
    }
}
