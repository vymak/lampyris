package cz.vymak.lampyris.ui.insights

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.testGroup
import cz.vymak.lampyris.domain.testSplit
import cz.vymak.lampyris.ui.common.Period
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.YearMonth

/** Which transactions belong to a part of the statistics. */
class InsightsTransactionsTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    private val december = Period.month(YearMonth.of(2026, 12))

    private fun item(id: String?, name: String, amount: String) = NamedAmount(id, name, BigDecimal(amount), czk)

    private fun pay(destinationId: String, journalId: String = "j", type: TransactionType = TransactionType.WITHDRAWAL, date: String = "2026-12-10T10:00:00+01:00", tags: List<String> = emptyList()) =
        testSplit(journalId, type, date, destinationId = destinationId, destinationName = "Shop $destinationId", tags = tags)

    private val merchants = insightsBreakdown(
        InsightsMode.MERCHANTS,
        (1..9).map { item("$it", "Shop $it", "${101 - it}") },
        czk,
    )

    @Test
    fun `selects a row, the folded rest, or everything`() {
        val key = merchants.rows.first().key
        assertEquals("id:1", key)
        assertEquals(0, merchants.sliceOf(merchants.selectionOf(key)))
        assertEquals(key, merchants.keyOfSlice(0))
        val other = merchants.slices.lastIndex
        assertEquals(OTHER_KEY, merchants.keyOfSlice(other))
        assertEquals(other, merchants.sliceOf(merchants.selectionOf(OTHER_KEY)))
        assertNull(merchants.keyOfSlice(null))
        assertEquals(InsightSelection.All, merchants.selectionOf(null))
        assertEquals(InsightSelection.All, merchants.selectionOf("id:999"))
        assertNull(merchants.sliceOf(merchants.selectionOf("id:9")), "a row of the folded rest has no slice")
    }

    @Test
    fun `keeps only the splits that belong there`() {
        val group = testGroup("5", pay("1", "a"), pay("8", "b"), title = "Nákupy")
        fun journals(key: String?) =
            group.pickSplits(InsightsMode.MERCHANTS, merchants.selectionOf(key), december)?.splits?.map { it.journalId }
        assertEquals(listOf("a", "b"), journals(null))
        assertEquals(listOf("a"), journals("id:1"))
        assertEquals(listOf("b"), journals(OTHER_KEY))
        assertNull(journals("id:2"))
    }

    @Test
    fun `leaves out other days and types`() {
        fun pick(group: cz.vymak.lampyris.domain.model.TransactionGroup) =
            group.pickSplits(InsightsMode.MERCHANTS, InsightSelection.All, december)
        assertNull(pick(testGroup("1", pay("1", date = "2027-01-01T00:00:00+01:00"))))
        assertNull(pick(testGroup("1", pay("1", type = TransactionType.TRANSFER))))
    }

    @Test
    fun `income goes by the source`() {
        val income = insightsBreakdown(InsightsMode.INCOME, listOf(item("7", "Employer", "100")), czk)
        val salary = testGroup("1", testSplit("a", TransactionType.DEPOSIT, sourceId = "7", destinationId = "1"))
        assertSame(salary, salary.pickSplits(InsightsMode.INCOME, income.selectionOf("id:7"), december))
        val other = testGroup("2", testSplit("b", TransactionType.DEPOSIT, sourceId = "1", destinationId = "7"))
        assertNull(other.pickSplits(InsightsMode.INCOME, income.selectionOf("id:7"), december))
    }

    @Test
    fun `finds a tag ignoring case, and the untagged rest`() {
        val tags = insightsBreakdown(InsightsMode.TAGS, listOf(item("3", "Práce", "50"), item(null, "", "20")), czk)
        val tagged = testGroup("1", pay("1", tags = listOf("práce", "auto")))
        val bare = testGroup("2", pay("1"))
        assertSame(tagged, tagged.pickSplits(InsightsMode.TAGS, tags.selectionOf("id:3"), december))
        assertNull(bare.pickSplits(InsightsMode.TAGS, tags.selectionOf("id:3"), december))
        assertSame(bare, bare.pickSplits(InsightsMode.TAGS, tags.selectionOf("untagged"), december))
        assertNull(tagged.pickSplits(InsightsMode.TAGS, tags.selectionOf("untagged"), december))
    }
}
