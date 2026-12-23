package cz.vymak.lampyris.data.insights

import cz.vymak.lampyris.domain.DayFindings
import cz.vymak.lampyris.domain.InsightChoices
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.time.LocalDate

class InsightChoicesCodecTest {

    private val choices = InsightChoices(
        hiddenPayments = setOf("withdrawal|7|CZK"),
        excludedAccounts = setOf("3", "5"),
        goalMonths = 12,
        findings = DayFindings(LocalDate.of(2026, 12, 23), dearer = setOf("a"), missing = setOf("b"), reviewYear = 2026),
        closedFindings = setOf("review:2025"),
    )

    @Test
    fun `the choices of every data source come back`() {
        val sources = mapOf("https://a" to choices, "demo" to InsightChoices(goalMonths = 3))
        assertEquals(sources, InsightChoicesCodec.decode(InsightChoicesCodec.encode(sources)))
    }

    @Test
    fun `choices of an older version are read and a damaged date only repeats the check`() {
        val old = """{"sources":{"demo":{"hidden":["x"],"goal":3}}}"""
        assertEquals(InsightChoices(hiddenPayments = setOf("x"), goalMonths = 3), InsightChoicesCodec.decode(old)["demo"])
        val damaged = """{"sources":{"demo":{"goal":3,"found":{"day":"soon","dearer":["x"]}}}}"""
        assertEquals(InsightChoices(goalMonths = 3), InsightChoicesCodec.decode(damaged)["demo"])
    }

    @Test
    fun `no choice takes no space and a damaged document is empty`() {
        assertFalse("demo" in InsightChoicesCodec.encode(mapOf("demo" to InsightChoices())))
        assertEquals(emptyMap<String, InsightChoices>(), InsightChoicesCodec.decode("{\"sources\":[1]}"))
        assertEquals(emptyMap<String, InsightChoices>(), InsightChoicesCodec.decode(null))
    }
}
