package cz.vymak.lampyris.domain.model

import java.math.BigDecimal

/**
 * A saved transaction to enter again with one tap ("Šablona"), kept on the device per data source. It is made from an
 * existing transaction with one split; it can be renamed or deleted, not edited.
 *
 * [assetAccountId] is the own account: the source of a withdrawal or transfer, the destination of a deposit.
 * [otherAccountId] is the counterparty of a withdrawal (expense account) or deposit (revenue account) and the
 * destination of a transfer. [amount] is in [currencyCode], the currency of the own account; null = no amount.
 */
data class TransactionTemplate(
    val id: String,
    val name: String,
    val type: TransactionType,
    val amount: BigDecimal?,
    val currencyCode: String?,
    /** The currency's symbol ("Kč", "€") for showing the amount; null in templates saved without it. */
    val currencySymbol: String? = null,
    val description: String,
    val assetAccountId: String?,
    val assetAccountName: String?,
    val otherAccountId: String?,
    val otherAccountName: String?,
    val categoryName: String?,
    val budgetId: String?,
    val budgetName: String?,
    val tags: List<String>,
    val notes: String?,
) {
    companion object {
        /** At most this many templates per data source. */
        const val MAX_PER_SOURCE: Int = 30

        /** Longest template name. */
        const val MAX_NAME_LENGTH: Int = 60

        /** Types a template can have (the editor creates them). */
        val TYPES: List<TransactionType> =
            listOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)

        /**
         * A template of [group] named [name], or null when it cannot be one: a split transaction, or a type other than
         * withdrawal, deposit and transfer.
         */
        fun of(group: TransactionGroup, name: String, id: String): TransactionTemplate? {
            if (group.isSplit || group.type !in TYPES) return null
            val split = group.first
            val deposit = split.type == TransactionType.DEPOSIT
            return TransactionTemplate(
                id = id,
                name = name.trim().take(MAX_NAME_LENGTH).ifEmpty { split.description.take(MAX_NAME_LENGTH) },
                type = split.type,
                // The API sends 12 decimals; keep the currency's, so the amount shows as "851,00 Kč".
                amount = split.amount.takeIf { it.signum() > 0 }
                    ?.setScale(split.currency.decimals.coerceIn(0, 8), java.math.RoundingMode.HALF_UP),
                currencyCode = split.currency.code,
                currencySymbol = split.currency.symbol.takeIf { it.isNotBlank() },
                description = split.description,
                assetAccountId = if (deposit) split.destinationId else split.sourceId,
                assetAccountName = if (deposit) split.destinationName else split.sourceName,
                otherAccountId = if (deposit) split.sourceId else split.destinationId,
                otherAccountName = if (deposit) split.sourceName else split.destinationName,
                categoryName = split.categoryName?.takeIf { it.isNotBlank() },
                budgetId = split.budgetId?.takeIf { split.type == TransactionType.WITHDRAWAL && it.isNotBlank() },
                budgetName = split.budgetName?.takeIf { split.type == TransactionType.WITHDRAWAL },
                tags = split.tags,
                notes = split.notes?.takeIf { it.isNotBlank() },
            )
        }
    }
}
