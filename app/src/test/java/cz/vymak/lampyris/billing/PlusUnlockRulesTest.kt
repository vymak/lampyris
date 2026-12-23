package cz.vymak.lampyris.billing

import com.android.billingclient.api.BillingClient.BillingResponseCode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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
        assertEquals(UnlockCheck(PlusUnlockState.Unlocked, owned = true), check)
    }

    @Test
    fun `a pending payment does not unlock yet`() {
        val check = checkUnlock(
            PlayReply.OK,
            listOf(purchase(purchased = false, pending = true, acknowledged = false)),
            productReply = null,
            price = null,
        )
        assertEquals(UnlockCheck(PlusUnlockState.Pending, owned = false), check)
    }

    @Test
    fun `without the purchase Google Play's price is offered and a refunded one is forgotten`() {
        val other = purchase(product = "something_else")
        val check = checkUnlock(PlayReply.OK, listOf(other), PlayReply.OK, "50,00 Kč")
        assertEquals(UnlockCheck(PlusUnlockState.Locked("50,00 Kč"), owned = false), check)
    }

    @Test
    fun `a product Google Play does not list is not offered`() {
        assertEquals(
            UnlockCheck(PlusUnlockState.NotOffered, owned = false),
            checkUnlock(PlayReply.OK, emptyList(), PlayReply.OK, price = null),
        )
        assertEquals(
            UnlockCheck(PlusUnlockState.NotOffered, owned = false),
            checkUnlock(PlayReply.OK, emptyList(), PlayReply.NOT_OFFERED, price = null),
        )
        assertEquals(
            UnlockCheck(PlusUnlockState.Unreachable, owned = false),
            checkUnlock(PlayReply.OK, emptyList(), PlayReply.TRANSIENT, price = null),
        )
    }

    @Test
    fun `failures keep the stored entitlement`() {
        assertEquals(
            UnlockCheck(PlusUnlockState.NotOffered, owned = null),
            checkUnlock(PlayReply.NOT_OFFERED, emptyList(), productReply = null, price = null),
        )
        assertEquals(
            UnlockCheck(PlusUnlockState.Unreachable, owned = null),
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

    @Test
    fun `a purchase with a wrong signature is no purchase`() {
        val forged = purchase(acknowledged = false).copy(genuine = false)
        assertEquals(PlusUnlockState.Locked("249,00 Kč"), checkUnlock(PlayReply.OK, listOf(forged), PlayReply.OK, "249,00 Kč").state)
        assertEquals(emptyList<PlayPurchase>(), toAcknowledge(listOf(forged)))
    }

    @Test
    fun `an owner keeps Plus for 3 days after Google Play stops listing the purchase`() {
        val day = 24 * 60 * 60 * 1000L
        val owner = Entitlement(unlocked = true)
        assertEquals(owner, owner.after(owned = null, now = 0))
        val missing = owner.after(owned = false, now = 10 * day)
        assertEquals(Entitlement(unlocked = true, missingAt = 10 * day), missing)
        assertEquals(PlusNotice.MISSING, missing.notice)
        val third = missing.after(owned = false, now = 11 * day).after(owned = false, now = 12 * day)
        assertEquals(PlusNotice.MISSING, third.notice)
        assertTrue(third.after(owned = false, now = 13 * day - 1).unlocked)
        // Listed again: as if nothing had happened.
        assertEquals(owner, third.after(owned = true, now = 13 * day))
        val lost = third.after(owned = false, now = 13 * day)
        assertEquals(Entitlement(unlocked = false, lost = true), lost)
        assertEquals(PlusNotice.LOST, lost.notice)
        assertEquals(owner, lost.after(owned = true, now = 14 * day))
    }

    @Test
    fun `a clock that jumps neither takes Plus away nor prolongs the days for ever`() {
        val day = 24 * 60 * 60 * 1000L
        // Started with a flat battery and the date of 1970, then the network told the right one.
        val jumped = Entitlement(unlocked = true).after(owned = false, now = 0).after(owned = false, now = 20_000 * day)
        assertTrue(jumped.unlocked)
        assertEquals(day, jumped.missingFor)
        // Moved back: the days so far stay and go on from the new time.
        val back = jumped.after(owned = false, now = 19_000 * day)
        assertEquals(day to 19_000 * day, back.missingFor to back.missingAt)
        assertFalse(back.after(owned = false, now = 19_001 * day).after(owned = false, now = 19_002 * day).unlocked)
    }

    @Test
    fun `who never had Plus is told nothing`() {
        val stranger = Entitlement(unlocked = false)
        assertEquals(stranger, stranger.after(owned = false, now = 5))
        assertNull(stranger.notice)
        assertNull(Entitlement(unlocked = true).notice)
    }

    @Test
    fun `the advice depends on where the copy comes from`() {
        assertEquals(CopySource.GOOGLE_PLAY, copySource("com.android.vending", hasPlayStore = true))
        assertEquals(CopySource.ELSEWHERE, copySource(null, hasPlayStore = true))
        assertEquals(CopySource.ELSEWHERE, copySource("com.android.packageinstaller", hasPlayStore = true))
        assertEquals(CopySource.NO_PLAY_STORE, copySource("com.android.packageinstaller", hasPlayStore = false))
    }
}
