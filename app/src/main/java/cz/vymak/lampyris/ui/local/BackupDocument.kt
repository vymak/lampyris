package cz.vymak.lampyris.ui.local

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import cz.vymak.lampyris.data.local.LocalBackup
import cz.vymak.lampyris.data.local.abandonable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference

/** The file a backup is written to or read from: a document of another app. Every failure is an [IOException]. */
internal interface BackupDocument {
    fun openForReading(): InputStream

    /** Empties the document first. */
    fun openForWriting(): OutputStream

    /** Its size in bytes, or null when its app does not say. */
    fun size(): Long?

    /** False when it could not be deleted. */
    fun delete(): Boolean

    /** Nobody waits for the calls that still run: asks its app to end them. Does not wait for that. */
    fun giveUp() {}
}

/** A backup was not made. [fileLeft]: something that is no usable backup may lie at the chosen place. */
internal class BackupFailedException(val fileLeft: Boolean, cause: Throwable) : IOException(cause)

/** False when it is not known: never delete what may be somebody's file. */
private fun BackupDocument.isEmpty(): Boolean = try {
    openForReading().use { it.read() } < 0
} catch (_: IOException) {
    false
}

/**
 * Gives [use] the content of this document and its size. A cancelled caller does not wait for the document's app, which may be
 * a cloud drive without a connection; [use] must not wait either ([abandonable]). [onProgress] gets the read part, 0 to 1.
 */
internal suspend fun <T> BackupDocument.reading(
    onProgress: (Float) -> Unit = {},
    use: suspend (input: InputStream, size: Long?) -> T,
): T {
    val opened = AtomicReference<InputStream?>()
    try {
        val size = abandonable {
            val size = size()
            val input = openForReading()
            opened.set(input)
            if (!isActive) input.close() // opened too late
            size
        }
        return use(ProgressInputStream(checkNotNull(opened.get()).buffered(), size, onProgress), size)
    } catch (e: CancellationException) {
        giveUp()
        throw e
    } finally {
        // It may wait for the other app too. It also ends a read that still hangs, when the system lets it.
        opened.get()?.let { input -> CoroutineScope(Dispatchers.IO).launch { runCatching { input.close() } } }
    }
}

/** The user chose this place, but no backup will be written there: the file the system has made for it goes. */
internal fun BackupDocument.discardEmpty() {
    if (isEmpty()) delete()
}

/**
 * Writes a backup into this document with [write] and reads it back with [check] (which must throw when it could not be
 * restored): only then it counts. A failure leaves no file that looks like a backup: a document that was new is deleted
 * again, one that had a content before the user chose to replace it stays and [BackupFailedException.fileLeft] says so.
 * [onProgress] gets the done part of both steps, 0 to 1.
 */
internal suspend fun BackupDocument.writeBackup(
    onProgress: (Float) -> Unit,
    write: suspend (out: OutputStream, onProgress: (Float) -> Unit) -> LocalBackup,
    check: suspend (input: InputStream) -> Unit,
): LocalBackup {
    val wasEmpty = isEmpty()
    var opened = false
    try {
        val written = MessageDigest.getInstance("SHA-256")
        var size = 0L
        val backup = openForWriting().also { opened = true }.use { document ->
            val out = CountingOutputStream(DigestOutputStream(document.buffered(), written))
            write(out) { onProgress(it / 2) }.also {
                out.flush()
                size = out.count
            }
        }
        val stored = MessageDigest.getInstance("SHA-256")
        openForReading().use { document ->
            val input = ProgressInputStream(DigestInputStream(document.buffered(), stored), size) { onProgress(0.5f + it / 2) }
            check(input)
        }
        if (!written.digest().contentEquals(stored.digest())) throw IOException("the written file differs")
        return backup
    } catch (e: Throwable) {
        val deleted = wasEmpty && delete()
        // Data too large for the phone's memory is a failure like any other.
        if (e is CancellationException || (e !is Exception && e !is OutOfMemoryError)) throw e
        // What could not even be opened is as it was.
        throw BackupFailedException(fileLeft = opened && !deleted, e)
    }
}

/** A document of a provider (another app): using it can fail with more than an [IOException]. */
internal class ProviderDocument(context: Context, uri: String) : BackupDocument {
    private val resolver: ContentResolver = context.contentResolver
    private val uri: Uri = Uri.parse(uri)
    private val signal = CancellationSignal()

    override fun openForReading(): InputStream {
        val input = io { resolver.openAssetFileDescriptor(uri, "r", signal)?.createInputStream() ?: throw FileNotFoundException() }
        return object : FilterInputStream(input) {
            override fun read(): Int = io { super.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = io { super.read(b, off, len) }
            override fun close() = io { super.close() }
        }
    }

    override fun openForWriting(): OutputStream {
        // "wt": a shorter file must not keep the end of the one it replaces.
        val out = io { resolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException() }
        return object : OutputStream() {
            override fun write(b: Int) = io { out.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) = io { out.write(b, off, len) }
            override fun flush() = io { out.flush() }
            override fun close() = io { out.close() }
        }
    }

    override fun size(): Long? = try {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null, signal)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0).takeIf { it > 0 } else null
        }
    } catch (_: Exception) {
        null
    }

    override fun delete(): Boolean = try {
        DocumentsContract.deleteDocument(resolver, uri)
    } catch (_: Exception) {
        false
    }

    override fun giveUp() = signal.cancel()

    private inline fun <T> io(block: () -> T): T = try {
        block()
    } catch (e: SecurityException) {
        throw IOException(e)
    } catch (e: IllegalArgumentException) {
        throw IOException(e)
    } catch (e: IllegalStateException) {
        throw IOException(e)
    } catch (e: UnsupportedOperationException) {
        throw IOException(e)
    } catch (e: OperationCanceledException) {
        throw IOException(e)
    }
}

private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
    var count = 0L
        private set

    override fun write(b: Int) {
        out.write(b)
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        count += len
    }
}

/** Tells [onProgress] which part of [total] bytes has been read (nothing when the total is not known). */
internal class ProgressInputStream(
    input: InputStream,
    private val total: Long?,
    private val onProgress: (Float) -> Unit,
) : FilterInputStream(input) {
    private var count = 0L

    override fun read(): Int = super.read().also { if (it >= 0) add(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) add(it) }

    private fun add(bytes: Int) {
        count += bytes
        if (total != null && total > 0) onProgress((count.toFloat() / total).coerceAtMost(1f))
    }
}
