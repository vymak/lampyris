package cz.vymak.lampyris.data.api.dto

import cz.vymak.lampyris.data.api.FlexibleListSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Attributes of a subscription (formerly bill; GET subscriptions?start&end, resource type is still "bills").
 * Without both dates [paidDates]/[payDates] are empty and [nextExpectedMatch] is null. With them, [payDates] may
 * hold a single date AFTER `end` (the next expected one) while [nextExpectedMatch] stays null.
 * `next_expected_match_diff` is a localized sentence and is ignored.
 */
@Serializable
data class SubscriptionAttributes(
    val name: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_name") val currencyName: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("amount_min") val amountMin: String? = null,
    @SerialName("amount_max") val amountMax: String? = null,
    @SerialName("amount_avg") val amountAvg: String? = null,
    val date: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("repeat_freq") val repeatFreq: String? = null,
    val skip: Int? = null,
    val active: Boolean? = null,
    val order: Int? = null,
    val notes: String? = null,
    @SerialName("object_group_id") val objectGroupId: String? = null,
    @SerialName("object_group_title") val objectGroupTitle: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    @SerialName("paid_dates") val paidDates: List<PaidDateDto> = emptyList(),
    @Serializable(with = FlexibleListSerializer::class)
    @SerialName("pay_dates") val payDates: List<String> = emptyList(),
    @SerialName("next_expected_match") val nextExpectedMatch: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

/** A transaction matched to a subscription; amounts are positive. */
@Serializable
data class PaidDateDto(
    @SerialName("transaction_group_id") val transactionGroupId: String? = null,
    @SerialName("transaction_journal_id") val transactionJournalId: String? = null,
    val date: String? = null,
    val amount: String? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("foreign_amount") val foreignAmount: String? = null,
    @SerialName("foreign_currency_id") val foreignCurrencyId: String? = null,
    @SerialName("foreign_currency_code") val foreignCurrencyCode: String? = null,
    @SerialName("foreign_currency_symbol") val foreignCurrencySymbol: String? = null,
    @SerialName("foreign_currency_decimal_places") val foreignCurrencyDecimalPlaces: Int? = null,
)
