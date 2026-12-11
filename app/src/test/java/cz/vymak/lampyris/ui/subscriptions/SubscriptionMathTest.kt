package cz.vymak.lampyris.ui.subscriptions

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.common.Period
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class SubscriptionMathTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val december = Period(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))

    /** Monthly, due on the 28th. */
    private fun monthly(payDates: List<LocalDate>, paid: List<LocalDate>) = Subscription(
        id = "1",
        name = "Nájem",
        currency = czk,
        amountMin = BigDecimal("1000"),
        amountMax = BigDecimal("1000"),
        date = LocalDate.of(2026, 1, 28),
        endDate = null,
        repeatFrequency = "monthly",
        skip = 0,
        active = true,
        payDates = payDates,
        paidDates = paid.map { PaidDate(transactionGroupId = "9", transactionJournalId = "9", date = it) },
        nextExpectedMatch = null,
        notes = null,
        groupTitle = null,
    )

    @Test
    fun latePaymentForThePreviousDueDateDoesNotSettleThisPeriod() {
        // November's payment arrived on 2 December; December's (28th) is still due.
        val subscription = monthly(payDates = listOf(LocalDate.of(2026, 12, 28)), paid = listOf(LocalDate.of(2026, 12, 2)))

        val item = buildSubscriptionItem(subscription, december, today = LocalDate.of(2026, 12, 10))

        assertEquals(SubscriptionStatus.EXPECTED, item.status)
        assertEquals(listOf(LocalDate.of(2026, 12, 28)), item.unpaidDates)
        assertEquals(LocalDate.of(2026, 12, 28), item.nextDate)
    }

    @Test
    fun paymentAFewDaysBeforeTheDueDateSettlesIt() {
        // The server keeps the 28th in pay_dates because it lies after the last payment (26th).
        val subscription = monthly(payDates = listOf(LocalDate.of(2026, 12, 28)), paid = listOf(LocalDate.of(2026, 12, 26)))

        val item = buildSubscriptionItem(subscription, december, today = LocalDate.of(2026, 12, 27))

        assertEquals(SubscriptionStatus.PAID, item.status)
        assertEquals(emptyList<LocalDate>(), item.unpaidDates)
    }
}
