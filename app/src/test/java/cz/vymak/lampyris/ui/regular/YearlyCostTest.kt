package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.EUR
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.account
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.recurrence
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What the regular payments cost a year (docs/OUTLOOK_NOTES.md, section 2.3). Lampyris web has the same data and numbers. */
class YearlyCostTest {

    private fun List<HistoryEntry>.onCredit(id: String = "m") = map { it.copy(sourceId = id, sourceName = id, isFromLiability = true) }
    private fun List<HistoryEntry>.repaying(id: String = "m") = map { it.copy(destinationId = id, destinationName = id, isToLiability = true) }
    private fun List<HistoryEntry>.inEuros(rate: Int = 25) = map { it.copy(currency = EUR, inPrimary = Money(it.amount * big("$rate"), CZK)) }

    private val instalment = paid("2026-10-15", times(3, 14850), "Mortgage").repaying()
    private val interest = paid("2026-10-20", times(3, 8990), "Interest").onCredit()

    @Test
    fun `what only makes a debt larger costs nothing, whoever keeps track of it`() {
        fun cost(regular: RegularPayments) = regular.payments.size to yearlyCost(regular.payments, CZK).cost
        val asSubscription = contract("7", "Interest", "2025-01-20", 8990)
        val asRecurrence = recurrence("r", "Interest", "8990", 20).let { one -> one.copy(transactions = one.transactions.map { it.copy(sourceId = "m") }) }
        val found = cost(regularOf(instalment + interest))
        val linked = cost(regularOf(instalment + interest.map { it.copy(subscriptionId = "7") }, listOf(asSubscription)))
        val made = cost(regularOf(instalment, recurrences = listOf(asRecurrence)))
        for ((count, cost) in listOf(found, linked, made)) {
            assertEquals(2, count)
            assertAmount("${14850 * 12}", cost)
        }
        assertAmount("${14850 * 12}", monitorOf(regularOf(instalment + interest)).perYear)
    }

    @Test
    fun `nor does the converted interest of a loan in another currency`() {
        val entries = (paid("2026-10-20", times(3, 100), "Zinsen").onCredit() + paid("2026-10-15", times(3, 300), "Kredit").repaying()).inEuros()
        val payments = regularOf(entries).payments
        val converted = yearlyCost(payments, CZK, entries)
        assertAmount("${300 * 25 * 12}", converted.cost)
        assertEquals(emptyList<String>(), converted.omitted.map { it.code })
        // A larger interest in crowns beside instalments nobody can convert: they are what is missing.
        val unknown = yearlyCost(payments.map { if (it.isFromLiability) it.copy(amount = big("9000"), currency = CZK) else it }, CZK)
        assertAmount("0", unknown.cost)
        assertEquals(listOf("EUR"), unknown.omitted.map { it.code })
    }

    @Test
    fun `what is bought on credit costs money when no regular instalment pays for it`() {
        val streaming = paid("2026-08-05", times(5, 239), "Netflix").onCredit("k")
        fun cost(repaid: List<Int>, others: List<HistoryEntry> = emptyList()) =
            yearlyCost(regularOf(streaming + others + paid("2026-08-20", repaid, "Card").repaying("k")).payments, CZK).cost
        assertAmount("${239 * 12}", cost(listOf(4100, 7300, 2900, 11800)))
        // An instalment of the same sum every month pays for it as well.
        assertAmount("${2000 * 12}", cost(times(4, 2000)))
        // A small one pays only for a part of it.
        assertAmount("${239 * 12}", cost(times(4, 100)))
        val others = paid("2026-09-01", times(4, 12000), "Landlord") + paid("2026-09-12", times(4, 1500), "Insurance").onCredit("k")
        assertAmount("${(12000 + 1500 + 239) * 12}", cost(times(4, 1000), others))
    }

    @Test
    fun `it has payments in other currencies when the server converts them`() {
        val hosting = paid("2026-10-10", times(3, 40), "Hosting").mapIndexed { i, it -> it.copy(currency = EUR, inPrimary = Money(big("${960 + 20 * i}"), CZK)) }
        val payments = regularOf(paid("2026-08-05", times(5, 239)) + hosting).payments
        fun assertCost(perMonth: Int, omitted: List<String>, entries: List<HistoryEntry>, accounts: List<Account> = emptyList()) = yearlyCost(payments, CZK, entries, accounts).let {
            assertAmount("${perMonth * 12}", it.cost)
            assertEquals(omitted, it.omitted.map { currency -> currency.code })
        }
        assertCost(239 + 1000, emptyList(), hosting)
        assertCost(239, listOf("EUR"), emptyList())
        // Not paid yet: the rate of the largest account in that currency.
        fun euro(balance: String, inPrimary: String?) = account("e", balance, currency = EUR).copy(balanceInPrimary = inPrimary?.let(::big))
        assertCost(239 + 40 * 24, emptyList(), emptyList(), listOf(euro("1", "26"), euro("0", "0"), euro("-200", "-4800")))
        assertCost(239, listOf("EUR"), emptyList(), listOf(euro("100", null)))
    }

    @Test
    fun `a payment in several parts is converted whole`() {
        // The hosting and its domain are two splits of one transaction every month.
        val bills = (9..12).flatMap { month -> paid("2026-%02d-10".format(month), listOf(40), "Hosting").single().withSplits(10) }.inEuros()
        val regular = regularOf(bills)
        assertEquals(listOf(50), regular.prices())
        assertAmount("${50 * 25 * 12}", yearlyCost(regular.payments, CZK, bills).cost)
        val whole = bills.take(2).together()
        assertAmount("1250", whole.inPrimary?.amount)
        assertEquals(null, listOf(bills[0], bills[1].copy(inPrimary = null)).together().inPrimary)
    }
}
