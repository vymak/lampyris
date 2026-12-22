package cz.vymak.lampyris.ui.outlook

import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.account
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.history
import cz.vymak.lampyris.ui.regular.paymentMonitor
import cz.vymak.lampyris.ui.regular.regularPayments
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.RoundingMode

/**
 * Whole made-up households of Lampyris web with what it says about them (its src/screens/history/households.ts and
 * accuracy.test.ts, which measure how good that is): both apps have to say the same.
 */
class HouseholdsTest {

    private class Household(val name: String) {
        val entries = ArrayList<HistoryEntry>()
        val expected = ArrayList<String>()
    }

    private fun households(): List<Household> {
        val result = ArrayList<Household>()
        val text = checkNotNull(javaClass.getResource("/outlook/households.txt")).readText()
        for (line in text.lines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val value = line.drop(2)
            when (line.first()) {
                'H' -> result += Household(value)
                'E' -> {
                    val (date, type, party, description, amount) = value.split(';')
                    val income = type != "W"
                    val kind = when (type) {
                        "W" -> TransactionType.WITHDRAWAL
                        "D" -> TransactionType.DEPOSIT
                        else -> TransactionType.OPENING_BALANCE
                    }
                    var payment = entry(date, amount, party, if (income) TransactionType.DEPOSIT else kind, description = description).copy(type = kind)
                    if (income && party.isEmpty()) payment = payment.copy(sourceId = null, sourceName = null)
                    result.last().entries += payment
                }
                else -> result.last().expected += line
            }
        }
        return result
    }

    @Test
    fun `both apps say the same about whole households`() {
        val households = households()
        assertEquals(12, households.size)
        for (household in households) {
            val source = OutlookSource(history(household.entries), listOf(account("a", "0")), emptyList(), emptyList(), CZK)
            val outlook = checkNotNull(outlook(source, checkNotNull(outlookScope(source.accounts, "a", CZK)), 90))
            val days = listOf(30, 60, 90).map { outlook.days[it - 1] to it }.map { (day, number) -> "O $number;${day.balance};${day.low};${day.high}" }
            val regular = regularPayments(source.history.entries, emptyList(), emptyList(), TODAY, TODAY)
            val found = paymentMonitor(regular, emptyList(), emptySet(), CZK).found.map { "F ${it.party};${it.expected.toPlainString()};${it.next}" }
            val leftOut = "M ${outlook.usual.leftOut.setScale(2, RoundingMode.HALF_UP)}"
            assertEquals(household.expected, days + leftOut + found, household.name)
        }
        assertEquals(day("2026-12-22"), TODAY)
    }
}
