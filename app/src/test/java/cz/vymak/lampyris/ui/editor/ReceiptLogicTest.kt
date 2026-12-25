package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.ReceiptItem
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class ReceiptLogicTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val checking = AccountField(text = "Běžný účet", id = "1", type = API_TYPE_ASSET, currency = czk)
    private val formDate = LocalDate.of(2026, 12, 10)
    private val formTime = LocalTime.of(14, 35)

    private fun scan(
        merchant: String? = "Albert",
        date: LocalDate? = LocalDate.of(2026, 12, 8),
        total: String? = "486.50",
        currency: String? = "CZK",
        description: String? = "Nákup potravin",
        category: String? = "Potraviny",
        notes: String? = "Rohlík 10× 3,90 Kč\nMléko 2× 24,90 Kč",
        warnings: List<String> = emptyList(),
    ) = ReceiptScan(
        merchant = merchant,
        date = date,
        total = total?.let(::BigDecimal),
        currencyCode = currency,
        items = listOf(ReceiptItem("Rohlík", BigDecimal.TEN, BigDecimal("39.00"))),
        description = description,
        categoryName = category,
        notes = notes,
        warnings = warnings,
    )

    private fun form(
        type: TransactionType = TransactionType.WITHDRAWAL,
        splits: List<SplitForm> = listOf(SplitForm(key = 1)),
    ) = EditorForm(type = type, asset = checking, date = formDate, time = formTime, splits = splits)

    private val albertAccount = AccountField(text = "Albert", id = "20", type = API_TYPE_EXPENSE)

    // ---- withReceipt ----

    @Test
    fun `what a picked account has replaced does not come back after a receipt`() {
        val replaced = ReplacedAmount("486,50", "CZK", "12000", null, "486,50", "EUR", null)
        val moved = form(splits = listOf(SplitForm(key = 1, amount = "486,50", replaced = replaced)))
        assertNull(moved.withReceipt(scan(), albertAccount, amountDecimals = 2).splits.single().replaced)
        assertNull(moved.withReceipt(scan(total = null), albertAccount, amountDecimals = 2).splits.single().replaced)
    }

    @Test
    fun `fills the only split and the date but keeps the time of day`() {
        val result = form().withReceipt(scan(), albertAccount, amountDecimals = 2)

        val split = result.splits.single()
        assertEquals("486,50", split.amount)
        assertEquals("Nákup potravin", split.description)
        assertEquals(albertAccount, split.counterparty)
        assertEquals("Potraviny", split.category)
        assertEquals("Rohlík 10× 3,90 Kč\nMléko 2× 24,90 Kč", split.notes)
        assertEquals(LocalDate.of(2026, 12, 8), result.date)
        assertTrue(result.dateChosen, "it does not move on with the day")
        assertEquals(formTime, result.time)
        assertEquals(checking, result.asset)
        assertEquals(TransactionType.WITHDRAWAL, result.type)
    }

    @Test
    fun `a whole total is written without decimals and a negative one as its size`() {
        assertEquals("250", form().withReceipt(scan(total = "250.00"), null, 2).splits.single().amount)
        // The foreign amount of a duplicated payment abroad belongs to its old amount only.
        val abroad = form().let { f -> f.copy(splits = f.splits.map { it.copy(amount = "450", foreignAmount = "18", foreignCurrencyCode = "EUR") }) }
        abroad.withReceipt(scan(total = "200"), null, 2).splits.single().let {
            assertEquals("200", it.amount)
            assertEquals("", it.foreignAmount)
            assertEquals("", it.foreignCurrencyCode)
        }
        assertEquals("18", abroad.withReceipt(scan(total = "450"), null, 2).splits.single().foreignAmount)
        assertEquals("99,90", form().withReceipt(scan(total = "-99.90"), null, 2).splits.single().amount)
    }

    @Test
    fun `missing values of the receipt keep what the form has`() {
        val filled = form(
            splits = listOf(
                SplitForm(
                    key = 1,
                    amount = "100",
                    description = "Moje",
                    counterparty = AccountField(text = "Lidl"),
                    category = "Jídlo",
                    notes = "Poznámka",
                ),
            ),
        )
        val empty = scan(
            merchant = null,
            date = null,
            total = null,
            description = null,
            category = " ",
            notes = null,
        )

        val result = filled.withReceipt(empty, counterparty = null, amountDecimals = 2)

        assertEquals(filled, result)
    }

    @Test
    fun `zero total keeps the typed amount`() {
        val typed = form(splits = listOf(SplitForm(key = 1, amount = "12")))
        assertEquals("12", typed.withReceipt(scan(total = "0"), null, 2).splits.single().amount)
    }

    @Test
    fun `merchant is the description when the scan has none`() {
        val result = form().withReceipt(scan(description = "  "), null, 2)
        assertEquals("Albert", result.splits.single().description)
    }

    @Test
    fun `notes are appended after the existing ones and not repeated`() {
        val withNotes = form(splits = listOf(SplitForm(key = 1, notes = "Platba kartou")))

        val once = withNotes.withReceipt(scan(notes = "Chléb 1× 45,90 Kč"), null, 2)
        assertEquals("Platba kartou\n\nChléb 1× 45,90 Kč", once.splits.single().notes)

        val twice = once.withReceipt(scan(notes = "Chléb 1× 45,90 Kč"), null, 2)
        assertEquals("Platba kartou\n\nChléb 1× 45,90 Kč", twice.splits.single().notes)
    }

    @Test
    fun `a split transaction gets the receipt in its first split only`() {
        val split = form(
            splits = listOf(
                SplitForm(key = 1, amount = "300", description = "Jídlo"),
                SplitForm(key = 2, amount = "150", description = "Drogerie", category = "Domácnost"),
            ),
        )

        val result = split.withReceipt(scan(), albertAccount, 2)

        assertEquals("486,50", result.splits[0].amount)
        assertEquals("Nákup potravin", result.splits[0].description)
        assertEquals(albertAccount, result.splits[0].counterparty)
        assertEquals(split.splits[1], result.splits[1])
    }

    @Test
    fun `a transfer has no counterparty to fill`() {
        val transfer = form(type = TransactionType.TRANSFER)
        val result = transfer.withReceipt(scan(), albertAccount, 2)
        assertEquals(AccountField(), result.splits.single().counterparty)
        assertEquals("486,50", result.splits.single().amount)
    }

    @Test
    fun `a deposit gets the merchant as its source`() {
        val shop = AccountField(text = "Albert", id = "30", type = API_TYPE_REVENUE)
        val result = form(type = TransactionType.DEPOSIT).withReceipt(scan(), shop, 2)
        assertEquals(shop, result.splits.single().counterparty)
    }

    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)
    private val euros = scan(currency = "EUR", total = "12.4")

    /** 12,40 € was filled in as 12,40 Kč. */
    @Test
    fun `a total in another currency is the foreign amount and saving asks for the amount`() {
        val filled = form(splits = listOf(SplitForm(key = 1, amount = "50"))).withReceipt(euros, albertAccount, 2, "CZK")
        filled.splits.single().let {
            assertEquals(Triple("", "12,40", "EUR"), Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode))
            assertEquals(albertAccount to "Potraviny", it.counterparty to it.category)
        }
        assertEquals(LocalDate.of(2026, 12, 8), filled.date)
        val result = receiptResultOf(euros, filled, "CZK")
        assertEquals("EUR" to true, result.receiptCurrency to result.foreignFilled)
        // The same currency, or an account whose currency is not known.
        for (currency in listOf("EUR", null)) {
            val same = form().withReceipt(euros, null, 2, currency).splits.single()
            assertEquals("12,40" to "", same.amount to same.foreignAmount)
        }
    }

    @Test
    fun `a foreign total has the decimals of its currency`() {
        fun foreign(code: String, total: String) =
            form().withReceipt(scan(currency = code, total = total), null, 2, "CZK").splits.single().foreignAmount
        assertEquals("1,500", foreign("KWD", "1.5"))
        assertEquals("12,40", foreign("USD", "12.400"))
        assertEquals("12,35", foreign("USD", "12.345"))
        assertEquals("12", foreign("JPY", "12"))
        // Nothing is rounded away where they are not known, nor reads as thousands.
        assertEquals("0,00125", foreign("BTC", "0.00125"))
        assertEquals("1,1250", foreign("BTC", "1.125"))
    }

    @Test
    fun `a transfer takes what arrives on the other account, only in its currency`() {
        val transfer = form(type = TransactionType.TRANSFER)
            .copy(destination = AccountField(text = "Eurový účet", id = "3", type = API_TYPE_ASSET, currency = eur))
        fun filled(code: String) = transfer.withReceipt(scan(currency = code, total = "20"), null, 2, "CZK").splits.single()
        filled("EUR").let {
            assertEquals(Triple("", "20", "EUR"), Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode))
            assertEquals(eur, it.knownForeignCurrency)
        }
        filled("USD").let { assertEquals("" to "", it.amount to it.foreignAmount) }
    }

    @Test
    fun `a payment abroad keeps what it was booked as when its receipt is read later`() {
        val paid = form(splits = listOf(SplitForm(key = 1, amount = "312,15", foreignAmount = "12,4", foreignCurrencyCode = "EUR")))
        val filled = paid.withReceipt(euros, null, 2, "CZK")
        filled.splits.single().let {
            assertEquals(Triple("312,15", "12,4", "EUR"), Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode))
        }
        assertNull(receiptResultOf(euros, filled, "CZK").receiptCurrency)
        // Another receipt is another payment.
        paid.withReceipt(scan(currency = "EUR", total = "8"), null, 2, "CZK").splits.single().let {
            assertEquals(Triple("", "8", "EUR"), Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode))
        }
        // Without a total there is nothing to replace.
        assertEquals("312,15", paid.withReceipt(scan(currency = "EUR", total = null), null, 2, "CZK").splits.single().amount)
    }

    /** The booked amount had to be typed again. */
    @Test
    fun `a stored payment keeps its amount and only gets the foreign one`() {
        fun stored(change: SplitForm.() -> SplitForm = { this }) =
            form(splits = listOf(SplitForm(key = 1, journalId = "11", amount = "310,25").change()))
        fun EditorForm.amounts() = splits.first().let { Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode) }
        val filled = stored().withReceipt(euros, null, 2, "CZK")
        assertEquals(Triple("310,25", "12,40", "EUR"), filled.amounts())
        assertNull(receiptResultOf(euros, filled, "CZK").receiptCurrency, "nothing is missing")
        val other = stored { copy(foreignAmount = "8", foreignCurrencyCode = "USD") }
        assertEquals(Triple("310,25", "12,40", "EUR"), other.withReceipt(euros, null, 2, "CZK").amounts())
        // A transfer takes no amount in a third currency.
        assertEquals(Triple("310,25", "", ""), stored().copy(type = TransactionType.TRANSFER).withReceipt(euros, null, 2, "CZK").amounts())
        // Without an amount there is nothing to keep, and a copy is another payment.
        assertEquals(Triple("", "12,40", "EUR"), stored { copy(amount = "") }.withReceipt(euros, null, 2, "CZK").amounts())
        assertEquals(Triple("", "12,40", "EUR"), stored { copy(journalId = null) }.withReceipt(euros, null, 2, "CZK").amounts())
    }

    @Test
    fun `an account of the wrong type is used by name only`() {
        // The type was switched to a deposit while an expense account was looked up.
        val result = form(type = TransactionType.DEPOSIT).withReceipt(scan(), albertAccount, 2)
        assertEquals(AccountField(text = "Albert"), result.splits.single().counterparty)
    }

    @Test
    fun `undo restores the form from before the scan`() {
        // The ViewModel keeps the form it called withReceipt on; withReceipt never changes it.
        val before = form(splits = listOf(SplitForm(key = 1, amount = "10", notes = "a")))
        val snapshot = before.copy()

        val after = before.withReceipt(scan(), albertAccount, 2)

        assertNotEquals(before, after)
        assertEquals(snapshot, before)
        assertEquals(before.splits.single().key, after.splits.single().key)
    }

    @Test
    fun `filled fields cover what withReceipt can change`() {
        val fields = receiptFilledFields(7).map { it.field }.toSet()
        assertEquals(
            setOf(
                EditorField.DATE,
                EditorField.AMOUNT,
                EditorField.DESCRIPTION,
                EditorField.COUNTERPARTY,
                EditorField.CATEGORY,
                EditorField.NOTES,
                EditorField.FOREIGN_AMOUNT,
                EditorField.FOREIGN_CURRENCY,
            ),
            fields,
        )
        assertTrue(receiptFilledFields(7).filter { it.field != EditorField.DATE }.all { it.splitKey == 7L })
    }

    // ---- Counterparty ----

    private fun suggestion(id: String, name: String) =
        AccountSuggestion(id = id, name = name, nameWithBalance = null, type = API_TYPE_EXPENSE, currency = null)

    @Test
    fun `merchant matches an existing account ignoring case`() {
        val field = receiptCounterparty("ALBERT", listOf(suggestion("5", "Albert Hypermarket"), suggestion("6", "Albert")))
        assertEquals(AccountField(text = "Albert", id = "6", type = API_TYPE_EXPENSE), field)
    }

    @Test
    fun `an exact name wins over a case-insensitive one`() {
        val field = receiptCounterparty("albert", listOf(suggestion("6", "Albert"), suggestion("7", "albert")))
        assertEquals("7", field?.id)
    }

    @Test
    fun `without a match the merchant is free text`() {
        assertEquals(AccountField(text = "Pekárna U Nás"), receiptCounterparty(" Pekárna U Nás ", listOf(suggestion("5", "Pekárna"))))
        assertNull(receiptCounterparty("  ", listOf(suggestion("5", "Albert"))))
        assertNull(receiptCounterparty(null, emptyList()))
    }

    @Test
    fun `counterparty type follows the transaction type`() {
        assertEquals(API_TYPE_EXPENSE, receiptCounterpartyType(TransactionType.WITHDRAWAL))
        assertEquals(API_TYPE_REVENUE, receiptCounterpartyType(TransactionType.DEPOSIT))
        assertNull(receiptCounterpartyType(TransactionType.TRANSFER))
    }

    // ---- Notes, currency, result ----

    @Test
    fun `appendNotes handles blanks`() {
        assertEquals("", appendNotes("", null))
        assertEquals("x", appendNotes("x", "   "))
        assertEquals("položky", appendNotes("  ", " položky "))
        assertEquals("a\n\nb", appendNotes("a\n", "b"))
    }

    @Test
    fun `currency mismatch only for a different known code`() {
        assertEquals("EUR", receiptCurrencyMismatch("eur", "CZK"))
        assertNull(receiptCurrencyMismatch("CZK", "czk"))
        assertNull(receiptCurrencyMismatch(null, "CZK"))
        assertNull(receiptCurrencyMismatch("EUR", null))
        assertNull(receiptCurrencyMismatch("Kč", "CZK"))
    }

    @Test
    fun `result keeps distinct warnings and the foreign currency`() {
        val result = receiptResultOf(
            scan(currency = "EUR", warnings = listOf(" Součet nesedí. ", "Součet nesedí.", "")),
            form(),
            accountCurrency = "CZK",
        )
        assertEquals(listOf("Součet nesedí."), result.warnings)
        assertEquals("EUR", result.receiptCurrency)
        assertEquals("CZK", result.accountCurrency)
        assertTrue(result.canUndo)
        assertNull(receiptResultOf(scan(), form(), "CZK").receiptCurrency)
    }

    // ---- Error messages ----

    @Test
    fun `each AI error has its Czech message`() {
        assertEquals(R.string.editor_receipt_error_invalid_key, receiptErrorMessage(AiException.InvalidKey()).res)
        assertEquals(R.string.editor_receipt_error_not_configured, receiptErrorMessage(AiException.NotConfigured()).res)
        assertEquals(R.string.editor_receipt_error_permission, receiptErrorMessage(AiException.PermissionDenied("x")).res)
        assertEquals(R.string.editor_receipt_error_quota, receiptErrorMessage(AiException.QuotaExceeded(null)).res)
        assertEquals(R.string.editor_receipt_error_model, receiptErrorMessage(AiException.ModelNotFound("m")).res)
        assertEquals(R.string.editor_receipt_error_blocked, receiptErrorMessage(AiException.Blocked("SPII")).res)
        // The repository's Czech reason is shown as it is; a blank one falls back to the generic text.
        val truncated = receiptErrorMessage(AiException.Unreadable("Odpověď modelu byla zkrácená."))
        assertEquals(R.string.editor_receipt_error_unreadable_detail, truncated.res)
        assertEquals(listOf<Any>("Odpověď modelu byla zkrácená."), truncated.args)
        assertEquals(R.string.editor_receipt_error_unreadable, receiptErrorMessage(AiException.Unreadable(" ")).res)
        assertEquals(R.string.editor_receipt_error_network, receiptErrorMessage(AiException.Network(IOException())).res)
        val server = receiptErrorMessage(AiException.Server(503, "overloaded"))
        assertEquals(R.string.editor_receipt_error_server, server.res)
        assertEquals(listOf<Any>(503), server.args)
        assertTrue(server.long)
        // No "HTTP 0" for an answer that was not a Gemini response, and local storage is not blamed on Google.
        assertEquals(R.string.editor_receipt_error_server_unknown, receiptErrorMessage(AiException.Server(0, "x")).res)
        assertEquals(R.string.editor_receipt_error_storage, receiptErrorMessage(AiException.Storage(IOException())).res)
    }

    @Test
    fun `a photo that cannot be read and other errors`() {
        assertEquals(R.string.editor_receipt_error_photo, receiptErrorMessage(IOException("decode")).res)
        assertEquals(R.string.editor_receipt_error_photo, receiptErrorMessage(SecurityException("grant")).res)
        assertEquals(R.string.editor_receipt_error_generic, receiptErrorMessage(IllegalStateException()).res)
    }

    @Test
    fun `the amount in the currency of a loan goes when the receipt names a payee`() {
        val euroLoan = AccountField(text = "Půjčka", id = "9", type = "Loan", currency = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2))
        val instalment = form(splits = listOf(SplitForm(key = 1, amount = "1000", counterparty = euroLoan, foreignAmount = "40")))
        val filled = instalment.withReceipt(scan(total = null), albertAccount, 2).splits.single()
        assertEquals(Triple(albertAccount, "1000", ""), Triple(filled.counterparty, filled.amount, filled.foreignAmount))
        assertEquals("40", instalment.withReceipt(scan(merchant = null, total = null), null, 2).splits.single().foreignAmount)
    }

    @Test
    fun `withReceipt keeps the same form instance values when nothing applies`() {
        val base = form(type = TransactionType.TRANSFER)
        val nothing = scan(merchant = null, date = null, total = null, description = null, category = null, notes = null)
        assertEquals(base, base.withReceipt(nothing, null, 2))
        assertSame(base.asset, base.withReceipt(nothing, null, 2).asset)
    }
}
