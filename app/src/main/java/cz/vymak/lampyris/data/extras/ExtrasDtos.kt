package cz.vymak.lampyris.data.extras

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * DTOs of the link endpoints (LinkTypeTransformer, TransactionLinkTransformer in v6.7.15). Every field is optional so a
 * malformed item is dropped by the mapper instead of failing the whole list. Ids arrive as strings; numbers are
 * accepted too (FireflyJson is lenient).
 */

/** `data.attributes` of a link type (JSON:API type `link_types`). Phrases are the raw English DB values. */
@Serializable
internal data class LinkTypeAttributes(
    val name: String? = null,
    /** Read from the OUTWARD journal's side, e.g. "is (partially) refunded by". */
    val inward: String? = null,
    /** Read from the INWARD journal's side, e.g. "(partially) refunds". */
    val outward: String? = null,
    /** False for the four seeded types (Related, Refund, Paid, Reimbursement). */
    val editable: Boolean? = null,
)

/**
 * `data.attributes` of a transaction link (JSON:API type `transaction_links`). [inwardId] is the database source
 * journal, [outwardId] the destination journal; both are JOURNAL ids. The type's name and phrases are not included.
 */
@Serializable
internal data class TransactionLinkAttributes(
    @SerialName("link_type_id") val linkTypeId: String? = null,
    @SerialName("inward_id") val inwardId: String? = null,
    @SerialName("outward_id") val outwardId: String? = null,
    /** Null when there is no note. */
    val notes: String? = null,
)

/**
 * Body of `POST transaction-links`. The ids are sent as JSON NUMBERS: the server's `different:outward_id` rule is a
 * strict `===`, so `5` and `"5"` would pass it and store a self-link. [notes] is omitted when null
 * (FireflyJson has explicitNulls = false); no other field has a default.
 */
@Serializable
internal data class TransactionLinkStoreRequest(
    @SerialName("link_type_id") val linkTypeId: Long,
    @SerialName("inward_id") val inwardId: Long,
    @SerialName("outward_id") val outwardId: Long,
    val notes: String? = null,
)
