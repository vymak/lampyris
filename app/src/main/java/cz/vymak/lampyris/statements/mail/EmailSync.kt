package cz.vymak.lampyris.statements.mail

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.statements.AccountNumbers
import cz.vymak.lampyris.statements.Duplicate
import cz.vymak.lampyris.statements.DuplicateReason
import cz.vymak.lampyris.statements.ImportPlan
import cz.vymak.lampyris.statements.ImportRow
import cz.vymak.lampyris.statements.ParsedStatement
import cz.vymak.lampyris.statements.StatementException
import cz.vymak.lampyris.statements.StatementFormat
import cz.vymak.lampyris.statements.StatementParser
import cz.vymak.lampyris.statements.StatementRow
import cz.vymak.lampyris.statements.orNullIfBlank
import cz.vymak.lampyris.statements.sameAs
import java.math.BigDecimal
import java.time.LocalDate

/*
 * The logic of "Synchronizovat z e-mailu" between the mailbox and the review:
 * - every attachment becomes one or more statement files (a ZIP is unpacked); the payments in the text of a message
 *   are one more file; a file that cannot be read carries its own error without stopping the others;
 * - rows that repeat a row of another file of the same sync are imported once;
 * - a message is marked as processed only when every row of every file in it is in Firefly III afterwards.
 */

/** One statement file of an e-mail: [statement], or the [problem] (a UI text) that kept it from being read. */
class MailFile(
    /** Unique in the sync: "<message>/<n>". */
    val key: String,
    val messageKey: String,
    /** The file name (inside the archive for a ZIP entry). */
    val name: String,
    /** The ZIP it came from. */
    val archive: String? = null,
    val statement: ParsedStatement? = null,
    val encoding: String? = null,
    val problem: String? = null,
)

/** Reads the payments of an e-mail's text with the AI; throws an [AiReadException] whose message is a UI text. */
internal typealias AiMailReader = suspend (text: String, message: MailMessage) -> List<ParsedStatement>

internal class AiReadException(message: String) : Exception(message)

internal object EmailFiles {

    private class Part(val name: String, val archive: String? = null) {
        fun failed(problem: String) = Read(this, problem = problem)
        fun failed(id: Int) = failed(AppTexts.string(id))
    }

    private class Read(
        val part: Part,
        val statement: ParsedStatement? = null,
        val encoding: String? = null,
        val problem: String? = null,
    )

    /** The statement files of [message] picked by [rule]. */
    suspend fun of(message: MailMessage, rule: MailRule, zipPassword: String?, ai: AiMailReader?): List<MailFile> {
        val files = message.attachments.flatMap { read(it, rule, zipPassword) }.toMutableList()
        if (message.wantsBody) files += readText(message, rule, ai, attached = files.isNotEmpty())
        return files.mapIndexed { i, file ->
            MailFile(
                key = "${message.trackingId}/$i",
                messageKey = message.trackingId,
                name = file.part.name,
                archive = file.part.archive,
                statement = file.statement,
                encoding = file.encoding,
                problem = file.problem,
            )
        }
    }

    private fun read(attachment: MailAttachment, rule: MailRule, zipPassword: String?): List<Read> {
        val part = Part(attachment.name)
        val bytes = attachment.content ?: return listOf(
            part.failed(if (attachment.tooLarge) R.string.imap_file_error_too_large else R.string.imap_file_error_missing),
        )
        if (MailRules.extensionOf(attachment.name) != "zip" && !ZipReader.looksLikeZip(bytes)) {
            return listOf(parse(part, bytes))
        }
        val wanted = try {
            ZipReader.read(bytes, zipPassword) { MailRules.extensionOf(it) in rule.extensions }
        } catch (e: ZipReadException) {
            return listOf(part.failed(textOf(e.error)))
        }
        if (wanted.isEmpty()) return listOf(part.failed(R.string.imap_file_error_no_statement))
        return wanted.map { entry ->
            val inner = Part(entry.name.substringAfterLast('/'), archive = attachment.name)
            entry.data?.let { parse(inner, it) } ?: inner.failed(textOf(entry.error ?: ZipError.CORRUPT))
        }
    }

    private fun parse(part: Part, bytes: ByteArray): Read = try {
        val result = StatementParser.parse(bytes)
        Read(part, statement = result.statement, encoding = result.encoding)
    } catch (e: StatementException) {
        part.failed(statementProblem(e))
    }

    private suspend fun readText(message: MailMessage, rule: MailRule, ai: AiMailReader?, attached: Boolean): List<Read> {
        val byAi = rule.cardPayments == CardPayments.AI
        val part = Part(AppTexts.string(if (byAi) R.string.import_format_ai_card else R.string.import_format_csob_card))
        val body = message.body ?: return listOf(part.failed(R.string.imap_file_error_missing))
        val statements = try {
            when {
                !byAi -> CsobCardMail.parse(body)
                ai == null -> throw AiReadException(AppTexts.string(R.string.imap_ai_not_ready))
                else -> ai(MailText.of(body), message)
            }
        } catch (e: StatementException) {
            return listOf(part.failed(statementProblem(e)))
        } catch (e: AiReadException) {
            return listOf(part.failed(AppTexts.string(R.string.imap_file_error_ai, e.message.orEmpty())))
        }
        // Nothing in the text is fine next to an attached statement, otherwise it has to be seen.
        if (statements.isEmpty() && !attached) return listOf(part.failed(R.string.imap_file_error_no_payments))
        return statements.map { Read(part, statement = it) }
    }

    private fun textOf(error: ZipError): Int = when (error) {
        ZipError.NOT_ZIP -> R.string.imap_file_error_not_zip
        ZipError.PASSWORD_REQUIRED -> R.string.imap_file_error_password_required
        ZipError.PASSWORD_WRONG -> R.string.imap_file_error_password_wrong
        ZipError.UNSUPPORTED -> R.string.imap_file_error_unsupported
        ZipError.CORRUPT -> R.string.imap_file_error_corrupt
        ZipError.TOO_LARGE -> R.string.imap_file_error_too_large
    }
}

/** The UI text of a file that could not be read. */
internal fun statementProblem(e: StatementException): String = when (e.code) {
    StatementException.Code.UNKNOWN_FORMAT -> AppTexts.string(R.string.import_error_unknown)
    StatementException.Code.NO_ROWS -> AppTexts.string(R.string.import_error_empty)
    StatementException.Code.MALFORMED -> AppTexts.string(R.string.import_error_malformed, e.detail.orEmpty())
}

/** A file of the sync with its target account and planned rows (null until both are known). */
data class PlannedFile(
    val key: String,
    val messageKey: String,
    val accountId: String?,
    val rows: List<ImportRow>?,
    val failed: Boolean = false,
    /** Of the statement; two formats of one statement have different bank ids. */
    val format: StatementFormat? = null,
    /** The days the statement covers. */
    val period: ClosedRange<LocalDate>? = null,
    /** The days it is for, when they are other than [period], which reaches to its first row ([ParsedStatement.covers]). */
    val covers: ClosedRange<LocalDate>? = null,
    /** The number of the bank account in the statement, when it has one: the user may import two of them into one account. */
    val accountNumber: String? = null,
) {
    /** Statements of two accounts of the bank have no payment in common, also when they are imported into the same one. */
    fun isOtherStatementThan(other: PlannedFile): Boolean = AccountNumbers.differ(accountNumber, other.accountNumber)

    /** Whether the two statements have a day in common; one that does not say its days may be for any. */
    fun overlaps(other: PlannedFile): Boolean {
        val mine = covers ?: period ?: return true
        val theirs = other.covers ?: other.period ?: return true
        return mine.start <= theirs.endInclusive && theirs.start <= mine.endInclusive
    }
}

/** A row of a file within the sync. */
data class RowId(val file: String, val row: String)

internal object EmailBatch {

    /** The amount of this row, without its sign, in every currency the file gives. */
    private fun StatementRow.amounts(): Set<Pair<String, BigDecimal>> = listOf(currency to amount, foreignCurrency to foreignAmount)
        .mapNotNull { (code, value) -> if (code != null && value != null) code to value.abs().stripTrailingZeros() else null }.toSet()

    private fun StatementRow.sharesAmountWith(other: StatementRow): Boolean = amounts().any { it in other.amounts() }

    /** One side of a transfer between own accounts. */
    private class Transfer(val id: RowId, val account: String, val from: String, val to: String, val row: StatementRow) {
        fun isOtherSideOf(side: Transfer): Boolean =
            account != side.account && from == side.from && to == side.to && row.sharesAmountWith(side.row) &&
                ImportPlan.daysBetween(row.date, side.row.date) <= ImportPlan.DAY_TOLERANCE
    }

    /** A row of the sync with its file and target account. */
    private class Entry(val file: PlannedFile, val account: String, val row: ImportRow) {
        val id = RowId(file.key, row.key)
        val isCard: Boolean get() = row.row.cardStamp != null

        fun daysTo(day: LocalDate): Long = listOfNotNull(row.row.date, row.row.valueDate).minOf { ImportPlan.daysBetween(it, day) }

        /** The same payment in another format of the bank's statement, as far as can be told without a common id. */
        fun maybeSameAs(other: Entry): Boolean {
            val mine = file.period ?: return false
            val theirs = other.file.period ?: return false
            return account == other.account && file.key != other.file.key && !file.isOtherStatementThan(other.file) &&
                file.format != null && other.file.format != null && file.format != other.file.format &&
                row.row.currency == other.row.row.currency && row.row.amount.sameAs(other.row.row.amount) &&
                // Otherwise the other statement cannot contain it: two payments.
                row.row.date in theirs && other.row.row.date in mine &&
                daysTo(other.row.row.date) <= ImportPlan.DAY_TOLERANCE
        }

        /**
         * The same payment under another number in a second statement of the same format: those that only number the
         * payments of each statement start again in the daily and in the monthly one. Both have all payments of their days,
         * so the day has to be the same. Two daily ones have none in common, although a bank that gives only value dates may
         * date payments in both to the same weekend.
         */
        fun isRenumbered(other: Entry): Boolean =
            account == other.account && !file.isOtherStatementThan(other.file) &&
                file.format != null && file.format == other.file.format &&
                (row.row.isWeakId || other.row.row.isWeakId) && row.row.date == other.row.row.date &&
                row.row.currency == other.row.row.currency && row.row.amount.sameAs(other.row.row.amount) &&
                file.overlaps(other.file)
    }

    /**
     * Whether the purchase [card] may be this row, which has the same amount in another currency: booked no sooner, and made
     * about the day the statement gives for it, if any. An e-mail that names only that amount says less: the statement has to
     * give the very day, or name the same shop.
     */
    private fun StatementRow.mayBook(card: StatementRow): Boolean {
        if (date < card.date) return false
        val bothAmounts = card.foreignAmount != null && foreignAmount != null
        val bought = valueDate?.takeIf { it < date } ?: return bothAmounts || sameParty(card.description, description)
        return ImportPlan.daysBetween(bought, card.date) <= if (bothAmounts) VALUE_DATE_TOLERANCE else 0
    }

    /** The rows seen so far by what they have in common and, within their file, by how many equal ones came before. */
    private class Occurrences {
        private val first = HashMap<Pair<List<Any?>, Int>, MutableList<Entry>>()
        private val counts = HashMap<Pair<List<Any?>, String>, Int>()

        /** The row of an earlier file that [entry] repeats, or null when it is new. */
        fun add(entry: Entry, signature: List<Any?>): RowId? {
            val number = counts.merge(signature to entry.id.file, 1, Int::plus) ?: 1
            val known = first.getOrPut(signature to number) { mutableListOf() }
            val same = known.firstOrNull { entry.isCard || !it.file.isOtherStatementThan(entry.file) }
            if (same == null) known += entry
            return same?.id
        }
    }

    /** [repeats]: id of the later row → id of the first one; [maybe]: those of them that are only a guess. */
    private class Matches(val repeats: Map<RowId, RowId>, val maybe: Set<RowId>)

    /** Rows found in Firefly III before the sync do not count; rows imported in this sync still do. */
    private val ImportRow.counts: Boolean get() = duplicate == null || duplicate.reason == DuplicateReason.IMPORTED

    private fun entriesOf(files: List<PlannedFile>): List<Entry> = files.flatMap { file ->
        val account = file.accountId ?: return@flatMap emptyList()
        file.rows.orEmpty().map { Entry(file, account, it) }
    }

    /**
     * Rows that repeat a row of an earlier file: id of the later row → id of the first one. The same account, amount
     * and bank id (and day, for an id that is not unique), or without one the same day and description; a transfer between two own accounts also matches the
     * other account's side (in either currency). Equal rows of ONE file are different payments: the second one repeats
     * only the second one of another file.
     *
     * Two formats of one statement have different bank ids: a row of the same amount within the tolerance repeats the
     * other format's closest one, unless the user ticks it ([takenOver]) as a payment of its own. So does one of the same
     * day and amount in another statement of the same format, when an id is only its number in the statement.
     *
     * A card payment from an e-mail repeats the same authorisation in another e-mail, or a statement row of that amount and
     * currency within the tolerance (each row stands for one payment), wherever the statement is; also one booked with
     * another amount when both name the same amount in another currency (some e-mails name only that one) and the days or
     * the shop fit ([mayBook]). For the card rows in [takenOver] it is the other way round: the statement row (unless already imported)
     * repeats them.
     */
    fun repeats(files: List<PlannedFile>, takenOver: Set<RowId> = emptySet()): Map<RowId, RowId> =
        match(entriesOf(files).filter { it.row.counts }, takenOver).repeats

    /** The first row of the payment the row [id] is of. */
    private fun rootOf(id: RowId, repeats: Map<RowId, RowId>): RowId = generateSequence(id) { repeats[it] }.last()

    private fun match(entries: List<Entry>, takenOver: Set<RowId>): Matches {
        val repeats = LinkedHashMap<RowId, RowId>()
        val maybe = HashSet<RowId>()
        val (cards, booked) = entries.partition { it.isCard }
        val seen = Occurrences()
        for (entry in booked) {
            val row = entry.row.row
            val amount = row.amount.stripTrailingZeros()
            val bankId = row.externalId.orNullIfBlank()
            val first = seen.add(
                entry,
                listOf(entry.account, amount, bankId ?: row.description, row.date.takeIf { bankId == null || row.isWeakId }),
            )
            if (first != null) repeats[entry.id] = first
        }

        // Another statement of the same format with other numbers, file by file; each payment is once in a file. Of several
        // equal ones the row of the same shop first.
        val before = ArrayList<Entry>()
        for (own in booked.groupBy { it.file.key }.values) {
            val found = own.filter { it.id in repeats }.mapTo(HashSet()) { rootOf(it.id, repeats) }
            for (sameText in listOf(true, false)) {
                for (later in own) {
                    if (later.id in repeats || later.id in takenOver) continue
                    val known = before.firstOrNull {
                        it.isRenumbered(later) && (!sameText || it.row.row.description == later.row.row.description) &&
                            rootOf(it.id, repeats) !in found
                    } ?: continue
                    val origin = rootOf(known.id, repeats)
                    found += origin
                    repeats[later.id] = origin
                    maybe += later.id
                }
            }
            before += own
        }

        val transfers = mutableListOf<Transfer>()
        /** Rows that repeat the side of the other account. */
        val sides = HashSet<RowId>()
        for (entry in booked) {
            val other = entry.row.transferAccount?.id
            if (entry.id in repeats || entry.row.type != TransactionType.TRANSFER || other == null) continue
            val out = entry.row.row.amount.signum() < 0
            val (from, to) = if (out) entry.account to other else other to entry.account
            val side = Transfer(entry.id, entry.account, from, to, entry.row.row)
            // The other side is in the other account's statement; two equal rows of one account are two transfers.
            val match = transfers.firstOrNull { it.isOtherSideOf(side) }
            if (match != null) {
                repeats[entry.id] = match.id
                sides += entry.id
                transfers -= match
            } else {
                transfers += side
            }
        }

        // Another format of the same statement, file by file; each row stands for one row of every other format.
        val used = HashSet<Pair<RowId, StatementFormat?>>()
        val earlier = ArrayList<Entry>()
        for (own in booked.groupBy { it.file.key }.values) {
            val format = own.first().file.format
            val open = own.filter { it.id !in repeats }
            open.filter { it.id !in takenOver }
                .flatMap { later -> earlier.filter { it.maybeSameAs(later) }.map { Triple(later, it, it.daysTo(later.row.row.date)) } }
                .sortedBy { it.third }
                .forEach { (later, first, _) ->
                    if (later.id !in repeats && used.add(first.id to format)) {
                        repeats[later.id] = first.id
                        maybe += later.id
                    }
                }
            // A transfer known from the other account's statement can be in another format of this one too.
            earlier += own.filter { it.id !in repeats || it.id in sides }
        }

        for (card in cards) {
            val row = card.row.row
            seen.add(card, listOf(card.account, row.cardStamp, row.amount.stripTrailingZeros(), row.description))?.let { repeats[card.id] = it }
        }
        val paired = HashSet<RowId>()
        /** Pairs the cards with the statement rows that [fit], the closest days first; [sure] or only a guess. */
        fun pair(sure: Boolean, fit: (card: StatementRow, booked: StatementRow) -> Boolean) {
            val open = booked.filter { it.id !in repeats && it.id !in paired }
            cards.filter { it.id !in repeats && it.id !in paired }
                .flatMap { card ->
                    open.filter { it.account == card.account && fit(card.row.row, it.row.row) }
                        .filter { sure || it.id !in takenOver || card.id !in takenOver }
                        .map { Triple(card, it, it.daysTo(card.row.row.date)) }
                }
                .filter { it.third <= ImportPlan.DAY_TOLERANCE }
                .sortedBy { it.third }
                .forEach { (card, statement, _) ->
                    if (card.id in paired || statement.id in paired) return@forEach
                    paired += card.id
                    paired += statement.id
                    // A card payment imported in this sync keeps its statement row a repeat.
                    val chosen = card.id in takenOver || card.row.duplicate != null
                    val (later, first) = if (statement.row.duplicate == null && chosen) statement to card else card to statement
                    repeats[later.id] = first.id
                    if (!sure) maybe += later.id
                }
        }
        pair(sure = true) { card, statement -> statement.currency == card.currency && statement.amount.sameAs(card.amount) }
        // The bank books a payment abroad at another rate than the one it announced, or it announced only the amount abroad.
        pair(sure = false) { card, statement ->
            statement.amount.signum() == card.amount.signum() && statement.sharesAmountWith(card) && statement.mayBook(card)
        }
        return Matches(repeats, maybe)
    }

    /**
     * [files] with every stored transaction standing for one payment of the whole sync. Each file is planned on its
     * own, so four card payments of 65 Kč in four e-mails all find the one of 65 Kč in Firefly III, and three real
     * payments would be left out. The closest payment keeps it, the others look for another one or are new. Rows that
     * are the same payment (a card payment and its statement row, two formats of a statement) share it, with two exceptions:
     * - a card payment that is surely another one ([ImportPlan.Stored.isOtherCardPayment]) was only paired with the wrong
     *   statement row: the row keeps the transaction and the card payment is new;
     * - a row with another bank id may be another payment or the same one from another format of the bank. Then nobody gets
     *   the transaction, it is only shown as similar and the user decides.
     * Always worked out from what the plan has found, never from an earlier result: each file is settled as soon as it is
     * planned, and their order must not matter.
     */
    fun settle(files: List<PlannedFile>): List<PlannedFile> {
        val entries = entriesOf(files)
        val repeats = match(entries, emptySet()).repeats
        // Surely stored, also from the statement of the other account of a transfer.
        val fixed = entries.filter { it.row.duplicate != null && it.row.duplicate.reason != DuplicateReason.AMOUNT_DATE }
            .map { it to checkNotNull(it.row.duplicate).group }
        val storedAs = fixed.associate { (entry, group) -> rootOf(entry.id, repeats) to group }
        val changed = HashMap<RowId, ImportRow>()
        for (ofAccount in entries.groupBy { it.account }.values) {
            changed += settleAccount(ofAccount.groupBy { rootOf(it.id, repeats) }, storedAs, fixed.map { it.second.id })
        }
        if (changed.isEmpty()) return files
        return files.map { file -> file.copy(rows = file.rows?.map { changed[RowId(file.key, it.key)] ?: it }) }
    }

    /** The transaction [group] and how well it fits the rows [of] the payment [root]. */
    private class Claim(val root: RowId, val of: List<Entry>, val group: TransactionGroup, val distance: Double)

    /**
     * The changed rows of one account. [payments]: its rows by the first row of their payment; [storedAs]: the transaction of
     * each payment that is surely stored; [taken]: ids of all such transactions.
     */
    private fun settleAccount(
        payments: Map<RowId, List<Entry>>,
        storedAs: Map<RowId, TransactionGroup>,
        taken: List<String>,
    ): Map<RowId, ImportRow> {
        /** What each row is stored as, and what is only similar. */
        val matches = HashMap<Entry, Pair<TransactionGroup?, TransactionGroup?>>()
        val open = payments.filterKeys { it !in storedAs }.toList().toMutableList()
        // Each file is planned on its own, so another row of a stored payment may be planned with another transaction, or an
        // earlier look at fewer files has taken the stored one from it. It shares the stored one when that fits it. Otherwise
        // that it is that payment may be a wrong guess (equal payments on near days): it is a payment of its own and keeps its
        // transaction unless another one gets it, then the user is asked. One without any transaction stays as planned.
        for ((root, stored) in storedAs) {
            val (fitting, others) = payments[root].orEmpty()
                .filter { it.row.duplicate == null || it.row.duplicate.reason == DuplicateReason.AMOUNT_DATE }
                .partition { entry -> entry.row.candidates.any { it.group.id == stored.id } }
            val (apart, new) = others.partition { it.row.candidates.isNotEmpty() || it.row.duplicate != null }
            for (entry in fitting) matches[entry] = stored to null
            for (entry in new) matches[entry] = null to entry.row.plannedNearMatch
            if (apart.isNotEmpty()) open += root to apart
        }

        val used = taken.toHashSet()
        /** The transaction of a row, and the one a payment was refused. */
        val found = HashMap<RowId, TransactionGroup>()
        val refused = HashMap<RowId, TransactionGroup>()
        val settled = HashSet<RowId>()
        val disputed = HashSet<String>()
        val claims = open.flatMap { (root, of) ->
            val stored = storedAs[root]?.let(ImportPlan::Stored)
            of.flatMap { entry ->
                // One that may be the stored payment after all comes after the others; a card payment may be known to be another one.
                val last = if (stored != null && !stored.isOtherCardPayment(entry.row.row)) 2 * ImportPlan.NEAR_DAYS else 0
                entry.row.candidates.map { Claim(root, of, it.group, it.distance + last) }
            }
        }
        for (claim in claims.sortedBy { it.distance }) {
            if (claim.root in settled || claim.group.id in used) continue
            val stored = ImportPlan.Stored(claim.group)
            val sharing = claim.of.filterNot { stored.isOtherCardPayment(it.row.row) }
            // Once the closest payment was refused it, a more distant one must not get it unasked either.
            if (claim.group.id in disputed || sharing.any { stored.hasOtherIdThan(it.row.row) }) {
                disputed += claim.group.id
                refused.putIfAbsent(claim.root, claim.group)
                continue
            }
            used += claim.group.id
            settled += claim.root
            sharing.forEach { found[it.id] = claim.group }
        }

        for ((root, of) in open) {
            for (entry in of) {
                val group = found[entry.id]
                val near = entry.row.plannedNearMatch ?: refused[root].takeIf { root !in settled } ?: storedAs[root]
                matches[entry] = group to near.takeIf { group == null }
            }
        }
        // A row whose match stays keeps the tick of the user.
        return matches.filter { (entry, match) -> match.first?.id != entry.row.duplicate?.group?.id || match.second?.id != entry.row.nearMatch?.id }
            .map { (entry, match) ->
                val (group, near) = match
                entry.id to entry.row.copy(duplicate = group?.let { Duplicate(it, DuplicateReason.AMOUNT_DATE) }, nearMatch = near).preselected()
            }.toMap()
    }

    /**
     * The rows as the review shows them: a repeat is not imported again; a card payment repeating a statement row that
     * is not imported yet may be chosen instead of it, and a repeat that is only a guess can be ticked.
     */
    fun shown(files: List<PlannedFile>, takenOver: Set<RowId> = emptySet()): Map<String, List<ImportRow>> {
        val matches = match(entriesOf(files).filter { it.row.counts }, takenOver)
        val yielding = files.flatMap { file ->
            file.rows.orEmpty().filter { it.row.cardStamp == null && it.duplicate == null }.map { RowId(file.key, it.key) }
        }.toSet()
        return files.mapNotNull { file -> file.rows?.let { file to it } }.associate { (file, rows) ->
            file.key to rows.map { row ->
                val id = RowId(file.key, row.key)
                val origin = matches.repeats[id] ?: return@map row
                val maybe = id in matches.maybe
                row.copy(
                    batchDuplicate = true,
                    maybeRepeat = maybe,
                    canTakeOver = row.duplicate == null && (maybe || (row.row.cardStamp != null && origin in yielding)),
                    selected = false,
                )
            }
        }
    }

    /** Whether a row is in Firefly III: found there, imported now, or the repeat of a row that is. */
    private fun isCovered(id: RowId, rows: Map<RowId, ImportRow>, repeats: Map<RowId, RowId>): Boolean {
        var current = id
        repeat(MAX_CHAIN) {
            if ((rows[current] ?: return false).duplicate != null) return true
            current = repeats[current] ?: return false
        }
        return false
    }

    /** The messages that may be marked as processed: every file read, planned for an account, and every row covered. */
    fun processed(messageKeys: List<String>, files: List<PlannedFile>, repeats: Map<RowId, RowId>): List<String> {
        val rows = files.flatMap { f -> f.rows.orEmpty().map { RowId(f.key, it.key) to it } }.toMap()
        return messageKeys.filter { key ->
            val mine = files.filter { it.messageKey == key }
            mine.isNotEmpty() && mine.all { file ->
                !file.failed && file.accountId != null &&
                    file.rows?.all { isCovered(RowId(file.key, it.key), rows, repeats) } == true
            }
        }
    }

    private const val MAX_CHAIN = 10

    /** Days the value date of a card payment may be away from the purchase: some banks give another day, or that of the shop. */
    private const val VALUE_DATE_TOLERANCE = 2L
}
