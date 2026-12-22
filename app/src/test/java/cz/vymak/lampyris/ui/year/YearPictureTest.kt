package cz.vymak.lampyris.ui.year

import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.DayOfWeek

class YearPictureTest {

    @AfterEach
    fun czech() {
        AppTexts.language = UiLanguage.CS
    }

    @Test
    fun `the texts of the picture`() {
        val texts = pictureTexts(YearCard(2026, 18.4, 1234, 142, "Potraviny", 25.0, DayOfWeek.SATURDAY))
        assertEquals("2026", texts.year)
        assertEquals(listOf("příjmů ušetřeno", "transakcí", "dnů bez utrácení"), texts.figures.map { it.label })
        assertEquals(listOf("18", "1", "142"), texts.figures.map { figure -> figure.value.takeWhile { it.isDigit() } })
        assertEquals("Nejvíc nákupů: sobota", texts.lines[1])
        assertEquals("Nejvíc stálo: Potraviny (25", texts.lines[0].take(27))
        assertEquals("Lampyris · www.lampyris.app", texts.footer)
    }

    @Test
    fun `what is not known is left out`() {
        val texts = pictureTexts(YearCard(2026, null, null, null, null, null, null))
        assertEquals(0, texts.figures.size + texts.lines.size)
    }
}
