package cz.vymak.lampyris.domain

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import java.io.IOException
import java.math.BigDecimal
import java.time.OffsetDateTime

/** A split for tests of lists and bulk edits. */
internal fun testSplit(
    journalId: String,
    type: TransactionType = TransactionType.WITHDRAWAL,
    date: String = "2026-12-10T10:00:00+01:00",
    amount: String = "100",
    description: String = "split $journalId",
    sourceId: String? = "1",
    sourceName: String? = "Checking",
    destinationId: String? = "9",
    destinationName: String? = "Shop",
    categoryName: String? = null,
    budgetId: String? = null,
    tags: List<String> = emptyList(),
) = TransactionSplit(
    journalId = journalId, type = type, date = OffsetDateTime.parse(date), amount = BigDecimal(amount),
    currency = Currency(id = "1", code = "CZK", symbol = "Kč"), foreignAmount = null, foreignCurrency = null,
    description = description, sourceId = sourceId, sourceName = sourceName, sourceType = null,
    destinationId = destinationId, destinationName = destinationName, destinationType = null, categoryId = null,
    categoryName = categoryName, budgetId = budgetId, budgetName = null, subscriptionId = null, subscriptionName = null,
    tags = tags, notes = null, reconciled = false, hasAttachments = false, order = 0,
)

internal fun testGroup(id: String, vararg splits: TransactionSplit, title: String? = null) =
    TransactionGroup(id, title, splits.toList())

@OptIn(ExperimentalCoroutinesApi::class)
class BulkEditTest {

    private fun change(vararg patches: SplitPatch) = BulkPlan.Change(patches.toList())

    // ---- planBulkChange ----

    @Test
    fun `a lost connection can end the run`() = runTest {
        val tried = mutableListOf<String>()
        val result = runBulk(listOf("1", "2", "3", "4"), BulkOptions(concurrency = 1, stopWhenDisconnected = true)) { id ->
            tried += id
            if (id == "2") throw FireflyException.Network(IOException("gone"))
            BulkItemResult(id, BulkStatus.DONE)
        }
        assertEquals(listOf("1", "2"), tried)
        assertEquals(
            listOf(BulkStatus.DONE, BulkStatus.FAILED, BulkStatus.CANCELLED, BulkStatus.CANCELLED),
            result.items.map { it.status },
        )
    }

    @Test
    fun `marks only the chosen splits as reconciled`() {
        val group = testGroup("1", testSplit("11"), testSplit("12").copy(reconciled = true), testSplit("13"))
        assertEquals(
            change(SplitPatch("11", reconciled = true)),
            planBulkChange(group, BulkChange.SetReconciled(setOf("11", "12"), reconciled = true)),
        )
        assertEquals(
            change(SplitPatch("12", reconciled = false)),
            planBulkChange(group, BulkChange.SetReconciled(setOf("11", "12"), reconciled = false)),
        )
        assertEquals(BulkPlan.Unchanged, planBulkChange(group, BulkChange.SetReconciled(setOf("99"), reconciled = true)))
    }

    @Test
    fun `sets and removes a category only where it differs`() {
        val group = testGroup("1", testSplit("11", categoryName = "Food"), testSplit("12"))
        assertEquals(change(SplitPatch("12", categoryName = "Food")), planBulkChange(group, BulkChange.SetCategory("Food")))
        assertEquals(change(SplitPatch("11", categoryName = "")), planBulkChange(group, BulkChange.SetCategory(null)))
        val deposit = testGroup("2", testSplit("21", TransactionType.DEPOSIT))
        assertEquals(BulkPlan.Unchanged, planBulkChange(deposit, BulkChange.SetCategory("  ")))
    }

    @Test
    fun `sets budgets on withdrawal splits only and skips groups without one`() {
        val transfer = testGroup("1", testSplit("11", TransactionType.TRANSFER))
        assertEquals(BulkPlan.Skipped(BulkSkipReason.NO_WITHDRAWAL), planBulkChange(transfer, BulkChange.SetBudget("5")))
        val group = testGroup("2", testSplit("21", budgetId = "5"), testSplit("22"))
        assertEquals(change(SplitPatch("22", budgetId = "5")), planBulkChange(group, BulkChange.SetBudget("5")))
        assertEquals(change(SplitPatch("21", budgetId = "")), planBulkChange(group, BulkChange.SetBudget(null)))
    }

    @Test
    fun `adds and removes tags ignoring case and keeps the others`() {
        val group = testGroup("1", testSplit("11", tags = listOf("Holiday", "cash")), testSplit("12"))
        assertEquals(
            change(
                SplitPatch("11", tags = listOf("Holiday", "cash", "trip")),
                SplitPatch("12", tags = listOf("holiday", "trip")),
            ),
            planBulkChange(group, BulkChange.AddTags(listOf("holiday", " trip ", "trip"))),
        )
        assertEquals(
            change(SplitPatch("11", tags = listOf("cash"))),
            planBulkChange(group, BulkChange.RemoveTags(listOf("HOLIDAY"))),
        )
        assertEquals(BulkPlan.Unchanged, planBulkChange(group, BulkChange.RemoveTags(listOf("none"))))
    }

    // ---- runBulk ----

    @Test
    fun `limits concurrency, keeps the order, processes an id once and reports every failure`() = runTest {
        var running = 0
        var peak = 0
        val progress = mutableListOf<Int>()
        val options = BulkOptions(concurrency = 2, onProgress = { finished, total ->
            assertEquals(4, total)
            progress += finished
        })
        val result = runBulk(listOf("a", "b", "c", "b", "d", ""), options) { id ->
            running++
            peak = maxOf(peak, running)
            delay(if (id == "a") 15 else 1)
            running--
            if (id == "c") throw FireflyException.Validation("bad", mapOf("x" to listOf("bad")))
            if (id == "d") throw IllegalStateException("boom")
            BulkItemResult(id, BulkStatus.DONE)
        }
        assertEquals(2, peak)
        assertEquals(
            listOf("a" to BulkStatus.DONE, "b" to BulkStatus.DONE, "c" to BulkStatus.FAILED, "d" to BulkStatus.FAILED),
            result.items.map { it.id to it.status },
        )
        assertInstanceOf(FireflyException.Validation::class.java, result.items[2].error)
        assertInstanceOf(FireflyException.Server::class.java, result.items[3].error)
        assertEquals("boom", result.items[3].error?.message)
        assertEquals(listOf(1, 2, 3, 4), progress)
        assertEquals(2, result.count(BulkStatus.DONE))
        assertEquals(2, result.count(BulkStatus.FAILED))
    }

    @Test
    fun `leaves alone what has not started when it is stopped`() = runTest {
        var stopped = false
        val result = runBulk(listOf("1", "2", "3"), BulkOptions(concurrency = 1, isStopped = { stopped })) { id ->
            stopped = true
            BulkItemResult(id, BulkStatus.DONE)
        }
        assertEquals(listOf(BulkStatus.DONE, BulkStatus.CANCELLED, BulkStatus.CANCELLED), result.items.map { it.status })
    }

    /** It would refuse them all, and after it the ids mean other transactions. */
    @Test
    fun `a backup being restored ends the run`() = runTest {
        val tried = mutableListOf<String>()
        val result = runBulk(listOf("1", "2", "3"), BulkOptions(concurrency = 1)) { id ->
            tried += id
            if (id == "2") throw FireflyException.LocalData(FireflyException.LocalData.Reason.RESTORING)
            BulkItemResult(id, BulkStatus.DONE)
        }
        assertEquals(listOf("1", "2"), tried)
        assertEquals(listOf(BulkStatus.DONE, BulkStatus.FAILED, BulkStatus.CANCELLED), result.items.map { it.status })
    }

    @Test
    fun `reports once that data may have changed`() = runTest {
        suspend fun notifications(vararg results: BulkItemResult): Int {
            var count = 0
            runBulk(results.map { it.id }, onMayHaveChanged = { count++ }) { id -> results.first { it.id == id } }
            return count
        }
        assertEquals(0, notifications(BulkItemResult("1", BulkStatus.UNCHANGED)))
        val rejected = FireflyException.Validation("x", emptyMap())
        assertEquals(0, notifications(BulkItemResult("1", BulkStatus.FAILED, error = rejected)))
        val reset = FireflyException.Network(IOException("reset"))
        assertEquals(1, notifications(BulkItemResult("1", BulkStatus.FAILED, error = reset)))
        assertEquals(1, notifications(BulkItemResult("1", BulkStatus.DONE), BulkItemResult("2", BulkStatus.DONE)))
    }

    @Test
    fun `a cancelled run still reports that data may have changed`() = runTest {
        var notified = 0
        val job = launch {
            runBulk(listOf("1", "2"), BulkOptions(concurrency = 1), onMayHaveChanged = { notified++ }) { id ->
                if (id == "2") CompletableDeferred<Unit>().await()
                BulkItemResult(id, BulkStatus.DONE)
            }
        }
        runCurrent()
        assertEquals(0, notified)
        job.cancel()
        job.join()
        assertEquals(1, notified)
    }
}
