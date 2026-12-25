package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.Findings
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.monthly
import cz.vymak.lampyris.ui.history.recurrence
import cz.vymak.lampyris.ui.history.sorted
import cz.vymak.lampyris.ui.history.subscription
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

class FindingsTest {

    private val today = day("2026-12-22")

    private fun look(
        entries: List<HistoryEntry>,
        asOf: LocalDate = today,
        subscriptions: List<Subscription> = emptyList(),
        recurrences: List<Recurrence> = emptyList(),
    ): Findings {
        val sorted = entries.sorted()
        return findingsOf(regularPayments(sorted, subscriptions, recurrences, asOf, asOf.plusDays(90)), subscriptions, sorted)
    }

    private fun shopping(until: String, account: String = "a", party: String = "Shop") =
        (0..40L).map { entry(day(until).minusDays(it).toString(), "${100 + 37 * it % 90}", "$party${it % 7}".takeIf { party == "Shop" } ?: party, account = account) }

    @Test
    fun `an account used a few times a month is judged the same by all and by a few transactions`() {
        // The rent and the gym are paid from the second account; the gym did not come in December.
        val rent = monthly("2026-08", 5, *Array(5) { "9000" }, party = "Landlord").map { it.copy(sourceId = "b") }
        val gym = monthly("2026-08", 10, *Array(4) { "890" }, party = "Fitness").map { it.copy(sourceId = "b") }
        val found = look(rent + gym + shopping("2026-12-14"), day("2026-12-14"))
        for (today in 17..20) {
            val day = day("2026-12-$today")
            val all = rent + gym + shopping("$day")
            assertEquals(setOf("Fitness"), names(found, look(all, day).missing), "$day")
            assertEquals(setOf("Fitness"), names(found, found.stillMissing(all.filter { !it.date.isBefore(checkNotNull(found.askFrom(day))) }, day)), "$day")
        }
    }

    @Test
    fun `what a server enters by itself does not say that a payment did not come`() {
        val rent = monthly("2026-08", 5, *Array(5) { "9000" }, party = "Landlord")
        val gym = monthly("2026-08", 10, *Array(4) { "890" }, party = "Fitness")
        val booked = recurrence("r", "Phone", "499", 14, party = "Operator")
        val phone = monthly("2026-08", 14, *Array(5) { "499" }, party = "Operator")
        // The statement ends on 6 December, the server goes on.
        val entered = shopping("2026-12-06") + rent + gym
        val found = look(entered + phone.dropLast(1), day("2026-12-13"), recurrences = listOf(booked))
        assertEquals(listOf(Findings.Booked("p:Operator", "Operator", big("499"))), found.booked)
        val recent = (entered + phone).filter { it.date.isAfter(day("2026-11-10")) }
        assertEquals(emptySet<String>(), found.stillMissing(recent, day("2026-12-19")))
        assertEquals(setOf("Fitness"), names(found, found.stillMissing(recent + entry("2026-12-18", "65", "Coffee"), day("2026-12-19"))))
        // Pocket money for cash is not everything that is bought for cash.
        val cash = recurrence("r", "Pocket money", "1000", 1, party = "Cash account")
        val other = look(gym + rent + shopping("2026-12-13", party = "Cash account"), day("2026-12-13"), recurrences = listOf(cash))
        assertEquals(setOf("Fitness"), names(other, other.stillMissing(shopping("2026-12-19", party = "Cash account"), day("2026-12-19"))))
    }

    @Test
    fun `a payment in two splits is the expected one`() {
        val housing = monthly("2026-08", 5, *Array(4) { "600" }, party = "Insurer").flatMap { listOf(it, entry(it.date.toString(), "600", "Insurer", groupId = it.groupId)) }
        val found = look(housing + shopping("2026-12-04"), day("2026-12-04"))
        assertEquals("1200", found.expected.single().amount?.toPlainString())
        val came = entry("2026-12-05", "600", "Insurer")
        val later = shopping("2026-12-12")
        assertEquals(emptySet<String>(), found.stillMissing(later + came + entry("2026-12-05", "600", "Insurer", groupId = came.groupId), day("2026-12-12")))
        assertEquals(1, found.stillMissing(later, day("2026-12-12")).size)
    }

    private val netflix = monthly("2026-08", 5, "199", "199", "199", "239", "239", party = "Netflix")
    private val rent = monthly("2026-08", 15, "8000", "8000", "8000", "8000", party = "Landlord")
    private val coffee = entry("2026-12-20", "65", "Coffee")

    @Test
    fun `a payment in parts for several payees has come also without a link`() {
        val parts = listOf("Jan Novák" to "5000", "SVJ Lipová" to "4000", "Energie" to "3000")
        fun paid(date: String, link: String?) = parts.map { (party, amount) -> entry(date, amount, party, groupId = date, subscriptionId = link) }
        val housing = listOf(subscription("s", "Bydlení", "2026-01-05", min = "12000"))
        val found = look((6..11).flatMap { paid("2026-%02d-05".format(it), "s") } + shopping("2026-12-04"), day("2026-12-04"), housing)
        assertEquals("12000", found.expected.single().amount?.toPlainString())
        assertEquals(emptySet<String>(), found.stillMissing(shopping("2026-12-12") + paid("2026-12-05", null), day("2026-12-12")))
        // Something small for one of them is something else.
        assertEquals(1, found.stillMissing(shopping("2026-12-12") + entry("2026-12-05", "500", "Jan Novák"), day("2026-12-12")).size)
    }

    @Test
    fun `a look finds the dearer and the missing payments with ids that stay`() {
        val found = look(netflix + rent + coffee)
        assertEquals(listOf("dearer:${netflix[3].journalId}"), found.dearer.map { it.id })
        assertEquals(setOf("missing:${rent.last().journalId}:2026-12"), found.missing)
        assertEquals(today to today, found.day to found.missingDay)
        // One more purchase at the merchant changes the key of the series, not the id.
        val more = look(netflix + monthly("2026-03", 5, "199", "199", "199", "199", "199", party = "Netflix") + entry("2026-12-12", "499", "Netflix"))
        assertEquals(found.dearer.single().id, more.dearer.single().id)
        assertEquals(false, found.dearer.single().key == more.dearer.single().key)
    }

    @Test
    fun `a missing payment goes first, then a new price, then the review`() {
        val found = look(netflix + rent + coffee)
        val missing = Finding.Missing(found.missing, listOf("Landlord"))
        val dearer = Finding.Dearer(setOf(found.dearer.single().id))
        val review = Finding.Review(2026, finished = false)
        fun card(vararg closed: Finding, on: LocalDate = today) =
            InsightChoices(findings = found, closedFindings = closed.flatMap { it.ids }.toSet()).finding(on)
        assertEquals(missing, card())
        assertEquals(dearer, card(missing))
        assertEquals(review, card(missing, dearer))
        assertNull(card(missing, dearer, review))
        // In January the year is over: it is offered once more.
        assertEquals(Finding.Review(2026, finished = true), card(missing, dearer, review, on = day("2027-01-05")))
        assertNull(card(missing, dearer, review, Finding.Review(2026, finished = true), on = day("2027-01-05")))
        assertNull(InsightChoices().finding(today))
    }

    @Test
    fun `the next day a new price is still news, what is missing has to be found out again`() {
        val choices = InsightChoices(findings = look(netflix + rent + coffee))
        assertEquals(2, choices.paymentFindings(today))
        val tomorrow = today.plusDays(1)
        assertEquals(Finding.Dearer(setOf(choices.findings!!.dearer.single().id)), choices.finding(tomorrow))
        assertEquals(1, choices.paymentFindings(tomorrow))
        // 90 days after the first payment with the new price it is old.
        assertEquals(1, choices.paymentFindings(day("2027-02-03")))
        assertEquals(0, choices.paymentFindings(day("2027-02-04")))
    }

    @Test
    fun `a hidden payment is neither on the card nor in the number`() {
        val found = look(netflix + rent + coffee)
        val choices = InsightChoices(findings = found, hiddenPayments = setOf(found.dearer.single().key))
        assertEquals(1, choices.paymentFindings(today))
        val all = choices.copy(hiddenPayments = choices.hiddenPayments + found.expected.map { it.key })
        assertEquals(0, all.paymentFindings(today))
        assertEquals(Finding.Review(2026, finished = false), all.finding(today))
    }

    @Test
    fun `between two looks a few transactions say what is missing`() {
        val gym = listOf(subscription("g", "Gym", "2026-01-18", min = "890"))
        val paid = monthly("2026-09", 18, "890", "890", "890", party = "Fitness", subscriptionId = "g")
        val found = look(rent + paid + entry("2026-12-14", "65", "Coffee"), day("2026-12-14"), gym)
        assertEquals(emptySet<String>(), found.missing)
        assertEquals(setOf("Landlord", "Gym"), found.expected.map { it.name }.toSet())

        // Nothing is overdue yet, so nothing has to be asked.
        assertNull(found.askFrom(day("2026-12-18")))
        val friday = day("2026-12-19")
        assertEquals(day("2026-11-25"), found.askFrom(friday))
        val shop = entry("2026-12-18", "65", "Coffee")
        assertEquals(setOf("missing:${rent.last().journalId}:2026-12"), found.stillMissing(listOf(shop), friday))
        // It came: linked by nobody, under a name with another number, or to the subscription.
        assertEquals(emptySet<String>(), found.stillMissing(listOf(shop, entry("2026-12-16", "8200", "Landlord")), friday))
        val monday = day("2026-12-22")
        assertEquals(setOf("Landlord", "Gym"), names(found, found.stillMissing(listOf(shop, coffee), monday)))
        val byRule = entry("2026-12-19", "890", "SumUp *Fit", subscriptionId = "g")
        assertEquals(setOf("Landlord"), names(found, found.stillMissing(listOf(shop, coffee, byRule), monday)))
        // Nobody has entered anything since: not missing, only not known.
        assertEquals(emptySet<String>(), found.stillMissing(emptyList(), monday))
        // Long after the due date the series has ended and the card has nothing to say.
        assertEquals(setOf("Gym"), names(found, found.stillMissing(listOf(entry("2027-01-10", "65", "Coffee")), day("2027-01-12"))))
    }

    private fun names(found: Findings, ids: Set<String>) = found.expected.filter { one -> ids.any { it.startsWith(one.id + ":") } }.map { it.name }.toSet()

    @Test
    fun `the review is offered around the turn of the year, with enough months`() {
        assertNull(reviewYear(day("2026-12-19")))
        assertEquals(2026, reviewYear(day("2026-12-20")))
        assertEquals(2026, reviewYear(day("2027-01-31")))
        assertNull(reviewYear(day("2027-02-01")))
        assertEquals(setOf(2026), look(netflix).years)
        assertEquals(emptySet<Int>(), look(netflix.filter { it.date.monthValue > 10 }).years)
        assertEquals(emptyList<Findings.Expected>(), look(emptyList()).expected)
    }

    @Test
    fun `another service of the merchant does not pay for the missing one`() {
        val both = listOf(subscription("i", "Internet", "2026-01-10", min = "599"), subscription("m", "Mobil", "2026-01-12", min = "299"))
        val paid = monthly("2026-08", 10, "599", "599", "599", "599", party = "O2", subscriptionId = "i") +
            monthly("2026-08", 12, "299", "299", "299", "299", party = "O2", subscriptionId = "m") + entry("2026-12-07", "65", "Coffee")
        val found = look(paid, day("2026-12-08"), both)
        val later = day("2026-12-16")
        val shop = entry("2026-12-15", "65", "Coffee")
        assertEquals(setOf("Internet"), names(found, found.stillMissing(listOf(shop, entry("2026-12-12", "299", "O2", subscriptionId = "m")), later)))
        // Linked to nothing: the nearest price decides, and a small purchase there is neither of them.
        assertEquals(setOf("Internet"), names(found, found.stillMissing(listOf(shop, entry("2026-12-12", "299", "O2")), later)))
        assertEquals(setOf("Internet", "Mobil"), names(found, found.stillMissing(listOf(shop, entry("2026-12-12", "30", "O2")), later)))
        assertEquals(emptySet<String>(), found.stillMissing(listOf(shop, entry("2026-12-12", "299", "O2"), entry("2026-12-11", "649", "O2")), later))
    }

    @Test
    fun `closing one missing payment does not silence the next one`() {
        val gym = listOf(subscription("g", "Gym", "2026-01-15", min = "890"))
        val paid = monthly("2026-09", 15, "890", "890", "890", party = "Fitness", subscriptionId = "g")
        val december = look(paid + coffee, subscriptions = gym)
        val closed = (InsightChoices(findings = december).finding(today) as Finding.Missing).ids
        val january = look(paid + coffee + entry("2027-01-19", "65", "Coffee"), day("2027-01-20"), gym)
        assertEquals(Finding.Review(2026, finished = false), InsightChoices(findings = december.copy(years = setOf(2026)), closedFindings = closed).finding(today))
        assertEquals(listOf("Gym"), (InsightChoices(findings = january, closedFindings = closed).finding(day("2027-01-20")) as Finding.Missing).names)
    }

    @Test
    fun `between two looks each payment settles one of the expected ones`() {
        val cards = listOf(subscription("j", "SIM Jana", "2026-01-10", min = "299"), subscription("p", "SIM Petr", "2026-01-10", min = "299"))
        val paid = monthly("2026-08", 10, "299", "299", "299", "299", party = "O2", subscriptionId = "j") +
            monthly("2026-08", 10, "299", "299", "299", "299", party = "O2", subscriptionId = "p") + entry("2026-12-07", "65", "Coffee")
        val found = look(paid, day("2026-12-08"), cards)
        val later = day("2026-12-15")
        val shop = entry("2026-12-14", "65", "Coffee")
        fun dearer() = entry("2026-12-10", "329", "O2")
        assertEquals(emptySet<String>(), found.stillMissing(listOf(shop, dearer(), dearer()), later))
        assertEquals(1, found.stillMissing(listOf(shop, dearer()), later).size)
        // A linked payment is taken first: the other one is for the other card.
        assertEquals(emptySet<String>(), found.stillMissing(listOf(shop, dearer(), entry("2026-12-10", "299", "O2", subscriptionId = "j")), later))
    }

    @Test
    fun `a payment linked to a subscription added since the last look has come`() {
        val rents = monthly("2026-06", 5, *Array(6) { "12000" }, party = "Jan Novák")
        val found = look(rents + entry("2026-12-02", "65", "Coffee"), day("2026-12-03"))
        val shop = entry("2026-12-08", "65", "Coffee")
        assertEquals(setOf("Jan Novák"), names(found, found.stillMissing(listOf(shop), day("2026-12-09"))))
        assertEquals(emptySet<String>(), found.stillMissing(listOf(shop, entry("2026-12-05", "12000", "Jan Novák", subscriptionId = "new")), day("2026-12-09")))
        // Something else he is paid for is not the rent.
        assertEquals(setOf("Jan Novák"), names(found, found.stillMissing(listOf(shop, entry("2026-12-05", "8000", "Jan Novák", subscriptionId = "new")), day("2026-12-09"))))
    }

    @Test
    fun `the daily question knows who pays later`() {
        val gym = listOf(subscription("g", "Gym", "2026-01-01", min = "500"))
        val paid = monthly("2026-07", 9, "500", "500", "500", "500", "500", party = "Fitness", subscriptionId = "g")
        val found = look(paid + entry("2026-11-30", "65", "Coffee"), day("2026-12-01"), gym)
        assertNull(found.askFrom(day("2026-12-12")))
        assertEquals(setOf("Gym"), names(found, found.stillMissing(listOf(entry("2026-12-12", "65", "Coffee")), day("2026-12-13"))))
    }
}
