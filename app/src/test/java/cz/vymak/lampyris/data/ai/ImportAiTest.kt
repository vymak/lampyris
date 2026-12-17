package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.CategorySuggestion
import cz.vymak.lampyris.domain.ai.RuleCandidate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** What the AI features of the statement import send and which answers they use. */
class ImportAiTest {

    private fun json(text: String): JsonObject = GeminiJson.parseToJsonElement(text).jsonObject

    private fun candidate(id: String, description: String, type: String = "withdrawal") =
        RuleCandidate(id, description, counterparty = null, amount = BigDecimal("-294"), type = type)

    private val batch = RuleBatch(
        listOf(
            candidate("mail/0#0", "McDonalds 20300102 Praha 9 CZ"),
            candidate("mail/0#1", "Platba na 2801234567/2010"),
            candidate("mail/1#0", "Výplata", type = "deposit"),
        ),
    )
    private val categories = NameChoices(listOf("Restaurace", "Auto", "Mzda"))
    private val budgets = NameChoices(listOf("Jídlo"))

    @Test
    fun `categories are asked with masked rows, local ids and the user's own names`() {
        val request = CategorySuggestions.request(batch, categories, budgets, thinkingLevel = null)
        val text = request.toString()
        for (secret in listOf("2801234567", "mail/0")) assertFalse(text.contains(secret), secret)
        assertEquals(JsonPrimitive(false), request["store"])
        val item = request["generationConfig"]!!.jsonObject["responseJsonSchema"]!!.jsonObject["properties"]!!
            .jsonObject["transactions"]!!.jsonObject["items"]!!.jsonObject
        assertEquals(listOf("id", "category", "budget"), item["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        val names = item["properties"]!!.jsonObject["category"]!!.jsonObject["enum"]!!.jsonArray
        assertEquals(listOf("Restaurace", "Auto", "Mzda", "—"), names.map { it.jsonPrimitive.content })
    }

    @Test
    fun `only known rows and names are used, and no budget for income`() {
        val answer = json(
            """{"transactions":[{"id":1,"category":"restaurace","budget":"Jídlo"},
                {"id":2,"category":"Vymyšlená","budget":"—"},{"id":3,"category":"Mzda","budget":"Jídlo"},
                {"id":1,"category":"Auto","budget":"—"},{"id":9,"category":"Auto","budget":null}]}""",
        )
        assertEquals(
            listOf(
                CategorySuggestion("mail/0#0", "Restaurace", "Jídlo"),
                CategorySuggestion("mail/1#0", "Mzda", null),
            ),
            CategorySuggestions.parse(answer, batch, categories, budgets),
        )
        assertThrows<AiException.Unreadable> { CategorySuggestions.parse(json("{}"), batch, categories, budgets) }
    }

    private val mail = "Platba kartou 1 234,50 Kč, Papírnictví Kos, 14.12.2026 v 9:05. Platba kartou 12.50 EUR " +
        "(309,38 Kč) Cafe Wien. Účet 2801234567/2010, dotazy info@banka.test."

    @Test
    fun `payment e-mails are sent without account numbers and addresses`() {
        val sent = MailPayments.masked(mail)
        assertFalse(sent.contains("2801234567"))
        assertFalse(sent.contains("info@banka.test"))
        assertTrue(sent.contains("1 234,50 Kč"))
        assertThrows<AiException.Unreadable> { MailPayments.masked("x".repeat(20_001)) }
        assertEquals(JsonPrimitive(false), MailPayments.request(sent, null)["store"])
    }

    @Test
    fun `a megabyte without an address is masked at once`() {
        val started = System.nanoTime()
        // Too long to send, which is found out only after masking.
        assertThrows<AiException.Unreadable> { MailPayments.masked("x".repeat(1_000_000)) }
        assertThrows<AiException.Unreadable> { MailPayments.masked("1 ".repeat(500_000)) }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
    }

    private fun payment(amount: String, currency: String = "CZK", extra: String = "") =
        """{"amount":$amount,"currency":"$currency"$extra}"""

    private fun parse(vararg payments: String) =
        MailPayments.parse(json("""{"payments":[${payments.joinToString(",")}]}"""), MailPayments.masked(mail))

    @Test
    fun `payments are checked against the text of the e-mail`() {
        val (first, second) = parse(
            payment("1234.5", extra = ""","date":"2026-12-14","time":"09:05","merchant":"Papírnictví Kos""""),
            payment("12.5", "EUR", ""","account_amount":309.38,"account_currency":"CZK","date":null,"time":"25:00""""),
        )
        assertEquals(LocalDate.of(2026, 12, 14) to LocalTime.of(9, 5), first.date to first.time)
        assertEquals("Papírnictví Kos" to null, first.merchant to first.accountAmount)
        assertEquals(BigDecimal("309.38") to "CZK", second.accountAmount to second.accountCurrency)
        assertEquals(null to null, second.date to second.time)
        assertEquals(emptyList<Any>(), parse())
        // An amount that is not in the e-mail makes all of it unreadable, so do a negative one and nonsense.
        for (bad in listOf(payment("999"), payment("-12.5"), payment("1E+999999999"), payment("12.5", "?"))) {
            assertThrows<AiException.Unreadable> { parse(payment("1234.5"), bad) }
        }
    }
}
