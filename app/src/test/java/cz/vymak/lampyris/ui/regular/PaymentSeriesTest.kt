package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.EUR
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.monthly
import cz.vymak.lampyris.ui.history.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The examples of docs/OUTLOOK_NOTES.md, section 6 (their numbers are in the names), and the edges around them. */
class PaymentSeriesTest {

    private fun assertChange(old: String, new: String, since: String, perYear: String, change: PriceChange?) {
        assertAmount(old, change?.old)
        assertAmount(new, change?.new)
        assertEquals(day(since), change?.since)
        assertAmount(perYear, change?.perYear)
    }

    @Test
    fun `1 a subscription that got dearer`() {
        val series = findSeries(monthly("2026-08", 5, "199", "199", "199", "239", "239"), TODAY).single()
        assertEquals(SeriesFrequency.MONTHLY, series.frequency)
        assertEquals(day("2027-01-05"), series.next)
        assertAmount("239", series.expected)
        assertChange("199", "239", "2026-11-05", "480", series.priceChange)
        assertTrue(series.active)
    }

    @Test
    fun `2 a bill that differs every month has no new price`() {
        val series = findSeries(monthly("2026-08", 5, "199", "205", "211", "218", "239"), TODAY).single()
        assertEquals(SeriesFrequency.MONTHLY, series.frequency)
        assertNull(series.priceChange)
        assertAmount("211", series.expected)
    }

    @Test
    fun `3 a salary moved by a weekend`() {
        val salary = listOf("2026-09-15" to "42000", "2026-10-15" to "42000", "2026-11-16" to "42000", "2026-12-15" to "43500")
            .map { (date, amount) -> entry(date, amount, "Employer", TransactionType.DEPOSIT) }
        val series = findSeries(salary, TODAY).single()
        assertEquals(15, series.typicalDay)
        assertEquals(day("2027-01-15"), series.next)
        assertEquals("a", series.last.ownAccountId)
    }

    @Test
    fun `4 the end of the month`() {
        val rent = listOf("2026-09-30", "2026-10-31", "2026-11-30").map { entry(it, "8000", "Rent") }
        val series = findSeries(rent, TODAY).single()
        assertEquals(30, series.typicalDay)
        assertEquals(day("2026-12-30"), series.next)
        assertEquals(
            listOf("2026-12-30", "2027-01-30", "2027-02-28", "2027-03-30").map(::day),
            series.dates(day("2027-03-31")),
        )
    }

    @Test
    fun `5 shopping every Saturday is no regular payment`() {
        val amounts = listOf("640", "1210", "380", "905", "1500", "720", "1100", "560")
        val shop = amounts.mapIndexed { i, amount -> entry(day("2026-10-31").plusWeeks(i.toLong()).toString(), amount, "Shop") }
        assertEquals(day("2026-12-19"), shop.last().date)
        assertEquals(emptyList<PaymentSeries>(), findSeries(shop, TODAY))
    }

    @Test
    fun `6 two services of one merchant`() {
        val both = monthly("2026-09", 3, "59", "59", "59", "59", party = "Store") +
            monthly("2026-09", 17, "129", "129", "129", "129", party = "Store")
        val series = findSeries(both.sorted(), TODAY)
        assertEquals(listOf("59", "129"), series.map { it.key.substringAfterLast('|') })
        assertTrue(series.all { it.frequency == SeriesFrequency.MONTHLY })
        assertEquals(listOf(day("2027-01-03"), day("2027-01-17")), series.map { it.next })
    }

    @Test
    fun `7 a yearly insurance`() {
        val series = findSeries(listOf(entry("2025-12-10", "4800", "Insurer"), entry("2026-12-09", "5400", "Insurer")), TODAY).single()
        assertEquals(SeriesFrequency.YEARLY, series.frequency)
        assertEquals(day("2027-12-09"), series.next)
        assertChange("4800", "5400", "2026-12-09", "600", series.priceChange)
    }

    @Test
    fun `8 late and then ended`() {
        val payments = monthly("2026-09", 1, "300", "300", "300", "300")
        val late = findSeries(payments, day("2027-01-05")).single()
        assertEquals(day("2027-01-01"), late.next)
        assertTrue(late.active)
        assertTrue(findSeries(payments, day("2027-01-13")).single().active)
        assertFalse(findSeries(payments, day("2027-01-14")).single().active)
    }

    @Test
    fun `12 one large step of the price keeps the series`() {
        val cheaper = findSeries(monthly("2026-09", 5, "900", "900", "900", "500"), TODAY).single()
        assertAmount("500", cheaper.expected)
        assertChange("900", "500", "2026-12-05", "-4800", cheaper.priceChange)

        val dearer = findSeries(monthly("2026-06", 5, "100", "100", "100", "150", "150", "150"), day("2026-11-20")).single()
        assertChange("100", "150", "2026-09-05", "600", dearer.priceChange)
        assertAmount("150", dearer.expected)
    }

    private fun income(vararg payments: Pair<String, String>, party: String = "Employer", description: String = party) =
        payments.map { (date, amount) -> entry(date, amount, party, TransactionType.DEPOSIT, description = description) }

    private val salary = arrayOf(
        "2026-08-10" to "41200", "2026-09-10" to "44100", "2026-10-09" to "42800", "2026-11-10" to "43950", "2026-12-10" to "41900",
    )

    private fun incomes(payments: List<HistoryEntry>) =
        findSeries(payments.sorted(), TODAY).filter { it.active }.map { it.expected.toPlainString() to it.next.toString() }

    @Test
    fun `15 a salary, an allowance and a bonus of one employer`() {
        val allowance = salary.mapIndexed { i, (date, _) -> date to listOf("1800", "1900", "1700", "1850", "1600")[i] }.toTypedArray()
        assertEquals(
            listOf("1800" to "2027-01-10", "42800" to "2027-01-10"),
            incomes(income(*salary) + income(*allowance) + income("2026-11-25" to "15000")),
        )
    }

    @Test
    fun `15 a salary a week late, without a payer, under other names and of a new job`() {
        val once = listOf("42000" to "2027-01-10")
        assertEquals(
            once,
            incomes(income("2026-08-10" to "42000", "2026-09-10" to "42000", "2026-10-17" to "42000", "2026-11-10" to "42000", "2026-12-10" to "42000")),
        )
        val unnamed = salary.flatMap { income(it, description = "Mzda ${it.first.substring(5, 7)}/2026") }
            .map { it.copy(sourceId = null, sourceName = null) }
        assertEquals(listOf("42800" to "2027-01-10"), incomes(unnamed))
        assertEquals("Mzda 12/2026", findSeries(unnamed, TODAY).single().party)
        val renamed = salary.flatMapIndexed { i, one -> income(one, party = "Employer $i", description = "Mzda") }
        assertEquals(listOf("42800" to "2027-01-10"), incomes(renamed))
        assertEquals(once, incomes(income("2026-11-10" to "42000", "2026-12-10" to "43000")))
        assertEquals(emptyList<Any>(), incomes(income("2026-11-10" to "42000", "2026-12-10" to "9000")))
    }

    @Test
    fun `15 one invoice a month, and an advance with the rest of a salary`() {
        // December (33) still runs and has less than usual: the lower median of 38, 52, 21, 47 and 0 thousand.
        val invoices = income("2026-07-03" to "38000", "2026-08-21" to "52000", "2026-09-09" to "21000", "2026-10-30" to "47000", "2026-12-04" to "33000")
        assertEquals(listOf("38000" to "2027-01-09"), incomes(invoices))
        val advance = income("2026-09-05" to "20000", "2026-10-06" to "21000", "2026-11-05" to "20000", "2026-12-07" to "20500")
        val rest = income("2026-09-22" to "25000", "2026-10-20" to "26500", "2026-11-23" to "24000", "2026-12-21" to "25500")
        assertEquals(listOf("20500", "25000"), incomes(advance + rest).map { it.first })
    }

    @Test
    fun `16 equal prices in a shop visited every few days are chance`() {
        val shop = (0 until 90).map { i ->
            val amount = if (i % 8 == 2) 312 else 150 + (i * 37) % 700
            entry("2026-%02d-%02d".format(i / 8 + 1, (i % 8) * 3 + 2), amount.toString(), "Groceries")
        }
        assertEquals(emptyList<PaymentSeries>(), findSeries(shop.sorted(), TODAY))
    }

    @Test
    fun `16 one of two services of a merchant gets dearer`() {
        val prices = Array(12) { if (it < 10) "199" else "249" }
        val both = monthly("2026-01", 4, *prices, party = "Google") + monthly("2026-01", 20, *Array(12) { "59" }, party = "Google")
        val series = findSeries(both.sorted(), TODAY).filter { it.active }.sortedBy { it.expected }
        assertEquals(listOf("59", "249"), series.map { it.expected.toPlainString() })
        assertAmount("199", series.last().priceChange?.old)
        assertNull(series.first().priceChange)
    }

    @Test
    fun `16 a merchant with a number in its name, and a payment late once`() {
        val music = (1..12).map { entry("2026-%02d-09".format(it), "199", "SPOTIFY P${1000 + it}") }
        assertEquals(1, findSeries(music, TODAY).size)
        val gym = (1..12).map { entry("2026-%02d-%02d".format(it, if (it == 7) 13 else 5), "299", "Gym") }
        assertEquals(1, findSeries(gym, TODAY).size)
    }

    @Test
    fun `16 two purchases about a year apart are not yearly`() {
        fun pair(date: String, amount: String) = findSeries(listOf(entry("2025-12-01", "1000", "Shop"), entry(date, amount, "Shop")), TODAY)
        assertEquals(emptyList<PaymentSeries>(), pair("2026-12-17", "1100"))
        assertEquals(emptyList<PaymentSeries>(), pair("2026-12-02", "1300"))
        assertEquals(1, pair("2026-12-02", "1100").size)
    }

    @Test
    fun `a weekly payment, also with one missing`() {
        val weekly = (0L..9L).filter { it != 4L }.map { entry(day("2026-10-15").plusWeeks(it).toString(), "250", "Lesson") }
        val series = findSeries(weekly, TODAY).single()
        assertEquals(SeriesFrequency.WEEKLY, series.frequency)
        assertEquals(day("2026-12-24"), series.next)
        // Two of seven gaps are more than a quarter.
        assertEquals(emptyList<PaymentSeries>(), findSeries(weekly.filter { it.date != day("2026-12-03") }, TODAY))
        assertEquals(emptyList<PaymentSeries>(), findSeries(weekly.takeLast(5), TODAY))
    }

    @Test
    fun `every two weeks and quarterly`() {
        val biweekly = (0L..5L).map { entry(day("2026-10-08").plusWeeks(2 * it).toString(), "400", "Cleaning") }
        assertEquals(SeriesFrequency.BIWEEKLY, findSeries(biweekly, TODAY).single().frequency)
        val quarterly = listOf("2026-04-10", "2026-07-10", "2026-10-09").map { entry(it, "1500", "Water") }
        val series = findSeries(quarterly, TODAY).single()
        assertEquals(SeriesFrequency.QUARTERLY, series.frequency)
        assertEquals(day("2027-01-10"), series.next)
    }

    @Test
    fun `what does not repeat is no series`() {
        assertEquals(emptyList<PaymentSeries>(), findSeries(monthly("2026-11", 5, "199", "199"), TODAY))
        // Twice a day, no party, the cash account, a payment in the future.
        val twice = monthly("2026-09", 5, "10", "10", "10", "10").flatMap { listOf(it, it.copy(journalId = it.journalId + "b")) }
        assertEquals(emptyList<PaymentSeries>(), findSeries(twice, TODAY))
        assertEquals(emptyList<PaymentSeries>(), findSeries(monthly("2026-09", 5, "10", "10", "10", "10", party = " "), TODAY))
        assertEquals(emptyList<PaymentSeries>(), findSeries(monthly("2026-09", 5, "10", "10", "10", "10", party = "Cash account"), TODAY))
        assertEquals(emptyList<PaymentSeries>(), findSeries(monthly("2026-11", 5, "10", "10", "10"), TODAY))
    }

    @Test
    fun `another currency is another series`() {
        val both = monthly("2026-09", 5, "199", "199", "199", "199") +
            monthly("2026-09", 20, "9", "9", "9").map { it.copy(currency = EUR) }
        assertEquals(listOf("CZK", "EUR"), findSeries(both.sorted(), TODAY).map { it.currency.code })
    }

    @Test
    fun `an old price change is no news`() {
        val payments = monthly("2026-05", 5, "199", "199", "239", "239", "239", "239", "239", "239")
        assertNull(findSeries(payments, TODAY).single().priceChange)
        assertAmount("239", findSeries(payments, TODAY).single().expected)
        // One earlier payment is not enough to call the old price steady.
        assertNull(priceChange(monthly("2026-10", 5, "199", "239", "239"), big("12"), TODAY))
    }

    private fun big(text: String) = cz.vymak.lampyris.ui.history.big(text)
}
