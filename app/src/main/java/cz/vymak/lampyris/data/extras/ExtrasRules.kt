package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.api.dto.InsightEntryDto
import cz.vymak.lampyris.data.api.dto.Resource
import cz.vymak.lampyris.data.repository.CurrencyResolver
import cz.vymak.lampyris.data.repository.namedAmounts
import cz.vymak.lampyris.data.repository.toDecimalOrNull
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal

/**
 * Rules shared by [RemoteExtrasRepository] and [DemoExtrasRepository]: local checks of a new link before any request,
 * the messages of link errors (in the UI language), mapping of the link DTOs and of insight rows, and list orders.
 */
internal object ExtrasRules {

    const val FIELD_LINK_TYPE = "link_type_id"
    const val FIELD_INWARD = "inward_id"
    const val FIELD_OUTWARD = "outward_id"
    const val FIELD_NOTES = "notes"

    /** Longest link note the server accepts (`max:32768`). */
    const val MAX_NOTES_LENGTH = 32_768

    /**
     * Display name of the "withdrawals without a tag" entry of [cz.vymak.lampyris.domain.ExtrasRepository.expensesByTag]
     * in the UI language. Only a label: the entry is recognised by its null id.
     */
    val NO_TAG_NAME: String get() = AppTexts.string(R.string.data_no_tag)

    // Messages in the UI language (read on every use, so a language change applies at once).
    val ALREADY_LINKED: String get() = AppTexts.string(R.string.data_link_already_linked)
    val SAME_JOURNAL: String get() = AppTexts.string(R.string.data_link_same_journal)
    val UNKNOWN_JOURNAL: String get() = AppTexts.string(R.string.data_link_unknown_journal)
    val UNKNOWN_LINK_TYPE: String get() = AppTexts.string(R.string.data_link_unknown_type)
    val NOTES_TOO_LONG: String get() = AppTexts.string(R.string.data_link_notes_too_long)

    /** A database id: digits only, greater than zero; null otherwise. */
    fun idOf(raw: String?): Long? = raw?.trim()?.takeIf { text -> text.isNotEmpty() && text.all { it in '0'..'9' } }
        ?.toLongOrNull()?.takeIf { it > 0 }

    /**
     * The body of a new link after the local checks (every id a positive number, the two journals different, notes
     * not too long); whether the type and the journals exist is up to the server. Notes are trimmed; blank notes are
     * left out. Throws [FireflyException.Validation] with messages in
     * the UI language keyed by the API field names.
     */
    fun storeRequest(
        linkTypeId: String,
        inwardJournalId: String,
        outwardJournalId: String,
        notes: String?,
    ): TransactionLinkStoreRequest {
        val errors = LinkedHashMap<String, List<String>>()
        val type = idOf(linkTypeId)
        val inward = idOf(inwardJournalId)
        val outward = idOf(outwardJournalId)
        val note = notes?.trim()?.takeIf { it.isNotEmpty() }
        if (type == null) errors[FIELD_LINK_TYPE] = listOf(UNKNOWN_LINK_TYPE)
        if (inward == null) errors[FIELD_INWARD] = listOf(UNKNOWN_JOURNAL)
        if (outward == null) errors[FIELD_OUTWARD] = listOf(UNKNOWN_JOURNAL)
        if (inward != null && inward == outward) {
            errors[FIELD_INWARD] = listOf(SAME_JOURNAL)
            errors[FIELD_OUTWARD] = listOf(SAME_JOURNAL)
        }
        if (note != null && note.length > MAX_NOTES_LENGTH) errors[FIELD_NOTES] = listOf(NOTES_TOO_LONG)
        if (type == null || inward == null || outward == null || errors.isNotEmpty()) throw validation(errors)
        return TransactionLinkStoreRequest(linkTypeId = type, inwardId = inward, outwardId = outward, notes = note)
    }

    /** [FireflyException.Validation] with the first message as its text. */
    fun validation(fieldErrors: Map<String, List<String>>): FireflyException.Validation =
        FireflyException.Validation(fieldErrors.values.first().first(), fieldErrors)

    /** The pair is linked already (both journal fields carry the message, like the server's 422). */
    fun alreadyLinked(): FireflyException.Validation =
        validation(linkedMapOf(FIELD_INWARD to listOf(ALREADY_LINKED), FIELD_OUTWARD to listOf(ALREADY_LINKED)))

    fun unknownLinkType(): FireflyException.Validation = validation(mapOf(FIELD_LINK_TYPE to listOf(UNKNOWN_LINK_TYPE)))

    /**
     * The after-hook message of `POST transaction-links` for a pair that is linked already. It is hard-coded English
     * (not translated) in v6.7.15: "Already have a link between inward and outward."
     */
    fun isAlreadyLinkedMessage(message: String): Boolean = message.contains("already have a link", ignoreCase = true)

    /** Hard-coded English messages for a journal that is missing, deleted or not the user's ("Invalid inward ID."). */
    fun isUnknownJournalMessage(message: String): Boolean =
        message.contains("is unknown", ignoreCase = true) ||
            message.contains("invalid inward id", ignoreCase = true) ||
            message.contains("invalid outward id", ignoreCase = true)

    /** True when the link joins [a] and [b], in either direction. */
    fun TransactionLink.connects(a: String, b: String): Boolean =
        (inwardJournalId == a && outwardJournalId == b) || (inwardJournalId == b && outwardJournalId == a)

    /** Link types by name (ignoring case), then by numeric id. */
    val linkTypeOrder: Comparator<LinkType> = compareBy<LinkType, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        .thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
        .thenBy { it.id }

    /** Links by numeric id (the order they were created in). */
    val linkOrder: Comparator<TransactionLink> = compareBy<TransactionLink> { it.id.toLongOrNull() ?: Long.MAX_VALUE }
        .thenBy { it.id }

    /** Largest first; ties by name, then currency, so the order is stable between loads. */
    val namedAmountOrder: Comparator<NamedAmount> = compareByDescending<NamedAmount> { it.amount }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        .thenBy { it.currency.code }
}

/** Null when the type has no name (cannot be shown or matched). A missing `editable` counts as user-made. */
internal fun Resource<LinkTypeAttributes>.toLinkType(): LinkType? {
    val a = attributes
    val name = a.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return LinkType(
        id = id.trim(),
        name = name,
        inward = a.inward?.trim().orEmpty(),
        outward = a.outward?.trim().orEmpty(),
        editable = a.editable ?: true,
    )
}

/** Null when a journal id or the type id is missing. Blank notes become null. */
internal fun Resource<TransactionLinkAttributes>.toTransactionLink(): TransactionLink? {
    val a = attributes
    val inward = a.inwardId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val outward = a.outwardId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val type = a.linkTypeId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return TransactionLink(
        id = id.trim(),
        linkTypeId = type,
        inwardJournalId = inward,
        outwardJournalId = outward,
        notes = a.notes?.takeIf { it.isNotBlank() },
    )
}

/**
 * Insight group rows (plus the per-currency totals of [noneRows], named [noneName] with id null) as positive
 * [NamedAmount]s per currency, zero rows dropped, largest first ([cz.vymak.lampyris.data.repository.namedAmounts]).
 *
 * Rows without an id are dropped: on expense/tag they are the foreign-currency rows the v6.7.15 TagController
 * overwrites instead of summing (no id, no name, wrong amount). Rows of the same (id, currency) are summed, so every
 * object appears at most once per currency (list keys stay unique).
 */
internal fun insightAmounts(
    rows: List<InsightEntryDto>,
    noneRows: List<InsightEntryDto>,
    noneName: String,
    resolver: CurrencyResolver,
): List<NamedAmount> {
    val merged = rows
        .filter { !it.id.isNullOrBlank() }
        .groupBy { row -> row.id!!.trim() to resolver.resolve(row.currencyId, row.currencyCode).code }
        .map { (key, group) ->
            val values = group.mapNotNull { it.difference.toDecimalOrNull() }
            val first = group.first()
            first.copy(
                id = key.first,
                name = group.firstNotNullOfOrNull { row -> row.name?.takeIf { it.isNotBlank() } } ?: first.name,
                difference = values.takeIf { it.isNotEmpty() }?.fold(BigDecimal.ZERO, BigDecimal::add)?.toPlainString(),
            )
        }
    return namedAmounts(merged, noneRows, noneName, resolver).sortedWith(ExtrasRules.namedAmountOrder)
}
