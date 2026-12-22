package cz.vymak.lampyris.ui.common

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import kotlin.coroutines.EmptyCoroutineContext

private class NoNodes : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) = Unit
    override fun insertBottomUp(index: Int, instance: Unit) = Unit
    override fun remove(index: Int, count: Int) = Unit
    override fun move(from: Int, to: Int, count: Int) = Unit
    override fun onClear() = Unit
}

/** The fields of a dialog across the death of the process, with a real composition and saved state registry. */
class OwnedSaveableTest {

    private class Fields(val title: MutableState<String>, val day: MutableState<Long?>, val text: MutableState<TextFieldValue>)

    @Composable
    private fun dialog(owner: String?, title: String): Fields = Fields(
        title = rememberSaveableOf(owner) { title },
        day = rememberSaveableOf<Long?>(owner) { 7L },
        text = rememberSaveableOf(owner, stateSaver = TextFieldValue.Saver) { TextFieldValue(title) },
    )

    /** Shows the dialog with what [saved] holds, lets the user [edit] it and returns the fields and the new saved state. */
    private fun show(
        saved: Map<String, List<Any?>>?,
        owner: String?,
        title: String,
        edit: (Fields) -> Unit = {},
    ): Pair<Fields, Map<String, List<Any?>>> {
        val registry = SaveableStateRegistry(saved) { true }
        val composition = Composition(NoNodes(), Recomposer(EmptyCoroutineContext))
        lateinit var fields: Fields
        composition.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { fields = dialog(owner, title) }
        }
        edit(fields)
        val state = registry.performSave()
        composition.dispose()
        return fields to state
    }

    private val typed: (Fields) -> Unit = {
        it.title.value = "Typed"
        it.day.value = null
        it.text.value = TextFieldValue("Typed", TextRange(2))
    }

    @Test
    fun `the fields of the same object come back`() {
        val (_, saved) = show(null, owner = "1", title = "First", edit = typed)
        val (fields, _) = show(saved, owner = "1", title = "First")
        assertEquals("Typed", fields.title.value)
        assertNull(fields.day.value, "an emptied date stays empty")
        assertEquals(TextFieldValue("Typed", TextRange(2)), fields.text.value)
    }

    @Test
    fun `the fields of another object are ignored`() {
        val (_, saved) = show(null, owner = "1", title = "First", edit = typed)
        for (owner in listOf("2", null)) {
            val (fields, _) = show(saved, owner = owner, title = "Second")
            assertEquals("Second", fields.title.value)
            assertEquals(7L, fields.day.value)
            assertEquals("Second", fields.text.value.text)
        }
        val (_, new) = show(null, owner = null, title = "", edit = typed)
        assertEquals("Second", show(new, owner = "2", title = "Second").first.title.value)
        assertEquals("Typed", show(new, owner = null, title = "").first.title.value)
    }
}
