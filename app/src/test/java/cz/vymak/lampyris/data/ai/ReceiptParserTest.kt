package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.ReceiptItem
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/** Validation and Czech formatting of a receipt answer (docs/AI_ATTACHMENTS_NOTES.md, Gemini §4.3 and §5). */
class ReceiptParserTest {

    private val today = LocalDate.of(2026, 12, 10)
    private val categories = ReceiptCategories(listOf("Potraviny", "Restaurace a kavárny"))

    private fun json(text: String): JsonObject = GeminiJson.parseToJsonElement(text).jsonObject

    private fun scan(text: String, currency: String? = "CZK") = ReceiptParser.toScan(json(text), categories, currency, today)

    @Test
    fun `decimal text in Czech and English notation`() {
        assertEquals(BigDecimal("1234.50"), ReceiptParser.parseDecimalText("1 234,50 Kč"))
        assertEquals(BigDecimal("1234.50"), ReceiptParser.parseDecimalText("1 234,50"))
        assertEquals(BigDecimal("1234.50"), ReceiptParser.parseDecimalText("1.234,50"))
        assertEquals(BigDecimal("1234.50"), ReceiptParser.parseDecimalText("1,234.50"))
        assertEquals(BigDecimal("-5.00"), ReceiptParser.parseDecimalText("−5,00"))
        assertNull(ReceiptParser.parseDecimalText("zdarma"))
    }

    @Test
    fun `Czech number and money format`() {
        val nbsp = ' '
        assertEquals("1${nbsp}234,50${nbsp}Kč", AiFormat.money(BigDecimal("1234.5"), "CZK"))
        assertEquals("1${nbsp}234${nbsp}567,00${nbsp}EUR", AiFormat.money(BigDecimal("1234567"), "EUR"))
        assertEquals("-0,33${nbsp}Kč", AiFormat.money(BigDecimal("-0.33"), "CZK"))
        assertEquals("12,50", AiFormat.money(BigDecimal("12.5"), null))
        assertEquals("0,456", AiFormat.number(BigDecimal("0.456"), minDecimals = 0))
        assertEquals("2", AiFormat.number(BigDecimal("2.000"), minDecimals = 0))
        assertEquals("1000", AiFormat.number(BigDecimal("1E+3"), minDecimals = 0).replace(nbsp.toString(), ""))
        assertEquals("8.${nbsp}12.${nbsp}2026", AiFormat.date(LocalDate.of(2026, 12, 8)))
    }

    @Test
    fun `answer text joins every non-thought part and ignores the thought summary`() {
        val response = GenerateContentResponse(
            candidates = listOf(
                CandidateDto(
                    content = ContentDto(listOf(PartDto("thinking…", thought = true), PartDto("{\"a\":"), PartDto("1}"))),
                    finishReason = "STOP",
                ),
            ),
        )
        assertEquals("{\"a\":1}", ReceiptParser.answerText(response))
    }

    @Test
    fun `finish reasons other than STOP are errors`() {
        fun response(reason: String) = GenerateContentResponse(
            candidates = listOf(CandidateDto(ContentDto(listOf(PartDto("{}"))), finishReason = reason)),
        )
        listOf("SAFETY", "SPII", "RECITATION", "OTHER", "PROHIBITED_CONTENT").forEach { reason ->
            assertEquals(reason, assertThrows(AiException.Blocked::class.java) { ReceiptParser.answerText(response(reason)) }.reason)
        }
        assertThrows(AiException.Unreadable::class.java) { ReceiptParser.answerText(response("MAX_TOKENS")) }
        assertThrows(AiException.Unreadable::class.java) { ReceiptParser.answerText(response("MALFORMED_RESPONSE")) }
        assertThrows(AiException.Unreadable::class.java) { ReceiptParser.answerText(GenerateContentResponse()) }
    }

    @Test
    fun `a code fence around the JSON is tolerated`() {
        val parsed = ReceiptParser.parseJsonObject("```json\n{\"merchant\":\"Lidl\"}\n```")
        assertEquals("\"Lidl\"", parsed?.get("merchant").toString())
        assertNull(ReceiptParser.parseJsonObject("[1,2]"))
        assertNull(ReceiptParser.parseJsonObject("{broken"))
    }

    @Test
    fun `amounts written as strings, Czech dates and a case-insensitive category`() {
        val result = scan(
            """{"is_receipt":true,"merchant":"Lidl","date":"8. 12. 2026","total":"1 275,50","currency":"Kč",
               "items":[],"description":"  Nákup   potravin – Lidl ","category":"potraviny","confidence":0.9}""",
        )
        assertEquals(BigDecimal("1275.50"), result.total)
        assertNull(scan("""{"merchant":"Lidl","total":1E+999999999}""").total)
        assertEquals(LocalDate.of(2026, 12, 8), result.date)
        assertEquals("CZK", result.currencyCode)
        assertEquals("Nákup potravin – Lidl", result.description)
        assertEquals("Potraviny", result.categoryName)
        assertNull(result.notes)
        assertEquals(emptyList<String>(), result.warnings)
    }

    @Test
    fun `date range is one year back to seven days ahead`() {
        fun dateOf(date: String) = scan("""{"merchant":"Lidl","date":"$date","total":10}""")
        assertEquals(LocalDate.of(2026, 12, 17), dateOf("2026-12-17").date)
        assertEquals(LocalDate.of(2025, 12, 10), dateOf("2025-12-10").date)
        val future = dateOf("2026-12-18")
        assertNull(future.date)
        assertEquals(listOf(ReceiptParser.warningDateRange("18. 12. 2026")), future.warnings)
        val unreadable = dateOf("31.02.2026")
        assertNull(unreadable.date)
        assertEquals(listOf(ReceiptParser.WARNING_DATE_UNREADABLE), unreadable.warnings)
        // Not found by the AI at all: today was used without a word.
        for (missing in listOf(scan("""{"merchant":"Lidl","date":null,"total":10}"""), scan("""{"merchant":"Lidl","total":10}"""))) {
            assertNull(missing.date)
            assertEquals(listOf(ReceiptParser.WARNING_DATE_UNREADABLE), missing.warnings)
        }
    }

    @Test
    fun `missing or non-positive total gives a warning, an empty answer is unreadable`() {
        val zero = scan("""{"merchant":"Lidl","date":"2026-12-08","total":0,"items":[{"name":"Taška","quantity":1,"amount":0}]}""")
        assertNull(zero.total)
        assertEquals(listOf(ReceiptParser.WARNING_TOTAL), zero.warnings)
        assertThrows(AiException.Unreadable::class.java) {
            scan("""{"is_receipt":true,"merchant":null,"date":null,"total":null,"items":[],"description":""}""")
        }
    }

    @Test
    fun `items sum within one unit of the total is fine, more gives a warning`() {
        val ok = scan("""{"merchant":"Lidl","date":"2026-12-08","total":100,"items":[{"name":"A","amount":60},{"name":"B","amount":39.01}]}""")
        assertEquals(emptyList<String>(), ok.warnings)
        val off = scan("""{"merchant":"Lidl","date":"2026-12-08","total":100,"items":[{"name":"A","amount":60},{"name":"B","amount":38.99}]}""")
        assertEquals(1, off.warnings.size)
        assertTrue(off.warnings.single().startsWith("Součet položek (98,99 Kč)"))
    }

    @Test
    fun `the sentinel, an unknown category and a missing currency`() {
        assertNull(scan("""{"merchant":"Lidl","total":10,"category":"—"}""").categoryName)
        assertNull(scan("""{"merchant":"Lidl","total":10,"category":"Elektronika"}""").categoryName)
        val noCurrency = scan("""{"merchant":"Lidl","total":10,"currency":null}""", currency = null)
        assertNull(noCurrency.currencyCode)
        val invalid = scan("""{"merchant":"Lidl","date":"2026-12-08","total":10,"currency":"korun"}""")
        assertEquals("CZK", invalid.currencyCode)
        assertEquals(listOf(ReceiptParser.WARNING_CURRENCY_UNREADABLE), invalid.warnings)
    }

    @Test
    fun `notes show the quantity only when it is not one and skip a missing amount`() {
        val notes = ReceiptParser.notes(
            listOf(
                ReceiptItem("Rohlík", BigDecimal("3"), BigDecimal("8.70")),
                ReceiptItem("Taška", BigDecimal("1.000"), null),
            ),
            "CZK",
        )
        assertEquals("3× Rohlík … 8,70 Kč\nTaška", notes)
    }

    @Test
    fun `category options are trimmed, deduplicated, capped and matched to the original string`() {
        val options = ReceiptCategories(listOf(" Jídlo ", "Jídlo", "", "—", "Bydlení"))
        assertEquals(listOf("Jídlo", "Bydlení"), options.names)
        assertEquals(ReceiptCategories.Mode.ENUM, options.mode)
        assertEquals(" Jídlo ", options.match("jídlo"))
        assertEquals(ReceiptCategories.Mode.NONE, ReceiptCategories(emptyList()).mode)
        val many = ReceiptCategories((1..150).map { "K$it" })
        assertEquals(ReceiptCategories.MAX_CATEGORIES, many.names.size)
        assertEquals(ReceiptCategories.Mode.PROMPT_LIST, many.mode)
    }
}
