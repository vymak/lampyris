package cz.vymak.lampyris.ui.insights

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.ui.dashboard.MAX_TOP_MERCHANTS
import cz.vymak.lampyris.ui.dashboard.topMerchants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class InsightsModelsTest {

    private val czk = Currency(id = "31", code = "CZK", symbol = "Kč")
    private val eur = Currency(id = "1", code = "EUR", symbol = "€")

    private fun item(id: String?, name: String, amount: String, currency: Currency = czk) =
        NamedAmount(id = id, name = name, amount = BigDecimal(amount), currency = currency)

    private fun assertAmount(expected: String, actual: BigDecimal?) {
        assertTrue(actual != null && BigDecimal(expected).compareTo(actual) == 0, "expected $expected, was $actual")
    }

    // --- currency ---

    @Test
    fun keepsOnlyThePrimaryCurrencyAndNamesTheOthers() {
        val breakdown = insightsBreakdown(
            InsightsMode.MERCHANTS,
            listOf(item("1", "Albert", "500"), item("2", "Hotel", "900", eur), item("1", "Albert", "20", eur)),
            primary = czk,
        )
        assertEquals("CZK", breakdown.currency?.code)
        assertEquals(listOf("1"), breakdown.rows.map { it.id })
        assertAmount("500", breakdown.total)
        assertEquals(listOf("EUR"), breakdown.omittedCurrencies)
    }

    @Test
    fun withoutPrimaryRowsUsesTheCurrencyOfTheLargestRow() {
        val breakdown = insightsBreakdown(
            InsightsMode.INCOME,
            listOf(item("1", "Mzda", "100", eur), item("2", "Dárek", "50")),
            primary = czk.copy(code = "USD", id = "9"),
        )
        assertEquals("EUR", breakdown.currency?.code)
        assertEquals(listOf("CZK"), breakdown.omittedCurrencies)
    }

    @Test
    fun emptyInputIsEmptyWithThePrimaryCurrency() {
        val breakdown = insightsBreakdown(InsightsMode.MERCHANTS, emptyList(), primary = czk)
        assertTrue(breakdown.isEmpty)
        assertEquals(czk, breakdown.currency)
        assertTrue(breakdown.slices.isEmpty())
    }

    // --- ranking ---

    @Test
    fun ranksLargestFirstTiesByCzechNameAndDropsZeroRows() {
        val breakdown = insightsBreakdown(
            InsightsMode.MERCHANTS,
            listOf(
                item("1", "Čedok", "100"),
                item("2", "Cyklo", "100"),
                item("3", "Albert", "300"),
                item("4", "Nic", "0"),
            ),
            primary = czk,
        )
        assertEquals(listOf("Albert", "Cyklo", "Čedok"), breakdown.rows.map { it.name })
        assertAmount("500", breakdown.total)
    }

    @Test
    fun mergesDuplicateIdsAndTakesAbsoluteValues() {
        val breakdown = insightsBreakdown(
            InsightsMode.MERCHANTS,
            listOf(item("1", "Albert", "100"), item("1", "Albert", "-50"), item("2", "Lidl", "120")),
            primary = czk,
        )
        assertEquals(listOf("1", "2"), breakdown.rows.map { it.id })
        assertAmount("150", breakdown.rows.first().amount)
    }

    @Test
    fun sharesArePartsOfTheTotal() {
        val breakdown = insightsBreakdown(
            InsightsMode.MERCHANTS,
            listOf(item("1", "A", "750"), item("2", "B", "250")),
            primary = czk,
        )
        assertEquals(0.75f, breakdown.rows[0].share, 0.0001f)
        assertEquals(0.25f, breakdown.rows[1].share, 0.0001f)
    }

    @Test
    fun sevenRowsAreAllSlicesEightFoldTheRestIntoOther() {
        val seven = (1..7).map { item("$it", "M$it", "${100 - it}") }
        val all = insightsBreakdown(InsightsMode.MERCHANTS, seven, primary = czk)
        assertEquals(7, all.slices.size)
        assertFalse(all.slices.any { it.isOther })
        assertEquals((0..6).toList(), all.rows.map { it.sliceIndex })

        val eight = seven + item("8", "M8", "10") + item("9", "M9", "5")
        val folded = insightsBreakdown(InsightsMode.MERCHANTS, eight, primary = czk)
        assertEquals(MAX_INSIGHT_SLICES + 1, folded.slices.size)
        assertTrue(folded.slices.last().isOther)
        // M7 (93) + M8 (10) + M9 (5)
        assertAmount("108", folded.slices.last().amount)
        assertEquals(listOf(0, 1, 2, 3, 4, 5, null, null, null), folded.rows.map { it.sliceIndex })
        assertEquals(9, folded.rows.size)
    }

    @Test
    fun cashAccountIsMarkedAndDoesNotOpenAnAccount() {
        val breakdown = insightsBreakdown(
            InsightsMode.MERCHANTS,
            listOf(item("5", "Cash account", "200"), item(null, "Neznámý", "10")),
            primary = czk,
        )
        val cash = breakdown.rows.first()
        assertEquals(InsightRowKind.CASH, cash.kind)
        assertEquals(InsightRowKind.CASH, breakdown.slices.first().kind)
        assertFalse(cash.opensAccount(InsightsMode.MERCHANTS), "\"Hotovost\" must not open the English \"Cash account\"")
        assertTrue(breakdown.rows[0].copy(kind = InsightRowKind.NORMAL).opensAccount(InsightsMode.MERCHANTS))
        assertFalse(breakdown.rows[1].opensAccount(InsightsMode.MERCHANTS))
    }

    // --- tags ---

    @Test
    fun tagsSplitOffTheUntaggedRowHaveNoDonutAndBarsRelativeToTheLargest() {
        val breakdown = insightsBreakdown(
            InsightsMode.TAGS,
            listOf(
                item("4", "auto", "1200"),
                item(null, "Bez štítku", "2400"),
                item("3", "dovolená", "300"),
                item(null, "Bez štítku", "10", eur),
            ),
            primary = czk,
        )
        assertEquals(listOf("4", "3"), breakdown.rows.map { it.id })
        assertTrue(breakdown.slices.isEmpty())
        val untagged = breakdown.untagged
        assertEquals(InsightRowKind.UNTAGGED, untagged?.kind)
        assertAmount("2400", untagged?.amount)
        assertEquals(1f, untagged?.share)
        assertEquals(0.5f, breakdown.rows[0].share, 0.0001f)
        assertEquals(0.125f, breakdown.rows[1].share, 0.0001f)
        assertEquals(listOf("EUR"), breakdown.omittedCurrencies)
        assertFalse(breakdown.rows.any { it.opensAccount(InsightsMode.TAGS) })
        assertFalse(breakdown.isEmpty)
    }

    @Test
    fun onlyUntaggedExpensesAreNotEmpty() {
        val breakdown = insightsBreakdown(InsightsMode.TAGS, listOf(item(null, "Bez štítku", "99")), primary = czk)
        assertTrue(breakdown.rows.isEmpty())
        assertFalse(breakdown.isEmpty)
    }

    @Test
    fun cashNameIsNotSpecialForTags() {
        val breakdown = insightsBreakdown(InsightsMode.TAGS, listOf(item("7", "Cash account", "10")), primary = czk)
        assertEquals(InsightRowKind.NORMAL, breakdown.rows.single().kind)
    }

    // --- dashboard: top merchants ---

    @Test
    fun topMerchantsTakesTheLargestAndCountsTheRest() {
        val items = (1..8).map { item("$it", "M$it", "${it * 10}") } + item("9", "Hotel", "5", eur)
        val top = topMerchants(items, czk)
        requireNotNull(top)
        assertEquals(MAX_TOP_MERCHANTS, top.rows.size)
        assertEquals(listOf("8", "7", "6", "5", "4"), top.rows.map { it.id })
        assertEquals(3, top.more)
        assertEquals(listOf("EUR"), top.omittedCurrencies)
        // Shares are whole-percent parts of ALL merchants (80 of 360 = 22 %), not only of the shown five.
        assertEquals(0.22f, top.rows.first().share, 0.0001f)
    }

    @Test
    fun topMerchantsIsNullWithoutExpenses() {
        assertNull(topMerchants(emptyList(), czk))
        assertNull(topMerchants(listOf(item("1", "A", "0")), czk))
    }
}
