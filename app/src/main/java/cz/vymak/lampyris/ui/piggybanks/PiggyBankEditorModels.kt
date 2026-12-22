package cz.vymak.lampyris.ui.piggybanks

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.parseAmount
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * State, validation and pure helpers of the piggy bank editor (no Android apart from resource ids), kept separate
 * from the ViewModel so they can be unit-tested. Server rules: docs/API_MANAGEMENT_NOTES.md, section 3 (piggy banks).
 */

/** Fields of the form, also the targets of server validation errors. */
enum class PiggyField { NAME, ACCOUNTS, TARGET_AMOUNT, START_DATE, TARGET_DATE, NOTES, GROUP }

/** A problem with one field: a local check or the server's own message. */
sealed interface PiggyFieldError {
    data class Local(@StringRes val res: Int, val args: List<Any> = emptyList()) : PiggyFieldError
    data class LocalPlural(@PluralsRes val res: Int, val count: Int) : PiggyFieldError
    data class Server(val message: String) : PiggyFieldError
}

@Composable
internal fun PiggyFieldError?.text(): String? = when (this) {
    null -> null
    is PiggyFieldError.Local -> stringResource(res, *args.toTypedArray())
    is PiggyFieldError.LocalPlural -> pluralStringResource(res, count, count)
    is PiggyFieldError.Server -> message
}

/**
 * An account the piggy bank can be linked to. [saved] is what the piggy bank currently holds on it (edit only, null
 * when not linked). [active] false marks an inactive account that is only listed because it is linked already.
 */
@Immutable
data class PiggyAccountOption(
    val id: String,
    val name: String,
    val currency: Currency,
    val active: Boolean = true,
    val saved: BigDecimal? = null,
)

@Immutable
data class PiggyBankForm(
    val name: String = "",
    /** Linked account ids in the order they were chosen (the first one decides the currency). */
    val accountIds: List<String> = emptyList(),
    /** "Cílová částka" switch; off = "Bez cíle". */
    val hasTarget: Boolean = true,
    val targetAmount: String = "",
    /** Null = the stored piggy bank has none and the user has not set one: nothing is sent then. */
    val startDate: LocalDate?,
    val targetDate: LocalDate? = null,
    val notes: String = "",
    val group: String = "",
)

@Immutable
data class PiggyBankEditorUiState(
    val isNew: Boolean,
    val load: LoadState<Unit> = LoadState.Loading,
    val form: PiggyBankForm,
    val initialForm: PiggyBankForm = form,
    /** Accounts to choose from (active asset accounts, plus the linked ones of an existing piggy bank). */
    val accounts: List<PiggyAccountOption> = emptyList(),
    /** Edit: the piggy bank's currency as stored (null for a new one). */
    val storedCurrency: Currency? = null,
    /** Edit: the total currently saved in the piggy bank. */
    val savedTotal: BigDecimal = BigDecimal.ZERO,
    val errors: Map<PiggyField, PiggyFieldError> = emptyMap(),
    val saving: Boolean = false,
    val deleting: Boolean = false,
    val today: LocalDate = LocalDate.now(),
) {
    val isLoaded: Boolean get() = load is LoadState.Success
    val dirty: Boolean get() = isLoaded && form != initialForm
    val busy: Boolean get() = saving || deleting
    val canSave: Boolean get() = isLoaded && !busy

    /** Currency of the piggy bank: the first chosen account's, else the stored one. */
    val currency: Currency? get() = selectedAccounts.firstOrNull()?.currency ?: storedCurrency

    val selectedAccounts: List<PiggyAccountOption>
        get() = form.accountIds.mapNotNull { id -> accounts.firstOrNull { it.id == id } }

    /** Linked accounts that hold money and would be unlinked by saving (their saved share is dropped). */
    val removedWithMoney: List<PiggyAccountOption>
        get() = accounts.filter { option ->
            option.id in initialForm.accountIds && option.id !in form.accountIds && (option.saved?.signum() ?: 0) > 0
        }

    /** Only a start date the server does not have can be emptied again: the API is never asked to clear one. */
    val canClearStartDate: Boolean get() = initialForm.startDate == null

    fun error(field: PiggyField): PiggyFieldError? = errors[field]
}

sealed interface PiggyBankEditorEvent {
    data class Saved(val piggyBankId: String) : PiggyBankEditorEvent
    data object Deleted : PiggyBankEditorEvent
    data class Failure(val error: Throwable) : PiggyBankEditorEvent
    data class Message(@StringRes val res: Int) : PiggyBankEditorEvent
}

internal const val PIGGY_MAX_NAME_LENGTH = 255
internal const val PIGGY_MAX_NOTES_LENGTH = 65_000

/** Dates the API accepts: strictly after 1970-01-01 and strictly before 2038-01-17. */
internal val PIGGY_MIN_DATE: LocalDate = LocalDate.of(1970, 1, 2)
internal val PIGGY_MAX_DATE: LocalDate = LocalDate.of(2038, 1, 16)

private val MAX_AMOUNT = BigDecimal("10019092020")

internal data class PiggyProblem(val error: PiggyFieldError, val eager: Boolean)

internal sealed interface TargetCheck {
    data object Empty : TargetCheck
    data class Invalid(val error: PiggyFieldError) : TargetCheck
    data class Valid(val amount: BigDecimal) : TargetCheck
}

internal fun checkTarget(text: String, decimals: Int): TargetCheck {
    if (text.isBlank()) return TargetCheck.Empty
    val places = decimals.coerceIn(0, 12)
    val amount = parseAmount(text, maxFractionDigits = places)
        ?: return TargetCheck.Invalid(PiggyFieldError.Local(R.string.piggy_error_invalid))
    if (amount.signum() <= 0) return TargetCheck.Invalid(PiggyFieldError.Local(R.string.piggy_error_positive))
    if (amount.stripTrailingZeros().scale() > places) {
        return TargetCheck.Invalid(
            if (places == 0) {
                PiggyFieldError.Local(R.string.piggy_error_whole)
            } else {
                PiggyFieldError.LocalPlural(R.plurals.piggy_error_decimals, places)
            },
        )
    }
    if (amount >= MAX_AMOUNT) return TargetCheck.Invalid(PiggyFieldError.Local(R.string.piggy_editor_error_target_too_large))
    return TargetCheck.Valid(amount)
}

private fun inApiRange(date: LocalDate): Boolean = !date.isBefore(PIGGY_MIN_DATE) && !date.isAfter(PIGGY_MAX_DATE)

/**
 * Local checks: name 1..255, at least one account and all accounts in one currency, a positive target (when the
 * switch is on) with the currency's decimals, the target date strictly after the start date (when there is one).
 */
internal fun validatePiggyBank(
    form: PiggyBankForm,
    accounts: List<PiggyAccountOption>,
    decimals: Int,
): Map<PiggyField, PiggyProblem> {
    val problems = LinkedHashMap<PiggyField, PiggyProblem>()
    fun add(field: PiggyField, res: Int, eager: Boolean, vararg args: Any) {
        problems.putIfAbsent(field, PiggyProblem(PiggyFieldError.Local(res, args.toList()), eager))
    }

    val name = form.name.trim()
    when {
        name.isEmpty() -> add(PiggyField.NAME, R.string.piggy_editor_error_name_required, eager = false)
        name.length > PIGGY_MAX_NAME_LENGTH ->
            add(PiggyField.NAME, R.string.piggy_editor_error_name_too_long, eager = true, PIGGY_MAX_NAME_LENGTH)
    }

    val chosen = form.accountIds.mapNotNull { id -> accounts.firstOrNull { it.id == id } }
    when {
        chosen.isEmpty() -> add(PiggyField.ACCOUNTS, R.string.piggy_editor_error_accounts_required, eager = false)
        chosen.map { it.currency.code }.distinct().size > 1 ->
            add(PiggyField.ACCOUNTS, R.string.piggy_editor_error_accounts_currency, eager = true)
    }

    if (form.hasTarget) {
        when (val target = checkTarget(form.targetAmount, decimals)) {
            TargetCheck.Empty -> add(PiggyField.TARGET_AMOUNT, R.string.piggy_editor_error_target_required, eager = false)
            is TargetCheck.Invalid -> problems[PiggyField.TARGET_AMOUNT] = PiggyProblem(target.error, eager = true)
            is TargetCheck.Valid -> Unit
        }
    }

    if (form.startDate != null && !inApiRange(form.startDate)) add(PiggyField.START_DATE, R.string.piggy_editor_error_date_range, eager = true)
    form.targetDate?.let { target ->
        when {
            form.startDate != null && !target.isAfter(form.startDate) ->
                add(PiggyField.TARGET_DATE, R.string.piggy_editor_error_target_date_after_start, eager = true)
            !inApiRange(target) -> add(PiggyField.TARGET_DATE, R.string.piggy_editor_error_date_range, eager = true)
        }
    }
    if (form.notes.length > PIGGY_MAX_NOTES_LENGTH) add(PiggyField.NOTES, R.string.piggy_editor_error_notes_too_long, eager = true)
    return problems
}

internal fun visiblePiggyErrors(
    problems: Map<PiggyField, PiggyProblem>,
    serverErrors: Map<PiggyField, PiggyFieldError>,
    showAll: Boolean,
): Map<PiggyField, PiggyFieldError> {
    val result = LinkedHashMap<PiggyField, PiggyFieldError>()
    problems.forEach { (field, problem) -> if (showAll || problem.eager) result[field] = problem.error }
    result.putAll(serverErrors)
    return result
}

/**
 * Builds the draft for the API. [initial] is the loaded form when editing (null = new); [storedCurrency] the stored
 * currency. The currency id comes from the first chosen account and, when editing, is only sent when it changes
 * (the server changes it without checking the accounts). The group is only sent when it changed ("" removes it).
 * [moneyRemovalConfirmed] = the user agreed to the [SaveConfirmation]. Call only after [validatePiggyBank] returned no
 * problems.
 */
internal fun PiggyBankForm.toDraft(
    accounts: List<PiggyAccountOption>,
    decimals: Int,
    initial: PiggyBankForm?,
    storedCurrency: Currency?,
    moneyRemovalConfirmed: Boolean = false,
): PiggyBankDraft {
    val chosen = accountIds.mapNotNull { id -> accounts.firstOrNull { it.id == id } }
    val currency = chosen.first().currency
    val target = if (hasTarget) (checkTarget(targetAmount, decimals) as TargetCheck.Valid).amount else null
    val trimmedGroup = group.trim()
    val trimmedNotes = notes.trim()
    return PiggyBankDraft(
        name = name.trim(),
        accountIds = chosen.map { it.id },
        targetAmount = target,
        currencyId = when {
            initial == null -> currency.id.ifBlank { null }
            storedCurrency != null && storedCurrency.code == currency.code -> null
            else -> currency.id.ifBlank { null }
        },
        startDate = startDate,
        targetDate = targetDate,
        notes = if (initial == null) trimmedNotes.ifEmpty { null } else trimmedNotes,
        groupTitle = when {
            initial == null -> trimmedGroup.ifEmpty { null }
            trimmedGroup == initial.group.trim() -> null
            else -> trimmedGroup
        },
        moneyRemovalConfirmed = moneyRemovalConfirmed,
    )
}

/** Maps a server field key ("target_amount", "accounts.0.account_id", ...) to a field. */
internal fun piggyFieldForServerKey(key: String): PiggyField? = when (key.substringBefore('.')) {
    "name" -> PiggyField.NAME
    "accounts", "account_id", "transaction_currency_id", "transaction_currency_code" -> PiggyField.ACCOUNTS
    "target_amount" -> PiggyField.TARGET_AMOUNT
    "start_date" -> PiggyField.START_DATE
    "target_date" -> PiggyField.TARGET_DATE
    "notes" -> PiggyField.NOTES
    "object_group_title", "object_group_id" -> PiggyField.GROUP
    else -> null
}

/** Whether [option] can be added next to [selected] (one currency per piggy bank). */
internal fun isCompatible(option: PiggyAccountOption, selected: List<PiggyAccountOption>): Boolean =
    selected.isEmpty() || selected.first().currency.code == option.currency.code

/**
 * Monthly amount still needed to reach [target] by [targetDate], counted in whole months from today (or a later
 * start), like the list screen; null when it does not apply.
 */
internal fun monthlyToSave(
    target: BigDecimal?,
    saved: BigDecimal,
    startDate: LocalDate?,
    targetDate: LocalDate?,
    today: LocalDate,
    decimals: Int,
): BigDecimal? {
    if (target == null || targetDate == null || targetDate.isBefore(today)) return null
    val left = target.subtract(saved)
    if (left.signum() <= 0) return null
    val from = if (startDate != null && startDate.isAfter(today)) startDate else today
    val months = ChronoUnit.MONTHS.between(from, targetDate)
    val result = if (months > 0) left.divide(BigDecimal.valueOf(months), decimals.coerceIn(0, 8), RoundingMode.CEILING) else left
    return result.takeIf { it.signum() > 0 }
}
