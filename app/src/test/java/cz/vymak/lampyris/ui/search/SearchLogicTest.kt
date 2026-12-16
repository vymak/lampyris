package cz.vymak.lampyris.ui.search

import cz.vymak.lampyris.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The matching and ranking, ported with the web app's paletteLogic.test.ts. */
class SearchLogicTest {

    private data class Item(
        override val title: String,
        override val boost: Int = 0,
        override val keywords: List<String> = emptyList(),
    ) : Rankable

    private fun match(query: String, title: String, vararg keywords: String): SearchMatch =
        matchItem(query, title, keywords.toList()) ?: error("\"$query\" does not match \"$title\"")

    @Test
    fun `folding drops diacritics and case`() {
        assertEquals("ucty a zlutoucky kun", fold("Účty a ŽLUŤOUČKÝ kůň"))
        assertEquals(listOf("zabava", "prace"), queryTokens("  Zábava  pRÁCE "))
    }

    @Test
    fun `folded characters map back to the original`() {
        val text = foldWithMap("Čaj ø")
        assertEquals("caj ø", text.folded)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), text.map)
    }

    @Test
    fun `highlights fit titles whose folded text has another length`() {
        // A decomposed "á" (two characters) and an emoji (a surrogate pair) before the match.
        val title = "Zábava 🎉 kino"
        assertEquals(
            listOf(HighlightPart("Zábava 🎉 ", false), HighlightPart("kino", true)),
            highlightParts(title, match("kino", title).ranges),
        )
        assertEquals(HighlightPart("Zábava", true), highlightParts(title, match("zabava", title).ranges).first())
    }

    @Test
    fun `matching ignores diacritics and case and highlights the original text`() {
        val exact = match("zabava", "Zábava")
        assertEquals(100.0, exact.score)
        assertEquals(listOf(HighlightPart("Zábava", true)), highlightParts("Zábava", exact.ranges))
        assertEquals(
            listOf(HighlightPart("Běžný ", false), HighlightPart("účet", true)),
            highlightParts("Běžný účet", match("ucet", "Běžný účet").ranges),
        )
    }

    @Test
    fun `exact beats prefix beats word start beats inside`() {
        assertTrue(match("potraviny", "Potraviny").score > match("potr", "Potraviny").score)
        assertTrue(match("potr", "Potraviny").score > match("ucet", "Spořicí účet").score)
        assertTrue(match("ucet", "Spořicí účet").score > match("cet", "Spořicí účet").score)
        assertNull(matchItem("xyz", "Potraviny"))
    }

    @Test
    fun `every word must be in the title or the keywords`() {
        val iban = "CZ11 0800 0000 0012 3456 4567"
        assertNotNull(matchItem("bezny 4567", "Běžný účet", listOf(iban)))
        assertNull(matchItem("bezny 9999", "Běžný účet", listOf(iban)))
        // A keyword match ranks below a title match and is not highlighted.
        val keyword = match("4567", "Běžný účet", "CZ11 4567")
        assertEquals(emptyList<IntRange>(), keyword.ranges)
        assertTrue(keyword.score < match("bezny", "Běžný účet").score)
    }

    @Test
    fun `words in the typed order are better`() {
        assertTrue(match("novy vydaj", "Nový výdaj").score > match("vydaj novy", "Nový výdaj").score)
    }

    @Test
    fun `an empty query matches everything`() {
        assertEquals(SearchMatch(0.0, emptyList()), matchItem("  ", "Cokoliv"))
    }

    @Test
    fun `overlapping highlights are merged`() {
        assertEquals(listOf(9 until 14), match("kart karta", "Kreditní karta").ranges)
    }

    private val items = listOf(
        Item("Spořicí účet"),
        Item("Účty"),
        Item("Běžný účet"),
        Item("Zábava"),
        Item("Starý účet", boost = -30),
    )

    @Test
    fun `items are ranked best first and others dropped`() {
        assertEquals(
            listOf("Účty", "Běžný účet", "Spořicí účet", "Starý účet"),
            rankItems("uc", items).map { it.item.title },
        )
        assertEquals(2, rankItems("uc", items, limit = 2).size)
    }

    @Test
    fun `an empty query keeps the given order`() {
        assertEquals(items, rankItems("", items).map { it.item })
    }

    @Test
    fun `groups are ordered by their best result without the empty ones`() {
        val option = SearchOption(SearchTarget.Page(SearchPage.ABOUT), "x", SearchPage.ABOUT.icon)
        fun group(key: String, best: Double, options: List<SearchOption> = listOf(option)) =
            RankedGroup(SearchGroup(key, R.string.common_all, options), best)
        val ordered = orderGroups(
            listOf(
                group("actions", 40.0),
                group("accounts", 100.0),
                group("tags", 100.0, emptyList()),
                group("categories", 100.0),
            ),
        )
        assertEquals(listOf("accounts", "categories", "actions"), ordered.map { it.key })
    }

    @Test
    fun `transactions are searched from two characters`() {
        assertFalse(searchesTransactions(" a "))
        assertTrue(searchesTransactions("ab"))
    }
}
