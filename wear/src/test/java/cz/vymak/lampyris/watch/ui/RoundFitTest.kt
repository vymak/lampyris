package cz.vymak.lampyris.watch.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.ceil
import kotlin.math.hypot

/** Text on a round screen: Google Play rejected 0.20.0 because the edge cut into it with a larger font (WO-V1). */
class RoundFitTest {

    /** Text of [length] px on one line, wrapped into lines of [height]; its longest word takes [word]. */
    private class Text(val length: Int, val height: Int, val word: Int = 20) {
        fun measure(maxWidth: Int): LineSize? {
            if (word > maxWidth) return null
            val lines = ceil(length / maxWidth.toDouble()).toInt()
            return LineSize(minOf(length, maxWidth), lines * height)
        }
    }

    private fun fit(diameter: Int, vararg texts: Text) = fitInCircle(texts.size, diameter) { i, width -> texts[i].measure(width) }

    /** Every corner of every line lies inside the circle. */
    private fun assertInside(diameter: Int, widths: List<Int>, texts: List<Text>) {
        val sizes = texts.mapIndexed { i, text -> text.measure(widths[i])!! }
        var top = (diameter - sizes.sumOf { it.height }) / 2.0
        for (size in sizes) {
            for (y in listOf(top, top + size.height)) {
                assertTrue(hypot(size.width / 2.0, y - diameter / 2.0) <= diameter / 2.0 + 1) { "$size at $y" }
            }
            top += size.height
        }
    }

    @Test
    fun `short lines fit`() {
        val texts = listOf(Text(60, 20), Text(80, 40), Text(120, 20), Text(50, 20))
        val widths = fit(200, *texts.toTypedArray())
        assertNotNull(widths)
        assertInside(200, widths!!, texts)
    }

    @Test
    fun `a long first line wraps into the narrower top of the circle`() {
        val texts = listOf(Text(170, 20), Text(80, 60), Text(120, 40))
        val widths = fit(200, *texts.toTypedArray())
        assertNotNull(widths)
        assertInside(200, widths!!, texts)
        assertTrue(widths.first() < 170)
    }

    @Test
    fun `lines too tall for the circle do not fit`() {
        assertNull(fit(200, Text(60, 60), Text(60, 60), Text(60, 60), Text(60, 60)))
    }

    @Test
    fun `an amount that would have to break does not fit`() {
        assertNull(fit(200, Text(100, 70), Text(100, 50), Text(150, 20, word = 150)))
    }

    @Test
    fun `text is whole inside and gone before the edge cuts into it`() {
        assertEquals(1f, edgeAlpha(200f, left = 50f, top = 90f, right = 150f, bottom = 110f))
        assertEquals(0f, edgeAlpha(200f, left = 50f, top = 0f, right = 150f, bottom = 20f))
        // "4,000.00 Kč" in the picture from Google Play, in pixels of its round screen 258 wide.
        assertEquals(0f, edgeAlpha(258f, left = 32f, top = 207f, right = 139f, bottom = 227f))
        // The same line centred, as it is now.
        assertEquals(1f, edgeAlpha(258f, left = 75.5f, top = 207f, right = 182.5f, bottom = 227f))
    }

    @Test
    fun `beside the middle only the real corners count`() {
        // Date and amount next to each other: the outer end of each reaches out.
        val date = edgeAlpha(200f, left = 30f, top = 150f, right = 70f, bottom = 170f)
        val same = edgeAlpha(200f, left = 80f, top = 150f, right = 120f, bottom = 170f)
        assertTrue(date < 1f)
        assertEquals(1f, same)
    }

    @Test
    fun `the first and the last line of a list are wholly visible`() {
        val side = (1 - FIRST_LINE_WIDTH) / 2
        assertEquals(1f, edgeAlpha(1f, side, FIRST_LINE_TOP, 1 - side, FIRST_LINE_TOP + 0.1f))
        // A row on the smallest screen (192 dp): the list's margin of 5.2 % and 16 dp on both sides.
        val row = 0.052f + 16f / 192
        val bottom = 1 - LAST_LINE_BOTTOM
        assertEquals(1f, edgeAlpha(1f, row, bottom - 0.1f, 1 - row, bottom), 0.02f)
    }

    @Test
    fun `text does not run under the time`() {
        assertEquals(1f, underTimeAlpha(top = 24f, timeBottom = 24f))
        assertEquals(0f, underTimeAlpha(top = 19f, timeBottom = 24f))
        // The first line starts under the time on the smallest screen with the largest font.
        assertEquals(1f, underTimeAlpha(top = 192 * FIRST_LINE_TOP, timeBottom = 4 + 15 * 1.3f))
    }
}
