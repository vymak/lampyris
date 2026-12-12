package cz.vymak.lampyris.data.attachments

import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File

/** Downloads are capped: a response without an end must not fill the device. */
class SizeLimitedInputStreamTest {

    private fun bytes(size: Int) = ByteArray(size) { (it % 251).toByte() }

    @Test
    fun `a body up to the limit is read whole`() = runBlocking<Unit> {
        val data = bytes(1000)
        val out = ByteArrayOutputStream()
        assertEquals(1000L, copyCancellable(data.inputStream().limitedTo(1000), out))
        assertArrayEquals(data, out.toByteArray())
    }

    @Test
    fun `one byte more is a server error, not a network error`() {
        // ApiErrors.call reports an IOException as "no connection"; this must stay what it is.
        val error: Throwable = assertThrows(FireflyException.Server::class.java) {
            runBlocking { copyCancellable(bytes(1001).inputStream().limitedTo(1000), ByteArrayOutputStream()) }
        }
        assertFalse(error is java.io.IOException)
    }

    @Test
    fun `single bytes and skipped bytes count too`() {
        val stream = bytes(10).inputStream().limitedTo(4)
        stream.read()
        assertEquals(3L, stream.skip(3))
        assertFalse(stream.markSupported())
        assertThrows(FireflyException.Server::class.java) { stream.read() }
    }

    @Test
    fun `a refused download leaves no file behind`(@TempDir dir: File) {
        val target = File(dir, "attachment.pdf")
        assertThrows(FireflyException.Server::class.java) {
            runBlocking {
                writeAtomically(target) { output -> copyCancellable(bytes(5000).inputStream().limitedTo(4096), output) }
            }
        }
        assertFalse(target.exists())
        assertTrue(dir.listFiles().orEmpty().isEmpty(), "the partial file is removed")
    }
}
