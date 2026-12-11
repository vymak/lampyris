package cz.vymak.lampyris.ui.transactions

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.errorMessage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/*
 * Transaction links (Firefly III "transaction links", docs/PHASE4_NOTES.md part A).
 *
 * A link connects two transaction JOURNALS (splits), never groups. The server stores it as inward_id (source) and
 * outward_id (destination) and reads it as "<inward> {type.outward} <outward>", and from the other end as
 * "<outward> {type.inward} <inward>". Example: Refund with inward = the refund deposit D and outward = the purchase W:
 * "D (partially) refunds W" / "W is (partially) refunded by D". Only one link may exist per pair of journals,
 * whatever its type or direction.
 */

/** Which phrase of a [LinkType] reads from this transaction's point of view. */
enum class LinkDirection {
    /** This split is the link's inward side (inward_id): "Tato transakce {type.outward} <other>", e.g. "(částečně) vrací". */
    OUTWARD,

    /** This split is the outward side (outward_id): "Tato transakce {type.inward} <other>", e.g. "je (částečně) vrácena transakcí". */
    INWARD,
    ;

    fun reversed(): LinkDirection = if (this == OUTWARD) INWARD else OUTWARD
}

/** (inward_id, outward_id) of a link that reads "<own> {phrase of [direction]} <other>". */
internal fun linkEndpoints(direction: LinkDirection, ownJournalId: String, otherJournalId: String): Pair<String, String> =
    when (direction) {
        LinkDirection.OUTWARD -> ownJournalId to otherJournalId
        LinkDirection.INWARD -> otherJournalId to ownJournalId
    }

/**
 * The direction a new link starts with before the user swaps it. A withdrawal is usually the purchase that another
 * transaction (a refund deposit, a paying transfer, a reimbursement) refunds, pays for or reimburses, so it takes the
 * outward side ("je (částečně) vrácena transakcí …"); every other transaction starts as the one that refunds, pays
 * or reimburses. Two withdrawals start as [LinkDirection.OUTWARD].
 */
internal fun defaultLinkDirection(ownType: TransactionType, otherType: TransactionType?): LinkDirection =
    if (ownType == TransactionType.WITHDRAWAL && otherType != TransactionType.WITHDRAWAL) {
        LinkDirection.INWARD
    } else {
        LinkDirection.OUTWARD
    }

/**
 * The four link types Firefly III seeds (non-editable, global). Their phrases come from the API in English whatever
 * the user's language, so Lampyris shows its own Czech names and phrases for them; any other type is shown with the
 * server's texts.
 */
internal enum class DefaultLinkType(
    val apiName: String,
    @param:StringRes val nameRes: Int,
    @param:StringRes val outwardRes: Int,
    @param:StringRes val inwardRes: Int,
) {
    RELATED(
        "Related",
        R.string.tx_link_type_related,
        R.string.tx_link_phrase_related,
        R.string.tx_link_phrase_related,
    ),
    REFUND(
        "Refund",
        R.string.tx_link_type_refund,
        R.string.tx_link_phrase_refund_outward,
        R.string.tx_link_phrase_refund_inward,
    ),
    PAID(
        "Paid",
        R.string.tx_link_type_paid,
        R.string.tx_link_phrase_paid_outward,
        R.string.tx_link_phrase_paid_inward,
    ),
    REIMBURSEMENT(
        "Reimbursement",
        R.string.tx_link_type_reimbursement,
        R.string.tx_link_phrase_reimbursement_outward,
        R.string.tx_link_phrase_reimbursement_inward,
    ),
}

/** The seeded type this is (non-editable and one of the four names), or null for a type made by the site owner. */
internal val LinkType.defaultType: DefaultLinkType?
    get() = if (editable) null else DefaultLinkType.entries.firstOrNull { it.apiName.equals(name.trim(), ignoreCase = true) }

/** Both phrases read the same ("relates to"), so the direction does not matter; such links are sent as OUTWARD. */
internal val LinkType.isSymmetric: Boolean
    get() = defaultType?.let { it == DefaultLinkType.RELATED } ?: inward.trim().equals(outward.trim(), ignoreCase = true)

/** The seeded types in a fixed order (Související, Vratka, Zaplaceno, Proplacení), then the others by name. */
internal fun sortLinkTypes(types: List<LinkType>): List<LinkType> =
    types.sortedWith(
        compareBy<LinkType> { it.defaultType?.ordinal ?: Int.MAX_VALUE }
            .thenBy { it.name.trim().lowercase() }
            .thenBy { it.id },
    )

/** Type preselected in the "add link" editor: Související (neutral, no direction), else the first one. */
internal fun defaultLinkTypeId(types: List<LinkType>): String? =
    (types.firstOrNull { it.defaultType == DefaultLinkType.RELATED } ?: types.firstOrNull())?.id

/** Czech name of a seeded type, the server's name of any other. */
@Composable
internal fun linkTypeName(type: LinkType): String =
    type.defaultType?.let { stringResource(it.nameRes) }
        ?: type.name.trim().ifEmpty { stringResource(R.string.common_unknown) }

/**
 * The phrase that follows "Tato transakce" for [direction]: Czech for the seeded types, the server's text for the
 * others (shown as it comes), a neutral "je propojena s" for an unknown (deleted) type or a blank phrase.
 */
@Composable
internal fun linkPhrase(type: LinkType?, direction: LinkDirection): String {
    if (type == null) return stringResource(R.string.tx_link_phrase_unknown)
    type.defaultType?.let { known ->
        return stringResource(if (direction == LinkDirection.OUTWARD) known.outwardRes else known.inwardRes)
    }
    val raw = if (direction == LinkDirection.OUTWARD) type.outward else type.inward
    return raw.trim().ifEmpty { stringResource(R.string.tx_link_phrase_unknown) }
}

/**
 * "Tato transakce {phrase}" or, when this transaction has several splits, "Část 2 této transakce {phrase}".
 * [ownSplitNumber] is the 1-based number of this transaction's split, null for a single split.
 */
@Composable
internal fun linkSentence(type: LinkType?, direction: LinkDirection, ownSplitNumber: Int?): String {
    val phrase = linkPhrase(type, direction)
    return if (ownSplitNumber != null) {
        stringResource(R.string.tx_link_sentence_split, ownSplitNumber, phrase)
    } else {
        stringResource(R.string.tx_link_sentence, phrase)
    }
}

/** True when a link already connects the journals [a] and [b], in either direction and of any type. */
internal fun List<TransactionLink>.connects(a: String, b: String): Boolean = any { link ->
    (link.inwardJournalId == a && link.outwardJournalId == b) || (link.inwardJournalId == b && link.outwardJournalId == a)
}

/**
 * A 422 on both journal fields. The app never sends a link of a split to itself, so it means the pair is already
 * linked ("Already have a link between inward and outward."; keyed on the field names, the text is not localised).
 */
internal fun isAlreadyLinkedError(error: Throwable): Boolean {
    if (error !is FireflyException.Validation) return false
    val fields = error.fieldErrors.filterValues { messages -> messages.any { it.isNotBlank() } }
        .keys.mapTo(HashSet()) { it.substringAfterLast('.') }
    return "inward_id" in fields && "outward_id" in fields
}

/** [errorMessage], or a Czech explanation when the pair is already linked. */
@Composable
internal fun linkErrorMessage(error: Throwable): String =
    if (isAlreadyLinkedError(error)) stringResource(R.string.tx_link_error_already_linked) else errorMessage(error)

/**
 * One link of this transaction, resolved for display: the link, its type (null when the type was deleted), the
 * phrase direction from this transaction's side, this transaction's split and the other transaction.
 */
@Immutable
data class LinkRow(
    val link: TransactionLink,
    val type: LinkType?,
    val direction: LinkDirection,
    /** The split of this transaction the link belongs to. */
    val ownJournalId: String,
    /** The whole group on the other side (this group itself when two of its splits are linked). */
    val otherGroup: TransactionGroup,
    /** The linked split of [otherGroup]. */
    val otherSplit: TransactionSplit,
) {
    val id: String get() = link.id
}

/**
 * The "Propojení" card of [TransactionDetailScreen].
 *
 * @param content the links of all splits, deduplicated by link id; empty when there are none.
 * @param deletingIds links being deleted (progress on their row).
 */
@Immutable
data class LinksUiState(
    val content: LoadState<List<LinkRow>> = LoadState.Loading,
    val deletingIds: Set<String> = emptySet(),
)

/** Callbacks of the links card; [None] for previews. */
@Immutable
class LinkActions(
    /** Opens the other transaction (its group id). */
    val onOpen: (groupId: String) -> Unit,
    /** Deletes a link after the user confirmed it. */
    val onDelete: (linkId: String) -> Unit,
    /** Opens the "Propojit s jinou transakcí" editor. */
    val onAdd: () -> Unit,
    val onRetry: () -> Unit,
) {
    companion object {
        val None = LinkActions(onOpen = {}, onDelete = {}, onAdd = {}, onRetry = {})
    }
}

// ---- Loading ----

/**
 * The links of every split of [group] (GET /transaction-journals/{id}/links per journal, in parallel), deduplicated
 * by link id: a link between two splits of the group comes back for both. A journal that is gone meanwhile has none.
 */
internal suspend fun fetchLinksOfGroup(extras: ExtrasRepository, group: TransactionGroup): List<TransactionLink> =
    coroutineScope {
        group.splits.map { it.journalId }.filter { it.isNotBlank() }.distinct()
            .map { journalId ->
                async {
                    try {
                        extras.linksOfJournal(journalId)
                    } catch (e: FireflyException.NotFound) {
                        emptyList()
                    }
                }
            }
            .awaitAll()
            .flatten()
            .distinctBy { it.id }
    }

/**
 * Resolves [links] of [group] for display (the algorithm of Firefly III's own transaction page): the side of
 * [group] decides the direction, the other journal's group is loaded once per journal (in parallel; this group
 * itself needs no request). A link whose other transaction no longer exists (404) is left out. Sorted by this
 * transaction's split, then by link id (creation order).
 */
internal suspend fun resolveLinkRows(
    extras: ExtrasRepository,
    group: TransactionGroup,
    links: List<TransactionLink>,
    types: List<LinkType>,
): List<LinkRow> = coroutineScope {
    val ownIndex = group.splits.withIndex().associate { (index, split) -> split.journalId to index }
    val typesById = types.associateBy { it.id }
    val sides = links.map { link ->
        if (link.inwardJournalId in ownIndex) {
            LinkSide(link, own = link.inwardJournalId, other = link.outwardJournalId, LinkDirection.OUTWARD)
        } else {
            LinkSide(link, own = link.outwardJournalId, other = link.inwardJournalId, LinkDirection.INWARD)
        }
    }
    val others = sides.map { it.other }.filter { it !in ownIndex }.distinct()
        .map { journalId -> async { journalId to groupOfJournalOrNull(extras, journalId) } }
        .awaitAll()
        .toMap()
    sides
        .mapNotNull { side ->
            val otherGroup = if (side.other in ownIndex) group else others[side.other] ?: return@mapNotNull null
            val otherSplit = otherGroup.splits.firstOrNull { it.journalId == side.other } ?: return@mapNotNull null
            LinkRow(
                link = side.link,
                type = typesById[side.link.linkTypeId],
                direction = side.direction,
                ownJournalId = side.own,
                otherGroup = otherGroup,
                otherSplit = otherSplit,
            )
        }
        .sortedWith(linkRowOrder(ownIndex))
}

private class LinkSide(val link: TransactionLink, val own: String, val other: String, val direction: LinkDirection)

private suspend fun groupOfJournalOrNull(extras: ExtrasRepository, journalId: String): TransactionGroup? =
    try {
        extras.groupOfJournal(journalId)
    } catch (e: FireflyException.NotFound) {
        // A link to a deleted journal (very old data): hidden, as on the server's own page.
        null
    }

/** By this transaction's split order, then by numeric link id (the API has no order). */
internal fun linkRowOrder(ownIndex: Map<String, Int>): Comparator<LinkRow> =
    compareBy<LinkRow> { ownIndex[it.ownJournalId] ?: Int.MAX_VALUE }
        .thenBy { it.link.id.toLongOrNull() ?: Long.MAX_VALUE }
        .thenBy { it.link.id }
