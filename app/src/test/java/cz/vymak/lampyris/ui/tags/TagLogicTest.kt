package cz.vymak.lampyris.ui.tags

import cz.vymak.lampyris.domain.model.Tag
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class TagLogicTest {

    private fun input(name: String = "Dovolená", description: String = "", date: LocalDate? = null) =
        TagInput(name = name, description = description, date = date)

    @Test
    fun `valid input has no errors`() {
        assertTrue(validateTagInput(input(date = LocalDate.of(2026, 7, 12))).isEmpty())
    }

    @Test
    fun `blank name is rejected`() {
        assertEquals(mapOf(TagField.NAME to TagInputError.NAME_EMPTY), validateTagInput(input(name = "   ")))
    }

    @Test
    fun `name longer than the server limit is rejected`() {
        val errors = validateTagInput(input(name = "a".repeat(MAX_TAG_NAME_LENGTH + 1)))
        assertEquals(TagInputError.NAME_TOO_LONG, errors[TagField.NAME])
        assertTrue(validateTagInput(input(name = "a".repeat(MAX_TAG_NAME_LENGTH))).isEmpty())
    }

    @Test
    fun `date must lie strictly between 1970-01-02 and 2038-01-17`() {
        assertEquals(TagInputError.DATE_OUT_OF_RANGE, validateTagInput(input(date = LocalDate.of(1970, 1, 2)))[TagField.DATE])
        assertEquals(TagInputError.DATE_OUT_OF_RANGE, validateTagInput(input(date = LocalDate.of(2038, 1, 17)))[TagField.DATE])
        assertTrue(validateTagInput(input(date = LocalDate.of(1970, 1, 3))).isEmpty())
        assertTrue(validateTagInput(input(date = LocalDate.of(2038, 1, 16))).isEmpty())
    }

    @Test
    fun `new tag sends trimmed name and no empty description`() {
        val draft = input(name = "  Dovolená  ", description = "  ").toDraft(isNew = true)
        assertEquals("Dovolená", draft.name)
        assertNull(draft.description)
    }

    @Test
    fun `edited tag sends an empty description to clear it`() {
        assertEquals("", input(description = " ").toDraft(isNew = false).description)
    }

    @Test
    fun `line breaks in the description become spaces`() {
        assertEquals("Léto 2026", input(description = "Léto\n2026").toDraft(isNew = true).description)
    }

    @Test
    fun `server keys map to editor fields`() {
        assertEquals(TagField.NAME, tagFieldForKey("tag"))
        assertEquals(TagField.DESCRIPTION, tagFieldForKey("description"))
        assertEquals(TagField.DATE, tagFieldForKey("date"))
        assertNull(tagFieldForKey("latitude"))
    }

    private val tags = listOf(
        Tag(id = "1", name = "Dovolená Itálie", description = "Léto, Toskánsko"),
        Tag(id = "2", name = "Daňově uznatelné", description = null),
        Tag(id = "3", name = "Firemní", description = "Služební cesta do Itálie"),
    )

    @Test
    fun `search ignores case and diacritics`() {
        assertEquals(listOf("1"), filterTags(tags, "DOVOLENA").map { it.id })
        assertEquals(listOf("2"), filterTags(tags, "danove").map { it.id })
    }

    @Test
    fun `search matches descriptions and needs every word`() {
        assertEquals(listOf("1", "3"), filterTags(tags, "italie").map { it.id })
        assertEquals(listOf("3"), filterTags(tags, "italie  cesta").map { it.id })
    }

    @Test
    fun `blank search returns all tags`() {
        assertEquals(tags, filterTags(tags, "  "))
    }

    @Test
    fun `tags are sorted with Czech collation`() {
        val sorted = sortTags(listOf("Dům", "Čaj", "Cukr", "Auto").mapIndexed { i, name -> Tag(i.toString(), name, null) })
        assertEquals(listOf("Auto", "Cukr", "Čaj", "Dům"), sorted.map { it.name })
    }
}
