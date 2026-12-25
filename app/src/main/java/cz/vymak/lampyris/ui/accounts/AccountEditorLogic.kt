package cz.vymak.lampyris.ui.accounts

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.ui.format.decimalSeparator
import cz.vymak.lampyris.ui.format.formatAmountPlain
import cz.vymak.lampyris.ui.format.parseAmount
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/*
 * Pure logic of the account editor (no Android, no Compose): parsing, validation, the mapping between AccountDraft
 * and the form, and the mapping of server validation errors to fields. Server rules: docs/API_MANAGEMENT_NOTES.md,
 * section ACCOUNTS.
 */

/** Interest is a percentage; allow a few more decimals than money ("4,125"). */
internal const val INTEREST_FRACTION_DIGITS = 4

private val HUNDRED = BigDecimal(100)

/**
 * The account family of a new account from the route's `type` (an AccountType name). LIABILITIES (the list filter
 * name) is accepted too; anything else, including null, gives ASSET.
 */
internal fun parseAccountType(name: String?): AccountType = when (name?.trim()?.uppercase(Locale.ROOT)) {
    "EXPENSE" -> AccountType.EXPENSE
    "REVENUE" -> AccountType.REVENUE
    "LIABILITY", "LIABILITIES" -> AccountType.LIABILITY
    else -> AccountType.ASSET
}

/** AccountType name of a new account created from a tab of the accounts list. */
internal fun newAccountTypeFor(tab: AccountListType): AccountType = when (tab) {
    AccountListType.ASSET, AccountListType.ALL -> AccountType.ASSET
    AccountListType.EXPENSE -> AccountType.EXPENSE
    AccountListType.REVENUE -> AccountType.REVENUE
    AccountListType.LIABILITIES -> AccountType.LIABILITY
}

/** An empty form for a new account of [type]. */
internal fun newAccountForm(type: AccountType, today: LocalDate): AccountForm =
    AccountForm(type = type, openingBalanceDate = today)

/** The form prefilled from a stored account. Liability start amounts are shown positive. */
internal fun AccountDraft.toForm(today: LocalDate): AccountForm = AccountForm(
    type = type,
    name = name,
    role = role ?: AccountRole.DEFAULT,
    monthlyPaymentDate = monthlyPaymentDate,
    currencyCode = currencyCode,
    openingBalance = openingBalance
        ?.takeIf { it.signum() != 0 }
        ?.let { amountText(if (type == AccountType.LIABILITY) it.abs() else it) }
        .orEmpty(),
    openingBalanceDate = openingBalanceDate ?: today,
    virtualBalance = virtualBalance?.takeIf { it.signum() != 0 }?.let(::amountText).orEmpty(),
    storedNegativeVirtualBalance = virtualBalance?.takeIf { it.signum() < 0 },
    accountNumber = accountNumber.orEmpty(),
    iban = iban?.takeIf { it.isNotBlank() }?.let(::formatIban).orEmpty(),
    bic = bic.orEmpty(),
    liabilityType = liabilityType,
    liabilityDirection = liabilityDirection,
    interest = interest?.takeIf { it.signum() != 0 }?.let(::percentText).orEmpty(),
    interestPeriod = interestPeriod,
    includeInNetWorth = includeInNetWorth,
    active = active,
    notes = notes.orEmpty(),
    groupTitle = groupTitle.orEmpty(),
)

/** An amount for an editable field: "450", "12,50", "-1234,56", "0,12345678". */
internal fun amountText(value: BigDecimal): String {
    val decimals = value.stripTrailingZeros().scale().coerceAtLeast(2)
    return formatAmountPlain(value, decimals)
}

/** A percentage for an editable field, with the UI language's decimal separator: "4,5" / "4.5", "10". */
internal fun percentText(value: BigDecimal): String =
    value.stripTrailingZeros().toPlainString().replace('.', decimalSeparator())

/** IBAN without whitespace, upper case ("cz65 0800 …" -> "CZ650800…"). */
internal fun normalizeIban(text: String): String = text.filterNot { it.isWhitespace() }.uppercase(Locale.ROOT)

/** BIC without whitespace, upper case. */
internal fun normalizeBic(text: String): String = text.filterNot { it.isWhitespace() }.uppercase(Locale.ROOT)

private val IBAN_SHAPE = Regex("^[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}$")
private val BIC_SHAPE = Regex("^[A-Z]{6}[A-Z0-9]{2}([A-Z0-9]{3})?$")

/** Only A-Z and 0-9 (after [normalizeIban]). */
internal fun hasOnlyIbanCharacters(iban: String): Boolean = iban.all { it in 'A'..'Z' || it in '0'..'9' }

/**
 * Shape (country, check digits, 15..34 characters) and the ISO 13616 mod-97 checksum, the same check Firefly III
 * runs (FireflyValidator::validateIban). [iban] must be normalized.
 */
internal fun isValidIban(iban: String): Boolean {
    if (!IBAN_SHAPE.matches(iban)) return false
    val rearranged = iban.substring(4) + iban.substring(0, 4)
    var remainder = 0
    for (c in rearranged) {
        val value = if (c in '0'..'9') c - '0' else c - 'A' + 10
        remainder = if (value >= 10) (remainder * 100 + value) % 97 else (remainder * 10 + value) % 97
    }
    return remainder == 1
}

/** 8 or 11 characters: bank (4 letters), country (2 letters), location (2), optional branch (3). */
internal fun isValidBic(bic: String): Boolean = BIC_SHAPE.matches(bic)

/**
 * Local checks of the fields shown for the form's type. [fractionDigits] are the decimals accepted in amounts (the
 * currency's, at least 2).
 */
internal fun AccountForm.validate(fractionDigits: Int): Map<AccountFormField, AccountLocalError> {
    val errors = LinkedHashMap<AccountFormField, AccountLocalError>()
    fun add(field: AccountFormField, res: Int, eager: Boolean) {
        errors.putIfAbsent(field, AccountLocalError(res, eager))
    }

    val trimmedName = name.trim()
    when {
        trimmedName.isEmpty() -> add(AccountFormField.NAME, R.string.accounts_error_name_required, eager = false)
        trimmedName.length > MAX_NAME_LENGTH -> add(AccountFormField.NAME, R.string.accounts_error_too_long, eager = true)
    }

    if (isCreditCard && monthlyPaymentDate == null) {
        add(AccountFormField.MONTHLY_PAYMENT_DATE, R.string.accounts_error_payment_date_required, eager = false)
    }

    if (hasOpeningBalance && openingBalance.isNotBlank()) {
        val value = parseAmount(openingBalance, fractionDigits)
        when {
            value == null -> add(AccountFormField.OPENING_BALANCE, R.string.accounts_error_amount_invalid, eager = true)
            isLiability && value.signum() < 0 ->
                add(AccountFormField.OPENING_BALANCE, R.string.accounts_error_amount_positive, eager = true)
        }
    }

    if (isAsset && virtualBalance.isNotBlank()) {
        val value = parseAmount(virtualBalance, fractionDigits)
        when {
            value == null -> add(AccountFormField.VIRTUAL_BALANCE, R.string.accounts_error_amount_invalid, eager = true)
            value.signum() <= 0 && !keepsStoredVirtualBalance(value) ->
                add(AccountFormField.VIRTUAL_BALANCE, R.string.accounts_error_virtual_positive, eager = true)
        }
    }

    if (isLiability) {
        if (liabilityType == null) {
            add(AccountFormField.LIABILITY_TYPE, R.string.accounts_error_liability_type_required, eager = false)
        }
        if (liabilityDirection == null) {
            add(AccountFormField.LIABILITY_DIRECTION, R.string.accounts_error_direction_required, eager = false)
        }
        if (interest.isNotBlank()) {
            val value = parseAmount(interest, INTEREST_FRACTION_DIGITS)
            when {
                value == null -> add(AccountFormField.INTEREST, R.string.accounts_error_interest_invalid, eager = true)
                value.signum() < 0 || value > HUNDRED ->
                    add(AccountFormField.INTEREST, R.string.accounts_error_interest_range, eager = true)
            }
        }
    }

    if (accountNumber.trim().length > MAX_ACCOUNT_NUMBER_LENGTH) {
        add(AccountFormField.ACCOUNT_NUMBER, R.string.accounts_error_too_long, eager = true)
    }

    val compactIban = normalizeIban(iban)
    if (compactIban.isNotEmpty()) {
        when {
            !hasOnlyIbanCharacters(compactIban) -> add(AccountFormField.IBAN, R.string.accounts_error_iban_chars, eager = true)
            !isValidIban(compactIban) -> add(AccountFormField.IBAN, R.string.accounts_error_iban_invalid, eager = false)
        }
    }

    val compactBic = normalizeBic(bic)
    if (compactBic.isNotEmpty() && !isValidBic(compactBic)) {
        add(AccountFormField.BIC, R.string.accounts_error_bic_invalid, eager = false)
    }

    if (notes.length > MAX_NOTES_LENGTH) add(AccountFormField.NOTES, R.string.accounts_error_too_long, eager = true)
    if (groupTitle.trim().length > MAX_GROUP_LENGTH) add(AccountFormField.GROUP, R.string.accounts_error_too_long, eager = true)

    return errors
}

/** Whether [value] is the negative virtual balance the account already has (see the form's KDoc). */
private fun AccountForm.keepsStoredVirtualBalance(value: BigDecimal): Boolean =
    storedNegativeVirtualBalance != null && value.compareTo(storedNegativeVirtualBalance) == 0

/**
 * Errors to show: eager local errors always, the others for [touched] fields, server errors for fields that are
 * shown (a server error wins over a local one for the same field).
 */
internal fun visibleAccountErrors(
    form: AccountForm,
    local: Map<AccountFormField, AccountLocalError>,
    touched: Set<AccountFormField>,
    serverErrors: Map<AccountFormField, String>,
): Map<AccountFormField, AccountFieldError> {
    val result = LinkedHashMap<AccountFormField, AccountFieldError>()
    for ((field, error) in local) {
        if (error.eager || field in touched) result[field] = AccountFieldError.Local(error.res)
    }
    for ((field, message) in serverErrors) {
        if (form.shows(field)) result[field] = AccountFieldError.Server(message)
    }
    return result
}

/** Whether the form differs from [baseline]. For a new account the type alone is not a change worth confirming. */
internal fun AccountForm.differsFrom(baseline: AccountForm, mode: AccountEditorMode): Boolean =
    if (mode == AccountEditorMode.NEW) copy(type = baseline.type) != baseline else this != baseline

/**
 * The draft to send. Only fields that apply to the type are filled.
 * - [original] is the stored account (edit) or null (new). When editing, an unchanged currency and an unchanged group
 *   are sent as null ("unchanged"), so the server does not touch them. After a save that failed on the way
 *   ([storedUnknown]) nobody knows what is unchanged, so they are sent as they are in the form.
 * - Opening balance "0" or blank means none (on edit this deletes the stored opening balance). Liability start
 *   amounts are positive; the direction gives the sign.
 * - Virtual balance blank means none (on edit this resets the stored one); a stored negative one that was not touched
 *   goes back as it is, which the repository sees as unchanged and does not send.
 * - Liability interest blank = 0 (the server rejects null).
 * Call only when [validate] returned no errors.
 */
internal fun AccountForm.toDraft(original: AccountDraft?, fractionDigits: Int, storedUnknown: Boolean = false): AccountDraft {
    val opening = if (hasOpeningBalance) {
        parseAmount(openingBalance, fractionDigits)
            ?.takeIf { it.signum() != 0 }
            ?.let { if (isLiability) it.abs() else it }
    } else {
        null
    }
    val group = groupTitle.trim()
    return AccountDraft(
        name = name.trim(),
        type = type,
        role = if (isAsset) role else null,
        currencyCode = when {
            !hasCurrency -> null
            original != null && !storedUnknown && currencyCode == original.currencyCode -> null
            else -> currencyCode
        },
        iban = normalizeIban(iban).ifEmpty { null },
        bic = normalizeBic(bic).ifEmpty { null },
        accountNumber = accountNumber.trim().ifEmpty { null },
        openingBalance = opening,
        openingBalanceDate = if (opening != null) openingBalanceDate else null,
        virtualBalance = if (isAsset) {
            parseAmount(virtualBalance, fractionDigits)?.takeIf { it.signum() > 0 || keepsStoredVirtualBalance(it) }
        } else {
            null
        },
        active = active,
        // Put back to what they were, both are compared with what the server has now; another choice always counts as one.
        storedActive = original?.active?.takeUnless { storedUnknown && it == active },
        includeInNetWorth = includeInNetWorth,
        storedInNetWorth = original?.storedInNetWorth?.takeUnless { storedUnknown && it == includeInNetWorth },
        notes = notes.trim().ifEmpty { null },
        monthlyPaymentDate = if (isCreditCard) monthlyPaymentDate else null,
        liabilityType = if (isLiability) liabilityType else null,
        liabilityDirection = if (isLiability) liabilityDirection else null,
        interest = if (isLiability) parseAmount(interest, INTEREST_FRACTION_DIGITS) ?: BigDecimal.ZERO else null,
        interestPeriod = if (isLiability) interestPeriod else null,
        groupTitle = when {
            original == null -> group.ifEmpty { null }
            !storedUnknown && group == original.groupTitle?.trim().orEmpty() -> null
            else -> group
        },
    )
}

/** Server field errors split into the ones shown under a field and the rest (shown in a snackbar). */
internal data class MappedAccountErrors(
    val fields: Map<AccountFormField, String>,
    val unmapped: Map<String, List<String>>,
)

/** API request keys (POST/PUT /api/v1/accounts) to form fields. */
private val SERVER_FIELD_KEYS: Map<String, AccountFormField> = mapOf(
    "name" to AccountFormField.NAME,
    "account_role" to AccountFormField.ROLE,
    "monthly_payment_date" to AccountFormField.MONTHLY_PAYMENT_DATE,
    "currency_id" to AccountFormField.CURRENCY,
    "currency_code" to AccountFormField.CURRENCY,
    "opening_balance" to AccountFormField.OPENING_BALANCE,
    "opening_balance_date" to AccountFormField.OPENING_BALANCE_DATE,
    "virtual_balance" to AccountFormField.VIRTUAL_BALANCE,
    "account_number" to AccountFormField.ACCOUNT_NUMBER,
    "iban" to AccountFormField.IBAN,
    "bic" to AccountFormField.BIC,
    "liability_type" to AccountFormField.LIABILITY_TYPE,
    "liability_direction" to AccountFormField.LIABILITY_DIRECTION,
    "interest" to AccountFormField.INTEREST,
    "interest_period" to AccountFormField.INTEREST_PERIOD,
    "notes" to AccountFormField.NOTES,
    "object_group_title" to AccountFormField.GROUP,
    "object_group_id" to AccountFormField.GROUP,
    "active" to AccountFormField.ACTIVE,
    "include_net_worth" to AccountFormField.INCLUDE_NET_WORTH,
)

/**
 * Maps the keys of a 422 response ([cz.vymak.lampyris.domain.FireflyException.Validation.fieldErrors]) to the
 * fields of [form]. Keys of hidden fields and unknown keys (e.g. `type`, `credit_card_type`) stay unmapped so the
 * user still sees them.
 */
internal fun mapAccountServerErrors(fieldErrors: Map<String, List<String>>, form: AccountForm): MappedAccountErrors {
    val fields = LinkedHashMap<AccountFormField, String>()
    val unmapped = LinkedHashMap<String, List<String>>()
    for ((key, messages) in fieldErrors) {
        val message = messages.firstOrNull { it.isNotBlank() } ?: continue
        val field = SERVER_FIELD_KEYS[key.substringAfterLast('.').lowercase(Locale.ROOT)]
        when {
            field == null || !form.shows(field) -> unmapped[key] = messages
            field !in fields -> fields[field] = message
        }
    }
    return MappedAccountErrors(fields, unmapped)
}
