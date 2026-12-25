package cz.vymak.lampyris.ui.reserve

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.EUR
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.account
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.entry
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

    private fun data(history: List<ChartSeries> = steady("40000", "30000"), regular: String = "18000"): ReserveData {
        val entries = monthly("2026-08", 5, *Array(5) { regular }, party = "Landlord")
        return reserveData(accounts, history, regularPayments(entries, emptyList(), emptyList(), TODAY, TODAY).payments, entries, CZK, TODAY)
    }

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
    fun `accounts in other currencies count when the server converts the expenses`() {
        val koruna = account("a", "70000", virtual = "20000")
        val euro = account("e", "10000", currency = EUR)
        fun lasts(accounts: List<Account>, spent: String): Pair<String, Boolean> {
            val data = reserveData(accounts, steady("0", spent, first = "2026-11"), emptyList(), emptyList(), CZK, TODAY)
            return checkNotNull(reserve(data, emptySet())).lasts.toPlainString() to data.otherCurrencies
        }
        assertEquals("1.7" to true, lasts(listOf(koruna, euro), "30000"))
        val converted = listOf(
            koruna.copy(balanceInPrimary = big("70000"), ownBalanceInPrimary = big("50000")),
            euro.copy(balanceInPrimary = big("250000"), ownBalanceInPrimary = big("250000")),
        )
        assertEquals("6.0" to false, lasts(converted, "50000"))
    }

    @Test
    fun `regular payments in another currency count at the rate of the server, or it is told that they do not`() {
        val hosting = (10..12).map { entry("2026-$it-10", "40", "Hosting", currency = EUR).copy(inPrimary = Money(big("1000"), CZK)) }
        val payments = regularPayments(hosting, emptyList(), emptyList(), TODAY, TODAY).payments
        fun data(entries: List<HistoryEntry>, accounts: List<Account> = emptyList()) = reserveData(accounts, steady("40000", "30000"), payments, entries, CZK, TODAY)
        assertAmount("1000", data(hosting).regular)
        assertFalse(data(hosting).otherCurrencies)
        assertEquals(emptyList<Currency>(), data(hosting).withoutRate)
        // Nobody converts them.
        val plain = data(hosting.map { it.copy(inPrimary = null) })
        assertAmount("0", plain.regular)
        assertTrue(plain.otherCurrencies)
        // Other currencies are converted, only this one has no rate yet.
        val dollars = account("d", "10", currency = EUR.copy(code = "USD")).copy(balanceInPrimary = big("230"), ownBalanceInPrimary = big("230"))
        val missing = data(emptyList(), listOf(dollars))
        assertEquals(listOf("EUR"), missing.withoutRate.map { it.code })
        assertFalse(missing.otherCurrencies)
    }

    @Test
    fun `interest charged to a loan is no spending of its month, other withdrawals are`() {
        fun charged(date: String, amount: String, currency: Currency = CZK) = entry(date, amount, "Interest", account = "m", currency = currency).copy(isFromLiability = true)
        val entries = listOf(
            charged("2026-09-30", "8000"), charged("2026-09-30", "500"), charged("2026-10-31", "90000"), charged("2026-10-31", "100", EUR),
            entry("2026-09-15", "14850", "Mortgage").copy(isToLiability = true),
        )
        val history = listOf("earned" to "40000", "spent" to "30000").map { (label, amount) -> series(label, CZK, "2026-08" to amount, "2026-09" to amount, "2026-10" to amount) }
        fun values(label: String, currency: Currency, vararg entries: HistoryEntry) =
            withoutLiabilityCosts(history.map { it.copy(currency = currency) }, entries.toList(), CZK).single { it.label == label }.points.map { it.value.toInt() }
        assertEquals(listOf(40000, 40000, 40000), values("earned", CZK, *entries.toTypedArray()))
        assertEquals(listOf(30000, 21500, 0), values("spent", CZK, *entries.toTypedArray()))
        assertEquals(listOf(30000, 30000, 30000), values("spent", EUR, *entries.toTypedArray()))
        // The interest of a loan in euros, converted as the server has it in the history.
        val inEuros = charged("2026-08-20", "100", EUR)
        assertEquals(listOf(27500, 30000, 30000), values("spent", CZK, inEuros.copy(inPrimary = Money(big("2500"), CZK))))
        assertEquals(listOf(30000, 30000, 30000), values("spent", CZK, inEuros))
        // How long the fund lasts does not change with it.
        val interest = (6..11).map { charged("2026-%02d-20".format(it), "9000") }
        val without = checkNotNull(reserve(data(), emptySet()))
        val with = reserveData(accounts, steady("40000", "39000"), emptyList(), interest, CZK, TODAY).let { checkNotNull(reserve(it, emptySet())) }
        assertEquals(without.lasts, with.lasts)
        assertAmount("10000", with.monthlySaving)
    }

    @Test
    fun `a credit card repaid in full is no empty account`() {
        val accounts = listOf(account("a", "0"), account("c", "0", role = "ccAsset"), account("v", "20000", virtual = "20000"), account("m", "5"))
        assertEquals(setOf("a", "v"), emptyAccounts(accounts))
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
