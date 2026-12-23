package cz.vymak.lampyris.billing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

class PurchaseSignatureTest {

    private val keys = newKeys()
    private val json = """{"orderId":"GPA.1","productId":"ai_features","purchaseState":0}"""

    private fun newKeys(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private fun KeyPair.publicText() = Base64.getEncoder().encodeToString(public.encoded)
    private fun KeyPair.sign(text: String): String = Signature.getInstance("SHA1withRSA").run {
        initSign(private)
        update(text.toByteArray())
        Base64.getEncoder().encodeToString(sign())
    }

    @Test
    fun `what Google Play signed is genuine, anything else is not`() {
        val signature = keys.sign(json)
        assertTrue(PurchaseSignature.isGenuine(keys.publicText(), json, signature))
        assertFalse(PurchaseSignature.isGenuine(keys.publicText(), json.replace("GPA.1", "GPA.2"), signature))
        assertFalse(PurchaseSignature.isGenuine(keys.publicText(), json, newKeys().sign(json)))
        for (nonsense in listOf("", "not base64 !", "AAAA")) {
            assertFalse(PurchaseSignature.isGenuine(keys.publicText(), json, nonsense), nonsense)
        }
        assertFalse(PurchaseSignature.isGenuine("AAAA", json, signature))
    }

    @Test
    fun `without a key nothing is checked`() = assertTrue(PurchaseSignature.isGenuine("", json, ""))

    /** One changed character is still a readable key and would lock every buyer out. */
    @Test
    fun `the key in the app is the one from Play Console and refuses what it did not sign`() {
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(PLAY_PUBLIC_KEY)))
        assertEquals(2048, (key as RSAPublicKey).modulus.bitLength())
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(PLAY_PUBLIC_KEY.toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("31818ef0c43e3eb80fb9dfde2eafec98f8d457744786e1d124af2e9eb0a1e4a5", fingerprint)
        assertFalse(PurchaseSignature.isGenuine(PLAY_PUBLIC_KEY, json, keys.sign(json)))
    }
}
