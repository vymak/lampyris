package cz.vymak.lampyris.ui.rules

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment

/*
 * Form model of the rule editor and its pure logic: conversion from/to the domain model, local validation and the
 * mapping of server field errors (FireflyException.Validation) to fields.
 */

/**
 * One condition or one action of the form. [key] is a local id (stable list key, error target). [type] may be a key
 * the app does not know; it is sent back unchanged. [active] and [stopProcessing] are kept as loaded.
 */
@Immutable
data class RuleItemRow(
    val key: Long,
    val type: String,
    val value: String,
    /** Triggers only: negation. */
    val prohibited: Boolean = false,
    val active: Boolean = true,
    val stopProcessing: Boolean = false,
)

@Immutable
data class RuleForm(
    val title: String = "",
    val groupId: String? = null,
    val description: String = "",
    val active: Boolean = true,
    /** true = all conditions must match. */
    val strict: Boolean = true,
    val stopProcessing: Boolean = false,
    val moment: RuleTriggerMoment = RuleTriggerMoment.STORE,
    val triggers: List<RuleItemRow> = emptyList(),
    val actions: List<RuleItemRow> = emptyList(),
)

/** A place in the form an error belongs to. */
sealed interface RuleFieldKey {
    data object Title : RuleFieldKey
    data object Group : RuleFieldKey
    data object Description : RuleFieldKey
    data object Moment : RuleFieldKey
    data object Triggers : RuleFieldKey
    data object Actions : RuleFieldKey
    data class Row(val key: Long) : RuleFieldKey
}

/** A field error: a local message or the server's text. */
sealed interface RuleFieldError {
    data class Local(@StringRes val res: Int) : RuleFieldError
    data class Server(val message: String) : RuleFieldError
}

/**
 * Builds the editor rows of a loaded rule; [nextKey] hands out the local row keys. [decimals] of the primary currency say
 * how amounts are read; the form has to be validated and sent with the same ones.
 */
fun Rule.toForm(nextKey: () -> Long, decimals: Int = RuleValues.DEFAULT_DECIMALS): RuleForm = RuleForm(
    title = title,
    groupId = groupId,
    description = description.orEmpty(),
    active = active,
    strict = strict,
    stopProcessing = stopProcessing,
    moment = moment,
    triggers = triggers.map { it.toRow(nextKey(), decimals) },
    actions = actions.map { it.toRow(nextKey(), decimals) },
)

private fun RuleTrigger.toRow(key: Long, decimals: Int): RuleItemRow = RuleItemRow(
    key = key,
    type = type,
    value = RuleValues.editableTrigger(type, value, decimals),
    prohibited = prohibited,
    active = active,
    stopProcessing = stopProcessing,
)

private fun RuleAction.toRow(key: Long, decimals: Int): RuleItemRow = RuleItemRow(
    key = key,
    type = type,
    value = RuleValues.editableAction(type, value, decimals),
    active = active,
    stopProcessing = stopProcessing,
)

/**
 * The draft that is sent. EVERY row is sent in form order (also inactive ones and unknown keys), so the server's
 * error keys `triggers.N` / `actions.N` point at form row N. Values are normalized ([RuleValues]).
 *
 * The description is always sent as the plain text of the form ("" clears it): the repository writes it as given
 * (a null would also clear it) and un-escapes the server's HTML escaping when it reads rules.
 */
fun RuleForm.toDraft(decimals: Int = RuleValues.DEFAULT_DECIMALS): RuleDraft = RuleDraft(
    groupId = groupId.orEmpty(),
    title = title.trim(),
    description = description.trim(),
    active = active,
    strict = strict,
    stopProcessing = stopProcessing,
    moment = moment,
    triggers = triggers.map { row ->
        RuleTrigger(
            type = row.type,
            value = RuleValues.normalizeTrigger(row.type, row.value, decimals),
            prohibited = row.prohibited,
            active = row.active,
            stopProcessing = row.stopProcessing,
        )
    },
    actions = actions.map { row ->
        RuleAction(
            type = row.type,
            value = RuleValues.normalizeAction(row.type, row.value, decimals),
            active = row.active,
            stopProcessing = row.stopProcessing,
        )
    },
)

/**
 * The full draft of an existing rule with its stored values, for the quick changes of the rule list (active switch).
 * The complete trigger and action lists and the (already un-escaped) description are included: an update replaces
 * the lists and writes the description as given.
 */
fun Rule.toDraft(): RuleDraft = RuleDraft(
    groupId = groupId,
    title = title,
    description = description.orEmpty(),
    active = active,
    strict = strict,
    stopProcessing = stopProcessing,
    moment = moment,
    triggers = triggers,
    actions = actions,
)

/** Local validation of the whole form; empty = the form can be sent. */
fun validateRuleForm(
    form: RuleForm,
    groups: List<RuleGroup>,
    decimals: Int = RuleValues.DEFAULT_DECIMALS,
): Map<RuleFieldKey, RuleFieldError> {
    val errors = LinkedHashMap<RuleFieldKey, RuleFieldError>()
    val title = form.title.trim()
    when {
        title.isEmpty() -> errors[RuleFieldKey.Title] = RuleFieldError.Local(R.string.rules_error_title_required)
        title.length > RuleCatalog.MAX_TITLE_LENGTH ->
            errors[RuleFieldKey.Title] = RuleFieldError.Local(R.string.rules_error_title_too_long)
    }
    if (form.groupId.isNullOrBlank() || groups.none { it.id == form.groupId }) {
        errors[RuleFieldKey.Group] = RuleFieldError.Local(R.string.rules_error_group_required)
    }
    if (form.description.trim().length > RuleCatalog.MAX_DESCRIPTION_LENGTH) {
        errors[RuleFieldKey.Description] = RuleFieldError.Local(R.string.rules_error_description_too_long)
    }
    form.triggers.forEach { row ->
        RuleValues.validateTrigger(row.type, RuleValues.normalizeTrigger(row.type, row.value, decimals))?.let {
            errors[RuleFieldKey.Row(row.key)] = RuleFieldError.Local(it.messageRes)
        }
    }
    form.actions.forEach { row ->
        RuleValues.validateAction(row.type, RuleValues.normalizeAction(row.type, row.value, decimals))?.let {
            errors[RuleFieldKey.Row(row.key)] = RuleFieldError.Local(it.messageRes)
        }
    }
    if (form.triggers.none { it.active }) {
        errors[RuleFieldKey.Triggers] = RuleFieldError.Local(R.string.rules_error_no_active_trigger)
    }
    if (form.actions.none { it.active }) {
        errors[RuleFieldKey.Actions] = RuleFieldError.Local(R.string.rules_error_no_active_action)
    }
    return errors
}

private val ROW_ERROR_KEY = Regex("""^(triggers|actions)\.(\d+)(\..*)?$""")

/**
 * Maps the server's 422 field keys to form fields. [sent] is the form whose draft was sent (row N of the draft is
 * row N of the form). Returns the mapped errors and the messages that fit no field.
 */
fun mapServerErrors(
    fieldErrors: Map<String, List<String>>,
    sent: RuleForm,
): Pair<Map<RuleFieldKey, RuleFieldError>, List<String>> {
    val mapped = LinkedHashMap<RuleFieldKey, RuleFieldError>()
    val unmapped = ArrayList<String>()
    for ((field, messages) in fieldErrors) {
        val message = messages.firstOrNull { it.isNotBlank() } ?: continue
        val target: RuleFieldKey? = when (field) {
            // "Rule must have at least one trigger/action." is reported under title as well.
            "title" -> RuleFieldKey.Title
            "description" -> RuleFieldKey.Description
            "rule_group_id", "rule_group_title" -> RuleFieldKey.Group
            "trigger" -> RuleFieldKey.Moment
            "triggers" -> RuleFieldKey.Triggers
            "actions" -> RuleFieldKey.Actions
            else -> ROW_ERROR_KEY.matchEntire(field)?.let { match ->
                val isTrigger = match.groupValues[1] == "triggers"
                val index = match.groupValues[2].toIntOrNull()
                val rows = if (isTrigger) sent.triggers else sent.actions
                index?.let { rows.getOrNull(it) }?.let { RuleFieldKey.Row(it.key) }
                    ?: if (isTrigger) RuleFieldKey.Triggers else RuleFieldKey.Actions
            }
        }
        if (target == null) {
            unmapped += message
        } else if (target !in mapped) {
            mapped[target] = RuleFieldError.Server(message)
        }
    }
    return mapped to unmapped
}
