package cz.vymak.lampyris.statements.mail

import cz.vymak.lampyris.domain.ai.MailPayment
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.statements.AccountNumbers
import cz.vymak.lampyris.statements.Candidate
import cz.vymak.lampyris.statements.Duplicate
import cz.vymak.lampyris.statements.DuplicateReason
import cz.vymak.lampyris.statements.ImportRow
import cz.vymak.lampyris.statements.StatementException
import cz.vymak.lampyris.statements.StatementFixtures
import cz.vymak.lampyris.statements.StatementFormat
import cz.vymak.lampyris.statements.assetAccount
import cz.vymak.lampyris.statements.fixed
import cz.vymak.lampyris.statements.statementRow
import cz.vymak.lampyris.statements.stored
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EmailSyncTest {

    private fun fixture(name: String) = StatementFixtures.bytes(name)
    private fun text(name: String) = MailBody(html = name.endsWith("html"), text = StatementFixtures.text(name))

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    // ---- Rules ----

    @Test
    fun `a rule picks the sender by a glob or a domain`() {
        assertTrue(MailRules.senderMatches("*@csob.cz", "Vypisy@CSOB.cz"))
        assertFalse(MailRules.senderMatches("*@csob.cz", "x@info.csob.cz"))
        assertTrue(MailRules.senderMatches("vypis?@csob.cz", "vypisy@csob.cz"))
        assertFalse(MailRules.senderMatches("vypisy@csob.cz", "vypisy@csob.cz.evil.example"))
        assertTrue(MailRules.senderMatches("csob.cz", "a@info.csob.cz"))
        assertFalse(MailRules.senderMatches("csob.cz", "a@xcsob.cz"))
        assertTrue(MailRules.senderMatches("*.kb.cz", "a@mail.kb.cz"))
        assertFalse(MailRules.senderMatches("", "a@csob.cz"))
        assertFalse(MailRules.senderMatches("a+b@x.cz", "aab@x.cz"))
        val rules = listOf(
            MailRule("monthly", from = "*@csob.cz", subject = "měsíční"),
            MailRule("any", from = "*@csob.cz"),
        )
        fun matching(from: String, subject: String) = MailRules.matching(rules, from, subject).map { it.id }
        assertEquals(listOf("monthly", "any"), matching("v@csob.cz", "MESICNI výpis"))
        assertEquals(listOf("any"), matching("v@csob.cz", "Denní výpis"))
        assertEquals(emptyList<String>(), matching("v@fio.cz", "Výpis"))
        assertTrue(MailRules.wantsAttachment("vypis.ZIP", listOf("gpc")))
        assertFalse(MailRules.wantsAttachment("podminky.pdf", listOf("gpc")))
    }

    // ---- ZIP ----

    private val csv = (0 until 200).joinToString("") { "radek;$it;hello world\n" }

    @Test
    fun `archives of other tools open, also with a password`() {
        for (name in listOf("plain.zip", "zipcrypto.zip", "aes128.zip", "aes256.zip")) {
            val entries = ZipReader.read(fixture(name), "heslo123").associateBy { it.name }
            assertEquals(csv, entries["vypis.csv"]?.data?.let { String(it) }, name)
            entries["small.xml"]?.let { assertEquals("tiny", String(it.data!!), name) }
        }
        for (name in listOf("zipcrypto.zip", "aes256.zip")) {
            assertEquals(setOf(ZipError.PASSWORD_REQUIRED), ZipReader.read(fixture(name)).map { it.error }.toSet())
            assertEquals(setOf(ZipError.PASSWORD_WRONG), ZipReader.read(fixture(name), "spatne").map { it.error }.toSet())
        }
    }

    @Test
    fun `a bomb stops at the cap and damage is reported`() {
        val bomb = zip("big.csv" to ByteArray(200_000) { 'a'.code.toByte() })
        assertEquals(ZipError.TOO_LARGE, ZipReader.read(bomb, maxEntryBytes = 1000).single().error)
        assertThrows<ZipReadException> { ZipReader.read("hello world, not a zip at all".toByteArray()) }
        val damaged = fixture("plain.zip").also { it[100] = (it[100].toInt() xor 0xff).toByte() }
        assertEquals(ZipError.CORRUPT, ZipReader.read(damaged).first().error)
    }

    // ---- Card payments in the text ----

    @Test
    fun `every card payment of an e-mail is read from text and from HTML`() {
        for (name in listOf("card_mail.txt", "card_mail.html")) {
            val statement = CsobCardMail.parse(text(name)).single()
            assertEquals("2801234567/2010" to "CZK", statement.accountNumber to statement.currency)
            assertEquals(listOf("-294.00", "-1067.15"), statement.rows.map { it.amount.fixed() }, name)
            assertEquals("McDonalds 20300102 Praha 9 CZ", statement.rows[0].description)
            assertEquals("Platba kartou *1234 | Autorizace 15.12.2026 17:07:27", statement.rows[1].notes)
            assertEquals("15.12.2026 17:02:05", statement.rows[0].cardStamp)
        }
        val foreign = CsobCardMail.parse(text("card_mail_foreign.txt")).single().rows.single()
        assertEquals(listOf("-309.38", "12.50", "EUR"), listOf(foreign.amount.fixed(), foreign.foreignAmount?.fixed(), foreign.foreignCurrency))
    }

    @Test
    fun `an unknown card e-mail is refused, another e-mail has no payment`() {
        val mail = StatementFixtures.text("card_mail.txt")
        fun problem(text: String) = assertThrows<StatementException> { CsobCardMail.parse(MailBody(false, text)) }.detail!!
        assertEquals(emptyList<Any>(), CsobCardMail.parse(MailBody(false, "Svůj výpis za období 1.12.2026 najdete v příloze.")))
        assertTrue(problem(mail.replace("17:07:27 byla autorizována", "17:07:27 byla zamítnuta")).startsWith("Zpráva č. 2"))
        assertTrue(problem(mail.replace("294,00 CZK", "neznámá")).startsWith("Platbu č. 1"))
        assertTrue(problem(mail.replace("15.12.2026 17:02:05", "31.2.2026 17:02:05")).startsWith("Platbu č. 1"))
        assertTrue(problem("Platba proběhla. Částka transakce 10,00 CZK").startsWith("Zpráva č. 1"))
        assertEquals(
            "Zákazník čč & 12 x",
            MailText.of(MailBody(true, "<p>Z&aacute;kazn&iacute;k &ccaron;&#x10D; &amp; <b>1</b>2<br>x</p><script>alert(1)</script>")),
        )
    }

    // The same texts as in the web app (csobCardMail.test.ts): change both together.
    @Test
    fun `the text of an HTML e-mail drops comments and hidden elements, and leaves an opening without its end alone`() {
        fun html(text: String) = MailText.of(MailBody(true, text))
        assertEquals("a b c", html("a<!-- x -->b<!---->c"))
        assertEquals("a c", html("<HEAD><title>T</title><style>p{}</style></HEAD >a<STYLE type=\"x\">b</style\n>c"))
        assertEquals("123 4 5", html("1<span class=\"x\">2</span>3 <td>4</td>5"))
        // No end: the text stays (only what looks like a tag goes).
        assertEquals("a <!-- b", html("a <!-- b"))
        assertEquals("a b", html("a <style>b"))
        assertEquals("2 4", html("2 < 3 a 5 > 4"))
        assertEquals("2 < 3", html("2 < 3"))
    }

    @Test
    fun `a hostile megabyte of HTML is read at once`() {
        val started = System.nanoTime()
        for (piece in listOf("<!--", "<style ", "<b ", "<", "&amp")) MailText.of(MailBody(true, piece.repeat(1_000_000 / piece.length + 1)))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
    }

    @Test
    fun `payments read by the AI become rows of the only account in the text`() {
        val text = "Platba 1 234,50 Kč. Účet 2801234567/2010."
        val payments = listOf(
            MailPayment(BigDecimal("1234.50"), "CZK", null, null, LocalDate.of(2026, 12, 14), LocalTime.of(9, 5), "Papírnictví"),
            MailPayment(BigDecimal("12.5"), "EUR", BigDecimal("309.38"), "CZK", LocalDate.of(2020, 1, 1), null, null),
        )
        val statement = AiCardMail.statements(payments, text, LocalDateTime.of(2026, 12, 15, 10, 20)).single()
        assertEquals("2801234567/2010", statement.accountNumber)
        assertEquals(listOf("14.12.2026 09:05:00", "15.12.2026 10:20:00"), statement.rows.map { it.cardStamp })
        assertEquals(listOf("-1234.50", "-309.38"), statement.rows.map { it.amount.fixed() })
        assertEquals("12.50" to "EUR", statement.rows[1].foreignAmount?.fixed() to statement.rows[1].foreignCurrency)
        assertEquals("2801234567/2010", AiCardMail.accountIn("CZ11 2010 0000 0028 0123 4567, období 12/2026"))
        assertNull(AiCardMail.accountIn("z 2801234567/2010 na 19-2000145399/0800"))
    }

    // ---- Files of a message ----

    private fun message(vararg attachments: MailAttachment, wantsBody: Boolean = false, body: MailBody? = null) = MailMessage(
        folder = "INBOX", uid = 1, uidValidity = "7", trackingId = "<m1>", from = "vypisy@csob.cz", subject = "Výpis",
        date = null, ruleId = "r", attachments = attachments.toList(), wantsBody = wantsBody, body = body,
    )

    private fun rule(vararg extensions: String, card: CardPayments = CardPayments.OFF) =
        MailRule("r", from = "csob.cz", extensions = extensions.toList(), cardPayments = card)

    @Test
    fun `every broken file has its own problem and the others stay`() = runTest {
        val files = EmailFiles.of(
            message(
                MailAttachment("neznamy.csv", "a;b\n1;2\n".toByteArray()),
                MailAttachment("velky.gpc", null, tooLarge = true),
                MailAttachment("heslo.zip", fixture("zipcrypto.zip")),
                MailAttachment("jen-pdf.zip", zip("a.pdf" to "%PDF".toByteArray())),
                MailAttachment("vypis.zip", zip("x/camt.xml" to fixture("camt053.xml"), "a.pdf" to ByteArray(3))),
                MailAttachment("dobry.csv", fixture("csob_cp1250.csv")),
            ),
            rule("csv", "gpc", "xml"), zipPassword = null, ai = null,
        )
        assertEquals(
            listOf("neznamy.csv", "velky.gpc", "vypis.csv", "small.xml", "jen-pdf.zip", "camt.xml", "dobry.csv"),
            files.map { it.name },
        )
        assertEquals(listOf(false, false, false, false, false, true, true), files.map { it.statement != null })
        assertTrue(files.filter { it.statement == null }.all { !it.problem.isNullOrBlank() })
        assertEquals("vypis.zip", files[5].archive)
        assertEquals(files.size, files.map { it.key }.toSet().size)
    }

    @Test
    fun `payments in the text are one more file, missing ones are reported only without a statement`() = runTest {
        val none = MailBody(false, "Výpis v příloze.")
        val csob = rule("csv", card = CardPayments.CSOB)
        val found = EmailFiles.of(message(wantsBody = true, body = text("card_mail.txt")), csob, null, null)
        assertEquals(StatementFormat.CSOB_CARD_MAIL, found.single().statement?.format)
        assertNull(EmailFiles.of(message(wantsBody = true, body = none), csob, null, null).single().statement)
        assertNull(EmailFiles.of(message(wantsBody = true, body = null), csob, null, null).single().statement)
        val attached = message(MailAttachment("v.csv", fixture("csob_cp1250.csv")), wantsBody = true, body = none)
        assertEquals(listOf("v.csv"), EmailFiles.of(attached, csob, null, null).map { it.name })
    }

    @Test
    fun `the AI reads only for its rule and its failure is shown`() = runTest {
        var calls = 0
        val failing: AiMailReader = { _, _ ->
            calls++
            throw AiReadException("Kvóta vyčerpána")
        }
        val mail = message(wantsBody = true, body = text("card_mail.txt"))
        EmailFiles.of(mail, rule(card = CardPayments.CSOB), null, failing)
        assertEquals(0, calls)
        val file = EmailFiles.of(mail, rule(card = CardPayments.AI), null, failing).single()
        assertEquals(1, calls)
        assertTrue(file.problem!!.contains("Kvóta vyčerpána"))
        assertFalse(EmailFiles.of(mail, rule(card = CardPayments.AI), null, null).single().problem.isNullOrEmpty())
    }

    // ---- Repeats and acknowledging ----

    private val found = Duplicate(stored("g", TransactionType.WITHDRAWAL, "2026-12-10", "1"), DuplicateReason.EXTERNAL_ID)
    private val written = found.copy(reason = DuplicateReason.IMPORTED)

    private fun row(
        key: Int,
        amount: String,
        id: String? = "ID-$key",
        date: String = "2026-12-10",
        transferTo: Account? = null,
        duplicate: Duplicate? = null,
        cardTime: String? = null,
    ) = ImportRow(
        key = key.toString(),
        row = statementRow(key, date, amount, valueDate = null, externalId = id.takeIf { cardTime == null }, cardTime = cardTime),
        type = if (transferTo != null) TransactionType.TRANSFER else TransactionType.WITHDRAWAL,
        transferAccount = transferTo,
        duplicate = duplicate,
        description = "Platba $key",
        counterparty = "",
        selected = duplicate == null,
    )

    private fun file(key: String, account: String?, vararg rows: ImportRow, message: String = "m-$key", failed: Boolean = false) =
        PlannedFile(key, message, account, rows.toList(), failed)

    private fun id(file: String, row: Int = 0) = RowId(file, row.toString())

    @Test
    fun `the same payment in two statements of one account is imported once`() {
        val repeats = EmailBatch.repeats(
            listOf(
                file("daily", "1", row(0, "-10", id = "X"), row(1, "-20")),
                file("monthly", "1", row(0, "-10.00", id = "X"), row(1, "-30", id = "Z")),
                file("other", "2", row(0, "-10", id = "X")),
            ),
        )
        assertEquals(mapOf(id("monthly") to id("daily")), repeats)
        // A repeat stays one after its first occurrence was imported; what was in Firefly III before does not count.
        val later = file("b", "1", row(0, "-10", id = "X"))
        assertEquals(1, EmailBatch.repeats(listOf(file("a", "1", row(0, "-10", id = "X", duplicate = written)), later)).size)
        assertEquals(0, EmailBatch.repeats(listOf(file("a", "1", row(0, "-10", id = "X", duplicate = found)), later)).size)
    }

    @Test
    fun `equal rows of one statement are different payments`() {
        val savings = assetAccount("2", "b")
        val twice = file("a", "1", row(0, "-5000", id = "A1", transferTo = savings), row(1, "-5000", id = "A2", transferTo = savings))
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(listOf(twice)))
        // Each has its own other side in the statement of the second account.
        val checking = assetAccount("1", "a")
        val other = file("b", "2", row(0, "5000", id = "B1", transferTo = checking), row(1, "5000", id = "B2", transferTo = checking))
        assertEquals(mapOf(id("b", 0) to id("a", 0), id("b", 1) to id("a", 1)), EmailBatch.repeats(listOf(twice, other)))

        fun coffees(key: String) = file(key, "1", row(0, "-40", id = null).copyDescription("Káva"), row(1, "-40", id = null).copyDescription("Káva"))
        assertEquals(mapOf(id("m", 0) to id("d", 0), id("m", 1) to id("d", 1)), EmailBatch.repeats(listOf(coffees("d"), coffees("m"))))
        val cards = file("c", "1", row(0, "-40", cardTime = "10:00:00"), row(1, "-40", cardTime = "10:00:00"))
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(listOf(cards)))
    }

    private fun ImportRow.copyDescription(text: String) = copy(row = row.copy(description = text))

    @Test
    fun `both sides of a transfer are one transaction`() {
        val repeats = EmailBatch.repeats(
            listOf(
                file("a", "1", row(0, "-500", id = "OUT", transferTo = assetAccount("2", "b"))),
                file("b", "2", row(0, "500", id = "IN", date = "2026-12-11", transferTo = assetAccount("1", "a"))),
            ),
        )
        assertEquals(mapOf(id("b") to id("a")), repeats)
    }

    @Test
    fun `a statement wins over the announced card payment, one row per payment`() {
        val mail = file(
            "mail", "1",
            row(0, "-45", date = "2026-12-15", cardTime = "08:00:00"),
            row(1, "-45", date = "2026-12-15", cardTime = "15:00:00"),
            row(2, "-99", date = "2026-12-15", cardTime = "16:00:00"),
        )
        val statement = file("st", "1", row(0, "-45", date = "2026-12-16"), row(1, "-99", date = "2026-12-20"))
        assertEquals(mapOf(id("mail") to id("st")), EmailBatch.repeats(listOf(mail, statement)))
        // The same authorisation in two e-mails counts once.
        val again = mail.copy(key = "again", rows = mail.rows?.take(1))
        assertEquals(mapOf(id("again") to id("mail")), EmailBatch.repeats(listOf(mail, again)))
    }

    @Test
    fun `the statement gives way to a card payment the user chose, unless it is imported already`() {
        val card = row(0, "-45", date = "2026-12-15", cardTime = "08:00:00")
        val booked = row(0, "-45", date = "2026-12-15")
        val chosen = setOf(id("mail"))
        fun repeats(c: ImportRow, s: ImportRow, taken: Set<RowId>) =
            EmailBatch.repeats(listOf(file("mail", "1", c), file("st", "1", s)), taken)
        assertEquals(mapOf(id("st") to id("mail")), repeats(card, booked, chosen))
        assertEquals(mapOf(id("st") to id("mail")), repeats(card.copy(duplicate = written), booked, emptySet()))
        assertEquals(mapOf(id("mail") to id("st")), repeats(card, booked.copy(duplicate = written), chosen))
        val files = listOf(file("mail", "1", card), file("st", "1", booked))
        val shown = EmailBatch.shown(files).getValue("mail").single()
        assertEquals(listOf(true, true, false), listOf(shown.batchDuplicate, shown.canTakeOver, shown.selected))
    }

    // ---- Payments that share no id ----

    private fun ImportRow.weak() = copy(row = row.copy(isWeakId = true))

    private val december = LocalDate.of(2026, 12, 1)..LocalDate.of(2026, 12, 31)

    private fun PlannedFile.of(format: StatementFormat, period: ClosedRange<LocalDate> = december) = copy(format = format, period = period)

    @Test
    fun `the same statement in two formats is imported once, unless the user says otherwise`() {
        val gpc = file("gpc", "1", row(0, "-1249", id = "283746519:1001"), row(1, "-65", id = "283746519:1002")).of(StatementFormat.GPC)
        val xml = file("xml", "1", row(0, "-1249", id = "261202-0001"), row(1, "-65", id = "261202-0002", date = "2026-12-12"), row(2, "-65", id = "261202-0003"))
            .of(StatementFormat.CAMT053)
        val files = listOf(gpc, xml)
        // One row each: the closest payment of 65 Kč is the same one, the other is new.
        val repeats = EmailBatch.repeats(files)
        assertEquals(mapOf(id("xml", 0) to id("gpc", 0), id("xml", 2) to id("gpc", 1)), repeats)
        val shown = EmailBatch.shown(files).getValue("xml")
        assertEquals(listOf(true, false, true), shown.map { it.maybeRepeat && it.canTakeOver && !it.selected })
        // Ticked, it is a payment of its own.
        assertEquals(setOf(id("xml", 2)), EmailBatch.repeats(files, setOf(id("xml", 0))).keys)
        assertFalse(EmailBatch.shown(files, setOf(id("xml", 0))).getValue("xml")[0].batchDuplicate)
        // One format has its own ids, and a statement of other days cannot contain the payment.
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(listOf(gpc, xml.copy(format = StatementFormat.GPC))))
        val november = LocalDate.of(2026, 11, 1)..LocalDate.of(2026, 12, 9)
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(listOf(gpc.copy(period = november), xml)))
    }

    @Test
    fun `a transfer in two formats of a statement and in the one of the other account is one, in any order`() {
        val (one, two) = listOf(assetAccount("1", "a"), assetAccount("2", "b"))
        val gpc = file("gpc", "1", row(0, "-500", id = "283746519:1001", transferTo = two)).of(StatementFormat.GPC)
        val xml = file("xml", "1", row(0, "-500", id = "261202-0001", transferTo = two)).of(StatementFormat.CAMT053)
        val other = file("other", "2", row(0, "500", id = "IN", transferTo = one)).of(StatementFormat.GPC)
        for (files in listOf(listOf(gpc, xml, other), listOf(gpc, other, xml), listOf(other, gpc, xml))) {
            assertEquals(2, EmailBatch.repeats(files).size)
        }
        // Two transfers are two.
        val twice = listOf(other, gpc, xml).map { f ->
            val first = f.rows!!.single()
            f.copy(rows = listOf(first, first.copy(key = "1", row = first.row.copy(externalId = "${f.key}-2"))))
        }
        assertEquals(4, EmailBatch.repeats(twice).size)
    }

    /** A statement of [days] that only numbers its payments: the amount, the number, the day and the text of each. */
    private fun numbered(key: String, vararg rows: List<Any>, days: ClosedRange<LocalDate> = december) = file(
        key, "1",
        *rows.mapIndexed { i, (amount, number, day, text) ->
            row(i, "$amount", id = "283746519:$number", date = "2026-12-$day").weak().copyDescription("$text")
        }.toTypedArray(),
    ).of(StatementFormat.GPC, days)

    @Test
    fun `payments the daily and the monthly statement of one format number differently are imported once`() {
        val daily = numbered("daily", listOf("-250", 1, 10, "Káva"), listOf("-65", 2, 10, "Trafika"))
        val monthly = numbered(
            "monthly", listOf("-65", 1, "09", "Káva"), listOf("-65", 2, 10, "Pekárna"), listOf("-65", 3, 10, "Trafika"),
            listOf("-250", 4, 10, "Káva"), listOf("-250", 5, 11, "Káva"),
        )
        // Each stands for one row, of the same shop when there is one; the day has to agree.
        val shops = numbered("monthly", listOf("-65", 3, 10, "Pekárna"), listOf("-65", 4, 10, "Trafika"))
        assertEquals(mapOf(id("monthly", 1) to id("daily", 1)), EmailBatch.repeats(listOf(daily, shops)))
        val files = listOf(daily, monthly)
        assertEquals(mapOf(id("monthly", 1) to id("daily", 1), id("monthly", 3) to id("daily", 0)), EmailBatch.repeats(files))
        assertEquals(listOf(true, false, true, false, true), EmailBatch.shown(files).getValue("monthly").map { it.selected })
        // A guess: ticked, it is a payment of its own.
        assertTrue(EmailBatch.shown(files).getValue("monthly")[3].let { it.maybeRepeat && it.canTakeOver })
        assertFalse(id("monthly", 3) in EmailBatch.repeats(files, setOf(id("monthly", 3))))
        // Also with a third statement, or with one that has the ids of the bank.
        val year = numbered("year", listOf("-250", 7, 10, "Káva"), listOf("-250", 8, 11, "Káva"))
        val three = EmailBatch.repeats(files + year)
        assertEquals(id("daily", 0) to id("monthly", 4), three[id("year", 0)] to three[id("year", 1)])
        val identified = file("ids", "1", row(0, "-250", id = "BANK-1")).of(StatementFormat.GPC)
        assertEquals(mapOf(id("ids") to id("daily")), EmailBatch.repeats(listOf(daily, identified)))
    }

    @Test
    fun `two daily statements never have the same payment, whatever day it says`() {
        // The bank gives only value dates: its period starts with the first of them.
        fun daily(key: String, day: Int) = LocalDate.of(2026, 12, day).let { booked ->
            numbered(key, listOf("-65", day, 10, "Káva"), days = LocalDate.of(2026, 12, 10)..booked).copy(covers = booked..booked)
        }
        // Two card payments of the 10th, booked on two days.
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(listOf(daily("a", 12), daily("b", 13))))
        val monthly = numbered("m", listOf("-65", 3, 10, "Káva"), listOf("-65", 4, 10, "Káva"))
        assertEquals(mapOf(id("m", 0) to id("a"), id("m", 1) to id("b")), EmailBatch.repeats(listOf(daily("a", 12), daily("b", 13), monthly)))
        assertEquals(2, EmailBatch.repeats(listOf(monthly, daily("b", 13), daily("a", 12))).size)
        // The days of a statement that says no others are its period; one without any may be for all.
        fun xml(key: String, day: Int, period: ClosedRange<LocalDate>?) = daily(key, day).copy(format = StatementFormat.CAMT053, covers = null, period = period)
        val first = xml("x", 12, LocalDate.of(2026, 12, 10)..LocalDate.of(2026, 12, 12))
        fun repeatsWith(period: ClosedRange<LocalDate>?) = EmailBatch.repeats(listOf(first, xml("y", 13, period))).size
        assertEquals(listOf(0, 1, 1), listOf(LocalDate.of(2026, 12, 13)..LocalDate.of(2026, 12, 13), december, null).map(::repeatsWith))
    }

    @Test
    fun `statements of two bank accounts never have the same payment, also when both are one account in Firefly III`() {
        fun PlannedFile.on(number: String?) = copy(accountNumber = AccountNumbers.normalize(number))
        fun repeats(format: StatementFormat, first: String?, second: String?): Int {
            val a = numbered("a", listOf("-10", 1, 10, "Kiosek")).on(first)
            val b = numbered("b", listOf("-10", 2, 10, "Kiosek")).of(format).on(second)
            return EmailBatch.repeats(listOf(a, b)).size
        }
        for (format in listOf(StatementFormat.GPC, StatementFormat.CAMT053)) {
            assertEquals(0, repeats(format, "283746519", "555555555"))
            // Without the code of the bank, or without a number, it may be the same account.
            for (number in listOf("283746519/0300", null, "SK31 1200 0000 1987 4263 7541")) assertEquals(1, repeats(format, "283746519", number))
        }
        // A number some banks give is not even unique among their accounts.
        fun entry(key: String, number: String) = file(key, "1", row(0, "-10", id = "1").weak()).of(StatementFormat.CAMT053).on(number)
        val three = listOf(entry("a", "283746519"), entry("b", "555555555"), entry("c", "555555555"))
        assertEquals(mapOf(id("c") to id("b")), EmailBatch.repeats(three))
        // Without any id the text and the day are not enough either.
        fun plain(key: String, number: String) = file(key, "1", row(0, "-10", id = null)).on(number)
        assertEquals(0, EmailBatch.repeats(listOf(plain("a", "283746519"), plain("b", "555555555"))).size)
        assertEquals(1, EmailBatch.repeats(listOf(plain("a", "283746519"), plain("b", "283746519"))).size)
    }

    @Test
    fun `daily and monthly statements agree also when another format or the other account has the payments`() {
        val (one, two) = listOf(assetAccount("1", "a"), assetAccount("2", "b"))
        fun sent(key: String, account: String, amount: String, other: Account, format: StatementFormat, vararg days: Int) = file(
            key, account,
            *days.mapIndexed { i, day -> row(i, amount, id = "$account:${key.length + i}", date = "2026-12-$day", transferTo = other).weak() }.toTypedArray(),
        ).of(format)
        // Two transfers of 500 Kč, two days apart.
        val all = listOf(
            sent("d", "1", "-500", two, StatementFormat.CAMT053, 10), sent("monthly", "1", "-500", two, StatementFormat.CAMT053, 10, 12),
            sent("gpc", "1", "-500", two, StatementFormat.GPC, 10, 12), sent("other", "2", "500", one, StatementFormat.GPC, 10, 12),
        )
        for (order in listOf(listOf(0, 1, 2, 3), listOf(3, 0, 1, 2), listOf(2, 0, 1, 3), listOf(1, 3, 0, 2))) {
            val files = order.map { all[it] }
            assertEquals(2, files.sumOf { it.rows!!.size } - EmailBatch.repeats(files).size)
            val shown = EmailBatch.shown(files)
            val done = files.map { f -> f.copy(rows = shown[f.key]?.map { if (it.batchDuplicate) it else it.copy(duplicate = written) }) }
            assertEquals(4, EmailBatch.processed(files.map { it.messageKey }, done, EmailBatch.repeats(files)).size)
        }
    }

    @Test
    fun `document numbers that start again in every statement do not hide payments`() {
        val days = (1..3).map { file("d$it", "1", row(0, "-65", id = "283746519:1", date = "2026-12-0$it").weak()).of(StatementFormat.GPC) }
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(days))
        assertEquals(1, EmailBatch.repeats(days + days[0].copy(key = "again")).size)
    }

    private fun ImportRow.abroad(amount: String) = copy(row = row.copy(foreignAmount = BigDecimal(amount), foreignCurrency = "EUR"))

    private fun ImportRow.boughtOn(day: Int?) = copy(row = row.copy(valueDate = day?.let { LocalDate.of(2026, 12, it) }))

    @Test
    fun `an e-mail that names only the amount abroad is its statement row, never one of that number in another currency`() {
        val card = row(0, "-10", date = "2026-12-14", cardTime = "08:00:00").copyDescription("Trattoria Mare")
            .let { it.copy(row = it.row.copy(currency = "EUR")) }
        val mail = file("mail", "1", card)
        val crowns = row(0, "-10", id = "A", date = "2026-12-15")
        val booked = row(1, "-252.30", id = "B", date = "2026-12-16").abroad("10.00").copyDescription("TRATTORIA MARE ROMA")
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(listOf(mail, file("st", "1", crowns))))
        val files = listOf(mail, file("st", "1", crowns, booked))
        assertEquals(mapOf(id("mail") to id("st", 1)), EmailBatch.repeats(files))
        assertTrue(EmailBatch.shown(files).getValue("mail").single().let { it.maybeRepeat && it.canTakeOver && !it.selected })
        // Not one booked before the purchase, or for a purchase of another day.
        fun on(day: Int, bought: Int? = null) =
            EmailBatch.repeats(listOf(mail, file("st", "1", booked.boughtOn(bought).let { it.copy(row = it.row.copy(date = LocalDate.of(2026, 12, day))) }))).size
        assertEquals(listOf(0, 0, 1, 1), listOf(on(13), on(16, bought = 15), on(16, bought = 14), on(16, bought = 16)))
        // Without that day the same shop has to tell it.
        val other = booked.copyDescription("Hotel Roma")
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(listOf(mail, file("st", "1", other))))
        assertEquals(1, EmailBatch.repeats(listOf(mail, file("st", "1", other.boughtOn(14)))).size)
    }

    @Test
    fun `a card payment abroad is known by both amounts also when the bank gives the purchase another day`() {
        val mail = file("mail", "1", row(0, "-309.38", date = "2026-12-14", cardTime = "08:00:00").abroad("12.50"))
        fun on(bought: Int) = EmailBatch.repeats(listOf(mail, file("st", "1", row(0, "-312.15", date = "2026-12-17").abroad("12.5").boughtOn(bought)))).size
        assertEquals(listOf(0, 1, 1, 1, 1, 1), listOf(11, 12, 13, 14, 15, 16).map(::on))
    }

    @Test
    fun `a card payment abroad is its statement row although the bank booked another amount`() {
        val card = row(0, "-309.38", date = "2026-12-14", cardTime = "08:00:00").abroad("12.5")
        val booked = row(0, "-312.15", date = "2026-12-16").abroad("12.50")
        val files = listOf(file("mail", "1", card), file("st", "1", booked))
        assertEquals(mapOf(id("mail") to id("st")), EmailBatch.repeats(files))
        assertTrue(EmailBatch.shown(files).getValue("mail").single().let { it.maybeRepeat && it.canTakeOver })
        // The user may choose the card payment instead, or both.
        assertEquals(mapOf(id("st") to id("mail")), EmailBatch.repeats(files, setOf(id("mail"))))
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(files, setOf(id("mail"), id("st"))))
        val other = file("st", "1", booked.abroad("13"))
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(listOf(file("mail", "1", card), other)))
    }

    @Test
    fun `both sides of a transfer between currencies are one transaction`() {
        fun ImportRow.into(currency: String, foreign: String, foreignCurrency: String) =
            copy(row = row.copy(currency = currency, foreignAmount = BigDecimal(foreign), foreignCurrency = foreignCurrency))
        val out = row(0, "-2500", id = "OUT", transferTo = assetAccount("2", "b")).into("CZK", "100", "EUR")
        val into = row(0, "100", id = "IN", transferTo = assetAccount("1", "a")).into("EUR", "2500", "CZK")
        assertEquals(mapOf(id("b") to id("a")), EmailBatch.repeats(listOf(file("a", "1", out), file("b", "2", into))))
        val another = into.into("EUR", "2600", "CZK").let { it.copy(row = it.row.copy(amount = BigDecimal("104"))) }
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(listOf(file("a", "1", out), file("b", "2", another))))
    }

    /** Planned one by one, four card payments of 65 Kč all find the only one in Firefly III. */
    @Test
    fun `a stored transaction stands for one payment of the whole sync`() {
        val lunch = stored("lunch", TransactionType.WITHDRAWAL, "2026-12-15", "65")
        fun mail(day: Int, vararg near: Pair<TransactionGroup, Double>) = file(
            "m$day", "1",
            row(0, "-65", date = "2026-12-$day", cardTime = "12:0${day - 14}:00", duplicate = Duplicate(near[0].first, DuplicateReason.AMOUNT_DATE))
                .copy(candidates = near.map { Candidate(it.first, it.second) }),
        )
        val mails = listOf(mail(16, lunch to 1.0), mail(15, lunch to 0.0), mail(17, lunch to 2.0))
        val settled = EmailBatch.settle(mails).map { it.rows!!.single() }
        assertEquals(listOf(null, "lunch", null), settled.map { it.duplicate?.group?.id })
        assertEquals(listOf(true, false, true), settled.map { it.selected })
        // New all the same, but the user has yet to say which loan it pays off.
        val unsure = mails[0].copy(rows = mails[0].rows?.map { it.copy(isUnsureLiability = true) })
        assertEquals(listOf(false, false, true), EmailBatch.settle(listOf(unsure) + mails.drop(1)).map { it.rows!!.single().selected })
        // With another one stored, the second closest payment gets it.
        val second = stored("second", TransactionType.WITHDRAWAL, "2026-12-16", "65")
        val two = listOf(mail(15, lunch to 0.0, second to 1.0), mail(15, lunch to 0.0, second to 1.0).copy(key = "other", rows = mail(17, lunch to 0.0, second to 1.0).rows))
        assertEquals(setOf("lunch", "second"), EmailBatch.settle(two).map { it.rows!!.single().duplicate?.group?.id }.toSet())
        // The statement row of the same payment shares it.
        val booked = file("st", "1", row(0, "-65", date = "2026-12-15", duplicate = Duplicate(lunch, DuplicateReason.EXTERNAL_ID)))
        assertEquals(listOf(mails[1], booked), EmailBatch.settle(listOf(mails[1], booked)))
        val withStatement = EmailBatch.settle(listOf(booked) + mails).map { it.rows!!.single().duplicate?.group?.id }
        assertEquals(listOf("lunch", null, "lunch", null), withStatement)
    }

    // ---- A stored transaction that does not fit every row of a payment ----

    private fun group(id: String, bankId: String? = null, stamp: String? = null, day: Int = 16) = stored(
        id, TransactionType.WITHDRAWAL, "2026-12-$day", "149", externalId = bankId, notes = stamp?.let { "Autorizace $it" },
    )

    private fun ImportRow.found(group: TransactionGroup, distance: Double = 0.0) =
        copy(duplicate = Duplicate(group, DuplicateReason.AMOUNT_DATE), candidates = listOf(Candidate(group, distance)), selected = false)

    private fun ImportRow.near(group: TransactionGroup) = copy(nearMatch = group, plannedNearMatch = group, selected = false)

    private fun ImportRow.known(group: TransactionGroup) = copy(duplicate = Duplicate(group, DuplicateReason.EXTERNAL_ID), selected = false)

    private fun mail(key: String, day: Int, time: String = "12:00:00", change: ImportRow.() -> ImportRow = { this }) =
        file(key, "1", row(0, "-149", id = null, date = "2026-12-$day").let { it.copy(row = it.row.copy(cardStamp = "$day.12.2026 $time")) }.change(), message = key)

    private fun booked(key: String, day: Int, bankId: String, change: ImportRow.() -> ImportRow = { this }) =
        file(key, "1", row(0, "-149", id = bankId, date = "2026-12-$day").change(), message = key)

    /** The stored transaction, the similar one and the tick of each file's row. */
    private fun state(files: List<PlannedFile>) =
        files.associate { f -> f.key to f.rows!!.single().let { listOf(it.duplicate?.group?.id, it.nearMatch?.id, it.selected) } }

    private fun acknowledged(files: List<PlannedFile>) = EmailBatch.processed(files.map { it.messageKey }, files, EmailBatch.repeats(files))

    @Test
    fun `a transaction with another bank id than the statement row is left to the user`() {
        val first = group("first", bankId = "BANK-A")
        val pair = listOf(mail("m16", 16) { found(first) }, booked("s16", 16, "BANK-C") { near(first) })
        val files = EmailBatch.settle(pair)
        val asked = listOf(null, "first", false)
        assertEquals(mapOf("m16" to asked, "s16" to asked), state(files))
        assertEquals(emptyList<String>(), acknowledged(files))
        // Refused by the closest payment, it does not go to a later one unasked.
        assertEquals(asked, state(EmailBatch.settle(pair + mail("m18", 18) { found(first, 2.0) }))["m18"])
    }

    @Test
    fun `a transaction is not given to a transfer imported from the statement of the other account`() {
        val imported = Duplicate(group("transfer"), DuplicateReason.IMPORTED)
        val other = file("other", "2", row(0, "149", id = "IN", date = "2026-12-16", transferTo = assetAccount("1", "a"), duplicate = imported))
        // Written by hand for the purchase of the day before.
        val written = group("written")
        val transfer = row(0, "-149", id = "OUT", date = "2026-12-16", transferTo = assetAccount("2", "b")).found(written)
        val files = EmailBatch.settle(listOf(other, file("own", "1", transfer), booked("s15", 15, "BANK-B") { found(written, 1.0) }))
        assertEquals(listOf("written", null, false), state(files)["s15"])
    }

    @Test
    fun `a transaction is never two payments, also when a transfer only looks like the side of a stored one`() {
        // That one was three days ago; the transfer of today and a purchase have one written transaction between them.
        val stored = Duplicate(group("transfer", bankId = "IN"), DuplicateReason.EXTERNAL_ID)
        val other = file("other", "2", row(0, "149", id = "IN", date = "2026-12-13", transferTo = assetAccount("1", "a"), duplicate = stored), message = "other")
        val written = group("written")
        val transfer = row(0, "-149", id = "OUT", date = "2026-12-16", transferTo = assetAccount("2", "b")).found(written)
        val files = EmailBatch.settle(listOf(other, file("own", "1", transfer, message = "own"), booked("s16", 16, "BANK-B") { found(written) }))
        assertEquals(listOf(null, "transfer", false) to listOf("written", null, false), state(files).let { it["own"] to it["s16"] })
        assertEquals(listOf("other", "s16"), acknowledged(files))
        assertEquals(files, EmailBatch.settle(files))
    }

    @Test
    fun `a transaction stays with the payment nobody else claims it for, although that one looks like an earlier stored one`() {
        // A coffee of the 14th is stored from its statement, the equal one of the 16th was written by hand before its e-mail came.
        val statement = booked("s14", 14, "BANK-A") { known(group("first", bankId = "BANK-A", day = 14)) }
        val written = group("written")
        val files = EmailBatch.settle(listOf(statement, mail("m16", 16) { found(written) }))
        assertEquals(listOf("written", null, false), state(files)["m16"])
        assertEquals(listOf("s14", "m16"), acknowledged(files))
        // Of two such e-mails, each resembling a stored coffee of its own, the closer one has it.
        val another = booked("t14", 14, "BANK-B") { known(group("second", bankId = "BANK-B", day = 14)) }
        val later = mail("m17", 17) { found(written, 1.0) }
        val both = EmailBatch.settle(listOf(statement, another, later, mail("m16", 16) { found(written) }))
        assertEquals(listOf(null, "second", false) to listOf("written", null, false), state(both).let { it["m17"] to it["m16"] })
        assertEquals(both, EmailBatch.settle(both))
        // Nor does one that resembles no stored coffee take it from the closer one: it is new.
        val next = EmailBatch.settle(listOf(statement, mail("m16", 16) { found(written) }, later))
        assertEquals(listOf("written", null, false) to listOf(null, null, true), state(next).let { it["m16"] to it["m17"] })
    }

    @Test
    fun `two equal card payments of one day find both transactions stored from their statement`() {
        val (first, second) = listOf(group("first", bankId = "BANK-A"), group("second", bankId = "BANK-B"))
        // Each e-mail is planned on its own and finds the first one.
        val candidates = listOf(first, second).map { Candidate(it, 0.0) }
        val files = EmailBatch.settle(
            listOf(
                booked("s1", 16, "BANK-A") { known(first) }, booked("s2", 16, "BANK-B") { known(second) },
                mail("m1", 16, "08:00:00") { found(first).copy(candidates = candidates) },
                mail("m2", 16, "15:00:00") { found(first).copy(candidates = candidates) },
            ),
        )
        assertEquals(listOf("first", null, false) to listOf("second", null, false), state(files).let { it["m1"] to it["m2"] })
        assertEquals(listOf("s1", "s2", "m1", "m2"), acknowledged(files))
    }

    @Test
    fun `a card payment authorised at another time than the stored one is new`() {
        // Yesterday's lunch is stored from its e-mail; today its statement comes with the e-mail of another lunch.
        val lunch = group("lunch", stamp = "15.12.2026 12:00:00")
        val files = EmailBatch.settle(listOf(mail("m16", 16), booked("s16", 16, "BANK-A") { found(lunch, 1.0) }))
        assertEquals(mapOf("m16" to listOf(null, null, true), "s16" to listOf("lunch", null, false)), state(files))
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(files))
        assertEquals(listOf("s16"), acknowledged(files))
    }

    @Test
    fun `a transaction goes to one of several statement rows, the other payments are new`() {
        val first = group("first", stamp = "14.12.2026 12:00:00")
        val files = EmailBatch.settle(
            listOf(mail("m16", 16), mail("m17", 17), booked("s16", 16, "BANK-C") { found(first, 2.0) }, booked("s17", 17, "BANK-D") { found(first, 3.0) }),
        )
        val new = listOf(null, null, true)
        assertEquals(mapOf("m16" to new, "m17" to new, "s16" to listOf("first", null, false), "s17" to new), state(files))
        // Three payments, three transactions: the stored one and one for each card payment.
        assertEquals(mapOf(id("m17") to id("s17")), EmailBatch.repeats(files))
    }

    @Test
    fun `the order in which the files are planned does not matter`() {
        val first = group("first", stamp = "10.12.2026 12:00:00")
        val files = listOf(booked("s13", 13, "BANK-A") { found(first) }, mail("m14", 14), booked("s15", 15, "BANK-B"))
        assertInAnyOrder(files, mapOf("s13" to listOf("first", null, false), "m14" to listOf(null, null, true), "s15" to listOf(null, null, true)))
        // The purchase of the 13th is stored from its statement; the equal one of the next day is closer to it and new.
        val stored = group("stored", bankId = "T-1", day = 14)
        val mails = listOf(mail("m13", 13) { found(stored, 1.0) }, mail("m14", 14) { found(stored) }, booked("s14", 14, "T-1") { known(stored).boughtOn(13) })
        val shared = listOf("stored", null, false)
        assertInAnyOrder(mails, mapOf("m13" to shared, "m14" to listOf(null, null, true), "s14" to shared))
        // One that resembles a stored payment only together with others is as planned again once they turn out to be other ones.
        val alone = listOf(
            mail("m16", 16), booked("s17", 17, "BANK-C") { found(group("first", bankId = "BANK-X", day = 17)) },
            booked("s16", 16, "BANK-D") { known(group("second", bankId = "BANK-D", day = 15)) },
        )
        assertInAnyOrder(alone, state(EmailBatch.settle(alone)))
    }

    /** Settles [files] after each one that is planned, as the review does, in every order. */
    private fun assertInAnyOrder(files: List<PlannedFile>, expected: Map<String, List<Any?>>) {
        for (order in listOf(listOf(0, 1, 2), listOf(0, 2, 1), listOf(1, 0, 2), listOf(1, 2, 0), listOf(2, 0, 1), listOf(2, 1, 0))) {
            var shown = files.map { it.copy(rows = null) }
            for (i in order) shown = EmailBatch.settle(shown.mapIndexed { j, f -> if (i == j) f.copy(rows = files[i].rows) else f })
            assertEquals(expected, state(shown), "$order")
        }
    }

    @Test
    fun `the rows of its own payment still share a transaction`() {
        val first = group("first", stamp = "16.12.2026 12:00:00")
        val files = EmailBatch.settle(listOf(mail("m16", 16) { found(first, -1.0) }, booked("s16", 16, "BANK-C") { found(first) }))
        val shared = listOf("first", null, false)
        assertEquals(mapOf("m16" to shared, "s16" to shared), state(files))
        assertEquals(listOf("m16", "s16"), acknowledged(files))
    }

    @Test
    fun `an e-mail is processed only when every row of every file is in Firefly III`() {
        val files = listOf(
            file("a", "1", row(0, "-1", duplicate = written), row(1, "-2", duplicate = found), message = "m1"),
            file("b", "1", row(0, "-1", duplicate = written), row(1, "-3"), message = "m2"),
            file("c", null, message = "m3", failed = true),
            file("d", "1", row(0, "-4", duplicate = written), message = "m4"),
            file("e", null, row(0, "-5"), message = "m4"),
            file("f", "1", row(0, "-1"), message = "m6"),
        )
        val repeats = mapOf(id("f") to id("a"))
        assertEquals(listOf("m1", "m6"), EmailBatch.processed(listOf("m1", "m2", "m3", "m4", "m5", "m6"), files, repeats))
    }
}
