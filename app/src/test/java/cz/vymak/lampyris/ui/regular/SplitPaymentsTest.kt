package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.recurrence
import cz.vymak.lampyris.ui.history.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Which splits of one transaction are one payment, however the payee is used otherwise (RegularPaymentsTest has the plain cases). */
class SplitPaymentsTest {

    /** What the monitor says did not come; something is bought every day, so it can judge it. */
    private fun missing(entries: List<HistoryEntry>, asOf: LocalDate = TODAY) =
        monitorOf(regularOf(entries + entry(asOf.toString(), "65", "Kavárna"), asOf = asOf)).missing.map { "${it.name} ${it.expected}" }

    private fun List<HistoryEntry>.linkedTo(id: String?) = map { it.copy(subscriptionId = id) }

    // ---- A purchase on the bill of who sells other things too ----

    @Test
    fun `a purchase leaves the bill as it is`() {
        val cover = entry("2026-11-26", "990", "T-Mobile")
        fun bills(amounts: List<Int>) = paid("2026-01-08", amounts, "T-Mobile").flatMapIndexed { i, bill -> if (i == 11) bill.withSplits(2490) else listOf(bill) }
        for (paid in listOf(bills(times(12, 549)), bills(times(10, 549) + listOf(599, 599)))) {
            val price = paid[11].amount.toInt()
            for (asOf in listOf(day("2026-12-14"), TODAY, day("2027-01-07"))) {
                val result = regularOf(paid + cover, asOf = asOf)
                assertEquals(listOf(price) to emptyList<String>(), result.prices() to missing(paid + cover, asOf), "$price, $asOf")
                assertEquals(listOf(true, false, false), listOf(paid[11], paid[12], cover).map(result::covers), "$price, $asOf")
            }
        }
        // Linked with the bill by the same rule it is no payment of the subscription.
        val linked = (bills(times(12, 549)) + cover).linkedTo("s")
        assertEquals(listOf(549), regularOf(linked, listOf(contract("s", "Mobil", "2026-01-08", 549))).prices())
    }

    @Test
    fun `also the first bill that is known`() {
        val paid = paid("2026-08-08", times(5, 549), "T-Mobile").flatMapIndexed { i, bill -> if (i == 0) bill.withSplits(2490) else listOf(bill) }
        val result = regularOf(paid + entry("2026-08-20", "990", "T-Mobile"))
        assertEquals(listOf(549), result.prices())
        assertEquals(listOf(true, false), paid.take(2).map(result::covers))
    }

    @Test
    fun `also when it costs what the bill does`() {
        for ((second, id) in listOf(549 to null, 555 to null, 549 to "s")) {
            val paid = paid("2026-01-08", times(12, 549), "T-Mobile", id).flatMapIndexed { i, bill -> if (i == 8) bill.withSplits(second) else listOf(bill) }
            val result = regularOf(paid, listOfNotNull(id?.let { contract(it, "Mobil", "2026-01-08", 549) }))
            assertEquals(listOf(549) to listOf(second), result.prices() to result.usualOf(paid), "$second, $id")
        }
    }

    @Test
    fun `also after a month with a few crowns more`() {
        for ((name, price, extra, bought) in listOf(Bill("T-Mobile", 1199, 20, 6490), Bill("T-Mobile", 1199, 20, 990), Bill("Jan Novák", 12000, 200, 9000), Bill("Jan Novák", 12000, 200, 15000))) {
            for (id in listOf(null, "s")) {
                val paid = paid("2026-01-08", times(12, price), name, id).flatMapIndexed { i, bill -> if (i == 10) bill.withSplits(extra) else if (i == 11) bill.withSplits(bought) else listOf(bill) }
                val result = regularOf(paid, listOfNotNull(id?.let { contract(it, "Účet", "2026-01-08", price) }))
                assertEquals(listOf(price), result.prices(), "$price, $bought, $id")
                assertEquals(listOf(true, false), paid.takeLast(2).map(result::covers), "$price, $bought, $id")
            }
        }
        // Such an extra comes every month, and once the phone comes instead of it.
        val paid = paid("2026-01-08", times(12, 1199), "T-Mobile").flatMapIndexed { i, bill -> bill.withSplits(if (i == 11) 6490 else 6 + (7 * i) % 19) }
        assertEquals(listOf(1199), regularOf(paid).prices())
    }

    private data class Bill(val name: String, val price: Int, val extra: Int, val bought: Int)

    @Test
    fun `whichever contract of a landlord it comes with`() {
        fun rent(second: Int) = paid("2026-01-05", times(12, 12000), "Jan Novák").flatMapIndexed { i, one -> if (i == 11) one.withSplits(second) else listOf(one) }
        val energies = paid("2026-01-20", times(11, 2500), "Jan Novák")
        for (second in listOf(3400, 15000)) {
            for (asOf in listOf(day("2026-12-10"), TODAY)) {
                val paid = rent(second) + energies
                assertEquals(listOf(2500, 12000) to emptyList<String>(), regularOf(paid, asOf = asOf).prices() to missing(paid, asOf), "$second, $asOf")
                assertEquals(emptyList<PriceChangeItem>(), monitorOf(regularOf(paid, asOf = asOf)).changes)
            }
            assertEquals(listOf(12000), regularOf(rent(second) + entry("2026-11-20", "900", "Jan Novák")).prices(), "$second")
        }
    }

    // ---- A purchase on a bill that comes in splits itself ----

    private fun housing(vararg december: Int) = paid("2026-01-05", times(12, 12000), "Jan Novák").flatMapIndexed { i, rent -> if (i == 11) rent.withSplits(*december) else rent.withSplits(3500) }

    @Test
    fun `a purchase is the split the bill has more than usual`() {
        val paid = housing(6000, 3600)
        val result = regularOf(paid)
        // The rent, the settlement and the services.
        assertEquals(15600, result.found.single().last.amount.toInt())
        assertEquals(listOf(15600), result.prices())
        assertEquals(listOf(true, false, true), paid.takeLast(3).map(result::covers))
        val extras = listOf(28, 85, 21, 107, 48, 125, 124, 60, 90, 35, 70, 110)
        val bills = paid("2026-01-12", times(12, 1199), "T-Mobile", "s").flatMapIndexed { i, bill -> if (i == 9) bill.withSplits(extras[i], 6845) else bill.withSplits(extras[i]) }
        val phone = regularOf(bills, listOf(contract("s", "Mobil", "2026-01-12", 1199)))
        assertEquals(extras.map { 1199 + it }, phone.paymentsOf("s").all.map { it.amount.toInt() })
        assertEquals(listOf(6845), phone.usualOf(bills))
    }

    @Test
    fun `it is not looked at for a rhythm, so it hides neither a varying bill nor a new one`() {
        val extras = listOf(38, 84, 133, 32, 16, 97, 50, 9)
        val varying = paid("2026-05-11", times(8, 1199), "T-Mobile").flatMapIndexed { i, bill -> if (i == 6) bill.withSplits(extras[i], 4051) else bill.withSplits(extras[i]) }
        val fresh = paid("2026-10-11", times(3, 549), "T-Mobile").flatMapIndexed { i, bill -> if (i == 1) bill.withSplits(700) else listOf(bill) }
        for ((paid, count, bought) in listOf(Triple(varying, 8, 4051), Triple(fresh, 3, 700))) {
            val result = regularOf(paid)
            assertEquals(listOf(count), result.found.map { it.payments.size })
            assertEquals(1, result.payments.size)
            assertEquals(listOf(bought), result.usualOf(paid))
        }
    }

    @Test
    fun `it is not the other contract that is paid there`() {
        // The rent and the energies, once in one transaction.
        val rent = paid("2026-01-05", times(12, 12000), "Jan Novák")
        val energies = paid("2026-01-07", times(12, 2500), "Jan Novák").mapIndexed { i, one -> if (i == 10) one.copy(date = rent[i].date, groupId = rent[i].groupId) else one }
        val result = regularOf(rent + energies)
        assertEquals(listOf(2500, 12000), result.prices())
        assertTrue((rent + energies).all(result::covers))
        assertEquals(emptyList<String>(), missing(rent + energies))
    }

    @Test
    fun `it may come instead of a part of the bill`() {
        for (id in listOf(null, "s")) {
            val subscriptions = listOfNotNull(id?.let { contract(it, "Bydlení", "2026-01-05", 15500) })
            for (settlement in listOf(9000, 15000)) {
                val paid = housing(settlement).linkedTo(id)
                val result = regularOf(paid, subscriptions)
                assertEquals(listOf(15500) to listOf(settlement), result.prices() to result.usualOf(paid), "$settlement, $id")
                assertEquals(emptyList<PriceChangeItem>(), monitorOf(result, subscriptions).changes)
                // The next month says that it is over, or that it is the new price.
                for (services in listOf(3500, settlement)) {
                    val next = paid("2027-01-05", listOf(12000), "Jan Novák", id).flatMap { it.withSplits(services) }
                    assertEquals(listOf(12000 + services), regularOf(paid + next, subscriptions, asOf = day("2027-01-10")).prices(), "$services, $id")
                }
            }
        }
        // Neither the settlement nor the rent that used to come alone is the usual payment for the month after it.
        val since = paid("2026-01-05", times(12, 12000), "Jan Novák").flatMapIndexed { i, one -> if (i < 8) listOf(one) else one.withSplits(if (i == 10) 9000 else 3500) }
        assertEquals(listOf(15500), regularOf(since).prices())
        // The extras of a bill are too small to be missed.
        val bills = paid("2026-01-12", times(12, 799), "T-Mobile").flatMapIndexed { i, bill -> bill.withSplits(if (i == 11) 8200 else listOf(25, 31, 22)[i % 3]) }
        assertEquals(listOf(799), regularOf(bills).prices())
    }

    @Test
    fun `it is not a part that was divided, nor one that goes on`() {
        assertEquals(15600, regularOf(housing(2000, 1600)).found.single().last.amount.toInt())
        val since = paid("2026-01-05", times(12, 12000), "Jan Novák").flatMapIndexed { i, one -> if (i > 9) one.withSplits(3500, 700) else one.withSplits(3500) }
        assertEquals(listOf(16200), regularOf(since).prices())
    }

    // ---- A fixed price with something else beside it every month ----

    private val extras = listOf(620, 80, 410, 55, 690, 240, 130, 505, 60, 350, 700, 95)

    private fun tariff(price: Int, extras: List<Int>) = paid("2026-01-12", times(12, price), "Vodafone").flatMapIndexed { i, bill -> bill.withSplits(extras[i]) }

    @Test
    fun `a fixed price is a payment when all of the bill is none`() {
        val paid = tariff(500, extras)
        val result = regularOf(paid)
        assertEquals(listOf(500), result.prices())
        assertEquals(12, result.found.single().payments.size)
        assertEquals(extras, result.usualOf(paid))
        // A phone bought with one of them is as little of it.
        val phone = paid.flatMapIndexed { i, one -> if (i == 21) listOf(one, one.split(6900)) else listOf(one) }
        assertEquals(listOf(500), regularOf(phone).prices())
    }

    @Test
    fun `the rent stays regular beside services that vary and a single payment to the landlord`() {
        val services = listOf(2900, 3400, 4100, 3050, 3900, 3300, 2950, 4000, 3600, 3100, 3800, 3200)
        val rent = paid("2026-01-05", times(12, 12000), "Jan Novák").flatMapIndexed { i, one -> one.withSplits(services[i]) }
        assertEquals(listOf(12000), regularOf(rent + entry("2026-07-20", "900", "Jan Novák")).prices())
    }

    @Test
    fun `it is found after a new price and beside other purchases there too`() {
        val others = listOf(96, 11, 620, 36, 501, 22, 32, 536)
        val paid = paid("2026-05-07", times(4, 1199) + times(4, 1551), "T-Mobile").flatMapIndexed { i, bill -> bill.withSplits(others[i]) }
        val covers = listOf("2026-09-20" to "954", "2026-10-02" to "390", "2026-11-14" to "700").map { (date, amount) -> entry(date, amount, "T-Mobile") }
        assertEquals(listOf(1551), regularOf(paid + covers).prices())
    }

    @Test
    fun `it costs what all of the bill does when that has a rhythm`() {
        val paid = tariff(500, extras.map { it / 5 })
        val result = regularOf(paid)
        assertEquals(emptyList<Int>(), result.usualOf(paid))
        assertTrue(result.payments.single().amount > big("510"))
    }

    @Test
    fun `it is not lost when something costs by chance what another part has`() {
        fun HistoryEntry.extra(amount: Int) = split(amount, description = "Platby mobilem")
        // A new price is near one of the old sums, and these extras cost what others have.
        val small = listOf(43, 58, 132, 118, 107, 103, 126, 86, 64, 18, 119)
        val risen = paid("2026-02-11", times(8, 799) + times(3, 940), "T-Mobile").flatMapIndexed { i, bill -> listOf(bill, bill.extra(small[i])) }
        val result = regularOf(risen)
        assertEquals(1 to emptyList<Int>(), result.payments.size to result.usualOf(risen))
        // A cover has cost what the extras do in the last month.
        val large = listOf(332, 635, 561, 54, 65, 378, 237, 511, 606)
        val paid = paid("2026-04-12", times(9, 799), "T-Mobile").flatMapIndexed { i, bill -> listOf(bill, bill.extra(large[i])) }
        assertEquals(listOf(799), regularOf(paid + entry("2026-07-06", "597", "T-Mobile") + entry("2026-09-19", "1121", "T-Mobile")).prices())
    }

    @Test
    fun `it is not looked for in the receipts of a shop`() {
        val receipts = (0 until 48).flatMap { entry(day("2026-01-10").plusWeeks(it.toLong()).toString(), "${300 + (137 * it) % 900}", "Tesco").withSplits(40 + (53 * it) % 300) }
        assertEquals(emptyList<RegularPayment>(), regularOf(receipts).payments)
    }

    // ---- Something else that comes with the rent every month from now on ----

    /** The rent, alone for [alone] months, then with [others] in the second split; the last one in December. */
    private fun rent(price: Int, alone: Int, others: List<Int>, id: String? = null, name: String = "Jan Novák") =
        paid("2026-%02d-05".format(13 - alone - others.size), times(alone + others.size, price), "Jan Novák", id)
            .flatMapIndexed { i, one -> if (i < alone) listOf(one) else listOf(one, one.split(others[i - alone], description = name)) }

    private val home = listOf(contract("s", "Bydlení", "2025-12-05", 7900, 8100))

    @Test
    fun `energies that vary are a part of the payment`() {
        for (energies in listOf(listOf(1900, 1650, 1400, 1700, 2150, 2700, 3300), listOf(2600, 3150, 2800, 3400, 2950), listOf(1500, 1750, 2200, 2900, 3500))) {
            for (id in listOf("s", null)) {
                val paid = rent(8000, 5, energies, id)
                val result = regularOf(paid, if (id == null) emptyList() else home)
                assertEquals(1 to emptyList<Int>(), result.payments.size to result.usualOf(paid), "$energies")
                assertTrue(result.prices().single() in 8000 + energies.sorted()[1]..8000 + energies.max(), "$energies ${result.prices()}")
            }
        }
    }

    @Test
    fun `they are told sooner by their name`() {
        val paid = rent(8000, 8, listOf(1900, 1650), "s", "Energie")
        assertEquals(listOf(8000, 9900, 9650), regularOf(paid, home).paymentsOf("s").all.takeLast(3).map { it.amount.toInt() })
        // By the price alone two of them may be a chance, as the first one always may.
        for (others in listOf(listOf(1900), listOf(1900, 1650))) assertEquals(listOf(8000), regularOf(rent(8000, 8, others, "s"), home).prices(), "$others")
    }

    @Test
    fun `they are in the price from the time they count as a part of the payment`() {
        // Heating since October, which is no usual spending any more in November.
        for (id in listOf(null, "s")) {
            val paid = rent(8000, 9, listOf(1500, 2200, 2900), id, "Topení")
            val said = listOf("2026-10-20", "2026-11-20", "2026-12-10").map { asOf ->
                val result = regularOf(paid, if (id == null) emptyList() else home, asOf = day(asOf))
                result.prices() to result.usualOf(paid.upTo(day(asOf)))
            }
            assertEquals(listOf(listOf(8000) to listOf(1500), listOf(9500) to emptyList(), listOf(10200) to emptyList<Int>()), said, "$id")
        }
    }

    @Test
    fun `also as the third split`() {
        val water = listOf(450, 700, 620, 500, 780)
        val paid = rent(8000, 0, times(12, 2000)).flatMapIndexed { i, one -> if (i % 2 == 1 && i > 14) listOf(one, one.split(water[(i - 15) / 2])) else listOf(one) }
        val result = regularOf(paid)
        assertEquals(listOf(10450, 10700, 10620, 10500, 10780), result.found.single().payments.takeLast(5).map { it.amount.toInt() })
        assertEquals(emptyList<Int>(), result.usualOf(paid))
    }

    @Test
    fun `what was bought twice in a row is no part of the bill`() {
        fun bills(vararg bought: Pair<Int, String>) = paid("2026-01-08", times(12, 549), "T-Mobile").flatMapIndexed { i, bill ->
            listOfNotNull(bill, bought.getOrNull(i - 12 + bought.size)?.let { (amount, name) -> bill.split(amount, description = name) })
        }
        for (paid in listOf(bills(2490 to "Telefon", 1500 to "Hodinky"), bills(990 to "T-Mobile", 700 to "T-Mobile"), bills(990 to "Pouzdro", 6900 to "Telefon", 300 to "Sklo"))) {
            assertEquals(listOf(549), regularOf(paid).prices())
        }
        // Two of them called the same are still paid for.
        val devices = bills(6990 to "Zařízení", 990 to "Zařízení")
        assertEquals(listOf(549) to listOf(6990, 990), regularOf(devices).let { it.prices() to it.usualOf(devices) })
    }

    @Test
    fun `the rent at least stays when nothing else is regular`() {
        assertTrue(regularOf(rent(8000, 3, listOf(3900, 7200, 5100, 2600))).prices().first() >= 8000)
    }

    // ---- Splits that are one payment ----

    @Test
    fun `they stay one beside a single payment for the price of one of them`() {
        assertEquals(listOf(15500), regularOf(housing(3500) + entry("2026-11-20", "3500", "Jan Novák")).prices())
    }

    @Test
    fun `they stay one when a part gets dearer, though the other one was paid alone before`() {
        val housing = paid("2026-01-05", times(12, 12000), "Jan Novák").flatMapIndexed { i, one -> if (i < 6) listOf(one) else one.withSplits(if (i == 11) 4200 else 3500) }
        for (paid in listOf(housing, housing + entry("2026-11-20", "900", "Jan Novák"))) assertEquals(listOf(16200), regularOf(paid).found.map { it.last.amount.toInt() })
    }

    @Test
    fun `they stay one after a month with hardly anything in one of them`() {
        val paid = tariff(500, listOf(60, 35, 110, 80, 50, 125, 45, 8, 90, 70, 40, 100))
        val result = regularOf(paid)
        assertTrue(paid.all(result::covers))
        assertTrue(result.payments.single().amount > big("530"))
    }

    @Test
    fun `they stay one for who keeps two contracts as one since they are paid together`() {
        for ((price, others, party) in listOf(Triple(5200, 6100, "Školka"), Triple(770, 828, "Pojišťovna"))) {
            val apart = (paid("2026-01-10", times(8, price), party) + paid("2026-01-18", times(8, others), party)).filter { it.date.isBefore(day("2026-09-01")) }
            val together = paid("2026-09-10", times(2, price), party).flatMap { it.withSplits(others) }
            val order = recurrence("r", "Poplatky", "${price + others}", 10, party = party, firstDate = "2026-09-10")
            val kept = listOf<Pair<List<Subscription>, List<Recurrence>>>(emptyList<Subscription>() to listOf(order), listOf(contract("s", party, "2026-09-10", price + others)) to emptyList())
            for ((subscriptions, recurrences) in kept) {
                assertEquals(listOf(price + others), regularOf(apart + together, subscriptions, recurrences, day("2026-10-24")).prices(), "$party, ${subscriptions.size}")
            }
        }
    }

    @Test
    fun `they stay one when the new price of one of them is by chance what all of them cost once`() {
        val others = listOf(52, 100, 111, 24, 86, 17, 14, 99, 59, 109)
        val bills = paid("2026-03-16", times(7, 799) + times(3, 918), "T-Mobile").flatMapIndexed { i, bill -> bill.withSplits(others[i]) }
        val result = regularOf(bills)
        assertEquals(1, result.payments.size)
        assertTrue(bills.all(result::covers))
    }

    @Test
    fun `they are contracts still when one of them has a new price`() {
        val paid = paid("2026-01-05", times(11, 943) + 990, "Pojišťovna").flatMap { it.withSplits(1200) }
        assertEquals(listOf(943, 1200), regularOf(paid, recurrences = listOf(recurrence("r", "Auto", "943", 5, party = "Pojišťovna"))).prices())
    }

    @Test
    fun `a receipt entered by its items is one purchase`() {
        // Bread, milk and a bag cost the same every week; none of them is a payment that repeats.
        val receipts = (0 until 40).flatMap { i ->
            val first = entry(day("2026-12-19").minusWeeks(i.toLong()).toString(), "49.9", "Lidl")
            val items = listOf("19.9", "39.9", "5.9", "12.9", "24.9", "89.9", "34.9", "${60 + (i * i * 131) % 1500}", "${15 + (i * 37) % 90}")
            listOf(first) + items.map { entry(first.date.toString(), it, "Lidl", groupId = first.groupId) }
        }.sorted()
        val payments = receipts.asPayments()
        assertEquals(List(40) { 10 }, payments.map { it.splits.size })
        assertEquals(0, receipts.total().compareTo(payments.total()))
        assertFalse(regularOf(receipts).found.any { it.expected < big("100") })
    }

    @Test
    fun `cash for two things is no single payment`() {
        val market = entry("2026-12-05", "300", "Cash account", description = "Trh")
        val taxi = entry("2026-12-05", "200", "Cash account", description = "Taxi", groupId = market.groupId)
        assertEquals(2, listOf(market, taxi).asPayments().size)
        assertEquals(1, listOf(market, taxi.copy(description = "Trh")).asPayments().size)
    }
}
