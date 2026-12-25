package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.format.formatAmountPlain

/*
 * Filling the editor from a transaction template (pure; the ViewModel looks up what the template's ids point to).
 */

/**
 * A [template] with what its ids still point to on the server. [asset] is the own account, [other] the counterparty
 * (a picked account, or its name only when the account is gone) or the transfer destination, [category] the existing
 * category's name and [budget] the existing active budget; null = the template has none, or it no longer exists. Then
 * [missing] is true and the editor says so. A counterparty that is gone is kept by its name (the server creates it
 * again on save), so it counts as missing too.
 */
internal data class ResolvedTemplate(
    val template: TransactionTemplate,
    val asset: AccountField? = null,
    val other: AccountField? = null,
    val category: String? = null,
    val budget: Suggestion? = null,
    /** The template's tags that still exist; null = all of them (not checked). */
    val tags: List<String>? = null,
    val missing: Boolean = false,
)

/**
 * The form filled from [resolved]: the type, the own account (kept as it was when the template's is gone), the
 * counterparty or transfer destination, description, category, budget, tags and notes. The amount is filled only when
 * the field is still empty or holds what an earlier template filled in, and the template's currency is the own account's
 * ([primaryCurrency] until an account is known); an amount in another currency would be wrong. Date and time stay. Only
 * for a single split.
 */
internal fun EditorForm.withTemplate(resolved: ResolvedTemplate, primaryCurrency: Currency?): EditorForm {
    if (isSplit || !isFullyEditable) return this
    val template = resolved.template
    val typed = withType(template.type)
    val asset = resolved.asset ?: typed.asset
    val currency = asset.currency ?: primaryCurrency
    val before = typed.splits.first()
    // The amount of the previous template belongs to that payment, not to this one.
    val first = if (before.templateAmount != null && before.amount == before.templateAmount) before.withFilledAmount("") else before
    val amount = template.amount
        ?.takeIf { first.amount.isBlank() && currency != null && currency.code.equals(template.currencyCode, ignoreCase = true) }
        ?.let { formatAmountPlain(it, currency?.decimals ?: 2) }
    val transfer = template.type == TransactionType.TRANSFER
    val withdrawal = template.type == TransactionType.WITHDRAWAL
    val filled = (if (amount == null) first else first.withFilledAmount(amount).copy(templateAmount = amount)).copy(
        replaced = null,
        description = template.description.ifBlank { first.description },
        counterparty = if (transfer) AccountField() else resolved.other ?: AccountField(),
        category = resolved.category.orEmpty(),
        budgetId = if (withdrawal) resolved.budget?.id else null,
        budgetName = if (withdrawal) resolved.budget?.name else null,
        tags = resolved.tags ?: template.tags,
        tagInput = "",
        notes = template.notes.orEmpty(),
        subscriptionId = null,
        subscriptionName = null,
    )
    return typed.copy(
        asset = asset,
        destination = if (transfer) resolved.other ?: typed.destination else AccountField(),
        splits = listOf(filled),
    ).withoutLeftForeignAmounts(this)
}

/** Fields [withTemplate] can change; their server errors are dropped after it. */
internal fun templateFilledFields(splitKey: Long): Set<FieldKey> = setOf(
    FieldKey(EditorField.ASSET),
    FieldKey(EditorField.DESTINATION),
    FieldKey(EditorField.AMOUNT, splitKey),
    FieldKey(EditorField.DESCRIPTION, splitKey),
    FieldKey(EditorField.COUNTERPARTY, splitKey),
    FieldKey(EditorField.CATEGORY, splitKey),
    FieldKey(EditorField.BUDGET, splitKey),
    FieldKey(EditorField.SUBSCRIPTION, splitKey),
    FieldKey(EditorField.TAGS, splitKey),
    FieldKey(EditorField.NOTES, splitKey),
    FieldKey(EditorField.FOREIGN_AMOUNT, splitKey),
    FieldKey(EditorField.FOREIGN_CURRENCY, splitKey),
)
