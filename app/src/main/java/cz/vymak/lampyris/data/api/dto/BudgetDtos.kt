package cz.vymak.lampyris.data.api.dto

import cz.vymak.lampyris.data.api.FlexibleListSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A "sum entry" of the spent/earned arrays of budgets, budget limits and categories. [sum] is negative for spent
 * and positive for earned. [currencyId] is a JSON NUMBER in budgets/categories and a string in budget limits
 * (FireflyJson.isLenient decodes both into the String).
 */
@Serializable
data class SumEntryDto(
    val sum: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_name") val currencyName: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
)

/**
 * Attributes of a budget (GET budgets?start&end). [spent] is null without both dates; with them, withdrawals in the
 * range per currency (negative sums). The currency fields are null when the budget has no auto-budget.
 */
@Serializable
data class BudgetAttributes(
    val active: Boolean? = null,
    val name: String? = null,
    val order: Int? = null,
    val notes: String? = null,
    @SerialName("auto_budget_type") val autoBudgetType: String? = null,
    @SerialName("auto_budget_period") val autoBudgetPeriod: String? = null,
    @SerialName("auto_budget_amount") val autoBudgetAmount: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_name") val currencyName: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("primary_currency_id") val primaryCurrencyId: String? = null,
    @SerialName("primary_currency_name") val primaryCurrencyName: String? = null,
    @SerialName("primary_currency_code") val primaryCurrencyCode: String? = null,
    @SerialName("primary_currency_symbol") val primaryCurrencySymbol: String? = null,
    @SerialName("primary_currency_decimal_places") val primaryCurrencyDecimalPlaces: Int? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val spent: List<SumEntryDto> = emptyList(),
    /** [spent] in the primary currency. Filled also when the server does not convert, but then not right. */
    @Serializable(with = FlexibleListSerializer::class)
    @SerialName("pc_spent") val pcSpent: List<SumEntryDto>? = null,
)

/**
 * Attributes of a budget limit (GET budget-limits?start&end). [start]/[end] are ATOM datetimes (end at 23:59:59).
 * [spent] covers the limit's own period and currency (negative sums). v6.7.15 always computes it: `[]` means
 * nothing was spent; null (field absent) means not reported. [period] can be "".
 */
@Serializable
data class BudgetLimitAttributes(
    val start: String? = null,
    val end: String? = null,
    @SerialName("budget_id") val budgetId: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_name") val currencyName: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    val amount: String? = null,
    val period: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val spent: List<SumEntryDto>? = null,
    val notes: String? = null,
)

/**
 * Attributes of a category (GET categories?start&end). [spent] (negative) and [earned] (positive) are null without
 * both dates. `last_activity` uses the Carbon JSON format (UTC with microseconds, "...000000Z").
 */
@Serializable
data class CategoryAttributes(
    val name: String? = null,
    val notes: String? = null,
    val color: String? = null,
    @SerialName("last_activity") val lastActivity: String? = null,
    @SerialName("object_group_id") val objectGroupId: String? = null,
    @SerialName("object_group_title") val objectGroupTitle: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val spent: List<SumEntryDto> = emptyList(),
    @Serializable(with = FlexibleListSerializer::class)
    val earned: List<SumEntryDto> = emptyList(),
    /** [spent] and [earned] in the primary currency. Filled also when the server does not convert, but then not right. */
    @Serializable(with = FlexibleListSerializer::class)
    @SerialName("pc_spent") val pcSpent: List<SumEntryDto>? = null,
    @Serializable(with = FlexibleListSerializer::class)
    @SerialName("pc_earned") val pcEarned: List<SumEntryDto>? = null,
)
