package cz.vymak.lampyris.ui.regular

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class PairingTest {

    private fun fits(distances: List<List<Double?>>) =
        distances.flatMapIndexed { place, row -> row.mapIndexedNotNull { payment, distance -> distance?.let { Fit(place, payment, it) } } }

    @Test
    fun `nothing is used twice and the sum decides, not the best single pair`() {
        assertEquals(mapOf(0 to 0, 1 to 1), pair(fits(listOf(listOf(0.10, 0.32), listOf(0.08, 0.10)))))
        assertEquals(mapOf(1 to 0), pair(fits(listOf(listOf(0.3), listOf(0.1)))))
        assertEquals(emptyMap<Int, Int>(), pair(emptyList<Fit<Int, Int>>()))
    }

    @Test
    fun `no two pairs can do better by swapping`() {
        val random = Random(1)
        repeat(300) {
            val size = random.nextInt(1, 7)
            val distances = List(size) { List(size) { random.nextDouble().takeIf { random.nextInt(5) > 0 } } }
            val pairs = pair(fits(distances)).entries.toList()
            assertEquals(pairs.size, pairs.map { it.value }.toSet().size)
            for ((a, x) in pairs) for ((b, y) in pairs) {
                val swapped = (distances[a][y] ?: continue) + (distances[b][x] ?: continue)
                assertTrue(swapped >= distances[a][x]!! + distances[b][y]!! - 1e-6, "$distances")
            }
        }
    }
}
