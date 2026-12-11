package cz.vymak.lampyris.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabularNumbers
import java.math.BigDecimal

/**
 * True while amounts should be masked ("••• Kč"), e.g. the "hide amounts" privacy setting. Provide it near the root
 * (`CompositionLocalProvider(LocalHideAmounts provides settings.hideAmounts)`); [MoneyText] reads it.
 */
val LocalHideAmounts: ProvidableCompositionLocal<Boolean> = compositionLocalOf { false }

/**
 * Formatted money with tabular figures (see [formatMoney]).
 *
 * Colouring and sign:
 * - [type] WITHDRAWAL: shown negative in the expense colour; DEPOSIT: positive with "+" in the income colour;
 *   TRANSFER: as given (sign only if negative or [showPlusSign]) in the transfer colour; other types: neutral colour.
 *   [amount] may be positive (as the API returns it) for withdrawals and deposits.
 * - no [type] and [colorBySign]: negative = expense colour, positive = income colour, zero = content colour.
 * - an explicit [color] wins over both.
 *
 * Masked as "••• Kč" (with a "Částka skryta" content description) while [LocalHideAmounts] is true.
 */
@Composable
fun MoneyText(
    amount: BigDecimal,
    currency: Currency,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    colorBySign: Boolean = false,
    showPlusSign: Boolean = false,
    type: TransactionType? = null,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
) {
    val finance = MaterialTheme.financeColors
    val displayAmount: BigDecimal
    val plusSign: Boolean
    val typeColor: Color
    when (type) {
        TransactionType.WITHDRAWAL -> {
            displayAmount = amount.abs().negate()
            plusSign = false
            typeColor = finance.expense
        }
        TransactionType.DEPOSIT -> {
            displayAmount = amount.abs()
            plusSign = true
            typeColor = finance.income
        }
        TransactionType.TRANSFER -> {
            displayAmount = amount
            plusSign = showPlusSign
            typeColor = finance.transfer
        }
        null -> {
            displayAmount = amount
            plusSign = showPlusSign
            typeColor = if (colorBySign) {
                when (amount.signum()) {
                    -1 -> finance.expense
                    1 -> finance.income
                    else -> Color.Unspecified
                }
            } else {
                Color.Unspecified
            }
        }
        else -> {
            displayAmount = amount
            plusSign = showPlusSign
            typeColor = finance.neutral
        }
    }
    val resolvedColor = if (color.isSpecified) color else typeColor
    val hidden = LocalHideAmounts.current
    val text = if (hidden) formatMaskedMoney(currency) else formatMoney(displayAmount, currency, plusSign)
    val hiddenDescription = stringResource(R.string.common_hidden_amount)
    Text(
        text = text,
        modifier = if (hidden) modifier.semantics { contentDescription = hiddenDescription } else modifier,
        color = resolvedColor,
        style = style.tabularNumbers(),
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** [MoneyText] for a [Money] value. */
@Composable
fun MoneyText(
    money: Money,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    colorBySign: Boolean = false,
    showPlusSign: Boolean = false,
    type: TransactionType? = null,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
) {
    MoneyText(
        amount = money.amount,
        currency = money.currency,
        modifier = modifier,
        style = style,
        colorBySign = colorBySign,
        showPlusSign = showPlusSign,
        type = type,
        color = color,
        textAlign = textAlign,
        maxLines = maxLines,
    )
}

/**
 * Formatted text of [amount] honouring [LocalHideAmounts], for places that need a plain String (content
 * descriptions, chart labels).
 */
@Composable
fun moneyString(amount: BigDecimal, currency: Currency, showPlusSign: Boolean = false): String =
    if (LocalHideAmounts.current) formatMaskedMoney(currency) else formatMoney(amount, currency, showPlusSign)
