package cz.vymak.lampyris.ui.accounts

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.InterestPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import java.math.BigDecimal
import java.time.LocalDate

/*
 * State of the account editor. The form keeps the texts exactly as typed; parsing, validation and the mapping to an
 * AccountDraft live in AccountEditorLogic.kt (pure Kotlin, unit tested).
 */

/** Account families the app can create and edit (the names are the `type` of AccountEditorRoute). */
internal val EDITABLE_ACCOUNT_TYPES: List<AccountType> =
    listOf(AccountType.ASSET, AccountType.EXPENSE, AccountType.REVENUE, AccountType.LIABILITY)

/** Asset roles in the order of the role menu. */
internal val ACCOUNT_ROLES: List<AccountRole> = listOf(
    AccountRole.DEFAULT,
    AccountRole.SHARED,
    AccountRole.SAVING,
    AccountRole.CREDIT_CARD,
    AccountRole.CASH_WALLET,
)

/** Field limits (the server allows more for some of them, but its database columns may not). */
internal const val MAX_NAME_LENGTH = 255
internal const val MAX_ACCOUNT_NUMBER_LENGTH = 255
internal const val MAX_GROUP_LENGTH = 255
internal const val MAX_NOTES_LENGTH = 32_768
internal const val MAX_AMOUNT_LENGTH = 24
internal const val MAX_IBAN_INPUT_LENGTH = 48
internal const val MAX_BIC_INPUT_LENGTH = 16

enum class AccountEditorMode { NEW, EDIT }

/** Fields that can show an error. */
enum class AccountFormField {
    NAME, ROLE, MONTHLY_PAYMENT_DATE, CURRENCY,
    OPENING_BALANCE, OPENING_BALANCE_DATE, VIRTUAL_BALANCE,
    ACCOUNT_NUMBER, IBAN, BIC,
    LIABILITY_TYPE, LIABILITY_DIRECTION, INTEREST, INTEREST_PERIOD,
    NOTES, GROUP, ACTIVE, INCLUDE_NET_WORTH,
}

/** The whole editable account. Fields that do not apply to [type] are kept but not sent. */
@Immutable
data class AccountForm(
    val type: AccountType = AccountType.ASSET,
    val name: String = "",
    // ---- Asset ----
    val role: AccountRole = AccountRole.DEFAULT,
    /** Credit cards only (role CREDIT_CARD). */
    val monthlyPaymentDate: LocalDate? = null,
    /** Asset and liability. Null = the primary currency (new account). */
    val currencyCode: String? = null,
    /** Asset: may be negative. Liability: positive start amount; the direction gives the sign. */
    val openingBalance: String = "",
    val openingBalanceDate: LocalDate,
    /** Asset only, must be > 0 when given. */
    val virtualBalance: String = "",
    /**
     * A negative virtual balance the account has on the server (null = none). The web form of Firefly III accepts
     * one, the API does not: it stays in [virtualBalance] as it is and is not sent, any other value must be positive.
     */
    val storedNegativeVirtualBalance: BigDecimal? = null,
    // ---- Bank details ----
    val accountNumber: String = "",
    val iban: String = "",
    val bic: String = "",
    // ---- Liability ----
    val liabilityType: LiabilityType? = LiabilityType.LOAN,
    val liabilityDirection: LiabilityDirection? = LiabilityDirection.DEBIT,
    /** Percent, 0..100; blank = 0. */
    val interest: String = "",
    /** Null when the server holds a period the API cannot write back (weekly, quarterly, half-year). */
    val interestPeriod: InterestPeriod? = InterestPeriod.MONTHLY,
    // ---- Common ----
    val includeInNetWorth: Boolean = true,
    val active: Boolean = true,
    val notes: String = "",
    val groupTitle: String = "",
) {
    val isAsset: Boolean get() = type == AccountType.ASSET
    val isLiability: Boolean get() = type == AccountType.LIABILITY
    val hasCurrency: Boolean get() = isAsset || isLiability
    val hasOpeningBalance: Boolean get() = isAsset || isLiability
    val hasNetWorth: Boolean get() = isAsset || isLiability
    val isCreditCard: Boolean get() = isAsset && role == AccountRole.CREDIT_CARD

    /** Whether [field] is shown for the current [type]. */
    fun shows(field: AccountFormField): Boolean = when (field) {
        AccountFormField.ROLE, AccountFormField.VIRTUAL_BALANCE -> isAsset
        AccountFormField.MONTHLY_PAYMENT_DATE -> isCreditCard
        AccountFormField.CURRENCY -> hasCurrency
        AccountFormField.OPENING_BALANCE, AccountFormField.OPENING_BALANCE_DATE -> hasOpeningBalance
        AccountFormField.LIABILITY_TYPE, AccountFormField.LIABILITY_DIRECTION,
        AccountFormField.INTEREST, AccountFormField.INTEREST_PERIOD -> isLiability
        AccountFormField.INCLUDE_NET_WORTH -> hasNetWorth
        AccountFormField.NAME, AccountFormField.ACCOUNT_NUMBER, AccountFormField.IBAN, AccountFormField.BIC,
        AccountFormField.NOTES, AccountFormField.GROUP, AccountFormField.ACTIVE -> true
    }
}

/** A message under a field: a local check (string resource) or the server's own text. */
sealed interface AccountFieldError {
    data class Local(@StringRes val res: Int) : AccountFieldError
    data class Server(val message: String) : AccountFieldError
}

/**
 * Result of a local check. [eager] problems (malformed amount, invalid characters, ...) are shown while typing;
 * missing or incomplete values only after the field was left or a save was attempted.
 */
internal data class AccountLocalError(@StringRes val res: Int, val eager: Boolean)

/** What deleting the account takes with it, shown in the confirmation dialog. Null parts could not be loaded. */
@Immutable
data class AccountDeleteImpact(
    /** Transaction journals (splits) touching the account, as the server counts them. */
    val transactionCount: Int?,
    /** Piggy banks linked to the account. */
    val piggyBanks: List<String>,
)

@Immutable
data class AccountEditorUiState(
    val mode: AccountEditorMode,
    /** Loading the account to edit; Success right away for a new one. */
    val load: LoadState<Unit>,
    val form: AccountForm,
    /** The families offered for a new account. */
    val allowedTypes: List<AccountType> = EDITABLE_ACCOUNT_TYPES,
    /** Name of the account as stored (title of the delete dialog). */
    val storedName: String? = null,
    /** Currency of the account as stored (edit mode), to warn when it changes. */
    val storedCurrencyCode: String? = null,
    /** The stored account has an opening balance (edit mode), to warn when it is cleared. */
    val storedHasOpeningBalance: Boolean = false,
    val primaryCurrency: Currency? = null,
    val currencies: LoadState<List<Currency>> = LoadState.Loading,
    val saving: Boolean = false,
    val deleting: Boolean = false,
    val showDeleteDialog: Boolean = false,
    /** Null while it loads (or when it failed). */
    val deleteImpact: AccountDeleteImpact? = null,
    /** Errors the server reported for fields; removed when the field changes. */
    val serverErrors: Map<AccountFormField, String> = emptyMap(),
    /** Fields the user left (or a save was attempted): their non-eager errors become visible. */
    val touched: Set<AccountFormField> = emptySet(),
    // ---- Derived (recomputed by the ViewModel on every change) ----
    val dirty: Boolean = false,
    val errors: Map<AccountFormField, AccountFieldError> = emptyMap(),
    val canSave: Boolean = false,
) {
    val isLoaded: Boolean get() = load is LoadState.Success
    val busy: Boolean get() = saving || deleting

    /** The currency the amounts are typed in: the selected one, else the primary currency. */
    val selectedCurrency: Currency?
        get() {
            val code = form.currencyCode ?: return primaryCurrency
            return currencies.dataOrNull?.firstOrNull { it.code == code }
                ?: primaryCurrency?.takeIf { it.code == code }
        }

    /** Decimal places accepted while parsing amounts (at least 2). */
    val fractionDigits: Int get() = (selectedCurrency?.decimals ?: 2).coerceAtLeast(2)

    fun error(field: AccountFormField): AccountFieldError? = errors[field]
}

/** One-shot events for the screen. */
sealed interface AccountEditorEvent {
    data class Saved(val accountId: String) : AccountEditorEvent
    data object Deleted : AccountEditorEvent
    data class Failure(val error: Throwable) : AccountEditorEvent
    data class Message(@StringRes val res: Int) : AccountEditorEvent
}
