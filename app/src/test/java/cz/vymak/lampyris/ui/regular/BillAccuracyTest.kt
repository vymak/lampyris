package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.recurrence
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.floor

/**
 * How often a bill in several splits is told right when the rule of its subscription links only some of them: 40 made-up bills of
 * each kind whose truth is known, the same ones as in Lampyris web. Hand-made examples ([LinkedPartsTest]) prove a rule works as
 * written; this says whether it is good. The limits are a little above what was measured, so a worse rule fails.
 */
class BillAccuracyTest {

    /**
     * What is on the bill beside the two or three parts of the subscription (or only one of them), or what happens to these. [own]
     * and [all]: the most bills (a part of them) whose subscription, or everything on them, may cost something else. [length] of its
     * name in the web makes the same numbers.
     */
    enum class Kind(val length: Int, val own: Double, val all: Double) {
        DEARER_PARTS(12, 0.1, 0.1),
        ALL_PARTS_DEARER_AT_ONCE(24, 0.03, 0.03),
        OTHER_SERVICES(14, 0.15, 0.1),
        ANOTHER_SUBSCRIPTION(20, 0.15, 0.1),
        A_PART_THAT_ENDS(16, 0.2, 0.1),
        ONE_PART_BESIDE_OTHER_SERVICES(30, 0.1, 0.1),
        A_PART_KEPT_BY_ITSELF(21, 0.1, 0.1),
        TWO_CARDS_NOBODY_LINKED(23, 0.03, 0.03),
        A_PURCHASE(10, 0.0, 0.0),
    }

    /** The generator of the web, so that both apps judge the same bills. */
    private class Numbers(seed: Int) {
        private var state = seed

        fun next(): Double {
            state += 0x6d2b79f5
            var t = state
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            return (t xor (t ushr 14)).toUInt().toDouble() / 4294967296.0
        }

        fun int(from: Int, to: Int): Int = from + floor(next() * (to - from)).toInt()
    }

    /** A service with its price in each month, null when it is not on the bill, and the subscription it is linked to then. */
    private class Service(val payee: String, var prices: List<Int?>, var owner: String?, var linked: List<String?>)

    private class Bill(val today: LocalDate, val regular: RegularPayments, val monitor: MonitorData, val own: Int, val all: Int)

    private fun rounded(value: Double) = floor(value + 0.5).toInt()

    private fun bill(kind: Kind, seed: Int): Bill {
        val random = Numbers(seed * 7919 + kind.length * 131)
        val today = day("2026-12-22").minusDays(random.int(0, 60).toLong())
        val dayOfMonth = random.int(1, 28)
        val month = today.withDayOfMonth(1)
        val first = month.minusMonths(if (month.plusDays(dayOfMonth - 1L).isAfter(today)) MONTHS.toLong() else MONTHS - 1L)
        val dates = List(MONTHS) { first.plusMonths(it.toLong()).plusDays(dayOfMonth - 1L) }
        val payees = if (random.next() < 0.5) listOf("Operátor") else listOf("Jan Novák", "SVJ Lipová")
        fun price() = random.int(15, 90) * 100

        // [from], up to a quarter more since [times] months of the year.
        fun rising(from: Int, times: Int): List<Int> = List(times) { random.int(2, MONTHS) to 1.03 + random.next() * 0.22 }
            .fold(List(MONTHS) { from }) { prices, (since, by) -> prices.mapIndexed { i, p -> if (i < since) p else rounded(p * by) } }
        val services = ArrayList<Service>()
        fun add(owner: String, prices: List<Int>, payee: String? = null, isLinked: Boolean = true): Service {
            val one = Service(payee ?: payees[random.int(0, payees.size)], prices, owner, prices.map { owner.takeIf { isLinked } })
            services += one
            return one
        }

        // The rule takes only the first price of a split.
        fun Service.lose() { linked = linked.mapIndexed { i, id -> id.takeIf { prices[i] == prices[0] } } }
        val isSteady = kind == Kind.A_PURCHASE || kind == Kind.ALL_PARTS_DEARER_AT_ONCE || kind == Kind.TWO_CARDS_NOBODY_LINKED
        val count = if (kind == Kind.TWO_CARDS_NOBODY_LINKED || kind == Kind.ONE_PART_BESIDE_OTHER_SERVICES) 1 else random.int(2, 4)
        val own = List(count) { i ->
            val from = price()
            add("s", rising(from, if (isSteady) 0 else random.int(0, 3)), payees[minOf(i, payees.size - 1)])
        }
        val last = own.last()
        var kept: Recurrence? = null
        val since = random.int(3, MONTHS)
        if (kind == Kind.ALL_PARTS_DEARER_AT_ONCE) {
            val by = 1.05 + random.next() * 0.4
            val still = random.int(0, own.size + 1)
            own.forEachIndexed { k, one ->
                one.prices = one.prices.mapIndexed { i, p -> if (i < since || p == null) p else rounded(p * by) }
                if (k != still) one.lose()
            }
        } else if (kind != Kind.A_PURCHASE && kind != Kind.A_PART_KEPT_BY_ITSELF) {
            own.forEach { it.lose() }
        }
        when (kind) {
            Kind.OTHER_SERVICES, Kind.ONE_PART_BESIDE_OTHER_SERVICES -> repeat(random.int(1, 3)) {
                val from = price()
                add("other", rising(from, random.int(0, 2)), isLinked = false)
            }
            Kind.ANOTHER_SUBSCRIPTION -> {
                val from = price()
                add("t", rising(from, random.int(0, 2))).lose()
            }
            Kind.A_PART_THAT_ENDS -> {
                last.prices = last.prices.mapIndexed { i, p -> p.takeIf { i < since } }
                add("other", rising(price(), 0), last.payee, isLinked = false)
            }
            Kind.A_PART_KEPT_BY_ITSELF -> {
                last.prices = last.prices.map { last.prices[0] }
                last.linked = last.linked.mapIndexed { i, id -> id.takeIf { i < since } }
                last.owner = "other"
                kept = recurrence("r", "Zvlášť", "${last.prices[0]}", dayOfMonth, party = last.payee, firstDate = "${dates[since]}")
            }
            Kind.TWO_CARDS_NOBODY_LINKED -> {
                val card = price()
                repeat(2) { add("other", rising(card, 0), own[0].payee, isLinked = false) }
            }
            Kind.A_PURCHASE -> {
                val prices = dates.mapIndexed { i, _ -> if (i == since) random.int(20, 900) * 100 else null }
                services += Service(own[0].payee, prices, null, dates.map { "s".takeIf { seed % 2 == 0 } })
            }
            else -> Unit
        }
        val entries = ArrayList<HistoryEntry>()
        dates.forEachIndexed { i, date ->
            services.forEach { one -> one.prices[i]?.let { entries += entry("$date", "$it", one.payee, subscriptionId = one.linked[i], groupId = "$date") } }
        }
        var shopping = today.minusDays(400)
        while (!shopping.isAfter(today)) {
            entries += entry("$shopping", "${random.int(80, 900)}", "Obchod ${"abcdefghijkl"[random.int(0, 12)]}")
            shopping = shopping.plusDays(random.int(1, 4).toLong())
        }
        fun costs(owner: String?, at: Int) = services.filter { it.owner != null && (owner == null || it.owner == owner) }.sumOf { it.prices[at] ?: 0 }
        val subscriptions = listOf("s", "t").filter { id -> services.any { id in it.linked } }
            .map { contract(it, if (it == "s") "Smlouva" else "Kroužek", "${dates[0]}", costs(it, 0)) }
        val regular = regularOf(entries, subscriptions, listOfNotNull(kept), today)
        return Bill(today, regular, monitorOf(regular, subscriptions), costs("s", MONTHS - 1), costs(null, MONTHS - 1))
    }

    @ParameterizedTest
    @EnumSource(Kind::class)
    fun `a bill is told right`(kind: Kind) {
        fun isOff(said: List<RegularPayment>, truth: Int): Boolean =
            abs(said.fold(BigDecimal.ZERO) { sum, one -> sum + one.yearlyCost }.divide(BigDecimal(12), MathContext.DECIMAL64).toDouble() - truth) > truth * 0.02
        val bills = (1..BILLS).map { bill(kind, it) }
        val own = bills.count { one -> isOff(one.regular.payments.filter { "s" in it.subscriptionIds }, one.own) }
        val all = bills.count { isOff(it.regular.payments, it.all) }
        // Everything on the bill came with it.
        val missing = bills.count { it.monitor.missing.isNotEmpty() }
        System.getenv("SCORES")?.let { println("SCORES $kind own=$own all=$all missing=$missing") }
        assertTrue(own <= BILLS * kind.own, "own $own")
        assertTrue(all <= BILLS * kind.all, "all $all")
        assertTrue(missing <= BILLS * 0.05, "missing $missing")
    }

    private companion object {
        const val BILLS = 40
        const val MONTHS = 13
    }
}
