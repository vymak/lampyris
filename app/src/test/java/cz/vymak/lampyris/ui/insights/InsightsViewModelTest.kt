package cz.vymak.lampyris.ui.insights

import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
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

    private fun viewModel() = InsightsViewModel(extras, repository, today = { today })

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
}
