package cz.vymak.lampyris.watch

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every translatable text of the watch app exists in English (res/values, the default) and Czech (res/values-cs) with
 * the same placeholders, like TranslationsTest of the phone app.
 */
class WearTranslationsTest {

    private val res = File("src/main/res")

    private fun strings(dir: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        File(res, dir).listFiles { file -> file.name.startsWith("strings") && file.extension == "xml" }.orEmpty()
            .forEach { file ->
                val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                val nodes = doc.getElementsByTagName("string")
                for (i in 0 until nodes.length) {
                    val element = nodes.item(i) as Element
                    if (element.getAttribute("translatable") == "false") continue
                    result[element.getAttribute("name")] = element.textContent
                }
            }
        return result
    }

    private fun placeholders(text: String): List<String> =
        Regex("""%(\d+\$)?[sdf]""").findAll(text).map { it.value }.sorted().toList()

    @Test
    fun `both languages have the same texts and placeholders`() {
        val english = strings("values")
        val czech = strings("values-cs")
        assertTrue(english.isNotEmpty())
        assertEquals(english.keys, czech.keys)
        for ((key, text) in english) {
            assertEquals(placeholders(text), placeholders(czech.getValue(key)), key)
        }
    }

    @Test
    fun `texts use the typographic apostrophe`() {
        for ((key, text) in strings("values")) assertTrue(!text.contains("\\'"), key)
    }
}
