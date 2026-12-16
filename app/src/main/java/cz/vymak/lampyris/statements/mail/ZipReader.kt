package cz.vymak.lampyris.statements.mail

import cz.vymak.lampyris.statements.StatementParser
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class ZipError { NOT_ZIP, PASSWORD_REQUIRED, PASSWORD_WRONG, UNSUPPORTED, CORRUPT, TOO_LARGE }

class ZipReadException(val error: ZipError) : Exception(error.name)

/** A file of an archive: its [data], or the [error] that kept it from being read. */
class ZipFileEntry(val name: String, val data: ByteArray?, val error: ZipError?)

/**
 * Reads ZIP attachments of bank e-mails in memory, including the two kinds of password protection banks use and
 * java.util.zip does not know: traditional PKWARE encryption ("ZipCrypto") and WinZip AES (AE-1/AE-2, 128 to 256 bit).
 * Every entry is size-capped while it is inflated (a ZIP bomb stops at the cap).
 */
internal object ZipReader {

    private const val MAX_ENTRY_BYTES = 10 * 1024 * 1024
    private const val MAX_ENTRIES = 50
    private const val MAX_TOTAL_BYTES = 30 * 1024 * 1024
    private const val SIG_END = 0x06054b50
    private const val SIG_CENTRAL = 0x02014b50
    private const val SIG_LOCAL = 0x04034b50
    private const val END_SIZE = 22
    private const val METHOD_STORED = 0
    private const val METHOD_DEFLATED = 8
    private const val METHOD_AES = 99
    private const val AES_EXTRA = 0x9901
    private const val AES_MAC_SIZE = 10
    private const val AES_BLOCK = 16
    private const val FLAG_ENCRYPTED = 0x01
    private const val FLAG_DESCRIPTOR = 0x08
    private const val FLAG_STRONG = 0x40
    private const val FLAG_UTF8 = 0x0800

    private val CRC_TABLE = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) 0xedb88320.toInt() xor (c ushr 1) else c ushr 1 }
        c
    }

    private class Aes(val version: Int, val strength: Int, val method: Int)

    private class Entry(
        val name: String,
        val flags: Int,
        val method: Int,
        val modTime: Int,
        val crc: Int,
        val compressedSize: Long,
        val size: Long,
        val localOffset: Long,
        val aes: Aes?,
    ) {
        fun has(flag: Int) = flags and flag != 0
    }

    /** Whether [bytes] start like a ZIP archive. */
    fun looksLikeZip(bytes: ByteArray): Boolean = bytes.size >= 4 && bytes[0] == 'P'.code.toByte() &&
        bytes[1] == 'K'.code.toByte() && (bytes[2].toInt() == 3 && bytes[3].toInt() == 4 || bytes[2].toInt() == 5 && bytes[3].toInt() == 6)

    /**
     * The files of the archive whose name is [wanted], the others are not even unpacked. Everything together is capped
     * too: what is over the limits comes back as [ZipError.TOO_LARGE]. Throws [ZipReadException] when [bytes] is no readable
     * archive.
     */
    fun read(
        bytes: ByteArray,
        password: String? = null,
        maxEntryBytes: Int = MAX_ENTRY_BYTES,
        wanted: (name: String) -> Boolean = { true },
    ): List<ZipFileEntry> {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var left = MAX_TOTAL_BYTES
        return readDirectory(buffer).filter { !it.name.endsWith('/') && wanted(it.name) }.mapIndexed { index, entry ->
            try {
                if (index >= MAX_ENTRIES) throw ZipReadException(ZipError.TOO_LARGE)
                val data = readEntry(buffer, entry, password?.takeIf { it.isNotEmpty() }, minOf(maxEntryBytes, left))
                left -= data.size
                ZipFileEntry(entry.name, data, null)
            } catch (e: ZipReadException) {
                ZipFileEntry(entry.name, null, e.error)
            } catch (e: GeneralSecurityException) {
                ZipFileEntry(entry.name, null, ZipError.UNSUPPORTED)
            }
        }
    }

    private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 0xffff

    private fun ByteBuffer.u32(at: Int) = getInt(at).toLong() and 0xffffffffL

    private fun ByteBuffer.bytes(from: Int, size: Int): ByteArray = array().copyOfRange(from, from + size)

    private fun nameOf(bytes: ByteArray, utf8: Boolean): String =
        if (utf8) {
            String(bytes, Charsets.UTF_8)
        } else {
            StatementParser.utf8OrNull(bytes) ?: String(bytes, Charset.forName(StatementParser.WINDOWS_1250_NAME))
        }

    private fun readDirectory(zip: ByteBuffer): List<Entry> {
        val length = zip.capacity()
        val end = (length - END_SIZE downTo maxOf(0, length - END_SIZE - 0xffff)).firstOrNull { zip.getInt(it) == SIG_END }
            ?: throw ZipReadException(ZipError.NOT_ZIP)
        val count = zip.u16(end + 10)
        val start = zip.u32(end + 16)
        // ZIP64
        if (count == 0xffff || start == 0xffffffffL) throw ZipReadException(ZipError.UNSUPPORTED)
        val entries = mutableListOf<Entry>()
        var at = start
        repeat(count) {
            if (at + 46 > length || zip.getInt(at.toInt()) != SIG_CENTRAL) throw ZipReadException(ZipError.CORRUPT)
            val p = at.toInt()
            val nameLength = zip.u16(p + 28)
            val extraLength = zip.u16(p + 30)
            val extraStart = p + 46 + nameLength
            if (extraStart + extraLength > length) throw ZipReadException(ZipError.CORRUPT)
            val flags = zip.u16(p + 8)
            entries += Entry(
                name = nameOf(zip.bytes(p + 46, nameLength), flags and FLAG_UTF8 != 0),
                flags = flags,
                method = zip.u16(p + 10),
                modTime = zip.u16(p + 12),
                crc = zip.getInt(p + 16),
                compressedSize = zip.u32(p + 20),
                size = zip.u32(p + 24),
                localOffset = zip.u32(p + 42),
                aes = aesOf(zip, extraStart, extraStart + extraLength),
            )
            at += 46L + nameLength + extraLength + zip.u16(p + 32)
        }
        return entries
    }

    private fun aesOf(zip: ByteBuffer, from: Int, to: Int): Aes? {
        var at = from
        while (at + 4 <= to) {
            val size = zip.u16(at + 2)
            if (zip.u16(at) == AES_EXTRA && size >= 7 && at + 11 <= to) {
                return Aes(version = zip.u16(at + 4), strength = zip.get(at + 8).toInt(), method = zip.u16(at + 9))
            }
            at += 4 + size
        }
        return null
    }

    private fun dataOf(zip: ByteBuffer, entry: Entry): ByteArray {
        val p = entry.localOffset
        if (p + 30 > zip.capacity() || zip.getInt(p.toInt()) != SIG_LOCAL) throw ZipReadException(ZipError.CORRUPT)
        val start = p + 30 + zip.u16(p.toInt() + 26) + zip.u16(p.toInt() + 28)
        if (start + entry.compressedSize > zip.capacity()) throw ZipReadException(ZipError.CORRUPT)
        return zip.bytes(start.toInt(), entry.compressedSize.toInt())
    }

    private fun readEntry(zip: ByteBuffer, entry: Entry, password: String?, max: Int): ByteArray {
        if (entry.size > max) throw ZipReadException(ZipError.TOO_LARGE)
        var data = dataOf(zip, entry)
        var method = entry.method
        val encrypted = entry.has(FLAG_ENCRYPTED)
        if (encrypted) {
            if (password == null) throw ZipReadException(ZipError.PASSWORD_REQUIRED)
            when {
                method == METHOD_AES -> {
                    val aes = entry.aes ?: throw ZipReadException(ZipError.CORRUPT)
                    data = decryptAes(data, aes, password)
                    method = aes.method
                }
                entry.has(FLAG_STRONG) -> throw ZipReadException(ZipError.UNSUPPORTED)
                else -> data = decryptTraditional(data, entry, password)
            }
        }
        // ZipCrypto's check byte lets one wrong password in 256 through: damaged data there means a wrong password.
        val damaged = if (encrypted && entry.method != METHOD_AES) ZipError.PASSWORD_WRONG else ZipError.CORRUPT
        val out = when (method) {
            METHOD_STORED -> data
            METHOD_DEFLATED -> inflate(data, max, damaged)
            else -> throw ZipReadException(ZipError.UNSUPPORTED)
        }
        if (out.size > max) throw ZipReadException(ZipError.TOO_LARGE)
        // AE-2 stores no CRC: its HMAC protects the data.
        val hasCrc = entry.method != METHOD_AES || entry.aes?.version != 2
        if (hasCrc && CRC32().apply { update(out) }.value.toInt() != entry.crc) throw ZipReadException(damaged)
        return out
    }

    private fun inflate(data: ByteArray, max: Int, damaged: ZipError): ByteArray {
        val inflater = Inflater(true)
        try {
            // A raw stream needs one extra byte at its end.
            inflater.setInput(data + 0)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (!inflater.finished()) {
                val read = inflater.inflate(buffer)
                if (read == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw ZipReadException(damaged)
                if (out.size() + read > max) throw ZipReadException(ZipError.TOO_LARGE)
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        } catch (e: DataFormatException) {
            throw ZipReadException(damaged)
        } finally {
            inflater.end()
        }
    }

    // ---- Traditional PKWARE encryption ----

    private class TraditionalKeys(password: ByteArray) {
        private var k0 = 0x12345678
        private var k1 = 0x23456789
        private var k2 = 0x34567890

        init {
            password.forEach { update(it.toInt() and 0xff) }
        }

        private fun crc(value: Int, byte: Int) = CRC_TABLE[(value xor byte) and 0xff] xor (value ushr 8)

        private fun update(byte: Int) {
            k0 = crc(k0, byte)
            k1 = (k1 + (k0 and 0xff)) * 134775813 + 1
            k2 = crc(k2, k1 ushr 24)
        }

        fun decrypt(data: ByteArray): ByteArray = ByteArray(data.size) { i ->
            val t = (k2 or 2) and 0xffff
            val plain = (data[i].toInt() and 0xff) xor ((t * (t xor 1) ushr 8) and 0xff)
            update(plain)
            plain.toByte()
        }
    }

    private fun decryptTraditional(data: ByteArray, entry: Entry, password: String): ByteArray {
        if (data.size < 12) throw ZipReadException(ZipError.CORRUPT)
        val plain = TraditionalKeys(password.toByteArray(Charsets.UTF_8)).decrypt(data)
        // With a data descriptor the check byte is the high byte of the modification time.
        val check = if (entry.has(FLAG_DESCRIPTOR)) entry.modTime ushr 8 else entry.crc ushr 24
        if (plain[11] != check.toByte()) throw ZipReadException(ZipError.PASSWORD_WRONG)
        return plain.copyOfRange(12, plain.size)
    }

    // ---- WinZip AES ----

    private fun decryptAes(data: ByteArray, aes: Aes, password: String): ByteArray {
        if (aes.strength !in 1..3) throw ZipReadException(ZipError.UNSUPPORTED)
        val keySize = 8 + aes.strength * 8
        val saltSize = keySize / 2
        if (data.size < saltSize + 2 + AES_MAC_SIZE) throw ZipReadException(ZipError.CORRUPT)
        val salt = data.copyOfRange(0, saltSize)
        val verifier = data.copyOfRange(saltSize, saltSize + 2)
        val encrypted = data.copyOfRange(saltSize + 2, data.size - AES_MAC_SIZE)
        val expectedMac = data.copyOfRange(data.size - AES_MAC_SIZE, data.size)
        val derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, 1000, (keySize * 2 + 2) * 8)).encoded
        if (!MessageDigest.isEqual(derived.copyOfRange(keySize * 2, derived.size), verifier)) {
            throw ZipReadException(ZipError.PASSWORD_WRONG)
        }
        val mac = Mac.getInstance("HmacSHA1").run {
            init(SecretKeySpec(derived, keySize, keySize, "HmacSHA1"))
            doFinal(encrypted)
        }
        if (!MessageDigest.isEqual(mac.copyOf(AES_MAC_SIZE), expectedMac)) throw ZipReadException(ZipError.CORRUPT)
        return littleEndianCtr(SecretKeySpec(derived, 0, keySize, "AES"), encrypted)
    }

    /** WinZip counts the CTR blocks in little endian from 1, which the platform's AES/CTR cannot do. */
    private fun littleEndianCtr(key: SecretKeySpec, data: ByteArray): ByteArray {
        val blocks = (data.size + AES_BLOCK - 1) / AES_BLOCK
        val counters = ByteBuffer.allocate(blocks * AES_BLOCK).order(ByteOrder.LITTLE_ENDIAN)
        for (block in 0 until blocks) counters.putLong(block * AES_BLOCK, block + 1L)
        // ECB over the counters gives the key stream; no data is encrypted with it.
        @Suppress("GetInstance")
        val stream = Cipher.getInstance("AES/ECB/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key)
            doFinal(counters.array())
        }
        return ByteArray(data.size) { (data[it].toInt() xor stream[it].toInt()).toByte() }
    }
}
