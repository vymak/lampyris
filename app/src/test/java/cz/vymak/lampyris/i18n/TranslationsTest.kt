package cz.vymak.lampyris.i18n

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

/** English (values) and Czech (values-cs) have the same texts with the same placeholders. */
class TranslationsTest {

    private val english = StringResources.load("en")
    private val czech = StringResources.load("cs")

    /** Names marked translatable="false": they live in values only. */
    private val untranslatable: Set<String> by lazy {
        StringResources.dir("en").listFiles { f -> f.name.endsWith(".xml") }.orEmpty().flatMap { file ->
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            val nodes = root.getElementsByTagName("string")
            (0 until nodes.length).map { nodes.item(it) as Element }
                .filter { it.getAttribute("translatable") == "false" }
                .map { it.getAttribute("name") }
        }.toSet()
    }

    @Test
    fun `every string exists in both languages`() {
        val missingInCzech = english.strings.keys - czech.strings.keys - untranslatable
        val missingInEnglish = czech.strings.keys - english.strings.keys
        assertEquals(emptySet<String>(), missingInCzech, "missing in values-cs")
        assertEquals(emptySet<String>(), missingInEnglish, "missing in values (English is the fallback)")
        assertEquals(emptySet<String>(), czech.strings.keys.intersect(untranslatable), "untranslatable in values-cs")
        assertEquals(english.plurals.keys, czech.plurals.keys, "plurals")
    }

    @Test
    fun `placeholders are the same`() {
        val problems = english.strings.mapNotNull { (name, text) ->
            val other = czech.strings[name] ?: return@mapNotNull null
            if (placeholders(text) != placeholders(other)) "$name: ${placeholders(text)} vs ${placeholders(other)}" else null
        } + english.plurals.flatMap { (name, items) ->
            val expected = placeholders(items.getValue("other"))
            (items.values + czech.plurals[name].orEmpty().values).mapNotNull { text ->
                // A plural item may leave out the count ("one transaction"), but never use another placeholder.
                if (!expected.containsAll(placeholders(text))) "$name: ${placeholders(text)} not in $expected" else null
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun `plurals have the quantities of their language`() {
        english.plurals.forEach { (name, items) -> assertTrue("other" in items && "one" in items, "en $name: ${items.keys}") }
        czech.plurals.forEach { (name, items) ->
            assertTrue(items.keys.containsAll(listOf("one", "few", "other")), "cs $name: ${items.keys}")
        }
    }

    @Test
    fun `english texts are not czech`() {
        val czechLetters = Regex("[ěščřžýůťďňĚŠČŘŽÝŮŤĎŇ]")
        val suspicious = english.strings.filter { (name, text) -> name !in untranslatable && czechLetters.containsMatchIn(text.replace("ČSOB", "")) }
            // ČSOB is the name of a bank. Language names are always in their own language.
            .filterKeys { it !in setOf("settings_language_phone") }
        assertEquals(emptyMap<String, String>(), suspicious)
    }

    private fun placeholders(text: String): Set<String> =
        PLACEHOLDER.findAll(text).map { it.value }.filter { it != "%%" }.toSet()

    private companion object {
        val PLACEHOLDER = Regex("%(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[a-zA-Z%]")
    }
}
