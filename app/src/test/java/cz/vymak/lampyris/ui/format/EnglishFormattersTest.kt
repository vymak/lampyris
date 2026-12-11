package cz.vymak.lampyris.ui.format

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** Number and date formatting with the English UI ([FormattersTest] covers Czech). */
class EnglishFormattersTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val usd = Currency(id = "2", code = "USD", symbol = "$", decimals = 2)
    private val eur = Currency(id = "3", code = "EUR", symbol = "€", decimals = 2)

    @BeforeEach
    fun english() {
        AppTexts.language = UiLanguage.EN
        AppTexts.source = XmlTexts.of("en")
    }

    @AfterEach
    fun czech() {
        AppTexts.language = UiLanguage.CS
        AppTexts.source = XmlTexts.of("cs")
    }

    @Test
    fun `formats money in English style`() {
        assertEquals("1,234.56${NBSP}Kč", formatMoney(BigDecimal("1234.56"), czk))
        assertEquals("$1,234.56", formatMoney(BigDecimal("1234.56"), usd))
        assertEquals("-€12.50", formatMoney(BigDecimal("-12.5"), eur))
        assertEquals("+$7.00", formatMoney(BigDecimal("7"), usd, showPlusSign = true))
        assertEquals("$•••", formatMaskedMoney(usd))
        assertEquals("•••${NBSP}Kč", formatMaskedMoney(czk))
    }

    @Test
    fun `formats numbers, percentages and compact amounts`() {
        assertEquals("1,234,567.89", formatNumber(BigDecimal("1234567.89"), 2))
        assertEquals("45%", formatPercent(45.0))
        assertEquals("12.5%", formatPercent(12.5, 1))
        assertEquals("12.5k", formatMoneyCompact(BigDecimal("12500")))
        assertEquals("1.2M", formatMoneyCompact(BigDecimal("1200000")))
        assertEquals("-$12.5k", formatMoneyCompact(BigDecimal("-12500"), usd))
        assertEquals("12.50", formatAmountPlain(BigDecimal("12.5")))
        assertEquals(BigDecimal("12.50"), parseAmount(formatAmountPlain(BigDecimal("12.5"))))
    }

    @Test
    fun `formats dates in English`() {
        val date = LocalDate.of(2026, 12, 9)
        assertEquals("Dec${NBSP}9, 2026", formatDate(date))
        assertEquals("Dec${NBSP}9", formatDateShort(date))
        assertEquals("December${NBSP}9, 2026", formatDateLong(date))
        assertEquals("December 2026", formatMonthYear(YearMonth.of(2026, 12)))
        assertEquals("Today", formatDayHeader(date, today = date))
        assertEquals("Yesterday", formatDayHeader(date, today = date.plusDays(1)))
        assertEquals("Wednesday, December${NBSP}9", formatDayHeader(date, today = date.plusDays(5)))
        assertEquals("Wednesday, December${NBSP}9, 2026", formatDayHeader(date, today = LocalDate.of(2027, 1, 5)))
        assertEquals("in 3 days", formatRelativeDays(date.plusDays(3), today = date))
        assertEquals("2 days ago", formatRelativeDays(date.minusDays(2), today = date))
    }

    @Test
    fun `formats periods in English`() {
        assertEquals("Dec${NBSP}1–31, 2026", formatPeriod(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))
        assertEquals(
            "Nov${NBSP}1$NBSP– Dec${NBSP}15, 2026",
            formatPeriod(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 15)),
        )
        assertEquals(
            "Dec${NBSP}15, 2025$NBSP– Jan${NBSP}15, 2026",
            formatPeriod(LocalDate.of(2025, 12, 15), LocalDate.of(2026, 1, 15)),
        )
    }

    @Test
    fun `long date with weekday has a comma after the weekday`() {
        assertEquals("Wednesday, December${NBSP}9, 2026", formatDateLongWithWeekday(LocalDate.of(2026, 12, 9)))
        XmlTexts.withLanguage(UiLanguage.CS) {
            assertEquals("Středa 9.${NBSP}prosince 2026", formatDateLongWithWeekday(LocalDate.of(2026, 12, 9)))
        }
    }

    @Test
    fun `names sort by the collation of the UI language`() {
        val names = listOf("Healthcare", "Childcare", "Cukr")
        assertEquals(listOf("Childcare", "Cukr", "Healthcare"), names.sortedWith(nameCollator()))
        XmlTexts.withLanguage(UiLanguage.CS) {
            // Czech: "ch" is a letter of its own after "h".
            assertEquals(listOf("Cukr", "Healthcare", "Childcare"), names.sortedWith(nameCollator()))
        }
    }

    @Test
    fun `ordinals`() {
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "5th"), (1..5).map(::formatOrdinal))
        assertEquals(listOf("11th", "12th", "13th", "21st", "22nd", "101st"), listOf(11, 12, 13, 21, 22, 101).map(::formatOrdinal))
        XmlTexts.withLanguage(UiLanguage.CS) { assertEquals("2.", formatOrdinal(2)) }
    }
}
