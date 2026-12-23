package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.attachments.copyCancellable
import cz.vymak.lampyris.data.attachments.writeAtomically
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import java.util.UUID

/** Where the content of a stored file is: its random name in the directory and its own key (Base64). */
internal data class SealedFile(val name: String, val key: String)

/**
 * The files of the offline mode (attachments), each sealed with its own random key ([SealingOutputStream]). The key is
 * kept only in the file's record in the encrypted database, so deleting the record makes the content unreadable.
 *
 * Files are written before their record and deleted after it. What a crash in between leaves behind belongs to no record
 * and is removed by [retain]. Blocking: call off the main thread.
 */
internal class LocalFiles(private val directory: File) {

    /** While a backup reads the files, deletions wait ([hold]). Guarded by this. */
    private var holds = 0
    private val doomed = HashSet<String>()

    /** Written, but their record is not stored yet: not to be cleaned up. Guarded by this. */
    private val fresh = HashSet<String>()

    /**
     * The same for the files of a backup, by the restore that writes them ([putSealed]). Each has its own: one that was given
     * up while its file hung may still end while the next one writes files of the same names. Guarded by this.
     */
    private val restored = HashMap<Any, HashSet<String>>()

    /** Stores a sealed copy of [source]. Call [settle] once its record is stored, or could not be. */
    suspend fun store(source: File): SealedFile {
        val key = RecordCipher.newKey()
        val name = UUID.randomUUID().toString()
        synchronized(this) { fresh += name }
        writeAtomically(File(directory, name)) { out ->
            val sealing = SealingOutputStream(out, key)
            FileInputStream(source).use { copyCancellable(it, sealing) }
            sealing.finish()
            // On the disk before the record that points to it is.
            (out as? FileOutputStream)?.fd?.sync()
        }
        return SealedFile(name, Base64.getEncoder().encodeToString(key))
    }

    /**
     * Writes the readable content of [file] to [target]. Throws [SealedDataException] when it is missing or damaged, any
     * other [IOException] when [target] could not be written.
     */
    suspend fun open(file: SealedFile, target: File) {
        val key = try {
            Base64.getDecoder().decode(file.key)
        } catch (e: IllegalArgumentException) {
            throw SealedDataException("damaged key", e)
        }
        if (!isName(file.name)) throw SealedDataException("damaged file name")
        val source = try {
            WatchedInputStream(FileInputStream(fileOf(file.name)))
        } catch (e: IOException) {
            throw SealedDataException("the file is missing", e)
        }
        source.use {
            try {
                val input = source.buffered()
                writeAtomically(target) { out -> copyCancellable(OpeningInputStream(input, key), out) }
            } catch (e: IOException) {
                throw if (source.failed) SealedDataException("the file cannot be read", e) else e
            }
        }
    }

    /** The sealed content as it lies on the disk (for a backup), or null when the file is missing. */
    fun sealedContent(name: String): InputStream? = fileOf(name).takeIf { it.isFile }?.let(::FileInputStream)

    /** Size of the sealed content of [names] on the disk; missing files count as nothing. */
    fun sizeOf(names: Collection<String>): Long = names.sumOf { fileOf(it).length() }

    /**
     * Whether files of [bytes] in total have a chance to fit. The present ones count as free space: a backup of the same
     * data replaces them one by one. Only a rough check beforehand, a write that fails is reported anyway.
     */
    fun mayHaveRoomFor(bytes: Long): Boolean {
        // A path that does not exist yet has no usable space.
        val existing = generateSequence(directory.absoluteFile) { it.parentFile }.firstOrNull { it.exists() } ?: return true
        return bytes <= existing.usableSpace + directory.listFiles().orEmpty().sumOf { it.length() }
    }

    /** The records of [names] are stored (or never will be): from now on [retain] decides about the files. */
    @Synchronized
    fun settle(names: Collection<String>) {
        fresh -= names.toSet()
    }

    /** Like [settle] for all files of [restore]; again when it has put more since. */
    @Synchronized
    fun settleRestore(restore: Any) {
        restored.remove(restore)
    }

    /** Puts back a file from a backup, still sealed. Needs a [settleRestore] of [restore], which may be any object. */
    suspend fun putSealed(name: String, content: InputStream, restore: Any) {
        val target = fileOf(name)
        synchronized(this) {
            restored.getOrPut(restore) { HashSet() } += name
            doomed -= name // deleted while a backup runs, and now back
        }
        writeAtomically(target) { out ->
            copyCancellable(content, out)
            (out as? FileOutputStream)?.fd?.sync()
        }
    }

    @Synchronized
    fun delete(names: Collection<String>) {
        if (holds > 0) doomed += names else names.forEach { fileOf(it).delete() }
    }

    /** Deletes everything that is not in [names], including the parts of interrupted writes. */
    @Synchronized
    fun retain(names: Set<String>) {
        val (files, parts) = directory.listFiles().orEmpty().partition { isName(it.name) }
        val awaited = restored.values.flatten().toSet() + fresh
        delete(files.map { it.name }.filter { it !in names && it !in awaited })
        // A write in progress has a part of its own; one of an interrupted write is old.
        val old = System.currentTimeMillis() - 60 * 60 * 1000L
        parts.filter { it.lastModified() < old }.forEach { it.delete() }
    }

    /** Also what is being written. Under a running backup the files wait like in [delete]; their keys are gone by then. */
    @Synchronized
    fun deleteAll() {
        val (files, parts) = directory.listFiles().orEmpty().partition { isName(it.name) }
        delete(files.map { it.name })
        parts.forEach { it.delete() }
    }

    /** Keeps every file in place until [release] (a running backup). */
    @Synchronized
    fun hold() {
        holds++
    }

    @Synchronized
    fun release() {
        holds--
        if (holds == 0) {
            doomed.forEach { fileOf(it).delete() }
            doomed.clear()
        }
    }

    private fun fileOf(name: String): File {
        // Names come from backup files too: never a path.
        if (!isName(name)) throw IOException("invalid file name")
        return File(directory, name)
    }

    companion object {
        private val NAME = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

        fun isName(name: String): Boolean = NAME.matches(name)
    }
}

/** Remembers whether reading the source failed, to tell it from a failed write of what was read. */
internal class WatchedInputStream(source: InputStream) : FilterInputStream(source) {
    var failed = false
        private set

    override fun read(): Int = watched { super.read() }

    override fun read(b: ByteArray, off: Int, len: Int): Int = watched { super.read(b, off, len) }

    private inline fun watched(read: () -> Int): Int = try {
        read()
    } catch (e: IOException) {
        failed = true
        throw e
    }
}
