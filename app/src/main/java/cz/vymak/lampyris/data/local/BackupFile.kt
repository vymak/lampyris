package cz.vymak.lampyris.data.local

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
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

        /** Wrong password, or the start of the file was damaged: the encryption cannot tell which. */
        WRONG_PASSWORD_OR_DAMAGED,

        /** Damaged or incomplete, whatever the password: asking for it again would not help. */
        DAMAGED,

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
 * context). Inside is a ZIP: `records.json` first (the records and the app part, see [LocalAppData]), then the
 * attachments as `files/<name>`, still sealed with their own keys (which are in the records). It is written and read as
 * a stream, whatever its size.
 *
 * Version 1 (only read): the same header, then IV (12) and one AES-256/GCM message with the records as compressed JSON.
 */
@OptIn(ExperimentalSerializationApi::class)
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

    /**
     * @param missing attachments whose file was already gone when the backup was made.
     * @param app what the app keeps about the data outside the ledger ([LocalAppData]).
     */
    @Serializable
    private data class Content(
        val records: List<Entry>,
        val missing: List<String> = emptyList(),
        val app: Map<String, String> = emptyMap(),
    )

    @Serializable
    private data class Entry(val kind: String, val id: String, val data: String)

    /** What a backup says besides the records and files. [missing]: attachments it does not have. */
    class Summary(val missing: Set<String> = emptySet(), val app: Map<String, String> = emptyMap())

    /** Receives the content of a backup while it is read; nothing is certain before [read] has returned. */
    interface Reader {
        /** Called once, first. */
        suspend fun records(records: List<StoredRecord>)

        /** Called for every attachment, in any order. [content] is valid only during the call. */
        suspend fun file(name: String, content: InputStream)
    }

    /** The first bytes of a file say whether it is a backup (of any version). */
    fun isBackup(input: InputStream): Boolean = input.readUpTo(MAGIC.size).contentEquals(MAGIC)

    /**
     * Writes a backup of [records], the [app] part and the attachments [files], whose sealed content [open] gives (null
     * = missing). [onProgress] gets the bytes of the attachments written so far. Returns how many of them are missing or
     * cannot be read: they do not stop the backup, or one bad file would prevent every other backup too.
     */
    suspend fun write(
        out: OutputStream,
        password: String,
        records: List<StoredRecord>,
        files: List<String> = emptyList(),
        open: (name: String) -> InputStream? = { null },
        app: Map<String, String> = emptyMap(),
        iterations: Int = ITERATIONS,
        onProgress: (Long) -> Unit = {},
    ): Int {
        require(password.length >= MIN_PASSWORD_LENGTH) { "password too short" }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES).put(MAGIC).put(VERSION).putInt(iterations).put(salt).array()
        out.write(header)
        val sealing = SealingOutputStream(out, keyOf(password, salt, iterations), context = header)
        val sourceOf = { name: String -> try { open(name) } catch (_: IOException) { null } }
        val missing = files.filterTo(HashSet()) { name -> sourceOf(name).also { it?.close() } == null }
        // Not closed on an error: only finish() makes the file complete.
        val zip = ZipOutputStream(sealing)
        zip.putNextEntry(ZipEntry(RECORDS_ENTRY))
        val content = Content(records.map { Entry(it.kind, it.id, it.json) }, missing.sorted(), app)
        json.encodeToStream(content, zip)
        zip.closeEntry()
        // Encrypted content cannot be compressed.
        zip.setLevel(Deflater.NO_COMPRESSION)
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        var unreadable = 0
        for (name in files) {
            if (name in missing) continue
            zip.putNextEntry(ZipEntry(FILES_PREFIX + name))
            // What is written of a file that cannot be read to its end counts as damaged after a restore, like here.
            val source = sourceOf(name)
            if (source == null) unreadable++
            source?.use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = try {
                        input.read(buffer)
                    } catch (_: IOException) {
                        unreadable++
                        break
                    }
                    if (count < 0) break
                    zip.write(buffer, 0, count)
                    written += count
                    onProgress(written)
                }
            }
            zip.closeEntry()
        }
        zip.finish()
        sealing.finish()
        return missing.size + unreadable
    }

    /**
     * Reads a whole backup into [reader], to the very end of [input]. Throws [BackupException], or IOException when
     * [input] fails; then nothing that [reader] got may be used.
     */
    suspend fun read(input: InputStream, password: String, reader: Reader): Summary {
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
                Summary()
            } else {
                readArchive(opened(input, key, header), reader)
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

    /** The sealed stream of version 2. Its first chunk tells a wrong password from damage found later. */
    private fun opened(input: InputStream, key: ByteArray, header: ByteArray): InputStream {
        val stream = OpeningInputStream(input, key, context = header)
        try {
            stream.openFirst()
        } catch (e: SealedDataException) {
            throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, e)
        }
        return stream
    }

    private suspend fun readArchive(opened: InputStream, reader: Reader): Summary {
        val zip = ZipInputStream(opened)
        if (zip.nextEntry?.name != RECORDS_ENTRY) throw damaged()
        val content = json.decodeFromStream<Content>(zip)
        reader.records(content.records.map { StoredRecord(it.kind, it.id, it.data) })
        while (true) {
            val name = (zip.nextEntry ?: break).name.removePrefix(FILES_PREFIX)
            if (!LocalFiles.isName(name)) throw damaged()
            reader.file(name, zip)
        }
        // The ZIP ends before the stream does: only its very end proves that nothing was cut off.
        val rest = ByteArray(8 * 1024)
        while (opened.read(rest) >= 0) Unit
        return Summary(content.missing.toSet(), content.app)
    }

    private fun readVersion1(input: InputStream, header: ByteArray, key: ByteArray): List<StoredRecord> {
        val iv = input.readUpTo(VERSION_1_IV_BYTES)
        if (iv.size < VERSION_1_IV_BYTES) throw damaged()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(header + iv)
        val sealed = input.readAtMost(MAX_VERSION_1_BYTES)
        val packed = try {
            cipher.doFinal(sealed)
        } catch (e: GeneralSecurityException) {
            throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED, e)
        }
        val content = try {
            GZIPInputStream(ByteArrayInputStream(packed)).use { it.readAtMost(MAX_RECORDS_BYTES) }
        } catch (e: IOException) {
            throw damaged(e)
        }
        return json.decodeFromString<Content>(String(content, Charsets.UTF_8)).records
            .map { StoredRecord(it.kind, it.id, it.data) }
    }

    private fun damaged(cause: Throwable? = null) = BackupException(BackupException.Reason.DAMAGED, cause)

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
internal fun InputStream.readUpTo(count: Int): ByteArray {
    val buffer = ByteArray(count)
    var total = 0
    while (total < count) {
        val read = read(buffer, total, count - total)
        if (read < 0) break
        total += read
    }
    return buffer.copyOf(total)
}
