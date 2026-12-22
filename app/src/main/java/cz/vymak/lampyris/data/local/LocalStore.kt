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

    /** Replaces everything with [records] under a new key, in one transaction (a new start or a restored backup). */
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
