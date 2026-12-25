package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.ui.history.EUR
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.ThrowingSupplier
import java.time.Duration

/** The parts of a payment nobody linked to its subscription (RegularPaymentsTest has the plain cases). */
class LinkedPartsTest {

    /** One transaction on the 12th of each month of 2026 with the splits [of] it, each with the subscription it is linked to. */
    private fun bills(party: String = "O2", of: (Int) -> List<Pair<Int, String?>?>) = (1..12).flatMap { month ->
        of(month).filterNotNull().map { (amount, id) -> entry("2026-%02d-12".format(month), "$amount", party, subscriptionId = id, groupId = "bill $month") }
    }

    private fun mobile(price: Int) = contract("s", "Mobil", "2026-01-12", price)

    private fun RegularPayments.lastOf(count: Int) = paymentsOf("s").all.takeLast(count).map { it.amount.toInt() }

    @Test
    fun `all parts are known although they went up so much that one costs nearly what another one did`() {
        // The first bill since the rise is unlinked but for one part; the price of the smaller is nearer to the old one of the larger.
        for ((since, linked) in listOf(12 to 1, 10 to 1, 10 to 0)) {
            val two = bills { if (it < since) listOf(600 to "s", 400 to "s") else listOf(840 to "s".takeIf { linked == 0 }, 560 to "s".takeIf { linked == 1 }) }
            assertEquals(listOf(1400), regularOf(two, listOf(mobile(1000))).prices(), "$since $linked")
            val three = bills { if (it < since) listOf(450 to "s", 350 to "s", 280 to "s") else listOf(607 to null, 472 to null, 378 to "s") }
            assertEquals(listOf(1457), regularOf(three, listOf(mobile(1080))).prices(), "$since three")
        }
        // The new prices of two of them are the old ones of two others, and the third is no settlement instead of a part.
        val chance = (1..12).flatMap { month ->
            val link = "s".takeIf { month < 12 }
            val splits = listOf(Triple("Jan Novák", if (month < 12) 3100 else 4331, link), Triple("SVJ", if (month < 12) 4400 else 6147, "s"), Triple("SVJ", if (month < 12) 2200 else 3073, link))
            splits.map { (party, amount, id) -> entry("2026-%02d-12".format(month), "$amount", party, subscriptionId = id, groupId = "house $month") }
        }
        assertEquals(listOf(13551), regularOf(chance, listOf(mobile(9700))).lastOf(1))
        // What costs as much as before stays what it is, so a dearer thing beside it is no part that has ended.
        val ended = bills { listOf(500 to "s", if (it < 12) 400 to "s" else 900 to null) }
        assertEquals(listOf(500), regularOf(ended, listOf(mobile(900))).lastOf(1))
    }

    @Test
    fun `they are known in no time on a bill with a dozen cards for about the same price`() {
        for (count in listOf(9, 12, 24)) for (isLinked in listOf(true, false)) {
            // All of them are a tenth dearer since October, and there is one more; the rule takes all of them, or leaves out half.
            val costs = List(count) { 300 + 7 * it }
            val cards = bills { month ->
                (if (month < 10) costs else costs.map { (it * 11 + 5) / 10 } + 300).mapIndexed { i, price -> price to "s".takeIf { month < 10 || isLinked || i % 2 == 0 } }
            }
            val result = assertTimeoutPreemptively(Duration.ofSeconds(5), ThrowingSupplier { regularOf(cards, listOf(mobile(300 * count))) }, "$count $isLinked")
            assertTrue(result.payments.isNotEmpty(), "$count $isLinked")
        }
    }

    @Test
    fun `something else on the bill is no part of it although one of the parts has lost its link`() {
        // A cover or a phone in December, which the rule takes, and the tariff is dearer since July.
        for (bought in listOf(450, 9000)) {
            val paid = bills { listOf(if (it < 7) 500 to "s" else 560 to null, 149 to "s", (bought to "s").takeIf { _ -> it == 12 }) }
            val result = regularOf(paid, listOf(mobile(649)))
            assertEquals(listOf(709), result.prices(), "$bought")
            assertEquals(emptyList<PriceChangeItem>(), monitorOf(result, listOf(mobile(649))).changes)
        }
        // The waste is paid every third month, sometimes with a link, and the rent is dearer since April or since the last bill.
        for (since in listOf(4, 12)) for (waste in listOf("s", null)) {
            val paid = bills { listOf(if (it < since) 18400 to "s" else 18900 to null, 1900 to "s", (2000 to if (it == 12) waste else "s").takeIf { _ -> it % 3 == 0 }) }
            assertEquals(listOf(20800), regularOf(paid, listOf(contract("s", "Bydlení", "2026-01-12", 20300))).lastOf(1), "$since $waste")
        }
    }

    @Test
    fun `it does not take the place of a dearer part that comes for the first time`() {
        val paid = bills { listOf(if (it < 5) 590 to "s" else 657 to null, 240 to "s", (330 to "s").takeIf { _ -> it == 5 }) }
        val result = regularOf(paid, listOf(mobile(830)))
        assertEquals(listOf(897) to times(7, 897), result.prices() to result.lastOf(7))
    }

    @Test
    fun `a part comes back also after two months in which the rest was paid alone`() {
        val paid = bills { month -> listOf((149 to "s").takeIf { month < 12 }, if (month < 7) 500 to "s" else ((if (month < 8) 520 else 545) to null).takeIf { month < 9 || month == 11 }) }
        assertEquals(listOf(149, 149, 694), regularOf(paid, listOf(mobile(649)), asOf = day("2026-11-20")).lastOf(3))
    }

    @Test
    fun `after two bills without a part it is something new, unless it costs the same`() {
        fun last(price: Int) = regularOf(bills { listOf(500 to "s", (400 to "s").takeIf { _ -> it < 9 }, (price to null).takeIf { _ -> it > 10 }) }, listOf(mobile(900))).lastOf(2)
        assertEquals(listOf(500, 500) to listOf(900, 900), last(450) to last(400))
    }

    @Test
    fun `in another currency it is no part of the price`() {
        val paid = bills { listOf(500 to "s", 20 to "s".takeIf { _ -> it < 10 }) }.map { if (it.amount.toInt() == 500) it else it.copy(currency = EUR) }
        val last = regularOf(paid, listOf(mobile(500))).paymentsOf("s").all.filter { it.date.isAfter(day("2026-10-01")) }
        assertEquals(listOf("CZK", "CZK", "CZK"), last.map { it.currency.code })
    }

    @Test
    fun `it is the payment of another subscription only for what that one costs, and when nobody else was paid for it`() {
        val home = contract("s", "Bydlení", "2026-01-12", 15000)
        for (since in listOf(6, 11)) for ((price, min, max) in listOf(Triple(1800, 1500, 3500), Triple(3300, 3300, 3300))) {
            val rent = bills("Jan Novák") { listOf(12000 to "s", if (it < since) 3000 to "s" else 3300 to null) }
            val power = paid("2026-01-12", times(12, price), "ČEZ")
            val kept = listOf(home, contract("e", "Elektřina", "2026-01-12", min, max))
            assertEquals(listOf("Bydlení" to 15300, "Elektřina" to price), regularOf(rent + power, kept).payments.map { it.name to it.amount.toInt() }, "$since $price")
        }
        // Nobody has been paid for the electricity yet, and its range is about the price of the services by chance.
        for (since in listOf(6, 11)) {
            val unpaid = bills("Jan Novák") { listOf(12000 to "s", if (it < since) 3000 to "s" else 3300 to null) }
            assertEquals(listOf(15300), regularOf(unpaid, listOf(home, contract("e", "Elektřina", "2026-01-12", 3000, 3700))).lastOf(1), "$since")
        }
        // For its fixed price it is what the user keeps by itself.
        val rent = bills("Jan Novák") { listOf(12000 to "s", 3300 to "s".takeIf { _ -> it < 11 }) }
        assertEquals(listOf(3300, 12000), regularOf(rent, listOf(home, contract("e", "Služby", "2026-11-12", 3300))).prices())
    }

    // ---- A bill that looks like that of the subscription ----

    private fun flat(day: Int, of: (Int) -> List<Pair<Int, String?>>) = (1..12).flatMap { month ->
        of(month).zip(listOf("Banka", "SVJ")).map { (split, party) ->
            entry("2026-%02d-%02d".format(month, day), "${split.first}", party, subscriptionId = split.second, groupId = "$day/$month")
        }
    }

    private fun RegularPayments.inDecember() = paymentsOf("s").all.filter { it.date.isAfter(day("2026-12-01")) }.map { "${it.date} ${it.amount}" }

    @Test
    fun `another bill like it is not its payment beside the linked one`() {
        val linked = flat(12) { listOf(9000 to "s", 3000 to "s") }
        val other = flat(5) { listOf(9000 to null, 3000 to null) }.filter { it.date.monthValue == 12 }
        val result = regularOf(linked + other, listOf(contract("s", "Byt", "2026-01-12", 12000)))
        assertEquals(listOf("2026-12-12 12000"), result.inDecember())
        assertTrue(other.none(result::covers))
    }

    @Test
    fun `the bill of another flat is that one's when it looks still more like its last one`() {
        // The links are lost in the month the first flat gets dearer, so the bill of the second one is nearer to its last price.
        val first = flat(12) { if (it < 12) listOf(9000 to "s", 3000 to "s") else listOf(9900 to null, 3300 to null) }
        val second = flat(14) { listOf(9000 to null, 3000 to null) }
        assertEquals(listOf("2026-12-12 13200"), regularOf(first + second, listOf(contract("s", "Byt", "2026-01-12", 12000))).inDecember())
    }

    // ---- What was on the bill before ----

    @Test
    fun `a subscription for one split of a bill is known when that one gets dearer and the rule leaves it out`() {
        val internet = contract("t", "Internet", "2026-01-12", 330)
        for (since in listOf(9, 12)) {
            // The television was never linked, and the two of them together are no new price of the tariff.
            val one = bills { listOf(if (it < since) 500 to "s" else 560 to null, 450 to null) }
            val result = regularOf(one, listOf(mobile(500)))
            assertEquals(listOf(450, 560), result.prices(), "$since")
            assertEquals(emptyList<MissingItem>(), monitorOf(result, listOf(mobile(500))).missing)
            assertTrue(one.all(result::covers))
            val both = bills { listOf(if (it < since) 500 to "s" else 560 to null, if (it < since) 330 to "t" else 370 to null) }
            val kept = listOf(mobile(500), internet)
            assertEquals(listOf(370, 560), regularOf(both, kept).prices(), "$since")
            assertEquals(emptyList<MissingItem>(), monitorOf(regularOf(both, kept), kept).missing)
        }
    }

    @Test
    fun `it is not what is on another receipt from there`() {
        // Once it came with a cover; what is bought later costs about as much as the tariff.
        val receipt = listOf("640", "130").map { entry("2026-11-13", it, "O2", groupId = "receipt") }
        val paid = bills { listOf((500 to "s").takeIf { _ -> it < 11 }, (2900 to null).takeIf { _ -> it == 10 }) } + receipt
        val linked = regularOf(paid, listOf(mobile(500))).paymentsOf("s").all.filter { it.date == day("2026-11-13") && it.subscriptionId != null }
        assertEquals(emptyList<HistoryEntry>(), linked)
    }

    @Test
    fun `a part that ends in the month the rule leaves out the others does not take them with it`() {
        // The dearer part was completed; when the last linked one ends, the rest of the bill costs what it did.
        val paid = bills { listOf(if (it < 6) 440 to "s" else 535 to null, (610 to "s").takeIf { _ -> it < 11 }, 350 to null) }
        val result = regularOf(paid, listOf(mobile(1050)))
        assertEquals(listOf(1145, 535, 535), result.lastOf(3))
        assertEquals(emptyList<MissingItem>(), monitorOf(result, listOf(mobile(1050))).missing)
        assertTrue(paid.all(result::covers))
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
