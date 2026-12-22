package cz.vymak.lampyris.data.local

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

class SealedStreamsTest {

    private val key = RecordCipher.newKey()
    private val context = "backup".toByteArray()

    private fun seal(content: ByteArray, finish: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        val sealing = SealingOutputStream(out, key, context)
        // In uneven pieces, across the borders of the chunks.
        var from = 0
        while (from < content.size) {
            val count = minOf(10_007, content.size - from)
            sealing.write(content, from, count)
            from += count
        }
        if (finish) sealing.finish()
        sealing.close()
        return out.toByteArray()
    }

    private fun open(sealed: ByteArray, key: ByteArray = this.key, context: ByteArray = this.context): ByteArray =
        OpeningInputStream(sealed.inputStream(), key, context).readBytes()

    private fun assertRefused(sealed: ByteArray, key: ByteArray = this.key, context: ByteArray = this.context) {
        assertThrows(SealedDataException::class.java) { open(sealed, key, context) }
    }

    @Test
    fun `any length comes back, also at the borders of the chunks`() {
        val chunk = 64 * 1024
        for (size in listOf(0, 1, chunk - 1, chunk, chunk + 1, 2 * chunk, 3 * chunk + 5)) {
            val content = ByteArray(size) { (it * 7).toByte() }
            assertArrayEquals(content, open(seal(content)), "size $size")
        }
    }

    @Test
    fun `whatever was changed, cut off, moved or left unfinished is refused`() {
        val chunk = 64 * 1024 + 16
        val sealed = seal(ByteArray(3 * 64 * 1024 + 5) { it.toByte() })
        assertRefused(sealed, key = RecordCipher.newKey())
        assertRefused(sealed, context = "other".toByteArray())
        for (position in listOf(0, 7, chunk, sealed.size - 1)) {
            assertRefused(sealed.copyOf().also { it[position] = (it[position] + 1).toByte() })
        }
        // At the border of a chunk the rest still looks whole; in the middle of one and in the prefix too.
        for (size in listOf(0, 3, 7, 7 + chunk, 7 + 2 * chunk, 7 + 3 * chunk, sealed.size - 1)) assertRefused(sealed.copyOf(size))
        val prefix = sealed.copyOfRange(0, 7)
        val first = sealed.copyOfRange(7, 7 + chunk)
        val second = sealed.copyOfRange(7 + chunk, 7 + 2 * chunk)
        val rest = sealed.copyOfRange(7 + 2 * chunk, sealed.size)
        assertRefused(prefix + second + first + rest)
        assertRefused(prefix + first + rest)
        assertRefused(sealed + 0)
        assertRefused(seal(ByteArray(200_000), finish = false))
    }
}
