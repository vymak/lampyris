package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.recurrence
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.RoundingMode
import java.time.LocalDate

/** Which found payments are those of a subscription, running or not, that nobody has linked. */
class SubscriptionSeriesTest {

    private fun off(updatedOn: String?, id: String, name: String, date: String, min: Int) =
        contract(id, name, date, min).copy(active = false, updatedOn = updatedOn?.let(::day))

    /** What a year costs, how many payments are found and how many are missing. */
    private fun said(entries: List<HistoryEntry>, subscription: Subscription, asOf: LocalDate): Triple<Int, Int, Int> {
        val monitor = monitorOf(regularOf(entries, listOf(subscription), asOf = asOf), listOf(subscription))
        return Triple(monitor.perYear.toInt(), monitor.found.size, monitor.missing.size)
    }

    private val nothing = Triple(0, 0, 0)

    // ---- Over with its subscription ----

    @Test
    fun `an old subscription switched off long after it ended does not take a new contract of its name with it`() {
        fun prices(entries: List<HistoryEntry>, min: Int, on: String, name: String = "Nájem") =
            regularOf(entries + shoppingUntil(day("2027-02-10"), count = 60), listOf(off("2026-12-01", "s", name, "2024-01-05", min)), asOf = day(on)).prices()
        val rent = paid("2026-08-05", times(7, 15000), "Petr Dvořák", description = "Nájem")
        for (id in listOf("s", null)) {
            // Until the next payment nobody knows whether the user has only tidied up.
            val old = paid("2026-01-05", times(7, 12000), "Jan Hájek", id, "Nájem")
            assertEquals(
                listOf(emptyList(), listOf(15000), listOf(15000), listOf(15000), listOf(15000)),
                listOf("2026-12-04", "2026-12-05", "2026-12-22", "2027-01-04", "2027-02-04").map { prices(old + rent, 12000, it) }, "$id",
            )
        }
        // Another tariff at the same operator, and one that was paid beside it all the time.
        fun phone(first: String) = paid("2026-01-12", times(7, 499), "Vodafone", "s") + paid(first, times(14, 799), "Vodafone").filter { it.date.isBefore(day("2027-02-01")) }
        val days = listOf("2026-12-04", "2026-12-22", "2027-01-25")
        assertEquals(listOf(emptyList(), listOf(799), listOf(799)), days.map { prices(phone("2026-08-20"), 499, it, "Vodafone") })
        assertEquals(listOf(listOf(799), listOf(799), listOf(799)), days.map { prices(phone("2026-01-20"), 499, it, "Vodafone") })
        // The merchant only has another name now, so its last invoice says nothing.
        val netflix = paid("2026-01-05", times(7, 199), "Netflix International B.V.", "s") + paid("2026-08-05", times(5, 239), "NETFLIX.COM")
        assertEquals(listOf(emptyList<Int>(), emptyList()), listOf("2026-12-04", "2026-12-22").map { prices(netflix, 199, it, "Netflix") })
    }

    @Test
    fun `the last invoices may come after the end, and only the payment after them says that it goes on`() {
        // The tariff for June is paid on 20 July, 19 days after its end; it was cancelled on 25 June.
        val o2 = contract("s", "O2", "2025-02-20", 899)
        fun ending(day: String) = o2.copy(endDate = day(day))
        fun cancelled(day: String) = o2.copy(active = false, updatedOn = day(day))
        val shopping = shoppingUntil(day("2026-09-22"))
        fun paid(count: Int) = paid("2025-10-20", times(count, 899), "O2", "s") + shopping
        val goesOn = Triple(899 * 12, 1, 0)
        for (ended in listOf(ending("2026-06-30"), cancelled("2026-06-25"))) {
            for (on in listOf("2026-07-25", "2026-08-25", "2026-09-01").map(::day)) {
                assertEquals(nothing, said(paid(10), ended, on), "$on")
                // Nobody has linked the last one.
                assertEquals(nothing, said(paid(10).map { if (it.date == day("2026-07-20")) it.copy(subscriptionId = null) else it }, ended, on), "$on")
            }
            assertEquals(nothing to goesOn, said(paid(11), ended, day("2026-08-19")) to said(paid(11), ended, day("2026-08-25")))
        }
        // It ends before the day it is paid on: the invoice for May comes on 20 June and the one for June, a smaller one, on 20 July.
        for (ended in listOf(ending("2026-06-01"), ending("2026-06-19"), cancelled("2026-06-05"))) {
            val smaller = paid(9) + entry("2026-07-20", "480", "O2", subscriptionId = "s")
            for (list in listOf(paid(10), smaller)) for (on in listOf("2026-07-25", "2026-08-25")) assertEquals(nothing, said(list, ended, day(on)), on)
            assertEquals(goesOn, said(paid(11), ended, day("2026-08-25")))
        }
        // A settlement for another price may come after the last invoice, but two such prices are a new one.
        val settlement = entry("2026-08-18", "1350", "O2", subscriptionId = "s")
        for (on in listOf("2026-08-25", "2026-09-22")) assertEquals(nothing, said(paid(10) + settlement, ending("2026-06-30"), day(on)), on)
        assertEquals(Triple(1350 * 12, 1, 0), said(paid(10) + settlement + entry("2026-09-18", "1350", "O2", subscriptionId = "s"), ending("2026-06-30"), day("2026-09-22")))
    }

    @Test
    fun `the notice of a gym and what is paid once a quarter`() {
        // The charge of the notice comes three days after the user has switched the gym off, and with a notice period one more.
        fun gym(updatedOn: String) = regularOf(paid("2026-01-08", times(12, 1200), "Fitness", "s"), listOf(off(updatedOn, "s", "Posilovna", "2026-01-08", 1200))).payments.size
        assertEquals(listOf(0, 0, 1), listOf("2026-12-05", "2026-11-05", "2026-10-05").map(::gym))
        // Of what is paid once a quarter a payment long after the end is another one.
        val quarterly = listOf("02", "05", "08", "11").map { entry("2026-$it-15", "2100", "Pojišťovna", subscriptionId = "s") }
        val insured = contract("s", "Pojištění", "2026-02-15", 2100, frequency = "quarterly")
        fun left(subscription: Subscription) = regularOf(quarterly, listOf(subscription)).payments.size
        assertEquals(0, left(insured.copy(endDate = day("2026-09-30"))))
        assertEquals(1, left(insured.copy(endDate = day("2026-08-31"))))
        assertEquals(1, left(insured.copy(active = false, updatedOn = day("2026-08-31"))))
    }

    // ---- Known by the day and the price ----

    @Test
    fun `a subscription is what the recurring transaction makes, whatever they are called, when nothing else can be it`() {
        val order = recurrence("r", "Trvalý příkaz", "12000", 5, party = "Jan Novák")
        val rent = paid("2026-01-05", times(12, 12000), "Jan Novák")
        fun kept(date: String = "2026-01-05", min: Int = 11000, max: Int = 13000, more: List<HistoryEntry> = emptyList()) =
            regularOf(rent + shoppingUntil(TODAY) + more, listOf(contract("s", "Bydlení", date, min, max)), listOf(order)).prices()
        // Also when it is due two days later, and when it was added for the last payment, for a price around that one or not.
        for (prices in listOf(kept(), kept("2025-01-05"), kept("2026-01-07", 12000, 12000), kept("2026-12-05"), kept("2026-12-05", max = 14000))) assertEquals(listOf(12000), prices)
        // One that begins in January may be something new, but hardly for the same price on the same day.
        val two = listOf(12000, 12000)
        assertEquals(listOf(listOf(12000), two, two), listOf(kept("2027-01-05"), kept("2027-01-08"), kept("2027-01-05", max = 14000)))
        // It has begun and somebody else has got as much: twice, or only once so far.
        for ((date, count) in listOf("2026-11-08" to 2, "2026-12-08" to 1)) assertEquals(two, kept(date, more = paid(date, times(count, 12400), "Petr Dvořák")), date)
        // A television bought for as much once is no contract, nor is a shop where the sum is never the same.
        val shop = listOf(7600, 12500, 3900, 9100, 12900, 5200).mapIndexed { i, amount -> entry("2026-${11 + (i / 2) % 2}-0${3 + (i % 3) * 2}", "$amount", "Stavebniny") }
        for (bought in listOf(listOf(entry("2026-11-07", "12500", "Televize")), shop)) assertEquals(listOf(12000), kept(more = bought))
        // In days nobody has entered yet the payment may only be missing.
        val known = regularOf(rent + shoppingUntil(day("2026-11-30")), listOf(contract("s", "Bydlení", "2026-12-04", 11000, 14000)), listOf(order))
        assertEquals(two, known.prices())
    }

    @Test
    fun `a new contract is not the payment of another company for its price`() {
        // It has begun with a fee, half a month or late, which is no series yet.
        val leasing = paid("2026-01-10", times(12, 4200), "ČSOB Leasing")
        val order = recurrence("r", "Trvalý příkaz", "4200", 10, party = "ČSOB Leasing").copy(latestDate = day("2026-12-10"))
        fun to(payee: String, vararg payments: Pair<String, Int>) = payments.map { (date, amount) -> entry(date, "$amount", payee) }
        val school = "Školka Sluníčko"
        for (recurrences in listOf(listOf(order), emptyList())) {
            fun kept(more: List<HistoryEntry>, date: String, asOf: LocalDate = TODAY, name: String = school) =
                regularOf(leasing + shoppingUntil(asOf) + more, listOf(contract("s", name, date, 3500, 4500)), recurrences, asOf).prices()
            for (first in listOf("2026-11-08" to 4800, "2026-11-16" to 2000, "2026-11-17" to 4000)) {
                assertEquals(listOf(4000, 4200), kept(to(school, first, "2026-12-08" to 4000), "2026-11-08"), "$first")
            }
            assertEquals(listOf(4000, 4200), kept(to(school, "2026-11-08" to 4800), "2026-11-08", day("2026-11-20")))
            assertEquals(listOf(4000, 4200), kept(to(school, "2026-12-16" to 4000), "2026-12-08"))
            // It has stopped, or it is a garage visited now and then, and the leasing has been paid on every date of the subscription.
            assertEquals(listOf(4200), kept(to(school, "2026-10-08" to 4800), "2026-10-08"))
            assertEquals(listOf(4200), kept(to("Auto Kelly", "2026-10-14" to 3300, "2026-12-01" to 2300), "2026-01-10", name = "Auto"))
            assertEquals(listOf(4200), kept(to("Auto Kelly", "2026-12-15" to 2300), "2026-12-10", name = "Auto"))
        }
    }

    @Test
    fun `what comes every four weeks looks like a monthly payment`() {
        val sim = (0 until 13).map { entry(day("2026-12-17").minusWeeks(4L * it).toString(), "399", "Kaktus") }
        fun kept(date: String, skip: Int = 3, active: Boolean = true) =
            regularOf(sim, listOf(contract("s", "Kaktus", date, 399, frequency = "weekly").copy(skip = skip, active = active)), until = day("2027-02-20"))
        for (date in listOf("2026-01-15", "2027-01-14")) {
            val result = kept(date)
            val payment = result.payments.single()
            // It knows better than the history how often it comes.
            assertEquals(RegularSource.SUBSCRIPTION, payment.source, date)
            assertAmount("5187", payment.yearlyCost.setScale(0, RoundingMode.HALF_UP))
            assertEquals(listOf("2027-01-14", "2027-02-11"), payment.dates.map { it.date.toString() })
            assertEquals(emptyList<PaymentSeries>(), result.found)
        }
        assertEquals(0, kept("2026-01-15", active = false).payments.size)
        // Every week is something else.
        assertEquals(2, kept("2026-01-15", skip = 0).payments.size)
    }

    // ---- For a whole transaction, or for a part of it ----

    /** An instalment on the same day of 12 months: the interest for the bank and the principal for the loan. */
    private fun instalment(principal: Int, interest: (Int) -> Int = { 15000 - principal }, months: Int = 12) =
        paid("2026-01-10", List(months) { interest(it) }, "Banka").flatMap { listOf(it, it.split(principal, "Hypotéka")) }

    @Test
    fun `an unlinked subscription for all splits of a transaction has them all`() {
        fun regular(entries: List<HistoryEntry>, name: String, min: Int, max: Int, date: String, recurrences: List<Recurrence>) =
            regularOf(entries, listOf(contract("s", name, date, min, max)), recurrences)
        fun kept(entries: List<HistoryEntry>, name: String, min: Int = 15000, max: Int = min, date: String = "2026-01-10", recurrences: List<Recurrence> = emptyList()) =
            regular(entries, name, min, max, date, recurrences).let { it.prices() to it.found.size }
        // Called like the smaller part, the larger one, or none of them.
        for ((principal, name) in listOf(5400 to "Hypotéka", 9600 to "Hypotéka", 5400 to "Splátka domu")) assertEquals(listOf(15000) to 0, kept(instalment(principal), name), "$principal $name")
        val instalments = instalment(5400)
        assertTrue(instalments.all(regular(instalments, "Splátka domu", 15000, 15000, "2026-01-10", emptyList())::covers))
        // The recurring transaction that makes both parts is the same payment too.
        val order = recurrence("r", "Trvalý příkaz", "9600", 10, party = "Banka").let { one ->
            one.copy(transactions = one.transactions + one.transactions.single().copy(id = "2", amount = big("5400"), destinationId = "p:Hypotéka", destinationName = "Hypotéka"))
        }
        assertEquals(listOf(15000) to 0, kept(instalment(5400), "Splátka domu", 14000, 16000, recurrences = listOf(order)))
        // A subscription for one of the parts has only that one, and a purchase on the same receipt makes a sum once.
        assertEquals(listOf(5400, 9600) to 1, kept(instalment(5400), "Hypotéka", 5400))
        assertEquals(listOf(5400, 9600, 17500) to 2, kept(instalment(5400), "Pojištění", 17500, date = "2026-01-12"))
        val once = instalment(5400).let { it + it.last().split(2500, "Poštovné") }
        assertEquals(listOf(5400, 9600, 17500) to 2, kept(once, "Pojištění", 17500, date = "2026-01-12"))
    }

    @Test
    fun `also for another price than the subscription says`() {
        // The interest rises in December, so the instalment is 16600 instead of 15000; or somebody has rounded it down to 15000.
        fun kept(entries: List<HistoryEntry>, name: String, min: Int, asOf: LocalDate = TODAY) =
            regularOf(entries, listOf(contract("s", name, "2026-01-10", min)), asOf = asOf).let { it.prices() to it.found.size }
        val risen = instalment(5400, { if (it < 11) 9600 else 11200 }, 13)
        for ((name, min) in listOf("Hypotéka" to 15000, "Hypotéka" to 16600, "Splátka domu" to 15000)) {
            for (asOf in listOf(TODAY, day("2027-01-12"))) assertEquals(listOf(16600) to 0, kept(risen, name, min, asOf), "$name $min $asOf")
        }
        assertEquals(listOf(15432) to 0, kept(instalment(5532, { 9900 }), "Hypotéka", 15000))
        // The interest alone is nearer to the price now, but it was never the payment.
        assertEquals(listOf(17500) to 0, kept(instalment(2000, { if (it < 11) 13000 else 15500 }), "Splátka domu", 15000))
        // A purchase on the receipt of the last payment is no part of it.
        val internet = paid("2026-01-10", times(12, 450), "Internet").let { it + it.last().split(160, "Kabel") }
        assertEquals(listOf(450) to 0, kept(internet, "Internet", 600))
    }

    @Test
    fun `splits with subscriptions of their own are not one payment, whichever comes first`() {
        val services = contract("z", "Služby", "2026-01-05", 3000)
        fun paid(vararg splits: Pair<Int, String>) = paid("2026-01-05", times(12, splits[0].first), splits[0].second).flatMap { listOf(it, it.split(splits[1].first, splits[1].second)) }
        for (entries in listOf(paid(3000 to "Služby", 12000 to "Nájem"), paid(12000 to "Nájem", 3000 to "Služby"))) {
            // The range of the rent covers both of them, or the rent and the services are nearer to its price than the rent alone.
            for ((min, max) in listOf(11000 to 15000, 14500 to 14500)) {
                val rent = contract("n", "Nájem", "2026-01-05", min, max)
                for (kept in listOf(listOf(rent, services), listOf(services, rent))) assertEquals(listOf(3000, 12000), regularOf(entries, kept).prices(), "$min, ${kept[0].name}")
            }
        }
    }

    @Test
    fun `splits linked for the first time are still the payments of each payee before`() {
        // The principal goes to the loan and the interest to the bank; the rule was made in December.
        fun instalments(first: String, months: Long, count: Int) = (0 until count).map { day(first).plusMonths(it * months) }.flatMap { date ->
            val interest = entry("$date", "9600", "Banka", subscriptionId = "s".takeIf { date.isAfter(day("2026-12-01")) })
            listOf(interest, interest.split(5400, "Hypotéka"))
        }
        val house = contract("s", "Splátka domu", "2026-12-10", 15000)
        fun said(entries: List<HistoryEntry>, on: String, subscription: Subscription = house): Triple<Int, List<String>, Int> {
            val monitor = monitorOf(regularOf(entries + shoppingUntil(day(on)), listOf(subscription), asOf = day(on)), listOf(subscription))
            return Triple(monitor.perYear.toInt(), monitor.found.map { it.party }, monitor.missing.size)
        }
        val whole = Triple(180000, emptyList<String>(), 0)
        val monthly = instalments("2026-01-10", 1, 12)
        for (on in listOf("2026-12-10", "2026-12-14", "2026-12-22", "2027-01-08")) assertEquals(whole, said(monthly, on), on)
        assertEquals(Triple(60000, emptyList<String>(), 0), said(instalments("2025-12-10", 3, 5), "2026-12-29", house.copy(repeatFrequency = "quarterly")))
        // Something else for the bank that has not come this month is missing all the same.
        val account = paid("2026-01-03", times(11, 4500), "Hypotéka")
        assertEquals(Triple(234000, listOf("Hypotéka"), 1), said(monthly.filter { it.partyName == "Banka" || it.date.isAfter(day("2026-12-01")) } + account, "2026-12-14"))
        // So is a loan from the same bank for about as much as the interest, due three days later: the interest is one payment only.
        for ((count, on, missing) in listOf(Triple(12, "2026-12-10", 0), Triple(12, "2026-12-22", 0), Triple(11, "2026-12-12", 0), Triple(11, "2026-12-17", 1), Triple(11, "2026-12-22", 1))) {
            assertEquals(Triple(286800, listOf("Banka"), missing), said(monthly + paid("2026-01-13", times(count, 8900), "Banka"), on), "$count $on")
        }
        // The first linked one may come a week sooner or later than usual when it costs as much altogether as the one before.
        for ((moved, days) in listOf("2026-12-03" to listOf("2026-12-05", "2026-12-14", "2026-12-22"), "2026-12-16" to listOf("2026-12-17", "2026-12-22"))) {
            val list = monthly.map { if (it.date == day("2026-12-10")) it.copy(date = day(moved)) else it }
            for (on in days) assertEquals(whole, said(list, on), "$moved $on")
        }
    }

    @Test
    fun `an unlinked subscription for one split has the whole payment, whatever it is called`() {
        fun paid(party: String, vararg whole: Pair<String, Int>) =
            paid("2026-01-05", times(12, whole[0].second), party, description = whole[0].first).flatMap { one -> listOf(one) + whole.drop(1).map { (name, amount) -> one.split(amount, description = name) } }
        fun kept(entries: List<HistoryEntry>, name: String, min: Int, max: Int = min, date: String = "2026-01-05") =
            regularOf(entries, listOf(contract("s", name, date, min, max))).let { it.prices() to it.found.size }
        val rent = paid("Jan Novák", "Nájem" to 12000, "Služby" to 3500)
        for ((min, max) in listOf(12000 to 12000, 11000 to 13000, 3500 to 3500, 15500 to 15500)) assertEquals(listOf(15500) to 0, kept(rent, "Bydlení", min, max), "$min")
        assertEquals(listOf(15500) to 0, kept(rent, "Nájem", 12000))
        assertEquals(listOf(949) to 0, kept(paid("T-Mobile", "Tarif" to 549, "Televize" to 400), "Mobil", 549))
        // On another day or for another price it is something else.
        assertEquals(listOf(12000, 15500) to 1, kept(rent, "Bydlení", 12000, date = "2026-01-15"))
        assertEquals(listOf(9000, 15500) to 1, kept(rent, "Bydlení", 9000))
    }

    // ---- Beside a subscription on the same bill ----

    private fun bills(of: (Int) -> List<Pair<Int, String?>>, party: String) = (1..12).flatMap { month ->
        of(month).map { (amount, id) -> entry("2026-%02d-12".format(month), "$amount", party, subscriptionId = id, groupId = "bill $month") }
    }

    @Test
    fun `other services nobody has linked are one payment to their payee`() {
        val mobile = listOf(contract("s", "Mobil", "2026-01-12", 449))
        val cards = bills({ listOf(449 to "s", 300 to null, 300 to null) }, "T-Mobile")
        val result = regularOf(cards, mobile)
        assertEquals(listOf(449, 600), result.prices())
        assertTrue(cards.all(result::covers))
        assertAmount("12588", monitorOf(result, mobile).perYear)
        // Also when they cost what the linked one does, and when they came only in October.
        for (since in listOf(1, 10)) {
            val same = bills({ if (it >= since) listOf(449 to "s", 449 to null, 449 to null) else listOf(449 to "s") }, "T-Mobile")
            assertEquals(listOf(449, 898), regularOf(same, mobile).prices(), "$since")
            assertTrue(same.all(regularOf(same, mobile)::covers))
        }
    }

    @Test
    fun `they are not lost when they cost about what it does`() {
        // The history alone would take one of them for the new price of the other, or see two payments on one day.
        val services = listOf(
            Triple(listOf(280, 294, 220), listOf(220, 570), listOf(262, 570)), Triple(listOf(440, 590, 890), listOf(450, 780), listOf(504, 863)), Triple(listOf(160), listOf(160), listOf(160)),
        )
        for ((mine, others, dearer) in services) {
            val paid = bills({ month -> mine.map { it to "s" } + (if (month < 10) others else dearer).map { it to null } }, "O2")
            val result = regularOf(paid, listOf(contract("s", "Mobil", "2026-01-12", mine.sum())))
            assertEquals(listOf(mine.sum(), dearer.sum()).sorted(), result.prices(), "$mine")
            assertTrue(paid.all(result::covers), "$mine")
        }
        // The payments from before the subscription was made are still its own.
        val old = paid("2026-01-12", times(12, 499), "O2").map { if (it.date.isBefore(day("2026-12-01"))) it else it.copy(subscriptionId = "s") }
        assertEquals(listOf(499), regularOf(old, listOf(contract("s", "Mobil", "2026-01-12", 499))).prices())
    }

    @Test
    fun `they are not what it cost before it was linked`() {
        // The price rose in June, the link is from September, and since then a few other things were on the bills.
        val rises = listOf(
            listOf(500, 560, 6) to mapOf(9 to 420, 11 to 380, 12 to 450), listOf(570, 663, 8) to mapOf(10 to 155, 11 to 66), listOf(710, 890, 10) to mapOf(10 to 748, 11 to 607),
        )
        for ((prices, extras) in rises) {
            val (before, now, since) = prices
            val paid = bills({ month -> listOfNotNull((if (month < since) before else now) to "s".takeIf { month >= maxOf(9, since) }, extras[month]?.let { it to null }) }, "O2")
            assertEquals(listOf(now), regularOf(paid, listOf(contract("s", "Mobil", "2026-01-12", now))).prices(), "$before")
        }
        // One that was paid beside it before too is another service.
        val both = bills({ listOf((if (it < 6) 500 else 560) to "s".takeIf { _ -> it >= 9 }, (if (it < 6) 300 else 330) to null) }, "O2")
        assertTrue(330 in regularOf(both, listOf(contract("s", "Mobil", "2026-01-12", 560))).prices())
        // So is one that was there alone before the subscription began.
        val joined = bills({ month -> listOfNotNull((455 to "s").takeIf { month > 7 }, 450 to null) }, "O2")
        assertEquals(listOf(450, 455), regularOf(joined, listOf(contract("s", "Mobil", "2026-08-12", 455))).prices())
    }

    @Test
    fun `what came before their price went up is no usual spending`() {
        val mortgage = bills({ month -> listOf(4000 + 33 * month to "s", 6705 - 33 * month to null, (if (month < 9) 490 else 700) to null) }, "Banka")
        val result = regularOf(mortgage, listOf(contract("s", "Hypotéka", "2026-01-12", 3500, 5000)))
        assertEquals(1, result.found.size)
        assertTrue(mortgage.all(result::covers))
    }

    // ---- Beside a recurring transaction ----

    @Test
    fun `a purchase on the bill for the same price is no second payment beside the recurring transaction`() {
        val bills = paid("2026-01-05", times(12, 599), "T-Mobile", "s")
        val mobile = recurrence("r", "Mobil", "599", 5, party = "T-Mobile").copy(latestDate = day("2026-12-05"))
        for (cover in listOf(599, 590)) {
            assertEquals(listOf(599), regularOf(bills + bills.last().split(cover), listOf(contract("s", "Telefon", "2026-01-05", 599)), listOf(mobile)).prices(), "$cover")
        }
    }

    @Test
    fun `a recurring transaction for something else on the bill is another payment from its first one`() {
        // The television has its own recurring transaction since December.
        val phone = contract("s", "Smlouva", "2026-01-12", 5500)
        val paid = bills({ month -> listOf(5500 to "s", 3500 to null).filter { it.second != null || month == 12 } }, "Operátor")
        val television = recurrence("r", "Zvlášť", "3500", 12, party = "Operátor", firstDate = "2026-12-12")
        assertEquals(listOf(3500, 5500), regularOf(paid, listOf(phone), listOf(television)).prices())
    }

    @Test
    fun `a recurring transaction with a new price is still the payment of its subscription`() {
        val housing = listOf(contract("s", "Bydlení", "2026-01-05", 11000, 13000))
        fun raised(amount: Int) = recurrence("r", "Trvalý příkaz", "$amount", 5, party = "Jan Novák").copy(latestDate = day("2026-12-05"))
        for (id in listOf("s", null)) {
            val rent = paid("2026-01-05", times(12, 12000), "Jan Novák", id)
            for (amount in listOf(12000, 13500, 16000, 9500)) assertEquals(listOf(amount), regularOf(rent, housing, listOf(raised(amount))).prices(), "$id $amount")
            assertAmount("162000", monitorOf(regularOf(rent, housing, listOf(raised(13500))), housing).perYear)
            // A look back does not know when the server made it.
            val asOf = day("2026-11-22")
            assertEquals(listOf(13500), regularPayments(rent.upTo(asOf), housing, listOf(raised(13500)), asOf, asOf.plusDays(60), today = TODAY).prices())
        }
    }

    @Test
    fun `the paid price stays also when the user has moved the last payment a few days back`() {
        val gas = paid("2026-01-05", times(6, 2400), "Innogy") + paid("2026-07-05", times(6, 1600), "Innogy")
        // The bank sent it on the 3rd; the server had changed its transaction on the 5th.
        val moved = gas.map { if (it.date == day("2026-12-05")) it.copy(date = day("2026-12-03")) else it }
        fun price(updatedOn: String) = regularOf(moved, recurrences = listOf(recurrence("r", "Plyn", "2400", 5, party = "Innogy").copy(latestDate = day("2026-12-05"), updatedOn = day(updatedOn)))).prices()
        assertEquals(listOf(1600) to listOf(2400), price("2026-12-05") to price("2026-12-06"))
    }
}
