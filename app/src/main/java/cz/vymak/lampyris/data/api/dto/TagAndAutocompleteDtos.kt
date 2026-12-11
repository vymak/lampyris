package cz.vymak.lampyris.data.api.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Attributes of a tag (GET tags). [date] is "YYYY-MM-DD" or null. */
@Serializable
data class TagAttributes(
    val tag: String? = null,
    val description: String? = null,
    val date: String? = null,
)

/**
 * Item of GET autocomplete/accounts (bare JSON array, active accounts only). [type] is the full account type
 * ("Asset account"). `currency_*` falls back to the primary currency; `account_currency_*` is the account's own.
 * [nameWithBalance] is formatted by the server in the user's locale (display only).
 */
@Serializable
data class AutocompleteAccountDto(
    val id: String? = null,
    val name: String? = null,
    @SerialName("name_with_balance") val nameWithBalance: String? = null,
    val active: Boolean? = null,
    val type: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_name") val currencyName: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("account_currency_id") val accountCurrencyId: String? = null,
    @SerialName("account_currency_name") val accountCurrencyName: String? = null,
    @SerialName("account_currency_code") val accountCurrencyCode: String? = null,
    @SerialName("account_currency_symbol") val accountCurrencySymbol: String? = null,
    @SerialName("account_currency_decimal_places") val accountCurrencyDecimalPlaces: Int? = null,
)

/**
 * Item of the other autocomplete endpoints (bare JSON arrays): categories and budgets `{id, name}`, tags
 * `{id, name, tag}`, transactions `{id (journal id), transaction_group_id, name, description}`.
 */
@Serializable
data class AutocompleteItemDto(
    val id: String? = null,
    val name: String? = null,
    val tag: String? = null,
    val description: String? = null,
    @SerialName("transaction_group_id") val transactionGroupId: String? = null,
    val active: Boolean? = null,
)
