package cz.vymak.lampyris.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import cz.vymak.lampyris.domain.AccentColor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.max
import kotlin.math.min

class AccentColorsTest {

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    @Test
    fun `the default accent keeps the brand schemes`() {
        assertSame(LampyrisDarkColorScheme, accentColorScheme(AccentColor.LAMPYRIS, dark = true))
        assertSame(LampyrisLightColorScheme, accentColorScheme(AccentColor.LAMPYRIS, dark = false))
    }

    @Test
    fun `oklch converts to srgb`() {
        // Pure red is oklch(0.628 0.2577 29.23); white is lightness 1 without chroma.
        val red = oklch(0.62796, 0.25768, 29.2339)
        assertEquals(1f, red.red, 0.01f)
        assertEquals(0f, red.green, 0.01f)
        assertEquals(0f, red.blue, 0.01f)
        val white = oklch(1.0, 0.0, 0.0)
        assertEquals(1f, white.red, 0.001f)
        assertEquals(1f, white.blue, 0.001f)
    }

    @Test
    fun `every accent keeps readable text and buttons in both themes`() {
        for (accent in AccentColor.entries) {
            for (dark in listOf(true, false)) {
                val s = accentColorScheme(accent, dark)
                val name = "$accent dark=$dark"
                assertTrue(contrast(s.onSurface, s.surface) >= 7.0, "$name text")
                assertTrue(contrast(s.onSurfaceVariant, s.surfaceContainerHigh) >= 4.5, "$name secondary text")
                assertTrue(contrast(s.primary, s.background) >= 4.5, "$name primary on background")
                assertTrue(contrast(s.onPrimary, s.primary) >= 4.5, "$name on primary")
                assertTrue(contrast(s.onPrimaryContainer, s.primaryContainer) >= 4.5, "$name on primary container")
                assertTrue(contrast(s.onSecondaryContainer, s.secondaryContainer) >= 4.5, "$name on secondary container")
                assertTrue(contrast(s.outline, s.surface) >= 3.0, "$name outline")
                // The theme stays dark or light whatever the hue.
                assertEquals(dark, s.surface.luminance() < 0.5f, name)
            }
        }
    }
}
