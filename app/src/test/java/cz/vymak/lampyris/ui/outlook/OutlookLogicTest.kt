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
import java.math.BigDecimal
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
    fun `a payment entered ahead stands for one due date of one payment`() {
        fun income(date: String, amount: String) = entry(date, amount, "Employer", type = TransactionType.DEPOSIT)
        val salary = (8..12).map { income("2026-%02d-10".format(it), "42000") }
        fun events(vararg planned: HistoryEntry, regular: List<HistoryEntry> = salary) =
            source(shopping("700", 14) + regular + planned).let { checkNotNull(outlook(it, everyday(it), 30)).events }.map { "${it.date} ${it.kind} ${it.effect.toPlainString()}" }
        // A bonus from the employer is not the salary.
        assertEquals(listOf("2027-01-10 FOUND 42000", "2027-01-12 PLANNED 5000"), events(income("2027-01-12", "5000")))
        assertEquals(listOf("2027-01-10 FOUND 42000", "2027-01-12 PLANNED 25000"), events(income("2027-01-12", "25000").copy(description = "Bonus")))
        assertEquals(listOf("2027-01-12 PLANNED 45000"), events(income("2027-01-12", "45000").copy(description = "January")))
        assertEquals(listOf("2027-01-12 PLANNED 90000"), events(income("2027-01-12", "90000").copy(description = "January and a bonus")))
        // Paid sooner for the same price.
        assertEquals(listOf("2026-12-30 PLANNED 42000"), events(income("2026-12-30", "42000")))
        // Two contracts at one company: the entered one stands for the one that costs as much.
        val insurance = monthly("2026-08", 8, *Array(5) { "4800" }, party = "Insurance") + monthly("2026-08", 10, *Array(5) { "1200" }, party = "Insurance")
        assertEquals(listOf("2027-01-08 FOUND -4800", "2027-01-09 PLANNED -1200"), events(entry("2027-01-09", "1200", "Insurance"), regular = insurance))
        // One entry does not pay two weeks.
        val weekly = (0..11L).map { entry(day("2026-12-18").minusWeeks(it).toString(), "350", "Lessons") }
        assertEquals(
            listOf("2026-12-26 PLANNED -350", "2027-01-01 FOUND -350", "2027-01-08 FOUND -350", "2027-01-15 FOUND -350"),
            events(entry("2026-12-26", "350", "Lessons"), regular = weekly),
        )
    }

    @Test
    fun `a payment entered ahead in parts nobody linked counts once`() {
        // Since November the rule links none of them, and each month is called otherwise.
        fun paid(date: String, isLinked: Boolean, internet: String) = listOf("Operator" to "451", "Internet a.s." to internet).map { (party, amount) ->
            entry(date, amount, party, groupId = date, subscriptionId = "s".takeIf { isLinked }, description = "$party ${day(date).month}")
        }
        val bills = (1..12).flatMap { paid("2026-%02d-05".format(it), it < 11, if (it < 11) "175" else "204") }
        val phone = subscription("s", "Mobil", "2026-01-05", min = "626")
        fun events(vararg planned: HistoryEntry) = source(shopping("700", 14) + bills + planned, subscriptions = listOf(phone))
            .let { checkNotNull(outlook(it, everyday(it), 30)).events }.map { "${it.date} ${it.kind} ${it.effect.toPlainString()}" }
        assertEquals(listOf("2027-01-05 SUBSCRIPTION -655"), events())
        assertEquals(listOf("2027-01-04 PLANNED -655"), events(*paid("2027-01-04", false, "204").toTypedArray()))
    }

    @Test
    fun `a linked payment entered ahead stands for its subscription whatever it costs`() {
        val gym = subscription("s", "Gym", "2026-01-28", "500")
        val paid = monthly("2026-08", 28, "500", "500", "500", "500", party = "Fitness", subscriptionId = "s")
        fun events(planned: HistoryEntry, recurrences: List<Recurrence> = emptyList()) =
            source(shopping("700", 14) + paid + planned, subscriptions = listOf(gym), recurrences = recurrences)
                .let { checkNotNull(outlook(it, everyday(it), 30)).events }.map { "${it.date} ${it.kind} ${it.effect.toPlainString()}" }
        val yearly = entry("2026-12-29", "5400", "Fitness", subscriptionId = "s")
        assertEquals(listOf("2026-12-29 PLANNED -5400"), events(yearly))
        // The same when a recurring transaction pays it.
        val recurring = recurrence("r", "Gym", "500", 28, party = "Fitness")
        assertEquals(listOf("2026-12-29 PLANNED -5400"), events(yearly, listOf(recurring)))
        // Without the link it is something else that is bought there, and linked to another subscription it stands for that one.
        assertEquals(2, events(entry("2026-12-29", "5400", "Fitness")).size)
        val swimming = subscription("t", "Swimming", "2026-01-27", "500")
        val both = source(
            shopping("700", 14) + paid + monthly("2026-08", 27, "500", "500", "500", "500", party = "Fitness", subscriptionId = "t") + entry("2026-12-28", "500", "Fitness", subscriptionId = "t"),
            subscriptions = listOf(gym, swimming),
        )
        assertEquals(listOf("Gym", "Fitness"), checkNotNull(outlook(both, everyday(both), 14)).events.map { it.name })
    }

    @Test
    fun `a payment due behind the end is not mistaken for one due before it`() {
        // Seven days: the first one is due on the 28th, the second one on the 30th and entered for that day.
        val paid = monthly("2026-08", 28, "449", "449", "449", "449", party = "Operator") + monthly("2026-08", 30, "599", "599", "599", "599", party = "Operator")
        val source = source(shopping("700", 14) + paid + entry("2026-12-30", "599", "Operator"))
        assertEquals(listOf("2026-12-28"), checkNotNull(outlook(source, everyday(source), 7)).events.map { it.date.toString() })
    }

    @Test
    fun `how much a payment differs is told in the currency of the account`() {
        // About 450 euros in crowns every month; the crowns differ by hundreds.
        val saved = listOf("11200", "11400", "10600", "11000", "10200").mapIndexed { i, amount ->
            transfer("2026-%02d-05".format(8 + i), amount, "a", "e").copy(foreignAmount = big(amount).divide(big("25")), foreignCurrency = EUR)
        }
        val euros = (0..60L).map { entry(TODAY.minusDays(2 * it).toString(), "${3 + it * it % 11}", "Shop ${it % 7}", account = "e", currency = EUR) }
        val source = source(saved + euros, listOf(account("a", "90000"), account("e", "500", currency = EUR)))
        val event = checkNotNull(outlook(source, checkNotNull(outlookScope(source.accounts, "e", CZK)), 30)).events.single()
        assertTrue(event.effect > big("400") && event.deviation in 5.0..40.0, "$event")
    }

    @Test
    fun `days nobody has entered yet do not make the outlook better`() {
        val rent = monthly("2026-06", 5, *Array(6) { "12000" }, party = "Landlord")
        val salary = (6..11).map { entry("2026-%02d-10".format(it), "42000", "Employer", type = TransactionType.DEPOSIT) }
        // Every third day until the end of November, then nothing: the next statement comes in January.
        val days = (0..60L).map { entry(day("2026-11-30").minusDays(3 * it).toString(), "300", "Shop") }
        val source = source(days + rent + salary)
        val outlook = checkNotNull(outlook(source, everyday(source), 30))
        assertEquals(mapOf("a" to day("2026-11-30")), outlook.behind)
        // Weeks with two and three purchases; the empty ones after November would make it 610.
        assertTrue((outlook.usual.perWeek - big("700")).abs() < big("15"), outlook.usual.perWeek.toPlainString())
        // December's rent and salary are missing in the balance as well as January's, and so are 22 days of shopping.
        assertEquals(
            listOf("2026-12-23 UNKNOWN_DAYS true", "2026-12-23 FOUND true", "2026-12-23 FOUND true", "2027-01-05 FOUND false", "2027-01-10 FOUND false"),
            outlook.events.map { "${it.date} ${it.kind} ${it.late}" },
        )
        assertTrue((outlook.events.first().effect + big("2200")).abs() < big("50"), outlook.events.first().effect.toPlainString())
        assertTrue((outlook.end.balance - big("${10000 + 2 * 30000 - 52 * 100}")).abs() < big("200"), outlook.end.balance.toPlainString())
        // Nobody knows the balance of the last 30 days, so they are not compared.
        assertEquals(listOf("2026-11-22", "2026-10-23"), lookBack(source, everyday(source)).map { it.date.toString() })
    }

    @Test
    fun `only the account that is behind gets what is missing there`() {
        val accounts = listOf(account("a", "10000"), account("b", "5000"))
        // Both are used every other day; the statement of the second one ends in November and pays the rent.
        fun days(account: String, until: String, amount: String) = (0..60L).map { entry(day(until).minusDays(2 * it).toString(), amount, "Shop", account = account) }
        val rent = (8..11).map { entry("2026-%02d-05".format(it), "9000", "Landlord", account = "b") }
        val source = source(days("a", "2026-12-22", "200") + days("b", "2026-11-30", "100") + rent, accounts)
        val both = checkNotNull(outlook(source, everyday(source), 30))
        assertEquals(mapOf("b" to day("2026-11-30")), both.behind)
        assertEquals(listOf("UNKNOWN_DAYS true", "FOUND true", "FOUND false"), both.events.map { "${it.kind} ${it.late}" })
        // 22 days of the second one only.
        assertTrue((both.events.first().effect + big("1100")).abs() < big("60"), both.events.first().effect.toPlainString())
        assertEquals(emptyMap<String, LocalDate>(), checkNotNull(outlook(source, checkNotNull(outlookScope(accounts, "a", CZK)), 30)).behind)
        // An account that is hardly ever used is only quiet, and one that is silent for months is not used any more.
        for (quiet in listOf(rent, days("b", "2026-09-12", "100"))) {
            val calm = source(days("a", "2026-12-22", "200") + quiet, accounts)
            assertEquals(emptyMap<String, LocalDate>(), checkNotNull(outlook(calm, everyday(calm), 30)).behind)
        }
        // What the server enters by itself and the other side of a transfer do not say that the user has entered anything.
        val booked = recurrence("r", "Gym", "500", 15, party = "Fitness")
        val automatic = (6..12).map { entry("2026-%02d-15".format(it), "500", "Fitness", account = "b") } + transfer("2026-12-20", "3000", "a", "b")
        val late = source(days("a", "2026-12-22", "200") + days("b", "2026-11-30", "100") + rent + automatic, accounts, recurrences = listOf(booked))
        assertEquals(setOf("b"), checkNotNull(outlook(late, everyday(late), 30)).behind.keys)
    }

    @Test
    fun `an account that is no longer used takes nothing away`() {
        fun days(account: String, from: String, until: String) = generateSequence(day(from)) { it.plusDays(2) }.takeWhile { !it.isAfter(day(until)) }
            .map { entry(it.toString(), "600", "Shop ${it.dayOfMonth % 7}", account = account) }.toList()
        val salary = income(*(8..12).map { "2026-%02d-10".format(it) to "40000" }.toTypedArray())
        fun unknown(balance: String, entries: List<HistoryEntry>): BigDecimal? {
            val source = source(entries + salary, listOf(account("a", "50000"), account("c", balance)))
            return checkNotNull(outlook(source, everyday(source), 30)).events.singleOrNull { it.kind == OutlookEventKind.UNKNOWN_DAYS }?.effect
        }
        // The shopping goes from another account now: nothing is on the old one, or all of it is known from the new one.
        val moved = days("c", "2026-06-01", "2026-11-25") + days("a", "2026-11-27", "2026-12-22")
        assertNull(unknown("0", moved))
        assertNull(unknown("9000", moved))
        // A wallet nobody keeps up cannot lose more than there is in it; a statement that is late can.
        val wallet = days("a", "2026-06-01", "2026-12-22") + days("c", "2026-06-02", "2026-11-26")
        assertAmount("-350", checkNotNull(unknown("350", wallet)))
        // Nor does one dear purchase elsewhere say that the shopping has moved.
        assertTrue(checkNotNull(unknown("30000", wallet + entry("2026-12-10", "15000", "Television"))) < big("-7000"))
        assertTrue(checkNotNull(unknown("30000", wallet)) < big("-7000"))
    }

    @Test
    fun `a transfer that is entered already is not expected in the days nobody has entered yet again`() {
        // Something is put aside every month, on another day and another sum every time; the statement ends on 12 December.
        val saved = listOf(
            "02-11" to 14000, "03-27" to 6000, "04-08" to 12000, "05-19" to 15000, "06-30" to 7000, "07-14" to 10000, "08-26" to 5000, "09-09" to 13000, "10-23" to 8000, "11-04" to 11000,
        ).map { (day, amount) -> transfer("2026-$day", "$amount", "a", "s") }
        val bought = spent("2026-12-12", count = 160) { 300 }
        fun look(vararg since: HistoryEntry) = outlookSource(bought + saved + since, listOf(account("a", "40000"), account("s", "90000", role = "savingAsset"))).look()
        // Ten days: 1500 for shopping, and what is put aside on average, until it is known.
        val known = look(transfer("2026-12-16", "12000", "a", "s"))
        assertEquals(-1500.0, checkNotNull(known.unknownDays()).toDouble(), 50.0)
        assertTrue(checkNotNull(look().unknownDays()) < -3000)
        // The coming weeks count with it again.
        assertTrue(known.usual.oneOff > big("1000"))
    }

    @Test
    fun `a card out of use for a while takes nothing away beside dear purchases of before`() {
        val paid = income(*(8..12).map { "2026-%02d-10".format(it) to "40000" }.toTypedArray())
        // Every fifth week something dear is bought from the main account too, so its average week costs more than an ordinary one.
        val dear = (0..4).map { entry(day("2026-11-05").minusDays(35L * it).toString(), "${8000 + 500 * it}", "Obchod ${"abcde"[it]}") }
        val main = spent("2026-11-09", count = 60) { 250 + it * 37 % 100 }
        val card = spent("2026-11-10", count = 60, from = "c") { 250 + it * 53 % 100 }
        fun since(step: Int) = spent(TODAY.toString(), step, count = 60) { 250 + it * 41 % 100 }.filter { it.date.isAfter(day("2026-11-10")) }
        fun lost(entries: List<HistoryEntry>) = outlookSource(paid + dear + main + card + entries, listOf(account("a", "50000"), account("c", "20000"))).look().unknownDays()
        // Everything goes from the main account now, every day instead of every other day.
        assertNull(lost(since(1)))
        // As much as before from the main one, whatever one of the purchases cost: those of the card are not entered yet.
        for (list in listOf(since(2), since(2) + entry("2026-12-01", "25000", "Lednice"))) assertEquals(-21 * 300.0, checkNotNull(lost(list)).toDouble(), 700.0)
    }

    @Test
    fun `a card that is used only since summer has not taken the shopping over`() {
        val paid = income(*(8..12).map { "2026-%02d-10".format(it) to "40000" }.toTypedArray()).map { it.copy(destinationId = "c") }
        val main = spent("2026-11-30", step = 3, count = 110) { 300 }
        // Somebody else in the household has it, for as many purchases a week as ever since.
        fun lost(count: Int) = outlookSource(paid + main + spent(TODAY.toString(), count = count, from = "c") { 250 }, listOf(account("a", "50000"), account("c", "20000"))).look().unknownDays()
        for (count in listOf(50, 60, 90, 160)) assertEquals(-22 * 100.0, checkNotNull(lost(count)).toDouble(), 150.0, "$count")
        // One that came with the end of the statement has.
        assertNull(lost(12))
    }

    @Test
    fun `no transfer comes from or goes to an account archived since, but the look back does not know that yet`() {
        for ((from, to) in listOf("z" to "a", "a" to "z")) {
            val moved = (6..11).map { transfer("2026-%02d-24".format(it), "20000", from, to) }
            fun source(active: Boolean, vararg recurrences: Recurrence) =
                outlookSource(shopping("700", 30) + moved, listOf(account("a", "10000"), account("z", "10000", active = active)), recurrences = recurrences.toList())
            fun scope(source: OutlookSource) = checkNotNull(outlookScope(source.accounts, "a", CZK))
            fun dates(source: OutlookSource) = checkNotNull(outlook(source, scope(source), 60)).events.map { it.date.toString() }
            assertEquals(listOf("2026-12-24", "2027-01-24"), dates(source(active = true)), from)
            assertEquals(emptyList<String>(), dates(source(active = false)), from)
            val then = lookBack(source(active = false), scope(source(active = false))).first()
            assertEquals("2026-12-22", then.date.toString(), from)
            assertTrue((then.expected.balance - then.actual).abs() < big("1000"), "$then")
            // What the server makes by itself goes on until the user stops it.
            val order = recurrence("r", "Transfer", "20000", 24, type = TransactionType.TRANSFER).let { one ->
                one.copy(transactions = one.transactions.map { it.copy(sourceId = from, destinationId = to) })
            }
            assertEquals(listOf("2026-12-24", "2027-01-24"), dates(source(active = false, order)), from)
        }
    }

    @Test
    fun `a credit card repaid in full is still behind until its statement comes`() {
        val salary = income(*(8..12).map { "2026-%02d-10".format(it) to "40000" }.toTypedArray())
        val daily = (0..100L).map { entry(TODAY.minusDays(it).toString(), "${50 + it % 40}", "Bakery ${it % 5}") }
        val card = (0..60L).map { entry(day("2026-11-30").minusDays(2 * it).toString(), "${300 + it * it % 700}", "Shop ${it % 7}", account = "c") }
        for (balance in listOf("0", "-1")) {
            val source = source(salary + daily + card + transfer("2026-12-15", "9000", "a", "c"), listOf(account("a", "50000"), account("c", balance, role = "ccAsset")))
            assertEquals(setOf("c"), checkNotNull(outlook(source, everyday(source), 30)).behind.keys, balance)
        }
    }

    @Test
    fun `the look back counts with a recurring transaction that has ended since`() {
        val loan = (1..12).map { entry("2026-%02d-10".format(it), "15000", "Bank") }
        val wages = income(*(1..12).map { "2026-%02d-15".format(it) to "40000" }.toTypedArray())
        val ended = recurrence("r", "Loan", "15000", 10, party = "Bank").copy(repeatUntil = day("2026-12-10"), latestDate = day("2026-12-10"))
        val source = source(shopping("700", 50) + loan + wages, recurrences = listOf(ended), from = "2025-12-20")
        val checks = lookBack(source, everyday(source))
        assertEquals(3, checks.size)
        for (check in checks) assertTrue((check.expected.balance - check.actual).abs() < big("1500"), "$check")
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
