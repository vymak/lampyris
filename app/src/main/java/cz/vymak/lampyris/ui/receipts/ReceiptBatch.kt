package cz.vymak.lampyris.ui.receipts

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.editor.API_TYPE_CASH
import cz.vymak.lampyris.ui.editor.EditorEvent
import cz.vymak.lampyris.ui.editor.ScannableKind
import cz.vymak.lampyris.ui.editor.appendNotes
import cz.vymak.lampyris.ui.editor.receiptAttachmentName
import cz.vymak.lampyris.ui.editor.receiptCurrencyMismatch
import cz.vymak.lampyris.ui.format.decimalsOfCode
import cz.vymak.lampyris.ui.format.evaluateAmount
import cz.vymak.lampyris.ui.format.formatAmountPlain
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/*
 * Pure logic of the receipts batch (no Android, no Compose): one row per receipt file, filled by the AI ([withScan])
 * or by hand, matched with stored transactions ([findMatches]), whose attachment the receipt then becomes, and
 * compared with the other rows ([batchDuplicates]). A row without a match becomes a withdrawal ([toDraft]).
 */

/** Days a receipt may be away from a stored transaction and still be the same purchase. */
internal const val DUPLICATE_DAYS = 2L

/** A card payment is often stored with its booking day: this many days after the receipt it may still be it. */
internal const val BOOKED_DAYS = 7L

/** Receipts the AI reads at the same time. */
internal const val SCAN_CONCURRENCY = 2

/** Receipts of one batch; more would fill the cache and take the AI minutes. */
internal const val MAX_RECEIPTS = 50

/** IDLE: not read (no AI, no consent yet, or stopped); QUEUED and READING: waiting for or at the AI. */
internal enum class ScanState { IDLE, QUEUED, READING, DONE, ERROR }

/**
 * The transaction created for a receipt whose file is not attached yet: saving the row again only uploads the file.
 * [journalId] is the split that gets it (null when the answer did not tell; then the transaction is read again).
 */
@Immutable
internal data class CreatedTransaction(val groupId: String, val journalId: String?)

/**
 * A creation that was sent and whose answer never came: the server may have stored it. [newerThan] is the highest
 * transaction id known before it was sent, so the stored copy is the one with a higher id ([findStoredCopy]).
 */
@Immutable
internal data class CreateAttempt(val newerThan: Long, val date: LocalDate, val amount: BigDecimal, val sourceId: String)

/** The finished row: the receipt is in the transaction [groupId]. */
@Immutable
internal data class SavedReceipt(
    val groupId: String,
    /** Attached to a transaction that was already stored (false = a new one was created). */
    val attached: Boolean,
    /** The receipt is attached, but the empty category or budget could not be filled in. */
    val fillFailed: Boolean = false,
)

/** Why a row was not saved; the screen turns it into a text. */
internal sealed interface SaveError {
    /** The server (or the connection) refused it. */
    data class Failure(val error: Throwable) : SaveError

    /** The creation was sent but not answered; the next save checks whether it was stored ([CreateAttempt]). */
    data object OutcomeUnknown : SaveError

    /** The cache copy is gone (the system clears the cache when storage runs low). */
    data object FileMissing : SaveError
}

/** One receipt of the batch. Texts are kept exactly as typed. */
@Immutable
internal data class ReceiptRow(
    val key: Long,
    /** What is attached and read: a JPEG downscaled from the photo, or the picked file itself. */
    val file: File,
    /** The file's name as it was picked. */
    val name: String,
    val kind: ScannableKind,
    val mime: String?,
    /** Hash of the picked file, for "the same file twice". */
    val digest: String,
    /** [file] is the downscaled photo, attached under a dated name ("uctenka-20261210.jpg"). */
    val downscaled: Boolean,
    val date: LocalDate,
    val scan: ScanState = ScanState.IDLE,
    /** Why the AI could not read it. */
    val scanError: EditorEvent.Message? = null,
    /** The AI's warnings, in the UI language. */
    val warnings: List<String> = emptyList(),
    /** In the currency of the account. */
    val amount: String = "",
    /** The receipt total when the receipt is in another currency than the account. */
    val foreignAmount: String = "",
    val foreignCurrency: String? = null,
    /** Currency of the receipt as the AI read it: decides what the amounts are when the account changes. */
    val receiptCurrency: String? = null,
    /** Filled in or corrected by hand: "read all" leaves it alone. */
    val edited: Boolean = false,
    /** Counterparty (expense account) name. */
    val merchant: String = "",
    /** The existing expense account of [merchant], sent by id. */
    val merchantId: String? = null,
    val description: String = "",
    val category: String = "",
    val budgetId: String? = null,
    /** The own account that paid; "" until the accounts are loaded. */
    val accountId: String = "",
    /** Currency of that account; null until the accounts are loaded. */
    val currency: Currency? = null,
    val notes: String = "",
    /** null = the default (selected once it can be saved and needs no check); else the user's choice. */
    val selected: Boolean? = null,
    /** The user wants a new transaction although a stored one matches. */
    val asNew: Boolean = false,
    /** The stored transaction the user agreed to attach the receipt to (an uncertain match needs it). */
    val confirmedGroup: String? = null,
    val attempt: CreateAttempt? = null,
    val created: CreatedTransaction? = null,
    val saved: SavedReceipt? = null,
    val saveError: SaveError? = null,
) {
    val isReading: Boolean get() = scan == ScanState.QUEUED || scan == ScanState.READING

    /** Its transaction exists: nothing about it can be edited here any more. */
    val isStored: Boolean get() = saved != null || created != null

    /** The transaction the receipt belongs to since it was saved (or created). */
    val storedGroupId: String? get() = saved?.groupId ?: created?.groupId

    /** The row's title: its description, else the merchant, else the file name. */
    val title: String get() = description.trim().ifEmpty { merchant.trim() }.ifEmpty { name }
}

// ---- Accounts ----

/** The account new rows start with: [settingsDefault] when it is an active asset account, else the first one. */
internal fun defaultAccount(accounts: List<Account>, settingsDefault: String?): Account? {
    val usable = accounts.filter { it.active && it.type == AccountType.ASSET }
    return usable.firstOrNull { it.id == settingsDefault } ?: usable.firstOrNull()
}

/**
 * The row paid from [account]. With another currency the amounts change their place, never their currency: the total of
 * a receipt in the new account's currency is the amount, the total of any other one is the foreign amount, and an
 * amount typed for the former account is dropped.
 */
internal fun ReceiptRow.withAccount(account: Account): ReceiptRow {
    val resolved = copy(accountId = account.id, currency = account.currency)
    val receipt = (foreignCurrency ?: receiptCurrency)?.uppercase(Locale.ROOT) ?: return resolved
    val target = account.currency.code.uppercase(Locale.ROOT)
    return when {
        receipt == target ->
            if (foreignCurrency == null) {
                resolved
            } else {
                resolved.copy(amount = foreignAmount.ifBlank { amount }, foreignAmount = "", foreignCurrency = null)
            }
        currency == null || currency.code.equals(target, ignoreCase = true) -> resolved
        foreignCurrency == null -> resolved.copy(amount = "", foreignAmount = amount, foreignCurrency = receipt)
        else -> resolved.copy(amount = "")
    }
}

/** The row with its account resolved among the loaded [accounts] ([fallback] when it has none or it is gone). */
internal fun ReceiptRow.withAccountFrom(accounts: List<Account>, fallback: Account?): ReceiptRow {
    if (isStored) return this
    return (accounts.firstOrNull { it.id == accountId } ?: fallback)?.let { withAccount(it) } ?: this
}

// ---- Filling ----

/**
 * The row filled from what the AI read. Values the receipt does not have keep what the row had. A receipt in another
 * currency than the account puts its total into the foreign amount and leaves the amount to the user (it is not
 * converted); so does one read before the account is known ([withAccount] then decides). [match] is an existing expense account named like the merchant.
 */
internal fun ReceiptRow.withScan(result: ReceiptScan, match: AccountSuggestion?): ReceiptRow {
    val total = result.total?.abs()?.takeIf { it.signum() > 0 }
    val foreign = if (currency == null) {
        result.currencyCode?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 3 }
    } else {
        receiptCurrencyMismatch(result.currencyCode, currency.code)
    }
    val merchantName = (match?.name ?: result.merchant)?.trim().orEmpty()
    return copy(
        scan = ScanState.DONE,
        scanError = null,
        warnings = result.warnings.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        date = result.date ?: date,
        amount = when {
            foreign != null -> ""
            total != null -> formatAmountPlain(total, currency?.decimals ?: 2)
            else -> amount
        },
        foreignAmount = if (foreign != null && total != null) formatAmountPlain(total, decimalsOfCode(foreign)) else "",
        foreignCurrency = foreign,
        receiptCurrency = result.currencyCode?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 3 },
        merchant = merchantName.ifEmpty { merchant },
        merchantId = if (merchantName.isNotEmpty()) match?.id else merchantId,
        description = result.description?.trim()?.ifEmpty { null } ?: merchantName.ifEmpty { description },
        category = result.categoryName?.trim()?.ifEmpty { null } ?: category,
        notes = appendNotes(notes, result.notes),
    )
}

/** The amount in the account's currency, or null when it is empty or not a positive number. */
internal fun ReceiptRow.parsedAmount(): BigDecimal? =
    evaluateAmount(amount, maxFractionDigits = currency?.decimals ?: 2)?.takeIf { it.signum() > 0 }

/** The receipt total in its own currency (only for a receipt in another currency). */
internal fun ReceiptRow.parsedForeignAmount(): BigDecimal? =
    if (foreignCurrency == null) null else evaluateAmount(foreignAmount, decimalsOfCode(foreignCurrency))?.takeIf { it.signum() > 0 }

/** What is missing before a new transaction can be created from the row. */
internal enum class RowProblem { AMOUNT, DESCRIPTION, ACCOUNT }

internal fun ReceiptRow.problems(): List<RowProblem> = buildList {
    if (parsedAmount() == null) add(RowProblem.AMOUNT)
    if (description.isBlank() && merchant.isBlank()) add(RowProblem.DESCRIPTION)
    if (accountId.isBlank()) add(RowProblem.ACCOUNT)
}

/**
 * Not finished, not being read, and complete. A receipt for a stored transaction ([attach]) and one whose transaction
 * was already created need no more data.
 */
internal fun ReceiptRow.canSave(attach: Boolean): Boolean =
    saved == null && !isReading && (attach || created != null || problems().isEmpty())

/** The withdrawal of a row: from its own account to the merchant (an existing account by id, else by name). */
internal fun ReceiptRow.toDraft(zone: ZoneId = ZoneId.systemDefault()): TransactionDraft {
    val amount = requireNotNull(parsedAmount()) { "The row has no amount" }
    val payee = merchant.trim()
    val text = description.trim().ifEmpty { payee }
    val foreign = parsedForeignAmount()
    return TransactionDraft(
        type = TransactionType.WITHDRAWAL,
        splits = listOf(
            SplitDraft(
                // A receipt says the day, not the time.
                date = date.atTime(LocalTime.MIDNIGHT).atZone(zone).toOffsetDateTime(),
                dateOnly = true,
                amount = amount,
                description = text,
                sourceId = accountId,
                destinationId = merchantId?.takeIf { payee.isNotEmpty() },
                destinationName = payee.ifEmpty { text },
                categoryName = category.trim().ifEmpty { null },
                budgetId = budgetId,
                notes = notes.trim().ifEmpty { null },
                currencyCode = currency?.code,
                foreignAmount = foreign,
                foreignCurrencyCode = foreignCurrency.takeIf { foreign != null },
            ),
        ),
    )
}

/** Name of the attached file: "uctenka-20261210.jpg" for a downscaled photo, else the file's own. */
internal fun ReceiptRow.attachmentName(): String = when {
    downscaled -> receiptAttachmentName(date)
    name.isNotBlank() -> name.trim()
    kind == ScannableKind.PDF -> receiptAttachmentName(date).removeSuffix(".jpg") + ".pdf"
    else -> receiptAttachmentName(date)
}

/** The total of [rows] (meaningful for rows in one currency only). */
internal fun totalOf(rows: List<ReceiptRow>): BigDecimal =
    rows.fold(BigDecimal.ZERO) { sum, row -> sum + (row.parsedAmount() ?: BigDecimal.ZERO) }

// ---- Matching with stored transactions ----

/** The stored transaction a receipt belongs to. */
@Immutable
internal data class ReceiptMatch(
    val group: TransactionGroup,
    /** The split with the receipt's amount: the file is attached to it. */
    val journalId: String,
    /** Amount, day and counterparty agree; otherwise the user has to confirm it. */
    val sure: Boolean,
) {
    val split: TransactionSplit get() = group.splits.firstOrNull { it.journalId == journalId } ?: group.first

    /** It may have this very receipt already. */
    val hasAttachments: Boolean get() = group.splits.any { it.hasAttachments }
}

/** The shop, else the description: "Nákup potravin" alone says nothing while the shop is known. */
private fun ReceiptRow.partyTexts(): List<String> = listOf(merchant.ifBlank { description }).filter { it.isNotBlank() }

private fun similarParty(own: List<String>, others: List<String?>): Boolean =
    own.any { text -> others.any { sameParty(text, it) } }

private fun ReceiptRow.sameAmountAs(split: TransactionSplit, own: BigDecimal?, foreign: BigDecimal?): Boolean {
    val sameOwn = own != null && split.amount.compareTo(own) == 0 &&
        (currency == null || split.currency.code == currency.code)
    if (sameOwn) return true
    val storedForeign = split.foreignAmount ?: return false
    val storedCurrency = split.foreignCurrency
    return foreign != null && storedForeign.compareTo(foreign) == 0 &&
        (storedCurrency == null || storedCurrency.code == foreignCurrency)
}

/**
 * The stored withdrawal each row belongs to, by row key. Sure: the same amount (or foreign amount) and currency, at
 * most [DUPLICATE_DAYS] after the receipt, a similar counterparty. To confirm: the same without a similar counterparty,
 * stored before the day of the receipt (yesterday's equal lunch), or with a similar one up to [BOOKED_DAYS] after it. Every transaction goes to one row only,
 * the best matches first. Transactions this batch has already used are left out.
 */
internal fun findMatches(rows: List<ReceiptRow>, groups: List<TransactionGroup>): Map<Long, ReceiptMatch> {
    class Candidate(val key: Long, val match: ReceiptMatch, val days: Long)

    val used = rows.mapNotNullTo(HashSet()) { it.storedGroupId }
    val candidates = ArrayList<Candidate>()
    for (row in rows) {
        if (row.isStored) continue
        val own = row.parsedAmount()
        val foreign = row.parsedForeignAmount()
        if (own == null && foreign == null) continue
        val texts = row.partyTexts()
        for (group in groups) {
            if (group.id in used) continue
            for (split in group.splits) {
                if (split.type != TransactionType.WITHDRAWAL || !row.sameAmountAs(split, own, foreign)) continue
                val after = ChronoUnit.DAYS.between(row.date, split.date.toLocalDate())
                val near = abs(after) <= DUPLICATE_DAYS
                val similar = similarParty(texts, listOf(split.destinationName, split.description, group.title))
                if (!near && !(similar && after in 1..BOOKED_DAYS)) continue
                candidates += Candidate(row.key, ReceiptMatch(group, split.journalId, sure = near && similar && after >= 0), abs(after))
            }
        }
    }
    val result = LinkedHashMap<Long, ReceiptMatch>()
    for (candidate in candidates.sortedWith(compareBy({ !it.match.sure }, { it.days }))) {
        if (candidate.key in result || !used.add(candidate.match.group.id)) continue
        result[candidate.key] = candidate.match
    }
    return result
}

/** Whether the receipt may be attached to [match] without asking: a sure one, or one the user agreed to. */
internal fun ReceiptRow.isSettled(match: ReceiptMatch): Boolean = match.sure || confirmedGroup == match.group.id

/**
 * Rows that repeat another row of the batch (the same receipt twice): row key to the key of the other row, which is
 * an earlier one or one that is already saved.
 */
internal fun batchDuplicates(rows: List<ReceiptRow>): Map<Long, Long> {
    val result = LinkedHashMap<Long, Long>()
    rows.forEachIndexed { index, row ->
        if (row.isStored) return@forEachIndexed
        val amount = row.parsedAmount() ?: return@forEachIndexed
        val texts = row.partyTexts()
        val other = rows.withIndex().firstOrNull { (otherIndex, other) ->
            if (otherIndex == index || (otherIndex > index && !other.isStored)) return@firstOrNull false
            val otherAmount = other.parsedAmount() ?: return@firstOrNull false
            if (otherAmount.compareTo(amount) != 0 || other.currency?.code != row.currency?.code) return@firstOrNull false
            if (abs(ChronoUnit.DAYS.between(other.date, row.date)) > DUPLICATE_DAYS) return@firstOrNull false
            val otherTexts = other.partyTexts()
            // Without any name only the amount and the day can tell.
            texts.isEmpty() || otherTexts.isEmpty() || similarParty(texts, otherTexts)
        }
        if (other != null) result[row.key] = other.value.key
    }
    return result
}

/** Dates of stored transactions, both inclusive. */
@Immutable
internal data class DateRange(val from: LocalDate, val to: LocalDate)

/**
 * The dates [findMatches] needs stored transactions for: the days around each unsaved row, overlapping ones merged.
 * Not one range over the whole batch, so a single receipt with a misread year does not load years of transactions.
 */
internal fun neededRanges(rows: List<ReceiptRow>): List<DateRange> {
    val result = ArrayList<DateRange>()
    for (date in rows.filter { !it.isStored }.map { it.date }.distinct().sorted()) {
        val range = DateRange(date.minusDays(DUPLICATE_DAYS), date.plusDays(BOOKED_DAYS))
        val last = result.lastOrNull()
        if (last != null && !range.from.isAfter(last.to.plusDays(1))) {
            result[result.lastIndex] = DateRange(last.from, maxOf(last.to, range.to))
        } else {
            result += range
        }
    }
    return result
}

/** Whether the [loaded] ranges hold everything in [needed]. */
internal fun rangesCover(loaded: List<DateRange>, needed: List<DateRange>): Boolean =
    needed.all { range -> loaded.any { it.from <= range.from && it.to >= range.to } }

// ---- Filling in an existing transaction ----

/** What a stored transaction lacks and the receipt's row has. */
internal data class MissingFields(val categoryName: String?, val budgetId: String?) {
    val isEmpty: Boolean get() = categoryName == null && budgetId == null
}

/** The category and budget of the row [group] lacks. Only for one split: in a split group more may differ on purpose. */
internal fun ReceiptRow.missingFields(group: TransactionGroup): MissingFields {
    val split = group.splits.singleOrNull() ?: return MissingFields(null, null)
    return MissingFields(
        categoryName = category.trim().ifEmpty { null }?.takeIf { split.categoryName.isNullOrBlank() },
        budgetId = budgetId?.takeIf { split.type == TransactionType.WITHDRAWAL && split.budgetId.isNullOrBlank() },
    )
}

// ---- A creation without an answer ----

/** The highest numeric id of [groups] and [alsoKnown] (0 without any): what [CreateAttempt.newerThan] remembers. */
internal fun highestGroupId(groups: List<TransactionGroup>, alsoKnown: Collection<String>): Long =
    (groups.map { it.id } + alsoKnown).mapNotNull { it.toLongOrNull() }.maxOrNull() ?: 0L

/**
 * The transaction a lost answer was about: a withdrawal of the same amount, account and day that is newer than what
 * was known before [attempt] and not [used] by another row. Its description is not compared, a rule may have changed it.
 */
internal fun findStoredCopy(attempt: CreateAttempt, groups: List<TransactionGroup>, used: Set<String>): TransactionGroup? =
    groups.filter { group ->
        val id = group.id.toLongOrNull()
        id != null && id > attempt.newerThan && group.id !in used && group.splits.any { split ->
            split.type == TransactionType.WITHDRAWAL && split.sourceId == attempt.sourceId &&
                split.amount.compareTo(attempt.amount) == 0 && sameDay(split.date, attempt.date)
        }
    }.minByOrNull { it.id.toLong() }

/** The server may answer in another time zone than the phone's, where local midnight is the day before or after. */
private fun sameDay(stored: OffsetDateTime, date: LocalDate): Boolean =
    abs(ChronoUnit.DAYS.between(date, stored.toLocalDate())) <= 1
