package cz.vymak.lampyris.data.api.dto

import cz.vymak.lampyris.data.api.FlexibleListSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Attributes of a piggy bank (GET piggy-banks, piggy-banks/{id}). Since 6.2.0 a piggy bank can span several
 * accounts ([accounts], each with its own saved amount). [targetAmount] null means "no target";
 * [percentage] is null without a target or with nothing saved; [leftToSave] has 12 unrounded decimals.
 */
@Serializable
data class PiggyBankAttributes(
    val name: String? = null,
    val percentage: String? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("target_date") val targetDate: String? = null,
    val order: Int? = null,
    val active: Boolean? = null,
    val notes: String? = null,
    @SerialName("object_group_id") val objectGroupId: String? = null,
    @SerialName("object_group_title") val objectGroupTitle: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val accounts: List<PiggyBankAccountDto> = emptyList(),
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_name") val currencyName: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("target_amount") val targetAmount: String? = null,
    @SerialName("current_amount") val currentAmount: String? = null,
    @SerialName("left_to_save") val leftToSave: String? = null,
)

@Serializable
data class PiggyBankAccountDto(
    @SerialName("account_id") val accountId: String? = null,
    val name: String? = null,
    @SerialName("current_amount") val currentAmount: String? = null,
)

/**
 * Body of PUT piggy-banks/{id} that changes saved amounts. [accounts] must list EVERY linked account: the server
 * syncs the links, so an omitted account would be detached and lose its money.
 */
@Serializable
data class PiggyBankUpdateRequest(
    val accounts: List<PiggyBankAccountUpdate>,
)

/** [currentAmount] is the NEW ABSOLUTE amount on that account; null (omitted) keeps the stored amount. */
@Serializable
data class PiggyBankAccountUpdate(
    @SerialName("account_id") val accountId: String,
    @SerialName("current_amount") val currentAmount: String? = null,
)
