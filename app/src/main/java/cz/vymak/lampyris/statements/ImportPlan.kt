package cz.vymak.lampyris.statements

import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.LiabilityType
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
    /** The user's loans, debts and mortgages (to recognise their instalments). */
    val liabilities: List<Account>,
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
    /** The loan, debt or mortgage a withdrawal pays off or a deposit comes from; it then replaces [counterparty]. */
    val liability: Account? = null,
    /** Which liability it belongs to, if any, is only a guess: the user decides. */
    val isUnsureLiability: Boolean = false,
    /** Already in Firefly III. */
    val duplicate: Duplicate? = null,
    /** A transaction that looks similar: the user decides. */
    val nearMatch: TransactionGroup? = null,
    /** E-mail sync: [nearMatch] as planned, before the other files of the sync were taken into account. */
    val plannedNearMatch: TransactionGroup? = nearMatch,
    val description: String,
    /** Expense account (withdrawal) or revenue account (deposit) name; unused for transfers. */
    val counterparty: String,
    /** The id of that account when it is known: the server looks for a mere name among the liabilities first. */
    val counterpartyId: String? = null,
    val categoryName: String = "",
    /** Withdrawals only. */
    val budget: Suggestion? = null,
    val notes: String = "",
    val suggestedBy: SuggestedBy? = null,
    /** Changed in the row editor. */
    val isEdited: Boolean = false,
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
    /** The other account when it is one of the user's own (a transfer, or a payment to or from a liability). */
    private val otherOwnAccount: Account? get() = if (type == TransactionType.TRANSFER) transferAccount else liability

    /**
     * The currency of an amount the statement does not give and Firefly III needs: the account's own for a row in
     * another currency, the other account's for a transfer or a payment of a liability between currencies. Null when
     * nothing is missing.
     */
    val missingCurrency: String?
        get() {
            val other = otherOwnAccount?.currency?.code
            return when {
                row.currency != accountCurrency -> accountCurrency
                other != null && other != accountCurrency && row.foreignCurrency != other -> other
                else -> null
            }
        }

    /** [missingCurrency] of a row on [account] as that account or the other one has it: only they know its decimals (BTC). */
    fun missingCurrencyOf(account: Account): Currency? =
        listOf(account.currency, otherOwnAccount?.currency).firstOrNull { it != null && it.code == missingCurrency }

    /**
     * The currencies of the row, its account and the other own account when each is another one: neither amount Firefly
     * III needs is in the statement, so the row cannot be imported.
     */
    val threeCurrencies: Triple<String, String, String>?
        get() = otherOwnAccount?.currency?.code
            ?.takeIf { other -> setOf(row.currency, accountCurrency, other).size == 3 }
            ?.let { other -> Triple(row.currency, accountCurrency, other) }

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
    val canEdit: Boolean
        get() = !batchDuplicate && (duplicate == null || duplicate.reason == DuplicateReason.AMOUNT_DATE)

    /** Whether the row can be written: the user may choose it and no amount is missing. */
    val canImport: Boolean
        get() = canEdit && threeCurrencies == null && (missingCurrency == null || enteredAmount != null)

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

    /** The user has to look at the row: it may be stored already, or belong to one of the liabilities. */
    val toDecide: Boolean get() = nearMatch != null || isUnsureLiability

    /** Ticked by "select all": new, complete, and nothing the user has to decide about. */
    val isPlain: Boolean get() = isFresh && canImport && !toDecide

    /** Ticked without the user: new, and nothing the user has to decide about. */
    private val isOffered: Boolean get() = isFresh && !toDecide

    /**
     * With the [amount] the user typed for [missingCurrency]. Completing a row is asking for its import, unless it has turned
     * out to be stored meanwhile.
     */
    fun completed(amount: BigDecimal?): ImportRow =
        copy(enteredAmount = amount, selected = selected || (enteredAmount == null && amount != null && duplicate == null))

    /** With the tick the plan gives. */
    fun preselected(): ImportRow = copy(selected = isOffered)

    /**
     * Whether leaving the review would lose something the user did with the row: changed values (or a category from the AI)
     * or another tick than offered. After the import ([imported]) only what still waits for it: the rest was left out.
     */
    fun hasWork(imported: Boolean): Boolean = when {
        duplicate != null && !selected -> false
        isEdited || suggestedBy == SuggestedBy.AI -> selected || !imported
        else -> !imported && selected != isOffered
    }

    /** The transaction to create on [account]. Only for a row that [canImport]. */
    fun draft(account: Account, zone: ZoneId = ZoneId.systemDefault()): TransactionDraft {
        val text = description.trim().ifEmpty { row.description }
        val party = counterparty.trim().ifEmpty { text }
        val out = row.amount.signum() < 0
        val other = otherOwnAccount?.id ?: counterpartyId.takeIf { type != TransactionType.TRANSFER }
        // The booking day alone; a card payment from an e-mail has its time.
        val time = row.cardStamp?.let { LocalTime.of(it.substring(11, 13).toInt(), it.substring(14, 16).toInt()) }
        val booked = requireNotNull(bookedAmount) { "The amount in the account's currency is missing" }.abs()
        // The receipt's or the bank's amount in another currency, kept as the foreign amount.
        val original = if (row.currency == accountCurrency) row.foreignAmount else row.amount.abs()
        val originalCurrency = if (row.currency == accountCurrency) row.foreignCurrency else row.currency
        var amount = booked
        var foreign = if (original != null && originalCurrency != null) original to originalCurrency else null
        val otherCurrency = otherOwnAccount?.currency?.code?.takeIf { it != accountCurrency }
        if (otherCurrency != null) {
            // Firefly III counts the amount in the source account's currency, the foreign one in the destination's.
            val entered = enteredAmount.takeIf { row.currency == accountCurrency }
            val otherAmount = requireNotNull(foreign?.takeIf { it.second == otherCurrency }?.first ?: entered) {
                "The amount in the other account's currency is missing"
            }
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
 *    the other account's statement is found as a duplicate; one that is a loan, a debt or a mortgage of the user is the
 *    other side of a withdrawal (paid off) or a deposit (borrowed);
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

    /** What a stored transaction says about the payment it stands for: its bank ids, its day and its authorisation. */
    open class Stored(val group: TransactionGroup) {
        val ids = group.splits.mapNotNull { it.externalId.orNullIfBlank() }
        val day: LocalDate = group.date.toLocalDate()
        val stamp = CardStamp.of(group.first.notes)

        fun hasIdOf(row: StatementRow): Boolean = row.externalId.orNullIfBlank()?.let { it in ids } == true

        /** It has another bank id than [row]: another payment, or the same one from another format of the bank. */
        fun hasOtherIdThan(row: StatementRow): Boolean = row.externalId.orNullIfBlank() != null && ids.isNotEmpty() && !hasIdOf(row)

        /**
         * It is surely not the card payment [row] of an e-mail, however similar: it was authorised at another time, or it
         * comes from a statement with a day on which this card payment had not been made yet.
         */
        fun isOtherCardPayment(row: StatementRow): Boolean =
            row.cardStamp != null && if (stamp != null) stamp != row.cardStamp else ids.isNotEmpty() && day < row.date
    }

    /** The existing transaction as the plan compares it, with its signed amount. */
    private class Existing(group: TransactionGroup, accountId: String) : Stored(group) {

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
        val party = group.first.run { if (sourceId == accountId) destinationName else sourceName }

        fun hasAmountOf(row: StatementRow): Boolean =
            amounts.any { (currency, amount) -> currency == row.currency && amount.sameAs(row.amount) }

        /** The same amount in the other currency of [row]: a bank books a payment abroad at another rate than it announced. */
        fun hasAmountAbroadOf(row: StatementRow): Boolean = amounts.any { (currency, amount) ->
            currency == row.foreignCurrency && row.foreignAmount?.abs()?.sameAs(amount.abs()) == true && amount.signum() == row.amount.signum()
        }

        fun within(date: LocalDate?, tolerance: Long): Boolean = date != null && daysBetween(date, day) <= tolerance
    }

    private class Fit(val row: StatementRow, val existing: Existing, val distance: Double)

    /** The open liabilities whose number or IBAN is [number], or the closed ones: a lender may collect several loans on one account. */
    private fun liabilitiesByNumber(number: String?, liabilities: List<Account>): List<Account> {
        val all = liabilities.filter { AccountNumbers.find(number, listOf(it)) != null }
        return all.filter { it.active }.ifEmpty { all }
    }

    /** Whether an earlier payment of the same amount as [row] went to the account [otherId] (or came from it). */
    private fun hadSameAmount(otherId: String?, type: TransactionType, row: StatementRow, history: List<TransactionGroup>): Boolean =
        history.any { group ->
            group.splits.any { split ->
                split.type == type && otherId == (if (type == TransactionType.WITHDRAWAL) split.destinationId else split.sourceId) &&
                    listOf(split.amount to split.currency.code, split.foreignAmount to split.foreignCurrency?.code)
                        .any { (amount, currency) -> currency == row.currency && amount?.abs()?.sameAs(row.amount.abs()) == true }
            }
        }

    /**
     * The liability a payment to the mere [name] would be stored on: the server looks for it among the liabilities before
     * the payees. Some of its databases tell upper case and accents apart and others do not, so a name that differs only in
     * them counts too.
     */
    fun liabilityNamed(name: String, liabilities: List<Account>): Account? {
        val same = liabilities.filter { fold(it.name) == fold(name) }
        return same.firstOrNull { it.name == name.trim() } ?: same.firstOrNull()
    }

    /** The liabilities the row editor offers for the typed [query]. */
    fun matchingLiabilities(liabilities: List<Account>, query: String): List<Account> =
        liabilities.filter { it.active && fold(query) in fold(it.name) }

    /** Whom the bank and the earlier payments say a row is paid to or comes from. */
    private class Counterparty(
        val liability: Account?,
        val isUnsureLiability: Boolean,
        val name: String,
        val id: String?,
        /** What the earlier payments say. */
        val past: Hint?,
    )

    /** The other side of a row that is no transfer. */
    private fun counterpartyOf(row: StatementRow, type: TransactionType, context: ImportContext, history: HistoryIndex): Counterparty {
        val liabilities = context.liabilities
        fun owedTo(id: String?) = liabilities.firstOrNull { it.id == id }
        fun hadSameAmount(id: String?) = hadSameAmount(id, type, row, context.history)

        // Of several loans collected on one account, the one that had this amount before. Otherwise only the user knows which.
        val collected = liabilitiesByNumber(row.counterpartyAccount, liabilities)
        val numbered = (if (collected.size > 1) collected.filter { hadSameAmount(it.id) } else collected).singleOrNull()
        val isShared = collected.size > 1 && numbered == null
        /** A liability with a number of its own is not paid off by a payment to another account, whatever its text. */
        fun mayBePaid(liability: Account) =
            row.counterpartyAccount == null || AccountNumbers.keys(liability.accountNumber, liability.iban).isEmpty()
        // One without a number is known from its earlier payments. Their text is enough for a loan or a mortgage: the bank
        // names the lender, which none of them has. A debt to a person is not told by it, a lunch may be paid back to anybody.
        val known = numbered ?: history.onlyPartyOf(type, row.description).takeIf { !isShared }?.let(::owedTo)?.takeIf {
            it.active && mayBePaid(it) && LiabilityType.fromApi(it.liabilityType) in setOf(LiabilityType.LOAN, LiabilityType.MORTGAGE)
        }
        val past = known?.let { history.lookup(type, it.name, null) } ?: history.lookup(type, row.counterpartyName, row.description)
        // A lender may be an ordinary payee too, for an insurance of the loan: again the one that had this amount before.
        val parties = past?.parties.orEmpty()
        val isMixed = parties.any { owedTo(it.id) != null || liabilityNamed(it.name, liabilities) != null }
        val paidBefore = if (isMixed) parties.filter { hadSameAmount(it.id) }.singleOrNull() else null
        // The most frequent of the loans on one account would be a guess.
        val party = (paidBefore ?: past?.counterparty)?.takeUnless { party ->
            known == null && owedTo(party.id)?.let { isShared || !mayBePaid(it) } == true
        }
        val name = party?.name ?: row.counterpartyName ?: row.description
        val sameName = if (known == null) liabilityNamed(name, liabilities) else null
        val namesake = sameName.takeIf { party?.id == null }
        // Neither had this amount: a first or a changed instalment must not end at the payee unnoticed.
        val isEither = sameName?.active == true && paidBefore == null &&
            parties.any { it.id != sameName.id && fold(it.name) == fold(sameName.name) }
        val liability = known ?: owedTo(party?.id) ?: namesake
        // Without its number one that is closed is hardly paid off any more, and a debt to a person needs more than a text. One
        // of the very name of the payee gets the payment on the server, also when it has another number.
        val isDebtByText = LiabilityType.fromApi(liability?.liabilityType) == LiabilityType.DEBT && row.counterpartyName.orNullIfBlank() == null
        val isDoubtful = liability != null && numbered == null && (!liability.active || !mayBePaid(liability) || isDebtByText)
        return Counterparty(
            liability = liability,
            isUnsureLiability = isShared || isEither || isDoubtful || (namesake != null && namesake.name != name.trim()),
            name = liability?.name ?: name,
            id = party?.id.takeIf { liability == null },
            past = past,
        )
    }

    fun plan(rows: List<StatementRow>, context: ImportContext): List<ImportRow> {
        val accountId = context.account.id
        val matches = Matches(rows, context.existing.map { Existing(it, accountId) })
        val (open, closed) = context.ownAccounts.filter { it.id != accountId && it.type == AccountType.ASSET }.partition { it.active }
        val history = HistoryIndex(context.history)

        return rows.map { row ->
            val transferAccount = AccountNumbers.find(row.counterpartyAccount, open) ?: AccountNumbers.find(row.counterpartyAccount, closed)
            val out = row.amount.signum() < 0
            val type = when {
                transferAccount != null -> TransactionType.TRANSFER
                out -> TransactionType.WITHDRAWAL
                else -> TransactionType.DEPOSIT
            }
            val counterparty = if (transferAccount == null) counterpartyOf(row, type, context, history) else null
            val past = counterparty?.past
            val other = transferAccount?.name ?: counterparty?.liability?.name ?: row.counterpartyName ?: row.description
            val rule = if (type == TransactionType.TRANSFER) {
                null
            } else {
                RuleHints.of(
                    context.rules,
                    context.budgets,
                    RuleSubject(
                        type = type,
                        description = row.description,
                        sourceName = if (out) context.account.name else other,
                        destinationName = if (out) other else context.account.name,
                        amount = row.amount.abs(),
                    ),
                )
            }
            val category = rule?.categoryName ?: past?.categoryName.orEmpty()
            val budgetId = (rule?.budgetId ?: past?.budgetId)?.takeIf { type == TransactionType.WITHDRAWAL }
            val budget = budgetId?.let { id -> context.budgets.firstOrNull { it.id == id } }
            val duplicate = matches.duplicates[row.index]
            ImportRow(
                key = row.index.toString(),
                row = row,
                type = type,
                transferAccount = transferAccount,
                liability = counterparty?.liability,
                isUnsureLiability = counterparty?.isUnsureLiability == true,
                duplicate = duplicate,
                candidates = matches.candidates[row.index].orEmpty(),
                nearMatch = if (duplicate != null) null else matches.near(row, type, counterparty?.liability),
                description = row.description,
                counterparty = counterparty?.name ?: row.counterpartyName ?: row.description,
                counterpartyId = counterparty?.id,
                categoryName = category,
                budget = budget,
                notes = row.notes.orEmpty(),
                suggestedBy = when {
                    rule?.categoryName != null || rule?.budgetId != null -> SuggestedBy.RULE
                    category.isNotEmpty() || budget != null -> SuggestedBy.HISTORY
                    else -> null
                },
                accountCurrency = context.account.currency.code,
            ).preselected()
        }
    }

    /**
     * The reviewed [rows] on [accountId] after another look at the [stored] transactions: one that is not among the [known]
     * ones, such as a payment written by hand over the review, may be a row of the statement. That row is marked as in a new
     * plan and unticked. The others stay as they are, with the changes of the user; when none is one, [rows] themselves are
     * returned.
     */
    fun withStored(rows: List<ImportRow>, accountId: String, stored: List<TransactionGroup>, known: Set<String>): List<ImportRow> {
        // One that a row has only from another file of an e-mail sync may be another row's.
        val imported = rows.mapNotNull { it.duplicate }.filter { it.reason == DuplicateReason.IMPORTED }.map { it.group.id }
        val new = stored.filter { it.id !in known && it.id !in imported }
        if (new.isEmpty()) return rows
        // Ticked although it looks like a stored transaction: for the user it is another payment, which may be written by now.
        fun isAnother(row: ImportRow) = row.selected && row.duplicate?.reason == DuplicateReason.AMOUNT_DATE
        val matches = Matches(rows.filter { it.duplicate == null || isAnother(it) }.map { it.row }, new.map { Existing(it, accountId) })
        val compared = rows.map { row ->
            if (row.duplicate != null && !isAnother(row)) return@map row
            val duplicate = matches.duplicates[row.row.index]
            // One that is only similar says nothing new about a row the user has decided about.
            val near = if (duplicate == null && row.duplicate == null) matches.near(row.row, row.type, row.liability) else null
            val more = matches.candidates[row.row.index].orEmpty()
            // Not the transaction the user has refused: the e-mail sync would give it back.
            val refused = row.duplicate?.group?.id.takeIf { duplicate != null }
            val candidates = row.candidates.filter { it.group.id != refused } + more
            if (duplicate == null && near == null) return@map if (more.isEmpty()) row else row.copy(candidates = candidates)
            val planned = near ?: row.plannedNearMatch
            row.copy(
                duplicate = duplicate,
                candidates = candidates,
                nearMatch = planned.takeIf { duplicate == null },
                plannedNearMatch = planned,
                selected = false,
            )
        }
        return if (compared.zip(rows).all { (new, old) -> new === old }) rows else compared
    }

    /** The [existing] transactions that are or may be the payments of [rows]; each stands for one row. */
    private class Matches(rows: List<StatementRow>, private val existing: List<Existing>) {
        private val used = HashSet<String>()

        /** By [StatementRow.index]. */
        val duplicates: Map<Int, Duplicate> = duplicates(rows, existing, used)

        /** What layer 2 has chosen from. */
        val candidates: Map<Int, List<Candidate>>

        init {
            val byId = duplicates.filterValues { it.reason == DuplicateReason.EXTERNAL_ID }
            val owned = byId.values.map { it.group.id }.toSet()
            val open = existing.filter { it.group.id !in owned }
            candidates = rows.filter { it.index !in byId }
                .associate { row -> row.index to open.mapNotNull { e -> distance(row, e)?.let { Candidate(e.group, it) } } }
        }

        fun near(row: StatementRow, type: TransactionType, liability: Account?): TransactionGroup? =
            nearMatch(row, type, liability, existing.filter { it.group.id !in used })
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
        if (!e.hasAmountOf(row) || e.isOtherCardPayment(row) || e.hasOtherIdThan(row)) return null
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
     * from another format of the bank; also the same amount abroad booked at another rate; (b) the same counterparty with another amount, or with this amount up to
     * [NEAR_DAYS] away. Transfers only by (a): regular transfers to the same own account would all look similar.
     */
    private fun nearMatch(row: StatementRow, type: TransactionType, liability: Account?, unused: List<Existing>): TransactionGroup? =
        unused.firstOrNull { e ->
            if (e.isOtherCardPayment(row)) return@firstOrNull false
            // The same id with another amount: the transaction was edited, or the bank uses the number again.
            if (e.hasIdOf(row)) return@firstOrNull true
            val sameAmount = e.hasAmountOf(row)
            fun within(tolerance: Long) = e.within(row.date, tolerance) || e.within(row.valueDate, tolerance)
            if ((sameAmount || e.hasAmountAbroadOf(row)) && within(DAY_TOLERANCE)) return@firstOrNull true
            if (type == TransactionType.TRANSFER || !within(if (sameAmount) NEAR_DAYS else DAY_TOLERANCE)) return@firstOrNull false
            if (liability != null && e.group.splits.any { liability.id in setOf(it.sourceId, it.destinationId) }) return@firstOrNull true
            listOf(row.counterpartyName, row.description)
                .any { sameParty(it, e.party) || sameParty(it, e.group.first.description) }
        }?.group
}
