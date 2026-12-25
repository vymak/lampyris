package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.history.CZK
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
        // The user goes on entering other things, so the school would be known too.
        val payments = monthly("2026-09", 1, "300", "300", "300", "300", party = "School") + entry("2027-01-03", "65", "Coffee")
        assertEquals(emptyList<MissingItem>(), monitor(payments, asOf = day("2027-01-04")).missing)
        val missing = monitor(payments, asOf = day("2027-01-05")).missing.single()
        assertEquals(day("2027-01-01"), missing.expected)
        assertAmount("300", missing.amount)
        assertEquals(emptyList<MissingItem>(), monitor(payments, asOf = day("2027-01-14")).missing)
    }

    @Test
    fun `a subscription is missing only after its last payment`() {
        val gym = listOf(subscription("g", "Gym", "2026-01-15"))
        val paid = monthly("2026-09", 15, "890", "890", "890", party = "Fitness", subscriptionId = "g") + entry("2026-12-20", "65", "Coffee")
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

    @Test
    fun `a dearer payment nobody linked to its subscription is dearer, not missing`() {
        val netflix = listOf(subscription("n", "Netflix family", "2025-01-05"))
        val linked = monthly("2026-07", 5, "199", "199", "199", "199", "199", subscriptionId = "n")
        // The rule that links the payments takes only the old price.
        val data = monitor(linked + entry("2026-12-06", "239", "Netflix"), netflix)
        assertEquals(emptyList<MissingItem>(), data.missing)
        val change = data.dearer.single()
        assertEquals("Netflix family", change.name)
        assertAmount("480", change.change.perYear)
        assertEquals(emptyList<PaymentSeries>(), data.found)
    }

    @Test
    fun `a chance purchase at the merchant settles the date but is no new price`() {
        val prime = listOf(subscription("p", "Prime", "2025-01-05", min = "79"))
        val linked = monthly("2026-07", 5, "79", "79", "79", "79", "79", party = "Amazon", subscriptionId = "p")
        val orders = listOf(entry("2026-11-20", "1290", "Amazon"), entry("2026-12-07", "120", "Amazon"))
        val data = monitor(linked + orders, prime)
        assertEquals(emptyList<MissingItem>(), data.missing)
        assertEquals(emptyList<PriceChangeItem>(), data.changes)
        // Something else, much later and much dearer, settles nothing.
        val other = monitor(linked + entry("2026-12-19", "1290", "Amazon"), prime)
        assertEquals(listOf(day("2026-12-05")), other.missing.map { it.expected })
    }

    @Test
    fun `an exchange rate is no new price, a new price abroad is one`() {
        val usd = cz.vymak.lampyris.domain.model.Currency("2", "USD", "$")
        fun abroad(vararg amounts: Pair<String, String>) = amounts.mapIndexed { i, (own, foreign) ->
            entry(day("2026-08-05").plusMonths(i.toLong()).toString(), own, "Cloud").copy(foreignAmount = big(foreign), foreignCurrency = usd)
        }
        assertEquals(emptyList<PriceChangeItem>(), monitor(abroad("440" to "20", "441" to "20", "440" to "20", "462" to "20", "463" to "20")).changes)
        val change = monitor(abroad("440" to "20", "441" to "20", "440" to "20", "508" to "24", "506" to "24")).dearer.single()
        assertAmount("4", change.change.difference)
        assertEquals("USD", change.currency.code)
        assertAmount("48", change.change.perYear)
    }

    @Test
    fun `nothing is missing in days nobody has entered yet`() {
        val rent = monthly("2026-08", 15, "8000", "8000", "8000", "8000", party = "Landlord")
        // The last transaction of all is the rent of November: the ledger just ends there.
        val silent = monitor(rent)
        assertEquals(emptyList<MissingItem>(), silent.missing)
        assertEquals(day("2026-12-15"), silent.unjudgedFrom)
        assertFalse(silent.isQuiet, "fine would promise a check that did not happen")
        // The day after a weekend can still bring it.
        assertEquals(0, monitor(rent + entry("2026-12-16", "65", "Coffee")).missing.size)
        assertEquals(1, monitor(rent + entry("2026-12-17", "65", "Coffee")).missing.size)
        // Another account goes on: only after a week it says that the first one is not just waiting for its import.
        assertEquals(0, monitor(rent + entry("2026-12-20", "65", "Coffee", account = "b")).missing.size)
        assertEquals(1, monitor(rent + entry("2026-12-22", "65", "Coffee", account = "b")).missing.size)
    }

    @Test
    fun `a hidden payment stays hidden when its merchant sells something else too`() {
        val before = monthly("2026-03", 5, "199", "199", "199", "199", "199", "199", "199", "239", "239", "239", party = "Google")
        val key = monitor(before).found.single().key
        val after = before + entry("2026-12-12", "499", "Google")
        assertFalse(monitor(after).found.single().key == key)
        assertEquals(emptyList<PaymentSeries>(), monitor(after, hidden = setOf(key)).found)
        assertEquals(emptyList<PriceChangeItem>(), monitor(after, hidden = setOf(key)).changes)
        // And the other way round, but never another service of the merchant.
        assertTrue(hides("w|7|CZK|199", "w|7|CZK"))
        assertTrue(hides("w|7|CZK", "w|7|CZK|199"))
        assertFalse(hides("w|7|CZK|199", "w|7|CZK|239"))
        assertFalse(hides("w|7|CZK", "w|77|CZK"))
    }

    @Test
    fun `a hidden payment does not come back when it turns out to be two payments a month`() {
        // Two courses for one price on the 5th and the 20th, and something from the café there.
        val courses = (9..12).flatMap { month -> listOf(5, 20).map { entry("2026-%02d-%02d".format(month, it), "600", "Rodinné centrum") } }
        val cafe = listOf("2026-09-11" to "85", "2026-10-14" to "105", "2026-11-13" to "125", "2026-12-09" to "145").map { (date, amount) -> entry(date, amount, "Rodinné centrum") }
        fun upTo(asOf: LocalDate, hidden: Set<String> = emptySet()) = monitor((courses + cafe).filter { !it.date.isAfter(asOf) }, hidden = hidden, asOf = asOf)
        fun List<PaymentSeries>.keys() = map { it.key }.sorted()
        val november = day("2026-11-06")
        val key = upTo(november).found.single().key
        val both = upTo(TODAY).found.keys()
        assertEquals(listOf("$key|20", "$key|5"), both)
        assertEquals(emptyList<String>() to both, upTo(TODAY, setOf(key)).let { it.found.keys() to it.hidden.keys() })
        // One of them hidden, the other one still shows, and the whole does not come back either.
        assertEquals(listOf("$key|20"), upTo(TODAY, setOf("$key|5")).found.keys())
        assertEquals(emptyList<PaymentSeries>(), upTo(november, setOf("$key|5")).found)
        // Nor when they were hidden while nothing else was bought there.
        val only = monitor(courses).found.keys()
        assertEquals(both, only)
        assertEquals(both, upTo(TODAY, only.toSet()).hidden.keys())
    }

    @Test
    fun `without Plus there are numbers and no names, only what is missing is told whole`() {
        val eur = cz.vymak.lampyris.domain.model.Currency("3", "EUR", "€")
        val data = monitor(
            monthly("2026-08", 5, "199", "199", "199", "239", "239", party = "Netflix") +
                monthly("2026-08", 7, "500", "500", "500", "500", "400", party = "Operator") +
                monthly("2026-08", 9, "10", "10", "10", "12", "12", party = "Server").map { it.copy(currency = eur) } +
                monthly("2026-08", 15, "8000", "8000", "8000", "8000", party = "Landlord") + entry("2026-12-20", "65", "Coffee"),
        )
        val free = data.free()
        assertEquals(2, free.dearer.count)
        // A sum for each currency, so nothing is left out and nothing is added up across them.
        assertEquals(listOf("CZK 480", "EUR 24"), free.dearer.perYear.map { "${it.currency?.code} ${it.amount.stripTrailingZeros().toPlainString()}" })
        assertEquals(1, free.cheaper.count)
        assertAmount("1200", free.cheaper.perYear.single().amount)
        assertEquals(4, free.found)
        assertTrue(free.hasMore)
        assertEquals(listOf("Landlord"), free.missing.map { it.name })
        for (name in listOf("Netflix", "Operator", "Server")) assertFalse(name in free.toString(), name)
        // Only the missing one: nothing to sell.
        assertFalse(free.copy(dearer = PriceSum(0, emptyList()), cheaper = PriceSum(0, emptyList()), found = 0).hasMore)
    }

    @Test
    fun `a rent that nobody links any more is counted once`() {
        // The rule takes only 12000; since April it is 12500 and the subscription has another name than the landlord.
        val linked = monthly("2025-12", 5, "12000", "12000", "12000", "12000", party = "Jan Novák", subscriptionId = "r")
        val unlinked = monthly("2026-04", 5, *Array(9) { "12500" }, party = "Jan Novák")
        val data = monitor(linked + unlinked, listOf(subscription("r", "Nájem", "2025-01-05", min = "12000")))
        assertAmount("150000", data.perYear)
        assertEquals(emptyList<PaymentSeries>(), data.found)
        assertEquals(emptyList<MissingItem>(), data.missing)
    }

    @Test
    fun `two contracts at one company share its payments`() {
        val contracts = listOf(subscription("a", "Auto", "2026-01-10", min = "499"), subscription("d", "Domácnost", "2026-01-10", min = "599"))
        val paid = monthly("2026-08", 10, "499", "499", "499", "499", party = "Allianz", subscriptionId = "a") +
            monthly("2026-08", 10, "599", "599", "599", "599", party = "Allianz", subscriptionId = "d") + entry("2026-12-20", "65", "Coffee")
        val both = monitor(paid + entry("2026-12-10", "529", "Allianz") + entry("2026-12-10", "649", "Allianz"), contracts)
        assertEquals(mapOf("Auto" to "529", "Domácnost" to "649"), both.dearer.associate { it.name to it.change.new.toPlainString() })
        assertEquals(emptyList<MissingItem>(), both.missing)
        // Only one came: the other is missing, not cheaper.
        val one = monitor(paid + entry("2026-12-10", "529", "Allianz"), contracts)
        assertEquals(listOf("Auto"), one.changes.map { it.name })
        assertEquals(listOf("Domácnost"), one.missing.map { it.name })
    }

    @Test
    fun `an unlinked payment may come as late as the linked ones, also where other things are bought`() {
        val gym = listOf(subscription("g", "Gym", "2026-01-01", min = "500"))
        // Always on the 9th, though it is due on the 1st.
        val linked = monthly("2026-07", 9, "500", "500", "500", "500", "500", party = "Fitness", subscriptionId = "g") + entry("2026-12-20", "65", "Coffee")
        val alone = monitor(linked + entry("2026-12-09", "550", "Fitness"), gym)
        assertEquals("550", alone.dearer.single().change.new.toPlainString())
        assertEquals(emptyList<MissingItem>(), alone.missing)
        val shop = monitor(linked + entry("2026-12-09", "550", "Fitness") + entry("2026-12-02", "60", "Fitness"), gym)
        assertEquals(emptyList<MissingItem>(), shop.missing)
        // A yearly invoice two weeks sooner.
        val insurance = monitor(
            listOf(entry("2025-12-15", "4000", "Pojišťovna", subscriptionId = "i"), entry("2026-12-01", "4400", "Pojišťovna"), entry("2026-12-20", "65", "Coffee")),
            listOf(subscription("i", "Pojištění", "2024-12-15", min = "4000", frequency = "yearly")),
        )
        assertEquals("4400", insurance.dearer.single().change.new.toPlainString())
        assertEquals(emptyList<MissingItem>(), insurance.missing)
    }

    @Test
    fun `a price rise keeps its day and id when the next payment is linked again`() {
        val netflix = listOf(subscription("n", "Netflix", "2026-01-05"))
        val before = monthly("2026-07", 5, "199", "199", "199", "199", subscriptionId = "n") + monthly("2026-11", 5, "239", "239")
        val first = monitor(before, netflix).dearer.single().change
        assertEquals(day("2026-11-05"), first.since)
        // The user has corrected the amount in the rule.
        val later = monitor(before + entry("2027-01-05", "239", subscriptionId = "n"), netflix, asOf = day("2027-01-08")).dearer.single().change
        assertEquals(first.since to first.sinceJournalId, later.since to later.sinceJournalId)
    }

    @Test
    fun `a rate the import did not say is no new price`() {
        // 10 EUR in crowns, three times moved a little and then by 3 %.
        val moving = monthly("2026-08", 5, "241.20", "243.10", "240.30", "242.80", "250.10", party = "Hosting")
        assertEquals(emptyList<PriceChangeItem>(), monitor(moving).changes)
        // A real rise of the same service.
        val risen = monthly("2026-08", 5, "241.20", "243.10", "240.30", "242.80", "291.50", party = "Hosting")
        assertEquals("291.50", monitor(risen).dearer.single().change.new.toPlainString())
        // An exact price that rises by 3 % is a new price.
        assertEquals("206", monitor(monthly("2026-08", 5, "200", "200", "200", "200", "206", party = "Cloud")).dearer.single().change.new.toPlainString())
    }

    @Test
    fun `a payment that always comes later is waited for`() {
        val gym = listOf(subscription("g", "Gym", "2026-01-01", min = "500"))
        val paid = monthly("2026-07", 9, "500", "500", "500", "500", "500", party = "Fitness", subscriptionId = "g")
        for (today in 5..12) {
            val asOf = day("2026-12-%02d".format(today))
            assertEquals(emptyList<MissingItem>(), monitor(paid + entry("$asOf", "65", "Coffee"), gym, asOf = asOf).missing, "$asOf")
        }
        assertEquals(day("2026-12-01"), monitor(paid + entry("2026-12-13", "65", "Coffee"), gym, asOf = day("2026-12-13")).missing.single().expected)
    }

    @Test
    fun `a subscription just added for a rent is not counted beside it`() {
        val rent = listOf(subscription("r", "Nájem", "2027-01-05", min = "12000"))
        val paid = monthly("2026-01", 5, *Array(12) { "12000" }, party = "Jan Novák")
        for (linked in 0..3) {
            val data = monitor(paid.dropLast(linked) + paid.takeLast(linked).map { it.copy(subscriptionId = "r") }, rent)
            assertAmount("144000", data.perYear)
            assertEquals(emptyList<PaymentSeries>(), data.found, "$linked")
        }
        // Another amount or another day is another thing.
        assertEquals(1, monitor(paid, listOf(subscription("x", "Něco", "2027-01-05", min = "800"))).found.size)
        assertEquals(1, monitor(paid, listOf(subscription("x", "Něco", "2027-01-20", min = "12000"))).found.size)
    }

    @Test
    fun `a subscription just added is recognized however often it is paid`() {
        val last = day("2026-12-15")
        val ways = listOf(
            Triple("weekly", 0, last.plusWeeks(1)) to List(10) { last.minusWeeks(it.toLong()) },
            Triple("weekly", 1, last.plusWeeks(2)) to List(8) { last.minusWeeks(2L * it) },
            Triple("monthly", 0, last.plusMonths(1)) to List(6) { last.minusMonths(it.toLong()) },
            Triple("quarterly", 0, last.plusMonths(3)) to List(5) { last.minusMonths(3L * it) },
            Triple("half-year", 0, last.plusMonths(6)) to List(4) { last.minusMonths(6L * it) },
            Triple("yearly", 0, last.plusYears(1)) to List(3) { last.minusYears(it.toLong()) },
        )
        for ((way, days) in ways) {
            val (frequency, skip, next) = way
            val paid = days.map { entry("$it", "900", "Spolek") }
            assertEquals(1, monitor(paid).found.size, "$frequency $skip: the payments repeat")
            val added = subscription("s", "Členské", "$next", min = "900", frequency = frequency).copy(skip = skip)
            val data = monitor(paid, listOf(added))
            assertEquals(emptyList<PaymentSeries>(), data.found, "$frequency $skip")
            assertAmount(monitor(paid).perYear.toPlainString(), data.perYear)
        }
    }

    @Test
    fun `two contracts raised by the same part keep their own prices`() {
        val contracts = listOf(subscription("a", "Auto", "2026-01-10", min = "499"), subscription("d", "Domácnost", "2026-01-10", min = "599"))
        val paid = monthly("2026-08", 10, "499", "499", "499", "499", party = "Allianz", subscriptionId = "a") +
            monthly("2026-08", 10, "599", "599", "599", "599", party = "Allianz", subscriptionId = "d")
        val data = monitor(paid + entry("2026-12-10", "549", "Allianz") + entry("2026-12-10", "659", "Allianz"), contracts)
        assertEquals(mapOf("Auto" to "549", "Domácnost" to "659"), data.changes.associate { it.name to it.change.new.toPlainString() })
    }

    @Test
    fun `a switched off subscription takes no payments`() {
        val tariffs = listOf(subscription("o", "O2 starý tarif", "2026-01-12", min = "599", active = false), subscription("n", "O2 nový tarif", "2026-06-12", min = "499"))
        val paid = monthly("2026-01", 12, "599", "599", "599", "599", "599", party = "O2", subscriptionId = "o") +
            monthly("2026-06", 12, "499", "499", "499", "499", "499", "499", party = "O2", subscriptionId = "n") + entry("2026-12-20", "65", "Coffee")
        val data = monitor(paid + entry("2026-12-12", "559", "O2"), tariffs)
        assertEquals(emptyList<MissingItem>(), data.missing)
        assertEquals("559", data.dearer.single().change.new.toPlainString())
        // The rent goes on without its subscription: it is still a regular payment.
        val rent = monitor(
            monthly("2026-01", 5, "12000", "12000", "12000", "12000", party = "Jan Novák", subscriptionId = "r") + monthly("2026-05", 5, *Array(8) { "12000" }, party = "Jan Novák"),
            listOf(subscription("r", "Nájem", "2026-01-05", min = "12000", active = false)),
        )
        assertEquals("Jan Novák", rent.found.single().party)
        assertAmount("144000", rent.perYear)
    }

    @Test
    fun `another service of the merchant does not stand in for a cancelled one`() {
        val internet = listOf(subscription("i", "Domácí internet", "2026-01-12", min = "499"))
        val linked = monthly("2026-01", 12, *Array(9) { "499" }, party = "O2", subscriptionId = "i")
        val mobile = monthly("2026-01", 10, *Array(12) { "549" }, party = "O2")
        val data = monitor(linked + mobile + entry("2026-12-20", "65", "Coffee"), internet)
        assertEquals(emptyList<PriceChangeItem>(), data.changes)
        assertEquals(listOf("Domácí internet"), data.missing.map { it.name })
        assertEquals(listOf("O2"), data.found.map { it.party })
        assertAmount("12576", data.perYear)
    }
}
