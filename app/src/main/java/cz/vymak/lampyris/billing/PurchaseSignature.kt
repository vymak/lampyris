package cz.vymak.lampyris.billing

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * The app's public key from Play Console (Monetize with Play → Monetization setup → Licensing), base64. It is no secret:
 * Google Play signs purchases with the private one, which only Google has. It has nothing to do with the key that signs
 * the app. A wrong key would lock every buyer out, so a change of it needs the purchase test of playstore/README.md,
 * section 5. Empty would mean that signatures are not checked.
 */
internal const val PLAY_PUBLIC_KEY =
    "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAyAPjX1JD8lRQ0xlf6yw0igxI0lUeFLI+6OaMrWyx/b01D2scfXHPOF6d" +
    "snXxe1EqHGyfWiatL+w2F+VklbHZplF/039paWiVr0Kuqzn5fy8MUORgDuc2qf0kIubckmRKVvD2fI9Aw2d6GLW0EtwH3jXIMwyn" +
    "bcIwUe7JI2QfukGblJ1+kLk2iV/HmTtmjTZG1zyiTPEpDCFS3P5BXNW/cYgCYgwXxIAazxJnqWbEEbuGJTPke3dU6VaFWyDe2Nyk" +
    "a0WPdbdhMYOm5MX0MkRYTmzk9LBJtUFOmjzW3Ipg7jFu2xg9xMRO+wV4jqMsSq2afEnjqV5ermVaWFm0F+9y0QIDAQAB"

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
