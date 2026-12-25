package cz.vymak.lampyris.ui.format

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class AmountExpressionTest {

    private fun eval(text: String, decimals: Int = 2): String? = evaluateAmount(text, decimals)?.toPlainString()

    @Test
    fun `a plain number gives exactly what parseAmount gives`() {
        for (text in listOf("1 234,5", "1234.50", "1.234,50", "1,234.50", "-12", "+7", ",5", "12,", "0,125", "abc", "")) {
            assertEquals(parseAmount(text), evaluateAmount(text), text)
        }
        assertEquals(BigDecimal("0.125"), evaluateAmount("0,125", 3))
    }

    @Test
    fun `adds and subtracts with either decimal separator`() {
        assertEquals("205.50", eval("120+85,50"))
        assertEquals("205.50", eval("120+85.50"))
        assertEquals("100.00", eval("150 - 50"))
        assertEquals("100.00", eval("150−50"))
        assertEquals("1239.00", eval("1 234+5"))
        assertEquals("1239.00", eval("1,234+5"))
    }

    @Test
    fun `multiplication and division bind tighter`() {
        assertEquals("119.80", eval("20+2*49,90"))
        assertEquals("119.80", eval("20+2×49,90"))
        assertEquals("250.00", eval("1 000/4"))
        assertEquals("250.00", eval("1000÷4"))
        assertEquals("15.00", eval("10+20/4"))
        assertEquals("1.00", eval("10/4*2-4"))
    }

    /** They were read as thousands. */
    @Test
    fun `three decimals of a rate or a weight beside × and ÷ are decimals`() {
        fun values(vararg texts: String, decimals: Int = 2) =
            texts.map { evaluateAmount(it, decimals)?.stripTrailingZeros()?.toPlainString() }
        assertEquals(
            listOf("2431.5", "290.93", "101.03", "100", "-3.06"),
            values("100×24,315", "1,532×189,90", "0,532×189,90", "2431,50÷24,315", "-1,532*2"),
        )
        assertEquals(listOf("5.5", "1256", "1253", "120", "1250"), values("2×1,250+3", "1,250+2×3", "1,250+3", "10÷0,125×1,5", "1,250"))
        // Not the decimal separator of the language, so thousands where they can be.
        assertEquals(
            listOf("2468", "53.2", "2500", "2469.13", "2469134"),
            values("1.234×2", "0.532×100", "1 250×2", "1.234,567×2", "1.234.567×2"),
        )
        XmlTexts.withLanguage(UiLanguage.EN) {
            assertEquals(listOf("2431.5", "101.03", "5.5", "4"), values("100×24.315", "0.532×189.90", "2×1.250+3", "5÷1.250"))
            assertEquals(
                listOf("2468", "2503", "1253", "53.2", "2469.13", null),
                values("1,234×2", "2×1,250+3", "1.250+3", "0,532×100", "1,234.567×2", "1,234.5.6×2"),
            )
            assertEquals(listOf("2.468", "2.234"), values("1,234×2", "1,234+1", decimals = 3))
        }
    }

    /** 0,0005×3 became 0 and 1,125+0,5 became 1125,50. */
    @Test
    fun `there is no result that depends on a currency not known yet`() {
        fun values(decimals: Int?) = listOf("0,0005×3", "0,5×0,005", "0,00125×2", "1,125+0,5", "1,5×0,75", "3×49,90", "10+2")
            .map { calculatorResult(it, decimals)?.stripTrailingZeros()?.toPlainString() }
        assertEquals(listOf(null, null, null, null, null, "149.7", "12"), values(null))
        assertEquals(listOf("0.0015", "0.0025", "0.0025", "1.625", "1.125", "149.7", "12"), values(8))
        assertEquals(listOf("0", "0", "0", "1125.5", "1.13", "149.7", "12"), values(2))
    }

    @Test
    fun `rounds half up to the given decimals`() {
        assertEquals("33.33", eval("100/3"))
        assertEquals("66.67", eval("200/3"))
        assertEquals("33.333", eval("100/3", 3))
        assertEquals("33", eval("100/3", 0))
    }

    @Test
    fun `a sign is allowed only in front of the first number`() {
        assertEquals("-7.00", eval("-12+5"))
        assertEquals("17.00", eval("+12+5"))
        assertNull(eval("10*-2"))
        assertNull(eval("10+-2"))
        assertNull(eval("10++2"))
    }

    @Test
    fun `malformed input gives null`() {
        assertNull(eval("12+"))
        assertNull(eval("*12"))
        assertNull(eval("12/0"))
        assertNull(eval("12/0,00"))
        assertNull(eval("12+a"))
        assertNull(eval("12.3.4+1"))
        assertNull(eval("12+ "))
    }

    @Test
    fun `recognizes a calculation`() {
        assertTrue(isAmountExpression("1+2"))
        assertTrue(isAmountExpression("12+"))
        assertTrue(isAmountExpression(" -12+5 "))
        assertFalse(isAmountExpression("-12"))
        assertFalse(isAmountExpression("+7"))
        assertFalse(isAmountExpression("1 234,50"))
        assertFalse(isAmountExpression("-"))
    }

    @Test
    fun `the preview shows the result of a calculation only`() {
        val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
        assertEquals("= 205,50 Kč", amountExpressionPreview("120+85,50", BigDecimal("205.50"), czk)?.replace(NBSP, ' '))
        assertEquals("= 205,5", amountExpressionPreview("120+85,5", BigDecimal("205.5"), null))
        assertNull(amountExpressionPreview("205,50", BigDecimal("205.50"), czk))
        assertNull(amountExpressionPreview("120+", null, czk))
    }

    @Test
    fun `the input filter keeps digits, separators, spaces and operators`() {
        assertEquals("12,5+3×2", amountInputFilter("12,5+3×2"))
        assertEquals("1 000.50/4", amountInputFilter("1 000.50/4Kč"))
        assertEquals("12-3−1*2÷1", amountInputFilter("12-3−1*2÷1x"))
        assertEquals(MAX_AMOUNT_EXPRESSION_LENGTH, amountInputFilter("1".repeat(100)).length)
    }
}
