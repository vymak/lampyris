package cz.vymak.lampyris.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.format.MAX_AMOUNT_EXPRESSION_LENGTH
import cz.vymak.lampyris.ui.format.calculatorResult
import cz.vymak.lampyris.ui.format.formatAmountPlain
import cz.vymak.lampyris.ui.format.isAmountExpression

/*
 * The calculator of amount fields: a row of operator keys (most numeric keyboards have no "+") and the caret
 * handling that lets the keys insert at the caret of a field whose text a ViewModel holds as a String.
 */

/** [value] with [insert] put in place of its selection and the caret right after it. */
internal fun insertAtSelection(value: TextFieldValue, insert: String): TextFieldValue {
    val start = minOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
    val end = maxOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
    val text = value.text.substring(0, start) + insert + value.text.substring(end)
    return TextFieldValue(text, TextRange(start + insert.length))
}

/**
 * Caret state of an amount field whose text lives in a ViewModel. While the user types the caret stays where it is;
 * any other change of the text (a key of [AmountOperatorKeys], a prefill, a receipt) puts it at the end.
 */
@Stable
internal class AmountFieldState(initial: String) {
    private var local by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))

    /** What the field shows for the ViewModel's [text]. */
    fun valueFor(text: String): TextFieldValue =
        if (local.text == text) local else TextFieldValue(text, TextRange(text.length))

    /** An edit in the field: keep the caret, pass a changed text on. */
    fun onEdit(edited: TextFieldValue, text: String, onValueChange: (String) -> Unit) {
        local = edited
        if (edited.text != text) onValueChange(edited.text)
    }

    /** A key of the operator row: insert [symbol] at the caret. */
    fun insert(symbol: String, text: String, onValueChange: (String) -> Unit) =
        onEdit(insertAtSelection(valueFor(text), symbol), text, onValueChange)

    /** The "=" key: replace a calculation with its result, rounded to [decimals] (null: see [calculatorResult]). */
    fun evaluate(text: String, decimals: Int?, onValueChange: (String) -> Unit) {
        val result = calculatorResult(text, decimals) ?: return
        val plain = formatAmountPlain(result, decimals ?: 2)
        // A result too long for the field would be cut by its input filter into another number.
        if (plain.length > MAX_AMOUNT_EXPRESSION_LENGTH) return
        onEdit(TextFieldValue(plain, TextRange(plain.length)), text, onValueChange)
    }
}

@Composable
internal fun rememberAmountFieldState(text: String): AmountFieldState = remember { AmountFieldState(text) }

/** Decimals the calculator rounds to for [currency]. */
internal fun calculatorDecimals(currency: Currency?): Int = currency?.decimals?.coerceIn(0, 12) ?: 2

/**
 * The operator keys + − × ÷ = shown under a focused amount field. "=" is enabled only while the field holds a
 * calculation. [decimals]: what the field reads the amount with when that is not simply its [currency]'s; null = not known
 * yet. [contentColor] matches the field's container (the tinted amount hero or the plain surface).
 */
@Composable
internal fun AmountOperatorKeys(
    state: AmountFieldState,
    text: String,
    onValueChange: (String) -> Unit,
    currency: Currency?,
    modifier: Modifier = Modifier,
    decimals: Int? = calculatorDecimals(currency),
    contentColor: Color = LocalContentColor.current,
) {
    val keys = listOf(
        "+" to stringResource(R.string.common_calc_plus),
        "−" to stringResource(R.string.common_calc_minus),
        "×" to stringResource(R.string.common_calc_times),
        "÷" to stringResource(R.string.common_calc_divide),
    )
    val equalsLabel = stringResource(R.string.common_calc_equals)
    val canEvaluate = isAmountExpression(text) && calculatorResult(text, decimals) != null
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        for ((symbol, label) in keys) {
            OperatorKey(symbol, label, contentColor, enabled = true) { state.insert(symbol, text, onValueChange) }
        }
        OperatorKey("=", equalsLabel, contentColor, enabled = canEvaluate) {
            state.evaluate(text, decimals, onValueChange)
        }
    }
}

@Composable
private fun OperatorKey(symbol: String, label: String, contentColor: Color, enabled: Boolean, onClick: () -> Unit) {
    val color = if (enabled) contentColor else contentColor.copy(alpha = 0.38f)
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = contentColor.copy(alpha = 0.10f),
        contentColor = color,
        modifier = Modifier
            .height(40.dp)
            .widthIn(min = 52.dp)
            .semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text = symbol, style = MaterialTheme.typography.titleLarge)
        }
    }
}
