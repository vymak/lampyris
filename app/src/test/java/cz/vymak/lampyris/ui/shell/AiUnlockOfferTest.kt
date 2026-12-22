package cz.vymak.lampyris.ui.shell

import cz.vymak.lampyris.billing.AiUnlockState
import cz.vymak.lampyris.domain.ConnectionMode
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AiUnlockOfferTest {

    private val locked = AiUnlockState.Locked("50,00 Kč")

    @Test
    fun `offered once after connecting to an own server while Google Play sells the unlock`() {
        assertTrue(shouldOfferAiUnlock(ConnectionMode.SERVER, locked, unlocked = false, offerShown = false))
    }

    @Test
    fun `not in the demo, offline, before connecting or while the settings are not read`() {
        assertFalse(shouldOfferAiUnlock(ConnectionMode.DEMO, locked, unlocked = false, offerShown = false))
        assertFalse(shouldOfferAiUnlock(ConnectionMode.LOCAL, locked, unlocked = false, offerShown = false))
        assertFalse(shouldOfferAiUnlock(ConnectionMode.NONE, locked, unlocked = false, offerShown = false))
        assertFalse(shouldOfferAiUnlock(null, locked, unlocked = false, offerShown = false))
    }

    @Test
    fun `not when shown before, already unlocked, or not known yet`() {
        assertFalse(shouldOfferAiUnlock(ConnectionMode.SERVER, locked, unlocked = false, offerShown = true))
        assertFalse(shouldOfferAiUnlock(ConnectionMode.SERVER, locked, unlocked = false, offerShown = null))
        assertFalse(shouldOfferAiUnlock(ConnectionMode.SERVER, locked, unlocked = true, offerShown = false))
        assertFalse(shouldOfferAiUnlock(ConnectionMode.SERVER, locked, unlocked = null, offerShown = false))
    }

    @Test
    fun `not when Google Play does not sell it now`() {
        for (state in listOf(
            AiUnlockState.Checking,
            AiUnlockState.Unlocked,
            AiUnlockState.Pending,
            AiUnlockState.NotOffered,
            AiUnlockState.Unreachable,
        )) {
            assertFalse(shouldOfferAiUnlock(ConnectionMode.SERVER, state, unlocked = false, offerShown = false), "$state")
        }
    }
}
