package cz.vymak.lampyris.ui.editor

import android.app.Activity
import android.speech.RecognizerIntent
import androidx.annotation.StringRes
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.ParsedTransaction
import cz.vymak.lampyris.domain.ai.TransactionParseContext
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.ui.format.formatAmountPlain
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/*
 * Pure logic of "Zadat větou" in the transaction editor (no Compose; Android only for compile-time constants): the
 * names sent with the sentence, filling the form from a ParsedTransaction, the result card, the speech recognizer's
 * answer and the error messages. Undo restores the form the ViewModel kept from before the fill
 * ([withParsedSentence] never changes the form it is called on), exactly as for receipts.
 */

/**
 * Longest sentence sent to the AI: a typed one is short, but a text message or an e-mail shared from another app
 * (up to [cz.vymak.lampyris.files.SharedContent.MAX_TEXT_LENGTH] characters) must fit too.
 */
internal const val MAX_SENTENCE_LENGTH = 2000

/**
 * Language of the speech recognizer (IETF BCP 47): the UI language, for English the phone's own English variant
 * (en-GB, en-US, ...) when it has one. The AI reads Czech and English sentences either way.
 */
internal val SPEECH_LANGUAGE_TAG: String
    get() = when (AppTexts.language) {
        UiLanguage.CS -> "cs-CZ"
        UiLanguage.EN -> Locale.getDefault().takeIf { it.language == "en" && it.country.isNotEmpty() }
            ?.toLanguageTag() ?: "en-US"
    }

// ---- Context sent with the sentence ----

/** The user's own accounts a sentence may name: active asset and liability accounts, in the given order. */
internal fun ownSentenceAccounts(accounts: List<Account>): List<Account> =
    accounts.filter {
        it.active && it.name.isNotBlank() && (it.type == AccountType.ASSET || it.type == AccountType.LIABILITY)
    }.distinctBy { it.id }

/**
 * What is sent with the sentence (names only, per [TransactionParseContext]). [ownAccounts] are the active own
 * accounts ([ownSentenceAccounts]); the default account is the first of [preferredAccountIds] that is one of them
 * (the account already in the form, then the default account from the settings).
 */
internal fun sentenceParseContext(
    today: LocalDate,
    ownAccounts: List<Account>,
    categories: List<String>,
    budgets: List<Suggestion>,
    preferredAccountIds: List<String?>,
    currencyCode: String?,
): TransactionParseContext {
    val default = preferredAccountIds.firstNotNullOfOrNull { id -> id?.let { ownAccounts.firstOrNull { it.id == id } } }
    return TransactionParseContext(
        today = today,
        accounts = ownAccounts.map { it.name }.cleanNames(),
        categories = categories.cleanNames(),
        budgets = budgets.filter { it.id != null }.map { it.name }.cleanNames(),
        defaultAccount = default?.name?.trim()?.ifEmpty { null },
        currencyCode = currencyCode?.trim()?.ifEmpty { null },
    )
}

private fun List<String>.cleanNames(): List<String> = map { it.trim() }.filter { it.isNotEmpty() }.distinct()

// ---- Filling the form ----

/** The editor type of the AI's "withdrawal" / "deposit" / "transfer"; null when missing or anything else. */
internal fun parsedTransactionType(type: String?): TransactionType? =
    TransactionType.fromApi(type).takeIf { it in EDITABLE_TYPES }

/** The own account named [name] (exactly, else ignoring case), or null. */
internal fun matchOwnAccount(name: String?, accounts: List<AccountField>): AccountField? =
    name?.let { accounts.matching(it) { account -> account.text } }

/** Tags the AI proposed, split into existing ones ([kept], with their stored spelling) and unknown ones ([skipped]). */
internal data class SentenceTags(val kept: List<String>, val skipped: List<String>)

/**
 * Keeps only the proposed tags that already exist in [existing] (exactly, else ignoring case, with the existing
 * spelling). Unknown tags are skipped: Firefly III would create them on save without the user noticing.
 */
internal fun matchSentenceTags(proposed: List<String>, existing: Collection<String>): SentenceTags {
    val kept = ArrayList<String>()
    val skipped = ArrayList<String>()
    for (tag in proposed.map { it.trim() }.filter { it.isNotEmpty() }) {
        val match = existing.matching(tag) { it }
        if (match != null) {
            if (kept.none { it.equals(match, ignoreCase = true) }) kept += match
        } else if (skipped.none { it.equals(tag, ignoreCase = true) }) {
            skipped += tag
        }
    }
    return SentenceTags(kept, skipped)
}

/**
 * The form after a sentence was read. Switches the type first ([withType] clears what does not fit), then fills:
 * the own account(s) resolved by name from [ownAccounts] (withdrawal: source; deposit: destination, which the AI may
 * also return as its source; transfer: source and destination, the destination only when it can receive a transfer
 * from the source), the date (the time of day stays), and in the first split the amount (in the own account's
 * currency, else [fallbackCurrency]; an amount in another currency named by the sentence goes into the foreign amount
 * and the amount is left empty), the description (else the counterparty's name), the counterparty
 * (withdrawal destination, deposit source; a picked account of the wrong type is used by name only; for a transfer
 * between an account and a liability, which becomes one of these two, the liability, see [loanPaymentOf]), the category
 * (only a name from [categories]), the budget (withdrawals only, a name from [budgets]) and the [tags] (already
 * matched to existing ones). Values the sentence does not have leave the form as it was.
 */
internal fun EditorForm.withParsedSentence(
    parsed: ParsedTransaction,
    ownAccounts: List<AccountField>,
    counterparty: AccountField?,
    categories: Collection<String>,
    budgets: List<Suggestion>,
    tags: List<String>,
    fallbackCurrency: Currency?,
): EditorForm {
    if (!isFullyEditable) return this
    val loanPayment = loanPaymentOf(parsed, ownAccounts)
    val typed = (loanPayment?.first ?: parsedTransactionType(parsed.type))?.let { withType(it) } ?: this
    val type = typed.type
    var asset = typed.asset
    var destination = typed.destination
    when (type) {
        TransactionType.WITHDRAWAL -> matchOwnAccount(parsed.sourceAccount, ownAccounts)?.let { asset = it }
        TransactionType.DEPOSIT -> {
            val own = matchOwnAccount(parsed.destinationAccount, ownAccounts)
                ?: matchOwnAccount(parsed.sourceAccount, ownAccounts)
            if (own != null) asset = own
        }
        TransactionType.TRANSFER -> {
            matchOwnAccount(parsed.sourceAccount, ownAccounts)?.let { asset = it }
            matchOwnAccount(parsed.destinationAccount, ownAccounts)?.let { destination = it }
            // Same account twice, or one that no longer goes with the source: the user picks the destination.
            if (!isTransferCompatible(asset, destination)) destination = AccountField()
        }
        else -> Unit
    }

    val first = typed.splits.first()
    val currency = asset.currency ?: fallbackCurrency
    val amount = parsed.amount?.abs()?.takeIf { it.signum() > 0 }
    // "oběd 20 eur z ČSOB" on a CZK account: the 20 is not a CZK amount. It goes into the foreign amount (for a
    // transfer or a loan only when it is the other account's currency) and the amount stays empty, so saving asks for it.
    val otherCurrency = receiptCurrencyMismatch(parsed.currencyCode, currency?.code)
    val counterpartyType = receiptCounterpartyType(type)
    val fitting = loanPayment?.second ?: if (counterpartyType != null) fittingCounterparty(counterparty, counterpartyType) else null
    val asked = typed.copy(asset = asset, destination = destination)
        .otherOwnCurrency(first.copy(counterparty = fitting ?: first.counterparty))
    val foreign = sentenceForeignAmount(type, otherCurrency, amount, asked)
    val description = parsed.description?.trim()?.ifEmpty { null }
        ?: fitting?.text?.trim()?.ifEmpty { null }
        ?: parsed.counterparty?.trim()?.ifEmpty { null }
    val category = parsed.category?.let { name -> categories.matching(name) { it } }
    val budget = if (type == TransactionType.WITHDRAWAL) {
        parsed.budget?.let { name -> budgets.filter { it.id != null }.matching(name) { it.name } }
    } else {
        null
    }
    val counted = first.withFilledAmount(
        when {
            amount != null && otherCurrency != null -> ""
            amount != null -> formatAmountPlain(amount, currency?.decimals ?: 2)
            else -> first.amount
        },
    )
    val filled = counted.copy(
        replaced = null,
        foreignAmount = foreign?.amount ?: counted.foreignAmount,
        foreignCurrencyCode = foreign?.currencyCode ?: counted.foreignCurrencyCode,
        knownForeignCurrency = if (foreign != null) foreign.currency else counted.knownForeignCurrency,
        description = description ?: first.description,
        counterparty = fitting ?: first.counterparty,
        category = category ?: first.category,
        budgetId = if (budget != null) budget.id else first.budgetId,
        budgetName = if (budget != null) budget.name else first.budgetName,
        tags = mergeTags(first.tags, tags),
    )
    return typed.copy(
        asset = asset,
        destination = destination,
        date = parsed.date ?: date,
        dateChosen = dateChosen || parsed.date != null,
        splits = listOf(filled) + typed.splits.drop(1),
    ).withoutLeftForeignAmounts(this)
}

/**
 * "Transferred 12 000 to the mortgage": for the AI a transfer between two accounts of mine, but there is none between an
 * account and a liability. Paying one off is a withdrawal, borrowing a deposit: the type and the liability, which is the
 * counterparty then. Null for every other sentence.
 */
private fun EditorForm.loanPaymentOf(parsed: ParsedTransaction, ownAccounts: List<AccountField>): Pair<TransactionType, AccountField>? {
    if ((parsedTransactionType(parsed.type) ?: type) != TransactionType.TRANSFER) return null
    val source = matchOwnAccount(parsed.sourceAccount, ownAccounts) ?: asset
    val destination = matchOwnAccount(parsed.destinationAccount, ownAccounts) ?: return null
    return when {
        destination.isLiability && !source.isLiability -> TransactionType.WITHDRAWAL to destination
        source.isLiability && !destination.isLiability -> TransactionType.DEPOSIT to source
        else -> null
    }
}

/** The foreign amount a sentence in another currency fills: the formatted amount, its code and known currency. */
private class SentenceForeign(val amount: String, val currencyCode: String, val currency: Currency?)

/**
 * The foreign amount for a sentence amount in [otherCurrency] (null = the account's currency): withdrawals and
 * deposits take any currency; between two accounts of mine only the other one's when they differ ([asked], see
 * [otherOwnCurrency]; Firefly III's foreign amount of a transfer is the destination amount). Null when nothing can be
 * filled.
 */
private fun sentenceForeignAmount(
    type: TransactionType,
    otherCurrency: String?,
    amount: BigDecimal?,
    asked: Currency?,
): SentenceForeign? = when {
    otherCurrency == null || amount == null -> null
    asked != null -> SentenceForeign(formatAmountPlain(amount, asked.decimals), asked.code, asked)
        .takeIf { asked.code.equals(otherCurrency, ignoreCase = true) }
    type == TransactionType.TRANSFER -> null
    else -> SentenceForeign(formatAmountPlain(amount, 2), otherCurrency, null)
}

/** Fields [withParsedSentence] can change; their server errors are dropped after a fill. */
internal fun sentenceFilledFields(splitKey: Long): Set<FieldKey> = setOf(
    FieldKey(EditorField.ASSET),
    FieldKey(EditorField.DESTINATION),
    FieldKey(EditorField.DATE),
    FieldKey(EditorField.AMOUNT, splitKey),
    FieldKey(EditorField.DESCRIPTION, splitKey),
    FieldKey(EditorField.COUNTERPARTY, splitKey),
    FieldKey(EditorField.CATEGORY, splitKey),
    FieldKey(EditorField.BUDGET, splitKey),
    FieldKey(EditorField.TAGS, splitKey),
    // A type switch can drop the foreign amount as well.
    FieldKey(EditorField.FOREIGN_AMOUNT, splitKey),
    FieldKey(EditorField.FOREIGN_CURRENCY, splitKey),
)

/**
 * What the result card shows after a sentence was applied to [form] ([skippedTags]: unknown tags left out). A
 * currency named in the sentence is compared with the currency of the form's own account (else [fallbackCurrency],
 * as in [withParsedSentence]); [ReceiptResult.foreignFilled] says whether the amount went into the foreign amount.
 */
internal fun sentenceResultOf(
    parsed: ParsedTransaction,
    skippedTags: List<String>,
    form: EditorForm,
    fallbackCurrency: Currency?,
): ReceiptResult {
    val accountCurrency = (form.asset.currency ?: fallbackCurrency)?.code
    val otherCurrency = receiptCurrencyMismatch(parsed.currencyCode, accountCurrency)
    val first = form.splits.first()
    return ReceiptResult(
        warnings = parsed.warnings.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        receiptCurrency = otherCurrency,
        accountCurrency = accountCurrency.takeIf { otherCurrency != null },
        source = AiFillSource.SENTENCE,
        skippedTags = skippedTags,
        foreignFilled = otherCurrency != null && first.foreignAmount.isNotBlank() &&
            first.foreignCurrencyCode.equals(otherCurrency, ignoreCase = true),
    )
}

// ---- Speech recognizer ----

/** The answer of the speech recognizer ([RecognizerIntent.ACTION_RECOGNIZE_SPEECH]). */
internal sealed interface VoiceInput {
    /** The best transcript; it goes into the text field, never straight to the AI. */
    data class Text(val text: String) : VoiceInput

    /** The user backed out (some recognizers also report errors this way): nothing is shown. */
    data object Cancelled : VoiceInput

    data class Failed(@StringRes val message: Int) : VoiceInput
}

/** Maps the recognizer's result code and `EXTRA_RESULTS` (best first) to what the editor does. */
internal fun voiceInputOf(resultCode: Int, results: List<String>?): VoiceInput = when (resultCode) {
    Activity.RESULT_OK -> results.orEmpty().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        ?.let { VoiceInput.Text(it) }
        ?: VoiceInput.Failed(R.string.editor_voice_no_match)
    Activity.RESULT_CANCELED -> VoiceInput.Cancelled
    RecognizerIntent.RESULT_NO_MATCH -> VoiceInput.Failed(R.string.editor_voice_no_match)
    RecognizerIntent.RESULT_NETWORK_ERROR -> VoiceInput.Failed(R.string.editor_voice_network)
    RecognizerIntent.RESULT_AUDIO_ERROR -> VoiceInput.Failed(R.string.editor_voice_audio)
    else -> VoiceInput.Failed(R.string.editor_voice_failed)
}

// ---- Messages ----

/**
 * The message for a failed sentence fill. Key, quota, model, network, server and storage problems read the
 * same as for receipts; the rest speaks of the sentence.
 */
internal fun sentenceErrorMessage(error: Throwable): EditorEvent.Message = when (error) {
    is AiException.NotConfigured -> EditorEvent.Message(R.string.editor_sentence_error_not_configured, long = true)
    is AiException.Blocked -> EditorEvent.Message(R.string.editor_sentence_error_blocked, long = true)
    // The repository's reason (UI language; truncated or malformed answer) says more than a generic text.
    is AiException.Unreadable -> error.message?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { EditorEvent.Message(R.string.editor_receipt_error_unreadable_detail, long = true, args = listOf(it)) }
        ?: EditorEvent.Message(R.string.editor_sentence_error_unreadable, long = true)
    is AiException -> receiptErrorMessage(error)
    else -> EditorEvent.Message(R.string.editor_sentence_error_generic, long = true)
}
