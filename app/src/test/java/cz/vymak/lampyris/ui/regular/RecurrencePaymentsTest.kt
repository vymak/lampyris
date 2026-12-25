package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.recurrence
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Which payments are those of a recurring transaction, and what that leaves for the usual spending (RegularPaymentsTest has the plain cases). */
class RecurrencePaymentsTest {

    /** What is left of [entries] for the usual spending. */
    private fun usual(entries: List<HistoryEntry>, vararg recurrences: Recurrence, asOf: LocalDate = TODAY, more: List<HistoryEntry> = emptyList()) =
        regularOf(entries + more, recurrences = recurrences.toList(), asOf = asOf).let { regular -> entries.filter { !regular.covers(it) } }

    private fun RegularPayment.days() = dates.map { "${it.dueOn}" + if (it.late) " late" else "" }

    private fun Recurrence.every(type: RepetitionType, moment: String, skip: Int = 0) = copy(repetitions = listOf(repetitions.single().copy(type = type, moment = moment, skip = skip)))

    // ---- In cash ----

    private fun taken(date: LocalDate, amount: Int, description: String = "Výběr z bankomatu") = entry("$date", "$amount", "Cash account", description = description)

    /** Every week until [last]. */
    private fun weekly(last: String, count: Int, amounts: List<Int>, description: String = "Výběr z bankomatu") =
        (0 until count).map { taken(day(last).minusWeeks(it.toLong()), amounts[it % amounts.size], description) }

    private fun withdrawals(description: String = "Výběr z bankomatu") = weekly("2026-12-19", 50, listOf(1000, 1000, 2000, 1000, 500), description)

    /** Every Friday. */
    private val pocketMoney = recurrence("r", "Kapesné", "1000", 1, party = "Cash account", firstDate = "2026-01-02").every(RepetitionType.WEEKLY, "5")

    private fun off(latest: String?) = pocketMoney.copy(active = false, latestDate = latest?.let(::day))

    @Test
    fun `cash of its price belongs to a running recurring transaction, not to one that is over`() {
        val paid = withdrawals()
        assertTrue(usual(paid, pocketMoney).none { it.amount.compareTo(big("1000")) == 0 })
        val over = listOf(off(null), off("2026-06-26"), pocketMoney.copy(repeatUntil = day("2026-06-30")), pocketMoney.copy(nrOfRepetitions = 26))
        for (one in over) assertEquals(50, usual(paid, one).size, "$one")
    }

    @Test
    fun `one that is over has made what is called like it, unless the user has gone on by hand`() {
        val made = weekly("2026-06-26", 26, listOf(1000), "Kapesné")
        for (one in listOf(off("2026-06-26"), pocketMoney.copy(repeatUntil = day("2026-06-30"), latestDate = day("2026-06-26")))) {
            assertEquals(emptyList<HistoryEntry>(), usual(made, one))
            // One more on such a day is a chance.
            assertEquals(1, usual(made + taken(day("2026-08-08"), 1000), one).size)
            for (description in listOf("Výběr z bankomatu", "Kapesné")) assertEquals(51, usual(made + weekly("2026-12-19", 25, listOf(1000), description), one).size, description)
        }
    }

    @Test
    fun `it has made its payments also beside withdrawals that have always come and go on`() {
        val over = off("2026-09-25")
        val made = weekly("2026-09-25", 39, listOf(1000), "Kapesné")
        for (amounts in listOf(listOf(1000), listOf(1000, 2000, 1000))) {
            val beside = weekly("2026-12-19", 51, amounts)
            assertEquals(beside, usual(made + beside, over), "$amounts")
        }
        // They may be called the same too, and the user may go on by hand beside them.
        val alike = weekly("2026-12-19", 51, listOf(1000), "Kapesné")
        assertEquals(51, usual(made + alike, over).size)
        assertEquals(39 + 51 + 12, usual(made + alike + weekly("2026-12-18", 12, listOf(1000), "Kapesné"), over).size)
        // A cleaner once a month beside a withdrawal for the same money every week.
        val cleaner = paid("2026-01-15", times(9, 2000), "Cash account", description = "Úklid")
        val cash = weekly("2026-12-19", 51, listOf(2000))
        val order = recurrence("r", "Úklid", "2000", 15, party = "Cash account", firstDate = "2026-01-15", active = false).copy(latestDate = day("2026-09-15"))
        assertEquals(cash, usual(cleaner + cash, order))
    }

    @Test
    fun `one switched off that has made nothing takes nothing the user pays by hand`() {
        val paid = withdrawals("Kapesné")
        for (one in listOf(off(null), off(null).copy(repeatUntil = day("2027-12-31")), off(null).copy(nrOfRepetitions = 100))) assertEquals(50, usual(paid, one).size, "$one")
        val jana = paid("2026-02-06", listOf(9000, 5500, 12000, 7000, 10500, 6000, 11000, 5000, 9500, 6500, 8000), "Jana Nováková")
        val order = recurrence("r", "Domácnost", "8000", 6, party = "Jana Nováková", active = false)
        assertEquals(jana, usual(jana, order))
        // What has not come for long belonged to it, whoever paid it.
        assertEquals(emptyList<HistoryEntry>(), usual(jana.take(5), order, more = listOf(entry("2026-12-21", "65", "Kavárna"))))
    }

    @Test
    fun `it has made its payments also when another one has taken its place`() {
        fun since(first: String, count: Int, amount: Int) = (0 until count).map { taken(day(first).plusWeeks(it.toLong()), amount, "Kapesné") }
        val paid = since("2026-01-02", 26, 1000) + since("2026-07-03", 25, 1300)
        val old = pocketMoney.copy(repeatUntil = day("2026-06-30"), latestDate = day("2026-06-26"))
        val next = pocketMoney.copy(id = "q", firstDate = day("2026-07-03"), transactions = pocketMoney.transactions.map { it.copy(amount = big("1300")) })
        for (both in listOf(arrayOf(old, next), arrayOf(next, old))) assertEquals(emptyList<HistoryEntry>(), usual(paid, *both))
    }

    @Test
    fun `an income does not go on after its end`() {
        fun wage(month: String, amount: String) = entry("2026-$month-10", amount, "Cash account", TransactionType.DEPOSIT, description = "Brigáda $month")
        val paid = listOf(wage("01", "9000"), wage("02", "14000"), wage("04", "8000"), wage("05", "12500"))
        val order = recurrence("r", "Mzda", "11000", 10, party = "Cash account", type = TransactionType.DEPOSIT, firstDate = "2026-01-10").copy(repeatUntil = day("2026-05-31"))
        val other = wage("11", "12000")
        assertEquals(emptyList<RegularPayment>(), regularOf(paid + other, recurrences = listOf(order)).payments)
        assertEquals(listOf(other), usual(paid + other, order))
    }

    @Test
    fun `one to a shop that is over takes nothing that was bought later`() {
        val paid = paid("2026-01-12", times(6, 79), "Amazon")
        val later = listOf(entry("2026-09-11", "99", "Amazon"), entry("2026-11-15", "79", "Amazon"))
        assertEquals(later, usual(paid + later, recurrence("r", "Prime", "79", 12, party = "Amazon", firstDate = "2026-01-12", active = false).copy(latestDate = day("2026-06-12"))))
    }

    // ---- Entered ahead ----

    @Test
    fun `one entered ahead leaves the payment of days nobody has entered yet, however near its first date is`() {
        val rent = paid("2026-08-05", times(4, 12000), "Jan Novák")
        val order = recurrence("r", "Nájem", "12500", 5, party = "Jan Novák", firstDate = "2027-01-05")
        for (asOf in listOf(day("2026-12-15"), TODAY, day("2027-01-03"))) {
            val payment = regularOf(rent + shoppingUntil(day("2026-11-25")), recurrences = listOf(order), asOf = asOf).payments.single()
            assertEquals(listOf("2026-12-05"), payment.dates.filter { it.late }.map { "${it.dueOn}" }, "$asOf")
        }
        // Where the days are known it did not come, and it begins on another day now.
        val moved = recurrence("r", "Nájem", "12500", 20, party = "Jan Novák", firstDate = "2026-12-20")
        val asOf = day("2026-12-08")
        assertEquals(listOf("2026-12-20"), regularOf(rent + shoppingUntil(asOf), recurrences = listOf(moved), asOf = asOf, until = day("2027-01-10")).payments.single().days())
    }

    // ---- For a payment that has varied until now ----

    private val amounts = listOf(9000, 5500, 12000, 7000, 10500, 6000, 11000, 5000, 9500, 6500)
    private val jana = "Jana Nováková"
    private val made = paid("2026-11-06", times(2, 8000), jana)

    private fun household(first: String) = paid(first, amounts, jana)

    private fun order(firstDate: String) = recurrence("r", "Domácnost", "8000", 6, party = jana, firstDate = firstDate)

    private fun List<HistoryEntry>.moved(days: (Int) -> Long) = mapIndexed { i, one -> one.copy(date = one.date.plusDays(days(i))) }

    @Test
    fun `a new one stands also for what was paid before its first date`() {
        val before = household("2026-01-06")
        // Just entered, for the first time in January or in a year when its day has moved.
        for ((paid, firstDate) in listOf(before + made to "2026-11-06", before + made to "2027-01-06", before to "2026-11-20")) {
            assertEquals(emptyList<HistoryEntry>(), usual(paid, order(firstDate)), firstDate)
        }
        // What came beside it is something else.
        val others = listOf("2026-05-06" to "6000", "2026-07-06" to "500", "2026-08-20" to "9000").map { (date, amount) -> entry(date, amount, jana) }
        assertEquals(3, usual(before + made + others, order("2026-11-06")).size)
    }

    @Test
    fun `whatever its period and however the days move`() {
        // Heating every two months got dearer before anybody entered it.
        val heating = listOf("2026-01-15", "2026-03-16", "2026-05-15", "2026-07-15", "2026-09-14", "2026-11-16").mapIndexed { i, date -> entry(date, if (i < 4) "2400" else "2900", "Teplárna") }
        val heat = recurrence("r", "Teplo", "2900", 15, party = "Teplárna", firstDate = "2027-01-15").every(RepetitionType.MONTHLY, "15", skip = 1)
        assertEquals(emptyList<HistoryEntry>(), usual(heating, heat))
        val lessons = (0 until 20).map { entry(day("2026-12-17").minusWeeks(it.toLong()).toString(), "${listOf(300, 450, 600)[it % 3]}", "Lektorka") }
        assertEquals(emptyList<HistoryEntry>(), usual(lessons, recurrence("r", "Lekce", "450", 1, party = "Lektorka", firstDate = "2026-12-24").every(RepetitionType.WEEKLY, "4")))
        // An income comes on any day.
        val invoices = listOf("01-03", "02-14", "03-05", "04-19", "05-02", "06-15", "07-06", "08-18")
            .mapIndexed { i, date -> entry("2026-$date", "${listOf(30000, 52000, 21000, 45000)[i % 4]}", "Klient", TransactionType.DEPOSIT) }
        assertEquals(emptyList<HistoryEntry>(), usual(invoices, recurrence("r", "Paušál", "35000", 10, party = "Klient", type = TransactionType.DEPOSIT, firstDate = "2027-01-10")))
    }

    @Test
    fun `until its first date the payment comes as it did`() {
        val before = household("2026-02-06")
        val later = order("2027-01-06")
        fun dates(paid: List<HistoryEntry>, asOf: LocalDate, known: LocalDate, one: Recurrence = later) =
            regularOf(paid + shoppingUntil(known), recurrences = listOf(one), asOf = asOf, until = day("2027-02-28")).payments.first().days()
        val next = listOf("2027-01-06", "2027-02-06")
        // It is due tomorrow, a few days late, or in days nobody has entered yet.
        val (fifth, eighth, known) = listOf(day("2026-12-05"), day("2026-12-08"), day("2026-11-25"))
        assertEquals(listOf("2026-12-06") + next, dates(before, fifth, fifth))
        assertEquals(listOf("2026-12-06 late") + next, dates(before, eighth, eighth))
        assertEquals(listOf("2026-12-06 late") + next, dates(before, TODAY, known))
        // It has come, or it has not and never will.
        val december = entry("2026-12-08", "7000", jana)
        assertEquals(next, dates(before + december, TODAY, TODAY))
        assertEquals(emptyList<HistoryEntry>(), usual(before + december, later))
        assertEquals(next, dates(before, TODAY, TODAY))
        assertEquals(next, dates(before.take(8), TODAY, known))
        // The user has put it off on purpose.
        assertEquals(next, dates(before, fifth, fifth, later.copy(latestDate = day("2026-11-06"))))
    }

    @Test
    fun `on whatever day the user has paid it`() {
        for (off in listOf<Long>(4, 6, 8, 14, -8)) assertEquals(emptyList<HistoryEntry>(), usual(household("2026-01-06").moved { off } + made, order("2026-11-06")), "$off")
        assertEquals(emptyList<HistoryEntry>(), usual(household("2026-01-06").moved { (it * 11) % 25 - 4L } + made, order("2026-11-06")))
        // An insurance once a year, five weeks later than it will be.
        val insurance = entry("2026-03-17", "5200", "Pojišťovna")
        val yearly = recurrence("r", "Pojistka", "6000", 10, party = "Pojišťovna", firstDate = "2027-02-10").every(RepetitionType.YEARLY, "2027-02-10")
        assertEquals(emptyList<HistoryEntry>(), usual(listOf(insurance), yearly, more = paid("2026-01-08", amounts, "Obchod")))
        // Until the first date it comes on the day it has come on.
        val asOf = day("2026-12-05")
        val payment = regularOf(household("2026-02-20") + shoppingUntil(asOf), recurrences = listOf(order("2027-01-06")), asOf = asOf, until = day("2027-02-28")).payments.first()
        assertEquals(listOf("2026-12-20", "2027-01-06", "2027-02-06"), payment.days())
    }

    @Test
    fun `but not for what goes on beside it`() {
        // The energies by the meter, and since November a garage of the same landlord.
        val meter = listOf(1900, 2600, 3900, 1100, 3100, 1500, 2200, 3600, 1300, 2800, 2400, 3200)
        val garage = recurrence("r", "Garáž", "2000", 15, party = "Jan Novák", firstDate = "2026-11-15")
        val energies = paid("2026-01-15", meter, "Jan Novák")
        assertEquals(energies.upTo(TODAY), usual(energies + paid("2026-11-15", times(2, 2000), "Jan Novák"), garage, more = shoppingUntil(TODAY)))
        // Before anybody can know, the name says it.
        val known = paid("2026-01-15", meter.take(10), "Jan Novák", description = "Energie")
        for (asOf in listOf(day("2026-11-03"), day("2026-11-20"))) assertEquals(10, usual(known, garage, asOf = asOf, more = shoppingUntil(asOf)).size, "$asOf")
        // The household money has had one price, and has moved from the 21st to the 7th. That for the children has not changed.
        val children = paid("2026-01-07", listOf(5200, 9100, 4700, 10300, 6500, 7300, 8800, 5900, 9800, 4900, 7700, 6100), jana)
        val household = paid("2026-01-21", times(4, 8000), jana) + paid("2026-05-07", times(8, 8000), jana)
        val moved = recurrence("r", "Domácnost", "8000", 7, party = jana, firstDate = "2026-05-07")
        for (asOf in listOf(day("2026-05-10"), day("2026-07-22"), TODAY)) {
            assertEquals(children.upTo(asOf), usual((children + household).upTo(asOf), moved, asOf = asOf, more = shoppingUntil(asOf)), "$asOf")
        }
    }

    @Test
    fun `an income is the same whatever it is called`() {
        // Counted twice, it would come twice. The last invoice came just before.
        val invoices = List(12) { listOf(45000, 38000, 27000, 30000, 52000, 21000)[it % 6] }.mapIndexed { i, amount ->
            entry(day("2026-01-18").plusMonths(i.toLong()).plusDays((i + 3) * 7L % 11).toString(), "$amount", "Klient", TransactionType.DEPOSIT, description = "Faktura $i")
        }
        val fees = paid("2027-01-10", times(2, 35000), "Klient", description = "Paušál", type = TransactionType.DEPOSIT)
        val retainer = recurrence("r", "Paušál", "35000", 10, party = "Klient", type = TransactionType.DEPOSIT, firstDate = "2027-01-10")
        val asOf = day("2027-02-16")
        assertTrue(usual(invoices, retainer, asOf = asOf, more = fees + shoppingUntil(asOf)).size < 2)
    }

    @Test
    fun `of two payments a month it stands for the one it is called like`() {
        val home = paid("2026-01-20", amounts, jana, description = "Domácnost")
        val children = paid("2026-01-13", listOf(5200, 9100, 4700, 10300, 6500, 7300, 8800, 5900, 9800, 4900, 7700, 6100), jana, description = "Děti")
        val since = paid("2026-11-06", times(2, 8000), jana, description = "Domácnost")
        assertEquals(children, usual(home + children + since, order("2026-11-06"), more = shoppingUntil(TODAY)))
    }

    @Test
    fun `it brings no date of a payment that is something else`() {
        // The other SIM card, however it is kept, and the old recurring transaction that has ended.
        val sims = paid("2026-01-10", times(11, 449), "T-Mobile", "s")
        val petr = recurrence("r", "SIM Petr", "399", 12, party = "T-Mobile", firstDate = "2027-01-12")
        val old = order("2025-01-01").copy(id = "o", repeatUntil = day("2026-10-31"), latestDate = day("2026-10-06"))
        for ((known, asOf) in listOf(null to day("2026-12-08"), day("2026-11-25") to TODAY)) {
            val shopping = known?.let { shoppingUntil(it) }.orEmpty()
            val until = day("2027-01-31")
            val kept = regularOf(sims + shopping, listOf(contract("s", "SIM Jana", "2026-01-10", 449)), listOf(petr), asOf, until)
            assertEquals(listOf("2027-01-12"), kept.payments.single { it.source == RegularSource.RECURRENCE }.days(), "$asOf")
            val on = if (known == null) day("2026-11-03") else asOf
            assertEquals(listOf("2027-01-06"), regularOf(household("2026-01-06") + shopping, recurrences = listOf(old, order("2027-01-06")), asOf = on, until = until).payments.first().days(), "$asOf")
        }
    }

    @Test
    fun `it does not stand for the shopping there`() {
        val shopping = (0 until 40).map { entry(day("2026-12-20").minusDays(8L * it).toString(), "${45 + (37 * it) % 160}", "Amazon") }
        assertTrue(usual(shopping, recurrence("r", "Prime", "79", 12, party = "Amazon", firstDate = "2027-01-12")).size > 38)
    }

    // ---- A salary that comes in parts ----

    private fun part(day: String, amount: Int, count: Int = 12) = paid("2026-01-$day", times(count, amount), "Firma", type = TransactionType.DEPOSIT)

    private fun wage(amount: Int, day: Int, firstDate: String = "2025-01-01") = recurrence("r$amount", "Výplata", "$amount", day, party = "Firma", type = TransactionType.DEPOSIT, firstDate = firstDate)

    /** What comes in January, by its day. */
    private fun january(paid: List<HistoryEntry>, vararg recurrences: Recurrence) = regularOf(paid, recurrences = recurrences.toList(), until = day("2027-01-31")).payments
        .flatMap { one -> one.dates.filter { it.date.year == 2027 }.map { "%02d %d".format(it.date.dayOfMonth, one.amount.toInt()) } }.sorted()

    private val inParts = part("05", 13000) + part("20", 27000)

    @Test
    fun `a salary in parts is one with the recurring transaction for the whole of it`() {
        // It comes on the days it really does, whatever day and beginning the recurring transaction has.
        for (day in listOf(5, 12, 20)) for (firstDate in listOf("2025-01-01", "2027-01-01", "2027-02-01")) {
            assertEquals(listOf("05 13000", "20 27000"), january(inParts, wage(40000, day, firstDate)), "$day $firstDate")
        }
        assertEquals(List(2) { Triple(RegularSource.RECURRENCE, "r40000", "Výplata") }, regularOf(inParts, recurrences = listOf(wage(40000, 20))).payments.map { Triple(it.source, it.id, it.name) })
        assertEquals(listOf("05 20000", "20 20000"), january(part("05", 20000) + part("20", 20000), wage(40000, 20)))
        // The user has said what it costs from now on, and until when it comes.
        assertEquals(listOf("05 13650", "20 28350"), january(inParts, wage(42000, 20)))
        val ending = wage(40000, 20).let { it.copy(repeatUntil = day("2027-01-10"), repetitions = listOf(it.repetitions.single().copy(occurrences = listOf(day("2027-01-20"))))) }
        assertEquals(listOf("05 13000"), january(inParts, ending))
    }

    @Test
    fun `it is late in days nobody has entered yet`() {
        val paid = part("05", 13000, 11) + part("20", 27000, 11) + shoppingUntil(day("2026-11-30"))
        val payments = regularOf(paid, recurrences = listOf(wage(40000, 20))).payments
        assertEquals(listOf(27000 to listOf(day("2026-12-20")), 13000 to listOf(day("2026-12-05"))), payments.map { one -> one.amount.toInt() to one.dates.filter { it.late }.map { it.dueOn } })
    }

    @Test
    fun `it has nothing else in it`() {
        val allowance = part("15", 1800)
        assertEquals(listOf("05 13000", "15 1800", "20 27000"), january(inParts + allowance, wage(40000, 20)))
        assertEquals(listOf(RegularSource.RECURRENCE, RegularSource.RECURRENCE, RegularSource.FOUND), regularOf(inParts + allowance, recurrences = listOf(wage(40000, 20))).payments.map { it.source })
        // It stands for one of the parts, or each of them has its own.
        assertEquals(listOf("05 13000", "20 27000"), january(inParts, wage(27000, 20)))
        assertEquals(listOf("05 13000", "20 27000"), january(inParts, wage(13000, 5), wage(27000, 20)))
        assertEquals(listOf("10 41500", "15 1800"), january(part("10", 40000) + allowance, wage(41500, 10)))
        // It comes itself beside them.
        assertEquals(listOf("05 13000", "10 40000", "20 27000"), january(inParts + part("10", 40000), wage(40000, 10)))
        // Together they are something else.
        assertEquals(2, january(inParts, wage(60000, 20)).size)
    }
}
