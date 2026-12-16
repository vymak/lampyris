package cz.vymak.lampyris.statements.mail

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.statements.DuplicateReason
import cz.vymak.lampyris.statements.ImportPlan
import cz.vymak.lampyris.statements.ImportRow
import cz.vymak.lampyris.statements.ParsedStatement
import cz.vymak.lampyris.statements.StatementException
import cz.vymak.lampyris.statements.StatementParser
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
)

/** A row of a file within the sync. */
data class RowId(val file: String, val row: String)

internal object EmailBatch {

    private class Transfer(val id: RowId, val account: String, val from: String, val to: String, val amount: BigDecimal, val date: LocalDate)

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

    /** Rows found in Firefly III before the sync do not count; rows imported in this sync still do. */
    private val ImportRow.counts: Boolean get() = duplicate == null || duplicate.reason == DuplicateReason.IMPORTED

    private fun rowsOf(files: List<PlannedFile>): List<Triple<RowId, String, ImportRow>> = files.flatMap { file ->
        val account = file.accountId ?: return@flatMap emptyList()
        file.rows.orEmpty().filter { it.counts }.map { Triple(RowId(file.key, it.key), account, it) }
    }

    /**
     * Rows that repeat a row of an earlier file: id of the later row → id of the first one. The same account, amount
     * and bank id, or without an id the same day, amount and description; a transfer between two own accounts also
     * matches the other account's side. Equal rows of ONE file are different payments: the second one repeats only
     * the second one of another file.
     *
     * A card payment from an e-mail repeats the same authorisation in another e-mail, or a statement row of that
     * amount within the tolerance (each row stands for one payment), wherever the statement is. For the card rows in
     * [takenOver] it is the other way round: the statement row (unless already imported) repeats them.
     */
    fun repeats(files: List<PlannedFile>, takenOver: Set<RowId> = emptySet()): Map<RowId, RowId> {
        val repeats = LinkedHashMap<RowId, RowId>()
        val (cards, booked) = rowsOf(files).partition { it.third.row.cardStamp != null }
        val seen = Occurrences()
        val transfers = mutableListOf<Transfer>()
        for ((id, account, row) in booked) {
            val bankId = row.row.externalId.orNullIfBlank()
            val amount = row.row.amount.stripTrailingZeros()
            val first = seen.add(
                id,
                if (bankId != null) listOf(account, bankId, amount) else listOf(account, row.row.date, amount, row.row.description),
            )
            if (first != null) {
                repeats[id] = first
                continue
            }
            val other = row.transferAccount?.id
            if (row.type == TransactionType.TRANSFER && other != null) {
                val out = row.row.amount.signum() < 0
                val side = Transfer(
                    id = id,
                    account = account,
                    from = if (out) account else other,
                    to = if (out) other else account,
                    amount = row.row.amount.abs(),
                    date = row.row.date,
                )
                // The other side is in the other account's statement; two equal rows of one account are two transfers.
                val match = transfers.firstOrNull {
                    it.account != account && it.from == side.from && it.to == side.to && it.amount.sameAs(side.amount) &&
                        ImportPlan.daysBetween(it.date, side.date) <= ImportPlan.DAY_TOLERANCE
                }
                if (match != null) {
                    repeats[id] = match.id
                    transfers -= match
                    continue
                }
                transfers += side
            }
        }

        val taken = HashSet<RowId>()
        for ((id, account, row) in cards) {
            val first = seen.add(id, listOf(account, row.row.cardStamp, row.row.amount.stripTrailingZeros(), row.row.description))
            if (first != null) {
                repeats[id] = first
                continue
            }
            val (bookedId, bookedRow) = booked
                .filter { (other, otherAccount, r) ->
                    otherAccount == account && other !in taken && other !in repeats && r.row.amount.sameAs(row.row.amount)
                }
                .map { (other, _, r) -> Triple(other, r, daysApart(r, row.row.date)) }
                .filter { it.third <= ImportPlan.DAY_TOLERANCE }
                .minByOrNull { it.third } ?: continue
            taken += bookedId
            // A card payment imported in this sync keeps its statement row a repeat.
            if (bookedRow.duplicate == null && (id in takenOver || row.duplicate != null)) {
                repeats[bookedId] = id
            } else {
                repeats[id] = bookedId
            }
        }
        return repeats
    }

    private fun daysApart(booked: ImportRow, day: LocalDate): Long =
        listOfNotNull(booked.row.date, booked.row.valueDate).minOf { ImportPlan.daysBetween(it, day) }

    /**
     * The rows as the review shows them: a repeat is not imported again; a card payment repeating a statement row that
     * is not imported yet may be chosen instead of it.
     */
    fun shown(files: List<PlannedFile>, repeats: Map<RowId, RowId>): Map<String, List<ImportRow>> {
        val yielding = files.flatMap { file ->
            file.rows.orEmpty().filter { it.row.cardStamp == null && it.duplicate == null }.map { RowId(file.key, it.key) }
        }.toSet()
        return files.mapNotNull { file -> file.rows?.let { file to it } }.associate { (file, rows) ->
            file.key to rows.map { row ->
                val origin = repeats[RowId(file.key, row.key)] ?: return@map row
                row.copy(
                    batchDuplicate = true,
                    canTakeOver = row.row.cardStamp != null && row.duplicate == null && origin in yielding,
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
