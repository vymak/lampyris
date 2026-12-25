package cz.vymak.lampyris.data.insights

import cz.vymak.lampyris.domain.Findings
import cz.vymak.lampyris.domain.InsightChoices
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class InsightChoicesCodecTest {

    private val choices = InsightChoices(
        hiddenPayments = setOf("withdrawal|7|CZK"),
        excludedAccounts = setOf("3", "5"),
        goalMonths = 12,
        findings = Findings(
            day = LocalDate.of(2026, 12, 23),
            tried = LocalDate.of(2026, 12, 23),
            dearer = listOf(Findings.Dearer("dearer:1", "withdrawal|7|CZK", LocalDate.of(2026, 11, 5))),
            expected = listOf(
                Findings.Expected(
                    "missing:2", "subscription:4", "Gym", "9", "Fitness", "4", "1", listOf(LocalDate.of(2026, 12, 15)),
                    LocalDate.of(2026, 11, 15), 35,
                ),
            ),
            missing = setOf("missing:2"),
            missingDay = null,
            years = setOf(2026),
            used = listOf(Findings.Used("1", LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 28)), Findings.Used("2", LocalDate.of(2026, 12, 1), null)),
            booked = listOf(Findings.Booked("9", "Landlord", BigDecimal("12000.50"))),
        ),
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
        // A test version kept its findings in another shape: they are dropped, the choices are not.
        val test = """{"sources":{"demo":{"hidden":["x"],"goal":3,"found":{"day":"2026-12-23","dearer":["x"],"missing":[],"year":2026}}}}"""
        assertEquals(InsightChoices(hiddenPayments = setOf("x"), goalMonths = 3), InsightChoicesCodec.decode(test)["demo"])
        val damaged = """{"sources":{"demo":{"goal":3,"look":{"day":"soon"}}}}"""
        assertEquals(InsightChoices(goalMonths = 3), InsightChoicesCodec.decode(damaged)["demo"])
    }

    @Test
    fun `no choice takes no space and a damaged document is empty`() {
        assertFalse("demo" in InsightChoicesCodec.encode(mapOf("demo" to InsightChoices())))
        assertEquals(emptyMap<String, InsightChoices>(), InsightChoicesCodec.decode("{\"sources\":[1]}"))
        assertEquals(emptyMap<String, InsightChoices>(), InsightChoicesCodec.decode(null))
    }
}
