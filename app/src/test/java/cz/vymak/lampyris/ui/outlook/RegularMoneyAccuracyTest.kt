package cz.vymak.lampyris.ui.outlook

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TransactionHistory
import cz.vymak.lampyris.ui.history.account
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.effect
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.recurrence
import cz.vymak.lampyris.ui.history.sorted
import cz.vymak.lampyris.ui.history.subscription
import cz.vymak.lampyris.ui.regular.regularPayments
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.random.Random

/**
 * How much of the regular money is known and how far the outlook is, for made-up households whose future is known. They keep
 * their payments in every way at once: as a subscription, as a recurring transaction, as both without a link, as nothing, with
 * splits, two contracts at one payee, and a statement that is weeks old. The numbers in docs/OUTLOOK_NOTES.md, section 4.2,
 * come from larger simulations of the same kind; this one guards them.
 */
class RegularMoneyAccuracyTest {

    private class Contract(val payee: String, val price: Int, val day: Int, val type: TransactionType = TransactionType.WITHDRAWAL, val parts: List<Int> = listOf(price))

    private class Household(val today: LocalDate, val contracts: List<Contract>, val real: List<HistoryEntry>, val known: List<HistoryEntry>, val subscriptions: List<Subscription>, val recurrences: List<Recurrence>)

    private fun Random.price(from: Int, to: Int) = nextInt(from / 10, to / 10) * 10

    private fun household(random: Random, delay: Int): Household {
        val today = day("2026-12-22").minusDays(random.nextLong(0, 60))
        val rent = random.price(8000, 18000)
        val services = random.price(1500, 3500)
        val contracts = listOf(
            Contract("Employer", random.price(32000, 60000), random.nextInt(5, 16), TransactionType.DEPOSIT),
            Contract("Landlord", rent + services, random.nextInt(1, 28), parts = if (random.nextBoolean()) listOf(rent, services) else listOf(rent + services)),
            Contract("Operator", random.price(300, 700), random.nextInt(1, 28)),
            Contract("Operator", random.price(1600, 2400), random.nextInt(1, 28)),
            Contract("Insurer", random.price(500, 1500), random.nextInt(1, 28)),
            Contract("Netflix", random.price(150, 400), random.nextInt(1, 28)),
        )
        val subscriptions = ArrayList<Subscription>()
        val recurrences = ArrayList<Recurrence>()
        val linked = HashMap<Contract, String>()
        contracts.forEachIndexed { i, one ->
            val kept = random.nextInt(4)
            if (one.type == TransactionType.WITHDRAWAL && (kept == 0 || kept == 2)) {
                subscriptions += subscription("s$i", "${one.payee} $i", "2025-01-%02d".format(one.day), min = "${one.price}")
                linked[one] = "s$i"
            }
            if (kept == 1 || kept == 2) recurrences += recurrence("r$i", "${one.payee} $i", "${one.price}", one.day, party = one.payee, type = one.type)
        }
        val start = today.minusDays(400)
        val real = ArrayList<HistoryEntry>()
        for (one in contracts) for (month in generateSequence(YearMonth.from(start)) { it.plusMonths(1) }.takeWhile { !it.atDay(1).isAfter(today.plusDays(31)) }) {
            val date = month.atDay(one.day).toString()
            one.parts.mapTo(real) { entry(date, "$it", one.payee, one.type, linked[one], groupId = "$date ${one.payee} ${one.price}") }
        }
        var day = start
        while (!day.isAfter(today.plusDays(31))) {
            real += entry(day.toString(), "${random.nextInt(80, 900)}", "Shop ${random.nextInt(12)}")
            day = day.plusDays(random.nextLong(1, 3))
        }
        val history = real.filter { !it.date.isBefore(start) }.sorted()
        return Household(today, contracts, history, history.filter { !it.date.isAfter(today.minusDays(delay.toLong())) }, subscriptions, recurrences)
    }

    /** The mean error of the regular money a month (a part of it) and of the balance after 30 days (in months of spending). */
    private fun measure(delay: Int, households: Int = 60): Pair<Double, Double> {
        var regular = 0.0
        var balance = 0.0
        repeat(households) { seed ->
            val home = household(Random(seed + 1), delay)
            fun balanceOn(day: LocalDate) = home.real.filter { !it.date.isAfter(day) }.fold(BigDecimal(50000)) { sum, one -> sum + one.effect(setOf("a"), CZK) }
            val payments = regularPayments(home.known, home.subscriptions, home.recurrences, home.today, home.today).payments
            fun monthly(type: TransactionType) = payments.filter { it.type == type }.sumOf { it.monthlyCost.toDouble() }
            for (type in listOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT)) {
                val truth = home.contracts.filter { it.type == type }.sumOf { it.price }.toDouble()
                regular += abs(monthly(type) - truth) / truth / 2
            }
            // The app knows the balance of the last known day only.
            val start = home.known.fold(BigDecimal(50000)) { sum, one -> sum + one.effect(setOf("a"), CZK) }
            val source = OutlookSource(
                TransactionHistory(home.today.minusDays(400), home.today.plusDays(90), home.today, home.known),
                listOf(account("a", start.toPlainString())), home.subscriptions, home.recurrences, CZK,
            )
            val end = checkNotNull(outlook(source, checkNotNull(outlookScope(source.accounts, null, CZK)), 30)).end
            val spending = home.contracts.filter { it.type == TransactionType.WITHDRAWAL }.sumOf { it.price } + 490 * 15.2
            balance += abs((end.balance - balanceOn(end.date)).toDouble()) / spending
        }
        return regular / households to balance / households
    }

    @Test
    fun `the regular money is known however it is kept and however old the statement is`() {
        for ((delay, most) in listOf(0 to 0.08, 20 to 0.10, 45 to 0.12)) {
            val (regular, balance) = measure(delay)
            assertTrue(regular < 0.02, "$delay days: the regular money is off by $regular")
            assertTrue(balance < most, "$delay days: the balance is off by $balance")
        }
    }
}
