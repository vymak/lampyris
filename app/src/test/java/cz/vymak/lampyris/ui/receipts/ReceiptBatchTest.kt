package cz.vymak.lampyris.ui.receipts

import cz.vymak.lampyris.data.repository.WriteRequests
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.editor.ScannableKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.ZoneId

/** The web app's receiptBatch.test.ts, and what the phone does differently. */
class ReceiptBatchTest {

    // ---- Filling from the AI ----

    @Test
    fun theReceiptFillsTheRow() {
        val filled = testRow { copy(notes = "Sdíleno") }.withScan(testScan(), expense("20", "Albert"))
        assertEquals(ScanState.DONE, filled.scan)
        assertEquals(day("2026-12-08"), filled.date)
        assertEquals("1275,50", filled.amount)
        assertEquals("", filled.foreignAmount)
        assertNull(filled.foreignCurrency)
        assertEquals("Albert", filled.merchant)
        assertEquals("20", filled.merchantId)
        assertEquals("Nákup potravin – Albert", filled.description)
        assertEquals("Potraviny", filled.category)
        assertEquals("Sdíleno\n\nRohlík 2× 7,80", filled.notes)
        assertEquals(listOf("Součet položek nesedí"), filled.warnings)
    }

    @Test
    fun anotherCurrencyGoesIntoTheForeignAmount() {
        val filled = testRow().withScan(testScan(currencyCode = "EUR", total = "12.4", merchant = "Trattoria Mare"), null)
        assertEquals("", filled.amount)
        assertEquals("12,40", filled.foreignAmount)
        assertEquals("EUR", filled.foreignCurrency)
        assertEquals("Trattoria Mare", filled.merchant)
        assertNull(filled.merchantId)
        assertEquals(listOf(RowProblem.AMOUNT), filled.problems())

        // Paid from the euro account after all: the total is the amount.
        val euro = filled.withAccount(testAccount("3", eur))
        assertEquals("12,40", euro.amount)
        assertNull(euro.foreignCurrency)
        assertEquals(emptyList<RowProblem>(), euro.problems())
    }

    @Test
    fun aReceiptReadBeforeTheAccountsLoadedWaitsForItsCurrency() {
        val unresolved = testRow { copy(accountId = "", currency = null) }
        val account = testAccount("1")
        val early = unresolved.withScan(testScan(), null)
        assertEquals("", early.amount)
        assertEquals("CZK", early.foreignCurrency)
        val resolved = early.withAccountFrom(listOf(account), account)
        assertEquals("1275,50", resolved.amount)
        assertNull(resolved.foreignCurrency)
        val euro = unresolved.withScan(testScan(currencyCode = "EUR"), null).withAccountFrom(listOf(account), account)
        assertEquals("EUR", euro.foreignCurrency)
        assertEquals("", euro.amount)
    }

    @Test
    fun whatTheReceiptDoesNotHaveStays() {
        val before = testRow { copy(amount = "99", merchant = "Pekárna", category = "Pečivo") }
        val filled = before.withScan(
            testScan(merchant = null, total = null, date = null, description = null, categoryName = null, notes = null),
            null,
        )
        assertEquals("99", filled.amount)
        assertEquals("Pekárna", filled.merchant)
        assertEquals("", filled.description)
        assertEquals("Pečivo", filled.category)
        assertEquals(day("2026-12-10"), filled.date)
    }

    // ---- Rows ----

    @Test
    fun aRowNeedsAnAmountATextAndAnAccount() {
        assertEquals(listOf(RowProblem.AMOUNT, RowProblem.DESCRIPTION), testRow().problems())
        assertEquals(RowProblem.entries.toList(), testRow { copy(amount = "0", accountId = "") }.problems())
        val complete = testRow { copy(amount = "120", merchant = "Lidl") }
        assertEquals(emptyList<RowProblem>(), complete.problems())
        assertTrue(complete.canSave(attach = false))
        assertFalse(complete.copy(scan = ScanState.READING).canSave(attach = false))
        assertFalse(complete.copy(saved = SavedReceipt("5", attached = false)).canSave(attach = false))
        // Its transaction exists already: only the file is missing.
        assertTrue(testRow { copy(created = CreatedTransaction("5", "6")) }.canSave(attach = false))
    }

    @Test
    fun aRowBecomesAWithdrawal() {
        val draft = testRow {
            copy(amount = "1 275,50", merchant = "Albert", merchantId = "20", category = " Potraviny ", budgetId = "7", notes = " x ")
        }.toDraft(ZoneId.of("Europe/Prague"))
        assertEquals(TransactionType.WITHDRAWAL, draft.type)
        val split = draft.splits.single()
        assertEquals(0, split.amount.compareTo(BigDecimal("1275.5")))
        assertEquals("Albert", split.description)
        assertEquals("1", split.sourceId)
        assertEquals("20", split.destinationId)
        assertEquals("Potraviny", split.categoryName)
        assertEquals("7", split.budgetId)
        assertEquals("x", split.notes)
        assertEquals("2026-12-10T00:00+01:00", split.date.toString())
        assertTrue(split.dateOnly)

        val byName = testRow {
            copy(amount = "50", merchant = "Nový obchod", description = "Svačina", foreignAmount = "2", foreignCurrency = "EUR")
        }.toDraft().splits.single()
        assertNull(byName.destinationId)
        assertEquals("Nový obchod", byName.destinationName)
        assertEquals("Svačina", byName.description)
        assertNull(byName.categoryName)
        assertNull(byName.notes)
        assertEquals("EUR", byName.foreignCurrencyCode)
        assertEquals(0, byName.foreignAmount?.compareTo(BigDecimal(2)))
    }

    @Test
    fun thePhotoGetsADatedNameAndAFileKeepsItsOwn() {
        assertEquals("uctenka-20261210.jpg", testRow { copy(downscaled = true) }.attachmentName())
        assertEquals("faktura.pdf", testRow { copy(kind = ScannableKind.PDF, name = "faktura.pdf") }.attachmentName())
        assertEquals("uctenka-20261210.pdf", testRow { copy(kind = ScannableKind.PDF, name = " ") }.attachmentName())
    }

    @Test
    fun theDefaultAccountIsAnActiveAssetAccount() {
        val accounts = listOf(testAccount("1"), testAccount("2", active = false), testAccount("3"))
        assertEquals("3", defaultAccount(accounts, "3")?.id)
        assertEquals("1", defaultAccount(accounts, "2")?.id)
        assertEquals("1", defaultAccount(accounts, null)?.id)
        assertNull(defaultAccount(emptyList(), "1"))
    }

    @Test
    fun amountsAreAddedUp() {
        val rows = listOf("10,5", "", "4").map { testRow { copy(amount = it) } }
        assertEquals(0, totalOf(rows).compareTo(BigDecimal("14.5")))
    }

    // ---- Matching ----

    private val stored = listOf(
        testGroup("100", testSplit("1", "1275.50", "2026-12-09", "ALBERT ČR", "Nákup")),
        testGroup("101", testSplit("2", "1275.50", "2026-12-01", "Albert", "Nákup")),
        testGroup("102", testSplit("3", "1275.50", "2026-12-10", "Albert", type = TransactionType.DEPOSIT)),
        testGroup("103", testSplit("4", "300", "2026-12-10", "Kavárna Kotva", foreignAmount = "12")),
    )

    private fun receipt(change: ReceiptRow.() -> ReceiptRow = { this }) =
        testRow { copy(amount = "1275,50", merchant = "Albert", description = "Nákup potravin") }.change()

    /** "<group id>" of a sure match, "<group id>?" of one to confirm, null without any. */
    private fun match(row: ReceiptRow, groups: List<TransactionGroup> = stored, vararg others: ReceiptRow): String? =
        findMatches(listOf(row) + others, groups)[row.key]?.let { it.group.id + if (it.sure) "" else "?" }

    private fun payment(id: String, date: String, name: String) = testGroup(id, testSplit("j$id", "294", date, name))

    @Test
    fun theSameAmountWithinTwoDaysAtASimilarPartyIsAMatch() {
        assertEquals("100", match(receipt { copy(date = day("2026-12-08")) }))
        // Stored before the day of the receipt: it may be another, equal payment.
        assertEquals("100?", match(receipt()))
        assertNull(match(receipt { copy(amount = "1275,60") }))
        // Used by this batch already, or the row itself is done.
        assertNull(match(receipt(), stored, testRow(2) { copy(saved = SavedReceipt("100", attached = true)) }))
        assertNull(match(receipt { copy(saved = SavedReceipt("100", attached = false)) }))
        assertNull(match(receipt { copy(created = CreatedTransaction("7", "8")) }))
        // A receipt in another currency is compared by its foreign amount and needs no amount of its own.
        val foreign = testRow { copy(foreignAmount = "12", foreignCurrency = "EUR", merchant = "Kavárna Kotva") }
        assertEquals("103", match(foreign))
        assertFalse(foreign.canSave(attach = false))
        assertTrue(foreign.canSave(attach = true))
    }

    @Test
    fun aMerchantWithAnApostropheIsKnown() {
        val row = receipt {
            copy(amount = "294", date = day("2026-12-15"), merchant = "McDonald's", description = "Občerstvení – McDonald's")
        }
        assertEquals("200", match(row, listOf(payment("200", "2026-12-15", "McDonalds 20300102 Praha 9 CZ"))))
        val typographic = row.copy(merchant = "McDonald’s", description = "")
        assertEquals("200", match(typographic, listOf(payment("200", "2026-12-15", "MCDONALDS PRAHA"))))
    }

    @Test
    fun anotherPartyAndALaterBookingAreOnlyOffered() {
        val row = receipt { copy(amount = "294", merchant = "Bistro", description = "") }
        assertEquals("1?", match(row, listOf(payment("1", "2026-12-11", "GASTRO PROVOZ SRO"))))
        assertEquals("1?", match(row.copy(merchant = ""), listOf(payment("1", "2026-12-10", "Bistro"))))
        assertEquals("1?", match(row, listOf(payment("1", "2026-12-13", "Bistro Praha"))))
        assertEquals("1?", match(row, listOf(payment("1", "2026-12-17", "Bistro Praha"))))
        assertNull(match(row, listOf(payment("1", "2026-12-16", "GASTRO PROVOZ SRO"))))
        assertNull(match(row, listOf(payment("1", "2026-12-18", "Bistro Praha"))))
        // A receipt is never newer than its payment by more than the tolerance.
        assertNull(match(row, listOf(payment("1", "2026-12-06", "Bistro Praha"))))
    }

    @Test
    fun theCurrencyMustAgreeAndAnUncertainMatchNeedsTheUser() {
        val row = receipt { copy(amount = "294", merchant = "Bistro", description = "") }
        val groups = listOf(payment("1", "2026-12-10", "Bistro"))
        assertEquals("1", match(row, groups))
        assertNull(match(row.copy(currency = eur), groups))
        val unsure = findMatches(listOf(row.copy(merchant = "Jiný")), groups).getValue(1)
        assertFalse(row.isSettled(unsure))
        assertFalse(row.copy(confirmedGroup = "2").isSettled(unsure))
        assertTrue(row.copy(confirmedGroup = "1").isSettled(unsure))
    }

    @Test
    fun everyTransactionGoesToOneReceiptTheBestFirst() {
        fun row(key: Long, date: String, merchant: String) =
            testRow(key) { copy(amount = "294", date = day(date), merchant = merchant) }
        val found = findMatches(
            listOf(row(1, "2026-12-11", "Neznámý"), row(2, "2026-12-10", "Bistro"), row(3, "2026-12-10", "Bistro")),
            listOf(payment("1", "2026-12-10", "Bistro"), payment("2", "2026-12-12", "Bistro")),
        )
        assertEquals(mapOf(2L to "1", 3L to "2"), found.mapValues { it.value.group.id })
        assertTrue(found.values.all { it.sure })
    }

    @Test
    fun theFileGoesToTheSplitWithTheAmount() {
        val group = testGroup("9", testSplit("x", "10"), testSplit("y", "294"), title = "Oběd")
        val found = findMatches(listOf(receipt { copy(amount = "294", merchant = "Bistro") }), listOf(group))
        assertEquals("y", found.getValue(1).journalId)
    }

    @Test
    fun aReceiptTwiceInTheBatchIsFlagged() {
        fun row(key: Long, amount: String, merchant: String, date: String = "2026-12-10") =
            testRow(key) { copy(amount = amount, merchant = merchant, date = day(date)) }
        val rows = listOf(
            row(1, "89", "Pekárna U Mlýna"),
            row(2, "89", "Pekárna U Mlýna", "2026-12-11"),
            row(3, "89", "Lékárna"),
            row(4, "", ""),
        )
        fun saved(key: Long) = rows.map { if (it.key == key) it.copy(saved = SavedReceipt("5", attached = false)) else it }
        assertEquals(mapOf(2L to 1L), batchDuplicates(rows))
        // Still a duplicate once one of them is saved, whichever it was.
        assertEquals(mapOf(2L to 1L), batchDuplicates(saved(1)))
        assertEquals(mapOf(1L to 2L), batchDuplicates(saved(2)))
    }

    @Test
    fun onlyTheDaysAroundTheReceiptsAreNeeded() {
        val rows = listOf("2026-12-10", "2026-12-03", "2019-12-10").mapIndexed { i, date -> testRow(i + 1L) { copy(date = day(date)) } }
        val needed = neededRanges(rows)
        assertEquals(
            listOf(DateRange(day("2019-12-08"), day("2019-12-17")), DateRange(day("2026-12-01"), day("2026-12-17"))),
            needed,
        )
        assertEquals(emptyList<DateRange>(), neededRanges(rows.map { it.copy(saved = SavedReceipt("1", attached = false)) }))
        assertTrue(rangesCover(listOf(DateRange(day("2019-12-01"), day("2026-12-31"))), needed))
        assertFalse(rangesCover(listOf(DateRange(day("2026-12-01"), day("2026-12-31"))), needed))
        assertFalse(rangesCover(emptyList(), needed))
    }

    // ---- Filling in the stored transaction ----

    @Test
    fun onlyEmptyFieldsAreFilledIn() {
        val row = testRow { copy(category = "Restaurace", budgetId = "7") }
        fun group(category: String?, budget: String?) = testGroup("1", testSplit("j", "294", categoryName = category, budgetId = budget))
        assertEquals(MissingFields("Restaurace", "7"), row.missingFields(group(null, null)))
        assertEquals(MissingFields(null, "7"), row.missingFields(group("Jídlo", null)))
        assertTrue(row.missingFields(group("Jídlo", "3")).isEmpty)
        // In a split transaction more may differ on purpose.
        assertTrue(row.missingFields(testGroup("9", testSplit("x", "1"), testSplit("y", "2"))).isEmpty)
        val deposit = testGroup("2", testSplit("j", "294", type = TransactionType.DEPOSIT))
        assertEquals(MissingFields("Restaurace", null), row.missingFields(deposit))
    }

    @Test
    fun anotherAccountNeverChangesTheCurrencyOfAnAmount() {
        val czkAccount = testAccount("1")
        val euroAccount = testAccount("3", eur)
        // A receipt in crowns paid from the euro account: its total is the foreign amount, the euro one is missing.
        val crowns = testRow().withScan(testScan(), null)
        val paidInEuro = crowns.withAccount(euroAccount)
        assertEquals(listOf("", "1275,50", "CZK"), listOf(paidInEuro.amount, paidInEuro.foreignAmount, paidInEuro.foreignCurrency))
        assertEquals("1275,50" to null, paidInEuro.withAccount(czkAccount).let { it.amount to it.foreignCurrency })
        // 2500 typed in crowns for a receipt over 100 euro: the euro account pays 100, not 2500.
        val euros = testRow().withScan(testScan(currencyCode = "EUR", total = "100"), null).copy(amount = "2500")
        assertEquals("100" to null, euros.withAccount(euroAccount).let { it.parsedAmount()?.toPlainString()?.substringBefore('.') to it.foreignCurrency })
    }

    @Test
    fun aPaymentBeforeTheReceiptOrOfAnotherShopIsOnlyOffered() {
        val row = testRow { copy(amount = "294", merchant = "Bistro", description = "Oběd") }
        assertTrue(findMatches(listOf(row), listOf(payment("1", "2026-12-11", "Bistro"))).getValue(1).sure)
        assertFalse(findMatches(listOf(row), listOf(payment("1", "2026-12-09", "Bistro"))).getValue(1).sure)
        val otherShop = testGroup("2", testSplit("j", "294", destinationName = "Kantýna", description = "Oběd"))
        assertFalse(findMatches(listOf(row), listOf(otherShop)).getValue(1).sure)
    }

    // ---- A creation without an answer ----

    @Test
    fun theStoredCopyOfALostAnswerIsANewerTransaction() {
        val attempt = CreateAttempt(newerThan = 100, date = day("2026-12-10"), amount = BigDecimal("294.00"), sourceId = "1")
        val old = payment("99", "2026-12-10", "Bistro")
        val copy = payment("101", "2026-12-10", "Přejmenovalo pravidlo")
        val twin = payment("102", "2026-12-10", "Bistro")
        assertEquals("101", findStoredCopy(attempt, listOf(twin, old, copy), emptySet())?.id)
        assertEquals("102", findStoredCopy(attempt, listOf(twin, old, copy), setOf("101"))?.id)
        assertNull(findStoredCopy(attempt, listOf(old), emptySet()))
        assertNull(findStoredCopy(attempt.copy(sourceId = "2"), listOf(copy), emptySet()))
        assertNull(findStoredCopy(attempt.copy(date = day("2026-12-05")), listOf(copy), emptySet()))
        assertEquals(102L, highestGroupId(listOf(old, twin), listOf("7", "demo")))
        assertEquals(0L, highestGroupId(emptyList(), emptyList()))
    }

    // ---- Selection ----

    private fun state(vararg rows: ReceiptRow, groups: List<TransactionGroup> = emptyList()) = ReceiptsUiState(
        accounts = LoadState.Success(listOf(testAccount("1"))),
        rows = rows.toList(),
        stored = StoredTransactions(neededRanges(rows.toList()), groups),
    ).derived()

    private val bistro = testRow { copy(amount = "294", merchant = "Bistro") }

    @Test
    fun completeRowsAreSelectedUnlessTheUserDecidedOtherwise() {
        assertEquals(1, state(bistro).selectedRows.size)
        assertEquals(0, state(bistro.copy(selected = false)).selectedRows.size)
        // Incomplete: not even when ticked.
        assertEquals(0, state(testRow { copy(selected = true) }).selectedRows.size)
        assertEquals(listOf(1L), state(bistro, bistro.copy(key = 2)).selectedRows.map { it.key })
        assertEquals(2, state(bistro, bistro.copy(key = 2, selected = true)).selectedRows.size)
    }

    @Test
    fun aSureMatchIsSelectedAndAnUncertainOneWaits() {
        val sure = state(bistro, groups = listOf(payment("1", "2026-12-10", "Bistro")))
        assertEquals("1", sure.attachTo(sure.rows.single())?.group?.id)
        assertEquals(1, sure.selectedRows.size)

        val other = listOf(payment("1", "2026-12-10", "GASTRO"))
        assertEquals(0, state(bistro, groups = other).selectedRows.size)
        // "Select all" does not decide either; agreeing to this very transaction does.
        assertEquals(0, state(bistro.copy(selected = true), groups = other).selectedRows.size)
        assertEquals(1, state(bistro.copy(confirmedGroup = "1"), groups = other).selectedRows.size)
        val asNew = state(bistro.copy(asNew = true, selected = true), groups = other)
        assertNull(asNew.attachTo(asNew.rows.single()))
        assertEquals(1, asNew.selectedRows.size)
    }

    @Test
    fun aTransactionWithAnAttachmentMayHaveThisReceiptAlready() {
        val groups = listOf(testGroup("1", testSplit("j", "294", hasAttachments = true)))
        assertEquals(0, state(bistro, groups = groups).selectedRows.size)
        assertEquals(1, state(bistro.copy(selected = true), groups = groups).selectedRows.size)
    }

    @Test
    fun nothingIsSavedBeforeTheStoredTransactionsAreLoaded() {
        val ready = state(bistro)
        assertTrue(ready.canSave)
        assertEquals(StoredCheck.Loading, ready.copy(storedStale = true).derived().check)
        assertFalse(ready.copy(storedStale = true).derived().canSave)
        assertFalse(ready.copy(stored = null).derived().canSave)
        assertFalse(ready.copy(accounts = LoadState.Loading).derived().canSave)
        val error = IllegalStateException()
        val failed = ready.copy(stored = null, storedFailure = neededRanges(ready.rows) to error).derived()
        assertEquals(StoredCheck.Failed(error), failed.check)
        assertFalse(failed.canSave)
    }
}
