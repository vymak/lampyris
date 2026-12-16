package cz.vymak.lampyris.data.search

import cz.vymak.lampyris.domain.RecentSearchItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RecentSearchCodecTest {

    private fun item(key: String) = RecentSearchItem(key = key, title = "Title $key")

    @Test
    fun `an item moves to the front without duplicates and the list keeps its limit`() {
        val list = listOf(item("a"), item("b"), item("c"))
        assertEquals(listOf("b", "a", "c"), pushRecent(list, item("b")).map { it.key })
        assertEquals(listOf("d", "a", "b"), pushRecent(list, item("d"), max = 3).map { it.key })
        val long = (1..10).fold(emptyList<RecentSearchItem>()) { acc, i -> pushRecent(acc, item("$i")) }
        assertEquals(RecentSearchItem.MAX_PER_SOURCE, long.size)
        assertEquals("10", long.first().key)
    }

    @Test
    fun `sources keep their own lists`() {
        val sources = mapOf(
            "https://firefly.example.com" to listOf(
                RecentSearchItem("tx:42", "Nákup", "10. 12. · → Obchod", "withdrawal"),
                RecentSearchItem("account:3", "Běžný účet"),
            ),
            "demo" to listOf(item("page:budgets")),
            "empty" to emptyList(),
        )
        assertEquals(sources - "empty", RecentSearchCodec.decode(RecentSearchCodec.encode(sources)))
    }

    @Test
    fun `damaged data is dropped`() {
        assertEquals(emptyMap<String, Any>(), RecentSearchCodec.decode(null))
        assertEquals(emptyMap<String, Any>(), RecentSearchCodec.decode("{broken"))
        val decoded = RecentSearchCodec.decode(
            """{"sources":{"demo":[{"key":"tag:1"},{"key":"tag:2","title":"Dovolená","extra":true}]}}""",
        )
        assertEquals(listOf("tag:2"), decoded.getValue("demo").map { it.key })
    }
}
