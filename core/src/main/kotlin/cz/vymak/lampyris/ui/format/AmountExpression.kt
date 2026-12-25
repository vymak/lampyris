package cz.vymak.lampyris.ui.format

import cz.vymak.lampyris.domain.model.Currency
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/*
 * A small calculator for amount fields: "120+85,50", "3×49,90", "1 000/4". Pure Kotlin, no Android or Compose.
 *
 * Operators: + and - (also the minus sign U+2212), * and × for multiplication, / and ÷ for division; multiplication
 * and division bind tighter than addition and subtraction. No parentheses. Only the first number may carry a sign
 * ("-12+5"). Every number is read by parseAmount, so the separators of either language and digit grouping work the
 * same as in a plain amount; only one beside × or ÷ may have more decimals (see parseFactor).
 */

/** Characters that act as operators between numbers. */
const val AMOUNT_OPERATORS: String = "+-−*×/÷"

private val MULTIPLY = setOf('*', '×')
private val DIVIDE = setOf('/', '÷')
private const val MAX_FACTOR_DECIMALS = 12

/** Characters an amount field accepts while typing: digits, separators, spaces and the operators. */
fun amountInputFilter(text: String, maxLength: Int = MAX_AMOUNT_EXPRESSION_LENGTH): String =
    text.filter { it in '0'..'9' || it == ',' || it == '.' || it == ' ' || it in AMOUNT_OPERATORS }.take(maxLength)

/** Room for a short sum of receipt items. */
const val MAX_AMOUNT_EXPRESSION_LENGTH = 40

/**
 * The result shown under a field that holds a calculation: "= 205,50 Kč" ("= 205,50" without a currency). Null when
 * [text] is not a calculation or [amount] (its evaluated value) is null.
 */
fun amountExpressionPreview(text: String, amount: BigDecimal?, currency: Currency?): String? {
    if (amount == null || !isAmountExpression(text)) return null
    val value = if (currency != null) formatMoney(amount, currency) else formatNumber(amount, amount.scale().coerceAtLeast(0))
    return "= $value"
}

/**
 * Decimals of an amount in a currency known only by its ISO [code] (typed by the user, read from a receipt): three for
 * KWD, TND and the like, else two. With two, "12,345" would be twelve thousand.
 */
fun decimalsOfCode(code: String?): Int =
    runCatching { java.util.Currency.getInstance(code.orEmpty().trim().uppercase()).defaultFractionDigits }
        .getOrDefault(2).coerceAtLeast(2)

/** True when [text] contains an operator after its first character, i.e. it is a calculation, not a signed number. */
fun isAmountExpression(text: String): Boolean {
    val s = text.trim()
    return s.length > 1 && s.substring(1).any { it in AMOUNT_OPERATORS }
}

/**
 * The result of the calculator in a field: what it previews and "=" fills in. With [decimals] null the currency is not
 * known yet, and only a result that does not depend on it is given: "1,125+0,5" is 1125,5 in euros, but 1,625 in dinars.
 */
fun calculatorResult(text: String, decimals: Int?): BigDecimal? {
    if (decimals != null) return evaluateAmount(text, decimals)
    val result = evaluateAmount(text) ?: return null
    return result.takeIf { evaluateAmount(text, MAX_FACTOR_DECIMALS)?.compareTo(it) == 0 }
}

/**
 * A number beside × or ÷. It may be an exchange rate, a weight or litres, where three decimals are common: the decimal
 * separator of the UI language always starts decimals here ("100×24,315" in Czech), and so does any separator that
 * cannot group thousands ("0.532"). The rest reads like an amount: "1,234×2" in English is 2468.
 */
private fun parseFactor(text: String, maxFractionDigits: Int): BigDecimal? {
    val separators = text.filter { it == ',' || it == '.' }
    val decimal = if (separators.length == 1) separators[0] == decimalSeparator() else separators.toSet().size > 1
    val amount = if (decimal) null else parseAmount(text, maxFractionDigits)
    return amount ?: if (decimal || separators.length == 1) parseAmount(text, MAX_FACTOR_DECIMALS) else null
}

/**
 * Evaluates an amount typed by the user. A plain number gives exactly what [parseAmount] gives, and so does one that is
 * only added or subtracted; for one beside × or ÷ see [parseFactor]. A calculation is computed exactly and rounded half-up to [maxFractionDigits] decimals (at most 12). Returns null for malformed
 * input: an operator at the start (other than a sign) or the end, two operators in a row, a number parseAmount
 * rejects, or division by zero.
 */
fun evaluateAmount(text: String, maxFractionDigits: Int = 2): BigDecimal? {
    if (!isAmountExpression(text)) return parseAmount(text, maxFractionDigits)
    val s = text.trim()

    // Split into numbers and operators; a sign is allowed only in front of the first number.
    val numbers = ArrayList<String>()
    val operators = ArrayList<Char>()
    val current = StringBuilder()
    s.forEachIndexed { index, char ->
        if (char in AMOUNT_OPERATORS && !(index == 0 && (char == '-' || char == '−' || char == '+'))) {
            numbers += current.toString()
            current.setLength(0)
            operators += char
        } else {
            current.append(char)
        }
    }
    numbers += current.toString()

    // Two operators in a row ("10*-2", "10+-2") or one at the end leave an empty number: malformed.
    val values = numbers.mapIndexed { index, token ->
        if (token.isBlank()) return null
        val scales = listOfNotNull(operators.getOrNull(index - 1), operators.getOrNull(index)).any { it in MULTIPLY || it in DIVIDE }
        (if (scales) parseFactor(token, maxFractionDigits) else parseAmount(token, maxFractionDigits)) ?: return null
    }

    // First pass: multiplication and division; second pass: addition and subtraction.
    val terms = ArrayList<BigDecimal>()
    val termOperators = ArrayList<Char>()
    var term = values[0]
    for (i in operators.indices) {
        val op = operators[i]
        val next = values[i + 1]
        when (op) {
            in MULTIPLY -> term = term.multiply(next)
            in DIVIDE -> {
                if (next.signum() == 0) return null
                term = term.divide(next, MathContext.DECIMAL128)
            }
            else -> {
                terms += term
                termOperators += op
                term = next
            }
        }
    }
    terms += term

    var result = terms[0]
    for (i in termOperators.indices) {
        result = if (termOperators[i] == '+') result.add(terms[i + 1]) else result.subtract(terms[i + 1])
    }
    return result.setScale(maxFractionDigits.coerceIn(0, 12), RoundingMode.HALF_UP)
}
