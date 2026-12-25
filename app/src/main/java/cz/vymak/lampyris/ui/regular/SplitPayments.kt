package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.insights.sameAs
import java.math.BigDecimal

/*
 * One payment may be entered as several splits of one transaction: a rent and its services, the principal and the interest of a
 * mortgage. Pure; the rules are in docs/OUTLOOK_NOTES.md, section 2.
 */

/**
 * These entries (sorted by date) by whole payments: the splits of one transaction linked to one subscription whatever their
 * payee, the others when they have the same one. They stay apart
 * - when they are incomes, because a salary and a bonus are two kinds of them;
 * - when one of them alone costs what the payment before did (of the first one the next) and all of them cost something only
 *   this once: a phone bought with the monthly bill is no new price of the bill, and no payment of its subscription either;
 * - when they are contracts paid at once, which [areContracts] says of the splits nobody has linked and all of them together.
 * [completed]: splits known to be parts of the payment they are linked to, however much it costs ([withAllParts]).
 */
internal fun List<HistoryEntry>.asPayments(
    completed: Set<String> = emptySet(),
    areContracts: (List<HistoryEntry>, HistoryEntry) -> Boolean,
): List<HistoryEntry> {
    val split = groupingBy { it.groupId }.eachCount().filterValues { it > 1 }.keys
    if (split.isEmpty()) return this
    val payments = filter { it.type != TransactionType.DEPOSIT }
    val withSplits = payments.filter { it.groupId in split }.mapTo(HashSet()) { it.who() }
    val changed = HashMap<String, HistoryEntry>()
    val gone = HashSet<String>()
    for (ofOne in payments.filter { it.who() in withSplits }.groupBy { it.who() }.values) {
        val groups = ofOne.groupBy { it.groupId }.values.toList()
        var before: BigDecimal? = null
        groups.forEachIndexed { index, splits ->
            val together = splits.together()
            val usual = before ?: groups.getOrNull(index + 1)?.total()
            fun isUsual(entry: HistoryEntry) = usual != null && samePrice(usual, entry.amount)
            val repeats = listOfNotNull(groups.getOrNull(index - 1), groups.getOrNull(index + 1)).any { it.size > 1 && samePrice(it.total(), together.amount) }
            if (splits.size == 1) {
                before = together.amount
            } else if (together.subscriptionId == null && areContracts(splits, together)) {
                before = null
            } else if (splits.any(::isUsual) && !isUsual(together) && !repeats && splits.none { it.journalId in completed }) {
                before = usual
                splits.filter { it.subscriptionId != null && !isUsual(it) }.forEach { changed[it.journalId] = it.copy(subscriptionId = null) }
            } else {
                before = together.amount
                changed[splits.first().journalId] = together
                splits.drop(1).mapTo(gone) { it.journalId }
            }
        }
    }
    return mapNotNull { if (it.journalId in gone) null else changed[it.journalId] ?: it }
}

/** Every price from [min] to [max], or as good as one of them ([samePrice]). */
internal fun aboutPrice(min: BigDecimal, max: BigDecimal): ClosedRange<BigDecimal> = min * BigDecimal("0.98")..max * BigDecimal("1.02")

/** Splits of one transaction with the same one are one payment. */
private fun HistoryEntry.who(): List<Any?> = listOf(
    type, currency.code.uppercase(), ownAccountId, subscriptionId,
    if (subscriptionId != null && type == TransactionType.WITHDRAWAL) null else partyId ?: partyName,
)

/** The payment these splits make: called like the largest one and known by the last one. */
private fun List<HistoryEntry>.together(): HistoryEntry {
    if (size == 1) return first()
    val foreign = first().foreignCurrency?.takeIf { currency -> all { it.foreignAmount != null && it.foreignCurrency?.sameAs(currency) == true } }
    return maxBy { it.amount }.copy(
        journalId = last().journalId,
        amount = total(),
        foreignAmount = if (foreign == null) null else fold(BigDecimal.ZERO) { sum, one -> sum + (one.foreignAmount ?: BigDecimal.ZERO) },
        foreignCurrency = foreign,
        parts = this,
    )
}
