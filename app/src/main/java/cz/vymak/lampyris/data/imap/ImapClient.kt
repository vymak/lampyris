package cz.vymak.lampyris.data.imap

import cz.vymak.lampyris.statements.mail.CardPayments
import cz.vymak.lampyris.statements.mail.MailAttachment
import cz.vymak.lampyris.statements.mail.MailBody
import cz.vymak.lampyris.statements.mail.MailMessage
import cz.vymak.lampyris.statements.mail.MailRule
import cz.vymak.lampyris.statements.mail.MailRules
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.net.ssl.SSLException

/** The IMAP server and the sign-in of one connection. */
class ImapAccount(
    val host: String,
    val port: Int,
    /** TLS from the start, or STARTTLS, which must succeed: the password never goes over an open connection. */
    val startTls: Boolean,
    val user: String,
    val password: String,
)

enum class ImapError { AUTH_FAILED, TLS, TIMEOUT, FOLDER_MISSING, CONNECT_FAILED, NO_PASSWORD, SERVER, STORAGE }

/** Never carries the server's text: it may contain the user name. */
class ImapException(val error: ImapError) : Exception(error.name)

/** What a connection test found. */
class MailboxInfo(val folders: List<String>, val keywords: Boolean)

/** Why a scan found nothing: e-mails looked at, matching a rule, of those already processed, other attachments. */
data class ScanStats(
    val searched: Int = 0,
    val matched: Int = 0,
    val processed: Int = 0,
    val otherAttachments: List<String> = emptyList(),
)

class ScanResult(
    val messages: List<MailMessage>,
    /** More matching e-mails wait for the next sync. */
    val more: Boolean = false,
    /** A folder has more e-mails in the period than were looked at. */
    val truncated: Boolean = false,
    /** Whether the server keeps custom keywords. */
    val keywords: Boolean = true,
    val folderErrors: Map<String, ImapError> = emptyMap(),
    val stats: ScanStats = ScanStats(),
)

/** [marked]: the tracking ids of the messages dealt with; without [keywords] the app has to remember them itself. */
class AckResult(val marked: Set<String>, val keywords: Boolean)

/** Reads statement e-mails and marks them as processed. Every function is main-safe and throws [ImapException]. */
interface MailboxClient {
    suspend fun test(account: ImapAccount): MailboxInfo

    /** Messages of the last [sinceDays] days that match [rules] and are neither marked nor in [processed]. */
    suspend fun scan(account: ImapAccount, rules: List<MailRule>, processed: Set<String>, sinceDays: Int): ScanResult

    /** Marks [messages] with the keyword, optionally as read, and optionally moves them to [moveTo]. */
    suspend fun acknowledge(
        account: ImapAccount,
        messages: List<MailMessage>,
        markSeen: Boolean,
        moveTo: String?,
    ): AckResult
}

/** [MailboxClient] straight from the phone to the mail server over [ImapConnection]. Nothing is stored or logged. */
internal class ImapClient(
    private val connect: (ImapAccount) -> ImapConnection = ImapConnection::open,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> LocalDate = LocalDate::now,
) : MailboxClient {

    override suspend fun test(account: ImapAccount): MailboxInfo = session(account, TEST_TIMEOUT) { imap ->
        val folders = imap.folders().filter { it.selectable }.map { it.name }
        MailboxInfo(folders, imap.select(MailRule.INBOX).keywords)
    }

    override suspend fun scan(
        account: ImapAccount,
        rules: List<MailRule>,
        processed: Set<String>,
        sinceDays: Int,
    ): ScanResult = session(account, SCAN_TIMEOUT) { imap ->
        Scan(imap, processed, today().minusDays(sinceDays.toLong())).run(rules)
    }

    override suspend fun acknowledge(
        account: ImapAccount,
        messages: List<MailMessage>,
        markSeen: Boolean,
        moveTo: String?,
    ): AckResult = session(account, ACK_TIMEOUT) { imap ->
        val target = moveTo?.trim()?.takeIf { it.isNotEmpty() }?.let(imap::ensureFolder)
        val marked = mutableSetOf<String>()
        var keywords = true
        for ((folder, mine) in messages.groupBy { it.folder }) {
            val mailbox = try {
                imap.select(folder)
            } catch (e: ImapException) {
                if (e.error != ImapError.FOLDER_MISSING) throw e
                continue
            }
            // Another UIDVALIDITY means the UIDs may name other messages now: touch nothing.
            val valid = mine.filter { it.uidValidity == mailbox.uidValidity }
            if (valid.isEmpty()) continue
            val uids = valid.map { it.uid }
            if (markSeen) imap.addFlag(uids, "\\Seen")
            if (!(mailbox.keywords && imap.markProcessed(uids))) keywords = false
            if (target != null && target != folder) imap.move(uids, target)
            marked += valid.map { it.trackingId }
        }
        AckResult(marked, keywords)
    }

    /** Runs [block] over a signed-in connection; cancelling or the deadline closes the socket and ends a blocked read. */
    private suspend fun <T> session(account: ImapAccount, timeout: Long, block: (ImapConnection) -> T): T {
        if (account.password.isEmpty()) throw ImapException(ImapError.NO_PASSWORD)
        return try {
            withTimeout(timeout) {
                withContext(dispatcher) {
                    val imap = connect(account)
                    try {
                        coroutineScope {
                            val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    awaitCancellation()
                                } finally {
                                    imap.close()
                                }
                            }
                            try {
                                imap.signIn()
                                block(imap).also { imap.logout() }
                            } catch (e: IOException) {
                                // Closed by the cancellation: report that instead.
                                coroutineContext.ensureActive()
                                throw e
                            } finally {
                                closer.cancel()
                            }
                        }
                    } finally {
                        imap.close()
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw ImapException(ImapError.TIMEOUT)
        } catch (e: SocketTimeoutException) {
            throw ImapException(ImapError.TIMEOUT)
        } catch (e: SSLException) {
            throw ImapException(ImapError.TLS)
        } catch (e: IOException) {
            throw ImapException(ImapError.CONNECT_FAILED)
        } catch (e: ImapProtocolException) {
            throw ImapException(ImapError.SERVER)
        }
    }

    private class Scan(private val imap: ImapConnection, private val processed: Set<String>, private val since: LocalDate) {

        private class Picked(val mail: ImapConnection.Envelope, val rules: List<MailRule>, val trackingId: String)

        /** What [rule] reads in an e-mail: the attachments it takes and, for card payments, the text. */
        private class Readable(val rule: MailRule, val files: List<MailPart>, val text: MailPart?)

        private val messages = mutableListOf<MailMessage>()
        private val folderErrors = LinkedHashMap<String, ImapError>()
        private val otherAttachments = LinkedHashSet<String>()
        private var searched = 0
        private var matched = 0
        private var alreadyProcessed = 0
        private var more = false
        private var truncated = false
        private var keywords = true
        private var totalBytes = 0L

        /** The same e-mail can be in several folders (Gmail labels, copies): the first one counts. */
        private val seen = HashSet<String>()

        fun run(rules: List<MailRule>): ScanResult {
            val byFolder = rules.groupBy { if (it.folder.equals(MailRule.INBOX, ignoreCase = true)) MailRule.INBOX else it.folder }
            for ((folder, folderRules) in byFolder) {
                if (more) break
                val mailbox = try {
                    imap.select(folder)
                } catch (e: ImapException) {
                    folderErrors[folder] = e.error
                    continue
                }
                if (!mailbox.keywords) keywords = false
                // The newest first: e-mails that cannot be finished must not keep the new ones waiting for ever.
                for (picked in pick(folder, mailbox, folderRules).asReversed()) {
                    if (messages.size >= MAX_MESSAGES || totalBytes >= MAX_TOTAL_BYTES) {
                        more = true
                        break
                    }
                    read(folder, mailbox, picked)?.let { messages += it }
                }
            }
            return ScanResult(
                // In the review the oldest comes first again.
                messages = messages.asReversed().toList(),
                more = more,
                truncated = truncated,
                keywords = keywords,
                folderErrors = folderErrors,
                stats = ScanStats(searched, matched, alreadyProcessed, otherAttachments.take(MAX_NAMES)),
            )
        }

        private fun pick(folder: String, mailbox: ImapConnection.Mailbox, rules: List<MailRule>): List<Picked> {
            val (envelopes, cut) = imap.recent(mailbox, since, MAX_CANDIDATES)
            truncated = truncated || cut
            searched += envelopes.size
            return envelopes.mapNotNull { mail ->
                val matching = MailRules.matching(rules, mail.from, mail.subject).ifEmpty { return@mapNotNull null }
                matched++
                val trackingId = mail.messageId ?: "$folder:${mailbox.uidValidity}:${mail.uid}"
                if (!seen.add(trackingId)) return@mapNotNull null
                if (mail.marked || trackingId in processed) {
                    alreadyProcessed++
                    null
                } else {
                    Picked(mail, matching, trackingId)
                }
            }
        }

        private fun read(folder: String, mailbox: ImapConnection.Mailbox, picked: Picked): MailMessage? {
            val parts = imap.parts(picked.mail.uid)
            val readable = readableBy(picked.rules, parts)
            if (readable == null) {
                parts.mapNotNullTo(otherAttachments) { it.fileName?.take(MAX_NAME_LENGTH) }
                // Its copy in another folder may belong to a rule that can use it.
                seen -= picked.trackingId
                return null
            }
            val attachments = readable.files.map { part ->
                val data = imap.download(picked.mail.uid, part, MAX_FILE_BYTES)
                totalBytes += data?.size ?: 0
                MailAttachment(part.fileName.orEmpty(), data, tooLarge = imap.isTooLarge(part, MAX_FILE_BYTES))
            }
            val body = readable.text?.let { part ->
                imap.download(picked.mail.uid, part, MAX_BODY_BYTES)
                    ?.let { MailBody(html = part.type == "text/html", text = MimeText.text(it, part.charset)) }
            }
            return MailMessage(
                folder = folder,
                uid = picked.mail.uid,
                uidValidity = mailbox.uidValidity,
                trackingId = picked.trackingId,
                from = picked.mail.from,
                subject = picked.mail.subject,
                date = picked.mail.date,
                ruleId = readable.rule.id,
                attachments = attachments,
                wantsBody = readable.rule.cardPayments != CardPayments.OFF,
                body = body,
            )
        }

        /** The first of [rules] with something to read in an e-mail of these [parts]; null when none finds anything. */
        private fun readableBy(rules: List<MailRule>, parts: List<MailPart>): Readable? {
            // A forwarded message is an attachment, not the text of this one.
            val texts = parts.filter { !it.nested && !it.isAttachment && it.fileName == null }
            val text = texts.firstOrNull { it.type == "text/html" } ?: texts.firstOrNull { it.type == "text/plain" }
            return rules.map { rule ->
                val files = parts.filter { part -> part.fileName?.let { MailRules.wantsAttachment(it, rule.extensions) } == true }
                Readable(rule, files, text.takeIf { rule.cardPayments != CardPayments.OFF })
            }.firstOrNull { it.files.isNotEmpty() || it.text != null }
        }
    }

    companion object {
        private const val TEST_TIMEOUT = 40_000L
        private const val SCAN_TIMEOUT = 180_000L
        private const val ACK_TIMEOUT = 90_000L
        const val MAX_CANDIDATES = 5000
        const val MAX_MESSAGES = 20
        private const val MAX_FILE_BYTES = 5 * 1024 * 1024
        private const val MAX_BODY_BYTES = 1024 * 1024
        private const val MAX_TOTAL_BYTES = 20L * 1024 * 1024
        private const val MAX_NAMES = 5
        private const val MAX_NAME_LENGTH = 120
    }
}

private val SEARCH_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.US)
private val INTERNAL_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d-MMM-yyyy HH:mm:ss Z", Locale.US)

internal fun imapSearchDate(date: LocalDate): String = SEARCH_DATE.format(date)

/** " 5-Dec-2026 10:20:00 +0100" */
internal fun imapInternalDate(raw: String?): OffsetDateTime? =
    raw?.let { runCatching { OffsetDateTime.parse(it.trim(), INTERNAL_DATE) }.getOrNull() }

/** The Date header, e.g. "Tue, 15 Dec 2026 17:13:00 +0100 (CET)". */
internal fun mailDate(raw: String?): OffsetDateTime? {
    val text = raw?.substringBefore('(')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching {
        DateTimeFormatter.RFC_1123_DATE_TIME.parse(text.replace(Regex("\\s+"), " "), OffsetDateTime::from)
    }.getOrNull()
}

internal fun OffsetDateTime.toLocal() = atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
