package cz.vymak.lampyris.ui.history

import cz.vymak.lampyris.domain.matching.isCashAccountName
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.editor.isLiabilityType
import cz.vymak.lampyris.ui.insights.sameAs
import java.math.BigDecimal
import java.time.LocalDate

/*
 * Single payments of the transaction history, for the calculations of the payment monitor, the emergency fund, the
 * balance outlook and the year in review. Pure; the rules are in docs/OUTLOOK_NOTES.md, section 1.
 */

/** One split on the day of its group, or several of them that are one payment ([parts]). [amount] is positive. */
data class HistoryEntry(
    val date: LocalDate,
    val type: TransactionType,
    val amount: BigDecimal,
    val currency: Currency,
    val description: String,
    val journalId: String,
    val groupId: String,
    val foreignAmount: BigDecimal? = null,
    val foreignCurrency: Currency? = null,
    val sourceId: String? = null,
    val sourceName: String? = null,
    val destinationId: String? = null,
    val destinationName: String? = null,
    val categoryId: String? = null,
    val categoryName: String? = null,
    val subscriptionId: String? = null,
    /** The splits this payment is put together of; empty for a single one. */
    val parts: List<HistoryEntry> = emptyList(),
    /** What it counts for in the sums, when the server converts them to the primary currency. */
    val inPrimary: Money? = null,
    /** It was only bought or paid with a bill, so it has no rhythm. */
    val isBought: Boolean = false,
    /** The money comes from a loan, a debt or a mortgage, or it goes there. */
    val isFromLiability: Boolean = false,
    val isToLiability: Boolean = false,
) {
    /** The entries of the history behind this payment. */
    val splits: List<HistoryEntry> get() = parts.ifEmpty { listOf(this) }
    val journalIds: List<String> get() = splits.map { it.journalId }

    /** Who was paid, or who paid: the source of a deposit, else the destination. */
    val partyId: String? get() = if (type == TransactionType.DEPOSIT) sourceId else destinationId
    val partyName: String? get() = if (type == TransactionType.DEPOSIT) sourceName else destinationName

    /** The user's own account of the payment (of a transfer the one the money left). */
    val ownAccountId: String? get() = if (type == TransactionType.DEPOSIT) destinationId else sourceId

    /** A party with a name of its own: not the cash account. */
    val hasParty: Boolean get() = !partyName.isNullOrBlank() && !isCashAccountName(partyName)
}

/** The splits of [groups], oldest first. */
internal fun entriesOf(groups: List<TransactionGroup>): List<HistoryEntry> = groups
    .flatMap { group ->
        val date = group.date.toLocalDate()
        group.splits.map { split ->
            HistoryEntry(
                date = date,
                type = split.type,
                amount = split.amount.abs(),
                currency = split.currency,
                description = split.description,
                journalId = split.journalId,
                groupId = group.id,
                foreignAmount = split.foreignAmount?.abs(),
                foreignCurrency = split.foreignCurrency,
                sourceId = split.sourceId,
                sourceName = split.sourceName,
                destinationId = split.destinationId,
                destinationName = split.destinationName,
                categoryId = split.categoryId,
                categoryName = split.categoryName,
                subscriptionId = split.subscriptionId?.takeIf { it.isNotBlank() },
                inPrimary = split.inPrimary,
                isFromLiability = isLiabilityType(split.sourceType),
                isToLiability = isLiabilityType(split.destinationType),
            )
        }
    }
    .sortedBy { it.date }

/** The amount of a payment in [currency]: its own, else the foreign one, else null. */
internal fun amountIn(
    currency: Currency,
    amount: BigDecimal,
    own: Currency,
    foreignAmount: BigDecimal?,
    foreign: Currency?,
): BigDecimal? = when {
    own.sameAs(currency) -> amount
    foreignAmount != null && foreign != null && foreign.sameAs(currency) -> foreignAmount
    else -> null
}

/** What this payment did to the balance of [accounts] together, in [currency]. */
internal fun HistoryEntry.effect(accounts: Set<String>, currency: Currency): BigDecimal {
    val value = amountIn(currency, amount, this.currency, foreignAmount, foreignCurrency) ?: return BigDecimal.ZERO
    var effect = BigDecimal.ZERO
    if (sourceId in accounts) effect -= value
    if (destinationId in accounts) effect += value
    return effect
}
