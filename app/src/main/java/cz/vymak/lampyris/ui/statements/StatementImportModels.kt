package cz.vymak.lampyris.ui.statements

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.imap.ImapError
import cz.vymak.lampyris.data.imap.ScanResult
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.statements.AccountNumbers
import cz.vymak.lampyris.statements.DuplicateReason
import cz.vymak.lampyris.statements.ImportRow
import cz.vymak.lampyris.statements.ParsedStatement
import cz.vymak.lampyris.statements.StatementFormat
import cz.vymak.lampyris.statements.mail.EmailBatch
import cz.vymak.lampyris.statements.mail.MailMessage
import cz.vymak.lampyris.statements.mail.PlannedFile
import cz.vymak.lampyris.statements.mail.RowId
import cz.vymak.lampyris.ui.common.Period
import java.math.BigDecimal

enum class RowFilter { ALL, FRESH, DUPLICATES }

/** A statement in the review: picked from the phone, or (with [messageKey]) found in an e-mail. */
@Immutable
data class ReviewFile(
    val key: String,
    val name: String,
    val messageKey: String? = null,
    /** The ZIP it came from. */
    val archive: String? = null,
    val encoding: String? = null,
    val statement: ParsedStatement? = null,
    /** Why it could not be read (a UI text). */
    val problem: String? = null,
    /** The target account; null = not chosen. */
    val accountId: String? = null,
    /** The account was found by the number in the statement. */
    val matched: Boolean = false,
    /** The account [rows] are planned for. */
    val plannedFor: String? = null,
    val rows: List<ImportRow>? = null,
    val budgets: List<Suggestion> = emptyList(),
    /** The user's loans, debts and mortgages, the closed ones too. */
    val liabilities: List<Account> = emptyList(),
    /** Transactions known before this import or written by it: tells a write whose answer got lost from the others. */
    val knownGroups: Set<String> = emptySet(),
    val contextError: Throwable? = null,
    /** Errors of the last write by row key. */
    val rowErrors: Map<String, Throwable> = emptyMap(),
    val filter: RowFilter = RowFilter.ALL,
    /** Rows whose write got no answer and that were not found since: looked up again before another try. */
    val uncertain: Set<String> = emptySet(),
    /** [rows] as the review shows them: repeats of another statement of the sync are marked. */
    val shown: List<ImportRow> = emptyList(),
) {
    val isPlanned: Boolean get() = rows != null && plannedFor == accountId
    val needsPlan: Boolean get() = statement != null && accountId != null && plannedFor != accountId
    val selectedRows: List<ImportRow> get() = shown.filter { it.willImport }
    val visibleRows: List<ImportRow>
        get() = when (filter) {
            RowFilter.ALL -> shown
            RowFilter.FRESH -> shown.filter { it.isFresh }
            RowFilter.DUPLICATES -> shown.filterNot { it.isFresh }
        }

    /** An import has written (or tried to write) some of the rows. */
    private val wasImported: Boolean
        get() = rowErrors.isNotEmpty() || uncertain.isNotEmpty() ||
            rows.orEmpty().any { it.duplicate?.reason == DuplicateReason.IMPORTED }

    /** Whether leaving the review would lose something the user did in this file; [imported]: everything was imported. */
    fun hasWork(imported: Boolean): Boolean = isPlanned && shown.any { it.hasWork(imported || wasImported) }

    fun planned() = PlannedFile(
        key = key,
        messageKey = messageKey.orEmpty(),
        accountId = accountId,
        rows = rows.takeIf { isPlanned },
        // Statements of other accounts in the file were left out: the e-mail is not finished.
        failed = problem != null || contextError != null || (statement?.skippedStatements ?: 0) > 0,
        format = statement?.format,
        period = statement?.let { it.start..it.end },
        covers = statement?.covers,
        accountNumber = statement?.let { it.accountNumber ?: AccountNumbers.normalize(it.iban) },
    )

    /** Another target account: everything planned for the old one is dropped. */
    fun withAccount(id: String?, matched: Boolean) = copy(
        accountId = id,
        matched = matched,
        plannedFor = null,
        rows = null,
        contextError = null,
        rowErrors = emptyMap(),
        uncertain = emptySet(),
    )

    fun withRow(rowKey: String, change: (ImportRow) -> ImportRow) =
        copy(rows = rows?.map { if (it.key == rowKey) change(it) else it })
}

sealed interface MailPhase {
    data class Scanning(val readingWithAi: Boolean = false) : MailPhase
    data class Failed(val error: ImapError) : MailPhase
    data class Ready(val scan: ScanResult) : MailPhase
}

/** What marking the e-mails as processed gave. */
data class AckOutcome(
    val done: Int = 0,
    /** The server keeps no keywords: this phone remembers the e-mails. */
    val local: Boolean = false,
    /** E-mails left for the next sync. */
    val kept: Int = 0,
    val error: ImapError? = null,
)

@Immutable
data class MailSync(
    val phase: MailPhase = MailPhase.Scanning(),
    val messages: List<MailMessage> = emptyList(),
    /** Tracking ids of the messages marked as processed in this sync. */
    val acknowledged: Set<String> = emptySet(),
    val acknowledging: Boolean = false,
    val outcome: AckOutcome? = null,
) {
    val open: List<MailMessage> get() = messages.filter { it.trackingId !in acknowledged }
}

data class ImportProgress(val done: Int, val total: Int)

/** The last import; [file] = the only file it was started for, null = everything selected. */
data class ImportSummary(val file: String?, val ok: Int, val failed: Int)

/** [balance]: in Firefly III, without the account's virtual balance (no statement has it). */
data class BalanceCheck(val balance: BigDecimal, val closing: BigDecimal, val account: Account, val period: Period)

sealed interface AiFillResult {
    data class Done(val categories: Int, val budgets: Int) : AiFillResult
    data class Failed(val error: Throwable) : AiFillResult
}

@Immutable
data class StatementImportUiState(
    /** Active asset accounts; null while loading. */
    val accounts: List<Account>? = null,
    /** Every asset account: a transfer in an older statement may have gone to one that is closed now. */
    val ownAccounts: List<Account> = emptyList(),
    val accountsError: Throwable? = null,
    val reading: Boolean = false,
    /** Why the picked file could not be read (a UI text). */
    val readError: String? = null,
    val files: List<ReviewFile> = emptyList(),
    /** Null while a file from the phone is imported. */
    val mail: MailSync? = null,
    /** Card payments the user chose over the same row of a statement. */
    val takenOver: Set<RowId> = emptySet(),
    val repeats: Map<RowId, RowId> = emptyMap(),
    val progress: ImportProgress? = null,
    val summary: ImportSummary? = null,
    val balance: BalanceCheck? = null,
    /** The rows are being compared with what was written over the review; nothing is imported until that has ended well. */
    val comparing: Boolean = false,
    val compareError: Throwable? = null,
    val aiReady: Boolean = false,
    val aiConsent: Boolean = false,
    val aiBusy: Boolean = false,
    val aiResult: AiFillResult? = null,
) {
    val isBusy: Boolean get() = progress != null || aiBusy || mail?.acknowledging == true
    val isPlanning: Boolean get() = files.any { it.needsPlan && it.contextError == null }
    val canImport: Boolean get() = !isBusy && !isPlanning && !comparing && compareError == null
    val rowsForAi: Int get() = files.sumOf { file -> file.shown.count { it.needsCategory } }

    fun account(id: String?): Account? = id?.let { accounts?.firstOrNull { account -> account.id == it } }

    /** Whether another account for [file] would lose something the user did in it. */
    fun hasWork(file: ReviewFile): Boolean =
        mail?.acknowledged.orEmpty().none { it == file.messageKey } && file.hasWork(imported = summary != null && summary.file == null)

    /** Whether leaving the review would lose something the user did. */
    val hasWork: Boolean
        // A payment chosen over the row of a statement may have been ticked before that row came.
        get() = files.any(::hasWork) || (takenOver.isNotEmpty() && summary == null)

    /** The rows an import writes: of one file, or (null) of all. */
    fun selected(file: String? = null): List<Pair<ReviewFile, ImportRow>> =
        files.filter { (file == null || it.key == file) && it.isPlanned }.flatMap { f -> f.selectedRows.map { f to it } }

    /** The e-mails whose every row is in Firefly III. */
    val processedMessages: List<String>
        get() = EmailBatch.processed(mail?.open.orEmpty().map { it.trackingId }, files.map { it.planned() }, repeats)

    /** Income and expenses of [selected], each positive, per currency. */
    fun totals(file: String?): Pair<List<Money>, List<Money>> {
        val amounts = selected(file).mapNotNull { (f, row) ->
            val amount = row.bookedAmount ?: return@mapNotNull null
            account(f.accountId)?.let { Money(amount, it.currency) }
        }
        fun sum(items: List<Money>) = items.groupBy { it.currency.code }.values
            .map { group -> Money(group.sumOf { it.amount.abs() }, group.first().currency) }
        return sum(amounts.filter { it.amount.signum() > 0 }) to sum(amounts.filter { it.amount.signum() < 0 })
    }

    fun accountNames(file: String?): String =
        selected(file).mapNotNull { (f, _) -> account(f.accountId)?.name }.distinct().joinToString(", ")

    /** The state with what follows from its files: the repeats and the rows as shown. */
    fun derived(): StatementImportUiState {
        val planned = files.map { it.planned() }
        val repeats = if (mail == null) emptyMap() else EmailBatch.repeats(planned, takenOver)
        val shown = EmailBatch.shown(planned, takenOver)
        return copy(repeats = repeats, files = files.map { it.copy(shown = shown[it.key].orEmpty()) })
    }
}

@StringRes
internal fun formatLabel(format: StatementFormat): Int = when (format) {
    StatementFormat.KB_CSV -> R.string.import_format_kb
    StatementFormat.CSOB_CSV -> R.string.import_format_csob
    StatementFormat.CAMT053 -> R.string.import_format_camt
    StatementFormat.GPC -> R.string.import_format_gpc
    StatementFormat.CSOB_CARD_MAIL -> R.string.import_format_csob_card
    StatementFormat.AI_CARD_MAIL -> R.string.import_format_ai_card
}

@StringRes
internal fun imapErrorText(error: ImapError): Int = when (error) {
    ImapError.AUTH_FAILED -> R.string.imap_error_auth_failed
    ImapError.TLS -> R.string.imap_error_tls
    ImapError.TIMEOUT -> R.string.imap_error_timeout
    ImapError.FOLDER_MISSING -> R.string.imap_error_folder_missing
    ImapError.CONNECT_FAILED -> R.string.imap_error_connect_failed
    ImapError.NO_PASSWORD -> R.string.imap_error_no_password
    ImapError.SERVER -> R.string.imap_error_imap_error
    ImapError.STORAGE -> R.string.imap_error_storage
}
