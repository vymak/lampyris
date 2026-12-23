package cz.vymak.lampyris.data.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts short texts with a key that stays in this phone. */
interface TextCipher {
    fun encrypt(plain: String): String

    /** Returns null when the data cannot be decrypted (key deleted or invalidated, corrupted data). */
    fun decrypt(stored: String): String?

    /**
     * True only when it is certain that the key itself is lost and not that the Keystore fails for a moment: it works with
     * another key and not with this one.
     */
    fun isKeyBroken(): Boolean

    fun deleteKey()
}

/**
 * Encrypts the Personal Access Token with an AES-256/GCM key that never leaves the Android Keystore.
 * The stored form is Base64(IV || ciphertext+tag).
 */
class TokenCipher(private val keyAlias: String = KEY_ALIAS) : TextCipher {

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String? = try {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        if (bytes.size <= IV_LENGTH) {
            null
        } else {
            val key = existingKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_LENGTH))
            String(cipher.doFinal(bytes, IV_LENGTH, bytes.size - IV_LENGTH), Charsets.UTF_8)
        }
    } catch (e: Exception) {
        null
    }

    override fun isKeyBroken(): Boolean {
        if (runCatching { encrypt(PROBE) }.isSuccess) return false
        val other = TokenCipher("$keyAlias.test")
        return try {
            other.decrypt(other.encrypt(PROBE)) == PROBE
        } catch (e: Exception) {
            false
        } finally {
            other.deleteKey()
        }
    }

    override fun deleteKey() {
        runCatching { keyStore().deleteEntry(keyAlias) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun existingKey(): SecretKey? =
        (keyStore().getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.secretKey

    private fun getOrCreateKey(): SecretKey = existingKey() ?: KeyGenerator
        .getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        .apply {
            init(
                KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }
        .generateKey()

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "lampyris_token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_BITS = 128
        const val PROBE = "probe"
    }
}
