package cz.vymak.lampyris.payments

import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.notifications.NotificationChannelKind
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.shell.LaunchIntents
import cz.vymak.lampyris.ui.shell.LaunchRequest
import cz.vymak.lampyris.ui.shell.TransactionPrefill
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class PaymentOfferTest {

    private val at = 1_797_000_000_000L
    private val lidl = PaymentDraft(BigDecimal("349.90"), "CZK", "LIDL", incoming = false)

    @Test
    fun anExpenseOfferOpensAFilledEditor() {
        val offer = paymentOffer(lidl, "George", at, hideAmounts = false, key = "payment:george:1")
        assertEquals(NotificationChannelKind.PAYMENTS, offer.channel)
        assertEquals("Zapsat výdaj?", offer.title)
        assertEquals("${formatMoney(BigDecimal("349.90"), currencyOf("CZK"))} · LIDL · George", offer.text)
        assertTrue(offer.text.startsWith("349,90"))
        assertNull(offer.dataSourceKey)
        assertEquals(
            LaunchRequest.NewTransaction(
                type = TransactionType.WITHDRAWAL,
                prefill = TransactionPrefill(amount = "349.90", currency = "CZK", payee = "LIDL", at = at),
            ),
            offer.launch,
        )
    }

    @Test
    fun hiddenAmountsAndIncomeOffers() {
        assertEquals("LIDL · George", paymentOffer(lidl, "George", at, hideAmounts = true, key = "k").text)
        val salary = PaymentDraft(BigDecimal("15000"), "CZK", "Zaměstnavatel", incoming = true)
        val offer = paymentOffer(salary, "Air Bank", at, hideAmounts = false, key = "k")
        assertEquals("Zapsat příjem?", offer.title)
        assertEquals(TransactionType.DEPOSIT, (offer.launch as LaunchRequest.NewTransaction).type)
    }

    @Test
    fun thePrefillSurvivesTheNotificationIntent() {
        val request = paymentOffer(lidl, "George", at, hideAmounts = false, key = "k").launch
        val (action, extras) = LaunchIntents.extrasOf(request)
        assertEquals(request, LaunchIntents.launchRequestOf(action) { extras[it] }?.request)
    }

    @Test
    fun malformedPrefillsAreDropped() {
        fun parse(extras: Map<String, String>) =
            LaunchIntents.launchRequestOf(LaunchIntents.ACTION_NEW_TRANSACTION) { extras[it] }?.request as LaunchRequest.NewTransaction

        assertNull(parse(mapOf(LaunchIntents.EXTRA_PREFILL_AMOUNT to "-5")).prefill)
        assertNull(parse(mapOf(LaunchIntents.EXTRA_PREFILL_AMOUNT to "abc")).prefill)
        assertNull(parse(mapOf(LaunchIntents.EXTRA_PREFILL_AMOUNT to "99999999999999")).prefill)
        val odd = parse(
            mapOf(
                LaunchIntents.EXTRA_PREFILL_AMOUNT to " 12.5 ",
                LaunchIntents.EXTRA_PREFILL_CURRENCY to "koruna",
                LaunchIntents.EXTRA_PREFILL_PAYEE to "x".repeat(200),
                LaunchIntents.EXTRA_PREFILL_AT to "yesterday",
            ),
        ).prefill
        assertEquals(TransactionPrefill(amount = "12.5"), odd)
    }

    @Test
    fun currenciesOfNotifications() {
        assertEquals("€", currencyOf("EUR").symbol)
        assertEquals("Kč", currencyOf(null).symbol)
        assertEquals(0, currencyOf("HUF").decimals)
        assertEquals("CHF", currencyOf("CHF").symbol)
    }
}
