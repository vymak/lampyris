package cz.vymak.lampyris.ui.outlook

import cz.vymak.lampyris.domain.model.TransactionType.DEPOSIT
import cz.vymak.lampyris.domain.model.TransactionType.WITHDRAWAL
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.account
import cz.vymak.lampyris.ui.history.effect
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.history
import cz.vymak.lampyris.ui.history.sorted
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * How good the outlook is when the last statement is weeks old: the made-up households of Lampyris web (its households.ts and
 * staleStatement.test.ts, with the same random numbers), known only until some day before today. The balance is that of the last
 * known day, as in a ledger nobody has filled in since.
 */
class StaleStatementTest {

    /** The random numbers of the web's tests. */
    private class Numbers(private var state: Int) {
        fun next(): Double {
            state += 0x6d2b79f5
            var t = state
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            return (t xor (t ushr 14)).toUInt().toDouble() / 4294967296.0
        }

        fun between(from: Double, to: Double) = from + (to - from) * next()
        fun days(from: Int, to: Int): Long = floor(between(from.toDouble(), to.toDouble())).toLong()
        fun below(count: Int): Int = floor(next() * count).toInt()
    }

    private fun household(kind: String, seed: Int): List<HistoryEntry> {
        val r = Numbers(seed)
        val out = ArrayList<HistoryEntry>()
        val end = TODAY.plusDays(91)
        fun spend(date: LocalDate, amount: Double, party: String) = out.add(entry(date.toString(), "${max(1, Math.round(amount))}", party))
        fun earn(date: LocalDate, amount: Double, party: String) = out.add(entry(date.toString(), "${Math.round(amount)}", party, DEPOSIT))
        fun workday(date: LocalDate) = if (date.dayOfWeek == SATURDAY) date.minusDays(1) else if (date.dayOfWeek == SUNDAY) date.plusDays(1) else date
        val income = r.between(35000.0, 70000.0)
        val payday = 5 + r.below(20)
        val rentDay = 1 + r.below(25)
        var month = FIRST.withDayOfMonth(1)
        while (!month.isAfter(end)) {
            fun day(number: Int) = month.withDayOfMonth(minOf(number, month.lengthOfMonth()))
            val pay = workday(day(payday))
            when (kind) {
                "fixed" -> earn(pay, income, "Firma")
                "varies" -> earn(pay, income * r.between(0.93, 1.08), "Firma")
                "allowance" -> {
                    earn(pay, income * r.between(0.93, 1.05), "Firma")
                    earn(pay, r.between(1400.0, 2200.0), "Firma")
                }
                "bonus" -> {
                    earn(pay, income * r.between(0.95, 1.05), "Firma")
                    if (month.monthValue == 5 || month.monthValue == 11) earn(pay.plusDays(6), income * r.between(0.3, 0.8), "Firma")
                }
                "shifted" -> earn(pay.plusDays(r.days(-4, 8)), income * r.between(0.96, 1.04), "Firma")
                "twoEarners" -> {
                    earn(pay, income * 0.6 * r.between(0.95, 1.05), "Firma")
                    earn(workday(day((payday + 11) % 27 + 1)), income * 0.4 * r.between(0.9, 1.1), "Úřad")
                }
                "noSource" -> {
                    earn(pay, income * r.between(0.96, 1.04), "x")
                    out[out.lastIndex] = out.last().copy(sourceId = null, sourceName = null, description = "Mzda %02d/%d".format(month.monthValue, month.year))
                }
                "invoices" -> earn(pay.plusDays(r.days(-8, 12)), income * r.between(0.7, 1.35), "Klient s.r.o.")
                "advance" -> {
                    earn(day(5 + r.days(0, 4).toInt()), income * r.between(0.3, 0.6), "Firma")
                    earn(day(20 + r.days(0, 5).toInt()), income * r.between(0.4, 0.7), "Firma")
                }
                "freelance" -> repeat(floor(r.between(0.0, 3.2)).toInt()) { earn(month.plusDays(r.days(0, 27)), income * r.between(0.25, 1.0), "Klient ${1 + r.below(4)}") }
            }
            spend(workday(day(rentDay)), income * 0.27, "Nájem")
            spend(workday(day(18)), income * 0.06, "Energie")
            spend(workday(day(12)), 449.0, "Operátor")
            spend(day(7), if (month.isBefore(LocalDate.of(2026, 7, 1))) 199.0 else 239.0, "Netflix")
            if (month.monthValue % 3 == 1) spend(workday(day(20)), income * 0.05, "Pojišťovna")
            if (month.monthValue == 2) spend(day(14), income * 0.15, "Auto pojištění")
            month = month.plusMonths(1)
        }
        // Everyday life: about 45 % of the income.
        var date = FIRST
        while (!date.isAfter(end)) {
            val isSaturday = date.dayOfWeek == SATURDAY
            if (r.next() < (if (isSaturday) 0.85 else 0.35)) spend(date, income * r.between(0.004, if (isSaturday) 0.035 else 0.014), listOf("Potraviny A", "Potraviny B", "Trh")[r.below(3)])
            if (r.next() < 0.25) spend(date, income * r.between(0.002, 0.012), "Restaurace ${r.below(9)}")
            if (r.next() < 0.11) spend(date, income * r.between(0.015, 0.03), "Benzín")
            if (r.next() < 0.12) spend(date, income * r.between(0.005, 0.05), "Obchod ${r.below(40)}")
            if (r.next() < 4.0 / 365) spend(date, income * (0.1 + 0.5 * r.next() * r.next()), "Jednorázově ${r.below(99)}")
            if (r.next() < 1.5 / 365) for (i in 0L..6L) if (r.next() < 0.8) spend(date.plusDays(i), income * r.between(0.03, 0.12), "Dovolená")
            if (r.next() < 5.0 / 365) earn(date, r.between(300.0, 5000.0), "Vrácení ${r.below(99)}")
            date = date.plusDays(1)
        }
        return out.filter { !it.date.isBefore(FIRST) && !it.date.isAfter(TODAY.plusDays(90)) }.sorted()
    }

    /** The mean error after 30 days in months of spending, and the share of households that ended in the range. */
    private fun measure(age: Long): Pair<Double, Double> {
        val from = TODAY.minusDays(400)
        val until = TODAY.minusDays(age)
        val errors = ArrayList<Double>()
        var inRange = 0
        KINDS.forEachIndexed { index, kind ->
            repeat(PER_KIND) { number ->
                val all = household(kind, 9000 + index * 100 + number)
                val known = all.filter { !it.date.isBefore(from) && !it.date.isAfter(until) }
                val month = known.filter { it.type == WITHDRAWAL }.sumOf { it.amount.toDouble() } / ((400 - age) / 30.0)
                // A card, so that what is missing is not limited by the money on it.
                val source = OutlookSource(history(known, from.toString()), listOf(account("a", "0", role = "ccAsset")), emptyList(), emptyList(), CZK)
                val day = checkNotNull(outlook(source, checkNotNull(outlookScope(source.accounts, "a", CZK)), 30)).end
                val actual = all.filter { it.date.isAfter(until) && !it.date.isAfter(day.date) }.sumOf { it.effect(setOf("a"), CZK).toDouble() }
                errors += abs(day.balance.toDouble() - actual) / month
                if (day.low.toDouble() <= actual && actual <= day.high.toDouble()) inRange++
            }
        }
        return errors.average() to inRange.toDouble() / errors.size
    }

    @Test
    fun `an old statement costs little`() {
        // Measured by the web 0.31, 0.40, 0.40, 0.46 and 0.52; without the unknown days 0.31, 0.44, 0.86, 1.07 and 1.13.
        for ((age, limit) in listOf(0L to 0.33, 10L to 0.43, 20L to 0.43, 30L to 0.5, 45L to 0.56)) {
            val (error, inRange) = measure(age)
            assertTrue(error < limit && inRange > 0.65, "$age days: error $error, in the range $inRange")
        }
    }

    private companion object {
        val KINDS = listOf("fixed", "varies", "allowance", "bonus", "shifted", "twoEarners", "noSource", "invoices", "advance", "freelance")
        const val PER_KIND = 12
        val FIRST: LocalDate = TODAY.minusDays(490)
    }
}
