package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.ParsedTransaction
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class SentenceLogicTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)
    private val jpy = Currency(id = "3", code = "JPY", symbol = "¥", decimals = 0)

    private val checking = AccountField(text = "ČSOB osobní", id = "1", type = API_TYPE_ASSET, currency = czk)
    private val card = AccountField(text = "KB+", id = "2", type = API_TYPE_ASSET, currency = czk)
    private val wallet = AccountField(text = "Peněženka", id = "3", type = API_TYPE_ASSET, currency = czk)
    private val euroAccount = AccountField(text = "Eurový účet", id = "4", type = API_TYPE_ASSET, currency = eur)
    private val loan = AccountField(text = "Hypotéka", id = "5", type = "Mortgage", currency = czk)
    private val ownAccounts = listOf(checking, card, wallet, euroAccount, loan)

    private val categories = listOf("Auto", "Potraviny", "Výplata")
    private val budgets = listOf(Suggestion("10", "Auto a doprava"), Suggestion("11", "Jídlo"), Suggestion(null, "Bez id"))

    private val formDate = LocalDate.of(2026, 12, 10)
    private val formTime = LocalTime.of(14, 35)

    private fun form(
        type: TransactionType = TransactionType.WITHDRAWAL,
        asset: AccountField = AccountField(),
        destination: AccountField = AccountField(),
        splits: List<SplitForm> = listOf(SplitForm(key = 1)),
    ) = EditorForm(type = type, asset = asset, destination = destination, date = formDate, time = formTime, splits = splits)

    private fun parsed(
        type: String? = "withdrawal",
        amount: String? = "1250",
        date: LocalDate? = LocalDate.of(2026, 12, 9),
        description: String? = "Tankování",
        source: String? = null,
        destination: String? = null,
        counterparty: String? = null,
        category: String? = "Auto",
        budget: String? = "Auto a doprava",
        tags: List<String> = emptyList(),
        warnings: List<String> = emptyList(),
        currency: String? = null,
    ) = ParsedTransaction(
        type = type,
        amount = amount?.let(::BigDecimal),
        currencyCode = currency,
        date = date,
        description = description,
        sourceAccount = source,
        destinationAccount = destination,
        counterparty = counterparty,
        category = category,
        budget = budget,
        tags = tags,
        warnings = warnings,
    )

    private fun EditorForm.apply(
        parsed: ParsedTransaction,
        counterparty: AccountField? = null,
        tags: List<String> = emptyList(),
        fallbackCurrency: Currency? = czk,
    ) = withParsedSentence(parsed, ownAccounts, counterparty, categories, budgets, tags, fallbackCurrency)

    private val shell = AccountField(text = "Shell", id = "20", type = API_TYPE_EXPENSE)

    // ---- Withdrawals ----

    @Test
    fun `a withdrawal fills the own account, the first split and the date but keeps the time of day`() {
        val result = form(asset = wallet).apply(
            parsed(source = "KB+", counterparty = "Shell", tags = listOf("auto")),
            counterparty = shell,
            tags = listOf("auto"),
        )

        assertEquals(TransactionType.WITHDRAWAL, result.type)
        assertEquals(card, result.asset)
        assertEquals(LocalDate.of(2026, 12, 9), result.date)
        assertTrue(result.dateChosen, "it does not move on with the day")
        assertEquals(formTime, result.time)
        val split = result.splits.single()
        assertEquals("1250", split.amount)
        assertEquals("Tankování", split.description)
        assertEquals(shell, split.counterparty)
        assertEquals("Auto", split.category)
        assertEquals("10", split.budgetId)
        assertEquals("Auto a doprava", split.budgetName)
        assertEquals(listOf("auto"), split.tags)
    }

    @Test
    fun `what a picked account has replaced does not come back after a sentence`() {
        val replaced = ReplacedAmount("1250", "CZK", "30000", null, "1250", "EUR", null)
        val base = form(asset = checking)
        val moved = base.copy(splits = base.splits.map { it.copy(amount = "1250", replaced = replaced) })
        for (amount in listOf("1250", null)) assertNull(moved.apply(parsed(amount = amount)).splits.first().replaced)
    }

    @Test
    fun `without an own account in the sentence the account already in the form stays`() {
        val result = form(asset = checking).apply(parsed(source = null))

        assertEquals(checking, result.asset)
    }

    @Test
    fun `own account names are matched exactly first, then ignoring case`() {
        val result = form().apply(parsed(source = "peněženka"))

        assertEquals(wallet, result.asset)
    }

    @Test
    fun `names that are not in the lists sent leave the form as it was`() {
        val start = form(
            asset = checking,
            splits = listOf(SplitForm(key = 1, category = "Potraviny", budgetId = "11", budgetName = "Jídlo")),
        )

        val result = start.apply(parsed(source = "Neznámý účet", category = "Neznámá", budget = "Neznámý"))

        assertEquals(checking, result.asset)
        val split = result.splits.single()
        assertEquals("Potraviny", split.category)
        assertEquals("11", split.budgetId)
        assertEquals("Jídlo", split.budgetName)
    }

    @Test
    fun `a category and a budget get their stored spelling, and a budget without an id is never used`() {
        val result = form().apply(parsed(category = "auto", budget = "jídlo"))
        assertEquals("Auto", result.splits.single().category)
        assertEquals("11", result.splits.single().budgetId)
        assertEquals("Jídlo", result.splits.single().budgetName)

        val noId = form().apply(parsed(budget = "Bez id"))
        assertNull(noId.splits.single().budgetId)
        assertNull(noId.splits.single().budgetName)
    }

    @Test
    fun `missing values keep what the form already has`() {
        val start = form(
            asset = checking,
            splits = listOf(
                SplitForm(
                    key = 1,
                    amount = "99",
                    description = "Oběd",
                    counterparty = shell,
                    category = "Potraviny",
                    tags = listOf("práce"),
                ),
            ),
        )

        val result = start.apply(
            parsed(type = null, amount = null, date = null, description = null, category = null, budget = null),
        )

        assertEquals(start, result)
    }

    @Test
    fun `the form is never changed in place`() {
        val start = form(asset = checking)
        val copy = start.copy()

        start.apply(parsed(type = "deposit", source = "KB+", counterparty = "Zaměstnavatel"))

        assertEquals(copy, start)
    }

    @Test
    fun `the amount is written in the own account's currency and as its size`() {
        assertEquals("12,50", form(asset = euroAccount).apply(parsed(amount = "12.5")).splits.single().amount)
        assertEquals("99,90", form(asset = checking).apply(parsed(amount = "-99.90")).splits.single().amount)
        val yen = AccountField(text = "Yen", id = "9", type = API_TYPE_ASSET, currency = jpy)
        assertEquals(
            "1250",
            form(asset = yen).withParsedSentence(parsed(amount = "1250.00"), listOf(yen), null, categories, budgets, emptyList(), czk)
                .splits.single().amount,
        )
        // No own account yet: the fallback (primary) currency decides the decimals.
        assertEquals("1250,75", form().apply(parsed(amount = "1250.75"), fallbackCurrency = null).splits.single().amount)
    }

    @Test
    fun `a zero amount is not written`() {
        val start = form(splits = listOf(SplitForm(key = 1, amount = "100")))

        assertEquals("100", start.apply(parsed(amount = "0")).splits.single().amount)
    }

    @Test
    fun `without a description the counterparty's name becomes the description`() {
        val result = form().apply(parsed(description = "  ", counterparty = "Shell"), counterparty = shell)

        assertEquals("Shell", result.splits.single().description)
    }

    @Test
    fun `tags are added to the ones already typed without duplicates`() {
        val start = form(splits = listOf(SplitForm(key = 1, tags = listOf("Auto"))))

        val result = start.apply(parsed(), tags = listOf("auto", "dovolená"))

        assertEquals(listOf("Auto", "dovolená"), result.splits.single().tags)
    }

    // ---- Type switches ----

    @Test
    fun `a deposit switches the type, drops the budget and takes the own account from the destination`() {
        val start = form(
            asset = card,
            splits = listOf(SplitForm(key = 1, budgetId = "10", budgetName = "Auto a doprava")),
        )
        val employer = AccountField(text = "Zaměstnavatel", id = "30", type = API_TYPE_REVENUE)

        val result = start.apply(
            parsed(
                type = "deposit",
                amount = "45000",
                description = "Výplata",
                destination = "ČSOB osobní",
                counterparty = "Zaměstnavatel",
                category = "Výplata",
                budget = "Jídlo",
            ),
            counterparty = employer,
        )

        assertEquals(TransactionType.DEPOSIT, result.type)
        assertEquals(checking, result.asset)
        val split = result.splits.single()
        assertEquals(employer, split.counterparty)
        assertEquals("Výplata", split.category)
        assertNull(split.budgetId)
        assertNull(split.budgetName)
        assertEquals("45000", split.amount)
    }

    @Test
    fun `a deposit also accepts its own account as the source the AI returned`() {
        val result = form().apply(parsed(type = "deposit", source = "Peněženka", budget = null))

        assertEquals(wallet, result.asset)
    }

    @Test
    fun `a counterparty of the wrong type is used by name only`() {
        // The expense account was looked up, but the sentence turned out to be a deposit.
        val result = form().apply(parsed(type = "deposit", counterparty = "Shell"), counterparty = shell)

        assertEquals(AccountField(text = "Shell"), result.splits.single().counterparty)
    }

    @Test
    fun `a transfer fills both own accounts and no counterparty`() {
        val start = form(splits = listOf(SplitForm(key = 1, counterparty = shell)))

        val result = start.apply(
            parsed(type = "transfer", description = "Spoření", source = "ČSOB osobní", destination = "KB+", budget = "Jídlo"),
            counterparty = shell,
        )

        assertEquals(TransactionType.TRANSFER, result.type)
        assertEquals(checking, result.asset)
        assertEquals(card, result.destination)
        val split = result.splits.single()
        assertTrue(split.counterparty.isBlank)
        assertNull(split.budgetId)
    }

    @Test
    fun `a transfer to the same account leaves the destination empty`() {
        val same = form().apply(parsed(type = "transfer", source = "KB+", destination = "KB+"))
        assertEquals(card, same.asset)
        assertTrue(same.destination.isBlank)

        // Only the destination named: the account already in the form stays the source.
        val onlyTarget = form(asset = checking).apply(parsed(type = "transfer", destination = "Peněženka"))
        assertEquals(checking, onlyTarget.asset)
        assertEquals(wallet, onlyTarget.destination)
    }

    @Test
    fun `a transfer between an account and a liability is a payment to it or money from it`() {
        val sentence = parsed(type = "transfer", amount = "12000", description = null, source = "KB+", destination = "Hypotéka", budget = "Jídlo")
        for (type in listOf(TransactionType.WITHDRAWAL, TransactionType.TRANSFER)) {
            val paid = form(type = type, asset = checking).apply(sentence)
            assertEquals(Triple(TransactionType.WITHDRAWAL, card, loan), Triple(paid.type, paid.asset, paid.splits.single().counterparty))
            assertTrue(paid.destination.isBlank)
            assertEquals("Hypotéka" to "11", paid.splits.single().let { it.description to it.budgetId })
            assertTrue(paid.validate(czk).isEmpty())
        }
        val borrowed = form(asset = checking).apply(parsed(type = "transfer", source = "Hypotéka", destination = "KB+"))
        assertEquals(Triple(TransactionType.DEPOSIT, card, loan), Triple(borrowed.type, borrowed.asset, borrowed.splits.single().counterparty))

        // Only the loan named: it is paid from the account in the form, or from the one the user picks.
        val named = parsed(type = "transfer", destination = "Hypotéka")
        assertEquals(checking to loan, form(asset = checking).apply(named).let { it.asset to it.splits.single().counterparty })
        assertEquals(AccountField() to loan, form().apply(named).let { it.asset to it.splits.single().counterparty })
    }

    @Test
    fun `an amount in the loan's currency is its foreign amount, one in a third currency is left out`() {
        val euroLoan = AccountField(text = "Půjčka", id = "6", type = "Loan", currency = eur)
        fun paid(currency: String) = form(asset = checking).withParsedSentence(
            parsed(type = "transfer", amount = "40", currency = currency, destination = "Půjčka"),
            ownAccounts + euroLoan, null, categories, budgets, emptyList(), czk,
        ).splits.single()
        assertEquals(Triple("", "40", "EUR"), paid("EUR").let { Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode) })
        assertEquals(Triple("", "", ""), paid("USD").let { Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode) })
        assertEquals(Triple("40", "", ""), paid("CZK").let { Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode) })
    }

    @Test
    fun `an unknown type keeps the form's type`() {
        val start = form(type = TransactionType.DEPOSIT)

        assertEquals(TransactionType.DEPOSIT, start.apply(parsed(type = "reconciliation", budget = null)).type)
        assertEquals(TransactionType.DEPOSIT, start.apply(parsed(type = null, budget = null)).type)
    }

    @Test
    fun `a type the editor cannot change is left alone`() {
        val start = form(type = TransactionType.OPENING_BALANCE)

        assertSame(start, start.apply(parsed()))
    }

    @Test
    fun `the AI's type names map to the editable types only`() {
        assertEquals(TransactionType.WITHDRAWAL, parsedTransactionType("withdrawal"))
        assertEquals(TransactionType.DEPOSIT, parsedTransactionType(" Deposit "))
        assertEquals(TransactionType.TRANSFER, parsedTransactionType("TRANSFER"))
        assertNull(parsedTransactionType("opening balance"))
        assertNull(parsedTransactionType(""))
        assertNull(parsedTransactionType(null))
    }

    // ---- Tags ----

    @Test
    fun `only existing tags are kept, with their stored spelling`() {
        val result = matchSentenceTags(
            proposed = listOf("Auto", " dovolená ", "nový", "", "AUTO", "Nový"),
            existing = listOf("auto", "Dovolená", "dovolená 2026"),
        )

        assertEquals(listOf("auto", "Dovolená"), result.kept)
        assertEquals(listOf("nový"), result.skipped)
    }

    // ---- Context ----

    private fun account(
        id: String,
        name: String,
        type: AccountType = AccountType.ASSET,
        active: Boolean = true,
    ) = Account(
        id = id,
        name = name,
        type = type,
        role = null,
        currency = czk,
        balance = BigDecimal.ZERO,
        balanceInPrimary = null,
        active = active,
        includeInNetWorth = true,
        accountNumber = null,
        iban = null,
        liabilityType = if (type == AccountType.LIABILITY) "loan" else null,
        liabilityDirection = null,
        notes = null,
        lastActivity = null,
        order = null,
        groupTitle = null,
    )

    @Test
    fun `only active asset and liability accounts are offered`() {
        val accounts = listOf(
            account("1", "ČSOB osobní"),
            account("2", "Starý účet", active = false),
            account("3", "Půjčka", type = AccountType.LIABILITY),
            account("4", "Shell", type = AccountType.EXPENSE),
            account("5", "  "),
            account("1", "ČSOB osobní"),
        )

        assertEquals(listOf("1", "3"), ownSentenceAccounts(accounts).map { it.id })
    }

    @Test
    fun `the context holds trimmed distinct names and the preferred default account`() {
        val own = ownSentenceAccounts(listOf(account("1", "ČSOB osobní"), account("2", " KB+ "), account("3", "Peněženka")))

        val context = sentenceParseContext(
            today = formDate,
            ownAccounts = own,
            categories = listOf("Auto", " Auto ", "", "Potraviny"),
            budgets = budgets,
            // The form's account is not an own active account (e.g. an expense account): the next one wins.
            preferredAccountIds = listOf("99", null, "2"),
            currencyCode = " CZK ",
        )

        assertEquals(formDate, context.today)
        assertEquals(listOf("ČSOB osobní", "KB+", "Peněženka"), context.accounts)
        assertEquals(listOf("Auto", "Potraviny"), context.categories)
        assertEquals(listOf("Auto a doprava", "Jídlo"), context.budgets)
        assertEquals("KB+", context.defaultAccount)
        assertEquals("CZK", context.currencyCode)
    }

    @Test
    fun `without a usable preferred account there is no default and a blank currency is dropped`() {
        val context = sentenceParseContext(
            today = formDate,
            ownAccounts = emptyList(),
            categories = emptyList(),
            budgets = emptyList(),
            preferredAccountIds = listOf(null, "1"),
            currencyCode = " ",
        )

        assertNull(context.defaultAccount)
        assertNull(context.currencyCode)
        assertTrue(context.accounts.isEmpty())
    }

    // ---- Result and fields ----

    @Test
    fun `the result card shows the AI's warnings once and the skipped tags`() {
        val result = sentenceResultOf(
            parsed(warnings = listOf(" Nepodařilo se určit účet. ", "", "Nepodařilo se určit účet.")),
            skippedTags = listOf("nový"),
            form = form(asset = checking),
            fallbackCurrency = czk,
        )

        assertEquals(AiFillSource.SENTENCE, result.source)
        assertEquals(listOf("Nepodařilo se určit účet."), result.warnings)
        assertEquals(listOf("nový"), result.skippedTags)
        assertNull(result.receiptCurrency)
        assertTrue(result.canUndo)
    }

    // ---- Currency named in the sentence ----

    @Test
    fun `an amount in another currency than the account's goes into the foreign amount and the amount stays empty`() {
        val sentence = parsed(amount = "20", currency = "EUR", source = "ČSOB osobní")
        val result = form(asset = wallet, splits = listOf(SplitForm(key = 1, amount = "99"))).apply(sentence)

        assertEquals(checking, result.asset)
        val split = result.splits.single()
        assertEquals("", split.amount, "never 20 Kč")
        assertEquals("20", split.foreignAmount)
        assertEquals("EUR", split.foreignCurrencyCode)
        assertNull(split.knownForeignCurrency)

        val shown = sentenceResultOf(sentence, emptyList(), result, czk)
        assertEquals("EUR", shown.receiptCurrency)
        assertEquals("CZK", shown.accountCurrency)
        assertTrue(shown.foreignFilled)
    }

    @Test
    fun `the currency is compared with the chosen account, not the primary currency`() {
        val sentence = parsed(amount = "12", currency = "EUR", source = "Eurový účet")
        val result = form().apply(sentence, fallbackCurrency = czk)

        assertEquals(euroAccount, result.asset)
        assertEquals("12", result.splits.single().amount)
        assertEquals("", result.splits.single().foreignAmount)
        assertNull(sentenceResultOf(sentence, emptyList(), result, czk).receiptCurrency, "no false warning")

        // The same currency as the account, or none at all, fills the amount as before.
        assertEquals("1250", form(asset = checking).apply(parsed(currency = "CZK")).splits.single().amount)
    }

    @Test
    fun `a transfer in another currency fills only the destination amount of a two-currency transfer`() {
        val toEuro = parsed(type = "transfer", amount = "100", currency = "EUR", source = "ČSOB osobní", destination = "Eurový účet")
        val twoCurrencies = form(type = TransactionType.TRANSFER).apply(toEuro)
        assertEquals("", twoCurrencies.splits.single().amount)
        assertEquals("100", twoCurrencies.splits.single().foreignAmount)
        assertEquals(eur, twoCurrencies.splits.single().knownForeignCurrency)
        assertTrue(sentenceResultOf(toEuro, emptyList(), twoCurrencies, czk).foreignFilled)

        val sameCurrency = parsed(type = "transfer", amount = "100", currency = "EUR", source = "ČSOB osobní", destination = "KB+")
        val result = form(type = TransactionType.TRANSFER).apply(sameCurrency)
        assertEquals("", result.splits.single().amount)
        assertEquals("", result.splits.single().foreignAmount)
        val shown = sentenceResultOf(sameCurrency, emptyList(), result, czk)
        assertEquals("EUR", shown.receiptCurrency)
        assertEquals(false, shown.foreignFilled)
    }

    @Test
    fun `the fields a fill can change lose their server errors`() {
        val fields = sentenceFilledFields(7)

        assertTrue(FieldKey(EditorField.ASSET) in fields)
        assertTrue(FieldKey(EditorField.DESTINATION) in fields)
        assertTrue(FieldKey(EditorField.DATE) in fields)
        assertTrue(FieldKey(EditorField.AMOUNT, 7) in fields)
        assertTrue(FieldKey(EditorField.COUNTERPARTY, 7) in fields)
        assertTrue(FieldKey(EditorField.BUDGET, 7) in fields)
        assertTrue(FieldKey(EditorField.TAGS, 7) in fields)
        assertTrue(FieldKey(EditorField.NOTES, 7) !in fields)
    }

    // ---- Voice ----

    @Test
    fun `the best transcript goes into the field`() {
        assertEquals(VoiceInput.Text("včera benzín 1250"), voiceInputOf(-1, listOf("  ", " včera benzín 1250 ", "jiné")))
    }

    @Test
    fun `recognizer results map to Czech messages, a cancel stays silent`() {
        assertEquals(VoiceInput.Failed(R.string.editor_voice_no_match), voiceInputOf(-1, emptyList()))
        assertEquals(VoiceInput.Failed(R.string.editor_voice_no_match), voiceInputOf(-1, null))
        assertEquals(VoiceInput.Cancelled, voiceInputOf(0, null))
        assertEquals(VoiceInput.Failed(R.string.editor_voice_no_match), voiceInputOf(1, null))
        assertEquals(VoiceInput.Failed(R.string.editor_voice_failed), voiceInputOf(2, null))
        assertEquals(VoiceInput.Failed(R.string.editor_voice_failed), voiceInputOf(3, null))
        assertEquals(VoiceInput.Failed(R.string.editor_voice_network), voiceInputOf(4, null))
        assertEquals(VoiceInput.Failed(R.string.editor_voice_audio), voiceInputOf(5, null))
    }

    // ---- Errors ----

    @Test
    fun `sentence errors speak of the sentence, key and quota problems read as for receipts`() {
        assertEquals(R.string.editor_sentence_error_not_configured, sentenceErrorMessage(AiException.NotConfigured()).res)
        assertEquals(R.string.editor_sentence_error_blocked, sentenceErrorMessage(AiException.Blocked("SAFETY")).res)
        assertEquals(R.string.editor_sentence_error_unreadable, sentenceErrorMessage(AiException.Unreadable(" ")).res)
        assertEquals(R.string.editor_receipt_error_quota, sentenceErrorMessage(AiException.QuotaExceeded(null)).res)
        assertEquals(R.string.editor_receipt_error_invalid_key, sentenceErrorMessage(AiException.InvalidKey()).res)
        assertEquals(R.string.editor_sentence_error_generic, sentenceErrorMessage(IllegalStateException("x")).res)
        assertTrue(sentenceErrorMessage(AiException.Network(java.io.IOException("down"))).long)
    }

    @Test
    fun `an unreadable answer shows the repository's reason`() {
        val message = sentenceErrorMessage(AiException.Unreadable("Odpověď modelu nemá očekávaný formát."))

        assertEquals(R.string.editor_receipt_error_unreadable_detail, message.res)
        assertEquals(listOf("Odpověď modelu nemá očekávaný formát."), message.args)
    }
}
