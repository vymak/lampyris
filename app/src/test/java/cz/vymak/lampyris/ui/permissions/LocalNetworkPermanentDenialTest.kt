package cz.vymak.lampyris.ui.permissions

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** When does a denied local network request mean "Android will not ask again"? */
class LocalNetworkPermanentDenialTest {

    @Test
    fun `a dialog dismissed without an answer is not a permanent denial`() {
        // First request, the user swipes back: no rationale before or after, and it took a while.
        assertFalse(isPermanentDenial(granted = false, rationaleBefore = false, rationaleAfter = false, elapsedMs = 2_000))
    }

    @Test
    fun `a first denial shows the rationale next time, so Android still asks`() {
        assertFalse(isPermanentDenial(granted = false, rationaleBefore = false, rationaleAfter = true, elapsedMs = 2_000))
    }

    @Test
    fun `a second denial is permanent`() {
        assertTrue(isPermanentDenial(granted = false, rationaleBefore = true, rationaleAfter = false, elapsedMs = 2_000))
    }

    @Test
    fun `an answer without a dialog is permanent`() {
        assertTrue(isPermanentDenial(granted = false, rationaleBefore = false, rationaleAfter = false, elapsedMs = 120))
        // Unknown state before (e.g. restored without it) and no timing: not claimed.
        assertFalse(isPermanentDenial(granted = false, rationaleBefore = null, rationaleAfter = false, elapsedMs = null))
    }

    @Test
    fun `a grant is never a denial`() {
        assertFalse(isPermanentDenial(granted = true, rationaleBefore = true, rationaleAfter = false, elapsedMs = 50))
    }
}
