package cz.vymak.lampyris.data.local

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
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
 * The backup file of the offline mode: all records and attachments, encrypted with a key derived from the user's
 * password (PBKDF2-HMAC-SHA256). It does not depend on the phone, so it can be restored on another one. Without the
 * password nobody can read it, not even the author of the app.
 *
 * Version 2: magic (16) | version (1) | iterations (4) | salt (16) | sealed stream ([SealingOutputStream], the header is its
 * context). Inside is a ZIP: `records.json` first, then the attachments as `files/<name>`, still sealed with their own
 * keys (which are in the records). It is written and read as a stream, whatever its size.
 *
 * Version 1 (only read): the same header, then IV (12) and one AES-256/GCM message with the records as compressed JSON.
 */
internal object BackupFile {

    const val MIN_PASSWORD_LENGTH = 8
    const val MIME_TYPE = "application/octet-stream"
    const val EXTENSION = "lampyris"

    private const val MAX_RECORDS_BYTES = 1024L * 1024 * 1024

    /** Version 1 had no attachments: a backup of 100 000 transactions has a few MB. */
    private const val MAX_VERSION_1_BYTES = 200L * 1024 * 1024
    private const val VERSION: Byte = 2
    private const val ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val VERSION_1_IV_BYTES = 12
    private const val RECORDS_ENTRY = "records.json"
    private const val FILES_PREFIX = "files/"
    private val MAGIC = "LAMPYRIS-BACKUP\n".toByteArray(Charsets.US_ASCII)
    private val HEADER_BYTES = MAGIC.size + 1 + Int.SIZE_BYTES + SALT_BYTES

    private val json = Json { ignoreUnknownKeys = true }

    /** @param missing attachments whose file was already gone or damaged when the backup was made. */
    @Serializable
    private data class Content(val records: List<Entry>, val missing: List<String> = emptyList())

    @Serializable
    private data class Entry(val kind: String, val id: String, val data: String)

    /** Receives the content of a backup while it is read; nothing is certain before [read] has returned. */
    interface Reader {
        /** Called once, first. */
        suspend fun records(records: List<StoredRecord>)

        /** Called for every attachment, in any order. [content] is valid only during the call. */
        suspend fun file(name: String, content: InputStream)
    }

    /** The first bytes of a file say whether it is a backup (of any version). */
    fun isBackup(input: InputStream): Boolean = input.readUpTo(MAGIC.size).contentEquals(MAGIC)

    /** Writes a backup of [records] and the attachments [files], whose sealed content [open] gives (null = missing). */
    suspend fun write(
        out: OutputStream,
        password: String,
        records: List<StoredRecord>,
        files: List<String> = emptyList(),
        open: (name: String) -> InputStream? = { null },
        iterations: Int = ITERATIONS,
    ) {
        require(password.length >= MIN_PASSWORD_LENGTH) { "password too short" }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES).put(MAGIC).put(VERSION).putInt(iterations).put(salt).array()
        out.write(header)
        val sealing = SealingOutputStream(out, keyOf(password, salt, iterations), context = header)
        val missing = files.filter { name -> open(name).also { it?.close() } == null }
        // Not closed on an error: only finish() makes the file complete.
        val zip = ZipOutputStream(sealing)
        zip.putNextEntry(ZipEntry(RECORDS_ENTRY))
        val content = Content(records.map { Entry(it.kind, it.id, it.json) }, missing)
        zip.write(json.encodeToString(content).toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        // Encrypted content cannot be compressed.
        zip.setLevel(Deflater.NO_COMPRESSION)
        for (name in files) {
            if (name in missing) continue
            zip.putNextEntry(ZipEntry(FILES_PREFIX + name))
            (open(name) ?: throw IOException("an attachment disappeared")).use { it.copyTo(zip) }
            zip.closeEntry()
        }
        zip.finish()
        sealing.finish()
    }

    /**
     * Reads a whole backup into [reader]. Returns the names of the attachments the backup says it does not have. Throws
     * [BackupException]; then nothing that [reader] got may be used.
     */
    suspend fun read(input: InputStream, password: String, reader: Reader): Set<String> {
        val header = input.readUpTo(HEADER_BYTES)
        if (header.size < MAGIC.size + 1 || !header.copyOf(MAGIC.size).contentEquals(MAGIC)) {
            throw BackupException(BackupException.Reason.NOT_A_BACKUP)
        }
        val version = header[MAGIC.size]
        if (version > VERSION) throw BackupException(BackupException.Reason.TOO_NEW)
        if (header.size < HEADER_BYTES) throw damaged()
        val buffer = ByteBuffer.wrap(header, MAGIC.size + 1, HEADER_BYTES - MAGIC.size - 1)
        val iterations = buffer.getInt()
        // A damaged header must not keep the phone busy for hours.
        if (iterations !in 1..10_000_000) throw damaged()
        val salt = ByteArray(SALT_BYTES).also { buffer.get(it) }
        return try {
            val key = keyOf(password, salt, iterations)
            if (version < 2) {
                reader.records(readVersion1(input, header, key))
                emptySet()
            } else {
                readArchive(OpeningInputStream(input, key, context = header), reader)
            }
        } catch (e: SealedDataException) {
            throw damaged(e)
        } catch (e: ZipException) {
            throw damaged(e)
        } catch (e: GeneralSecurityException) {
            throw damaged(e)
        } catch (e: SerializationException) {
            throw damaged(e)
        }
    }

    private suspend fun readArchive(opened: InputStream, reader: Reader): Set<String> {
        val zip = ZipInputStream(opened)
        if (zip.nextEntry?.name != RECORDS_ENTRY) throw damaged()
        val content = json.decodeFromString<Content>(String(zip.readAtMost(MAX_RECORDS_BYTES), Charsets.UTF_8))
        reader.records(content.records.map { StoredRecord(it.kind, it.id, it.data) })
        while (true) {
            val name = (zip.nextEntry ?: break).name.removePrefix(FILES_PREFIX)
            if (!LocalFiles.isName(name)) throw damaged()
            reader.file(name, zip)
        }
        // The ZIP ends before the stream does: only its very end proves that nothing was cut off.
        val rest = ByteArray(8 * 1024)
        while (opened.read(rest) >= 0) Unit
        return content.missing.toSet()
    }

    private fun readVersion1(input: InputStream, header: ByteArray, key: ByteArray): List<StoredRecord> {
        val iv = input.readUpTo(VERSION_1_IV_BYTES)
        if (iv.size < VERSION_1_IV_BYTES) throw damaged()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(header + iv)
        val packed = cipher.doFinal(input.readAtMost(MAX_VERSION_1_BYTES))
        val content = try {
            GZIPInputStream(ByteArrayInputStream(packed)).use { it.readAtMost(MAX_RECORDS_BYTES) }
        } catch (e: IOException) {
            throw damaged(e)
        }
        return json.decodeFromString<Content>(String(content, Charsets.UTF_8)).records
            .map { StoredRecord(it.kind, it.id, it.data) }
    }

    private fun damaged(cause: Throwable? = null) =
        BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, cause)

    private fun keyOf(password: String, salt: ByteArray, iterations: Int): ByteArray {
        // The same password typed on another keyboard: "ř" may come as one character or as "r" with a caron.
        val chars = Normalizer.normalize(password, Normalizer.Form.NFC).toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, RecordCipher.KEY_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}

/** Reads the stream to its end; more than [limit] bytes is an [IOException]. */
internal fun InputStream.readAtMost(limit: Long): ByteArray {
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

/** The next [count] bytes, fewer at the end of the stream. */
private fun InputStream.readUpTo(count: Int): ByteArray {
    val buffer = ByteArray(count)
    var total = 0
    while (total < count) {
        val read = read(buffer, total, count - total)
        if (read < 0) break
        total += read
    }
    return buffer.copyOf(total)
}
