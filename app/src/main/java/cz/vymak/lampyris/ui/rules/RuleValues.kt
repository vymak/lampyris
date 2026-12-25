package cz.vymak.lampyris.ui.rules

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.ui.format.decimalSeparator
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.parseAmount
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeParseException

/*
 * Pure helpers for rule values: what is sent (normalization), what the server would reject or silently ignore
 * (validation, docs/API_MANAGEMENT_NOTES.md section 3 "Value rules" and section 4), and how values read in Czech
 * (summaries).
 */

/** Why a trigger or action value is not acceptable. */
enum class RuleValueError(@StringRes val messageRes: Int) {
    REQUIRED(R.string.rules_error_value_required),
    TOO_LONG(R.string.rules_error_value_too_long),
    QUOTE(R.string.rules_error_value_quote),
    AMOUNT(R.string.rules_error_amount),
    AMOUNT_ZERO(R.string.rules_error_amount_zero),
    DATE(R.string.rules_error_date),
    TRIGGER_DATE(R.string.rules_error_trigger_date),
    ID(R.string.rules_error_id),
    ID_LIST(R.string.rules_error_id_list),
    TRANSACTION_TYPE(R.string.rules_error_transaction_type),
}

object RuleValues {

    /** Decimals of most currencies; an amount field reads "1.250" as 1.25 only for a currency with three. */
    const val DEFAULT_DECIMALS = 2

    private val AMOUNT = Regex("""^\d+([.,]\d+)?$""")
    private val ISO_DATE = Regex("""^(19|20)\d{2}-\d{2}-\d{2}$""")
    private val PARTIAL_DATE = Regex("""^(\d{4}|xxxx)-(\d{2}|xx)-(\d{2}|xx)$""", RegexOption.IGNORE_CASE)
    private val YEAR = Regex("""^(19|20)\d{2}$""")
    private val RELATIVE_DATE = Regex("""^[+-]\d+[dwmqy](\s+[+-]\d+[dwmqy])*$""", RegexOption.IGNORE_CASE)
    private val DATE_KEYWORDS = setOf(
        "today", "yesterday", "tomorrow",
        "start of this week", "end of this week",
        "start of this month", "end of this month",
        "start of this quarter", "end of this quarter",
        "start of this year", "end of this year",
    )
    private val SINGLE_ID = Regex("""^[1-9]\d*$""")
    private val ID_LIST = Regex("""^[1-9]\d*(,[1-9]\d*)*$""")
    private val SPACES = Regex("""[\s  ]""")

    /** An action value the server treats as an expression (when its expression engine is enabled). */
    fun isExpression(value: String): Boolean = value.length > 1 && value.startsWith("=")

    /**
     * The trigger value as it is sent: "true" for triggers without a value, amounts with a dot and no separators, ids
     * without spaces, everything else trimmed. Values of unknown keys are kept exactly as they are. A rule has no
     * currency, so [decimals] are those of the primary one.
     */
    fun normalizeTrigger(type: String, value: String, decimals: Int = DEFAULT_DECIMALS): String {
        val spec = RuleCatalog.trigger(type) ?: return value
        return normalize(spec.kind, value, isTrigger = true, decimals)
    }

    /** The action value as it is sent ("" for actions without a value); expressions are only trimmed. */
    fun normalizeAction(type: String, value: String, decimals: Int = DEFAULT_DECIMALS): String {
        val spec = RuleCatalog.action(type) ?: return value
        if (isExpression(value.trim())) return value.trim()
        return normalize(spec.kind, value, isTrigger = false, decimals)
    }

    /** The server's reading of an amount: a comma is a decimal point, thousands are not separated. */
    private fun serverAmount(value: String): String = value.replace(SPACES, "").replace(',', '.')

    /**
     * A typed amount as it is sent. It is read like in every other amount field of a currency with [decimals] ("1,250" is
     * 1250 for two, the server would take it for 1.25); what those fields refuse, such as more decimals ("0,125"), goes
     * with a dot only.
     */
    private fun normalizeAmount(value: String, decimals: Int): String {
        val plain = serverAmount(value)
        val typed = parseAmount(value, decimals) ?: return plain
        return if (AMOUNT.matches(plain) && plain.toBigDecimal().compareTo(typed) == 0) plain else typed.toPlainString()
    }

    /** A stored trigger value as the editor shows it, see [editable]. */
    fun editableTrigger(type: String, value: String, decimals: Int = DEFAULT_DECIMALS): String =
        editable(RuleCatalog.trigger(type)?.kind, value, decimals)

    /**
     * A stored action value as the editor shows it. An action with a comma in its amount does nothing on the server, which
     * replaces it only in triggers. There is no number to keep: the user sees what is stored, and it is read like a typed
     * one when the rule is saved.
     */
    fun editableAction(type: String, value: String, decimals: Int = DEFAULT_DECIMALS): String =
        if (',' in value) value else editable(RuleCatalog.action(type)?.kind, value, decimals)

    /**
     * An amount like "1.250" is 1.25 on the server but would be sent as 1250 when the rule is saved again, so it is
     * written in a way that keeps the number: "1.25", and "1.2340" for "1.234".
     */
    private fun editable(kind: RuleValueKind?, value: String, decimals: Int): String {
        if (kind != RuleValueKind.AMOUNT) return value
        val stored = serverAmount(value).takeIf { AMOUNT.matches(it) }?.toBigDecimal() ?: return value
        fun sameWhenSent(text: String) = normalizeAmount(text, decimals).toBigDecimalOrNull()?.compareTo(stored) == 0
        if (sameWhenSent(value)) return value
        val text = stored.stripTrailingZeros().toPlainString()
        return if (sameWhenSent(text)) text else "${text}0"
    }

    private fun normalize(kind: RuleValueKind, value: String, isTrigger: Boolean, decimals: Int): String = when (kind) {
        RuleValueKind.NONE -> if (isTrigger) RuleCatalog.NO_VALUE_TRIGGER else RuleCatalog.NO_VALUE_ACTION
        RuleValueKind.AMOUNT -> normalizeAmount(value, decimals)
        RuleValueKind.ID -> value.replace(SPACES, "")
        RuleValueKind.TRANSACTION_TYPE -> value.trim().lowercase()
        else -> value.trim()
    }

    /** Problem with a NORMALIZED trigger value, or null when the server will accept and use it. */
    fun validateTrigger(type: String, value: String): RuleValueError? {
        val spec = RuleCatalog.trigger(type)
            ?: return if (value.length > RuleCatalog.MAX_VALUE_LENGTH) RuleValueError.TOO_LONG else null
        if (spec.kind == RuleValueKind.NONE) return null
        if (value.isBlank()) return RuleValueError.REQUIRED
        if (value.length > RuleCatalog.MAX_VALUE_LENGTH) return RuleValueError.TOO_LONG
        // The rule engine wraps the value in "..." when it builds the search query.
        if ('"' in value) return RuleValueError.QUOTE
        return when (spec.kind) {
            RuleValueKind.AMOUNT -> if (AMOUNT.matches(value)) null else RuleValueError.AMOUNT
            RuleValueKind.DATE -> if (isTriggerDate(value)) null else RuleValueError.TRIGGER_DATE
            RuleValueKind.ID -> if (type in RuleCatalog.SINGLE_ID_TRIGGERS) {
                if (SINGLE_ID.matches(value)) null else RuleValueError.ID
            } else {
                if (ID_LIST.matches(value)) null else RuleValueError.ID_LIST
            }
            RuleValueKind.TRANSACTION_TYPE ->
                if (value in RuleCatalog.TRANSACTION_TYPE_VALUES) null else RuleValueError.TRANSACTION_TYPE
            else -> null
        }
    }

    /** Problem with a NORMALIZED action value, or null when it can be sent. */
    fun validateAction(type: String, value: String): RuleValueError? {
        val spec = RuleCatalog.action(type)
            ?: return if (value.length > RuleCatalog.MAX_VALUE_LENGTH) RuleValueError.TOO_LONG else null
        if (spec.kind == RuleValueKind.NONE) return null
        if (value.isBlank()) return if (spec.valueOptional) null else RuleValueError.REQUIRED
        if (value.length > RuleCatalog.MAX_VALUE_LENGTH) return RuleValueError.TOO_LONG
        if (isExpression(value)) return null
        return when (spec.kind) {
            RuleValueKind.AMOUNT -> when {
                !AMOUNT.matches(value) -> RuleValueError.AMOUNT
                value.toBigDecimalOrNull()?.signum() == 0 -> RuleValueError.AMOUNT_ZERO
                else -> null
            }
            RuleValueKind.DATE -> if (parseIsoDate(value) != null) null else RuleValueError.DATE
            else -> null
        }
    }

    /** Date formats of the server's date parser (ParseDateString): ISO date, keyword, relative or partial date. */
    fun isTriggerDate(value: String): Boolean {
        val v = value.trim()
        return when {
            ISO_DATE.matches(v) -> parseIsoDate(v) != null
            v.lowercase() in DATE_KEYWORDS -> true
            RELATIVE_DATE.matches(v) -> true
            PARTIAL_DATE.matches(v) -> true
            YEAR.matches(v) -> true
            else -> false
        }
    }

    fun parseIsoDate(value: String): LocalDate? =
        if (!ISO_DATE.matches(value.trim())) {
            null
        } else {
            try {
                LocalDate.parse(value.trim())
            } catch (_: DateTimeParseException) {
                null
            }
        }
}

/** Czech label of a transaction_type trigger value, or null for a value the app does not know. */
@StringRes
fun transactionTypeValueLabelRes(value: String): Int? = when (value.trim().lowercase()) {
    "withdrawal" -> R.string.common_type_withdrawal
    "deposit" -> R.string.common_type_deposit
    "transfer" -> R.string.common_type_transfer
    "opening balance" -> R.string.common_type_opening_balance
    "reconciliation" -> R.string.common_type_reconciliation
    "liability credit" -> R.string.common_type_liability_credit
    else -> null
}

/** How a stored value reads in the UI language: dates and amounts formatted, transaction types translated. */
fun displayValue(resources: Resources, kind: RuleValueKind?, value: String): String = when (kind) {
    RuleValueKind.DATE -> RuleValues.parseIsoDate(value)?.let(::formatDate) ?: value
    RuleValueKind.AMOUNT -> if (RuleValues.isExpression(value)) value else value.replace('.', decimalSeparator())
    RuleValueKind.TRANSACTION_TYPE -> transactionTypeValueLabelRes(value)?.let { resources.getString(it) } ?: value
    else -> value
}

/** Lower-cases the first letter of a label for use inside a sentence, but keeps acronyms ("ID", "SEPA"). */
internal fun String.decapitalizeLabel(): String {
    if (isEmpty() || !first().isUpperCase()) return this
    if (length > 1 && get(1).isUpperCase()) return this
    return first().lowercase() + substring(1)
}

/** "popis obsahuje „Rohlik“", "neplatí, že má štítky"; unknown keys read as "key „value“". */
fun triggerPhrase(resources: Resources, trigger: RuleTrigger): String {
    val spec = RuleCatalog.trigger(trigger.type)
    val label = triggerLabel(resources, trigger.type).let { if (spec != null) it.decapitalizeLabel() else it }
    val withValue = if (spec?.kind == RuleValueKind.NONE || (spec == null && trigger.value == RuleCatalog.NO_VALUE_TRIGGER)) {
        label
    } else {
        resources.getString(R.string.rules_summary_value, label, displayValue(resources, spec?.kind, trigger.value))
    }
    return if (trigger.prohibited) resources.getString(R.string.rules_summary_not, withValue) else withValue
}

/** "kategorie Potraviny", "bez rozpočtu"; unknown keys read as "key: value". */
fun actionPhrase(resources: Resources, action: RuleAction): String {
    val spec = RuleCatalog.action(action.type)
        ?: return if (action.value.isEmpty()) action.type else "${action.type}: ${action.value}"
    return when {
        spec.kind == RuleValueKind.NONE -> resources.getString(spec.summaryRes)
        action.value.isBlank() -> resources.getString(spec.labelRes).decapitalizeLabel()
        else -> resources.getString(spec.summaryRes, displayValue(resources, spec.kind, action.value))
    }
}

/**
 * Short human summary of a rule: "Když popis obsahuje „Rohlik“ → kategorie Potraviny". Only active conditions and
 * actions are listed; at most two of each, the rest as "(+n)".
 */
fun buildRuleSummary(resources: Resources, rule: Rule): String {
    val conditions = rule.triggers.filter { it.active }.map { triggerPhrase(resources, it) }
    val conditionPart = if (conditions.isEmpty()) {
        resources.getString(R.string.rules_summary_no_conditions)
    } else {
        val joinRes = if (rule.strict) R.string.rules_summary_join_and else R.string.rules_summary_join_or
        val shown = conditions.take(2).reduce { acc, next -> resources.getString(joinRes, acc, next) }
        resources.getString(R.string.rules_summary_when, withMore(resources, shown, conditions.size - 2))
    }
    val actions = rule.actions.filter { it.active }.map { actionPhrase(resources, it) }
    val actionPart = if (actions.isEmpty()) {
        resources.getString(R.string.rules_summary_no_actions)
    } else {
        withMore(resources, actions.take(2).joinToString(", "), actions.size - 2)
    }
    return resources.getString(R.string.rules_summary, conditionPart, actionPart)
}

private fun withMore(resources: Resources, text: String, more: Int): String =
    if (more > 0) resources.getString(R.string.rules_summary_more, text, more) else text

@Composable
fun ruleSummary(rule: Rule): String {
    val resources = LocalResources.current
    return remember(rule, resources) { buildRuleSummary(resources, rule) }
}

@StringRes
fun momentLabelRes(moment: RuleTriggerMoment): Int = when (moment) {
    RuleTriggerMoment.STORE -> R.string.rules_moment_store
    RuleTriggerMoment.UPDATE -> R.string.rules_moment_update
    RuleTriggerMoment.MANUAL -> R.string.rules_moment_manual
}

@StringRes
fun momentShortLabelRes(moment: RuleTriggerMoment): Int = when (moment) {
    RuleTriggerMoment.STORE -> R.string.rules_moment_short_store
    RuleTriggerMoment.UPDATE -> R.string.rules_moment_short_update
    RuleTriggerMoment.MANUAL -> R.string.rules_moment_short_manual
}

/** Lower case without diacritics, for matching search queries ("rohlik" finds "Rohlík"). */
internal fun String.searchKey(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

/** True when the rule deletes transactions (an active delete_transaction action). */
val Rule.deletesTransactions: Boolean
    get() = actions.any { it.active && it.type == RuleCatalog.DELETE_TRANSACTION }
