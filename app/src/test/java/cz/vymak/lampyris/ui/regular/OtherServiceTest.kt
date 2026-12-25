package cz.vymak.lampyris.ui.regular

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Another service of a company the user has a subscription for (web: linkedParts.test.ts). */
class OtherServiceTest {
    private val phone = listOf(695, 671, 708, 699, 691, 769, 684, 752, 679, 730, 701, 688)

    @Test
    fun `an unlinked subscription takes the service beside a linked one`() {
        val list = paid("2026-01-11", List(12) { 600 }, "T-Mobile", "net", "Internet") + paid("2026-01-02", phone, "T-Mobile", null, "Mobil")
        val subs = listOf(contract("net", "Internet", "2026-01-11", 600), contract("mob", "Mobil", "2026-01-02", 612, 828))
        assertEquals(2, regularOf(list, subs).payments.size, regularOf(list, subs).payments.joinToString("\n") { "${it.source} ${it.name} ${it.amount}" })
    }

    @Test
    fun `a service linked for the first time is no other one`() {
        for (price in listOf(List(12) { 540 }, phone)) {
            val list = paid("2026-01-03", List(8) { 950 }, "T-Mobile", null, "Mobil") + paid("2026-09-03", List(4) { 950 }, "T-Mobile", "mob", "Mobil") +
                paid("2026-01-05", price.take(11), "T-Mobile", null, "Internet") + paid("2026-12-05", price.takeLast(1), "T-Mobile", "net", "Internet")
            val subs = listOf(contract("net", "Internet", "2026-01-05", price.min(), price.max()), contract("mob", "Mobil", "2026-01-03", 950))
            val regular = regularOf(list, subs)
            assertEquals(2, regular.payments.size, regular.payments.joinToString("\n") { "${it.source} ${it.name} ${it.amount}" })
            assertEquals(emptyList<Any>(), monitorOf(regular, subs).missing)
        }
    }

    @Test
    fun `another service nobody has linked stays one`() {
        val list = paid("2026-01-03", List(12) { 540 }, "T-Mobile", "net", "Internet") + paid("2026-01-05", List(12) { 540 }, "T-Mobile", null, "Druhy")
        assertEquals(listOf(540, 540), regularOf(list, listOf(contract("net", "Internet", "2026-01-03", 540))).prices())
    }
}
