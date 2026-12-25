package cz.vymak.lampyris.data.api.dto

import cz.vymak.lampyris.data.api.FlexibleListSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Attributes of a transaction GROUP (GET transactions, transactions/{id}, accounts/{id}/transactions, search, ...).
 * The resource id is the group id; each element of [transactions] is one split (transaction journal).
 */
@Serializable
data class TransactionGroupAttributes(
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("group_title") val groupTitle: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val transactions: List<TransactionSplitDto> = emptyList(),
)

/**
 * One split as the API returns it. `amount` is always positive with 12 decimals; `type` is lowercase with spaces
 * ("opening balance", "liability credit"); `source_type`/`destination_type` are full names ("Asset account").
 * `bill_*` and `subscription_*` carry the same values (old and new name).
 */
@Serializable
data class TransactionSplitDto(
    @SerialName("transaction_journal_id") val transactionJournalId: String? = null,
    val type: String? = null,
    val date: String? = null,
    val order: Int? = null,
    @SerialName("currency_id") val currencyId: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("currency_name") val currencyName: String? = null,
    @SerialName("currency_symbol") val currencySymbol: String? = null,
    @SerialName("currency_decimal_places") val currencyDecimalPlaces: Int? = null,
    @SerialName("foreign_currency_id") val foreignCurrencyId: String? = null,
    @SerialName("foreign_currency_code") val foreignCurrencyCode: String? = null,
    @SerialName("foreign_currency_name") val foreignCurrencyName: String? = null,
    @SerialName("foreign_currency_symbol") val foreignCurrencySymbol: String? = null,
    @SerialName("foreign_currency_decimal_places") val foreignCurrencyDecimalPlaces: Int? = null,
    val amount: String? = null,
    @SerialName("foreign_amount") val foreignAmount: String? = null,
    /** [amount] in the primary currency; it can be old when the server does not convert. */
    @SerialName("pc_amount") val pcAmount: String? = null,
    @SerialName("primary_currency_id") val primaryCurrencyId: String? = null,
    @SerialName("primary_currency_code") val primaryCurrencyCode: String? = null,
    @SerialName("primary_currency_name") val primaryCurrencyName: String? = null,
    @SerialName("primary_currency_symbol") val primaryCurrencySymbol: String? = null,
    @SerialName("primary_currency_decimal_places") val primaryCurrencyDecimalPlaces: Int? = null,
    val description: String? = null,
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("source_name") val sourceName: String? = null,
    @SerialName("source_type") val sourceType: String? = null,
    @SerialName("destination_id") val destinationId: String? = null,
    @SerialName("destination_name") val destinationName: String? = null,
    @SerialName("destination_type") val destinationType: String? = null,
    @SerialName("budget_id") val budgetId: String? = null,
    @SerialName("budget_name") val budgetName: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    @SerialName("category_name") val categoryName: String? = null,
    @SerialName("bill_id") val billId: String? = null,
    @SerialName("bill_name") val billName: String? = null,
    @SerialName("subscription_id") val subscriptionId: String? = null,
    @SerialName("subscription_name") val subscriptionName: String? = null,
    val reconciled: Boolean? = null,
    val notes: String? = null,
    @Serializable(with = FlexibleListSerializer::class)
    val tags: List<String> = emptyList(),
    @SerialName("has_attachments") val hasAttachments: Boolean? = null,
    @SerialName("external_id") val externalId: String? = null,
)

/**
 * Body of POST transactions and PUT transactions/{id}. Null fields are omitted (FireflyJson has
 * explicitNulls = false), which on PUT means "keep the stored value"; send "" (or an empty list for tags) to clear.
 * `error_if_duplicate_hash` is only meaningful on POST.
 */
@Serializable
data class TransactionWriteRequest(
    @SerialName("error_if_duplicate_hash") val errorIfDuplicateHash: Boolean? = null,
    @SerialName("apply_rules") val applyRules: Boolean? = null,
    @SerialName("fire_webhooks") val fireWebhooks: Boolean? = null,
    @SerialName("group_title") val groupTitle: String? = null,
    val transactions: List<TransactionSplitWrite>,
)

/**
 * One split of [TransactionWriteRequest]. [currencyCode] only on a PUT that moves the split to an own account in another
 * currency: a create takes the currency of the own account whatever is sent, an update keeps the stored one unless it is
 * told, also when the account changes. [reconciled] only where it is meant: echoing `reconciled: true` would block edits
 * of reconciled splits. `bill_id` is the subscription link (v6.7.15 ignores `subscription_id` on input).
 */
@Serializable
data class TransactionSplitWrite(
    @SerialName("transaction_journal_id") val transactionJournalId: String? = null,
    val type: String? = null,
    val date: String? = null,
    val amount: String? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    val description: String? = null,
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("source_name") val sourceName: String? = null,
    @SerialName("destination_id") val destinationId: String? = null,
    @SerialName("destination_name") val destinationName: String? = null,
    @SerialName("category_name") val categoryName: String? = null,
    @SerialName("budget_id") val budgetId: String? = null,
    @SerialName("bill_id") val billId: String? = null,
    val tags: List<String>? = null,
    val notes: String? = null,
    @SerialName("foreign_amount") val foreignAmount: String? = null,
    @SerialName("foreign_currency_code") val foreignCurrencyCode: String? = null,
    /** The bank's id of an imported payment. Omitted on PUT (null), so an edit keeps the stored one. */
    @SerialName("external_id") val externalId: String? = null,
    /** Only a create that asks for it and the bulk edit of the mark; a full edit never sends it. */
    val reconciled: Boolean? = null,
    /** 0-based position in the form: the server lists splits by order ASC, then by journal id DESC. */
    val order: Int? = null,
)
