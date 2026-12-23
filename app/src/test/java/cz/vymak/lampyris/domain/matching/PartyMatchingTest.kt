package cz.vymak.lampyris.domain.matching

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PartyMatchingTest {

    @Test
    fun namesBecomeFoldedWords() {
        assertEquals("rohlik cz praha", simplifyParty("ROHLÍK.CZ, Praha"))
        assertEquals("mcdonalds", simplifyParty("McDonald's"))
        assertEquals("mcdonalds", simplifyParty("McDonald’s"))
        assertEquals("mcdonalds", simplifyParty("McDonald´s"))
        assertEquals("", simplifyParty(null))
        assertEquals("", simplifyParty(" – "))
    }

    @Test
    fun aPartyIsFoundInsideALongerText() {
        assertTrue(sameParty("Albert", "ALBERT ČR"))
        assertTrue(sameParty("McDonald's", "McDonalds 20300102 Praha 9 CZ"))
        assertTrue(sameParty("Pekárna U Mlýna", "pekarna u mlyna"))
        // Whole words only, and short names only as the whole text.
        assertFalse(sameParty("Albert", "Albertina"))
        assertFalse(sameParty("OMV", "OMV Praha"))
        assertTrue(sameParty("OMV", "omv"))
        assertFalse(sameParty("", ""))
        assertFalse(sameParty(null, "Albert"))
    }

    @Test
    fun theCashAccountIsKnownByTheNamesOfTheServerAndOfBothLanguages() {
        listOf("Cash account", "cash ACCOUNT", "(cash)", "(hotovost)", " (Hotovost) ").forEach { assertTrue(isCashAccountName(it), it) }
        listOf(null, "", "Cash", "Hotovost", "Cash account 2").forEach { assertFalse(isCashAccountName(it), "$it") }
    }
}
