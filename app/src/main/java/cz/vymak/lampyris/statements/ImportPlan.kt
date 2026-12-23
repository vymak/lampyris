package cz.vymak.lampyris.statements

import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.components.signedAmount
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** What [ImportPlan.plan] needs from Firefly III. */
data class ImportContext(
    /** The account the statement belongs to. */
    val account: Account,
    /** Every asset account (to recognise transfers). */
    val ownAccounts: List<Account>,
    /** Transactions of [account] around the statement period (see [ImportPlan.existingRange]). */
    val existing: List<TransactionGroup>,
    /** Earlier transactions (any account) for the suggestions. */
    val history: List<TransactionGroup>,
    /** Of the active rule groups only, in the order they run in. */
    val rules: List<Rule>,
    /** Every active budget (rules name budgets; the review offers them). */
    val budgets: List<Suggestion>,
)

enum class DuplicateReason { EXTERNAL_ID, AMOUNT_DATE, IMPORTED }

data class Duplicate(val group: TransactionGroup, val reason: DuplicateReason)

/** A stored transaction that may be a row by amount and date, and how many days apart they are. */
data class Candidate(val group: TransactionGroup, val distance: Double)

enum class SuggestedBy { RULE, HISTORY, AI }

data class ImportRow(
    /** Unique within its file. */
    val key: String,
    val row: StatementRow,
    /** Withdrawal, deposit or transfer. */
    val type: TransactionType,
    /** The other own account of a transfer. */
    val transferAccount: Account? = null,
    /** Already in Firefly III. */
    val duplicate: Duplicate? = null,
    /** A transaction that looks similar: the user decides. */
    val nearMatch: TransactionGroup? = null,
    val description: String,
    /** Expense account (withdrawal) or revenue account (deposit) name; unused for transfers. */
    val counterparty: String,
    val categoryName: String = "",
    /** Withdrawals only. */
    val budget: Suggestion? = null,
    val notes: String = "",
    val suggestedBy: SuggestedBy? = null,
    val selected: Boolean = true,
    /** E-mail sync: the same payment is in another statement of this sync and is imported from there. */
    val batchDuplicate: Boolean = false,
    /**
     * A [batchDuplicate] the user may still choose: a card payment, to which the statement's row then gives way, or a
     * row that only looks like the other one ([maybeRepeat]).
     */
    val canTakeOver: Boolean = false,
    /** The [batchDuplicate] is a guess (another format of the statement, another booked amount): it can be ticked. */
    val maybeRepeat: Boolean = false,
    /** The transactions it may be by amount and date: each stands for one payment of a whole e-mail sync. */
    val candidates: List<Candidate> = emptyList(),
    /** Currency of the statement's account in Firefly III. */
    val accountCurrency: String = row.currency,
    /** The amount in [missingCurrency] the user typed (positive). */
    val enteredAmount: BigDecimal? = null,
) {
    /**
     * The currency of an amount the statement does not give and Firefly III needs: the account's own for a row in
     * another currency, the other account's for a transfer between currencies. Null when nothing is missing.
     */
    val missingCurrency: String?
        get() {
            val other = transferAccount?.currency?.code?.takeIf { type == TransactionType.TRANSFER }
            return when {
                row.currency != accountCurrency -> accountCurrency
                other != null && other != accountCurrency && row.foreignCurrency != other -> other
                else -> null
            }
        }

    /** Signed, in the account's currency; null while it is not known ([missingCurrency]). */
    val bookedAmount: BigDecimal?
        get() = when {
            row.currency == accountCurrency -> row.amount
            row.amount.signum() < 0 -> enteredAmount?.negate()
            else -> enteredAmount
        }

    /** Not in Firefly III yet and not repeated from another statement of the same sync. */
    val isFresh: Boolean get() = duplicate == null && !batchDuplicate

    /**
     * Whether the user may choose to import the row: a match by amount and date can be a different payment (two equal
     * coffees on one day), a match by the bank's id or a row imported just now cannot.
     */
    val canImport: Boolean
        get() = !batchDuplicate && (missingCurrency == null || enteredAmount != null) &&
            (duplicate == null || duplicate.reason == DuplicateReason.AMOUNT_DATE)

    val willImport: Boolean get() = selected && canImport

    /** Whether the AI may be asked: ticked for the import and the category (or an expense's budget) is empty. */
    val needsCategory: Boolean
        get() = selected && isFresh && type != TransactionType.TRANSFER &&
            (categoryName.isBlank() || (type == TransactionType.WITHDRAWAL && budget == null))

    /** With the AI's choice in the EMPTY fields only: rules, earlier transactions and the user always win. */
    fun withAiChoice(category: String?, budget: Suggestion?): ImportRow {
        if (!needsCategory) return this
        val newCategory = category.orNullIfBlank()?.takeIf { categoryName.isBlank() }
        val newBudget = budget?.takeIf { it.id != null && this.budget == null && type == TransactionType.WITHDRAWAL }
        if (newCategory == null && newBudget == null) return this
        return copy(
            categoryName = newCategory ?: categoryName,
            budget = newBudget ?: this.budget,
            suggestedBy = SuggestedBy.AI,
        )
    }

    /** Ticked by "select all": new, complete, and nothing the user has to decide about. */
    val isPlain: Boolean get() = isFresh && canImport && nearMatch == null

    /** The transaction to create on [account]. Only for a row that [canImport]. */
    fun draft(account: Account, zone: ZoneId = ZoneId.systemDefault()): TransactionDraft {
        val text = description.trim().ifEmpty { row.description }
        val party = counterparty.trim().ifEmpty { text }
        val out = row.amount.signum() < 0
        val other = transferAccount?.id?.takeIf { type == TransactionType.TRANSFER }
        // The booking day alone; a card payment from an e-mail has its time.
        val time = row.cardStamp?.let { LocalTime.of(it.substring(11, 13).toInt(), it.substring(14, 16).toInt()) }
        val booked = requireNotNull(bookedAmount) { "The amount in the account's currency is missing" }.abs()
        // The receipt's or the bank's amount in another currency, kept as the foreign amount.
        val original = if (row.currency == accountCurrency) row.foreignAmount else row.amount.abs()
        val originalCurrency = if (row.currency == accountCurrency) row.foreignCurrency else row.currency
        var amount = booked
        var foreign = if (original != null && originalCurrency != null) original to originalCurrency else null
        val otherCurrency = transferAccount?.currency?.code?.takeIf { other != null && it != accountCurrency }
        if (otherCurrency != null) {
            // Firefly III counts the amount in the source account's currency, the foreign one in the destination's.
            val otherAmount = requireNotNull(foreign?.takeIf { it.second == otherCurrency }?.first ?: enteredAmount)
            amount = if (out) booked else otherAmount
            foreign = if (out) otherAmount to otherCurrency else booked to accountCurrency
        }
        val split = SplitDraft(
            date = row.date.atTime(time ?: LocalTime.MIDNIGHT).atZone(zone).toOffsetDateTime(),
            amount = amount,
            description = text,
            sourceId = if (out) account.id else other,
            sourceName = party.takeIf { !out && other == null },
            destinationId = if (out) other else account.id,
            destinationName = party.takeIf { out && other == null },
            categoryName = categoryName.orNullIfBlank().takeIf { type != TransactionType.TRANSFER },
            budgetId = budget?.id.takeIf { type == TransactionType.WITHDRAWAL },
            notes = notes.orNullIfBlank(),
            foreignAmount = foreign?.first,
            foreignCurrencyCode = foreign?.second,
            externalId = row.externalId,
            dateOnly = time == null,
        )
        return TransactionDraft(type = type, splits = listOf(split))
    }
}

/**
 * The review plan of a statement import:
 * 1. duplicates in three layers: the same external_id and amount; the same signed amount within ±3 days of the booking or the
 *    value date (a group with ANOTHER external id is never matched automatically); near matches are only flagged and
 *    left unselected for the user to decide;
 * 2. transfers: a counterparty account that is another own asset account makes a transfer, so one already stored from
 *    the other account's statement is found as a duplicate;
 * 3. suggestions: rules first (they run on the stored transaction anyway), then earlier transactions;
 * 4. drafts with external_id, notes and the foreign amount, so a re-import finds every row again.
 */
internal object ImportPlan {

    /** Days a booking may be away from an existing transaction's date and still be the same payment. */
    const val DAY_TOLERANCE = 3L

    /**
     * The same amount at the same counterparty up to this many days away is only flagged: a late booking, or the next
     * payment of a weekly habit.
     */
    const val NEAR_DAYS = 7L

    /** The date range of transactions to load for the duplicate checks of a statement. */
    fun existingRange(start: LocalDate, end: LocalDate): Pair<LocalDate, LocalDate> =
        // A card payment may have been made several days before the first booking day of the statement.
        start.minusDays(2 * NEAR_DAYS) to end.plusDays(NEAR_DAYS)

    fun daysBetween(a: LocalDate, b: LocalDate): Long = abs(ChronoUnit.DAYS.between(a, b))

    /** The existing transaction as the plan compares it: its ids, its signed amount and its day. */
    private class Existing(val group: TransactionGroup, accountId: String) {
        val ids = group.splits.mapNotNull { it.externalId.orNullIfBlank() }

        /** The signed amount per currency: a transfer between currencies has one for each account. */
        private val amounts: List<Pair<String, BigDecimal>> = buildList {
            val total = group.signedAmount(accountId)
            add(group.first.currency.code to total)
            val foreign = group.splits.singleOrNull()?.foreignAmount
            val foreignCurrency = group.first.foreignCurrency
            if (foreign != null && foreignCurrency != null) {
                add(foreignCurrency.code to foreign.abs().let { if (total.signum() < 0) it.negate() else it })
            }
        }
        val day: LocalDate = group.date.toLocalDate()
        val stamp = CardStamp.of(group.first.notes)
        val party = group.first.run { if (sourceId == accountId) destinationName else sourceName }

        fun hasAmountOf(row: StatementRow): Boolean =
            amounts.any { (currency, amount) -> currency == row.currency && amount.sameAs(row.amount) }

        fun hasIdOf(row: StatementRow): Boolean = row.externalId.orNullIfBlank()?.let { it in ids } == true

        fun within(date: LocalDate?, tolerance: Long): Boolean = date != null && daysBetween(date, day) <= tolerance

        /** Both are card payments from e-mails, authorised at different times: two payments, however similar. */
        fun isOtherCardPayment(row: StatementRow) = row.cardStamp != null && stamp != null && stamp != row.cardStamp
    }

    private class Fit(val row: StatementRow, val existing: Existing, val distance: Double)

    fun plan(rows: List<StatementRow>, context: ImportContext): List<ImportRow> {
        val accountId = context.account.id
        val existing = context.existing.map { Existing(it, accountId) }
        val used = HashSet<String>()
        val duplicates = duplicates(rows, existing, used)
        val owned = duplicates.values.filter { it.reason == DuplicateReason.EXTERNAL_ID }.map { it.group.id }.toSet()
        val others = context.ownAccounts.filter { it.id != accountId && it.type == AccountType.ASSET }
        val history = HistoryIndex(context.history)

        return rows.map { row ->
            val duplicate = duplicates[row.index]
            val transferAccount = AccountNumbers.find(row.counterpartyAccount, others)
            val out = row.amount.signum() < 0
            val type = when {
                transferAccount != null -> TransactionType.TRANSFER
                out -> TransactionType.WITHDRAWAL
                else -> TransactionType.DEPOSIT
            }
            val nearMatch = if (duplicate != null) null else nearMatch(row, type, existing.filter { it.group.id !in used })
            val party = transferAccount?.name ?: row.counterpartyName ?: row.description
            val rule = if (type == TransactionType.TRANSFER) {
                null
            } else {
                RuleHints.of(
                    context.rules,
                    context.budgets,
                    RuleSubject(
                        type = type,
                        description = row.description,
                        sourceName = if (out) context.account.name else party,
                        destinationName = if (out) party else context.account.name,
                        amount = row.amount.abs(),
                    ),
                )
            }
            val past = if (type == TransactionType.TRANSFER) {
                null
            } else {
                history.lookup(type, row.counterpartyName, row.description)
            }
            val category = rule?.categoryName ?: past?.categoryName.orEmpty()
            val budgetId = (rule?.budgetId ?: past?.budgetId)?.takeIf { type == TransactionType.WITHDRAWAL }
            val budget = budgetId?.let { id -> context.budgets.firstOrNull { it.id == id } }
            ImportRow(
                key = row.index.toString(),
                row = row,
                type = type,
                transferAccount = transferAccount,
                duplicate = duplicate,
                candidates = if (duplicate?.reason == DuplicateReason.EXTERNAL_ID) {
                    emptyList()
                } else {
                    existing.filter { it.group.id !in owned }
                        .mapNotNull { e -> distance(row, e)?.let { Candidate(e.group, it) } }
                },
                nearMatch = nearMatch,
                description = row.description,
                counterparty = past?.counterparty ?: row.counterpartyName ?: row.description,
                categoryName = category,
                budget = budget,
                notes = row.notes.orEmpty(),
                suggestedBy = when {
                    rule?.categoryName != null || rule?.budgetId != null -> SuggestedBy.RULE
                    category.isNotEmpty() || budget != null -> SuggestedBy.HISTORY
                    else -> null
                },
                selected = duplicate == null && nearMatch == null,
                accountCurrency = context.account.currency.code,
            )
        }
    }

    /** Layers 1 and 2; [used] gets the ids of the matched groups, so each stands for one row. */
    private fun duplicates(
        rows: List<StatementRow>,
        existing: List<Existing>,
        used: MutableSet<String>,
    ): Map<Int, Duplicate> {
        val found = HashMap<Int, Duplicate>()
        // All rows by id first, so layer 2 never takes a group that a later row owns by its id.
        // The amount has to agree too. A number that starts again in every statement also needs the day: on another one
        // it may be the next payment with that number, which layer 2 or 3 leaves to the user.
        val withIds = existing.filter { it.ids.isNotEmpty() }
        for (row in rows) {
            val match = withIds.firstOrNull {
                it.group.id !in used && it.hasIdOf(row) && it.hasAmountOf(row) &&
                    (!row.isWeakId || it.within(row.date, 0) || it.within(row.valueDate, 0))
            } ?: continue
            used += match.group.id
            found[row.index] = Duplicate(match.group, DuplicateReason.EXTERNAL_ID)
        }
        // The closest pairs of all rows first, so a row never takes the transaction that fits another row better.
        val pairs = rows.filter { it.index !in found }.flatMap { row ->
            existing.filter { it.group.id !in used }.mapNotNull { e -> distance(row, e)?.let { Fit(row, e, it) } }
        }
        for (pair in pairs.sortedBy { it.distance }) {
            if (pair.row.index in found || !used.add(pair.existing.group.id)) continue
            found[pair.row.index] = Duplicate(pair.existing.group, DuplicateReason.AMOUNT_DATE)
        }
        return found
    }

    /** How far apart the row and the transaction are in days; null when they cannot be the same payment. */
    private fun distance(row: StatementRow, e: Existing): Double? {
        if (!e.hasAmountOf(row) || e.isOtherCardPayment(row)) return null
        if (row.externalId != null && e.ids.isNotEmpty() && !e.hasIdOf(row)) return null
        val bought = row.valueDate ?: row.date
        // The day of the purchase counts before the booking day.
        val distances = listOfNotNull(
            daysBetween(bought, e.day).toDouble().takeIf { e.within(bought, DAY_TOLERANCE) },
            (daysBetween(row.date, e.day) + 0.5).takeIf { e.within(row.date, DAY_TOLERANCE) },
        )
        if (distances.isEmpty()) return null
        // The very same authorisation wins over any other transaction of that amount.
        return if (row.cardStamp != null && e.stamp == row.cardStamp) -1.0 else distances.min()
    }

    /**
     * Layer 3: (a) the same amount and date but ANOTHER bank id: a different payment, or the same one imported before
     * from another format of the bank; (b) the same counterparty with another amount, or with this amount up to
     * [NEAR_DAYS] away. Transfers only by (a): regular transfers to the same own account would all look similar.
     */
    private fun nearMatch(row: StatementRow, type: TransactionType, unused: List<Existing>): TransactionGroup? =
        unused.firstOrNull { e ->
            if (e.isOtherCardPayment(row)) return@firstOrNull false
            // The same id with another amount: the transaction was edited, or the bank uses the number again.
            if (e.hasIdOf(row)) return@firstOrNull true
            val sameAmount = e.hasAmountOf(row)
            fun within(tolerance: Long) = e.within(row.date, tolerance) || e.within(row.valueDate, tolerance)
            if (sameAmount && within(DAY_TOLERANCE)) return@firstOrNull true
            type != TransactionType.TRANSFER &&
                within(if (sameAmount) NEAR_DAYS else DAY_TOLERANCE) &&
                listOf(row.counterpartyName, row.description)
                    .any { sameParty(it, e.party) || sameParty(it, e.group.first.description) }
        }?.group
}
