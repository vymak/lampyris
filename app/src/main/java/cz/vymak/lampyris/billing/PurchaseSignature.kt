package cz.vymak.lampyris.billing

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * The app's public key from Play Console (Monetize with Play → Monetization setup → Licensing), base64. It is no secret.
 * Empty: signatures are not checked, which is how it was before (SECURITY_AUDIT AND-02). A wrong key would lock every
 * buyer out, so set it only together with the purchase test of playstore/README.md, section 5.
 */
internal const val PLAY_PUBLIC_KEY = ""

/** Whether Google Play signed a purchase. Stops tools that pretend to be Google Play, not a changed copy of the app. */
internal object PurchaseSignature {

    /** True for a genuine purchase and also without a [publicKey] to check it with. */
    fun isGenuine(publicKey: String, json: String, signature: String): Boolean {
        if (publicKey.isEmpty()) return true
        return try {
            val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)))
            Signature.getInstance("SHA1withRSA").run {
                initVerify(key)
                update(json.toByteArray())
                verify(Base64.getDecoder().decode(signature))
            }
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            // No base64.
            false
        }
    }
}
