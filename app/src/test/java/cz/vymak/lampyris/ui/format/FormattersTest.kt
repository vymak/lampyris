package cz.vymak.lampyris.ui.format

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneOffset

class FormattersTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)
    private val usd = Currency(id = "3", code = "USD", symbol = "$", decimals = 2)
    private val jpy = Currency(id = "4", code = "JPY", symbol = "¥", decimals = 0)

    /** The formatters use no-break spaces; compare them as plain spaces to keep expectations readable. */
    private fun String.plain(): String = replace(NBSP, ' ')

    private fun money(value: String, currency: Currency = czk, plus: Boolean = false): String =
        formatMoney(BigDecimal(value), currency, plus).plain()

    // ---- money ----

    @Test
    fun `formats money with Czech grouping, decimal comma and symbol after the number`() {
        assertEquals("1 234,56 Kč", money("1234.56"))
        assertEquals("-1 234,56 Kč", money("-1234.56"))
        assertEquals("+1 234,56 Kč", money("1234.56", plus = true))
        assertEquals("999,00 Kč", money("999"))
        assertEquals("1 000 000,00 Kč", money("1000000"))
        assertEquals("12,50 €", money("12.5", eur))
        assertEquals("-3,99 $", money("-3.99", usd))
        assertEquals("1 234 568 ¥", money("1234567.5", jpy))
    }

    @Test
    fun `uses no-break spaces between groups and before the symbol`() {
        assertEquals("1 234,56 Kč", formatMoney(BigDecimal("1234.56"), czk))
    }

    @Test
    fun `rounds half up and never signs zero`() {
        assertEquals("2,35 Kč", money("2.345"))
        assertEquals("-2,35 Kč", money("-2.345"))
        assertEquals("0,00 Kč", money("-0.004"))
        assertEquals("0,00 Kč", money("0", plus = true))
        assertEquals("-5,00 Kč", money("-5", plus = true))
    }

    @Test
    fun `falls back to the currency code when the symbol is blank`() {
        val noSymbol = Currency(id = "9", code = "XYZ", symbol = " ", decimals = 2)
        assertEquals("5,00 XYZ", money("5", noSymbol))
        assertEquals("XYZ", currencySymbol(noSymbol))
    }

    @Test
    fun `formats Money values and lists`() {
        assertEquals("+10,00 €", formatMoney(Money(BigDecimal.TEN, eur), showPlusSign = true).plain())
        assertEquals(
            "1 234,00 Kč · 50,00 €",
            formatMoneyList(listOf(Money(BigDecimal("1234"), czk), Money(BigDecimal("50"), eur))).plain(),
        )
        assertEquals("", formatMoneyList(emptyList()))
    }

    @Test
    fun `masks amounts`() {
        assertEquals("••• Kč", formatMaskedMoney(czk).plain())
        assertEquals("•••", formatMaskedMoney(null))
    }

    @Test
    fun `formats plain numbers`() {
        assertEquals("1 234,50", formatNumber(BigDecimal("1234.5"), 2).plain())
        assertEquals("1234,50", formatNumber(BigDecimal("1234.5"), 2, grouping = false))
        assertEquals("-12 345", formatNumber(BigDecimal("-12345"), 0).plain())
        assertEquals("123", formatNumber(BigDecimal("123"), 0))
    }

    // ---- compact ----

    @Test
    fun `formats compact amounts for chart axes`() {
        assertEquals("0", formatMoneyCompact(0.0))
        assertEquals("7,5", formatMoneyCompact(7.5))
        assertEquals("850", formatMoneyCompact(850.0))
        assertEquals("10 tis.", formatMoneyCompact(BigDecimal("10000")).plain())
        assertEquals("12,5 tis.", formatMoneyCompact(12_500.0).plain())
        assertEquals("-12,5 tis.", formatMoneyCompact(-12_500.0).plain())
        assertEquals("125 tis.", formatMoneyCompact(125_000.0).plain())
        assertEquals("1 mil.", formatMoneyCompact(999_950.0).plain())
        assertEquals("1,2 mil. Kč", formatMoneyCompact(1_200_000.0, czk).plain())
        assertEquals("3 mld.", formatMoneyCompact(3_000_000_000.0).plain())
        assertEquals("2,5 tis. €", formatMoneyCompact(2_500f, eur).plain())
        assertEquals("–", formatMoneyCompact(Double.NaN))
    }

    // ---- text field amounts ----

    @Test
    fun `formats amounts for text fields`() {
        assertEquals("450", formatAmountPlain(BigDecimal("450.00")))
        assertEquals("12,50", formatAmountPlain(BigDecimal("12.5")))
        assertEquals("1234,57", formatAmountPlain(BigDecimal("1234.567")))
        assertEquals("-12,50", formatAmountPlain(BigDecimal("-12.5")))
        assertEquals("0", formatAmountPlain(BigDecimal("0.00")))
        assertEquals("1200", formatAmountPlain(BigDecimal("1200"), decimals = 0))
    }

    private fun assertParsed(expected: String, input: String) {
        val parsed = parseAmount(input)
        assertNotNull(parsed, "'$input' should parse")
        assertEquals(0, BigDecimal(expected).compareTo(parsed!!), "'$input' parsed as $parsed, expected $expected")
    }

    @Test
    fun `parses amounts in common notations`() {
        assertParsed("1234.5", "1 234,5")
        assertParsed("1234.50", "1 234,50")
        assertParsed("1234.50", "1234.50")
        assertParsed("1234.50", "1.234,50")
        assertParsed("1234.50", "1,234.50")
        assertParsed("1234.56", "1,234,56")
        assertParsed("1234", "1.234")
        assertParsed("1234567", "1.234.567")
        assertParsed("1234567.89", "1 234 567,89")
        assertParsed("-12", "-12")
        assertParsed("-5", "−5")
        assertParsed("7", "+7")
        assertParsed("0.5", ",5")
        assertParsed("12", "12,")
        assertParsed("42", "  42  ")
        assertParsed("0", "0")
    }

    @Test
    fun `rejects malformed amounts`() {
        listOf(
            "", "   ", "-", "+", ",", "abc", "12 Kč", "1e5", "--5", "5-", "+-5",
            "12.3.4", "1,2,3", "1.23.456", "0,125", "1.234,5.6", "12,3456",
        ).forEach { input ->
            assertNull(parseAmount(input), "'$input' should be rejected")
        }
    }

    @Test
    fun `parses more fraction digits when the currency has them`() {
        val parsed = parseAmount("0,125", maxFractionDigits = 3)
        assertNotNull(parsed)
        assertEquals(0, BigDecimal("0.125").compareTo(parsed!!))
        val btc = parseAmount("0.00012345", maxFractionDigits = 8)
        assertNotNull(btc)
        assertEquals(0, BigDecimal("0.00012345").compareTo(btc!!))
        assertNull(parseAmount("0.123456789", maxFractionDigits = 8))
        // Values below 2 still accept the usual two decimals.
        val yen = parseAmount("12,50", maxFractionDigits = 0)
        assertNotNull(yen)
        assertEquals(0, BigDecimal("12.5").compareTo(yen!!))
    }

    @Test
    fun `plain amounts parse back to the same value`() {
        listOf("0", "450", "12.5", "-12.34", "1234567.89").forEach { value ->
            val amount = BigDecimal(value)
            val parsed = parseAmount(formatAmountPlain(amount))
            assertNotNull(parsed)
            assertEquals(0, amount.compareTo(parsed!!), "round trip of $value")
        }
    }

    @Test
    fun `formats percentages`() {
        assertEquals("45 %", formatPercent(45.0).plain())
        assertEquals("12,3 %", formatPercent(12.345, decimals = 1).plain())
        assertEquals("–", formatPercent(Double.NaN))
    }

    // ---- dates ----

    private val today = LocalDate.of(2026, 12, 10) // Thursday

    @Test
    fun `formats dates`() {
        assertEquals("10. 12. 2026", formatDate(today).plain())
        assertEquals("10. 12. 2026", formatDate(today))
        assertEquals("10. 12.", formatDateShort(today).plain())
        assertEquals("1. 1.", formatDateShort(LocalDate.of(2026, 1, 1)).plain())
        assertEquals("9. prosince 2026", formatDateLong(LocalDate.of(2026, 12, 9)).plain())
    }

    @Test
    fun `month and weekday names are Czech`() {
        assertEquals("leden", monthName(Month.JANUARY))
        assertEquals("červenec", monthName(Month.JULY))
        assertEquals("května", monthNameGenitive(Month.MAY))
        assertEquals("prosince", monthNameGenitive(Month.DECEMBER))
        assertEquals("bře", monthNameShort(Month.MARCH))
        assertEquals("středa", weekdayName(DayOfWeek.WEDNESDAY))
        assertEquals("ne", weekdayNameShort(DayOfWeek.SUNDAY))
    }

    @Test
    fun `formats day headers`() {
        assertEquals("Dnes", formatDayHeader(today, today))
        assertEquals("Včera", formatDayHeader(today.minusDays(1), today))
        assertEquals("Zítra", formatDayHeader(today.plusDays(1), today))
        assertEquals("Úterý 8. prosince", formatDayHeader(LocalDate.of(2026, 12, 8), today).plain())
        assertEquals("Pondělí 15. prosince 2025", formatDayHeader(LocalDate.of(2025, 12, 15), today).plain())
    }

    @Test
    fun `formats months`() {
        assertEquals("prosinec 2026", formatMonthYear(YearMonth.of(2026, 12)))
        assertEquals("Červenec 2026", formatMonthYear(YearMonth.of(2026, 7), capitalize = true))
        assertEquals("úno", formatMonthShort(YearMonth.of(2026, 2)))
        assertEquals("úno 2026", formatMonthShort(YearMonth.of(2026, 2), withYear = true))
    }

    @Test
    fun `formats relative days with Czech plurals`() {
        assertEquals("dnes", formatRelativeDays(today, today))
        assertEquals("zítra", formatRelativeDays(today.plusDays(1), today))
        assertEquals("včera", formatRelativeDays(today.minusDays(1), today))
        assertEquals("za 2 dny", formatRelativeDays(today.plusDays(2), today))
        assertEquals("za 4 dny", formatRelativeDays(today.plusDays(4), today))
        assertEquals("za 5 dní", formatRelativeDays(today.plusDays(5), today))
        assertEquals("za 22 dní", formatRelativeDays(today.plusDays(22), today))
        assertEquals("před 2 dny", formatRelativeDays(today.minusDays(2), today))
        assertEquals("před 10 dny", formatRelativeDays(today.minusDays(10), today))
    }

    @Test
    fun `picks Czech plural forms`() {
        assertEquals("den", czechPlural(1, "den", "dny", "dní"))
        assertEquals("dny", czechPlural(3, "den", "dny", "dní"))
        assertEquals("dní", czechPlural(0, "den", "dny", "dní"))
        assertEquals("dní", czechPlural(12, "den", "dny", "dní"))
        assertEquals("dny", czechPlural(-2, "den", "dny", "dní"))
        assertEquals("dní", czechPlural(5L, "den", "dny", "dní"))
        val count: Int = 4
        assertEquals("dny", czechPlural(count, "den", "dny", "dní"))
    }

    @Test
    fun `formats periods compactly`() {
        assertEquals("10. 12. 2026", formatPeriod(today, today).plain())
        assertEquals("1.–31. 12. 2026", formatPeriod(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)).plain())
        assertEquals(
            "1. 11. – 15. 12. 2026",
            formatPeriod(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 15)).plain(),
        )
        assertEquals(
            "15. 12. 2025 – 15. 1. 2026",
            formatPeriod(LocalDate.of(2025, 12, 15), LocalDate.of(2026, 1, 15)).plain(),
        )
    }

    @Test
    fun `formats times and skips midnight`() {
        val afternoon = OffsetDateTime.of(2026, 12, 10, 14, 5, 0, 0, ZoneOffset.ofHours(1))
        val midnight = OffsetDateTime.of(2026, 12, 10, 0, 0, 0, 0, ZoneOffset.ofHours(1))
        assertEquals("14:05", formatTime(afternoon))
        assertNull(formatTime(midnight))
        assertEquals("10. 12. 2026 14:05", formatDateTime(afternoon).plain())
        assertEquals("10. 12. 2026", formatDateTime(midnight).plain())
    }
}
