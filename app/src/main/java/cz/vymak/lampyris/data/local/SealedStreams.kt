package cz.vymak.lampyris.data.local

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * Authenticated encryption of streams of any length without holding them in memory: AES-256/GCM in chunks of 64 KiB.
 * The nonce of a chunk is a random prefix of the stream, the number of the chunk and a mark of the last one, so chunks
 * cannot be reordered, repeated, left out or cut off at the end without the reader noticing.
 *
 * Layout: prefix (7) | chunk* where a chunk is its ciphertext + tag (16). A key must be used for one stream only, or
 * for few of them (the prefix is random).
 */

/** The data was damaged, cut off, or sealed with another key. */
internal class SealedDataException(message: String, cause: Throwable? = null) : IOException(message, cause)

private const val CHUNK_BYTES = 64 * 1024
private const val TAG_BYTES = 16
private const val PREFIX_BYTES = 7
private const val TRANSFORMATION = "AES/GCM/NoPadding"

private class ChunkCipher(key: ByteArray, private val prefix: ByteArray, private val context: ByteArray) {
    private val secret = SecretKeySpec(key, "AES")
    private val cipher = Cipher.getInstance(TRANSFORMATION)
    private var number = 0

    fun next(mode: Int, data: ByteArray, length: Int, last: Boolean): ByteArray {
        if (number < 0) throw IOException("stream too long")
        val nonce = ByteBuffer.allocate(PREFIX_BYTES + Int.SIZE_BYTES + 1).put(prefix).putInt(number).put(if (last) 1 else 0).array()
        number++
        cipher.init(mode, secret, GCMParameterSpec(TAG_BYTES * 8, nonce))
        cipher.updateAAD(context)
        return cipher.doFinal(data, 0, length)
    }
}

/**
 * Seals everything written to it into [out]. Only [finish] makes the result complete: a stream closed without it (after
 * an error) cannot be opened, so a half-written file is never mistaken for a whole one. [context] is authenticated, not
 * stored: the reader must know it.
 */
internal class SealingOutputStream(
    private val out: OutputStream,
    key: ByteArray,
    context: ByteArray = ByteArray(0),
) : OutputStream() {

    private val chunks: ChunkCipher
    private val buffer = ByteArray(CHUNK_BYTES)
    private var filled = 0
    private var finished = false

    init {
        val prefix = ByteArray(PREFIX_BYTES).also(SecureRandom()::nextBytes)
        out.write(prefix)
        chunks = ChunkCipher(key, prefix, context)
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        check(!finished) { "already finished" }
        var from = off
        var left = len
        while (left > 0) {
            // A full buffer is written only when more follows: the last chunk must be marked as such.
            if (filled == CHUNK_BYTES) writeChunk(last = false)
            val count = minOf(left, CHUNK_BYTES - filled)
            System.arraycopy(b, from, buffer, filled, count)
            filled += count
            from += count
            left -= count
        }
    }

    /** Writes the last chunk. Does not close the underlying stream. */
    fun finish() {
        if (finished) return
        writeChunk(last = true)
        finished = true
        out.flush()
    }

    private fun writeChunk(last: Boolean) {
        out.write(chunks.next(Cipher.ENCRYPT_MODE, buffer, filled, last))
        filled = 0
    }

    override fun flush() = out.flush()

    override fun close() = out.close()
}

/** Opens what [SealingOutputStream] wrote. Gives out only authenticated bytes, else throws [SealedDataException]. */
internal class OpeningInputStream(
    private val input: InputStream,
    key: ByteArray,
    context: ByteArray = ByteArray(0),
) : InputStream() {

    private val chunks: ChunkCipher
    private val sealed = ByteArray(CHUNK_BYTES + TAG_BYTES)

    /** The byte read ahead to find out whether another chunk follows, -1 at the end. */
    private var ahead: Int
    private var opened = ByteArray(0)
    private var position = 0
    private var last = false

    init {
        val prefix = ByteArray(PREFIX_BYTES)
        if (input.readFully(prefix, 0) < PREFIX_BYTES) throw SealedDataException("truncated")
        chunks = ChunkCipher(key, prefix, context)
        ahead = input.read()
    }

    /**
     * Opens the first chunk without giving anything out. When that works, the key is the right one, so whatever fails
     * later is damage. Throws [SealedDataException] when it does not.
     */
    fun openFirst() {
        fill()
    }

    override fun read(): Int {
        if (!fill()) return -1
        return opened[position++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val count = minOf(len, opened.size - position)
        System.arraycopy(opened, position, b, off, count)
        position += count
        return count
    }

    /** True when there is an unread byte. */
    private fun fill(): Boolean {
        while (position == opened.size) {
            if (last) return false
            if (ahead < 0) throw SealedDataException("truncated")
            sealed[0] = ahead.toByte()
            val length = 1 + input.readFully(sealed, 1)
            ahead = if (length == sealed.size) input.read() else -1
            last = ahead < 0
            opened = try {
                chunks.next(Cipher.DECRYPT_MODE, sealed, length, last)
            } catch (e: GeneralSecurityException) {
                throw SealedDataException("damaged data or another key", e)
            }
            position = 0
        }
        return true
    }

    override fun close() = input.close()
}

/** Fills [buffer] from [from] on as far as the stream goes; returns the number of bytes read. */
private fun InputStream.readFully(buffer: ByteArray, from: Int): Int {
    var total = 0
    while (from + total < buffer.size) {
        val count = read(buffer, from + total, buffer.size - from - total)
        if (count < 0) break
        total += count
    }
    return total
}
