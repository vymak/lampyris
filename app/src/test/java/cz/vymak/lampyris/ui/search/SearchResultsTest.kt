package cz.vymak.lampyris.ui.search

import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.RecentSearchItem
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class SearchResultsTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    private val savings = SearchEntity(
        kind = SearchEntityKind.ACCOUNT,
        id = "3",
        title = "Spořicí účet",
        money = Money(BigDecimal("1000"), czk),
    )
    private val sport = SearchEntity(kind = SearchEntityKind.CATEGORY, id = "7", title = "Sport")

    private fun loaded(vararg records: SearchEntity) =
        SearchEntityKind.entries.associateWith { kind -> LoadState.Success(records.filter { it.kind == kind }) }

    private fun SearchResults.group(key: String) = groups.firstOrNull { it.key == key }
    private fun SearchGroup.keys() = options.map { it.target.key }

    @Test
    fun `an empty query shows recent items, actions and screens`() {
        val recent = listOf(
            RecentSearchItem("account:3", "Old name"),
            RecentSearchItem("action:new_transfer", "New transfer"),
            RecentSearchItem("category:99", "Deleted"),
            RecentSearchItem("page:chat", "AI chat"),
            RecentSearchItem("nonsense", "?"),
            RecentSearchItem("tx:42", "Nákup", "10. 12.", "withdrawal"),
        )
        val results = buildSearchResults(SearchInput(recent = recent, entities = loaded(savings)), SearchContext())
        assertEquals(listOf("recent", "actions", "pages"), results.groups.map { it.key })
        // The deleted category, the chat without the AI and the unknown key are left out.
        val shown = results.group("recent")!!
        assertEquals(listOf("account:3", "action:new_transfer", "tx:42"), shown.keys())
        assertEquals(listOf("Spořicí účet", "Nový převod", "Nákup"), shown.options.map { it.title })
    }

    @Test
    fun `recent records show as remembered until they are loaded`() {
        val input = SearchInput(
            recent = listOf(RecentSearchItem("account:3", "Old name")),
            entities = mapOf(SearchEntityKind.ACCOUNT to LoadState.Loading),
        )
        assertEquals("Old name", buildSearchResults(input, SearchContext()).group("recent")!!.options.single().title)
    }

    @Test
    fun `actions follow the connection, the AI and the switches`() {
        fun actions(context: SearchContext) = searchActions(context).map { (it.target as SearchTarget.Action).action }
        assertEquals(
            listOf(
                SearchAction.NEW_WITHDRAWAL,
                SearchAction.NEW_DEPOSIT,
                SearchAction.NEW_TRANSFER,
                SearchAction.TOGGLE_AMOUNTS,
                SearchAction.TOGGLE_THEME,
                SearchAction.CONNECT_SERVER,
            ),
            actions(SearchContext()),
        )
        val server = actions(SearchContext(aiReady = true, mode = ConnectionMode.SERVER))
        assertTrue(SearchAction.SCAN_RECEIPT in server && SearchAction.DICTATE in server && SearchAction.SIGN_OUT in server)
        assertFalse(SearchAction.CONNECT_SERVER in server)

        val hidden = searchActions(SearchContext(hideAmounts = true)).first { it.target.key == "action:toggle_amounts" }
        assertEquals("Zobrazit částky", hidden.title)
        assertEquals("Částky jsou skryté", hidden.subtitle)
    }

    @Test
    fun `the offline mode offers every screen of a server but never leaving it`() {
        for (aiReady in listOf(true, false)) {
            val offline = SearchContext(aiReady = aiReady, mode = ConnectionMode.LOCAL)
            val pages = searchPages(offline).map { it.target.key }
            assertEquals(searchPages(offline.copy(mode = ConnectionMode.SERVER)).map { it.target.key }, pages)
            for (page in listOf("budgets", "budget_plan", "piggy_banks", "subscriptions", "payment_monitor", "receipts", "recurrences", "rules")) {
                assertTrue("page:$page" in pages, page)
            }
            // Leaving would delete the only copy of the data.
            val actions = searchActions(offline).map { it.target.key }
            assertTrue(actions.none { it == "action:connect_server" || it == "action:sign_out" })
        }
    }

    @Test
    fun `Lampyris Plus is found by what people look for`() {
        fun pages(query: String) = buildSearchResults(SearchInput(query = query, entities = loaded()), SearchContext()).group("pages")?.keys().orEmpty()
        for (query in listOf("lampyris plus", "umela inteligence", "AI", "nákup", "premium", "odemknout")) {
            assertTrue("page:plus" in pages(query), query)
        }
        XmlTexts.withLanguage(UiLanguage.EN) {
            for (query in listOf("unlock", "purchase", "artificial")) assertTrue("page:plus" in pages(query), query)
        }
    }

    @Test
    fun `texts follow the language`() = XmlTexts.withLanguage(UiLanguage.EN) {
        val results = buildSearchResults(SearchInput(query = "new inc", entities = loaded()), SearchContext())
        assertEquals("New income", results.groups.first().options.first().title)
    }

    @Test
    fun `results are grouped with the best group first`() {
        val results = buildSearchResults(SearchInput(query = "sport", entities = loaded(savings, sport)), SearchContext())
        assertEquals("category", results.groups.first().key)
        assertEquals(listOf(0..4), results.groups.first().options.single().ranges)
        assertNull(results.group("account"))
    }

    @Test
    fun `a failed or loading kind does not hide the others`() {
        val entities = loaded(savings) +
            (SearchEntityKind.TAG to LoadState.Error(offline())) +
            (SearchEntityKind.RULE to LoadState.Loading)
        val results = buildSearchResults(SearchInput(query = "spor", entities = entities), SearchContext())
        assertEquals(listOf("account:3"), results.group("account")!!.keys())
        assertTrue(results.incomplete)
        assertTrue(results.loading)
    }

    @Test
    fun `transactions come last with a row for all of them`() = runTest {
        val page = DemoSource().searchTransactions("category:Potraviny", 1)
        assertTrue(page.total > 5)
        val input = SearchInput(
            query = "potraviny",
            entities = loaded(sport),
            transactions = TransactionSearch("potraviny", page),
        )
        val group = buildSearchResults(input, SearchContext()).groups.last()
        assertEquals("transactions", group.key)
        assertEquals(6, group.options.size)
        val all = group.options.last()
        assertEquals(SearchTarget.AllTransactions("potraviny"), all.target)
        assertEquals("Zobrazit všechny výsledky (${page.total})", all.title)
        assertNull(all.recentItem())

        // The next query is not searched yet: the old rows stay, without the old total.
        val next = buildSearchResults(input.copy(query = "potravinyx"), SearchContext())
        assertTrue(next.searchingTransactions)
        assertEquals(SearchTarget.AllTransactions("potravinyx"), next.groups.last().options.last().target)
        assertEquals("Zobrazit všechny výsledky", next.groups.last().options.last().title)
    }

    @Test
    fun `nothing is found only once everything has answered`() {
        val input = SearchInput(query = "qqq", entities = loaded(savings))
        assertFalse(buildSearchResults(input, SearchContext()).nothingFound)
        val failed = input.copy(transactions = TransactionSearch("qqq", error = offline()))
        assertFalse(buildSearchResults(failed, SearchContext()).nothingFound)
        val page = Page<TransactionGroup>(emptyList(), 1, 1, 0)
        val empty = input.copy(transactions = TransactionSearch("qqq", page))
        assertTrue(buildSearchResults(empty, SearchContext()).nothingFound)
    }

    @Test
    fun `recent items remember no amount and lead back to their target`() {
        val input = SearchInput(query = "spor", entities = loaded(savings))
        val item = buildSearchResults(input, SearchContext()).group("account")!!.options.single().recentItem()!!
        assertEquals(RecentSearchItem("account:3", "Spořicí účet"), item)

        val targets = SearchPage.entries.map { SearchTarget.Page(it) } +
            SearchAction.entries.map { SearchTarget.Action(it) } +
            SearchEntityKind.entries.map { SearchTarget.Record(it, "5") } +
            SearchTarget.Transaction("42")
        assertEquals(targets, targets.map { SearchTarget.fromKey(it.key) })
        assertNull(SearchTarget.fromKey("page:gone"))
        assertNull(SearchTarget.fromKey("tx"))
    }
}
