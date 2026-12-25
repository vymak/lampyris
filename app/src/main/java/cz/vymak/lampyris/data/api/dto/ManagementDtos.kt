package cz.vymak.lampyris.data.api.dto

import cz.vymak.lampyris.data.api.FlexibleListSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * Response DTOs of the management API (phase 2, see docs/API_MANAGEMENT_NOTES.md). Like every DTO here, all fields
 * are nullable with defaults, so a missing or null field never fails the whole response. Ids are strings; numbers
 * are accepted too (FireflyJson.isLenient).
 */

/**
 * GET accounts/{id} with every field the account editor needs ([AccountAttributes] holds only list fields).
 * [openingBalance] is "0" and [openingBalanceDate] null without an opening balance; [openingBalanceDate] and
 * [monthlyPaymentDate] are ATOM datetimes. [interest]/[interestPeriod] are only set for liabilities, [creditCardType]
 * and [monthlyPaymentDate] only for asset accounts with role ccAsset. [interestPeriod] may hold a value that PUT no
 * longer accepts (weekly, quarterly, half-year).
 */
@Serializable
data class AccountDetailAttributes(
    val active: Boolean? = null,
    val name: String? = null,
    val type: String? = null,
    @SerialName("account_role") val accountRole: String? = null,
    @SerialName("object_group_id") val objectGroupId: String? = null,
    @SerialName("object_group_title") val objectGroupTitle: String? = null,
    @SerialName("object_has_currency_setting") val objectHasCurrencySetting: Boolean? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("opening_balance") val openingBalance: String? = null,
    @SerialName("opening_balance_date") val openingBalanceDate: String? = null,
    @SerialName("virtual_balance") val virtualBalance: String? = null,
    val notes: String? = null,
    @SerialName("monthly_payment_date") val monthlyPaymentDate: String? = null,
    @SerialName("credit_card_type") val creditCardType: String? = null,
    @SerialName("account_number") val accountNumber: String? = null,
    val iban: String? = null,
    val bic: String? = null,
    @SerialName("liability_type") val liabilityType: String? = null,
    @SerialName("liability_direction") val liabilityDirection: String? = null,
    val interest: String? = null,
    @SerialName("interest_period") val interestPeriod: String? = null,
    @SerialName("include_net_worth") val includeNetWorth: Boolean? = null,
)

/**
 * GET tags/{tagOrId}. The location fields are kept as raw JSON numbers, so an update can send them back unchanged
 * (a tag PUT without them deletes the stored location).
 */
@Serializable
data class TagDetailAttributes(
    val tag: String? = null,
    val date: String? = null,
    val description: String? = null,
    val latitude: JsonElement? = null,
    val longitude: JsonElement? = null,
    @SerialName("zoom_level") val zoomLevel: JsonElement? = null,
)

/** GET subscriptions/{id} with the fields of the subscription editor (incl. [extensionDate]). Dates are ATOM. */
@Serializable
data class SubscriptionDetailAttributes(
    val name: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("amount_min") val amountMin: String? = null,
    @SerialName("amount_max") val amountMax: String? = null,
    val date: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("extension_date") val extensionDate: String? = null,
    @SerialName("repeat_freq") val repeatFreq: String? = null,
    val skip: Int? = null,
    val active: Boolean? = null,
    val notes: String? = null,
    @SerialName("object_group_id") val objectGroupId: String? = null,
    @SerialName("object_group_title") val objectGroupTitle: String? = null,
)

/** Object group ("object_groups"): GET object-groups, object-groups/{id}. */
@Serializable
data class ObjectGroupAttributes(
    val title: String? = null,
    val order: Int? = null,
)

/** Rule group ("rule_groups"). Titles and descriptions of groups are NOT HTML-escaped. */
@Serializable
data class RuleGroupAttributes(
    val title: String? = null,
    val description: String? = null,
    val order: Int? = null,
    val active: Boolean? = null,
)

/**
 * Rule ("rules"). [description] is HTML-escaped by the server (`&amp;`, `&quot;`, ...). [trigger] is the moment
 * (store-journal, update-journal, manual-activation); [triggers] never contain the internal `user_action` row.
 * [order] is 1-based within the group and may have gaps.
 */
@Serializable
data class RuleAttributes(
    @SerialName("rule_group_id") val ruleGroupId: String? = null,
    @SerialName("rule_group_title") val ruleGroupTitle: String? = null,
    val title: String? = null,
    val description: String? = null,
    val order: Int? = null,
    val active: Boolean? = null,
    val strict: Boolean? = null,
    @SerialName("stop_processing") val stopProcessing: Boolean? = null,
    val trigger: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val triggers: List<RuleTriggerDto> = emptyList(),
    @Serializable(with = FlexibleListSerializer::class)
    val actions: List<RuleActionDto> = emptyList(),
    @SerialName("updated_at") val updatedAt: String? = null,
)

/** A rule trigger as read; negation is [prohibited] (the type has no "-" prefix). */
@Serializable
data class RuleTriggerDto(
    val type: String? = null,
    val value: String? = null,
    val prohibited: Boolean? = null,
    val order: Int? = null,
    val active: Boolean? = null,
    @SerialName("stop_processing") val stopProcessing: Boolean? = null,
)

@Serializable
data class RuleActionDto(
    val type: String? = null,
    val value: String? = null,
    val order: Int? = null,
    val active: Boolean? = null,
    @SerialName("stop_processing") val stopProcessing: Boolean? = null,
)

/**
 * Recurring transaction ("recurrences"). Dates are ATOM at midnight in the server zone. [nrOfRepetitions] is null
 * when not limited by count. [type] is withdrawal, deposit or transfer.
 */
@Serializable
data class RecurrenceAttributes(
    val type: String? = null,
    val title: String? = null,
    val description: String? = null,
    @SerialName("first_date") val firstDate: String? = null,
    @SerialName("latest_date") val latestDate: String? = null,
    @SerialName("repeat_until") val repeatUntil: String? = null,
    @SerialName("nr_of_repetitions") val nrOfRepetitions: Int? = null,
    @SerialName("apply_rules") val applyRules: Boolean? = null,
    val active: Boolean? = null,
    val notes: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val repetitions: List<RecurrenceRepetitionDto> = emptyList(),
    @Serializable(with = FlexibleListSerializer::class)
    val transactions: List<RecurrenceTransactionDto> = emptyList(),
    @SerialName("updated_at") val updatedAt: String? = null,
)

/** [moment] is always a string; [weekend] 1..4; [description] is localized server text (display only). */
@Serializable
data class RecurrenceRepetitionDto(
    val id: String? = null,
    val type: String? = null,
    val moment: String? = null,
    val skip: Int? = null,
    val weekend: Int? = null,
    val description: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val occurrences: List<String> = emptyList(),
)

/**
 * One transaction of a recurrence. [id] is the recurrence-transaction id (needed on every PUT). [foreignAmount] can
 * be "" (web UI) or null; both mean none. The subscription link is [subscriptionId] when read (`bill_id` on input).
 */
@Serializable
data class RecurrenceTransactionDto(
    val id: String? = null,
    val description: String? = null,
    val amount: String? = null,
    @SerialName("foreign_amount") val foreignAmount: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_name") val currencyName: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("foreign_currency_id") val foreignCurrencyId: String? = null,
    @SerialName("foreign_currency_code") val foreignCurrencyCode: String? = null,
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("source_name") val sourceName: String? = null,
    @SerialName("destination_id") val destinationId: String? = null,
    @SerialName("destination_name") val destinationName: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val tags: List<String> = emptyList(),
    @SerialName("category_id") val categoryId: String? = null,
    @SerialName("category_name") val categoryName: String? = null,
    @SerialName("budget_id") val budgetId: String? = null,
    @SerialName("budget_name") val budgetName: String? = null,
    @SerialName("piggy_bank_id") val piggyBankId: String? = null,
    @SerialName("piggy_bank_name") val piggyBankName: String? = null,
    @SerialName("subscription_id") val subscriptionId: String? = null,
    @SerialName("subscription_name") val subscriptionName: String? = null,
)
