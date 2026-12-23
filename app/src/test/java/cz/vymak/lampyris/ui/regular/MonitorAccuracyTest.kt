package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.sorted
import cz.vymak.lampyris.ui.history.subscription
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import kotlin.random.Random

/**
 * How often the monitor is right about 400 made-up households whose truth is known: rents, services with and without a
 * subscription (linked by a rule that takes only the old price), prices abroad with a moving rate that is not always told,
 * services that come sooner or later than the subscription says, two services of one merchant, merchants where other things
 * are bought too, statements imported late, and everyday shopping. Hand-made examples prove a rule works as written; this says
 * whether it is good. The limits are a little below what was measured, so a worse rule fails.
 */
class MonitorAccuracyTest {

    private class Household(
        val entries: List<HistoryEntry>,
        val subscriptions: List<Subscription>,
        val dearer: Set<String>,
        /** Did not come lately, so the monitor has to say it. */
        val missing: Set<String>,
        /** Did not come, but it is too early or too late to have to say it. Saying it is no mistake. */
        val alsoLost: Set<String>,
        /** Got dearer about the time of the last known transaction. */
        val alsoDearer: Set<String> = emptySet(),
    )

    private class Score(val name: String) {
        var right = 0
        var wrong = 0
        var overlooked = 0
        fun add(said: Set<String>, truth: Set<String>, allowed: Set<String> = emptySet()) {
            right += (said intersect truth).size
            wrong += (said - truth - allowed).size
            overlooked += (truth - said).size
        }
        val precision get() = right.toDouble() / (right + wrong)
        val recall get() = right.toDouble() / (right + overlooked)
        override fun toString() = "$name: right $right, wrong $wrong, overlooked $overlooked, precision ${"%.3f".format(precision)}, recall ${"%.3f".format(recall)}"
    }

    private fun Random.amount(from: Int, to: Int) = BigDecimal(nextInt(from, to))
    private fun BigDecimal.times(factor: Double): BigDecimal = multiply(BigDecimal(factor)).setScale(0, RoundingMode.HALF_UP)

    private fun household(random: Random, seed: Int): Household {
        val entries = ArrayList<HistoryEntry>()
        val subscriptions = ArrayList<Subscription>()
        val dearer = HashSet<String>()
        val missing = HashSet<String>()
        val alsoLost = HashSet<String>()
        val euro = Currency("3", "EUR", "€")
        repeat(random.nextInt(4, 9)) { number ->
            val name = "Service ${'a' + number}${'a' + seed % 26}${'a' + seed / 26 % 26}"
            val day = random.nextInt(1, 29)
            val linked = random.nextInt(100) < 45
            val abroad = random.nextInt(100) < 20
            // Some imports into an account in crowns do not say what it cost abroad.
            val rateUnknown = random.nextInt(100) < 35
            val alsoShop = random.nextInt(100) < 20
            val price = random.amount(90, 2500)
            // The day the subscription says is not always the day it is charged.
            val habit = if (random.nextInt(100) < 25) random.nextLong(-5, 13) else 0L
            // What happens to it: nothing, a new price in the last three months, or no payment this time.
            val fate = random.nextInt(100)
            val newSince = if (fate < 20) YearMonth.from(TODAY).minusMonths(random.nextLong(0, 3)) else null
            val rise = random.nextDouble(1.05, 1.45)
            var rate = 24.0
            for (back in 12 downTo 0) {
                val month = YearMonth.from(TODAY).minusMonths(back.toLong())
                val usual = month.atDay(day).plusDays(habit)
                val date = usual.plusDays(random.nextLong(0, 3))
                if (date.isAfter(TODAY)) continue
                val lost = fate in 20..34 && back == (if (usual.isAfter(TODAY.minusDays(4))) 1 else 0)
                val risen = newSince != null && !month.isBefore(newSince)
                if (lost) {
                    // Who usually pays sooner is not reminded before the due date has passed.
                    if (maxOf(usual, month.atDay(day)) in TODAY.minusDays(11)..TODAY.minusDays(6)) missing += name else alsoLost += name
                    break
                }
                val own = if (risen) price.times(rise) else price
                rate *= random.nextDouble(0.985, 1.015)
                val byRule = linked && !risen
                val payment = if (abroad) {
                    val foreign = own.divide(BigDecimal(24), 2, RoundingMode.HALF_UP)
                    entry(date.toString(), foreign.multiply(BigDecimal(rate)).setScale(2, RoundingMode.HALF_UP).toPlainString(), name)
                        .let { if (rateUnknown) it else it.copy(foreignAmount = foreign, foreignCurrency = euro) }
                } else {
                    entry(date.toString(), own.toPlainString(), name)
                }
                entries += payment.copy(subscriptionId = "s$number".takeIf { byRule })
                if (risen) dearer += name
            }
            if (linked) subscriptions += subscription("s$number", name, "2025-01-%02d".format(day), min = price.toPlainString())
            // Another service there, which nobody made a subscription of.
            if (linked && random.nextInt(100) < 15) {
                val other = price.times(random.nextDouble(0.7, 1.4)).toPlainString()
                val otherDay = random.nextInt(1, 29)
                for (back in 12L downTo 0L) {
                    val date = YearMonth.from(TODAY).minusMonths(back).atDay(otherDay)
                    if (date.isBefore(TODAY)) entries += entry(date.toString(), other, name)
                }
            }
            if (alsoShop) repeat(random.nextInt(1, 7)) {
                entries += entry(TODAY.minusDays(random.nextLong(0, 390)).toString(), random.amount(50, 4000).toPlainString(), name)
            }
        }
        repeat(random.nextInt(60, 400)) {
            val shop = "Shop ${'a' + random.nextInt(26)}${'a' + random.nextInt(4)}"
            entries += entry(TODAY.minusDays(random.nextLong(0, 390)).toString(), random.amount(20, 1800).toPlainString(), shop)
        }
        entries += entry(TODAY.minusDays(1).toString(), "65", "Coffee")
        // One household in five imports a statement once in a while: what came since then is not known.
        if (random.nextInt(5) == 0) {
            val until = TODAY.minusDays(random.nextLong(8, 32))
            val (known, unknown) = entries.partition { !it.date.isAfter(until) }
            val names = known.mapTo(HashSet()) { it.partyName }
            val risen = unknown.filter { it.partyName in dearer }.mapTo(HashSet()) { it.partyName }
            // Whether the new price is in the statement already cannot be told apart here.
            val unsure = dearer.filterTo(HashSet()) { it in risen || it !in names }
            return Household(known.sorted(), subscriptions, dearer - unsure, emptySet(), alsoLost + missing, unsure)
        }
        return Household(entries.sorted(), subscriptions, dearer, missing, alsoLost)
    }

    @Test
    fun `most of what the monitor says is true`() {
        val dearer = Score("dearer")
        val missing = Score("missing")
        repeat(400) { seed ->
            val household = household(Random(seed), seed)
            val regular = regularPayments(household.entries, household.subscriptions, emptyList(), TODAY, TODAY.plusDays(90))
            val data = paymentMonitor(regular, household.subscriptions, emptySet(), CZK)
            dearer.add(data.dearer.mapTo(HashSet()) { it.name }, household.dearer, household.alsoDearer)
            missing.add(data.missing.mapTo(HashSet()) { it.name }, household.missing, household.alsoLost)
        }
        assertTrue(dearer.precision > 0.97 && dearer.recall > 0.9, "$dearer")
        assertTrue(missing.precision > 0.96 && missing.recall > 0.95, "$missing")
    }
}
