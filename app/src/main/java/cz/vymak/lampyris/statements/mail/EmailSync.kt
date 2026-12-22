package cz.vymak.lampyris.statements.mail

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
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
)

/** A row of a file within the sync. */
data class RowId(val file: String, val row: String)

internal object EmailBatch {

    /** One side of a transfer between own accounts, with its amount in every currency the statement gives. */
    private class Transfer(val id: RowId, val account: String, val from: String, val to: String, row: StatementRow) {
        val date: LocalDate = row.date
        private val amounts = listOfNotNull(
            row.currency to row.amount.abs(),
            row.foreignCurrency?.let { currency -> row.foreignAmount?.let { currency to it.abs() } },
        )

        fun isOtherSideOf(side: Transfer): Boolean =
            account != side.account && from == side.from && to == side.to &&
                amounts.any { (currency, amount) -> side.amounts.any { it.first == currency && it.second.sameAs(amount) } } &&
                ImportPlan.daysBetween(date, side.date) <= ImportPlan.DAY_TOLERANCE
    }

    /** The rows seen so far by what they have in common and, within their file, by how many equal ones came before. */
    private class Occurrences {
        private val first = HashMap<Pair<List<Any?>, Int>, RowId>()
        private val counts = HashMap<Pair<List<Any?>, String>, Int>()

        /** The row of an earlier file that [id] repeats, or null when it is new. */
        fun add(id: RowId, signature: List<Any?>): RowId? {
            val number = counts.merge(signature to id.file, 1, Int::plus) ?: 1
            return first.putIfAbsent(signature to number, id)
        }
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
            return account == other.account && file.key != other.file.key &&
                file.format != null && other.file.format != null && file.format != other.file.format &&
                row.row.currency == other.row.row.currency && row.row.amount.sameAs(other.row.row.amount) &&
                // Otherwise the other statement cannot contain it: two payments.
                row.row.date in theirs && other.row.row.date in mine &&
                daysTo(other.row.row.date) <= ImportPlan.DAY_TOLERANCE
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
     * other format's closest one, unless the user ticks it ([takenOver]) as a payment of its own.
     *
     * A card payment from an e-mail repeats the same authorisation in another e-mail, or a statement row of that
     * amount within the tolerance (each row stands for one payment), wherever the statement is; also one booked with
     * another amount when both name the same amount abroad. For the card rows in [takenOver] it is the other way round:
     * the statement row (unless already imported) repeats them.
     */
    fun repeats(files: List<PlannedFile>, takenOver: Set<RowId> = emptySet()): Map<RowId, RowId> =
        match(entriesOf(files).filter { it.row.counts }, takenOver).repeats

    private fun match(entries: List<Entry>, takenOver: Set<RowId>): Matches {
        val repeats = LinkedHashMap<RowId, RowId>()
        val maybe = HashSet<RowId>()
        val (cards, booked) = entries.partition { it.isCard }
        val seen = Occurrences()
        val transfers = mutableListOf<Transfer>()
        for (entry in booked) {
            val row = entry.row.row
            val amount = row.amount.stripTrailingZeros()
            val bankId = row.externalId.orNullIfBlank()
            val first = seen.add(
                entry.id,
                listOf(entry.account, amount, bankId ?: row.description, row.date.takeIf { bankId == null || row.isWeakId }),
            )
            if (first != null) {
                repeats[entry.id] = first
                continue
            }
            val other = entry.row.transferAccount?.id
            if (entry.row.type == TransactionType.TRANSFER && other != null) {
                val out = row.amount.signum() < 0
                val side = Transfer(entry.id, entry.account, if (out) entry.account else other, if (out) other else entry.account, row)
                // The other side is in the other account's statement; two equal rows of one account are two transfers.
                val match = transfers.firstOrNull { it.isOtherSideOf(side) }
                if (match != null) {
                    repeats[entry.id] = match.id
                    transfers -= match
                    continue
                }
                transfers += side
            }
        }

        // Another format of the same statement, file by file; each row stands for one row of every other format.
        val used = HashSet<Pair<RowId, StatementFormat?>>()
        val earlier = ArrayList<Entry>()
        for ((file, own) in booked.groupBy { it.file }) {
            val open = own.filter { it.id !in repeats }
            open.filter { it.id !in takenOver }
                .flatMap { later -> earlier.filter { it.maybeSameAs(later) }.map { Triple(later, it, it.daysTo(later.row.row.date)) } }
                .sortedBy { it.third }
                .forEach { (later, first, _) ->
                    if (later.id !in repeats && used.add(first.id to file.format)) {
                        repeats[later.id] = first.id
                        maybe += later.id
                    }
                }
            earlier += open.filter { it.id !in repeats }
        }

        for (card in cards) {
            val row = card.row.row
            seen.add(card.id, listOf(card.account, row.cardStamp, row.amount.stripTrailingZeros(), row.description))?.let { repeats[card.id] = it }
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
        pair(sure = true) { card, statement -> statement.amount.sameAs(card.amount) }
        // The bank books a payment abroad at another rate than the one it announced.
        pair(sure = false) { card, statement ->
            val abroad = card.foreignAmount
            abroad != null && statement.foreignAmount?.sameAs(abroad) == true && statement.foreignCurrency == card.foreignCurrency &&
                statement.amount.signum() == card.amount.signum()
        }
        return Matches(repeats, maybe)
    }

    /**
     * [files] with every stored transaction standing for one payment of the whole sync. Each file is planned on its
     * own, so four card payments of 65 Kč in four e-mails all find the one of 65 Kč in Firefly III, and three real
     * payments would be left out. The closest payment keeps it, the others look for another one or are new. Rows that
     * are the same payment (a card payment and its statement row, two formats of a statement) share it.
     */
    fun settle(files: List<PlannedFile>): List<PlannedFile> {
        val entries = entriesOf(files)
        val repeats = match(entries, emptySet()).repeats
        fun rootOf(id: RowId): RowId = generateSequence(id) { repeats[it] }.last()
        val changed = HashMap<RowId, ImportRow>()
        for (ofAccount in entries.groupBy { it.account }.values) {
            val payments = ofAccount.groupBy { rootOf(it.id) }.values
            val claims = payments.map { payment -> payment.mapNotNull { it.row.duplicate?.group?.id }.toSet() }
            if (claims.flatten().groupingBy { it }.eachCount().values.none { it > 1 }) continue
            val (fixed, open) = payments.partition { p -> p.any { it.row.duplicate != null && it.row.duplicate.reason != DuplicateReason.AMOUNT_DATE } }
            val used = fixed.flatMap { p -> p.mapNotNull { it.row.duplicate?.group?.id } }.toHashSet()
            val found = HashMap<RowId, TransactionGroup>()
            open.flatMap { payment -> payment.flatMap { e -> e.row.candidates.map { rootOf(e.id) to it } } }
                .sortedBy { it.second.distance }
                .forEach { (payment, candidate) ->
                    if (payment !in found && used.add(candidate.group.id)) found[payment] = candidate.group
                }
            for (entry in open.flatten()) {
                val group = found[rootOf(entry.id)]
                if (group?.id == entry.row.duplicate?.group?.id) continue
                changed[entry.id] = entry.row.copy(
                    duplicate = group?.let { Duplicate(it, DuplicateReason.AMOUNT_DATE) },
                    nearMatch = entry.row.nearMatch.takeIf { group == null },
                    selected = group == null && entry.row.nearMatch == null,
                )
            }
        }
        if (changed.isEmpty()) return files
        return files.map { file -> file.copy(rows = file.rows?.map { changed[RowId(file.key, it.key)] ?: it }) }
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
}
