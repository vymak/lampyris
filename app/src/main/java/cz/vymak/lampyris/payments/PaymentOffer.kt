package cz.vymak.lampyris.payments

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.notifications.AppNotification
import cz.vymak.lampyris.notifications.NotificationChannelKind
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.shell.LaunchRequest
import cz.vymak.lampyris.ui.shell.TransactionPrefill

/*
 * The Lampyris notification that offers a payment for saving ("Zapsat výdaj? 349,90 Kč · LIDL · George"); a tap opens
 * the editor filled with it. Pure (texts through AppTexts), so it is unit-testable.
 */

/**
 * The offer of [draft] read from a notification of [appLabel] posted at [postedAt] (epoch millis). [hideAmounts]
 * leaves the amount out of the text. [key] identifies the payment (a later offer with the same key replaces it).
 */
fun paymentOffer(draft: PaymentDraft, appLabel: String, postedAt: Long, hideAmounts: Boolean, key: String): AppNotification {
    val title = AppTexts.string(if (draft.incoming) R.string.payments_offer_title_income else R.string.payments_offer_title)
    val amount = if (hideAmounts) null else formatMoney(draft.amount, currencyOf(draft.currency))
    val text = listOfNotNull(amount, draft.merchant, appLabel.takeIf { it.isNotBlank() }).joinToString(" · ")
    return AppNotification(
        key = key,
        channel = NotificationChannelKind.PAYMENTS,
        title = title,
        text = text,
        launch = LaunchRequest.NewTransaction(
            type = if (draft.incoming) TransactionType.DEPOSIT else TransactionType.WITHDRAWAL,
            prefill = TransactionPrefill(
                amount = draft.amount.toPlainString(),
                currency = draft.currency,
                payee = draft.merchant,
                at = postedAt,
            ),
        ),
        // Amount and payee belong to no data source: the offer opens the editor of whichever is connected.
        dataSourceKey = null,
    )
}

/** A currency for formatting an ISO code from a notification (symbol of the common ones, else the code). */
internal fun currencyOf(code: String?): Currency {
    val iso = code ?: "CZK"
    val symbol = when (iso) {
        "CZK" -> "Kč"
        "EUR" -> "€"
        "USD" -> "$"
        "GBP" -> "£"
        "PLN" -> "zł"
        "HUF" -> "Ft"
        else -> iso
    }
    return Currency(id = "", code = iso, symbol = symbol, decimals = if (iso == "HUF") 0 else 2)
}
