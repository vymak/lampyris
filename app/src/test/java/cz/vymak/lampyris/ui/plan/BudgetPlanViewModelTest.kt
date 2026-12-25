package cz.vymak.lampyris.ui.plan

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate

private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

/** Budgets 1 (Jídlo) and 2 (Doprava) with the [stored] limits. */
private class FakeServer : FireflyRepository by unsupported<FireflyRepository>() {
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val stored = LinkedHashMap<Pair<String, LocalDate>, BigDecimal>()
    var reads = 0
    var readError: Exception? = null

    /** Refuses the limits of a budget. */
    val refused = HashMap<String, Exception>()

    /** Stores the limits it refuses: only the answer gets lost. */
    var storesRefused = false

    /** Fails every read after the next one (the check before saving). */
    var failReload = false
    val written = ArrayList<String>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun primaryCurrency() = CZK

    override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
        reads++
        readError?.let { throw it }
        if (failReload) readError = FireflyException.Network(RuntimeException("offline"))
        return listOf("1" to "Jídlo", "2" to "Doprava").map { (id, name) ->
            val limits = stored.filterKeys { (budget, month) -> budget == id && month in Period(start, end) }
                .map { (key, amount) -> monthly(amount.toPlainString(), Period(key.second, key.second.plusMonths(1).minusDays(1))) }
            budget(id, name, order = id.toInt(), spent = listOf(Money(BigDecimal("1234"), CZK)), limits = limits)
        }
    }

    override suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod) =
        listOf(ChartSeries("earned", CZK, listOf(ChartPoint(start, BigDecimal("30000")), ChartPoint(end, BigDecimal("30000")), ChartPoint(start.plusMonths(1), BigDecimal("30000")))))

    val management = object : ManagementRepository by unsupported<ManagementRepository>() {
        override suspend fun setBudgetLimit(budgetId: String, start: LocalDate, end: LocalDate, amount: BigDecimal?, currencyCode: String?): BudgetLimit? {
            gate?.await()
            written += "$budgetId $start..$end ${amount?.toPlainString()} $currencyCode"
            refused[budgetId]?.let {
                if (storesRefused && amount != null) stored[budgetId to start] = amount
                throw it
            }
            if (amount == null) stored.remove(budgetId to start) else stored[budgetId to start] = amount
            this@FakeServer.changes.emit(Unit)
            return null
        }
    }
}

private class FakeIncome : SettingsRepository by unsupported<SettingsRepository>() {
    override val settings = MutableStateFlow(AppSettings())
    override suspend fun setPlannedIncome(amount: BigDecimal?) = settings.update { it.copy(plannedIncome = amount) }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BudgetPlanViewModelTest {

    private val server = FakeServer()
    private val income = FakeIncome()
    private val jan = plannableMonths(TODAY)[1]
    private var today = TODAY

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(saved: SavedStateHandle = SavedStateHandle()) =
        BudgetPlanViewModel(server, server.management, income, saved, today = { today })

    @Test
    fun `a half-year limit is promised only where it will be made`() {
        val halfYear = object : FireflyRepository by server {
            override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?) =
                listOf(budget("1", autoType = "rollover", autoAmount = "18100", autoPeriod = "half_year"))
        }
        val promised = listOf(ConnectionMode.SERVER, ConnectionMode.LOCAL, ConnectionMode.DEMO).associateWith { mode ->
            income.settings.value = AppSettings(connectionMode = mode)
            val plan = BudgetPlanViewModel(halfYear, server.management, income, SavedStateHandle(), today = { today })
            plan.row("1").cells[jan.start] is PlanCell.Covered
        }
        // v6.7.23 of the server fails to make it; the phone makes it, also in the demo.
        assertEquals(mapOf(ConnectionMode.SERVER to false, ConnectionMode.LOCAL to true, ConnectionMode.DEMO to true), promised)
    }

    private val BudgetPlanViewModel.now get() = state.value
    private fun BudgetPlanViewModel.row(id: String) = now.content.dataOrNull!!.rows.first { it.id == id }
    private fun BudgetPlanViewModel.type(id: String, text: String) = edit(row(id), jan, text)
    private fun BudgetPlanViewModel.save() {
        askToSave()
        assertTrue(now.confirming)
        confirm()
    }

    @Test
    fun `opens on the next month with the average income`() {
        val viewModel = viewModel()
        assertEquals(1, viewModel.now.monthIndex)
        assertEquals("30000", viewModel.now.income?.toPlainString())
        // The plannable range and four past months.
        assertEquals(5, server.reads)
        assertFalse(viewModel.now.dirty)
    }

    @Test
    fun `writes the changes and reads them again once`() {
        val viewModel = viewModel()
        viewModel.type("1", "4000+1000,50")
        viewModel.commit(viewModel.row("1"), jan)
        assertEquals("5000,50", viewModel.now.edits.values.single())
        viewModel.type("2", "700")
        val reads = server.reads
        viewModel.save()
        assertEquals(listOf("1 2027-01-01..2027-01-31 5000.5 CZK", "2 2027-01-01..2027-01-31 700 CZK"), server.written.map { it.replace("5000.50", "5000.5") })
        // The check before writing and one reload, not one after every limit.
        assertEquals(6, server.reads - reads)
        assertEquals(PlanNotice.Saved(2), viewModel.now.notice)
        assertFalse(viewModel.now.dirty)
        assertFalse(viewModel.now.busy)
        assertTrue(viewModel.now.edits.isEmpty())
    }

    @Test
    fun `a refused limit stays typed in`() {
        server.refused["1"] = FireflyException.Validation("no", mapOf("amount" to listOf("Refused.")))
        val viewModel = viewModel()
        viewModel.type("1", "5000")
        viewModel.type("2", "700")
        viewModel.save()
        assertEquals(2, server.written.size)
        assertEquals(listOf("Jídlo"), viewModel.now.failures.map { it.change.budgetName })
        assertEquals(listOf("5000"), viewModel.now.changes.map { it.to?.toPlainString() })
        assertNull(viewModel.now.notice)
        // Typing again closes what was said.
        viewModel.type("1", "4000")
        assertTrue(viewModel.now.failures.isEmpty())
    }

    @Test
    fun `nothing is written over a limit changed elsewhere`() {
        val viewModel = viewModel()
        viewModel.type("2", "700")
        server.stored["2" to jan.start] = BigDecimal("650")
        viewModel.save()
        assertTrue(server.written.isEmpty())
        assertEquals(PlanRefusal.Changed, viewModel.now.refusal)
        // What was typed is still there, now against the new limit.
        assertEquals(listOf("650" to "700"), viewModel.now.changes.map { it.from?.toPlainString() to it.to?.toPlainString() })
        viewModel.save()
        assertEquals(BigDecimal("700"), server.stored["2" to jan.start])
    }

    @Test
    fun `an unreachable server writes nothing and keeps the plan`() {
        val viewModel = viewModel()
        viewModel.type("1", "5000")
        server.readError = FireflyException.Network(RuntimeException("offline"))
        viewModel.save()
        assertTrue(viewModel.now.refusal is PlanRefusal.Failed)
        assertTrue(viewModel.now.content is LoadState.Success)
        assertTrue(viewModel.now.canSave)
        assertTrue(server.written.isEmpty())
    }

    @Test
    fun `a lost connection or a stop leaves the rest typed in`() {
        server.refused["1"] = FireflyException.Network(RuntimeException("offline"))
        val viewModel = viewModel()
        viewModel.type("1", "5000")
        viewModel.type("2", "700")
        viewModel.save()
        assertEquals(1, server.written.size)
        assertEquals(2, viewModel.now.changes.size)
        // The one that was not even tried is not saved either.
        assertEquals(2, viewModel.now.failures.size)

        server.refused.clear()
        server.gate = CompletableDeferred()
        viewModel.save()
        assertTrue(viewModel.now.busy)
        viewModel.type("1", "1") // not while writing
        viewModel.stop()
        server.gate!!.complete(Unit)
        assertFalse(viewModel.now.busy)
        assertEquals(listOf("Doprava"), viewModel.now.changes.map { it.budgetName })
        assertEquals(BigDecimal("5000"), server.stored["1" to jan.start])
    }

    @Test
    fun `fills the month and says when there is nothing to fill`() {
        val viewModel = viewModel()
        viewModel.fill(FillSource.PREVIOUS)
        assertEquals(PlanNotice.NothingToFill, viewModel.now.notice)
        viewModel.fill(FillSource.AVERAGE)
        assertEquals(listOf("1300", "1300"), viewModel.now.changes.map { it.to?.toPlainString() })
        viewModel.moveMonth(1)
        viewModel.fill(FillSource.PREVIOUS)
        assertEquals(4, viewModel.now.changes.size)
        viewModel.discard()
        assertFalse(viewModel.now.dirty)
    }

    @Test
    fun `the income is kept until the average is wanted again`() {
        val viewModel = viewModel()
        viewModel.setIncome("40 000")
        assertEquals(BigDecimal("40000"), income.settings.value.plannedIncome)
        viewModel.setIncome("40 000x")
        assertEquals(BigDecimal("40000"), viewModel.now.income)
        viewModel.useAverageIncome()
        assertNull(income.settings.value.plannedIncome)
        assertEquals("30000", viewModel.now.income?.toPlainString())
        assertNull(viewModel.now.incomeText)
    }

    @Test
    fun `what was typed survives process death`() {
        val saved = SavedStateHandle()
        viewModel(saved).run {
            moveMonth(1)
            type("1", "5000")
        }
        val restored = viewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        assertEquals(2, restored.now.monthIndex)
        assertEquals(listOf("5000"), restored.now.changes.map { it.to?.toPlainString() })
    }

    @Test
    fun `a failed first load can be repeated`() {
        server.readError = FireflyException.Network(RuntimeException("offline"))
        val viewModel = viewModel()
        assertTrue(viewModel.now.content is LoadState.Error)
        server.readError = null
        viewModel.retry()
        assertTrue(viewModel.now.content is LoadState.Success)
    }

    @Test
    fun `a limit whose answer got lost counts as saved, the rest does not`() {
        server.refused["1"] = FireflyException.Network(RuntimeException("timeout"))
        server.storesRefused = true
        val viewModel = viewModel()
        viewModel.type("1", "5000")
        viewModel.save()
        assertEquals(PlanNotice.Saved(1), viewModel.now.notice)
        assertTrue(viewModel.now.failures.isEmpty())

        viewModel.onNoticeShown()
        viewModel.type("1", "6000")
        viewModel.type("2", "700")
        viewModel.save()
        assertNull(viewModel.now.notice)
        assertEquals(listOf("Doprava"), viewModel.now.failures.map { it.change.budgetName })
        assertEquals(listOf("Doprava"), viewModel.now.changes.map { it.budgetName })
    }

    @Test
    fun `saved limits are no open changes when the plan cannot be read again`() {
        val viewModel = viewModel()
        viewModel.type("1", "5000")
        viewModel.type("2", "700")
        server.failReload = true
        viewModel.save()
        assertEquals(PlanNotice.Saved(2), viewModel.now.notice)
        assertNotNull(viewModel.now.reloadError)
        assertFalse(viewModel.now.dirty)
        // The next save does not take them for someone else's.
        server.failReload = false
        server.readError = null
        viewModel.type("1", "5500")
        viewModel.save()
        assertNull(viewModel.now.refusal)
        assertEquals(BigDecimal("5500"), server.stored["1" to jan.start])
    }

    @Test
    fun `restored texts are not left without asking while the plan is not loaded`() {
        val saved = SavedStateHandle()
        viewModel(saved).type("1", "5000")
        server.readError = FireflyException.Network(RuntimeException("offline"))
        val restored = viewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        assertTrue(restored.now.content is LoadState.Error)
        assertTrue(restored.now.dirty)
        assertFalse(restored.now.canSave)
    }

    @Test
    fun `a new month keeps the shown one`() {
        val viewModel = viewModel()
        viewModel.type("1", "5000")
        val reads = server.reads
        viewModel.onShown()
        assertEquals(reads, server.reads)
        today = LocalDate.of(2027, 1, 2)
        viewModel.onShown()
        assertEquals(0, viewModel.now.monthIndex)
        assertEquals(listOf(jan), viewModel.now.changes.map { it.month })
    }
}
