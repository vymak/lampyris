package cz.vymak.lampyris.ui.categories

import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.SpentAndEarned
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.navigation.TransactionSearchRoute
import cz.vymak.lampyris.ui.navigation.transactionsWithout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.YearMonth
import kotlin.math.roundToInt

class CategoryBreakdownTest {

    private val czk = Currency(id = "31", code = "CZK", symbol = "Kč", decimals = 2)
    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)

    private fun money(amount: String, currency: Currency = czk) = Money(BigDecimal(amount), currency)

    private fun category(id: String, name: String, spent: String? = null, earned: String? = null) =
        Category(id, name, listOfNotNull(spent?.let(::money)), listOfNotNull(earned?.let(::money)), notes = null)

    @Test
    fun `what has no category is a row and a slice`() {
        val some = listOf(category("1", "Potraviny", "5000"), category("2", "Doprava", "3000"), category("3", "Mzda", earned = "40000"))
        val without = SpentAndEarned(spent = listOf(money("4000"), money("10", eur)), earned = listOf(money("10000")))
        val expenses = categoryBreakdown(some, czk, CategoryDirection.EXPENSES, without)
        assertEquals("12000", expenses.total.toPlainString())
        assertEquals(
            listOf("1 Potraviny 42 0", "null Bez kategorie 33 1", "2 Doprava 25 2"),
            expenses.rows.map { "${it.id} ${it.name} ${(it.share * 100).roundToInt()} ${it.sliceIndex}" },
        )
        assertEquals(listOf("Potraviny", "Bez kategorie", "Doprava"), expenses.slices.map { it.name })
        assertEquals(listOf(money("10", eur)), expenses.rows[1].otherCurrencies)
        val income = categoryBreakdown(some, czk, CategoryDirection.INCOME, without)
        assertEquals(listOf("3" to 80, null to 20), income.rows.map { it.id to (it.share * 100).roundToInt() })
        // Everything has its category: no row, and nothing among those without activity.
        val none = categoryBreakdown(some, czk, CategoryDirection.EXPENSES, SpentAndEarned(emptyList(), emptyList()))
        assertEquals(listOf("1", "2", "3"), (none.rows + none.inactive).map { it.id })
    }

    @Test
    fun `its row opens a search`() {
        assertEquals(
            TransactionSearchRoute("has_no_category:true type:deposit date_after:2026-12-01 date_before:2026-12-31"),
            transactionsWithout("category", TransactionListType.DEPOSIT, Period.month(YearMonth.of(2026, 12))),
        )
    }
}
