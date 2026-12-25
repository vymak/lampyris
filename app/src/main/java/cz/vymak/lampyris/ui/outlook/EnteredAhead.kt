package cz.vymak.lampyris.ui.outlook

import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.matching.simplifyParty
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.amountIn
import cz.vymak.lampyris.ui.regular.DAYS_IN_MONTH
import cz.vymak.lampyris.ui.regular.DueDate
import cz.vymak.lampyris.ui.regular.Fit
import cz.vymak.lampyris.ui.regular.LOOSE_FIT
import cz.vymak.lampyris.ui.regular.RegularPayment
import cz.vymak.lampyris.ui.regular.RegularSource
import cz.vymak.lampyris.ui.regular.SAME_PRICE_DISTANCE
import cz.vymak.lampyris.ui.regular.UNKNOWN_PRICE
import cz.vymak.lampyris.ui.regular.pair
import cz.vymak.lampyris.ui.regular.priceDistance
import cz.vymak.lampyris.ui.regular.samePrice
import cz.vymak.lampyris.ui.regular.stepDays
import cz.vymak.lampyris.ui.regular.textKey
import java.math.BigDecimal
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * Which regular payments the user has entered ahead already, so that the outlook counts them once. Pure; the rules are in
 * docs/OUTLOOK_NOTES.md, section 4.
 */

/** A payment entered ahead this close to a regular date is that payment; see [distanceTo] for one that is further. */
private const val PLANNED_DAYS = 5L

/** No payment entered ahead is further from its date, whatever it costs. */
private const val MOST_DAYS = LOOSE_FIT * DAYS_IN_MONTH

/** Called otherwise, it is that payment up to so many times more or less: a bonus from the employer is not the salary. */
private val OTHER_NAME_STEP = BigDecimal("1.35")

private fun wordsIn(text: String): Set<String> = text.split(' ').toSet()

/** What each month is called in the name of a payment ("Mzda za leden", "Lednová výplata"), without diacritics and endings. */
private val MONTHS: Map<String, Int> = listOf(
    "leden ledna lednu lednov january", "unor unora unoru unorov february", "brezen brezna breznu breznov march", "duben dubna dubnu dubnov april",
    "kveten kvetna kvetnu kvetnov may", "cerven cervna cervnu cervnov june", "cervenec cervence cervenci cervencov july", "srpen srpna srpnu srpnov august",
    "zari zarijov september", "rijen rijna rijnu rijnov october", "listopad listopadu listopadov november", "prosinec prosince prosinci prosincov december",
).flatMapIndexed { index, names -> wordsIn(names).map { it to index + 1 } }.toMap()
private val MONTH_ENDING = Regex("ov(a|e|y|ou|eho|emu)$")

private fun monthNamed(word: String): Int? = MONTHS[word.replace(MONTH_ENDING, "ov")]

/** The other words that only say for which month a payment is; a Roman numeral does too ("Mzda XII/2026"). */
private val MONTH_WORDS = wordsIn("jan feb mar apr jun jul aug sep sept oct nov dec mesic month za na v ve for in")
private val ROMAN = Regex("[ivx]+")
private val MONTH_AND_YEAR = Regex("""(?<!\d)(0?[1-9]|1[0-2]) ?[/.] ?20\d\d""")
private val NUMBER = Regex("""\d+""")
private val YEAR = Regex("""20\d\d""")

/** An income called so is the wage, whatever the bank calls it; one of the others comes beside it ("13. plat"). */
private val WAGE = Regex("""\b(mzda|plat|vyplata|salary|wages?)\b""")
private const val THIRTEENTH_WAGE = """(1[34](th)?|trinact\w*|ctrnact\w*|thirteenth) (mzda|plat|vyplata|salary)\b"""
private val BESIDE_WAGE = Regex("""\b(odmen|bonus|premi|doplat|zaloh|$THIRTEENTH_WAGE)""")
private val THIRTEENTH = Regex("""\b$THIRTEENTH_WAGE""")
private val RENT = Regex("""najem|\b(bydleni|rent|housing)\b""")

/** What is paid beside the wage, the rent or another bill, by its [words]; see [comesBeside]. */
private enum class Extra(words: String) {
    THIRTEENTH("thirteenth"),
    BONUS("bonus bonusy bonusu bonuses premie premii"),
    REWARD("odmena odmeny odmenu"),
    SETTLEMENT("vyuctovani settlement"),
    ARREARS("nedoplatek nedoplatky arrears"),
    REST("doplatek doplatky"),
    ADVANCE("zaloha zalohy zalohu advance"),
    DEPOSIT("kauce kauci deposit"),
    ;

    val words: Set<String> = wordsIn(words)
}

/** The words that may stand by it: that it is no usual one, what a settlement or an advance is for, and those that say nothing. */
private val UNUSUAL = wordsIn(
    "rocni pololetni ctvrtletni kvartalni mimoradna mimoradne mimoradny vanocni letni annual yearly quarterly year end christmas extra special",
)
private val SERVICES = wordsIn(
    "sluzeb sluzby energii energie elektriny elektrinu plynu plyn vody vodu tepla teplo topeni services utilities energy electricity gas water heating",
)
private val PLAIN = wordsIn("a k ke z ze and of the from")

/** One [date] of a regular [payment]. */
internal class Due(val payment: RegularPayment, val date: DueDate)

/**
 * Those of [expected] that are entered [ahead] already. A transaction stands for the nearest one: the next date of a weekly
 * payment does not pay for the late one too, nor one contract at an insurance company for the other. Its parts may be payments of
 * several contracts, or one payment together.
 */
internal fun enteredAhead(expected: Map<RegularPayment, List<Due>>, ahead: List<HistoryEntry>): Set<Due> {
    if (ahead.isEmpty()) return emptySet()
    // What is linked to a subscription is for no other payment, and most dates of the subscription are without it already.
    val subscriptions = expected.keys.flatMapTo(HashSet()) { it.subscriptionIds }
    val transactions = ahead.groupBy { it.groupId }.values
    val fits = expected.values.flatten().flatMap { due ->
        val payment = due.payment
        transactions.flatMap { all ->
            val days = due.daysTo(all.first())
            val parts = if (days > MOST_DAYS) {
                emptyList()
            } else {
                all.filter { it.canBe(payment) && (it.subscriptionId !in subscriptions || (!payment.isSettled && it.subscriptionId in payment.subscriptionIds)) }
            }
            when {
                parts.isEmpty() -> emptyList()
                // The transaction the app has made for this very date, however the user has changed its amount.
                due.date.isMade && days == 0L -> listOf(Fit(due, parts.first(), 0.0))
                else -> {
                    val each = parts.map { it to payment.priceOff(listOf(it)) }
                    // A recurring transaction costs what all its payees get.
                    val options = if (each.any { it.second != null }) each else listOf(parts.first() to payment.priceOff(if (payment.source == RegularSource.RECURRENCE) all else parts))
                    options.mapNotNull { (entry, off) -> off?.let { due.distanceTo(entry, days, it) }?.let { Fit(due, entry, it) } }
                }
            }
        }
    }
    // Two parts of one transaction are never two dates of one payment.
    return pair(fits).entries.groupBy { (due, entry) -> due.payment to entry.groupId }.values
        .mapTo(HashSet()) { same -> same.minBy { (due, entry) -> due.daysTo(entry) }.key }
}

private fun Due.daysTo(entry: HistoryEntry): Long = abs(ChronoUnit.DAYS.between(entry.date, date.date))

/** Whether this payment, entered ahead, goes to the same one as [payment]. */
private fun HistoryEntry.canBe(payment: RegularPayment): Boolean = when {
    type != payment.type -> false
    subscriptionId != null && subscriptionId in payment.subscriptionIds -> true
    subscriptionId != null && payment.source == RegularSource.SUBSCRIPTION -> false
    type == TransactionType.TRANSFER -> sourceId == payment.sourceId && destinationId == payment.destinationId
    hasParty -> (partyId != null && partyId == payment.partyId) || sameParty(partyName, payment.partyName)
    // Every payment without a payee or payer is on the one cash account, so there it also has to be called the same.
    else -> partyId != null && partyId == payment.partyId &&
        (textKey(description) == textKey(payment.description.orEmpty()) || (payment.source == RegularSource.SUBSCRIPTION && sameParty(payment.name, description)))
}

/**
 * Whether two payments are called the same apart from the numbers and the month they are for: the salary of December is
 * "Mzda prosinec" and the one entered ahead "Mzda leden".
 */
private fun isSameName(a: String, b: String): Boolean {
    fun nameOf(text: String) = text.split(' ').filter { it !in MONTH_WORDS && !ROMAN.matches(it) && monthNamed(it) == null }
    val (x, y) = textKey(a) to textKey(b)
    return x.isNotEmpty() && y.isNotEmpty() && nameOf(x) == nameOf(y)
}

/** What the bank and the user call this payment; the name of what was only found is the other side. */
private val RegularPayment.names: List<String> get() = listOfNotNull(description, name.takeIf { source != RegularSource.FOUND })

/** Whether [entry] is called as this payment is by the bank or by the user, or it is a wage. */
private fun RegularPayment.isCalledLike(entry: HistoryEntry): Boolean {
    val isIncome = type == TransactionType.DEPOSIT
    val called = simplifyParty(entry.description)
    if (isIncome && BESIDE_WAGE.containsMatchIn(called) && !BESIDE_WAGE.containsMatchIn(simplifyParty(description))) return false
    return names.any { isSameName(it, entry.description) } || (isIncome && WAGE.containsMatchIn(called))
}

private fun wordsOf(text: String): List<String> = simplifyParty(text).replace(THIRTEENTH, "thirteenth").split(' ')

private fun extrasIn(text: String): Set<Extra> {
    val words = wordsOf(text)
    return Extra.entries.filterTo(HashSet()) { extra -> words.any { it in extra.words } }
}

/** The months [text] names: 2 for "Nájem únor" and "Nájem 2/2027". */
private fun monthsIn(text: String): Set<Int> =
    textKey(text).split(' ').mapNotNullTo(HashSet(), ::monthNamed) + MONTH_AND_YEAR.findAll(text).map { it.groupValues[1].toInt() }

/**
 * Whether [entry], for [amount], comes beside this payment for [price] from or to the same one. Only what is called nothing but
 * that, because with any other word it may well be this payment ("Nájem a doplatek", "Odměna z dohody", or the name of the payer),
 * and not when this one is called so too: to count the rent twice is worse than to miss a bonus.
 * - A 13th salary, a bonus and an unusual reward come beside any income, a plain reward only beside what is called a wage: from an
 *   agreement it is the wage. With a month and more money it is both at once ("January and a bonus").
 * - A deposit and the settlement for a year come beside any bill. Another settlement, arrears, and the rest or an advance for
 *   services do for another price beside the rent, and all but an advance beside an advance; elsewhere the bill itself is called so.
 */
private fun RegularPayment.comesBeside(entry: HistoryEntry, price: BigDecimal, amount: BigDecimal): Boolean {
    val extras = extrasIn(entry.description)
    if (extras.isEmpty()) return false
    val words = wordsOf(entry.description)
    val isOnlyThat = words.all { word ->
        Extra.entries.any { word in it.words } || word in UNUSUAL || word in SERVICES || word in PLAIN || word in MONTH_WORDS ||
            ROMAN.matches(word) || NUMBER.matches(word) || monthNamed(word) != null
    }
    val called = names + listOfNotNull(partyName)
    val usual = called.flatMapTo(HashSet(), ::extrasIn)
    if (!isOnlyThat || extras.any { it in usual }) return false
    val hasMonth = monthsIn(entry.description).isNotEmpty()
    val isUnusual = words.any { it in UNUSUAL || (!hasMonth && YEAR.matches(it)) }
    val isForServices = words.any { it in SERVICES }
    fun isCalled(pattern: Regex) = called.any { pattern.containsMatchIn(simplifyParty(it)) }
    if (type == TransactionType.DEPOSIT) {
        val isBonus = Extra.THIRTEENTH in extras || Extra.BONUS in extras || (Extra.REWARD in extras && (isUnusual || isCalled(WAGE)))
        return isBonus && !(hasMonth && amount > price && !samePrice(price, amount))
    }
    if (Extra.DEPOSIT in extras) return true
    if (hasMonth || samePrice(price, amount)) return false
    val isBill = Extra.SETTLEMENT in extras || Extra.ARREARS in extras || (Extra.REST in extras && isForServices)
    val isRent = isCalled(RENT)
    return (Extra.SETTLEMENT in extras && isUnusual) || (isBill && (isRent || Extra.ADVANCE in usual)) || (Extra.ADVANCE in extras && isForServices && isRent)
}

/**
 * How far [parts] of a transaction entered ahead are from what this payment costs, as a part of it; null when they are something
 * else: a bill for services is not the rent, though the landlord gets both, and see [comesBeside]. Another name asks for a nearer
 * price. An income may come with a bonus, however large, and what is linked or goes between two own accounts is known, whatever it is.
 */
private fun RegularPayment.priceOff(parts: List<HistoryEntry>): Double? {
    if (parts.any { it.subscriptionId != null && it.subscriptionId in subscriptionIds }) return 0.0
    // A price in another currency says nothing.
    val (price, amount) = listOf(currency, parts.first().currency).firstNotNullOfOrNull { currency ->
        val price = amountIn(currency) ?: return@firstNotNullOfOrNull null
        val own = parts.map { amountIn(currency, it.amount, it.currency, it.foreignAmount, it.foreignCurrency) ?: return@firstNotNullOfOrNull null }
        price to own.fold(BigDecimal.ZERO, BigDecimal::add)
    } ?: return UNKNOWN_PRICE
    val difference = if (price.signum() > 0) (amount - price).abs().toDouble() / price.toDouble() else 1.0
    if (type == TransactionType.TRANSFER) return minOf(difference, 1.0)
    if (parts.all { comesBeside(it, price, amount) }) return null
    if (type == TransactionType.DEPOSIT && price.signum() > 0 && amount > price) return difference
    val isNear = amount * OTHER_NAME_STEP >= price && amount <= price * OTHER_NAME_STEP
    return if (isNear || parts.any(::isCalledLike)) priceDistance(price, amount) else null
}

/**
 * How far [entry], entered ahead, is from this date, when they are so many [days] apart and the price is [off] by so much; null
 * when it is something else. More than a few days from it, it is that payment only when it is linked to it or called like it, and
 * nearer to this date than to the next one: a settlement or a bonus comes any time. The rent the bank calls a standing order is
 * known by its price and its month, and the one for the next month is not this one.
 */
private fun Due.distanceTo(entry: HistoryEntry, days: Long, off: Double): Double? {
    val distance = off + days / DAYS_IN_MONTH
    if (days <= PLANNED_DAYS) return distance
    val named = monthsIn(entry.description) - monthsIn(payment.description.orEmpty())
    val ahead = named.map { (it - date.dueOn.monthValue + 12) % 12 }
    // Paid early it may be nearer to the date before, but its name says the month.
    val step = stepDays(payment.perYear)
    val reach = if (0 in ahead && entry.date.isBefore(date.date)) step else step / 2
    if (distance > LOOSE_FIT || days > reach || ahead.any { it in 1..6 }) return null
    val isKnown = (entry.subscriptionId != null && entry.subscriptionId in payment.subscriptionIds) || payment.isCalledLike(entry) ||
        (payment.type == TransactionType.WITHDRAWAL && off <= SAME_PRICE_DISTANCE && named.isNotEmpty())
    return distance.takeIf { isKnown }
}
