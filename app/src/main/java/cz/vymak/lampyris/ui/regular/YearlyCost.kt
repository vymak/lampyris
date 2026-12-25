package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.insights.sameAs
import java.math.BigDecimal
import java.math.MathContext

/** What regular payments cost a year; [omitted]: the currencies nobody can convert, which are left out. */
internal class YearlyCost(val cost: BigDecimal, val omitted: List<Currency>)

/**
 * What the regular withdrawals among [payments] cost a year in [currency]. What is bought on credit and the instalments that pay it
 * off are the same money, so of each debt only the larger of them counts.
 *
 * Those in other currencies count at the rate of the last of [entries] in them the server has converted, else of the largest
 * balance on one of [accounts]; without either they are left out.
 */
internal fun yearlyCost(
    payments: List<RegularPayment>,
    currency: Currency,
    entries: List<HistoryEntry> = emptyList(),
    accounts: List<Account> = emptyList(),
): YearlyCost {
    fun rateOf(from: Currency): BigDecimal? {
        if (from.sameAs(currency)) return BigDecimal.ONE
        val last = entries.lastOrNull { it.currency.sameAs(from) && it.amount.signum() > 0 && it.inPrimary?.currency?.sameAs(currency) == true }
        if (last?.inPrimary != null) return last.inPrimary.amount.divide(last.amount, MathContext.DECIMAL64)
        val largest = accounts.filter { it.currency.sameAs(from) && it.balance.signum() != 0 && it.balanceInPrimary != null }.maxByOrNull { it.balance.abs() }
        return largest?.balanceInPrimary?.divide(largest.balance, MathContext.DECIMAL64)
    }
    val costs = payments.filter { it.type == TransactionType.WITHDRAWAL }.map { payment -> payment to rateOf(payment.currency)?.let { payment.yearlyCost * it } }
    fun List<Pair<RegularPayment, BigDecimal?>>.total() = fold(BigDecimal.ZERO) { sum, (_, cost) -> sum + (cost ?: BigDecimal.ZERO) }
    val covered = costs.filter { it.first.isFromLiability }.map { it.first.sourceId }.distinct().flatMap { debt ->
        val bought = costs.filter { it.first.sourceId == debt }
        val instalments = costs.filter { it.first.destinationId == debt }
        // Without a rate nobody knows which is more.
        val isLess = instalments.all { it.second != null } && instalments.total() < bought.total()
        if (instalments.isEmpty()) emptyList() else if (isLess) instalments else bought
    }
    val counted = costs.filter { one -> covered.none { it === one } }
    return YearlyCost(counted.total(), counted.filter { it.second == null }.map { it.first.currency }.distinctBy { it.code.uppercase() }.sortedBy { it.code })
}
