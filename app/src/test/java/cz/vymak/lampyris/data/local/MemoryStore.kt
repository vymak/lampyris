package cz.vymak.lampyris.data.local

/** [LocalStore] in memory with the real encryption, so a "restart" is a second repository on the same store. */
internal class MemoryStore : LocalStore {
    var rows = LinkedHashMap<RecordKey, ByteArray>()
    var key: ByteArray? = null

    /** The next write fails after storing nothing, like a full storage. */
    var failWrites = false
    var writes = 0

    override fun hasData(): Boolean = key != null

    override fun load(): List<StoredRecord> {
        val cipher = RecordCipher(key ?: throw UnreadableStoreException("no key"))
        return rows.map { (id, data) -> cipher.decrypt(id.kind, id.id, data) }
    }

    override fun apply(upserts: List<StoredRecord>, deletes: List<RecordKey>) {
        if (failWrites) throw java.io.IOException("disk full")
        writes++
        val cipher = RecordCipher(checkNotNull(key))
        deletes.forEach { rows.remove(it) }
        upserts.forEach { rows[RecordKey(it.kind, it.id)] = cipher.encrypt(it) }
    }

    override fun replaceAll(records: List<StoredRecord>) {
        if (failWrites) throw java.io.IOException("disk full")
        val fresh = RecordCipher.newKey()
        val cipher = RecordCipher(fresh)
        rows = records.associateTo(LinkedHashMap()) { RecordKey(it.kind, it.id) to cipher.encrypt(it) }
        key = fresh
    }

    override fun destroy() {
        rows.clear()
        key = null
    }
}
