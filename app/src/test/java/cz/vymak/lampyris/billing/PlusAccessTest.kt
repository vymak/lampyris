package cz.vymak.lampyris.billing

import cz.vymak.lampyris.domain.ConnectionMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlusAccessTest {

    @Test
    fun `the demo is open to everybody, own data only to an owner`() {
        for (mode in ConnectionMode.entries) {
            val expected = if (mode == ConnectionMode.DEMO) PlusAccess.DEMO else PlusAccess.LOCKED
            assertEquals(expected, plusAccess(unlocked = false, mode), "$mode")
        }
        assertEquals(PlusAccess.OWNED, plusAccess(unlocked = true, ConnectionMode.SERVER))
        assertEquals(PlusAccess.OWNED, plusAccess(unlocked = true, ConnectionMode.LOCAL))
        // No badge in the demo, not even for an owner.
        assertEquals(PlusAccess.DEMO, plusAccess(unlocked = true, ConnectionMode.DEMO))
    }

    @Test
    fun `only locked is not open`() {
        assertTrue(PlusAccess.OWNED.isOpen)
        assertTrue(PlusAccess.DEMO.isOpen)
        assertFalse(PlusAccess.LOCKED.isOpen)
    }
}
