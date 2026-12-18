package cz.vymak.lampyris.ui.search

import cz.vymak.lampyris.domain.RecentSearchItem
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.ui.transactions.TransactionsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val source = DemoSource()
    private val recent = FakeRecent()
    private val settings = FakeSettings()
    private var signOuts = 0

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun test(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    private fun viewModel(scope: CoroutineScope) = SearchViewModel(
        cache = SearchCache(source, source.management, scope),
        recent = recent,
        settingsRepository = settings,
        aiReady = flowOf(false),
        systemDark = { true },
        signOutSession = { signOuts++ },
        applicationScope = scope,
        computeDispatcher = dispatcher,
    )

    /** Runs the test clock until [condition] holds: the demo data answers on a real dispatcher, outside that clock. */
    private suspend fun TestScope.await(condition: () -> Boolean) {
        repeat(1_000) {
            advanceTimeBy(1)
            runCurrent()
            if (condition()) return
            withContext(Dispatchers.Default) { delay(5) }
        }
        error("The condition was not met in time")
    }

    private fun SearchViewModel.settled() = results.value.run { query.isNotEmpty() && !loading && !searchingTransactions }

    private fun SearchViewModel.keys() = results.value.groups.flatMap { group -> group.options.map { it.target.key } }

    @Test
    fun `typing searches transactions once, after a pause`() = test {
        val viewModel = viewModel(backgroundScope)
        await { viewModel.results.value.groups.isNotEmpty() }
        viewModel.onQueryChange("x")
        await { viewModel.settled() }
        for (text in listOf("p", "po", "pot", "potr")) {
            viewModel.onQueryChange(text)
            advanceTimeBy(100)
        }
        assertEquals(emptyList<String>(), source.searches)
        assertTrue(viewModel.results.value.searchingTransactions)
        assertTrue(viewModel.results.value.groups.any { it.key == "category" })

        advanceTimeBy(SearchViewModel.SEARCH_DEBOUNCE_MS)
        await { viewModel.settled() }
        assertEquals(listOf("potr"), source.searches)

        // A space more is the same query; one character is too little for transactions.
        viewModel.onQueryChange("potr ")
        viewModel.onQueryChange("p")
        advanceTimeBy(1_000)
        assertEquals(1, source.searches.size)
        assertFalse(viewModel.results.value.groups.any { it.key == "transactions" })
    }

    @Test
    fun `failures leave the other results and can be retried`() = test {
        source.failTags = true
        source.failSearch = true
        val viewModel = viewModel(backgroundScope)
        viewModel.onQueryChange("bezny")
        await { viewModel.settled() }
        assertTrue(viewModel.results.value.incomplete)
        assertTrue(viewModel.results.value.transactionsError != null)
        assertTrue(viewModel.results.value.groups.any { it.key == "account" })

        source.failTags = false
        source.failSearch = false
        viewModel.retry()
        await { viewModel.results.value.run { !incomplete && transactionsError == null && !loading && !searchingTransactions } }
        assertEquals(2, source.searches.size)
    }

    @Test
    fun `a write loads everything again`() = test {
        val viewModel = viewModel(backgroundScope)
        viewModel.onQueryChange("category:Potraviny")
        await { viewModel.settled() }
        source.changes.emit(Unit)
        // Asset, liability, expense and revenue accounts (accounts and counterparties), loaded twice.
        await { source.searches.size == 2 && source.accountCalls == 8 }
        assertEquals(listOf("category:Potraviny", "category:Potraviny"), source.searches)
    }

    @Test
    fun `opened items are remembered and shown next time`() = test {
        val viewModel = viewModel(backgroundScope)
        viewModel.onQueryChange("bezny")
        await { viewModel.settled() }
        val option = viewModel.results.value.groups.first { it.key == "account" }.options.first()
        viewModel.remember(option)
        runCurrent()
        assertEquals(listOf(RecentSearchItem(option.target.key, option.title, option.subtitle)), recent.list)

        viewModel.onQueryChange("")
        viewModel.onShown()
        runCurrent()
        assertEquals(option.target.key, viewModel.keys().first())
    }

    @Test
    fun `the switches change the settings and signing out runs once`() = test {
        val viewModel = viewModel(backgroundScope)
        viewModel.toggleHideAmounts()
        viewModel.toggleTheme()
        runCurrent()
        assertTrue(settings.settings.value.hideAmounts)
        assertEquals(ThemeMode.LIGHT, settings.settings.value.themeMode)

        viewModel.signOut()
        viewModel.signOut()
        runCurrent()
        assertEquals(1, signOuts)
    }

    @Test
    fun `the transaction list opens with the query`() = test {
        val viewModel = TransactionsViewModel(source, initialQuery = " category:Potraviny")
        await { !viewModel.state.value.loading }
        assertEquals(listOf("category:Potraviny"), source.searches)
        assertEquals("category:Potraviny", viewModel.state.value.shownQuery)
        assertTrue(viewModel.state.value.days.isNotEmpty())

        viewModel.onClearQuery()
        await { !viewModel.state.value.loading && !viewModel.state.value.isSearch }
    }
}
