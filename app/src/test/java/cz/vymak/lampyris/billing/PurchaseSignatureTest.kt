package cz.vymak.lampyris.billing

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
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
    fun `without a key nothing is checked, and a key in the app can be read`() {
        assertTrue(PurchaseSignature.isGenuine("", json, ""))
        // Guards against a typo: a broken key would lock every buyer out.
        if (PLAY_PUBLIC_KEY.isNotEmpty()) {
            val key = java.security.spec.X509EncodedKeySpec(Base64.getDecoder().decode(PLAY_PUBLIC_KEY))
            java.security.KeyFactory.getInstance("RSA").generatePublic(key)
        }
    }
}
