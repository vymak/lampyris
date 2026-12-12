package cz.vymak.lampyris.ui.spending

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneOffset

class SpendingModelsTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)
    private var nextId = 0

    private fun tx(
        date: LocalDate,
        amount: String,
        currency: Currency = czk,
        type: TransactionType = TransactionType.WITHDRAWAL,
        subscriptionId: String? = null,
    ): TransactionGroup {
        val id = (++nextId).toString()
        val split = TransactionSplit(
            journalId = id, type = type, date = OffsetDateTime.of(date.atTime(23, 30), ZoneOffset.ofHours(1)),
            amount = BigDecimal(amount), currency = currency, foreignAmount = null, foreignCurrency = null,
            description = "x", sourceId = "1", sourceName = "Účet", sourceType = null, destinationId = "2",
            destinationName = "Obchod", destinationType = null, categoryId = null, categoryName = null, budgetId = null,
            budgetName = null, subscriptionId = subscriptionId, subscriptionName = null, tags = emptyList(), notes = null,
            reconciled = false, hasAttachments = false, order = 0,
        )
        return TransactionGroup(id, null, listOf(split))
    }

    private fun d(month: Int, day: Int) = LocalDate.of(2026, month, day)

    // ---- Daily expenses ----

    @Test
    fun `sums withdrawals per day in the primary currency only`() {
        val groups = listOf(
            tx(d(12, 1), "100"), tx(d(12, 1), "50"), tx(d(12, 2), "20", eur),
            tx(d(12, 3), "999", type = TransactionType.TRANSFER),
        )
        val daily = dailyExpenses(groups, czk)
        assertEquals(czk, daily.currency)
        assertEquals(0, BigDecimal("150").compareTo(daily.on(d(12, 1))))
        assertEquals(0, BigDecimal.ZERO.compareTo(daily.on(d(12, 3))))
        assertEquals(listOf("EUR"), daily.omittedCurrencies)
    }

    @Test
    fun `without the primary currency the one with the most spending is used`() {
        val daily = dailyExpenses(listOf(tx(d(12, 1), "10", eur), tx(d(12, 1), "5", czk)), primary = null)
        assertEquals("EUR", daily.currency?.code)
    }

    @Test
    fun `subscription payments can be left out`() {
        val groups = listOf(tx(d(12, 1), "100"), tx(d(12, 1), "300", subscriptionId = "9"))
        assertEquals(0, BigDecimal("400").compareTo(dailyExpenses(groups, czk).on(d(12, 1))))
        assertEquals(0, BigDecimal("100").compareTo(dailyExpenses(groups, czk, excludeSubscriptions = true).on(d(12, 1))))
    }

    // ---- Pace ----

    @Test
    fun `compares the cumulative spending by the same day of the month`() {
        val groups = listOf(tx(d(11, 2), "200"), tx(d(11, 20), "500"), tx(d(12, 1), "100"), tx(d(12, 3), "150"))
        val pace = spendingPace(dailyExpenses(groups, czk), today = d(12, 10))
        assertEquals(31, pace.current.size)
        assertEquals(0, BigDecimal("250").compareTo(pace.spentToDate))
        assertEquals(0, BigDecimal("200").compareTo(pace.previousToDate))
        assertEquals(0, BigDecimal("50").compareTo(pace.delta))
        assertEquals(0, BigDecimal("700").compareTo(pace.previousTotal))
        assertNull(pace.current[10]) // the 11th is after today
        assertEquals(0, BigDecimal("250").compareTo(pace.current[9]))
    }

    @Test
    fun `a shorter previous month keeps its last value on the missing days`() {
        val groups = listOf(tx(d(11, 30), "300"), tx(d(12, 31), "10"))
        val pace = spendingPace(dailyExpenses(groups, czk), today = d(12, 31))
        assertEquals(0, BigDecimal("300").compareTo(pace.previous[30])) // 31 Dec against 30 Nov
        assertEquals(0, BigDecimal("300").compareTo(pace.previousToDate))
    }

    @Test
    fun `the first day of the month compares one day`() {
        val pace = spendingPace(dailyExpenses(listOf(tx(d(11, 1), "40"), tx(d(12, 1), "10")), czk), today = d(12, 1))
        assertEquals(0, BigDecimal("-30").compareTo(pace.delta))
        assertEquals(1, pace.current.count { it != null })
    }

    @Test
    fun `the card offers the chip only when some payment is a subscription`() {
        val plain = spendingPaceData(listOf(tx(d(12, 1), "10")), d(12, 5), czk, complete = true)
        assertFalse(plain.hasSubscriptionPayments)
        val withSub = spendingPaceData(listOf(tx(d(12, 1), "10", subscriptionId = "1")), d(12, 5), czk, complete = false)
        assertTrue(withSub.hasSubscriptionPayments)
        assertTrue(withSub.withoutSubscriptions.isEmpty)
        assertFalse(withSub.complete)
    }

    // ---- Calendar ----

    @Test
    fun `weeks start on Monday and pad the neighbouring months`() {
        val weeks = calendarWeeks(YearMonth.of(2026, 12)) // 1 Dec 2026 is a Tuesday
        assertTrue(weeks.all { it.size == 7 })
        assertNull(weeks.first()[0])
        assertEquals(d(12, 1), weeks.first()[1])
        assertEquals(d(12, 31), weeks.last().filterNotNull().last())
        assertEquals(31, weeks.flatten().count { it != null })
    }

    @Test
    fun `the colour scale uses the 90th percentile`() {
        val values = (1..10).map { BigDecimal(it * 100) } // 100..1000
        assertEquals(0, BigDecimal("900").compareTo(percentile90(values)))
        assertEquals(1f, intensityOf(BigDecimal("5000"), BigDecimal("900")))
        assertEquals(0.5f, intensityOf(BigDecimal("450"), BigDecimal("900")))
        assertEquals(0f, intensityOf(BigDecimal.ZERO, BigDecimal("900")))
    }

    @Test
    fun `the average counts the days up to today in the current month`() {
        val month = spendingCalendarMonth(
            YearMonth.of(2026, 12),
            Withdrawals(listOf(tx(d(12, 1), "100"), tx(d(12, 4), "300")), complete = true),
            czk,
            today = d(12, 4),
        )
        assertEquals(0, BigDecimal("400").compareTo(month.total))
        assertEquals(0, BigDecimal("100").compareTo(month.average))
        assertEquals(1, month.groupsByDay[d(12, 4)]?.size)
    }
}
