package cz.vymak.lampyris.ui.format

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import java.math.BigDecimal
import java.math.RoundingMode

/*
 * Number and money formatting in the style of the UI language (AppTexts.language), written by hand (not via
 * java.text) so the output is identical on every device and JVM. ASCII hyphen-minus for negative numbers.
 *
 * Czech: digit groups separated by a no-break space, decimal comma, currency symbol after the number separated by a
 * no-break space ("1 234,56 Kč", "45 %").
 * English: comma between groups, decimal point; a one-character currency symbol before the number ("$1,234.56",
 * "-€12.50"), any other symbol or code after it ("1,234.56 Kč"); "45%".
 *
 * Pure Kotlin, no Android or Compose dependencies.
 */

/** No-break space (U+00A0) used between digit groups and between a number and its unit. */
const val NBSP: Char = ' '

private const val MAX_DECIMALS = 8

/** Separators of the UI language's number style. */
private class NumberStyle(val group: Char, val decimal: Char, val percentSpace: String)

private val CZECH_STYLE = NumberStyle(group = NBSP, decimal = ',', percentSpace = NBSP.toString())
private val ENGLISH_STYLE = NumberStyle(group = ',', decimal = '.', percentSpace = "")

private fun numberStyle(): NumberStyle = when (AppTexts.language) {
    UiLanguage.CS -> CZECH_STYLE
    UiLanguage.EN -> ENGLISH_STYLE
}

/** The decimal separator of the UI language: ',' in Czech, '.' in English. */
fun decimalSeparator(): Char = numberStyle().decimal

/** English puts a one-character symbol ($, €, £, ¥, ...) before the number; letters (Kč, zł, CHF) go after it. */
private fun symbolFirst(symbol: String): Boolean =
    AppTexts.language == UiLanguage.EN && symbol.length == 1 && !symbol[0].isLetter()

/** [number] (without sign) with the currency [symbol] on the side the UI language puts it. */
private fun withSymbol(number: String, symbol: String): String =
    if (symbolFirst(symbol)) symbol + number else number + NBSP + symbol

/** Symbol shown for [currency]: its own symbol (e.g. "Kč", "€", "$"), or the ISO code when the symbol is blank. */
fun currencySymbol(currency: Currency): String = currency.symbol.trim().ifEmpty { currency.code }

/**
 * Formats a money amount, e.g. "1 234,56 Kč", "-1 234,56 Kč", "+1 234,56 Kč" in Czech (spaces are NBSP), "$1,234.56",
 * "-$1,234.56", "1,234.56 Kč" in English.
 * Rounds half-up to the currency's decimals. A plus sign is added only when [showPlusSign] is true and the rounded
 * amount is positive; an amount that rounds to zero never gets a sign.
 */
fun formatMoney(amount: BigDecimal, currency: Currency, showPlusSign: Boolean = false): String {
    val decimals = currency.decimals.coerceIn(0, MAX_DECIMALS)
    val rounded = amount.setScale(decimals, RoundingMode.HALF_UP)
    val sign = when {
        rounded.signum() < 0 -> "-"
        showPlusSign && rounded.signum() > 0 -> "+"
        else -> ""
    }
    return sign + withSymbol(formatNumber(rounded.abs(), decimals), currencySymbol(currency))
}

/** [formatMoney] for a [Money] value. */
fun formatMoney(money: Money, showPlusSign: Boolean = false): String =
    formatMoney(money.amount, money.currency, showPlusSign)

/**
 * Joins amounts in several currencies, e.g. "1 234,00 Kč · 50,00 €". Returns an empty string for an empty list.
 */
fun formatMoneyList(items: List<Money>, separator: String = " · ", showPlusSign: Boolean = false): String =
    items.joinToString(separator) { formatMoney(it, showPlusSign) }

/** Masked amount for privacy mode, e.g. "••• Kč", "$•••". */
fun formatMaskedMoney(currency: Currency?): String =
    if (currency == null) "•••" else withSymbol("•••", currencySymbol(currency))

/**
 * Formats a number with [decimals] decimal places (half-up), the UI language's decimal separator and, when
 * [grouping] is true, its group separator between thousands: 1234.5 with 2 decimals -> "1 234,50" / "1,234.50".
 */
fun formatNumber(value: BigDecimal, decimals: Int, grouping: Boolean = true): String {
    val scaled = value.setScale(decimals.coerceIn(0, MAX_DECIMALS), RoundingMode.HALF_UP)
    val plain = scaled.abs().toPlainString()
    val integerPart = plain.substringBefore('.')
    val fractionPart = plain.substringAfter('.', "")
    val sign = if (scaled.signum() < 0) "-" else ""
    val style = numberStyle()
    val integerText = if (grouping) groupThousands(integerPart, style.group) else integerPart
    return if (fractionPart.isEmpty()) sign + integerText else "$sign$integerText${style.decimal}$fractionPart"
}

private fun groupThousands(digits: String, separator: Char): String {
    if (digits.length <= 3) return digits
    val builder = StringBuilder(digits.length + digits.length / 3)
    val head = digits.length % 3
    if (head > 0) builder.append(digits, 0, head)
    var index = head
    while (index < digits.length) {
        if (builder.isNotEmpty()) builder.append(separator)
        builder.append(digits, index, index + 3)
        index += 3
    }
    return builder.toString()
}

private val THOUSAND = BigDecimal(1_000)
private val COMPACT_DIVISORS = listOf(BigDecimal.ONE, BigDecimal(1_000), BigDecimal(1_000_000), BigDecimal(1_000_000_000))
private val COMPACT_SUFFIXES_CS = listOf("", "tis.", "mil.", "mld.")
private val COMPACT_SUFFIXES_EN = listOf("", "k", "M", "B")

/**
 * Short form for chart axes and tight spaces: "850", "12,5 tis.", "125 tis.", "1,2 mil.", "3 mld." in Czech, "12.5k",
 * "1.2M", "3B" in English, with the currency symbol when [currency] is given. At most one decimal, none from 100 up.
 */
fun formatMoneyCompact(value: BigDecimal, currency: Currency? = null): String {
    val abs = value.abs()
    var unit = 0
    while (unit < COMPACT_DIVISORS.lastIndex && abs >= COMPACT_DIVISORS[unit + 1]) unit++
    var scaled = compactRound(value.divide(COMPACT_DIVISORS[unit]))
    // 999 950 rounds to "1000 tis." -> promote to "1 mil.".
    if (scaled.abs() >= THOUSAND && unit < COMPACT_DIVISORS.lastIndex) {
        unit++
        scaled = compactRound(value.divide(COMPACT_DIVISORS[unit]))
    }
    val czech = AppTexts.language == UiLanguage.CS
    val number = formatNumber(scaled.abs(), scaled.scale().coerceAtLeast(0))
    val suffix = (if (czech) COMPACT_SUFFIXES_CS else COMPACT_SUFFIXES_EN)[unit]
    val withUnit = when {
        suffix.isEmpty() -> number
        czech -> "$number$NBSP$suffix"
        else -> number + suffix
    }
    val sign = if (scaled.signum() < 0) "-" else ""
    return sign + if (currency == null) withUnit else withSymbol(withUnit, currencySymbol(currency))
}

/** [formatMoneyCompact] for chart geometry values. Returns "–" for NaN or infinity. */
fun formatMoneyCompact(value: Double, currency: Currency? = null): String =
    if (value.isNaN() || value.isInfinite()) "–" else formatMoneyCompact(BigDecimal.valueOf(value), currency)

/** [formatMoneyCompact] for chart geometry values. Returns "–" for NaN or infinity. */
fun formatMoneyCompact(value: Float, currency: Currency? = null): String = formatMoneyCompact(value.toDouble(), currency)

private fun compactRound(value: BigDecimal): BigDecimal {
    val decimals = if (value.abs() >= BigDecimal(100)) 0 else 1
    val rounded = value.setScale(decimals, RoundingMode.HALF_UP)
    // Drop a trailing ",0" but never produce a negative scale (1E+2).
    val stripped = rounded.stripTrailingZeros()
    return if (stripped.scale() < 0) stripped.setScale(0) else stripped
}

/**
 * Amount for an editable text field: no grouping, the UI language's decimal separator, rounded to [decimals]. Whole
 * numbers have no decimals ("450"), others keep all [decimals] digits ("12,50" / "12.50").
 */
fun formatAmountPlain(amount: BigDecimal, decimals: Int = 2): String {
    val scaled = amount.setScale(decimals.coerceIn(0, MAX_DECIMALS), RoundingMode.HALF_UP)
    val whole = scaled.signum() == 0 || scaled.stripTrailingZeros().scale() <= 0
    return if (whole) {
        scaled.setScale(0, RoundingMode.UNNECESSARY).toPlainString()
    } else {
        scaled.toPlainString().replace('.', numberStyle().decimal)
    }
}

/**
 * Parses an amount typed by the user. Accepts "1 234,5", "1234.50", "1.234,50", "1,234.50", "-12", "+7", ",5" and
 * a trailing separator while typing ("12,"). Spaces (including NBSP and thin spaces) and apostrophes are ignored.
 * The last ',' or '.' is the decimal separator when it is followed by at most [maxFractionDigits] digits (default 2,
 * pass the currency's decimals for currencies with 3 or more, e.g. BTC; values below 2 count as 2); every other
 * separator must separate groups of exactly three digits. Returns null for empty or malformed input (letters, several
 * signs, "12.3.4", "0,125" with the default, ...). The result keeps the typed scale (use compareTo to compare).
 */
fun parseAmount(text: String, maxFractionDigits: Int = 2): BigDecimal? {
    val fractionLimit = maxFractionDigits.coerceIn(2, 12)
    var s = text.filterNot { it.isWhitespace() || it == NBSP || it == ' ' || it == ' ' || it == '\'' }
    if (s.isEmpty()) return null
    var negative = false
    when (s[0]) {
        '-', '−' -> {
            negative = true
            s = s.substring(1)
        }
        '+' -> s = s.substring(1)
    }
    if (s.isEmpty()) return null
    if (s.any { it !in '0'..'9' && it != ',' && it != '.' }) return null

    val lastSeparator = s.indexOfLast { it == ',' || it == '.' }
    val integerRaw: String
    val fraction: String
    if (lastSeparator >= 0 && s.length - lastSeparator - 1 <= fractionLimit) {
        integerRaw = s.substring(0, lastSeparator)
        fraction = s.substring(lastSeparator + 1)
    } else {
        integerRaw = s
        fraction = ""
    }

    if (integerRaw.contains(',') && integerRaw.contains('.')) return null
    val groups = integerRaw.split(',', '.')
    if (groups.size > 1) {
        val first = groups.first()
        if (first.length !in 1..3 || first.startsWith('0')) return null
        if (groups.drop(1).any { it.length != 3 }) return null
    }
    val integerDigits = groups.joinToString("")
    if (integerDigits.isEmpty() && fraction.isEmpty()) return null

    val normalized = buildString {
        append(integerDigits.ifEmpty { "0" })
        if (fraction.isNotEmpty()) append('.').append(fraction)
    }
    val result = BigDecimal(normalized)
    return if (negative) result.negate() else result
}

/** Ordinal number: "2." in Czech, "2nd" in English ("1st", "3rd", "11th", "22nd"). */
fun formatOrdinal(number: Int): String {
    if (AppTexts.language == UiLanguage.CS) return "$number."
    val suffix = when {
        number % 100 in 11..13 -> "th"
        number % 10 == 1 -> "st"
        number % 10 == 2 -> "nd"
        number % 10 == 3 -> "rd"
        else -> "th"
    }
    return "$number$suffix"
}

/** Percentage: "45 %", "12,5 %" in Czech (NBSP before the sign), "45%", "12.5%" in English. */
fun formatPercent(value: Double, decimals: Int = 0): String {
    if (value.isNaN() || value.isInfinite()) return "–"
    return formatNumber(BigDecimal.valueOf(value), decimals) + numberStyle().percentSpace + "%"
}
