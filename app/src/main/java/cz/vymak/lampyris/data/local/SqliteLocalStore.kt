package cz.vymak.lampyris.data.local

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteOpenHelper
import android.util.Base64
import cz.vymak.lampyris.data.settings.TokenCipher
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * [LocalStore] in the platform's SQLite. Every record is encrypted on its own ([RecordCipher]) with a random data key,
 * which is stored next to the records wrapped by an Android Keystore key. Readable without the key: only the kind, the
 * numeric id and the size of a record.
 *
 * SQLite gives the transactions (a write interrupted by a crash or an empty battery is rolled back); the default
 * rollback journal with full synchronisation is kept on purpose.
 */
internal class SqliteLocalStore(context: Context, private val keys: KeyWrapper = KeystoreKeyWrapper()) : LocalStore {

    private val appContext = context.applicationContext

    private var helper: Helper? = null

    /** Set once the data has been loaded or created. */
    private var cipher: RecordCipher? = null

    private fun database(): SQLiteDatabase =
        (helper ?: Helper(appContext, DATABASE_NAME).also { helper = it }).writableDatabase

    override fun hasData(): Boolean {
        if (!appContext.getDatabasePath(DATABASE_NAME).exists()) return false
        return try {
            database().rawQuery("SELECT 1 FROM vault", null).use { it.moveToFirst() }
        } catch (_: SQLiteException) {
            true // damaged, but not nothing
        }
    }

    override fun load(): List<StoredRecord> = try {
        val db = database()
        val wrapped = wrappedKey(db) ?: throw UnreadableStoreException("no data key")
        val key = keys.unwrap(wrapped) ?: throw UnreadableStoreException("the data key cannot be decrypted")
        val opened = RecordCipher(key)
        val records = db.rawQuery("SELECT kind, id, data FROM records", null).use { cursor ->
            ArrayList<StoredRecord>(cursor.count).apply {
                while (cursor.moveToNext()) add(opened.decrypt(cursor.getString(0), cursor.getString(1), cursor.getBlob(2)))
            }
        }
        cipher = opened
        records
    } catch (e: SQLiteException) {
        throw UnreadableStoreException("the database cannot be read", e)
    }

    private fun wrappedKey(db: SQLiteDatabase): String? =
        db.rawQuery("SELECT wrapped_key FROM vault WHERE id = 1", null).use { if (it.moveToFirst()) it.getString(0) else null }

    override fun apply(upserts: List<StoredRecord>, deletes: List<RecordKey>) {
        val current = checkNotNull(cipher) { "the data is not loaded" }
        val db = database()
        db.beginTransaction()
        try {
            for (key in deletes) db.delete("records", "kind = ? AND id = ?", arrayOf(key.kind, key.id))
            insert(db, upserts, current)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun replaceAll(records: List<StoredRecord>) {
        // Left by a replacement that was interrupted.
        appContext.deleteDatabase(REPLACEMENT_NAME)
        val key = RecordCipher.newKey()
        val fresh = RecordCipher(key)
        try {
            val db = database()
            write(db, wrapForReplacement(key, db), records, fresh)
        } catch (e: SQLiteException) {
            if (!e.saysDamagedFile()) throw e
            writeBeside(key, records, fresh)
        }
        cipher = fresh
    }

    private fun wrapForReplacement(key: ByteArray, present: SQLiteDatabase?): String =
        keys.wrapForReplacement(key, dataIsReadable = cipher != null) { present?.let(::wrappedKey) }

    /** Replaces the content of [db] in one transaction. */
    private fun write(db: SQLiteDatabase, wrappedKey: String, records: List<StoredRecord>, with: RecordCipher) {
        db.beginTransaction()
        try {
            db.delete("records", null, null)
            db.delete("vault", null, null)
            db.insertOrThrow("vault", null, ContentValues().apply {
                put("id", 1)
                put("wrapped_key", wrappedKey)
            })
            insert(db, records, with)
            db.setTransactionSuccessful()
        } catch (e: Throwable) { // also when the memory is full: the app goes on
            // SQLite may have taken the transaction back already, and then this fails too: [e] is the reason.
            runCatching { db.endTransaction() }
            throw e
        }
        db.endTransaction()
    }

    /**
     * The present file is so damaged that nothing can be written into it. The new content goes into a second file, which
     * takes the place of the damaged one when it is whole. Until then nothing happens to the damaged one, so there is
     * always a file with data, also when this fails or the app is killed.
     */
    private fun writeBeside(key: ByteArray, records: List<StoredRecord>, with: RecordCipher) {
        // The damaged file may still tell the key of its data: a Keystore key that opens it is not given up.
        val wrapped = wrapForReplacement(key, runCatching { database() }.getOrNull())
        try {
            val second = Helper(appContext, REPLACEMENT_NAME)
            try {
                write(second.writableDatabase, wrapped, records, with)
            } finally {
                second.close()
            }
            helper?.close()
            helper = null
            replaceDatabaseFile(appContext.getDatabasePath(DATABASE_NAME), appContext.getDatabasePath(REPLACEMENT_NAME))
        } catch (e: Throwable) {
            appContext.deleteDatabase(REPLACEMENT_NAME)
            throw e
        }
    }

    private fun insert(db: SQLiteDatabase, records: List<StoredRecord>, with: RecordCipher) {
        if (records.isEmpty()) return
        db.compileStatement("INSERT OR REPLACE INTO records (kind, id, data) VALUES (?, ?, ?)").use { statement ->
            for (record in records) {
                val data = with.encrypt(record)
                // A bigger row could be written but never read back (CursorWindow).
                require(data.size <= MAX_RECORD_BYTES) { "record too large" }
                statement.clearBindings()
                statement.bindString(1, record.kind)
                statement.bindString(2, record.id)
                statement.bindBlob(3, data)
                statement.executeInsert()
            }
        }
    }

    override fun destroy() {
        cipher = null
        helper?.close()
        helper = null
        // The key first: without it whatever stays of the file is unreadable.
        keys.delete()
        appContext.deleteDatabase(REPLACEMENT_NAME)
        appContext.deleteDatabase(DATABASE_NAME)
        check(!appContext.getDatabasePath(DATABASE_NAME).exists()) { "the database could not be deleted" }
    }

    private class Helper(context: Context, name: String) :
        SQLiteOpenHelper(context, name, null, DATABASE_VERSION, KEEP_DAMAGED_FILE) {

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE vault (id INTEGER PRIMARY KEY CHECK (id = 1), wrapped_key TEXT NOT NULL)")
            db.execSQL("CREATE TABLE records (kind TEXT NOT NULL, id TEXT NOT NULL, data BLOB NOT NULL, PRIMARY KEY (kind, id))")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private companion object {
        const val DATABASE_NAME = "local_ledger.db"

        /** Only while [writeBeside] works; what an interrupted one leaves is no data. */
        const val REPLACEMENT_NAME = "local_ledger.new.db"
        const val DATABASE_VERSION = 1
        const val MAX_RECORD_BYTES = 1_500_000

        /** Android's default handler DELETES a damaged database. This is the user's only copy: leave it alone. */
        val KEEP_DAMAGED_FILE = DatabaseErrorHandler { }
    }
}

/**
 * Whether a failed write may mean that the file itself is damaged. Not only SQLiteDatabaseCorruptException: a damaged first
 * page can also look like a database without its tables or of another version. A full storage, a file in use and a failing
 * disk are no reason to give the present file up.
 */
internal fun SQLiteException.saysDamagedFile(): Boolean =
    this !is SQLiteFullException && this !is SQLiteDatabaseLockedException && this !is SQLiteDiskIOException

/**
 * Puts the finished database file [fresh] in place of [present], in one step: there is a file named [present] at every
 * moment, the old one or the new one. Both databases must be closed. Throws [IOException] when it is not possible, and
 * [present] is then still there.
 */
internal fun replaceDatabaseFile(present: File, fresh: File) {
    fun besides(database: File) = listOf("-journal", "-wal", "-shm").map { File(database.path + it) }
    // Closing a database empties its log. Otherwise a part of the content is only there and would be lost.
    if (File(fresh.path + "-wal").length() > 0) throw IOException("the new database is not whole")
    // SQLite would roll what is left of the old database into the new file.
    for (file in besides(present)) {
        file.delete()
        if (file.exists()) throw IOException("${file.name} cannot be deleted")
    }
    Files.move(fresh.toPath(), present.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    besides(fresh).forEach { it.delete() }
}

/** Wraps the data key with an AES-256/GCM key of the Android Keystore, apart from the one of the server token. */
internal class KeystoreKeyWrapper(private val cipher: TokenCipher = TokenCipher(KEY_ALIAS)) : KeyWrapper {
    override fun wrap(key: ByteArray): String = cipher.encrypt(Base64.encodeToString(key, Base64.NO_WRAP))

    override fun unwrap(wrapped: String): ByteArray? =
        cipher.decrypt(wrapped)?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }

    override fun delete() = cipher.deleteKey()

    private companion object {
        const val KEY_ALIAS = "lampyris_local_data"
    }
}
