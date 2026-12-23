package cz.vymak.lampyris.data.local

/** One object of the offline data as stored: [json] is what gets encrypted. */
internal data class StoredRecord(val kind: String, val id: String, val json: String)

/** Identifies a [StoredRecord]. */
internal data class RecordKey(val kind: String, val id: String)

/** The stored data cannot be read: the key is gone or the content is damaged. Nothing was changed or deleted. */
internal open class UnreadableStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The data was written by a newer version of the app: nothing is wrong with it, this version only cannot read it. */
internal class NewerStoreException(message: String) : UnreadableStoreException(message)

/**
 * Durable storage of the offline mode's records. Every write is one transaction: all of it is stored or nothing.
 * Blocking and not thread-safe; [LocalFireflyRepository] calls it under its lock, off the main thread.
 */
internal interface LocalStore {
    /** There is data, also when it cannot be read. */
    fun hasData(): Boolean

    /** Everything stored. Throws [UnreadableStoreException]; never deletes or repairs anything by itself. */
    fun load(): List<StoredRecord>

    /** Stores [upserts] and removes [deletes] in one transaction. */
    fun apply(upserts: List<StoredRecord>, deletes: List<RecordKey>)

    /**
     * Replaces everything with [records] under a new key, in one transaction (a new start or a restored backup). Works also
     * when the present data is damaged, because a backup is the way out of that. When it throws, nothing has changed.
     */
    fun replaceAll(records: List<StoredRecord>)

    /** Deletes the data and its key for good. */
    fun destroy()
}

/** Encrypts the data key with a key that never leaves the device. */
internal interface KeyWrapper {
    fun wrap(key: ByteArray): String

    /** Null when the wrapping key is gone or the text is damaged. */
    fun unwrap(wrapped: String): ByteArray?

    fun delete()
}

/**
 * Wraps [key] for data that will replace everything stored. A wrapping key the system has broken (after an update, say)
 * would refuse that every time, and a restored backup is just the way out of it. So it is made anew, but only when nothing
 * is lost with it: the present data was not read in this process ([dataIsReadable]) and its key, [stored], does not open.
 */
internal fun KeyWrapper.wrapForReplacement(key: ByteArray, dataIsReadable: Boolean, stored: () -> String?): String = try {
    wrap(key)
} catch (e: Exception) {
    val present = runCatching(stored).getOrNull()
    if (dataIsReadable || (present != null && unwrap(present) != null)) throw e
    delete()
    wrap(key)
}
