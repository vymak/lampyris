package cz.vymak.lampyris.ui.insights

import cz.vymak.lampyris.data.local.TestPhone
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.entriesOf
import cz.vymak.lampyris.ui.regular.PaymentSeries
import cz.vymak.lampyris.ui.regular.findSeries
import cz.vymak.lampyris.ui.year.yearMoments
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/** The offline cash account has a name in the language of the app, not the one a server gives it. */
class OfflineCashTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }

    @Test
    fun `payments without a payee are cash and not one shop`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        for (month in 9..12) {
            val date = LocalDate.of(2026, month, 5).atTime(9, 0).atZone(phone.zone).toOffsetDateTime()
            phone.repository.createTransaction(phone.expense(phone.split(bank, "10", "Trh").copy(date = date, destinationName = null)))
        }
        val from = LocalDate.of(2026, 1, 1)
        val entries = entriesOf(phone.repository.transactions(1).items)
        assertEquals(emptyList<PaymentSeries>(), findSeries(entries, phone.today))

        val spent = phone.extras.expensesByCounterparty(from, phone.today)
        val rows = insightsBreakdown(InsightsMode.MERCHANTS, spent, bank.currency).rows
        assertEquals(InsightRowKind.CASH, rows.single().kind)

        val moments = checkNotNull(yearMoments(entries, Period(from, phone.today), bank.currency, BigDecimal("40")))
        assertNull(moments.favourite)
        assertEquals("Trh", moments.largest?.title)
    }
}
