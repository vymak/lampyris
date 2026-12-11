package cz.vymak.lampyris.data.api.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Typed request bodies of the management API. Bodies where an explicit JSON null means something different from an
 * omitted key (accounts, tags, piggy banks, subscriptions, budgets, recurrences, ...) are built as JsonObject in
 * data/repository/ManagementWriteRequests.kt instead. FireflyJson has explicitNulls = false, so null properties below
 * are OMITTED, never sent as null.
 */

/** POST/PUT rule-groups. [description] null = omitted (create); "" clears it (update). Never send nulls here. */
@Serializable
data class RuleGroupWriteRequest(
    val title: String,
    val description: String? = null,
    val active: Boolean,
)

/**
 * POST/PUT rules. Every field is always sent: on PUT, `triggers` and `actions` REPLACE the stored lists, and a null
 * would wipe them (the server accepts `"triggers": null`). [strict] is sent explicitly (the server default is false).
 */
@Serializable
data class RuleWriteRequest(
    val title: String,
    val description: String,
    @SerialName("rule_group_id") val ruleGroupId: String,
    /** Moment: store-journal, update-journal or manual-activation. */
    val trigger: String,
    val active: Boolean,
    val strict: Boolean,
    @SerialName("stop_processing") val stopProcessing: Boolean,
    val triggers: List<RuleTriggerWrite>,
    val actions: List<RuleActionWrite>,
)

/** Every key is always present (a missing `value` key makes the server fail with 500). [order] = index + 1. */
@Serializable
data class RuleTriggerWrite(
    val type: String,
    val value: String,
    val prohibited: Boolean,
    val active: Boolean,
    @SerialName("stop_processing") val stopProcessing: Boolean,
    val order: Int,
)

/** Every key is always present; [value] is "" for actions without a value. [order] = index + 1. */
@Serializable
data class RuleActionWrite(
    val type: String,
    val value: String,
    val active: Boolean,
    @SerialName("stop_processing") val stopProcessing: Boolean,
    val order: Int,
)

/** PUT rules/{id} that only moves the rule inside its group (1-based position). */
@Serializable
data class RuleOrderRequest(val order: Int)

/** PUT rules/{id} with only `active`: scalars are partial, the trigger and action lists stay untouched. */
@Serializable
data class RuleActiveRequest(val active: Boolean)

/** PUT object-groups/{id}. [order] null = omitted (unchanged). */
@Serializable
data class ObjectGroupUpdateRequest(
    val title: String,
    val order: Int? = null,
)

/** POST budgets/{id}/limits. [start] must be strictly before [end]; [currencyCode] null = primary currency. */
@Serializable
data class BudgetLimitStoreRequest(
    val start: String,
    val end: String,
    val amount: String,
    @SerialName("currency_code") val currencyCode: String? = null,
)

/** PUT budgets/{id}/limits/{limitId}: only the amount (> 0; zero means DELETE instead). */
@Serializable
data class BudgetLimitUpdateRequest(val amount: String)
