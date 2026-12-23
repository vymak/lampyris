package cz.vymak.lampyris.ui.recurrences

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.domain.recurrence.MAX_SKIP
import cz.vymak.lampyris.domain.recurrence.RepetitionRule
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.isAmountExpression
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay

/*
 * Form model, validation and draft building of the recurrence editor (pure Kotlin).
 */

/** How the recurrence ends: never, on a date, or after a number of created transactions. */
enum class RecurrenceEndMode { FOREVER, UNTIL_DATE, COUNT }

/** Kind of an account as far as the editor cares (source/destination rules of Firefly III). */
enum class AccountKind { ASSET, LIABILITY, EXPENSE, REVENUE, CASH, OTHER }

/** Account types for /autocomplete/accounts (case-sensitive API display names). */
internal const val API_ASSET_ACCOUNT = "Asset account"
internal const val API_EXPENSE_ACCOUNT = "Expense account"
internal const val API_REVENUE_ACCOUNT = "Revenue account"
internal const val API_CASH_ACCOUNT = "Cash account"
internal val API_LIABILITY_TYPES = listOf("Loan", "Debt", "Mortgage")
internal val API_OWN_ACCOUNT_TYPES = listOf(API_ASSET_ACCOUNT) + API_LIABILITY_TYPES

internal fun accountKindOfApiType(apiType: String?): AccountKind = when (apiType?.trim()?.lowercase()) {
    "asset account", "default account" -> AccountKind.ASSET
    "loan", "debt", "mortgage", "credit card" -> AccountKind.LIABILITY
    "expense account", "beneficiary account" -> AccountKind.EXPENSE
    "revenue account" -> AccountKind.REVENUE
    "cash account" -> AccountKind.CASH
    else -> AccountKind.OTHER
}

internal fun AccountType.toKind(): AccountKind = when (this) {
    AccountType.ASSET -> AccountKind.ASSET
    AccountType.LIABILITY -> AccountKind.LIABILITY
    AccountType.EXPENSE -> AccountKind.EXPENSE
    AccountType.REVENUE -> AccountKind.REVENUE
    AccountType.CASH -> AccountKind.CASH
    else -> AccountKind.OTHER
}

internal fun AccountKind.toAccountType(): AccountType = when (this) {
    AccountKind.ASSET -> AccountType.ASSET
    AccountKind.LIABILITY -> AccountType.LIABILITY
    AccountKind.EXPENSE -> AccountType.EXPENSE
    AccountKind.REVENUE -> AccountType.REVENUE
    AccountKind.CASH -> AccountType.CASH
    AccountKind.OTHER -> AccountType.OTHER
}

/** An existing account picked in the editor (recurrences need account ids; names are ignored by the server). */
@Immutable
data class AccountChoice(
    val id: String,
    val name: String,
    val kind: AccountKind,
    val currency: Currency?,
    /** loan, debt or mortgage for liabilities (icon only). */
    val liabilityType: String? = null,
)

/** An existing category or budget picked in the editor. */
@Immutable
data class NamedChoice(val id: String, val name: String)

internal fun Account.toChoice(): AccountChoice =
    AccountChoice(id = id, name = name, kind = type.toKind(), currency = currency, liabilityType = liabilityType)

internal fun AccountSuggestion.toChoice(): AccountChoice {
    val kind = accountKindOfApiType(type)
    return AccountChoice(
        id = id,
        name = name,
        kind = kind,
        currency = currency,
        liabilityType = if (kind == AccountKind.LIABILITY) type.trim().lowercase() else null,
    )
}

/** Balance part of the server's "Name (balance)" text, or null. */
internal fun AccountSuggestion.balanceLabel(): String? {
    val full = nameWithBalance?.trim() ?: return null
    val prefix = "$name ("
    if (!full.startsWith(prefix) || !full.endsWith(")")) return null
    return full.substring(prefix.length, full.length - 1).trim().ifEmpty { null }
}

@Immutable
data class RecurrenceForm(
    val type: TransactionType = TransactionType.WITHDRAWAL,
    val title: String = "",
    val amount: String = "",
    val transactionDescription: String = "",
    /** The transaction description copies the title until the user edits it. */
    val descriptionFollowsTitle: Boolean = true,
    val source: AccountChoice? = null,
    val destination: AccountChoice? = null,
    val category: NamedChoice? = null,
    val budget: NamedChoice? = null,
    val tags: List<String> = emptyList(),
    val tagInput: String = "",
    val firstDate: LocalDate,
    val repetitionType: RepetitionType = RepetitionType.MONTHLY,
    val weekday: DayOfWeek = firstDate.dayOfWeek,
    val dayOfMonth: Int = firstDate.dayOfMonth,
    val nthWeek: Int = weekOfMonth(firstDate),
    val nthWeekday: DayOfWeek = firstDate.dayOfWeek,
    val yearlyDate: MonthDay = MonthDay.from(firstDate),
    /** The moments follow the first date until the user picks one. */
    val momentFollowsFirstDate: Boolean = true,
    val skip: Int = 0,
    val weekend: WeekendHandling = WeekendHandling.KEEP,
    val endMode: RecurrenceEndMode = RecurrenceEndMode.FOREVER,
    val repeatUntil: LocalDate? = null,
    val repetitionCount: String = "",
    val applyRules: Boolean = true,
    val active: Boolean = true,
    val notes: String = "",
) {
    /** The schedule of the selected repetition type. */
    val rule: RepetitionRule
        get() = when (repetitionType) {
            RepetitionType.DAILY -> RepetitionRule.Daily
            RepetitionType.WEEKLY -> RepetitionRule.Weekly(weekday)
            RepetitionType.MONTHLY -> RepetitionRule.Monthly(dayOfMonth)
            RepetitionType.NDOM -> RepetitionRule.NthWeekday(nthWeek, nthWeekday)
            RepetitionType.YEARLY -> RepetitionRule.Yearly(yearlyDate)
        }

    /** The user's own account: source of a withdrawal or transfer, destination of a deposit. */
    val ownAccount: AccountChoice? get() = if (type == TransactionType.DEPOSIT) destination else source

    /** The parsed repetition count (1..255) or null. */
    val parsedCount: Int? get() = repetitionCount.trim().toIntOrNull()?.takeIf { it in 1..MAX_REPETITIONS }

    /** Comparable form without the helper flags (for detecting unsaved changes). */
    internal fun normalized(): RecurrenceForm = copy(descriptionFollowsTitle = false, momentFollowsFirstDate = false)

    internal fun withMomentsFrom(date: LocalDate): RecurrenceForm = copy(
        weekday = date.dayOfWeek,
        dayOfMonth = date.dayOfMonth,
        nthWeek = weekOfMonth(date),
        nthWeekday = date.dayOfWeek,
        yearlyDate = MonthDay.from(date),
    )
}

/** 1..5: which occurrence of its weekday the date is in its month. */
internal fun weekOfMonth(date: LocalDate): Int = (date.dayOfMonth - 1) / 7 + 1

/** Sets the moment fields from a parsed server rule. */
internal fun RecurrenceForm.withRule(rule: RepetitionRule): RecurrenceForm = when (rule) {
    RepetitionRule.Daily -> copy(repetitionType = RepetitionType.DAILY)
    is RepetitionRule.Weekly -> copy(repetitionType = RepetitionType.WEEKLY, weekday = rule.dayOfWeek)
    is RepetitionRule.Monthly -> copy(repetitionType = RepetitionType.MONTHLY, dayOfMonth = rule.dayOfMonth)
    is RepetitionRule.NthWeekday ->
        copy(repetitionType = RepetitionType.NDOM, nthWeek = rule.week, nthWeekday = rule.dayOfWeek)
    is RepetitionRule.Yearly -> copy(repetitionType = RepetitionType.YEARLY, yearlyDate = rule.monthDay)
}

/**
 * Switches the type of a NEW recurrence: the own asset/liability account moves to the new own side, the counterparty
 * is cleared (it does not fit the new direction), the budget is kept only for withdrawals.
 */
internal fun RecurrenceForm.withType(newType: TransactionType): RecurrenceForm {
    if (newType == type) return this
    val own = ownAccount?.takeIf { it.kind == AccountKind.ASSET || it.kind == AccountKind.LIABILITY }
    return copy(
        type = newType,
        source = if (newType == TransactionType.DEPOSIT) null else own,
        destination = if (newType == TransactionType.DEPOSIT) own else null,
        budget = if (newType == TransactionType.WITHDRAWAL) budget else null,
    )
}

/** Which account field a picker fills. */
enum class PickerTarget { SOURCE, DESTINATION, CATEGORY, BUDGET }

/**
 * Account types offered for a field when [other] is chosen on the other side (Firefly III source/destination rules,
 * docs/API_MANAGEMENT_NOTES.md 4.4): withdrawal asset -> expense, cash or liability (an instalment), liability -> expense
 * or cash; deposit revenue or cash -> asset/liability, liability -> asset (money borrowed); transfer asset -> asset or
 * liability -> liability. The payee or payer comes first: [newAccountTypes] preselects it and [emptyAccounts] goes by it.
 */
internal fun accountTypesFor(type: TransactionType, target: PickerTarget, other: AccountChoice?): List<String> {
    val liabilities = if (other?.kind == AccountKind.LIABILITY) emptyList() else API_LIABILITY_TYPES
    return when (target) {
        PickerTarget.SOURCE -> when (type) {
            TransactionType.DEPOSIT -> listOf(API_REVENUE_ACCOUNT, API_CASH_ACCOUNT) + liabilities
            else -> API_OWN_ACCOUNT_TYPES
        }
        PickerTarget.DESTINATION -> when (type) {
            TransactionType.WITHDRAWAL -> listOf(API_EXPENSE_ACCOUNT, API_CASH_ACCOUNT) + liabilities
            TransactionType.DEPOSIT -> API_OWN_ACCOUNT_TYPES
            else -> when (other?.kind) {
                AccountKind.ASSET -> listOf(API_ASSET_ACCOUNT)
                AccountKind.LIABILITY -> API_LIABILITY_TYPES
                else -> API_OWN_ACCOUNT_TYPES
            }
        }
        PickerTarget.CATEGORY, PickerTarget.BUDGET -> emptyList()
    }
}

/** API types of the accounts the picker of [target] offers next to the account chosen on the other side. */
internal fun RecurrenceForm.accountTypesFor(target: PickerTarget): List<String> =
    accountTypesFor(type, target, other = if (target == PickerTarget.SOURCE) destination else source)

/** The types of a new account that can be chosen for [target]; none for categories and budgets. */
internal fun RecurrenceForm.newAccountTypes(target: PickerTarget): List<AccountType> =
    accountTypesFor(target).mapNotNull { accountKindOfApiType(it).toAccountType() }
        .distinct().filter { it != AccountType.CASH } // the app makes that one itself

/** What a picker without the wanted accounts says and whether it offers creating one. */
internal enum class EmptyAccounts {
    /** Nothing matches the typed text. */
    NO_MATCH,

    /** The user has no account of their own to choose. */
    NO_ACCOUNT,

    /** A transfer needs a second account and there is only its source. */
    NO_OTHER_ACCOUNT,

    /** A payee or payer that does not exist yet: here it cannot be typed as in a transaction. */
    NO_COUNTERPARTY,
}

/**
 * Why the open picker offers no account; null while it offers something, does not know yet or picks something else. My
 * loans and the cash account are no payees: with them alone the way to a new payee stays open.
 */
internal fun RecurrenceEditorUiState.emptyAccounts(): EmptyAccounts? {
    val picker = picker ?: return null
    val found = (picker.results as? LoadState.Success)?.data ?: return null
    val type = form.newAccountTypes(picker.target).firstOrNull()
    return when {
        type == null -> null
        type == AccountType.EXPENSE || type == AccountType.REVENUE ->
            EmptyAccounts.NO_COUNTERPARTY.takeIf { found.none { it.account?.kind == type.toKind() } }
        found.isNotEmpty() -> null
        // While searching, the results still answer the former text.
        picker.query.isNotBlank() || picker.searching -> EmptyAccounts.NO_MATCH
        picker.target == PickerTarget.DESTINATION && form.type == TransactionType.TRANSFER && form.source != null ->
            EmptyAccounts.NO_OTHER_ACCOUNT
        else -> EmptyAccounts.NO_ACCOUNT
    }
}

/** Whether a transfer from [source] to [destination] is allowed (asset -> asset or liability -> liability). */
internal fun isTransferCompatible(source: AccountChoice, destination: AccountChoice): Boolean {
    val known = setOf(AccountKind.ASSET, AccountKind.LIABILITY)
    if (source.kind !in known || destination.kind !in known) return true
    return source.kind == destination.kind
}

private fun AccountChoice.isMine(): Boolean = kind == AccountKind.ASSET || kind == AccountKind.LIABILITY

/**
 * Whether [source] and [destination] can stand together in this form. Between two liabilities there is only a transfer,
 * so an own account changed to a liability does not go with a loan that was to be paid off.
 */
internal fun RecurrenceForm.isPossiblePair(source: AccountChoice, destination: AccountChoice): Boolean =
    if (type == TransactionType.TRANSFER) {
        isTransferCompatible(source, destination)
    } else {
        source.kind != AccountKind.LIABILITY || destination.kind != AccountKind.LIABILITY
    }

/** One row of the picker sheet. */
@Immutable
data class PickerOption(
    val id: String,
    val name: String,
    /** Accounts only. */
    val account: AccountChoice? = null,
    /** Secondary text (account balance). */
    val detail: String? = null,
)

@Immutable
data class PickerState(
    val target: PickerTarget,
    val query: String = "",
    val results: LoadState<List<PickerOption>> = LoadState.Loading,
    val searching: Boolean = false,
)

/** An error shown under a field: a local message or the server's text. */
@Immutable
sealed interface FieldError {
    data class Local(@param:StringRes val res: Int) : FieldError
    data class Server(val message: String) : FieldError
}

/** A local validation problem; [eager] ones show before the first save attempt. */
internal data class LocalError(@param:StringRes val res: Int, val eager: Boolean)

/**
 * Local validation. [isNew]: a new recurrence must start in the future (G24). [accountsChanged]: between two accounts of
 * my own (a transfer, an instalment of a loan) in different currencies a foreign amount is needed, which this editor does
 * not support, so it is rejected when the accounts are new or were changed. [offline]: there is no web interface to send
 * the user to for it.
 */
internal fun RecurrenceForm.validate(
    isNew: Boolean,
    today: LocalDate,
    amountDecimals: Int,
    accountsChanged: Boolean,
    offline: Boolean = false,
): Map<RecurrenceField, LocalError> {
    val errors = LinkedHashMap<RecurrenceField, LocalError>()
    when {
        title.isBlank() -> errors[RecurrenceField.TITLE] = LocalError(R.string.recur_error_title_required, eager = false)
        title.trim().length > MAX_TEXT_LENGTH ->
            errors[RecurrenceField.TITLE] = LocalError(R.string.recur_error_too_long, eager = true)
    }
    val parsed = evaluateAmount(amount, maxFractionDigits = amountDecimals.coerceAtLeast(2))
    when {
        amount.isBlank() -> errors[RecurrenceField.AMOUNT] = LocalError(R.string.recur_error_amount_required, eager = false)
        parsed == null -> errors[RecurrenceField.AMOUNT] =
            LocalError(R.string.recur_error_amount_invalid, eager = !isAmountExpression(amount))
        parsed.signum() <= 0 -> errors[RecurrenceField.AMOUNT] =
            LocalError(R.string.recur_error_amount_positive, eager = !isAmountExpression(amount))
    }
    when {
        transactionDescription.isBlank() ->
            errors[RecurrenceField.TX_DESCRIPTION] = LocalError(R.string.recur_error_description_required, eager = false)
        transactionDescription.trim().length > MAX_TEXT_LENGTH ->
            errors[RecurrenceField.TX_DESCRIPTION] = LocalError(R.string.recur_error_too_long, eager = true)
    }
    val src = source
    val dst = destination
    if (src == null) errors[RecurrenceField.SOURCE] = LocalError(R.string.recur_error_account_required, eager = false)
    when {
        dst == null -> errors[RecurrenceField.DESTINATION] = LocalError(R.string.recur_error_account_required, eager = false)
        src != null && src.id == dst.id ->
            errors[RecurrenceField.DESTINATION] = LocalError(R.string.recur_error_same_account, eager = true)
        src != null && type == TransactionType.TRANSFER && !isTransferCompatible(src, dst) ->
            errors[RecurrenceField.DESTINATION] = LocalError(R.string.recur_error_transfer_mismatch, eager = true)
        src != null && src.isMine() && dst.isMine() && accountsChanged &&
            src.currency != null && dst.currency != null && src.currency.code != dst.currency.code ->
            errors[RecurrenceField.DESTINATION] = LocalError(
                if (offline) R.string.demo_recurrence_transfer_currencies else R.string.recur_error_currency_mismatch,
                eager = true,
            )
    }
    if (isNew && !firstDate.isAfter(today)) {
        errors[RecurrenceField.FIRST_DATE] = LocalError(R.string.recur_error_first_date_future, eager = true)
    }
    when (endMode) {
        RecurrenceEndMode.FOREVER -> Unit
        RecurrenceEndMode.UNTIL_DATE -> {
            val until = repeatUntil
            when {
                until == null -> errors[RecurrenceField.END_DATE] = LocalError(R.string.recur_error_until_required, eager = false)
                until.isBefore(firstDate) ->
                    errors[RecurrenceField.END_DATE] = LocalError(R.string.recur_error_until_before_first, eager = true)
            }
        }
        RecurrenceEndMode.COUNT -> if (parsedCount == null) {
            errors[RecurrenceField.END_COUNT] =
                LocalError(R.string.recur_error_count_invalid, eager = repetitionCount.isNotBlank())
        }
    }
    return errors
}

/** Values of the edited recurrence that the form does not show but the update must keep. */
@Immutable
data class RecurrenceOriginal(
    val transactionId: String?,
    /** The recurrence's own description; sent only when not blank (the server rejects an empty one). */
    val description: String?,
    val subscriptionId: String?,
    val currencyCode: String?,
    val sourceId: String?,
    val destinationId: String?,
)

/**
 * Builds the draft of a valid form (call [validate] first): one repetition and one transaction. The currency is the
 * own account's when it was picked anew, else the stored one. For an update, cleared notes are sent as "" so the
 * server deletes them, and null category/budget remove those links.
 */
internal fun RecurrenceForm.toDraft(original: RecurrenceOriginal?, amountDecimals: Int): RecurrenceDraft? {
    val src = source ?: return null
    val dst = destination ?: return null
    val parsedAmount: BigDecimal = evaluateAmount(amount, maxFractionDigits = amountDecimals.coerceAtLeast(2)) ?: return null
    val ownId = if (type == TransactionType.DEPOSIT) dst.id else src.id
    val originalOwnId = if (type == TransactionType.DEPOSIT) original?.destinationId else original?.sourceId
    val currencyCode = if (original != null && ownId == originalOwnId) {
        original.currencyCode ?: ownAccount?.currency?.code
    } else {
        ownAccount?.currency?.code
    }
    val trimmedNotes = notes.trim()
    return RecurrenceDraft(
        type = type,
        title = title.trim(),
        description = original?.description?.takeIf { it.isNotBlank() },
        firstDate = firstDate,
        repeatUntil = if (endMode == RecurrenceEndMode.UNTIL_DATE) repeatUntil else null,
        nrOfRepetitions = if (endMode == RecurrenceEndMode.COUNT) parsedCount else null,
        applyRules = applyRules,
        active = active,
        notes = if (original == null) trimmedNotes.ifEmpty { null } else trimmedNotes,
        repetitionType = repetitionType,
        repetitionMoment = rule.apiMoment(firstDate.year),
        repetitionSkip = skip.coerceIn(0, MAX_SKIP),
        weekend = weekend,
        transactionId = original?.transactionId,
        amount = parsedAmount,
        currencyCode = currencyCode,
        transactionDescription = transactionDescription.trim(),
        sourceId = src.id,
        destinationId = dst.id,
        categoryId = category?.id,
        budgetId = if (type == TransactionType.WITHDRAWAL) budget?.id else null,
        subscriptionId = original?.subscriptionId,
        tags = tags,
    )
}

@Immutable
data class RecurrenceEditorUiState(
    val isNew: Boolean,
    val load: LoadState<Unit>,
    val form: RecurrenceForm,
    /** The loaded recurrence has more schedules or parts than the app can edit (web UI only). */
    val notEditable: Boolean = false,
    val primaryCurrency: Currency? = null,
    /** Currency stored with the edited recurrence (until the own account changes). */
    val originalCurrency: Currency? = null,
    /** Title as loaded, for the delete confirmation. */
    val originalTitle: String? = null,
    /** Notes as loaded: only changed notes are sent (and then lose their line breaks on the server). */
    val originalNotes: String? = null,
    /** "100,00 EUR" when the edited recurrence has a foreign amount (kept unchanged; not editable here). */
    val foreignAmountNote: String? = null,
    /** Local errors are all shown after the first save attempt. */
    val submitted: Boolean = false,
    val serverErrors: Map<RecurrenceField, String> = emptyMap(),
    /** Visible errors (derived). */
    val errors: Map<RecurrenceField, FieldError> = emptyMap(),
    val saving: Boolean = false,
    val deleting: Boolean = false,
    /** Unsaved changes (derived). */
    val dirty: Boolean = false,
    val picker: PickerState? = null,
    val tagSuggestions: List<String> = emptyList(),
    /** The offline mode: no server and no web interface behind the data. */
    val offline: Boolean = false,
) {
    val isLoaded: Boolean get() = load is LoadState.Success && !notEditable
    val busy: Boolean get() = saving || deleting

    /** Saving would join the lines of the changed notes: an update on the server does that, the offline ledger does not. */
    val notesLoseLineBreaks: Boolean
        get() = !offline && !isNew && form.notes.trim() != originalNotes.orEmpty().trim() && form.notes.hasLineBreaks()

    /** Currency of the amount: the own account's, else the stored one, else the primary currency. */
    val amountCurrency: Currency? get() = form.ownAccount?.currency ?: originalCurrency ?: primaryCurrency

    fun error(field: RecurrenceField): FieldError? = errors[field]
}
