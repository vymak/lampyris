package cz.vymak.lampyris.statements

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.charset.Charset
import java.time.LocalDate

/** Sample statements shared with the Lampyris web app's tests (every name, number and id is made up). */
internal object StatementFixtures {
    fun bytes(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/fixtures/statements/$name")) { name }.use { it.readBytes() }

    fun text(name: String): String =
        String(bytes(name), if ("cp1250" in name) Charset.forName("windows-1250") else Charsets.UTF_8)
}

class StatementParserTest {

    private val kb = StatementFixtures.text("kb.csv")
    private val csob = StatementFixtures.text("csob_cp1250.csv")
    private val camt = StatementFixtures.text("camt053.xml")
    private val gpc = StatementFixtures.text("statement_cp1250.gpc")
    private val extended = StatementFixtures.text("csob_extended_cp1250.gpc")

    private fun amounts(statement: ParsedStatement) = statement.rows.map { it.amount.fixed() }

    private fun failure(text: String): StatementException = assertThrows { StatementParser.parse(text) }

    private fun withLine(text: String, index: Int, change: (String) -> String) =
        text.split("\r\n").mapIndexed { i, line -> if (i == index) change(line) else line }.joinToString("\r\n")

    /** [value] written over [line] from the 1-based position [from]. */
    private fun put(line: String, from: Int, value: String) =
        line.replaceRange(from - 1, from - 1 + value.length, value)

    /** A single inch mark must not swallow the payments behind it. */
    @Test
    fun `a quote inside a CSV field is text, one that is never closed stops the import`() {
        val header = "číslo účtu;datum zaúčtování;částka;měna;zpráva"
        fun csv(vararg messages: String) =
            messages.withIndex().joinToString("\n", prefix = "$header\n") { (i, m) -> "123456789/0300;0${i + 1}.12.2026;-${i + 1}00;CZK;$m" }
        val rows = StatementParser.parse(csv("a", "monitor 24\" LG", "\"b; \"\"c\"\"\"", "d").toByteArray()).statement.rows
        assertEquals(listOf("-100", "-200", "-300", "-400"), rows.map { it.amount.toPlainString() })
        val error = assertThrows<StatementException> { StatementParser.parse(csv("a", "\"b", "c").toByteArray()) }
        assertEquals(StatementException.Code.MALFORMED, error.code)
        assertTrue(error.detail!!.contains("3"), error.detail)
    }

    @Test
    fun `KB CSV gives the account, the period and the rows`() {
        val statement = StatementParser.parse(kb)
        assertEquals(StatementFormat.KB_CSV, statement.format)
        assertEquals("123456789/0100", statement.accountNumber)
        assertEquals("CZ6501000000000123456789", statement.iban)
        assertEquals(LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 10), statement.start to statement.end)
        assertEquals(listOf("-459.90", "45210.00", "-5000.00", "-312.15"), amounts(statement))
        val (card, salary, transfer, foreign) = statement.rows
        assertEquals(LocalDate.of(2026, 12, 1), card.valueDate)
        assertEquals("ROHLIK.CZ PRAHA", card.description)
        assertEquals("KB-0001", card.externalId)
        assertEquals("Platba kartou", card.notes)
        assertNull(card.foreignAmount)
        assertEquals("19-2000145399/0800", salary.counterpartyAccount)
        assertEquals("Příchozí úhrada | VS:202611", salary.notes)
        assertEquals("283746519/0300", transfer.counterpartyAccount)
        assertEquals("BOOKSHOP; \"LONDON\"", foreign.description)
        assertEquals("12.50" to "EUR", foreign.foreignAmount?.fixed() to foreign.foreignCurrency)
    }

    @Test
    fun `a Windows-1250 file and a BOM read the same as plain UTF-8`() {
        val utf8 = StatementParser.parse(kb.toByteArray())
        val cp1250 = StatementParser.parse(kb.toByteArray(Charset.forName("windows-1250")))
        assertEquals("UTF-8" to "Windows-1250", utf8.encoding to cp1250.encoding)
        assertEquals(utf8.statement, cp1250.statement)
        assertEquals(utf8.statement, StatementParser.parse(("\ufeff" + kb).toByteArray()).statement)
        val declared = camt.replace("encoding=\"UTF-8\"", "encoding=\"windows-1250\"")
        assertEquals("Windows-1250", StatementParser.parse(declared.toByteArray(Charset.forName("windows-1250"))).encoding)
    }

    @Test
    fun `CSOB CSV gives card places, transfers and symbols`() {
        val statement = StatementParser.parse(csob)
        assertEquals(StatementFormat.CSOB_CSV, statement.format)
        assertEquals("283746519/0300", statement.accountNumber)
        val (card, incoming, order) = statement.rows
        assertEquals("Lékárna U Zlatého hada", card.description)
        assertEquals(LocalDate.of(2026, 12, 1), card.valueDate)
        assertEquals("Platba kartou | Místo: Lékárna U Zlatého hada, Částka: 1249,00 CZK 01.12.2026", card.notes)
        assertEquals("123456789/0100" to "NOVAK JAN", incoming.counterpartyAccount to incoming.description)
        assertEquals("2001234567/2010" to "Trvalý příkaz | VS:7788990011", order.counterpartyAccount to order.notes)
    }

    @Test
    fun `camt 053 gives the booked entries of every statement and splits a batch`() {
        val statement = StatementParser.parse(camt)
        assertEquals("CZ9203000000000283746519", statement.iban)
        assertEquals("283746519/0300", statement.accountNumber)
        assertEquals("38412.55", statement.closingBalance?.fixed())
        assertEquals(1, statement.skippedPending)
        assertEquals(
            listOf("261202-0001", "261205-0002", "261207-0004-A", "261207-0004-B", "261209-0003"),
            statement.rows.map { it.externalId },
        )
        assertEquals(listOf("-1249.00", "5000.00", "-150.00", "-350.00", "-899.00"), amounts(statement))
        assertEquals("Příchozí úhrada | Na spoření", statement.rows[1].notes)
        assertEquals("1234567890/0800", statement.rows[2].counterpartyAccount)
        assertEquals("Hromadná platba | Příspěvek <prosinec>", statement.rows[2].notes)
        assertEquals("Trvalý příkaz | E2E:VS7788990011", statement.rows[4].notes)
    }

    @Test
    fun `camt 053 of an older version has the party name and the status elsewhere`() {
        val xml = """<?xml version="1.0"?>
            <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02"><BkToCstmrStmt><Stmt>
            <Acct><Id><Othr><Id>283746519/0300</Id></Othr></Id><Ccy>CZK</Ccy></Acct>
            <Ntry><Amt Ccy="CZK">312.15</Amt><CdtDbtInd>DBIT</CdtDbtInd><Sts>BOOK</Sts>
            <BookgDt><DtTm>2026-12-08T10:12:00</DtTm></BookgDt><AcctSvcrRef>X-1</AcctSvcrRef><NtryDtls><TxDtls>
            <AmtDtls><InstdAmt><Amt Ccy="EUR">12.50</Amt></InstdAmt></AmtDtls>
            <RltdPties><Cdtr><Nm>Bookshop Ltd</Nm></Cdtr>
            <CdtrAcct><Id><Othr><Id>2001234567</Id></Othr></Id></CdtrAcct></RltdPties>
            <RltdAgts><CdtrAgt><FinInstnId><ClrSysMmbId><MmbId>2010</MmbId></ClrSysMmbId></FinInstnId></CdtrAgt></RltdAgts>
            <RmtInf><Ustrd>Order 1</Ustrd><Ustrd>and 2</Ustrd></RmtInf></TxDtls></NtryDtls></Ntry>
            </Stmt></BkToCstmrStmt></Document>"""
        val row = StatementParser.parse(xml).rows.single()
        assertEquals(LocalDate.of(2026, 12, 8), row.date)
        assertEquals("Bookshop Ltd" to "2001234567/2010", row.counterpartyName to row.counterpartyAccount)
        assertEquals("12.50" to "EUR", row.foreignAmount?.fixed() to row.foreignCurrency)
        assertEquals("Order 1 and 2", row.notes)
    }

    @Test
    fun `GPC gives two statements with symbols, a reversal and messages`() {
        val statement = StatementParser.parse(gpc)
        assertEquals("283746519", statement.accountNumber)
        assertEquals("38073.55", statement.closingBalance?.fixed())
        assertEquals(listOf("-1249.00", "5000.00", "120.00", "-899.00", "-50.00", "-10.00"), amounts(statement))
        // The same document number twice in one file stays unique.
        assertEquals(listOf("283746519:1005", "283746519:1005#2"), statement.rows.takeLast(2).map { it.externalId })
        val (card, incoming, reversal, order) = statement.rows
        assertEquals("Platba kartou 01.12.2026", card.notes)
        assertEquals("VS:202612 | Na spoření", incoming.notes)
        assertEquals("Storno | Vrácení platby obj. 55821", reversal.notes)
        assertEquals("VS:7788990011 | KS:308" to "2001234567/2010", order.notes to order.counterpartyAccount)
    }

    @Test
    fun `GPC says its days, whatever the value dates of its rows are`() {
        /** One card payment: the day of the old balance, of the statement, the value date and the booking date (DDMMYY). */
        fun covers(opened: String, closed: String, value: String, booked: String = "000000"): String {
            val amount = "00000000001000"
            val header = "0740000000283746519${"".padEnd(20)}$opened$amount+${"".padEnd(14, '0')}+$amount-${"".padEnd(14, '0')}+001$closed"
            val item = "0750000000283746519${"".padEnd(16, '0')}0000000000001" + "0000000010001" + "".padEnd(30, '0') + value +
                "Kiosek".padEnd(20) + "00203" + booked
            val statement = StatementParser.parse("$header\r\n$item\r\n")
            return "${statement.start}..${statement.end} for ${statement.covers}"
        }
        // A payment of Saturday in the statement of Monday, from a bank that gives no booking date.
        assertEquals("2026-12-12..2026-12-14 for 2026-12-14..2026-12-14", covers("131226", "141226", value = "121226"))
        assertEquals("2026-12-12..2026-12-14 for null", covers("000000", "141226", value = "121226"))
        assertEquals("2026-12-12..2026-12-14 for null", covers("999999", "141226", value = "121226"))
        assertEquals("2026-12-03..2026-12-31 for 2026-12-03..2026-12-31", covers("000000", "311226", value = "011226", booked = "031226"))
        // The bookings are inside it too, for a bank that puts its first day in the place of the day before.
        assertEquals("2026-12-01..2026-12-31 for 2026-12-01..2026-12-31", covers("011226", "311226", value = "011226", booked = "011226"))
        assertEquals("2026-12-14..2026-12-14 for 2026-12-14..2026-12-14", covers("141226", "141226", value = "121226", booked = "141226"))
    }

    @Test
    fun `GPC as CSOB exports it`() {
        val rows = StatementParser.parse(extended).rows
        assertEquals(
            listOf("Jan Novák", "PIXELMILL S.R.O.", "QR", "POJISTNE - NOVAK", "ZDRAVOTNI - NOVAK JAN", "KRATOCHVILOVA ANNA"),
            rows.map { it.description },
        )
        // The name field holds the cut payment type when there is no counterparty.
        assertEquals(listOf(null, null, null), rows.subList(2, 5).map { it.counterpartyName })
        assertEquals("4400000000000000SBBIZA4711", rows[3].externalId)
        assertEquals(
            "Příchozí úhrada | Příkaz k úhradě z 2400111008 | VS:202611 | Faktura 202611",
            rows[1].notes,
        )
        assertEquals("Odchozí úhrada okamžitá", rows[0].notes)
    }

    @Test
    fun `a card payment text gives the merchant, the day and the foreign amount`() {
        val row = StatementParser.parse(StatementFixtures.text("card.gpc")).rows.single()
        assertEquals("HOSTING HOSTING.TEST", row.description)
        assertEquals(LocalDate.of(2026, 12, 14) to LocalDate.of(2026, 12, 10), row.date to row.valueDate)
        assertEquals("8.20" to "USD", row.foreignAmount?.fixed() to row.foreignCurrency)
        // GPC may cut the text inside the currency or the date.
        val cut = CsobCardMessage.payment("Misto: HOSTING HOSTING.TEST Castka: 8.2 U SD 10.12.20 26", "CZK")
        assertEquals(LocalDate.of(2026, 12, 10) to "USD", cut?.valueDate to cut?.foreignCurrency)
        assertNull(CsobCardMessage.payment("Nájem 12/2026", "CZK"))
    }

    @Test
    fun `a GPC file that differs stops with the line and the reason`() {
        assertEquals("Řádek 3: neznámý typ záznamu „099“", failure(gpc.replaceFirst("\r\n078", "\r\n099")).detail)
        assertEquals(
            "Řádek 2: pole „částka“ má neplatnou hodnotu „00000012A900“",
            failure(withLine(gpc, 1) { put(it, 49, "00000012A900") }).detail,
        )
        assertEquals(
            "Řádek 2: neznámý kód účtování „3“ (očekáváno 1, 2, 4 nebo 5)",
            failure(withLine(gpc, 1) { put(it, 61, "3") }).detail,
        )
        assertTrue(failure(withLine(gpc, 1) { put(it, 123, "311126") }).detail!!.startsWith("Řádek 2: pole „datum zaúčtování“"))
        assertEquals("Řádek 1: záznam má 129 znaků; povoleno je nejvýš 128", failure(withLine(gpc, 0) { it + "X" }).detail)
        assertEquals(
            "Řádek 2: účet 0000009999999999 se liší od účtu výpisu 0000000283746519",
            failure(withLine(gpc, 1) { put(it, 4, "0000009999999999") }).detail,
        )
        assertEquals(
            "Řádek 1: výpis č. 23: výdaje položek 10251.00 ≠ debetní obrat 10252.00 nebo příjmy položek 19350.00 ≠ kreditní obrat 19350.00",
            failure(withLine(extended, 0) { put(it, 76, "00000001025200") }).detail,
        )
        // A misread sign no longer leads from the old balance to the new one.
        assertTrue(failure(withLine(gpc, 1) { put(it, 61, "2") }).detail!!.contains("nedávají konečný zůstatek"))
    }

    @Test
    fun `CSV and camt 053 stop at what cannot be read`() {
        assertEquals(
            "Řádek 8: sloupec „Castka“ má neplatnou hodnotu „abc“",
            failure(kb.replace("-459,90;-459,90", "abc;-459,90")).detail,
        )
        assertEquals("Řádek 7: chybí sloupec „castka“", failure(kb.replace(";Castka;", ";Suma;")).detail)
        assertEquals(
            "Řádek 3: účet 111111111/0300 se liší od účtu výpisu 283746519/0300",
            failure(withLine(csob, 2) { it.replace("283746519/0300", "111111111/0300") }).detail,
        )
        assertEquals(
            "Položka 2: prvek CdtDbtInd má neplatnou hodnotu „XX“",
            failure(camt.replaceFirst("<CdtDbtInd>CRDT</CdtDbtInd><Sts>", "<CdtDbtInd>XX</CdtDbtInd><Sts>")).detail,
        )
        assertEquals(
            "Položka 3: části hromadné platby dávají -501.00, ale platba je -500.00",
            failure(camt.replace("<Amt Ccy=\"CZK\">350.00</Amt>", "<Amt Ccy=\"CZK\">351.00</Amt>")).detail,
        )
        assertTrue(failure(camt.replace(">38412.55<", ">38412.56<")).detail!!.contains("38412.56"))
    }

    @Test
    fun `unknown and empty files have their own codes`() {
        assertEquals(StatementException.Code.UNKNOWN_FORMAT, failure("a;b;c\n1;2;3\n").code)
        assertEquals(StatementException.Code.UNKNOWN_FORMAT, failure("<html><body>nope</body></html>").code)
        assertEquals(StatementException.Code.UNKNOWN_FORMAT, failure("").code)
        assertEquals(StatementException.Code.NO_ROWS, failure("Datum zauctovani;Datum provedeni;Castka\n").code)
        val cut = "<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:camt.053.001.08\"><BkToCstmrStmt>"
        assertEquals(StatementException.Code.MALFORMED, failure(cut).code)
        assertFalse(Gpc.matches(kb))
    }

    @Test
    fun `CSV fields keep separators, quotes and line breaks`() {
        val lines = CsvStatements.lines("a;\"b;c\";\"d \"\"e\"\"\"\r\n\"x\ny\";2\n\n")
        assertEquals(listOf(listOf("a", "b;c", "d \"e\""), listOf("x\ny", "2")), lines.map { it.cells })
    }

    @Test
    fun `XML reads prefixes, attributes, entities, CDATA and expands no DTD entity`() {
        val root = Xml.parse(
            "<?xml version=\"1.0\"?><!DOCTYPE d [<!ENTITY x \"boom\">]><!-- c -->" +
                "<a:Doc xmlns:a=\"x\"><a:B k=\"1 &amp; 2\">x &lt; y<![CDATA[ <z> ]]></a:B><C>&x;</C></a:Doc>",
        )
        assertEquals("Doc", root.name)
        assertEquals("1 & 2", root.children[0].attributes["k"])
        assertEquals("x < y <z>", root.textAt("B"))
        assertEquals("&x;", root.textAt("C"))
        assertThrows<XmlException> { Xml.parse("<a><b></a>") }
        assertThrows<XmlException> { Xml.parse("<a>".repeat(500)) }
    }

    // The same texts as in the web app (xml.test.ts): change both together.
    @Test
    fun `XML attributes in both kinds of quotes, with spaces around the equals sign, and nothing else`() {
        val el = Xml.parse("""<a:Amt Ccy="CZK" xmlns:a = 'urn:x' flag b=c note = "1 &lt; 2" d='x"y'>5</a:Amt>""")
        assertEquals("Amt", el.name)
        assertEquals(mapOf("Ccy" to "CZK", "a" to "urn:x", "note" to "1 < 2", "d" to "x\"y"), el.attributes)
        assertEquals("5", el.text)
        assertEquals(mapOf("x" to "1", "y" to "2"), Xml.parse("""<a x="1"y="2"/>""").attributes)
        // A quote that never ends is an unclosed tag, as before.
        assertThrows<XmlException> { Xml.parse("""<a x="1/>""") }
        assertEquals("&constructor;&nbsp;&#9999999;", Xml.parse("<a>&constructor;&nbsp;&#9999999;</a>").text)
    }

    @Test
    fun `XML made to stall or to fill the memory is read at once or refused`() {
        val started = System.nanoTime()
        assertEquals(emptyMap<String, String>(), Xml.parse("<a ${"b".repeat(1_000_000)}>x</a>").attributes)
        assertEquals("x", Xml.parse("<a ${"b = ".repeat(250_000)}>x</a>").text)
        assertThrows<XmlException> { Xml.parse("<r>${"<a/>".repeat(500_001)}</r>") }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
    }
}
