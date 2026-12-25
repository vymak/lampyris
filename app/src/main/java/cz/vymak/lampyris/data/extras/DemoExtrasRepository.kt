package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.data.attachments.writeAtomically
import cz.vymak.lampyris.data.demo.LedgerFireflyRepository
import cz.vymak.lampyris.data.demo.DemoLedger
import cz.vymak.lampyris.data.demo.DemoSplitRef
import cz.vymak.lampyris.data.demo.JournalTimes
import cz.vymak.lampyris.data.extras.ExportCsv.Cell
import cz.vymak.lampyris.data.extras.ExtrasRules.connects
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * [ExtrasRepository] of the demo and of the offline mode, on the ledger of [demo].
 *
 * - Link types are the four that Firefly III seeds (Related, Refund, Paid, Reimbursement; not editable). Links are
 *   kept in the ledger (none are seeded) and join JOURNAL ids like on the server: one
 *   link per pair of journals, in either direction. A link whose transaction (or split) was deleted is no longer
 *   listed, as the server deletes it together with the journal.
 * - Insight charts follow the server's rules (conversion off): withdrawals or deposits only, positive amounts per
 *   (object, currency); per counterparty also a row in the foreign currency of foreign amounts; a withdrawal with N
 *   tags counts under each tag; untagged withdrawals per currency as [ExtrasRules.NO_TAG_NAME].
 * - The CSV export is generated locally in the server's format ([ExportCsv]): the same 53 header columns, one row per
 *   split of every type (opening balances and reconciliations too), signed and formula-escaped amounts, journal meta
 *   columns empty (except `recurrence_id` and `external_id`). Unlike the server, every row has
 *   all 53 fields (the server leaves out the always-empty last one).
 */
class DemoExtrasRepository(private val demo: LedgerFireflyRepository) : ExtrasRepository {

    /** Silent: a write of the ledger is announced by [LedgerFireflyRepository.changes] already. */
    override val changes: SharedFlow<Unit> = MutableSharedFlow<Unit>().asSharedFlow()

    // ---- Transaction links ----

    override suspend fun linkTypes(): List<LinkType> = DEMO_LINK_TYPES

    override suspend fun linksOfJournal(journalId: String): List<TransactionLink> {
        val id = journalId.trim()
        return demo.readLedger {
            val existing = journals()
            if (id !in existing) throw FireflyException.NotFound()
            links.filter { link ->
                (link.inwardJournalId == id || link.outwardJournalId == id) &&
                    link.inwardJournalId in existing && link.outwardJournalId in existing
            }
        }.sortedWith(ExtrasRules.linkOrder)
    }

    override suspend fun groupOfJournal(journalId: String): TransactionGroup {
        val id = journalId.trim()
        return demo.readLedger { groups.firstOrNull { group -> group.splits.any { it.journalId == id } } }
            ?: throw FireflyException.NotFound()
    }

    override suspend fun createLink(
        linkTypeId: String,
        inwardJournalId: String,
        outwardJournalId: String,
        notes: String?,
    ): TransactionLink {
        val request = ExtrasRules.storeRequest(linkTypeId, inwardJournalId, outwardJournalId, notes)
        val type = request.linkTypeId.toString()
        if (DEMO_LINK_TYPES.none { it.id == type }) throw ExtrasRules.unknownLinkType()
        val inward = request.inwardId.toString()
        val outward = request.outwardId.toString()
        return demo.writeLedger {
            val existing = journals()
            val errors = LinkedHashMap<String, List<String>>()
            if (inward !in existing) errors[ExtrasRules.FIELD_INWARD] = listOf(ExtrasRules.UNKNOWN_JOURNAL)
            if (outward !in existing) errors[ExtrasRules.FIELD_OUTWARD] = listOf(ExtrasRules.UNKNOWN_JOURNAL)
            if (errors.isNotEmpty()) throw ExtrasRules.validation(errors)
            // Journal ids are never reused, so links of deleted journals cannot match.
            if (links.any { it.connects(inward, outward) }) throw ExtrasRules.alreadyLinked()
            TransactionLink(
                id = nextId(DemoLedger.KIND_LINK),
                linkTypeId = type,
                inwardJournalId = inward,
                outwardJournalId = outward,
                notes = request.notes,
            ).also { links += it }
        }
    }

    override suspend fun deleteLink(linkId: String) {
        demo.writeLedger { if (!links.removeAll { it.id == linkId.trim() }) throw FireflyException.NotFound() }
    }

    private fun DemoLedger.journals(): Set<String> =
        groups.flatMapTo(HashSet()) { group -> group.splits.map { it.journalId } }

    // ---- Insight charts ----

    override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate): List<NamedAmount> {
        val (from, to) = ordered(start, end)
        return demo.readLedger { byAccount(from, to, TransactionType.WITHDRAWAL) }
    }

    override suspend fun expensesByTag(start: LocalDate, end: LocalDate): List<NamedAmount> {
        val (from, to) = ordered(start, end)
        return demo.readLedger { byTag(from, to) }
    }

    override suspend fun incomeByRevenue(start: LocalDate, end: LocalDate): List<NamedAmount> {
        val (from, to) = ordered(start, end)
        return demo.readLedger { byAccount(from, to, TransactionType.DEPOSIT) }
    }

    // ---- Export ----

    /** A file that cannot be written is an [java.io.IOException]: no server and no network has a part in it. */
    override suspend fun exportTransactionsCsv(start: LocalDate, end: LocalDate, target: File) {
        val (from, to) = ordered(start, end)
        val csv = demo.readLedger { exportCsv(from, to) }
        withContext(Dispatchers.IO) {
            writeAtomically(target) { output -> output.write(csv.toByteArray(Charsets.UTF_8)) }
        }
    }

    private fun ordered(start: LocalDate, end: LocalDate): Pair<LocalDate, LocalDate> =
        if (end.isBefore(start)) end to start else start to end

    internal companion object {
        /** Firefly III's seeded link types (database/seeders/LinkTypeSeeder.php), sorted by name. */
        val DEMO_LINK_TYPES: List<LinkType> = listOf(
            LinkType(id = "1", name = "Related", inward = "relates to", outward = "relates to", editable = false),
            LinkType(
                id = "2",
                name = "Refund",
                inward = "is (partially) refunded by",
                outward = "(partially) refunds",
                editable = false,
            ),
            LinkType(
                id = "3",
                name = "Paid",
                inward = "is (partially) paid for by",
                outward = "(partially) pays for",
                editable = false,
            ),
            LinkType(
                id = "4",
                name = "Reimbursement",
                inward = "is (partially) reimbursed by",
                outward = "(partially) reimburses",
                editable = false,
            ),
        ).sortedWith(ExtrasRules.linkTypeOrder)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Insight charts of the demo ledger
// ---------------------------------------------------------------------------------------------------------------

/** Positive sums per (id, currency) with a display name, in the shape of the insight endpoints. */
private class DemoTotals {
    private class Entry(val id: String?, val name: String, val currency: Currency) {
        var amount: BigDecimal = BigDecimal.ZERO
    }

    private val entries = LinkedHashMap<Pair<String?, String>, Entry>()

    fun add(id: String?, name: String, currency: Currency, amount: BigDecimal) {
        entries.getOrPut(id to currency.code) { Entry(id, name, currency) }.amount += amount
    }

    fun result(): List<NamedAmount> = entries.values
        .map { entry ->
            val amount = entry.amount.abs().setScale(entry.currency.decimals, RoundingMode.HALF_UP)
            NamedAmount(id = entry.id, name = entry.name, amount = amount, currency = entry.currency)
        }
        .filter { it.amount.signum() != 0 }
        .sortedWith(ExtrasRules.namedAmountOrder)
}

/** The foreign currency side of [split], when it has one in another currency. */
private fun TransactionSplit.foreignPart(): Pair<Currency, BigDecimal>? {
    val currency = foreignCurrency ?: return null
    val amount = foreignAmount ?: return null
    return if (currency.code == this.currency.code) null else currency to amount
}

/**
 * insight/expense/expense ([type] WITHDRAWAL, by destination) or insight/income/revenue (DEPOSIT, by source): the
 * split amount in its currency. The rows of the foreign amounts that the server adds are left out there as well
 * ([cz.vymak.lampyris.data.repository.withoutForeignAmounts]): the totals do not have them.
 */
private fun DemoLedger.byAccount(from: LocalDate, to: LocalDate, type: TransactionType): List<NamedAmount> {
    val totals = DemoTotals()
    for (ref in index.splitsIn(from, to)) {
        val split = ref.split
        if (split.type != type) continue
        val id = (if (type == TransactionType.WITHDRAWAL) split.destinationId else split.sourceId) ?: continue
        val name = (if (type == TransactionType.WITHDRAWAL) split.destinationName else split.sourceName).orEmpty()
        totals.add(id, name, split.currency, split.amount)
    }
    return totals.result()
}

/** insight/expense/tag + no-tag: each tag of a withdrawal counts its whole amount; foreign amounts are ignored. */
private fun DemoLedger.byTag(from: LocalDate, to: LocalDate): List<NamedAmount> {
    val tagsByName = tags.associateBy { it.name.trim().lowercase(Locale.ROOT) }
    val totals = DemoTotals()
    for (ref in index.splitsIn(from, to)) {
        val split = ref.split
        if (split.type != TransactionType.WITHDRAWAL) continue
        val names = split.tags.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase(Locale.ROOT) }
        if (names.isEmpty()) {
            totals.add(null, ExtrasRules.NO_TAG_NAME, split.currency, split.amount)
            continue
        }
        for (name in names) {
            val tag = tagsByName[name.lowercase(Locale.ROOT)] ?: continue
            totals.add(tag.id, tag.name, split.currency, split.amount)
        }
    }
    return totals.result()
}

// ---------------------------------------------------------------------------------------------------------------
// CSV export of the demo ledger
// ---------------------------------------------------------------------------------------------------------------

private val ATOM: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx", Locale.ROOT)

private const val DEMO_USER_ID = "1"

private const val ASSET_ACCOUNT_TYPE = "Asset account"

/** The server's order: date DESC, then split order, then journal id DESC. */
private val EXPORT_ORDER: Comparator<DemoSplitRef> = compareByDescending<DemoSplitRef> { it.split.date.toInstant() }
    .thenBy { it.split.order }
    .thenByDescending { it.split.journalId.toLongOrNull() ?: 0L }

private fun OffsetDateTime.atom(): String = truncatedTo(ChronoUnit.SECONDS).format(ATOM)

/** The database names of the transaction types ("Withdrawal", "Opening balance"), as in the server's export. */
private fun TransactionType.exportName(): String = when (this) {
    TransactionType.WITHDRAWAL -> "Withdrawal"
    TransactionType.DEPOSIT -> "Deposit"
    TransactionType.TRANSFER -> "Transfer"
    TransactionType.RECONCILIATION -> "Reconciliation"
    TransactionType.OPENING_BALANCE -> "Opening balance"
    TransactionType.LIABILITY_CREDIT -> "Liability credit"
    TransactionType.OTHER -> ""
}

/** The whole export of the splits dated [from]..[to] (inclusive). */
private fun DemoLedger.exportCsv(from: LocalDate, to: LocalDate): String {
    val out = StringBuilder(ExportCsv.headerLine())
    for (ref in index.splitsIn(from, to).sortedWith(EXPORT_ORDER)) {
        val cells = exportCells(ref.group, ref.split)
        out.append(ExportCsv.line(ExportCsv.TRANSACTION_COLUMNS.map { cells[it] ?: Cell.Text(null) }))
    }
    return out.toString()
}

private fun DemoLedger.timeOf(group: TransactionGroup, choose: (Collection<JournalTimes>) -> Instant?): String =
    (choose(groupTimes[group.id]?.journals?.values.orEmpty())?.atZone(clock.zone)?.toOffsetDateTime() ?: group.date).atom()

private fun DemoLedger.exportCells(group: TransactionGroup, split: TransactionSplit): Map<String, Cell> {
    // Withdrawals are negative, and so is an opening balance taken from an asset account; everything else positive.
    val negative = split.type == TransactionType.WITHDRAWAL ||
        (split.type == TransactionType.OPENING_BALANCE && split.sourceType == ASSET_ACCOUNT_TYPE)
    fun signed(amount: BigDecimal?, currency: Currency?): String? {
        if (amount == null || currency == null) return null
        val scaled = amount.abs().setScale(currency.decimals, RoundingMode.HALF_UP)
        return (if (negative) scaled.negate() else scaled).toPlainString()
    }
    val foreign = split.foreignPart()
    val pcAmount = when {
        split.currency.code == primary.code -> split.amount
        foreign != null && foreign.first.code == primary.code -> foreign.second
        else -> currencies.convert(split.amount, split.currency, primary)
    }
    val pcForeign = foreign?.let { (currency, amount) -> currencies.convert(amount, currency, primary) }
    return mapOf(
        "user_id" to Cell.Raw(DEMO_USER_ID),
        "group_id" to Cell.Raw(group.id),
        "journal_id" to Cell.Raw(split.journalId),
        // The server's times are the group's. Sample data and old transactions have none: their own date stands in.
        "created_at" to Cell.Text(timeOf(group) { times -> times.mapNotNull { it.created }.minOrNull() }),
        "updated_at" to Cell.Text(timeOf(group) { times -> times.maxOfOrNull { it.changed } }),
        "group_title" to Cell.Text(group.title),
        "type" to Cell.Text(split.type.exportName()),
        "currency_code" to Cell.Text(split.currency.code),
        "amount" to Cell.Text(signed(split.amount, split.currency)),
        "foreign_currency_code" to Cell.Text(foreign?.first?.code),
        "foreign_amount" to Cell.Text(signed(foreign?.second, foreign?.first)),
        "primary_currency_code" to Cell.Text(primary.code),
        "pc_amount" to Cell.Text(signed(pcAmount, primary)),
        "pc_foreign_amount" to Cell.Text(signed(pcForeign, primary)),
        "description" to Cell.Text(split.description),
        "date" to Cell.Text(split.date.atom()),
        "source_name" to Cell.Text(split.sourceName),
        "source_iban" to Cell.Text(split.sourceId?.let { findAccount(it) }?.iban),
        "source_type" to Cell.Text(split.sourceType),
        "destination_name" to Cell.Text(split.destinationName),
        "destination_iban" to Cell.Text(split.destinationId?.let { findAccount(it) }?.iban),
        "destination_type" to Cell.Text(split.destinationType),
        "reconciled" to Cell.Raw(if (split.reconciled) "1" else ""),
        "category" to Cell.Text(split.categoryName),
        "budget" to Cell.Text(split.budgetName),
        "bill" to Cell.Text(split.subscriptionName),
        "tags" to Cell.Text(split.tags.joinToString(",")),
        "notes" to Cell.Text(split.notes),
        "recurrence_id" to Cell.Text(recurrenceOfGroup[group.id]),
        "external_id" to Cell.Text(split.externalId),
    )
}
