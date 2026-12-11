package cz.vymak.lampyris.ui.charts

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OtherSliceLabelTest {

    @Test
    fun clashesWhenARealSliceHasTheSameName() {
        assertTrue(otherLabelClashes("Ostatní", listOf("Potraviny", "Ostatní", "Doprava")))
    }

    @Test
    fun clashIgnoresCaseAndSurroundingSpaces() {
        assertTrue(otherLabelClashes("Ostatní", listOf(" ostatní ")))
        assertTrue(otherLabelClashes("Ostatní", listOf("OSTATNÍ")))
    }

    @Test
    fun noClashForDifferentOrSimilarNames() {
        assertFalse(otherLabelClashes("Ostatní", listOf("Potraviny", "Ostatní výdaje", "Doprava")))
        assertFalse(otherLabelClashes("Ostatní", emptyList()))
    }
}
