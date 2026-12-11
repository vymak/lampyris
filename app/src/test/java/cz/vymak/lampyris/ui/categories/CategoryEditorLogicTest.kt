package cz.vymak.lampyris.ui.categories

import cz.vymak.lampyris.domain.model.Category
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CategoryEditorLogicTest {

    private val original = Category(
        id = "7",
        name = "Potraviny",
        spent = emptyList(),
        earned = emptyList(),
        notes = "Nákupy",
        groupId = "1",
        groupTitle = "Domácnost",
    )

    @Test
    fun `valid input has no errors`() {
        assertTrue(validateCategoryInput(CategoryInput("Potraviny", "", "")).isEmpty())
    }

    @Test
    fun `name is required and limited to 100 characters`() {
        assertEquals(CategoryInputError.NAME_EMPTY, validateCategoryInput(CategoryInput(" ", "", ""))[CategoryField.NAME])
        assertEquals(
            CategoryInputError.NAME_TOO_LONG,
            validateCategoryInput(CategoryInput("a".repeat(MAX_CATEGORY_NAME_LENGTH + 1), "", ""))[CategoryField.NAME],
        )
        assertTrue(validateCategoryInput(CategoryInput("a".repeat(MAX_CATEGORY_NAME_LENGTH), "", "")).isEmpty())
    }

    @Test
    fun `group title is limited to 255 characters`() {
        assertEquals(
            CategoryInputError.GROUP_TOO_LONG,
            validateCategoryInput(CategoryInput("Jídlo", "", "g".repeat(256)))[CategoryField.GROUP],
        )
    }

    @Test
    fun `new category sends no empty notes or group`() {
        val draft = CategoryInput("  Jídlo ", " ", "  ").toDraft(original = null)
        assertEquals("Jídlo", draft.name)
        assertNull(draft.notes)
        assertNull(draft.groupTitle)
    }

    @Test
    fun `new category with a group sends its title`() {
        assertEquals("Domácnost", CategoryInput("Jídlo", "", " Domácnost ").toDraft(original = null).groupTitle)
    }

    @Test
    fun `edited category keeps line breaks in notes and clears them with an empty string`() {
        assertEquals("Řádek 1\nŘádek 2", CategoryInput("Potraviny", "Řádek 1\nŘádek 2\n", "Domácnost").toDraft(original).notes)
        assertEquals("", CategoryInput("Potraviny", "  ", "Domácnost").toDraft(original).notes)
    }

    @Test
    fun `unchanged group is not sent, changed group is, cleared group sends empty string`() {
        assertNull(CategoryInput("Potraviny", "Nákupy", "Domácnost").toDraft(original).groupTitle)
        assertEquals("Auto", CategoryInput("Potraviny", "Nákupy", "Auto").toDraft(original).groupTitle)
        assertEquals("", CategoryInput("Potraviny", "Nákupy", "").toDraft(original).groupTitle)
    }

    @Test
    fun `unknown group of an edited category is never detached by accident`() {
        val withoutGroup = original.copy(groupId = null, groupTitle = null)
        assertNull(CategoryInput("Potraviny", "Nákupy", "").toDraft(withoutGroup).groupTitle)
    }

    @Test
    fun `server keys map to editor fields`() {
        assertEquals(CategoryField.NAME, categoryFieldForKey("name"))
        assertEquals(CategoryField.NOTES, categoryFieldForKey("notes"))
        assertEquals(CategoryField.GROUP, categoryFieldForKey("object_group_title"))
        assertEquals(CategoryField.GROUP, categoryFieldForKey("object_group_id"))
        assertNull(categoryFieldForKey("color"))
    }

    @Test
    fun `detail data carries notes and group into the editor`() {
        val czk = cz.vymak.lampyris.domain.model.Currency(id = "1", code = "CZK", symbol = "Kč")
        val category = original.toDetail(czk).toCategory()
        assertEquals("Nákupy", category.notes)
        assertEquals("Domácnost", category.groupTitle)
        assertEquals("1", category.groupId)
    }
}
