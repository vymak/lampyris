package cz.vymak.lampyris.ui.outlook

import cz.vymak.lampyris.domain.model.Account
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
import cz.vymak.lampyris.ui.history.account
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.history
import cz.vymak.lampyris.ui.history.monthly
import cz.vymak.lampyris.ui.history.recurrence
import cz.vymak.lampyris.ui.history.subscription
import cz.vymak.lampyris.ui.history.transfer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class OutlookLogicTest {

    /** Every time another shop, so nothing repeats: [perWeek] a week for [weeks] weeks back from [TODAY]. */
    private fun shopping(perWeek: String, weeks: Int): List<HistoryEntry> = (0 until weeks).map { week ->
        entry(TODAY.minusDays(7L * week + listOf(0, 4, 2, 6, 1, 5, 3)[week % 7]).toString(), perWeek, "Shop $week")
    }

    private fun source(
        entries: List<HistoryEntry>,
        accounts: List<Account> = listOf(account("a", "10000")),
        subscriptions: List<Subscription> = emptyList(),
        recurrences: List<Recurrence> = emptyList(),
        from: String = "2025-11-17",
    ) = OutlookSource(history(entries, from), accounts, subscriptions, recurrences, CZK)

    private fun everyday(source: OutlookSource) = checkNotNull(outlookScope(source.accounts, null, CZK))

    @Test
    fun `9 a one-off expense counts on average, up to a month of everyday spending`() {
        val usual = usualSpending(weeks("1000", "1200", "1100", "900", "1300", "1000", "1100", "9000"), weeks("0", "0", "0", "0", "0", "0", "0", "0"))
        assertAmount("1145.3125", usual.perWeek)
        assertAmount("572.65625", usual.oneOff)
        assertAmount("2856.25", usual.leftOut)
        assertTrue(usual.deviation > 0)
    }

    private fun weeks(vararg amounts: String) = amounts.map(::big)

    @Test
    fun `14 a rare income counts up to a month of spending, a frequent one whole`() {
        val flat = List(10) { big("1000") }
        assertAmount("450", usualSpending(flat, weeks("0", "500", "0", "0", "0", "0", "90000", "0", "0", "0")).income)
        assertAmount("10000", usualSpending(flat, weeks("0", "20000", "0", "30000", "0", "25000", "0", "0", "25000", "0")).income)
    }

    private fun income(vararg payments: Pair<String, String>) =
        payments.map { (date, amount) -> entry(date, amount, "Employer", TransactionType.DEPOSIT) }

    @Test
    fun `a salary that is never the same counts, scattered payments count on average`() {
        val salary = source(shopping("700", 14) + income("2026-09-10" to "41200", "2026-10-09" to "44100", "2026-11-10" to "42800", "2026-12-10" to "43950"))
        val regular = checkNotNull(outlook(salary, everyday(salary), 30))
        assertEquals(listOf(day("2027-01-10")), regular.events.map { it.date })
        assertAmount("42800", regular.income)
        assertAmount("3000", regular.spending)
        assertEquals(IncomeKind.REGULAR, regular.incomeKind)

        val tips = source(
            shopping("700", 14) + income(
                "2026-09-25" to "14000", "2026-10-02" to "9000", "2026-10-14" to "28000", "2026-11-05" to "5000", "2026-11-26" to "14000", "2026-12-03" to "14000",
            ),
        )
        val average = checkNotNull(outlook(tips, everyday(tips), 28))
        assertEquals(emptyList<OutlookEvent>(), average.events)
        assertEquals(IncomeKind.AVERAGE, average.incomeKind)
        // 84 000 in 13 weeks, the best one of them cut to the edge of the usual ones.
        assertEquals(13, average.usual.weeks)
        assertAmount("23269.23", average.income)

        val nothing = source(shopping("700", 14))
        assertEquals(IncomeKind.NONE, checkNotNull(outlook(nothing, everyday(nothing), 30)).incomeKind)
        // A single account may well have none.
        assertEquals(IncomeKind.REGULAR, checkNotNull(outlook(nothing, checkNotNull(outlookScope(nothing.accounts, "a", CZK)), 30)).incomeKind)
    }

    @Test
    fun `17 two months of life after an old opening balance`() {
        val life = (0 until 36).map { i ->
            entry(TODAY.minusDays((i * 7 / 4).toLong()).toString(), (300 + i * 613 % 1900).toString(), listOf("Albert", "Lidl", "Shell", "Bistro")[i % 4])
        }
        val incomes = income("2026-11-05" to "128000", "2026-12-11" to "146000") +
            listOf("2026-11-12" to "450", "2026-11-26" to "1200", "2026-12-03" to "300")
                .mapIndexed { i, (date, amount) -> entry(date, amount, listOf("Eshop", "Insurer", "Shoes")[i], TransactionType.DEPOSIT) }
        val opening = entry("2025-12-31", "50000", "Opening", TransactionType.OPENING_BALANCE).copy(sourceId = "x", destinationId = "a")
        for (old in listOf(opening, entry("2026-01-15", "900", "Gift"))) {
            val source = source(life + incomes + old)
            val outlook = checkNotNull(outlook(source, everyday(source), 30))
            assertEquals(8, outlook.usual.weeks)
            assertAmount("128000", outlook.events.single().effect)
            assertEquals(IncomeKind.REGULAR, outlook.incomeKind)
            assertTrue(outlook.usual.perWeek > big("4000"))
        }
    }

    @Test
    fun `the accounts are used since the last long silence`() {
        fun every(days: Long, count: Int, until: LocalDate = TODAY) = (count - 1 downTo 0).map { until.minusDays(days * it) }
        assertEquals(TODAY.minusDays(57), activeSince(listOf(day("2025-12-31")) + every(3, 20), TODAY))
        // A month abroad, and an account with a payment a quarter.
        assertEquals(TODAY.minusDays(154), activeSince(every(3, 20, TODAY.minusDays(97)) + every(3, 20), TODAY))
        assertEquals(TODAY.minusDays(273), activeSince(every(91, 4), TODAY))
    }

    @Test
    fun `payments that vary make the range wider`() {
        val calm = UsualSpending(big("0"), big("0"), big("0"), 0.0, big("0"), 52)
        val event = OutlookEvent(TODAY.plusDays(10), "Client", OutlookEventKind.FOUND, big("30000"), deviation = 5000.0)
        val days = outlookDays(big("0"), TODAY, 30, listOf(event), calm, 2)
        assertAmount("0", days[8].high)
        assertAmount("36400", days[9].high)
        assertAmount("23600", days[29].low)
    }

    @Test
    fun `10 the balance day by day and its lowest point`() {
        val source = source(
            entries = shopping("700", 14),
            recurrences = listOf(
                recurrence("r", "Rent", "8000", TODAY.plusDays(5).dayOfMonth),
                recurrence("s", "Salary", "30000", TODAY.plusDays(10).dayOfMonth, type = TransactionType.DEPOSIT),
            ),
        )
        val outlook = checkNotNull(outlook(source, everyday(source), 30))
        fun balance(day: Int) = outlook.days[day - 1].balance
        assertAmount("1500", balance(5))
        assertAmount("1100", balance(9))
        assertAmount("31000", balance(10))
        assertAmount("29000", balance(30))
        assertEquals(TODAY.plusDays(9), outlook.lowest.date)
        assertAmount("29000", outlook.end.low)
        assertAmount("29000", outlook.end.high)
        assertNull(outlook.belowZero)
        assertNull(outlook.couldDrop)
        assertEquals(listOf(OutlookEventKind.RECURRENCE), outlook.events.map { it.kind }.distinct())

        val trial = outlook.withPurchase(big("1200"), TODAY.plusDays(3))
        assertAmount("9800", trial.days[1].balance)
        assertAmount("-100", trial.lowest.balance)
        assertEquals(TODAY.plusDays(9), trial.belowZero)
    }

    /** One Wednesday is left, but a month ago it was not the only one. */
    @Test
    fun `the look back has all payments of a recurring transaction that is about to end`() {
        val lunch = recurrence("r", "Lunch", "100", 1, firstDate = "2026-07-01", repetitions = 26).copy(
            latestDate = day("2026-12-16"),
            repetitions = listOf(RecurrenceRepetition("1", RepetitionType.WEEKLY, "3", 0, WeekendHandling.KEEP, null, listOf(day("2026-12-23")))),
        )
        val source = source(shopping("700", 14), recurrences = listOf(lunch))
        fun due(asOf: LocalDate) =
            checkNotNull(outlook(source, everyday(source), 30, asOf)).events.filter { it.kind == OutlookEventKind.RECURRENCE }.map { it.date }
        assertEquals(listOf("2026-11-25", "2026-12-02", "2026-12-09", "2026-12-16").map(::day), due(TODAY.minusDays(30)))
        assertEquals(listOf(day("2026-12-23")), due(TODAY))
    }

    @Test
    fun `fewer than eight weeks are no history`() {
        val short = source(shopping("700", 7) + entry("2026-10-29", "700", "Shop"))
        assertNull(outlook(short, everyday(short), 30))
        // 56 days including today are exactly eight weeks.
        val enough = source(shopping("700", 7) + entry("2026-10-28", "700", "Shop"))
        assertAmount("700", checkNotNull(outlook(enough, everyday(enough), 30)).usual.perWeek)
        // Payments of other accounts are no history of these.
        val other = source(shopping("700", 7) + entry("2026-06-01", "50", "Shop", account = "b"))
        assertNull(outlook(other, everyday(other), 30))
    }

    @Test
    fun `a subscription without a known account is only in the everyday accounts`() {
        val source = source(shopping("700", 14), subscriptions = listOf(subscription("s", "Gym", "2026-01-15", "890")))
        val everyday = checkNotNull(outlook(source, everyday(source), 30))
        assertEquals(listOf(day("2027-01-15")), everyday.events.map { it.date })
        assertAmount("-890", everyday.events.single().effect)
        assertEquals(0, everyday.unassigned)
        val single = checkNotNull(outlook(source, checkNotNull(outlookScope(source.accounts, "a", CZK)), 30))
        assertEquals(emptyList<OutlookEvent>(), single.events)
        assertEquals(1, single.unassigned)
    }

    @Test
    fun `a payment entered ahead stands for the regular one`() {
        val rent = monthly("2026-08", 28, "8000", "8000", "8000", "8000", party = "Landlord")
        val source = source(shopping("700", 14) + rent + entry("2026-12-30", "8200", "Landlord", description = "Rent with heating"))
        val events = checkNotNull(outlook(source, everyday(source), 60)).events
        assertEquals(listOf("2026-12-30", "2027-01-28"), events.map { it.date.toString() })
        assertEquals(listOf(OutlookEventKind.PLANNED, OutlookEventKind.FOUND), events.map { it.kind })
        assertEquals("Rent with heating", events.first().name)
        assertAmount("-8200", events.first().effect)
    }

    @Test
    fun `the everyday accounts are without savings, single ones in their own currency`() {
        val accounts = listOf(
            account("a", "10000", virtual = "2000"), account("c", "-3000", role = "ccAsset"), account("s", "90000", role = "savingAsset"),
            account("e", "500", currency = EUR), account("n", "1", inNetWorth = false), account("x", "1", active = false),
        )
        val everyday = checkNotNull(outlookScope(accounts, null, CZK))
        assertEquals(setOf("a", "c"), everyday.accountIds)
        assertAmount("5000", everyday.start)
        assertEquals("EUR", outlookScope(accounts, "e", CZK)?.currency?.code)
        assertNull(outlookScope(accounts, "x", CZK))
        assertEquals(setOf("s"), outlookScope(accounts.filter { it.id == "s" }, null, CZK)?.accountIds)
        assertNull(outlookScope(emptyList(), null, CZK))
    }

    @Test
    fun `a transfer inside the scope changes nothing, one out of it is spending`() {
        val accounts = listOf(account("a", "10000"), account("b", "0"), account("s", "0", role = "savingAsset"))
        val payments = shopping("700", 14) + transfer("2026-12-20", "300", "a", "b") + transfer("2026-12-19", "400", "a", "s")
        val source = source(payments, accounts)
        val scope = everyday(source)
        val regular = cz.vymak.lampyris.ui.regular.regularPayments(source.history.entries, emptyList(), emptyList(), TODAY, TODAY)
        val weeks = checkNotNull(irregularWeeks(source.history.entries, source.history.from, TODAY, scope, regular)).spending
        assertAmount("1100", weeks.first())
        assertAmount("700", weeks[1])
    }

    @Test
    fun `the look back compares with what really happened`() {
        val rent = monthly("2026-06", 28, "3000", "3000", "3000", "3000", "3000", "3000", party = "Landlord")
        // Something nobody could know: a repair three weeks ago.
        val source = source(shopping("700", 28) + rent + entry("2026-12-01", "4000", "Repair"))
        val checks = lookBack(source, everyday(source))
        assertEquals(listOf("2026-12-22", "2026-11-22", "2026-10-23"), checks.map { it.date.toString() })
        assertAmount("10000", checks[0].actual)
        // Then 10000 + 4000 + 3000 (rent) + the shopping since; expected without the repair.
        assertTrue(checks[0].expected.balance > checks[0].actual + big("3500"))
        assertFalse(checks[0].inRange)
        // The history must reach eight weeks before the day.
        assertEquals(1, lookBack(source(shopping("700", 28), from = "2026-09-20"), everyday(source)).size)
    }
}
