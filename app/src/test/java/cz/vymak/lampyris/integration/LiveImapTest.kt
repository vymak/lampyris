package cz.vymak.lampyris.integration

import cz.vymak.lampyris.data.imap.ImapAccount
import cz.vymak.lampyris.data.imap.ImapClient
import cz.vymak.lampyris.data.imap.ImapConnection
import cz.vymak.lampyris.data.imap.ImapError
import cz.vymak.lampyris.data.imap.ImapException
import cz.vymak.lampyris.statements.StatementFixtures
import cz.vymak.lampyris.statements.mail.CardPayments
import cz.vymak.lampyris.statements.mail.MailRule
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.net.Socket
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64

/**
 * [ImapClient] against a real IMAP server, a throwaway GreenMail (opt-in):
 *
 *     docker run --rm -p 3025:3025 -p 3143:3143 -e GREENMAIL_OPTS="-Dgreenmail.setup.test.smtp \
 *       -Dgreenmail.setup.test.imap -Dgreenmail.hostname=0.0.0.0 -Dgreenmail.users=jan:heslo@mail.test" \
 *       greenmail/standalone:2.1.18
 *     LAMPYRIS_IMAP_TEST=localhost ./gradlew :app:testDebugUnitTest --tests '*LiveImapTest*'
 *
 * The connection is plain (the app itself only connects with TLS): it tests the protocol, not the encryption.
 */
@EnabledIfEnvironmentVariable(named = "LAMPYRIS_IMAP_TEST", matches = ".+")
class LiveImapTest {

    private val host = System.getenv("LAMPYRIS_IMAP_TEST").orEmpty()
    private val client = ImapClient(connect = { ImapConnection.over(it, Socket(host, 3143)) })
    private fun account(password: String = "heslo") = ImapAccount(host, 3143, false, "jan", password)

    private fun send(id: String, subject: String, html: String?, vararg files: String) {
        val encoder = Base64.getMimeEncoder()
        fun word(text: String) = "=?utf-8?B?${Base64.getEncoder().encodeToString(text.toByteArray())}?="
        val parts = buildString {
            if (html != null) {
                append("--b\r\nContent-Type: text/html; charset=utf-8\r\nContent-Transfer-Encoding: base64\r\n\r\n")
                append(encoder.encodeToString(html.toByteArray())).append("\r\n")
            }
            for (file in files) {
                append("--b\r\nContent-Type: application/octet-stream\r\nContent-Transfer-Encoding: base64\r\n")
                append("Content-Disposition: attachment; filename=\"${word("výpis $file")}\"\r\n\r\n")
                append(encoder.encodeToString(StatementFixtures.bytes(file))).append("\r\n")
            }
        }
        val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(OffsetDateTime.now())
        Socket(host, 3025).use { socket ->
            val reader = socket.getInputStream().bufferedReader()
            fun say(line: String?) {
                if (line != null) socket.getOutputStream().write("$line\r\n".toByteArray())
                while (reader.readLine()?.getOrNull(3) == '-') Unit
            }
            say(null)
            say("EHLO test")
            say("MAIL FROM:<vypisy@csob.cz>")
            say("RCPT TO:<jan@mail.test>")
            say("DATA")
            say(
                "From: Banka <vypisy@csob.cz>\r\nTo: jan@mail.test\r\nMessage-ID: <$id>\r\nDate: $date\r\n" +
                    "Subject: ${word(subject)}\r\nMIME-Version: 1.0\r\n" +
                    "Content-Type: multipart/mixed; boundary=b\r\n\r\n$parts--b--\r\n.",
            )
        }
    }

    @Test
    fun `reads, marks and moves the statements of a mailbox`() = runBlocking {
        val run = System.currentTimeMillis()
        send("$run-1@csob.cz", "Výpis $run", html = StatementFixtures.text("card_mail.html"), "csob_cp1250.csv", "zipcrypto.zip")
        send("$run-2@csob.cz", "Novinky", html = "<p>nic</p>")
        assertEquals(ImapError.AUTH_FAILED, assertThrows<ImapException> { runBlocking { client.test(account("spatne")) } }.error)
        assertTrue(client.test(account()).folders.contains("INBOX"))

        val rules = listOf(MailRule("r", from = "csob.cz", subject = "vypis $run", cardPayments = CardPayments.CSOB))
        val message = client.scan(account(), rules, emptySet(), 7).messages.single()
        assertEquals("Výpis $run", message.subject)
        assertEquals(listOf("výpis csob_cp1250.csv", "výpis zipcrypto.zip"), message.attachments.map { it.name })
        assertArrayEquals(StatementFixtures.bytes("zipcrypto.zip"), message.attachments[1].content)
        assertEquals(StatementFixtures.text("card_mail.html"), message.body?.text)

        val folder = "Lampyris/Importováno $run"
        val result = client.acknowledge(account(), listOf(message), markSeen = true, moveTo = folder)
        assertEquals(setOf(message.trackingId) to true, result.marked to result.keywords)
        assertEquals(0, client.scan(account(), rules, emptySet(), 7).messages.size)
        val moved = client.scan(
            account(),
            rules.map { it.copy(folder = client.test(account()).folders.single { name -> name.endsWith("$run") }) },
            emptySet(),
            7,
        )
        assertEquals(1, moved.stats.processed)
    }
}
