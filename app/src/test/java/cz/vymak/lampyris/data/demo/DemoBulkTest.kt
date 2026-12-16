package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkItemResult
import cz.vymak.lampyris.domain.BulkSkipReason
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** Bulk edits and deletes in the demo. */
@OptIn(ExperimentalCoroutinesApi::class)
class DemoBulkTest {

    private val demo = DemoFireflyRepository(
        clock = Clock.fixed(Instant.parse("2026-12-10T09:00:00Z"), ZoneId.of("Europe/Prague")),
        latencyMs = 0,
    )

    private suspend fun first(type: TransactionListType, count: Int): List<TransactionGroup> =
        demo.transactions(1, type).items.take(count)

    private fun List<BulkItemResult>.statuses() = map { it.status }

    @Test
    fun `sets a category on many groups and emits once`() = runTest {
        val groups = first(TransactionListType.WITHDRAWAL, 3)
        val ids = groups.map { it.id }
        var changes = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { demo.changes.collect { changes++ } }

        val result = demo.updateTransactions(ids, BulkChange.SetCategory("Hromadná kategorie"))

        assertEquals(List(3) { BulkStatus.DONE }, result.items.statuses())
        testScheduler.runCurrent()
        assertEquals(1, changes)
        for (group in groups) {
            val after = demo.transaction(group.id)
            assertTrue(after.splits.all { it.categoryName == "Hromadná kategorie" && it.categoryId != null })
            // Nothing else changed.
            assertEquals(
                group.splits,
                after.splits.zip(group.splits) { new, old -> new.copy(categoryId = old.categoryId, categoryName = old.categoryName) },
            )
        }

        val again = demo.updateTransactions(ids, BulkChange.SetCategory("Hromadná kategorie"))
        assertEquals(List(3) { BulkStatus.UNCHANGED }, again.items.statuses())
        testScheduler.runCurrent()
        assertEquals(1, changes)
    }

    @Test
    fun `sets budgets on withdrawals, skips transfers and fails for an unknown budget or transaction`() = runTest {
        val withdrawal = first(TransactionListType.WITHDRAWAL, 1).single()
        val transfer = first(TransactionListType.TRANSFER, 1).single()
        val budget = demo.autocompleteBudgets("").first { it.id != withdrawal.first.budgetId }

        val result = demo.updateTransactions(listOf(withdrawal.id, transfer.id, "999999"), BulkChange.SetBudget(budget.id))
        assertEquals(listOf(BulkStatus.DONE, BulkStatus.SKIPPED, BulkStatus.FAILED), result.items.statuses())
        assertEquals(BulkSkipReason.NO_WITHDRAWAL, result.items[1].reason)
        assertInstanceOf(FireflyException.NotFound::class.java, result.items[2].error)
        assertEquals(budget.name, demo.transaction(withdrawal.id).first.budgetName)

        val unknown = demo.updateTransactions(listOf(withdrawal.id), BulkChange.SetBudget("424242")).items.single()
        assertEquals(BulkStatus.FAILED, unknown.status)
        assertInstanceOf(FireflyException.Validation::class.java, unknown.error)

        val cleared = demo.updateTransactions(listOf(withdrawal.id), BulkChange.SetBudget(null))
        assertEquals(listOf(BulkStatus.DONE), cleared.items.statuses())
        assertNull(demo.transaction(withdrawal.id).first.budgetId)
    }

    @Test
    fun `adds and removes tags, creating a missing one`() = runTest {
        val (a, b) = first(TransactionListType.WITHDRAWAL, 2)
        demo.updateTransactions(listOf(a.id, b.id), BulkChange.AddTags(listOf("dovolená-test")))
        assertTrue("dovolená-test" in demo.transaction(a.id).first.tags)
        assertNotNull(demo.tags().firstOrNull { it.name == "dovolená-test" })

        val removed = demo.updateTransactions(listOf(a.id), BulkChange.RemoveTags(listOf("DOVOLENÁ-TEST")))
        assertEquals(listOf(BulkStatus.DONE), removed.items.statuses())
        assertFalse("dovolená-test" in demo.transaction(a.id).first.tags)
        assertTrue("dovolená-test" in demo.transaction(b.id).first.tags)
    }

    @Test
    fun `deletes many groups and reports the ones already gone`() = runTest {
        val (a, b) = first(TransactionListType.WITHDRAWAL, 2)
        val total = demo.transactions(1).total
        val result = demo.deleteTransactions(listOf(a.id, b.id, a.id, "999999"))
        assertEquals(
            listOf(
                BulkItemResult(a.id, BulkStatus.DONE),
                BulkItemResult(b.id, BulkStatus.DONE),
                BulkItemResult("999999", BulkStatus.SKIPPED, BulkSkipReason.ALREADY_DELETED),
            ),
            result.items,
        )
        assertEquals(total - a.splits.size - b.splits.size, demo.transactions(1).total)
    }

    @Test
    fun `tag transactions can be limited to a period`() = runTest {
        val management = DemoManagementRepository(demo)
        val work = demo.tags().single { it.name == DemoSeed.TAG_WORK }
        val all = management.tagTransactions(work.id, 1)
        val day = all.items.first().date.toLocalDate()
        val limited = management.tagTransactions(work.id, 1, day, day)
        assertTrue(limited.total in 1 until all.total, "${limited.total} of ${all.total}")
        assertTrue(limited.items.all { it.date.toLocalDate() == day })
    }
}
