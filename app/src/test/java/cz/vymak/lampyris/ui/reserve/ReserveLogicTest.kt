package cz.vymak.lampyris.ui.reserve

import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.EUR
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.account
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.monthly
import cz.vymak.lampyris.ui.regular.regularPayments
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.YearMonth

class ReserveLogicTest {

    private fun series(label: String, currency: Currency, vararg values: Pair<String, String>) =
        ChartSeries(label, currency, values.map { (month, value) -> ChartPoint(YearMonth.parse(month).atDay(1), big(value)) })

    /** The same [income] and [expenses] in every month from [first] to November 2026. */
    private fun steady(income: String, expenses: String, first: String = "2026-06"): List<ChartSeries> {
        val months = generateSequence(YearMonth.parse(first)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.of(2026, 11) }.map { it.toString() }
        return listOf(
            series("earned", CZK, *months.map { it to income }.toList().toTypedArray()),
            series("spent", CZK, *months.map { it to expenses }.toList().toTypedArray()),
        )
    }

    private val accounts = listOf(
        account("a", "30000", virtual = "10000"),
        account("s", "160000", role = "savingAsset"),
        account("e", "500", currency = EUR),
        account("x", "9999", active = false),
        account("n", "7777", inNetWorth = false),
    )

    private fun data(history: List<ChartSeries> = steady("40000", "30000"), regular: String = "18000") = reserveData(
        accounts, history, regularPayments(monthly("2026-08", 5, *Array(5) { regular }, party = "Landlord"), emptyList(), emptyList(), TODAY, TODAY).payments,
        CZK, TODAY,
    )

    @Test
    fun `11 how long the fund lasts and how far the goal is`() {
        val data = data()
        assertEquals(listOf("a", "s"), data.accounts.map { it.id })
        assertTrue(data.otherCurrencies)
        val reserve = checkNotNull(reserve(data, emptySet()))
        assertAmount("180000", reserve.fund)
        assertAmount("30000", reserve.expenses)
        assertAmount("18000", reserve.regular)
        assertEquals("6.0", reserve.lasts.toPlainString())
        assertEquals("10.0", reserve.lastsRegular?.toPlainString())
        val missing = goalProgress(reserve, 12) as GoalProgress.Missing
        assertAmount("180000", missing.amount)
        assertEquals(18, missing.months)
        assertEquals(GoalProgress.Reached, goalProgress(reserve, 6))
        assertEquals(0.25, checkNotNull(reserve.rate), 1e-9)
    }

    @Test
    fun `an unticked account is not in the fund`() {
        val reserve = checkNotNull(reserve(data(), setOf("s")))
        assertAmount("20000", reserve.fund)
        assertEquals("0.7", reserve.lasts.toPlainString())
        assertEquals("0", checkNotNull(reserve(data().copy(accounts = listOf(account("a", "-50"))), emptySet())).lasts.toPlainString())
    }

    @Test
    fun `months before the first one with money do not count`() {
        val reserve = checkNotNull(reserve(data(steady("40000", "30000", first = "2026-10")), emptySet()))
        assertEquals(2, reserve.countedMonths)
        assertAmount("30000", reserve.expenses)
        assertEquals(listOf(0.25, 0.25), reserve.rates.filterNotNull())
        assertEquals(RESERVE_MONTHS, reserve.rates.size)
        assertNull(reserve(data(emptyList()), emptySet()))
    }

    @Test
    fun `only the last half a year is the present`() {
        val history = steady("40000", "30000", first = "2025-12").map { one ->
            one.copy(points = one.points.map { if (it.date < YearMonth.of(2026, 6).atDay(1)) it.copy(value = big("99000")) else it })
        }
        val reserve = checkNotNull(reserve(data(history), emptySet()))
        assertEquals(12, reserve.countedMonths)
        assertAmount("30000", reserve.expenses)
        assertAmount("10000", reserve.monthlySaving)
    }

    @Test
    fun `a fund that does not grow, and regular payments above the expenses`() {
        val reserve = checkNotNull(reserve(data(steady("0", "15000")), emptySet()))
        assertNull((goalProgress(reserve, 13) as GoalProgress.Missing).months)
        assertNull(reserve.rate)
        assertTrue(reserve.rates.all { it == null })
        assertAmount("15000", reserve.regular)
        assertAmount("0", reserve.variable)
        assertFalse(reserve.lastsRegular == null)
    }

    @Test
    fun `without Plus there is how long it lasts and nothing of the split or the saving`() {
        val free = checkNotNull(reserve(data(), emptySet())).free()
        assertAmount("180000", free.fund)
        assertAmount("30000", free.expenses)
        assertEquals("6.0", free.lasts.toPlainString())
        assertFalse(free.allGoalsReached)
        for (locked in listOf("=18000,", "=10000,", "=10.0,", "=40000,")) assertFalse(locked in free.toString(), "$locked in $free")
        assertTrue(checkNotNull(reserve(data(steady("40000", "15000")), emptySet())).free().allGoalsReached)
    }
}
