package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.categories.CategoriesViewModel
import cz.vymak.lampyris.ui.categories.CategoryDetailViewModel
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** What the budgets and the categories show when a period does not load. */
@OptIn(ExperimentalCoroutinesApi::class)
class ShownPeriodTest {

    private val today = LocalDate.of(2026, 12, 20)
    private val january = Period.month(YearMonth.of(2027, 1))
    private var offline = false

    /** January never comes while there is a connection: only then is the period changed and its data still those of December. */
    private val repository = object : FireflyRepository by unsupported<FireflyRepository>() {
        private val czk = Currency(id = "1", code = "CZK", symbol = "Kč")

        override val changes: SharedFlow<Unit> = MutableSharedFlow()

        private suspend fun load(start: LocalDate) {
            if (offline) throw FireflyException.Network(IOException("offline"))
            if (start == january.start) awaitCancellation()
        }

        override suspend fun primaryCurrency() = czk

        override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
            load(start)
            val limit = BudgetLimit("l", "1", start, end, BigDecimal(5000), czk, BigDecimal.ZERO, null)
            return listOf(Budget("1", "Jídlo", true, emptyList(), listOf(limit), null, null, null, null, null))
        }

        override suspend fun categories(start: LocalDate, end: LocalDate): List<Category> {
            load(start)
            return listOf(Category("1", "Jídlo", emptyList(), emptyList(), null))
        }

        override suspend fun expensesByBudget(start: LocalDate, end: LocalDate) = emptyList<NamedAmount>()

        override suspend fun budgetTransactions(budgetId: String, page: Int, start: LocalDate, end: LocalDate) = noTransactions

        override suspend fun categoryTransactions(categoryId: String, page: Int, start: LocalDate, end: LocalDate) = noTransactions
    }

    private val noTransactions = Page(emptyList<TransactionGroup>(), currentPage = 1, totalPages = 1, total = 0)
    private val management = unsupported<ManagementRepository>()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    /** What is shown after a failed refresh of the same period, then of one just chosen: data (S) or the error (E). */
    private fun afterFailures(refresh: () -> Unit, setPeriod: (Period) -> Unit, content: () -> LoadState<*>): String {
        fun shown() = if (content() is LoadState.Success) "S" else if (content() is LoadState.Error) "E" else "-"
        offline = false
        var result = shown()
        offline = true
        refresh()
        result += shown()
        offline = false
        setPeriod(january)
        result += shown() // December, dimmed while January loads
        offline = true
        refresh()
        return result + shown()
    }

    @Test
    fun `figures of the period before do not stay below another one that fails to load`() {
        val budgets = BudgetsViewModel(repository) { today }
        assertEquals("SSSE", afterFailures(budgets::refresh, budgets::setPeriod) { budgets.state.value.content })
        offline = false
        val budget = BudgetDetailViewModel(repository, "1", { today })
        assertEquals("SSSE", afterFailures(budget::refresh, budget::setPeriod) { budget.state.value.content })
        offline = false
        val categories = CategoriesViewModel(repository, management) { today }
        assertEquals("SSSE", afterFailures(categories::refresh, categories::setPeriod) { categories.state.value.content })
        offline = false
        val category = CategoryDetailViewModel(repository, management, "1", { today })
        assertEquals("SSSE", afterFailures(category::refresh, category::setPeriod) { category.state.value.content })
    }
}
