package cz.vymak.lampyris.payments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class PaymentParserTest {

    private fun assertAmount(expected: String, actual: BigDecimal?) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected, was $actual")

    @Test
    fun bankTextWithMerchantAfterTheAmount() {
        val draft = parsePaymentNotification("KB", "Platba kartou 349,90 CZK, LIDL PRAHA, dne 12.12.2026", "Zprávy")!!
        assertAmount("349.90", draft.amount)
        assertEquals("CZK", draft.currency)
        // The sender of the text message is not the shop.
        assertEquals("LIDL PRAHA", draft.merchant)
        assertFalse(draft.incoming)
    }

    @Test
    fun googleWalletPutsTheShopIntoTheTitle() {
        val cz = parsePaymentNotification("LIDL", "349,90 Kč s kartou Visa •• 1234", "Peněženka Google")!!
        assertAmount("349.90", cz.amount)
        assertEquals("CZK", cz.currency)
        assertEquals("LIDL", cz.merchant)
        val en = parsePaymentNotification("Starbucks", "€4.50 with Mastercard •• 9876", "Google Wallet")!!
        assertAmount("4.50", en.amount)
        assertEquals("EUR", en.currency)
        assertEquals("Starbucks", en.merchant)
    }

    @Test
    fun genericTitlesAndTheAppNameAreNotMerchants() {
        val draft = parsePaymentNotification("George", "Transakce 1 250,00 Kč u Shell Praha 4", "George")!!
        assertAmount("1250", draft.amount)
        assertEquals("Shell Praha 4", draft.merchant)
        val noShop = parsePaymentNotification("Platba kartou", "Zaplaceno 99 Kč kartou ****1234", "Moje banka")!!
        assertAmount("99", noShop.amount)
        assertNull(noShop.merchant)
    }

    @Test
    fun labelledMerchantAndCurrencyBeforeTheNumber() {
        val draft = parsePaymentNotification("Nákup", "Částka: CZK 2.499,00\nObchodník: Alza.cz a.s.", null)!!
        assertAmount("2499", draft.amount)
        assertEquals("Alza.cz a.s", draft.merchant)
    }

    @Test
    fun incomingPaymentsAreDeposits() {
        val draft = parsePaymentNotification("Příchozí platba", "+15 000,00 Kč od Jan Novák", "Air Bank")!!
        assertTrue(draft.incoming)
        assertAmount("15000", draft.amount)
        assertEquals("Jan Novák", draft.merchant)
    }

    @Test
    fun theBalanceAfterThePaymentIsSkipped() {
        val draft = parsePaymentNotification(
            "Karta",
            "Zůstatek 12 345,67 Kč. Platba 420 Kč v Kavárna Slavia.",
            null,
        )!!
        assertAmount("420", draft.amount)
        assertEquals("Kavárna Slavia", draft.merchant)
    }

    @Test
    fun numberFormats() {
        assertAmount("1234.5", parseNumber("1 234,5"))
        assertAmount("1234.50", parseNumber("1.234,50"))
        assertAmount("1234.50", parseNumber("1,234.50"))
        assertAmount("1234", parseNumber("1.234"))
        assertAmount("349", parseNumber("349,-"))
        assertAmount("349.9", parseNumber("349.9"))
    }

    @Test
    fun amountsNeverStartInsideAnotherNumberOrWord() {
        assertAmount("349", parsePaymentNotification("Karta", "Platba kartou ••1234 349 Kč u LIDL", null)!!.amount)
        assertAmount("349.90", parsePaymentNotification("KB", "Platba kartou 12.12.2026 14:32 349,90 Kč", null)!!.amount)
        assertAmount("349", parsePaymentNotification("KB", "Platba kartou dne 12.12.2026 349 Kč", null)!!.amount)
        val microsoft = parsePaymentNotification("Karta", "Platba kartou MICROSOFT 365, 259 Kč", null)!!
        assertAmount("259", microsoft.amount)
        assertEquals("CZK", microsoft.currency)
    }

    @Test
    fun balancesAreSkippedWithAndWithoutDiacritics() {
        assertNull(parsePaymentNotification("KB", "Zůstatek na účtu 123456789/0100 je 12 345,67 Kč po platbě", null))
        assertNull(parsePaymentNotification("CSOB", "Zustatek na uctu po platbe kartou: 12 345,67 CZK", null))
        assertNull(parsePaymentNotification("Fio", "Stav účtu po transakci: 8 000 Kč", null))
        // A balance before the payment in the same sentence does not hide the payment.
        val draft = parsePaymentNotification("Karta", "Zůstatek 1 234 Kč, platba 349 Kč u Kavárna", null)!!
        assertAmount("349", draft.amount)
        assertEquals("Kavárna", draft.merchant)
    }

    @Test
    fun declinedFutureAdvertsAndCodesWithoutDiacriticsAreIgnored() {
        assertNull(parsePaymentNotification("George", "Platba kartou 349 Kč u LIDL byla zamítnuta", "George"))
        assertNull(parsePaymentNotification("KB", "Platba 349 Kc nebyla provedena, nedostatek prostredku", null))
        assertNull(parsePaymentNotification("Banka", "Splátka 5 000 Kč bude stržena 15.12.", null))
        assertNull(parsePaymentNotification("Rohlík", "Získejte slevu 100 Kč na nákup", null))
        assertNull(parsePaymentNotification("KB", "Jednorazovy kod 123456 pro platbu 349,90 CZK u LIDL", null))
        assertNull(parsePaymentNotification("KB", "Platbu 349,90 CZK u LIDL overte kodem", null))
        // A one-time payment is still a payment.
        assertAmount("1000", parsePaymentNotification("Banka", "Jednorázová platba 1 000 Kč byla odeslána", null)!!.amount)
    }

    @Test
    fun aTextThatOnlyMentionsMoneyIsNoPayment() {
        assertNull(parsePaymentNotification("Petr", "Pošli mi 500 Kč za lístky", "Zprávy"))
        assertNull(parsePaymentNotification("Mamka", "Koupila jsem ti boty za 1 200 Kč", "Zprávy"))
    }

    @Test
    fun moreWaysToSayIncomeAndThePayeeIsNoIncome() {
        assertTrue(parsePaymentNotification("Fio", "Příjem na kontě: 15 000,00 Kč, od Zaměstnavatel", null)!!.incoming)
        assertTrue(parsePaymentNotification("Air Bank", "Přišla vám platba 500 Kč", null)!!.incoming)
        assertTrue(parsePaymentNotification("George", "Vratka 349 Kč od LIDL", "George")!!.incoming)
        assertFalse(parsePaymentNotification("KB", "Odchozí platba 1 000 Kč, příjemce Jan Novák", null)!!.incoming)
    }

    @Test
    fun fillerWordsAccountsAndSendersAreNoMerchants() {
        assertEquals(
            "LIDL",
            parsePaymentNotification("Karta", "Transakce 349,90 Kč byla provedena u obchodníka LIDL", null)!!.merchant,
        )
        assertNull(parsePaymentNotification("KB", "Odchozí úhrada 1 000 Kč na účet 123456789/0300", null)!!.merchant)
        // The sender of a text message is not the shop, even when nothing else names one.
        assertNull(parsePaymentNotification("CSOB", "Platba kartou 99 Kč", "Zprávy")!!.merchant)
        assertEquals("LIDL PRAHA", parsePaymentNotification("KB", "Platba kartou 349 Kč, LIDL PRAHA Dne 12.12.", null)!!.merchant)
        assertEquals("Lamp Café", parsePaymentNotification("Lampyris", "Card payment CZK 349.90 at Lamp Café on 12/12", null)!!.merchant)
    }

    @Test
    fun approvalsCodesAndTextsWithoutMoneyAreIgnored() {
        assertNull(parsePaymentNotification("George", "Potvrďte platbu 349,90 Kč u LIDL", "George"))
        assertNull(parsePaymentNotification("KB", "Váš ověřovací kód je 123456", null))
        assertNull(parsePaymentNotification("Novinky", "Vyzkoušejte novou verzi aplikace", null))
        assertNull(parsePaymentNotification("Karta", "Karta 1234 byla zablokována 12.12.2026", null))
        assertNull(parsePaymentNotification(null, null, null))
    }
}
