package cz.vymak.lampyris.ui.reconcile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.repository.WriteRequests
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkItemResult
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.BulkResult
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.testGroup
import cz.vymak.lampyris.domain.testSplit
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.export.ExportSaveException
import cz.vymak.lampyris.ui.export.ExportSaveTarget
import cz.vymak.lampyris.ui.receipts.testAccount
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch

private val PERIOD = Period(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 15))
private val CHECKING = testAccount("1")
private val EUR = Currency(id = "2", code = "EUR", symbol = "€")

private fun day(date: String) = "${date}T10:00:00+01:00"
private fun big(value: String) = BigDecimal(value)
private fun TransactionSplit.marked() = copy(reconciled = true)

/** The same cases as in Lampyris web (screens/reconcile/reconcile.test.ts). */
private val GROUPS = listOf(
    testGroup("g1", testSplit("after", date = day("2026-12-16"), amount = "5")),
    testGroup(
        "g2",
        testSplit("a", date = day("2026-12-10"), amount = "100"),
        testSplit("b", date = day("2026-12-10"), amount = "20").marked(),
        title = "Nákup",
    ),
    testGroup("g3", testSplit("in", TransactionType.DEPOSIT, day("2026-12-05"), "1000", sourceId = "50", destinationId = "1")),
    testGroup(
        "g4",
        testSplit("euro", TransactionType.TRANSFER, day("2026-12-04"), "10", sourceId = "3", destinationId = "1")
            .copy(currency = EUR, foreignAmount = big("250"), foreignCurrency = CHECKING.currency),
    ),
    testGroup("g5", testSplit("before", date = day("2026-11-29"), amount = "7")),
    testGroup("g6", testSplit("settled", date = day("2026-11-28"), amount = "8").marked()),
    testGroup("g7", testSplit("foreign", date = day("2026-12-04"), sourceId = "9", destinationId = "20")),
)

class ReconcileLogicTest {

    private val rows = reconcileRows(GROUPS, CHECKING, PERIOD)

    /** Firefly III's balance before the period is the statement's unless given. */
    private fun sums(ticks: Ticks, opening: String, closing: String, before: String = opening, rows: List<ReconcileRow> = this.rows) =
        reconcileSums(rows, ticks, big(opening), big(closing), big(before))

    private fun ReconcileSums.texts() = listOf(difference, gap).map { it.toPlainString() }

    private fun explaining(ticks: Ticks, sums: ReconcileSums) = explainingRows(rows, ticks, sums).map { it.journalId }

    @Test
    fun `lists the splits of the account signed in its currency and ticks only the period, reconciled or not`() {
        assertEquals(Period(LocalDate.of(2026, 11, 24), LocalDate.of(2026, 12, 18)), listedRange(PERIOD))
        assertEquals(
            listOf(
                listOf("after", "-5", StatementPlace.AFTER, false),
                listOf("a", "-100", StatementPlace.IN, true),
                listOf("b", "-20", StatementPlace.IN, true),
                listOf("in", "1000", StatementPlace.IN, true),
                listOf("euro", "250", StatementPlace.IN, true),
                listOf("before", "-7", StatementPlace.BEFORE, false),
                listOf("settled", "-8", StatementPlace.BEFORE, false),
            ),
            rows.map { listOf(it.journalId, it.amount.toPlainString(), it.place, it.isTicked(emptyMap())) },
        )
    }

    @Test
    fun `adds up what is ticked and writes only what has no mark yet`() {
        val sums = sums(emptyMap(), "500", "1630")
        assertEquals("1130", sums.ticked.toPlainString())
        assertEquals("1630", sums.computed.toPlainString())
        assertEquals(listOf("0", "0"), sums.texts())
        val ticks = mapOf("in" to false, "before" to true)
        assertEquals("1007", sums(ticks, "500", "1630").difference.toPlainString())
        assertEquals(listOf("a", "euro", "before"), unmarkedRows(rows, ticks).map { it.journalId })
    }

    @Test
    fun `a transaction of the statement before can be left out although it is reconciled`() {
        val sums = sums(emptyMap(), "480", "1630", before = "500")
        assertEquals("20", sums.difference.toPlainString())
        assertEquals(listOf("b"), explaining(emptyMap(), sums))
        assertEquals(listOf("0", "0"), sums(mapOf("b" to false), "480", "1630", before = "500").texts())
    }

    @Test
    fun `a transfer that the other account has reconciled already can be taken`() {
        val open = sums(emptyMap(), "508", "1630", before = "500")
        assertEquals(listOf("settled"), explaining(emptyMap(), open))
        assertEquals(listOf("0", "0"), sums(mapOf("settled" to true), "508", "1630", before = "500").texts())
    }

    @Test
    fun `a payment that is in the opening balance already does not explain a difference`() {
        // An expense of 7 is missing; an equal one from before the period would only hide it.
        val missing = sums(emptyMap(), "500", "1623")
        assertEquals("-7", missing.difference.toPlainString())
        assertEquals(emptyList<String>(), explaining(emptyMap(), missing))
        // Ticked by hand anyway, the sum fits but the account does not.
        assertEquals(listOf("0", "7"), sums(mapOf("before" to true), "500", "1623").texts())
    }

    @Test
    fun `tells an older difference from the one of this statement`() {
        val sums = sums(emptyMap(), "520", "1650", before = "500")
        assertEquals(listOf("0", "-20"), sums.texts())
        assertTrue(sums.fits && sums.hasGap)
    }

    /** It was reported as an older difference, although the account was right. */
    @Test
    fun `the opening balance of a new account is the one of the statement`() {
        val own = reconcileRows(
            listOf(
                testGroup("g1", testSplit("shop", date = day("2026-12-10"), amount = "1500")),
                testGroup("g2", testSplit("opening", TransactionType.OPENING_BALANCE, day("2026-12-01"), "10000", sourceId = "70", destinationId = "1")),
            ),
            CHECKING,
            PERIOD,
        )
        val left = mapOf("opening" to false)
        // Copied from the statement, where it is no movement: nothing is wrong.
        assertEquals(listOf("0", "0"), sums(left, "10000", "8500", before = "0", rows = own).texts())
        // Left ticked with the zero Firefly III had the day before, it fits as well.
        assertEquals(listOf("0", "0"), sums(emptyMap(), "0", "8500", before = "0", rows = own).texts())
        // A statement that opens with something else still shows by how much.
        assertEquals(listOf("0", "1000"), sums(left, "9000", "7500", before = "0", rows = own).texts())
    }

    @Test
    fun `the next statement starts clean`() {
        val marked = GROUPS.map { g -> g.copy(splits = g.splits.map { it.copy(reconciled = it.journalId != "after") }) }
        val next = reconcileRows(marked, CHECKING, Period(LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 31)))
        assertEquals(listOf("0", "0"), sums(emptyMap(), "1000", "995", rows = next).texts())
        assertEquals(listOf("after"), unmarkedRows(next, emptyMap()).map { it.journalId })
    }

    @Test
    fun `corrects through the reconciliation account, or with an ordinary transaction without one`() {
        fun body(difference: String, own: String?) = WriteRequests.createTransaction(
            correctionDraft(CHECKING, big(difference), PERIOD.end, "Vyrovnání", own, "Protistrana", ZoneOffset.ofHours(1)),
        ).transactions.single()
        with(body("3", "77")) {
            assertEquals(listOf("reconciliation", "3", "77", "1"), listOf(type, amount, sourceId, destinationId))
            assertEquals(true, reconciled)
            assertNull(sourceName)
        }
        with(body("-3", "77")) { assertEquals(listOf("reconciliation", "3", "1", "77"), listOf(type, amount, sourceId, destinationId)) }
        with(body("3", null)) { assertEquals(listOf("deposit", "Protistrana", "1"), listOf(type, sourceName, destinationId)) }
        with(body("-3", null)) { assertEquals(listOf("withdrawal", "1", "Protistrana"), listOf(type, sourceId, destinationName)) }
    }

    @Test
    fun `the correction is dated by the midnight of the server`() {
        assertEquals(ZoneOffset.ofHours(1), serverOffset(GROUPS, PERIOD.end))
        val utc = GROUPS.map { g -> g.copy(splits = g.splits.map { it.copy(date = it.date.withOffsetSameInstant(ZoneOffset.UTC)) }) }
        val draft = correctionDraft(CHECKING, big("3"), PERIOD.end, "x", "77", "y", serverOffset(utc, PERIOD.end))
        assertEquals("2026-12-15T00:00Z", draft.splits.single().date.toString())
    }

    @Test
    fun `the report lists what is on the statement and what is not, oldest first`() {
        val ticks = mapOf("euro" to false)
        val report = reconcileReport(CHECKING, PERIOD, big("500"), big("1380"), rows, ticks, sums(ticks, "500", "1380", before = "490"))
        assertEquals(listOf("in", "b", "a"), report.rows.map { it.journalId })
        assertEquals(listOf("euro"), report.open.map { it.journalId })
        assertEquals(listOf("0", "-10"), report.sums.texts())
        assertEquals("lampyris-odsouhlaseni-2026-12-01-2026-12-15.pdf", reconcileFileName(report))
    }
}

/** The whole flow on the demo data. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReconcileViewModelTest {

    /** Counts the writes of the demo and can spoil them. */
    private class Server(val demo: DemoFireflyRepository) : FireflyRepository by demo {
        val created = mutableListOf<TransactionDraft>()
        var markError: FireflyException? = null
        var hasCorrectionAccount = true
        var correctionError: FireflyException? = null
        var beforeBalances: suspend () -> Unit = {}
        var virtualBalance: BigDecimal = BigDecimal.ZERO
        var onGroupMarked: (Int) -> Unit = {}

        /** Like Firefly III: the virtual balance is in every balance. */
        override suspend fun account(id: String) = demo.account(id).let {
            it.copy(balance = it.balance + virtualBalance, virtualBalance = virtualBalance)
        }

        override suspend fun accountBalanceHistory(start: LocalDate, end: LocalDate, period: ChartPeriod, accountIds: List<String>?) =
            beforeBalances().let { demo.accountBalanceHistory(start, end, period, accountIds) }.map { series ->
                series.copy(points = series.points.map { it.copy(value = it.value + virtualBalance) })
            }

        override suspend fun updateTransactions(ids: List<String>, change: BulkChange, options: BulkOptions): BulkResult {
            val error = markError ?: return demo.updateTransactions(
                ids, change,
                BulkOptions(1, options.isStopped, options.stopWhenDisconnected) { done, total ->
                    options.onProgress(done, total)
                    onGroupMarked(done)
                },
            )
            return BulkResult(ids.map { BulkItemResult(it, BulkStatus.FAILED, error = error) })
        }

        override suspend fun reconciliationAccountId(account: Account) =
            if (hasCorrectionAccount) demo.reconciliationAccountId(account) else null

        override suspend fun createTransaction(draft: TransactionDraft): TransactionGroup {
            created += draft
            correctionError?.let { throw it }
            return demo.createTransaction(draft)
        }
    }

    private val today = LocalDate.of(2026, 12, 16)
    private var ioDispatcher: CoroutineDispatcher = Dispatchers.Main
    private val server = Server(
        DemoFireflyRepository(Clock.fixed(Instant.parse("2026-12-16T09:00:00Z"), ZoneId.systemDefault()), latencyMs = 0),
    )
    private var pdfError: Exception? = null
    private val reports = mutableListOf<ReconcileReport>()
    private var pdfGate: CountDownLatch? = null
    private val viewModels = mutableListOf<ReconcileViewModel>()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    /** A reload still running in the background must not come back to a main dispatcher that is gone. */
    @AfterEach
    fun tearDown() {
        runBlocking { viewModels.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private suspend fun own(): Account = server.accounts(AccountListType.ASSET).first { it.accountNumber == "2801234567/2010" }

    private suspend fun balance(date: LocalDate): BigDecimal =
        server.demo.accountBalanceHistory(date, date, ChartPeriod.DAY, listOf(own().id)).single().points.last().value

    /** The statement says [extra] more than Firefly III. */
    private suspend fun viewModel(extra: String = "0", saved: SavedStateHandle = SavedStateHandle()): ReconcileViewModel {
        val account = own()
        val closing = balance(PERIOD.end) + big(extra)
        val vm = ReconcileViewModel(
            accountId = account.id,
            repository = server,
            initialPeriod = PERIOD,
            initialClosing = closing,
            pdfDir = File("exports"),
            writePdf = { report, _ ->
                pdfGate?.await()
                pdfError?.let { throw it }
                reports += report
            },
            savedState = saved,
            ioDispatcher = ioDispatcher,
            today = { today },
        )
        viewModels += vm
        await { vm.state.value.statement !is LoadState.Loading && vm.state.value.account !is LoadState.Loading }
        return vm
    }

    /** The demo works on a real background dispatcher. */
    private fun await(condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "timed out" }
            Thread.sleep(5)
        }
    }

    private fun ReconcileViewModel.save(correct: Boolean) {
        askToSave()
        await { state.value.correctionAccount !is LoadState.Loading || state.value.sums?.fits == true }
        confirm(correct)
        await { !state.value.busy }
    }

    @Test
    fun `marks the period and keeps income and expenses when it books the correction`() = runTest {
        val before = server.summary(PERIOD.start, PERIOD.end)
        val vm = viewModel(extra = "12.34")
        assertEquals(0, vm.state.value.sums!!.difference.compareTo(big("12.34")))
        assertFalse(vm.state.value.sums!!.hasGap)
        assertTrue(vm.state.value.unmarked.isNotEmpty())

        vm.save(correct = true)

        val state = vm.state.value
        assertNull(state.problem)
        assertTrue(state.finished && state.sums!!.fits && !state.canSave)
        assertEquals(TransactionType.RECONCILIATION, server.created.single().type)
        assertEquals(0, balance(PERIOD.end).compareTo(state.closing))
        val after = server.summary(PERIOD.start, PERIOD.end)
        assertEquals(before.earned, after.earned)
        assertEquals(before.spent, after.spent)
        assertTrue(server.accounts(AccountListType.ALL).none { it.type == AccountType.RECONCILIATION })
        assertTrue(server.transactions(1).items.none { it.type == TransactionType.RECONCILIATION })

        vm.makePdf(PdfAction.SHARE)
        assertInstanceOf(PdfState.Ready::class.java, vm.state.value.pdf)
        assertEquals(state.rows.count { it.place == StatementPlace.IN }, reports.single().rows.size)
        pdfError = IllegalStateException("full")
        vm.makePdf(PdfAction.SAVE)
        assertInstanceOf(PdfState.Failed::class.java, vm.state.value.pdf)
    }

    @Test
    fun `without the server's account the correction is an ordinary transaction, and the difference can stay`() = runTest {
        server.hasCorrectionAccount = false
        val vm = viewModel(extra = "-5")
        vm.save(correct = false)
        assertTrue(server.created.isEmpty())
        assertTrue(vm.state.value.finished && vm.state.value.canSave)

        vm.save(correct = true)
        assertEquals(TransactionType.WITHDRAWAL, server.created.single().type)
        assertTrue(vm.state.value.sums!!.fits)
    }

    @Test
    fun `nothing is written when the transactions changed meanwhile`() = runTest {
        val vm = viewModel()
        val row = vm.state.value.unmarked.first()
        vm.changeGate.setVisible(false) // the change comes from elsewhere
        server.demo.deleteTransaction(row.groupId)
        vm.save(correct = false)
        assertEquals(ReconcileProblem.Changed, vm.state.value.problem)
        assertTrue(vm.state.value.rows.filter { it.place == StatementPlace.IN }.any { !it.reconciled })
        assertTrue(vm.state.value.rows.none { it.groupId == row.groupId })
    }

    @Test
    fun `a failed mark stops before the correction`() = runTest {
        val vm = viewModel(extra = "10")
        server.markError = FireflyException.Forbidden()
        vm.save(correct = true)
        assertInstanceOf(ReconcileProblem.NotMarked::class.java, vm.state.value.problem)
        assertTrue(server.created.isEmpty())
    }

    @Test
    fun `the virtual balance of the account is no money of the statement`() = runTest {
        server.virtualBalance = big("50000")
        val vm = viewModel()
        val state = vm.state.value
        assertEquals(0, state.opening!!.compareTo(balance(PERIOD.start.minusDays(1))))
        assertTrue(state.sums!!.fits && !state.sums!!.hasGap)
        assertEquals(0, state.stored!!.after.compareTo(balance(PERIOD.end)))
    }

    @Test
    fun `a lost connection after saving says what is stored, and a reload clears it`() = runTest {
        val vm = viewModel(extra = "10")
        server.onGroupMarked = { server.beforeBalances = { throw FireflyException.Network(IOException("gone")) } }
        vm.save(correct = true)
        val problem = assertInstanceOf(ReconcileProblem.NotReloaded::class.java, vm.state.value.problem)
        assertTrue(problem.written)
        assertTrue(vm.state.value.stale && !vm.state.value.canSave)
        assertEquals(1, server.created.size)

        server.beforeBalances = {}
        vm.reload()
        await { vm.state.value.problem == null }
        assertTrue(vm.state.value.finished && vm.state.value.sums!!.fits)
    }

    @Test
    fun `a failed correction says that the transactions are marked`() = runTest {
        server.correctionError = FireflyException.Server(500, "x")
        val vm = viewModel(extra = "10")
        vm.save(correct = true)
        assertInstanceOf(ReconcileProblem.NotCorrected::class.java, vm.state.value.problem)
        assertTrue(vm.state.value.finished && vm.state.value.canSave)
    }

    @Test
    fun `stopping leaves the rest unmarked and books nothing`() = runTest {
        val vm = viewModel(extra = "10")
        val groups = vm.state.value.unmarked.map { it.groupId }.distinct()
        val seen = mutableListOf<MarkProgress?>()
        server.onGroupMarked = { done ->
            seen += vm.state.value.progress
            if (done == 2) vm.stop()
        }
        vm.save(correct = true)
        assertEquals(MarkProgress(1, groups.size), seen.first())
        assertNull(vm.state.value.progress)
        assertEquals(groups.drop(2), vm.state.value.unmarked.map { it.groupId }.distinct())
        assertEquals(ReconcileProblem.Stopped(vm.state.value.unmarked.size), vm.state.value.problem)
        assertTrue(server.created.isEmpty())
    }

    @Test
    fun `nothing is written when changes elsewhere cancel out`() = runTest {
        val vm = viewModel()
        val account = own()
        vm.changeGate.setVisible(false)
        for (incoming in listOf(true, false)) {
            server.demo.createTransaction(
                TransactionDraft(
                    type = if (incoming) TransactionType.DEPOSIT else TransactionType.WITHDRAWAL,
                    splits = listOf(
                        SplitDraft(
                            date = OffsetDateTime.parse("2026-12-10T10:00:00+01:00"), amount = big("77"), description = "x",
                            sourceId = account.id.takeIf { !incoming }, sourceName = "A".takeIf { incoming },
                            destinationId = account.id.takeIf { incoming }, destinationName = "B".takeIf { !incoming },
                        ),
                    ),
                ),
            )
        }
        vm.save(correct = false)
        assertEquals(ReconcileProblem.Changed, vm.state.value.problem)
        assertTrue(vm.state.value.unmarked.isNotEmpty())
    }

    @Test
    fun `a report drawn from old ticks is never handed over`() = runTest {
        ioDispatcher = Dispatchers.IO
        val vm = viewModel()
        vm.save(correct = false)
        val row = vm.state.value.rows.first { it.place == StatementPlace.BEFORE }
        pdfGate = CountDownLatch(1)
        vm.makePdf(PdfAction.SAVE)
        assertEquals(PdfState.Making, vm.state.value.pdf)
        vm.setOpening("1")
        assertNull(vm.state.value.pdf)
        vm.makePdf(PdfAction.SHARE)
        pdfGate!!.countDown()
        await { vm.state.value.pdf is PdfState.Ready }
        assertEquals(PdfAction.SHARE, (vm.state.value.pdf as PdfState.Ready).action)
        assertEquals("1", reports.last().opening.toPlainString())
        assertFalse(row.isTicked(vm.state.value.ticks))

        vm.savePdf(File("missing"), object : ExportSaveTarget {
            override fun openOutput() = throw IOException()
            override fun discard() = Unit
        })
        await { vm.state.value.pdf is PdfState.Failed }
        assertInstanceOf(ExportSaveException::class.java, (vm.state.value.pdf as PdfState.Failed).error)
    }

    @Test
    fun `taking a mark off unticks the transaction`() = runTest {
        val vm = viewModel()
        vm.save(correct = false)
        val row = vm.state.value.rows.first { it.place == StatementPlace.IN }
        assertTrue(row.reconciled)
        vm.undo(row)
        await { !vm.state.value.busy }
        val now = vm.state.value.rows.first { it.journalId == row.journalId }
        assertFalse(now.reconciled)
        assertFalse(now.isTicked(vm.state.value.ticks))
        // Now the statement misses it (or an equal one).
        assertEquals(now.amount, vm.state.value.sums?.difference)
        assertEquals(now.amount, vm.state.value.hint?.amount?.let { if (vm.state.value.hint!!.isTicked(vm.state.value.ticks)) it.negate() else it })
    }

    @Test
    fun `another period drops the ticks, and what was typed survives process death`() = runTest {
        val saved = SavedStateHandle()
        val vm = viewModel(saved = saved)
        val row = vm.state.value.rows.first { it.place == StatementPlace.IN }
        vm.tick(row.journalId, false)
        vm.setOpening("100")
        vm.setClosing("-250,50")

        val restored = viewModel(extra = "99", saved = saved).state.value
        assertEquals(mapOf(row.journalId to false), restored.ticks)
        assertEquals(listOf("100", "-250.50"), listOf(restored.opening, restored.closing).map { it!!.toPlainString() })

        // The same start: the typed opening balance stays. Another one: Firefly III's balance of that day.
        vm.setPeriod(Period(PERIOD.start, today))
        assertEquals("100", vm.state.value.openingText)
        assertTrue(vm.state.value.ticks.isEmpty())
        vm.setPeriod(Period(PERIOD.start.plusDays(1), today))
        assertNull(vm.state.value.openingText)
        assertEquals("-250,50", vm.state.value.closingText)
    }

    @Test
    fun `a balance the server does not give is an error, never a guess`() = runTest {
        server.beforeBalances = { throw FireflyException.Server(500, "x") }
        val vm = viewModel()
        assertInstanceOf(LoadState.Error::class.java, vm.state.value.statement)
        assertNull(vm.state.value.sums)
        assertFalse(vm.state.value.canSave)
        server.beforeBalances = {}
        vm.retry()
        await { vm.state.value.statement.dataOrNull != null }
        assertTrue(vm.state.value.sums!!.fits)
    }
}
