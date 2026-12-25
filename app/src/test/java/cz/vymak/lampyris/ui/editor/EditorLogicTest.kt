package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.StoredCurrencies
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class EditorLogicTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)
    private val date = LocalDate.of(2026, 12, 10)
    private val stored = OffsetDateTime.of(2026, 12, 10, 14, 35, 0, 0, ZoneOffset.ofHours(1))

    private val checking = AccountField(text = "Běžný účet", id = "1", type = API_TYPE_ASSET, currency = czk)
    private val savings = AccountField(text = "Spořicí účet", id = "2", type = API_TYPE_ASSET, currency = czk)
    private val euroAccount = AccountField(text = "Eurový účet", id = "3", type = API_TYPE_ASSET, currency = eur)

    private fun split(
        journalId: String,
        type: TransactionType,
        amount: String,
        description: String,
        sourceId: String?,
        sourceName: String?,
        sourceType: String?,
        destinationId: String?,
        destinationName: String?,
        destinationType: String?,
        foreignAmount: String? = null,
        foreignCurrency: Currency? = null,
        budgetId: String? = null,
        subscriptionId: String? = null,
        currency: Currency = czk,
    ) = TransactionSplit(
        journalId = journalId,
        type = type,
        date = stored,
        amount = BigDecimal(amount),
        currency = currency,
        foreignAmount = foreignAmount?.let(::BigDecimal),
        foreignCurrency = foreignCurrency,
        description = description,
        sourceId = sourceId,
        sourceName = sourceName,
        sourceType = sourceType,
        destinationId = destinationId,
        destinationName = destinationName,
        destinationType = destinationType,
        categoryId = "7",
        categoryName = "Potraviny",
        budgetId = budgetId,
        budgetName = budgetId?.let { "Rozpočet $it" },
        subscriptionId = subscriptionId,
        subscriptionName = subscriptionId?.let { "Předplatné $it" },
        tags = listOf("týden"),
        notes = "Poznámka",
        reconciled = false,
        hasAttachments = false,
        order = 0,
    )

    private fun withdrawalGroup() = TransactionGroup(
        id = "641",
        title = "Nákup Albert",
        splits = listOf(
            split(
                "11", TransactionType.WITHDRAWAL, "300.000000000000", "Jídlo",
                "1", "Běžný účet", API_TYPE_ASSET, "20", "Albert", API_TYPE_EXPENSE,
                budgetId = "3", subscriptionId = "9",
            ),
            split(
                "12", TransactionType.WITHDRAWAL, "150.500000000000", "Drogerie",
                "1", "Běžný účet", API_TYPE_ASSET, "99", "(cash)", API_TYPE_CASH,
            ),
        ),
    )

    private fun keys(): () -> Long {
        var key = 0L
        return { ++key }
    }

    private fun form(
        type: TransactionType = TransactionType.WITHDRAWAL,
        asset: AccountField = checking,
        destination: AccountField = AccountField(),
        splits: List<SplitForm> = listOf(SplitForm(key = 1, amount = "450", description = "Nákup")),
        groupTitle: String = "",
    ) = EditorForm(
        type = type,
        groupTitle = groupTitle,
        asset = asset,
        destination = destination,
        date = date,
        time = LocalTime.of(14, 35),
        splits = splits,
    )

    // ---- Building the form ----

    @Test
    fun initialTypeAcceptsNamesAndApiValues() {
        assertEquals(TransactionType.WITHDRAWAL, initialTypeOf(null))
        assertEquals(TransactionType.DEPOSIT, initialTypeOf("DEPOSIT"))
        assertEquals(TransactionType.TRANSFER, initialTypeOf("transfer"))
        assertEquals(TransactionType.WITHDRAWAL, initialTypeOf("OPENING_BALANCE"))
        assertEquals(TransactionType.WITHDRAWAL, initialTypeOf("nonsense"))
    }

    @Test
    fun editKeepsJournalIdsAndMapsAccounts() {
        val keys = keys()
        val form = withdrawalGroup().toEditorForm(keepJournalIds = true, date = date, time = LocalTime.of(14, 35), nextKey = keys)
        assertEquals(TransactionType.WITHDRAWAL, form.type)
        assertEquals("Nákup Albert", form.groupTitle)
        assertEquals("1", form.asset.id)
        assertEquals(czk, form.asset.currency)
        assertEquals(listOf("11", "12"), form.splits.map { it.journalId })
        assertEquals("300", form.splits[0].amount)
        assertEquals("150,50", form.splits[1].amount)
        assertEquals("20", form.splits[0].counterparty.id)
        assertEquals("Albert", form.splits[0].counterparty.text)
        // The cash account is shown as an empty counterparty.
        assertTrue(form.splits[1].counterparty.isBlank)
        assertEquals("3", form.splits[0].budgetId)
        assertEquals("9", form.splits[0].subscriptionId)
        assertEquals(listOf("týden"), form.splits[0].tags)
        assertEquals("Poznámka", form.splits[0].notes)
        assertEquals(listOf(1L, 2L), form.splits.map { it.key })
    }

    @Test
    fun duplicateDropsJournalIds() {
        val form = withdrawalGroup().toEditorForm(keepJournalIds = false, date = date, time = null, nextKey = keys())
        assertTrue(form.splits.all { it.journalId == null })
        assertNull(form.time)
    }

    @Test
    fun transferInTwoCurrenciesUsesForeignCurrencyForDestination() {
        val group = TransactionGroup(
            id = "1",
            title = null,
            splits = listOf(
                split(
                    "5", TransactionType.TRANSFER, "2500", "Spoření",
                    "1", "Běžný účet", API_TYPE_ASSET, "3", "Eurový účet", API_TYPE_ASSET,
                    foreignAmount = "100.000000000000", foreignCurrency = eur,
                ),
            ),
        )
        val form = group.toEditorForm(keepJournalIds = true, date = date, time = null, nextKey = keys())
        assertEquals(eur, form.destination.currency)
        assertEquals("100", form.splits[0].foreignAmount)
        assertEquals("EUR", form.splits[0].foreignCurrencyCode)
        assertTrue(form.foreignRequired)
        assertTrue(form.splits[0].counterparty.isBlank)
    }

    @Test
    fun storedTimeAtMidnightMeansNoTime() {
        assertNull(OffsetDateTime.of(2026, 12, 10, 0, 0, 0, 0, ZoneOffset.UTC).toFormTime())
        assertEquals(LocalTime.of(14, 35), stored.toFormTime())
        assertEquals(date, stored.toFormDate())
    }

    // ---- Type change ----

    @Test
    fun typeChangeClearsIncompatibleFields() {
        val start = form(
            splits = listOf(
                SplitForm(
                    key = 1,
                    amount = "450",
                    description = "Nákup",
                    counterparty = AccountField(text = "Albert", id = "20", type = API_TYPE_EXPENSE),
                    budgetId = "3",
                    budgetName = "Jídlo",
                    subscriptionId = "9",
                    foreignAmount = "18",
                    foreignCurrencyCode = "EUR",
                ),
            ),
        )
        val deposit = start.withType(TransactionType.DEPOSIT)
        val split = deposit.splits.single()
        assertEquals(TransactionType.DEPOSIT, deposit.type)
        assertEquals(checking, deposit.asset)
        assertEquals("Albert", split.counterparty.text)
        assertNull(split.counterparty.id)
        assertNull(split.budgetId)
        assertNull(split.subscriptionId)
        assertEquals("18", split.foreignAmount)
        assertEquals("450", split.amount)

        val transfer = start.withType(TransactionType.TRANSFER)
        assertTrue(transfer.splits.single().counterparty.isBlank)
        assertEquals("", transfer.splits.single().foreignAmount)
        assertTrue(transfer.destination.isBlank)
    }

    // ---- Validation ----

    @Test
    fun validFormHasNoErrors() {
        assertTrue(form().validate(czk).isEmpty())
    }

    @Test
    fun missingValuesAreNotEagerButMalformedAreEager() {
        val errors = form(
            asset = AccountField(),
            splits = listOf(SplitForm(key = 1), SplitForm(key = 2, amount = "12.3.4", description = "x")),
        ).validate(czk)
        val missingAmount = errors.getValue(FieldKey(EditorField.AMOUNT, 1))
        assertEquals(R.string.editor_error_amount_required, missingAmount.res)
        assertFalse(missingAmount.eager)
        assertFalse(errors.getValue(FieldKey(EditorField.DESCRIPTION, 1)).eager)
        assertFalse(errors.getValue(FieldKey(EditorField.ASSET)).eager)
        val malformed = errors.getValue(FieldKey(EditorField.AMOUNT, 2))
        assertEquals(R.string.editor_error_amount_invalid, malformed.res)
        assertTrue(malformed.eager)
        assertEquals(R.string.editor_error_group_title_required, errors.getValue(FieldKey(EditorField.GROUP_TITLE)).res)
    }

    @Test
    fun zeroAmountIsRejected() {
        val errors = form(splits = listOf(SplitForm(key = 1, amount = "0", description = "x"))).validate(czk)
        assertEquals(R.string.editor_error_amount_positive, errors.getValue(FieldKey(EditorField.AMOUNT, 1)).res)
    }

    @Test
    fun transferNeedsTwoDifferentAccounts() {
        val missing = form(type = TransactionType.TRANSFER).validate(czk)
        assertEquals(R.string.editor_error_account_required, missing.getValue(FieldKey(EditorField.DESTINATION)).res)
        val same = form(type = TransactionType.TRANSFER, destination = checking).validate(czk)
        val error = same.getValue(FieldKey(EditorField.DESTINATION))
        assertEquals(R.string.editor_error_same_account, error.res)
        assertTrue(error.eager)
        assertTrue(form(type = TransactionType.TRANSFER, destination = savings).validate(czk).isEmpty())
    }

    @Test
    fun transferInTwoCurrenciesNeedsForeignAmount() {
        val transfer = form(type = TransactionType.TRANSFER, destination = euroAccount)
        assertEquals(
            R.string.editor_error_foreign_amount_required,
            transfer.validate(czk).getValue(FieldKey(EditorField.FOREIGN_AMOUNT, 1)).res,
        )
        val complete = transfer.copy(splits = listOf(transfer.splits.single().copy(foreignAmount = "18,40")))
        assertTrue(complete.validate(czk).isEmpty())
    }

    @Test
    fun foreignAmountOfWithdrawalNeedsCurrencyCode() {
        val withdrawal = form(splits = listOf(SplitForm(key = 1, amount = "450", description = "x", foreignAmount = "18")))
        assertEquals(
            R.string.editor_error_currency_required,
            withdrawal.validate(czk).getValue(FieldKey(EditorField.FOREIGN_CURRENCY, 1)).res,
        )
    }

    // ---- Draft ----

    @Test
    fun withdrawalDraftUsesIdsForPickedAndNamesForTypedAccounts() {
        val draft = form(
            splits = listOf(
                SplitForm(
                    key = 1,
                    journalId = "11",
                    amount = "1 249,90",
                    description = " Nákup ",
                    counterparty = AccountField(text = "Albert", id = "20", type = API_TYPE_EXPENSE),
                    category = " Potraviny ",
                    budgetId = "3",
                    tags = listOf("týden"),
                    tagInput = "rodina, Týden",
                    notes = "  ",
                    subscriptionId = "9",
                ),
                SplitForm(key = 2, amount = "50", description = "Taška", counterparty = AccountField(text = "Nový obchod")),
            ),
            groupTitle = " Albert ",
        ).toDraft(stored, czk)
        assertEquals(TransactionType.WITHDRAWAL, draft.type)
        assertEquals("Albert", draft.groupTitle)
        assertTrue(draft.applyRules)
        assertTrue(draft.fireWebhooks)
        val first = draft.splits[0]
        assertEquals("11", first.journalId)
        assertEquals(0, BigDecimal("1249.90").compareTo(first.amount))
        assertEquals("Nákup", first.description)
        assertEquals("1", first.sourceId)
        assertEquals("20", first.destinationId)
        assertEquals("Potraviny", first.categoryName)
        assertEquals("3", first.budgetId)
        assertEquals(listOf("týden", "rodina"), first.tags)
        assertNull(first.notes)
        assertEquals("9", first.subscriptionId)
        assertEquals(stored, first.date)
        val second = draft.splits[1]
        assertNull(second.journalId)
        assertNull(second.destinationId)
        assertEquals("Nový obchod", second.destinationName)
        assertEquals("1", second.sourceId)
    }

    @Test
    fun singleSplitDraftHasNoGroupTitle() {
        assertNull(form(groupTitle = "Ignorováno").toDraft(stored, czk).groupTitle)
    }

    @Test
    fun depositDraftPutsOwnAccountOnDestination() {
        val draft = form(
            type = TransactionType.DEPOSIT,
            splits = listOf(
                SplitForm(key = 1, amount = "25000", description = "Výplata", counterparty = AccountField(text = "Zaměstnavatel"), budgetId = "3"),
            ),
        ).toDraft(stored, czk)
        val split = draft.splits.single()
        assertEquals("1", split.destinationId)
        assertNull(split.sourceId)
        assertEquals("Zaměstnavatel", split.sourceName)
        assertNull(split.budgetId)
    }

    @Test
    fun transferDraftSendsDestinationCurrencyAsForeign() {
        val draft = form(
            type = TransactionType.TRANSFER,
            destination = euroAccount,
            splits = listOf(SplitForm(key = 1, amount = "2500", description = "Spoření", foreignAmount = "100", foreignCurrencyCode = "USD")),
        ).toDraft(stored, czk)
        val split = draft.splits.single()
        assertEquals("1", split.sourceId)
        assertEquals("3", split.destinationId)
        assertEquals(0, BigDecimal("100").compareTo(split.foreignAmount))
        assertEquals("EUR", split.foreignCurrencyCode)
    }

    private fun withdrawalWithForeign(amount: String, currency: Currency) = TransactionGroup(
        id = "1",
        title = null,
        splits = listOf(
            split(
                "5", TransactionType.WITHDRAWAL, "450", "Nákup",
                "1", "Běžný účet", API_TYPE_ASSET, "20", "Obchod", API_TYPE_EXPENSE,
                foreignAmount = amount, foreignCurrency = currency,
            ),
        ),
    )

    @Test
    fun foreignAmountWithThreeDecimalsRoundTrips() {
        val kwd = Currency(id = "9", code = "KWD", symbol = "KD", decimals = 3)
        for (stored in listOf("12.345000000000", "12.300000000000")) {
            val form = withdrawalWithForeign(stored, kwd)
                .toEditorForm(keepJournalIds = true, date = date, time = null, nextKey = keys())
            assertTrue(form.validate(czk).isEmpty(), "valid: $stored")
            val split = form.toDraft(this.stored, czk).splits.single()
            assertEquals(0, BigDecimal(stored).compareTo(split.foreignAmount), "round trip of $stored: ${split.foreignAmount}")
            assertEquals("KWD", split.foreignCurrencyCode)
        }
    }

    @Test
    fun foreignAmountWithEightDecimalsValidatesAndRoundTrips() {
        val btc = Currency(id = "10", code = "BTC", symbol = "₿", decimals = 8)
        val form = withdrawalWithForeign("0.001234560000", btc)
            .toEditorForm(keepJournalIds = true, date = date, time = null, nextKey = keys())
        assertTrue(form.validate(czk).isEmpty())
        val split = form.toDraft(stored, czk).splits.single()
        assertEquals(0, BigDecimal("0.00123456").compareTo(split.foreignAmount))
        assertEquals("BTC", split.foreignCurrencyCode)
    }

    @Test
    fun foreignDecimalsApplyOnlyWhileTheStoredCodeIsKept() {
        val kwd = Currency(id = "9", code = "KWD", symbol = "KD", decimals = 3)
        val form = withdrawalWithForeign("12.345", kwd)
            .toEditorForm(keepJournalIds = true, date = date, time = null, nextKey = keys())
        val split = form.splits.single()
        assertEquals(kwd, form.foreignCurrencyOf(split))
        assertNull(form.foreignCurrencyOf(split.copy(foreignCurrencyCode = "USD")))
        assertEquals(kwd, form.foreignCurrencyOf(split.copy(foreignCurrencyCode = "kwd")))
    }

    @Test
    fun typedNamesBecomeExistingOnesThatDifferOnlyInCase() {
        val known = listOf(
            SuggestionItem(id = "20", name = "Rohlik.cz", accountType = API_TYPE_EXPENSE),
            SuggestionItem(id = "21", name = "rohlik.cz", accountType = API_TYPE_REVENUE),
        )
        val typed = form(
            splits = listOf(
                SplitForm(
                    key = 1, amount = "450", description = "Nákup",
                    counterparty = AccountField(text = "rohlik.cz"),
                    category = "jídlo", tags = listOf("týden", "Nový"),
                ),
            ),
        )
        val split = typed.withExistingNames(known, listOf("Jídlo", "jídla"), listOf("Týden")).splits.single()
        assertEquals("20", split.counterparty.id)
        assertEquals("Rohlik.cz", split.counterparty.text)
        assertEquals("Jídlo", split.category)
        assertEquals(listOf("Týden", "Nový"), split.tags)

        // An exact match wins, a picked account stays, unknown values are kept as typed.
        val exact = typed.withExistingNames(known, listOf("jídlo", "Jídlo"), emptyList()).splits.single()
        assertEquals("jídlo", exact.category)
        val picked = typed.copy(splits = listOf(typed.splits.single().copy(counterparty = AccountField(text = "rohlik.cz", id = "99"))))
        assertEquals("99", picked.withExistingNames(known, emptyList(), emptyList()).splits.single().counterparty.id)
        val deposit = typed.copy(type = TransactionType.DEPOSIT).withExistingNames(known, emptyList(), emptyList())
        assertEquals("21", deposit.splits.single().counterparty.id)
        val unknown = typed.withExistingNames(emptyList(), emptyList(), emptyList()).splits.single()
        assertNull(unknown.counterparty.id)
        assertEquals("rohlik.cz", unknown.counterparty.text)
    }

    @Test
    fun foreignCodeWithoutAmountIsNotSent() {
        val draft = form(
            splits = listOf(SplitForm(key = 1, amount = "10", description = "x", foreignCurrencyCode = "eur")),
        ).toDraft(stored, czk)
        assertNull(draft.splits.single().foreignAmount)
        assertNull(draft.splits.single().foreignCurrencyCode)
        val withAmount = form(
            splits = listOf(SplitForm(key = 1, amount = "10", description = "x", foreignAmount = "0,40", foreignCurrencyCode = "eur")),
        ).toDraft(stored, czk)
        assertEquals("EUR", withAmount.splits.single().foreignCurrencyCode)
    }

    @Test
    fun unchangedDateKeepsStoredValue() {
        val unchanged = form().dateTime(stored, date, LocalTime.of(14, 35))
        assertEquals(stored, unchanged)
        val zone = ZoneId.of("Europe/Prague")
        val changed = form().copy(time = null).dateTime(stored, date, LocalTime.of(14, 35), zone)
        assertEquals(OffsetDateTime.of(2026, 12, 10, 0, 0, 0, 0, ZoneOffset.ofHours(1)), changed)
        val fresh = form().dateTime(null, null, null, zone)
        assertEquals(OffsetDateTime.of(2026, 12, 10, 14, 35, 0, 0, ZoneOffset.ofHours(1)), fresh)
    }

    /** The phone in Prague, the server on UTC: the form shows the server's 14:35. */
    @Test
    fun aChangedTimeOfAServerInAnotherZoneIsMeantThere() {
        val prague = ZoneId.of("Europe/Prague")
        val utc = OffsetDateTime.of(2026, 12, 10, 14, 35, 0, 0, ZoneOffset.UTC)
        val later = form().copy(time = LocalTime.of(15, 35)).dateTime(utc, date, LocalTime.of(14, 35), prague)
        assertEquals(OffsetDateTime.of(2026, 12, 10, 15, 35, 0, 0, ZoneOffset.UTC), later)
        // The same zone: summer time counts again when the date moves there.
        val summer = form().copy(date = LocalDate.of(2026, 7, 1)).dateTime(stored, date, LocalTime.of(14, 35), prague)
        assertEquals(ZoneOffset.ofHours(2), summer.offset)
    }

    // ---- A new transaction left open until another day ----

    private val opened31 = form(splits = listOf(SplitForm(key = 1))).copy(date = LocalDate.of(2026, 12, 31), time = LocalTime.of(22, 41))
    private val newYear = LocalDate.of(2027, 1, 1)
    private val moved = opened31.movedToDay(newYear, LocalTime.of(9, 15))

    @Test
    fun anUntouchedNewTransactionMovesOnToTheCurrentDay() {
        fun EditorForm.day() = date to time
        assertEquals(newYear to LocalTime.of(9, 15), opened31.withBaselineDate(EditorMode.NEW, moved).day())
        val deposit = opened31.copy(type = TransactionType.DEPOSIT).withBaselineDate(EditorMode.NEW, moved)
        assertEquals(TransactionType.DEPOSIT to newYear, deposit.type to deposit.date)
        // A copy that nobody touched stays clean, and one without a time gets none.
        val copy = opened31.withBaselineDate(EditorMode.DUPLICATE, moved)
        assertEquals(newYear to LocalTime.of(9, 15), copy.day())
        assertFalse(copy.isDirty(EditorMode.DUPLICATE, moved))
        assertNull(opened31.copy(time = null).movedToDay(newYear, LocalTime.of(9, 15)).time)
        // A chosen date stays, even the day the editor was opened on.
        val chosen = opened31.copy(dateChosen = true)
        assertEquals(chosen, chosen.withBaselineDate(EditorMode.NEW, moved))
        assertFalse(chosen.isDirty(EditorMode.DUPLICATE, opened31))
    }

    @Test
    fun whatWasFilledInBeforeMidnightKeepsItsDay() {
        val filled = opened31.copy(splits = listOf(SplitForm(key = 1, amount = "129", description = "Káva")))
        assertEquals(filled, filled.withBaselineDate(EditorMode.NEW, moved))
        assertEquals(filled, filled.withBaselineDate(EditorMode.DUPLICATE, moved))
        // A receipt was attached, nothing typed yet.
        assertEquals(opened31, opened31.withBaselineDate(EditorMode.NEW, moved, filesAdded = true))
    }

    @Test
    fun withoutATimeOnlyTheDayIsSent() {
        val midnight = stored.toLocalDate().atStartOfDay().atOffset(stored.offset)
        assertTrue(form().copy(time = null).isDateOnly(null, null, null), "new")
        assertTrue(form().copy(time = null).isDateOnly(stored, date, LocalTime.of(14, 35)), "the time removed")
        assertTrue(form().copy(time = null, date = date.plusDays(1)).isDateOnly(midnight, date, null), "another day")
        assertFalse(form().copy(time = null).isDateOnly(midnight, date, null), "unchanged: the stored value goes back")
        assertFalse(form().isDateOnly(null, null, null), "with a time")
        assertTrue(form().copy(time = null).toDraft(stored, czk, dateOnly = true).splits.all { it.dateOnly })
    }

    @Test
    fun swappingATransferBetweenCurrenciesSwapsTheAmounts() {
        val transfer = form(splits = listOf(SplitForm(key = 1, amount = "100", foreignAmount = "2500", description = "x")))
            .copy(type = TransactionType.TRANSFER, asset = euroAccount, destination = checking)
        val split = transfer.withSwappedAccounts().also { assertTrue(it.validate(czk).isEmpty()) }.toDraft(stored, czk).splits.single()
        assertEquals("2500", split.amount.toPlainString())
        assertEquals("100", split.foreignAmount?.toPlainString())
        assertEquals("EUR", split.foreignCurrencyCode)
        // One currency: only the accounts change places.
        val same = transfer.copy(asset = checking.copy(id = "9"), destination = checking).withSwappedAccounts()
        assertEquals("100", same.splits.single().amount)
    }

    @Test
    fun aStoredTransactionMovedToAnAccountInAnotherCurrencySaysBothCurrencies() {
        val group = withdrawalGroup()
        val moved = opened(group).withPickedAccount(PickerTarget.ASSET, euroAccount)
        val sent = moved.toDraft(stored, moved.asset.currency, stored = group).splits
        assertTrue(sent.isNotEmpty())
        assertTrue(sent.all { it.currencyCode == "EUR" && it.movedFrom == StoredCurrencies("CZK", null) }, sent.toString())
        // A split added in the editor is not stored yet.
        val added = moved.copy(splits = moved.splits + SplitForm(key = 99, amount = "1", description = "x"))
        assertNull(added.toDraft(stored, moved.asset.currency, stored = group).splits.last().movedFrom)
    }

    // ---- An own account in another currency ----

    private val kwd = Currency(id = "3", code = "KWD", symbol = "KD", decimals = 3)

    private fun group(vararg splits: TransactionSplit) = TransactionGroup(id = "641", title = null, splits = splits.toList())

    private fun opened(group: TransactionGroup) = group.toEditorForm(keepJournalIds = true, date = date, time = LocalTime.of(14, 35), nextKey = keys())

    private fun spent(
        journalId: String = "11",
        amount: String = "100",
        currency: Currency = czk,
        foreign: Pair<String, Currency>? = null,
        to: AccountField = AccountField(text = "Albert", id = "20", type = API_TYPE_EXPENSE),
        type: TransactionType = TransactionType.WITHDRAWAL,
        from: AccountField = checking,
    ) = split(
        journalId, type, amount, "Nákup", from.id, from.text, from.type, to.id, to.text, to.type,
        foreignAmount = foreign?.first, foreignCurrency = foreign?.second, currency = currency,
    )

    private fun moved(form: EditorForm, group: TransactionGroup) =
        form.toDraft(stored, form.asset.currency, stored = group).splits.map { it.currencyCode to it.movedFrom }

    private val fromCrowns = StoredCurrencies("CZK", null)

    @Test
    fun aSplitThatMovesSaysWhatItIsStoredIn() {
        val expense = group(spent())
        assertEquals(listOf("EUR" to fromCrowns), moved(opened(expense).withPickedAccount(PickerTarget.ASSET, euroAccount), expense))
        val income = group(spent(type = TransactionType.DEPOSIT, from = AccountField(text = "Firma", id = "30", type = API_TYPE_REVENUE), to = checking))
        assertEquals(listOf("EUR" to fromCrowns), moved(opened(income).withPickedAccount(PickerTarget.ASSET, euroAccount), income))
        val transfer = group(spent(type = TransactionType.TRANSFER, amount = "2500", to = euroAccount, foreign = "100" to eur))
        assertEquals(listOf("EUR" to StoredCurrencies("CZK", "EUR")), moved(opened(transfer).withSwappedAccounts(), transfer))
    }

    @Test
    fun aSplitThatStaysKeepsTheCurrencyItIsStoredIn() {
        val expense = group(spent())
        assertEquals(listOf("CZK" to null), moved(opened(expense), expense))
        assertEquals(listOf("CZK" to null), moved(opened(expense).withPickedAccount(PickerTarget.ASSET, savings), expense))
        assertNull(opened(expense).withPickedAccount(PickerTarget.ASSET, euroAccount).toDraft(stored, eur).splits.single().movedFrom, "nothing stored")
        // Stored in another currency than the first split, by hand or before the account got another one: it stays so.
        val mixed = TransactionGroup(id = "641", title = "Nákup", splits = listOf(spent(), spent(journalId = "12", currency = eur)))
        assertEquals(listOf("CZK" to null, "CZK" to null), moved(opened(mixed).let { form -> form.copy(splits = form.splits.map { it.copy(notes = "x") }) }, mixed))
        // Only the split that really changes moves.
        val picked = opened(mixed).withPickedAccount(PickerTarget.ASSET, euroAccount)
        assertEquals(listOf("EUR" to fromCrowns, "EUR" to null), moved(picked, mixed))
        // Another account in the currency of the first split: the other one stays in its own.
        assertEquals(listOf("CZK" to null, "CZK" to null), moved(opened(mixed).withPickedAccount(PickerTarget.ASSET, savings), mixed))
    }

    @Test
    fun aForeignAmountInTheVeryCurrencyOfTheSplitIsNone() {
        val abroad = group(spent(foreign = "4" to eur))
        fun sent(form: EditorForm, group: TransactionGroup = abroad) =
            form.toDraft(stored, form.asset.currency, stored = group).splits.last().let { it.foreignAmount?.toPlainString() to it.foreignCurrencyCode }

        fun EditorForm.withCode(code: String) = copy(splits = splits.map { it.copy(foreignCurrencyCode = code) })
        assertEquals("4" to "EUR", sent(opened(abroad)))
        assertEquals("4" to "USD", sent(opened(abroad).withCode("usd")))
        assertEquals(null to null, sent(opened(abroad).withCode("CZK")))
        // A split stored in another currency than the first one has its own.
        val mixed = TransactionGroup(id = "641", title = "Nákup", splits = listOf(spent(), spent(journalId = "12", currency = eur, foreign = "4" to kwd)))
        assertEquals("4" to "CZK", sent(opened(mixed).withCode("CZK"), mixed))
        assertEquals(null to null, sent(opened(mixed).withCode("EUR"), mixed))
    }

    @Test
    fun theOnlyStoredSplitIsKnownInANewOneAndSoIsTheOtherSideOfAFormerTransfer() {
        // The server changes the only stored split into the only one sent, whether it has its id or not.
        val expense = group(spent())
        val replaced = opened(expense).withPickedAccount(PickerTarget.ASSET, euroAccount).copy(splits = listOf(SplitForm(key = 9, amount = "4", description = "x")))
        assertEquals(listOf("EUR" to fromCrowns), moved(replaced, expense))
        val transfer = group(spent(type = TransactionType.TRANSFER, from = euroAccount, currency = eur, to = checking, foreign = "2500" to czk))
        assertEquals(listOf("EUR" to StoredCurrencies("EUR", "CZK")), moved(opened(transfer).withType(TransactionType.DEPOSIT), transfer))
    }

    @Test
    fun theAmountPaidAbroadIsTakenInTheCurrencyOfTheNewAccount() {
        fun EditorForm.amounts() = splits.single().let { Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode) }
        val abroad = opened(group(spent(foreign = "4" to eur)))
        assertEquals(Triple("4", "", ""), abroad.withPickedAccount(PickerTarget.ASSET, euroAccount).amounts())
        assertEquals(Triple("100", "4", "EUR"), abroad.withPickedAccount(PickerTarget.ASSET, euroAccount.copy(currency = kwd)).amounts())
        assertEquals(Triple("100", "4", "EUR"), abroad.withPickedAccount(PickerTarget.ASSET, savings).amounts())
        val transfer = opened(group(spent(type = TransactionType.TRANSFER, amount = "2500", to = euroAccount, foreign = "100" to eur)))
        assertEquals(Triple("100", "", ""), transfer.withPickedAccount(PickerTarget.ASSET, euroAccount.copy(id = "6")).amounts())
    }

    @Test
    fun theReplacedAmountsComeBackWithAnAccountInTheFormerCurrency() {
        fun EditorForm.picked(vararg accounts: AccountField) = accounts.fold(this) { form, account -> form.withPickedAccount(PickerTarget.ASSET, account) }
        fun EditorForm.changed(change: (SplitForm) -> SplitForm) = copy(splits = splits.map(change))
        fun EditorForm.amounts() = splits.single().let { it.amount to it.foreignAmount }
        val start = opened(group(spent(foreign = "4" to eur)))
        assertEquals(start.splits, start.picked(euroAccount, savings).splits)
        assertEquals(start.splits, start.picked(euroAccount, euroAccount.copy(id = "4", currency = kwd), savings).splits)
        assertEquals("4" to "", start.picked(euroAccount, savings, euroAccount).amounts(), "and again")
        // Something else is there by now.
        assertEquals("5" to "", start.picked(euroAccount).changed { it.copy(amount = "5") }.picked(savings).amounts())
        val dollars = start.picked(euroAccount).changed { it.copy(foreignAmount = "6", foreignCurrencyCode = "USD") }
        assertEquals("4" to "6", dollars.picked(savings).amounts())
        assertEquals("4" to "", start.picked(euroAccount).withType(TransactionType.DEPOSIT).picked(savings).amounts())
        // An amount of a template is still one.
        val lunch = start.changed { it.copy(templateAmount = "100") }
        assertEquals(lunch.splits, lunch.picked(euroAccount, savings).splits)

        val loan = opened(group(spent(amount = "2500", foreign = "100" to eur, to = AccountField(text = "Půjčka", id = "8", type = "Loan"))))
        assertEquals(loan.splits, loan.picked(euroAccount, savings).splits)
        val transfer = opened(group(spent(type = TransactionType.TRANSFER, amount = "2500", to = euroAccount, foreign = "100" to eur)))
        val moved = transfer.picked(euroAccount.copy(id = "6"))
        assertEquals(transfer.splits, moved.picked(savings).splits)
        // The other account of my own is in another currency now: it gets no euros.
        val toCrowns = moved.withPickedAccount(PickerTarget.DESTINATION, savings).picked(checking)
        assertEquals("2500" to "", toCrowns.amounts())
        assertEquals("", toCrowns.splits.single().foreignCurrencyCode)
        val otherLoan = loan.picked(euroAccount).changed { it.copy(counterparty = mortgage) }
        assertEquals("2500" to "", otherLoan.picked(savings).amounts())
    }

    @Test
    fun aLiabilityInAnotherCurrencyIsNotLeftBehind() {
        fun problems(form: EditorForm, group: TransactionGroup, server: Boolean = true) =
            form.validate(form.asset.currency, server, group).values.map { it.res }
        val loan = AccountField(text = "Půjčka", id = "8", type = "Loan")
        val paidOff = group(spent(to = loan))
        assertEquals(emptyList<Int>(), problems(opened(paidOff), paidOff))
        val toEuros = opened(paidOff).withPickedAccount(PickerTarget.ASSET, euroAccount)
        assertEquals(listOf(R.string.editor_error_liability_moved), problems(toEuros, paidOff))
        assertEquals(emptyList<Int>(), problems(toEuros, paidOff, server = false), "the app's own ledger keeps both sides")
        // Picked again, the liability is known with its currency; the other amount would not help.
        val again = toEuros.copy(splits = toEuros.splits.map { it.copy(counterparty = loan.copy(currency = czk), foreignAmount = "100", foreignCurrencyCode = "CZK") })
        assertEquals(listOf(R.string.editor_error_liability_moved), problems(again, paidOff))
        // The loan is in euros itself: both sides are in euros then.
        val inEuro = group(spent(amount = "2500", foreign = "100" to eur, to = loan))
        val joined = opened(inEuro).withPickedAccount(PickerTarget.ASSET, euroAccount)
        assertEquals(emptyList<Int>(), problems(joined, inEuro))
        val instalment = joined.toDraft(stored, eur, stored = inEuro).splits.single()
        assertEquals(listOf("100", "EUR", null), listOf(instalment.amount.toPlainString(), instalment.currencyCode, instalment.foreignAmount))
        assertEquals(StoredCurrencies("CZK", "EUR"), instalment.movedFrom)
        // The same with a new one, whose loan was picked from the list.
        val new = paid(euroLoan, foreign = "18").withPickedAccount(PickerTarget.ASSET, euroAccount)
        assertEquals("18" to "", new.splits.single().let { it.amount to it.foreignAmount })

        // Money from a liability is stored in the currency of the liability: -100 € on the loan, +2 500 Kč on the account.
        val borrowed = group(spent(type = TransactionType.DEPOSIT, currency = eur, foreign = "2500" to czk, from = loan, to = checking))
        val other = opened(borrowed).withPickedAccount(PickerTarget.ASSET, savings)
        assertEquals(emptyList<Int>(), problems(other, borrowed))
        val kept = other.toDraft(stored, czk, stored = borrowed).splits.single()
        assertNull(kept.movedFrom)
        assertEquals(listOf("100", "2500", "CZK"), listOf(kept.amount.toPlainString(), kept.foreignAmount?.toPlainString(), kept.foreignCurrencyCode))
        val toEuro = opened(borrowed).withPickedAccount(PickerTarget.ASSET, euroAccount.copy(id = "6"))
        assertEquals(emptyList<Int>(), problems(toEuro, borrowed))
        val sent = toEuro.toDraft(stored, eur, stored = borrowed).splits.single()
        assertEquals(listOf("EUR", null, null), listOf(sent.currencyCode, sent.foreignAmount, sent.foreignCurrencyCode))
        assertEquals(StoredCurrencies("EUR", "CZK"), sent.movedFrom)
        assertEquals(
            listOf(R.string.editor_error_liability_moved),
            problems(opened(borrowed).withPickedAccount(PickerTarget.ASSET, euroAccount.copy(currency = kwd)), borrowed),
        )
    }

    @Test
    fun aStoredTransactionSaysWhichSubscriptionItIsLinkedTo() {
        val group = group(spent(journalId = "70").copy(subscriptionId = "8", subscriptionName = "Netflix"), spent(journalId = "71"))
        val loaded = opened(group)
        val edited = loaded.copy(
            splits = listOf(loaded.splits[1], loaded.splits[0].copy(subscriptionId = null), SplitForm(key = 3, amount = "1", description = "x")),
        )
        val sent = edited.toDraft(stored, czk, stored = group).splits
        assertEquals(listOf(null, "8", null), sent.map { it.storedSubscriptionId })
        assertEquals(listOf<String?>(null, null, null), sent.map { it.subscriptionId })
        assertEquals(listOf("8", null), loaded.toDraft(stored, czk, stored = group).splits.map { it.subscriptionId })
    }

    @Test
    fun onlyWhatTheUserHasEnteredTellsNewTransactionsApart() {
        fun draft(form: EditorForm = form(), zone: String = "Europe/Prague") =
            form.toDraft(form.dateTime(null, null, null, java.time.ZoneId.of(zone)), czk, dateOnly = form.time == null)
        val first = form(splits = listOf(SplitForm(key = 1, amount = "100", description = "Nákup", tags = listOf("a", "b"))))
        fun changed(change: (SplitForm) -> SplitForm) = draft(first.copy(splits = first.splits.map(change)))
        for (same in listOf(
            draft(first, zone = "America/Los_Angeles"), changed { it.copy(key = 9, amount = "100,00") }, changed { it.copy(tags = listOf("b", "a")) },
            draft(first.copy(asset = first.asset.copy(balance = BigDecimal("7"), balanceLabel = "7 Kč"))),
        )) {
            assertTrue(draft(first).saysTheSameAs(same) && same.saysTheSameAs(draft(first)), "$same")
        }
        for (other in listOf(
            draft(first.copy(date = first.date.plusDays(1))), draft(first.copy(time = LocalTime.of(1, 1))), draft(first.copy(asset = euroAccount)),
            changed { it.copy(amount = "101") }, changed { it.copy(description = "Nákupy") }, changed { it.copy(tags = listOf("a")) },
            changed { it.copy(notes = "x") }, changed { it.copy(category = "x") }, changed { it.copy(budgetId = "3") },
            changed { it.copy(counterparty = AccountField(text = "Obchod")) }, changed { it.copy(foreignAmount = "4", foreignCurrencyCode = "EUR") },
            draft(first.copy(groupTitle = "x", splits = first.splits + first.splits.single().copy(key = 2))),
        )) {
            assertFalse(draft(first).saysTheSameAs(other), "$other")
        }
    }

    @Test
    fun linksToSubscriptionsThatDoNotExistAreLeftOut() {
        val copy = form(
            splits = listOf("8" to "Netflix", "9" to "Spotify", null to null).mapIndexed { i, (id, name) ->
                SplitForm(key = i.toLong(), amount = "1", description = "x", subscriptionId = id, subscriptionName = name)
            },
        )
        val left = copy.withSubscriptionsOf(setOf("9", "10")).splits
        assertEquals(listOf(null, "9", null), left.map { it.subscriptionId })
        assertEquals(listOf(null, "Spotify", null), left.map { it.subscriptionName })
    }

    @Test
    fun aTypedCurrencyWithThreeDecimalsIsNotReadAsThousands() {
        val form = form(
            splits = listOf(SplitForm(key = 1, amount = "100", description = "x", foreignAmount = "12,345", foreignCurrencyCode = "tnd")),
        )
        assertTrue(form.validate(czk).isEmpty())
        assertEquals("12.345", form.toDraft(stored, czk).splits.single().foreignAmount?.toPlainString())
        val euro = form.copy(splits = form.splits.map { it.copy(foreignAmount = "12 345", foreignCurrencyCode = "EUR") })
        assertEquals("12345", euro.toDraft(stored, czk).splits.single().foreignAmount?.toPlainString())
    }

    @Test
    fun aClearedCounterpartyOfAStoredSplitIsSentAsEmpty() {
        val stored = withdrawalGroup().toEditorForm(keepJournalIds = true, date = date, time = null, nextKey = keys())
        val cleared = stored.copy(splits = stored.splits.map { it.copy(counterparty = AccountField()) }).toDraft(this.stored, czk)
        assertEquals("", cleared.splits.first().destinationName)
        assertNull(cleared.splits.first().destinationId)
        // A new split without one is a cash payment anyway.
        assertNull(form(splits = listOf(SplitForm(key = 1, amount = "1", description = "x"))).toDraft(this.stored, czk).splits.single().destinationName)
    }

    // ---- Loans, debts and mortgages as the counterparty ----

    private val mortgage = AccountField(text = "Hypotéka", id = "8", type = "Mortgage", currency = czk)
    private val euroLoan = AccountField(text = "Půjčka", id = "9", type = "Loan", currency = eur)

    private fun paid(to: AccountField, type: TransactionType = TransactionType.WITHDRAWAL, own: AccountField = checking, foreign: String = "") = form(
        type = type,
        asset = own,
        splits = listOf(SplitForm(key = 1, amount = "450", description = "Splátka", counterparty = to, foreignAmount = foreign)),
    )

    @Test
    fun liabilitiesAreOfferedAsCounterpartiesOfAssets() {
        assertEquals(listOf(API_TYPE_EXPENSE) + API_LIABILITY_TYPES, form().counterpartyTypes())
        assertEquals(listOf(API_TYPE_EXPENSE) + API_LIABILITY_TYPES, form(asset = AccountField()).counterpartyTypes(), "no own account yet")
        assertEquals(listOf(API_TYPE_REVENUE) + API_LIABILITY_TYPES, form(type = TransactionType.DEPOSIT).counterpartyTypes())
        assertEquals(listOf(API_TYPE_EXPENSE), form(asset = mortgage).counterpartyTypes())
        assertEquals(listOf(API_TYPE_REVENUE), form(type = TransactionType.DEPOSIT, asset = mortgage).counterpartyTypes())
        assertTrue(form(type = TransactionType.TRANSFER).counterpartyTypes().isEmpty())
    }

    @Test
    fun aFewRowsAreKeptForLiabilities() {
        val payees = (1..10).map { SuggestionItem("$it", "Obchod $it", API_TYPE_EXPENSE) }
        val loans = (21..25).map { SuggestionItem("$it", "Půjčka $it", "Loan") }
        assertEquals((payees.take(5) + loans.take(3)).map { it.id }, counterpartyRows(loans + payees, 8).map { it.id })
        assertEquals(payees.take(8), counterpartyRows(payees, 8))
        assertEquals(loans.take(3), counterpartyRows(loans, 8))
    }

    @Test
    fun aPickedLiabilityIsSentByItsId() {
        val instalment = paid(mortgage)
        assertTrue(instalment.validate(czk).isEmpty())
        assertEquals("8", instalment.toDraft(stored, czk).splits.single().destinationId)
        val borrowed = paid(mortgage, TransactionType.DEPOSIT)
        assertEquals("8" to "1", borrowed.toDraft(stored, czk).splits.single().let { it.sourceId to it.destinationId })
        // A payee of the same name does not take its place.
        val known = listOf(SuggestionItem("20", "Hypotéka", API_TYPE_EXPENSE))
        assertEquals(mortgage, instalment.withExistingNames(known, emptyList(), emptyList()).splits.single().counterparty)
    }

    @Test
    fun aStoredInstalmentKeepsItsLoan() {
        val group = TransactionGroup(
            "7", null, listOf(split("5", TransactionType.WITHDRAWAL, "450", "Splátka", "1", "Běžný účet", API_TYPE_ASSET, "8", "Hypotéka", "Mortgage")),
        )
        for (edit in listOf(true, false)) {
            val form = group.toEditorForm(keepJournalIds = edit, date = date, time = null, nextKey = keys())
            assertTrue(form.validate(czk).isEmpty())
            assertEquals("8", form.toDraft(stored, czk).splits.single().destinationId)
        }
    }

    @Test
    fun aLiabilityStaysWhenTheDirectionChangesAndNextToAnotherOneIsAnError() {
        assertEquals(mortgage, paid(mortgage).withType(TransactionType.DEPOSIT).splits.single().counterparty)
        assertTrue(paid(mortgage).withType(TransactionType.TRANSFER).splits.single().counterparty.isBlank)

        for (type in listOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT)) {
            assertEquals(
                mapOf(FieldKey(EditorField.COUNTERPARTY, 1) to LocalError(R.string.editor_error_liability_pair, eager = true)),
                paid(mortgage, type, own = euroLoan).validate(eur),
            )
        }
        assertTrue(paid(AccountField(text = "Albert", id = "20", type = API_TYPE_EXPENSE), own = mortgage).validate(czk).isEmpty())
        val transfer = form(type = TransactionType.TRANSFER, asset = mortgage, destination = mortgage.copy(id = "10"))
        assertTrue(transfer.validate(czk).isEmpty())
    }

    @Test
    fun aServerTakesNoDepositFromALoanInAnotherCurrency() {
        val borrowed = paid(euroLoan, TransactionType.DEPOSIT, foreign = "18,40")
        assertTrue(borrowed.validate(czk).isEmpty(), "the app's own ledger does")
        assertEquals(
            LocalError(R.string.editor_error_liability_currency, eager = true),
            borrowed.validate(czk, server = true)[FieldKey(EditorField.COUNTERPARTY, 1)],
        )
        val withoutForeign = paid(euroLoan, TransactionType.DEPOSIT).validate(czk, server = true)
        assertEquals(setOf(FieldKey(EditorField.COUNTERPARTY, 1)), withoutForeign.keys, "the loan's currency is not asked for")

        assertTrue(paid(euroLoan, foreign = "18,40").validate(czk, server = true).isEmpty(), "paying it off works")
        assertTrue(paid(mortgage, TransactionType.DEPOSIT).validate(czk, server = true).isEmpty(), "one currency")
        assertTrue(paid(euroLoan, TransactionType.DEPOSIT, own = euroAccount).validate(eur, server = true).isEmpty(), "one currency")
        assertTrue(paid(AccountField(text = "Půjčka"), TransactionType.DEPOSIT).validate(czk, server = true).isEmpty(), "a typed name")
        // Stored on the server: nothing is known of the loan's currency, it is sent as it came.
        assertTrue(paid(euroLoan.copy(currency = null), TransactionType.DEPOSIT).validate(czk, server = true).isEmpty())
    }

    @Test
    fun aForeignAmountNobodyAsksForAnyMoreIsCleared() {
        val euros = paid(euroLoan, foreign = "40")
        fun EditorForm.left() = withoutLeftForeignAmounts(euros).splits.single().let { it.foreignAmount to it.foreignCurrencyCode }
        val dollars = euroLoan.copy(id = "10", currency = Currency(id = "3", code = "USD", symbol = "$", decimals = 2))
        assertEquals("" to "", euros.copy(asset = euroAccount).left(), "the own account is in the loan's currency")
        assertEquals("" to "", paid(AccountField(text = "Albert"), foreign = "40").left(), "no loan")
        assertEquals("" to "", paid(dollars, foreign = "40").left(), "another currency")
        assertEquals("40" to "", euros.copy(asset = savings).left(), "still asked for")
        // Filled in by the same change, or typed with its currency before.
        assertEquals("41" to "", paid(AccountField(text = "Albert"), foreign = "41").left())
        val abroad = paid(AccountField(text = "Shop"), foreign = "40").let { form -> form.copy(splits = form.splits.map { it.copy(foreignCurrencyCode = "EUR") }) }
        assertEquals(abroad, abroad.withoutLeftForeignAmounts(abroad.copy(asset = savings)))
        // The arriving amount of a transfer goes with the destination, too.
        val transfer = paid(AccountField(), TransactionType.TRANSFER, foreign = "40").copy(destination = euroAccount)
        assertEquals("", transfer.copy(destination = savings).withoutLeftForeignAmounts(transfer).splits.single().foreignAmount)
    }

    @Test
    fun onlyATransferHasADestinationToChoose() {
        assertEquals(listOf(API_TYPE_ASSET), form(type = TransactionType.TRANSFER).accountTypesFor(PickerTarget.DESTINATION))
        assertTrue(form().accountTypesFor(PickerTarget.DESTINATION).isEmpty())
        assertTrue(form(type = TransactionType.DEPOSIT).accountTypesFor(PickerTarget.DESTINATION).isEmpty())
    }

    @Test
    fun aLoanInAnotherCurrencyNeedsItsAmountToo() {
        for (type in listOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT)) {
            assertEquals(
                R.string.editor_error_foreign_amount_liability,
                paid(euroLoan, type).validate(czk).getValue(FieldKey(EditorField.FOREIGN_AMOUNT, 1)).res,
            )
            val complete = paid(euroLoan, type, foreign = "18,40")
            assertTrue(complete.validate(czk).isEmpty(), "the currency is known")
            val sent = complete.toDraft(stored, czk).splits.single()
            assertEquals("EUR" to "18.40", sent.foreignCurrencyCode to sent.foreignAmount?.toPlainString())
        }
        assertNull(paid(mortgage).otherOwnCurrency(paid(mortgage).splits.single()))
        // A payee's currency says nothing.
        assertTrue(paid(AccountField(text = "Shop", id = "20", type = API_TYPE_EXPENSE, currency = eur)).validate(czk).isEmpty())
    }

    // ---- Server errors ----

    @Test
    fun serverErrorsMapToFields() {
        val f = form(splits = listOf(SplitForm(key = 5, amount = "1", description = "a"), SplitForm(key = 6, amount = "2", description = "b")))
        val mapped = f.mapServerErrors(
            mapOf(
                "transactions.0.amount" to listOf("Částka musí být kladná."),
                "transactions.1.destination_name" to listOf("", "Neplatný účet."),
                "transactions.0.source_id" to listOf("Zdroj chybí."),
                "group_title" to listOf("Název je povinný."),
                "transactions.0.type" to listOf("Typy se liší."),
                "transactions.9.amount" to listOf("Neexistující položka."),
            ),
        )
        assertEquals("Částka musí být kladná.", mapped.fields[FieldKey(EditorField.AMOUNT, 5)])
        assertEquals("Neplatný účet.", mapped.fields[FieldKey(EditorField.COUNTERPARTY, 6)])
        assertEquals("Zdroj chybí.", mapped.fields[FieldKey(EditorField.ASSET)])
        assertEquals("Název je povinný.", mapped.fields[FieldKey(EditorField.GROUP_TITLE)])
        assertEquals(setOf("transactions.0.type", "transactions.9.amount"), mapped.unmapped.keys)
    }

    @Test
    fun depositAndTransferErrorsMapToTheirAccounts() {
        val deposit = form(type = TransactionType.DEPOSIT).mapServerErrors(
            mapOf("transactions.0.source_name" to listOf("a"), "transactions.0.destination_id" to listOf("b")),
        )
        assertEquals("a", deposit.fields[FieldKey(EditorField.COUNTERPARTY, 1)])
        val link = mapOf("transactions.0.bill_id" to listOf("Neexistuje."))
        assertEquals("Neexistuje.", form().mapServerErrors(link).fields[FieldKey(EditorField.SUBSCRIPTION, 1)])
        assertEquals(link, form(type = TransactionType.DEPOSIT).mapServerErrors(link).unmapped)
        assertEquals("b", deposit.fields[FieldKey(EditorField.ASSET)])
        val transfer = form(type = TransactionType.TRANSFER, destination = euroAccount).mapServerErrors(
            mapOf("transactions.0.destination_id" to listOf("c"), "transactions.0.foreign_currency_code" to listOf("d")),
        )
        assertEquals("c", transfer.fields[FieldKey(EditorField.DESTINATION)])
        assertEquals("d", transfer.fields[FieldKey(EditorField.FOREIGN_AMOUNT, 1)])
    }

    // ---- Helpers ----

    @Test
    fun balanceLabelIsTakenFromNameWithBalance() {
        val suggestion = AccountSuggestion("1", "Běžný účet", "Běžný účet (1 234,00 Kč)", API_TYPE_ASSET, czk)
        assertEquals("1 234,00 Kč", suggestion.balanceLabel())
        assertNull(suggestion.copy(nameWithBalance = "Běžný účet").balanceLabel())
        assertNull(suggestion.copy(nameWithBalance = null).balanceLabel())
    }

    @Test
    fun transferDestinationsFollowSourceKind() {
        assertEquals(listOf(API_TYPE_ASSET), transferDestinationTypes(API_TYPE_ASSET))
        assertEquals(API_LIABILITY_TYPES, transferDestinationTypes("Loan"))
        assertEquals(API_OWN_ACCOUNT_TYPES, transferDestinationTypes(null))
        assertFalse(isTransferCompatible(checking, checking))
        assertFalse(isTransferCompatible(checking, AccountField(text = "Hypotéka", id = "8", type = "Mortgage")))
        assertTrue(isTransferCompatible(checking, savings))
        assertTrue(isTransferCompatible(checking, AccountField()))
    }

    @Test
    fun tagsAreMergedWithoutDuplicates() {
        assertEquals(listOf("a", "b"), mergeTags(listOf("a"), parseTagInput(" b, A ,, ")))
    }

    @Test
    fun totalIgnoresUnparsableAmounts() {
        val f = form(
            splits = listOf(
                SplitForm(key = 1, amount = "300"),
                SplitForm(key = 2, amount = "150,50"),
                SplitForm(key = 3, amount = "x"),
            ),
        )
        assertEquals(0, BigDecimal("450.50").compareTo(f.total(czk)))
    }

    @Test
    fun prefillAmountsReadLikeTyped() {
        assertEquals("99", prefillAmountText(BigDecimal("99.00"), ','))
        assertEquals("349,90", prefillAmountText(BigDecimal("349.9"), ','))
        assertEquals("12.50", prefillAmountText(BigDecimal("12.5"), '.'))
        assertEquals("0,125", prefillAmountText(BigDecimal("0.125"), ','))
    }

    @Test
    fun aPrefillInAnotherCurrencyIsTheForeignAmount() {
        assertTrue(isForeignPrefill("EUR", "CZK"))
        assertFalse(isForeignPrefill("czk", "CZK"))
        // Unknown on either side: the amount (nothing to compare with).
        assertFalse(isForeignPrefill(null, "CZK"))
        assertFalse(isForeignPrefill("EUR", null))
    }
}
