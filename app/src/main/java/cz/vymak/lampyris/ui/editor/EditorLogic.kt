package cz.vymak.lampyris.ui.editor

import androidx.annotation.StringRes
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.StoredCurrencies
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.formatAmountPlain
import cz.vymak.lampyris.ui.format.decimalsOfCode
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.isAmountExpression
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/*
 * Pure editor logic (no Android, no Compose): building the form from a stored transaction, type changes,
 * validation, the TransactionDraft sent to the repository and the mapping of server validation errors to fields. Only
 * [autocompleteCounterparties] asks the repository.
 */

// ---- Parsing ----

/** Amount or calculation ("120+85,50") typed in a field of [currency] (more decimals for currencies that have them). */
internal fun parseAmountFor(text: String, currency: Currency?): BigDecimal? =
    evaluateAmount(text, maxFractionDigits = currency?.decimals ?: 2)

/** Tags typed into the tag input, split on commas. */
internal fun parseTagInput(text: String): List<String> =
    text.split(',').map { it.trim() }.filter { it.isNotEmpty() }

/** Adds [newTags] to [tags], skipping duplicates (case-insensitive, as tags differ only by case rarely on purpose). */
internal fun mergeTags(tags: List<String>, newTags: List<String>): List<String> {
    val result = tags.toMutableList()
    for (tag in newTags) {
        if (result.none { it.equals(tag, ignoreCase = true) }) result += tag
    }
    return result
}

/** Sum of the amounts that parse (the running total of a split transaction). */
internal fun EditorForm.total(currency: Currency?): BigDecimal =
    splits.fold(BigDecimal.ZERO) { acc, split ->
        val amount = parseAmountFor(split.amount, currency)
        if (amount != null && amount.signum() > 0) acc + amount else acc
    }

/**
 * A transfer between own accounts in different currencies needs the amount that arrives on the destination
 * (foreign amount in the destination currency); the server rejects it otherwise.
 */
internal val EditorForm.foreignRequired: Boolean
    get() {
        if (type != TransactionType.TRANSFER) return false
        val source = asset.currency ?: return false
        val target = destination.currency ?: return false
        return !source.code.equals(target.code, ignoreCase = true)
    }

/**
 * Currency of the other account of my own in [split] when it differs from the first one's: the destination of a
 * transfer, or a picked loan, debt or mortgage. The foreign amount must then be in it, or the transaction is refused.
 */
internal fun EditorForm.otherOwnCurrency(split: SplitForm): Currency? {
    if (type == TransactionType.TRANSFER) return destination.currency.takeIf { foreignRequired }
    if (!isFullyEditable) return null
    val own = asset.currency ?: return null
    val other = split.counterparty.takeIf { it.isLiability }?.currency ?: return null
    return other.takeUnless { it.code.equals(own.code, ignoreCase = true) }
}

/**
 * This form, changed from [before], without the foreign amounts that [otherOwnCurrency] had asked for and now does not,
 * or in another currency: with no currency beside it such an amount would block saving. What the change itself has filled
 * in stays.
 */
internal fun EditorForm.withoutLeftForeignAmounts(before: EditorForm): EditorForm = copy(
    splits = splits.map { split ->
        val old = before.splits.firstOrNull { it.key == split.key } ?: return@map split
        val asked = before.otherOwnCurrency(old) ?: return@map split
        val stillAsked = otherOwnCurrency(split)?.code.equals(asked.code, ignoreCase = true)
        val filled = split.foreignAmount != old.foreignAmount || split.foreignCurrencyCode != old.foreignCurrencyCode
        if (stillAsked || filled) split else split.copy(foreignAmount = "", foreignCurrencyCode = "", knownForeignCurrency = null)
    },
)

/**
 * Currency whose decimals the foreign amount of [split] is typed in: the other own account's between two currencies,
 * otherwise the stored foreign currency while the code is unchanged; null for a code the user typed.
 */
internal fun EditorForm.foreignCurrencyOf(split: SplitForm): Currency? =
    otherOwnCurrency(split)
        ?: split.knownForeignCurrency?.takeIf { it.code.equals(split.foreignCurrencyCode.trim(), ignoreCase = true) }

/** Decimals the foreign amount of [split] is read with: its currency's, else those usual for the typed code. */
internal fun EditorForm.foreignDecimalsOf(split: SplitForm): Int =
    foreignCurrencyOf(split)?.decimals ?: decimalsOfCode(split.foreignCurrencyCode)

/**
 * [foreignDecimalsOf] for the calculator; null until the currency is known, which comes after the amount in the form
 * (see [calculatorResult][cz.vymak.lampyris.ui.format.calculatorResult]).
 */
internal fun EditorForm.foreignCalculatorDecimalsOf(split: SplitForm): Int? =
    if (foreignCurrencyOf(split) == null && split.foreignCurrencyCode.isBlank()) null else foreignDecimalsOf(split)

/** The foreign amount of [split]; null when it is empty or malformed. */
internal fun EditorForm.foreignAmountOf(split: SplitForm): BigDecimal? =
    evaluateAmount(split.foreignAmount, maxFractionDigits = foreignDecimalsOf(split))

/**
 * [split] of this form for an own account in [currency]: a foreign amount in that currency is what the account pays, so it
 * becomes the amount (100 Kč with 4 € abroad, moved to the account in euros). Money from a liability keeps the amount of the
 * liability. When no account was picked before, only an empty amount waits for it (a receipt read before the account).
 */
private fun EditorForm.withAmountIn(split: SplitForm, currency: Currency?): SplitForm {
    val before = asset.currency
    if (before == null && split.amount.isNotBlank()) return split
    if (currency == null || before?.code.equals(currency.code, ignoreCase = true)) return split
    val foreign = otherOwnCurrency(split)?.code ?: split.foreignCurrencyCode.trim()
    if (split.foreignAmount.isBlank() || !foreign.equals(currency.code, ignoreCase = true)) return split
    if (type == TransactionType.DEPOSIT && split.counterparty.isLiability) return split
    val replaced = ReplacedAmount(
        filled = split.foreignAmount,
        currencyCode = before?.code,
        amount = split.amount,
        templateAmount = split.templateAmount,
        foreignAmount = split.foreignAmount,
        foreignCurrencyCode = foreign,
        knownForeignCurrency = split.knownForeignCurrency,
    )
    return split.copy(
        amount = split.foreignAmount,
        templateAmount = null,
        foreignAmount = "",
        foreignCurrencyCode = "",
        knownForeignCurrency = null,
        replaced = replaced,
    )
}

/**
 * [split] of this form for an own account in [currency], the one it had before [withAmountIn] took the foreign amount: what
 * that replaced comes back, unless something else is there by now (null). The foreign amount stays away when the other
 * account of my own was changed to one in another currency meanwhile.
 */
private fun EditorForm.withReplacedAmount(split: SplitForm, currency: Currency?): SplitForm? {
    val replaced = split.replaced ?: return null
    val isFormer = if (replaced.currencyCode == null) {
        // There was none: what the receipt says is no amount of an account in any other currency.
        !replaced.foreignCurrencyCode.equals(currency?.code, ignoreCase = true)
    } else {
        replaced.currencyCode.equals(currency?.code, ignoreCase = true)
    }
    if (!isFormer) return null
    if (split.amount != replaced.filled || split.foreignAmount.isNotBlank()) return null
    val other = if (type == TransactionType.TRANSFER) destination.currency else split.counterparty.takeIf { it.isLiability }?.currency
    val fits = other == null || other.code.equals(replaced.foreignCurrencyCode, ignoreCase = true)
    return split.copy(
        amount = replaced.amount,
        templateAmount = replaced.templateAmount,
        foreignAmount = if (fits) replaced.foreignAmount else "",
        foreignCurrencyCode = if (fits) replaced.foreignCurrencyCode else "",
        knownForeignCurrency = replaced.knownForeignCurrency.takeIf { fits },
        replaced = null,
    )
}

/** This form without what the picked accounts have replaced: the amounts are what they are now. */
internal fun EditorForm.withoutReplaced(): EditorForm = copy(splits = splits.map { it.copy(replaced = null) })

/** The own account picked in the sheet; a transfer destination that no longer fits is cleared. */
internal fun EditorForm.withPickedAccount(target: PickerTarget, field: AccountField): EditorForm = when (target) {
    PickerTarget.DESTINATION -> copy(destination = field)
    PickerTarget.ASSET -> copy(
        asset = field,
        destination = if (type == TransactionType.TRANSFER && !isTransferCompatible(field, destination)) AccountField() else destination,
        splits = splits.map { withReplacedAmount(it, field.currency) ?: withAmountIn(it, field.currency) },
    )
}.withoutLeftForeignAmounts(this)

/**
 * A transfer in the other direction. Between accounts in different currencies the amounts change places as well: each
 * belongs to its own account's currency.
 */
internal fun EditorForm.withSwappedAccounts(): EditorForm {
    if (type != TransactionType.TRANSFER) return this
    val swapped = copy(asset = destination, destination = asset)
    if (!foreignRequired) return swapped
    return swapped.copy(
        splits = splits.map { split ->
            split.copy(
                amount = split.foreignAmount,
                foreignAmount = split.amount,
                foreignCurrencyCode = asset.currency?.code.orEmpty(),
                knownForeignCurrency = asset.currency,
                replaced = null,
            )
        },
    )
}

/**
 * This split with a new [amount] filled in by the AI or a template. A foreign amount belongs to the amount it was entered
 * with: once that is replaced, it says nothing (a duplicated payment abroad, then another receipt).
 */
internal fun SplitForm.withFilledAmount(amount: String): SplitForm = if (amount == this.amount) {
    this
} else {
    copy(amount = amount, templateAmount = null, replaced = null, foreignAmount = "", foreignCurrencyCode = "", knownForeignCurrency = null)
}

// ---- Account helpers ----

/** Account type and liability type of an API display type, for icons and labels. */
internal fun accountKindOf(apiType: String?): Pair<AccountType, String?> = when (apiType?.trim()?.lowercase()) {
    "asset account", "default account" -> AccountType.ASSET to null
    "loan" -> AccountType.LIABILITY to "loan"
    "debt" -> AccountType.LIABILITY to "debt"
    "mortgage" -> AccountType.LIABILITY to "mortgage"
    "credit card" -> AccountType.LIABILITY to null
    "expense account", "beneficiary account" -> AccountType.EXPENSE to null
    "revenue account" -> AccountType.REVENUE to null
    "cash account" -> AccountType.CASH to null
    "initial balance account" -> AccountType.INITIAL_BALANCE to null
    "reconciliation account" -> AccountType.RECONCILIATION to null
    else -> AccountType.OTHER to null
}

/** API display type of a loaded account ("Asset account", "Loan", ...), or null for other types. */
internal fun Account.apiType(): String? = when (type) {
    AccountType.ASSET -> API_TYPE_ASSET
    AccountType.LIABILITY -> when (liabilityType?.lowercase()) {
        "loan" -> "Loan"
        "debt" -> "Debt"
        "mortgage" -> "Mortgage"
        else -> null
    }
    AccountType.EXPENSE -> API_TYPE_EXPENSE
    AccountType.REVENUE -> API_TYPE_REVENUE
    AccountType.CASH -> API_TYPE_CASH
    else -> null
}

internal fun Account.toAccountField(): AccountField = AccountField(
    text = name,
    id = id,
    type = apiType(),
    currency = currency,
    balance = balance,
)

internal fun AccountSuggestion.toAccountField(): AccountField = AccountField(
    text = name,
    id = id,
    type = type.ifBlank { null },
    currency = currency,
    balanceLabel = balanceLabel(),
)

internal fun SuggestionItem.toAccountField(): AccountField = AccountField(
    text = name,
    id = id,
    type = accountType,
    currency = currency,
)

/** The balance part of `name_with_balance` ("Běžný účet (1 234,00 Kč)" -> "1 234,00 Kč"), or null. */
internal fun AccountSuggestion.balanceLabel(): String? {
    val full = nameWithBalance?.trim() ?: return null
    val prefix = "$name ("
    if (!full.startsWith(prefix) || !full.endsWith(")")) return null
    return full.substring(prefix.length, full.length - 1).trim().ifEmpty { null }
}

/**
 * Destination types of a transfer from an account of [sourceType]: asset to asset, liability to liability (the
 * server rejects the other combinations). Unknown source: all own-account types.
 */
internal fun transferDestinationTypes(sourceType: String?): List<String> = when {
    sourceType == null -> API_OWN_ACCOUNT_TYPES
    sourceType.equals(API_TYPE_ASSET, ignoreCase = true) -> listOf(API_TYPE_ASSET)
    API_LIABILITY_TYPES.any { it.equals(sourceType, ignoreCase = true) } -> API_LIABILITY_TYPES
    else -> API_OWN_ACCOUNT_TYPES
}

/** Why the open account picker is empty; null while it offers something, or does not know yet. */
internal fun EditorUiState.emptyPicker(): EmptyPicker? {
    val picker = picker ?: return null
    val found = (picker.results as? LoadState.Success)?.data ?: return null
    return when {
        found.isNotEmpty() -> null
        // Results of a text the user has just deleted say nothing about all accounts.
        picker.query.isNotBlank() || picker.resultsQuery.isNotBlank() -> EmptyPicker.NO_MATCH
        picker.target == PickerTarget.DESTINATION && !form.asset.isBlank -> EmptyPicker.NO_OTHER_ACCOUNT
        else -> EmptyPicker.NO_ACCOUNT
    }
}

/** Whether the account is a loan, a debt or a mortgage (known only for a picked or stored account). */
internal val AccountField.isLiability: Boolean get() = isLiabilityType(type)

internal fun isLiabilityType(apiType: String?): Boolean = accountKindOf(apiType).first == AccountType.LIABILITY

/**
 * API types offered as the counterparty of a withdrawal or deposit: payees or payers, and my loans, debts and mortgages
 * (paying one off is a withdrawal, borrowing a deposit). Not next to another liability: there are only transfers
 * between two of them. Empty for the types without a counterparty.
 */
internal fun EditorForm.counterpartyTypes(): List<String> {
    val counterparty = receiptCounterpartyType(type) ?: return emptyList()
    return if (asset.isLiability) listOf(counterparty) else listOf(counterparty) + API_LIABILITY_TYPES
}

/**
 * The first [limit] of the [found] counterparties, payees or payers before liabilities. A few rows are kept for the
 * liabilities, or many payees would hide them.
 */
internal fun counterpartyRows(found: List<SuggestionItem>, limit: Int): List<SuggestionItem> {
    val (liabilities, others) = found.partition { isLiabilityType(it.accountType) }
    val last = liabilities.take(MAX_LIABILITY_ROWS)
    return others.take(limit - last.size) + last
}

private const val MAX_LIABILITY_ROWS = 3

/**
 * Why the picked counterparty of [split] does not go with the own account, null when it does. Between two liabilities
 * there are only transfers. A [server] takes money borrowed in another currency only with the amount in the currency of
 * the liability (docs/API_NOTES.md 3.4), but here it is in the own account's; the app's own ledger knows it like that.
 * A liability picked before the own account or the type changed may stop fitting: it stays and saving waits.
 */
@StringRes
internal fun EditorForm.counterpartyProblem(split: SplitForm, server: Boolean): Int? = when {
    type == TransactionType.TRANSFER || !isFullyEditable || !split.counterparty.isLiability -> null
    asset.isLiability -> R.string.editor_error_liability_pair
    server && type == TransactionType.DEPOSIT && otherOwnCurrency(split) != null -> R.string.editor_error_liability_currency
    else -> null
}

/**
 * Accounts of the [types] a counterparty can have. A [server] sorts them by type and sends the first 20, so many payees
 * would leave no room for the liabilities: they are asked for on their own and come last. If one of the two requests
 * fails, what the other one has found is still shown.
 */
internal suspend fun FireflyRepository.autocompleteCounterparties(
    query: String,
    types: List<String>,
    server: Boolean,
): List<AccountSuggestion> {
    val (liabilities, parties) = types.partition(::isLiabilityType)
    if (!server || liabilities.isEmpty() || parties.isEmpty()) return autocompleteAccounts(query, types)
    val answers = coroutineScope {
        listOf(parties, liabilities).map { part ->
            async {
                try {
                    Result.success(autocompleteAccounts(query, part))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure<List<AccountSuggestion>>(e)
                }
            }
        }.awaitAll()
    }
    val found = answers.flatMap { it.getOrDefault(emptyList()) }
    if (found.isEmpty()) answers.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
    return found
}

/** API types of the accounts the picker of [target] offers; none for a destination the form does not have. */
internal fun EditorForm.accountTypesFor(target: PickerTarget): List<String> = when (target) {
    PickerTarget.ASSET -> API_OWN_ACCOUNT_TYPES
    PickerTarget.DESTINATION -> if (type == TransactionType.TRANSFER) transferDestinationTypes(asset.type) else emptyList()
}

/** The types of a new account that can be chosen for [target]: a transfer from a liability leads only to another one. */
internal fun EditorForm.newAccountTypes(target: PickerTarget): List<AccountType> =
    accountTypesFor(target).map { accountKindOf(it).first }.distinct()

/** Whether [destination] can receive a transfer from [source] (unknown types are allowed). */
internal fun isTransferCompatible(source: AccountField, destination: AccountField): Boolean {
    if (destination.isBlank) return true
    if (source.id != null && source.id == destination.id) return false
    val destinationType = destination.type ?: return true
    return transferDestinationTypes(source.type).any { it.equals(destinationType, ignoreCase = true) }
}

// ---- Building the form ----

/** An empty form for a new transaction. */
internal fun newEditorForm(type: TransactionType, date: LocalDate, time: LocalTime?, firstSplitKey: Long): EditorForm =
    EditorForm(
        type = if (type in EDITABLE_TYPES) type else TransactionType.WITHDRAWAL,
        date = date,
        time = time,
        splits = listOf(SplitForm(key = firstSplitKey)),
    )

/**
 * Unsaved changes against the [baseline]: for a new transaction only something besides the type, date and time counts
 * (those alone are not worth confirming); for an edit or a copy any difference from the loaded form.
 */
internal fun EditorForm.isDirty(mode: EditorMode, baseline: EditorForm): Boolean {
    val compared = copy(dateChosen = baseline.dateChosen)
    return when (mode) {
        EditorMode.NEW -> compared.copy(type = baseline.type, date = baseline.date, time = baseline.time) != baseline
        EditorMode.EDIT, EditorMode.DUPLICATE -> compared != baseline
    }
}

/**
 * The baseline of a new transaction (or a copy) moved to another day, when the app comes back on it. A copy of a
 * transaction without a time stays without one.
 */
internal fun EditorForm.movedToDay(date: LocalDate, time: LocalTime): EditorForm = copy(date = date, time = if (this.time == null) null else time)

/**
 * This form with the date and time of the [baseline], which may have moved to another day meanwhile. A chosen date stays,
 * and so does the one of a form with something filled in (or [filesAdded]): a coffee entered before midnight was paid that
 * day.
 */
internal fun EditorForm.withBaselineDate(mode: EditorMode, baseline: EditorForm, filesAdded: Boolean = false): EditorForm {
    if (dateChosen || filesAdded) return this
    val moved = copy(date = baseline.date, time = baseline.time)
    return if (moved.isDirty(mode, baseline)) this else moved
}

/** The type for a new transaction from a navigation argument ("DEPOSIT", "deposit", ...); withdrawal by default. */
internal fun initialTypeOf(name: String?): TransactionType {
    if (name.isNullOrBlank()) return TransactionType.WITHDRAWAL
    val type = TransactionType.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
        ?: TransactionType.fromApi(name)
    return if (type in EDITABLE_TYPES) type else TransactionType.WITHDRAWAL
}

/** Date and time of a stored transaction as shown in the form (in the offset the server sent). */
internal fun OffsetDateTime.toFormDate(): LocalDate = toLocalDate()

internal fun OffsetDateTime.toFormTime(): LocalTime? {
    val time = toLocalTime().withNano(0)
    return if (time == LocalTime.MIDNIGHT) null else time
}

/**
 * The form for an existing transaction group. With [keepJournalIds] (edit) every split keeps its journal id so the
 * server updates it in place; without (duplicate) all splits are new.
 */
internal fun TransactionGroup.toEditorForm(
    keepJournalIds: Boolean,
    date: LocalDate,
    time: LocalTime?,
    nextKey: () -> Long,
): EditorForm {
    val first = splits.first()
    val type = first.type
    val asset: AccountField
    val destination: AccountField
    when (type) {
        TransactionType.WITHDRAWAL -> {
            asset = first.sourceField(first.currency)
            destination = AccountField()
        }
        TransactionType.DEPOSIT -> {
            asset = first.destinationField(first.currency)
            destination = AccountField()
        }
        else -> {
            asset = first.sourceField(first.currency)
            // A transfer to an account in another currency stores the arriving amount as the foreign amount.
            val destinationCurrency = first.foreignCurrency?.takeIf { first.foreignAmount != null } ?: first.currency
            destination = first.destinationField(destinationCurrency)
        }
    }
    return EditorForm(
        type = type,
        groupTitle = title?.trim().orEmpty().ifEmpty { if (isSplit) first.description else "" },
        asset = asset,
        destination = destination,
        date = date,
        time = time,
        splits = splits.map { split -> split.toSplitForm(type, keepJournalIds, nextKey()) },
    )
}

private fun TransactionSplit.toSplitForm(type: TransactionType, keepJournalId: Boolean, key: Long): SplitForm {
    val foreign = foreignAmount?.takeIf { it.signum() > 0 && foreignCurrency != null }
    return SplitForm(
        key = key,
        journalId = if (keepJournalId) journalId.ifBlank { null } else null,
        amount = formatAmountPlain(amount, currency.decimals),
        description = description,
        counterparty = when (type) {
            TransactionType.WITHDRAWAL -> destinationField(null).withoutCashAccount()
            TransactionType.DEPOSIT -> sourceField(null).withoutCashAccount()
            else -> AccountField()
        },
        category = categoryName.orEmpty(),
        budgetId = budgetId,
        budgetName = budgetName,
        tags = tags,
        notes = notes.orEmpty(),
        foreignAmount = foreign?.let { formatAmountPlain(it, foreignCurrency?.decimals ?: 2) }.orEmpty(),
        foreignCurrencyCode = if (foreign != null) foreignCurrency?.code.orEmpty() else "",
        knownForeignCurrency = if (foreign != null) foreignCurrency else null,
        subscriptionId = subscriptionId,
        subscriptionName = subscriptionName,
    )
}

private fun TransactionSplit.sourceField(currency: Currency?) = AccountField(
    text = sourceName.orEmpty(),
    id = sourceId,
    type = sourceType,
    currency = currency,
)

private fun TransactionSplit.destinationField(currency: Currency?) = AccountField(
    text = destinationName.orEmpty(),
    id = destinationId,
    type = destinationType,
    currency = currency,
)

/**
 * The form without the links to subscriptions that are not among [existing]: a server keeps the id of a deleted one in its
 * payments, but refuses a new transaction with it.
 */
internal fun EditorForm.withSubscriptionsOf(existing: Set<String>): EditorForm = copy(
    splits = splits.map { split ->
        if (split.subscriptionId == null || split.subscriptionId in existing) {
            split
        } else {
            split.copy(subscriptionId = null, subscriptionName = null)
        }
    },
)

/** The special "Cash account" is shown as an empty counterparty: an empty field means cash for the server anyway. */
private fun AccountField.withoutCashAccount(): AccountField =
    if (type.equals(API_TYPE_CASH, ignoreCase = true)) AccountField() else this

// ---- Existing names ----

/**
 * Replaces typed values by existing ones that differ only in case: a counterparty typed without picking it gets the
 * existing account (by id), a category or tag the existing exact name. The server looks names up exactly
 * (case-sensitive on PostgreSQL) and creates a new expense/revenue account, category or tag on a miss, so
 * "rohlik.cz" would become a second account next to "Rohlik.cz". An exact match wins over a case-insensitive one.
 */
internal fun EditorForm.withExistingNames(
    counterparties: Collection<SuggestionItem>,
    categories: Collection<String>,
    tags: Collection<String>,
): EditorForm {
    val counterpartyType = when (type) {
        TransactionType.WITHDRAWAL -> API_TYPE_EXPENSE
        TransactionType.DEPOSIT -> API_TYPE_REVENUE
        else -> null
    }
    val accounts = counterparties.filter { it.id != null && it.accountType.equals(counterpartyType, ignoreCase = true) }
    return copy(
        splits = splits.map { split ->
            val counterparty = if (counterpartyType != null && split.counterparty.id == null) {
                accounts.matching(split.counterparty.text) { it.name }?.toAccountField() ?: split.counterparty
            } else {
                split.counterparty
            }
            split.copy(
                counterparty = counterparty,
                category = categories.matching(split.category) { it } ?: split.category,
                tags = split.tags.map { tag -> tags.matching(tag) { it } ?: tag }.distinct(),
            )
        },
    )
}

/** The item whose [name] equals [text] (trimmed): exactly, else ignoring case; null for a blank [text]. */
internal fun <T> Collection<T>.matching(text: String, name: (T) -> String): T? {
    val typed = text.trim()
    if (typed.isEmpty()) return null
    return firstOrNull { name(it) == typed } ?: firstOrNull { name(it).equals(typed, ignoreCase = true) }
}

// ---- Type change ----

/**
 * Switches the type and clears what does not fit the new type: counterparties of transfers, picked expense/revenue
 * accounts (their typed name is kept as free text; a picked liability stays, both directions know it), budgets and
 * subscription links outside withdrawals, foreign amounts when a transfer is involved, and the transfer destination.
 */
internal fun EditorForm.withType(newType: TransactionType): EditorForm {
    if (newType == type || newType !in EDITABLE_TYPES || !isFullyEditable) return this
    val transferInvolved = newType == TransactionType.TRANSFER || type == TransactionType.TRANSFER
    val withdrawal = newType == TransactionType.WITHDRAWAL
    return copy(
        type = newType,
        destination = AccountField(),
        splits = splits.map { split ->
            split.copy(
                counterparty = when {
                    newType == TransactionType.TRANSFER -> AccountField()
                    split.counterparty.isLiability -> split.counterparty
                    else -> AccountField(text = split.counterparty.text)
                },
                budgetId = if (withdrawal) split.budgetId else null,
                budgetName = if (withdrawal) split.budgetName else null,
                subscriptionId = if (withdrawal) split.subscriptionId else null,
                subscriptionName = if (withdrawal) split.subscriptionName else null,
                replaced = null,
                foreignAmount = if (transferInvolved) "" else split.foreignAmount,
                foreignCurrencyCode = if (transferInvolved) "" else split.foreignCurrencyCode,
            )
        },
    )
}

// ---- Validation ----

/**
 * Local checks before sending: positive amounts, descriptions, the own account(s), different transfer accounts, a
 * counterparty that goes with the own account ([counterpartyProblem], which needs [server], and [isLiabilityLeftBehind]
 * for the [stored] transaction being edited), a group title for split transactions and complete foreign amounts.
 */
internal fun EditorForm.validate(
    assetCurrency: Currency?,
    server: Boolean = false,
    stored: TransactionGroup? = null,
): Map<FieldKey, LocalError> {
    val errors = LinkedHashMap<FieldKey, LocalError>()
    if (isFullyEditable) {
        if (asset.id == null) {
            errors[FieldKey(EditorField.ASSET)] = LocalError(R.string.editor_error_account_required, eager = false)
        }
        if (type == TransactionType.TRANSFER) {
            when {
                destination.id == null -> errors[FieldKey(EditorField.DESTINATION)] =
                    LocalError(R.string.editor_error_account_required, eager = false)
                destination.id == asset.id -> errors[FieldKey(EditorField.DESTINATION)] =
                    LocalError(R.string.editor_error_same_account, eager = true)
            }
        }
    }
    if (isSplit && groupTitle.isBlank()) {
        errors[FieldKey(EditorField.GROUP_TITLE)] = LocalError(R.string.editor_error_group_title_required, eager = false)
    }
    for (split in splits) {
        val problem = counterpartyProblem(split, server)
            ?: R.string.editor_error_liability_moved.takeIf { server && isLiabilityLeftBehind(split, stored) }
        if (problem != null) errors[FieldKey(EditorField.COUNTERPARTY, split.key)] = LocalError(problem, eager = true)
        val foreignRequired = problem == null && otherOwnCurrency(split) != null
        val amountKey = FieldKey(EditorField.AMOUNT, split.key)
        if (split.amount.isBlank()) {
            errors[amountKey] = LocalError(R.string.editor_error_amount_required, eager = false)
        } else {
            val amount = parseAmountFor(split.amount, assetCurrency)
            when {
                amount == null -> errors[amountKey] =
                    LocalError(R.string.editor_error_amount_invalid, eager = !isAmountExpression(split.amount))
                amount.signum() <= 0 -> errors[amountKey] =
                    LocalError(R.string.editor_error_amount_positive, eager = !isAmountExpression(split.amount))
            }
        }
        if (split.description.isBlank()) {
            errors[FieldKey(EditorField.DESCRIPTION, split.key)] =
                LocalError(R.string.editor_error_description_required, eager = false)
        }
        val foreignKey = FieldKey(EditorField.FOREIGN_AMOUNT, split.key)
        if (split.foreignAmount.isBlank()) {
            if (foreignRequired) {
                errors[foreignKey] = LocalError(
                    if (type == TransactionType.TRANSFER) {
                        R.string.editor_error_foreign_amount_required
                    } else {
                        R.string.editor_error_foreign_amount_liability
                    },
                    eager = false,
                )
            }
        } else {
            val foreign = foreignAmountOf(split)
            when {
                foreign == null -> errors[foreignKey] =
                    LocalError(R.string.editor_error_amount_invalid, eager = !isAmountExpression(split.foreignAmount))
                foreign.signum() <= 0 -> errors[foreignKey] =
                    LocalError(R.string.editor_error_amount_positive, eager = !isAmountExpression(split.foreignAmount))
                !foreignRequired && split.foreignCurrencyCode.isBlank() ->
                    errors[FieldKey(EditorField.FOREIGN_CURRENCY, split.key)] =
                        LocalError(R.string.editor_error_currency_required, eager = false)
            }
        }
    }
    return errors
}

// ---- Draft ----

/**
 * Date and time to send: the stored value when the user did not change date or time (keeps the server's offset),
 * otherwise the chosen local date and time. A new transaction has them in the device's time zone. The form shows a
 * stored one's as the server wrote them, so a change is meant there too (with a server in another zone "14:00" changed
 * to "15:00" must not become 14:00 again).
 */
internal fun EditorForm.dateTime(
    original: OffsetDateTime?,
    originalDate: LocalDate?,
    originalTime: LocalTime?,
    zone: ZoneId = ZoneId.systemDefault(),
): OffsetDateTime {
    if (original != null && date == originalDate && time == originalTime) return original
    val chosen = LocalDateTime.of(date, time ?: LocalTime.MIDNIGHT)
    val elsewhere = original?.offset?.takeIf { it != zone.rules.getOffset(original.toInstant()) }
    return if (elsewhere != null) chosen.atOffset(elsewhere) else chosen.atZone(zone).toOffsetDateTime()
}

/** Whether only the day is sent ([SplitDraft.dateOnly]): there is no time, and it is no stored value kept as it is. */
internal fun EditorForm.isDateOnly(original: OffsetDateTime?, originalDate: LocalDate?, originalTime: LocalTime?): Boolean =
    time == null && !(original != null && date == originalDate && originalTime == null)

/** [split] as it is in the [stored] transaction. The server also changes the only stored split into the only one sent. */
private fun EditorForm.storedSplit(split: SplitForm, stored: TransactionGroup?): TransactionSplit? = when {
    stored == null -> null
    split.journalId == null -> stored.splits.singleOrNull()?.takeIf { splits.size == 1 }
    else -> stored.splits.firstOrNull { it.journalId == split.journalId }
}

/**
 * The currency of the own account's side of a stored split. Money from a liability is stored in the currency of the
 * liability (TransactionJournalFactory::getCurrencyByAccount), the own account's side is then the foreign amount.
 */
private val TransactionSplit.ownSideCurrency: Currency
    get() = foreignCurrency?.takeIf { type == TransactionType.DEPOSIT && isLiabilityType(sourceType) && foreignAmount != null } ?: currency

/**
 * Whether the own account's side of a split stored as [before] gets another currency. The own account has to be in another
 * one than when it was [stored]: another account than the former one, whose currency the first split tells (the others may
 * be stored in different ones), or the same one, which got another currency since.
 */
private fun EditorForm.isMovedToAnotherCurrency(before: TransactionSplit, stored: TransactionGroup): Boolean {
    val own = asset.currency ?: return false
    val storedId = if (before.type == TransactionType.DEPOSIT) before.destinationId else before.sourceId
    val former = if (asset.id == storedId) stored.first.currency else stored.first.ownSideCurrency
    return !own.code.equals(former.code, ignoreCase = true) && !own.code.equals(before.ownSideCurrency.code, ignoreCase = true)
}

/** The currencies [split] is stored in ([SplitDraft.movedFrom]), when its own account's side gets another one. */
private fun EditorForm.movedFrom(split: SplitForm, stored: TransactionGroup?): StoredCurrencies? {
    val before = storedSplit(split, stored) ?: return null
    if (stored == null || asset.currency == null) return null
    // The other side of a transfer between currencies has a currency of its own, which a payment must not keep.
    val wasBetweenCurrencies = before.type == TransactionType.TRANSFER && type != TransactionType.TRANSFER && before.foreignAmount != null
    if (!wasBetweenCurrencies && !isMovedToAnotherCurrency(before, stored)) return null
    return StoredCurrencies(before.currency.code, before.foreignCurrency?.code)
}

/**
 * Whether a stored payment to or from a liability would move to an own account in another currency than both have now. The
 * server changes the currency of both sides at once, so the liability would no longer count the payment.
 */
private fun EditorForm.isLiabilityLeftBehind(split: SplitForm, stored: TransactionGroup?): Boolean {
    val before = storedSplit(split, stored) ?: return false
    if (stored == null || type == TransactionType.TRANSFER || !split.counterparty.isLiability) return false
    if (!isMovedToAnotherCurrency(before, stored)) return false
    val paid = before.foreignCurrency?.takeIf { before.type == TransactionType.WITHDRAWAL && before.foreignAmount != null } ?: before.currency
    return !(split.counterparty.currency ?: paid).code.equals(asset.currency?.code, ignoreCase = true)
}

/**
 * The draft for the repository. Expects a form without [validate] errors. Accounts picked from suggestions are sent
 * by id, typed ones by name (the server finds or creates expense/revenue accounts); an empty counterparty of a stored
 * split is sent as "", so that a cleared one is really removed. Rules and webhooks run. [stored]: the transaction being
 * edited.
 */
internal fun EditorForm.toDraft(
    dateTime: OffsetDateTime,
    assetCurrency: Currency?,
    dateOnly: Boolean = false,
    stored: TransactionGroup? = null,
): TransactionDraft {
    val withdrawal = type == TransactionType.WITHDRAWAL
    val storedLinks = stored?.splits.orEmpty().associate { it.journalId to it.subscriptionId }
    return TransactionDraft(
        type = type,
        groupTitle = if (isSplit) groupTitle.trim() else null,
        splits = splits.map { split ->
            val (source, target) = when (type) {
                TransactionType.WITHDRAWAL -> asset to split.counterparty
                TransactionType.DEPOSIT -> split.counterparty to asset
                else -> asset to destination
            }
            val moved = movedFrom(split, stored)
            // Moved to the currency of the liability, both sides are in it: the former amount beside it goes.
            val joinsLiability = moved != null && split.counterparty.isLiability && !isLiabilityLeftBehind(split, stored)
            val foreignCode = otherOwnCurrency(split)?.code
                ?: split.foreignCurrencyCode.trim().uppercase().ifEmpty { null }
            // Nor is there one in the currency the split is stored in and stays in: the server would keep the former one.
            val isOwnCurrency = moved == null && foreignCode.equals(storedSplit(split, stored)?.currency?.code, ignoreCase = true)
            val foreignAmount = foreignAmountOf(split)?.takeIf { it.signum() > 0 && !joinsLiability && !isOwnCurrency }
            val noName = if (split.journalId != null) "" else null
            SplitDraft(
                journalId = split.journalId,
                date = dateTime,
                amount = parseAmountFor(split.amount, assetCurrency) ?: BigDecimal.ZERO,
                description = split.description.trim(),
                sourceId = source.id,
                sourceName = source.text.trim().ifEmpty { noName },
                destinationId = target.id,
                destinationName = target.text.trim().ifEmpty { noName },
                categoryName = split.category.trim().ifEmpty { null },
                budgetId = if (withdrawal) split.budgetId else null,
                tags = mergeTags(split.tags, parseTagInput(split.tagInput)),
                notes = split.notes.trim().ifEmpty { null },
                currencyCode = assetCurrency?.code,
                movedFrom = moved,
                foreignAmount = if (foreignCode != null) foreignAmount else null,
                foreignCurrencyCode = if (foreignAmount != null) foreignCode else null,
                subscriptionId = if (withdrawal) split.subscriptionId else null,
                storedSubscriptionId = if (split.journalId != null) storedLinks[split.journalId] else null,
                dateOnly = dateOnly,
            )
        },
        applyRules = true,
        fireWebhooks = true,
    )
}

/**
 * Whether two new transactions say the same to the user, whichever way they are written in the form: the same account or
 * payee picked again (with another balance next to it, or picked after it was typed), a tag typed again, "85,00" for "85"
 * or the phone in another time zone is no change, see [CreateAttempt].
 */
internal fun TransactionDraft.saysTheSameAs(other: TransactionDraft): Boolean =
    withoutWriting() == other.withoutWriting() && splits.zip(other.splits).all { (mine, others) ->
        sameParty(mine.sourceId, mine.sourceName, others.sourceId, others.sourceName) &&
            sameParty(mine.destinationId, mine.destinationName, others.destinationId, others.destinationName)
    }

/** The draft in one way of writing and without its accounts. The currency is that of the own account. */
private fun TransactionDraft.withoutWriting(): TransactionDraft = copy(
    splits = splits.map { split ->
        split.copy(
            date = split.date.toLocalDateTime().atOffset(ZoneOffset.UTC),
            amount = split.amount.stripTrailingZeros(),
            foreignAmount = split.foreignAmount?.stripTrailingZeros(),
            tags = split.tags.sorted(),
            currencyCode = null,
            sourceId = null,
            sourceName = null,
            destinationId = null,
            destinationName = null,
        )
    },
)

private fun sameParty(id: String?, name: String?, otherId: String?, otherName: String?): Boolean =
    if (id != null && otherId != null) id == otherId else name?.trim().orEmpty() == otherName?.trim().orEmpty()

// ---- Server errors ----

internal data class MappedServerErrors(
    val fields: Map<FieldKey, String>,
    /** Errors without a matching field, for a snackbar. */
    val unmapped: Map<String, List<String>>,
)

/**
 * Maps 422 field paths ("transactions.0.amount", "transactions.1.destination_name", "group_title") to form fields.
 * Split indexes follow the order of the draft, which is the order of [EditorForm.splits].
 */
internal fun EditorForm.mapServerErrors(fieldErrors: Map<String, List<String>>): MappedServerErrors {
    val fields = LinkedHashMap<FieldKey, String>()
    val unmapped = LinkedHashMap<String, List<String>>()
    for ((path, messages) in fieldErrors) {
        val message = messages.firstOrNull { it.isNotBlank() }?.trim()
        val key = fieldKeyOf(path)
        if (key != null && message != null) {
            if (key !in fields) fields[key] = message
        } else if (message != null) {
            unmapped[path] = messages
        }
    }
    return MappedServerErrors(fields, unmapped)
}

private fun EditorForm.fieldKeyOf(path: String): FieldKey? {
    if (path == "group_title") return FieldKey(EditorField.GROUP_TITLE)
    val parts = path.split('.')
    if (parts.size < 3 || parts[0] != "transactions") return null
    val split = parts[1].toIntOrNull()?.let { splits.getOrNull(it) } ?: return null
    val sourceKey = when (type) {
        TransactionType.DEPOSIT -> FieldKey(EditorField.COUNTERPARTY, split.key)
        else -> FieldKey(EditorField.ASSET)
    }
    val destinationKey = when (type) {
        TransactionType.WITHDRAWAL -> FieldKey(EditorField.COUNTERPARTY, split.key)
        TransactionType.DEPOSIT -> FieldKey(EditorField.ASSET)
        else -> FieldKey(EditorField.DESTINATION)
    }
    return when (parts[2]) {
        "amount" -> FieldKey(EditorField.AMOUNT, split.key)
        "description" -> FieldKey(EditorField.DESCRIPTION, split.key)
        "date" -> FieldKey(EditorField.DATE)
        "source_id", "source_name", "source_iban", "source_number" -> sourceKey
        "destination_id", "destination_name", "destination_iban", "destination_number" -> destinationKey
        "category_id", "category_name" -> FieldKey(EditorField.CATEGORY, split.key)
        "budget_id", "budget_name" ->
            if (type == TransactionType.WITHDRAWAL) FieldKey(EditorField.BUDGET, split.key) else null
        "bill_id", "bill_name" ->
            if (type == TransactionType.WITHDRAWAL) FieldKey(EditorField.SUBSCRIPTION, split.key) else null
        "tags" -> FieldKey(EditorField.TAGS, split.key)
        "notes" -> FieldKey(EditorField.NOTES, split.key)
        "foreign_amount" -> FieldKey(EditorField.FOREIGN_AMOUNT, split.key)
        // Between my accounts in two currencies the code is fixed to the other one's, so show it on the amount.
        "foreign_currency_id", "foreign_currency_code" -> if (otherOwnCurrency(split) != null) {
            FieldKey(EditorField.FOREIGN_AMOUNT, split.key)
        } else {
            FieldKey(EditorField.FOREIGN_CURRENCY, split.key)
        }
        else -> null
    }
}

// ---- A payment read from a notification ----

/** A prefill amount as the user would type it: whole without decimals ("99"), others with two or more ("349,90"). */
internal fun prefillAmountText(amount: BigDecimal, decimalSeparator: Char): String {
    val stripped = amount.stripTrailingZeros()
    val shown = if (stripped.scale() <= 0) stripped.setScale(0) else amount.setScale(maxOf(2, amount.scale()))
    return shown.toPlainString().replace('.', decimalSeparator)
}

/**
 * A payment in [currency] goes into the foreign amount when the own account is in another currency ([own]); with
 * either unknown it is the amount.
 */
internal fun isForeignPrefill(currency: String?, own: String?): Boolean =
    currency != null && own != null && !currency.equals(own, ignoreCase = true)
