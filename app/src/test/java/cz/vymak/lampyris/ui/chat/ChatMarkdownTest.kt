package cz.vymak.lampyris.ui.chat

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatMarkdownTest {

    @Test
    fun `bold, italics and code lose their markers`() {
        val text = chatMarkdown("Celkem **1 234 Kč**, z toho *jídlo* a `kód`.")
        assertEquals("Celkem 1 234 Kč, z toho jídlo a kód.", text.text)
        val bold = text.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("1 234 Kč", text.text.substring(bold.start, bold.end))
        val italic = text.spanStyles.single { it.item.fontStyle == FontStyle.Italic }
        assertEquals("jídlo", text.text.substring(italic.start, italic.end))
    }

    @Test
    fun `bullets and headings`() {
        val text = chatMarkdown("## Výdaje\n- Potraviny: **6 230 Kč**\n* Doprava\n  - vnořená\n1. první")
        assertEquals("Výdaje\n•  Potraviny: 6 230 Kč\n•  Doprava\n  •  vnořená\n1. první", text.text)
        assertTrue(text.spanStyles.any { text.text.substring(it.start, it.end) == "Výdaje" && it.item.fontWeight == FontWeight.Bold })
    }

    @Test
    fun `unmatched markers and arithmetic stay as they are`() {
        assertEquals("2 * 3 = 6 a **nedokončené", chatMarkdown("2 * 3 = 6 a **nedokončené").text)
        assertEquals("cena *bez konce", chatMarkdown("cena *bez konce").text)
    }
}
