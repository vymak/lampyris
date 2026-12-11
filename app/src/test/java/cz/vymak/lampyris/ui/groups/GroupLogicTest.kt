package cz.vymak.lampyris.ui.groups

import cz.vymak.lampyris.domain.model.ObjectGroup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class GroupLogicTest {

    @Test
    fun `group title must not be blank`() {
        assertEquals(GroupTitleError.EMPTY, validateGroupTitle("  "))
    }

    @Test
    fun `group title is limited to 255 characters`() {
        assertEquals(GroupTitleError.TOO_LONG, validateGroupTitle("a".repeat(MAX_GROUP_TITLE_LENGTH + 1)))
        assertNull(validateGroupTitle("a".repeat(MAX_GROUP_TITLE_LENGTH)))
    }

    @Test
    fun `exact title of another group is a duplicate, other letter case is left to the server`() {
        val others = listOf("Domácnost", "Dovolená")
        assertEquals(GroupTitleError.DUPLICATE, validateGroupTitle(" Dovolená ", others))
        assertNull(validateGroupTitle("dovolená", others))
        assertNull(validateGroupTitle("Auto", others))
    }

    private val groups = listOf(
        ObjectGroup(id = "3", title = "Podnikání", order = 3),
        ObjectGroup(id = "1", title = "Domácnost", order = 1),
        ObjectGroup(id = "2", title = "Dovolená", order = 2),
        ObjectGroup(id = "4", title = "Nádoba", order = 4),
    )

    @Test
    fun `empty query offers all groups in their order`() {
        assertEquals(listOf("1", "2", "3", "4"), groupSuggestions(groups, "").map { it.id })
    }

    @Test
    fun `query filters case-insensitively, titles starting with it first`() {
        // "Domácnost" and "Dovolená" start with "do"; "Nádoba" only contains it; "Podnikání" does not match.
        assertEquals(listOf("1", "2", "4"), groupSuggestions(groups, "DO").map { it.id })
        assertEquals(listOf("2"), groupSuggestions(groups, "vol").map { it.id })
    }

    @Test
    fun `starts-with matches come before contains matches`() {
        val list = listOf(
            ObjectGroup(id = "1", title = "Auto a doprava", order = 1),
            ObjectGroup(id = "2", title = "Doprava", order = 2),
        )
        assertEquals(listOf("2", "1"), groupSuggestions(list, "dop").map { it.id })
    }
}
