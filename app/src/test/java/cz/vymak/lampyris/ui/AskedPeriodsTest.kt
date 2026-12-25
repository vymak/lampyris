package cz.vymak.lampyris.ui

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.SpentAndEarned
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.ui.categories.CategoriesViewModel
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.dashboard.loadUpcomingPayments
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.history.unsupported
import cz.vymak.lampyris.ui.months.Change
import cz.vymak.lampyris.ui.subscriptions.SubscriptionStatus
import cz.vymak.lampyris.ui.subscriptions.SubscriptionsViewModel
import cz.vymak.lampyris.ui.year.YearViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** Screens over a repository that knows only what it is asked for: what is outside of the asked period is not there. */
@OptIn(ExperimentalCoroutinesApi::class)
class AskedPeriodsTest {

    private val main = UnconfinedTestDispatcher()

    private open class Source : FireflyRepository by unsupported<FireflyRepository>() {
        override val changes: SharedFlow<Unit> = MutableSharedFlow()
        override suspend fun primaryCurrency() = CZK
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(main)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    /** Monthly from [first], paid on [paid]. */
    private fun subscriptions(first: String, vararg paid: String) = object : Source() {
        override suspend fun subscriptions(start: LocalDate, end: LocalDate) = listOf(
            Subscription(
                id = "1", name = "Nájem", currency = CZK, amountMin = BigDecimal(15000), amountMax = BigDecimal(15000), date = LocalDate.parse(first),
                endDate = null, repeatFrequency = "monthly", skip = 0, active = true, payDates = emptyList(),
                paidDates = paid.map(LocalDate::parse).filter { it in start..end }.map { PaidDate("$it", "$it", it) },
                nextExpectedMatch = null, notes = null, groupTitle = null,
            ),
        )
    }

    @Test
    fun `the subscriptions know a rent sent before the month`() {
        val rent = subscriptions("2026-01-01", "2026-09-30", "2026-10-30")
        val item = SubscriptionsViewModel(rent) { LocalDate.of(2026, 11, 10) }.uiState.value.content.dataOrNull!!.active.single()
        assertEquals(SubscriptionStatus.PAID to LocalDate.of(2026, 12, 1), item.status to item.nextDate)
    }

    @Test
    fun `the overview and the watch know a payment made ahead`() = runTest {
        val today = LocalDate.of(2026, 12, 24)
        suspend fun upcoming(vararg paid: String) =
            loadUpcomingPayments(subscriptions("2026-01-25", *paid), today, today.plusDays(30)).map { it.date }
        assertEquals(emptyList<LocalDate>(), upcoming("2026-11-25", "2026-12-22"))
        assertEquals(listOf(LocalDate.of(2026, 12, 25)), upcoming("2026-11-25"))
    }

    @Test
    fun `the categories load what has none in the shown period`() {
        val source = object : Source() {
            override suspend fun categories(start: LocalDate, end: LocalDate) =
                listOf(Category("1", "Potraviny", listOf(Money(BigDecimal(8000), CZK)), emptyList(), null))
            override suspend fun withoutCategory(start: LocalDate, end: LocalDate) =
                SpentAndEarned(listOf(Money(BigDecimal(100 * start.monthValue), CZK)), emptyList())
        }
        val vm = CategoriesViewModel(source, unsupported()) { LocalDate.of(2026, 12, 10) }
        fun without() = vm.state.value.content.dataOrNull!!.without.spent.single().amount.toInt()
        assertEquals(1200, without())
        vm.setPeriod(Period.month(YearMonth.of(2026, 11)))
        assertEquals(1100, without())
    }

    @Test
    fun `the year leaves out the month the user started in the middle of`() {
        val today = LocalDate.of(2026, 12, 31)
        val started = LocalDate.of(2025, 11, 20)
        // 1 000 a day.
        fun days(start: LocalDate, end: LocalDate) = generateSequence(maxOf(start, started)) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }.count()
        val source = object : Source() {
            override suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod) = listOf(
                ChartSeries(
                    "spent", CZK,
                    generateSequence(YearMonth.from(start)) { it.plusMonths(1) }.takeWhile { !it.atDay(1).isAfter(end) }
                        .map { ChartPoint(it.atDay(1), BigDecimal(1000 * days(it.atDay(1), it.atEndOfMonth()))) }.toList(),
                ),
            )
            override suspend fun expensesByCategory(start: LocalDate, end: LocalDate) = emptyList<NamedAmount>()
            override suspend fun summary(start: LocalDate, end: LocalDate) =
                List(7) { emptyList<Money>() }.let { Summary(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) }
            override suspend fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> =
                Page(emptyList(), currentPage = 1, totalPages = 1, total = days(start!!, end!!))
        }
        val extras = object : ExtrasRepository by unsupported<ExtrasRepository>() {
            override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate) = emptyList<NamedAmount>()
        }
        val scope = CoroutineScope(main)
        val vm = YearViewModel(
            source, extras, TransactionHistoryStore(source, scope, { today }), SavedStateHandle(), File("unused"), { _, _ -> }, main, main, { today },
        )
        val review = vm.state.value.content.dataOrNull!!
        // November was compared before: its 11 days against a whole month.
        assertEquals(YearMonth.of(2026, 12) to Change.By(0.0), review.comparedFrom to review.expensesChange)
        scope.cancel()
    }
}
