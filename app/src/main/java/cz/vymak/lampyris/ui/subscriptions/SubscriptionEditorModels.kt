package cz.vymak.lampyris.ui.subscriptions

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.formatAmountPlain
import cz.vymak.lampyris.ui.format.parseAmount
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/*
 * State, validation and pure helpers of the subscription editor (no Android apart from resource ids), kept separate
 * from the ViewModel so they can be unit-tested. Server rules: docs/API_MANAGEMENT_NOTES.md, section 5
 * (subscriptions) and the rules chapter.
 */

/** Fields of the form, also the targets of server validation errors. */
enum class SubscriptionField {
    NAME, AMOUNT_MIN, AMOUNT_MAX, CURRENCY, DATE, FREQUENCY, SKIP, END_DATE, EXTENSION_DATE, NOTES, GROUP, RULE_TEXT,
}

/** A problem with one field: a local check or the server's own message. */
sealed interface SubscriptionFieldError {
    data class Local(@StringRes val res: Int, val args: List<Any> = emptyList()) : SubscriptionFieldError
    data class LocalPlural(@PluralsRes val res: Int, val count: Int) : SubscriptionFieldError
    data class Server(val message: String) : SubscriptionFieldError
}

@Composable
internal fun SubscriptionFieldError?.text(): String? = when (this) {
    null -> null
    is SubscriptionFieldError.Local -> stringResource(res, *args.toTypedArray())
    is SubscriptionFieldError.LocalPlural -> pluralStringResource(res, count, count)
    is SubscriptionFieldError.Server -> message
}

/** Everything the user can type or pick. Amounts are the raw texts of the fields. */
@Immutable
data class SubscriptionForm(
    val name: String = "",
    /** "Pevná částka": the maximum follows the minimum and only one field is shown. */
    val fixedAmount: Boolean = true,
    val amountMin: String = "",
    val amountMax: String = "",
    val currencyCode: String? = null,
    /** First expected payment. */
    val date: LocalDate,
    /** Null when the stored frequency cannot be sent back through the API (e.g. "daily"): the user must pick one. */
    val frequency: RepeatFrequency? = RepeatFrequency.MONTHLY,
    /** "Každé N": the API's skip + 1, in 1..[MAX_EVERY]. */
    val every: Int = 1,
    val endDate: LocalDate? = null,
    val extensionDate: LocalDate? = null,
    val active: Boolean = true,
    val notes: String = "",
    val group: String = "",
    /** New subscriptions only: also create a rule that links matching transactions. */
    val createRule: Boolean = true,
    val ruleText: String = "",
    /** The user typed the rule text; until then it follows the name. */
    val ruleTextEdited: Boolean = false,
) {
    /** The maximum as sent: the minimum for a fixed amount. */
    val effectiveAmountMax: String get() = if (fixedAmount) amountMin else amountMax
}

/** What a new subscription starts with when it is made from a payment that repeats (the payment monitor). */
@Immutable
data class SubscriptionPrefill(
    val name: String,
    val amount: BigDecimal,
    val currencyCode: String?,
    /** The next payment. */
    val date: LocalDate,
    val frequency: RepeatFrequency,
    val every: Int = 1,
)

/** This empty form with [prefill]; [currencies] are the ones that can be chosen. */
internal fun SubscriptionForm.filledFrom(prefill: SubscriptionPrefill, currencies: List<Currency>): SubscriptionForm {
    val currency = currencies.firstOrNull { it.code.equals(prefill.currencyCode, ignoreCase = true) }
    val amount = formatAmountPlain(prefill.amount, currency?.decimals ?: 2)
    val name = prefill.name.trim().take(MAX_NAME_LENGTH)
    return copy(
        name = name,
        amountMin = amount,
        amountMax = amount,
        currencyCode = currency?.code ?: currencyCode,
        date = prefill.date,
        frequency = prefill.frequency,
        every = prefill.every.coerceIn(1, MAX_EVERY),
        ruleText = name,
    )
}

/** The subscription was created but its matching rule failed; the user can retry or continue without it. */
@Immutable
data class RuleFailure(
    val subscriptionId: String,
    val subscriptionName: String,
    val error: Throwable,
    val retrying: Boolean = false,
)

@Immutable
data class SubscriptionEditorUiState(
    val isNew: Boolean,
    val load: LoadState<Unit> = LoadState.Loading,
    val form: SubscriptionForm,
    /** The form as loaded (or the defaults of a new one), for the "discard changes?" check. */
    val initialForm: SubscriptionForm = form,
    val currencies: List<Currency> = emptyList(),
    /** Edit: the stored end date. The server's API cannot remove it, only change it ([datesRemovable]). */
    val storedEndDate: LocalDate? = null,
    /** Edit: the stored extension date (the server cannot remove it either). */
    val storedExtensionDate: LocalDate? = null,
    /** Stored end and extension dates can be removed: only in the offline mode, whose ledger has no such limit. */
    val datesRemovable: Boolean = false,
    /** Edit: the stored frequency when the API cannot accept it back (e.g. "daily"), else null. */
    val unsupportedFrequency: String? = null,
    /** Errors shown next to the fields (local checks merged with server errors). */
    val errors: Map<SubscriptionField, SubscriptionFieldError> = emptyMap(),
    val saving: Boolean = false,
    val deleting: Boolean = false,
    val ruleFailure: RuleFailure? = null,
    val today: LocalDate = LocalDate.now(),
) {
    val currency: Currency? get() = currencies.firstOrNull { it.code == form.currencyCode }
    val isLoaded: Boolean get() = load is LoadState.Success
    val dirty: Boolean get() = isLoaded && form != initialForm
    /** A request is running or the editor waits for the rule failure decision. */
    val busy: Boolean get() = saving || deleting || ruleFailure != null
    val canSave: Boolean get() = isLoaded && !busy
    val endDateLocked: Boolean get() = !datesRemovable && storedEndDate != null
    val extensionDateLocked: Boolean get() = !datesRemovable && storedExtensionDate != null

    /** A date is set that nobody will be able to remove here once it is saved: worth a warning. */
    val setsPermanentDate: Boolean
        get() = !datesRemovable && (
            (form.endDate != null && storedEndDate == null) || (form.extensionDate != null && storedExtensionDate == null)
            )

    fun error(field: SubscriptionField): SubscriptionFieldError? = errors[field]
}

/** One-shot events for the screen. */
sealed interface SubscriptionEditorEvent {
    data class Saved(val subscriptionId: String) : SubscriptionEditorEvent
    data object Deleted : SubscriptionEditorEvent
    data class Failure(val error: Throwable) : SubscriptionEditorEvent
    data class Message(@StringRes val res: Int) : SubscriptionEditorEvent
}

/** Texts of the server objects the editor creates (Czech, from string resources; passed in by the screen). */
data class MatchingRuleTexts(
    /** Format with one `%1$s` (the subscription name), e.g. "Pravidelná platba: %1$s". */
    val ruleTitleFormat: String,
    val ruleDescription: String,
    /** Title of the rule group created when the user has no active one. */
    val groupTitle: String,
    val groupDescription: String,
)

internal const val MAX_EVERY = 32 // skip 0..31
internal const val MAX_NAME_LENGTH = 255
internal const val MAX_NOTES_LENGTH = 32_768
internal const val MAX_RULE_VALUE_LENGTH = 255
internal const val MAX_RULE_TITLE_LENGTH = 100
internal const val MAX_RULE_GROUP_TITLE_LENGTH = 100

/** Dates the API accepts: strictly after 1970-01-02 and strictly before 2038-01-17. */
internal val MIN_API_DATE: LocalDate = LocalDate.of(1970, 1, 3)
internal val MAX_API_DATE: LocalDate = LocalDate.of(2038, 1, 16)

/** Amounts must be below this (IsValidPositiveAmount). */
private val MAX_AMOUNT = BigDecimal("10019092020")

/** Frequencies in the order of the chips. */
internal val EDITABLE_FREQUENCIES: List<RepeatFrequency> = listOf(
    RepeatFrequency.WEEKLY,
    RepeatFrequency.MONTHLY,
    RepeatFrequency.QUARTERLY,
    RepeatFrequency.HALF_YEAR,
    RepeatFrequency.YEARLY,
)

/** A local problem; [eager] ones are shown while typing, the others only after a save attempt. */
internal data class SubscriptionProblem(val error: SubscriptionFieldError, val eager: Boolean)

/** Result of parsing one amount field. */
internal sealed interface AmountCheck {
    data object Empty : AmountCheck
    data class Invalid(val error: SubscriptionFieldError) : AmountCheck
    data class Valid(val amount: BigDecimal) : AmountCheck
}

internal fun checkAmount(text: String, decimals: Int): AmountCheck {
    if (text.isBlank()) return AmountCheck.Empty
    val places = decimals.coerceIn(0, 12)
    val amount = parseAmount(text, maxFractionDigits = places)
        ?: return AmountCheck.Invalid(SubscriptionFieldError.Local(R.string.subs_editor_error_amount_invalid))
    if (amount.signum() <= 0) return AmountCheck.Invalid(SubscriptionFieldError.Local(R.string.subs_editor_error_amount_positive))
    if (amount.stripTrailingZeros().scale() > places) {
        return AmountCheck.Invalid(
            if (places == 0) {
                SubscriptionFieldError.Local(R.string.subs_editor_error_amount_whole)
            } else {
                SubscriptionFieldError.LocalPlural(R.plurals.subs_editor_error_amount_decimals, places)
            },
        )
    }
    if (amount >= MAX_AMOUNT) return AmountCheck.Invalid(SubscriptionFieldError.Local(R.string.subs_editor_error_amount_too_large))
    return AmountCheck.Valid(amount)
}

private fun dateInApiRange(date: LocalDate): Boolean = !date.isBefore(MIN_API_DATE) && !date.isAfter(MAX_API_DATE)

/**
 * Local checks of [form]. [decimals] are the decimals of the chosen currency; [isNew] enables the rule checks.
 * Mirrors the server: name 1..255, amounts > 0 with min <= max, end and extension dates strictly after the first
 * date, skip 0..31, rule trigger values non-empty, <= 255 characters and without double quotes.
 */
internal fun validateSubscription(
    form: SubscriptionForm,
    decimals: Int,
    isNew: Boolean,
): Map<SubscriptionField, SubscriptionProblem> {
    val problems = LinkedHashMap<SubscriptionField, SubscriptionProblem>()
    fun add(field: SubscriptionField, res: Int, eager: Boolean, vararg args: Any) {
        problems.putIfAbsent(field, SubscriptionProblem(SubscriptionFieldError.Local(res, args.toList()), eager))
    }

    val name = form.name.trim()
    when {
        name.isEmpty() -> add(SubscriptionField.NAME, R.string.subs_editor_error_name_required, eager = false)
        name.length > MAX_NAME_LENGTH -> add(SubscriptionField.NAME, R.string.subs_editor_error_name_too_long, eager = true, MAX_NAME_LENGTH)
    }

    val min = checkAmount(form.amountMin, decimals)
    val max = checkAmount(form.effectiveAmountMax, decimals)
    when (min) {
        AmountCheck.Empty -> add(SubscriptionField.AMOUNT_MIN, R.string.subs_editor_error_amount_required, eager = false)
        is AmountCheck.Invalid -> problems[SubscriptionField.AMOUNT_MIN] = SubscriptionProblem(min.error, eager = true)
        is AmountCheck.Valid -> Unit
    }
    if (!form.fixedAmount) {
        when (max) {
            AmountCheck.Empty -> add(SubscriptionField.AMOUNT_MAX, R.string.subs_editor_error_amount_required, eager = false)
            is AmountCheck.Invalid -> problems[SubscriptionField.AMOUNT_MAX] = SubscriptionProblem(max.error, eager = true)
            is AmountCheck.Valid -> if (min is AmountCheck.Valid && min.amount > max.amount) {
                add(SubscriptionField.AMOUNT_MAX, R.string.subs_editor_error_amount_range, eager = true)
            }
        }
    }

    if (form.currencyCode.isNullOrBlank()) add(SubscriptionField.CURRENCY, R.string.subs_editor_error_currency, eager = false)
    if (!dateInApiRange(form.date)) add(SubscriptionField.DATE, R.string.subs_editor_error_date_range, eager = true)
    if (form.frequency == null) add(SubscriptionField.FREQUENCY, R.string.subs_editor_error_frequency, eager = false)
    if (form.every !in 1..MAX_EVERY) add(SubscriptionField.SKIP, R.string.subs_editor_error_every, eager = true, MAX_EVERY)

    form.endDate?.let { end ->
        when {
            !end.isAfter(form.date) -> add(SubscriptionField.END_DATE, R.string.subs_editor_error_end_after_start, eager = true)
            !dateInApiRange(end) -> add(SubscriptionField.END_DATE, R.string.subs_editor_error_date_range, eager = true)
        }
    }
    form.extensionDate?.let { extension ->
        when {
            !extension.isAfter(form.date) ->
                add(SubscriptionField.EXTENSION_DATE, R.string.subs_editor_error_extension_after_start, eager = true)
            !dateInApiRange(extension) -> add(SubscriptionField.EXTENSION_DATE, R.string.subs_editor_error_date_range, eager = true)
        }
    }
    if (form.notes.length > MAX_NOTES_LENGTH) add(SubscriptionField.NOTES, R.string.subs_editor_error_notes_too_long, eager = true)

    if (isNew && form.createRule) {
        val text = form.ruleText.trim()
        when {
            text.isEmpty() -> add(SubscriptionField.RULE_TEXT, R.string.subs_editor_error_rule_text_required, eager = false)
            text.contains('"') -> add(SubscriptionField.RULE_TEXT, R.string.subs_editor_error_rule_text_quotes, eager = true)
            text.length > MAX_RULE_VALUE_LENGTH ->
                add(SubscriptionField.RULE_TEXT, R.string.subs_editor_error_rule_text_too_long, eager = true, MAX_RULE_VALUE_LENGTH)
        }
        // link_to_bill gets the name; its value column holds 255 characters as well.
    }
    return problems
}

/** Errors to show: eager problems always, the others after a save attempt; server errors win. */
internal fun visibleErrors(
    problems: Map<SubscriptionField, SubscriptionProblem>,
    serverErrors: Map<SubscriptionField, SubscriptionFieldError>,
    showAll: Boolean,
): Map<SubscriptionField, SubscriptionFieldError> {
    val result = LinkedHashMap<SubscriptionField, SubscriptionFieldError>()
    problems.forEach { (field, problem) -> if (showAll || problem.eager) result[field] = problem.error }
    result.putAll(serverErrors)
    return result
}

/**
 * Builds the draft for the API. [initial] is the loaded form when editing (null for a new subscription); the group
 * is only sent when it changed ("" removes it), so a rename and a group change are not mixed needlessly (the
 * server skips rewriting the rules of a renamed subscription when the same PUT sets a group).
 * Call only after [validateSubscription] returned no problems.
 */
internal fun SubscriptionForm.toDraft(decimals: Int, initial: SubscriptionForm?): SubscriptionDraft {
    val min = (checkAmount(amountMin, decimals) as AmountCheck.Valid).amount
    val max = (checkAmount(effectiveAmountMax, decimals) as AmountCheck.Valid).amount
    val trimmedGroup = group.trim()
    val trimmedNotes = notes.trim()
    return SubscriptionDraft(
        name = name.trim(),
        amountMin = min,
        amountMax = max,
        date = date,
        repeatFrequency = requireNotNull(frequency),
        skip = (every - 1).coerceIn(0, MAX_EVERY - 1),
        endDate = endDate,
        extensionDate = extensionDate,
        active = active,
        currencyCode = currencyCode,
        notes = if (initial == null) trimmedNotes.ifEmpty { null } else trimmedNotes,
        groupTitle = when {
            initial == null -> trimmedGroup.ifEmpty { null }
            trimmedGroup == initial.group.trim() -> null
            else -> trimmedGroup
        },
    )
}

/** Maps a server field key ("amount_min", "repeat_freq", ...) to a field; null when it has no field of its own. */
internal fun subscriptionFieldForServerKey(key: String, fixedAmount: Boolean): SubscriptionField? {
    val base = key.substringBefore('.')
    return when (base) {
        "name" -> SubscriptionField.NAME
        "amount_min" -> SubscriptionField.AMOUNT_MIN
        "amount_max" -> if (fixedAmount) SubscriptionField.AMOUNT_MIN else SubscriptionField.AMOUNT_MAX
        "currency_id", "currency_code" -> SubscriptionField.CURRENCY
        "date" -> SubscriptionField.DATE
        "repeat_freq" -> SubscriptionField.FREQUENCY
        "skip" -> SubscriptionField.SKIP
        "end_date" -> SubscriptionField.END_DATE
        "extension_date" -> SubscriptionField.EXTENSION_DATE
        "notes" -> SubscriptionField.NOTES
        "object_group_title", "object_group_id" -> SubscriptionField.GROUP
        else -> null
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Matching rule

/**
 * Amount window of the matching rule: the minimum minus 1 % rounded down and the maximum plus 1 % rounded up, both
 * to 2 decimals (the rule engine compares absolute amounts).
 */
internal fun ruleAmountBounds(min: BigDecimal, max: BigDecimal): Pair<BigDecimal, BigDecimal> {
    val lower = min.multiply(BigDecimal("0.99")).setScale(2, RoundingMode.FLOOR).max(BigDecimal.ZERO.setScale(2))
    val upper = max.multiply(BigDecimal("1.01")).setScale(2, RoundingMode.CEILING)
    return lower to upper
}

/**
 * [base] cut to [maxLength], made unique against [existing] (compared trimmed and ignoring case, as a MariaDB
 * collation would) by appending " (2)", " (3)", ...
 */
internal fun uniqueTitle(base: String, existing: Collection<String>, maxLength: Int): String {
    val taken = existing.mapTo(HashSet()) { it.trim().lowercase() }
    val trimmed = base.trim().take(maxLength).trim()
    if (trimmed.lowercase() !in taken) return trimmed
    for (n in 2..999) {
        val suffix = " ($n)"
        val candidate = trimmed.take((maxLength - suffix.length).coerceAtLeast(1)).trim() + suffix
        if (candidate.lowercase() !in taken) return candidate
    }
    return trimmed
}

/** What the matching rule is built from (captured when the subscription was created). */
internal data class MatchingRuleRequest(
    val subscriptionName: String,
    val descriptionText: String,
    val amountMin: BigDecimal,
    val amountMax: BigDecimal,
)

/**
 * The rule that links new transactions to the subscription: runs when a transaction is stored, all triggers must
 * match (description contains the text, amount inside the ±1 % window), action link_to_bill = subscription name.
 */
internal fun buildMatchingRule(
    request: MatchingRuleRequest,
    groupId: String,
    title: String,
    description: String,
): RuleDraft {
    val (lower, upper) = ruleAmountBounds(request.amountMin, request.amountMax)
    return RuleDraft(
        groupId = groupId,
        title = title,
        description = description,
        active = true,
        strict = true,
        stopProcessing = false,
        moment = RuleTriggerMoment.STORE,
        triggers = listOf(
            RuleTrigger(type = "description_contains", value = request.descriptionText.trim().take(MAX_RULE_VALUE_LENGTH)),
            RuleTrigger(type = "amount_more", value = lower.toPlainString()),
            RuleTrigger(type = "amount_less", value = upper.toPlainString()),
        ),
        actions = listOf(RuleAction(type = "link_to_bill", value = request.subscriptionName)),
    )
}

/** A throwaway [Subscription] for the "next payments" preview of the editor (only the schedule fields matter). */
internal fun SubscriptionForm.previewSubscription(currency: Currency): Subscription? {
    val freq = frequency ?: return null
    return Subscription(
        id = "preview",
        name = name,
        currency = currency,
        amountMin = BigDecimal.ONE,
        amountMax = BigDecimal.ONE,
        date = date,
        endDate = endDate,
        repeatFrequency = freq.apiValue,
        skip = (every - 1).coerceAtLeast(0),
        active = true,
        payDates = emptyList(),
        paidDates = emptyList(),
        nextExpectedMatch = null,
        notes = null,
        groupTitle = null,
    )
}
