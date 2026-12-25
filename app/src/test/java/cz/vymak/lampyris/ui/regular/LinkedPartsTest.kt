package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The parts of a payment nobody linked to its subscription (RegularPaymentsTest has the plain cases). */
class LinkedPartsTest {

    /** One transaction with O2 on the 12th of each month of 2026 with the splits [of] it, each with the subscription it is linked to. */
    private fun bills(of: (Int) -> List<Pair<Int, String?>?>) = (1..12).flatMap { month ->
        of(month).filterNotNull().map { (amount, id) -> entry("2026-%02d-12".format(month), "$amount", "O2", subscriptionId = id, groupId = "bill $month") }
    }

    private fun mobile(price: Int) = contract("s", "Mobil", "2026-01-12", price)


    @Test
    fun `another receipt from there is no payment of the subscription`() {
        // Once it came with a cover; what is bought later costs about as much as the tariff.
        val receipt = listOf("640", "130").map { entry("2026-11-13", it, "O2", groupId = "receipt") }
        val paid = bills { listOf((500 to "s").takeIf { _ -> it < 11 }, (900 to null).takeIf { _ -> it == 10 }) } + receipt
        val linked = regularOf(paid, listOf(mobile(500))).paymentsOf("s").all.filter { it.date == day("2026-11-13") && it.subscriptionId != null }
        assertEquals(emptyList<HistoryEntry>(), linked)
    }

    @Test
    fun `what nobody has linked has one place on the next bill, also when it was on two`() {
        // The second one is dearer in November, about as the television, which was on the bill of the ended part and on the one after it.
        val paid = bills {
            listOf(if (it < 11) 720 to "s" else 882 to null, 670 to "s", (if (it < 7) 710 to "s" else 820 to null).takeIf { _ -> it < 10 }, 790 to null)
        }
        assertEquals(listOf(790, 1552), regularOf(paid, listOf(mobile(2100))).prices())
    }
}
