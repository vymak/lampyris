package cz.vymak.lampyris.ui.search

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.TemplateRepository
import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import cz.vymak.lampyris.domain.model.CategoryDraft
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** The cache over the demo data, ported with the web app's paletteData.test.ts. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchCacheTest {

    private fun TestScope.cache(source: DemoSource) =
        SearchCache(source, source.management, backgroundScope, today = { LocalDate.of(2026, 12, 10) })

    private suspend fun failure(block: suspend () -> Unit): Throwable? = runCatching { block() }.exceptionOrNull()

    @Test
    fun `every kind of record is loaded with its balance`() = runTest {
        val cache = cache(DemoSource())
        // Templates live on the device (none here, see below); every other kind comes from the demo data.
        val all = SearchEntityKind.entries.filter { it != SearchEntityKind.TEMPLATE }.flatMap { kind ->
            cache.entities(kind).also { records ->
                assertTrue(records.isNotEmpty(), kind.name)
                assertTrue(records.all { it.kind == kind })
            }
        }
        val account = all.first { it.kind == SearchEntityKind.ACCOUNT && it.title == "Běžný účet" }
        assertEquals("CZK", account.money?.currency?.code)
        val category = all.first { it.kind == SearchEntityKind.CATEGORY && it.title == "Potraviny" }
        assertEquals(category, rankItems("potraviny", all).first().item)
        assertEquals(account, rankItems("bezny", all).first().item)
        // Shops and payers come without a balance; recurrences say when they come next.
        assertTrue(all.filter { it.kind == SearchEntityKind.COUNTERPARTY }.all { it.money == null })
        assertTrue(all.filter { it.kind == SearchEntityKind.RECURRENCE }.any { it.subtitle?.contains("další") == true })
    }

    @Test
    fun `templates are read again on every search`() = runTest {
        val source = DemoSource()
        val stored = MutableStateFlow(listOf(template("t1", "Oběd v práci")))
        val repository = object : TemplateRepository {
            override val templates: Flow<List<TransactionTemplate>> = stored
            override suspend fun template(id: String) = stored.value.firstOrNull { it.id == id }
            override suspend fun add(template: TransactionTemplate) = TemplateRepository.AddResult.ADDED
            override suspend fun rename(id: String, name: String) = Unit
            override suspend fun delete(id: String) = Unit
            override suspend fun removeSource(sourceKey: String): List<String> = emptyList()
        }
        val cache = SearchCache(source, source.management, backgroundScope, templates = repository)
        val first = cache.entities(SearchEntityKind.TEMPLATE).single()
        assertEquals("Oběd v práci", first.title)
        assertEquals(first, rankItems("jidelna", listOf(first)).first().item)
        stored.value = stored.value + template("t2", "Nájem")
        assertEquals(listOf("Oběd v práci", "Nájem"), cache.entities(SearchEntityKind.TEMPLATE).map { it.title })
    }

    private fun template(id: String, name: String) = TransactionTemplate(
        id = id, name = name, type = TransactionType.WITHDRAWAL, amount = null, currencyCode = null,
        description = name, assetAccountId = null, assetAccountName = null, otherAccountId = null,
        otherAccountName = "Jídelna", categoryName = "Jídlo", budgetId = null, budgetName = null, tags = emptyList(),
        notes = null,
    )

    @Test
    fun `records and searches are kept until a write`() = runTest {
        val source = DemoSource()
        val cache = cache(source)
        val first = cache.entities(SearchEntityKind.ACCOUNT)
        assertSame(first, cache.entities(SearchEntityKind.ACCOUNT))
        assertEquals(2, source.accountCalls) // assets and liabilities, once

        assertTrue(cache.searchTransactions("category:Potraviny").items.isNotEmpty())
        cache.searchTransactions(" category:Potraviny ")
        assertEquals(listOf("category:Potraviny"), source.searches)

        source.management.createCategory(CategoryDraft(name = "Hledání test", notes = null))
        source.changes.emit(Unit)
        runCurrent()
        assertNotSame(first, cache.entities(SearchEntityKind.ACCOUNT))
        assertTrue(cache.entities(SearchEntityKind.CATEGORY).any { it.title == "Hledání test" })
        cache.searchTransactions("category:Potraviny")
        assertEquals(2, source.searches.size)
    }

    @Test
    fun `a kind that fails leaves the others and is loaded again`() = runTest {
        val source = DemoSource().apply { failTags = true }
        val cache = cache(source)
        assertTrue(failure { cache.entities(SearchEntityKind.TAG) } is FireflyException.Network)
        assertTrue(cache.entities(SearchEntityKind.ACCOUNT).isNotEmpty())
        source.failTags = false
        assertTrue(cache.entities(SearchEntityKind.TAG).isNotEmpty())
    }

    @Test
    fun `a failed transaction search is not kept`() = runTest {
        val source = DemoSource().apply { failSearch = true }
        val cache = cache(source)
        assertTrue(failure { cache.searchTransactions("kava") } is FireflyException.Network)
        source.failSearch = false
        cache.searchTransactions("kava")
        assertEquals(2, source.searches.size)
    }
}
