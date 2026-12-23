package cz.vymak.lampyris.billing

import com.android.billingclient.api.BillingClient.BillingResponseCode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PlusUnlockRulesTest {

    private fun purchase(
        product: String = PLUS_PRODUCT_ID,
        purchased: Boolean = true,
        pending: Boolean = false,
        acknowledged: Boolean = true,
        token: String = "token-$product",
    ) = PlayPurchase(listOf(product), purchased, pending, acknowledged, token)

    @Test
    fun `a paid purchase unlocks and is stored`() {
        val check = checkUnlock(PlayReply.OK, listOf(purchase()), productReply = null, price = null)
        assertEquals(UnlockCheck(PlusUnlockState.Unlocked, storeUnlocked = true), check)
    }

    @Test
    fun `a pending payment does not unlock yet`() {
        val check = checkUnlock(
            PlayReply.OK,
            listOf(purchase(purchased = false, pending = true, acknowledged = false)),
            productReply = null,
            price = null,
        )
        assertEquals(UnlockCheck(PlusUnlockState.Pending, storeUnlocked = false), check)
    }

    @Test
    fun `without the purchase Google Play's price is offered and a refunded one is forgotten`() {
        val other = purchase(product = "something_else")
        val check = checkUnlock(PlayReply.OK, listOf(other), PlayReply.OK, "50,00 Kč")
        assertEquals(UnlockCheck(PlusUnlockState.Locked("50,00 Kč"), storeUnlocked = false), check)
    }

    @Test
    fun `a product Google Play does not list is not offered`() {
        assertEquals(
            UnlockCheck(PlusUnlockState.NotOffered, storeUnlocked = false),
            checkUnlock(PlayReply.OK, emptyList(), PlayReply.OK, price = null),
        )
        assertEquals(
            UnlockCheck(PlusUnlockState.NotOffered, storeUnlocked = false),
            checkUnlock(PlayReply.OK, emptyList(), PlayReply.NOT_OFFERED, price = null),
        )
        assertEquals(
            UnlockCheck(PlusUnlockState.Unreachable, storeUnlocked = false),
            checkUnlock(PlayReply.OK, emptyList(), PlayReply.TRANSIENT, price = null),
        )
    }

    @Test
    fun `failures keep the stored entitlement`() {
        assertEquals(
            UnlockCheck(PlusUnlockState.NotOffered, storeUnlocked = null),
            checkUnlock(PlayReply.NOT_OFFERED, emptyList(), productReply = null, price = null),
        )
        assertEquals(
            UnlockCheck(PlusUnlockState.Unreachable, storeUnlocked = null),
            checkUnlock(PlayReply.TRANSIENT, listOf(purchase()), productReply = null, price = null),
        )
    }

    @Test
    fun `response codes split into done, not offered and worth retrying`() {
        assertEquals(PlayReply.OK, playReply(BillingResponseCode.OK))
        for (code in listOf(
            BillingResponseCode.BILLING_UNAVAILABLE,
            BillingResponseCode.FEATURE_NOT_SUPPORTED,
            BillingResponseCode.DEVELOPER_ERROR,
            BillingResponseCode.ITEM_UNAVAILABLE,
        )) {
            assertEquals(PlayReply.NOT_OFFERED, playReply(code), "code $code")
        }
        for (code in listOf(
            BillingResponseCode.SERVICE_UNAVAILABLE,
            BillingResponseCode.SERVICE_DISCONNECTED,
            BillingResponseCode.SERVICE_TIMEOUT,
            BillingResponseCode.NETWORK_ERROR,
            BillingResponseCode.ERROR,
        )) {
            assertEquals(PlayReply.TRANSIENT, playReply(code), "code $code")
        }
    }

    @Test
    fun `only paid, unacknowledged AI purchases are acknowledged`() {
        val toAck = purchase(acknowledged = false, token = "new")
        val purchases = listOf(
            toAck,
            purchase(acknowledged = true, token = "done"),
            purchase(purchased = false, pending = true, acknowledged = false, token = "pending"),
            purchase(product = "something_else", acknowledged = false),
        )
        assertEquals(listOf(toAck), toAcknowledge(purchases))
    }

    @Test
    fun `cancelling or owning already shows nothing, failures say why`() {
        assertNull(purchaseProblem(BillingResponseCode.OK))
        assertNull(purchaseProblem(BillingResponseCode.USER_CANCELED))
        assertNull(purchaseProblem(BillingResponseCode.ITEM_ALREADY_OWNED))
        assertEquals(PurchaseProblem.NETWORK, purchaseProblem(BillingResponseCode.NETWORK_ERROR))
        assertEquals(PurchaseProblem.NETWORK, purchaseProblem(BillingResponseCode.SERVICE_UNAVAILABLE))
        assertEquals(PurchaseProblem.NOT_AVAILABLE, purchaseProblem(BillingResponseCode.BILLING_UNAVAILABLE))
        assertEquals(PurchaseProblem.NOT_AVAILABLE, purchaseProblem(BillingResponseCode.ITEM_UNAVAILABLE))
        assertEquals(PurchaseProblem.FAILED, purchaseProblem(BillingResponseCode.ERROR))
    }

    @Test
    fun `a purchase token never shows up in logs`() {
        assertFalse(purchase(token = "SECRET-TOKEN").toString().contains("SECRET"))
    }
}
