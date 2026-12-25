package cz.vymak.lampyris.data.api.dto

import cz.vymak.lampyris.data.api.FlexibleStringMapSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One dataset of a chart endpoint (the response is a bare JSON array of these). It has no account/category id,
 * only a [label] (the account name for chart/account/overview). [entries] maps an ATOM datetime (line charts) or a
 * fixed word (bar charts) to a decimal string; PHP sends `[]` instead of `{}` when it is empty.
 */
@Serializable
data class ChartDataSetDto(
    val label: String? = null,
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
    val period: String? = null,
    @Serializable(with = FlexibleStringMapSerializer::class)
    val entries: Map<String, String> = emptyMap(),
    /** [entries] in the primary currency; empty unless the server converts. */
    @Serializable(with = FlexibleStringMapSerializer::class)
    @SerialName("pc_entries") val pcEntries: Map<String, String> = emptyMap(),
)

/**
 * A row of the insight endpoints (bare JSON array). Group rows have [id] and [name]; total rows have neither.
 * [difference] is a decimal string: negative for expense endpoints, positive for income endpoints.
 * There is no currency symbol or decimals in these rows.
 */
@Serializable
data class InsightEntryDto(
    val id: String? = null,
    val name: String? = null,
    val difference: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
)

/**
 * One value of GET summary/basic. The response is an object keyed by dynamic names ("spent-in-CZK", ...) or `[]`
 * when empty, so it is decoded from a JsonElement. `monetary_value` is a string in practice (number per spec);
 * `title`, `value_parsed` and `sub_title` are localized display texts and are ignored.
 */
@Serializable
data class SummaryEntryDto(
    val key: String? = null,
    @SerialName("monetary_value") val monetaryValue: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("no_available_budgets") val noAvailableBudgets: Boolean? = null,
)
