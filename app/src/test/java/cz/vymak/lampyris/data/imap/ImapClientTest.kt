package cz.vymak.lampyris.data.imap

import cz.vymak.lampyris.statements.mail.CardPayments
import cz.vymak.lampyris.statements.mail.MailRule
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalDate
import java.util.Base64
import java.util.Collections
import kotlin.concurrent.thread

/** A scripted IMAP server: [answer] gives the untagged lines and the tagged result of a command. */
private class FakeImapServer(
    private val capabilities: String = "IMAP4rev1 AUTH=PLAIN SASL-IR MOVE UIDPLUS",
    private val answer: (String) -> Pair<List<String>, String>,
) : AutoCloseable {
    private val server = ServerSocket(0)
    val commands: MutableList<String> = Collections.synchronizedList(mutableListOf())

    init {
        thread(isDaemon = true) {
            runCatching {
                while (true) server.accept().use(::serve)
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return line.toString().removeSuffix("\r")
            line.append(b.toChar())
        }
    }

    private fun serve(socket: Socket) {
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        fun send(line: String) = output.write((line + "\r\n").toByteArray())
        send("* OK ready")
        while (true) {
            val line = readLine(input) ?: return
            val tag = line.substringBefore(' ')
            val command = line.substringAfter(' ')
            commands += command
            val (untagged, result) = when {
                command == "CAPABILITY" -> listOf("* CAPABILITY $capabilities") to "OK done"
                command == "LOGOUT" -> listOf("* BYE see you") to "OK bye"
                else -> answer(command)
            }
            untagged.forEach(::send)
            send("$tag $result")
            output.flush()
        }
    }

    fun client() = ImapClient(
        connect = { account -> ImapConnection.over(account, Socket("127.0.0.1", server.localPort)) },
        today = { LocalDate.of(2026, 12, 16) },
    )

    override fun close() = server.close()
}

class ImapClientTest {

    private val account = ImapAccount("mail.test", 993, startTls = false, user = "jan@mail.test", password = "tajné heslo")
    private val rules = listOf(MailRule("csob", from = "*@csob.cz", extensions = listOf("csv")))
    private var server: FakeImapServer? = null

    @AfterEach
    fun tearDown() {
        server?.close()
    }

    private fun serve(capabilities: String? = null, answer: (String) -> Pair<List<String>, String>): FakeImapServer {
        val created = if (capabilities == null) FakeImapServer(answer = answer) else FakeImapServer(capabilities, answer)
        server = created
        return created
    }

    private fun literal(text: String) = "{${text.toByteArray().size}}\r\n$text"

    private val selected = listOf(
        "* 3 EXISTS", "* OK [UIDVALIDITY 77] ok", "* OK [PERMANENTFLAGS (\\Seen \\Deleted \\*)] ok",
    )

    private fun envelope(uid: Int, from: String, subject: String, flags: String = "") =
        "* $uid FETCH (UID $uid FLAGS ($flags) INTERNALDATE \"15-Dec-2026 10:20:00 +0100\" ENVELOPE (" +
            "\"Tue, 15 Dec 2026 10:19:00 +0100\" ${literal(subject)} ((NIL NIL \"${from.substringBefore('@')}\" " +
            "\"${from.substringAfter('@')}\")) NIL NIL NIL NIL NIL NIL \"<m$uid@csob.cz>\"))"

    private val csv = "číslo účtu;částka\n1;2\n"

    private fun mailbox(command: String): Pair<List<String>, String> = when {
        command.startsWith("AUTHENTICATE") -> emptyList<String>() to "OK in"
        command.startsWith("SELECT \"INBOX\"") -> selected to "OK [READ-WRITE] done"
        command.startsWith("SELECT") -> emptyList<String>() to "NO no such folder"
        command.startsWith("UID SEARCH") -> listOf("* SEARCH 1 2 3") to "OK done"
        command.startsWith("UID FETCH 1:3 (UID FLAGS INTERNALDATE") -> listOf(
            envelope(1, "vypisy@csob.cz", "=?utf-8?B?VsO9cGlzIMOhxI0=?= =?utf-8?Q?_12?="),
            envelope(2, "vypisy@csob.cz", "Starý výpis", flags = "\\Seen \$LampyrisImported"),
            envelope(3, "news@shop.test", "Sleva"),
        ) to "OK done"
        command == "UID FETCH 1 (UID BODYSTRUCTURE)" -> listOf(
            "* 1 FETCH (UID 1 BODYSTRUCTURE ((\"text\" \"html\" (\"charset\" \"iso-8859-2\") NIL NIL \"quoted-printable\" 20 1 NIL NIL NIL NIL)" +
                "(\"application\" \"octet-stream\" (\"name\" \"x\") NIL NIL \"base64\" 60 NIL (\"attachment\" (\"filename*0*\" " +
                "\"utf-8''v%C3%BDpis\" \"filename*1\" \".csv\")) NIL NIL) \"mixed\" (\"boundary\" \"b\") NIL NIL NIL))",
        ) to "OK done"
        command.startsWith("UID FETCH 1 (UID BODY.PEEK[2]") -> {
            val encoded = Base64.getMimeEncoder().encodeToString(csv.toByteArray())
            listOf("* 1 FETCH (UID 1 BODY[2]<0> ${literal(encoded)})") to "OK done"
        }
        command.startsWith("UID FETCH 1 (UID BODY.PEEK[1]") ->
            listOf("* 1 FETCH (BODY[1]<0> ${literal("<b>P=F8=EDjem</b>=\r\n!")} UID 1)") to "OK done"
        else -> emptyList<String>() to "BAD $command"
    }

    @Test
    fun `a scan reads the attachments of matching unmarked messages`() = runBlocking {
        val server = serve(answer = ::mailbox)
        val card = rules.single().copy(cardPayments = CardPayments.CSOB)
        val scan = server.client().scan(account, listOf(card, card.copy(id = "x", folder = "Banka/Účty")), emptySet(), 90)

        val message = scan.messages.single()
        assertEquals("Výpis áč 12", message.subject)
        assertEquals("vypisy@csob.cz" to "<m1@csob.cz>", message.from to message.trackingId)
        assertEquals("výpis.csv", message.attachments.single().name)
        assertEquals(csv, String(message.attachments.single().content!!))
        assertEquals("<b>Příjem</b>!", message.body?.text)
        assertEquals(ScanStats(searched = 3, matched = 2, processed = 1), scan.stats)
        assertEquals(mapOf("Banka/Účty" to ImapError.FOLDER_MISSING), scan.folderErrors)
        assertTrue(scan.keywords)
        assertTrue(server.commands.contains("UID SEARCH SINCE 17-Sep-2026"))
        assertTrue(server.commands.contains("SELECT \"Banka/&ANo-čty\"").not())
        assertTrue(server.commands.any { it.startsWith("SELECT \"Banka/&") && it.all { c -> c.code < 128 } })
        // Nothing may be marked by reading alone.
        assertFalse(server.commands.any { it.contains("STORE") || it.contains("BODY[") })
    }

    // ---- Two rules for one bank ----

    private val statements = MailRule("statements", from = "*@csob.cz")
    private val cards = MailRule("cards", from = "*@csob.cz", subject = "Platba kartou", extensions = emptyList(), cardPayments = CardPayments.CSOB)

    /** A mailbox of e-mails with a text and maybe a file: folder → UID → subject and the name of the file. */
    private fun mails(folders: Map<String, Map<Int, Pair<String, String?>>>): FakeImapServer {
        var folder = emptyMap<Int, Pair<String, String?>>()
        return serve { command ->
            val uid = Regex("UID FETCH (\\d+) \\(UID BODY").find(command)?.groupValues?.get(1)?.toInt()
            val file = folder[uid]?.second
            when {
                command.startsWith("SELECT") -> {
                    folder = folders.getValue(command.substringAfter('"').substringBefore('"'))
                    selected to "OK done"
                }
                command.startsWith("UID SEARCH") -> listOf("* SEARCH ${folder.keys.joinToString(" ")}") to "OK done"
                "FLAGS INTERNALDATE" in command -> folder.map { (id, mail) -> envelope(id, "info@csob.cz", mail.first) } to "OK done"
                "BODYSTRUCTURE" in command -> {
                    val text = "(\"text\" \"html\" (\"charset\" \"utf-8\") NIL NIL \"7bit\" 4 1 NIL NIL NIL NIL)"
                    val attached = file?.let { "(\"application\" \"octet-stream\" (\"name\" \"$it\") NIL NIL \"base64\" 8 NIL (\"attachment\" (\"filename\" \"$it\")) NIL NIL)" }
                    listOf("* 1 FETCH (UID $uid BODYSTRUCTURE ($text${attached.orEmpty()} \"mixed\" (\"boundary\" \"b\") NIL NIL NIL))") to "OK done"
                }
                "BODY.PEEK[1]" in command -> listOf("* 1 FETCH (UID $uid BODY[1]<0> ${literal("text")})") to "OK done"
                "BODY.PEEK[2]" in command -> listOf("* 1 FETCH (UID $uid BODY[2]<0> ${literal("ZGF0YQ==")})") to "OK done"
                else -> mailbox(command)
            }
        }
    }

    private suspend fun picked(server: FakeImapServer, vararg rules: MailRule) = server.client().scan(account, rules.toList(), emptySet(), 90)

    @Test
    fun `an e-mail goes to the first rule that can use it`() = runBlocking {
        val inbox = mapOf(1 to ("Vypis z uctu" to "vypis.gpc"), 2 to ("Moje info - Platba kartou" to null), 3 to ("Moje info - Platba kartou" to "podminky.pdf"))
        val server = mails(mapOf("INBOX" to inbox))
        for (rules in listOf(arrayOf(statements, cards), arrayOf(cards, statements))) {
            server.commands.clear()
            val scan = picked(server, *rules)
            assertEquals(listOf(1L to "statements", 2L to "cards", 3L to "cards"), scan.messages.map { it.uid to it.ruleId })
            assertEquals(false to null, scan.messages[0].let { it.wantsBody to it.body })
            assertEquals(0 to "text", scan.messages[1].let { it.attachments.size to it.body?.text })
            assertEquals(ScanStats(searched = 3, matched = 3), scan.stats)
            // One question for the parts of each e-mail, however many rules match it.
            assertEquals(3, server.commands.count { "BODYSTRUCTURE" in it })
        }
    }

    @Test
    fun `when two rules can use an e-mail their order decides`() = runBlocking {
        val server = mails(mapOf("INBOX" to mapOf(4 to ("Platba kartou" to "vypis.gpc"))))
        assertEquals("statements", picked(server, statements, cards).messages.single().ruleId)
        assertEquals("cards", picked(server, cards, statements).messages.single().ruleId)
    }

    @Test
    fun `a rule of another folder reads the copy of an e-mail nobody could use before`() = runBlocking {
        val copy = "Moje info - Platba kartou" to "podminky.pdf"
        // Both have one Message-ID.
        val server = mails(mapOf("INBOX" to mapOf(5 to copy), "Banka" to mapOf(5 to copy)))
        val labelled = cards.copy(id = "labelled", folder = "Banka")
        assertEquals("Banka" to "labelled", picked(server, statements, labelled).messages.single().let { it.folder to it.ruleId })
        // A copy of an e-mail already read is still left out.
        assertEquals("INBOX" to "cards", picked(server, cards, labelled).messages.single().let { it.folder to it.ruleId })
    }

    @Test
    fun `the scan says which attachments no rule takes`() = runBlocking {
        val scan = picked(mails(mapOf("INBOX" to mapOf(6 to ("Vypis" to "vypis.pdf")))), statements, cards)
        assertTrue(scan.messages.isEmpty())
        assertEquals(ScanStats(searched = 1, matched = 1, otherAttachments = listOf("vypis.pdf")), scan.stats)
    }

    @Test
    fun `a broken subject does not stop the scan and an e-mail in two folders counts once`() = runBlocking {
        val server = serve { command ->
            when {
                command.startsWith("SELECT") -> selected to "OK done"
                command.startsWith("UID FETCH 1:3 (UID FLAGS INTERNALDATE") -> listOf(
                    envelope(1, "vypisy@csob.cz", "Vypis"),
                    envelope(3, "spam@shop.test", "=?utf-8?B?VGVzd?= =?utf-8?B?VGVzdA==VGVzdA==?="),
                ) to "OK done"
                else -> mailbox(command)
            }
        }
        val rule = rules.single()
        val scan = server.client().scan(
            account, listOf(rule, rule.copy(id = "2", folder = "inbox"), rule.copy(id = "3", folder = "Banka")), emptySet(), 90,
        )
        assertEquals(listOf("<m1@csob.cz>"), scan.messages.map { it.trackingId })
        assertEquals("TesTestTest", MimeText.header("=?utf-8?B?VGVzd?= =?utf-8?B?VGVzdA==VGVzdA==?="))
    }

    @Test
    fun `damaged content of an attachment is reported, not read in part`() = runBlocking {
        val server = serve { command ->
            if (command.startsWith("UID FETCH 1 (UID BODY.PEEK[2]")) {
                listOf("* 1 FETCH (UID 1 BODY[2]<0> ${literal("VGVzd")})") to "OK done"
            } else {
                mailbox(command)
            }
        }
        val attachment = server.client().scan(account, rules, emptySet(), 90).messages.single().attachments.single()
        assertNull(attachment.content)
        assertFalse(attachment.tooLarge)
    }

    @Test
    fun `messages remembered on the phone are skipped`() = runBlocking {
        val scan = serve(answer = ::mailbox).client().scan(account, rules, setOf("<m1@csob.cz>"), 90)
        assertEquals(0, scan.messages.size)
        assertEquals(2, scan.stats.processed)
    }

    @Test
    fun `when the date search finds nothing the newest messages are read`() = runBlocking {
        val server = serve { command ->
            when {
                command.startsWith("UID SEARCH") -> listOf("* SEARCH") to "OK done"
                command.startsWith("FETCH 1:* ") -> mailbox("UID FETCH 1:3 (UID FLAGS INTERNALDATE")
                else -> mailbox(command)
            }
        }
        assertEquals(1, server.client().scan(account, rules, emptySet(), 90).messages.size)
    }

    @Test
    fun `processed messages get the keyword and move, checked afterwards`() = runBlocking {
        var keepsKeyword = true
        val server = serve { command ->
            when {
                command.startsWith("UID STORE") || command.startsWith("UID MOVE") || command.startsWith("CREATE") ->
                    emptyList<String>() to "OK done"
                command == "UID FETCH 1 (UID FLAGS)" ->
                    listOf("* 1 FETCH (UID 1 FLAGS (\\Seen${if (keepsKeyword) " \$LampyrisImported" else ""}))") to "OK done"
                command.startsWith("LIST") -> listOf("* LIST (\\HasNoChildren) \".\" \"INBOX\"") to "OK done"
                else -> mailbox(command)
            }
        }
        val client = server.client()
        val message = client.scan(account, rules, emptySet(), 90).messages.single()
        val result = client.acknowledge(account, listOf(message), markSeen = true, moveTo = "Lampyris/Hotovo")
        assertEquals(setOf("<m1@csob.cz>") to true, result.marked to result.keywords)
        assertTrue(server.commands.contains("UID STORE 1 +FLAGS.SILENT (\\Seen)"))
        assertTrue(server.commands.contains("UID STORE 1 +FLAGS.SILENT (\$LampyrisImported)"))
        assertTrue(server.commands.contains("CREATE \"Lampyris.Hotovo\""))
        assertTrue(server.commands.contains("UID MOVE 1 \"Lampyris.Hotovo\""))
        // A server that silently drops the keyword: the phone has to remember the message.
        keepsKeyword = false
        assertFalse(client.acknowledge(account, listOf(message), markSeen = false, moveTo = null).keywords)
    }

    @Test
    fun `a message whose UIDs changed meanwhile is left alone`() = runBlocking {
        var validity = "77"
        val server = serve { command ->
            if (command.startsWith("SELECT")) selected.map { it.replace("77", validity) } to "OK done" else mailbox(command)
        }
        val client = server.client()
        val message = client.scan(account, rules, emptySet(), 90).messages.single()
        validity = "78"
        assertEquals(emptySet<String>(), client.acknowledge(account, listOf(message), true, null).marked)
        assertFalse(server.commands.any { it.contains("STORE") })
    }

    @Test
    fun `a refused sign-in says so and the password is sent encoded or quoted`() = runBlocking {
        val refusing = serve { emptyList<String>() to "NO [AUTHENTICATIONFAILED] Invalid credentials" }
        val error = assertThrows<ImapException> { runBlocking { refusing.client().test(account) } }
        assertEquals(ImapError.AUTH_FAILED, error.error)
        val sent = refusing.commands.first { it.startsWith("AUTHENTICATE PLAIN ") }.substringAfterLast(' ')
        assertEquals("\u0000jan@mail.test\u0000tajné heslo", String(Base64.getDecoder().decode(sent)))

        val old = serve("IMAP4rev1") { command ->
            if (command.startsWith("LOGIN")) emptyList<String>() to "OK in" else mailbox(command)
        }
        runCatching { old.client().test(ImapAccount("h", 993, false, "jan", "a\"b\\c")) }
        assertTrue(old.commands.contains("LOGIN \"jan\" \"a\\\"b\\\\c\""))
    }

    @Test
    fun `STARTTLS that the server does not offer ends before the password`() = runBlocking {
        val server = serve(answer = ::mailbox)
        val open = ImapAccount("mail.test", 143, startTls = true, user = "jan", password = "x")
        assertEquals(ImapError.TLS, assertThrows<ImapException> { runBlocking { server.client().test(open) } }.error)
        assertEquals(listOf("CAPABILITY"), server.commands)
    }

    @Test
    fun `an empty password never reaches the server`() {
        val none = ImapAccount("h", 993, false, "jan", "")
        val client = ImapClient(connect = { error("must not connect") })
        assertEquals(ImapError.NO_PASSWORD, assertThrows<ImapException> { runBlocking { client.test(none) } }.error)
    }

    // ---- Protocol parts ----

    @Test
    fun `a forwarded message is not the text of this one`() {
        val structure = "((\"text\" \"plain\" NIL NIL NIL \"7bit\" 5 1)(\"message\" \"rfc822\" NIL NIL NIL \"7bit\" 99 " +
            "(NIL NIL NIL NIL NIL NIL NIL NIL NIL NIL) ((\"text\" \"html\" NIL NIL NIL \"7bit\" 5 1)" +
            "(\"text\" \"csv\" (\"name\" \"a.csv\") NIL NIL \"7bit\" 5 1) \"mixed\") 9) \"mixed\")"
        val parts = BodyStructure.parts(ImapLine.read((structure + "\r\n").byteInputStream(), 10).values().single())
        assertEquals(listOf("1" to false, "2.1" to true, "2.2" to true), parts.map { it.number to it.nested })
        assertEquals("a.csv", parts[2].fileName)
        val single = ImapLine.read("(\"TEXT\" \"HTML\" NIL NIL NIL \"7BIT\" 5 1)\r\n".byteInputStream(), 10)
        assertEquals("1" to "text/html", BodyStructure.parts(single.values().single()).single().let { it.number to it.type })
    }

    @Test
    fun `folder names travel in modified UTF-7`() {
        assertEquals("Lampyris/Importov&AOE-no", FolderNames.encode("Lampyris/Importováno"))
        assertEquals("A &- B", FolderNames.encode("A & B"))
        for (name in listOf("Lampyris/Importováno", "A & B", "Příliš žluťoučký", "日本語")) {
            assertEquals(name, FolderNames.decode(FolderNames.encode(name)))
        }
    }

    @Test
    fun `sequence sets are compact and dates parse`() {
        assertEquals("1:3,7,9:10", ImapConnection.uidSet(listOf(1, 2, 3, 7, 9, 10)))
        assertEquals("1-Dec-2026", imapSearchDate(LocalDate.of(2026, 12, 1)))
        assertEquals("2026-12-05T10:20+01:00", imapInternalDate(" 5-Dec-2026 10:20:00 +0100").toString())
        assertEquals("2026-12-15T17:13+01:00", mailDate("Tue, 15 Dec 2026 17:13:00 +0100 (CET)").toString())
        assertNull(mailDate("nonsense"))
    }
}
