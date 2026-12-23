package cz.vymak.lampyris.ui.search

import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The way out of the demo leads to a server and to the mode without one; the quick search finds it by either. */
class DemoExitSearchTest {

    private fun found(query: String): List<String> =
        buildSearchResults(SearchInput(query = query), SearchContext(mode = ConnectionMode.DEMO))
            .groups.flatMap { it.options }.map { it.target.key }

    @Test
    fun `the way to own data is found by what it leads to`() {
        for ((language, words) in listOf(
            UiLanguage.EN to listOf("server", "connect", "own data", "firefly"),
            UiLanguage.CS to listOf("server", "připojit", "vlastní", "bez serveru"),
        )) {
            XmlTexts.withLanguage(language) {
                for (word in words) assertTrue("action:connect_server" in found(word), "$language: $word")
            }
        }
    }
}
