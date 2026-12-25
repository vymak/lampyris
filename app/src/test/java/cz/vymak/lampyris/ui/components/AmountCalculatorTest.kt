package cz.vymak.lampyris.ui.components

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.editor.EditorForm
import cz.vymak.lampyris.ui.editor.SplitForm
import cz.vymak.lampyris.ui.editor.foreignCalculatorDecimalsOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

class AmountCalculatorTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)

    @Test
    fun `inserts at the caret and moves the caret after the insert`() {
        val result = insertAtSelection(TextFieldValue("120", TextRange(3)), "+")
        assertEquals("120+", result.text)
        assertEquals(TextRange(4), result.selection)

        val middle = insertAtSelection(TextFieldValue("1285", TextRange(2)), "×")
        assertEquals("12×85", middle.text)
        assertEquals(TextRange(3), middle.selection)
    }

    @Test
    fun `replaces a selection, also a reversed one`() {
        assertEquals("1+5", insertAtSelection(TextFieldValue("1234", TextRange(1, 4)), "+5").text)
        assertEquals("1+5", insertAtSelection(TextFieldValue("1234", TextRange(4, 1)), "+5").text)
    }

    @Test
    fun `keys insert at the caret the user left and pass the new text on`() {
        val state = AmountFieldState("")
        var text = ""
        val onChange: (String) -> Unit = { text = it }

        state.onEdit(TextFieldValue("120", TextRange(3)), text, onChange)
        assertEquals("120", text)
        state.insert("+", text, onChange)
        assertEquals("120+", text)
        assertEquals(TextRange(4), state.valueFor(text).selection)
    }

    @Test
    fun `a change from outside puts the caret at the end`() {
        val state = AmountFieldState("12")
        assertEquals(TextRange(7), state.valueFor("1250,50").selection)
    }

    @Test
    fun `equals replaces the calculation with its result`() {
        val state = AmountFieldState("")
        var text = "120+85,50"
        state.evaluate(text, calculatorDecimals(czk)) { text = it }
        assertEquals("205,50", text)

        text = "120+"
        state.evaluate(text, 2) { text = it }
        assertEquals("120+", text) // malformed: nothing changes
    }

    /** With two decimals "1,250" is a thousand: 1,625 dinars became 1 250,38. */
    @Test
    fun `equals reads a foreign amount like the form does`() {
        fun result(text: String, code: String): String {
            val split = SplitForm(key = 1, foreignAmount = text, foreignCurrencyCode = code)
            val form = EditorForm(
                type = TransactionType.WITHDRAWAL,
                date = LocalDate.of(2026, 12, 10),
                time = null,
                splits = listOf(split),
            )
            var field = text
            AmountFieldState("").evaluate(text, form.foreignCalculatorDecimalsOf(split)) { field = it }
            return field
        }
        assertEquals("1,625", result("1,250+0,375", "KWD"))
        assertEquals("1250,38", result("1,250+0,38", "EUR"))
        // The currency comes after the amount in the form: only what it does not change.
        assertEquals("1,250+0,38", result("1,250+0,38", ""))
        assertEquals("149,70", result("3×49,90", ""))
    }

    @Test
    fun `calculator decimals follow the currency`() {
        assertEquals(2, calculatorDecimals(null))
        assertEquals(0, calculatorDecimals(czk.copy(decimals = 0)))
        assertEquals(8, calculatorDecimals(czk.copy(decimals = 8)))
    }
}
