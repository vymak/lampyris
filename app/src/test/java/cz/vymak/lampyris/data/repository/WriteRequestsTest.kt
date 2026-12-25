package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.api.dto.PiggyBankUpdateRequest
import cz.vymak.lampyris.data.api.dto.TransactionWriteRequest
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankAccount
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.StoredCurrencies
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.serialization.json.JsonArray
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
import java.time.OffsetDateTime
import java.time.ZoneOffset

class WriteRequestsTest {

    private val date = OffsetDateTime.of(2026, 12, 10, 14, 35, 0, 0, ZoneOffset.ofHours(1))

    private fun json(request: TransactionWriteRequest): JsonObject =
        FireflyJson.encodeToJsonElement(TransactionWriteRequest.serializer(), request).jsonObject

    private fun JsonObject.split(index: Int): JsonObject = getValue("transactions").jsonArray[index].jsonObject

    private fun JsonObject.str(key: String): String? = (get(key) as? JsonPrimitive)?.content

    @Test
    fun `create withdrawal body`() {
        val draft = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            splits = listOf(
                SplitDraft(
                    date = date,
                    amount = BigDecimal("1E+3"),
                    description = "Nákup",
                    sourceId = "1",
                    sourceName = "Ignored because the id wins",
                    destinationName = "Pekárna U Rohu",
                    categoryName = "Potraviny",
                    budgetId = "3",
                    tags = listOf(" nákup ", "", "nákup"),
                    notes = "Řádek 1\nŘádek 2",
                    currencyCode = "CZK",
                    subscriptionId = "8",
                ),
            ),
        )
        val body = json(WriteRequests.createTransaction(draft))
        assertEquals("false", body.str("error_if_duplicate_hash"))
        assertEquals("true", body.str("apply_rules"))
        assertEquals("true", body.str("fire_webhooks"))
        assertFalse(body.containsKey("group_title"))
        val split = body.split(0)
        assertEquals("withdrawal", split.str("type"))
        assertEquals("2026-12-10T14:35:00+01:00", split.str("date"))
        assertEquals("1000", split.str("amount"))
        assertTrue((split["amount"] as JsonPrimitive).isString)
        assertEquals("1", split.str("source_id"))
        assertFalse(split.containsKey("source_name"))
        assertEquals("Pekárna U Rohu", split.str("destination_name"))
        assertFalse(split.containsKey("destination_id"))
        assertEquals("Potraviny", split.str("category_name"))
        assertEquals("3", split.str("budget_id"))
        assertEquals("8", split.str("bill_id"))
        assertEquals(listOf("nákup"), split.getValue("tags").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("Řádek 1\nŘádek 2", split.str("notes"))
        // Never sent: reconciled, currency fields, journal id on create, subscription_id.
        for (key in listOf("reconciled", "currency_code", "currency_id", "transaction_journal_id", "subscription_id")) {
            assertFalse(split.containsKey(key), key)
        }
    }

    @Test
    fun `a day alone is sent without a time, so that a server in another zone stores that day`() {
        val split = SplitDraft(date = date, amount = BigDecimal("1"), description = "Oběd", sourceId = "1", journalId = "9", dateOnly = true)
        val draft = TransactionDraft(type = TransactionType.WITHDRAWAL, splits = listOf(split))
        assertEquals("2026-12-10", json(WriteRequests.createTransaction(draft)).split(0).str("date"))
        assertEquals("2026-12-10", json(WriteRequests.updateTransaction(draft)).split(0).str("date"))
    }

    @Test
    fun `a cleared account is sent as empty on update, an unknown one is left out`() {
        fun names(name: String?, update: Boolean): String? {
            val split = SplitDraft(date = date, amount = BigDecimal("1"), description = "x", sourceId = "1", destinationName = name)
            val draft = TransactionDraft(type = TransactionType.WITHDRAWAL, splits = listOf(split))
            return json(if (update) WriteRequests.updateTransaction(draft) else WriteRequests.createTransaction(draft))
                .split(0).str("destination_name")
        }
        assertEquals("", names("", update = true))
        assertNull(names(null, update = true))
        assertNull(names("", update = false))
        assertEquals("Albert", names("Albert", update = true))
    }

    @Test
    fun `budget and bill only for withdrawals and empty optional values omitted on create`() {
        val draft = TransactionDraft(
            type = TransactionType.DEPOSIT,
            splits = listOf(
                SplitDraft(date = date, amount = BigDecimal("25000.00"), description = "Výplata",
                    sourceName = "Zaměstnavatel", destinationId = "1", budgetId = "3", subscriptionId = "8"),
            ),
        )
        val split = json(WriteRequests.createTransaction(draft)).split(0)
        assertEquals("deposit", split.str("type"))
        assertEquals("25000.00", split.str("amount"))
        for (key in listOf("budget_id", "bill_id", "category_name", "notes", "tags", "foreign_amount")) {
            assertFalse(split.containsKey(key), key)
        }
    }

    @Test
    fun `group title is required for split transactions`() {
        val splits = listOf(
            SplitDraft(date = date, amount = BigDecimal("300"), description = "Jídlo", sourceId = "1", destinationName = "Obchod"),
            SplitDraft(date = date, amount = BigDecimal("150.5"), description = "Drogerie", sourceId = "1", destinationName = "Obchod"),
        )
        val blank = json(WriteRequests.createTransaction(TransactionDraft(TransactionType.WITHDRAWAL, "  ", splits)))
        assertEquals("Jídlo", blank.str("group_title"))
        val titled = json(WriteRequests.createTransaction(TransactionDraft(TransactionType.WITHDRAWAL, "Velký nákup", splits)))
        assertEquals("Velký nákup", titled.str("group_title"))
        assertEquals(2, titled.getValue("transactions").jsonArray.size)
        // The form position is sent as order, so the server lists the splits as typed (else all are 0).
        assertEquals(listOf("0", "1"), listOf(titled.split(0).str("order"), titled.split(1).str("order")))

        // The first non-blank description, not just the first split's ("" would become null and fail on the server).
        val firstBlank = listOf(splits[0].copy(description = " "), splits[1])
        val fallback = json(WriteRequests.updateTransaction(TransactionDraft(TransactionType.WITHDRAWAL, null, firstBlank)))
        assertEquals("Drogerie", fallback.str("group_title"))
        val allBlank = firstBlank.map { it.copy(description = "") }
        val error = assertThrows(FireflyException.Validation::class.java) {
            WriteRequests.createTransaction(TransactionDraft(TransactionType.WITHDRAWAL, " ", allBlank))
        }
        assertTrue(error.fieldErrors.containsKey("group_title"))
    }

    @Test
    fun `update clears empty values and keeps journal ids`() {
        val draft = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            groupTitle = "Nákup",
            splits = listOf(
                SplitDraft(journalId = "902", date = date, amount = BigDecimal("320"), description = "Jídlo", sourceId = "1", destinationId = "10"),
                SplitDraft(journalId = null, date = date, amount = BigDecimal("80"), description = "Nová položka", sourceId = "1", destinationId = "10", budgetId = "3"),
            ),
        )
        val body = json(WriteRequests.updateTransaction(draft))
        assertFalse(body.containsKey("error_if_duplicate_hash"))
        assertEquals("Nákup", body.str("group_title"))
        val first = body.split(0)
        assertEquals("902", first.str("transaction_journal_id"))
        assertEquals("", first.str("category_name"))
        assertEquals("", first.str("budget_id"))
        assertEquals("", first.str("notes"))
        assertEquals("", first.str("bill_id"))
        assertEquals(JsonArray(emptyList()), first["tags"])
        assertFalse(first.containsKey("reconciled"))
        // No foreign amount on update: exactly "0" (the only value that clears a stored one), no currency.
        assertEquals("0", first.str("foreign_amount"))
        assertTrue((first["foreign_amount"] as JsonPrimitive).isString)
        assertFalse(first.containsKey("foreign_currency_code"))
        val second = body.split(1)
        assertFalse(second.containsKey("transaction_journal_id"))
        assertEquals("3", second.str("budget_id"))
        assertEquals("0", first.str("order"))
        assertEquals("1", second.str("order"))
    }

    @Test
    fun `update of a transfer clears bill and budget`() {
        val draft = TransactionDraft(
            type = TransactionType.TRANSFER,
            splits = listOf(SplitDraft(journalId = "5", date = date, amount = BigDecimal("5000"), description = "Převod", sourceId = "1", destinationId = "2", budgetId = "3")),
        )
        val split = json(WriteRequests.updateTransaction(draft)).split(0)
        assertEquals("transfer", split.str("type"))
        assertEquals("", split.str("budget_id"))
        assertEquals("", split.str("bill_id"))
    }

    @Test
    fun `changing a withdrawal into a deposit drops its stale budget`() {
        // The server only touches the budget when budget_id is present; "" (null) makes it sync no budget.
        val draft = TransactionDraft(
            type = TransactionType.DEPOSIT,
            splits = listOf(SplitDraft(journalId = "7", date = date, amount = BigDecimal("100"), description = "Vratka",
                sourceName = "Obchod", destinationId = "1", budgetId = "3", subscriptionId = "8")),
        )
        val split = json(WriteRequests.updateTransaction(draft)).split(0)
        assertEquals("deposit", split.str("type"))
        assertEquals("", split.str("budget_id"))
        assertEquals("", split.str("bill_id"))
    }

    @Test
    fun `update keeps a foreign amount the editor still has`() {
        val draft = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            splits = listOf(SplitDraft(journalId = "9", date = date, amount = BigDecimal("25.00"), description = "Káva",
                sourceId = "1", destinationName = "Kavárna", foreignAmount = BigDecimal("1.00"), foreignCurrencyCode = "EUR")),
        )
        val split = json(WriteRequests.updateTransaction(draft)).split(0)
        assertEquals("1.00", split.str("foreign_amount"))
        assertEquals("EUR", split.str("foreign_currency_code"))
    }

    @Test
    fun `an unchanged link to a subscription is not sent, so that a deleted one does not block the edit`() {
        fun billOf(type: TransactionType = TransactionType.WITHDRAWAL, stored: String?, wanted: String?, journalId: String? = "9") =
            json(
                WriteRequests.updateTransaction(
                    TransactionDraft(
                        type = type,
                        splits = listOf(
                            SplitDraft(journalId = journalId, date = date, amount = BigDecimal("199"), description = "Netflix", sourceId = "1",
                                destinationId = "10", subscriptionId = wanted, storedSubscriptionId = stored),
                        ),
                    ),
                ),
            ).split(0)
        assertFalse(billOf(stored = "8", wanted = "8").containsKey("bill_id"))
        assertEquals("", billOf(stored = "8", wanted = null).str("bill_id"))
        assertEquals("5", billOf(stored = "8", wanted = "5").str("bill_id"))
        assertEquals("5", billOf(stored = null, wanted = "5").str("bill_id"))
        assertEquals("", billOf(stored = null, wanted = null).str("bill_id"))
        assertEquals("", billOf(type = TransactionType.DEPOSIT, stored = "8", wanted = "8").str("bill_id"))
        // A split added to the transaction has nothing stored.
        assertEquals("8", billOf(stored = null, wanted = "8", journalId = null).str("bill_id"))
    }

    /** An expense the user edits; [from] = it was stored in other currencies than its new own account has. */
    private fun edited(
        currency: String?,
        foreign: Pair<String, String>? = null,
        type: TransactionType = TransactionType.WITHDRAWAL,
        journalId: String? = "9",
        from: StoredCurrencies? = StoredCurrencies("CZK", null),
    ) =
        TransactionDraft(
            type = type,
            splits = listOf(
                SplitDraft(journalId = journalId, date = date, amount = BigDecimal("25"), description = "Hotel", sourceId = "2", destinationId = "10",
                    currencyCode = currency, movedFrom = from,
                    foreignAmount = foreign?.let { BigDecimal(it.first) }, foreignCurrencyCode = foreign?.second),
            ),
        )

    @Test
    fun `update sends the currency of a split that moves to another one, a create leaves it to the server`() {
        // Without it the server changes the account and the number and keeps 25 CZK.
        val euros = json(WriteRequests.updateTransaction(edited("EUR"))).split(0)
        assertEquals("25", euros.str("amount"))
        assertEquals("EUR", euros.str("currency_code"))
        assertEquals("0", euros.str("foreign_amount"))
        assertFalse(euros.containsKey("foreign_currency_code"))
        // Both amounts of a transfer whose accounts changed places.
        val swapped = json(WriteRequests.updateTransaction(edited("EUR", "2500" to "CZK", TransactionType.TRANSFER, from = StoredCurrencies("CZK", "EUR")))).split(0)
        assertEquals(listOf("EUR", "2500", "CZK"), listOf("currency_code", "foreign_amount", "foreign_currency_code").map { swapped.str(it) })
        // A split that stays may be stored in another currency than the form shows.
        assertFalse(json(WriteRequests.updateTransaction(edited("CZK", from = null))).split(0).containsKey("currency_code"))
        assertFalse(json(WriteRequests.updateTransaction(edited(null))).split(0).containsKey("currency_code"))
        assertFalse(json(WriteRequests.createTransaction(edited("EUR", journalId = null))).split(0).containsKey("currency_code"))
        // A system type keeps what it has.
        assertFalse(json(WriteRequests.updateTransaction(edited("EUR", type = TransactionType.RECONCILIATION))).split(0).containsKey("currency_code"))
    }

    @Test
    fun `a foreign amount is cleared also when the split changes to its currency`() {
        // The server compares the foreign currency (the stored one unless another is sent) with the new currency first
        // and stops when they are equal: 625 CZK (25 EUR) changed to 25 EUR would keep its foreign 25 EUR.
        val from = StoredCurrencies("CZK", "EUR")
        for (foreign in listOf(null, "25" to "EUR", "25" to " eur ")) {
            val split = json(WriteRequests.updateTransaction(edited("EUR", foreign, from = from))).split(0)
            assertEquals("0", split.str("foreign_amount"), "$foreign")
            assertEquals("CZK", split.str("foreign_currency_code"), "$foreign")
        }
        // Another foreign amount goes as it is.
        val dollars = json(WriteRequests.updateTransaction(edited("EUR", "27" to "USD", from = from))).split(0)
        assertEquals("27" to "USD", dollars.str("foreign_amount") to dollars.str("foreign_currency_code"))
        // Another foreign currency, or the same currency as before: nothing in the way of clearing.
        for (other in listOf(StoredCurrencies("CZK", "USD"), StoredCurrencies("EUR", "CZK"), null)) {
            assertFalse(json(WriteRequests.updateTransaction(edited("EUR", from = other))).split(0).containsKey("foreign_currency_code"), "$other")
        }
    }

    @Test
    fun `foreign amount only together with its currency`() {
        val draft = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            splits = listOf(SplitDraft(date = date, amount = BigDecimal("25.00"), description = "Káva", sourceId = "1",
                destinationName = "Kavárna", foreignAmount = BigDecimal("1.00"), foreignCurrencyCode = "EUR")),
        )
        val split = json(WriteRequests.createTransaction(draft)).split(0)
        assertEquals("1.00", split.str("foreign_amount"))
        assertEquals("EUR", split.str("foreign_currency_code"))

        val withoutCurrency = draft.copy(splits = listOf(draft.splits[0].copy(foreignCurrencyCode = null)))
        assertFalse(json(WriteRequests.createTransaction(withoutCurrency)).split(0).containsKey("foreign_amount"))
    }

    @Test
    fun `invalid drafts are rejected locally`() {
        val zero = TransactionDraft(TransactionType.WITHDRAWAL, splits = listOf(SplitDraft(date = date, amount = BigDecimal.ZERO, description = "x")))
        val error = assertThrows(FireflyException.Validation::class.java) { WriteRequests.createTransaction(zero) }
        assertTrue(error.fieldErrors.containsKey("transactions.0.amount"))

        val noSplits = TransactionDraft(TransactionType.WITHDRAWAL, splits = emptyList())
        assertThrows(FireflyException.Validation::class.java) { WriteRequests.createTransaction(noSplits) }

        val credit = TransactionDraft(TransactionType.LIABILITY_CREDIT, splits = listOf(SplitDraft(date = date, amount = BigDecimal.ONE, description = "x")))
        assertThrows(FireflyException.Validation::class.java) { WriteRequests.createTransaction(credit) }
        val reconciliation = credit.copy(type = TransactionType.RECONCILIATION)
        // Only the correction of a reconciliation is created by the app (ui/reconcile).
        assertEquals("reconciliation", json(WriteRequests.createTransaction(reconciliation)).split(0).str("type"))
        // On update a system type is simply not sent, so the server keeps the stored one.
        assertFalse(json(WriteRequests.updateTransaction(credit)).split(0).containsKey("type"))
        assertFalse(json(WriteRequests.updateTransaction(reconciliation)).split(0).containsKey("type"))
        assertEquals("transfer", WriteRequests.writeType(TransactionType.TRANSFER))
    }

    // ---- Piggy banks ----

    private val piggyBank = PiggyBank(
        id = "1",
        name = "Dovolená",
        currency = Currency("31", "CZK", "Kč", 2, "Czech koruna"),
        targetAmount = BigDecimal("20000.00"),
        currentAmount = BigDecimal("7000.00"),
        leftToSave = BigDecimal("13000.00"),
        percentage = 35.0,
        startDate = null,
        targetDate = null,
        accounts = listOf(
            PiggyBankAccount("1", "Běžný účet", BigDecimal("2000.00")),
            PiggyBankAccount("2", "Spořicí účet", BigDecimal("5000.00")),
        ),
        groupTitle = null,
        notes = null,
        active = true,
        order = 1,
    )

    @Test
    fun `piggy bank change sends the new absolute amount and every account`() {
        val body = WriteRequests.piggyBankAmount(piggyBank, "2", BigDecimal("500"))
        val json = FireflyJson.encodeToString(PiggyBankUpdateRequest.serializer(), body)
        assertEquals("""{"accounts":[{"account_id":"1"},{"account_id":"2","current_amount":"5500.00"}]}""", json)

        val removal = WriteRequests.piggyBankAmount(piggyBank, "1", BigDecimal("-2000"))
        assertEquals("0.00", removal.accounts[0].currentAmount)
    }

    @Test
    fun `piggy bank change is validated locally`() {
        val tooMuchOut = assertThrows(FireflyException.Validation::class.java) {
            WriteRequests.piggyBankAmount(piggyBank, "1", BigDecimal("-2000.01"))
        }
        assertTrue(tooMuchOut.fieldErrors.containsKey("accounts.0.current_amount"))
        assertThrows(FireflyException.Validation::class.java) {
            WriteRequests.piggyBankAmount(piggyBank, "2", BigDecimal("13000.01"))
        }
        assertThrows(FireflyException.Validation::class.java) {
            WriteRequests.piggyBankAmount(piggyBank, "99", BigDecimal("1"))
        }
        // Exactly reaching the target is fine.
        assertEquals("18000.00", WriteRequests.piggyBankAmount(piggyBank, "2", BigDecimal("13000")).accounts[1].currentAmount)
    }

    @Test
    fun `only a change whose answer was lost passes for one that is stored already`() {
        fun check(accountId: String, delta: String, expected: String?, vararg lost: String) =
            WriteRequests.piggyBankRetryCheck(piggyBank, accountId, BigDecimal(delta), expected?.let(::BigDecimal), lost.map(::BigDecimal))

        fun refused(delta: String, expected: String, vararg lost: String) =
            assertThrows(FireflyException.Validation::class.java) { check("2", delta, expected, *lost) }.fieldErrors.keys
        assertEquals(WriteRequests.PiggyRetry.APPLY, check("2", "500", null))
        // Unchanged since the user started.
        assertEquals(WriteRequests.PiggyRetry.APPLY, check("2", "500", "5000"))
        assertEquals(WriteRequests.PiggyRetry.APPLY, check("2", "500", "5000", "500"))
        // An earlier attempt whose answer was lost was stored.
        assertEquals(WriteRequests.PiggyRetry.ALREADY_APPLIED, check("2", "500", "4500", "500"))
        assertEquals(WriteRequests.PiggyRetry.ALREADY_APPLIED, check("1", "-500", "2500", "-300", "-500.00"))
        // The same without such an attempt: somebody else added the same amount. Another amount: changed meanwhile.
        assertEquals(setOf("accounts.1.current_amount"), refused("500", "4500"))
        assertEquals(setOf("accounts.1.current_amount"), refused("500", "4500", "300"))
        assertEquals(setOf("accounts.1.current_amount"), refused("500", "4000", "500"))
        // An unknown account is reported by the body builder.
        assertEquals(WriteRequests.PiggyRetry.APPLY, check("99", "500", "1"))
    }
}
