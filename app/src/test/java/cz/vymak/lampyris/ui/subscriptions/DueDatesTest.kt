package cz.vymak.lampyris.ui.subscriptions

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.notifications.dueSubscriptions
import cz.vymak.lampyris.notifications.subscriptionCheckPeriod
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.dashboard.upcomingPayments
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/** Which due date a payment is for, with the same cases and numbers as in Lampyris web (subscriptionMath.test.ts). */
class DueDatesTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)
    private val today = day("2026-12-10")
    private val december = Period(day("2026-12-01"), day("2026-12-31"))

    private fun day(text: String): LocalDate = LocalDate.parse(text)
    private fun days(vararg texts: String): List<LocalDate> = texts.map(::day)

    private fun sub(
        date: String? = "2025-10-07",
        frequency: String = "monthly",
        end: String? = null,
        min: String = "259",
        max: String = min,
        payDates: List<LocalDate> = emptyList(),
        paid: List<PaidDate> = emptyList(),
        next: String? = null,
        active: Boolean = true,
    ) = Subscription(
        id = "1", name = "Služba", currency = czk, amountMin = BigDecimal(min), amountMax = BigDecimal(max), date = date?.let(::day),
        endDate = end?.let(::day), repeatFrequency = frequency, skip = 0, active = active, payDates = payDates, paidDates = paid,
        nextExpectedMatch = next?.let(::day), notes = null, groupTitle = null,
    )

    private fun paid(date: String, amount: String? = null, currency: Currency = czk, group: String = date) =
        PaidDate(group, "$group-$amount", day(date), amount?.let { Money(BigDecimal(it), currency) })

    private fun paidOn(vararg dates: String): List<PaidDate> = dates.map { paid(it) }

    /** The item for [period] of a subscription paid on its paid dates, from what the screen loads. */
    private fun loaded(subscription: Subscription, period: Period, today: String): SubscriptionItem {
        val range = settlingRange(period, day(today))
        return buildSubscriptionItem(subscription.copy(paidDates = subscription.paidDates.filter { it.date in range }), period, day(today))
    }

    private fun check(item: SubscriptionItem, status: SubscriptionStatus, unpaid: List<LocalDate> = emptyList(), next: String? = null, about: String = "") {
        assertEquals(status to unpaid, item.status to item.unpaidDates, about)
        if (next != null) assertEquals(day(next), item.nextDate, about)
    }

    @Test
    fun `a rent sent a few days before the month is paid`() {
        // Due on Sunday 1 November, sent on Friday; loaded for the month and the days around it, as the screen does.
        val rent = sub("2026-01-01", payDates = days("2026-11-01", "2026-12-01", "2027-01-01"), paid = paidOn("2026-10-01", "2026-10-30"), next = "2026-11-01")
        val november = buildSubscriptionItem(rent, Period(day("2026-11-01"), day("2026-11-30")), day("2026-11-10"))
        check(november, SubscriptionStatus.PAID, next = "2026-12-01")
        assertEquals(emptyList<PaidDate>() to days("2026-10-30"), november.paidDates to november.paidAround.map { it.date })
        assertEquals(0, november.overdueCount)
        // The money left in October and counts there.
        val october = buildSubscriptionItem(rent, Period(day("2026-10-01"), day("2026-10-31")), day("2026-11-10"))
        check(october, SubscriptionStatus.PAID)
        assertEquals(2 to 0, october.paidDates.size to october.paidAround.size)
    }

    @Test
    fun `a date at the end of the month paid in the next one is paid`() {
        val s = sub("2026-01-31", paid = paidOn("2026-11-02"))
        check(buildSubscriptionItem(s, Period(day("2026-10-01"), day("2026-10-31")), day("2026-11-10")), SubscriptionStatus.PAID, next = "2026-11-30")
        val november = buildSubscriptionItem(s, Period(day("2026-11-01"), day("2026-11-30")), day("2026-11-10"))
        check(november, SubscriptionStatus.EXPECTED, days("2026-11-30"))
        assertEquals(emptyList<PaidDate>(), november.paidAround)
    }

    @Test
    fun `a month nobody paid stays overdue, also between paid ones`() {
        val s = sub("2026-01-05", payDates = days("2027-01-05"), paid = paidOn("2026-10-05", "2026-12-04"))
        check(buildSubscriptionItem(s, Period(day("2026-11-01"), day("2026-11-30")), today), SubscriptionStatus.OVERDUE, days("2026-11-05"))
    }

    @Test
    fun `a late payment or the second half of one is not for the next date`() {
        fun item(date: String, today: String, vararg paid: String) = buildSubscriptionItem(sub(date, paid = paidOn(*paid)), december, day(today))
        // The rent for 5 November came on the 23rd, nearer to 5 December.
        check(item("2026-01-05", "2026-12-01", "2026-11-23"), SubscriptionStatus.EXPECTED, days("2026-12-05"), "2026-12-05")
        check(item("2026-01-01", "2026-12-10", "2026-11-01", "2026-11-17"), SubscriptionStatus.OVERDUE, days("2026-12-01"))
        // Due on the 1st, always paid on the 20th.
        check(item("2026-01-01", "2026-12-24", "2026-11-20", "2026-12-20"), SubscriptionStatus.PAID, next = "2027-01-01")
    }

    @Test
    fun `who pays an invoice as soon as it comes is known`() {
        // Due on the 19th, always paid on the 6th: nearer to the date before than a payment usually comes.
        val sixth = (7..12).map { "2026-%02d-06".format(it) }.toTypedArray()
        for (now in listOf("2026-12-10", "2026-12-21")) {
            check(loaded(sub("2026-01-19", paid = paidOn(*sixth)), december, now), SubscriptionStatus.PAID, next = "2027-01-19", about = now)
        }
        // The one of December has not been paid.
        check(loaded(sub("2026-01-19", paid = paidOn(*sixth).dropLast(1)), december, "2026-12-21"), SubscriptionStatus.OVERDUE, days("2026-12-19"))
        // Every week on Sunday, paid on Thursday.
        val thursdays = (0L until 18).map { paid(day("2026-08-13").plusWeeks(it).toString()) }
        val week = Period(day("2026-12-07"), day("2026-12-13"))
        check(loaded(sub("2026-01-04", "weekly", paid = thursdays), week, "2026-12-11"), SubscriptionStatus.PAID, next = "2026-12-20")
    }

    @Test
    fun `every day of a year is right about who pays up to two weeks ahead or after`() {
        val year = generateSequence(day("2026-01-01")) { it.plusDays(1) }.takeWhile { it.year == 2026 }.toList()
        for (off in -14L..15L) {
            val payments = sub("2025-08-19").occurrences(day("2025-08-01"), day("2027-01-31"))!!.map { it to it.plusDays(off) }
            for (now in year) {
                val next = Period(now, now.plusDays(30))
                val range = settlingRange(next, now)
                val s = sub("2025-08-19", paid = payments.filter { (_, paid) -> !paid.isAfter(now) && paid in range }.map { paid(it.second.toString()) })
                val open = payments.filter { (due, paid) -> paid.isAfter(now) && due in next }.map { it.first }
                assertEquals(open, s.openDates(next), "$off days, on $now")
            }
        }
    }

    @Test
    fun `who pays a quarterly invoice a month ahead and who has just begun to pay sooner is known`() {
        val insurance = sub("2025-12-01", "quarterly", paid = paidOn("2026-05-02", "2026-08-02", "2026-11-01"))
        for (now in listOf("2026-11-10", "2026-12-24")) check(loaded(insurance, december, now), SubscriptionStatus.PAID, next = "2027-03-01", about = now)
        // Months late for September.
        check(loaded(insurance.copy(paidDates = paidOn("2026-06-01", "2026-10-25")), december, "2026-12-24"), SubscriptionStatus.OVERDUE, days("2026-12-01"))
        check(loaded(sub("2026-11-19", paid = paidOn("2026-11-06", "2026-12-06")), december, "2026-12-24"), SubscriptionStatus.PAID, next = "2027-01-19")
        // In halves from the beginning.
        check(loaded(sub("2026-11-01", paid = paidOn("2026-11-01", "2026-11-17")), december, "2026-12-24"), SubscriptionStatus.OVERDUE, days("2026-12-01"))
    }

    @Test
    fun `one payment made much sooner is for the next date when all dates until then are paid`() {
        val fifth = arrayOf("2026-08-05", "2026-09-05", "2026-10-05", "2026-11-05")
        fun item(vararg paid: String) = loaded(sub("2026-01-05", paid = paidOn(*paid)), december, "2026-12-08")
        check(item(*fifth, "2026-11-24"), SubscriptionStatus.PAID, next = "2027-01-05")
        // The one of November came late, or the money for October came in November: the next date is still to be paid.
        check(item("2026-08-05", "2026-09-05", "2026-10-05", "2026-11-24"), SubscriptionStatus.OVERDUE, days("2026-12-05"))
        check(item("2026-08-05", "2026-09-05", "2026-11-05", "2026-11-24"), SubscriptionStatus.OVERDUE, days("2026-12-05"))
        // Halves on the 1st and the 17th.
        val halves = (8..11).flatMap { listOf("2026-%02d-01".format(it), "2026-%02d-17".format(it)) }.toTypedArray()
        check(loaded(sub("2026-01-01", paid = paidOn(*halves)), december, "2026-12-10"), SubscriptionStatus.OVERDUE, days("2026-12-01"))
    }

    @Test
    fun `a payment made ahead counts for one date only`() {
        val s = sub("2026-01-01", paid = paidOn("2026-08-31", "2026-09-30", "2026-10-30", "2026-12-30"))
        fun month(from: String, until: String) = buildSubscriptionItem(s, Period(day(from), day(until)), day("2027-01-05"))
        check(month("2026-11-01", "2026-11-30"), SubscriptionStatus.PAID)
        check(month("2026-12-01", "2026-12-31"), SubscriptionStatus.OVERDUE, days("2026-12-01"))
        check(month("2027-01-01", "2027-01-31"), SubscriptionStatus.PAID, next = "2027-02-01")
        assertEquals(days("2026-12-01"), month("2026-01-01", "2026-12-31").unpaidDates)
    }

    @Test
    fun `how far ahead a payment may come depends on the frequency`() {
        fun open(s: Subscription, vararg paid: String) = s.copy(paidDates = paidOn(*paid)).openDates(december)
        // Weekly on Sundays: Friday pays this one, Thursday the last one.
        val weekly = sub("2026-12-06", "weekly", end = "2026-12-20")
        assertEquals(days("2026-12-20"), open(weekly, "2026-12-04", "2026-12-11"))
        assertEquals(days("2026-12-13", "2026-12-20"), open(weekly, "2026-12-04", "2026-12-10"))
        assertEquals(days("2026-12-11", "2026-12-12"), open(sub("2026-12-01", "daily", end = "2026-12-12"), "2026-12-10"))
        assertEquals(days(), open(sub("2025-12-20", "yearly"), "2026-11-20"))
        // After the end there is nothing else to pay for, before the start nothing yet.
        assertEquals(days(), open(sub("2026-01-05", end = "2026-12-20"), "2027-01-20"))
        assertEquals(days("2026-12-20"), open(sub("2026-12-20"), "2026-12-01"))
    }

    @Test
    fun `the next payment is behind those already made ahead`() {
        val s = sub("2026-01-01", payDates = days("2027-01-01"), paid = paidOn("2026-12-01", "2026-12-30"), next = "2027-01-01")
        assertEquals(day("2027-02-01"), buildSubscriptionItem(s, december, day("2026-12-31")).nextDate)

        // Due on the 25th, the one of December paid on the 22nd: a paid date is not announced beside another month.
        val internet = sub("2026-01-25", paid = paidOn("2026-08-25", "2026-09-25", "2026-10-25", "2026-11-25", "2026-12-22"))
        check(loaded(internet, Period(day("2026-10-01"), day("2026-10-31")), "2026-12-24"), SubscriptionStatus.PAID, next = "2027-01-25")
        assertEquals(day("2027-01-25"), loaded(internet, Period(day("2026-08-01"), day("2026-08-31")), "2026-12-24").nextDate)
        // Months ahead, where nothing is due any more.
        val half = sub("2026-01-25", "half-year", paid = paidOn("2026-07-25", "2026-12-22"))
        check(loaded(half, Period(day("2027-05-01"), day("2027-05-31")), "2026-12-24"), SubscriptionStatus.NOT_DUE, next = "2027-07-25")
    }

    @Test
    fun `a payment made ahead is no longer announced by the overview and the notifications`() {
        // Internet for the 25th paid on the 22nd: the server still lists the 25th, it comes after the last payment.
        val now = day("2026-12-24")
        val internet = sub("2025-03-25", payDates = days("2026-12-25", "2027-01-25"), paid = paidOn("2026-11-25", "2026-12-22"))
        fun upcoming(s: Subscription) = upcomingPayments(listOf(s), now, now.plusDays(30)).map { it.date }
        assertEquals(days(), upcoming(internet))
        val unpaid = internet.copy(paidDates = paidOn("2026-11-25"))
        assertEquals(days("2026-12-25"), upcoming(unpaid))
        assertEquals(days(), upcoming(unpaid.copy(endDate = day("2026-12-10"))))
        // After a late payment the next date stays.
        assertEquals(days("2026-12-05"), upcomingPayments(listOf(sub("2026-01-05", paid = paidOn("2026-11-23"))), day("2026-12-01"), day("2026-12-31")).map { it.date })

        // Always paid 13 days ahead: the check has to know the payments of the months before.
        val range = subscriptionCheckPeriod(now, leadDays = 3)
        val phone = (8..12).map { paid("2026-%02d-14".format(it)) }.filter { it.date in range }
        assertEquals(emptyList<LocalDate>(), dueSubscriptions(listOf(sub("2026-01-27", paid = phone)), now, leadDays = 3).map { it.dueDate })
        assertEquals(days("2026-12-27"), dueSubscriptions(listOf(sub("2026-01-27", paid = phone.dropLast(1))), now, leadDays = 3).map { it.dueDate })
    }

    @Test
    fun `the server is believed when the frequency is not known`() {
        val s = sub(frequency = "fortnightly", payDates = days("2026-12-06", "2026-12-20", "2027-01-03"), paid = paidOn("2026-12-07"), next = "2026-12-20")
        check(buildSubscriptionItem(s, december, today), SubscriptionStatus.EXPECTED, days("2026-12-20"), "2026-12-20")
        check(buildSubscriptionItem(s, Period(day("2026-11-01"), day("2026-11-30")), today), SubscriptionStatus.NOT_DUE, next = "2026-12-20")
    }

    @Test
    fun `nothing is expected after the end date, whatever the dates say`() {
        for (frequency in listOf("monthly", "fortnightly")) {
            val course = sub("2026-01-12", frequency, end = "2026-06-30", payDates = days("2026-12-12"), next = "2026-12-12")
            for (now in listOf("2026-12-24", "2026-12-10")) {
                val item = buildSubscriptionItem(course, december, day(now))
                check(item, SubscriptionStatus.NOT_DUE, about = "$frequency $now")
                assertEquals(null, item.nextDate, "$frequency $now")
            }
        }
    }

    // ---- What it costs ----

    private fun totals(s: Subscription): List<String> = buildSubscriptionsData(listOf(s), december, today, czk).summaries.single()
        .let { listOf(it.paid, it.remaining, it.expected) }.map { it.stripTrailingZeros().toPlainString() }

    @Test
    fun `what was really paid counts, not the average`() {
        assertEquals(listOf("1480", "0", "1480"), totals(sub("2026-01-10", min = "500", max = "1500", paid = listOf(paid("2026-12-10", "1480")))))
        // What is still to come is only guessed.
        val weekly = sub("2026-12-10", "weekly", end = "2026-12-20", min = "500", max = "1500", paid = listOf(paid("2026-12-10", "1480")))
        assertEquals(listOf("1480", "1000", "2480"), totals(weekly))
        // One transaction split in two parts, both linked, is one rent.
        fun rent(vararg paid: PaidDate) = totals(sub("2026-01-07", min = "1000", paid = paid.toList()))
        assertEquals(listOf("1000", "0", "1000"), rent(paid("2026-12-07", "600"), paid("2026-12-07", "400")))
        // An amount in another currency or none: the average, once for a split transaction.
        assertEquals(listOf("1000", "0", "1000"), rent(paid("2026-12-07", "24", eur), paid("2026-12-07", "16", eur)))
        assertEquals(listOf("1000", "0", "1000"), rent(paid("2026-12-07")))
    }

    @Test
    fun `a payment that comes as two parts of one transaction is expected to cost both of them`() {
        // The rule links both of them, so the range is the one of a part.
        fun parts(day: String) = listOf(paid(day, "300"), paid(day, "500"))
        fun phone(min: String = "300", max: String = "500", paid: List<PaidDate>) = sub("2026-01-12", min = min, max = max, paid = paid)
        val s = phone(paid = parts("2026-10-12") + parts("2026-11-12"))
        assertEquals(listOf("0", "800", "800"), totals(s))
        assertEquals(listOf(day("2026-12-12") to "800.00"), upcomingPayments(listOf(s), today, day("2027-01-09")).map { it.date to it.amount.toPlainString() })
        // The average when the range says what they cost together or their amounts are not known, or the last came whole.
        fun expected(s: Subscription) = s.expectedPayment().toInt()
        assertEquals(850, expected(phone("700", "1000", parts("2026-11-12"))))
        assertEquals(400, expected(phone(paid = listOf(paid("2026-11-12", "300"), paid("2026-11-12", "20", eur)))))
        assertEquals(400, expected(phone(paid = parts("2026-10-12") + paid("2026-11-12", "450"))))
    }
}
