package cz.vymak.lampyris.ui.history

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionHistoryTest {

    /** [pages] of one payment a day, newest first. */
    private class Source(var pages: Int) : FireflyRepository by unsupported<FireflyRepository>() {
        override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val asked = mutableListOf<Int>()
        var range: Pair<LocalDate?, LocalDate?>? = null
        var running = 0
        var most = 0
        var fail = false
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> {
            asked += page
            range = start to end
            gate?.await()
            most = maxOf(most, ++running)
            // The later a page, the sooner it comes.
            delay(1000L - page)
            running--
            if (fail) throw FireflyException.Server(500, "")
            val date = TODAY.minusDays(page - 1L).toString()
            return Page(listOf(entry(date, "10", groupId = "g$page").toGroup()), page, pages, pages)
        }
    }

    @Test
    fun `every page is loaded, a few at a time, oldest payment first`() = runTest {
        val source = Source(pages = 11)
        val history = loadHistory(source, day("2025-11-17"), day("2027-03-22"), TODAY)
        assertEquals((1..11).toSet(), source.asked.toSet())
        assertEquals(1, source.asked.first())
        assertEquals(4, source.most)
        assertEquals((10 downTo 0).map { TODAY.minusDays(it.toLong()) }, history.entries.map { it.date })
        assertTrue(history.complete)
        assertEquals(day("2025-11-17"), history.from)
    }

    @Test
    fun `a longer history starts after the day that may be cut`() = runTest {
        val source = Source(pages = 75)
        val history = loadHistory(source, day("2025-11-17"), day("2027-03-22"), TODAY)
        assertEquals(MAX_HISTORY_PAGES, source.asked.size)
        assertFalse(history.complete)
        assertEquals(TODAY.minusDays(58), history.from)
        assertEquals(history.from, history.entries.first().date)
    }

    @Test
    fun `a split group on two pages is one transaction with both splits`() {
        val first = entry("2026-12-01", "10", groupId = "g")
        val second = entry("2026-12-01", "20", groupId = "g")
        val group = first.toGroup().let { it.copy(splits = it.splits + second.toGroup().splits) }
        assertEquals(listOf("10", "20"), entriesOf(listOf(group)).map { it.amount.toPlainString() })
    }

    @Test
    fun `the kept history is shared until something changes or it is old`() = runTest {
        val source = Source(pages = 1)
        var now = 0L
        val scope = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val store = TransactionHistoryStore(source, scope, today = { TODAY }, nowMillis = { now })
        var changes = 0
        scope.launch { store.changes.collect { changes++ } }

        val both = listOf(async { store.get() }, async { store.get() }).awaitAll()
        assertSame(both[0], both[1])
        assertEquals(1, source.asked.size)
        assertEquals(TODAY.minusDays(400) to TODAY.plusDays(90), source.range)

        now = 9 * 60_000L
        assertSame(both[0], store.get())
        now = 10 * 60_000L
        val later = store.get()
        assertNotSame(both[0], later)
        source.changes.emit(Unit)
        runCurrent()
        assertEquals(1, changes)
        assertNotSame(later, store.get())
        assertEquals(3, source.asked.size)
        store.get(fresh = true)
        assertEquals(4, source.asked.size)
    }

    @Test
    fun `a failed load is not kept`() = runTest {
        val source = Source(pages = 3).apply { fail = true }
        val scope = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val store = TransactionHistoryStore(source, scope, today = { TODAY })
        assertTrue(runCatching { store.get() }.exceptionOrNull() is FireflyException.Server)
        source.fail = false
        assertEquals(3, store.get().entries.size)
    }

    @Test
    fun `what a payment does to accounts`() {
        val exchange = transfer("2026-12-01", "2500", "a", "e").copy(foreignAmount = big("100"), foreignCurrency = EUR)
        assertAmount("-2500", exchange.effect(setOf("a"), CZK))
        assertAmount("100", exchange.effect(setOf("e"), EUR))
        assertAmount("0", transfer("2026-12-01", "2500", "a", "b").effect(setOf("a", "b"), CZK))
        assertAmount("0", entry("2026-12-01", "5", account = "x").effect(setOf("a"), CZK))
    }
}
