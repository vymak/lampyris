package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.RuleCandidate
import cz.vymak.lampyris.domain.ai.TransactionParseContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/** Pure logic of the phase 4 text features: names, Czech dates, amounts, validation, masking, rule grounding. */
class TextFeaturesLogicTest {

    private val today = LocalDate.of(2026, 12, 10) // Thursday

    private fun json(text: String): JsonObject = GeminiJson.parseToJsonElement(text).jsonObject

    // ---- NameChoices ----

    @Test
    fun `name choices clean the list, pick a mode and never emit an empty enum`() {
        val choices = NameChoices(listOf(" Jídlo ", "Jídlo", "", "—", "Bydlení\nnájem", "jídlo"))
        assertEquals(listOf("Jídlo", "Bydlení nájem", "jídlo"), choices.names)
        assertEquals(NameChoices.Mode.ENUM, choices.mode)
        assertEquals(" Jídlo ", choices.match("Jídlo"), "the caller's original string is returned")
        assertEquals("jídlo", choices.match("jídlo"), "exact match wins over case-insensitive")
        assertEquals(" Jídlo ", choices.match("JÍDLO"))
        assertNull(choices.match("—"))
        assertNull(choices.match("Zábava"))
        assertNull(choices.match(null))
        val enum = choices.scalarSchema("x")!!["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("Jídlo", "Bydlení nájem", "jídlo", "—"), enum)

        val none = NameChoices(listOf(" ", "—"))
        assertEquals(NameChoices.Mode.NONE, none.mode)
        assertNull(none.scalarSchema("x"))
        assertNull(none.listedInPrompt().scalarSchema("x"))

        val many = NameChoices((1..150).map { "K$it" })
        assertEquals(NameChoices.MAX_TOTAL, many.names.size)
        assertEquals(NameChoices.Mode.PROMPT_LIST, many.mode)
        assertNull(many.scalarSchema("x")!!["enum"])
        assertEquals(NameChoices.Mode.PROMPT_LIST, choices.listedInPrompt().mode)
        assertEquals(" Jídlo ", choices.listedInPrompt().match("Jídlo"))
    }

    // ---- Czech dates ----

    @Test
    fun `calendar labels for Thursday 2026-12-10`() {
        val calendar = RelativeDates.calendar(today).toMap()
        assertEquals(14, calendar.size)
        assertEquals(listOf("dnes", "ve čtvrtek"), calendar[today])
        assertEquals(listOf("včera", "ve středu"), calendar[LocalDate.of(2026, 12, 9)])
        assertEquals(listOf("předevčírem", "v úterý"), calendar[LocalDate.of(2026, 12, 8)])
        assertEquals(listOf("v pondělí"), calendar[LocalDate.of(2026, 12, 7)])
        assertEquals(listOf("v pátek", "minulý pátek"), calendar[LocalDate.of(2026, 12, 4)])
        assertEquals(listOf("minulý čtvrtek"), calendar[LocalDate.of(2026, 12, 3)])
        assertEquals(listOf("minulé pondělí"), calendar[LocalDate.of(2026, 11, 30)])
        assertEquals(emptyList<String>(), calendar[LocalDate.of(2026, 11, 27)])
    }

    @Test
    fun `date phrases are resolved deterministically`() {
        fun resolve(phrase: String?) = RelativeDates.resolve(phrase, today)
        assertEquals(today, resolve("dnes"))
        assertEquals(today, resolve("dneska ráno"))
        assertEquals(LocalDate.of(2026, 12, 9), resolve("včera večer"))
        assertEquals(LocalDate.of(2026, 12, 8), resolve("předevčírem"))
        assertEquals(LocalDate.of(2026, 12, 7), resolve("v pondělí"))
        assertEquals(LocalDate.of(2026, 12, 4), resolve("v pátek"))
        assertEquals(LocalDate.of(2026, 12, 4), resolve("minulý pátek"))
        assertEquals(LocalDate.of(2026, 12, 3), resolve("minulý čtvrtek"))
        assertEquals(today, resolve("ve čtvrtek"))
        assertEquals(LocalDate.of(2026, 11, 30), resolve("minulé pondělí"))
        assertEquals(LocalDate.of(2026, 12, 6), resolve("minulou neděli"))
        assertEquals(LocalDate.of(2026, 12, 5), resolve("5. 12."))
        assertEquals(LocalDate.of(2026, 12, 5), resolve("5.12."))
        assertEquals(LocalDate.of(2025, 12, 24), resolve("24. prosince"), "a future date without a year is last year's")
        assertEquals(LocalDate.of(2026, 3, 1), resolve("1. března"))
        assertEquals(LocalDate.of(2019, 3, 1), resolve("1. 3. 2019"))
        assertNull(resolve("pátého"), "an ordinal is not a weekday")
        assertNull(resolve("příští pátek"))
        assertNull(resolve("předminulý pátek"))
        assertNull(resolve("před týdnem"))
        assertNull(resolve("31. 2."), "an impossible date is left to the model")
        assertNull(resolve("v 10.30"), "a time is not a date")
        assertNull(resolve(null))
        assertNull(resolve(" "))
    }

    // ---- Amounts ----

    @Test
    fun `amount normaliser accepts Czech notation and rejects ambiguous or non-positive values`() {
        fun text(value: String) = TransactionTextParser.amountOrNull(JsonPrimitive(value))
        assertEquals(BigDecimal("1250"), text("1 250"))
        assertEquals(BigDecimal("1250.50"), text("1 250,50"))
        assertEquals(BigDecimal("1250"), text("1${' '}250"))
        assertEquals(BigDecimal("1250"), text("1250 Kč"))
        assertEquals(BigDecimal("1250"), text("1250 KČ"))
        assertEquals(BigDecimal("20"), text("20 eur"))
        assertEquals(BigDecimal("1250"), text("1250,-"))
        assertEquals(BigDecimal("12.5"), text("12,5"))
        assertEquals(BigDecimal("12.50"), text("12.50"))
        assertNull(text("1,250"), "three decimals are ambiguous")
        assertNull(text("1.234,50"))
        assertNull(text("-50"))
        assertNull(text("0"))
        assertNull(text("hodně"))
        assertEquals(BigDecimal("45000"), TransactionTextParser.amountOrNull(JsonPrimitive(45000)))
        assertEquals(BigDecimal("12.5"), TransactionTextParser.amountOrNull(JsonPrimitive(BigDecimal("12.5"))))
        assertNull(TransactionTextParser.amountOrNull(JsonPrimitive(BigDecimal("12.555"))))
        assertNull(TransactionTextParser.amountOrNull(JsonPrimitive(-3)))
    }

    @Test
    fun `money literals of the sentence ignore dates and times`() {
        fun amounts(sentence: String) = TransactionTextParser.sentenceAmounts(sentence).map { it.toPlainString() }
        assertEquals(listOf("1250"), amounts("včera benzín 1 250 z karty"))
        assertEquals(listOf("1250.50"), amounts("nákup 1 250,50 Kč"))
        assertEquals(listOf("300"), amounts("5. 12. v 12:30 oběd 300"))
        assertEquals(listOf("189"), amounts("24. prosince dárek 189"))
        assertEquals(emptyList<String>(), amounts("oběd za dvě stě"))
    }

    // ---- Sentence validation ----

    private val lists = TextEntryLists(
        accounts = NameChoices(listOf("ČSOB osobní", "Peněženka", "Spořicí účet")),
        categories = NameChoices(listOf("Jídlo", "Auto")),
        budgets = NameChoices(listOf("Jídlo")),
    )
    private val context = TransactionParseContext(
        today = today,
        accounts = listOf("ČSOB osobní", "Peněženka", "Spořicí účet"),
        categories = listOf("Jídlo", "Auto"),
        budgets = listOf("Jídlo"),
        defaultAccount = "ČSOB osobní",
        currencyCode = "CZK",
    )

    private fun parse(answer: String, sentence: String = "věta bez číslic", ctx: TransactionParseContext = context) =
        TransactionTextParser.toParsed(json(answer), sentence, lists, ctx)

    @Test
    fun `the resolver wins over a wrong model date and dates outside the window are dropped`() {
        val parsed = parse("""{"type":"withdrawal","amount":"189","date_phrase":"předevčírem","date":"2026-12-07","description":"Oběd","account":"Peněženka","category":"Jídlo","budget":"—","confidence":0.9}""")
        assertEquals(LocalDate.of(2026, 12, 8), parsed.date)
        assertEquals("Peněženka", parsed.sourceAccount)
        assertEquals(emptyList<String>(), parsed.warnings)

        val soon = parse(
            """{"type":"withdrawal","amount":"189","date_phrase":"příští pátek","date":"2027-01-09","description":"Oběd","account":"—"}""",
        )
        assertEquals(LocalDate.of(2027, 1, 9), soon.date, "up to 30 days ahead is accepted when the sentence says so")
        assertEquals("ČSOB osobní", soon.sourceAccount)
        assertEquals(listOf(TransactionTextParser.warningDefaultAccount("ČSOB osobní")), soon.warnings)

        val tomorrow = parse(
            """{"type":"withdrawal","amount":"189","date_phrase":null,"date":"2026-12-11","description":"Oběd","account":"Peněženka"}""",
            sentence = "zítra zaplatím oběd 189",
        )
        assertEquals(LocalDate.of(2026, 12, 11), tomorrow.date)
        assertEquals(emptyList<String>(), tomorrow.warnings)

        // "15.12 nákup" (no dot after the month, so the resolver does not read it): the model's future date is not
        // trusted without a future word; today is used with a warning.
        val unexplained = parse(
            """{"type":"withdrawal","amount":"845","date_phrase":"15.12","date":"2026-12-15","description":"Nákup","account":"Peněženka"}""",
            sentence = "15.12 nákup Albert 845",
        )
        assertEquals(today, unexplained.date)
        assertEquals(listOf(TransactionTextParser.warningFutureDate("15.${NBSP}12.${NBSP}2026")), unexplained.warnings)

        // An explicit date with its year is the user's own word.
        val explicit = parse(
            """{"type":"withdrawal","amount":"845","date_phrase":"20. 12. 2026","date":"2026-12-20","description":"Nákup","account":"Peněženka"}""",
            sentence = "20. 12. 2026 nákup Albert 845",
        )
        assertEquals(LocalDate.of(2026, 12, 20), explicit.date)
        assertEquals(emptyList<String>(), explicit.warnings)

        val far = parse("""{"type":"withdrawal","amount":"189","date":"2027-01-10","description":"Oběd","account":"Peněženka"}""")
        assertNull(far.date)
        assertEquals(listOf(TransactionTextParser.warningDateRange("10.${NBSP}1.${NBSP}2027")), far.warnings)

        val garbage = parse("""{"type":"withdrawal","amount":"189","date":"včera","description":"Oběd","account":"Peněženka"}""")
        assertNull(garbage.date)
        assertEquals(listOf(TransactionTextParser.WARNING_DATE), garbage.warnings)
    }

    @Test
    fun `a different number in the sentence and an unknown type are reported`() {
        val parsed = parse(
            """{"type":"refund","amount":"200","date":"2026-12-10","description":"Oběd","account":"Peněženka","category":"Jídlo"}""",
            sentence = "oběd 189 a dýško",
        )
        assertNull(parsed.type)
        assertEquals(BigDecimal("200"), parsed.amount)
        assertEquals("Jídlo", parsed.category)
        assertEquals(listOf(TransactionTextParser.WARNING_TYPE, TransactionTextParser.WARNING_AMOUNT_CHECK), parsed.warnings)
    }

    @Test
    fun `transfer accounts must differ and a missing target is reported`() {
        val same = parse("""{"type":"transfer","amount":"500","date":"2026-12-10","description":"Převod","account":"Peněženka","to_account":"peněženka","counterparty":"Banka","budget":"Jídlo"}""")
        assertEquals("Peněženka", same.sourceAccount)
        assertNull(same.destinationAccount)
        assertNull(same.counterparty)
        assertNull(same.budget)
        assertEquals(listOf(TransactionTextParser.WARNING_TRANSFER_SAME), same.warnings)

        // Without a source the default account is used, unless it is the target.
        val defaulted = parse("""{"type":"transfer","amount":"500","date":"2026-12-10","description":"Převod","account":"—","to_account":"Spořicí účet"}""")
        assertEquals("ČSOB osobní", defaulted.sourceAccount)
        assertEquals("Spořicí účet", defaulted.destinationAccount)
        assertEquals(listOf(TransactionTextParser.warningDefaultAccount("ČSOB osobní")), defaulted.warnings)

        val toDefault = parse("""{"type":"transfer","amount":"500","date":"2026-12-10","description":"Převod","account":"—","to_account":"ČSOB osobní"}""")
        assertNull(toDefault.sourceAccount)
        assertEquals("ČSOB osobní", toDefault.destinationAccount)
        assertEquals(listOf(TransactionTextParser.WARNING_ACCOUNT), toDefault.warnings)

        val noTarget = parse("""{"type":"transfer","amount":"500","date":"2026-12-10","description":"Převod","account":"Peněženka","to_account":"—"}""")
        assertNull(noTarget.destinationAccount)
        assertEquals(listOf(TransactionTextParser.WARNING_TRANSFER_TARGET), noTarget.warnings)

        val unknownTarget = parse("""{"type":"transfer","amount":"500","date":"2026-12-10","description":"Převod","account":"Peněženka","to_account":"Revolut"}""")
        assertEquals(listOf(TransactionTextParser.warningUnknownAccount("Revolut")), unknownTarget.warnings)
    }

    @Test
    fun `without a default account a missing account is reported, a sentence with nothing usable is unreadable`() {
        val noDefault = context.copy(defaultAccount = "Zrušený účet")
        val parsed = parse("""{"type":"withdrawal","amount":"189","date":"2026-12-10","description":"Oběd","account":"—","counterparty":"Bistro"}""", ctx = noDefault)
        assertNull(parsed.sourceAccount)
        assertEquals("Bistro", parsed.counterparty)
        assertEquals(listOf(TransactionTextParser.WARNING_ACCOUNT), parsed.warnings)

        val blankDescription = parse("""{"type":"deposit","amount":"100","date":"2026-12-10","description":" ","account":"Peněženka","counterparty":"Petr"}""")
        assertEquals("Petr", blankDescription.description)

        val nothing = assertThrows(AiException.Unreadable::class.java) {
            parse("""{"type":"withdrawal","amount":null,"date":"2026-12-10","description":"Pozdrav","account":"—","to_account":"—","counterparty":null,"category":"—","budget":"—","confidence":0.1}""", sentence = "ahoj")
        }
        assertEquals(TransactionTextParser.UNREADABLE_NOTHING, nothing.message)
    }

    @Test
    fun `the schema drops empty lists from properties and required`() {
        val schema = TransactionTextRequests.schema(
            TextEntryLists(NameChoices(emptyList()), NameChoices(listOf("Jídlo")), NameChoices(emptyList())),
        )
        val properties = schema["properties"]!!.jsonObject
        val required = schema["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        for (field in listOf("account", "to_account", "budget")) {
            assertFalse(field in properties, field)
            assertFalse(field in required, field)
        }
        assertTrue("category" in properties && "category" in required)
        val text = TransactionTextRequests.request("oběd 150", lists, today, "CZK").toString()
        for (forbidden in listOf("temperature", "topP", "topK", "candidateCount", "maxOutputTokens", "thinkingConfig")) {
            assertFalse(text.contains(forbidden), forbidden)
        }
        assertTrue(text.contains("\"store\":false"))
    }

    // ---- Rule suggestions ----

    @Test
    fun `masking hides cards, accounts, IBANs, e-mails and long numbers but keeps short ones`() {
        assertEquals("PLATBA KARTOU [číslo] ALBERT", PrivacyMask.mask("PLATBA KARTOU 516844******1234 ALBERT"))
        // A whole card number next to one the bank has masked already.
        assertEquals("[číslo] 516844******1234", PrivacyMask.maskAccounts("4111 1111 1111 1111 516844******1234"))
        assertEquals("4111111111111111*", PrivacyMask.maskAccounts("4111111111111111*"))
        assertEquals("Na účet [účet]", PrivacyMask.mask("Na účet 123-1234567890/0800"))
        assertEquals("Na účet [účet]", PrivacyMask.mask("Na účet 2000145399/0800"))
        assertEquals("IBAN [IBAN] konec", PrivacyMask.mask("IBAN CZ65 0800 0000 1920 0014 5399 konec"))
        assertEquals("VS [číslo]", PrivacyMask.mask("VS 1234567890"))
        assertEquals("Tel. [číslo]", PrivacyMask.mask("Tel. 777 123 456"))
        assertEquals("Pro [e-mail]", PrivacyMask.mask("Pro jan.novak@example.cz"))
        assertEquals("ALBERT 0123", PrivacyMask.mask("ALBERT 0123"))
        assertEquals("CZ12 ALBERT VYSOCANY PRAHA", PrivacyMask.mask("CZ12 ALBERT VYSOCANY PRAHA"))
        assertEquals("Nájem [číslo]", PrivacyMask.mask("Nájem 11/2026"))
    }

    // The same texts as in the web app (textLogic.test.ts): change both together.
    @Test
    fun `maskAccounts finds IBANs in small letters and with other separators, and stops where the IBAN ends`() {
        assertEquals("iban [IBAN] konec", PrivacyMask.maskAccounts("iban cz65 0800 0000 1920 0014 5399 konec"))
        assertEquals("[IBAN]", PrivacyMask.maskAccounts("cz6508000000192000145399"))
        assertEquals("[IBAN]", PrivacyMask.maskAccounts("CZ65\u00a00800\u00a00000\u00a01920\u00a00014\u00a05399"))
        assertEquals("[IBAN]", PrivacyMask.maskAccounts("CZ65-0800-0000-1920-0014-5399"))
        assertEquals("[IBAN]", PrivacyMask.maskAccounts("DE89 3704 0044 0532 0130 00"))
        assertEquals("[IBAN]", PrivacyMask.maskAccounts("GB82 WEST 1234 5698 7654 32"))
        // The amount behind an IBAN stays (the e-mail payments are checked against the sent text).
        assertEquals("IBAN [IBAN] 1 250,00 CZK", PrivacyMask.maskAccounts("IBAN CZ65 0800 0000 1920 0014 5399 1 250,00 CZK"))
        // A mistyped IBAN in capitals is still masked whole; words that only begin like one are not.
        assertEquals("[IBAN]", PrivacyMask.maskAccounts("CZ66 0800 0000 1920 0014 5399"))
        assertEquals("ab12 cdefghijklmno pqrs", PrivacyMask.maskAccounts("ab12 cdefghijklmno pqrs"))
        // The IBAN is found behind a word that looks like the start of one, whatever it starts with.
        assertEquals("FV2026 na [IBAN]", PrivacyMask.maskAccounts("FV2026 na CZ65 0800 0000 1920 0014 5399"))
        assertEquals("KS0308 najem [IBAN]", PrivacyMask.maskAccounts("KS0308 najem DE89 3704 0044 0532 0130 00"))
        assertEquals("DE2026 NA [IBAN]", PrivacyMask.maskAccounts("DE2026 NA CZ65 0800 0000 1920 0014 5399"))
        assertEquals("[IBAN] [IBAN]", PrivacyMask.maskAccounts("CZ65 0800 0000 1920 0014 5399 CZ65 0800 0000 1920 0014 5399"))
        // Symbols and invoice numbers are no IBANs, and the amount behind a mistyped IBAN stays.
        assertEquals("VS2026001234 100 000,00 CZK", PrivacyMask.maskAccounts("VS2026001234 100 000,00 CZK"))
        assertEquals("[IBAN] 1 250,00 CZK", PrivacyMask.maskAccounts("CZ66 0800 0000 1920 0014 5399 1 250,00 CZK"))
    }

    @Test
    fun `maskAccounts finds account numbers written with spaces and short ones, but no months or invoice numbers`() {
        assertEquals("Na účet [účet]", PrivacyMask.maskAccounts("Na účet 123 456 789 / 0800"))
        assertEquals("Na účet [účet]", PrivacyMask.maskAccounts("Na účet 123456789 / 0100"))
        assertEquals("Na účet [účet]", PrivacyMask.maskAccounts("Na účet 19 - 123 456 789 / 0800"))
        assertEquals("Na účet [účet]", PrivacyMask.maskAccounts("Na účet 123\u00a0456\u00a0789/0800"))
        assertEquals("Účet [účet]", PrivacyMask.maskAccounts("Účet 12345/0800"))
        assertEquals("Účet 123/2010", PrivacyMask.maskAccounts("Účet 123/2010"))
        assertEquals("Faktura 150/2026", PrivacyMask.maskAccounts("Faktura 150/2026"))
        assertEquals("Platba 500 [účet]", PrivacyMask.maskAccounts("Platba 500 12345/0800"))
    }

    @Test
    fun `maskAccounts hides a whole card number, not other long numbers`() {
        assertEquals("Karta [číslo]", PrivacyMask.maskAccounts("Karta 4111 1111 1111 1111"))
        assertEquals("Karta [číslo]", PrivacyMask.maskAccounts("Karta 4111-1111-1111-1111"))
        // A date or an amount before or behind the card number.
        assertEquals("PLATBA [číslo] 22.12.2026 ALBERT", PrivacyMask.maskAccounts("PLATBA 4111 1111 1111 1111 22.12.2026 ALBERT"))
        assertEquals("Dne 22.12.2026 [číslo]", PrivacyMask.maskAccounts("Dne 22.12.2026 4111 1111 1111 1111"))
        assertEquals("Karta [číslo] 12/27", PrivacyMask.maskAccounts("Karta 4111 1111 1111 1111 12/27"))
        assertEquals("[číslo] 22.12.2026", PrivacyMask.maskAccounts("4111111111111111 22.12.2026"))
        assertEquals("Karta [číslo] 250,00 CZK", PrivacyMask.maskAccounts("Karta 4111 1111 1111 1111 250,00 CZK"))
        assertEquals("Karta [číslo] 250,00 CZK", PrivacyMask.maskAccounts("Karta 3782 822463 10005 250,00 CZK"))
        assertEquals("Karta [číslo]", PrivacyMask.maskAccounts("Karta 4111\u00a01111\u00a01111\u00a01111"))
        // Numbers next to each other that make no card.
        assertEquals("VS 1234567890 Tel. 777 123 456", PrivacyMask.maskAccounts("VS 1234567890 Tel. 777 123 456"))
        assertEquals("Karta [číslo]", PrivacyMask.maskAccounts("Karta 4111111111111111"))
        assertEquals("Karta [číslo]", PrivacyMask.maskAccounts("Karta 378282246310005"))
        // No valid check digit: an order number.
        assertEquals("Obj. 4111 1111 1111 1112", PrivacyMask.maskAccounts("Obj. 4111 1111 1111 1112"))
        assertEquals("Částka 1 250 000,00 CZK", PrivacyMask.maskAccounts("Částka 1 250 000,00 CZK"))
    }

    @Test
    fun `maskAccounts hides only IBANs and account numbers`() {
        assertEquals("Na účet [účet]", PrivacyMask.maskAccounts("Na účet 123-1234567890/0800"))
        assertEquals("Na účet [účet]", PrivacyMask.maskAccounts("Na účet 2000145399/0800"))
        assertEquals("IBAN [IBAN] konec", PrivacyMask.maskAccounts("IBAN CZ65 0800 0000 1920 0014 5399 konec"))
        // What the chat may still be asked about stays.
        assertEquals("VS 1234567890", PrivacyMask.maskAccounts("VS 1234567890"))
        assertEquals("Tel. 777 123 456", PrivacyMask.maskAccounts("Tel. 777 123 456"))
        assertEquals("Pro jan.novak@example.cz", PrivacyMask.maskAccounts("Pro jan.novak@example.cz"))
        assertEquals("PLATBA KARTOU 516844******1234 ALBERT", PrivacyMask.maskAccounts("PLATBA KARTOU 516844******1234 ALBERT"))
        assertEquals("Nájem 11/2026", PrivacyMask.maskAccounts("Nájem 11/2026"))
        assertEquals("CZ12 ALBERT VYSOCANY PRAHA", PrivacyMask.maskAccounts("CZ12 ALBERT VYSOCANY PRAHA"))
    }

    @Test
    fun `account triggers compare like PHP strtolower, only ASCII letters fold`() {
        val batch = RuleBatch(
            listOf(
                RuleCandidate("1", "Záloha elektřina", "ČEZ Prodej", BigDecimal("1500"), "withdrawal"),
                RuleCandidate("2", "Vratka", "ČEZ Prodej", BigDecimal("300"), "deposit"),
            ),
        )
        val withdrawal = batch.rows[0]
        assertTrue(RuleSuggestionParser.matches("destination_account_is", "ČEZ prodej", withdrawal))
        assertFalse(RuleSuggestionParser.matches("destination_account_is", "čez prodej", withdrawal), "Č is not folded")
        assertTrue(RuleSuggestionParser.matches("destination_account_contains", "ČEZ", withdrawal))
        assertFalse(RuleSuggestionParser.matches("source_account_is", "ČEZ Prodej", withdrawal), "direction must fit")
        assertTrue(RuleSuggestionParser.matches("source_account_is", "ČEZ Prodej", batch.rows[1]))
        assertTrue(RuleSuggestionParser.matches("description_contains", "ELEKTŘINA", withdrawal), "ILIKE folds Unicode")
        assertTrue(RuleSuggestionParser.matches("description_starts", "záloha", withdrawal))
        assertFalse(RuleSuggestionParser.matches("description_starts", "elektřina", withdrawal))
    }

    @Test
    fun `trigger values must be specific, short enough and free of quotes, masks and expressions`() {
        fun usable(value: String, type: String = "description_contains") = RuleSuggestionParser.isUsableTriggerValue(type, value)
        assertTrue(usable("ALBERT"))
        assertTrue(usable("O2", "destination_account_is"))
        assertFalse(usable("O2"))
        assertFalse(usable("Platba"))
        assertFalse(usable("s.r.o."))
        assertFalse(usable("PRAHA"))
        assertFalse(usable("12345"))
        assertFalse(usable("SHELL \"PRAHA\""))
        assertFalse(usable("[číslo] ALBERT"))
        assertFalse(usable("=description"))
        assertFalse(usable("ALBERT\nPRAHA"))
        assertTrue(usable("A".repeat(255)))
        assertFalse(usable("A".repeat(256)))
    }

    @Test
    fun `the batch drops duplicates, unknown types and empty rows and never sends a transfer's own account`() {
        val batch = RuleBatch(
            listOf(
                RuleCandidate("1", "ALBERT", "Albert", BigDecimal("10"), "withdrawal"),
                RuleCandidate("1", "ALBERT again", "Albert", BigDecimal("10"), "withdrawal"),
                RuleCandidate("2", "Počáteční zůstatek", null, BigDecimal("10"), "opening balance"),
                RuleCandidate("3", " ", null, BigDecimal("10"), "withdrawal"),
                RuleCandidate("4", "Výběr", "Cash account", BigDecimal("500"), "Withdrawal"),
                RuleCandidate("5", "Spoření", "Spořicí účet", BigDecimal("500"), "transfer"),
            ),
        )
        assertEquals(listOf("1", "4", "5"), batch.rows.map { it.candidate.id })
        assertEquals(listOf(1, 2, 3), batch.rows.map { it.localId })
        assertNull(batch.rows[1].counterparty, "the cash account is not a counterparty")
        val offline = RuleBatch(listOf(RuleCandidate("6", "Trh", "(hotovost)", BigDecimal("50"), "withdrawal")))
        assertNull(offline.rows.single().counterparty, "nor under its offline name")
        assertEquals("withdrawal", batch.rows[1].type)
        assertNull(batch.rows[2].maskedCounterparty)
        val row = RuleSuggestionRequests.rowJson(batch.rows[0])
        assertEquals("""{"id":1,"typ":"výdaj","protistrana":"Albert","popis":"ALBERT","castka":"10.00"}""", row.toString())
    }

    private companion object {
        const val NBSP = ' '
    }
}
