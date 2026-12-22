package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.domain.ai.ReceiptItem
import cz.vymak.lampyris.domain.ai.RuleCandidate
import cz.vymak.lampyris.domain.ai.TransactionParseContext
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import cz.vymak.lampyris.ui.rules.RuleSuggestionLogic
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * The AI text features in both languages: English input is understood whatever the UI language is (tests run in Czech
 * by default), and with the English UI the prompts ask for English output and the messages are English.
 */
class BilingualTextFeaturesTest {

    private val today = LocalDate.of(2026, 12, 10) // Thursday

    private fun json(text: String): JsonObject = GeminiJson.parseToJsonElement(text).jsonObject

    private fun <T> english(block: () -> T): T = XmlTexts.withLanguage(UiLanguage.EN, block)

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

    // ---- English input, any UI language ----

    @Test
    fun `English date phrases are resolved in the Czech UI as well`() {
        fun resolve(phrase: String) = RelativeDates.resolve(phrase, today)
        // Counted from another day, in a named month, or with a number: the model's date counts, not the nearest such day.
        for (phrase in listOf(
            "v pátek 4.12", "v pátek před týdnem", "včera před týdnem", "první pátek v prosinci",
            "poslední pátek v listopadu", "friday two weeks ago", "a week ago yesterday", "friday the 4th",
            "last friday of november",
        )) assertNull(resolve(phrase), phrase)
        // A time of day is no date.
        assertEquals(resolve("včera"), resolve("včera v 18:30"))
        assertEquals(resolve("friday"), resolve("friday at 6 pm"))
        assertEquals(today, resolve("today"))
        assertEquals(today, resolve("Tonight"))
        assertEquals(today, resolve("this morning"))
        assertEquals(LocalDate.of(2026, 12, 9), resolve("yesterday"))
        assertEquals(LocalDate.of(2026, 12, 9), resolve("yesterday evening"))
        assertEquals(LocalDate.of(2026, 12, 9), resolve("last night"))
        assertEquals(LocalDate.of(2026, 12, 8), resolve("the day before yesterday"))
        assertEquals(LocalDate.of(2026, 12, 7), resolve("on Monday"))
        assertEquals(today, resolve("Thursday"), "a weekday is the most recent one including today")
        assertEquals(LocalDate.of(2026, 12, 7), resolve("last Monday"), "last = the most recent one before today")
        assertEquals(LocalDate.of(2026, 12, 3), resolve("last Thursday"))
        assertEquals(LocalDate.of(2026, 12, 4), resolve("last Friday"))
        assertEquals(LocalDate.of(2026, 11, 30), resolve("Monday last week"))
        assertEquals(LocalDate.of(2026, 12, 4), resolve("last week on Friday"))
        assertEquals(LocalDate.of(2026, 12, 5), resolve("Dec 5"))
        assertEquals(LocalDate.of(2026, 12, 5), resolve("5 December"))
        assertEquals(LocalDate.of(2025, 12, 24), resolve("December 24th"), "a future date without a year is last year's")
        assertEquals(LocalDate.of(2026, 3, 5), resolve("5th of March 2026"))
        assertEquals(LocalDate.of(2019, 3, 1), resolve("March 1, 2019"))
        assertEquals(LocalDate.of(2026, 12, 5), resolve("2026-12-05"))
        assertNull(resolve("next Friday"))
        assertNull(resolve("this Friday"))
        assertNull(resolve("the Friday before last"))
        assertNull(resolve("a week ago"))
        assertNull(resolve("Feb 31"), "an impossible date is left to the model")
        assertNull(resolve("12/5"), "a numeric date with a slash is ambiguous (US or European order)")
    }

    @Test
    fun `English calendar labels for Thursday 2026-12-10`() {
        val calendar = RelativeDates.calendar(today, UiLanguage.EN).toMap()
        assertEquals(listOf("today", "on Thursday"), calendar[today])
        assertEquals(listOf("yesterday", "on Wednesday", "last Wednesday"), calendar[LocalDate.of(2026, 12, 9)])
        assertEquals(listOf("the day before yesterday", "on Tuesday", "last Tuesday"), calendar[LocalDate.of(2026, 12, 8)])
        assertEquals(listOf("on Friday", "last Friday", "Friday last week"), calendar[LocalDate.of(2026, 12, 4)])
        assertEquals(listOf("last Thursday", "Thursday last week"), calendar[LocalDate.of(2026, 12, 3)])
        assertEquals(listOf("Monday last week"), calendar[LocalDate.of(2026, 11, 30)])
        assertEquals(emptyList<String>(), calendar[LocalDate.of(2026, 11, 27)])
        assertEquals("Thursday", RelativeDates.dayName(today.dayOfWeek, UiLanguage.EN))
    }

    @Test
    fun `money literals of English sentences use comma groups and ignore English dates and times`() {
        fun amounts(sentence: String) = TransactionTextParser.sentenceAmounts(sentence).map { it.toPlainString() }
        assertEquals(listOf("1250"), amounts("yesterday fuel 1,250 from card"))
        assertEquals(listOf("1250.50"), amounts("groceries $1,250.50 at Tesco"))
        assertEquals(listOf("12.50"), amounts("lunch 12.50 on Dec 5 at 12:30"))
        assertEquals(listOf("4.20"), amounts("coffee 4.20 at 10am"))
        assertEquals(listOf("1500"), amounts("rent 2026-12-01 1 500"))
        assertEquals(listOf("1250.50"), amounts("nákup 1.250,50 Kč"))
        assertEquals(BigDecimal("20"), TransactionTextParser.amountOrNull(JsonPrimitive("20 dollars")))
    }

    @Test
    fun `an English sentence is parsed in the Czech UI with Czech warnings`() {
        val parsed = TransactionTextParser.toParsed(
            json("""{"type":"withdrawal","amount":"1250","date_phrase":"yesterday","date":"2026-12-08","description":"Tankování","account":"—","category":"Auto","budget":"—","confidence":0.9}"""),
            "yesterday fuel 1,250 from card",
            lists,
            context,
        )
        assertEquals(LocalDate.of(2026, 12, 9), parsed.date, "the resolver reads the English phrase")
        assertEquals(BigDecimal("1250"), parsed.amount)
        assertEquals("ČSOB osobní", parsed.sourceAccount)
        assertEquals(listOf(TransactionTextParser.warningDefaultAccount("ČSOB osobní")), parsed.warnings)
        assertTrue(parsed.warnings.single().startsWith("Účet nebyl"), parsed.warnings.toString())
    }

    @Test
    fun `English future words keep a future date`() {
        val parsed = TransactionTextParser.toParsed(
            json("""{"type":"withdrawal","amount":"189","date_phrase":null,"date":"2026-12-11","description":"Lunch","account":"Peněženka"}"""),
            "tomorrow lunch 189",
            lists,
            context,
        )
        assertEquals(LocalDate.of(2026, 12, 11), parsed.date)
        assertEquals(emptyList<String>(), parsed.warnings)
    }

    // ---- English UI: prompts ask for English output ----

    @Test
    fun `with the English UI the sentence prompt asks for an English description and labels the calendar in both languages`() {
        val (system, user, schema) = english {
            Triple(
                TransactionTextRequests.systemPrompt(lists),
                TransactionTextRequests.userPrompt("yesterday fuel 1,250 from card", lists, today, "CZK"),
                TransactionTextRequests.schema(lists),
            )
        }
        assertTrue(system.startsWith("You are an assistant"), system)
        assertTrue(system.contains("description: a short description in English"), system)
        assertTrue(system.contains("\"From card\" or \"by card\""), system)
        assertFalse(system.contains("Pravidla"), system)
        assertTrue(user.startsWith("Today is Thursday 2026-12-10. This week: 2026-12-07 to 2026-12-13. Last week: 2026-11-30 to 2026-12-06."), user)
        assertTrue(user.contains("\n- 2026-12-09 Wednesday: yesterday, on Wednesday, last Wednesday, včera, ve středu"), user)
        assertTrue(user.contains("Default currency: CZK."), user)
        assertTrue(user.contains("Own accounts:\n- ČSOB osobní\n- Peněženka\n- Spořicí účet"), user)
        assertTrue(user.endsWith("Sentence: \"yesterday fuel 1,250 from card\""), user)
        val description = schema["properties"]!!.jsonObject["description"]!!.jsonObject["description"]!!.jsonPrimitive.content
        assertEquals("Short English description, at most 60 characters", description)

        // The Czech UI keeps the Czech prompt and lists the English words after the Czech ones.
        val czechUser = TransactionTextRequests.userPrompt("včera benzín", lists, today, null)
        assertTrue(czechUser.contains("\n- 2026-12-09 středa: včera, ve středu, yesterday, on Wednesday, last Wednesday"), czechUser)
        assertTrue(TransactionTextRequests.systemPrompt(lists).contains("description: krátký popis v češtině"))
    }

    @Test
    fun `with the English UI the receipt and rule prompts ask for English texts`() {
        val categories = ReceiptCategories(listOf("Groceries"))
        val receiptSystem = english { GeminiRequests.systemPrompt(categories) }
        assertTrue(receiptSystem.contains("a short description of the transaction in English"), receiptSystem)
        assertTrue(receiptSystem.contains("Zaokrouhlení"), "Czech receipts are still understood")
        assertEquals(
            "Extract the data from this receipt. Today: 2026-12-10. Default currency: CZK.",
            english { GeminiRequests.userPrompt(categories, "CZK", today) },
        )
        assertEquals("Reply only: OK", english { GeminiRequests.SMOKE_TEST_PROMPT })

        val ruleSystem = english { RuleSuggestionRequests.systemPrompt(listOf(RuleSuggestionRequests.SET_CATEGORY)) }
        assertTrue(ruleSystem.contains("title: a short rule title in English"), ruleSystem)
        assertTrue(ruleSystem.contains("lists of allowed categories."), ruleSystem)
        val row = english {
            val batch = RuleBatch(
                listOf(RuleCandidate("1", "CARD PAYMENT 516844******1234 TESCO", "Tesco", BigDecimal("12.5"), "withdrawal")),
            )
            RuleSuggestionRequests.rowJson(batch.rows.single())
        }
        assertEquals(
            """{"id":1,"type":"expense","counterparty":"Tesco","description":"CARD PAYMENT [number] TESCO","amount":"12.50"}""",
            row.toString(),
        )
    }

    // ---- Masking and generic words ----

    @Test
    fun `mask tokens follow the UI language and are recognised in both`() {
        assertEquals("Pay [account] [email]", english { PrivacyMask.mask("Pay 2000145399/0800 jan@example.com") })
        assertEquals("VS [number]", english { RuleSuggestionLogic.mask("VS 1234567890") })
        assertEquals("VS [číslo]", RuleSuggestionLogic.mask("VS 1234567890"))
        assertTrue(RuleSuggestionLogic.containsMaskToken("TESCO [number]"), "English tokens are recognised in the Czech UI")
        assertTrue(english { RuleSuggestionLogic.containsMaskToken("KARTA [číslo]") })
        assertFalse(RuleSuggestionParser.isUsableTriggerValue("description_contains", "Card payment"))
        assertFalse(RuleSuggestionParser.isUsableTriggerValue("description_contains", "Ltd"))
        assertFalse(RuleSuggestionParser.isUsableTriggerValue("description_contains", "[number] TESCO"))
        assertTrue(RuleSuggestionParser.isUsableTriggerValue("description_contains", "TESCO"))
    }

    // ---- English messages and formats ----

    @Test
    fun `with the English UI warnings and errors are English and use English number and date formats`() {
        val nbsp = ' '
        english {
            assertEquals(
                "The account “Revolut” is not one of your accounts, so it was not used.",
                TransactionTextParser.warningUnknownAccount("Revolut"),
            )
            assertEquals(
                "The text is too long. Please shorten it to at most 500 characters.",
                TransactionTextParser.unreadableTooLong(500),
            )
            assertEquals(
                "The model's answer was cut short. Please try again, or choose another model in the settings.",
                ReceiptParser.UNREADABLE_TRUNCATED,
            )
            assertEquals("Mar${nbsp}1, 2019", AiFormat.date(LocalDate.of(2019, 3, 1)))
            assertEquals("1,234.50${nbsp}CZK", AiFormat.money(BigDecimal("1234.5"), "CZK"))
            assertEquals(
                "2× Rohlík … 7.80${nbsp}CZK",
                ReceiptParser.notes(listOf(ReceiptItem("Rohlík", BigDecimal("2"), BigDecimal("7.8"))), "CZK"),
            )

            val parsed = TransactionTextParser.toParsed(
                json("""{"type":"withdrawal","amount":"189","date":"2027-01-10","description":"Lunch","account":"Peněženka"}"""),
                "lunch 189",
                lists,
                context,
            )
            assertNull(parsed.date)
            assertEquals(listOf("The date Jan${nbsp}10, 2027 is outside the expected range, so it was not used."), parsed.warnings)
        }
        // Back in Czech afterwards.
        assertEquals("Účet „Revolut“ mezi vašimi účty není, proto nebyl použit.", TransactionTextParser.warningUnknownAccount("Revolut"))
    }
}
