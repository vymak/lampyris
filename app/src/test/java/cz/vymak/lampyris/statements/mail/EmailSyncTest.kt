package cz.vymak.lampyris.statements.mail

import cz.vymak.lampyris.domain.ai.MailPayment
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.TransactionGroup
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
        assertEquals("monthly", MailRules.match(rules, "v@csob.cz", "MESICNI výpis")?.id)
        assertEquals("any", MailRules.match(rules, "v@csob.cz", "Denní výpis")?.id)
        assertNull(MailRules.match(rules, "v@fio.cz", "Výpis"))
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
    fun `document numbers that start again in every statement do not hide payments`() {
        val days = (1..3).map { file("d$it", "1", row(0, "-65", id = "283746519:1", date = "2026-12-0$it").weak()).of(StatementFormat.GPC) }
        assertEquals(emptyMap<RowId, RowId>(), EmailBatch.repeats(days))
        assertEquals(1, EmailBatch.repeats(days + days[0].copy(key = "again")).size)
    }

    @Test
    fun `a card payment abroad is its statement row although the bank booked another amount`() {
        fun ImportRow.abroad(amount: String) = copy(row = row.copy(foreignAmount = BigDecimal(amount), foreignCurrency = "EUR"))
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
