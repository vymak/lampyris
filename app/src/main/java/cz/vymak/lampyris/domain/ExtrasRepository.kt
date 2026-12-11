package cz.vymak.lampyris.domain

import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionGroup
import kotlinx.coroutines.flow.SharedFlow
import java.io.File
import java.time.LocalDate

/*
 * Phase 4: transaction links, extra insight charts and CSV export. Server facts: docs/PHASE4_NOTES.md (reviewer
 * corrections at the end override). Implemented by RemoteExtrasRepository, DemoExtrasRepository and
 * RoutingExtrasRepository (data/extras).
 */

/** A Firefly III link type, e.g. Refund: "(partially) refunds" / "is (partially) refunded by". Global, read-only. */
data class LinkType(
    val id: String,
    val name: String,
    /** Phrase read from the OUTWARD journal's side: "<outward> is (partially) refunded by <inward>". */
    val inward: String,
    /** Phrase read from the INWARD journal's side: "<inward> (partially) refunds <outward>". */
    val outward: String,
    val editable: Boolean,
)

/** A link between two transaction JOURNALS (splits), never groups. Only one link per pair of journals. */
data class TransactionLink(
    val id: String,
    val linkTypeId: String,
    val inwardJournalId: String,
    val outwardJournalId: String,
    val notes: String?,
)

interface ExtrasRepository {
    /** Emits after every successful write (links). Merged into FireflyRepository.changes by AppContainer. */
    val changes: SharedFlow<Unit>

    // ---- Transaction links ----

    /** All link types (sorted by name). */
    suspend fun linkTypes(): List<LinkType>

    /** Links where the journal is the inward or the outward side. */
    suspend fun linksOfJournal(journalId: String): List<TransactionLink>

    /** The whole transaction group that contains [journalId] (to show the other side of a link). */
    suspend fun groupOfJournal(journalId: String): TransactionGroup

    /**
     * Links two journals: reads as "<inward> <type.outward> <outward>", e.g. Refund with inward = the refund deposit
     * and outward = the original purchase. Throws Validation when the pair is already linked.
     */
    suspend fun createLink(linkTypeId: String, inwardJournalId: String, outwardJournalId: String, notes: String? = null): TransactionLink

    suspend fun deleteLink(linkId: String)

    // ---- Insight charts (positive amounts, largest first, per currency rows) ----

    /** Expenses per expense account ("obchodník"), insight/expense/expense. */
    suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate): List<NamedAmount>

    /** Expenses per tag (+ one NamedAmount(id = null, name = "Bez štítku") for untagged), insight/expense/tag + no-tag. */
    suspend fun expensesByTag(start: LocalDate, end: LocalDate): List<NamedAmount>

    /** Income per revenue account, insight/income/revenue. */
    suspend fun incomeByRevenue(start: LocalDate, end: LocalDate): List<NamedAmount>

    // ---- Export ----

    /** Writes the server's CSV export of transactions in [start]..[end] into [target] (streamed). */
    suspend fun exportTransactionsCsv(start: LocalDate, end: LocalDate, target: File)
}
