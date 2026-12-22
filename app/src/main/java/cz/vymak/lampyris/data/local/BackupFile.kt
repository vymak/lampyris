package cz.vymak.lampyris.data.local

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Why a backup file could not be read. */
class BackupException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason {
        /** Not a Lampyris backup at all. */
        NOT_A_BACKUP,

        /** Made by a newer version of the app. */
        TOO_NEW,

        /** Wrong password, or the file was damaged: the encryption cannot tell which. */
        WRONG_PASSWORD_OR_DAMAGED,

        /** The file could not be read or written. */
        FILE,
    }
}

/**
 * The backup file of the offline mode: all records as compressed JSON, encrypted with AES-256/GCM by a key derived from
 * the user's password (PBKDF2-HMAC-SHA256). It does not depend on the phone, so it can be restored on another one.
 * Without the password nobody can read it, not even the author of the app.
 *
 * Layout: magic (16) | version (1) | iterations (4) | salt (16) | IV (12) | ciphertext + tag. Everything before the
 * ciphertext is authenticated with it.
 */
internal object BackupFile {

    const val MIN_PASSWORD_LENGTH = 8
    const val MIME_TYPE = "application/octet-stream"
    const val EXTENSION = "lampyris"

    /** Larger files are refused before reading (a backup of 100 000 transactions has a few MB). */
    const val MAX_FILE_BYTES = 200L * 1024 * 1024

    private const val MAX_JSON_BYTES = 1024L * 1024 * 1024
    private const val VERSION: Byte = 1
    private const val ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private val MAGIC = "LAMPYRIS-BACKUP\n".toByteArray(Charsets.US_ASCII)
    private val HEADER_BYTES = MAGIC.size + 1 + Int.SIZE_BYTES + SALT_BYTES + IV_BYTES

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Content(val records: List<Entry>)

    @Serializable
    private data class Entry(val kind: String, val id: String, val data: String)

    fun write(records: List<StoredRecord>, password: String, iterations: Int = ITERATIONS): ByteArray {
        require(password.length >= MIN_PASSWORD_LENGTH) { "password too short" }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES).put(MAGIC).put(VERSION).putInt(iterations).put(salt).put(iv).array()
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, iterations, iv, header)
        val content = json.encodeToString(Content(records.map { Entry(it.kind, it.id, it.json) }))
        val packed = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(content.toByteArray(Charsets.UTF_8)) }
        }.toByteArray()
        return header + cipher.doFinal(packed)
    }

    /** Throws [BackupException]. */
    fun read(file: ByteArray, password: String): List<StoredRecord> {
        if (file.size < MAGIC.size + 1 || !file.copyOf(MAGIC.size).contentEquals(MAGIC)) {
            throw BackupException(BackupException.Reason.NOT_A_BACKUP)
        }
        val buffer = ByteBuffer.wrap(file, MAGIC.size, file.size - MAGIC.size)
        if (buffer.get() > VERSION) throw BackupException(BackupException.Reason.TOO_NEW)
        if (file.size <= HEADER_BYTES) throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED)
        val iterations = buffer.getInt()
        val salt = ByteArray(SALT_BYTES).also { buffer.get(it) }
        val iv = ByteArray(IV_BYTES).also { buffer.get(it) }
        // A damaged header must not keep the phone busy for hours.
        if (iterations !in 1..10_000_000) throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED)
        try {
            val cipher = cipher(Cipher.DECRYPT_MODE, password, salt, iterations, iv, file.copyOf(HEADER_BYTES))
            val packed = cipher.doFinal(file, HEADER_BYTES, file.size - HEADER_BYTES)
            val content = GZIPInputStream(ByteArrayInputStream(packed)).use { it.readAtMost(MAX_JSON_BYTES) }
            return json.decodeFromString<Content>(String(content, Charsets.UTF_8)).records
                .map { StoredRecord(it.kind, it.id, it.data) }
        } catch (e: AEADBadTagException) {
            throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, e)
        } catch (e: GeneralSecurityException) {
            throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, e)
        } catch (e: SerializationException) {
            throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, e)
        } catch (e: IOException) {
            throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, e)
        }
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, iterations: Int, iv: ByteArray, header: ByteArray): Cipher {
        // The same password typed on another keyboard: "ř" may come as one character or as "r" with a caron.
        val chars = Normalizer.normalize(password, Normalizer.Form.NFC).toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, RecordCipher.KEY_BYTES * 8)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
        return Cipher.getInstance(TRANSFORMATION).apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            updateAAD(header)
        }
    }
}

/** Reads the stream to its end; more than [limit] bytes is an [IOException]. */
internal fun java.io.InputStream.readAtMost(limit: Long): ByteArray {
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val count = read(chunk)
        if (count < 0) return out.toByteArray()
        total += count
        if (total > limit) throw IOException("too large")
        out.write(chunk, 0, count)
    }
}
