package cz.vymak.lampyris.data.imap

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Base64
import java.util.Locale
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * A blocking IMAP4rev1 connection (RFC 3501) with the few commands the statement sync needs. It is always encrypted,
 * and the server's certificate and host name are verified. Used by [ImapClient] on an IO thread, one command at a time.
 */
internal class ImapConnection private constructor(private val account: ImapAccount, private var socket: Socket) : Closeable {

    class Folder(val name: String, val delimiter: String?, val selectable: Boolean)

    class Mailbox(val exists: Int, val uidValidity: String, val keywords: Boolean)

    class Envelope(
        val uid: Long,
        val from: String?,
        val subject: String,
        val messageId: String?,
        val date: OffsetDateTime?,
        val received: OffsetDateTime?,
        /** Carries [KEYWORD]. */
        val marked: Boolean,
    )

    /** The answer to a command: its untagged responses (without "* "). */
    private class Answer(val ok: Boolean, val text: String, val lines: List<ImapLine>)

    private var input: InputStream = BufferedInputStream(socket.getInputStream())
    private var output: OutputStream = socket.getOutputStream()
    private var tag = 0
    private var capabilities: Set<String> = emptySet()

    @Volatile
    private var closed = false

    override fun close() {
        closed = true
        runCatching { socket.close() }
    }

    // ---- Commands ----

    private fun send(text: String) {
        output.write((text + "\r\n").toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun readLine() = ImapLine.read(input, MAX_LITERAL)

    /**
     * Sends a command and reads to its tagged answer. [continuation] are the lines sent when the server asks for more
     * ("+ ..."), one for each request.
     */
    private fun run(command: String, continuation: List<String> = emptyList()): Answer {
        val id = "L${++tag}"
        send("$id $command")
        val waiting = ArrayDeque(continuation)
        val lines = mutableListOf<ImapLine>()
        while (true) {
            val line = readLine()
            when {
                line.text.startsWith("+") -> send(waiting.removeFirstOrNull() ?: "*")
                line.text.startsWith("$id ") -> {
                    val text = line.text.substring(id.length + 1)
                    return Answer(text.startsWith("OK", ignoreCase = true), text, lines)
                }
                line.text.startsWith("* BYE", ignoreCase = true) -> throw IOException("the server closed the connection")
                else -> lines += line
            }
        }
    }

    private fun require(answer: Answer): Answer =
        if (answer.ok) answer else throw ImapException(ImapError.SERVER)

    private fun has(capability: String) = capability in capabilities

    private fun readCapabilities() {
        capabilities = require(run("CAPABILITY")).lines
            .filter { it.text.startsWith("* CAPABILITY ", ignoreCase = true) }
            .flatMap { it.text.uppercase(Locale.ROOT).split(' ').drop(2) }
            .toSet()
    }

    /** Greeting, STARTTLS when asked for, and the sign-in. */
    fun signIn() {
        val greeting = readLine().text
        if (greeting.startsWith("* BYE", ignoreCase = true)) throw IOException("refused")
        if (!greeting.startsWith("* OK", ignoreCase = true)) throw ImapProtocolException("greeting")
        readCapabilities()
        if (account.startTls) {
            startTls()
            // What was said before the encryption may be forged.
            readCapabilities()
        }
        val answer = if (has("AUTH=PLAIN")) {
            val credentials = "\u0000${account.user}\u0000${account.password}".toByteArray(Charsets.UTF_8)
            val encoded = Base64.getEncoder().encodeToString(credentials)
            if (has("SASL-IR")) run("AUTHENTICATE PLAIN $encoded") else run("AUTHENTICATE PLAIN", listOf(encoded))
        } else {
            login()
        }
        if (!answer.ok) {
            val temporary = answer.text.contains("[UNAVAILABLE]", ignoreCase = true)
            throw ImapException(if (temporary) ImapError.SERVER else ImapError.AUTH_FAILED)
        }
        readCapabilities()
    }

    private fun login(): Answer {
        val plain = (account.user + account.password).all { it in ' '..'~' }
        if (plain) return run("LOGIN ${quoted(account.user)} ${quoted(account.password)}")
        // Other characters may only travel as literals.
        val userSize = account.user.toByteArray(Charsets.UTF_8).size
        val passwordSize = account.password.toByteArray(Charsets.UTF_8).size
        return run("LOGIN {$userSize}", listOf("${account.user} {$passwordSize}", account.password))
    }

    private fun startTls() {
        if (!has("STARTTLS") || !run("STARTTLS").ok) throw ImapException(ImapError.TLS)
        // Data sent before the handshake would be taken for an encrypted answer.
        if (input.available() > 0) throw ImapException(ImapError.TLS)
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        socket = factory.createSocket(socket, account.host, account.port, true).also { secure(it as SSLSocket) }
        if (closed) socket.close()
        input = BufferedInputStream(socket.getInputStream())
        output = socket.getOutputStream()
    }

    fun logout() {
        // The work is done: a failed goodbye does not matter.
        runCatching { run("LOGOUT") }
    }

    // ---- Folders ----

    fun folders(): List<Folder> = require(run("LIST \"\" \"*\"")).lines
        .filter { it.text.startsWith("* LIST ", ignoreCase = true) }
        .mapNotNull { line ->
            val (flags, delimiter, name) = line.values(LIST_START).takeIf { it.size >= 3 } ?: return@mapNotNull null
            val flagNames = flags.items().mapNotNull { it.text()?.lowercase(Locale.ROOT) }
            Folder(
                name = FolderNames.decode(name.text() ?: return@mapNotNull null),
                delimiter = delimiter.text(),
                selectable = "\\noselect" !in flagNames && "\\nonexistent" !in flagNames,
            )
        }

    /** The folder named [wanted] ("A/B" whatever the server's separator), created when it does not exist. */
    fun ensureFolder(wanted: String): String {
        val folders = folders()
        folders.firstOrNull { it.name == wanted }?.let { return it.name }
        val delimiter = folders.firstNotNullOfOrNull { it.delimiter } ?: "/"
        val name = wanted.split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(delimiter)
        if (folders.none { it.name == name }) require(run("CREATE ${folderName(name)}"))
        return name
    }

    fun select(folder: String): Mailbox {
        val answer = run("SELECT ${folderName(folder)}")
        if (!answer.ok) throw ImapException(ImapError.FOLDER_MISSING)
        val lines = answer.lines.map { it.text }
        val permanent = lines.firstNotNullOfOrNull { PERMANENT_FLAGS.find(it) }?.groupValues?.get(1).orEmpty()
        return Mailbox(
            exists = lines.firstNotNullOfOrNull { EXISTS.find(it) }?.groupValues?.get(1)?.toIntOrNull() ?: 0,
            uidValidity = lines.firstNotNullOfOrNull { UID_VALIDITY.find(it) }?.groupValues?.get(1).orEmpty(),
            keywords = "\\*" in permanent,
        )
    }

    private fun folderName(name: String) = quoted(FolderNames.encode(name))

    private fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    // ---- Messages ----

    /** The data items of every FETCH response, by their upper-case names. */
    private fun fetch(command: String): List<Map<String, ImapValue>> = require(run(command)).lines
        .mapNotNull { line -> FETCH.find(line.text)?.let { line.values(it.range.last + 1).firstOrNull() } }
        .map { response ->
            response.items().chunked(2).filter { it.size == 2 }
                .associate { (name, value) -> name.text().orEmpty().uppercase(Locale.ROOT) to value }
        }

    /**
     * The newest messages received since [since] (at most [limit], oldest first) and whether more were cut off. The
     * keyword is read from the flags, never searched for: a server may refuse such a search or answer it with nothing,
     * which looks like an empty mailbox. When the date search finds nothing in a folder that has messages, the newest
     * ones are read and their dates compared here.
     */
    fun recent(mailbox: Mailbox, since: LocalDate, limit: Int): Pair<List<Envelope>, Boolean> {
        if (mailbox.exists == 0) return emptyList<Envelope>() to false
        val found = run("UID SEARCH SINCE ${imapSearchDate(since)}").takeIf { it.ok }?.lines.orEmpty()
            .filter { it.text.startsWith("* SEARCH", ignoreCase = true) }
            .flatMap { line -> line.text.split(' ').mapNotNull { it.toLongOrNull() } }
            .distinct().sorted()
        if (found.isNotEmpty()) {
            val envelopes = found.takeLast(limit).chunked(UIDS_PER_COMMAND).flatMap { envelopes("UID FETCH ${uidSet(it)}") }
            return envelopes.sortedBy { it.uid } to (found.size > limit)
        }
        val first = maxOf(1, mailbox.exists - limit + 1)
        val newest = envelopes("FETCH $first:*")
        fun Envelope.isRecent() = (received ?: date)?.toLocal()?.toLocalDate()?.let { it >= since }
        val cut = first > 1 && newest.firstOrNull()?.isRecent() == true
        // An unknown date is kept: better one e-mail too many than a lost statement.
        return newest.filter { it.isRecent() != false }.sortedBy { it.uid } to cut
    }

    private fun envelopes(command: String): List<Envelope> =
        fetch("$command (UID FLAGS INTERNALDATE ENVELOPE)").mapNotNull { item ->
            // (date subject from sender reply-to to cc bcc in-reply-to message-id)
            val envelope = item["ENVELOPE"].items().takeIf { it.size >= 10 } ?: return@mapNotNull null
            // (name route mailbox host)
            val from = envelope[2].items().firstOrNull().items()
            val mailboxName = from.getOrNull(2).text()
            val host = from.getOrNull(3).text()
            Envelope(
                uid = item["UID"].text()?.toLongOrNull() ?: return@mapNotNull null,
                from = if (mailboxName != null && host != null) "$mailboxName@$host" else null,
                subject = MimeText.header(envelope[1].text().orEmpty()).replace(Regex("\\s+"), " ").trim(),
                messageId = envelope[9].text()?.trim()?.takeIf { it.isNotEmpty() },
                date = mailDate(envelope[0].text()),
                received = imapInternalDate(item["INTERNALDATE"].text()),
                marked = hasKeyword(item),
            )
        }

    private fun hasKeyword(item: Map<String, ImapValue>) =
        item["FLAGS"].items().any { it.text().equals(KEYWORD, ignoreCase = true) }

    fun parts(uid: Long): List<MailPart> =
        BodyStructure.parts(fetch("UID FETCH $uid (UID BODYSTRUCTURE)").firstNotNullOfOrNull { it["BODYSTRUCTURE"] })

    /** Base64 takes a third more, and a line break after every 76 characters. */
    private fun encodedMax(part: MailPart, max: Int) =
        if (part.encoding == "base64") max / 3 * 4 + max / 50 else max + max / 10

    fun isTooLarge(part: MailPart, max: Int): Boolean = part.size > encodedMax(part, max)

    /** The decoded content of [part], or null when it is larger than [max] bytes, missing or damaged. */
    fun download(uid: Long, part: MailPart, max: Int): ByteArray? {
        if (isTooLarge(part, max)) return null
        val encodedMax = encodedMax(part, max)
        val name = "BODY[${part.number}]"
        val item = fetch("UID FETCH $uid (UID BODY.PEEK[${part.number}]<0.${encodedMax + 1}>)")
            .firstNotNullOfOrNull { values -> values.entries.firstOrNull { it.key.startsWith(name) }?.value }
        val raw = (item as? ImapValue.Text)?.bytes ?: return null
        if (raw.size > encodedMax) return null
        return try {
            MimeText.decode(raw, part.encoding).takeIf { it.size <= max }
        } catch (_: ImapProtocolException) {
            null
        }
    }

    fun addFlag(uids: List<Long>, flag: String) {
        require(run("UID STORE ${uidSet(uids.sorted())} +FLAGS.SILENT ($flag)"))
    }

    /**
     * Adds [KEYWORD]; whether every message really carries it then. A server may offer custom keywords and still refuse
     * or drop them: the app has to remember the messages instead.
     */
    fun markProcessed(uids: List<Long>): Boolean {
        val set = uidSet(uids.sorted())
        if (!run("UID STORE $set +FLAGS.SILENT ($KEYWORD)").ok) return false
        val marked = fetch("UID FETCH $set (UID FLAGS)").filter(::hasKeyword).mapNotNull { it["UID"].text()?.toLongOrNull() }
        return marked.containsAll(uids)
    }

    fun move(uids: List<Long>, folder: String) {
        val set = uidSet(uids.sorted())
        if (has("MOVE")) {
            require(run("UID MOVE $set ${folderName(folder)}"))
            return
        }
        require(run("UID COPY $set ${folderName(folder)}"))
        addFlag(uids, "\\Deleted")
        // Without UIDPLUS only a plain EXPUNGE is left, which would also remove what the user marked as deleted.
        if (has("UIDPLUS")) run("UID EXPUNGE $set")
    }

    companion object {
        /** Shared with the Lampyris web app, so an e-mail processed in one is skipped by the other. */
        const val KEYWORD = "\$LampyrisImported"
        private const val LIST_START = 7
        private const val CONNECT_TIMEOUT = 15_000
        private const val READ_TIMEOUT = 60_000
        private const val MAX_LITERAL = 8 * 1024 * 1024
        private const val UIDS_PER_COMMAND = 200
        private val FETCH = Regex("^\\* \\d+ FETCH ", RegexOption.IGNORE_CASE)
        private val EXISTS = Regex("^\\* (\\d+) EXISTS", RegexOption.IGNORE_CASE)
        private val UID_VALIDITY = Regex("\\[UIDVALIDITY (\\d+)\\]", RegexOption.IGNORE_CASE)
        private val PERMANENT_FLAGS = Regex("\\[PERMANENTFLAGS \\(([^)]*)\\)\\]", RegexOption.IGNORE_CASE)

        /** Sorted UIDs as a compact sequence set: [1,2,3,7,9,10] → "1:3,7,9:10". */
        fun uidSet(uids: List<Long>): String {
            val ranges = mutableListOf<LongRange>()
            for (uid in uids) {
                val last = ranges.lastOrNull()
                if (last != null && last.last + 1 == uid) ranges[ranges.lastIndex] = last.first..uid else ranges += uid..uid
            }
            return ranges.joinToString(",") { if (it.first == it.last) "${it.first}" else "${it.first}:${it.last}" }
        }

        private fun secure(socket: SSLSocket) {
            socket.soTimeout = READ_TIMEOUT
            // An SSLSocket checks the certificate's chain but the host name only when told to.
            socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            socket.startHandshake()
        }

        fun open(account: ImapAccount): ImapConnection {
            val plain = Socket()
            try {
                plain.connect(InetSocketAddress(account.host, account.port), CONNECT_TIMEOUT)
                plain.soTimeout = READ_TIMEOUT
                if (account.startTls) return ImapConnection(account, plain)
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val encrypted = factory.createSocket(plain, account.host, account.port, true) as SSLSocket
                secure(encrypted)
                return ImapConnection(account, encrypted)
            } catch (e: IOException) {
                runCatching { plain.close() }
                throw e
            }
        }

        /** For tests: an already open connection, taken as encrypted. */
        fun over(account: ImapAccount, socket: Socket) = ImapConnection(account, socket)
    }
}
