package cz.vymak.lampyris.payments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PaymentDedupeKeyTest {

    private val text = "Platba kartou 349,90 CZK, Kavárna U Lampy"

    @Test
    fun theSameNotificationHasTheSameKey() {
        assertEquals(paymentDedupeKey("0|bank|1", 1_000L, "Banka", text), paymentDedupeKey("0|bank|1", 1_000L, "Banka", text))
    }

    @Test
    fun anotherTimeTextOrNotificationIsAnotherKey() {
        val key = paymentDedupeKey("0|bank|1", 1_000L, "Banka", text)
        assertNotEquals(key, paymentDedupeKey("0|bank|1", 2_000L, "Banka", text))
        assertNotEquals(key, paymentDedupeKey("0|bank|2", 1_000L, "Banka", text))
        assertNotEquals(key, paymentDedupeKey("0|bank|1", 1_000L, "Banka", "$text."))
        assertNotEquals(key, paymentDedupeKey("0|bank|1", 1_000L, null, text))
    }

    @Test
    fun theKeyIsADigestThatDoesNotHoldTheText() {
        val key = paymentDedupeKey("0|bank|1", 1_000L, "Banka", text)
        assertTrue(Regex("^[0-9a-f]{64}$").matches(key), key)
        assertFalse(key.contains("349"))
        // However long the notification was, the key stays the same size.
        assertEquals(64, paymentDedupeKey("0|chat|9", 1L, "x".repeat(MAX_TITLE_CHARS), "y".repeat(MAX_TEXT_CHARS)).length)
    }
}
