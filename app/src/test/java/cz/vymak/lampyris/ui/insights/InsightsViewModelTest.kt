package cz.vymak.lampyris.ui.insights

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.testGroup
import cz.vymak.lampyris.domain.testSplit
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

private val czk = Currency(id = "31", code = "CZK", symbol = "Kč")

/** An implementation of [T] whose every member throws; fakes delegate to it and override what a test needs. */
private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private class FakeRepository : FireflyRepository by unsupported<FireflyRepository>() {
    /** "account id/page" or "type/page" of every transaction request. */
    val requests = mutableListOf<String>()
    var pages = mapOf<Int, List<TransactionGroup>>()
    var listError: Exception? = null

    private fun page(request: String, page: Int): Page<TransactionGroup> {
        requests += "$request/$page"
        listError?.let { throw it }
        return Page(pages[page].orEmpty(), page, pages.size, pages.values.sumOf { it.size })
    }

    override suspend fun accountTransactions(accountId: String, page: Int, start: LocalDate?, end: LocalDate?) =
        page(accountId, page)

    override suspend fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?) =
        page(type.apiValue, page)

    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    var primaryError: Exception? = null

    override suspend fun primaryCurrency(): Currency {
        primaryError?.let { throw it }
        return czk
    }
}

/** Records insight calls; [gate] suspends them until completed, [error] makes them fail. */
private class FakeExtras : ExtrasRepository by unsupported<ExtrasRepository>() {
    val calls = mutableListOf<Triple<InsightsMode, LocalDate, LocalDate>>()
    var error: Exception? = null
    var gate: CompletableDeferred<Unit>? = null
    var merchants = listOf(NamedAmount("1", "Albert", BigDecimal("300"), czk), NamedAmount("2", "Lidl", BigDecimal("100"), czk))
    var tags = listOf(NamedAmount("7", "dovolená", BigDecimal("50"), czk), NamedAmount(null, "Bez štítku", BigDecimal("80"), czk))
    var income = listOf(NamedAmount("9", "Zaměstnavatel", BigDecimal("40000"), czk))

    private suspend fun record(mode: InsightsMode, start: LocalDate, end: LocalDate, rows: List<NamedAmount>): List<NamedAmount> {
        calls += Triple(mode, start, end)
        gate?.await()
        error?.let { throw it }
        return rows
    }

    override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate) =
        record(InsightsMode.MERCHANTS, start, end, merchants)

    override suspend fun expensesByTag(start: LocalDate, end: LocalDate) = record(InsightsMode.TAGS, start, end, tags)

    override suspend fun incomeByRevenue(start: LocalDate, end: LocalDate) = record(InsightsMode.INCOME, start, end, income)
}

@OptIn(ExperimentalCoroutinesApi::class)
class InsightsViewModelTest {

    private val today = LocalDate.of(2026, 12, 11)
    private val december = Period.month(YearMonth.of(2026, 12))
    private val november = Period.month(YearMonth.of(2026, 11))
    private val repository = FakeRepository()
    private val extras = FakeExtras()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val management = object : ManagementRepository by unsupported<ManagementRepository>() {
        override suspend fun tagTransactions(tagId: String, page: Int, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> {
            repository.requests += "tag $tagId $start..$end/$page"
            return Page(emptyList(), 1, 1, 0)
        }
    }

    private fun viewModel(savedState: SavedStateHandle? = null) =
        InsightsViewModel(extras, repository, management, today = { today }, savedState = savedState)

    private fun paid(id: String, merchant: String, date: String = "2026-12-05T10:00:00+01:00", tags: List<String> = emptyList()) =
        testGroup(id, testSplit("j$id", date = date, destinationId = merchant, tags = tags))

    private fun InsightsViewModel.shownIds() = state.value.transactions?.items?.map { it.id }

    private fun InsightsViewModel.breakdown(): InsightsBreakdown =
        (state.value.content as LoadState.Success).data

    @Test
    fun loadsMerchantsOfThisMonthFirst() {
        val vm = viewModel()
        assertEquals(december, vm.state.value.period)
        assertEquals(listOf(Triple(InsightsMode.MERCHANTS, december.start, december.end)), extras.calls)
        assertEquals(InsightsMode.MERCHANTS, vm.breakdown().mode)
        assertEquals(listOf("1", "2"), vm.breakdown().rows.map { it.id })
    }

    @Test
    fun switchingBackToAModeUsesTheCache() {
        val vm = viewModel()
        vm.setMode(InsightsMode.TAGS)
        assertEquals(InsightsMode.TAGS, vm.breakdown().mode)
        assertEquals("Bez štítku", vm.breakdown().untagged?.name)
        vm.setMode(InsightsMode.MERCHANTS)
        assertEquals(InsightsMode.MERCHANTS, vm.breakdown().mode)
        assertEquals(listOf(InsightsMode.MERCHANTS, InsightsMode.TAGS), extras.calls.map { it.first })
    }

    @Test
    fun aPeriodChangeKeepsTheOldDataDimmedUntilTheNewOneArrives() {
        val vm = viewModel()
        val gate = CompletableDeferred<Unit>()
        extras.gate = gate
        vm.setPeriod(november)
        assertTrue(vm.state.value.isUpdating)
        assertInstanceOf(LoadState.Success::class.java, vm.state.value.content)
        gate.complete(Unit)
        assertFalse(vm.state.value.isUpdating)
        assertEquals(Triple(InsightsMode.MERCHANTS, november.start, november.end), extras.calls.last())
    }

    @Test
    fun aFailedPeriodChangeShowsTheErrorNotTheOldPeriod() {
        val vm = viewModel()
        extras.error = FireflyException.Network(java.io.IOException("offline"))
        vm.setPeriod(november)
        assertInstanceOf(LoadState.Error::class.java, vm.state.value.content)
        assertFalse(vm.state.value.isUpdating)

        extras.error = null
        vm.retry()
        assertEquals(InsightsMode.MERCHANTS, vm.breakdown().mode)
    }

    @Test
    fun aFailedRefreshKeepsTheDataAndReportsOnce() {
        val vm = viewModel()
        extras.error = FireflyException.Network(java.io.IOException("offline"))
        vm.refresh()
        assertInstanceOf(LoadState.Success::class.java, vm.state.value.content)
        assertFalse(vm.state.value.isRefreshing)
        assertTrue(vm.state.value.transientError != null)
        vm.onTransientErrorShown()
        assertNull(vm.state.value.transientError)
    }

    @Test
    fun aRefreshDropsTheCache() {
        val vm = viewModel()
        vm.setMode(InsightsMode.INCOME)
        vm.refresh()
        vm.setMode(InsightsMode.MERCHANTS)
        assertEquals(
            listOf(InsightsMode.MERCHANTS, InsightsMode.INCOME, InsightsMode.INCOME, InsightsMode.MERCHANTS),
            extras.calls.map { it.first },
        )
    }

    @Test
    fun aChangeReloadsSilentlyAndDropsTheCache() {
        val vm = viewModel()
        vm.setMode(InsightsMode.TAGS)
        extras.tags = listOf(NamedAmount("8", "auto", BigDecimal("10"), czk))
        repository.changes.tryEmit(Unit)
        assertEquals(listOf("8"), vm.breakdown().rows.map { it.id })
        assertNull(vm.breakdown().untagged)
        vm.setMode(InsightsMode.MERCHANTS)
        assertEquals(
            listOf(InsightsMode.MERCHANTS, InsightsMode.TAGS, InsightsMode.TAGS, InsightsMode.MERCHANTS),
            extras.calls.map { it.first },
        )
    }

    @Test
    fun aChangeWhileHiddenReloadsOnceWhenShownAgain() {
        val vm = viewModel()
        vm.changeGate.setVisible(false)
        repository.changes.tryEmit(Unit)
        repository.changes.tryEmit(Unit)
        assertEquals(1, extras.calls.size)
        vm.changeGate.setVisible(true)
        assertEquals(2, extras.calls.size)
    }

    @Test
    fun aMissingPrimaryCurrencyFallsBackToTheLargestRow() {
        repository.primaryError = FireflyException.Network(java.io.IOException("offline"))
        val vm = viewModel()
        assertEquals("CZK", vm.breakdown().currency?.code)
    }

    // ---- Transactions of a slice or a row ----

    @Test
    fun selectingARowLoadsItsTransactionsPageByPage() {
        repository.pages = mapOf(1 to listOf(paid("10", "1"), paid("11", "2")), 2 to listOf(paid("12", "1")))
        val vm = viewModel()
        assertNull(vm.state.value.transactions)
        vm.select("id:1")
        assertEquals(listOf("10"), vm.shownIds())
        assertTrue(vm.state.value.transactions!!.canLoadMore)
        vm.loadMoreTransactions()
        assertEquals(listOf("10", "12"), vm.shownIds())
        assertTrue(vm.state.value.transactions!!.endReached)
        vm.loadMoreTransactions()
        assertEquals(listOf("1/1", "1/2"), repository.requests)

        vm.select(null)
        assertNull(vm.state.value.transactions)
    }

    @Test
    fun pagesWithoutAMatchAreSkipped() {
        repository.pages = mapOf(
            1 to listOf(paid("10", "1", tags = listOf("dovolená"))),
            2 to listOf(paid("11", "1", tags = listOf("auto"))),
            3 to listOf(paid("12", "1")),
        )
        val vm = viewModel()
        vm.setMode(InsightsMode.TAGS)
        vm.select("untagged")
        assertEquals(listOf("12"), vm.shownIds())
        assertEquals(listOf("withdrawal/1", "withdrawal/2", "withdrawal/3"), repository.requests)
        vm.select("id:7")
        assertEquals("tag 7 2026-12-01..2026-12-31/1", repository.requests.last())
        assertEquals(emptyList<String>(), vm.shownIds())
    }

    @Test
    fun theSelectionStaysForAnotherPeriodButNotForAnotherMode() {
        repository.pages = mapOf(1 to listOf(paid("10", "1"), paid("20", "1", "2026-11-05T10:00:00+01:00")))
        val vm = viewModel()
        vm.select("id:1")
        vm.setPeriod(november)
        assertEquals(listOf("20"), vm.shownIds())

        // A merchant without expenses there: the ranking, and the merchant again when going back.
        extras.merchants = listOf(NamedAmount("2", "Lidl", BigDecimal("100"), czk))
        vm.setPeriod(Period.month(YearMonth.of(2026, 10)))
        assertNull(vm.state.value.transactions)
        vm.setPeriod(december)
        assertEquals(listOf("10"), vm.shownIds())

        vm.setMode(InsightsMode.INCOME)
        assertNull(vm.state.value.transactions)
        vm.setMode(InsightsMode.MERCHANTS)
        assertNull(vm.state.value.transactions)
    }

    @Test
    fun aWriteReloadsTheLoadedPagesInPlace() {
        repository.pages = mapOf(1 to listOf(paid("10", "1")), 2 to listOf(paid("12", "1")), 3 to listOf(paid("13", "1")))
        val vm = viewModel()
        vm.select("id:1")
        vm.loadMoreTransactions()
        repository.pages = repository.pages + (1 to listOf(paid("9", "1"), paid("10", "1")))
        repository.changes.tryEmit(Unit)
        assertEquals(listOf("9", "10", "12"), vm.shownIds())
        assertTrue(vm.state.value.transactions!!.canLoadMore)

        // A failing background reload keeps what is shown.
        repository.listError = FireflyException.Network(java.io.IOException("offline"))
        repository.changes.tryEmit(Unit)
        assertEquals(listOf("9", "10", "12"), vm.shownIds())
        assertNull(vm.state.value.transactions?.error)
    }

    @Test
    fun aFailedPageCanBeRetried() {
        repository.pages = mapOf(1 to listOf(paid("10", "1")), 2 to listOf(paid("12", "1")))
        repository.listError = FireflyException.Network(java.io.IOException("offline"))
        val vm = viewModel()
        vm.select("id:1")
        assertTrue(vm.state.value.transactions?.error != null)
        assertFalse(vm.state.value.transactions!!.loading)
        repository.listError = null
        vm.retryTransactions()
        assertEquals(listOf("10"), vm.shownIds())

        repository.listError = FireflyException.Network(java.io.IOException("offline"))
        vm.loadMoreTransactions()
        assertTrue(vm.state.value.transactions?.error != null)
        assertEquals(listOf("10"), vm.shownIds())
        repository.listError = null
        vm.retryTransactions()
        assertEquals(listOf("10", "12"), vm.shownIds())
    }

    @Test
    fun rowsOfAnOlderBreakdownAreNotSelectable() {
        val vm = viewModel()
        extras.gate = CompletableDeferred()
        vm.setMode(InsightsMode.INCOME)
        vm.select("id:1")
        assertNull(vm.state.value.selectedKey)
    }

    @Test
    fun periodModeAndSelectionAreRestored() {
        repository.pages = mapOf(1 to listOf(testGroup("30", testSplit("j30", TransactionType.DEPOSIT, "2026-11-05T10:00:00+01:00", sourceId = "9"))))
        val savedState = SavedStateHandle()
        viewModel(savedState).apply {
            setPeriod(november)
            setMode(InsightsMode.INCOME)
            select("id:9")
        }
        val restored = viewModel(savedState)
        assertEquals(november, restored.state.value.period)
        assertEquals(InsightsMode.INCOME, restored.state.value.mode)
        assertEquals(listOf("30"), restored.shownIds())
    }

    @Test
    fun `opens on one row until the user picks something else`() {
        val saved = SavedStateHandle()
        fun open() = InsightsViewModel(
            extras, repository, management, { today }, saved,
            initialMode = InsightsMode.INCOME, initialPeriod = november, initialSelection = "id:9",
        )
        val viewModel = open()
        assertEquals(Triple(InsightsMode.INCOME, november.start, november.end), extras.calls.single())
        assertEquals(listOf("9/1"), repository.requests)
        viewModel.select(null)
        assertNull(open().state.value.selectedKey)
    }
}
