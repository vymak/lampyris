package cz.vymak.lampyris.ui.transactions

import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkItemResult
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.BulkResult
import cz.vymak.lampyris.domain.BulkSkipReason
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.runBulk
import cz.vymak.lampyris.domain.testGroup
import cz.vymak.lampyris.domain.testSplit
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate

private val unsupportedRepository = Proxy.newProxyInstance(
    FireflyRepository::class.java.classLoader,
    arrayOf(FireflyRepository::class.java),
) { _, method, _ -> throw UnsupportedOperationException(method.name) } as FireflyRepository

/** Two groups per page. [outcomes] decides about single groups, [gate] holds the writes until completed. */
private class FakeRepository : FireflyRepository by unsupportedRepository {
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    var groups = (1..12).map { testGroup("$it", testSplit("j$it", description = "Tx $it")) }
    val outcomes = mutableMapOf<String, BulkItemResult>()
    val updates = mutableListOf<BulkChange>()
    var gate: CompletableDeferred<Unit>? = null
    var setupError: Exception? = null

    /** What a search finds as a server lists it: a row is one split, and a page ends after two of them. */
    var found: List<TransactionGroup> = emptyList()
    var searchError: Exception? = null

    /** Searches for the rest of cut groups, with their page. */
    val rests = mutableListOf<String>()

    override suspend fun searchTransactions(query: String, page: Int): Page<TransactionGroup> {
        val ids = Regex("^id:([0-9,]+) ").find(query)?.groupValues?.get(1)?.split(',')
        if (ids != null) rests += "$query/$page"
        searchError?.let { throw it }
        val rows = found.filter { ids == null || it.id in ids }
        return rows.chunked(2).let { Page(it.getOrElse(page - 1) { emptyList() }, page, it.size, rows.size) }
    }

    override suspend fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?) =
        groups.chunked(2).let { Page(it.getOrElse(page - 1) { emptyList() }, page, it.size, groups.size) }

    override suspend fun updateTransactions(ids: List<String>, change: BulkChange, options: BulkOptions): BulkResult {
        setupError?.let { throw it }
        updates += change
        return run(ids, options) { }
    }

    override suspend fun deleteTransactions(ids: List<String>, options: BulkOptions) =
        run(ids, options) { id -> groups = groups.filterNot { it.id == id } }

    private suspend fun run(ids: List<String>, options: BulkOptions, write: (String) -> Unit) =
        runBulk(ids, options, onMayHaveChanged = { changes.tryEmit(Unit) }) { id ->
            gate?.await()
            outcomes[id] ?: BulkItemResult(id, BulkStatus.DONE).also { write(id) }
        }

    override suspend fun autocompleteCategories(query: String) = listOf(Suggestion("1", "Potraviny"), Suggestion("2", "Auto"))
    override suspend fun autocompleteBudgets(query: String) = listOf(Suggestion("5", "Domácnost"))
    override suspend fun tags() = listOf(Tag("7", "Dovolená", null))
}

/** The selection of the transaction list and the bulk edit dialog. */
@OptIn(ExperimentalCoroutinesApi::class)
class BulkSelectionTest {

    private val repository = FakeRepository()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TransactionsViewModel.selectedIds() = state.value.selectedGroups.map { it.id }
    private val TransactionsViewModel.dialog: BulkEditState? get() = bulkEditor.state.value
    private fun TransactionsViewModel.summary() = (dialog?.phase as BulkPhase.Result).summary

    @Test
    fun `a day has a balance only once it is loaded whole`() {
        // All are of one day, two on a page.
        val vm = TransactionsViewModel(repository)
        val whole = listOf(BigDecimal(-100 * 12))
        repeat(5) {
            assertEquals(emptyList<BigDecimal>(), vm.state.value.days.single().net.map { it.amount }, "page ${it + 1}")
            vm.loadMore()
        }
        assertTrue(vm.state.value.endReached)
        assertEquals(whole, vm.state.value.days.single().net.map { it.amount.setScale(0) })

        val days = listOf("2026-12-02" to "1", "2026-12-01" to "2").map { (day, id) -> testGroup(id, testSplit("j$id", date = "${day}T10:00:00+01:00")) }
        fun nets(groups: List<TransactionGroup>, endReached: Boolean) = groupByDay(groups, endReached).map { "${it.date.dayOfMonth} ${it.net.size}" }
        assertEquals(listOf("2 1", "1 0"), nets(days, endReached = false))
        assertEquals(listOf("1 0", "2 1"), nets(days.reversed(), endReached = false))
        assertEquals(listOf("2 1", "1 1"), nets(days, endReached = true))
        assertEquals(listOf(LocalDate.of(2026, 12, 1), null, null), listOf(unfinishedDay(days, false), unfinishedDay(days, true), unfinishedDay(emptyList(), false)))
    }

    // ---- Selection ----

    @Test
    fun `toggles groups and keeps them in the order shown`() {
        val vm = TransactionsViewModel(repository)
        assertFalse(vm.state.value.isSelecting)
        vm.toggleSelection("2")
        vm.toggleSelection("1")
        assertEquals(listOf("1", "2"), vm.selectedIds())
        vm.toggleSelection("1")
        vm.toggleSelection("2")
        assertFalse(vm.state.value.isSelecting)
    }

    @Test
    fun `select all takes the loaded groups and toggles back`() {
        val vm = TransactionsViewModel(repository)
        vm.loadMore()
        vm.toggleSelection("3")
        assertFalse(vm.state.value.allSelected)
        vm.toggleSelectAll()
        assertEquals(listOf("1", "2", "3", "4"), vm.selectedIds())
        assertTrue(vm.state.value.allSelected)
        vm.loadMore()
        assertFalse(vm.state.value.allSelected)
        vm.toggleSelectAll()
        vm.toggleSelectAll()
        assertFalse(vm.state.value.isSelecting)
    }

    @Test
    fun `new filters clear the selection, a reload after a write keeps it`() {
        val vm = TransactionsViewModel(repository)
        vm.toggleSelection("2")
        repository.changes.tryEmit(Unit)
        assertEquals(listOf("2"), vm.selectedIds())
        vm.onTypeChange(TransactionListType.WITHDRAWAL)
        assertFalse(vm.state.value.isSelecting)
    }

    // ---- Runs ----

    @Test
    fun `after a run the failed groups stay selected even beyond the pages a plain reload keeps`() {
        val vm = TransactionsViewModel(repository)
        repeat(5) { vm.loadMore() }
        repository.outcomes["12"] = BulkItemResult("12", BulkStatus.FAILED, error = FireflyException.Server(500, "x"))
        repository.outcomes["2"] = BulkItemResult("2", BulkStatus.SKIPPED, BulkSkipReason.NO_WITHDRAWAL)
        listOf("1", "2", "12").forEach(vm::toggleSelection)

        vm.openBulkEdit(BulkKind.BUDGET)
        vm.bulkEditor.onBudgetChange(Suggestion("5", "Domácnost"))
        vm.bulkEditor.run()

        assertEquals(listOf<BulkChange>(BulkChange.SetBudget("5")), repository.updates)
        val summary = vm.summary()
        assertEquals(listOf(1, 1, 1), listOf(summary.done, summary.skipped, summary.failed))
        assertEquals(listOf("Tx 12", "Tx 2"), summary.problems.map { it.title })
        assertEquals(listOf("12"), vm.selectedIds())
        vm.bulkEditor.dismiss()
        assertNull(vm.dialog)
    }

    @Test
    fun `a delete removes the groups and ends the selection`() {
        val vm = TransactionsViewModel(repository)
        vm.toggleSelectAll()
        vm.openBulkEdit(BulkKind.DELETE)
        vm.bulkEditor.run()
        assertEquals(2, vm.summary().done)
        assertFalse(vm.state.value.isSelecting)
        assertEquals(listOf("3", "4"), vm.state.value.days.flatMap { it.groups }.map { it.id })
    }

    @Test
    fun `stopping finishes the running groups and keeps the others selected`() {
        val vm = TransactionsViewModel(repository)
        repeat(2) { vm.loadMore() }
        vm.toggleSelectAll()
        val gate = CompletableDeferred<Unit>()
        repository.gate = gate
        vm.openBulkEdit(BulkKind.CATEGORY)
        vm.bulkEditor.onCategoryChange("auto")
        vm.bulkEditor.run()
        assertEquals(BulkPhase.Running(0, 6), vm.dialog?.phase)
        vm.bulkEditor.dismiss() // not while running
        assertNotNull(vm.dialog)

        vm.bulkEditor.stop()
        assertEquals(BulkPhase.Running(0, 6, stopping = true), vm.dialog?.phase)
        gate.complete(Unit)

        assertEquals(listOf(4, 2), vm.summary().let { listOf(it.done, it.cancelled) })
        assertEquals(listOf("5", "6"), vm.selectedIds())
    }

    @Test
    fun `a failure before any group ran is reported for every group`() {
        repository.setupError = FireflyException.NotConfigured()
        val vm = TransactionsViewModel(repository)
        vm.toggleSelectAll()
        vm.openBulkEdit(BulkKind.CATEGORY)
        vm.bulkEditor.run()
        assertEquals(2, vm.summary().failed)
        assertInstanceOf(FireflyException.NotConfigured::class.java, vm.summary().problems.first().error)
        assertEquals(listOf("1", "2"), vm.selectedIds())
    }

    // ---- Split transactions in a search that is not loaded to its end ----

    private fun part(id: String, journalId: String, tag: String, day: String = "2026-12-10", title: String? = "Albert") =
        testGroup(id, testSplit(journalId, date = "${day}T10:00:00+01:00", tags = listOf(tag)), title = title)

    /** The page ends in the middle of 9, whose parts are not next to each other; 7 has a single split. */
    private fun search(pagesBySplits: Boolean = true): TransactionsViewModel {
        repository.found = listOf(
            part("7", "j7", "a", day = "2026-12-11", title = null), part("9", "j1", "a"),
            part("8", "j3", "c"), part("9", "j2", "b"), part("9", "j4", "a"),
        )
        return TransactionsViewModel(repository, initialQuery = "Albert", pagesBySplits = { pagesBySplits })
    }

    private fun TransactionsViewModel.setCategory(name: String) {
        openBulkEdit(BulkKind.CATEGORY)
        bulkEditor.onCategoryChange(name)
        bulkEditor.run()
    }

    @Test
    fun `a receipt cut by the end of a search page changes in all its matching parts`() {
        val vm = search()
        vm.toggleSelectAll()
        assertEquals(listOf("7", "9"), vm.selectedIds())
        vm.setCategory("Auto")
        assertEquals(listOf<BulkChange>(BulkChange.SetCategory("Auto", setOf("j7", "j1", "j2", "j4"))), repository.updates)
        assertEquals(listOf("id:9 Albert/1", "id:9 Albert/2"), repository.rests)
        assertEquals(2, vm.summary().done)
    }

    /** Nothing keeps one date for all parts: the web interface edits each split separately. */
    @Test
    fun `a part with an older date changes too, also when the loaded one is not at the end of the page`() {
        repository.found = listOf(part("9", "j1", "a", day = "2026-12-20"), part("8", "j3", "c"), part("9", "j2", "b", day = "2026-11-01"))
        val vm = TransactionsViewModel(repository, initialQuery = "Albert")
        vm.toggleSelection("9")
        vm.setCategory("Auto")
        assertEquals(listOf<BulkChange>(BulkChange.SetCategory("Auto", setOf("j1", "j2"))), repository.updates)
        assertEquals(1, vm.summary().done)
    }

    @Test
    fun `when the rest of a cut receipt cannot be read nothing changes and nothing passes as done`() {
        val vm = search()
        vm.toggleSelectAll()
        repository.searchError = FireflyException.Network(IOException("down"))
        vm.setCategory("Auto")
        assertEquals(emptyList<BulkChange>(), repository.updates)
        assertEquals(listOf(0, 2), vm.summary().let { listOf(it.done, it.failed) })
        assertEquals(listOf("7", "9"), vm.selectedIds())

        repository.searchError = null
        vm.bulkEditor.dismiss()
        vm.setCategory("Auto")
        assertEquals(setOf("j7", "j1", "j2", "j4"), repository.updates.single().journalIds)
    }

    @Test
    fun `tags to remove are offered also from the parts that are not loaded`() {
        val vm = search()
        vm.toggleSelectAll()
        vm.openBulkEdit(BulkKind.REMOVE_TAGS)
        assertEquals(listOf("a", "b"), vm.dialog?.presentTags)
        vm.bulkEditor.onRemovedTagToggle("b")
        vm.bulkEditor.run()
        assertEquals(listOf<BulkChange>(BulkChange.RemoveTags(listOf("b"), setOf("j7", "j1", "j2", "j4"))), repository.updates)
        assertEquals(2, repository.rests.size, "read once")
    }

    @Test
    fun `nothing more is read when no selected transaction can be cut`() {
        val newer = search()
        newer.toggleSelection("7")
        newer.setCategory("Auto")
        val offline = search(pagesBySplits = false)
        offline.toggleSelectAll()
        offline.setCategory("Auto")
        val all = search()
        repeat(2) { all.loadMore() }
        all.toggleSelectAll()
        all.setCategory("Auto")
        val deleted = search()
        deleted.toggleSelectAll()
        deleted.openBulkEdit(BulkKind.DELETE)
        deleted.bulkEditor.run()
        assertEquals(emptyList<String>(), repository.rests)
        assertEquals(
            listOf(setOf("j7"), setOf("j7", "j1"), setOf("j7", "j1", "j2", "j3", "j4")),
            repository.updates.map { it.journalIds },
        )
        assertEquals(2, deleted.summary().done)
    }

    // ---- The chosen value ----

    @Test
    fun `a typed category takes the spelling of an existing one`() {
        val vm = TransactionsViewModel(repository)
        vm.toggleSelection("1")
        vm.openBulkEdit(BulkKind.CATEGORY)
        assertEquals(BulkChange.SetCategory(null), vm.dialog?.change)
        vm.bulkEditor.onCategoryChange(" potraviny ")
        assertEquals(BulkChange.SetCategory("Potraviny"), vm.dialog?.change)
        assertEquals(false, vm.dialog?.isNewCategory)
        vm.bulkEditor.onCategoryChange("Zahrada")
        assertEquals(BulkChange.SetCategory("Zahrada"), vm.dialog?.change)
        assertEquals(true, vm.dialog?.isNewCategory)
    }

    @Test
    fun `tags are added by a comma, a pick or just typed`() {
        val vm = TransactionsViewModel(repository)
        vm.toggleSelection("1")
        vm.openBulkEdit(BulkKind.ADD_TAGS)
        assertNull(vm.dialog?.change)
        vm.bulkEditor.onTagInputChange("dovolená,")
        assertEquals(listOf("Dovolená"), vm.dialog?.tags)
        vm.bulkEditor.onTagInputChange("auto")
        assertEquals(BulkChange.AddTags(listOf("Dovolená", "auto")), vm.dialog?.change)
        vm.bulkEditor.onTagInputCommit()
        vm.bulkEditor.onTagRemove("Dovolená")
        assertEquals(BulkChange.AddTags(listOf("auto")), vm.dialog?.change)
    }

    @Test
    fun `tags to remove are picked from those of the selection`() {
        repository.groups = listOf(testGroup("1", testSplit("11", tags = listOf("b", "A"))), testGroup("2", testSplit("21", tags = listOf("a", "c"))))
        val vm = TransactionsViewModel(repository)
        vm.toggleSelectAll()
        vm.openBulkEdit(BulkKind.REMOVE_TAGS)
        assertEquals(listOf("A", "b", "c"), vm.dialog?.presentTags)
        assertNull(vm.dialog?.change)
        vm.bulkEditor.onRemovedTagToggle("b")
        vm.bulkEditor.onRemovedTagToggle("c")
        vm.bulkEditor.onRemovedTagToggle("b")
        assertEquals(BulkChange.RemoveTags(listOf("c")), vm.dialog?.change)
    }

    // ---- Helpers ----

    @Test
    fun `counts the groups a budget change touches`() {
        val groups: List<TransactionGroup> = listOf(
            testGroup("1", testSplit("1")),
            testGroup("2", testSplit("2", TransactionType.DEPOSIT)),
            testGroup("3", testSplit("3", TransactionType.TRANSFER)),
        )
        assertEquals(1, budgetApplicableCount(groups))
    }

    @Test
    fun `summarises a run with failures first and what stays selected`() {
        val error = FireflyException.Validation("Bad", emptyMap())
        val summary = bulkSummary(
            BulkResult(
                listOf(
                    BulkItemResult("1", BulkStatus.DONE),
                    BulkItemResult("2", BulkStatus.SKIPPED, BulkSkipReason.NO_WITHDRAWAL),
                    BulkItemResult("3", BulkStatus.FAILED, error = error),
                    BulkItemResult("4", BulkStatus.UNCHANGED),
                    BulkItemResult("5", BulkStatus.CANCELLED),
                ),
            ),
        ) { "T$it" }
        assertEquals(
            BulkSummary(
                done = 1, unchanged = 1, skipped = 1, failed = 1, cancelled = 1,
                problems = listOf(
                    BulkProblem("3", "T3", BulkStatus.FAILED, error = error),
                    BulkProblem("2", "T2", BulkStatus.SKIPPED, BulkSkipReason.NO_WITHDRAWAL),
                    BulkProblem("5", "T5", BulkStatus.CANCELLED),
                ),
                keepSelected = setOf("3", "5"),
            ),
            summary,
        )
    }
}
