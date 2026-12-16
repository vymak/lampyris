package cz.vymak.lampyris.data.api.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Attributes of an account resource (GET accounts, GET accounts/{id}).
 *
 * `type` is the SHORT lowercase type of the response (asset, expense, revenue, cash, liabilities, initial-balance,
 * reconciliation, import; "" for liability-credit accounts), not the full name used in transaction splits.
 * `current_balance` is in the account currency, rounded to its decimals; `pc_*` fields are null unless the user
 * enabled conversion to the primary currency.
 */
@Serializable
data class AccountAttributes(
    val active: Boolean? = null,
    val order: Int? = null,
    val name: String? = null,
    val type: String? = null,
    @SerialName("account_role") val accountRole: String? = null,
    @SerialName("object_group_id") val objectGroupId: String? = null,
    @SerialName("object_group_title") val objectGroupTitle: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_name") val currencyName: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("primary_currency_id") val primaryCurrencyId: String? = null,
    @SerialName("primary_currency_name") val primaryCurrencyName: String? = null,
    @SerialName("primary_currency_code") val primaryCurrencyCode: String? = null,
    @SerialName("primary_currency_symbol") val primaryCurrencySymbol: String? = null,
    @SerialName("primary_currency_decimal_places") val primaryCurrencyDecimalPlaces: Int? = null,
    @SerialName("current_balance") val currentBalance: String? = null,
    /** Part of [currentBalance]. */
    @SerialName("virtual_balance") val virtualBalance: String? = null,
    @SerialName("pc_current_balance") val pcCurrentBalance: String? = null,
    @SerialName("current_balance_date") val currentBalanceDate: String? = null,
    val notes: String? = null,
    @SerialName("account_number") val accountNumber: String? = null,
    val iban: String? = null,
    @SerialName("liability_type") val liabilityType: String? = null,
    @SerialName("liability_direction") val liabilityDirection: String? = null,
    @SerialName("include_net_worth") val includeNetWorth: Boolean? = null,
    @SerialName("last_activity") val lastActivity: String? = null,
)
