package cz.vymak.lampyris.data.local

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256/GCM of single records with the data key. The kind and the id are authenticated with the content, so a record
 * cannot be passed off as another one. Stored form: IV (12 bytes) || ciphertext + tag.
 */
internal class RecordCipher(key: ByteArray, private val random: SecureRandom = SecureRandom()) {

    private val secret = SecretKeySpec(key, "AES")

    init {
        require(key.size == KEY_BYTES) { "unexpected key size" }
    }

    fun encrypt(record: StoredRecord): ByteArray {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad(record.kind, record.id))
        return iv + cipher.doFinal(record.json.toByteArray(Charsets.UTF_8))
    }

    fun decrypt(kind: String, id: String, data: ByteArray): StoredRecord {
        if (data.size <= IV_BYTES) throw UnreadableStoreException("truncated record")
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
            cipher.updateAAD(aad(kind, id))
            val json = String(cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES), Charsets.UTF_8)
            return StoredRecord(kind, id, json)
        } catch (e: GeneralSecurityException) {
            throw UnreadableStoreException("record cannot be decrypted", e)
        }
    }

    private fun aad(kind: String, id: String): ByteArray = "$kind/$id".toByteArray(Charsets.UTF_8)

    companion object {
        const val KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        fun newKey(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)
    }
}
