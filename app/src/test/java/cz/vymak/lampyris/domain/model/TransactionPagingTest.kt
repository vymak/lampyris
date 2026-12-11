package cz.vymak.lampyris.domain.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.time.ZoneOffset

class TransactionPagingTest {

    private val czk = Currency(id = "31", code = "CZK", symbol = "Kč", decimals = 2, name = "Czech koruna")
    private val date = OffsetDateTime.of(2026, 12, 10, 0, 0, 0, 0, ZoneOffset.ofHours(1))

    private fun split(journalId: String, amount: String, order: Int) = TransactionSplit(
        journalId = journalId, type = TransactionType.WITHDRAWAL, date = date, amount = BigDecimal(amount),
        currency = czk, foreignAmount = null, foreignCurrency = null, description = "Položka $journalId",
        sourceId = "1", sourceName = "Běžný účet", sourceType = "Asset account", destinationId = "10",
        destinationName = "Obchod", destinationType = "Expense account", categoryId = null, categoryName = null,
        budgetId = null, budgetName = null, subscriptionId = null, subscriptionName = null, tags = emptyList(),
        notes = null, reconciled = false, hasAttachments = false, order = order,
    )

    private fun group(id: String, title: String?, vararg splits: TransactionSplit) = TransactionGroup(id, title, splits.toList())

    @Test
    fun `pages are merged by group and journal id, not deduplicated`() {
        // Page 1 has split 0 of group 7; page 3 (rows of other groups in between) has split 1 of the same group.
        val page1 = listOf(group("7", "Nákup", split("70", "100.00", 0)), group("8", null, split("80", "5.00", 0)))
        val page2 = listOf(group("9", null, split("90", "1.00", 0)))
        val page3 = listOf(group("7", null, split("71", "50.50", 1)), group("8", null, split("80", "5.00", 0)))

        val merged = page1.mergePage(page2).mergePage(page3)

        assertEquals(listOf("7", "8", "9"), merged.map { it.id }) // first-appearance order
        val seven = merged[0]
        assertEquals(listOf("70", "71"), seven.splits.map { it.journalId })
        assertEquals(BigDecimal("150.50"), seven.totalAmount)
        assertEquals("Nákup", seven.title)
        assertEquals(1, merged[1].splits.size) // the same split twice stays once
    }

    @Test
    fun `merging keeps split order and the first title`() {
        val later = group("7", null, split("71", "2.00", 1))
        val earlier = group("7", "Titulek", split("70", "1.00", 0))
        val merged = later.mergedWith(earlier)
        assertEquals(listOf("70", "71"), merged.splits.map { it.journalId })
        assertEquals("Titulek", merged.title)
        assertSame(earlier, earlier.mergedWith(group("7", null, split("70", "1.00", 0))))
        assertSame(earlier, earlier.mergedWith(group("8", null, split("80", "1.00", 0)))) // another group: unchanged
    }
}
