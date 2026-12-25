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
        // Switched off, it is no longer expected.
        assertEquals(emptyList<RegularPayment>(), regular(payments, listOf(subscription("s", "Netflix", "2024-01-05", active = false))).payments)
        // It has ended by its date; the last payment came a few days later.
        for (end in listOf("2026-12-10", "2026-12-01")) {
            assertEquals(emptyList<RegularPayment>(), regular(payments, listOf(subscription("s", "Netflix", "2024-01-05", endDate = end))).payments, end)
        }
        // One payment after that date is the last invoice, more of them say that it goes on; so does one without its link.
        assertEquals(1, regular(payments, listOf(subscription("s", "Netflix", "2024-01-05", endDate = "2026-10-10"))).payments.size)
        val off = subscription("s", "Netflix", "2024-01-05", active = false)
        assertEquals(1, regular(payments.map { it.copy(subscriptionId = "s") }, listOf(off.copy(updatedOn = day("2026-10-20")))).payments.size)
        assertEquals(0, regular(payments.map { it.copy(subscriptionId = "s") }, listOf(off.copy(updatedOn = day("2026-12-06")))).payments.size)
        val unlinked = payments.mapIndexed { i, it -> if (i < 2) it.copy(subscriptionId = "s") else it }
        assertEquals(1, regular(unlinked, listOf(subscription("s", "Netflix", "2024-01-05", active = false))).found.size)
    }

    @Test
    fun `a recurring transaction that has made all it should leaves no payment behind`() {
        val loan = monthly("2026-01", 10, *Array(12) { "5000" }, party = "Bank")
        fun payments(until: String) = regular(loan, recurrences = listOf(recurrence("r", "Loan", "5000", 10, party = "Bank").copy(repeatUntil = day(until)))).payments
        assertEquals(emptyList<RegularPayment>(), payments("2026-12-10"))
        // One payment by hand after its end may be the last invoice, more of them say that it goes on.
        assertEquals(0, payments("2026-11-15").size)
        assertEquals(1, payments("2026-10-10").size)
    }

    @Test
    fun `payments of a deleted subscription are found like any others`() {
        // Nine are linked to a subscription that is no more, the last two to nothing.
        val rent = monthly("2026-02", 5, *Array(11) { "12000" }, party = "Jan Novák").mapIndexed { i, it -> if (i < 9) it.copy(subscriptionId = "99") else it }
        val result = regular(rent)
        assertEquals(listOf("Jan Novák"), result.found.map { it.party })
        assertAmount("12000", result.payments.single().amount)
        // A single one is just a payment.
        val single = entry("2026-12-20", "500", "Shop", subscriptionId = "99")
        assertFalse(regular(listOf(single)).covers(single))
        // The link to the old one does not keep them from the new one.
        val again = monthly("2026-05", 5, *Array(8) { "890" }, party = "Fitness").mapIndexed { i, it -> it.copy(subscriptionId = if (i < 6) "s" else "99") }
        assertEquals(8, regular(again, listOf(subscription("s", "Gym", "2026-01-05", min = "890"))).paymentsOf("s").all.size)
    }

    @Test
    fun `only withdrawals can be the payments of a subscription of that name`() {
        val rent = listOf(subscription("s", "Nájem", "2026-01-05", min = "12000"))
        val lodger = monthly("2026-07", 10, *Array(6) { "6000" }, party = "Petr Svoboda")
            .map { it.copy(type = TransactionType.DEPOSIT, sourceId = "p", sourceName = "Petr Svoboda", destinationId = "a", destinationName = "a", description = "Nájem pokoj") }
        val result = regular(lodger, rent)
        assertEquals(setOf(RegularSource.SUBSCRIPTION, RegularSource.FOUND), result.payments.map { it.source }.toSet())
        assertEquals(TransactionType.DEPOSIT, result.payments.single { it.source == RegularSource.FOUND }.type)
    }

    @Test
    fun `a subscription nobody has paid for months has ended`() {
        val rent = listOf(subscription("s", "Byt", "2026-01-05", min = "11000"))
        val old = monthly("2026-01", 5, *Array(6) { "11000" }, party = "Jan Hájek", subscriptionId = "s")
        val new = monthly("2026-08", 10, *Array(5) { "13700" }, party = "Petr Dvořák")
        assertAmount("13700", regular(old + new, rent).payments.single().amount)
        // One month without it may be a mistake, and in days nobody has entered it may well be paid.
        val lately = monthly("2026-05", 5, *Array(7) { "11000" }, party = "Jan Hájek", subscriptionId = "s")
        assertEquals(2, regular(lately + new, rent).payments.size)
        assertEquals(1, regular(old, rent).payments.size)
    }

    @Test
    fun `a new payment is not lost behind an old subscription of the same name`() {
        // The user has moved: the old rent ended, the new one is called the same.
        val rent = monthly("2026-08", 5, *Array(5) { "15000" }, party = "Nový pronajímatel").map { it.copy(description = "Nájem") }
        for (old in listOf(subscription("s", "Nájem", "2024-01-05", min = "12000", active = false), subscription("s", "Nájem", "2024-01-05", min = "12000", endDate = "2026-07-31"))) {
            assertAmount("15000", regular(rent, listOf(old)).payments.single().amount)
        }
    }

    @Test
    fun `a second contract of the same company is another payment`() {
        val internet = listOf(subscription("s", "Vodafone", "2024-01-12", min = "499"))
        val linked = monthly("2026-01", 12, *Array(12) { "499" }, party = "Vodafone", subscriptionId = "s")
        val mobile = monthly("2026-01", 20, *Array(12) { "799" }, party = "Vodafone")
        assertEquals(setOf("499", "799"), regular(linked + mobile, internet).payments.map { it.amount.toPlainString() }.toSet())
    }

    @Test
    fun `a subscription whose payments come from another name now has one price`() {
        // Linked under the old name of the merchant until August; the rule does not know the new one.
        val netflix = listOf(subscription("s", "Netflix", "2024-01-05"))
        val paid = monthly("2026-01", 5, *Array(8) { "199" }, party = "Netflix International B.V.", subscriptionId = "s") +
            monthly("2026-09", 5, *Array(4) { "239" }, party = "NETFLIX.COM")
        val payment = regular(paid, netflix).payments.single()
        assertEquals(RegularSource.SUBSCRIPTION, payment.source)
        assertAmount("239", payment.amount)
        assertEquals(listOf("2027-01-05", "2027-02-05"), payment.days())
    }

    @Test
    fun `a subscription nobody linked gets the price, the day and the account of its payments`() {
        val netflix = listOf(subscription("s", "Netflix", "2024-01-01"))
        val paid = monthly("2026-08", 12, *Array(5) { "259" }, party = "NETFLIX.COM").map { it.copy(sourceId = "b") }
        val payment = regular(paid, netflix).payments.single()
        assertEquals(RegularSource.SUBSCRIPTION to "b", payment.source to payment.sourceId)
        assertAmount("259", payment.amount)
        assertEquals(listOf("2027-01-12", "2027-02-12"), payment.days())
        // It comes eleven days after the day it says, so it is not missing before.
        val coffee = entry("2027-01-10", "65", "Coffee", account = "b")
        val monitor = paymentMonitor(regular(paid + coffee, netflix, asOf = day("2027-01-10")), netflix, emptySet(), CZK)
        assertEquals(emptyList<MissingItem>(), monitor.missing)
        // Abroad the price of the subscription is in another currency.
        val euros = netflix.map { it.copy(currency = EUR, amountMin = big("10"), amountMax = big("10")) }
        assertEquals(listOf(RegularSource.SUBSCRIPTION), regular(paid, euros).payments.map { it.source })
    }

    @Test
    fun `a recurring transaction replaces the series it makes, not all payments of its payee`() {
        val rent = monthly("2026-08", 5, *Array(5) { "8000" }, party = "Landlord")
        val single = entry("2026-12-20", "500", "Landlord")
        val running = regular(rent + single, recurrences = listOf(recurrence("r", "Rent", "8000", 5, party = "Landlord")))
        assertEquals(listOf(RegularSource.RECURRENCE), running.payments.map { it.source })
        assertFalse(running.covers(single), "a key the landlord had made is no rent")
        assertTrue(running.covers(rent.first()))
        val paused = regular(rent.take(1), recurrences = listOf(recurrence("r", "Rent", "8000", 5, party = "Landlord", active = false)))
        assertEquals(emptyList<RegularPayment>(), paused.payments)
        assertTrue(paused.covers(rent.first()))
        // The energies go to the landlord too, on the same day.
        val energies = monthly("2026-08", 5, *Array(5) { "3500" }, party = "Landlord")
        val both = regular(rent + energies, recurrences = listOf(recurrence("r", "Rent", "8000", 5, party = "Landlord")))
        assertEquals(listOf("8000", "3500"), both.payments.map { it.amount.toPlainString() })
    }

    @Test
    fun `a recurring transaction for quite another price still makes the only payment of its payee`() {
        // The energies have doubled and more; the user has written it down for the next one.
        val energies = monthly("2026-08", 5, *Array(5) { "1500" }, party = "Energy")
        val dearer = recurrence("r", "Energy", "3900", 5)
        assertEquals(listOf(RegularSource.RECURRENCE), regular(energies, recurrences = listOf(dearer)).payments.map { it.source })
        // A new contract there has made nothing yet, so it is another one.
        val new = recurrence("r", "Gas", "3900", 5, party = "Energy", firstDate = "2027-01-05")
        assertEquals(2, regular(energies, recurrences = listOf(new)).payments.size)
    }

    @Test
    fun `a recurring transaction with an old price costs what was paid last`() {
        val rent = monthly("2026-08", 5, "8000", "8000", "9500", "9500", "9500", party = "Landlord")
        fun amount(price: String) = regular(rent, recurrences = listOf(recurrence("r", "Rent", price, 5, party = "Landlord"))).payments.single().amount
        assertAmount("9500", amount("8000"))
        // Nobody has paid that yet: it is the price from January.
        assertAmount("9900", amount("9900"))
    }

    @Test
    fun `the payments of a recurring transaction are not mistaken for another contract there`() {
        // Two numbers for one price on two days make no series, a third one does.
        val paid = monthly("2026-08", 20, *Array(5) { "819" }, party = "Operator") + monthly("2026-08", 25, *Array(5) { "819" }, party = "Operator") +
            monthly("2026-08", 25, *Array(5) { "660" }, party = "Operator")
        val result = regular(paid.map { if (it.date.isAfter(TODAY)) it.copy(date = TODAY) else it }, recurrences = listOf(recurrence("r", "Mobile", "819", 20, party = "Operator")))
        assertEquals(listOf("819", "660"), result.payments.map { it.amount.toPlainString() })
    }

    @Test
    fun `cash is no payee a recurring transaction would know`() {
        val cash = "Cash account"
        val pocketMoney = recurrence("r", "Pocket money", "500", 1, party = cash, active = false)
        val market = entry("2026-12-20", "500", cash, description = "Market")
        val given = entry("2026-12-01", "500", cash, description = "Pocket money")
        val regular = regular(listOf(market, given), recurrences = listOf(pocketMoney))
        assertFalse(regular.covers(market))
        assertTrue(regular.covers(given))
    }

    @Test
    fun `other purchases in the shop of a recurring transaction are usual spending`() {
        val prime = recurrence("r", "Prime", "79", 12, party = "Amazon", active = false)
        // It was dearer in November, and a book cost about as much on another day.
        val paid = monthly("2026-09", 12, "79", "79", "99", party = "Amazon")
        val book = entry("2026-11-27", "99", "Amazon")
        val late = entry("2026-12-16", "79", "Amazon")
        val regular = regular(paid + book + late, recurrences = listOf(prime))
        assertTrue((paid + late).all(regular::covers))
        assertFalse(regular.covers(book))
    }

    private val rentRecurrence = recurrence("r", "Nájem", "12000", 5, party = "Jan Novák")

    @Test
    fun `a subscription and the recurring transaction that pays it are one payment`() {
        val paid = monthly("2026-08", 5, *Array(5) { "12000" }, party = "Jan Novák")
        val linked = paid.map { it.copy(subscriptionId = "s") }
        for (day in listOf("2026-01-05", "2026-01-01", "2026-01-15")) {
            val subscription = listOf(subscription("s", "Bydlení", day, min = "12000"))
            val payment = regular(linked, subscription, listOf(rentRecurrence)).payments.single()
            assertEquals(RegularSource.RECURRENCE, payment.source, day)
            assertEquals(setOf("s"), payment.subscriptionIds)
        }
        // Nothing is linked yet: the name says it.
        val named = listOf(subscription("s", "Nájem", "2026-01-05", min = "12000"))
        assertEquals(1, regular(emptyList(), named, listOf(rentRecurrence)).payments.size)
        assertEquals(1, regular(paid, named, listOf(rentRecurrence)).payments.size)
    }

    @Test
    fun `until a recurring transaction begins the payment comes as it did`() {
        val rent = listOf(subscription("s", "Nájem", "2026-01-05", min = "12000"))
        val linked = monthly("2026-08", 5, *Array(5) { "12000" }, party = "Jan Novák", subscriptionId = "s")
        val dearer = recurrence("r", "Nájem", "12500", 5, party = "Jan Novák", firstDate = "2027-03-05")
        for ((paid, subscriptions) in listOf(linked to rent, linked.map { it.copy(subscriptionId = null) } to emptyList())) {
            val payment = regular(paid, subscriptions, listOf(dearer), until = day("2027-04-10")).payments.single()
            assertEquals(listOf("2027-01-05", "2027-02-05", "2027-03-05", "2027-04-05"), payment.days())
            // It has run already and the user has put it off.
            val later = regular(paid, subscriptions, listOf(dearer.copy(latestDate = day("2026-12-05"))), until = day("2027-04-10")).payments.single()
            assertEquals(listOf("2027-03-05", "2027-04-05"), later.days())
        }
    }

    @Test
    fun `an income entered by hand is the one that comes, whatever the day`() {
        val salary = listOf("41200", "43900", "42300", "42800", "42300")
            .mapIndexed { i, amount -> entry("2026-%02d-12".format(8 + i), amount, "Employer", TransactionType.DEPOSIT) }
        val entered = recurrence("r", "Salary", "33000", 27, party = "Employer", type = TransactionType.DEPOSIT, firstDate = "2026-12-27")
        assertEquals(listOf(RegularSource.RECURRENCE), regular(salary, recurrences = listOf(entered)).payments.map { it.source })
    }

    @Test
    fun `a subscription and a recurring transaction of two contracts stay two`() {
        val house = listOf(subscription("s", "Pojištění domu", "2026-01-05", min = "1000"))
        val car = recurrence("r", "Pojištění auta", "1000", 5, party = "Pojišťovna")
        val linked = monthly("2026-08", 5, *Array(5) { "1000" }, party = "Pojišťovna", subscriptionId = "s")
        // The same company, day and price, and both are paid every month.
        val both = regular(linked + monthly("2026-08", 5, *Array(5) { "1000" }, party = "Pojišťovna"), house, listOf(car))
        assertEquals(setOf(RegularSource.RECURRENCE, RegularSource.SUBSCRIPTION), both.payments.map { it.source }.toSet())
        assertEquals(2, both.payments.size)
        // Another price, another frequency, another company.
        assertEquals(2, regular(linked, house, listOf(recurrence("r", "Auto", "2500", 5, party = "Pojišťovna"))).payments.size)
        assertEquals(2, regular(linked, listOf(subscription("s", "Pojištění domu", "2026-01-05", min = "1000", frequency = "yearly")), listOf(car)).payments.size)
        assertEquals(2, regular(linked, house, listOf(recurrence("r", "Auto", "1000", 5, party = "Jiná"))).payments.size)
        // One recurring transaction pays one of two.
        val two = house + subscription("t", "Pojištění chaty", "2026-01-05", min = "1000")
        val chalet = monthly("2026-08", 5, *Array(5) { "1000" }, party = "Pojišťovna", subscriptionId = "t")
        assertEquals(2, regular(linked + chalet, two, listOf(car)).payments.size)
    }

    @Test
    fun `the parts of one payment are one payment`() {
        fun housing(subscriptionId: String?, servicesTo: String) = monthly("2026-08", 5, *Array(5) { "12000" }, party = "Landlord").flatMap { rent ->
            listOf(rent.copy(subscriptionId = subscriptionId), entry(rent.date.toString(), "3000", servicesTo, groupId = rent.groupId, subscriptionId = subscriptionId))
        }
        val subscription = listOf(subscription("s", "Housing", "2026-01-05", min = "15000"))
        // What is linked to one subscription belongs together whoever gets it.
        val linked = housing("s", "Services")
        val result = regular(linked, subscription)
        assertAmount("15000", result.payments.single().amount)
        assertTrue(linked.all(result::covers))
        val unlinked = housing(null, "Landlord")
        assertAmount("15000", regular(unlinked).payments.single().amount)
        assertTrue(unlinked.all(regular(unlinked)::covers))
        // Two payees are two payments.
        assertEquals(setOf("12000", "3000"), regular(housing(null, "Services")).payments.map { it.amount.toPlainString() }.toSet())
    }

    @Test
    fun `a purchase on the bill is no new price of it`() {
        // A phone in December, on the first bill, and two rents at once.
        fun bills(extraIn: Int, extra: String) = monthly("2026-08", 12, *Array(5) { "500" }, party = "Operator")
            .flatMapIndexed { i, bill -> listOfNotNull(bill, entry(bill.date.toString(), extra, "Operator", groupId = bill.groupId).takeIf { i == extraIn }) }
        for ((month, extra) in listOf(4 to "5000", 0 to "5000", 2 to "700")) {
            val found = regular(bills(month, extra)).found.single()
            assertAmount("500", found.expected)
            assertEquals(null, found.priceChange)
        }
    }

    @Test
    fun `contracts paid at once stay contracts`() {
        val at = listOf("943" to "Car", "1200" to "House")
        val paid = monthly("2026-08", 5, *Array(5) { "943" }, party = "Insurer").flatMap { car ->
            listOf(car, entry(car.date.toString(), "1200", "Insurer", groupId = car.groupId))
        }
        fun prices(subscriptions: List<Subscription>, recurrences: List<Recurrence>) =
            regular(paid, subscriptions, recurrences).payments.map { it.amount.toPlainString() }.toSet()
        // One of them is kept as a recurring transaction, or both as subscriptions nobody has linked.
        assertEquals(setOf("943", "1200"), prices(emptyList(), listOf(recurrence("r", "Car", "943", 5, party = "Insurer"))))
        assertEquals(setOf("943", "1200"), prices(at.map { (price, name) -> subscription(name, name, "2026-01-05", min = price) }, emptyList()))
        assertAmount("2143", regular(paid).payments.single().amount)
    }

    @Test
    fun `an exchange that changes keeps its other currency`() {
        fun exchanges(vararg euros: String) = euros.mapIndexed { i, amount ->
            entry("2026-%02d-05".format(8 + i), amount, type = TransactionType.TRANSFER, currency = EUR)
                .copy(sourceId = "e", sourceName = "e", destinationId = "a", destinationName = "a", foreignAmount = big(amount) * big("25"), foreignCurrency = CZK)
        }
        fun arrives(vararg euros: String) = regular(exchanges(*euros)).payments.single().effect(setOf("a"), CZK)
        assertAmount("37500", arrives("1400", "1500", "1600", "1450", "1500"))
        // The last one is not what is expected: it costs as much as when it was that, else by the last rate.
        assertAmount("37500", arrives("1400", "1500", "1400", "1500", "1600"))
    }

    private fun salary(vararg amounts: String) =
        amounts.mapIndexed { i, amount -> entry("2026-%02d-10".format(13 - amounts.size + i), amount, "Employer", TransactionType.DEPOSIT) }

    @Test
    fun `one unusual payment is no new price of a recurring transaction and no second payment`() {
        val wage = recurrence("r", "Salary", "40000", 10, party = "Employer", type = TransactionType.DEPOSIT)
        for (december in listOf("65000", "85000")) {
            val payment = regular(salary("40000", "40000", "40000", "40000", "40000", december), recurrences = listOf(wage)).payments.single()
            assertAmount("40000", payment.amount)
        }
        // A settlement of the energies, more than twice as much.
        val energies = monthly("2026-07", 15, "1500", "1500", "1500", "1500", "1500", "3600", party = "Energy")
        assertAmount("1500", regular(energies, recurrences = listOf(recurrence("r", "Energy", "1500", 15))).payments.single().amount)
    }

    @Test
    fun `a payment goes on when its subscription is no longer paid`() {
        val coffee = shopping("2026-12-22")
        // More than twice the price, so the rule does not link it and nobody else takes it for the same.
        val linked = monthly("2026-01", 15, *Array(8) { "1500" }, party = "Energy", subscriptionId = "s")
        val dearer = monthly("2026-09", 15, *Array(4) { "3400" }, party = "Energy")
        val advances = listOf(subscription("s", "Elektřina", "2026-01-15", min = "1500"))
        assertEquals(listOf("3400"), regular(linked + dearer + coffee, advances).payments.map { it.amount.toPlainString() })
        // The new landlord is not found before the third payment: until then the old rent is still the better guess.
        val old = monthly("2026-01", 5, *Array(10) { "12000" }, party = "Jan Hájek", subscriptionId = "s")
        val new = monthly("2026-11", 1, "13700", "13700", party = "Petr Dvořák") + entry("2027-01-01", "13700", "Petr Dvořák")
        val rent = listOf(subscription("s", "Byt", "2026-01-05", min = "12000"))
        assertEquals(listOf("12000"), regular(old + new.take(2) + coffee, rent).payments.map { it.amount.toPlainString() })
        assertEquals(listOf("13700"), regular(old + new + shopping("2027-01-20"), rent, asOf = day("2027-01-20")).payments.map { it.amount.toPlainString() })
    }

    @Test
    fun `a recurring transaction for several payees stands for what each of them gets`() {
        val paid = monthly("2026-05", 5, *Array(8) { "12000" }, party = "Jan Novák").flatMap { rent ->
            listOf(rent, entry(rent.date.toString(), "3500", "SVJ Lipová", groupId = rent.groupId))
        }
        val housing = recurrence("r", "Bydlení", "12000", 5, party = "Jan Novák").let { one ->
            val rent = one.transactions.single()
            one.copy(transactions = listOf(rent, rent.copy(id = "2", amount = big("3500"), destinationId = "p:SVJ Lipová", destinationName = "SVJ Lipová")))
        }
        assertEquals(listOf("15500"), regular(paid, recurrences = listOf(housing)).payments.map { it.amount.toPlainString() })
        assertTrue(paid.all(regular(paid, recurrences = listOf(housing))::covers))
    }

    @Test
    fun `two yearly contracts at one company are both paid though it was long ago`() {
        val octavia = listOf(subscription("s", "Octavia", "2025-03-05", min = "6000", frequency = "yearly"))
        val fabia = recurrence("r", "Fabia", "5000", 12, party = "Allianz").let { it.copy(repetitions = listOf(it.repetitions.single().copy(type = RepetitionType.YEARLY, moment = "2025-03-12"))) }
        val paid = listOf(entry("2026-03-05", "6000", "Allianz", subscriptionId = "s"), entry("2026-03-12", "5000", "Allianz"))
        assertEquals(setOf("6000", "5000"), regular(paid, octavia, listOf(fabia)).payments.map { it.amount.toPlainString() }.toSet())
    }

    @Test
    fun `a recurring transaction that has made nothing is the only payment of its payee`() {
        // An old guess of the advance, on another day too.
        val paid = monthly("2026-01", 15, *Array(12) { "2500" }, party = "E.ON")
        assertEquals(1, regular(paid, recurrences = listOf(recurrence("r", "Elektřina", "2000", 5, party = "E.ON"))).payments.size)
    }

    @Test
    fun `splits that go on together are the new price`() {
        // Until June the rent alone, since July with the services in the same transaction.
        fun rent(subscriptionId: String?) = monthly("2026-01", 5, *Array(12) { "12000" }, party = "Jan Novák", subscriptionId = subscriptionId)
            .flatMapIndexed { i, one -> listOfNotNull(one, entry(one.date.toString(), "3500", "Jan Novák", groupId = one.groupId, subscriptionId = subscriptionId).takeIf { i >= 6 }) }
        assertAmount("15500", regular(rent("s"), listOf(subscription("s", "Nájem", "2026-01-05", min = "15500"))).payments.single().amount)
        assertAmount("15500", regular(rent(null), recurrences = listOf(recurrence("r", "Nájem", "15500", 5, party = "Jan Novák"))).payments.single().amount)
        // A phone on a linked bill is no payment of the subscription.
        val bills = monthly("2026-01", 12, *Array(12) { "500" }, party = "Vodafone", subscriptionId = "s")
        val phone = entry("2026-12-12", "5000", "Vodafone", groupId = bills.last().groupId, subscriptionId = "s")
        val result = regular(bills + phone, listOf(subscription("s", "Mobil", "2026-01-12", min = "500")))
        assertAmount("500", result.payments.single().amount)
        assertFalse(result.covers(phone))
    }

    @Test
    fun `a part the rule no longer links still belongs to the payment`() {
        val phone = listOf(subscription("s", "Telefon a internet", "2026-01-12", min = "449"))
        // The rule takes only the old price of a split: since [from] it leaves out the first one, which costs [dearer] then.
        fun bills(from: Int, dearer: String, party: String = "Operator") = monthly("2026-01", 12, *Array(12) { "300" }, party = party).flatMapIndexed { i, call ->
            val first = if (i + 1 < from) call.copy(subscriptionId = "s") else call.copy(amount = big(dearer))
            listOf(first, entry(call.date.toString(), "149", "Operator", groupId = call.groupId, subscriptionId = "s"))
        }
        for ((from, dearer, whole) in listOf(Triple(12, "300", "449"), Triple(10, "300", "449"), Triple(10, "350", "499"), Triple(3, "300", "449"))) {
            val paid = bills(from, dearer)
            val result = regular(paid, phone)
            assertAmount(whole, result.payments.single().amount)
            assertTrue(paid.all(result::covers))
            val changes = paymentMonitor(result, phone, emptySet(), CZK).changes
            assertEquals(if (whole == "449") emptyList() else listOf("449 to 499"), changes.map { "${it.change.old.toPlainString()} to ${it.change.new.toPlainString()}" })
        }
        // It was always for somebody else, or costs quite another price: that is another purchase on the bill.
        val gift = bills(13, "300").let { it.dropLast(2) + it.last().copy(amount = big("449")) + entry("2026-12-12", "300", "Shop", groupId = it.last().groupId) }
        assertFalse(regular(gift, phone).covers(gift.last()))
        val cover = bills(13, "300").let { it + entry("2026-12-12", "290", "Operator", groupId = it.last().groupId) }
        assertAmount("449", regular(cover, phone).payments.single().amount)
        assertFalse(regular(cover, phone).covers(cover.last()))
    }

    @Test
    fun `parts for two payees are one payment also when the rule links none of them any more`() {
        val housing = listOf(subscription("s", "Bydlení", "2026-01-05", min = "15000"))
        // The services got dearer first, then the rent.
        for ((servicesFrom, rentFrom) in listOf(11 to 11, 7 to 11, 9 to 9)) {
            val paid = monthly("2026-01", 5, *Array(12) { "12000" }, party = "Jan Novák").flatMapIndexed { i, rent ->
                listOf(
                    if (i + 1 < rentFrom) rent.copy(subscriptionId = "s") else rent.copy(amount = big("13000")),
                    entry(rent.date.toString(), if (i + 1 < servicesFrom) "3000" else "3500", "SVJ Lipová", groupId = rent.groupId, subscriptionId = "s".takeIf { i + 1 < servicesFrom }),
                )
            }
            val result = regular(paid, housing)
            assertEquals(listOf("16500"), result.payments.map { it.amount.toPlainString() }, "$servicesFrom, $rentFrom")
            assertTrue(paid.all(result::covers))
            // Another flat of the same landlord in the same house, paid later in the month, is something else.
            val second = monthly("2026-06", 20, *Array(7) { "9000" }, party = "Jan Novák")
                .flatMap { rent -> listOf(rent, entry(rent.date.toString(), "2500", "SVJ Lipová", groupId = rent.groupId)) }
            assertEquals(listOf("16500", "2500", "9000"), regular(paid + second, housing).payments.map { it.amount.toPlainString() }.sorted())
        }
    }

    @Test
    fun `a part the user keeps by itself is no part of the subscription any more`() {
        val phone = subscription("s", "Telefon", "2026-01-12", min = "449")
        val paid = monthly("2026-01", 12, *Array(12) { "300" }, party = "Operator").flatMapIndexed { i, call ->
            listOf(call.copy(subscriptionId = "s".takeIf { i < 9 }), entry(call.date.toString(), "149", "Operator", groupId = call.groupId, subscriptionId = "s"))
        }
        val calls = subscription("t", "Volání", "2026-10-12", min = "300")
        for (result in listOf(regular(paid, listOf(phone, calls)), regular(paid, listOf(phone), listOf(recurrence("r", "Volání", "300", 12, party = "Operator"))))) {
            assertEquals(listOf("149", "300"), result.payments.map { it.amount.toPlainString() }.sorted())
        }
        // One that was switched off keeps nothing.
        val off = recurrence("r", "Volání", "300", 12, party = "Operator", active = false)
        assertEquals(listOf("449"), regular(paid, listOf(phone), listOf(off)).payments.map { it.amount.toPlainString() })
    }

    /** One transaction on the 12th of each month of 2026 with the splits [of] it: whom, how much and the linked subscription. */
    private fun bills(day: Int = 12, of: (Int) -> List<Triple<String, String, String?>>) = (1..12).flatMap { month ->
        of(month).map { (party, amount, link) -> entry("2026-%02d-%02d".format(month, day), amount, party, groupId = "$day/$month", subscriptionId = link) }
    }

    private fun mobile(price: String) = subscription("s", "Mobil", "2026-01-12", min = price)

    @Test
    fun `another service on the bill does not take the place of a part that has ended`() {
        val internet = subscription("t", "Internet", "2026-01-12", min = "450")
        for (end in listOf(9, 11, 12)) {
            // The instalment ends; the television was always there and nobody has linked it, or the internet gets dearer.
            fun phone(month: Int) = listOfNotNull(Triple("O2", "500", "s"), Triple("O2", "400", "s").takeIf { month < end })
            val television = regular(bills { phone(it) + Triple("O2", "450", null) }, listOf(mobile("900")))
            assertEquals(listOf("450", "500"), prices(television), "television, $end")
            val dearer = regular(bills { phone(it) + if (it < end) Triple("O2", "450", "t") else Triple("O2", "499", null) }, listOf(mobile("900"), internet))
            assertEquals(listOf("499", "500"), prices(dearer), "internet, $end")
            assertEquals(emptyList<MissingItem>(), paymentMonitor(dearer, listOf(mobile("900"), internet), emptySet(), CZK).missing)
        }
        // A part of the first subscription has its own one since July.
        val apart = bills { listOf(Triple("O2", "451", "s"), Triple("O2", if (it < 11) "175" else "204", if (it < 7) "s" else "t".takeIf { _ -> it < 11 })) }
        assertEquals(listOf("204", "451"), prices(regular(apart, listOf(mobile("626"), subscription("t", "Internet", "2026-07-12", min = "175")))))
    }

    @Test
    fun `a second flat with the same payees is another payment`() {
        val flat = subscription("s", "Byt", "2026-01-12", min = "12000")
        val first = bills { listOf(Triple("Banka", "9000", "s"), Triple("SVJ", "3000", "s")) }
        for (day in listOf(5, 12, 20)) for ((loan, services) in listOf("9000" to "3000", "9100" to "2950")) {
            val second = bills(day) { listOf(Triple("Banka", loan, null), Triple("SVJ", services, null)) }.map { it.copy(groupId = "second ${it.groupId}") }
            val result = regular(first + second, listOf(flat))
            assertEquals(listOf("12000", services, loan).sorted(), prices(result), "on the $day")
            assertTrue(second.all(result::covers))
        }
        // Kept as two subscriptions whose links are both lost in one month.
        val two = listOf(flat, subscription("t", "Hypotéka 2", "2026-01-05", min = "9400"), subscription("u", "SVJ 2", "2026-01-05", min = "2500"))
        val lost = bills(5) { if (it < 12) listOf(Triple("Banka", "9400", "t"), Triple("SVJ", "2500", "u")) else listOf(Triple("Banka", "9700", null), Triple("SVJ", "2700", null)) }
        assertEquals(listOf("12000", "2700", "9700"), prices(regular(first + lost, two)))
    }

    @Test
    fun `a payment without any link is known by its parts`() {
        val housing = subscription("s", "Bydlení", "2026-01-12", min = "11900")
        for (lost in listOf(9, 11, 12)) {
            // Another part is the largest one now.
            val swapped = bills { if (it < lost) listOf(Triple("Jan Novák", "6000", "s"), Triple("Družstvo", "5900", "s")) else listOf(Triple("Jan Novák", "6100", null), Triple("Družstvo", "6300", null)) }
            val result = regular(swapped, listOf(housing))
            assertEquals(listOf("12400"), prices(result), "since $lost")
            assertTrue(swapped.all(result::covers))
        }
        // A phone for about as much as both parts together, and a part that is new.
        val phone = bills { listOfNotNull(Triple("O2", "700", "s"), Triple("O2", "450", "s".takeIf { _ -> it < 6 }), Triple("O2", "550", "s".takeIf { _ -> it < 6 }), Triple("O2", "1000", null).takeIf { _ -> it == 12 }) }
        assertEquals(listOf("1700"), prices(regular(phone, listOf(mobile("1700")))))
        val added = bills { listOfNotNull(Triple("O2", "500", "s"), Triple("O2", if (it < 7) "200" else "230", "s".takeIf { _ -> it < 7 }), Triple("O2", "300", "s").takeIf { _ -> it > 10 }) }
        assertEquals(listOf("1030"), prices(regular(added, listOf(mobile("700")))))
    }

    @Test
    fun `other payments to the payees of a bill are not the bill`() {
        // The television is paid alone three days sooner; until the bill comes it is still expected.
        val television = (1..12).map { entry("2026-%02d-09".format(it), "320", "O2") }
        val phone = bills { listOf(Triple("O2", "500", "s"), Triple("O2", "300", "s")) }
        for (today in listOf("2026-12-09", "2026-12-11")) {
            val result = regular((phone + television).upTo(day(today)) + shopping(today), listOf(mobile("800")), asOf = day(today))
            assertEquals(listOf("320", "800"), prices(result), today)
            assertEquals("2026-12-12", result.payments.first { it.amount.compareTo(big("800")) == 0 }.days().first())
        }
        val dearer = bills { listOf("500" to "560", "300" to "340").map { (old, new) -> Triple("O2", if (it < 10) old else new, "s".takeIf { _ -> it < 10 }) } }
        assertEquals(listOf("320", "900"), prices(regular(dearer + television, listOf(mobile("800")))))
        // Energy more than doubles: all of it is the new price, not only the water.
        val energy = bills { if (it < 10) listOf(Triple("Innogy", "2000", "s"), Triple("Innogy", "1500", "s")) else listOf(Triple("Innogy", "4200", null), Triple("Innogy", "1600", null)) }
        assertEquals(listOf("5800"), prices(regular(energy, listOf(mobile("3500")))))
        // The third card of the same tariff is new on the bill in December.
        val cards = bills { listOfNotNull(Triple("O2", "300", "s"), Triple("O2", "300", "s"), Triple("O2", "300", null).takeIf { _ -> it == 12 }) }
        assertEquals(listOf("600"), prices(regular(cards, listOf(mobile("600")))))
        // Two services on one bill, both without a link since October: what costs the same is the same.
        val mobiles = bills { month ->
            listOf("500" to "s", (if (month < 10) "300" else "350") to "s", "320" to "t").map { (price, link) -> Triple("O2", price, link.takeIf { month < 10 }) }
        }
        assertEquals(listOf("320", "850"), prices(regular(mobiles, listOf(mobile("800"), subscription("t", "Televize", "2026-01-12", min = "320")))))
    }

    @Test
    fun `two contracts in parts a few days apart are not mixed up`() {
        val both = listOf(subscription("s", "Auto", "2026-01-11", min = "1050"), subscription("t", "Dům", "2026-01-10", min = "1140"))
        fun paid(day: Int, id: String, old: List<String>, new: List<String>) = bills(day) { month ->
            (if (month < 10) old else new).map { Triple("Kooperativa", it, id.takeIf { month < 10 }) }
        }
        val car = paid(11, "s", listOf("600", "450"), listOf("660", "500"))
        val house = paid(10, "t", listOf("640", "500"), listOf("740", "560"))
        val result = regular(car + house, both)
        assertEquals(listOf("1160", "1300"), prices(result))
        assertEquals(emptyList<MissingItem>(), paymentMonitor(result, both, emptySet(), CZK).missing)
    }

    @Test
    fun `a part that does not come one month is not forgotten`() {
        val home = subscription("s", "Bydlení", "2026-01-12", min = "15000")
        for (isLinked in listOf(true, false)) for (without in 10..11) {
            // Since September the loan costs more, and in one month it is not on the bill.
            val paid = bills {
                val link = "s".takeIf { _ -> it < 9 }
                listOfNotNull(Triple("Banka", if (it < 9) "12000" else "12600", link).takeIf { _ -> it != without }, Triple("SVJ", if (it < 9) "3000" else "3300", if (isLinked) "s" else link))
            }
            val result = regular(paid, listOf(home))
            assertTrue(paid.filter { it.date.monthValue != without }.all(result::covers), "$isLinked, $without")
            assertEquals(listOf("15900"), result.paymentsOf("s").all.takeLast(1).map { it.amount.toPlainString() })
            // Right after a payment of the rest the middle one of the last payments is expected, as when all of them are linked.
            assertEquals(listOf(if (isLinked && without == 11) "15000" else "15900"), prices(result), "$isLinked, $without")
        }
    }

    @Test
    fun `a recurring transaction for the whole does not keep its parts apart`() {
        val rent = subscription("s", "Nájem", "2026-01-12", min = "13000")
        val paid = bills { listOf(Triple("Jan Novák", if (it < 7) "10000" else "11500", "s".takeIf { _ -> it < 7 }), Triple("Jan Novák", if (it < 9) "3000" else "3400", "s".takeIf { _ -> it < 7 })) }
        val one = recurrence("r", "Nájem", "11500", 12, party = "Jan Novák")
        val whole = one.copy(transactions = one.transactions + one.transactions.single().copy(id = "2", amount = big("3400")))
        val result = regular(paid, listOf(rent), listOf(whole))
        assertEquals(listOf("14900"), prices(result))
        assertEquals(emptyList<MissingItem>(), paymentMonitor(result, listOf(rent), emptySet(), CZK).missing)
    }

    @Test
    fun `a price like that of the whole before is no purchase beside it`() {
        // The larger part alone costs now what both did.
        val paid = bills { if (it < 12) listOf(Triple("Banka", "12000", "s"), Triple("Banka", "500", "s")) else listOf(Triple("Banka", "12550", null), Triple("Banka", "520", null)) }
        assertEquals(listOf("13070"), prices(regular(paid, listOf(subscription("s", "Hypotéka", "2026-01-12", min = "12500")))))
    }

    @Test
    fun `nothing changes when no link is missing`() {
        val home = subscription("s", "Bydlení", "2026-01-12", min = "10800")
        fun of(day: String, vararg changed: Pair<Int, List<Triple<String, String, String?>>>, usual: (Int) -> List<Triple<String, String, String?>>): List<String> {
            val all = bills { month -> changed.toMap()[month] ?: usual(month) }
            return prices(regular(all.filter { !it.date.isAfter(day(day)) } + shopping(day), listOf(home), asOf = day(day)))
        }
        fun bill(vararg splits: Pair<String, String?>) = splits.map { (price, link) -> Triple("Pronajímatel", price, link) }
        // Water is on every bill too and nobody has linked it; in November it costs what the electricity did before.
        val november = 11 to bill("9000" to "s", "1900" to "s", "1810" to null)
        val december = 12 to bill("9000" to "s", "1950" to "s", "1900" to null)
        assertTrue("10950" in of("2026-12-20", november, december) { bill("9000" to "s", "1800" to "s", "2000" to null) })
        // Calls were once dear enough for the range of the rule.
        val september = 9 to bill("800" to "s", "520" to "s")
        assertEquals(listOf("330", "800"), of("2026-12-20", september) { bill("800" to "s", "330" to null) })
        // The water is paid every third month, the energy each time.
        val energy = of("2026-11-20", 10 to bill("9000" to "s", "1500" to "s", "2300" to null), 11 to bill("9000" to "s", "1700" to null)) {
            if (it % 3 == 1) bill("9000" to "s", "1500" to "s", "1900" to null) else bill("9000" to "s", "1900" to null)
        }
        assertTrue("9000" in energy, "$energy")
        // Everything goes up by the same step.
        val steps = bills { if (it < 11) bill("500" to "s", "450" to "s", "400" to "t") else bill("550" to "s", "500" to "s", "450" to null) }
        assertEquals(listOf("1050", "450"), prices(regular(steps, listOf(home, subscription("t", "Kroužek", "2026-01-12", min = "400")))))
    }

    @Test
    fun `a second contract entered ahead does not take the place of the first`() {
        val jana = listOf(subscription("s", "SIM Jana", "2026-01-10", min = "449"))
        val linked = monthly("2026-01", 10, *Array(12) { "449" }, party = "T-Mobile", subscriptionId = "s")
        val petr = recurrence("r", "SIM Petr", "399", 12, party = "T-Mobile", firstDate = "2027-01-12")
        assertEquals(setOf("449", "399"), regular(linked, jana, listOf(petr)).payments.map { it.amount.toPlainString() }.toSet())
    }

    @Test
    fun `a subscription paid in the second half of the month is due then`() {
        val rent = monthly("2026-05", 18, *Array(8) { "12000" }, party = "Jan Novák").map { it.copy(description = "Nájem") }
        assertEquals(listOf("2027-01-18", "2027-02-18"), regular(rent, listOf(subscription("s", "Nájem", "2026-01-01", min = "12000"))).payments.single().days())
    }

    @Test
    fun `an income without a payer is what the recurring transaction makes on its days`() {
        val wage = (7..12).map { entry("2026-%02d-10".format(it), "25000", "Cash account", TransactionType.DEPOSIT, description = "Výplata %02d/2026".format(it)) }
        val entered = recurrence("r", "Mzda", "25000", 10, party = "Cash account", type = TransactionType.DEPOSIT)
        assertEquals(1, regular(wage, recurrences = listOf(entered)).payments.size)
    }

    @Test
    fun `two contracts half a month apart are not one every two weeks`() {
        fun half(day: Int, subscriptionId: String? = null) = monthly("2026-03", day, *Array(10) { "1500" }, party = "Skola", subscriptionId = subscriptionId).filter { !it.date.isAfter(TODAY) }
        fun rec(id: String, day: Int) = recurrence(id, "Skola $id", "1500", day, party = "Skola")
        assertEquals(24.0, regular(half(5) + half(20), recurrences = listOf(rec("r", 5), rec("q", 20))).payments.sumOf { it.perYear.toDouble() }, 0.01)
        // Only one of them is kept: the other one is found.
        val one = regular(half(5) + half(20), recurrences = listOf(rec("r", 5))).payments
        assertEquals(listOf(RegularSource.RECURRENCE, RegularSource.FOUND), one.map { it.source })
        assertEquals(listOf("2027-01-20", "2027-02-20"), one.last().days())
        val linked = regular(half(10) + half(26, "s"), listOf(subscription("s", "Kroužek", "2026-01-26", min = "1500")), listOf(rec("r", 10))).payments
        assertEquals(24.0, linked.sumOf { it.perYear.toDouble() }, 0.01)
    }

    @Test
    fun `a subscription switched off after its price rose is over`() {
        val paid = monthly("2026-01", 5, *Array(9) { "300" }, party = "Kabelovka", subscriptionId = "s") + monthly("2026-10", 5, "350", "350", "350", party = "Kabelovka")
        val off = subscription("s", "Kabelovka", "2026-01-05", min = "300", active = false)
        assertEquals(emptyList<RegularPayment>(), regular(paid, listOf(off.copy(updatedOn = day("2026-12-07")))).payments)
        assertAmount("350", regular(paid, listOf(off.copy(updatedOn = day("2026-10-07")))).payments.single().amount)
    }

    private fun RegularPayment.price() = amount.stripTrailingZeros().toPlainString()

    private fun prices(result: RegularPayments) = result.payments.map { it.price() }.sorted()

    @Test
    fun `twice a month on fixed days is two payments a month, not one every two weeks`() {
        fun half(day: Int) = monthly("2026-06", day, *Array(7) { "1500" }, party = "Skola").filter { !it.date.isAfter(TODAY) }
        val both = half(5) + half(20)
        assertEquals(listOf(listOf("2027-01-05", "2027-02-05"), listOf("2027-01-20", "2027-02-20")), regular(both).payments.map { it.days() }.sortedBy { it.first() })
        val adam = subscription("s", "Skola Adam", "2026-01-05", min = "1500")
        val eva = subscription("t", "Skola Eva", "2026-01-20", min = "1500")
        // However they are kept, they are these two.
        for (paid in listOf(both, half(5).map { it.copy(subscriptionId = "s") } + half(20))) {
            assertEquals(24.0, regular(paid, listOf(adam, eva)).payments.sumOf { it.perYear.toDouble() }, 0.01)
            assertEquals(24.0, regular(paid, listOf(adam), listOf(recurrence("r", "Skola Eva", "1500", 20, party = "Skola"))).payments.sumOf { it.perYear.toDouble() }, 0.01)
        }
        // Every two weeks it moves through the month.
        val lessons = (0..9L).map { entry(day("2026-12-18").minusWeeks(2 * it).toString(), "350", "Lekce") }
        assertEquals(26.0, regular(lessons).payments.single().perYear.toDouble())
    }

    @Test
    fun `a subscription known by its name may be due on any day of its period, until its end`() {
        val water = listOf("02-15", "05-15", "08-15", "11-15").map { entry("2026-$it", "2100", "Vodárna Plzeň") }
        val added = subscription("s", "Vodárna", "2026-10-10", min = "2100", frequency = "quarterly")
        assertEquals(listOf(listOf("2027-02-15")), regular(water, listOf(added)).payments.map { it.days() })
        // A bill is never quite the same.
        val moving = water.zip(listOf("2100", "2250", "1980", "2320")) { one, amount -> one.copy(amount = big(amount)) }
        assertEquals(1, regular(moving, listOf(added.copy(amountMin = big("1980"), amountMax = big("1980")))).payments.size)
        val course = monthly("2026-06", 5, *Array(7) { "1200" }, party = "Kurz angličtiny")
        val ending = subscription("s", "Kurz angličtiny", "2026-01-05", min = "1200", endDate = "2027-01-31")
        assertEquals(listOf("2027-01-05"), regular(course, listOf(ending)).payments.single().days())
        assertEquals(emptyList<String>(), regular(course, listOf(ending.copy(endDate = day("2026-12-31")))).payments.flatMap { it.days() })
    }

    @Test
    fun `a linked payment that comes long before the date of its subscription is expected then`() {
        val rent = monthly("2026-05", 20, *Array(8) { "12000" }, party = "Jan Novák", subscriptionId = "s")
        assertEquals(listOf("2027-01-20"), regular(rent, listOf(subscription("s", "Nájem", "2026-01-01", min = "12000")), until = TODAY.plusDays(40)).payments.single().days())
    }

    @Test
    fun `an unlinked subscription is known by the price before the last rise`() {
        val internet = monthly("2026-06", 5, "499", "499", "499", "499", "549", "549", "549", party = "Nordic Telecom")
        assertEquals(listOf("549"), prices(regular(internet, listOf(subscription("s", "Internet domů", "2026-01-05", min = "499")))))
    }

    @Test
    fun `an unlinked subscription that has ended is over also when its price rose`() {
        val netflix = monthly("2026-01", 5, *Array(5) { "199" }) + monthly("2026-06", 5, *Array(7) { "239" })
        val off = subscription("s", "Netflix", "2026-01-05", active = false).copy(updatedOn = day("2026-12-08"))
        assertEquals(emptyList<String>(), prices(regular(netflix, listOf(off))))
        assertEquals(emptyList<String>(), prices(regular(netflix, listOf(off.copy(active = true, endDate = day("2026-12-08"))))))
    }

    @Test
    fun `an income is raised when it comes twice, a bonus comes once`() {
        assertEquals(listOf("40000"), prices(regular(salary("40000", "40000", "40000", "40000", "80000"))))
        assertEquals(listOf("80000"), prices(regular(salary("40000", "40000", "40000", "80000", "80000"))))
        // A few percent are a raise.
        assertEquals(listOf("42000"), prices(regular(salary("40000", "40000", "40000", "40000", "42000"))))
    }

    @Test
    fun `an income for cash that is about as much as the recurring transaction is the same one`() {
        val wage = (7..12).map { entry("2026-%02d-10".format(it), "27000", "Cash account", TransactionType.DEPOSIT, description = "Výplata $it") }
        assertEquals(1, regular(wage, recurrences = listOf(recurrence("r", "Mzda", "25000", 10, party = "Cash account", type = TransactionType.DEPOSIT))).payments.size)
    }

    @Test
    fun `two contracts at one company are told by what was paid for each`() {
        // The recurring transaction has a new price for January, near that of the other contract.
        val car = monthly("2026-06", 9, *Array(7) { "1200" }, party = "Generali")
        val house = monthly("2026-06", 12, *Array(7) { "1500" }, party = "Generali", subscriptionId = "s")
        val insured = listOf(subscription("s", "Pojištění domu", "2026-01-12", min = "1500"))
        assertEquals(listOf("1400", "1500"), prices(regular(car + house, insured, listOf(recurrence("r", "Pojištění auta", "1400", 9, party = "Generali")))))
        // For one price, and nobody has linked the second one.
        val adam = monthly("2026-06", 1, *Array(7) { "1500" }, party = "Skola")
        val eva = monthly("2026-06", 8, *Array(7) { "1500" }, party = "Skola")
        val kept = regular(adam + eva, listOf(subscription("s", "Skola Eva", "2026-01-08", min = "1500")), listOf(recurrence("r", "Skola Adam", "1500", 1, party = "Skola")))
        assertEquals(listOf("1500", "1500"), prices(kept))
        // Two domains a year.
        val yearly = recurrence("r", "Domena B", "300", 20, party = "Wedos").let { it.copy(repetitions = listOf(it.repetitions.single().copy(type = RepetitionType.YEARLY, moment = "2025-02-20"))) }
        val domains = listOf(entry("2026-02-10", "300", "Wedos", subscriptionId = "s"), entry("2026-02-20", "300", "Wedos"))
        assertEquals(listOf("300", "300"), prices(regular(domains, listOf(subscription("s", "Domena A", "2025-02-10", min = "300", frequency = "yearly")), listOf(yearly))))
        // Two recurring ones, one with an old price.
        val gas = monthly("2026-05", 20, *Array(8) { "1460" }, party = "Innogy")
        val power = monthly("2026-05", 21, *Array(8) { "960" }, party = "Innogy")
        val recurring = listOf(recurrence("r", "Plyn", "1144", 20, party = "Innogy"), recurrence("q", "Elektřina", "960", 21, party = "Innogy"))
        assertEquals(2, regular(gas + power, recurrences = recurring).payments.size)
    }

    @Test
    fun `other subscriptions do not take a payment of several splits apart`() {
        val rent = monthly("2026-06", 20, *Array(7) { "1199" }, party = "Družstvo").flatMap { listOf(it, entry(it.date.toString(), "800", "Družstvo", groupId = it.groupId)) }
        val nearby = subscription("s", "Elektřina", "2026-01-15", min = "500", max = "1500")
        val power = monthly("2026-06", 15, *Array(7) { "900" }, party = "ČEZ", subscriptionId = "s")
        val house = recurrence("r", "Nájem", "1999", 20, party = "Družstvo")
        assertEquals(listOf("1999", "900"), prices(regular(rent + power, listOf(nearby), listOf(house))))
        // Not even when nobody has linked them and the rent is raised.
        val raised = house.copy(transactions = house.transactions.map { it.copy(amount = big("2100")) })
        assertEquals(listOf("2100", "1000"), prices(regular(rent, listOf(nearby), listOf(raised))).sortedDescending())
        // Nor does a recurring transaction of which one split is dearer now.
        val split = house.copy(transactions = house.transactions.flatMap { listOf(it.copy(amount = big("1199")), it.copy(id = "2", amount = big("950"))) })
        assertEquals(listOf("2149"), prices(regular(rent, recurrences = listOf(split))))
    }

    @Test
    fun `a new recurring transaction does not repeat what is due before it`() {
        val rent = monthly("2026-01", 5, *Array(12) { "12000" }, party = "Jan Novák", subscriptionId = "s")
        val kept = listOf(subscription("s", "Nájem", "2026-01-05", min = "12000"))
        // Until February the old one makes it, linked to the same subscription.
        val old = recurrence("r", "Nájem", "12000", 5, party = "Jan Novák", subscriptionId = "s").copy(repeatUntil = day("2027-02-28"))
        val new = recurrence("q", "Nájem 2027", "12500", 5, party = "Jan Novák", subscriptionId = "s", firstDate = "2027-03-05")
        val due = regular(rent, kept, listOf(old, new), until = day("2027-04-10")).payments.flatMap { it.days() }.sorted()
        assertEquals(listOf("2027-01-05", "2027-02-05", "2027-03-05", "2027-04-05"), due)
        // From January it comes on the 12th.
        val moved = recurrence("r", "Nájem", "12000", 12, party = "Jan Novák", firstDate = "2027-01-12")
        assertEquals(listOf("2027-01-12", "2027-02-12"), regular(rent.map { it.copy(subscriptionId = null) }, recurrences = listOf(moved)).payments.single().days())
    }

    @Test
    fun `the price of a recurring transaction that makes the payments itself is what the user wants`() {
        // It was lowered in July and goes back in January; and a wage that varies says nothing about a new one.
        val gas = monthly("2026-01", 5, *Array(6) { "2400" }, party = "Innogy") + monthly("2026-07", 5, *Array(6) { "1600" }, party = "Innogy")
        val back = recurrence("r", "Plyn", "2400", 5, party = "Innogy").copy(latestDate = day("2026-12-05"))
        assertEquals(listOf("2400"), prices(regular(gas, recurrences = listOf(back))))
        assertEquals(listOf("2400"), prices(regular(gas, recurrences = listOf(back.copy(updatedOn = day("2026-12-20"))))))
        // Not touched for a long time: the user corrects each payment it makes.
        assertEquals(listOf("1600"), prices(regular(gas, recurrences = listOf(back.copy(updatedOn = day("2026-12-05"))))))
        val wage = recurrence("r", "Mzda", "40000", 10, party = "Employer", type = TransactionType.DEPOSIT)
        assertEquals(listOf("40000"), prices(regular(salary("40000", "42500", "38200", "41000", "36100", "36400"), recurrences = listOf(wage))))
    }

    /** [times] payments every [weeks] weeks, the last one on [last]. */
    private fun every(weeks: Long, last: String, times: Int, amount: String, party: String, type: TransactionType = TransactionType.WITHDRAWAL) =
        (0L until times).map { entry(day(last).minusWeeks(weeks * it).toString(), amount, party, type) }

    private fun weekly(id: String, title: String, amount: String, first: String, weeks: Int, party: String, type: TransactionType = TransactionType.WITHDRAWAL) =
        recurrence(id, title, amount, 1, party = party, type = type, firstDate = first)
            .copy(repetitions = listOf(RecurrenceRepetition("1", RepetitionType.WEEKLY, day(first).dayOfWeek.value.toString(), weeks - 1, WeekendHandling.KEEP, null, emptyList())))

    @Test
    fun `what a recurring transaction makes every week or two is no other rhythm beside it`() {
        // One wage was higher, so the rest of them look like something every month.
        for (weeks in 1..2) {
            val wages = every(weeks.toLong(), "2026-12-18", 26, "20000", "Employer", TransactionType.DEPOSIT)
            val odd = wages.mapIndexed { i, it -> if (i == 4) it.copy(amount = big("23000")) else it }
            val wage = weekly("r", "Wage", "20000", "2025-12-19", weeks, "Employer", TransactionType.DEPOSIT)
            assertEquals(listOf(RegularSource.RECURRENCE), regular(odd, recurrences = listOf(wage)).payments.map { it.source }, "$weeks")
        }
        // Around February the days of two months are the same.
        val since = every(2, "2027-03-19", 6, "21000", "Employer", TransactionType.DEPOSIT)
        assertEquals(26.0, regular(since, asOf = day("2027-03-22"), until = day("2027-05-20")).payments.single().perYear.toDouble())
        // One with two days of the month.
        val twice = recurrence("r", "Skola", "1500", 5).let { it.copy(repetitions = it.repetitions + it.repetitions.single().copy(id = "2", moment = "20")) }
        val paid = (monthly("2026-06", 5, *Array(7) { "1500" }, party = "Skola") + monthly("2026-06", 20, *Array(6) { "1500" }, party = "Skola"))
        assertEquals(listOf(RegularSource.RECURRENCE), regular(paid, recurrences = listOf(twice)).payments.map { it.source })
    }

    @Test
    fun `a linked contract stays beside a recurring transaction with an old price`() {
        val gas = monthly("2026-01", 20, *Array(5) { "1144" }, party = "Innogy") + monthly("2026-06", 20, *Array(7) { "1460" }, party = "Innogy")
        val power = monthly("2026-01", 21, *Array(12) { "960" }, party = "Innogy", subscriptionId = "s")
        val kept = listOf(subscription("s", "Elektřina", "2026-01-21", min = "960"))
        val plyn = recurrence("r", "Plyn", "1144", 20, party = "Innogy")
        assertEquals(listOf("1460", "960"), prices(regular(gas + power, kept, listOf(plyn))))
        // The same when the linked one is a recurring transaction too.
        val linked = recurrence("q", "Elektřina", "960", 21, party = "Innogy", subscriptionId = "s")
        assertEquals(listOf("1460", "960"), prices(regular(gas + power, kept, listOf(plyn, linked))))
    }

    @Test
    fun `a payment of one contract is no new price of the other one that is due next`() {
        val gas = monthly("2026-01", 20, *Array(12) { "1000" }, party = "Innogy")
        val power = monthly("2026-01", 24, *Array(12) { "1400" }, party = "Innogy", subscriptionId = "s")
        val kept = listOf(subscription("s", "Innogy elektřina", "2026-01-24", min = "1400"))
        for (today in 19..25) {
            val asOf = day("2026-12-$today")
            for (recurring in listOf(emptyList(), listOf(recurrence("r", "Plyn", "1000", 20, party = "Innogy")))) {
                assertEquals(listOf("1000", "1400"), prices(regular((gas + power).filter { !it.date.isAfter(asOf) }, kept, recurring, asOf = asOf)), "$asOf")
            }
        }
    }

    @Test
    fun `a subscription just added is not taken for the bill of another company`() {
        // Another one costs about as much some days before.
        val insured = monthly("2025-12", 12, *Array(13) { "1000" }, party = "Kooperativa")
        val english = subscription("s", "Angličtina", "2027-01-15", min = "800", max = "1200")
        assertEquals(listOf("1000", "1000"), prices(regular(insured, listOf(english), listOf(recurrence("r", "Pojištění auta", "1000", 12, party = "Kooperativa")))))
        // Or did once.
        val phone = monthly("2026-04", 10, "352", "241", "310", "280", "325", "290", "365", "302", "277", party = "O2")
        assertEquals(2, regular(phone, listOf(subscription("s", "Disney", "2027-01-08", min = "239"))).payments.size)
    }

    @Test
    fun `a new recurring transaction does not repeat what the present one makes until then`() {
        val rent = monthly("2026-01", 5, *Array(12) { "12000" }, party = "Jan Novák")
        val old = recurrence("r", "Nájem", "12000", 5, party = "Jan Novák").copy(repeatUntil = day("2027-01-31"))
        val new = recurrence("q", "Nájem 2027", "12500", 5, party = "Jan Novák", firstDate = "2027-02-05")
        for (recurring in listOf(listOf(old, new), listOf(new, old))) {
            assertEquals(listOf("2027-01-05", "2027-02-05"), regular(rent, recurrences = recurring).payments.flatMap { it.days() }.sorted())
        }
        // Its end is often written as the end of the year.
        val loan = monthly("2026-01", 10, *Array(12) { "15000" }, party = "Bank")
        val paid = recurrence("l", "Loan", "15000", 10, party = "Bank").copy(repeatUntil = day("2026-12-31"), latestDate = day("2026-12-10"))
        assertEquals(emptyList<String>(), prices(regular(loan, recurrences = listOf(paid))))
    }

    @Test
    fun `an unlinked contract paid once a year is not lost beside a recurring transaction`() {
        fun yearly(day: String) = recurrence("r", "Auto", "3000", 10, party = "Kooperativa").let { it.copy(repetitions = listOf(it.repetitions.single().copy(type = RepetitionType.YEARLY, moment = day))) }
        val paid = listOf(entry("2026-03-10", "3000", "Kooperativa"), entry("2026-03-14", "3400", "Kooperativa"))
        val house = subscription("s", "Kooperativa dům", "2025-03-14", min = "3400", frequency = "yearly")
        assertEquals(listOf("3000", "3400"), prices(regular(paid, listOf(house), listOf(yearly("2025-03-10")))))
        // Three months back from March are fewer days than usual.
        val sims = monthly("2026-09", 5, *Array(6) { "399" }, party = "Vodafone", subscriptionId = "a") + monthly("2026-09", 7, *Array(6) { "399" }, party = "Vodafone")
        val adam = subscription("a", "SIM Adam", "2026-01-05", min = "399")
        assertEquals(listOf("399", "399"), prices(regular(sims, listOf(adam), listOf(recurrence("r", "SIM Eva", "399", 7, party = "Vodafone")), asOf = day("2027-02-20"), until = day("2027-04-01"))))
    }

    /** Something is bought every other day until [until]. */
    private fun shopping(until: String, account: String = "a", times: Int = 30) =
        (0 until times).map { entry(day(until).minusDays(2L * it).toString(), "${100 + 37 * it % 90}", "Shop ${it % 7}", account = account) }

    @Test
    fun `8 a series does not end in days nobody has entered yet`() {
        val rent = monthly("2026-08", 5, "300", "300", "300", "300")
        fun isPaid(vararg others: List<HistoryEntry>) = regular(rent + others.flatMap { it }, asOf = day("2027-01-03")).payments.isNotEmpty()
        // The last statement is from the end of November; December comes with the next one.
        assertTrue(isPaid(shopping("2026-11-30")))
        // The payment was due on 5 December and waited for until the 17th.
        assertTrue(isPaid(shopping("2026-12-16")))
        assertFalse(isPaid(shopping("2026-12-17")))
        // Another account goes on: this one may be behind, but an account used for the rent only never is.
        assertTrue(isPaid(shopping("2026-11-30"), shopping("2027-01-03", account = "b")))
        assertFalse(isPaid(shopping("2027-01-03", account = "b")))
        assertTrue(isPaid(shopping("2026-12-21", account = "b")))
    }

    @Test
    fun `an account is behind only when everyday spending stops there`() {
        val today = TODAY.toString()
        fun behind(vararg entries: List<HistoryEntry>, recurrences: List<Recurrence> = emptyList()) =
            regular(entries.flatMap { it }, recurrences = recurrences).knownUntil.let { known -> listOf("a", "b").filter(known::isBehind) }
        assertEquals(listOf("a"), behind(shopping("2026-11-30")))
        assertEquals(listOf("b"), behind(shopping(today), shopping("2026-11-20", account = "b")))
        // Silent for longer than any statement takes, or hardly used, or for rents and lessons only.
        assertEquals(emptyList<String>(), behind(shopping(today), shopping("2026-11-01", account = "b")))
        assertEquals(emptyList<String>(), behind(shopping(today), shopping("2026-12-07", account = "b", times = 4)))
        val lessons = (0..9L).map { entry(day("2026-11-20").minusWeeks(it).toString(), "400", "Lessons", account = "b") }
        assertEquals(emptyList<String>(), behind(shopping(today), lessons))
        // On three days in a row, and then never again.
        val once = listOf(5, 6, 7).map { entry("2026-12-%02d".format(it), "300", "Shop $it", account = "b") }
        assertEquals(emptyList<String>(), behind(shopping(today), once))
        // Everything comes from recurring transactions the server makes, and nothing is entered by hand.
        val automatic = (1..12).map { entry("2026-%02d-05".format(it), "9000", "Landlord") }
        val balance = entry("2025-12-01", "5000", "Opening", TransactionType.OPENING_BALANCE).copy(sourceId = "x", destinationId = "a")
        assertEquals(emptyList<String>(), behind(automatic, listOf(balance), recurrences = listOf(recurrence("r", "Rent", "9000", 5, party = "Landlord"))))
        // An opening balance is no use of the account, and a corrected one is right that day.
        val opening = entry("2026-11-01", "5000", "Opening", TransactionType.OPENING_BALANCE).copy(sourceId = "x", destinationId = "b")
        assertEquals(emptyList<String>(), behind(shopping(today), listOf(opening)))
        val corrected = entry("2026-12-20", "300", "Correction", TransactionType.RECONCILIATION).copy(destinationId = "a")
        assertEquals(emptyList<String>(), behind(shopping("2026-11-30"), listOf(corrected)))
        // An account the user has left, used for the bills only, stays left while the main one is quiet for some days.
        val bills = listOf(1 to "14000", 10 to "2500", 3 to "399", 5 to "500", 20 to "250").flatMap { (day, price) -> monthly("2026-06", day, *Array(5) { price }, party = "Bill $day").map { it.copy(sourceId = "b") } }
        assertEquals(listOf("a"), behind(shopping("2026-12-12"), bills))
        // What a server enters by itself and the other side of a transfer say nothing.
        val gym = (6..12).map { entry("2026-%02d-15".format(it), "500", "Fitness") }
        val moved = entry("2026-12-20", "3000", type = TransactionType.TRANSFER).copy(sourceId = "b", sourceName = "b", destinationId = "a", destinationName = "a")
        assertEquals(listOf("a"), behind(shopping("2026-11-30"), gym, listOf(moved), recurrences = listOf(recurrence("r", "Gym", "500", 15, party = "Fitness"))))
        assertEquals(emptyList<String>(), behind(shopping("2026-11-30"), gym))
        // The user has moved to another bank: the rent goes on from there.
        val rent = (8..12).map { entry("2026-%02d-05".format(it), "9000", "Landlord", account = if (it < 12) "a" else "b") }
        assertEquals(emptyList<String>(), behind(shopping("2026-11-30"), shopping(today, account = "b"), rent))
    }

    @Test
    fun `every payment due in the unknown days is still to come`() {
        val subscriptions = listOf(subscription("s", "Gym", "2026-01-15"))
        val paid = monthly("2026-05", 15, "890", "890", "890", "890", "890", party = "Fitness", subscriptionId = "s") +
            monthly("2026-05", 20, *Array(5) { "300" }, party = "School")
        // The last statement ends in September: October, November and December are missing.
        val (gym, school) = regular(paid + shopping("2026-09-30"), subscriptions).payments
        assertEquals(List(3) { "2026-12-23 late" } + listOf("2027-01-15", "2027-02-15"), gym.days())
        assertEquals(List(3) { "2026-12-23 late" } + listOf("2027-01-20", "2027-02-20"), school.days())
        // With all of them known the gym is only late and the school has ended.
        assertEquals(listOf("2026-12-23 late", "2027-01-15", "2027-02-15"), regular(paid + shopping("2026-12-22"), subscriptions).payments.single().days())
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
        val (events, _) = outlookEvents(LinkedParts(listOf(entered), emptySet()), TODAY, 68, OutlookScope(null, setOf("a"), CZK, big("0")), payments)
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
