package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.format.formatAmountPlain
import java.io.IOException
import java.util.Locale

/*
 * Pure logic of receipt scanning in the transaction editor (no Android, no Compose): filling the form from a
 * ReceiptScan, the counterparty match, the currency check and the Czech messages for scan errors. Undo restores the
 * form the ViewModel kept from before the scan ([withReceipt] never changes the form it is called on).
 */

// ---- Filling the form ----

/**
 * API display type of the counterparty a receipt merchant becomes: the destination (expense account) of a
 * withdrawal, the source (revenue account) of a deposit; null for types without a counterparty.
 */
internal fun receiptCounterpartyType(type: TransactionType): String? = when (type) {
    TransactionType.WITHDRAWAL -> API_TYPE_EXPENSE
    TransactionType.DEPOSIT -> API_TYPE_REVENUE
    else -> null
}

/**
 * The counterparty for [merchant]: an existing account from [suggestions] whose name equals the merchant (exactly,
 * else ignoring case) with its id, otherwise the merchant as free text (the server finds or creates the account).
 * Null when there is no merchant.
 */
internal fun receiptCounterparty(merchant: String?, suggestions: List<AccountSuggestion>): AccountField? {
    val name = merchant?.trim()?.ifEmpty { null } ?: return null
    val match = suggestions.firstOrNull { it.name.trim() == name }
        ?: suggestions.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }
    return match?.toAccountField() ?: AccountField(text = name)
}

/**
 * [counterparty] as it can be used in a form whose counterparty is of [counterpartyType]: a picked account of another
 * type (the form's type was switched meanwhile) only by its name. Null when there is no counterparty.
 */
internal fun fittingCounterparty(counterparty: AccountField?, counterpartyType: String?): AccountField? = when {
    counterparty == null || counterparty.isBlank -> null
    counterparty.type == null || counterparty.type.equals(counterpartyType, ignoreCase = true) -> counterparty
    else -> AccountField(text = counterparty.text)
}

/**
 * The form after a receipt was read. Fills the first split (the only one of a simple transaction): amount = total,
 * description = the scan's description or the merchant, counterparty (withdrawal destination, deposit source),
 * category, and the receipt items appended to the notes. The date becomes the receipt date; the time of day stays.
 * Values the receipt does not have leave the form as it was. [amountDecimals] are the transaction currency's.
 * A picked [counterparty] of another account type than the form's type needs (the type was switched while the
 * receipt was read) is used by name only.
 */
internal fun EditorForm.withReceipt(
    scan: ReceiptScan,
    counterparty: AccountField?,
    amountDecimals: Int,
): EditorForm {
    val first = splits.first()
    val total = scan.total?.abs()?.takeIf { it.signum() > 0 }
    val description = scan.description?.trim()?.ifEmpty { null } ?: scan.merchant?.trim()?.ifEmpty { null }
    val counterpartyType = receiptCounterpartyType(type)
    val fitting = fittingCounterparty(counterparty, counterpartyType)
    val fillCounterparty = counterpartyType != null && fitting != null
    val filled = first.withFilledAmount(total?.let { formatAmountPlain(it, amountDecimals) } ?: first.amount).copy(
        replaced = null,
        description = description ?: first.description,
        counterparty = if (fillCounterparty) requireNotNull(fitting) else first.counterparty,
        category = scan.categoryName?.trim()?.ifEmpty { null } ?: first.category,
        notes = appendNotes(first.notes, scan.notes),
    )
    return copy(
        date = scan.date ?: date,
        dateChosen = dateChosen || scan.date != null,
        splits = listOf(filled) + splits.drop(1),
    ).withoutLeftForeignAmounts(this)
}

/**
 * [existing] notes plus [addition] after an empty line. Nothing is added when [addition] is blank or already part of
 * the notes (the same receipt read twice).
 */
internal fun appendNotes(existing: String, addition: String?): String {
    val add = addition?.trim().orEmpty()
    if (add.isEmpty()) return existing
    val current = existing.trimEnd()
    if (current.isEmpty()) return add
    if (current.contains(add)) return existing
    return "$current\n\n$add"
}

/** Fields [withReceipt] can change; their server errors are dropped after a scan. */
internal fun receiptFilledFields(splitKey: Long): Set<FieldKey> = setOf(
    FieldKey(EditorField.DATE),
    FieldKey(EditorField.AMOUNT, splitKey),
    FieldKey(EditorField.DESCRIPTION, splitKey),
    FieldKey(EditorField.COUNTERPARTY, splitKey),
    FieldKey(EditorField.CATEGORY, splitKey),
    FieldKey(EditorField.NOTES, splitKey),
)

/**
 * The receipt's currency code when it is a different currency than [accountCurrency] (the amount is not
 * converted, the user is warned). Null when they match or one of them is unknown.
 */
internal fun receiptCurrencyMismatch(receiptCurrency: String?, accountCurrency: String?): String? {
    val receipt = receiptCurrency?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 3 } ?: return null
    val account = accountCurrency?.trim()?.ifEmpty { null } ?: return null
    return if (receipt.equals(account, ignoreCase = true)) null else receipt
}

/** What the result card shows after [scan] was applied to a transaction in [accountCurrency]. */
internal fun receiptResultOf(scan: ReceiptScan, accountCurrency: String?): ReceiptResult = ReceiptResult(
    warnings = scan.warnings.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
    receiptCurrency = receiptCurrencyMismatch(scan.currencyCode, accountCurrency),
    accountCurrency = accountCurrency,
)

// ---- Messages ----

/** The Czech message for a failed receipt scan ([AiException] by type, unreadable photo, anything else). */
internal fun receiptErrorMessage(error: Throwable): EditorEvent.Message = when (error) {
    is AiException.NotConfigured -> EditorEvent.Message(R.string.editor_receipt_error_not_configured, long = true)
    is AiException.InvalidKey -> EditorEvent.Message(R.string.editor_receipt_error_invalid_key, long = true)
    is AiException.PermissionDenied -> EditorEvent.Message(R.string.editor_receipt_error_permission, long = true)
    is AiException.QuotaExceeded -> EditorEvent.Message(R.string.editor_receipt_error_quota, long = true)
    is AiException.ModelNotFound -> EditorEvent.Message(R.string.editor_receipt_error_model, long = true)
    is AiException.Blocked -> EditorEvent.Message(R.string.editor_receipt_error_blocked, long = true)
    // The repository's Czech reason (truncated answer, not a receipt, photo too large) says more than a generic text.
    is AiException.Unreadable -> error.message?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { EditorEvent.Message(R.string.editor_receipt_error_unreadable_detail, long = true, args = listOf(it)) }
        ?: EditorEvent.Message(R.string.editor_receipt_error_unreadable, long = true)
    is AiException.Network -> EditorEvent.Message(R.string.editor_receipt_error_network, long = true)
    is AiException.Server -> if (error.code > 0) {
        EditorEvent.Message(R.string.editor_receipt_error_server, long = true, args = listOf(error.code))
    } else {
        // Code 0: a 2xx answer that was not a Gemini response (e.g. a captive portal page), no HTTP error.
        EditorEvent.Message(R.string.editor_receipt_error_server_unknown, long = true)
    }
    is AiException.Storage -> EditorEvent.Message(R.string.editor_receipt_error_storage, long = true)
    is IOException, is SecurityException, is IllegalArgumentException ->
        EditorEvent.Message(R.string.editor_receipt_error_photo, long = true)
    else -> EditorEvent.Message(R.string.editor_receipt_error_generic, long = true)
}
