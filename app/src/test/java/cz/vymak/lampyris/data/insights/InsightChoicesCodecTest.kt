package cz.vymak.lampyris.data.insights

import cz.vymak.lampyris.domain.InsightChoices
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class InsightChoicesCodecTest {

    private val choices = InsightChoices(setOf("withdrawal|7|CZK"), setOf("3", "5"), 12)

    @Test
    fun `the choices of every data source come back`() {
        val sources = mapOf("https://a" to choices, "demo" to InsightChoices(goalMonths = 3))
        assertEquals(sources, InsightChoicesCodec.decode(InsightChoicesCodec.encode(sources)))
    }

    @Test
    fun `no choice takes no space and a damaged document is empty`() {
        assertFalse("demo" in InsightChoicesCodec.encode(mapOf("demo" to InsightChoices())))
        assertEquals(emptyMap<String, InsightChoices>(), InsightChoicesCodec.decode("{\"sources\":[1]}"))
        assertEquals(emptyMap<String, InsightChoices>(), InsightChoicesCodec.decode(null))
    }
}
