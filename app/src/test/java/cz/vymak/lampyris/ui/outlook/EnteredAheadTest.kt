package cz.vymak.lampyris.ui.outlook

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType.DEPOSIT
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.ui.history.EUR
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.recurrence
import cz.vymak.lampyris.ui.history.transfer
import cz.vymak.lampyris.ui.regular.contract
import cz.vymak.lampyris.ui.regular.paid
import cz.vymak.lampyris.ui.regular.times
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A payment entered ahead (docs/OUTLOOK_NOTES.md, section 4). Lampyris web has the same data and numbers. */
class EnteredAheadTest {

    private val salary = paid("2026-08-10", times(5, 42000), "Firma", type = DEPOSIT)
    private val rent = paid("2026-01-05", times(12, 12000), "Jan Novák", description = "Nájem")
    private val both = listOf("FOUND", "PLANNED")
    private val one = listOf("PLANNED")

    private fun List<HistoryEntry>.called(vararg names: String) = mapIndexed { i, it -> it.copy(description = names[i % names.size]) }

    private fun outlookOf(entries: List<HistoryEntry>, subscriptions: List<Subscription> = emptyList(), recurrences: List<Recurrence> = emptyList(), horizon: Int = 30) =
        outlookSource(weeklyShopping() + entries, subscriptions = subscriptions, recurrences = recurrences).look(horizon)

    private fun Outlook.told() = events.map { "${it.date} ${it.kind} ${it.effect.toPlainString()}" }

    private fun next(planned: HistoryEntry, regular: List<HistoryEntry> = salary) = outlookOf(regular + planned).told()

    private fun income(amount: Int, name: String = "Firma", date: String = "2027-01-12", party: String = "Firma") = entry(date, "$amount", party, DEPOSIT, description = name)

    private fun bill(date: String, amount: Int, name: String, party: String = "Jan Novák") = entry(date, "$amount", party, description = name)

    @Test
    fun `a bonus is not the salary`() {
        assertEquals(listOf("2027-01-10 FOUND 42000", "2027-01-12 PLANNED 5000"), next(income(5000)))
        assertEquals(listOf("2027-01-10 FOUND 42000", "2027-01-12 PLANNED 25000"), next(income(25000, "Bonus")))
        assertEquals(listOf("2027-01-12 PLANNED 45000"), next(income(45000, "Leden")))
        assertEquals(listOf("2027-01-12 PLANNED 90000"), next(income(90000, "Leden a odměna")))
    }

    @Test
    fun `a lower salary is still the salary, whatever month its name says`() {
        val wages = salary.called("Mzda srpen", "Mzda září", "Mzda říjen", "Mzda listopad", "Mzda prosinec")
        val january = listOf("2027-01-12 PLANNED 30000")
        assertEquals(january, next(income(30000, "Mzda leden"), wages))
        assertEquals(january, next(income(30000, "Mzda za leden 2027"), wages))
        assertEquals(january, next(income(30000, "Mzda leden"), salary.called("Mzda")))
        assertEquals(january, next(income(30000, "January salary"), salary.called("Aug salary", "Sep salary", "Oct salary", "Nov salary", "Dec salary")))
        assertEquals(january, next(income(30000, "Leden"), salary.called("Srpen", "Září", "Říjen", "Listopad", "Prosinec")))
        // Other money of the same month is still something else, and so is a month alone when the salary is called something.
        for (name in listOf("Odměna leden", "Leden")) assertEquals(listOf("2027-01-10 FOUND 42000", "2027-01-12 PLANNED 25000"), next(income(25000, name), wages), name)
        // Less than half is an advance or a contribution.
        assertEquals(listOf("2027-01-10 FOUND 42000", "2027-01-12 PLANNED 15000"), next(income(15000, "Mzda leden"), wages))
    }

    @Test
    fun `nor does the month say that a dearer bill is another one`() {
        val months = listOf("srpen", "září", "říjen", "listopad", "prosinec")
        val bills = listOf(1750, 1900, 1700, 1850, 1800).mapIndexed { i, amount -> entry("2026-%02d-12".format(8 + i), "$amount", "ČEZ", description = "Faktura ${months[i]}", subscriptionId = "s") }
        val energy = contract("s", "Elektřina", "2026-01-12", 1000, 3000)
        assertEquals(listOf("2027-01-12 PLANNED -2700"), outlookOf(bills + bill("2027-01-12", 2700, "Faktura leden", "ČEZ"), listOf(energy)).told())
        // Beside a recurring transaction too.
        val order = recurrence("r", "Mzda", "42000", 10, party = "Firma", type = DEPOSIT)
        assertEquals(listOf("2027-01-12 PLANNED 28000"), outlookOf(salary + income(28000, "Mzda leden"), recurrences = listOf(order)).told())
    }

    @Test
    fun `a week or two off its day it is still that payment when it costs the same or is called so`() {
        val order = rent.called("Trvalý příkaz")
        for (date in listOf("2027-01-11", "2027-01-12", "2027-01-20", "2026-12-26")) assertEquals(listOf("$date PLANNED -12000"), next(bill(date, 12000, "Nájem leden"), order))
        assertEquals(listOf("2027-01-14 PLANNED -14000"), next(bill("2027-01-14", 14000, "Trvalý příkaz"), order))
        // Something else near its price is another payment there, and so is what is too far.
        assertEquals(listOf("2027-01-05 FOUND -12000", "2027-01-14 PLANNED -14000"), next(bill("2027-01-14", 14000, "Vyúčtování služeb"), order))
        assertEquals(listOf("2027-01-05 FOUND -12000", "2027-01-14 PLANNED -20000"), next(bill("2027-01-14", 20000, "Trvalý příkaz"), order))
        assertEquals(listOf("2027-01-10 FOUND 42000", "2027-01-18 PLANNED 40000"), next(income(40000, "Odměna", "2027-01-18")))
        // Every other week it stands for one date, and once a year nobody pays on the same day.
        val cleaning = (0..9L).map { entry(day("2026-12-18").minusDays(14 * it).toString(), "900", "Úklid") }
        assertEquals(listOf("2027-01-07 PLANNED -900", "2027-01-15 FOUND -900"), next(bill("2027-01-07", 900, "Úklid", "Úklid"), cleaning))
        val insurance = listOf("2025-01-08", "2026-01-08").map { entry(it, "8000", "Pojišťovna") }
        assertEquals(listOf("2027-01-20 PLANNED -8300"), next(bill("2027-01-20", 8300, "Pojišťovna", "Pojišťovna"), insurance))
    }

    @Test
    fun `a week or two off its day another payment for the same price is not it`() {
        fun beside(planned: HistoryEntry, regular: List<HistoryEntry>) = outlookOf(regular + planned).kinds().count { it == "FOUND" }
        for (date in listOf("2027-01-20", "2026-12-30")) {
            for (name in listOf("13. plat", "Odměna")) assertEquals(1, beside(income(42000, name, date), salary.called("Mzda")), "$name $date")
        }
        // Also when the salary itself is called so.
        assertEquals(1, beside(income(42000, "13. plat", "2027-01-20"), salary.called("Plat")))
        assertEquals(1, beside(bill("2027-01-15", 12000, "Doplatek kauce"), rent))
        val saved = (1..12).map { transfer("2026-%02d-12".format(it), "5000", "a", "s").copy(description = "Spoření") }
        assertEquals(1, beside(transfer("2027-01-04", "5000", "a", "s").copy(description = "Na dovolenou"), saved))
        // The rent of February is paid early, that of January is late; the one of December may come in January.
        for (name in listOf("Nájem únor", "Nájem 2/2027", "Únorový nájem")) assertEquals(1, beside(bill("2027-01-20", 12000, name), rent), name)
        val later = outlookOf(rent + bill("2027-01-20", 12000, "Nájem únor"), horizon = 60).events.map { "${it.date} ${it.kind}" }
        assertEquals(listOf("2027-01-05 FOUND", "2027-01-20 PLANNED"), later)
        for (name in listOf("Nájem", "Nájem leden", "Nájem 1/2027", "Nájem prosinec")) assertEquals(0, beside(bill("2027-01-15", 12000, name), rent), name)
        // Called as the subscription is, or linked to it, whatever the bank calls it.
        val kept = rent.map { it.copy(description = "Trvalý příkaz", subscriptionId = "n") }
        fun own(planned: HistoryEntry) = outlookOf(kept + planned, listOf(contract("n", "Nájem", "2026-01-05", 12000))).kinds().count { it == "SUBSCRIPTION" }
        assertEquals(0, own(bill("2027-01-15", 12000, "Nájem")))
        assertEquals(0, own(bill("2027-01-15", 12000, "Bydlení").copy(subscriptionId = "n")))
        assertEquals(1, own(bill("2027-01-15", 12000, "Bydlení")))
    }

    @Test
    fun `a wage for less is the salary, whatever the bank calls that one`() {
        fun lower(name: String, regular: List<HistoryEntry>) = outlookOf(regular + income(25000, name)).kinds()
        val same = listOf(
            "Lednová výplata" to salary.called("Srpnová výplata", "Zářijová výplata", "Říjnová výplata", "Listopadová výplata", "Prosincová výplata"),
            "Mzda v lednu" to salary.called("Mzda prosinec"),
            "Mzda I/2027" to salary.called("Mzda VIII/2026", "Mzda IX/2026", "Mzda X/2026", "Mzda XI/2026", "Mzda XII/2026"),
            "Mzda - nemoc" to salary.called("Mzda"),
            "Mzda leden" to salary,
            // After a month with a bonus in it.
            "Mzda" to salary.called("Mzda", "Mzda", "Mzda", "Mzda", "Mzda a odměna"),
        )
        for ((name, regular) in same) assertEquals(one, lower(name, regular), name)
        for (name in listOf("Odměna leden", "13. plat", "Třináctá mzda", "Mzda - odměny", "Lednový příspěvek")) assertEquals(both, lower(name, salary.called("Mzda")), name)
        // A bill has the month in its name in every form too.
        val months = listOf("srpen", "září", "říjen", "listopad", "prosinec")
        val bills = listOf(1750, 1900, 1700, 1850, 1800).mapIndexed { i, amount -> bill("2026-%02d-12".format(8 + i), amount, "Záloha na ${months[i]}", "ČEZ") }
        assertEquals(listOf("2027-01-12 PLANNED -2700"), next(bill("2027-01-12", 2700, "Lednová záloha", "ČEZ"), bills))
    }

    @Test
    fun `a 13th salary or a bonus about the day of the salary comes beside it, for whatever money`() {
        fun comes(name: String, amount: Int, regular: List<HistoryEntry>, date: String = "2027-01-12") = outlookOf(regular + income(amount, name, date)).kinds()
        val wages = listOf(salary.called("Mzda"), salary.called("Výplata"), salary.called("Mzda srpen", "Mzda září", "Mzda říjen", "Mzda listopad", "Mzda prosinec"))
        val unnamed = listOf(salary, salary.called("Příchozí platba"))
        for (regular in wages + unnamed) {
            for (date in listOf("2027-01-06", "2027-01-10", "2027-01-12", "2027-01-15")) assertEquals(both, comes("13. plat", 42000, regular, date), "${regular.last().description} $date")
            for ((name, amount) in listOf("13. mzda" to 42000, "Prémie" to 35000, "Roční odměna" to 60000, "Bonus za leden" to 38000, "Year-end bonus" to 42000)) assertEquals(both, comes(name, amount, regular), name)
            // With the wage or its month in the name it is both at once, and the wage alone may be a little less than usual.
            for ((name, amount) in listOf("Mzda a odměna" to 55000, "Mzda vč. prémií" to 40000, "Leden a 13. plat" to 84000, "Výplata leden" to 36000, "Příjem" to 38000)) assertEquals(one, comes(name, amount, regular), name)
            // The rest of a wage paid in two parts, and any other word: it may well be the wage.
            for ((name, amount) in listOf("Doplatek mzdy" to 40000, "Záloha na mzdu" to 38000, "Odměna z dohody leden" to 42000, "Odměna DPP" to 41000)) assertEquals(one, comes(name, amount, regular), name)
        }
        // A reward may be the wage where nothing says that there is another one.
        assertEquals(listOf(both, both, both, one, one), (wages + unnamed).map { comes("Odměna", 35000, it) })
        // What is always called so is not beside itself, and a transaction with the wage and a bonus is the wage.
        assertEquals(one, comes("Prémie leden", 40000, salary.called("Prémie srpen", "Prémie září", "Prémie říjen", "Prémie listopad", "Prémie prosinec")))
        val parts = listOf("Mzda" to 42000, "Odměna" to 38000).map { (name, amount) -> income(amount, name, "2027-01-10").copy(groupId = "g") }
        assertEquals(listOf("PLANNED", "PLANNED"), outlookOf(salary.called("Mzda") + parts).kinds())
        // Beside a recurring transaction too.
        val order = recurrence("r", "Mzda", "42000", 10, party = "Firma", type = DEPOSIT)
        assertEquals(listOf("PLANNED", "RECURRENCE"), outlookOf(salary + income(42000, "13. plat"), recurrences = listOf(order)).kinds())
    }

    @Test
    fun `the name of the payer says nothing about a bonus`() {
        for ((party, name) in listOf("Premier Tools" to "Premier Tools", "Advanced Systems" to "Advanced Systems leden", "Bonus s.r.o." to "Bonus")) {
            val paid = paid("2026-08-10", times(5, 60000), party, description = "Příchozí platba", type = DEPOSIT)
            assertEquals(listOf("2027-01-12 PLANNED 60000"), next(income(60000, name, party = party), paid), party)
        }
    }

    @Test
    fun `a settlement about the day of the rent comes beside it, but a bill called so is the bill`() {
        fun regular(name: String, party: String = "Jan Novák", amounts: List<Int> = times(12, 12000)) = paid("2026-01-05", amounts, party, description = name)
        fun comes(name: String, amount: Int, regular: List<HistoryEntry>, date: String = "2027-01-07") = outlookOf(regular + bill(date, amount, name, regular.last().partyName.orEmpty())).kinds()
        for (name in listOf("Nájem", "Bydlení")) {
            for (date in listOf("2027-01-02", "2027-01-05", "2027-01-07", "2027-01-10")) assertEquals(both, comes("Vyúčtování", 10000, regular(name), date), "$name $date")
            for ((text, amount) in listOf("Vyúčtování služeb" to 14000, "Nedoplatek" to 11000, "Doplatek za energie" to 10000, "Záloha na energie" to 10000)) assertEquals(both, comes(text, amount, regular(name)), "$name $text")
        }
        for (name in listOf("Nájem", "Trvalý příkaz", "Jan Novák")) {
            for ((text, amount) in listOf("Vyúčtování služeb 2026" to 14000, "Roční vyúčtování" to 10000, "Kauce" to 12000)) assertEquals(both, comes(text, amount, regular(name)), "$name $text")
            // The rent with something in its name, for the same money, or called otherwise.
            val same = listOf(
                "Nájem leden" to 13000, "Leden" to 11500, "Vyúčtování" to 12000, "Nájem + záloha na služby leden" to 12500, "Nájem a doplatek" to 13000, "Nájem + nedoplatek" to 12000, "Doplatek" to 11000,
            )
            for ((text, amount) in same) assertEquals(one, comes(text, amount, regular(name)), "$name $text")
        }
        // An advance is a bill, and so is a settlement where nothing says that it is another one.
        assertEquals(one, comes("Záloha", 2000, regular("ČEZ", "ČEZ", times(12, 1800))))
        assertEquals(both, comes("Vyúčtování", 2000, regular("Záloha", "ČEZ", times(12, 1800))))
        for (amounts in listOf(listOf(549, 612, 580, 640, 555, 601, 574, 633, 560, 618, 590, 594), times(12, 499))) {
            for (text in listOf("Vyúčtování", "Vyúčtování leden", "Vyúčtování služeb")) assertEquals(one, comes(text, amounts.last() + 36, regular("T-Mobile", "T-Mobile", amounts)), "$text ${amounts.first()}")
        }
        // Kept as a recurring transaction or as a subscription.
        val settlement = bill("2027-01-07", 10000, "Vyúčtování")
        assertEquals(listOf("PLANNED", "RECURRENCE"), outlookOf(regular("Platba") + settlement, recurrences = listOf(recurrence("r", "Nájem", "12000", 5, party = "Jan Novák"))).kinds())
        val linked = regular("Platba").map { it.copy(subscriptionId = "n") }
        assertEquals(listOf("PLANNED", "SUBSCRIPTION"), outlookOf(linked + settlement, listOf(contract("n", "Nájem", "2026-01-05", 12000))).kinds())
    }

    @Test
    fun `also when it is for one of the days nobody has entered yet`() {
        val known = spent("2026-11-30", step = 3) { 300 } + rent.dropLast(1).called("Jan Novák")
        fun late(date: String) = outlookSource(known + bill(date, 12000, "Jan Novák")).look().events.filter { it.kind != OutlookEventKind.UNKNOWN_DAYS }.map { "${it.date} ${it.kind}" }
        // The rent of December and that of January, not one more.
        for (date in listOf("2026-12-26", "2026-12-29")) assertEquals(listOf("$date PLANNED", "2027-01-05 FOUND"), late(date))
        // Nearer to January.
        assertEquals(listOf("2026-12-23 FOUND", "2026-12-30 PLANNED"), late("2026-12-30"))
    }

    @Test
    fun `linked to a subscription known only by its name it stands for it`() {
        val paid = paid("2026-08-12", times(5, 259), "NETFLIX.COM")
        val planned = entry("2027-01-13", "299", "NETFLIX.COM", subscriptionId = "s")
        assertEquals(listOf("2027-01-13 PLANNED -299"), outlookOf(paid + planned, listOf(contract("s", "Netflix", "2024-01-01", 199))).told())
    }

    @Test
    fun `a payment more than a week late counts once when it is entered ahead`() {
        val rent = paid("2026-09-15", times(3, 12000), "Nájem")
        fun ahead(date: String) = next(bill(date, 12000, "Nájem", "Nájem"), rent)
        // Two weeks after its day it is still nobody's third rent.
        for (date in listOf("2026-12-23", "2026-12-28", "2026-12-30")) assertEquals(listOf("$date PLANNED -12000", "2027-01-15 FOUND -12000"), ahead(date))
        // Nearer to the next one, so the late one is still to come.
        assertEquals(listOf("2026-12-23 FOUND -12000", "2027-01-05 PLANNED -12000"), ahead("2027-01-05"))
    }

    @Test
    fun `one payment entered ahead stands for one date`() {
        // On Fridays; the one of 18 December did not come.
        val weekly = (0..9L).map { entry(day("2026-10-09").plusDays(7 * it).toString(), "1000", "Hospodyně") }
        fun planned(date: String, group: String? = null) = entry(date, "1000", "Hospodyně", groupId = group)
        fun first(vararg ahead: HistoryEntry) = outlookOf(weekly + ahead).events.map { "${it.date} ${it.kind}" }.take(3)
        assertEquals(listOf("2026-12-23 FOUND", "2026-12-25 PLANNED", "2027-01-01 FOUND"), first(planned("2026-12-25")))
        assertEquals(listOf("2026-12-23 PLANNED", "2026-12-25 FOUND", "2027-01-01 FOUND"), first(planned("2026-12-23")))
        assertEquals(listOf("2026-12-23 PLANNED", "2026-12-25 PLANNED", "2027-01-01 FOUND"), first(planned("2026-12-23"), planned("2026-12-25")))
        // Two parts of one transaction are one payment.
        assertEquals(listOf("2026-12-23 FOUND", "2026-12-25 PLANNED"), first(planned("2026-12-25", "g"), planned("2026-12-25", "g")).take(2))
        // Three days sooner than the date after the end of the outlook: that is the one it stands for.
        assertEquals(listOf("2027-01-15", "2027-01-19"), outlookOf(weekly + planned("2027-01-19")).events.map { it.date.toString() }.takeLast(2))
    }

    @Test
    fun `something else for the same payee or payer does not stand for the salary or the rent`() {
        val wages = paid("2026-09-10", times(4, 40000), "Firma", type = DEPOSIT)
        val rent = paid("2026-09-01", times(4, 12000), "Jan Novák")
        assertEquals(
            listOf("2027-01-01 FOUND -12000", "2027-01-04 PLANNED -3500", "2027-01-08 PLANNED 2000", "2027-01-10 FOUND 40000"),
            outlookOf(wages + rent + income(2000, "Příspěvek na dovolenou", "2027-01-08") + bill("2027-01-04", 3500, "Vyúčtování služeb")).told(),
        )
        // Dearer rent, a salary with a yearly bonus, and an amount in a currency nobody can compare.
        assertEquals(listOf("2027-01-02 PLANNED -13000", "2027-01-08 PLANNED 95000"), outlookOf(wages + rent + income(95000, date = "2027-01-08") + bill("2027-01-02", 13000, "Jan Novák")).told())
        assertEquals(emptyList<String>(), outlookOf(rent + bill("2027-01-02", 500, "Jan Novák").copy(currency = EUR)).told())
    }

    private fun insured(vararg contracts: Subscription) = contracts.flatMap { one -> (10..12).map { entry("2026-$it-05", one.amountMin.toPlainString(), "Pojišťovna", subscriptionId = one.id) } }

    private fun ahead(amount: Int, subscriptionId: String? = null, group: String? = null, party: String = "Pojišťovna") = entry("2027-01-05", "$amount", party, description = "předem", subscriptionId = subscriptionId, groupId = group)

    @Test
    fun `one payment does not stand for both contracts at one company`() {
        val two = arrayOf(contract("a", "Smlouva a", "2026-01-05", 800), contract("b", "Smlouva b", "2026-01-05", 1500))
        fun left(vararg planned: HistoryEntry) = outlookOf(insured(*two) + planned, two.toList()).events.filter { it.kind != OutlookEventKind.PLANNED }.map { it.name }
        assertEquals(listOf("Smlouva a"), left(ahead(1500)))
        assertEquals(listOf("Smlouva b"), left(ahead(800)))
        assertEquals(emptyList<String>(), left(ahead(800), ahead(1500)))
        // Also as two parts of one transaction, and linked to one of them whatever it costs.
        assertEquals(emptyList<String>(), left(ahead(800, group = "g"), ahead(1500, group = "g")))
        assertEquals(listOf("Smlouva b"), left(ahead(5000, "a")))
        assertEquals(listOf("Smlouva b"), left(ahead(1500, "a")))
    }

    @Test
    fun `what is linked to a subscription is for the date the other screens say`() {
        val phone = contract("a", "Smlouva a", "2026-01-19", 449)
        fun paid(vararg days: String) = days.map { entry(it, "449", "Operátor", subscriptionId = "a") }
        fun left(horizon: Int, entries: List<HistoryEntry>) = outlookOf(entries, listOf(phone), horizon = horizon).events.filter { it.kind != OutlookEventKind.PLANNED }.map { it.date.toString() }
        // December is late and will be paid on the 28th.
        assertEquals(listOf("2026-12-23", "2027-01-19", "2027-02-19"), left(60, paid("2026-09-19", "2026-10-19", "2026-11-19")))
        assertEquals(listOf("2027-01-19", "2027-02-19"), left(60, paid("2026-09-19", "2026-10-19", "2026-11-19", "2026-12-28")))
        // It does not stand for another payment to the same payee.
        val television = (9..12).map { entry("2026-%02d-17".format(it), "400", "Operátor") }
        assertEquals(listOf("2027-01-17"), left(30, paid("2026-09-19", "2026-10-19", "2026-11-19", "2026-12-19", "2027-01-19") + television))
        // An invoice for much more, a week before its day.
        val energy = contract("a", "Elektřina", "2026-01-15", 2000, 4500)
        val bills = (8..12).map { entry("2026-%02d-15".format(it), "2400", "ČEZ", subscriptionId = "a") } + entry("2027-01-07", "4200", "ČEZ", subscriptionId = "a")
        assertEquals(listOf("2027-01-07 PLANNED -4200"), outlookOf(bills, listOf(energy)).told())
    }

    @Test
    fun `it knows the subscription a recurring transaction pays for and what all its payees get`() {
        val a = contract("a", "Smlouva a", "2026-01-05", 800)
        fun left(link: String?, others: List<Pair<String, Int>>, vararg planned: HistoryEntry): List<String> {
            val order = recurrence("3", "Trvalý příkaz", "800", 5, party = "Pojišťovna", subscriptionId = link, firstDate = "2026-01-05").let { one ->
                one.copy(transactions = one.transactions + others.map { (party, amount) -> recurrence("x", party, "$amount", 5).transactions.single() })
            }
            return outlookOf(insured(a) + planned, listOf(a), listOf(order)).events.filter { it.kind != OutlookEventKind.PLANNED }.map { it.name }
        }
        // The yearly settlement is linked to the subscription; a claim excess at the same company is not.
        for (link in listOf(null, "a")) {
            assertEquals(emptyList<String>(), left(link, emptyList(), ahead(3000, "a")))
            assertEquals(listOf("Trvalý příkaz"), left(link, emptyList(), ahead(3000)))
        }
        assertEquals(emptyList<String>(), left("a", listOf("Banka" to 5000), ahead(800, group = "g"), ahead(5000, group = "g", party = "Banka")))
        // Several parts of one transaction may be one payment.
        val one = contract("a", "Smlouva a", "2026-01-05", 900)
        assertEquals(listOf("PLANNED"), outlookOf(insured(one) + List(3) { ahead(300, group = "g") }, listOf(one)).kinds().distinct())
    }

    @Test
    fun `without a payee or payer it has to be called the same`() {
        fun HistoryEntry.inCash() = if (type == DEPOSIT) copy(sourceId = "cash", sourceName = "Cash account") else copy(destinationId = "cash", destinationName = "Cash account")
        val wages = (9..12).map { entry("2026-%02d-10".format(it), "30000", "x", DEPOSIT, description = "Mzda $it/2026").inCash() }
        fun income(name: String, amount: Int) = outlookOf(wages + income(amount, name, "2027-01-08").inCash()).told()
        assertEquals(listOf("2027-01-08 PLANNED 500", "2027-01-10 FOUND 30000"), income("Vratka", 500))
        assertEquals(listOf("2027-01-08 PLANNED 31000"), income("Mzda 01/2027", 31000))

        // Neither is it the recurring transaction or the subscription paid in cash.
        val pocketMoney = recurrence("r", "Pro děti", "500", 1).let { one ->
            one.copy(
                repetitions = listOf(RecurrenceRepetition("1", RepetitionType.MONTHLY, "1", 0, WeekendHandling.KEEP, null, emptyList())),
                transactions = one.transactions.map { it.copy(description = "Kapesné", destinationId = "cash", destinationName = "Cash account") },
            )
        }
        val cleaned = (10..12).map { entry("2026-$it-02", "800", "x", subscriptionId = "7", description = "Paní Nováková").inCash() }
        fun ahead(name: String, amount: Int) = outlookOf(cleaned + bill("2026-12-30", amount, name).inCash(), listOf(contract("7", "Úklid", "2026-01-02", 800)), listOf(pocketMoney)).told()
        assertEquals(listOf("2026-12-30 PLANNED -3000", "2027-01-01 RECURRENCE -500", "2027-01-02 SUBSCRIPTION -800"), ahead("Oprava kola", 3000))
        assertEquals(listOf("2026-12-30 PLANNED -600", "2027-01-02 SUBSCRIPTION -800"), ahead("Kapesné", 600))
        assertEquals(listOf("2026-12-30 PLANNED -800", "2027-01-01 RECURRENCE -500"), ahead("Úklid leden", 800))
        assertEquals(listOf("2026-12-30 PLANNED -800", "2027-01-01 RECURRENCE -500"), ahead("Paní Nováková", 800))
    }

    @Test
    fun `the parts of a subscription nobody linked stand for its date only, not for another loan from the same bank`() {
        fun bills(date: String, bank: Int, services: Int, link: String?) = listOf("Banka" to bank, "SVJ" to services).map { (party, amount) -> entry(date, "$amount", party, groupId = "g$date", subscriptionId = link) }
        val paid = (1..12).flatMap { bills("2026-%02d-12".format(it), 8000, 7000, "s") }
        val loan = paid("2026-01-16", times(12, 8100), "Banka")
        val events = outlookOf(paid + loan + bills("2027-01-14", 8100, 7200, null), listOf(contract("s", "Bydlení", "2026-01-12", 15000))).told()
        assertEquals(listOf("2027-01-14 PLANNED -15300", "2027-01-16 FOUND -8100"), events)
    }
}
